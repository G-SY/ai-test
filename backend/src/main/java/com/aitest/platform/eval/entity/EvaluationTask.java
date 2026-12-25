package com.aitest.platform.eval.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 一次「规范需求评测」任务：一份 PRD + 产出的检查点 + 一次候选校验结果。
 */
@Getter
@Setter
@Entity
@Table(name = "eval_task")
public class EvaluationTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(name = "task_type", nullable = false, length = 40)
    private String taskType = "requirement_design";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EvalStatus status = EvalStatus.CREATED;

    /** 生成/校验使用的提供方：MOCK（演示数据）或 LLM */
    @Column(nullable = false, length = 10)
    private String provider = "MOCK";

    @Column(name = "prd_text", columnDefinition = "TEXT")
    private String prdText;

    @Column(name = "prd_file_name", length = 200)
    private String prdFileName;

    @Column(name = "domain_count", nullable = false)
    private int domainCount;

    @Column(name = "checkpoint_count", nullable = false)
    private int checkpointCount;

    @Column(name = "pass_count", nullable = false)
    private int passCount;

    @Column(name = "fail_count", nullable = false)
    private int failCount;

    /** 通过率 = pass / (pass + fail)，未校验时为 null */
    @Column(name = "parts")
    private Double parts;

    @Column(name = "priority_fail_count", nullable = false)
    private int priorityFailCount;

    @Column(length = 500)
    private String message;

    @Column(name = "created_by", length = 64)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public int prdLineCount() {
        return prdText == null || prdText.isEmpty() ? 0 : (int) prdText.lines().count();
    }
}
