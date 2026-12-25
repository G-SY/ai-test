package com.aitest.platform.testcase.dto;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.oplog.dto.OperationLogVO;

import java.util.List;

/**
 * 任务详情：需求原文 + 需求点清单（modules / points）+ 已入库测试用例 + 暂存待确认用例 + 模块依赖拓扑。
 * cases 只放用户确认后入库的持久态用例；stagedCases 放生成后尚未确认的暂存用例（页面预览用）。
 * 未生成阶段直接返回空数组，页面无需判空。
 */
public record TestCaseTaskDetailVO(
        TestCaseTaskVO task,
        String requirementText,
        List<PointPlan.ModuleLegend> modules,
        List<PointPlan.Point> points,
        List<TestCaseSet.Case> cases,
        List<TestCaseSet.Case> stagedCases,
        ModuleTopology topology,
        List<OperationLogVO> logs) {
}
