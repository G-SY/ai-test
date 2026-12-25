package com.aitest.platform.agent.testrun.service;

import com.aitest.platform.agent.requirement.prompt.PromptTemplate;
import com.aitest.platform.agent.requirement.support.LlmJson;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunContext;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 用例执行的判定 Agent：看一条用例 + 当前页面快照 + 已执行动作，决定「再来一步动作」还是「下结论」。
 * <p>
 * 输出契约（只出 JSON）：
 * {@code {"conclusion":"继续|通过|失败|阻塞","actual":"...","evidence":"...","action":{"cmd":"click","target":"@e2","value":""}}}
 */
@Service
public class CaseRunAgent {

    private static final String ROOT = PromptTemplate.TEST_CASE_RUNNER;

    private final ModelConfigService modelConfigService;
    private final PromptTemplate prompts;
    private final LlmJson llmJson;

    public CaseRunAgent(ModelConfigService modelConfigService, PromptTemplate prompts, LlmJson llmJson) {
        this.modelConfigService = modelConfigService;
        this.prompts = prompts;
        this.llmJson = llmJson;
    }

    public record Action(String cmd, String target, String value) {
    }

    public record Decision(String conclusion, String actual, String evidence, Action action) {
    }

    public Decision decide(RunCase c, RunContext ctx, String snapshot, List<String> history) {
        Map<String, String> vars = new java.util.LinkedHashMap<>();
        vars.put("caseId", nullToEmpty(c.id()));
        vars.put("caseTitle", nullToEmpty(c.title()));
        vars.put("priority", nullToEmpty(c.priority()));
        vars.put("precondition", nullToEmpty(c.precondition()));
        vars.put("steps", c.steps().isEmpty() ? "-" : c.steps().stream()
                .map(s -> "- " + s).collect(Collectors.joining("\n")));
        vars.put("expected", nullToEmpty(c.expected()));
        vars.put("targetUrl", nullToEmpty(ctx.targetUrl()));
        vars.put("assetsPath", blankAsDash(ctx.assetsPath()));
        vars.put("loginAccount", blankAsDash(ctx.loginAccount()));
        vars.put("loginPassword", blankAsDash(ctx.loginPassword()));
        vars.put("history", history.isEmpty() ? "（尚未执行任何动作）" : String.join("\n", history));
        vars.put("snapshot", snapshot == null || snapshot.isBlank() ? "（空页面）" : snapshot);
        String user = prompts.render(ROOT, "case-run-user", vars);
        String raw = chatClient().prompt()
                .system(prompts.load(ROOT, "case-run-system"))
                .user(user)
                .call()
                .content();
        try {
            return llmJson.parse(raw, Decision.class);
        } catch (LlmJson.LlmJsonException e) {
            throw new IllegalStateException("模型输出无法解析为执行决策：" + e.getMessage(), e);
        }
    }

    private ChatClient chatClient() {
        return modelConfigService.chatClient(ModelFeature.TEST_CASE_RUNNER);
    }

    private static String nullToEmpty(String v) {
        return v == null ? "" : v;
    }

    private static String blankAsDash(String v) {
        return v == null || v.isBlank() ? "-" : v;
    }
}
