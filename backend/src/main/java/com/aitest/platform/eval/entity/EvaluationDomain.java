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

/**
 * 任务下的单个业务领域：先存规划结果，author 阶段再补 rubricJson。
 */
@Getter
@Setter
@Entity
@Table(name = "eval_domain", indexes = @Index(name = "idx_eval_domain_task", columnList = "task_id"))
public class EvaluationDomain {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "task_id", nullable = false)
    private Long taskId;

    @Column(name = "domain_id", nullable = false, length = 64)
    private String domainId;

    @Column(name = "domain_index", nullable = false)
    private int domainIndex;

    @Column(nullable = false, length = 2)
    private String letter;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(length = 1000)
    private String description;

    /** DomainRubric 的 JSON，author 阶段之后才有值 */
    @Column(name = "rubric_json", columnDefinition = "TEXT")
    private String rubricJson;

    @Column(name = "checkpoint_count", nullable = false)
    private int checkpointCount;

    /** 自审结果（RubricReview 的 JSON）；只存意见，不影响 rubric 本身 */
    @Column(name = "review_json", columnDefinition = "TEXT")
    private String reviewJson;

    @Column(name = "review_verdict", length = 10)
    private String reviewVerdict;
}
