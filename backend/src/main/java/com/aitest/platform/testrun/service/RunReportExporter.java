package com.aitest.platform.testrun.service;

import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunResult;
import com.aitest.platform.testrun.entity.TestRunTask;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 生成执行报告 markdown，契约与 test-case-runner skill 的 scripts/check_report.py 对齐：
 * 明细表（编号 / 结论 / 实际结果 / 截图路径）+ 汇总表（总用例数 / 通过 / 失败 / 阻塞 / 通过率），
 * 有失败时追加「失败清单」小节。分隔行不带空格、单元格里不留竖线。
 */
@Component
public class RunReportExporter {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public String toMarkdown(TestRunTask task, List<RunCase> cases, List<RunResult> results) {
        int total = results.size();
        int pass = (int) results.stream().filter(r -> "通过".equals(r.conclusion())).count();
        int fail = (int) results.stream().filter(r -> "失败".equals(r.conclusion())).count();
        int blocked = (int) results.stream().filter(r -> "阻塞".equals(r.conclusion())).count();
        double rate = total == 0 ? 0.0 : pass * 100.0 / total;

        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(plain(task.getTitle())).append(" 执行报告\n\n");
        sb.append("- 被测地址：").append(plain(task.getTargetUrl())).append("\n");
        sb.append("- 用例文件：").append(plain(task.getCasesFileName())).append("（").append(total).append(" 条）\n");
        sb.append("- 执行方式：")
                .append("LLM".equalsIgnoreCase(task.getProvider()) ? "浏览器执行 + 模型判定" : "演示数据（MOCK）")
                .append("\n");
        sb.append("- 生成时间：").append(task.getUpdatedAt() == null ? "" : TIME.format(task.getUpdatedAt())).append("\n");

        sb.append("\n## 汇总\n\n");
        sb.append("| 总用例数 | 通过 | 失败 | 阻塞 | 通过率 |\n");
        sb.append("|---|---|---|---|---|\n");
        sb.append("| ").append(total).append(" | ").append(pass).append(" | ").append(fail).append(" | ")
                .append(blocked).append(" | ").append(String.format("%.1f%%", rate)).append(" |\n");

        sb.append("\n## 明细\n\n");
        sb.append("| 编号 | 结论 | 实际结果 | 截图路径 |\n");
        sb.append("|---|---|---|---|\n");
        for (RunResult r : results) {
            sb.append("| ").append(cell(r.id())).append(" | ").append(cell(r.conclusion())).append(" | ")
                    .append(cell(actualText(r))).append(" | ").append(cell(r.screenshotPath())).append(" |\n");
        }

        if (fail > 0) {
            sb.append("\n## 失败清单\n\n");
            for (RunResult r : results) {
                if (!"失败".equals(r.conclusion())) {
                    continue;
                }
                sb.append("- ").append(plain(r.id())).append(" ").append(plain(r.title())).append("：")
                        .append(plain(r.actual()));
                if (r.evidence() != null && !r.evidence().isBlank()) {
                    sb.append("（证据：").append(plain(r.evidence())).append("）");
                }
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    /** 实际结果列：结论描述 + 证据（证据已含在 actual 里则不重复）。 */
    private static String actualText(RunResult r) {
        String actual = r.actual() == null ? "" : r.actual().trim();
        String evidence = r.evidence() == null ? "" : r.evidence().trim();
        if (evidence.isBlank() || actual.contains(evidence)) {
            return actual;
        }
        return actual + "；证据：" + evidence;
    }

    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').replace("|", "｜").trim();
    }

    private static String plain(String value) {
        return value == null ? "" : value.replace("\r\n", " ").replace('\n', ' ').trim();
    }

    public static String fileName(String title) {
        String raw = title == null ? "" : title.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            boolean illegal = ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?'
                    || ch == '"' || ch == '<' || ch == '>' || ch == '|' || Character.isWhitespace(ch);
            sb.append(illegal ? '-' : ch);
        }
        String base = sb.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
        if (base.isBlank()) {
            base = "exec-report";
        }
        if (base.length() > 80) {
            base = base.substring(0, 80);
        }
        return base + "-执行报告.md";
    }
}
