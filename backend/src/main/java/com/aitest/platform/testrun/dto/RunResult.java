package com.aitest.platform.testrun.dto;

/**
 * 一条用例的执行结果。conclusion 只能是「通过 / 失败 / 阻塞」；
 * 失败必须带实际结果与证据，阻塞必须写清原因（check_report.py 的硬性要求）。
 */
public record RunResult(
        String id,
        String title,
        String priority,
        String conclusion,
        String actual,
        String evidence,
        String screenshotPath) {
}
