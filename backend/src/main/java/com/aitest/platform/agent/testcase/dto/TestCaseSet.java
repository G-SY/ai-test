package com.aitest.platform.agent.testcase.dto;

import java.util.List;

/**
 * 阶段 2 产物：测试用例（列与导出 cases.md 的 6 列一一对应：编号 / 标题 / 优先级 / 前置 / 步骤 / 期望）。
 */
public record TestCaseSet(List<Case> cases) {

    public record Case(
            /** TC-<模块缩写>-<3 位序号>，如 TC-LOGIN-001 */
            String id,
            /** 覆盖的需求点编号（RP-x） */
            String pointId,
            /** 所属模块名（由编排层按分模块调用回填） */
            String module,
            /** 标题；推演类用例带【推断】前缀 */
            String title,
            /** P0 主流程 / P1 边界·校验·异常 / P2 展示与提示 */
            String priority,
            /** 前置条件：数据状态与页面位置 */
            String precondition,
            /** 步骤：一句 = 一个动作（导出时用 → 连接） */
            List<String> steps,
            /** 期望：可观察的结果 */
            String expected,
            /** 是否为推演出来的用例（需求没直接写） */
            Boolean inferred) {

        public boolean inferredFlag() {
            return Boolean.TRUE.equals(inferred)
                    || (title != null && title.contains("【推断】"));
        }

        public Case withModule(String moduleName) {
            return new Case(id, pointId, moduleName, title, priority, precondition, steps, expected,
                    inferredFlag());
        }

        public Case withTitle(String newTitle) {
            return new Case(id, pointId, module, newTitle, priority, precondition, steps, expected, inferredFlag());
        }

        public Case withInferredPrefix() {
            if (inferredFlag() && title != null && !title.contains("【推断】")) {
                return new Case(id, pointId, module, "【推断】" + title, priority, precondition, steps,
                        expected, true);
            }
            return new Case(id, pointId, module, title, priority, precondition, steps, expected, inferredFlag());
        }
    }
}
