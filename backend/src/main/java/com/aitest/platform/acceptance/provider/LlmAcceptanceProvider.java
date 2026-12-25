package com.aitest.platform.acceptance.provider;

import com.aitest.platform.agent.acceptance.service.AcceptanceWriterAgent;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import org.springframework.stereotype.Component;

/**
 * 真实模型提供方：包装 AcceptanceWriterAgent（验收点清单 → 按模块并行写验收用例，含契约校验回灌）。
 * <p>
 * 模型连接信息来自「系统管理 → 模型配置」中「变更验收用例」这一项；没配置或没启用时，
 * Agent 取客户端会抛出指向配置页的中文报错，绝不静默降级成演示数据。
 */
@Component
public class LlmAcceptanceProvider implements AcceptanceProvider {

    private final AcceptanceWriterAgent writerAgent;

    public LlmAcceptanceProvider(AcceptanceWriterAgent writerAgent) {
        this.writerAgent = writerAgent;
    }

    @Override
    public String name() {
        return "LLM";
    }

    @Override
    public PointPlan plan(String taskTitle, String changeText) {
        return writerAgent.plan(taskTitle, changeText);
    }

    @Override
    public TestCaseSet cases(String taskTitle, String changeText, PointPlan plan) {
        return writerAgent.cases(taskTitle, changeText, plan);
    }
}
