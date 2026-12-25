package com.aitest.platform.agent.testcase.dto;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 阶段 1 产物：需求点清单 + 「业务领域 → 模块 → 缩写」对照表。
 * <p>
 * 拆分顺序固定为三层：先按业务领域划分大块（domain），再在领域下拆小模块（module），最后把模块拆成
 * 可追踪的需求点（RP-x，附来源原文）；后面每条用例都必须挂到某个需求点上。
 * 模块缩写一旦定下，同一份需求里的所有用例编号（TC-<缩写>-<3 位序号>）都复用它。
 */
public record PointPlan(List<ModuleLegend> modules, List<Point> points) {

    /** 旧数据（没有业务领域字段）的兜底领域名 */
    public static final String DEFAULT_DOMAIN = "未分领域";

    /** 模块 → 缩写；domain 是所属业务领域大块（可空，兼容旧数据与变更验收）。 */
    public record ModuleLegend(String module, String abbr, String domain) {

        /** 兼容旧调用方 / 旧数据：没有业务领域时 domain 为 null。 */
        public ModuleLegend(String module, String abbr) {
            this(module, abbr, null);
        }
    }

    /** 一个需求点：编号 + 所属模块 + 一句话 + 来源原文。 */
    public record Point(String id, String module, String summary, String sourceQuote) {
    }

    public List<Point> pointsOfModule(String module) {
        if (points == null) {
            return List.of();
        }
        return points.stream().filter(p -> module != null && module.equals(p.module())).toList();
    }

    public String abbrOf(String module) {
        if (modules == null || module == null) {
            return null;
        }
        return modules.stream()
                .filter(m -> module.equals(m.module()))
                .map(ModuleLegend::abbr)
                .findFirst()
                .orElse(null);
    }

    /** 模块所属业务领域；旧数据没有 domain 时归到 {@link #DEFAULT_DOMAIN}。 */
    public String domainOf(String module) {
        if (modules == null || module == null) {
            return DEFAULT_DOMAIN;
        }
        return modules.stream()
                .filter(m -> m != null && module.equals(m.module()))
                .map(ModuleLegend::domain)
                .filter(d -> d != null && !d.isBlank())
                .map(String::trim)
                .findFirst()
                .orElse(DEFAULT_DOMAIN);
    }

    /** 业务领域列表（按模块顺序去重，旧数据没有 domain 时返回兜底领域）。 */
    public List<String> domains() {
        Set<String> out = new LinkedHashSet<>();
        if (modules != null) {
            for (ModuleLegend legend : modules) {
                if (legend != null && legend.module() != null && !legend.module().isBlank()) {
                    out.add(domainOf(legend.module()));
                }
            }
        }
        return new ArrayList<>(out);
    }
}
