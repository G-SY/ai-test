package com.aitest.platform.modelconfig.dto;

/**
 * 连通性测试结果。失败不抛异常，直接把可读原因回给页面。
 */
public record ModelTestResultVO(
        boolean ok,
        String message,
        long latencyMs,
        String reply
) {
}
