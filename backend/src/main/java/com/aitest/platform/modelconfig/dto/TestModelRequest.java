package com.aitest.platform.modelconfig.dto;

/**
 * 测试连通：字段留空时使用已保存的配置（这样只改地址/模型、不重填 key 也能先测）。
 */
public record TestModelRequest(
        String baseUrl,
        String modelName,
        String apiKey
) {
}
