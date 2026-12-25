package com.aitest.platform.testcase.dto;

import com.aitest.platform.testcase.entity.TestCaseTask;

import java.time.LocalDateTime;

public record TestCaseTaskVO(
        Long id,
        String title,
        String status,
        String provider,
        String requirementFileName,
        int requirementLineCount,
        int moduleCount,
        int pointCount,
        int caseCount,
        int stagedCaseCount,
        String message,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static TestCaseTaskVO from(TestCaseTask task) {
        return new TestCaseTaskVO(
                task.getId(), task.getTitle(), task.getStatus().name(), task.getProvider(),
                task.getRequirementFileName(), task.requirementLineCount(), task.getModuleCount(),
                task.getPointCount(), task.getCaseCount(),
                task.getStagedCaseCount() == null ? 0 : task.getStagedCaseCount(),
                task.getMessage(), task.getCreatedBy(),
                task.getCreatedAt(), task.getUpdatedAt());
    }
}
