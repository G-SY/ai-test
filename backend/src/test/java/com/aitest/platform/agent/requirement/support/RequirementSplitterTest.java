package com.aitest.platform.agent.requirement.support;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequirementSplitterTest {

    @Test
    void shortTextWithoutHeadingsSplitsByLine() {
        String text = "第一段需求说明：用户可以登录系统并看到工作台。\n".repeat(60);
        List<RequirementSplitter.Chunk> chunks = RequirementSplitter.split(text, 500);
        assertTrue(chunks.size() >= 2, "无标题长文本应按行切开");
        for (RequirementSplitter.Chunk chunk : chunks) {
            assertTrue(chunk.content().length() <= 500, "每段不超过上限：" + chunk.content().length());
        }
        assertEquals(0, chunks.get(0).index());
        assertEquals(1, chunks.get(0).number());
        assertTrue(chunks.get(0).title() != null && !chunks.get(0).title().isBlank());
    }

    @Test
    void keepsSmallSectionsTogetherAndTitlesFromFirstHeading() {
        StringBuilder sb = new StringBuilder();
        for (String name : List.of("登录模块", "订单模块", "报表模块")) {
            sb.append("## ").append(name).append("\n");
            sb.append("这是").append(name).append("的说明行。".repeat(70)).append("\n\n");
        }
        String text = sb.toString();
        List<RequirementSplitter.Chunk> chunks = RequirementSplitter.split(text, 900);
        assertEquals(2, chunks.size());
        assertTrue(chunks.get(0).title().contains("登录模块"));
        assertTrue(chunks.get(0).content().contains("登录模块"));
        assertTrue(chunks.get(0).content().contains("订单模块"));
        assertFalse(chunks.get(0).content().contains("报表模块"));
        assertTrue(chunks.get(1).title().contains("报表模块"));
        assertTrue(chunks.get(1).content().contains("报表模块"));
        for (RequirementSplitter.Chunk chunk : chunks) {
            assertTrue(chunk.content().length() <= 900);
        }
    }

    @Test
    void oversizedSectionIsSlicedWithContinuationTitles() {
        String body = "需求明细行：功能点描述内容重复填充用于超过上限。\n".repeat(80);
        String text = "# 一、总述\n" + body;
        List<RequirementSplitter.Chunk> chunks = RequirementSplitter.split(text, 600);
        assertTrue(chunks.size() >= 3);
        assertTrue(chunks.get(0).title().contains("总述"));
        assertTrue(chunks.get(1).title().contains("续 2"));
        for (RequirementSplitter.Chunk chunk : chunks) {
            assertTrue(chunk.content().length() <= 600, "超长单节切片后仍不超过上限：" + chunk.content().length());
        }
    }

    @Test
    void oversizedSingleLineIsHardCut() {
        String text = "## 单行\n" + "字".repeat(1300) + "\n";
        List<RequirementSplitter.Chunk> chunks = RequirementSplitter.split(text, 500);
        assertEquals(3, chunks.size());
        for (RequirementSplitter.Chunk chunk : chunks) {
            assertTrue(chunk.content().length() <= 500);
        }
    }

    @Test
    void concatenatingChunksKeepsAllContentInOrder() {
        String text = "# A\n" + "行一行一\n".repeat(100) + "## B\n" + "行二行二\n".repeat(100) + "尾巴无换行";
        List<RequirementSplitter.Chunk> chunks = RequirementSplitter.split(text, 500);
        String joined = chunks.stream().map(RequirementSplitter.Chunk::content).collect(Collectors.joining());
        assertEquals(text.replaceAll("\\s+", ""), joined.replaceAll("\\s+", ""));
    }

    @Test
    void blankTextReturnsEmptyList() {
        assertTrue(RequirementSplitter.split("  \n ", 500).isEmpty());
        assertTrue(RequirementSplitter.split(null, 500).isEmpty());
    }
}
