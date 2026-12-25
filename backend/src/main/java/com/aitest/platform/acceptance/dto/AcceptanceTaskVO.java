package com.aitest.platform.acceptance.dto;

import com.aitest.platform.acceptance.entity.AcceptanceTask;

import java.time.LocalDateTime;

public record AcceptanceTaskVO(
        Long id,
        String title,
        String status,
        String provider,
        String changeFileName,
        int changeLineCount,
        int moduleCount,
        int pointCount,
        int caseCount,
        String message,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static AcceptanceTaskVO from(AcceptanceTask task) {
        return new AcceptanceTaskVO(
                task.getId(), task.getTitle(), task.getStatus().name(), task.getProvider(),
                task.getChangeFileName(), task.changeLineCount(), task.getModuleCount(),
                task.getPointCount(), task.getCaseCount(), task.getMessage(), task.getCreatedBy(),
                task.getCreatedAt(), task.getUpdatedAt());
    }
}
