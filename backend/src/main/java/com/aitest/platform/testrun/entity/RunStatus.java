package com.aitest.platform.testrun.entity;

/**
 * 用例执行任务的状态机：CREATED → REPORT_READY（执行完成并生成报告），
 * 执行出错落 FAILED（保留原因，可重跑）。
 */
public enum RunStatus {
    CREATED,
    REPORT_READY,
    FAILED
}
