package com.aitest.platform.oplog.repository;

import com.aitest.platform.oplog.entity.OperationLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OperationLogRepository extends JpaRepository<OperationLog, Long> {

    List<OperationLog> findByTaskTypeAndTaskIdOrderByIdDesc(String taskType, Long taskId);

    boolean existsByTaskTypeAndTaskId(String taskType, Long taskId);

    void deleteByTaskTypeAndTaskId(String taskType, Long taskId);
}
