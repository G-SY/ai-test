package com.aitest.platform.agent.requirement.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;

/**
 * Agent B 的输出：当前领域全部检查点的 pass/fail 判定与证据。
 * 字段与 docs/agents/schemas/judge-report.schema.json 一一对应。
 */
public record JudgeReport(String domainId, List<Item> items) {

    public record Item(String itemId, String verdict, List<Anchor> evidence, String note) {

        @JsonIgnore
        public boolean isPass() {
            return "pass".equals(verdict);
        }
    }
}
