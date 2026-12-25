package com.aitest.platform.oplog.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 任务的「操作记录」：一个任务每做一次耗时动作（创建、拆分、生成、执行）就追加一条，
 * 成功和失败都记，失败额外保留完整错误信息（堆栈）——列表页只显示最后一条状态，详情页看这里的时间线。
 */
@Getter
@Setter
@Entity
@Table(name = "task_operation_log")
public class OperationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 任务类型：TESTCASE（测试用例生成）/ ACCEPTANCE（变更验收）/ TESTRUN（用例执行） */
    @Column(name = "task_type", nullable = false, length = 20)
    private String taskType;

    @Column(name = "task_id", nullable = false)
    private Long taskId;

    /** 动作：CREATE / PLAN / AUTHOR / RUN / LEGACY（历史状态补齐） */
    @Column(nullable = false, length = 20)
    private String action;

    /** 结果：SUCCESS / FAILED */
    @Column(nullable = false, length = 20)
    private String status;

    @Column(length = 10)
    private String provider;

    /** 执行人（登录账号） */
    @Column(name = "operator_name", length = 120)
    private String operator;

    @Column(name = "duration_ms")
    private Long durationMs;

    /** 本次操作的结果说明；失败时为异常摘要（含根因） */
    @Column(columnDefinition = "TEXT")
    private String message;

    /** 失败时的完整错误：异常链 + 堆栈；成功时可为空 */
    @Column(columnDefinition = "TEXT")
    private String detail;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
