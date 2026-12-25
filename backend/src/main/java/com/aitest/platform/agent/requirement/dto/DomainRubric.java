package com.aitest.platform.agent.requirement.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent A `mode=author` 的输出：单个领域的检查点正文。
 * 字段与 docs/agents/schemas/domain-rubric.schema.json 一一对应。
 */
public record DomainRubric(
        String domainId,
        int index,
        String letter,
        String title,
        Boundary boundary,
        List<RequirementGroup> groups) {

    public record Boundary(List<String> covers, List<String> excludes, List<String> onlyEvaluates) {
    }

    public record RequirementGroup(String groupId, String name, String boundary, List<Checkpoint> checkpoints) {
    }

    /**
     * 一条检查点：一个可独立判定 pass/fail 的语义单元。
     */
    public record Checkpoint(
            String id,
            String title,
            boolean priorityCandidate,
            String background,
            Criteria criteria,
            List<Anchor> anchors) {
    }

    /**
     * 审查标准的六个维度，没有依据的维度为空数组。
     */
    public record Criteria(
            List<String> trigger,
            List<String> precondition,
            List<String> behavior,
            List<String> constraint,
            List<String> result,
            List<String> permission) {
    }

    /** 展平所有检查点，便于校验与判定。 */
    public List<Checkpoint> allCheckpoints() {
        List<Checkpoint> all = new ArrayList<>();
        if (groups != null) {
            groups.forEach(group -> {
                if (group.checkpoints() != null) {
                    all.addAll(group.checkpoints());
                }
            });
        }
        return all;
    }

    /** 检查点 id -> 是否为高优候选。 */
    public java.util.Map<String, Boolean> priorityCandidates() {
        java.util.Map<String, Boolean> map = new java.util.LinkedHashMap<>();
        allCheckpoints().forEach(c -> map.put(c.id(), c.priorityCandidate()));
        return map;
    }
}
