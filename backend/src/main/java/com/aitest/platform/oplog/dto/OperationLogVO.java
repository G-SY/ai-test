package com.aitest.platform.oplog.dto;

import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.entity.OperationLog;

import java.time.LocalDateTime;

/** 操作记录（详情页时间线/表格的一行）。 */
public record OperationLogVO(
        Long id,
        String taskType,
        Long taskId,
        String action,
        String actionLabel,
        String status,
        String provider,
        String operator,
        Long durationMs,
        String message,
        String detail,
        LocalDateTime createdAt) {

    public static OperationLogVO from(OperationLog log) {
        return new OperationLogVO(
                log.getId(), log.getTaskType(), log.getTaskId(), log.getAction(),
                OperationActions.label(log.getTaskType(), log.getAction()), log.getStatus(),
                log.getProvider(), log.getOperator(), log.getDurationMs(),
                log.getMessage(), log.getDetail(), log.getCreatedAt());
    }
}
