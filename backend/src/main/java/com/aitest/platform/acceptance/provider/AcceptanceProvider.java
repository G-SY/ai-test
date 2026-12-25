package com.aitest.platform.acceptance.provider;

import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;

/**
 * 变更验收用例生成能力提供方：LLM 与演示实现共用这一组出口，编排层不感知具体实现。
 */
public interface AcceptanceProvider {

    /** 提供方名称，写入任务用于区分「真模型」与「演示数据」。 */
    String name();

    /** 阶段 1：变更说明 / Spec → 验收点清单（AP-x）+ 模块缩写对照表。 */
    PointPlan plan(String taskTitle, String changeText);

    /** 阶段 2：验收点清单 → 验收用例。 */
    TestCaseSet cases(String taskTitle, String changeText, PointPlan plan);
}
