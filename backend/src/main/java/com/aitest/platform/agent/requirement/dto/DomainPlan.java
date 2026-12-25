package com.aitest.platform.agent.requirement.dto;

import java.util.List;

/**
 * Agent A `mode=plan` 的输出：按业务闭环划分的领域计划。
 */
public record DomainPlan(List<DomainPlanItem> domains) {

    public record DomainPlanItem(String domainId, String title, String description, List<Anchor> sourceAnchors) {
    }
}
