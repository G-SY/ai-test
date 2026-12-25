package com.aitest.platform.eval.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.eval.dto.ParsedDocumentVO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上传解析的纯文本路径（docx / pdf 解析依赖真实文件，已在接口层验证）。
 */
class DocumentTextExtractorTest {

    private final DocumentTextExtractor extractor = new DocumentTextExtractor();

    @Test
    void readsMarkdownAndNormalizesLineEndings() {
        String raw = "\uFEFF# 标题\r\n\r\n\r\n\r\n正文行  \r\n";
        ParsedDocumentVO doc = extractor.extract(new MockMultipartFile(
                "file", "上传路径/spec.md", "text/markdown", raw.getBytes(StandardCharsets.UTF_8)));

        assertEquals("spec.md", doc.fileName());
        assertEquals("md", doc.format());
        assertEquals("# 标题\n\n正文行", doc.text());
        assertEquals(3, doc.lineCount());
    }

    @Test
    void rejectsUnsupportedExtension() {
        BusinessException e = assertThrows(BusinessException.class, () -> extractor.extract(
                new MockMultipartFile("file", "prd.xlsx", null, "x".getBytes(StandardCharsets.UTF_8))));
        assertTrue(e.getMessage().contains("不支持的文件类型"));
    }

    @Test
    void rejectsEmptyFile() {
        BusinessException e = assertThrows(BusinessException.class, () -> extractor.extract(
                new MockMultipartFile("file", "empty.md", null, new byte[0])));
        assertTrue(e.getMessage().contains("请选择要上传的文件"));
    }
}
