package com.aitest.platform.eval.provider;

import com.aitest.platform.agent.requirement.dto.Anchor;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.RubricReview;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 演示用提供方：不调用模型，按 PRD 的 Markdown 标题与操作动词抽取检查点。
 * <p>
 * 目的只有一个——在没有模型网关时也能把「创建任务 → 生成要点 → 校验候选 → 看分」整条链路走通，
 * 任务上会标记 provider=MOCK，避免和真实评测结果混淆。
 */
@Component
public class MockRubricProvider implements RubricProvider {

    private static final Pattern HEADING = Pattern.compile("^(#{2,3})\\s+(.+)$");
    private static final List<String> ACTIONS = List.of("查询", "新增", "修改", "删除", "导入", "导出", "审批", "上传", "打印", "分配权限");

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public List<DomainBrief> plan(String taskTitle, String prdText) {
        List<DomainBrief> domains = new ArrayList<>();
        String[] lines = safeLines(prdText);
        for (int i = 0; i < lines.length && domains.size() < 4; i++) {
            Matcher m = HEADING.matcher(lines[i].trim());
            if (m.matches() && m.group(1).length() == 2) {
                String title = m.group(2).trim();
                String id = toId(title, i);
                domains.add(new DomainBrief(id, title, "承接「" + title + "」相关业务动作（第 " + (i + 1) + " 行起的原文）。"));
            }
        }
        if (domains.isEmpty()) {
            domains.add(new DomainBrief("main_domain", "主体业务", "PRD 未包含二级标题，归入单一主体业务领域。"));
        }
        return domains;
    }

    @Override
    public DomainRubric author(String taskTitle, DomainBrief domain, int index, List<DomainBrief> all, String prdText) {
        String letter = String.valueOf((char) ('A' + index - 1));
        String[] lines = safeLines(prdText);
        List<DomainRubric.Checkpoint> checkpoints = new ArrayList<>();
        int seq = 1;
        for (int i = 0; i < lines.length && checkpoints.size() < 6; i++) {
            String line = lines[i];
            for (String action : ACTIONS) {
                if (line.contains(action) && line.length() > action.length() + 2) {
                    String id = String.format("%s%02d", letter, seq++);
                    checkpoints.add(new DomainRubric.Checkpoint(
                            id,
                            action + "：" + shorten(line),
                            checkpoints.isEmpty(),
                            "PRD 第 " + (i + 1) + " 行提到「" + shorten(line) + "」，需可判定。",
                            new DomainRubric.Criteria(
                                    List.of("用户触发" + action),
                                    List.of(),
                                    List.of("系统" + action + "相关业务数据"),
                                    List.of(),
                                    List.of(action + "后可观察结果符合 PRD"),
                                    List.of()),
                            List.of(new Anchor("spec.md", i + 1, Math.min(lines.length, i + 1)))));
                    break;
                }
            }
        }
        if (checkpoints.isEmpty()) {
            checkpoints.add(new DomainRubric.Checkpoint(
                    letter + "01",
                    domain.title() + "基础业务动作",
                    false,
                    "演示数据：未从原文识别出具体操作动词。",
                    new DomainRubric.Criteria(List.of(), List.of(),
                            List.of("系统提供" + domain.title() + "的基础业务动作"), List.of(), List.of(), List.of()),
                    List.of(new Anchor("spec.md", 1, Math.max(1, Math.min(lines.length, 20))))));
        }
        return new DomainRubric(
                domain.domainId(), index, letter, domain.title(),
                new DomainRubric.Boundary(
                        List.of(domain.description()),
                        List.of("其他领域的业务动作不在此领域评分"),
                        List.of("只评业务行为与约束，不评视觉样式")),
                List.of(new DomainRubric.RequirementGroup(
                        domain.domainId() + "-G1", domain.title(), "演示数据：" + domain.title() + "的主要业务动作",
                        checkpoints)));
    }

    @Override
    public JudgeReport judge(String taskTitle, DomainRubric rubric, String prdText, String candidateText) {
        List<JudgeReport.Item> items = new ArrayList<>();
        String candidate = candidateText == null ? "" : candidateText;
        for (DomainRubric.Checkpoint cp : rubric.allCheckpoints()) {
            String keyword = cp.title().contains("：") ? cp.title().substring(cp.title().indexOf('：') + 1) : cp.title();
            boolean hit = !keyword.isBlank() && candidate.contains(keyword.substring(0, Math.min(4, keyword.length())));
            items.add(new JudgeReport.Item(
                    cp.id(),
                    hit ? "pass" : "fail",
                    hit ? List.of(new Anchor("candidate.md", 1, Math.min(3, Math.max(1, (int) lineCount(candidate))))) : List.of(),
                    hit ? "演示判定：候选文本包含「" + shorten(keyword) + "」相关描述。" : "演示判定：候选文本未出现「" + shorten(keyword) + "」相关内容。"));
        }
        return new JudgeReport(rubric.domainId(), items);
    }

    @Override
    public RubricReview review(String taskTitle, DomainRubric rubric, String prdText) {
        List<RubricReview.Finding> findings = new ArrayList<>();
        int seq = 1;
        for (DomainRubric.Checkpoint cp : rubric.allCheckpoints()) {
            if (findings.size() >= 3) {
                break;
            }
            if (cp.criteria() == null || cp.criteria().constraint().isEmpty()) {
                findings.add(new RubricReview.Finding(
                        "F" + seq++, "P2", "本领域实质问题", cp.id(),
                        "该检查点没有写明任何约束（必填、数量/长度限制、默认值等），候选写成「支持该功能」也会被判通过。",
                        cp.anchors().isEmpty() ? "spec.md" : cp.anchors().get(0).file() + ":" + cp.anchors().get(0).start(),
                        "补充该业务动作的字段与数量限制；若 PRD 未明确，请改为澄清类检查点，只评候选是否明确了策略。",
                        "constraint",
                        "（演示建议）补充：明确该操作的必填字段与数量/长度限制；PRD 未明确时，改为要求候选说明所采取的策略。"));
            } else if (cp.title() != null && cp.title().contains("…")) {
                findings.add(new RubricReview.Finding(
                        "F" + seq++, "P2", "机械/格式问题", cp.id(),
                        "检查点标题被截断，无法独立表达一个完整业务动作。",
                        cp.anchors().isEmpty() ? "spec.md" : cp.anchors().get(0).file() + ":" + cp.anchors().get(0).start(),
                        "用完整的一句话重写标题，保留业务对象与动作。",
                        "title",
                        "（演示建议）用完整的业务对象 + 动作重写该检查点标题。"));
            }
        }
        return new RubricReview(rubric.domainId(), findings.isEmpty() ? "PASS" : "REVISE", findings);
    }

    private static String[] safeLines(String text) {
        return text == null ? new String[0] : text.split("\n", -1);
    }

    private static long lineCount(String text) {
        return text.isEmpty() ? 1 : text.lines().count();
    }

    private static String shorten(String text) {
        String t = text.trim();
        return t.length() <= 24 ? t : t.substring(0, 24) + "…";
    }

    private static String toId(String title, int line) {
        return "domain_" + (line + 1);
    }
}
