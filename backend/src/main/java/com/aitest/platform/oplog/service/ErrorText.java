package com.aitest.platform.oplog.service;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * 把异常整理成两段可读文本：
 * headline = 一句话摘要（原始 message + 根因），给列表和操作记录「说明」列；
 * detail = 异常链 + 完整堆栈，给详情页展开看，排查模型/浏览器问题时不用再翻服务器日志。
 */
public final class ErrorText {

    private ErrorText() {
    }

    public static String headline(Throwable error) {
        if (error == null) {
            return "执行失败";
        }
        String message = error.getMessage();
        Throwable root = rootCause(error);
        if (root != error && root.getMessage() != null && !root.getMessage().isBlank()
                && (message == null || !message.contains(root.getMessage()))) {
            String rootText = root.getClass().getSimpleName() + ": " + root.getMessage();
            if (message == null || message.isBlank()) {
                return rootText;
            }
            return message + "（根因：" + rootText + "）";
        }
        if (message == null || message.isBlank()) {
            return error.getClass().getSimpleName();
        }
        return message;
    }

    public static String detail(Throwable error) {
        if (error == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (depth > 0) {
                sb.append("Caused by: ");
            }
            sb.append(current.getClass().getName()).append(": ")
                    .append(current.getMessage() == null ? "(no message)" : current.getMessage())
                    .append("\n");
            Throwable next = current.getCause();
            current = (next == current) ? null : next;
            depth++;
        }
        sb.append("\n--- 堆栈 ---\n");
        StringWriter out = new StringWriter();
        error.printStackTrace(new PrintWriter(out));
        sb.append(out);
        return sb.toString();
    }

    private static Throwable rootCause(Throwable error) {
        Throwable current = error;
        for (int i = 0; i < 12; i++) {
            Throwable next = current.getCause();
            if (next == null || next == current) {
                break;
            }
            current = next;
        }
        return current;
    }
}
