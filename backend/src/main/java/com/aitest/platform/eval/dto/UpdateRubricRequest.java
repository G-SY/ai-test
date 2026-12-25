package com.aitest.platform.eval.dto;

import com.aitest.platform.agent.requirement.dto.DomainRubric;
import jakarta.validation.constraints.NotNull;

/**
 * 人工修改某领域的评测要点：整份 DomainRubric 覆盖式提交。
 */
public record UpdateRubricRequest(@NotNull DomainRubric rubric) {
}
