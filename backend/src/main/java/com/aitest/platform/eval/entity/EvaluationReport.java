package com.aitest.platform.eval.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 单领域的校验结果（JudgeReport 的 JSON）与候选快照。
 */
@Getter
@Setter
@Entity
@Table(name = "eval_report", indexes = @Index(name = "idx_eval_report_task", columnList = "task_id"))
public class EvaluationReport {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_id", nullable = false)
    private Long taskId;

    @Column(name = "domain_id", nullable = false, length = 64)
    private String domainId;

    @Column(name = "report_json", columnDefinition = "TEXT")
    private String reportJson;

    @Column(name = "candidate_text", columnDefinition = "TEXT")
    private String candidateText;

    @Column(name = "candidate_file_name", length = 200)
    private String candidateFileName;

    @Column(name = "pass_count", nullable = false)
    private int passCount;

    @Column(name = "fail_count", nullable = false)
    private int failCount;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
