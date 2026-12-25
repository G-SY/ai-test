package com.aitest.platform.acceptance.provider;

import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.testcase.provider.MockCaseProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 演示用提供方：不调用模型，把变更说明按句子/条目拆成验收点（AP-x），
 * 复用测试用例生成的固定场景模板铺出验收用例表。
 * <p>
 * 目的只有一个——没有模型网关时也能把「建任务 → 拆验收点 → 生成验收用例 → 导出 cases.md」整条链路走通，
 * 任务上会标记 provider=MOCK，避免和真实生成的验收用例混淆。
 */
@Component
public class MockAcceptanceProvider implements AcceptanceProvider {

    private static final Pattern BULLET = Pattern.compile("^([-*+]|\\d+[.、)]|[（(]\\d+[)）])\\s*");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("[。；;\\n]");
    private static final int MAX_POINTS = 6;

    /** 关键词 → [模块名, 缩写] */
    private static final Map<String, String[]> KEYWORDS = new LinkedHashMap<>();

    static {
        KEYWORDS.put("验证码", new String[]{"登录", "LOGIN"});
        KEYWORDS.put("登录", new String[]{"登录", "LOGIN"});
        KEYWORDS.put("注册", new String[]{"注册", "REG"});
        KEYWORDS.put("头像", new String[]{"上传", "UPLOAD"});
        KEYWORDS.put("上传", new String[]{"上传", "UPLOAD"});
        KEYWORDS.put("购物车", new String[]{"购物车", "CART"});
        KEYWORDS.put("运费", new String[]{"购物车", "CART"});
        KEYWORDS.put("订单", new String[]{"订单", "ORDER"});
        KEYWORDS.put("优惠券", new String[]{"优惠券", "CPN"});
        KEYWORDS.put("支付", new String[]{"支付", "PAY"});
    }

    private final MockCaseProvider mockCaseProvider;

    public MockAcceptanceProvider(MockCaseProvider mockCaseProvider) {
        this.mockCaseProvider = mockCaseProvider;
    }

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public PointPlan plan(String taskTitle, String changeText) {
        String text = changeText == null ? "" : changeText;
        String[] moduleAndAbbr = resolveModule(taskTitle + "\n" + text);
        List<String> quotes = new ArrayList<>();
        for (String rawLine : text.lines().toList()) {
            String line = strip(rawLine);
            if (line.length() >= 8 && !quotes.contains(shorten(line, 200))) {
                quotes.add(shorten(line, 200));
            }
            if (quotes.size() >= MAX_POINTS) {
                break;
            }
        }
        if (quotes.size() < 2) {
            for (String piece : SENTENCE_SPLIT.split(text)) {
                String line = strip(piece);
                if (line.length() >= 8 && !quotes.contains(shorten(line, 200))) {
                    quotes.add(shorten(line, 200));
                }
                if (quotes.size() >= MAX_POINTS) {
                    break;
                }
            }
        }
        if (quotes.isEmpty()) {
            String fallback = (taskTitle == null || taskTitle.isBlank() ? "变更内容" : taskTitle.trim());
            quotes.add(shorten(fallback + " 相关变更", 200));
        }

        List<PointPlan.ModuleLegend> modules = List.of(new PointPlan.ModuleLegend(moduleAndAbbr[0], moduleAndAbbr[1]));
        List<PointPlan.Point> points = new ArrayList<>();
        int seq = 1;
        for (String quote : quotes) {
            points.add(new PointPlan.Point(
                    "AP-" + seq++,
                    moduleAndAbbr[0],
                    "实现「" + shorten(quote, 36) + "」",
                    quote));
        }
        return new PointPlan(modules, points);
    }

    @Override
    public TestCaseSet cases(String taskTitle, String changeText, PointPlan plan) {
        return mockCaseProvider.cases(taskTitle, changeText, plan);
    }

    private static String[] resolveModule(String text) {
        for (Map.Entry<String, String[]> entry : KEYWORDS.entrySet()) {
            if (text.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        return new String[]{"变更内容", "CHG"};
    }

    private static String strip(String raw) {
        String value = raw == null ? "" : raw.trim();
        value = value.replaceAll("^#{1,3}\\s*", "");
        value = BULLET.matcher(value).replaceFirst("");
        return value.replaceAll("\\s+", " ").trim();
    }

    private static String shorten(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
