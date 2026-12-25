package com.aitest.platform.agent.testcase.dto;

import java.util.List;

/**
 * 模块级依赖拓扑：每个模块一句话职责摘要 + 模块间依赖边。
 * &lt;p&gt;
 * 边方向约定：from → to 表示「from 是前置/被依赖方，to 依赖 from」（测试顺序也是先 from 后 to），
 * 例如「客户信息管理 → 授信管理」表示授信管理要用到客户档案。
 */
public record ModuleTopology(List<Node> nodes, List<Edge> edges) {

    public static ModuleTopology empty() {
        return new ModuleTopology(List.of(), List.of());
    }

    public boolean isEmpty() {
        return (nodes == null || nodes.isEmpty()) && (edges == null || edges.isEmpty());
    }

    /** 模块节点：职责摘要 + 需求点数（由服务端从需求点清单补齐） */
    public record Node(String module, String abbr, String summary, int pointCount) {
    }

    /** 依赖边：from 前置模块 → to 依赖方模块，type 如数据依赖/流程前置/权限依赖/通知依赖/基础支撑 */
    public record Edge(String from, String to, String type, String reason) {
    }
}
