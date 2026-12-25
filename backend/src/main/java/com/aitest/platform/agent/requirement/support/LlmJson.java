package com.aitest.platform.agent.requirement.support;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 解析模型输出的 JSON（不要把模型输出直接交给 Spring AI 的 entity()）。
 * <p>
 * 模型（尤其关闭思考模式后）经常出现这些「不严格但无伤大雅」的偏差，严格反序列化会把整轮结果丢掉：
 * <ul>
 *   <li>多写了契约里没有的字段（如 suggestedFieldNote）——这里忽略未知字段；</li>
 *   <li>把本该是字符串的字段写成字符串数组（如 suggestedText: ["a","b"]）——这里自动按换行拼接；</li>
 *   <li>用 ```json 代码围栏或前后带几句解释文字——这里只截取最外层 JSON；</li>
 *   <li>把需求原文里的 tab / 换行原样塞进 JSON 字符串（CTRL-CHAR）——这里自动转义字符串内部的裸控制字符。</li>
 * </ul>
 * 真正的契约问题（必填缺失、枚举非法、锚点越界等）仍交给对应的 Validator 判定。
 */
@Component
public class LlmJson {

    private final ObjectMapper mapper;

    public LlmJson(ObjectMapper base) {
        SimpleModule module = new SimpleModule();
        module.addDeserializer(String.class, new FlexibleStringDeserializer());
        this.mapper = base.copy()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true)
                .registerModule(module);
    }

    public <T> T parse(String raw, Class<T> type) {
        String json = extractJson(raw);
        if (json == null) {
            throw new LlmJsonException("模型输出里找不到 JSON 对象");
        }
        try {
            return mapper.readValue(escapeControlCharsInStrings(json), type);
        } catch (JsonProcessingException e) {
            String detail = e.getOriginalMessage() == null ? e.getMessage() : e.getOriginalMessage();
            throw new LlmJsonException("模型输出的 JSON 无法解析：" + truncate(detail, 200));
        }
    }

    /** 去掉 ```json 围栏与前后解释文字，只留最外层 JSON。 */
    static String extractJson(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        int fence = text.indexOf("```");
        if (fence >= 0) {
            int start = text.indexOf('\n', fence);
            int end = start < 0 ? -1 : text.indexOf("```", start);
            if (start > 0 && end > start) {
                text = text.substring(start + 1, end).trim();
            }
        }
        int objectStart = text.indexOf('{');
        int arrayStart = text.indexOf('[');
        int start = objectStart < 0 ? arrayStart : (arrayStart < 0 ? objectStart : Math.min(objectStart, arrayStart));
        if (start < 0) {
            return null;
        }
        char open = text.charAt(start);
        int end = open == '{' ? text.lastIndexOf('}') : text.lastIndexOf(']');
        if (end <= start) {
            return null;
        }
        return text.substring(start, end + 1);
    }

    /**
     * 模型从需求原文摘录 sourceQuote 时，常把表格里的 tab 或换行原样塞进 JSON 字符串，
     * Jackson 严格模式会报 Illegal unquoted character ((CTRL-CHAR, code 9))；这里把字符串内部的裸控制字符转义掉。
     */
    static String escapeControlCharsInStrings(String json) {
        StringBuilder out = new StringBuilder(json.length() + 16);
        boolean inString = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (!inString) {
                if (c == '"') {
                    inString = true;
                }
                out.append(c);
                continue;
            }
            if (c == '\\') {
                out.append(c);
                if (i + 1 < json.length()) {
                    out.append(json.charAt(++i));
                }
                continue;
            }
            if (c == '"') {
                inString = false;
                out.append(c);
                continue;
            }
            switch (c) {
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    /** 字符串字段被写成数组/对象时做温和落地，避免整份结果作废。 */
    private static class FlexibleStringDeserializer extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            JsonNode node = p.readValueAsTree();
            if (node == null || node.isNull()) {
                return null;
            }
            if (node.isArray()) {
                List<String> parts = new ArrayList<>();
                node.forEach(item -> parts.add(item.isTextual() ? item.asText() : item.toString()));
                return String.join("\n", parts);
            }
            return node.isTextual() ? node.asText() : node.toString();
        }
    }

    /** 模型输出不是可解析的 JSON（调用方可回灌重试）。 */
    public static class LlmJsonException extends RuntimeException {
        public LlmJsonException(String message) {
            super(message);
        }
    }
}
