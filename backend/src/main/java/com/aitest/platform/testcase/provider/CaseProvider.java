package com.aitest.platform.testcase.provider;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;

/**
 * 测试用例生成能力提供方：LLM 与演示实现共用这一组出口，编排层不感知具体实现。
 */
public interface CaseProvider {

    /** 提供方名称，写入任务用于区分「真模型」与「演示数据」。 */
    String name();

    /** 阶段 1：需求文档 → 需求点清单（含模块缩写对照表）。 */
    PointPlan plan(String taskTitle, String requirementText);

    /** 阶段 2：需求点清单 → 测试用例。 */
    TestCaseSet cases(String taskTitle, String requirementText, PointPlan plan);

    /** 附加分析：需求点清单 → 模块职责摘要 + 模块间依赖拓扑（不改变任务主状态）。 */
    ModuleTopology topology(String taskTitle, PointPlan plan);
}
