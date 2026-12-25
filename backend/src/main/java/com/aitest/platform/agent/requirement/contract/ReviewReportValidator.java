package com.aitest.platform.agent.requirement.contract;

import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.RubricReview;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 自审结果的契约校验：严重度取值、PASS/REVISE 与 findings 的一致性、指向的检查点必须真实存在。
 * 与 judge 一样，校验失败的错误会被回灌给模型重试。
 */
@Component
public class ReviewReportValidator {

    private static final Set<String> SEVERITIES = Set.of("P0", "P1", "P2", "P3");
    private static final Set<String> FIELDS = Set.of(
            "title", "background", "trigger", "precondition", "behavior",
            "constraint", "result", "permission", "anchors", "new_checkpoint");

    public List<String> validate(RubricReview review, DomainRubric rubric) {
        List<String> errors = new ArrayList<>();
        if (review == null) {
            return List.of("输出为空，未返回 RubricReview");
        }
        if (!rubric.domainId().equals(review.domainId())) {
            errors.add("domainId 不匹配：期望 " + rubric.domainId() + "，实际 " + review.domainId());
        }
        if (!"PASS".equals(review.verdict()) && !"REVISE".equals(review.verdict())) {
            errors.add("verdict 只能是 PASS 或 REVISE，实际 " + review.verdict());
        }
        List<RubricReview.Finding> findings = review.findings() == null ? List.of() : review.findings();
        if ("PASS".equals(review.verdict()) && !findings.isEmpty()) {
            errors.add("verdict 为 PASS 时 findings 必须为空");
        }
        if ("REVISE".equals(review.verdict()) && findings.isEmpty()) {
            errors.add("verdict 为 REVISE 时必须列出至少一条 findings");
        }

        Set<String> ids = new HashSet<>();
        Set<String> checkpointIds = new HashSet<>(
                rubric.allCheckpoints().stream().map(DomainRubric.Checkpoint::id).toList());

        for (RubricReview.Finding finding : findings) {
            String where = "finding " + finding.id();
            if (finding.id() == null || finding.id().isBlank()) {
                errors.add("存在缺少 id 的 finding");
                continue;
            }
            if (!ids.add(finding.id())) {
                errors.add(where + " 的 id 重复");
            }
            if (!SEVERITIES.contains(finding.severity())) {
                errors.add(where + " 的 severity 只能是 P0/P1/P2/P3，实际 " + finding.severity());
            }
            if (finding.issue() == null || finding.issue().isBlank()) {
                errors.add(where + " 缺少 issue 描述");
            }
            String field = finding.suggestedField();
            if (field != null && !field.isBlank() && !FIELDS.contains(field)) {
                errors.add(where + " 的 suggestedField 不合法：" + field);
            }
            String cpId = finding.checkpointId();
            if (cpId != null && !cpId.isBlank()
                    && !"new_checkpoint".equals(field) && !checkpointIds.contains(cpId)) {
                errors.add(where + " 指向不存在的检查点 " + cpId);
            }
        }
        return errors;
    }
}
