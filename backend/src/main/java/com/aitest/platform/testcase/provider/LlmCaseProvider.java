package com.aitest.platform.testcase.provider;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.agent.testcase.service.TestCaseWriterAgent;
import org.springframework.stereotype.Component;

/**
 * 真实模型提供方：包装 TestCaseWriterAgent（需求点清单 → 按模块并行写用例，含契约校验回灌）。
 * <p>
 * 模型连接信息来自「系统管理 → 模型配置」中「测试用例生成」这一项；没配置或没启用时，
 * Agent 取客户端会抛出指向配置页的中文报错，绝不静默降级成演示数据。
 */
@Component
public class LlmCaseProvider implements CaseProvider {

    private final TestCaseWriterAgent writerAgent;

    public LlmCaseProvider(TestCaseWriterAgent writerAgent) {
        this.writerAgent = writerAgent;
    }

    @Override
    public String name() {
        return "LLM";
    }

    @Override
    public PointPlan plan(String taskTitle, String requirementText) {
        return writerAgent.plan(taskTitle, requirementText);
    }

    @Override
    public TestCaseSet cases(String taskTitle, String requirementText, PointPlan plan) {
        return writerAgent.cases(taskTitle, requirementText, plan);
    }

    @Override
    public ModuleTopology topology(String taskTitle, PointPlan plan) {
        return writerAgent.topology(taskTitle, plan);
    }
}
