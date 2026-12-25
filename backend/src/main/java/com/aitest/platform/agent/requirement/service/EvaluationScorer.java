package com.aitest.platform.agent.requirement.service;

import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 计分与高优截断——纯代码，模型不参与。
 * 与 sdd-benchmark 的 judge.md 口径一致：等权 pass/fail，高优只做布尔标记，不加权。
 */
@Component
public class EvaluationScorer {

    /** 高优条数上限：检查点总数的 30% 向下取整，且不超过 40。 */
    public static final int PRIORITY_CAP = 40;

    public record Score(int passCount, int failCount, int total, int priorityFailCount,
                        double parts, List<String> failedItems) {
    }

    /**
     * @param priority 高优标记（由 {@link #selectPriority} 截断后给出）
     */
    public Score score(List<JudgeReport> reports, Map<String, Boolean> priority) {
        int pass = 0;
        int fail = 0;
        int priorityFail = 0;
        List<String> failed = new java.util.ArrayList<>();

        for (JudgeReport report : reports) {
            for (JudgeReport.Item item : report.items()) {
                if (item.isPass()) {
                    pass++;
                } else {
                    fail++;
                    failed.add(item.itemId());
                    if (Boolean.TRUE.equals(priority.get(item.itemId()))) {
                        priorityFail++;
                    }
                }
            }
        }
        int total = pass + fail;
        double parts = total == 0 ? 0 : (double) pass / total;
        return new Score(pass, fail, total, priorityFail, parts, failed);
    }

    /**
     * 按上限截断模型给出的高优候选，不重新排序、不加权。
     */
    public Map<String, Boolean> selectPriority(List<DomainRubric> rubrics) {
        int total = rubrics.stream().mapToInt(r -> r.allCheckpoints().size()).sum();
        int cap = Math.min(PRIORITY_CAP, (int) Math.floor(total * 0.3));

        Map<String, Boolean> priority = new LinkedHashMap<>();
        int chosen = 0;
        for (DomainRubric rubric : rubrics) {
            for (DomainRubric.Checkpoint cp : rubric.allCheckpoints()) {
                boolean pick = cp.priorityCandidate() && chosen < cap;
                if (pick) {
                    chosen++;
                }
                priority.put(cp.id(), pick);
            }
        }
        return priority;
    }
}
