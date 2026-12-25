package com.aitest.platform.eval.dto;

/**
 * 上传文件解析结果：回填到「PRD 正文 / 候选正文」文本框，后续链路与粘贴完全一致。
 */
public record ParsedDocumentVO(
        String fileName,
        String text,
        int lineCount,
        int charCount,
        String format
) {
}
