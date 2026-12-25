package com.aitest.platform.agent.testcase.support;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ModuleTopologyBuilderTest {

    private PointPlan plan() {
        return new PointPlan(
                List.of(new PointPlan.ModuleLegend("用户管理", "USER"),
                        new PointPlan.ModuleLegend("授信申请", "CREDIT"),
                        new PointPlan.ModuleLegend("通知中心", "NOTICE")),
                List.of(new PointPlan.Point("RP-1", "用户管理", "新增用户并分配角色", "用户管理页面支持新增用户"),
                        new PointPlan.Point("RP-2", "用户管理", "停用用户", "停用后不能再登录"),
                        new PointPlan.Point("RP-3", "授信申请", "校验用户管理里的客户信息后提交授信申请",
                                "提交授信申请前需读取用户管理中的客户档案"),
                        new PointPlan.Point("RP-4", "通知中心", "审批通过后发送站内消息", "通知中心监听授信申请结果")));
    }

    @Test
    void nodesFollowPlanOrderAndUseModelSummary() {
        ModuleTopology topology = ModuleTopologyBuilder.build(plan(),
                Map.of("授信申请", "负责授信申请录入、校验与提交"),
                List.of(new ModuleTopology.Edge("用户管理", "授信申请", "数据依赖", "读取客户档案")));

        assertThat(topology.nodes()).hasSize(3);
        assertThat(topology.nodes().get(0).module()).isEqualTo("用户管理");
        assertThat(topology.nodes().get(0).abbr()).isEqualTo("USER");
        assertThat(topology.nodes().get(0).pointCount()).isEqualTo(2);
        // 模型没给摘要的模块用需求点摘要兜底
        assertThat(topology.nodes().get(0).summary()).contains("新增用户并分配角色");
        assertThat(topology.nodes().get(1).summary()).isEqualTo("负责授信申请录入、校验与提交");
        assertThat(topology.nodes().get(2).pointCount()).isEqualTo(1);

        assertThat(topology.edges()).hasSize(1);
        ModuleTopology.Edge edge = topology.edges().get(0);
        assertThat(edge.from()).isEqualTo("用户管理");
        assertThat(edge.to()).isEqualTo("授信申请");
        assertThat(edge.type()).isEqualTo(ModuleTopologyBuilder.TYPE_DATA);
        assertThat(edge.reason()).isEqualTo("读取客户档案");
    }

    @Test
    void normalizeEdgesDropsInvalidSelfLoopAndDuplicates() {
        List<ModuleTopology.Edge> raw = new ArrayList<>();
        raw.add(new ModuleTopology.Edge("用户管理", "用户管理", "数据依赖", "自环"));
        raw.add(new ModuleTopology.Edge("不存在的模块", "授信申请", "数据依赖", "未知 from"));
        raw.add(new ModuleTopology.Edge("用户管理", "不存在的模块", "数据依赖", "未知 to"));
        raw.add(new ModuleTopology.Edge("用户管理", "授信申请", "接口数据同步", ""));
        raw.add(new ModuleTopology.Edge("用户管理", "授信申请", "流程前置", "重复边"));
        raw.add(new ModuleTopology.Edge("用户管理", "通知中心", "消息提醒", "审批结果触发通知"));

        ModuleTopology topology = ModuleTopologyBuilder.build(plan(), Map.of(), raw);

        assertThat(topology.edges()).hasSize(2);
        assertThat(topology.edges().get(0).type()).isEqualTo(ModuleTopologyBuilder.TYPE_DATA);
        assertThat(topology.edges().get(0).reason()).isEqualTo("「授信申请」依赖「用户管理」");
        assertThat(topology.edges().get(1).type()).isEqualTo(ModuleTopologyBuilder.TYPE_NOTICE);
    }

    @Test
    void normalizeTypeFallsBackToOther() {
        assertThat(ModuleTopologyBuilder.normalizeType("数据依赖")).isEqualTo(ModuleTopologyBuilder.TYPE_DATA);
        assertThat(ModuleTopologyBuilder.normalizeType("流程前置")).isEqualTo(ModuleTopologyBuilder.TYPE_FLOW);
        assertThat(ModuleTopologyBuilder.normalizeType("权限校验")).isEqualTo(ModuleTopologyBuilder.TYPE_AUTH);
        assertThat(ModuleTopologyBuilder.normalizeType("通知")).isEqualTo(ModuleTopologyBuilder.TYPE_NOTICE);
        assertThat(ModuleTopologyBuilder.normalizeType("公共底座")).isEqualTo(ModuleTopologyBuilder.TYPE_BASE);
        assertThat(ModuleTopologyBuilder.normalizeType(null)).isEqualTo(ModuleTopologyBuilder.TYPE_OTHER);
        assertThat(ModuleTopologyBuilder.normalizeType("其它")).isEqualTo(ModuleTopologyBuilder.TYPE_OTHER);
    }

    @Test
    void heuristicEdgesFallBackToReferenceDependency() {
        ModuleTopology topology = ModuleTopologyBuilder.fallback(plan());
        assertThat(topology.edges()).isNotEmpty();
        // 授信申请的需求点里提到「用户管理」→ 用户管理 → 授信申请
        assertThat(topology.edges()).anyMatch(e -> e.from().equals("用户管理") && e.to().equals("授信申请")
                && e.type().equals(ModuleTopologyBuilder.TYPE_REF));
        // 通知中心的需求点里提到「授信申请」→ 授信申请 → 通知中心
        assertThat(topology.edges()).anyMatch(e -> e.from().equals("授信申请") && e.to().equals("通知中心"));
        // 不产生自环
        assertThat(topology.edges()).noneMatch(e -> e.from().equals(e.to()));
    }
}
