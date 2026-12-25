package com.aitest.platform.acceptance.dto;

import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.oplog.dto.OperationLogVO;

import java.util.List;

/**
 * 任务详情：变更说明原文 + 验收点清单（modules / points，编号 AP-x）+ 验收用例。
 */
public record AcceptanceTaskDetailVO(
        AcceptanceTaskVO task,
        String changeText,
        List<PointPlan.ModuleLegend> modules,
        List<PointPlan.Point> points,
        List<TestCaseSet.Case> cases,
        List<OperationLogVO> logs) {
}
