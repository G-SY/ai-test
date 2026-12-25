package com.aitest.platform.acceptance.entity;

/**
 * 变更验收用例生成任务的状态机：
 * CREATED → POINTS_READY（验收点清单已拆出）→ CASES_READY（验收用例已生成）
 * 任一步失败 → FAILED（保留中间产物，可重跑）。
 */
public enum AcceptanceStatus {
    CREATED,
    POINTS_READY,
    CASES_READY,
    FAILED;

    /** 验收点可以随时重拆（会覆盖旧清单与验收用例）。 */
    public boolean canPlan() {
        return true;
    }

    /** 生成验收用例前必须先有验收点清单（由 Service 再校验 pointsJson 是否为空）。 */
    public boolean canAuthor() {
        return this == POINTS_READY || this == CASES_READY || this == FAILED;
    }
}
