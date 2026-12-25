package com.aitest.platform.eval.dto;

import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.RubricReview;

/**
 * 详情页的领域视图：规划信息 + 检查点正文 + 自审意见 + 校验结果，均为可空（按阶段产生）。
 */
public record EvalDomainVO(
        String domainId,
        int index,
        String letter,
        String title,
        String description,
        int checkpointCount,
        DomainRubric rubric,
        RubricReview review,
        JudgeReport report) {
}
