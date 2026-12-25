package com.aitest.platform.testrun.dto;

import java.util.List;

/** 交给执行提供方的上下文（任务级，不含数据库对象）。 */
public record RunContext(
        Long taskId,
        String targetUrl,
        List<RunCase> cases,
        String assetsPath,
        boolean allowIrreversible,
        String loginAccount,
        String loginPassword,
        String screenshotDir) {
}
