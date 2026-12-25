package com.aitest.platform.agent.testcase.dto;

import java.util.List;

/** 模型输出的依赖拓扑草稿（只有模块名/摘要与边，缩写、需求点数、校验清洗由服务端补齐）。 */
public record TopologyDraft(List<Node> nodes, List<Edge> edges) {

    public record Node(String module, String summary) {
    }

    public record Edge(String from, String to, String type, String reason) {
    }
}
