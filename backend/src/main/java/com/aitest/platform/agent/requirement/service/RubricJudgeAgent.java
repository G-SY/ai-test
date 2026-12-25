package com.aitest.platform.agent.requirement.service;

import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.agent.requirement.contract.JudgeReportValidator;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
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
import java.util.List;
import java.util.Map;

/**
 * Agent B：规范需求评测校验。
 * <p>
 * 拿 Agent A 产出的 {@link DomainRubric}，逐条判断候选需求是否覆盖，只输出 pass/fail + 候选证据。
 * 分数不在这里算——计数与分数由 {@link EvaluationScorer} 派生。
 */
@Service
public class RubricJudgeAgent {

    private static final String SYSTEM_PROMPT = "judge-system";

    private final ModelConfigService modelConfigService;
    private final PromptTemplate prompts;
    private final JudgeReportValidator validator;
    private final AgentProperties props;
    private final ObjectMapper objectMapper;
    private final LlmJson llmJson;

    public RubricJudgeAgent(ModelConfigService modelConfigService, PromptTemplate prompts,
                            JudgeReportValidator validator, AgentProperties props, ObjectMapper objectMapper,
                            LlmJson llmJson) {
        this.modelConfigService = modelConfigService;
        this.prompts = prompts;
        this.validator = validator;
        this.props = props;
        this.objectMapper = objectMapper;
        this.llmJson = llmJson;
    }

    /**
     * 判定一个领域。检查点超过 app.agent.rubric-judge.max-checkpoints-per-call 时按需求组分片调用再合并。
     */
    public JudgeReport judge(String taskTitle, DomainRubric rubric,
                             List<SourceFile> sources, List<SourceFile> candidates) {
        List<DomainRubric> chunks = chunk(rubric);
        if (chunks.size() == 1) {
            return judgeChunk(taskTitle, rubric, sources, candidates);
        }
        List<JudgeReport.Item> merged = new ArrayList<>();
        for (DomainRubric chunk : chunks) {
            merged.addAll(judgeChunk(taskTitle, chunk, sources, candidates).items());
        }
        return new JudgeReport(rubric.domainId(), merged);
    }

    private JudgeReport judgeChunk(String taskTitle, DomainRubric rubric,
                                   List<SourceFile> sources, List<SourceFile> candidates) {
        String user = prompts.render("judge-user", Map.of(
                "taskTitle", taskTitle,
                "domainTitle", rubric.title(),
                "domainId", rubric.domainId(),
                "rubric", toJson(rubric),
                "sourceList", DocumentRenderer.sourceList(sources),
                "sources", DocumentRenderer.numbered(sources),
                "candidateList", DocumentRenderer.sourceList(candidates),
                "candidate", DocumentRenderer.numbered(candidates)));

        String prompt = user;
        List<String> errors = List.of();
        int maxRetries = props.getRubricJudge().getMaxRetries();

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(SYSTEM_PROMPT))
                    .user(prompt)
                    .call()
                    .content();

            JudgeReport report;
            try {
                report = llmJson.parse(raw, JudgeReport.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = retryPrompt(user, errors);
                continue;
            }

            errors = validator.validate(report, rubric, candidates);
            if (errors.isEmpty()) {
                return report;
            }
            prompt = retryPrompt(user, errors);
        }
        throw new RubricAuthorAgent.AgentContractException("校验结果契约连续失败：" + String.join("；", errors));
    }

    private static String retryPrompt(String userPrompt, List<String> errors) {
        return userPrompt + "\n\n# 上一次输出未通过契约校验，请修正后重新输出\n- "
                + String.join("\n- ", errors);
    }

    private ChatClient chatClient() {
        return modelConfigService.chatClient(ModelFeature.REQUIREMENT_RUBRIC);
    }

    /**
     * 按需求组边界切片，保证每个分片内检查点数量不超过上限。
     */
    private List<DomainRubric> chunk(DomainRubric rubric) {
        int limit = Math.max(1, props.getRubricJudge().getMaxCheckpointsPerCall());
        if (rubric.allCheckpoints().size() <= limit) {
            return List.of(rubric);
        }
        List<DomainRubric> chunks = new ArrayList<>();
        List<DomainRubric.RequirementGroup> current = new ArrayList<>();
        int count = 0;
        for (DomainRubric.RequirementGroup group : rubric.groups()) {
            int size = group.checkpoints() == null ? 0 : group.checkpoints().size();
            if (count > 0 && count + size > limit) {
                chunks.add(new DomainRubric(rubric.domainId(), rubric.index(), rubric.letter(),
                        rubric.title(), rubric.boundary(), List.copyOf(current)));
                current = new ArrayList<>();
                count = 0;
            }
            current.add(group);
            count += size;
        }
        if (!current.isEmpty()) {
            chunks.add(new DomainRubric(rubric.domainId(), rubric.index(), rubric.letter(),
                    rubric.title(), rubric.boundary(), List.copyOf(current)));
        }
        return chunks;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("检查点序列化失败", e);
        }
    }
}
