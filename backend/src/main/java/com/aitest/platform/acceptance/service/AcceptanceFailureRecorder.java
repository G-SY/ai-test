package com.aitest.platform.acceptance.service;

import com.aitest.platform.acceptance.entity.AcceptanceStatus;
import com.aitest.platform.acceptance.repository.AcceptanceTaskRepository;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.service.ErrorText;
import com.aitest.platform.oplog.service.OperationLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 失败记录必须独立事务：抛出异常时执行流程里的写库会回滚，
 * 若在同一事务里写 FAILED，状态会被一起回滚掉，用户看到的仍是旧状态。
 * 同时在同一个独立事务里追加一条 FAILED 操作记录（完整错误进详情页）。
 */
@Component
@RequiredArgsConstructor
public class AcceptanceFailureRecorder {

    private final AcceptanceTaskRepository taskRepository;
    private final OperationLogService operationLogService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long taskId, String action, Throwable error, long durationMs) {
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setStatus(AcceptanceStatus.FAILED);
            task.setMessage(truncate(ErrorText.headline(error)));
            taskRepository.save(task);
            operationLogService.recordFailure(OperationActions.TASK_ACCEPTANCE, taskId, action,
                    task.getProvider(), task.getCreatedBy(), durationMs, error);
        });
    }

    private String truncate(String message) {
        String text = (message == null || message.isBlank()) ? "执行失败" : message;
        return text.length() <= 480 ? text : text.substring(0, 480) + "…";
    }
}
