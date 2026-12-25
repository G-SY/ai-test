package com.aitest.platform.testrun.provider;

import com.aitest.platform.testrun.dto.RunContext;
import com.aitest.platform.testrun.dto.RunResult;

import java.util.List;

/**
 * 用例执行提供方：给一批用例 + 被测地址，逐条返回「通过 / 失败 / 阻塞」与证据。
 * 约定：返回结果与 cases 一一对应、顺序一致，每条都必须有结论。
 */
public interface RunProvider {

    String name();

    List<RunResult> run(RunContext context);
}
