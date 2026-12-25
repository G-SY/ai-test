package com.aitest.platform.agent.requirement.prompt;

import com.aitest.platform.agent.requirement.dto.SourceFile;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 把文件渲染成带一基行号的正文，模型才能准确给出 文件:行号 锚点。
 */
public final class DocumentRenderer {

    private DocumentRenderer() {
    }

    public static String sourceList(List<SourceFile> files) {
        return files.stream()
                .map(f -> "- " + f.path() + "（共 " + f.lineCount() + " 行）")
                .collect(Collectors.joining("\n"));
    }

    public static String numbered(List<SourceFile> files) {
        return files.stream().map(DocumentRenderer::numbered).collect(Collectors.joining("\n\n"));
    }

    public static String numbered(SourceFile file) {
        StringBuilder sb = new StringBuilder();
        sb.append("### 文件：").append(file.path()).append("（共 ").append(file.lineCount()).append(" 行）\n");
        sb.append("```text\n");
        String[] lines = file.content() == null ? new String[0] : file.content().split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            sb.append(i + 1).append(": ").append(lines[i]).append('\n');
        }
        sb.append("```\n");
        return sb.toString();
    }
}
