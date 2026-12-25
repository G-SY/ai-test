package com.aitest.platform.eval.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.eval.dto.ParsedDocumentVO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 把上传的 PRD 文件解析成纯文本，后续走和「粘贴正文」完全相同的链路。
 * <p>
 * 支持：.md / .markdown / .txt（按 UTF-8 文本读）、.docx（段落 + 表格按行还原，表格单元格用 " | " 分隔）、
 * .pdf（按版面顺序抽文本）。行号即锚点，所以这里不做任何重排，只统一换行符与去掉 BOM。
 */
@Service
public class DocumentTextExtractor {

    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final Set<String> TEXT_EXTENSIONS = Set.of("md", "markdown", "txt", "text");

    public ParsedDocumentVO extract(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请选择要上传的文件");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "文件过大，最大支持 20MB");
        }
        String fileName = sanitizeFileName(file.getOriginalFilename());
        String extension = extensionOf(fileName);
        String text;
        try {
            byte[] bytes = file.getBytes();
            text = switch (extension) {
                case "md", "markdown", "txt", "text" -> readText(bytes);
                case "docx" -> readDocx(bytes);
                case "pdf" -> readPdf(bytes);
                default -> throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "不支持的文件类型：." + extension + "（支持 .md / .txt / .docx / .pdf）");
            };
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "文件解析失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "文件里没有解析到文字，请确认内容不是扫描图片或空文档");
        }
        int lines = (int) normalized.lines().count();
        return new ParsedDocumentVO(fileName, normalized, lines, normalized.length(), extension);
    }

    private String readText(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private String readDocx(byte[] bytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    sb.append(paragraph.getText()).append('\n');
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        String line = row.getTableCells().stream()
                                .map(DocumentTextExtractor::cellText)
                                .collect(Collectors.joining(" | "));
                        sb.append(line).append('\n');
                    }
                    sb.append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static String cellText(XWPFTableCell cell) {
        String text = cell.getText();
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s*\\n\\s*", " ").trim();
    }

    private String readPdf(byte[] bytes) throws Exception {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        }
    }

    /** 统一换行符、去掉 BOM、压掉行尾空白与多余空行（锚点行号以归一化后的文本为准）。 */
    private String normalize(String text) {
        if (text == null) {
            return "";
        }
        String value = text;
        if (!value.isEmpty() && value.charAt(0) == '\uFEFF') {
            value = value.substring(1);
        }
        value = value.replace("\r\n", "\n").replace('\r', '\n');
        value = value.lines().map(String::stripTrailing).collect(Collectors.joining("\n"));
        value = value.replaceAll("\\n{3,}", "\n\n");
        return value.strip();
    }

    private String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "upload.md";
        }
        String name = original.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.trim();
        return name.length() <= 200 ? name : name.substring(name.length() - 200);
    }

    private String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "无法识别文件类型（缺少扩展名），支持 .md / .txt / .docx / .pdf");
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
