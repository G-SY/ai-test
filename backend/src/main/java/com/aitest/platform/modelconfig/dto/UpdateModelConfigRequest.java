package com.aitest.platform.modelconfig.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 保存某功能的模型配置。apiKey 留空表示「保持不变」（页面不回显明文，也不允许误清空）。
 */
public record UpdateModelConfigRequest(
        @NotBlank @Size(max = 512) String baseUrl,
        @NotBlank @Size(max = 128) String modelName,
        @Size(max = 512) String apiKey,
        @DecimalMin("0.0") @DecimalMax("2.0") Double temperature,
        Boolean thinkingEnabled,
        Boolean enabled
) {
}
