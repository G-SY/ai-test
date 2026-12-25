package com.aitest.platform.testcase.provider;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.agent.testcase.support.ModuleTopologyBuilder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 演示用提供方：不调用模型，按需求文档的 Markdown 标题拆模块、按正文行摘需求点，
 * 再用固定场景模板铺出可导出的用例表。
 * <p>
 * 目的只有一个——没有模型网关时也能把「建任务 → 拆需求点 → 生成用例 → 导出 cases.md」整条链路走通，
 * 任务上会标记 provider=MOCK，避免和真实生成的用例混淆。
 */
@Component
public class MockCaseProvider implements CaseProvider {

    private static final Pattern HEADING = Pattern.compile("^(#{2,3})\\s+(.+)$");
    private static final Pattern BULLET = Pattern.compile("^([-*+]|\\d+[.、)]|[（(]\\d+[)）])\\s*");
    private static final int MAX_MODULES = 3;
    private static final int MAX_POINTS_PER_MODULE = 2;

    /** 模块名关键词 → 缩写（固定大写，便于和真实生成的编号风格一致） */
    private static final Map<String, String> ABBR_KEYWORDS = new LinkedHashMap<>();

    static {
        ABBR_KEYWORDS.put("登录", "LOGIN");
        ABBR_KEYWORDS.put("注册", "REG");
        ABBR_KEYWORDS.put("用户", "USER");
        ABBR_KEYWORDS.put("订单", "ORDER");
        ABBR_KEYWORDS.put("支付", "PAY");
        ABBR_KEYWORDS.put("商品", "ITEM");
        ABBR_KEYWORDS.put("库存", "STOCK");
        ABBR_KEYWORDS.put("权限", "AUTH");
        ABBR_KEYWORDS.put("角色", "ROLE");
        ABBR_KEYWORDS.put("审批", "APPR");
        ABBR_KEYWORDS.put("导入", "IMPORT");
        ABBR_KEYWORDS.put("导出", "EXPORT");
        ABBR_KEYWORDS.put("查询", "QUERY");
        ABBR_KEYWORDS.put("报表", "REPORT");
        ABBR_KEYWORDS.put("系统", "SYS");
    }

    /** 固定的演示场景（标题两两差异大，避免触发「标题重复」校验） */
    private static final List<String> SCENES = List.of(
            "正确填写必填项后提交，页面跳转到结果页",
            "必填项留空时出现校验提示文案",
            "输入超长内容时提示长度限制",
            "重复点击提交按钮仅生成一条记录",
            "无权限角色看不到该操作按钮",
            "列表为空时显示空数据提示文案",
            "取消操作后关闭弹窗且不保存数据",
            "刷新页面后列表仍显示已保存的状态");

    /** 与 SCENES 一一对应的可观察期望 */
    private static final List<String> EXPECTED = List.of(
            "页面跳转到结果页，列表新增一条记录，右上角出现提示文案",
            "表单下方出现「必填项不能为空」提示文案，页面停留在当前页",
            "输入框下方出现长度限制提示文案，超出部分被截断",
            "列表仅新增一条记录，页面出现提示文案，按钮恢复可点击状态",
            "页面不显示操作按钮，仅显示列表与提示文案",
            "列表区域显示「暂无数据」提示文案",
            "弹窗关闭，列表不新增记录，页面停留在当前页",
            "刷新后列表仍显示已保存的记录，状态保持不变");

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public PointPlan plan(String taskTitle, String requirementText) {
        List<String> lines = requirementText == null ? List.of() : requirementText.lines().toList();
        List<PointPlan.ModuleLegend> modules = new ArrayList<>();
        List<PointPlan.Point> points = new ArrayList<>();
        Set<String> usedAbbr = new LinkedHashSet<>();
        Set<String> usedModules = new LinkedHashSet<>();
        int pointSeq = 1;

        int i = 0;
        while (i < lines.size() && modules.size() < MAX_MODULES) {
            Matcher heading = HEADING.matcher(lines.get(i).trim());
            if (!heading.matches()) {
                i++;
                continue;
            }
            String moduleName = cleanHeading(heading.group(2));
            if (moduleName.isBlank() || moduleName.length() > 40 || !usedModules.add(moduleName)) {
                i++;
                continue;
            }
            int end = i + 1;
            while (end < lines.size() && !HEADING.matcher(lines.get(end).trim()).matches()) {
                end++;
            }
            List<String> quotes = new ArrayList<>();
            for (int k = i + 1; k < end && quotes.size() < MAX_POINTS_PER_MODULE; k++) {
                String line = stripBullet(lines.get(k));
                if (line.length() >= 8 && line.length() <= 400 && !quotes.contains(line)) {
                    quotes.add(line);
                }
            }
            if (quotes.isEmpty()) {
                quotes.add("「" + moduleName + "」相关业务需求");
            }
            String abbr = abbrFor(moduleName, usedAbbr);
            modules.add(new PointPlan.ModuleLegend(moduleName, abbr, "演示业务"));
            for (String quote : quotes) {
                points.add(new PointPlan.Point(
                        "RP-" + pointSeq++,
                        moduleName,
                        "实现「" + shorten(quote, 36) + "」",
                        shorten(quote, 200)));
            }
            i = end;
        }

        if (modules.isEmpty()) {
            String moduleName = "主体业务";
            String abbr = abbrFor(moduleName, usedAbbr);
            modules.add(new PointPlan.ModuleLegend(moduleName, abbr, "演示业务"));
            List<String> quotes = new ArrayList<>();
            for (String raw : lines) {
                String line = stripBullet(raw);
                if (line.length() >= 8 && quotes.size() < MAX_POINTS_PER_MODULE) {
                    quotes.add(shorten(line, 200));
                }
            }
            if (quotes.isEmpty()) {
                quotes.add("「" + (taskTitle == null || taskTitle.isBlank() ? moduleName : taskTitle) + "」相关业务需求");
            }
            for (String quote : quotes) {
                points.add(new PointPlan.Point(
                        "RP-" + pointSeq++,
                        moduleName,
                        "实现「" + shorten(quote, 36) + "」",
                        quote));
            }
        }
        return new PointPlan(modules, points);
    }

    @Override
    public TestCaseSet cases(String taskTitle, String requirementText, PointPlan plan) {
        List<TestCaseSet.Case> cases = new ArrayList<>();
        int sceneIndex = 0;
        for (PointPlan.ModuleLegend legend : plan.modules()) {
            int seq = 1;
            for (PointPlan.Point point : plan.pointsOfModule(legend.module())) {
                int scene = sceneIndex % SCENES.size();
                cases.add(new TestCaseSet.Case(
                        String.format("TC-%s-%03d", legend.abbr(), seq++),
                        point.id(),
                        legend.module(),
                        SCENES.get(scene),
                        seq == 2 ? "P0" : "P1",
                        "用户已登录，处于「" + legend.module() + "」页面，列表已有 1 条初始数据",
                        List.of(
                                "点击「" + legend.module() + "」菜单打开列表页",
                                "在表单中输入与「" + stepSafe(point.sourceQuote()) + "」相关的测试数据",
                                "点击「提交」按钮"),
                        EXPECTED.get(scene),
                        false));
                sceneIndex++;
            }
        }
        return new TestCaseSet(cases);
    }

    @Override
    public ModuleTopology topology(String taskTitle, PointPlan plan) {
        // 演示数据不调用模型：按模块名提及做确定性引用依赖
        return ModuleTopologyBuilder.fallback(plan);
    }

    private static String abbrFor(String moduleName, Set<String> used) {
        String base = null;
        for (Map.Entry<String, String> entry : ABBR_KEYWORDS.entrySet()) {
            if (moduleName.contains(entry.getKey())) {
                base = entry.getValue();
                break;
            }
        }
        if (base == null) {
            base = "M" + (used.size() + 1);
        }
        String candidate = base;
        int n = 1;
        while (!used.add(candidate)) {
            String stem = base.length() > 6 ? base.substring(0, 6) : base;
            candidate = stem + n++;
        }
        return candidate;
    }

    private static String cleanHeading(String raw) {
        String value = raw.replaceAll("[#*]", "").trim();
        value = value.replaceAll("^[0-9]+(\\.[0-9]+)*[.、]?\\s*", "");
        return value.trim();
    }

    private static String stripBullet(String raw) {
        String value = raw == null ? "" : raw.trim();
        value = BULLET.matcher(value).replaceFirst("");
        return value.replaceAll("\\s+", " ").trim();
    }

    /** 引用原文嵌进步骤时去掉会切分步骤的分隔符（；; →），否则校验脚本会把一句步骤当两句判 */
    private static String stepSafe(String value) {
        return shorten(value, 16).replaceAll("[；;→]", "，").replace("->", "，");
    }

    private static String shorten(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.trim();
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
