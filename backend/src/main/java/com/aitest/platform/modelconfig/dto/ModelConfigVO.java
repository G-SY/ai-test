package com.aitest.platform.modelconfig.dto;

import java.time.LocalDateTime;

/**
 * 模型配置回显。API Key 只返回掩码（如 sk-••••3f2a），明文永不出库。
 */
public record ModelConfigVO(
        String featureCode,
        String featureName,
        String description,
        String baseUrl,
        String modelName,
        String apiKeyMask,
        boolean apiKeyConfigured,
        boolean enabled,
        double temperature,
        boolean thinkingEnabled,
        String updatedBy,
        LocalDateTime updatedAt
) {
}
