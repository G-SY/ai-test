package com.aitest.platform.testrun.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.testrun.dto.RunCase;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 解析上游导出的 cases.md（6 列表：编号 / 标题 / 优先级 / 前置 / 步骤 / 期望）。
 * <p>
 * 解析口径与 skill 的 scripts/check_cases.py / check_report.py 保持一致：
 * 表头同时含「编号」和「期望」，下一行是分隔行（每格形如 ---），表体按 "|" 机械切分；
 * 步骤列按 → / -&gt; / ； / ; 拆成句子。
 */
@Component
public class MarkdownCaseParser {

    private static final Pattern SEP_CELL = Pattern.compile("^:?-{3,}:?$");
    private static final Pattern STEP_SPLIT = Pattern.compile("→|->|；|;");

    public List<RunCase> parse(String markdown) {
        List<RunCase> cases = parseQuietly(markdown);
        if (cases.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "用例文件里没解析到用例表（需要表头含「编号」「期望」的 markdown 表格，且至少一条用例）");
        }
        return cases;
    }

    /** 解析不到时返回空列表（不抛异常，供展示/测试用）。 */
    public List<RunCase> parseQuietly(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return List.of();
        }
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        List<RunCase> out = new ArrayList<>();
        for (int i = 0; i + 1 < lines.length; i++) {
            String headerLine = lines[i].trim();
            if (!headerLine.startsWith("|")) {
                continue;
            }
            List<String> header = cells(headerLine);
            if (!header.contains("编号") || !header.contains("期望")) {
                continue;
            }
            String separatorLine = lines[i + 1].trim();
            if (!separatorLine.startsWith("|")) {
                continue;
            }
            List<String> sep = cells(separatorLine);
            if (sep.isEmpty() || !sep.stream().allMatch(c -> SEP_CELL.matcher(c).matches())) {
                continue;
            }
            for (int j = i + 2; j < lines.length; j++) {
                String rowLine = lines[j].trim();
                if (!rowLine.startsWith("|")) {
                    break;
                }
                Map<String, String> row = toRow(header, cells(rowLine));
                String id = row.getOrDefault("编号", "").trim();
                if (id.isEmpty()) {
                    continue;
                }
                out.add(new RunCase(
                        id,
                        row.getOrDefault("标题", "").trim(),
                        row.getOrDefault("优先级", "").trim(),
                        row.getOrDefault("前置", "").trim(),
                        splitSteps(row.getOrDefault("步骤", "")),
                        row.getOrDefault("期望", "").trim()));
            }
            break;
        }
        return out;
    }

    private static List<String> cells(String line) {
        String s = line.trim();
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> out = new ArrayList<>();
        for (String cell : s.split("\\|", -1)) {
            out.add(cell.trim());
        }
        return out;
    }

    private static Map<String, String> toRow(List<String> header, List<String> values) {
        Map<String, String> row = new LinkedHashMap<>();
        for (int k = 0; k < header.size(); k++) {
            row.put(header.get(k), k < values.size() ? values.get(k) : "");
        }
        return row;
    }

    private static List<String> splitSteps(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> steps = new ArrayList<>();
        for (String piece : STEP_SPLIT.split(raw)) {
            String step = piece.trim();
            if (!step.isEmpty()) {
                steps.add(step);
            }
        }
        return steps;
    }
}
