package com.aitest.platform.modelconfig.service;

/**
 * 一次模型调用所需的连接信息快照。
 * <p>
 * thinkingEnabled：是否允许模型「深度思考」。DeepSeek V4.x 默认开启思考模式（effort=high），
 * 一个请求要多花几十秒到几分钟；关闭后（请求体带 thinking.type=disabled）生成速度通常快数倍，
 * 质量略有下降。由管理员在「模型配置」页自行取舍。
 */
public record ModelSettings(String baseUrl, String modelName, String apiKey,
                            double temperature, boolean thinkingEnabled) {
}
