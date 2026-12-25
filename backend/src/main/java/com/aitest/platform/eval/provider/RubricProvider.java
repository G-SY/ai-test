package com.aitest.platform.eval.provider;

import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.RubricReview;

import java.util.List;

/**
 * 评测能力提供方。LLM 与演示实现共用这一组出口，编排层不感知具体实现。
 */
public interface RubricProvider {

    /** 提供方名称，写入任务用于区分「真模型」与「演示数据」。 */
    String name();

    /** 阶段 1：按业务闭环划分领域。 */
    List<DomainBrief> plan(String taskTitle, String prdText);

    /** 阶段 2：为单个领域生成检查点。 */
    DomainRubric author(String taskTitle, DomainBrief domain, int index, List<DomainBrief> all, String prdText);

    /** 阶段 3：用检查点校验候选需求。 */
    JudgeReport judge(String taskTitle, DomainRubric rubric, String prdText, String candidateText);

    /** 标准自审：只出意见，不改检查点。 */
    RubricReview review(String taskTitle, DomainRubric rubric, String prdText);

    record DomainBrief(String domainId, String title, String description) {
    }
}
