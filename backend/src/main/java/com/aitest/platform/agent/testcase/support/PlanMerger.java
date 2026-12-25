package com.aitest.platform.agent.testcase.support;

import com.aitest.platform.agent.testcase.dto.PointPlan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 分段拆分后的合并：把每段各出一份的 PointPlan 合并成全局一份。
 * <ul>
 *   <li>模块：同名模块只保留第一次出现的缩写；缩写撞车（不同模块用了同一个缩写）时自动改名（追加数字，如 ORDER2）；</li>
 *   <li>需求点：按段顺序重新编号 idPrefix-1、idPrefix-2…；同模块下 summary 相同的需求点视为重复只保留第一条。</li>
 * </ul>
 */
public final class PlanMerger {

    /** 缩写要和用例编号 CASE_ID（TC-<缩写>-001，首位必须是字母）兼容 */
    private static final Pattern ABBR = Pattern.compile("^[A-Z][A-Z0-9]{1,7}$");

    private PlanMerger() {
    }

    /**
     * 模型输出的温和兜底：模块名/需求点字段去首尾空白，缩写统一大写、去非法字符、超长截到 8 位、
     * 过短或非字母开头补成合法缩写，同模块内缩写撞车自动追加数字。
     * 这样模型偶发把缩写写成 SHAREDTBL（9 位）时不必整轮重试重来。
     */
    public static PointPlan sanitize(PointPlan plan) {
        if (plan == null) {
            return null;
        }
        Map<String, String> abbrByModule = new LinkedHashMap<>();
        Map<String, Integer> indexByModule = new LinkedHashMap<>();
        Set<String> usedAbbrs = new LinkedHashSet<>();
        List<PointPlan.ModuleLegend> modules = new ArrayList<>();
        if (plan.modules() != null) {
            int ordinal = 1;
            for (PointPlan.ModuleLegend legend : plan.modules()) {
                if (legend == null || legend.module() == null || legend.module().isBlank()) {
                    modules.add(legend);
                    ordinal++;
                    continue;
                }
                String name = legend.module().trim();
                String domain = normalizeDomain(legend.domain());
                if (abbrByModule.containsKey(name)) {
                    // 同名模块以第一次出现的缩写为准；后面出现时若带了业务领域而前面没带，则补上领域
                    Integer idx = indexByModule.get(name);
                    if (idx != null && domain != null && modules.get(idx).domain() == null) {
                        PointPlan.ModuleLegend old = modules.get(idx);
                        modules.set(idx, new PointPlan.ModuleLegend(old.module(), old.abbr(), domain));
                    }
                    ordinal++;
                    continue;
                }
                String candidate = resolveAbbr(normalizeAbbr(legend.abbr(), ordinal), usedAbbrs);
                usedAbbrs.add(candidate);
                abbrByModule.put(name, candidate);
                indexByModule.put(name, modules.size());
                modules.add(new PointPlan.ModuleLegend(name, candidate, domain));
                ordinal++;
            }
        }
        List<PointPlan.Point> points = null;
        if (plan.points() != null) {
            points = new ArrayList<>();
            for (PointPlan.Point point : plan.points()) {
                if (point == null) {
                    points.add(null);
                    continue;
                }
                points.add(new PointPlan.Point(
                        point.id() == null ? null : point.id().trim(),
                        point.module() == null ? null : point.module().trim(),
                        point.summary() == null ? null : point.summary().trim(),
                        point.sourceQuote() == null ? null : point.sourceQuote().trim()));
            }
        }
        return new PointPlan(modules, points);
    }

    public static PointPlan merge(List<PointPlan> parts, String idPrefix) {
        Map<String, String> abbrByModule = new LinkedHashMap<>();
        Map<String, Integer> indexByModule = new LinkedHashMap<>();
        Set<String> usedAbbrs = new LinkedHashSet<>();
        List<PointPlan.ModuleLegend> modules = new ArrayList<>();
        List<PointPlan.Point> points = new ArrayList<>();

        for (PointPlan part : parts) {
            if (part == null || part.modules() == null) {
                continue;
            }
            for (PointPlan.ModuleLegend legend : part.modules()) {
                if (legend == null || legend.module() == null || legend.module().isBlank()) {
                    continue;
                }
                String name = legend.module().trim();
                String domain = normalizeDomain(legend.domain());
                if (abbrByModule.containsKey(name)) {
                    // 同一模块跨段出现：缩写以首次为准；首次没带领域而本段带了，则把领域补上
                    Integer idx = indexByModule.get(name);
                    if (idx != null && domain != null && modules.get(idx).domain() == null) {
                        PointPlan.ModuleLegend old = modules.get(idx);
                        modules.set(idx, new PointPlan.ModuleLegend(old.module(), old.abbr(), domain));
                    }
                    continue;
                }
                String candidate = resolveAbbr(normalizeAbbr(legend.abbr(), modules.size() + 1), usedAbbrs);
                usedAbbrs.add(candidate);
                abbrByModule.put(name, candidate);
                indexByModule.put(name, modules.size());
                modules.add(new PointPlan.ModuleLegend(name, candidate, domain));
            }
        }

        Set<String> seen = new HashSet<>();
        int seq = 1;
        for (PointPlan part : parts) {
            if (part == null || part.points() == null) {
                continue;
            }
            for (PointPlan.Point point : part.points()) {
                if (point == null || point.module() == null) {
                    continue;
                }
                String module = point.module().trim();
                if (!abbrByModule.containsKey(module)) {
                    continue;
                }
                String summary = point.summary() == null ? "" : point.summary().trim();
                String quote = point.sourceQuote() == null ? "" : point.sourceQuote().trim();
                if (summary.isBlank() || quote.isBlank()) {
                    continue;
                }
                String key = module + "|" + summary.replaceAll("\\s+", "");
                if (!seen.add(key)) {
                    continue;
                }
                points.add(new PointPlan.Point(idPrefix + "-" + seq, module, summary, quote));
                seq++;
            }
        }
        return new PointPlan(modules, points);
    }

    private static String normalizeDomain(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        return value.isEmpty() ? null : value;
    }

    private static String resolveAbbr(String abbr, Set<String> usedAbbrs) {
        String candidate = abbr;
        int suffix = 2;
        while (usedAbbrs.contains(candidate)) {
            String base = abbr.length() >= 7 ? abbr.substring(0, 6) : abbr;
            candidate = base + suffix;
            if (candidate.length() > 8) {
                candidate = candidate.substring(0, 8);
            }
            suffix++;
        }
        return candidate;
    }

    private static String normalizeAbbr(String raw, int ordinal) {
        String abbr = raw == null ? "" : raw.trim().toUpperCase().replaceAll("[^A-Z0-9]", "");
        if (abbr.length() > 8) {
            abbr = abbr.substring(0, 8);
        }
        if (!abbr.isEmpty() && !Character.isLetter(abbr.charAt(0))) {
            abbr = "M" + abbr;
            if (abbr.length() > 8) {
                abbr = abbr.substring(0, 8);
            }
        }
        if (!ABBR.matcher(abbr).matches()) {
            abbr = "MOD" + ordinal;
        }
        return abbr;
    }
}
