package com.aitest.platform.agent.requirement;

import com.aitest.platform.agent.requirement.contract.JudgeReportValidator;
import com.aitest.platform.agent.requirement.contract.RubricValidator;
import com.aitest.platform.agent.requirement.dto.Anchor;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.SourceFile;
import com.aitest.platform.agent.requirement.service.EvaluationScorer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContractValidatorsTest {

    private final RubricValidator rubricValidator = new RubricValidator();
    private final JudgeReportValidator judgeValidator = new JudgeReportValidator();

    private static final List<SourceFile> SOURCES = List.of(
            new SourceFile("spec.md", "第一行\n第二行\n第三行\n第四行\n第五行\n第六行\n第七行\n第八行\n第九行\n第十行"));
    private static final List<SourceFile> CANDIDATES = List.of(
            new SourceFile("candidate/req.md", "候选一\n候选二\n候选三\n候选四\n候选五\n候选六"));

    private DomainRubric rubric(DomainRubric.Checkpoint cp) {
        return new DomainRubric("ppe", 1, "A", "劳保用品",
                new DomainRubric.Boundary(List.of("清单维护"), List.of("SOP 引用"), List.of("不评视觉")),
                List.of(new DomainRubric.RequirementGroup("ppe-G1", "清单", "清单页面的增删改查",
                        List.of(cp))));
    }

    private DomainRubric.Checkpoint checkpoint(String id, List<String> behavior, List<String> constraint, List<Anchor> anchors) {
        return new DomainRubric.Checkpoint(id, "查询", false, "需要按名称检索",
                new DomainRubric.Criteria(List.of("输入名称点击查询"), List.of(), behavior, constraint, List.of("列表刷新"), List.of()),
                anchors);
    }

    @Test
    void 合法检查点通过校验() {
        DomainRubric r = rubric(checkpoint("A01", List.of("系统按名称筛选列表"), List.of(),
                List.of(new Anchor("spec.md", 1, 5))));
        assertTrue(rubricValidator.validate(r, SOURCES, 1, "A").isEmpty());
    }

    @Test
    void 锚点越界被拦下() {
        DomainRubric r = rubric(checkpoint("A01", List.of("筛选"), List.of(),
                List.of(new Anchor("spec.md", 1, 99))));
        List<String> errors = rubricValidator.validate(r, SOURCES, 1, "A");
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("行号越界"), errors.get(0));
    }

    @Test
    void 锚点文件不在来源集合被拦下() {
        DomainRubric r = rubric(checkpoint("A01", List.of("筛选"), List.of(),
                List.of(new Anchor("other.md", 1, 2))));
        assertTrue(rubricValidator.validate(r, SOURCES, 1, "A").get(0).contains("不在来源集合内"));
    }

    @Test
    void 一条检查点塞多个行为被要求拆分() {
        DomainRubric r = rubric(checkpoint("A01", List.of("新增", "删除", "导出"), List.of(),
                List.of(new Anchor("spec.md", 1, 2))));
        assertTrue(rubricValidator.validate(r, SOURCES, 1, "A").stream()
                .anyMatch(e -> e.contains("拆成多条检查点")));
    }

    @Test
    void 编号不连续被拦下() {
        DomainRubric r = rubric(checkpoint("A02", List.of("筛选"), List.of(),
                List.of(new Anchor("spec.md", 1, 2))));
        assertTrue(rubricValidator.validate(r, SOURCES, 1, "A").stream()
                .anyMatch(e -> e.contains("编号应连续")));
    }

    @Test
    void pass_必须有候选证据() {
        DomainRubric r = rubric(checkpoint("A01", List.of("筛选"), List.of(),
                List.of(new Anchor("spec.md", 1, 2))));
        JudgeReport report = new JudgeReport("ppe",
                List.of(new JudgeReport.Item("A01", "pass", List.of(), "覆盖查询")));
        assertTrue(judgeValidator.validate(report, r, CANDIDATES).get(0).contains("没有给候选证据"));
    }

    @Test
    void 证据不能指向来源文件() {
        DomainRubric r = rubric(checkpoint("A01", List.of("筛选"), List.of(),
                List.of(new Anchor("spec.md", 1, 2))));
        JudgeReport report = new JudgeReport("ppe", List.of(new JudgeReport.Item("A01", "pass",
                List.of(new Anchor("spec.md", 1, 2)), "覆盖查询")));
        assertTrue(judgeValidator.validate(report, r, CANDIDATES).get(0).contains("证据只能来自候选需求"));
    }

    @Test
    void 漏判与多判都被拦下() {
        DomainRubric r = new DomainRubric("ppe", 1, "A", "劳保用品",
                new DomainRubric.Boundary(List.of(), List.of(), List.of()),
                List.of(new DomainRubric.RequirementGroup("ppe-G1", "清单", "边界",
                        List.of(checkpoint("A01", List.of("筛选"), List.of(), List.of(new Anchor("spec.md", 1, 2))),
                                checkpoint("A02", List.of("分页"), List.of(), List.of(new Anchor("spec.md", 2, 3)))))));

        JudgeReport partial = new JudgeReport("ppe",
                List.of(new JudgeReport.Item("A01", "pass", List.of(new Anchor("candidate/req.md", 1, 2)), "覆盖")));
        assertTrue(judgeValidator.validate(partial, r, CANDIDATES).stream().anyMatch(e -> e.contains("缺少检查点 A02")));

        JudgeReport extra = new JudgeReport("ppe", List.of(
                new JudgeReport.Item("A01", "pass", List.of(new Anchor("candidate/req.md", 1, 2)), "覆盖"),
                new JudgeReport.Item("A02", "fail", List.of(), "缺失"),
                new JudgeReport.Item("A03", "pass", List.of(new Anchor("candidate/req.md", 1, 2)), "多余")));
        assertTrue(judgeValidator.validate(extra, r, CANDIDATES).stream().anyMatch(e -> e.contains("多出不存在的检查点 A03")));
    }

    @Test
    void 计分等权且高优只做布尔标记() {
        EvaluationScorer scorer = new EvaluationScorer();
        DomainRubric r = new DomainRubric("ppe", 1, "A", "劳保用品",
                new DomainRubric.Boundary(List.of(), List.of(), List.of()),
                List.of(new DomainRubric.RequirementGroup("ppe-G1", "清单", "边界",
                        List.of(new DomainRubric.Checkpoint("A01", "查询", true, "背景",
                                        new DomainRubric.Criteria(List.of(), List.of(), List.of("筛选"), List.of(), List.of(), List.of()),
                                        List.of(new Anchor("spec.md", 1, 2))),
                                new DomainRubric.Checkpoint("A02", "分页", false, "背景",
                                        new DomainRubric.Criteria(List.of(), List.of(), List.of("分页"), List.of(), List.of(), List.of()),
                                        List.of(new Anchor("spec.md", 2, 3)))))));

        Map<String, Boolean> priority = scorer.selectPriority(List.of(r));
        assertTrue(priority.get("A01") != null);

        EvaluationScorer.Score score = scorer.score(List.of(new JudgeReport("ppe", List.of(
                new JudgeReport.Item("A01", "fail", List.of(), "缺失查询"),
                new JudgeReport.Item("A02", "pass", List.of(new Anchor("candidate/req.md", 1, 2)), "有分页")))), priority);

        assertEquals(1, score.passCount());
        assertEquals(1, score.failCount());
        assertEquals(0.5, score.parts(), 1e-9);
        assertEquals(List.of("A01"), score.failedItems());
        assertFalse(score.priorityFailCount() > 1);
    }
}
