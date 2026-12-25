package com.aitest.platform.testrun.entity;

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
 * 一次「用例执行」任务：上游导出的 cases.md + 被测地址 → 逐条执行结果 + 执行报告。
 * <p>
 * 解析出的用例、执行结果都存 JSON，报告 markdown 直接落库，导出只是原样取出。
 */
@Getter
@Setter
@Entity
@Table(name = "test_run_task")
public class TestRunTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RunStatus status = RunStatus.CREATED;

    /** 执行提供方：MOCK（演示数据）或 LLM（真实浏览器执行 + 模型判定） */
    @Column(nullable = false, length = 10)
    private String provider = "MOCK";

    @Column(name = "target_url", nullable = false, length = 500)
    private String targetUrl;

    @Column(name = "cases_file_name", length = 200)
    private String casesFileName;

    @Column(name = "cases_markdown", columnDefinition = "TEXT")
    private String casesMarkdown;

    /** 测试素材目录（上传文件类用例需要） */
    @Column(name = "assets_path", length = 500)
    private String assetsPath;

    /** 被测系统的登录账号 / 密码（可选，明文存本表，仅用于内网测试环境） */
    @Column(name = "login_account", length = 120)
    private String loginAccount;

    @Column(name = "login_password", length = 120)
    private String loginPassword;

    /** 是否允许执行不可逆动作（删除 / 支付 / 提交订单 / 发短信等），默认不允许 */
    @Column(name = "allow_irreversible", nullable = false)
    private boolean allowIrreversible;

    @Column(name = "case_count", nullable = false)
    private int caseCount;

    @Column(name = "pass_count", nullable = false)
    private int passCount;

    @Column(name = "fail_count", nullable = false)
    private int failCount;

    @Column(name = "blocked_count", nullable = false)
    private int blockedCount;

    /** 解析出的用例（List&lt;RunCase&gt;） */
    @Column(name = "cases_json", columnDefinition = "TEXT")
    private String casesJson;

    /** 每条用例的执行结果（List&lt;RunResult&gt;） */
    @Column(name = "results_json", columnDefinition = "TEXT")
    private String resultsJson;

    @Column(name = "report_markdown", columnDefinition = "TEXT")
    private String reportMarkdown;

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
}
