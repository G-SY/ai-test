package com.aitest.platform.eval.entity;

/**
 * 评测任务状态机：
 * CREATED → PLANNED（已规划领域）→ RUBRIC_READY（检查点已生成）→ JUDGED（已校验完毕）
 * 任一步失败 → FAILED（保留中间产物，可从失败步重跑）。
 */
public enum EvalStatus {
    CREATED,
    PLANNED,
    RUBRIC_READY,
    JUDGED,
    FAILED;

    public boolean canPlan() {
        return this == CREATED || this == PLANNED || this == RUBRIC_READY || this == FAILED;
    }

    public boolean canAuthor() {
        return this == PLANNED || this == RUBRIC_READY || this == JUDGED || this == FAILED;
    }

    public boolean canJudge() {
        return this == RUBRIC_READY || this == JUDGED;
    }
}
