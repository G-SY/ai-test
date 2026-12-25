package com.aitest.platform.agent.testcase.support;

import com.aitest.platform.agent.testcase.contract.TestCaseValidator;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanMergerTest {

    private final TestCaseValidator validator = new TestCaseValidator();

    @Test
    void renumbersGloballyAndDedupesSameModuleSummary() {
        PointPlan part1 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN")),
                List.of(
                        new PointPlan.Point("RP-1", "登录", "手机号加密码登录进入工作台", "用户输入手机号和密码登录"),
                        new PointPlan.Point("RP-2", "登录", "密码错误给出提示", "密码错误时提示")));
        PointPlan part2 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN"),
                        new PointPlan.ModuleLegend("订单", "ORDER")),
                List.of(
                        new PointPlan.Point("RP-1", "登录", "手机号加密码 登录进入工作台", "用户输入手机号和密码登录"),
                        new PointPlan.Point("RP-2", "订单", "提交订单生成订单号", "提交订单后生成唯一订单号")));

        PointPlan merged = PlanMerger.merge(List.of(part1, part2), "RP");

        assertEquals(2, merged.modules().size());
        assertEquals("LOGIN", merged.abbrOf("登录"));
        assertEquals("ORDER", merged.abbrOf("订单"));
        assertEquals(List.of("RP-1", "RP-2", "RP-3"),
                merged.points().stream().map(PointPlan.Point::id).toList());
        assertEquals(3, merged.points().size());
        assertTrue(validator.validatePoints(merged).isEmpty());
    }

    @Test
    void resolvesAbbrConflictsAcrossChunks() {
        PointPlan part1 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "SYS")),
                List.of(new PointPlan.Point("RP-1", "登录", "登录成功进入工作台", "登录成功后进入工作台")));
        PointPlan part2 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("系统设置", "SYS")),
                List.of(new PointPlan.Point("RP-1", "系统设置", "修改主题色后即时生效", "修改主题色后页面即时生效")));

        PointPlan merged = PlanMerger.merge(List.of(part1, part2), "RP");

        assertEquals("SYS", merged.abbrOf("登录"));
        assertEquals("SYS2", merged.abbrOf("系统设置"));
        assertTrue(validator.validatePoints(merged).isEmpty());
    }

    @Test
    void normalizesInvalidAbbrAndKeepsFirstForSameModuleWithDifferentAbbr() {
        PointPlan part1 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("报表", "2fa")),
                List.of(new PointPlan.Point("RP-1", "报表", "导出报表为 Excel", "点击导出按钮下载 Excel")));
        PointPlan part2 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("报表", "REPORT")),
                List.of(new PointPlan.Point("RP-1", "报表", "按日期筛选报表", "可按日期范围筛选报表")));

        PointPlan merged = PlanMerger.merge(List.of(part1, part2), "RP");

        assertEquals(1, merged.modules().size());
        String abbr = merged.abbrOf("报表");
        assertTrue(abbr.matches("^[A-Z][A-Z0-9]{1,7}$"), "缩写必须符合用例编号规则：" + abbr);
        assertEquals(2, merged.points().size());
        assertTrue(validator.validatePoints(merged).isEmpty());
    }

    @Test
    void sanitizeFixesOverlongInvalidAndDuplicateAbbr() {
        PointPlan raw = new PointPlan(
                List.of(new PointPlan.ModuleLegend("共用表设计", "SHAREDTBL"),
                        new PointPlan.ModuleLegend("实体关系总览", "EROVERVIEW"),
                        new PointPlan.ModuleLegend("报表", "report!"),
                        new PointPlan.ModuleLegend("客户", "REPORT")),
                List.of(new PointPlan.Point(" RP-1 ", " 共用表设计 ", " 有客户表 ", " 客户表含姓名 ")));

        PointPlan fixed = PlanMerger.sanitize(raw);

        assertEquals(4, fixed.modules().size());
        for (PointPlan.ModuleLegend legend : fixed.modules()) {
            assertTrue(legend.abbr().matches("^[A-Z][A-Z0-9]{1,7}$"), "缩写应被规范成合法值：" + legend.abbr());
        }
        assertEquals("SHAREDTB", fixed.abbrOf("共用表设计"));
        assertEquals("EROVERVI", fixed.abbrOf("实体关系总览"));
        assertEquals("REPORT", fixed.abbrOf("报表"));
        assertEquals("REPORT2", fixed.abbrOf("客户"));
        assertEquals("RP-1", fixed.points().get(0).id());
        assertEquals("共用表设计", fixed.points().get(0).module());
    }

    @Test
    void keepsDomainAcrossChunksAndFillsMissingDomainFromLaterPart() {
        PointPlan part1 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN", " 用户与权限 "),
                        new PointPlan.ModuleLegend("报表", "REPORT")),
                List.of(
                        new PointPlan.Point("RP-1", "登录", "账号密码登录进入首页", "输入账号密码登录后进入首页"),
                        new PointPlan.Point("RP-2", "报表", "导出报表为 Excel", "点击导出按钮下载 Excel")));
        PointPlan part2 = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN"),
                        new PointPlan.ModuleLegend("报表", "REPORT2", "报表与统计")),
                List.of(new PointPlan.Point("RP-1", "报表", "按日期筛选报表", "可按日期范围筛选报表")));

        PointPlan merged = PlanMerger.merge(List.of(part1, part2), "RP");

        assertEquals("用户与权限", merged.domainOf("登录"));
        assertEquals("报表与统计", merged.domainOf("报表"));
        assertEquals(List.of("用户与权限", "报表与统计"), merged.domains());
        assertEquals("REPORT", merged.abbrOf("报表"));
        assertTrue(validator.validatePoints(merged, "RP", "需求点", true).isEmpty());
    }

    @Test
    void requireDomainValidationFailsWhenModuleMissingDomain() {
        PointPlan plan = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN")),
                List.of(new PointPlan.Point("RP-1", "登录", "账号密码登录进入首页", "输入账号密码登录后进入首页")));
        assertTrue(validator.validatePoints(plan, "RP", "需求点", false).isEmpty());
        List<String> errors = validator.validatePoints(plan, "RP", "需求点", true);
        assertEquals(1, errors.size());
        assertTrue(errors.get(0).contains("domain"));
        assertEquals("未分领域", plan.domainOf("登录"));
    }

    @Test
    void skipsPointsWithUnknownModuleOrBlankFields() {
        PointPlan part = new PointPlan(
                List.of(new PointPlan.ModuleLegend("登录", "LOGIN")),
                List.of(
                        new PointPlan.Point("RP-1", "登录", "登录成功进入工作台", "登录成功后进入工作台"),
                        new PointPlan.Point("RP-2", "未知模块", "不该被合并", "未知"),
                        new PointPlan.Point("RP-3", "登录", "  ", "空白 summary"),
                        new PointPlan.Point("RP-4", "登录", "空白原文", " ")));

        PointPlan merged = PlanMerger.merge(List.of(part), "AP");

        assertEquals(1, merged.points().size());
        assertEquals("AP-1", merged.points().get(0).id());
    }
}
