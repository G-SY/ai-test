package com.aitest.platform.agent.testcase.support;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 依赖拓扑的清洗、补齐与确定性兜底：
 * <ul>
 *   <li>节点：按需求点清单的模块顺序输出全部模块，缩写/需求点数由清单补齐，模型没给摘要时用需求点摘要兜底；</li>
 *   <li>边：只保留模块清单里存在的 from/to、去自环、去重、类型归一、每模块最多 5 条；</li>
 *   <li>模型完全没给出边时，按「模块需求点文本里提到其它模块名」做一次确定性引用依赖兜底。</li>
 * </ul>
 */
public final class ModuleTopologyBuilder {

    public static final String TYPE_DATA = "数据依赖";
    public static final String TYPE_FLOW = "流程前置";
    public static final String TYPE_AUTH = "权限依赖";
    public static final String TYPE_NOTICE = "通知依赖";
    public static final String TYPE_BASE = "基础支撑";
    public static final String TYPE_REF = "引用依赖";
    public static final String TYPE_OTHER = "关联依赖";

    private static final int MAX_EDGES_PER_TARGET = 5;
    private static final int MAX_TOTAL_EDGES = 600;
    private static final int MAX_SUMMARY_LEN = 90;
    private static final int MAX_REASON_LEN = 120;

    private ModuleTopologyBuilder() {
    }

    /** 用模型给出的摘要与边组装最终拓扑；rawEdges 为空时自动用引用依赖兜底。 */
    public static ModuleTopology build(PointPlan plan, Map<String, String> summaries,
                                       List<ModuleTopology.Edge> rawEdges) {
        List<PointPlan.ModuleLegend> modules = plan == null || plan.modules() == null ? List.of() : plan.modules();
        Map<String, PointPlan.ModuleLegend> legendByModule = new LinkedHashMap<>();
        for (PointPlan.ModuleLegend legend : modules) {
            if (legend != null && legend.module() != null && !legend.module().isBlank()) {
                legendByModule.putIfAbsent(legend.module().trim(), legend);
            }
        }
        Map<String, List<PointPlan.Point>> pointsByModule = new LinkedHashMap<>();
        if (plan != null && plan.points() != null) {
            for (PointPlan.Point point : plan.points()) {
                if (point != null && point.module() != null) {
                    pointsByModule.computeIfAbsent(point.module().trim(), k -> new ArrayList<>()).add(point);
                }
            }
        }
        List<ModuleTopology.Node> nodes = new ArrayList<>();
        for (Map.Entry<String, PointPlan.ModuleLegend> entry : legendByModule.entrySet()) {
            String module = entry.getKey();
            List<PointPlan.Point> points = pointsByModule.getOrDefault(module, List.of());
            String summary = summaries == null ? null : summaries.get(module);
            if (summary == null || summary.isBlank()) {
                summary = fallbackSummary(points);
            }
            nodes.add(new ModuleTopology.Node(module, entry.getValue().abbr(), truncate(summary.trim(), MAX_SUMMARY_LEN),
                    points.size()));
        }
        Set<String> moduleNames = legendByModule.keySet();
        List<ModuleTopology.Edge> edges = normalizeEdges(rawEdges, moduleNames);
        if (edges.isEmpty()) {
            edges = heuristicEdges(plan);
        }
        return new ModuleTopology(nodes, edges);
    }

    /** 不调用模型时的确定性拓扑（演示数据、模型分析失败时兜底）：节点摘要取需求点摘要，边按模块名提及推断。 */
    public static ModuleTopology fallback(PointPlan plan) {
        return build(plan, Map.of(), List.of());
    }

    /** 确定性引用依赖：模块 M 的需求点摘要/原文摘录里出现模块 N 的名字，就认为 M 依赖 N（N → M）。 */
    public static List<ModuleTopology.Edge> heuristicEdges(PointPlan plan) {
        if (plan == null || plan.modules() == null || plan.points() == null) {
            return List.of();
        }
        Map<String, List<PointPlan.Point>> pointsByModule = new LinkedHashMap<>();
        for (PointPlan.Point point : plan.points()) {
            if (point != null && point.module() != null) {
                pointsByModule.computeIfAbsent(point.module().trim(), k -> new ArrayList<>()).add(point);
            }
        }
        List<String> names = new ArrayList<>();
        for (PointPlan.ModuleLegend legend : plan.modules()) {
            if (legend != null && legend.module() != null && !legend.module().isBlank()) {
                names.add(legend.module().trim());
            }
        }
        List<ModuleTopology.Edge> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (String dependent : names) {
            StringBuilder text = new StringBuilder();
            for (PointPlan.Point point : pointsByModule.getOrDefault(dependent, List.of())) {
                if (point.summary() != null) {
                    text.append(point.summary()).append(' ');
                }
                if (point.sourceQuote() != null) {
                    text.append(point.sourceQuote()).append(' ');
                }
            }
            String content = text.toString();
            int added = 0;
            for (String prerequisite : names) {
                if (added >= MAX_EDGES_PER_TARGET || out.size() >= MAX_TOTAL_EDGES) {
                    break;
                }
                if (prerequisite.equals(dependent) || prerequisite.length() < 2) {
                    continue;
                }
                if (content.contains(prerequisite) && seen.add(prerequisite + "|" + dependent)) {
                    out.add(new ModuleTopology.Edge(prerequisite, dependent, TYPE_REF,
                            "「" + dependent + "」的需求描述提及「" + prerequisite + "」"));
                    added++;
                }
            }
        }
        return out;
    }

    private static List<ModuleTopology.Edge> normalizeEdges(List<ModuleTopology.Edge> raw, Set<String> moduleNames) {
        if (raw == null || raw.isEmpty() || moduleNames.isEmpty()) {
            return List.of();
        }
        List<ModuleTopology.Edge> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Map<String, Integer> perTarget = new LinkedHashMap<>();
        for (ModuleTopology.Edge edge : raw) {
            if (edge == null || out.size() >= MAX_TOTAL_EDGES) {
                continue;
            }
            String from = edge.from() == null ? "" : edge.from().trim();
            String to = edge.to() == null ? "" : edge.to().trim();
            if (from.equals(to) || !moduleNames.contains(from) || !moduleNames.contains(to)) {
                continue;
            }
            if (perTarget.getOrDefault(to, 0) >= MAX_EDGES_PER_TARGET) {
                continue;
            }
            if (!seen.add(from + "|" + to)) {
                continue;
            }
            String reason = edge.reason() == null || edge.reason().isBlank()
                    ? "「" + to + "」依赖「" + from + "」" : edge.reason().trim();
            out.add(new ModuleTopology.Edge(from, to, normalizeType(edge.type()),
                    truncate(reason, MAX_REASON_LEN)));
            perTarget.merge(to, 1, Integer::sum);
        }
        return out;
    }

    static String normalizeType(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.contains("数据") || value.contains("实体") || value.contains("档案")) {
            return TYPE_DATA;
        }
        if (value.contains("流程") || value.contains("前置") || value.contains("顺序")) {
            return TYPE_FLOW;
        }
        if (value.contains("权限") || value.contains("登录") || value.contains("认证")) {
            return TYPE_AUTH;
        }
        if (value.contains("通知") || value.contains("消息") || value.contains("提醒")) {
            return TYPE_NOTICE;
        }
        if (value.contains("基础") || value.contains("公共") || value.contains("支撑") || value.contains("附件")) {
            return TYPE_BASE;
        }
        return TYPE_OTHER;
    }

    private static String fallbackSummary(List<PointPlan.Point> points) {
        if (points == null || points.isEmpty()) {
            return "暂无需求点";
        }
        StringBuilder sb = new StringBuilder();
        int count = Math.min(2, points.size());
        for (int i = 0; i < count; i++) {
            String summary = points.get(i).summary() == null ? "" : points.get(i).summary().trim();
            if (summary.isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(truncate(summary, 36));
        }
        if (sb.length() == 0) {
            return "共 " + points.size() + " 个需求点";
        }
        return points.size() > count ? "覆盖 " + points.size() + " 个需求点：" + sb : sb.toString();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
