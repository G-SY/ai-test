package com.aitest.platform.agent.acceptance.service;

import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.agent.requirement.prompt.PromptTemplate;
import com.aitest.platform.agent.requirement.service.RubricAuthorAgent;
import com.aitest.platform.agent.requirement.support.LlmJson;
import com.aitest.platform.agent.testcase.contract.TestCaseValidator;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * 变更验收用例生成 Agent（对应 acceptance-case-writer skill 的四步流程）：
 * <ol>
 *   <li>{@link #plan}：变更说明 / Spec → 验收点清单（AP-x）+ 「模块 → 缩写」对照表（不许跳过）；</li>
 *   <li>{@link #cases}：按模块并行写验收用例（正常路径 + 边界 + 异常，含失败分支提示文案）；</li>
 *   <li>每次调用都用 {@link TestCaseValidator} 做确定性校验（AP 前缀 / 验收点措辞），失败把错误原文回灌重试。</li>
 * </ol>
 * 与用例生成 Agent 共用同一套校验规则与 6 列输出契约，只是阶段 1 的编号与措辞不同。
 */
@Service
public class AcceptanceWriterAgent {

    private static final Logger log = LoggerFactory.getLogger(AcceptanceWriterAgent.class);
    private static final String ROOT = PromptTemplate.ACCEPTANCE_CASE;
    private static final String POINT_PREFIX = "AP";
    private static final String POINT_NOUN = "验收点";

    private final ModelConfigService modelConfigService;
    private final PromptTemplate prompts;
    private final TestCaseValidator validator;
    private final AgentProperties props;
    private final LlmJson llmJson;
    private final ObjectMapper objectMapper;

    public AcceptanceWriterAgent(ModelConfigService modelConfigService, PromptTemplate prompts,
                                 TestCaseValidator validator, AgentProperties props,
                                 LlmJson llmJson, ObjectMapper objectMapper) {
        this.modelConfigService = modelConfigService;
        this.prompts = prompts;
        this.validator = validator;
        this.props = props;
        this.llmJson = llmJson;
        this.objectMapper = objectMapper;
    }

    /** 阶段 1：变更说明 / Spec → 验收点清单（含模块缩写对照表）。 */
    public PointPlan plan(String taskTitle, String changeText) {
        String user = prompts.render(ROOT, "points-user", Map.of(
                "taskTitle", taskTitle,
                "changeText", changeText));
        String prompt = user;
        List<String> errors = List.of();
        int maxRetries = maxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(ROOT, "points-system"))
                    .user(prompt)
                    .call()
                    .content();
            PointPlan plan;
            try {
                plan = llmJson.parse(raw, PointPlan.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = feedback(user, errors);
                continue;
            }
            errors = validator.validatePoints(plan, POINT_PREFIX, POINT_NOUN);
            if (errors.isEmpty()) {
                return plan;
            }
            prompt = feedback(user, errors);
        }
        throw new RubricAuthorAgent.AgentContractException("验收点清单契约连续失败：" + String.join("；", errors));
    }

    /** 阶段 2：按模块并行生成验收用例（模块内逐条校验，合并后再整体校验一次）。 */
    public TestCaseSet cases(String taskTitle, String changeText, PointPlan plan) {
        List<PointPlan.ModuleLegend> modules = plan.modules() == null ? List.of() : plan.modules();
        List<PointPlan.ModuleLegend> targets = modules.stream()
                .filter(m -> !plan.pointsOfModule(m.module()).isEmpty())
                .toList();
        if (targets.isEmpty()) {
            throw new RubricAuthorAgent.AgentContractException("验收点清单里没有可生成用例的模块");
        }

        int threads = Math.max(1, Math.min(concurrency(), targets.size()));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<TestCaseSet.Case> merged = new ArrayList<>();
        try {
            Map<String, Future<List<TestCaseSet.Case>>> futures = new LinkedHashMap<>();
            for (PointPlan.ModuleLegend target : targets) {
                futures.put(target.module(), pool.submit(() ->
                        casesOfModule(taskTitle, changeText, plan, target)));
            }
            for (Map.Entry<String, Future<List<TestCaseSet.Case>>> entry : futures.entrySet()) {
                try {
                    merged.addAll(entry.getValue().get());
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new IllegalStateException(cause == null ? "模型调用失败" : cause.getMessage(), cause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("任务被中断", e);
                }
            }
        } finally {
            pool.shutdownNow();
        }

        TestCaseSet all = new TestCaseSet(merged);
        List<String> errors = validator.validateCases(all, plan);
        if (!errors.isEmpty()) {
            throw new RubricAuthorAgent.AgentContractException("合并后的验收用例未通过契约校验：" + String.join("；", errors));
        }
        return all;
    }

    private List<TestCaseSet.Case> casesOfModule(String taskTitle, String changeText,
                                                 PointPlan plan, PointPlan.ModuleLegend target) {
        String user = prompts.render(ROOT, "cases-user", Map.of(
                "taskTitle", taskTitle,
                "moduleLegend", plan.modules().stream()
                        .map(m -> "- " + m.module() + "：" + m.abbr())
                        .collect(Collectors.joining("\n")),
                "moduleName", target.module(),
                "moduleAbbr", target.abbr(),
                "modulePoints", toJson(plan.pointsOfModule(target.module())),
                "changeText", changeText));

        String prompt = user;
        List<String> errors = List.of();
        int maxRetries = maxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(ROOT, "cases-system"))
                    .user(prompt)
                    .call()
                    .content();
            TestCaseSet set;
            try {
                set = llmJson.parse(raw, TestCaseSet.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = feedback(user, errors);
                continue;
            }
            List<TestCaseSet.Case> normalized = normalize(set, target.module(), target.abbr());
            errors = new ArrayList<>(validator.validateCases(new TestCaseSet(normalized), plan));
            for (TestCaseSet.Case c : normalized) {
                if (c.id() != null && !c.id().trim().startsWith("TC-" + target.abbr() + "-")) {
                    errors.add(c.id() + " 的编号前缀应为 TC-" + target.abbr() + "-（本模块缩写 " + target.abbr() + "）");
                }
            }
            if (errors.isEmpty()) {
                return normalized;
            }
            prompt = feedback(user, errors);
        }
        throw new RubricAuthorAgent.AgentContractException(
                "模块「" + target.module() + "」验收用例契约连续失败：" + String.join("；", errors));
    }

    /** 回填模块名、统一【推断】标注（标题带【推断】或 inferred=true 都算推断项）。 */
    private List<TestCaseSet.Case> normalize(TestCaseSet set, String module, String abbr) {
        List<TestCaseSet.Case> cases = set == null || set.cases() == null ? List.of() : set.cases();
        List<TestCaseSet.Case> out = new ArrayList<>();
        int index = 1;
        for (TestCaseSet.Case c : cases) {
            TestCaseSet.Case filled = c.withModule(module);
            if (filled.id() == null || filled.id().isBlank()) {
                filled = new TestCaseSet.Case(String.format("TC-%s-%03d", abbr, index), filled.pointId(),
                        filled.module(), filled.title(), filled.priority(), filled.precondition(),
                        filled.steps(), filled.expected(), filled.inferredFlag());
            }
            out.add(filled.withInferredPrefix());
            index++;
        }
        return out;
    }

    private String feedback(String userPrompt, List<String> errors) {
        log.info("验收用例契约校验未通过，回灌重试：{}", errors);
        return userPrompt + "\n\n# 上一次输出未通过契约校验，请修正后重新输出（只输出 JSON）\n- "
                + String.join("\n- ", errors);
    }

    private int maxRetries() {
        return props.getAcceptanceCase() == null ? 3 : props.getAcceptanceCase().getMaxRetries();
    }

    private int concurrency() {
        int c = props.getAcceptanceCase() == null ? 4 : props.getAcceptanceCase().getConcurrency();
        return c <= 0 ? 4 : c;
    }

    private ChatClient chatClient() {
        return modelConfigService.chatClient(ModelFeature.ACCEPTANCE_CASE_WRITER);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化失败", e);
        }
    }
}
