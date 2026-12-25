package com.aitest.platform.agent.testcase.contract;

import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TestCaseValidatorTest {

    private final TestCaseValidator validator = new TestCaseValidator();

    private PointPlan plan() {
        return new PointPlan(
                List.of(
                        new PointPlan.ModuleLegend("登录", "LOGIN"),
                        new PointPlan.ModuleLegend("订单", "ORDER")),
                List.of(
                        new PointPlan.Point("RP-1", "登录", "正确账号密码登录进入首页", "用户输入正确的账号和密码，点击登录后进入系统首页"),
                        new PointPlan.Point("RP-2", "订单", "订单列表支持按状态筛选", "订单列表页提供状态下拉框可筛选")));
    }

    private TestCaseSet.Case validCase(String id, String pointId, String title) {
        return new TestCaseSet.Case(
                id, pointId, "登录", title, "P0",
                "已打开登录页，账号 admin 已注册",
                List.of("在「用户名」输入框输入 admin", "点击「登录」按钮"),
                "页面跳转到首页，右上角显示用户名 admin",
                false);
    }

    @Test
    void acceptsWellFormedPlanAndCases() {
        PointPlan plan = plan();
        assertThat(validator.validatePoints(plan)).isEmpty();

        TestCaseSet set = new TestCaseSet(List.of(
                validCase("TC-LOGIN-001", "RP-1", "正确账号密码登录进入首页"),
                new TestCaseSet.Case(
                        "TC-ORDER-001", "RP-2", "订单", "订单列表按状态筛选只显示匹配订单", "P1",
                        "已登录，处于订单列表页且存在 3 条不同状态的订单",
                        List.of("点击「状态」下拉框", "选择「已完成」", "点击「查询」按钮"),
                        "列表仅显示已完成的订单，页面出现筛选条件文案",
                        false)));
        assertThat(validator.validateCases(set, plan)).isEmpty();
    }

    @Test
    void rejectsBrokenPointPlan() {
        PointPlan broken = new PointPlan(
                List.of(
                        new PointPlan.ModuleLegend("登录", "LOGIN"),
                        new PointPlan.ModuleLegend("注册", "LOGIN")),
                List.of(new PointPlan.Point("P-1", "不存在的模块", "", "")));

        List<String> errors = validator.validatePoints(broken);
        assertThat(errors).anyMatch(e -> e.contains("模块缩写重复"));
        assertThat(errors).anyMatch(e -> e.contains("需形如 RP-1"));
        assertThat(errors).anyMatch(e -> e.contains("必须是 modules 对照表里的模块名"));
        assertThat(errors).anyMatch(e -> e.contains("缺少 summary"));
        assertThat(errors).anyMatch(e -> e.contains("缺少 sourceQuote"));
    }

    @Test
    void rejectsBadIdsAndUnknownPoint() {
        PointPlan plan = plan();
        List<TestCaseSet.Case> cases = List.of(
                validCase("TC-LOGIN-1", "RP-1", "编号缺位"),
                validCase("TC-LOGIN-001", "RP-9", "正确账号密码登录进入首页"));

        List<String> errors = validator.validateCases(new TestCaseSet(cases), plan);
        assertThat(errors).anyMatch(e -> e.contains("需形如 TC-LOGIN-001"));
        assertThat(errors).anyMatch(e -> e.contains("pointId 必须是清单里的编号"));
    }

    @Test
    void rejectsBlankColumnsBadPriorityAndVagueExpected() {
        TestCaseSet.Case blank = new TestCaseSet.Case(
                "TC-LOGIN-001", "RP-1", "登录", "标题一", "P3",
                "", List.of(), "操作成功", false);
        TestCaseSet.Case vague = new TestCaseSet.Case(
                "TC-LOGIN-002", "RP-1", "登录", "标题二", "P1",
                "已打开登录页", List.of("点击「登录」按钮", "输入账号"), "提交成功", false);

        List<String> errors = validator.validateCases(new TestCaseSet(List.of(blank, vague)), plan());
        assertThat(errors).anyMatch(e -> e.contains("priority 只能是 P0 / P1 / P2"));
        assertThat(errors).anyMatch(e -> e.contains("缺少前置"));
        assertThat(errors).anyMatch(e -> e.contains("没有步骤"));
        assertThat(errors).anyMatch(e -> e.contains("期望含模糊词「操作成功」"));
        assertThat(errors).anyMatch(e -> e.contains("期望含模糊词「提交成功」"));
    }

    @Test
    void rejectsStepWithoutVerbAndDuplicateIdTitle() {
        TestCaseSet.Case noVerb = new TestCaseSet.Case(
                "TC-LOGIN-001", "RP-1", "登录", "验证账号密码登录跳转首页", "P0",
                "已打开登录页", List.of("账号密码 → 提交"), "页面跳转到首页并显示用户名", false);
        TestCaseSet.Case dupA = validCase("TC-LOGIN-002", "RP-1", "验证账号密码登录跳转首页");
        TestCaseSet.Case dupB = validCase("TC-LOGIN-002", "RP-1", "验证账号密码登录跳转到首页");

        List<String> errors = validator.validateCases(new TestCaseSet(List.of(noVerb, dupA, dupB)), plan());
        assertThat(errors).anyMatch(e -> e.contains("没有动作动词"));
        assertThat(errors).anyMatch(e -> e.contains("编号重复：TC-LOGIN-002"));
        assertThat(errors).anyMatch(e -> e.contains("标题相似度"));
        assertThat(errors).anyMatch(e -> e.contains("「验证账号密码登录跳转首页」"));
    }

    @Test
    void handlesInferredFlagAndPrefix() {
        TestCaseSet.Case inferred = new TestCaseSet.Case(
                "TC-LOGIN-001", "RP-1", null, "跨天自动重置额度", "P2",
                "已登录", List.of("点击「刷新」按钮"), "页面显示重置后的额度文案", true);
        TestCaseSet.Case withPrefix = inferred.withModule("登录").withInferredPrefix();

        assertThat(withPrefix.inferredFlag()).isTrue();
        assertThat(withPrefix.title()).startsWith("【推断】");
        assertThat(withPrefix.module()).isEqualTo("登录");
        assertThat(inferred.withInferredPrefix().title()).startsWith("【推断】");
        assertThat(validCase("TC-LOGIN-002", "RP-1", "正确账号密码登录进入首页").withInferredPrefix().title())
                .doesNotStartWith("【推断】");
    }

    @Test
    void acceptancePointsUseApPrefixAndAcceptanceWording() {
        PointPlan plan = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN")),
                List.of(new PointPlan.Point("AP-1", "登录", "60 秒内不可重复发送验证码", "60 秒内再次点击发送按钮无响应")));
        assertThat(validator.validatePoints(plan, "AP", "验收点")).isEmpty();

        // 同一份清单按需求点（RP）校验必须报错，说明前缀参数确实生效
        List<String> wrongPrefix = validator.validatePoints(plan, "RP", "需求点");
        assertThat(wrongPrefix).anyMatch(e -> e.contains("需形如 RP-1 / RP-2"));

        // 措辞也随 noun 变化：验收点缺 summary 时报的是「一句话验收点」
        PointPlan blankSummary = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN")),
                List.of(new PointPlan.Point("AP-1", "登录", "", "60 秒内再次点击发送按钮无响应")));
        assertThat(validator.validatePoints(blankSummary, "AP", "验收点"))
                .anyMatch(e -> e.contains("缺少 summary（一句话验收点）"));

        // 验收点编号被用例引用时应通过整体校验
        TestCaseSet.Case c = new TestCaseSet.Case(
                "TC-LOGIN-001", "AP-1", "登录", "60 秒内再次点击发送验证码按钮无响应", "P0",
                "已打开登录页并已点击发送验证码",
                List.of("在「手机号」输入框输入 13800000000", "60 秒内再次点击「发送验证码」按钮"),
                "按钮保持禁用状态，验证码不重新发送，页面显示 60 秒倒计时文案",
                false);
        assertThat(validator.validateCases(new TestCaseSet(List.of(c)), plan)).isEmpty();
    }

    @Test
    void vagueWordAndSimilarityFollowSkillScript() {
        assertThat(TestCaseValidator.vagueWord("页面显示正常")).isEqualTo("显示正常");
        assertThat(TestCaseValidator.vagueWord("登录成功")).isEqualTo("成功");
        assertThat(TestCaseValidator.vagueWord("登录成功，页面跳转到首页")).isNull();
        assertThat(TestCaseValidator.vagueWord("列表出现一条记录")).isNull();

        assertThat(TestCaseValidator.titleSimilarity("验证账号密码登录跳转首页", "验证账号密码登录跳转到首页"))
                .isGreaterThanOrEqualTo(0.6);
        assertThat(TestCaseValidator.titleSimilarity("正确账号密码登录进入首页", "无权限角色看不到新增按钮"))
                .isLessThan(0.3);

        // 错误条数超过上限时截断，避免回灌 prompt 过长
        List<TestCaseSet.Case> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            many.add(new TestCaseSet.Case("bad" + i, "RP-1", null, "", "P9", "", List.of(),
                    "操作成功", false));
        }
        List<String> errors = validator.validateCases(new TestCaseSet(many), plan());
        assertThat(errors).hasSize(TestCaseValidator.MAX_ERRORS + 1);
        assertThat(errors.get(errors.size() - 1)).contains("另有");
    }
}
