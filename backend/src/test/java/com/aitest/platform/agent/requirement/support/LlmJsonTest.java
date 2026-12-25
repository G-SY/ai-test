package com.aitest.platform.agent.requirement.support;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 模型输出的容错解析：围栏、未知字段、字符串字段被写成数组都不能让整轮结果作废。
 */
class LlmJsonTest {

    private final LlmJson llmJson = new LlmJson(new com.fasterxml.jackson.databind.ObjectMapper());

    record Sample(String domainId, String verdict, Nested nested) {
        record Nested(String note) {
        }
    }

    @Test
    void ignoresUnknownFieldsAndStripsCodeFence() {
        String raw = "以下是审计结果：\n```json\n"
                + "{\"domainId\":\"d1\",\"verdict\":\"REVISE\",\"extra\":123,"
                + "\"nested\":{\"note\":\"ok\",\"unknown\":true}}\n```\n请参考。";
        Sample sample = llmJson.parse(raw, Sample.class);
        assertEquals("d1", sample.domainId());
        assertEquals("REVISE", sample.verdict());
        assertEquals("ok", sample.nested().note());
    }

    @Test
    void joinsArrayIntoStringField() {
        String raw = "{\"domainId\":\"d1\",\"verdict\":\"REVISE\","
                + "\"nested\":{\"note\":[\"第一行\",\"第二行\"]}}";
        Sample sample = llmJson.parse(raw, Sample.class);
        assertEquals("第一行\n第二行", sample.nested().note());
    }

    @Test
    void reportsUnparseableOrMissingJson() {
        assertThrows(LlmJson.LlmJsonException.class, () -> llmJson.parse("不是 JSON", Sample.class));
        assertThrows(LlmJson.LlmJsonException.class, () -> llmJson.parse("{\"domainId\":}", Sample.class));
    }

    @Test
    void escapesRawControlCharsInsideStrings() {
        String raw = "{\"domainId\":\"d1\",\"verdict\":\"REVISE\",\"nested\":{\"note\":\"第一列\t第二列\n换行\\n已是转义\"}}";
        Sample sample = llmJson.parse(raw, Sample.class);
        assertEquals("第一列\t第二列\n换行\n已是转义", sample.nested().note());
    }

    @Test
    void extractsJsonWrappedInProse() {
        assertEquals("{\"a\":1}", LlmJson.extractJson("说明 {\"a\":1} 结束"));
        assertNull(LlmJson.extractJson(null));
    }
}
