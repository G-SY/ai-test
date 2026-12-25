package com.aitest.platform.agent.requirement.dto;

/**
 * 来源/证据锚点：文件名 + 一基行号区间。
 */
public record Anchor(String file, int start, int end) {
}
