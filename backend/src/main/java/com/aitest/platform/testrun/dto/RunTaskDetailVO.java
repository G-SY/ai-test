package com.aitest.platform.testrun.dto;

import com.aitest.platform.oplog.dto.OperationLogVO;

import java.util.List;

/** 任务详情：用例（解析自 cases.md）+ 每条结果 + 报告原文。 */
public record RunTaskDetailVO(
        RunTaskVO task,
        List<RunCase> cases,
        List<RunResult> results,
        String assetsPath,
        boolean allowIrreversible,
        String reportMarkdown,
        List<OperationLogVO> logs) {
}
