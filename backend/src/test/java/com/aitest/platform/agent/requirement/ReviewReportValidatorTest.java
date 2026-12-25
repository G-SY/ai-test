package com.aitest.platform.agent.requirement;

import com.aitest.platform.agent.requirement.contract.ReviewReportValidator;
import com.aitest.platform.agent.requirement.dto.Anchor;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.RubricReview;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewReportValidatorTest {

    private final ReviewReportValidator validator = new ReviewReportValidator();

    private final DomainRubric rubric = new DomainRubric("ppe", 1, "A", "劳保用品",
            new DomainRubric.Boundary(List.of(), List.of(), List.of()),
            List.of(new DomainRubric.RequirementGroup("ppe-G1", "清单", "边界",
                    List.of(new DomainRubric.Checkpoint("A01", "查询", false, "背景",
                            new DomainRubric.Criteria(List.of(), List.of(), List.of("筛选"), List.of(), List.of(), List.of()),
                            List.of(new Anchor("spec.md", 1, 2)))))));

    private RubricReview.Finding finding(String id, String severity, String cpId, String field) {
        return new RubricReview.Finding(id, severity, "本领域实质问题", cpId,
                "问题", "spec.md:1", "建议", field, "建议文本");
    }

    @Test
    void 合法的REVISE通过() {
        RubricReview review = new RubricReview("ppe", "REVISE",
                List.of(finding("F1", "P2", "A01", "constraint")));
        assertTrue(validator.validate(review, rubric).isEmpty());
    }

    @Test
    void PASS不能带findings() {
        RubricReview review = new RubricReview("ppe", "PASS",
                List.of(finding("F1", "P2", "A01", "constraint")));
        assertTrue(validator.validate(review, rubric).get(0).contains("PASS 时 findings 必须为空"));
    }

    @Test
    void REVISE不能空意见() {
        RubricReview review = new RubricReview("ppe", "REVISE", List.of());
        assertTrue(validator.validate(review, rubric).get(0).contains("至少一条 findings"));
    }

    @Test
    void 指向不存在的检查点被拦下() {
        RubricReview review = new RubricReview("ppe", "REVISE",
                List.of(finding("F1", "P1", "A09", "title")));
        assertTrue(validator.validate(review, rubric).get(0).contains("不存在的检查点"));
    }

    @Test
    void 严重度与字段名受限() {
        RubricReview badSeverity = new RubricReview("ppe", "REVISE",
                List.of(new RubricReview.Finding("F1", "P9", "问题", "A01", "问题", "", "", "constraint", "x")));
        assertTrue(validator.validate(badSeverity, rubric).stream().anyMatch(e -> e.contains("severity")));

        RubricReview badField = new RubricReview("ppe", "REVISE",
                List.of(finding("F1", "P2", "A01", "not_a_field")));
        assertTrue(validator.validate(badField, rubric).stream().anyMatch(e -> e.contains("suggestedField")));
    }
}
