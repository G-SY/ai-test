package com.aitest.platform.testrun.provider;

import com.aitest.platform.agent.testcase.contract.TestCaseValidator;
import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunContext;
import com.aitest.platform.testrun.dto.RunResult;

import java.util.List;

/**
 * 执行前的确定性拦截（skill 里「哪些情况需要确认」的可机判部分）：
 * <ul>
 *   <li>期望本身不可观察（「操作成功」这类模糊词）→ 阻塞 / 无法判定，不猜通过；</li>
 *   <li>步骤含不可逆动作（删除 / 支付 / 提交订单 / 发短信 …）且任务未允许 → 阻塞，不执行；</li>
 *   <li>步骤要上传文件但任务没给测试素材目录 → 阻塞，不猜文件；</li>
 *   <li>每条用例必须有结论，不允许「没跑到」而不写原因。</li>
 * </ul>
 */
public final class RunGuard {

    private static final List<String> IRREVERSIBLE = List.of(
            "删除", "支付", "提交订单", "下单", "退款", "发短信", "发送短信", "清空", "重置密码", "注销");

    private RunGuard() {
    }

    /** 步骤里的不可逆动作关键词；没有则返回 null。 */
    public static String irreversibleWord(RunCase c) {
        for (String step : c.steps()) {
            for (String word : IRREVERSIBLE) {
                if (step.contains(word)) {
                    return word;
                }
            }
        }
        return null;
    }

    /** 期望里的模糊词；没有则返回 null。 */
    public static String vagueWord(RunCase c) {
        return TestCaseValidator.vagueWord(c.expected());
    }

    public static boolean needsAssets(RunCase c) {
        return c.steps().stream().anyMatch(s -> s.contains("上传") || s.contains("选择文件") || s.contains("附件"));
    }

    /** 返回拦截结果；可以继续执行则返回 null。 */
    public static RunResult blockedByGuard(RunCase c, RunContext ctx) {
        String vague = vagueWord(c);
        if (vague != null) {
            return blocked(c, "阻塞", "期望写成「" + c.expected() + "」，不可观察（含模糊词「" + vague
                    + "」），无法与页面实际状态对照", "");
        }
        String word = irreversibleWord(c);
        if (word != null && !ctx.allowIrreversible()) {
            return blocked(c, "阻塞", "步骤包含不可逆动作「" + word
                    + "」，任务未开启「允许不可逆动作」，按 skill 规则不执行该条", "");
        }
        if (needsAssets(c) && (ctx.assetsPath() == null || ctx.assetsPath().isBlank())) {
            return blocked(c, "阻塞", "步骤需要上传本地文件，但任务没有提供「测试素材目录」，不猜文件大小 / 类型", "");
        }
        return null;
    }

    public static RunResult blocked(RunCase c, String conclusion, String actual, String evidence) {
        return new RunResult(c.id(), c.title(), c.priority(), conclusion, actual, evidence, "");
    }
}
