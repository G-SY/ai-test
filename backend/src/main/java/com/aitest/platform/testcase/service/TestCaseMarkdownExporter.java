package com.aitest.platform.testcase.service;

import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.testcase.entity.TestCaseTask;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 把用例导出成 cases.md。
 * <p>
 * 表头固定为「编号 | 标题 | 优先级 | 前置 | 步骤 | 期望」，步骤用 " → " 连接，分隔行不带空格，
 * 与 test-case-writer / acceptance-case-writer skill 的输出契约及 scripts/check_cases.py 的解析口径完全一致——
 * 导出的文件可以直接自检，也能直接交给下游 test-case-runner 执行。
 * 末尾按 skill 要求单列「推断项」小节（若有推演出来的用例）。
 */
@Component
public class TestCaseMarkdownExporter {

    public static final String CASE_HEADER = "| 编号 | 标题 | 优先级 | 前置 | 步骤 | 期望 |";
    private static final String CASE_SEPARATOR = "|---|---|---|---|---|---|";

    public String toMarkdown(TestCaseTask task, PointPlan plan, TestCaseSet set) {
        return toMarkdown(task.getTitle(), task.getProvider(), plan, set, "需求点清单", "需求点");
    }

    /**
     * @param pointSectionTitle 清单小节标题：需求点清单 / 验收点清单
     * @param pointNoun         清单里的条目称呼：需求点 / 验收点
     */
    public String toMarkdown(String title, String provider, PointPlan plan, TestCaseSet set,
                             String pointSectionTitle, String pointNoun) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(plain(title)).append(" 测试用例\n\n");
        sb.append("- 生成方式：")
                .append("LLM".equalsIgnoreCase(provider) ? "模型生成（LLM）" : "演示数据（MOCK）")
                .append("\n");
        if (plan != null && plan.modules() != null && !plan.modules().isEmpty()) {
            String legend = plan.modules().stream()
                    .map(m -> plain(m.module()) + " = " + plain(m.abbr()))
                    .collect(Collectors.joining("、"));
            sb.append("- 模块缩写：").append(legend).append("\n");
        }
        sb.append("- 用例数量：").append(set.cases() == null ? 0 : set.cases().size()).append(" 条\n");

        sb.append("\n## 测试用例\n\n");
        sb.append(CASE_HEADER).append("\n").append(CASE_SEPARATOR).append("\n");
        if (set.cases() != null) {
            for (TestCaseSet.Case c : set.cases()) {
                sb.append("| ")
                        .append(cell(c.id())).append(" | ")
                        .append(cell(c.title())).append(" | ")
                        .append(cell(c.priority())).append(" | ")
                        .append(cell(c.precondition())).append(" | ")
                        .append(steps(c)).append(" | ")
                        .append(cell(c.expected())).append(" |\n");
            }
        }

        if (plan != null && plan.points() != null && !plan.points().isEmpty()) {
            sb.append("\n## ").append(pointSectionTitle).append("\n\n");
            sb.append("| ").append(pointNoun).append(" | 模块 | 说明 | 来源原文 |\n");
            sb.append("|---|---|---|---|\n");
            for (PointPlan.Point point : plan.points()) {
                sb.append("| ")
                        .append(cell(point.id())).append(" | ")
                        .append(cell(point.module())).append(" | ")
                        .append(cell(point.summary())).append(" | ")
                        .append(cell(point.sourceQuote())).append(" |\n");
            }
        }

        List<TestCaseSet.Case> inferred = set.cases() == null ? List.of()
                : set.cases().stream().filter(TestCaseSet.Case::inferredFlag).toList();
        if (!inferred.isEmpty()) {
            sb.append("\n## 推断项\n\n");
            sb.append("以下用例是需求/变更说明没有直接写、由模型按常识推演出来的，请评审确认：\n\n");
            for (TestCaseSet.Case c : inferred) {
                sb.append("- ").append(plain(c.id())).append(" ").append(plain(c.title())).append("\n");
            }
        }

        // 待确认：变更/需求里冲突或含糊的点，模型只标注不替用户选，导出时单列在文末
        List<String> pending = new ArrayList<>();
        if (plan != null && plan.points() != null) {
            for (PointPlan.Point point : plan.points()) {
                if (mentionsPending(point.summary()) || mentionsPending(point.sourceQuote())) {
                    pending.add(plain(point.id()) + " " + plain(point.summary()));
                }
            }
        }
        if (set.cases() != null) {
            for (TestCaseSet.Case c : set.cases()) {
                if (mentionsPending(c.title()) || mentionsPending(c.expected())) {
                    pending.add(plain(c.id()) + " " + plain(c.title()));
                }
            }
        }
        if (!pending.isEmpty()) {
            sb.append("\n## 待确认\n\n");
            sb.append("以下内容来自需求 / 变更说明里的冲突或含糊描述，未替你选定口径，请确认后再定稿：\n\n");
            for (String item : pending) {
                sb.append("- ").append(item).append("\n");
            }
        }
        return sb.toString();
    }

    private static boolean mentionsPending(String value) {
        return value != null && value.contains("待确认");
    }

    private static String steps(TestCaseSet.Case c) {
        if (c.steps() == null) {
            return "";
        }
        return c.steps().stream()
                .map(TestCaseMarkdownExporter::cell)
                .filter(s -> !s.isBlank())
                .collect(Collectors.joining(" → "));
    }

    /** 单元格内容不能含换行和竖线（下游按 "|" 机械切分表格），竖线统一换成全角。 */
    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r\n", " ")
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replace("|", "｜")
                .trim();
    }

    private static String plain(String value) {
        return value == null ? "" : value.replace("\r\n", " ").replace('\n', ' ').trim();
    }
}
