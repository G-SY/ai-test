package com.aitest.platform.oplog.service;

import com.aitest.platform.acceptance.entity.AcceptanceTask;
import com.aitest.platform.acceptance.repository.AcceptanceTaskRepository;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.entity.OperationLog;
import com.aitest.platform.oplog.repository.OperationLogRepository;
import com.aitest.platform.testcase.entity.TestCaseTask;
import com.aitest.platform.testcase.repository.TestCaseTaskRepository;
import com.aitest.platform.testrun.entity.TestRunTask;
import com.aitest.platform.testrun.repository.TestRunTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 启动时给「操作记录」上线前就存在的历史任务补一条「历史状态」记录，
 * 避免老任务点进详情页看到空白；之后的每次操作都会正常追加新记录。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OperationLogBackfill implements ApplicationRunner {

    private final TestCaseTaskRepository testCaseTaskRepository;
    private final AcceptanceTaskRepository acceptanceTaskRepository;
    private final TestRunTaskRepository testRunTaskRepository;
    private final OperationLogRepository logRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int created = 0;
        for (TestCaseTask task : testCaseTaskRepository.findAll()) {
            created += backfill(OperationActions.TASK_TESTCASE, task.getId(), task.getStatus().name(),
                    task.getMessage(), task.getProvider(), task.getCreatedBy(),
                    task.getUpdatedAt() == null ? task.getCreatedAt() : task.getUpdatedAt());
        }
        for (AcceptanceTask task : acceptanceTaskRepository.findAll()) {
            created += backfill(OperationActions.TASK_ACCEPTANCE, task.getId(), task.getStatus().name(),
                    task.getMessage(), task.getProvider(), task.getCreatedBy(),
                    task.getUpdatedAt() == null ? task.getCreatedAt() : task.getUpdatedAt());
        }
        for (TestRunTask task : testRunTaskRepository.findAll()) {
            created += backfill(OperationActions.TASK_TESTRUN, task.getId(), task.getStatus().name(),
                    task.getMessage(), task.getProvider(), task.getCreatedBy(),
                    task.getUpdatedAt() == null ? task.getCreatedAt() : task.getUpdatedAt());
        }
        if (created > 0) {
            log.info("已为 {} 个历史任务补齐「历史状态」操作记录", created);
        }
    }

    private int backfill(String taskType, Long taskId, String status, String message, String provider,
                         String operator, LocalDateTime time) {
        if (logRepository.existsByTaskTypeAndTaskId(taskType, taskId)) {
            return 0;
        }
        OperationLog record = new OperationLog();
        record.setTaskType(taskType);
        record.setTaskId(taskId);
        record.setAction(OperationActions.LEGACY);
        record.setStatus(OperationActions.FAILED.equals(status) ? OperationActions.FAILED : OperationActions.SUCCESS);
        record.setProvider(provider);
        record.setOperator(operator);
        record.setMessage(message == null || message.isBlank() ? "历史任务（当时没有记录操作说明）" : message);
        record.setDetail("该任务创建于「操作记录」上线之前，这一条是按其最后状态补出来的历史记录；"
                + "之后的每次操作（拆分 / 生成 / 执行）都会单独追加一条，失败时带上完整错误堆栈。");
        record.setCreatedAt(time == null ? LocalDateTime.now() : time);
        logRepository.save(record);
        return 1;
    }
}
