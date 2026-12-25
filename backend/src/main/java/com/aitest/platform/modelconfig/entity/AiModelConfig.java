package com.aitest.platform.modelconfig.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
 * 某个平台功能使用的模型连接信息（接口地址 / 模型 / API Key）。
 * <p>
 * 一个功能一行，管理员在「系统管理 → 模型配置」里维护，保存即生效（无需重启）。
 */
@Getter
@Setter
@Entity
@Table(name = "ai_model_config")
public class AiModelConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 对应 ModelFeature.code，如 requirement-rubric */
    @Column(name = "feature_code", nullable = false, unique = true, length = 64)
    private String featureCode;

    /** OpenAI 兼容接口地址，如 https://api.deepseek.com */
    @Column(name = "base_url", nullable = false, length = 512)
    private String baseUrl;

    @Column(name = "model_name", nullable = false, length = 128)
    private String modelName;

    /** API Key（本地 SQLite 明文存储；页面只回显掩码） */
    @Column(name = "api_key", length = 512)
    private String apiKey;

    @Column(name = "temperature")
    private Double temperature;

    /** 是否开启模型深度思考（false/null = 关闭，明显更快；DeepSeek V4.x 不传该参数时默认开启） */
    @Column(name = "thinking_enabled")
    private Boolean thinkingEnabled;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "updated_by", length = 64)
    private String updatedBy;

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
