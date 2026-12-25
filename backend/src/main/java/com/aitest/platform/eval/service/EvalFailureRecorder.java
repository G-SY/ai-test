package com.aitest.platform.eval.service;

import com.aitest.platform.eval.entity.EvalStatus;
import com.aitest.platform.eval.entity.EvaluationTask;
import com.aitest.platform.eval.repository.EvaluationTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 失败记录必须独立事务：执行方法本身是事务性的，抛出异常会回滚，
 * 若在同一事务里写 FAILED，状态会被一起回滚掉，用户看到的仍是旧状态。
 */
@Component
@RequiredArgsConstructor
public class EvalFailureRecorder {

    private final EvaluationTaskRepository taskRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long taskId, String message) {
        taskRepository.findById(taskId).ifPresent(task -> {
            task.setStatus(EvalStatus.FAILED);
            task.setMessage(truncate(message));
            taskRepository.save(task);
        });
    }

    private String truncate(String message) {
        String text = (message == null || message.isBlank()) ? "执行失败" : message;
        return text.length() <= 480 ? text : text.substring(0, 480) + "…";
    }
}
