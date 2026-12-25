package com.aitest.platform.eval.dto;

import com.aitest.platform.eval.entity.EvaluationTask;

import java.time.LocalDateTime;

public record EvalTaskVO(
        Long id,
        String title,
        String taskType,
        String status,
        String provider,
        String prdFileName,
        int prdLineCount,
        int domainCount,
        int checkpointCount,
        int passCount,
        int failCount,
        int priorityFailCount,
        Double parts,
        String message,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static EvalTaskVO from(EvaluationTask task) {
        return new EvalTaskVO(
                task.getId(), task.getTitle(), task.getTaskType(), task.getStatus().name(), task.getProvider(),
                task.getPrdFileName(), task.prdLineCount(), task.getDomainCount(), task.getCheckpointCount(),
                task.getPassCount(), task.getFailCount(), task.getPriorityFailCount(), task.getParts(),
                task.getMessage(), task.getCreatedBy(), task.getCreatedAt(), task.getUpdatedAt());
    }
}
