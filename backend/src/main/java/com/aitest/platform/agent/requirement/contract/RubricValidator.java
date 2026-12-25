package com.aitest.platform.agent.requirement.contract;

import com.aitest.platform.agent.requirement.dto.Anchor;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.SourceFile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Agent A 输出的确定性校验。
 * 失败时返回的错误文本会被原样回灌给模型重试，所以每条都要说清「哪一条、错在哪」。
 */
@Component
public class RubricValidator {

    private static final Pattern DOMAIN_ID = Pattern.compile("^[a-z][a-z0-9_]{1,63}$");
    private static final Pattern GROUP_ID = Pattern.compile("^[a-z][a-z0-9_]{1,63}-G[1-9][0-9]*$");
    private static final int MAX_BEHAVIOR = 2;

    /**
     * @param rubric       模型产出的领域检查点
     * @param sources      本次来源文件（用于校验锚点是否越界/是否引用了不存在的文件）
     * @param expectedIndex 领域序号（从 1 起）
     * @param expectedLetter 领域字母（A/B/C…）
     */
    public List<String> validate(DomainRubric rubric, List<SourceFile> sources, int expectedIndex, String expectedLetter) {
        List<String> errors = new ArrayList<>();
        if (rubric == null) {
            return List.of("输出为空，未返回 DomainRubric");
        }
        if (rubric.domainId() == null || !DOMAIN_ID.matcher(rubric.domainId()).matches()) {
            errors.add("domainId 不合法：" + rubric.domainId() + "（要求小写字母+下划线）");
        }
        if (rubric.index() != expectedIndex) {
            errors.add("index 应为 " + expectedIndex + "，实际 " + rubric.index());
        }
        if (!expectedLetter.equals(rubric.letter())) {
            errors.add("letter 应为 " + expectedLetter + "，实际 " + rubric.letter());
        }
        if (rubric.boundary() == null) {
            errors.add("缺少 boundary（领域边界说明）");
        }
        if (rubric.groups() == null || rubric.groups().isEmpty()) {
            errors.add("groups 为空，至少需要一个需求组");
            return errors;
        }

        Map<String, Integer> sourceLines = new LinkedHashMap<>();
        sources.forEach(s -> sourceLines.put(s.path(), s.lineCount()));

        String idPattern = "^" + expectedLetter + "[0-9]{2}$";
        Set<String> seenIds = new HashSet<>();
        int expectedSeq = 1;

        for (DomainRubric.RequirementGroup group : rubric.groups()) {
            if (group.groupId() == null || !GROUP_ID.matcher(group.groupId()).matches()) {
                errors.add("需求组 id 不合法：" + group.groupId() + "（应形如 " + rubric.domainId() + "-G1）");
            }
            if (group.boundary() == null || group.boundary().isBlank()) {
                errors.add("需求组 " + group.groupId() + " 缺少 boundary 说明");
            }
            if (group.checkpoints() == null || group.checkpoints().isEmpty()) {
                errors.add("需求组 " + group.groupId() + " 没有任何检查点");
                continue;
            }
            for (DomainRubric.Checkpoint cp : group.checkpoints()) {
                String where = "检查点 " + cp.id();
                if (cp.id() == null || !cp.id().matches(idPattern)) {
                    errors.add(where + " 的 id 应以 " + expectedLetter + " 开头并接两位序号");
                    continue;
                }
                String expectedId = String.format("%s%02d", expectedLetter, expectedSeq++);
                if (!expectedId.equals(cp.id())) {
                    errors.add("检查点编号应连续，期望 " + expectedId + "，实际 " + cp.id());
                }
                if (!seenIds.add(cp.id())) {
                    errors.add(where + " 重复出现");
                }
                if (cp.title() == null || cp.title().isBlank()) {
                    errors.add(where + " 缺少 title");
                }
                if (cp.background() == null || cp.background().isBlank()) {
                    errors.add(where + " 缺少 background");
                }
                errors.addAll(checkCriteria(cp, where));
                errors.addAll(checkAnchors(cp, where, sourceLines));
            }
        }
        return errors;
    }

    private List<String> checkCriteria(DomainRubric.Checkpoint cp, String where) {
        List<String> errors = new ArrayList<>();
        DomainRubric.Criteria c = cp.criteria();
        if (c == null) {
            errors.add(where + " 缺少 criteria");
            return errors;
        }
        List<String> behavior = c.behavior() == null ? List.of() : c.behavior();
        if (behavior.isEmpty()) {
            errors.add(where + " 的 criteria.behavior 为空，检查点必须描述一个业务行为");
        }
        if (behavior.size() > MAX_BEHAVIOR) {
            errors.add(where + " 的 behavior 有 " + behavior.size()
                    + " 条，超过上限 " + MAX_BEHAVIOR + "：请拆成多条检查点，每条只保留一个可独立判定的语义点");
        }
        boolean hasAny = java.util.stream.Stream.of(c.trigger(), c.precondition(), behavior,
                        c.constraint(), c.result(), c.permission())
                .filter(java.util.Objects::nonNull)
                .anyMatch(list -> !list.isEmpty());
        if (!hasAny) {
            errors.add(where + " 的六个审查维度全为空");
        }
        return errors;
    }

    private List<String> checkAnchors(DomainRubric.Checkpoint cp, String where, Map<String, Integer> sourceLines) {
        List<String> errors = new ArrayList<>();
        if (cp.anchors() == null || cp.anchors().isEmpty()) {
            errors.add(where + " 缺少 anchors（必须能指回来源原文行号）");
            return errors;
        }
        for (Anchor anchor : cp.anchors()) {
            Integer total = sourceLines.get(anchor.file());
            if (total == null) {
                errors.add(where + " 的锚点文件不在来源集合内：" + anchor.file());
            } else if (anchor.start() < 1 || anchor.end() < anchor.start() || anchor.end() > total) {
                errors.add(where + " 的锚点行号越界：" + anchor.file() + ":" + anchor.start() + "-" + anchor.end()
                        + "（该文件共 " + total + " 行）");
            }
        }
        return errors;
    }
}
