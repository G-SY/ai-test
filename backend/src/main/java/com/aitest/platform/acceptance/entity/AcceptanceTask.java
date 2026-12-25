package com.aitest.platform.acceptance.entity;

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
 * 一次「变更验收用例」生成任务：一段变更说明 / Spec + 阶段 1 的验收点清单 + 阶段 2 的验收用例。
 * <p>
 * 验收点清单与验收用例直接以 JSON 存在本表（SQLite TEXT），一份变更对应一条任务，
 * 详情页与导出都只查这一行，不额外建子表。
 */
@Getter
@Setter
@Entity
@Table(name = "acceptance_task")
public class AcceptanceTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AcceptanceStatus status = AcceptanceStatus.CREATED;

    /** 生成使用的提供方：MOCK（演示数据）或 LLM */
    @Column(nullable = false, length = 10)
    private String provider = "MOCK";

    @Column(name = "change_text", columnDefinition = "TEXT")
    private String changeText;

    @Column(name = "change_file_name", length = 200)
    private String changeFileName;

    @Column(name = "module_count", nullable = false)
    private int moduleCount;

    @Column(name = "point_count", nullable = false)
    private int pointCount;

    @Column(name = "case_count", nullable = false)
    private int caseCount;

    /** 阶段 1 产物 JSON（PointPlan，验收点为 AP-x） */
    @Column(name = "points_json", columnDefinition = "TEXT")
    private String pointsJson;

    /** 阶段 2 产物 JSON（TestCaseSet） */
    @Column(name = "cases_json", columnDefinition = "TEXT")
    private String casesJson;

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

    public int changeLineCount() {
        return changeText == null || changeText.isEmpty() ? 0 : (int) changeText.lines().count();
    }
}
