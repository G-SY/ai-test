package com.aitest.platform.agent.testcase.service;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TestCaseWriterAgentTest {

    @Test
    void rewritesUnlistedStepVerbsButKeepsSeparatorsAndMeaning() {
        List<String> steps = List.of(
                "打开授信申请页面 → 填写其余必填项",
                "点击提交按钮 -> 观察提示文案；录入客户名称",
                "查看列表并等待刷新");
        assertEquals(List.of(
                        "打开授信申请页面 → 输入其余必填项",
                        "点击提交按钮 -> 观察提示文案；输入客户名称",
                        "查看列表并等待刷新"),
                TestCaseWriterAgent.fixStepVerbs(steps));
    }

    @Test
    void rewritesVagueExpectedIntoObservableResult() {
        List<String> expected = List.of(
                "列表展示 0 条记录无异常",
                "页面提示提交成功",
                "点击后功能正常",
                "页面跳转到首页，登录成功",
                "输入框清空后显示正常");
        List<String> fixed = expected.stream().map(TestCaseWriterAgent::fixVagueExpected).toList();
        for (String value : fixed) {
            org.junit.jupiter.api.Assertions.assertNull(
                    com.aitest.platform.agent.testcase.contract.TestCaseValidator.vagueWord(value), value);
        }
        // 带可观察结果（页面/跳转）的「登录成功」本来就放过，不改写
        assertEquals("页面跳转到首页，登录成功", fixed.get(3));
    }

    @Test
    void rescuesStubbornSentencesWithoutListedVerb() {
        List<String> steps = List.of(
                "将房产抵押 Sheet 第 3 行「权属人名称」保持为空",
                "断开当前 WebSocket 长连接",
                "在业务页面触发一条实时业务消息发送",
                "其余必填项");
        assertEquals(List.of(
                        "观察房产抵押 Sheet 第 3 行「权属人名称」为空",
                        "关闭当前 WebSocket 长连接",
                        "在业务页面点击一条实时业务消息发送",
                        "查看：其余必填项"),
                TestCaseWriterAgent.fixStepVerbs(steps));
    }

    @Test
    void leavesStepsWithAllowedVerbUntouchedAndNullSafe() {
        assertEquals(List.of("点击「填写」按钮查看表单"), TestCaseWriterAgent.fixStepVerbs(List.of("点击「填写」按钮查看表单")));
        List<String> withNull = Arrays.asList(null, "录入金额", "录入金额并查看合计");
        assertEquals(Arrays.asList(null, "输入金额", "录入金额并查看合计"), TestCaseWriterAgent.fixStepVerbs(withNull));
    }
}
