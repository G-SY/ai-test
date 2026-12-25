package com.aitest.platform.agent.requirement.support;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 超长需求 / 变更说明的分段切分（确定性、无模型调用）。
 * <p>
 * 目的：20 万字的需求一次性丢给模型拆需求点，模型输出会被 max_tokens 截断成半截 JSON（Unexpected end-of-input）。
 * 这里按 markdown 标题把原文切成若干段（每段不超过 maxChars），既不丢原文，也尽量让一段对应一个业务章节；
 * 没有标题或单节过长时按行/段落硬切。切出的 chunk.content 是原文的连续子串，顺序拼接即原文（只做了换行归一化）。
 */
public final class RequirementSplitter {

    private static final Pattern HEADING = Pattern.compile("^(#{1,4})\\s+(.+?)\\s*#*\\s*$");

    private RequirementSplitter() {
    }

    /** 一段需求原文；index 从 0 开始，number() = index + 1。 */
    public record Chunk(int index, String title, String content) {
        public int number() {
            return index + 1;
        }
    }

    public static List<Chunk> split(String text, int maxChars) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        if (!normalized.endsWith("\n")) {
            normalized = normalized + "\n";
        }
        int limit = Math.max(500, maxChars);
        List<Chunk> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        String currentTitle = null;
        int seq = 0;
        for (Piece piece : pieces(normalized, limit)) {
            boolean mustStartNew = current.length() > 0 && current.length() + piece.content().length() > limit;
            if (mustStartNew) {
                chunks.add(new Chunk(seq, currentTitle == null ? "片段 " + (seq + 1) : currentTitle, current.toString()));
                seq++;
                current.setLength(0);
                currentTitle = null;
            }
            if (currentTitle == null) {
                currentTitle = piece.title();
            }
            current.append(piece.content());
        }
        if (current.length() > 0) {
            chunks.add(new Chunk(seq, currentTitle == null ? "片段 " + (seq + 1) : currentTitle, current.toString()));
        }
        return chunks;
    }

    // ------------------------------------------------------------------ 内部

    private record Piece(String title, String content) {
    }

    private record Section(String title, String content) {
    }

    /** 先按标题切节，超长节再按行切片，最后按 limit 把相邻小节/切片打包成不超过 limit 的片段。 */
    private static List<Piece> pieces(String text, int limit) {
        List<Piece> out = new ArrayList<>();
        for (Section section : sections(text)) {
            if (section.content().length() <= limit) {
                out.add(new Piece(section.title(), section.content()));
                continue;
            }
            List<String> slices = slice(section.content(), limit);
            for (int i = 0; i < slices.size(); i++) {
                String title = i == 0 ? section.title() : section.title() + "（续 " + (i + 1) + "）";
                out.add(new Piece(title, slices.get(i)));
            }
        }
        return out;
    }

    private static List<Section> sections(String text) {
        List<Section> out = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        String title = null;
        for (String line : text.split("(?<=\\n)")) {
            Matcher matcher = HEADING.matcher(line.stripTrailing());
            if (matcher.matches()) {
                if (body.length() > 0 && !body.toString().isBlank()) {
                    out.add(new Section(title == null ? "（前言）" : title, body.toString()));
                }
                body.setLength(0);
                title = matcher.group(2).trim();
            }
            body.append(line);
        }
        if (body.length() > 0 && !body.toString().isBlank()) {
            out.add(new Section(title == null ? "（前言）" : title, body.toString()));
        }
        return out;
    }

    /** 按行切片，保证每片 <= limit；单行超长时硬切。结果按顺序拼接等于原文。 */
    private static List<String> slice(String content, int limit) {
        List<String> pieces = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        for (String line : content.split("(?<=\\n)")) {
            if (line.isEmpty()) {
                continue;
            }
            if (line.length() > limit) {
                int pos = 0;
                if (buf.length() > 0) {
                    int room = limit - buf.length();
                    buf.append(line, 0, room);
                    pieces.add(buf.toString());
                    buf.setLength(0);
                    pos = room;
                }
                while (pos < line.length()) {
                    int end = Math.min(line.length(), pos + limit);
                    pieces.add(line.substring(pos, end));
                    pos = end;
                }
                continue;
            }
            if (buf.length() > 0 && buf.length() + line.length() > limit) {
                pieces.add(buf.toString());
                buf.setLength(0);
            }
            buf.append(line);
        }
        if (buf.length() > 0) {
            pieces.add(buf.toString());
        }
        return pieces;
    }
}
