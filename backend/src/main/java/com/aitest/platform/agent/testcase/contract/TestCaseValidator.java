package com.aitest.platform.agent.testcase.contract;

import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 测试用例的契约校验：把 skill 里 scripts/check_cases.py 的「能机判的硬项」搬到后端，
 * 校验失败的错误会回灌给模型重试（和 RubricValidator 一个套路）。
 * <p>
 * 检查项：六列必填、编号格式与唯一、标题重复（bigram 相似度 ≥ 0.6）、期望模糊词、
 * 步骤必须带动作动词、【推断】标注、需求点必须真实存在。
 * 判不了的不查：需求点有没有漏、优先级定得对不对、业务对不对。
 */
@Component
public class TestCaseValidator {

    /** 回灌给模型时最多列这么多条，避免 prompt 过长 */
    public static final int MAX_ERRORS = 15;

    private static final Pattern CASE_ID = Pattern.compile("^TC-[A-Z][A-Z0-9]*-\\d{3}$");
    private static final Pattern ABBR = Pattern.compile("^[A-Z][A-Z0-9]{1,7}$");
    /** 标题相似度阈值（bigram Jaccard），与 check_cases.py 口径一致 */
    public static final double DUP_THRESHOLD = 0.6;

    /** 固定套话：写这些等于没说 */
    private static final List<String> VAGUE_SLOGANS = List.of(
            "操作成功", "功能正常", "功能成功", "正常显示", "显示正常",
            "无异常", "没问题", "正确显示", "运行正常", "一切正常");
    /** 「X成功」这种内部动作 */
    private static final List<String> VAGUE_ACTIONS = List.of(
            "发送成功", "提交成功", "保存成功", "创建成功", "修改成功",
            "删除成功", "更新成功", "成功提交", "成功保存", "成功发送");
    /** 出现这些词说明期望里有可观察的结果（放过「登录成功，页面跳转到首页」这类） */
    private static final List<String> OBSERVABLE = List.of(
            "页面", "提示", "列表", "跳转", "显示", "弹窗", "弹框", "按钮",
            "倒计时", "文案", "出现", "收到", "记录", "状态");
    private static final List<String> VERBS = List.of(
            "点击", "输入", "选择", "勾选", "取消勾选", "查看", "观察", "等待",
            "刷新", "打开", "关闭", "切换", "上传", "清空", "滚动", "截图",
            "恢复", "重复", "访问", "滑动");
    private static final Set<String> PRIORITIES = Set.of("P0", "P1", "P2");
    private static final Pattern STEP_SEPARATOR = Pattern.compile("→|->|；|;");

    // ------------------------------------------------------------ 阶段 1：需求点清单

    public List<String> validatePoints(PointPlan plan) {
        return validatePoints(plan, "RP", "需求点", false);
    }

    /**
     * 泛化版本：测试用例生成用 RP-x / 需求点，变更验收用 AP-x / 验收点，其余规则完全一致。
     */
    public List<String> validatePoints(PointPlan plan, String idPrefix, String noun) {
        return validatePoints(plan, idPrefix, noun, false);
    }

    /**
     * @param requireDomain 是否要求每个模块都标注所属业务领域（测试用例生成要求「先领域大块、再小模块、再需求点」；
     *                      变更验收与旧数据保持 optional）
     */
    public List<String> validatePoints(PointPlan plan, String idPrefix, String noun, boolean requireDomain) {
        List<String> errors = new ArrayList<>();
        if (plan == null) {
            return List.of("输出为空，未返回 PointPlan");
        }
        List<PointPlan.ModuleLegend> modules = plan.modules() == null ? List.of() : plan.modules();
        if (modules.isEmpty()) {
            errors.add("modules 为空：必须先给出「模块 → 缩写」对照表");
        }
        Set<String> moduleNames = new LinkedHashSet<>();
        Set<String> abbrs = new LinkedHashSet<>();
        for (PointPlan.ModuleLegend legend : modules) {
            if (isBlank(legend.module())) {
                errors.add("modules 中存在缺少 module 名称的项");
                continue;
            }
            if (!moduleNames.add(legend.module().trim())) {
                errors.add("模块重复：" + legend.module());
            }
            if (requireDomain && isBlank(legend.domain())) {
                errors.add("模块「" + legend.module() + "」缺少 domain（所属业务领域大块）：需先把需求按业务领域分块，再在领域下拆小模块");
            }
            if (isBlank(legend.abbr()) || !ABBR.matcher(legend.abbr().trim()).matches()) {
                errors.add("模块「" + legend.module() + "」的缩写不合法（需 2~8 位大写字母/数字，如 LOGIN）："
                        + legend.abbr());
                continue;
            }
            if (!abbrs.add(legend.abbr().trim())) {
                errors.add("模块缩写重复：" + legend.abbr());
            }
        }

        List<PointPlan.Point> points = plan.points() == null ? List.of() : plan.points();
        if (points.isEmpty()) {
            errors.add("points 为空：至少需要拆出一个" + noun);
        }
        Pattern pointIdPattern = Pattern.compile("^" + idPrefix + "-\\d+$");
        Set<String> ids = new LinkedHashSet<>();
        for (PointPlan.Point point : points) {
            String where = isBlank(point.id()) ? "(无编号" + noun + ")" : point.id();
            if (isBlank(point.id()) || !pointIdPattern.matcher(point.id().trim()).matches()) {
                errors.add(where + " 的编号需形如 " + idPrefix + "-1 / " + idPrefix + "-2");
            } else if (!ids.add(point.id().trim())) {
                errors.add(noun + "编号重复：" + point.id());
            }
            if (isBlank(point.module()) || !moduleNames.contains(point.module().trim())) {
                errors.add(where + " 的 module 必须是 modules 对照表里的模块名，实际：" + point.module());
            }
            if (isBlank(point.summary())) {
                errors.add(where + " 缺少 summary（一句话" + noun + "）");
            }
            if (isBlank(point.sourceQuote())) {
                errors.add(where + " 缺少 sourceQuote（来源原文）");
            }
        }
        return capped(errors);
    }

    // ------------------------------------------------------------ 阶段 2：测试用例

    public List<String> validateCases(TestCaseSet set, PointPlan plan) {
        List<String> errors = new ArrayList<>();
        if (set == null) {
            return List.of("输出为空，未返回 TestCaseSet");
        }
        List<TestCaseSet.Case> cases = set.cases() == null ? List.of() : set.cases();
        if (cases.isEmpty()) {
            errors.add("cases 为空：至少需要一条用例");
        }
        Set<String> pointIds = new HashSet<>();
        if (plan != null && plan.points() != null) {
            plan.points().forEach(p -> {
                if (p.id() != null) {
                    pointIds.add(p.id().trim());
                }
            });
        }
        Set<String> moduleNames = new HashSet<>();
        if (plan != null && plan.modules() != null) {
            plan.modules().forEach(m -> {
                if (m.module() != null) {
                    moduleNames.add(m.module().trim());
                }
            });
        }

        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < cases.size(); i++) {
            TestCaseSet.Case c = cases.get(i);
            String where = isBlank(c.id()) ? ("第 " + (i + 1) + " 条用例") : c.id().trim();
            if (isBlank(c.id())) {
                errors.add(where + " 缺少编号");
            } else if (!CASE_ID.matcher(c.id().trim()).matches()) {
                errors.add(where + " 的编号需形如 TC-LOGIN-001（模块缩写 + 3 位序号）");
            } else if (!ids.add(c.id().trim())) {
                errors.add("编号重复：" + c.id());
            }
            if (isBlank(c.pointId()) || (!pointIds.isEmpty() && !pointIds.contains(c.pointId().trim()))) {
                errors.add(where + " 的 pointId 必须是清单里的编号，实际：" + c.pointId());
            }
            if (!isBlank(c.module()) && !moduleNames.isEmpty() && !moduleNames.contains(c.module().trim())) {
                errors.add(where + " 的 module 不在模块对照表里：" + c.module());
            }
            if (isBlank(c.title())) {
                errors.add(where + " 缺少标题");
            }
            if (isBlank(c.priority()) || !PRIORITIES.contains(c.priority().trim())) {
                errors.add(where + " 的 priority 只能是 P0 / P1 / P2，实际：" + c.priority());
            }
            if (isBlank(c.precondition())) {
                errors.add(where + " 缺少前置（数据状态与页面位置）");
            }
            checkSteps(c, where, errors);
            if (isBlank(c.expected())) {
                errors.add(where + " 缺少期望");
            } else {
                String vague = vagueWord(c.expected());
                if (vague != null) {
                    errors.add(where + " 期望含模糊词「" + vague + "」，应改成可观察的结果（页面/提示/列表/文案等）");
                }
            }
        }
        checkDuplicateTitles(cases, errors);
        return capped(errors);
    }

    private void checkSteps(TestCaseSet.Case c, String where, List<String> errors) {
        List<String> steps = c.steps() == null ? List.of() : c.steps();
        if (steps.stream().allMatch(TestCaseValidator::isBlank)) {
            errors.add(where + " 没有步骤");
            return;
        }
        for (String raw : steps) {
            if (isBlank(raw)) {
                continue;
            }
            for (String part : STEP_SEPARATOR.split(raw)) {
                String step = part.trim();
                if (step.isEmpty()) {
                    continue;
                }
                if (VERBS.stream().noneMatch(step::contains)) {
                    errors.add(where + " 有一句步骤没有动作动词（点击/输入/选择/查看/观察/刷新/打开等）：「"
                            + truncate(step, 24) + "」");
                }
            }
        }
    }

    private void checkDuplicateTitles(List<TestCaseSet.Case> cases, List<String> errors) {
        // 标题 bigram 集合只算一次：合并阶段 3000+ 条用例时，每对都重新算会变成几分钟的 CPU 空转
        List<Set<String>> grams = new ArrayList<>(cases.size());
        for (TestCaseSet.Case c : cases) {
            grams.add(bigrams(c.title()));
        }
        for (int i = 0; i < cases.size(); i++) {
            Set<String> x = grams.get(i);
            if (x.isEmpty()) {
                continue;
            }
            String a = cases.get(i).title();
            for (int j = i + 1; j < cases.size(); j++) {
                Set<String> y = grams.get(j);
                if (y.isEmpty()) {
                    continue;
                }
                double score = jaccard(x, y);
                if (score >= DUP_THRESHOLD) {
                    String b = cases.get(j).title();
                    errors.add(cases.get(i).id() + "「" + truncate(a, 20) + "」与 " + cases.get(j).id()
                            + "「" + truncate(b, 20) + "」标题相似度 " + Math.round(score * 100)
                            + "%，请合并或改写其中一条");
                    if (errors.size() >= MAX_ERRORS) {
                        return;
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ 工具（供测试直接断言）

    /** 期望里的模糊词；没有则返回 null。 */
    public static String vagueWord(String expected) {
        if (expected == null) {
            return null;
        }
        for (String word : VAGUE_SLOGANS) {
            if (expected.contains(word)) {
                return word;
            }
        }
        for (String word : VAGUE_ACTIONS) {
            if (expected.contains(word)) {
                return word;
            }
        }
        if (expected.contains("成功") && OBSERVABLE.stream().noneMatch(expected::contains)) {
            return "成功";
        }
        return null;
    }

    /** 标题相似度（去标点空白后的 bigram Jaccard），与 check_cases.py 口径一致。 */
    public static double titleSimilarity(String a, String b) {
        return jaccard(bigrams(a), bigrams(b));
    }

    private static double jaccard(Set<String> x, Set<String> y) {
        if (x.isEmpty() || y.isEmpty()) {
            return 0.0;
        }
        Set<String> inter = new HashSet<>(x);
        inter.retainAll(y);
        Set<String> union = new HashSet<>(x);
        union.addAll(y);
        return (double) inter.size() / union.size();
    }

    private static Set<String> bigrams(String s) {
        if (s == null) {
            return Set.of();
        }
        String cleaned = s.replaceAll("[\\s【】\\[\\]（）()，。,.:：-]", "");
        Set<String> grams = new HashSet<>();
        for (int i = 0; i + 1 < cleaned.length(); i++) {
            grams.add(cleaned.substring(i, i + 2));
        }
        return grams;
    }

    private static List<String> capped(List<String> errors) {
        if (errors.size() <= MAX_ERRORS) {
            return errors;
        }
        List<String> limited = new ArrayList<>(errors.subList(0, MAX_ERRORS));
        limited.add("……另有 " + (errors.size() - MAX_ERRORS) + " 个问题，请一并修正");
        return limited;
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
