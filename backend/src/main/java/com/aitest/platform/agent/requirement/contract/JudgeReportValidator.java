package com.aitest.platform.agent.requirement.contract;

import com.aitest.platform.agent.requirement.dto.Anchor;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.SourceFile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Agent B 输出的确定性校验：全覆盖、取值合法、pass 必须有候选证据、证据行号真实。
 * 这些规则不能交给模型，否则评分会静默漂移。
 */
@Component
public class JudgeReportValidator {

    public List<String> validate(JudgeReport report, DomainRubric rubric, List<SourceFile> candidates) {
        List<String> errors = new ArrayList<>();
        if (report == null) {
            return List.of("输出为空，未返回 JudgeReport");
        }
        if (!rubric.domainId().equals(report.domainId())) {
            errors.add("domainId 不匹配：期望 " + rubric.domainId() + "，实际 " + report.domainId());
        }
        if (report.items() == null || report.items().isEmpty()) {
            return List.of("items 为空，必须逐条判定全部检查点");
        }

        List<String> expected = rubric.allCheckpoints().stream().map(DomainRubric.Checkpoint::id).toList();
        List<String> actual = report.items().stream().map(JudgeReport.Item::itemId).toList();

        for (String id : expected) {
            if (!actual.contains(id)) {
                errors.add("缺少检查点 " + id + " 的判定结果");
            }
        }
        for (String id : actual) {
            if (!expected.contains(id)) {
                errors.add("多出不存在的检查点 " + id + "（不得新增或改名）");
            }
        }
        Set<String> unique = new HashSet<>();
        for (String id : actual) {
            if (!unique.add(id)) {
                errors.add("检查点 " + id + " 被重复判定");
            }
        }

        Map<String, Integer> candidateLines = new LinkedHashMap<>();
        candidates.forEach(c -> candidateLines.put(c.path(), c.lineCount()));

        for (JudgeReport.Item item : report.items()) {
            String where = "检查点 " + item.itemId();
            if (!"pass".equals(item.verdict()) && !"fail".equals(item.verdict())) {
                errors.add(where + " 的 verdict 只能是 pass 或 fail，实际 " + item.verdict());
                continue;
            }
            List<Anchor> evidence = item.evidence() == null ? List.of() : item.evidence();
            if (item.isPass() && evidence.isEmpty()) {
                errors.add(where + " 判 pass 但没有给候选证据");
            }
            if (item.note() == null || item.note().isBlank()) {
                errors.add(where + " 缺少 note 说明");
            }
            for (Anchor anchor : evidence) {
                Integer total = candidateLines.get(anchor.file());
                if (total == null) {
                    errors.add(where + " 的证据文件不在候选集合内：" + anchor.file() + "（证据只能来自候选需求）");
                } else if (anchor.start() < 1 || anchor.end() < anchor.start() || anchor.end() > total) {
                    errors.add(where + " 的证据行号越界：" + anchor.file() + ":" + anchor.start() + "-" + anchor.end()
                            + "（该文件共 " + total + " 行）");
                }
            }
        }
        return errors;
    }
}
