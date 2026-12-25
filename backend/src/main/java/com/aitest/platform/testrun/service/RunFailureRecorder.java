package com.aitest.platform.testrun.service;

import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.service.ErrorText;
import com.aitest.platform.oplog.service.OperationLogService;
import com.aitest.platform.testrun.entity.RunStatus;
import com.aitest.platform.testrun.repository.TestRunTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 失败记录独立事务：抛出异常时执行流程里的写库会回滚，同一事务里写 FAILED 会被一起回滚掉；同时追加 FAILED 操作记录。 */
@Component
@RequiredArgsConstructor
public class RunFailureRecorder {

    private final TestRunTaskRepository taskRepository;
    private final OperationLogService operationLogService;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long taskId, String action, Throwable error, long durationMs) {
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setStatus(RunStatus.FAILED);
            task.setMessage(truncate(ErrorText.headline(error)));
            taskRepository.save(task);
            operationLogService.recordFailure(OperationActions.TASK_TESTRUN, taskId, action,
                    task.getProvider(), task.getCreatedBy(), durationMs, error);
        });
    }

    private String truncate(String message) {
        String text = (message == null || message.isBlank()) ? "执行失败" : message;
        return text.length() <= 480 ? text : text.substring(0, 480) + "…";
    }
}
