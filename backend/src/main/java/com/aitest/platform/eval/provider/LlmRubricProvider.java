package com.aitest.platform.eval.provider;

import com.aitest.platform.agent.requirement.dto.DomainPlan;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.RubricReview;
import com.aitest.platform.agent.requirement.dto.SourceFile;
import com.aitest.platform.agent.requirement.service.RubricAuthorAgent;
import com.aitest.platform.agent.requirement.service.RubricJudgeAgent;
import com.aitest.platform.agent.requirement.service.RubricReviewAgent;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 真实模型提供方：包装 Agent A / Agent B。
 * <p>
 * 模型连接信息来自「系统管理 → 模型配置」中「规范需求评测」这一项；没配置或没启用时，
 * Agent 取客户端会抛出指向配置页的中文报错，绝不静默降级成演示数据。
 */
@Component
public class LlmRubricProvider implements RubricProvider {

    private final RubricAuthorAgent authorAgent;
    private final RubricJudgeAgent judgeAgent;
    private final RubricReviewAgent reviewAgent;

    public LlmRubricProvider(RubricAuthorAgent authorAgent,
                             RubricJudgeAgent judgeAgent,
                             RubricReviewAgent reviewAgent) {
        this.authorAgent = authorAgent;
        this.judgeAgent = judgeAgent;
        this.reviewAgent = reviewAgent;
    }

    @Override
    public String name() {
        return "LLM";
    }

    @Override
    public List<DomainBrief> plan(String taskTitle, String prdText) {
        DomainPlan plan = authorAgent.plan(taskTitle, sources(prdText));
        return plan.domains().stream()
                .map(d -> new DomainBrief(d.domainId(), d.title(), d.description()))
                .toList();
    }

    @Override
    public DomainRubric author(String taskTitle, DomainBrief domain, int index, List<DomainBrief> all, String prdText) {
        List<DomainPlan.DomainPlanItem> items = all.stream()
                .map(d -> new DomainPlan.DomainPlanItem(d.domainId(), d.title(), d.description(), List.of()))
                .toList();
        DomainPlan.DomainPlanItem target = new DomainPlan.DomainPlanItem(
                domain.domainId(), domain.title(), domain.description(), List.of());
        return authorAgent.author(taskTitle, target, index, items, sources(prdText));
    }

    @Override
    public JudgeReport judge(String taskTitle, DomainRubric rubric, String prdText, String candidateText) {
        return judgeAgent.judge(taskTitle, rubric, sources(prdText), List.of(new SourceFile("candidate.md", candidateText)));
    }

    @Override
    public RubricReview review(String taskTitle, DomainRubric rubric, String prdText) {
        return reviewAgent.review(taskTitle, rubric, sources(prdText));
    }

    private List<SourceFile> sources(String prdText) {
        return List.of(new SourceFile("spec.md", prdText));
    }
}
