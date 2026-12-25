package com.aitest.platform.agent.requirement.dto;

import java.util.List;

/**
 * 标准自审结果（只读审计意见）：只描述「尺子哪里可能有问题」，不改尺子。
 * <p>
 * 采纳与否由人决定：前端把 suggestedField + suggestedText 填进编辑弹窗，人保存后才生效。
 */
public record RubricReview(String domainId, String verdict, List<Finding> findings) {

    /** PASS = 未发现待修问题；REVISE = 有待修问题。 */
    public boolean isPass() {
        return "PASS".equals(verdict);
    }

    public record Finding(
            String id,
            /** P0 影响可用 / P1 真实漏项或扩写 / P2 边界或粒度问题 / P3 可读性 */
            String severity,
            /** 本领域实质问题 / 跨领域边界问题 / 机械格式问题 */
            String type,
            String checkpointId,
            String issue,
            String evidence,
            String suggestion,
            /** 建议改写目标字段：title/background/六个维度/anchors/new_checkpoint，无建议时为空 */
            String suggestedField,
            String suggestedText) {
    }
}
