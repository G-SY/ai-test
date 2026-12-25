package com.aitest.platform.agent.requirement.dto;

/**
 * 参与评测的文本文件（PRD 来源或候选需求），行号为一基。
 */
public record SourceFile(String path, String content) {

    public int lineCount() {
        if (content == null || content.isEmpty()) {
            return 0;
        }
        return (int) content.lines().count();
    }
}
