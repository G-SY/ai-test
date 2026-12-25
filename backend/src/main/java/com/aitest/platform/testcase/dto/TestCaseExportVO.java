package com.aitest.platform.testcase.dto;

/**
 * 导出结果：cases.md 的文件名与正文（与 test-case-writer skill 的 6 列用例表契约一致）。
 */
public record TestCaseExportVO(String fileName, String content) {
}
