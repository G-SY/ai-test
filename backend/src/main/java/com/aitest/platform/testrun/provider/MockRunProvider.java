package com.aitest.platform.testrun.provider;

import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunContext;
import com.aitest.platform.testrun.dto.RunResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 演示用提供方：不打开浏览器，按确定性规则铺出「通过 / 失败 / 阻塞」三种结论，
 * 用于没有模型网关 / 浏览器时把「建任务 → 执行 → 报告 → 导出」整条链路走通。
 * <p>
 * 仍然遵守 skill 的三条硬规则：期望模糊 → 阻塞；不可逆动作未允许 → 阻塞；缺测试素材 → 阻塞。
 * 任务上会标 provider=MOCK，避免和真实浏览器执行结果混淆。
 */
@Component
public class MockRunProvider implements RunProvider {

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public List<RunResult> run(RunContext context) {
        List<RunResult> results = new ArrayList<>();
        int index = 0;
        for (RunCase c : context.cases()) {
            RunResult blocked = RunGuard.blockedByGuard(c, context);
            if (blocked != null) {
                results.add(withEvidence(blocked, "页面文本（MOCK）：未执行"));
                index++;
                continue;
            }
            int scene = index % 4;
            String firstStep = c.steps().isEmpty() ? "打开页面" : c.steps().get(0);
            RunResult result = switch (scene) {
                case 1 -> new RunResult(c.id(), c.title(), c.priority(), "失败",
                        "期望「" + c.expected() + "」，实际页面停留在「" + context.targetUrl()
                                + "」并提示「演示数据：提交未生效」，未出现期望文案",
                        "页面文本快照（MOCK）：演示数据未包含期望文案「" + c.expected() + "」", "");
                case 3 -> new RunResult(c.id(), c.title(), c.priority(), "阻塞",
                        "卡在步骤「" + firstStep + "」：页面找不到对应元素（演示数据）", "", "");
                default -> new RunResult(c.id(), c.title(), c.priority(), "通过",
                        "页面显示与期望一致：" + c.expected(),
                        "页面文本快照（MOCK）：已看到期望中的提示文案与页面状态", "");
            };
            results.add(result);
            index++;
        }
        return results;
    }

    private static RunResult withEvidence(RunResult r, String evidence) {
        return new RunResult(r.id(), r.title(), r.priority(), r.conclusion(), r.actual(), evidence,
                r.screenshotPath());
    }
}
