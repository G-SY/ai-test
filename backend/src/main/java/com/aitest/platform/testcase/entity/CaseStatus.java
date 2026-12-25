package com.aitest.platform.testcase.entity;

/**
 * 测试用例生成任务的状态机：
 * CREATED → POINTS_READY（需求点清单已拆出）→ CASES_STAGED（用例已生成，暂存待用户确认）
 * → CASES_READY（用户确认后入库，成为持久态用例）
 * 任一步失败 → FAILED（保留中间产物，可重跑）。
 */
public enum CaseStatus {
    CREATED,
    POINTS_READY,
    CASES_STAGED,
    CASES_READY,
    FAILED;

    /** 需求点可以随时重拆（会覆盖旧清单、暂存用例与已入库用例）。 */
    public boolean canPlan() {
        return true;
    }

    /** 生成用例前必须先有需求点清单（由 Service 再校验 pointsJson 是否为空）；暂存态可重新生成覆盖暂存。 */
    public boolean canAuthor() {
        return this == POINTS_READY || this == CASES_STAGED || this == CASES_READY || this == FAILED;
    }

    /** 只有暂存待确认状态才能把用例确认入库（Service 还会校验暂存 JSON 非空，兼容失败重跑前的暂存）。 */
    public boolean canConfirm() {
        return this == CASES_STAGED;
    }
}
