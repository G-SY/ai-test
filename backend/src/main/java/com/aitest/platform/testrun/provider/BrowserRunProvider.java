package com.aitest.platform.testrun.provider;

import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.agent.testrun.service.CaseRunAgent;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunContext;
import com.aitest.platform.testrun.dto.RunResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 真实执行提供方：用 agent-browser 驱动 Chrome 逐条执行用例，每一步由 {@link CaseRunAgent} 决定
 * 「再做一个动作」还是「下结论」，结论必须基于页面快照证据。
 * <p>
 * 执行前先过确定性拦截（期望模糊 / 不可逆动作未允许 / 缺测试素材）——拦下的直接记「阻塞」，不开浏览器。
 * 浏览器会话按任务隔离（session = aitest-run-&lt;taskId&gt;），每条用例开始时重新打开被测地址，
 * 结束时截一张图存 data/run-screenshots/&lt;taskId&gt;/&lt;编号&gt;.png 作为证据。
 */
@Component
public class BrowserRunProvider implements RunProvider {

    private static final Logger log = LoggerFactory.getLogger(BrowserRunProvider.class);
    private static final int SNAPSHOT_LIMIT = 6000;

    private final AgentBrowserCli cli;
    private final CaseRunAgent agent;
    private final AgentProperties props;

    public BrowserRunProvider(AgentBrowserCli cli, CaseRunAgent agent, AgentProperties props) {
        this.cli = cli;
        this.agent = agent;
        this.props = props;
    }

    @Override
    public String name() {
        return "LLM";
    }

    @Override
    public List<RunResult> run(RunContext context) {
        if (cli.binaryPath().isEmpty()) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                    "未找到 agent-browser CLI：请在服务器上执行 npm i -g agent-browser，"
                            + "或用环境变量 AGENT_BROWSER_BIN 指定可执行文件路径");
        }
        String session = "aitest-run-" + context.taskId();
        List<RunResult> results = new ArrayList<>();
        try {
            cli.exec(session, 60, "close");
            for (RunCase c : context.cases()) {
                results.add(runOne(session, c, context));
            }
        } finally {
            try {
                cli.exec(session, 30, "close");
            } catch (Exception ignored) {
                // 关闭失败不影响结果
            }
        }
        return results;
    }

    private RunResult runOne(String session, RunCase c, RunContext ctx) {
        RunResult blocked = RunGuard.blockedByGuard(c, ctx);
        if (blocked != null) {
            return blocked;
        }
        int maxSteps = props.getTestRun() == null || props.getTestRun().getMaxSteps() <= 0
                ? 8 : props.getTestRun().getMaxSteps();
        List<String> history = new ArrayList<>();

        AgentBrowserCli.CliResult open = cli.exec(session, 90, "open", ctx.targetUrl());
        history.add("打开被测地址 " + ctx.targetUrl() + " → " + (open.ok() ? "成功" : "失败：" + abbreviate(open.output(), 300)));
        String snapshot = cli.snapshot(session);
        String lastError = null;

        for (int step = 1; step <= maxSteps; step++) {
            CaseRunAgent.Decision decision;
            try {
                decision = agent.decide(c, ctx, abbreviate(snapshot, SNAPSHOT_LIMIT), history);
            } catch (RuntimeException e) {
                return conclude(c, ctx, session, "阻塞", "模型判定失败：" + e.getMessage(), "");
            }
            String conclusion = normalizeConclusion(decision.conclusion());
            if (!"继续".equals(conclusion)) {
                String actual = isBlank(decision.actual())
                        ? "模型给出结论「" + conclusion + "」但未写实际结果" : decision.actual().trim();
                String evidence = isBlank(decision.evidence())
                        ? "页面文本快照：" + abbreviate(snapshot, 300) : decision.evidence().trim();
                return conclude(c, ctx, session, conclusion, actual, evidence);
            }
            CaseRunAgent.Action action = decision.action();
            if (action == null || isBlank(action.cmd()) || "none".equalsIgnoreCase(action.cmd().trim())) {
                history.add("第 " + step + " 轮：模型未给出动作，请给出 action 或直接给结论（通过 / 失败 / 阻塞）");
                continue;
            }
            AgentBrowserCli.CliResult r = runAction(session, action, ctx);
            history.add("第 " + step + " 步：" + describe(action) + " → " + (r.ok() ? "成功" : "失败：" + abbreviate(r.output(), 300)));
            if (!r.ok()) {
                lastError = abbreviate(r.output(), 200);
            }
            snapshot = cli.snapshot(session);
        }
        String reason = "执行超过最大步数 " + maxSteps + " 仍未得出结论" + (lastError == null ? "" : "（最后错误：" + lastError + "）");
        return conclude(c, ctx, session, "阻塞", reason, "页面文本快照：" + abbreviate(snapshot, 300));
    }

    private RunResult conclude(RunCase c, RunContext ctx, String session, String conclusion,
                               String actual, String evidence) {
        String shot = screenshot(session, ctx, c);
        return new RunResult(c.id(), c.title(), c.priority(), conclusion, actual, evidence, shot);
    }

    private AgentBrowserCli.CliResult runAction(String session, CaseRunAgent.Action action, RunContext ctx) {
        String cmd = action.cmd().trim().toLowerCase();
        String target = action.target() == null ? "" : action.target().trim();
        String value = action.value() == null ? "" : action.value();
        return switch (cmd) {
            case "click" -> cli.exec(session, 60, "click", target);
            case "dblclick" -> cli.exec(session, 60, "dblclick", target);
            case "fill" -> cli.exec(session, 60, "fill", target, value);
            case "type" -> cli.exec(session, 60, "type", target, value);
            case "press" -> cli.exec(session, 60, "press", value.isBlank() ? target : value);
            case "select" -> cli.exec(session, 60, "select", target, value);
            case "upload" -> cli.exec(session, 120, "upload", target, resolveFile(value, ctx));
            case "wait" -> {
                String waitFor = value.isBlank() ? target : value;
                if (waitFor.matches("\\d+")) {
                    yield cli.exec(session, 120, "wait", waitFor);
                }
                yield cli.exec(session, 120, "wait", "--text", waitFor);
            }
            case "scroll" -> cli.exec(session, 60, "scroll", value.isBlank() ? "down" : value);
            default -> new AgentBrowserCli.CliResult(2, "不支持的浏览器动作：" + cmd);
        };
    }

    private static String resolveFile(String value, RunContext ctx) {
        if (value == null || value.isBlank()) {
            return value;
        }
        Path p = Paths.get(value);
        if (p.isAbsolute()) {
            return value;
        }
        if (ctx.assetsPath() != null && !ctx.assetsPath().isBlank()) {
            return Paths.get(ctx.assetsPath()).resolve(value).toString();
        }
        return value;
    }

    private String screenshot(String session, RunContext ctx, RunCase c) {
        try {
            Path dir = Paths.get(ctx.screenshotDir() == null ? "data/run-screenshots" : ctx.screenshotDir());
            Files.createDirectories(dir);
            String name = c.id() == null ? "case" : c.id().replaceAll("[^A-Za-z0-9._-]", "_");
            Path file = dir.resolve(name + ".png");
            AgentBrowserCli.CliResult r = cli.exec(session, 60, "screenshot", file.toString());
            return r.ok() && Files.exists(file) ? file.toAbsolutePath().toString() : "";
        } catch (Exception e) {
            log.warn("用例 {} 截图失败：{}", c.id(), e.getMessage());
            return "";
        }
    }

    private static String normalizeConclusion(String raw) {
        String v = raw == null ? "" : raw.trim();
        String upper = v.toUpperCase();
        if (v.contains("通过") || upper.equals("PASS") || upper.equals("PASSED")) {
            return "通过";
        }
        if (v.contains("失败") || upper.equals("FAIL") || upper.equals("FAILED")) {
            return "失败";
        }
        if (v.contains("阻塞") || upper.equals("BLOCK") || upper.equals("BLOCKED")) {
            return "阻塞";
        }
        if (v.contains("继续") || upper.equals("CONTINUE") || upper.equals("NEXT")) {
            return "继续";
        }
        return "阻塞";
    }

    private static String describe(CaseRunAgent.Action a) {
        return a.cmd() + (isBlank(a.target()) ? "" : " " + a.target())
                + (isBlank(a.value()) ? "" : " 「" + abbreviate(a.value(), 60) + "」");
    }

    private static String abbreviate(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() <= max ? text : text.substring(0, max) + "…（已截断）";
    }

    private static boolean isBlank(String v) {
        return v == null || v.trim().isEmpty();
    }
}
