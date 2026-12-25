package com.aitest.platform.agent.requirement.service;

import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.agent.requirement.contract.RubricValidator;
import com.aitest.platform.agent.requirement.dto.DomainPlan;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.SourceFile;
import com.aitest.platform.agent.requirement.prompt.DocumentRenderer;
import com.aitest.platform.agent.requirement.prompt.PromptTemplate;
import com.aitest.platform.agent.requirement.support.LlmJson;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Agent A：规范需求评测要点生成。
 * <p>
 * 两个阶段：`plan`（划领域）与 `author`（单领域写检查点）。
 * 每次调用后都用 {@link RubricValidator} 做确定性校验，失败把错误原文回灌重试。
 */
@Service
public class RubricAuthorAgent {

    private static final String SYSTEM_PROMPT = "author-system";

    private final ModelConfigService modelConfigService;
    private final PromptTemplate prompts;
    private final RubricValidator validator;
    private final AgentProperties props;
    private final ObjectMapper objectMapper;
    private final LlmJson llmJson;

    public RubricAuthorAgent(ModelConfigService modelConfigService, PromptTemplate prompts,
                             RubricValidator validator, AgentProperties props, ObjectMapper objectMapper,
                             LlmJson llmJson) {
        this.modelConfigService = modelConfigService;
        this.prompts = prompts;
        this.validator = validator;
        this.props = props;
        this.objectMapper = objectMapper;
        this.llmJson = llmJson;
    }

    /** 阶段 1：领域规划。 */
    public DomainPlan plan(String taskTitle, List<SourceFile> sources) {
        String user = prompts.render("plan-user", Map.of(
                "taskTitle", taskTitle,
                "sourceList", DocumentRenderer.sourceList(sources),
                "sources", DocumentRenderer.numbered(sources)));

        DomainPlan plan = call(user, DomainPlan.class, p -> {
            List<String> errors = new ArrayList<>();
            if (p == null || p.domains() == null || p.domains().isEmpty()) {
                errors.add("domains 为空，至少需要规划出一个业务领域");
                return errors;
            }
            Map<String, Integer> sourceLines = new LinkedHashMap<>();
            sources.forEach(s -> sourceLines.put(s.path(), s.lineCount()));
            for (DomainPlan.DomainPlanItem d : p.domains()) {
                if (d.description() == null || d.description().isBlank()) {
                    errors.add("领域 " + d.domainId() + " 缺少 description（必须说明边界与承接关系）");
                }
                if (d.sourceAnchors() == null || d.sourceAnchors().isEmpty()) {
                    errors.add("领域 " + d.domainId() + " 缺少 sourceAnchors");
                }
            }
            return errors;
        });

        if (plan == null) {
            throw new AgentContractException("领域规划失败：模型未返回有效 DomainPlan");
        }
        return plan;
    }

    /** 阶段 2：单个领域的检查点（可并行调用 {@link #authorAll}）。 */
    public DomainRubric author(String taskTitle, DomainPlan.DomainPlanItem domain, int index,
                               List<DomainPlan.DomainPlanItem> all, List<SourceFile> sources) {
        String letter = String.valueOf((char) ('A' + index - 1));
        String others = all.stream()
                .filter(d -> !d.domainId().equals(domain.domainId()))
                .map(d -> "- " + d.domainId() + "：" + d.title() + " —— " + d.description())
                .collect(Collectors.joining("\n"));

        String user = prompts.render("author-user", Map.of(
                "taskTitle", taskTitle,
                "domainId", domain.domainId(),
                "domainIndex", String.valueOf(index),
                "domainLetter", letter,
                "domainTitle", domain.title(),
                "domainBoundary", domain.description(),
                "otherDomains", others,
                "sourceList", DocumentRenderer.sourceList(sources),
                "sources", DocumentRenderer.numbered(sources)));

        DomainRubric rubric = call(user, DomainRubric.class,
                r -> validator.validate(r, sources, index, letter));
        if (rubric == null) {
            throw new AgentContractException("领域 " + domain.domainId() + " 未产出有效检查点");
        }
        return rubric;
    }

    /** 并行生成全部领域（并发度见 app.agent.rubric-author.concurrency）。 */
    public List<DomainRubric> authorAll(String taskTitle, DomainPlan plan, List<SourceFile> sources) {
        List<DomainPlan.DomainPlanItem> domains = plan.domains();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, props.getRubricAuthor().getConcurrency()));
        try {
            List<CompletableFuture<DomainRubric>> futures = new ArrayList<>();
            for (int i = 0; i < domains.size(); i++) {
                int index = i + 1;
                DomainPlan.DomainPlanItem domain = domains.get(i);
                futures.add(CompletableFuture.supplyAsync(
                        () -> author(taskTitle, domain, index, domains, sources), pool));
            }
            return futures.stream().map(CompletableFuture::join).toList();
        } finally {
            pool.shutdown();
        }
    }

    /**
     * 带契约校验回灌的调用。校验错误会作为追加提示重新请求，最多 maxRetries 次。
     */
    private <T> T call(String userPrompt, Class<T> type, ErrorCheck<T> check) {
        String prompt = userPrompt;
        List<String> errors = List.of();
        int maxRetries = props.getRubricAuthor().getMaxRetries();

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(SYSTEM_PROMPT))
                    .user(prompt)
                    .call()
                    .content();

            T result;
            try {
                result = llmJson.parse(raw, type);
            } catch (LlmJson.LlmJsonException e) {
                // 模型输出不是合法 JSON：把原因回灌，让它重写一遍
                errors = List.of(e.getMessage());
                prompt = retryPrompt(userPrompt, errors);
                continue;
            }

            errors = check.errors(result);
            if (errors.isEmpty()) {
                return result;
            }
            prompt = retryPrompt(userPrompt, errors);
        }
        throw new AgentContractException("契约校验连续失败：" + String.join("；", errors));
    }

    private static String retryPrompt(String userPrompt, List<String> errors) {
        return userPrompt + "\n\n# 上一次输出未通过契约校验，请修正后重新输出\n- "
                + String.join("\n- ", errors);
    }

    /** 每次调用时按当前模型配置取客户端：管理员在页面上改完模型立即生效，无需重启。 */
    private ChatClient chatClient() {
        return modelConfigService.chatClient(ModelFeature.REQUIREMENT_RUBRIC);
    }

    @FunctionalInterface
    public interface ErrorCheck<T> {
        List<String> errors(T value);
    }

    /** 契约校验失败（与模型调用失败区分，便于任务侧决定是否重跑）。 */
    public static class AgentContractException extends RuntimeException {
        public AgentContractException(String message) {
            super(message);
        }
    }

    ObjectMapper objectMapper() {
        return objectMapper;
    }
}
