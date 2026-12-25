package com.aitest.platform.oplog.service;

import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.dto.OperationLogVO;
import com.aitest.platform.oplog.entity.OperationLog;
import com.aitest.platform.oplog.repository.OperationLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 操作记录的读写。事务传播用默认的 REQUIRED：
 * 成功路径在事务外调用 → 自己开一个短事务；失败路径在 FailureRecorder 的 REQUIRES_NEW 事务里调用 → 直接加入，
 * 避免 SQLite 单连接下「事务里再开新事务」把连接池卡死。
 */
@Service
public class OperationLogService {

    private static final int MAX_MESSAGE = 4000;
    private static final int MAX_DETAIL = 16000;
    private static final int MAX_OPERATOR = 120;

    private final OperationLogRepository repository;

    public OperationLogService(OperationLogRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public void record(String taskType, Long taskId, String action, String status, String provider,
                       String operator, Long durationMs, String message, String detail) {
        OperationLog log = new OperationLog();
        log.setTaskType(taskType);
        log.setTaskId(taskId);
        log.setAction(action);
        log.setStatus(status);
        log.setProvider(provider);
        log.setOperator(truncate(operator, MAX_OPERATOR));
        log.setDurationMs(durationMs);
        log.setMessage(truncate(message, MAX_MESSAGE));
        log.setDetail(truncate(detail, MAX_DETAIL));
        repository.save(log);
    }

    @Transactional
    public void recordSuccess(String taskType, Long taskId, String action, String provider,
                              String operator, long durationMs, String message) {
        record(taskType, taskId, action, OperationActions.SUCCESS, provider, operator, durationMs, message, null);
    }

    @Transactional
    public void recordFailure(String taskType, Long taskId, String action, String provider,
                              String operator, long durationMs, Throwable error) {
        record(taskType, taskId, action, OperationActions.FAILED, provider, operator, durationMs,
                ErrorText.headline(error), ErrorText.detail(error));
    }

    @Transactional(readOnly = true)
    public List<OperationLogVO> list(String taskType, Long taskId) {
        return repository.findByTaskTypeAndTaskIdOrderByIdDesc(taskType, taskId).stream()
                .map(OperationLogVO::from)
                .toList();
    }

    @Transactional
    public void deleteAll(String taskType, Long taskId) {
        repository.deleteByTaskTypeAndTaskId(taskType, taskId);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max) + "…（已截断）";
    }
}
