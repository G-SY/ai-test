package com.aitest.platform.testcase.entity;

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
 * 一次「测试用例生成」任务：一份需求文档 + 阶段 1 的需求点清单 + 阶段 2 的测试用例。
 * <p>
 * 点清单与用例直接以 JSON 存在本表（SQLite TEXT），一份需求对应一条任务，
 * 详情页与导出都只查这一行，不额外建子表。
 */
@Getter
@Setter
@Entity
@Table(name = "test_case_task")
public class TestCaseTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CaseStatus status = CaseStatus.CREATED;

    /** 生成使用的提供方：MOCK（演示数据）或 LLM */
    @Column(nullable = false, length = 10)
    private String provider = "MOCK";

    @Column(name = "requirement_text", columnDefinition = "TEXT")
    private String requirementText;

    @Column(name = "requirement_file_name", length = 200)
    private String requirementFileName;

    @Column(name = "module_count", nullable = false)
    private int moduleCount;

    @Column(name = "point_count", nullable = false)
    private int pointCount;

    @Column(name = "case_count", nullable = false)
    private int caseCount;

    /** 阶段 1 产物 JSON（PointPlan） */
    @Column(name = "points_json", columnDefinition = "TEXT")
    private String pointsJson;

    /** 阶段 2 产物 JSON（TestCaseSet）：用户确认后入库的持久态用例 */
    @Column(name = "cases_json", columnDefinition = "TEXT")
    private String casesJson;

    /** 阶段 2 暂存产物 JSON（TestCaseSet）：生成后先放暂存区，用户确认入库后才写入 casesJson */
    @Column(name = "staged_cases_json", columnDefinition = "TEXT")
    private String stagedCasesJson;

    /** 暂存待确认的用例数（未确认前不计入 caseCount；旧数据为 null 时按 0 处理） */
    @Column(name = "staged_case_count")
    private Integer stagedCaseCount;

    /** 附加产物 JSON（ModuleTopology）：模块职责摘要 + 模块间依赖拓扑 */
    @Column(name = "topology_json", columnDefinition = "TEXT")
    private String topologyJson;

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

    public int requirementLineCount() {
        return requirementText == null || requirementText.isEmpty() ? 0 : (int) requirementText.lines().count();
    }
}
