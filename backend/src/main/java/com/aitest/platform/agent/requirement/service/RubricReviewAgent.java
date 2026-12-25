package com.aitest.platform.agent.requirement.service;

import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.agent.requirement.contract.ReviewReportValidator;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.RubricReview;
import com.aitest.platform.agent.requirement.dto.SourceFile;
import com.aitest.platform.agent.requirement.prompt.DocumentRenderer;
import com.aitest.platform.agent.requirement.prompt.PromptTemplate;
import com.aitest.platform.agent.requirement.support.LlmJson;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 标准自审 Agent：只出审计意见，绝不修改检查点。
 * <p>
 * 与 {@link RubricJudgeAgent} 的区别：judge 判「候选需求」，review 判「尺子本身」。
 */
@Service
public class RubricReviewAgent {

    private static final String SYSTEM_PROMPT = "review-system";

    private final ModelConfigService modelConfigService;
    private final PromptTemplate prompts;
    private final ReviewReportValidator validator;
    private final AgentProperties props;
    private final ObjectMapper objectMapper;
    private final LlmJson llmJson;

    public RubricReviewAgent(ModelConfigService modelConfigService, PromptTemplate prompts,
                             ReviewReportValidator validator, AgentProperties props, ObjectMapper objectMapper,
                             LlmJson llmJson) {
        this.modelConfigService = modelConfigService;
        this.prompts = prompts;
        this.validator = validator;
        this.props = props;
        this.objectMapper = objectMapper;
        this.llmJson = llmJson;
    }

    public RubricReview review(String taskTitle, DomainRubric rubric, List<SourceFile> sources) {
        String user = prompts.render("review-user", Map.of(
                "taskTitle", taskTitle,
                "domainTitle", rubric.title(),
                "domainId", rubric.domainId(),
                "rubric", toJson(rubric),
                "sourceList", DocumentRenderer.sourceList(sources),
                "sources", DocumentRenderer.numbered(sources)));

        String prompt = user;
        List<String> errors = List.of();
        int maxRetries = props.getRubricAuthor().getMaxRetries();

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(SYSTEM_PROMPT))
                    .user(prompt)
                    .call()
                    .content();

            RubricReview review;
            try {
                review = llmJson.parse(raw, RubricReview.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = user + "\n\n# 上一次输出未通过契约校验，请修正后重新输出\n- "
                        + String.join("\n- ", errors);
                continue;
            }

            errors = validator.validate(review, rubric);
            if (errors.isEmpty()) {
                return review;
            }
            prompt = user + "\n\n# 上一次输出未通过契约校验，请修正后重新输出\n- " + String.join("\n- ", errors);
        }
        throw new RubricAuthorAgent.AgentContractException("自审结果契约连续失败：" + String.join("；", errors));
    }

    private ChatClient chatClient() {
        return modelConfigService.chatClient(ModelFeature.REQUIREMENT_RUBRIC);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("检查点序列化失败", e);
        }
    }
}
