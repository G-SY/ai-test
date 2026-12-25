package com.aitest.platform.testrun.dto;

import com.aitest.platform.testrun.entity.TestRunTask;

import java.time.LocalDateTime;

public record RunTaskVO(
        Long id,
        String title,
        String status,
        String provider,
        String targetUrl,
        String casesFileName,
        int caseCount,
        int passCount,
        int failCount,
        int blockedCount,
        String passRate,
        String message,
        String createdBy,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static RunTaskVO from(TestRunTask task) {
        int total = task.getCaseCount();
        String rate = total <= 0 ? "-" : String.format("%.1f%%", task.getPassCount() * 100.0 / total);
        return new RunTaskVO(
                task.getId(), task.getTitle(), task.getStatus().name(), task.getProvider(),
                task.getTargetUrl(), task.getCasesFileName(), task.getCaseCount(), task.getPassCount(),
                task.getFailCount(), task.getBlockedCount(), rate, task.getMessage(), task.getCreatedBy(),
                task.getCreatedAt(), task.getUpdatedAt());
    }
}
