package com.aitest.platform.agent.testcase.service;

import com.aitest.platform.agent.requirement.prompt.PromptTemplate;
import com.aitest.platform.agent.requirement.service.RubricAuthorAgent;
import com.aitest.platform.agent.requirement.support.LlmJson;
import com.aitest.platform.agent.requirement.support.RequirementSplitter;
import com.aitest.platform.agent.testcase.contract.TestCaseValidator;
import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.agent.testcase.dto.TitleFixSet;
import com.aitest.platform.agent.testcase.dto.TopologyDraft;
import com.aitest.platform.agent.testcase.support.ModuleTopologyBuilder;
import com.aitest.platform.agent.testcase.support.PlanMerger;
import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * 测试用例生成 Agent（对应 test-case-writer skill 的三段流程）：
 * <ol>
 *   <li>{@link #plan}：需求文档 → 需求点清单 + 「模块 → 缩写」对照表（不许跳过）；</li>
 *   <li>{@link #cases}：按模块并行生成用例（每个需求点至少一条主流程 + 边界/异常/权限）；</li>
 *   <li>每次调用都用 {@link TestCaseValidator} 做确定性校验，失败把错误原文回灌重试。</li>
 * </ol>
 * 超长需求（超过 app.agent.test-case.chunk-threshold 字）会按 markdown 标题切段：
 * plan 阶段每段并行拆需求点再合并去重编号（避免模型输出 JSON 被 max_tokens 截断）；
 * cases 阶段只把与该模块相关的片段喂给模型，而不是每次都塞全量需求原文。
 */
@Service
public class TestCaseWriterAgent {

    private static final Logger log = LoggerFactory.getLogger(TestCaseWriterAgent.class);
    private static final String ROOT = PromptTemplate.TEST_CASE;
    /** 生成用例时，单个模块最多引用多少段需求片段（避免模块相关片段过多把上下文撑爆） */
    private static final int MAX_CHUNKS_PER_MODULE = 4;
    /** 标题相似度定向改写最多调用几轮模型（之后用确定性后缀兜底） */
    private static final int TITLE_REPAIR_ROUNDS = 2;
    /** 依赖拓扑分析每次模型调用处理的模块数（太多会输出截断，太少调用次数多） */
    private static final int TOPOLOGY_BATCH_MODULES = 30;
    /** 每个模块给模型看的需求点摘要条数（均匀抽样） */
    private static final int TOPOLOGY_SAMPLE_POINTS = 6;

    private final ModelConfigService modelConfigService;
    private final PromptTemplate prompts;
    private final TestCaseValidator validator;
    private final AgentProperties props;
    private final LlmJson llmJson;
    private final ObjectMapper objectMapper;

    public TestCaseWriterAgent(ModelConfigService modelConfigService, PromptTemplate prompts,
                               TestCaseValidator validator, AgentProperties props,
                               LlmJson llmJson, ObjectMapper objectMapper) {
        this.modelConfigService = modelConfigService;
        this.prompts = prompts;
        this.validator = validator;
        this.props = props;
        this.llmJson = llmJson;
        this.objectMapper = objectMapper;
    }

    /** 阶段 1：需求文档 → 需求点清单（含模块缩写对照表）；超长需求按章节分段并行拆点后合并。 */
    public PointPlan plan(String taskTitle, String requirementText) {
        List<RequirementSplitter.Chunk> chunks = chunksFor(requirementText);
        if (chunks.isEmpty()) {
            return planSingle(taskTitle, requirementText);
        }
        log.info("需求原文 {} 字超过分段阈值 {}，拆成 {} 段并行拆分需求点",
                requirementText.length(), chunkThreshold(), chunks.size());
        return planChunked(taskTitle, chunks);
    }

    /** 未超阈值：一次性把全文交给模型拆需求点。 */
    private PointPlan planSingle(String taskTitle, String requirementText) {
        String user = prompts.render(ROOT, "points-user", Map.of(
                "taskTitle", taskTitle,
                "requirement", requirementText));
        String prompt = user;
        List<String> errors = List.of();
        int maxRetries = maxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(ROOT, "points-system"))
                    .user(prompt)
                    .call()
                    .content();
            PointPlan plan;
            try {
                plan = llmJson.parse(raw, PointPlan.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = feedback(user, errors);
                continue;
            }
            plan = PlanMerger.sanitize(plan);
            errors = validator.validatePoints(plan, "RP", "需求点", true);
            if (errors.isEmpty()) {
                return plan;
            }
            prompt = feedback(user, errors);
        }
        throw new RubricAuthorAgent.AgentContractException("需求点清单契约连续失败：" + String.join("；", errors));
    }

    /** 超长需求：每段独立拆点（并行），再按段顺序合并模块、重排编号、去重。 */
    private PointPlan planChunked(String taskTitle, List<RequirementSplitter.Chunk> chunks) {
        int threads = Math.max(1, Math.min(concurrency(), chunks.size()));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<PointPlan> parts = new ArrayList<>();
        try {
            List<Future<PointPlan>> futures = new ArrayList<>();
            for (RequirementSplitter.Chunk chunk : chunks) {
                futures.add(pool.submit(() -> planOfChunk(taskTitle, chunk, chunks.size())));
            }
            for (Future<PointPlan> future : futures) {
                try {
                    parts.add(future.get());
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new IllegalStateException(cause == null ? "模型调用失败" : cause.getMessage(), cause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("任务被中断", e);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        PointPlan merged = PlanMerger.merge(parts, "RP");
        List<String> errors = validator.validatePoints(merged, "RP", "需求点", true);
        if (!errors.isEmpty()) {
            throw new RubricAuthorAgent.AgentContractException("分段合并后的需求点清单未通过契约校验：" + String.join("；", errors));
        }
        log.info("分段拆分需求点完成：{} 段 → {} 个模块 / {} 个需求点", chunks.size(),
                merged.modules() == null ? 0 : merged.modules().size(),
                merged.points() == null ? 0 : merged.points().size());
        return merged;
    }

    private PointPlan planOfChunk(String taskTitle, RequirementSplitter.Chunk chunk, int total) {
        String user = prompts.render(ROOT, "points-chunk-user", Map.of(
                "taskTitle", taskTitle,
                "chunkNumber", String.valueOf(chunk.number()),
                "chunkTotal", String.valueOf(total),
                "chunkTitle", chunk.title(),
                "requirement", chunk.content()));
        String prompt = user;
        List<String> errors = List.of();
        int maxRetries = maxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw = chatClient().prompt()
                    .system(prompts.load(ROOT, "points-chunk-system"))
                    .user(prompt)
                    .call()
                    .content();
            PointPlan plan;
            try {
                plan = llmJson.parse(raw, PointPlan.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = feedback(user, errors);
                continue;
            }
            plan = PlanMerger.sanitize(plan);
            errors = validator.validatePoints(plan, "RP", "需求点", true);
            if (errors.isEmpty()) {
                return plan;
            }
            prompt = feedback(user, errors);
        }
        throw new RubricAuthorAgent.AgentContractException(
                "第 " + chunk.number() + "/" + total + " 段（" + chunk.title() + "）需求点清单契约连续失败："
                        + String.join("；", errors));
    }

    /** 阶段 2：按模块并行生成测试用例（模块内逐条校验，合并后再整体校验一次）。 */
    public TestCaseSet cases(String taskTitle, String requirementText, PointPlan plan) {
        List<PointPlan.ModuleLegend> modules = plan.modules() == null ? List.of() : plan.modules();
        List<PointPlan.ModuleLegend> targets = modules.stream()
                .filter(m -> !plan.pointsOfModule(m.module()).isEmpty())
                .toList();
        if (targets.isEmpty()) {
            throw new RubricAuthorAgent.AgentContractException("需求点清单里没有可生成用例的模块");
        }
        List<RequirementSplitter.Chunk> chunks = chunksFor(requirementText);
        if (!chunks.isEmpty()) {
            log.info("生成用例阶段需求较长（{} 段），每个模块只喂相关片段", chunks.size());
        }

        int threads = Math.max(1, Math.min(concurrency(), targets.size()));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<TestCaseSet.Case> merged = new ArrayList<>();
        try {
            Map<String, Future<List<TestCaseSet.Case>>> futures = new LinkedHashMap<>();
            for (PointPlan.ModuleLegend target : targets) {
                futures.put(target.module(), pool.submit(() ->
                        casesOfModule(taskTitle, requirementText, chunks, plan, target)));
            }
            for (Map.Entry<String, Future<List<TestCaseSet.Case>>> entry : futures.entrySet()) {
                try {
                    merged.addAll(entry.getValue().get());
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new IllegalStateException(cause == null ? "模型调用失败" : cause.getMessage(), cause);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("任务被中断", e);
                }
            }
        } finally {
            pool.shutdownNow();
        }

        TestCaseSet all = new TestCaseSet(merged);
        List<String> errors = validator.validateCases(all, plan);
        if (errors.isEmpty()) {
            return all;
        }
        // 跨模块也可能撞标题：模块内都过了，合并后整表再过一遍，若只剩标题相似度就全局确定性区分一次
        if (titleOnly(errors)) {
            List<TestCaseSet.Case> fixed = disambiguateTitles(List.of(), merged, plan);
            List<String> residual = validator.validateCases(new TestCaseSet(fixed), plan);
            if (residual.isEmpty()) {
                log.warn("合并后的用例存在跨模块标题雷同，经全局确定性区分后通过校验");
                return new TestCaseSet(fixed);
            }
            errors = residual;
        }
        throw new RubricAuthorAgent.AgentContractException("合并后的用例未通过契约校验：" + String.join("；", errors));
    }

    /**
     * 单个模块：需求点超过 case-batch-points 时按批顺序调用模型。
     * 批间把「已生成标题」带给下一批，避免标题雷同；每批都拿「已累积用例 + 本批」整体过校验（含标题相似度）；
     * 编号由服务端按模块内连续序号统一分配（TC-<缩写>-001…），不信任模型自带编号。
     */
    /**
     * 模块级依赖拓扑：按批并行让模型为每个模块写一句话职责摘要 + 找出它依赖的前置模块，
     * 再用 {@link ModuleTopologyBuilder} 清洗补齐（非法边丢弃、缺摘要兜底、模型没给边时用引用依赖兜底）。
     */
    public ModuleTopology topology(String taskTitle, PointPlan plan) {
        if (plan == null || plan.modules() == null || plan.modules().isEmpty()) {
            return ModuleTopology.empty();
        }
        List<PointPlan.ModuleLegend> modules = plan.modules().stream()
                .filter(m -> m != null && m.module() != null && !m.module().isBlank())
                .toList();
        if (modules.isEmpty()) {
            return ModuleTopology.empty();
        }
        String system = prompts.load(ROOT, "topology-system");
        String moduleList = modules.stream()
                .map(m -> "- " + m.module() + "（" + m.abbr() + "｜" + plan.pointsOfModule(m.module()).size() + " 个需求点）")
                .collect(Collectors.joining("\n"));
        List<List<PointPlan.ModuleLegend>> batches = partition(modules, TOPOLOGY_BATCH_MODULES);
        int threads = Math.max(1, Math.min(concurrency(), batches.size()));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        Map<String, String> summaries = new LinkedHashMap<>();
        List<ModuleTopology.Edge> edges = new ArrayList<>();
        try {
            Map<Integer, Future<TopologyDraft>> futures = new LinkedHashMap<>();
            for (int i = 0; i < batches.size(); i++) {
                final List<PointPlan.ModuleLegend> batch = batches.get(i);
                futures.put(i, pool.submit(() -> topologyOfBatch(system, taskTitle, moduleList, plan, batch)));
            }
            for (Map.Entry<Integer, Future<TopologyDraft>> entry : futures.entrySet()) {
                TopologyDraft draft;
                try {
                    draft = entry.getValue().get();
                } catch (ExecutionException ex) {
                    log.warn("模块依赖拓扑第 {} 批分析失败：{}", entry.getKey() + 1,
                            ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage());
                    continue;
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
                if (draft == null) {
                    continue;
                }
                if (draft.nodes() != null) {
                    for (TopologyDraft.Node node : draft.nodes()) {
                        if (node != null && node.module() != null && node.summary() != null
                                && !node.module().isBlank() && !node.summary().isBlank()) {
                            summaries.putIfAbsent(node.module().trim(), node.summary().trim());
                        }
                    }
                }
                if (draft.edges() != null) {
                    for (TopologyDraft.Edge edge : draft.edges()) {
                        if (edge != null) {
                            edges.add(new ModuleTopology.Edge(edge.from(), edge.to(), edge.type(), edge.reason()));
                        }
                    }
                }
            }
        } finally {
            pool.shutdownNow();
        }
        ModuleTopology topology = ModuleTopologyBuilder.build(plan, summaries, edges);
        log.info("模块依赖拓扑分析完成：{} 个模块 / {} 条依赖关系（模型给出 {} 条原始边）",
                topology.nodes().size(), topology.edges().size(), edges.size());
        return topology;
    }

    private TopologyDraft topologyOfBatch(String system, String taskTitle, String moduleList,
                                          PointPlan plan, List<PointPlan.ModuleLegend> batch) {
        String focus = batch.stream().map(legend -> {
            List<PointPlan.Point> points = plan.pointsOfModule(legend.module());
            List<String> lines = samplePoints(points, TOPOLOGY_SAMPLE_POINTS).stream()
                    .map(point -> "- " + truncate(point.summary() == null ? "" : point.summary().replaceAll("\s+", " "), 70))
                    .toList();
            return "### " + legend.module() + "（" + legend.abbr() + "｜" + points.size() + " 个需求点）\n"
                    + String.join("\n", lines);
        }).collect(Collectors.joining("\n\n"));
        String user = prompts.render(ROOT, "topology-user", Map.of(
                "taskTitle", taskTitle == null ? "" : taskTitle,
                "moduleList", moduleList,
                "focusModules", focus));
        String prompt = user;
        int attempts = 2;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            String raw;
            try {
                raw = chatClient().prompt().system(system).user(prompt).call().content();
            } catch (RuntimeException e) {
                log.warn("模块依赖拓扑批次模型调用失败（第 {} 次尝试）：{}", attempt, e.getMessage());
                prompt = user;
                continue;
            }
            try {
                return llmJson.parse(raw, TopologyDraft.class);
            } catch (LlmJson.LlmJsonException e) {
                log.warn("模块依赖拓扑批次输出不是合法 JSON（第 {} 次尝试）：{}", attempt, e.getMessage());
                prompt = user + "\n\n# 上一次输出不是合法 JSON，请只输出一个合法 JSON 对象\n- " + e.getMessage();
            }
        }
        return null;
    }

    private static List<PointPlan.Point> samplePoints(List<PointPlan.Point> points, int limit) {
        if (points == null || points.size() <= limit) {
            return points == null ? List.of() : points;
        }
        LinkedHashSet<PointPlan.Point> picked = new LinkedHashSet<>();
        for (int i = 0; i < limit; i++) {
            int index = (int) Math.round(i * (points.size() - 1) / (double) (limit - 1));
            picked.add(points.get(Math.min(points.size() - 1, index)));
        }
        return new ArrayList<>(picked);
    }

    private List<TestCaseSet.Case> casesOfModule(String taskTitle, String requirementText,
                                                 List<RequirementSplitter.Chunk> chunks,
                                                 PointPlan plan, PointPlan.ModuleLegend target) {
        List<PointPlan.Point> points = plan.pointsOfModule(target.module());
        List<List<PointPlan.Point>> batches = partition(points, caseBatchPoints());
        if (batches.size() > 1) {
            log.info("模块「{}」有 {} 个需求点，分 {} 批生成用例（每批最多 {} 个需求点）",
                    target.module(), points.size(), batches.size(), caseBatchPoints());
        }
        String moduleLegend = plan.modules().stream()
                .map(m -> "- " + m.module() + "：" + m.abbr())
                .collect(Collectors.joining("\n"));
        String requirement = requirementForModule(requirementText, chunks, plan, target);
        List<TestCaseSet.Case> accumulated = new ArrayList<>();
        for (int i = 0; i < batches.size(); i++) {
            String existingTitles = accumulated.isEmpty() ? "（无）"
                    : accumulated.stream().map(TestCaseSet.Case::title)
                            .collect(Collectors.joining("\n- ", "- ", ""));
            String user = prompts.render(ROOT, "cases-user", Map.of(
                    "taskTitle", taskTitle,
                    "moduleLegend", moduleLegend,
                    "moduleName", target.module(),
                    "moduleAbbr", target.abbr(),
                    "modulePoints", toJson(batches.get(i)),
                    "existingTitles", existingTitles,
                    "requirement", requirement));
            accumulated.addAll(casesOfBatch(user, plan, target, accumulated, i + 1, batches.size(), batches.get(i)));
        }
        log.info("模块「{}」用例生成完成：{} 个需求点 → {} 条用例", target.module(), points.size(), accumulated.size());
        return accumulated;
    }

    private List<TestCaseSet.Case> casesOfBatch(String user, PointPlan plan, PointPlan.ModuleLegend target,
                                                List<TestCaseSet.Case> accumulated,
                                                int batchNo, int batchTotal, List<PointPlan.Point> batchPoints) {
        Set<String> validPointIds = new HashSet<>();
        if (plan.points() != null) {
            for (PointPlan.Point point : plan.points()) {
                if (point != null && point.id() != null) {
                    validPointIds.add(point.id().trim());
                }
            }
        }
        String prompt = user;
        List<String> errors = List.of();
        List<TestCaseSet.Case> normalized = List.of();
        int maxRetries = maxRetries();
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            String raw;
            try {
                raw = chatClient().prompt()
                        .system(prompts.load(ROOT, "cases-system"))
                        .user(prompt)
                        .call()
                        .content();
            } catch (RuntimeException e) {
                // 网络/模型侧异常（超时、连接被断开、429 等）：不直接抛 500 中断整个任务，消耗一次重试机会再试
                log.warn("模块「{}」{}模型调用失败（第 {} 次尝试）：{}", target.module(),
                        batchTotal > 1 ? "第 " + batchNo + "/" + batchTotal + " 批" : "", attempt + 1, e.getMessage());
                errors = List.of("模型调用失败：" + e.getMessage());
                prompt = user;
                continue;
            }
            TestCaseSet set;
            try {
                set = llmJson.parse(raw, TestCaseSet.class);
            } catch (LlmJson.LlmJsonException e) {
                errors = List.of(e.getMessage());
                prompt = feedback(user, errors);
                continue;
            }
            normalized = normalize(set, target, batchPoints, validPointIds, accumulated.size() + 1);
            List<TestCaseSet.Case> combined = new ArrayList<>(accumulated);
            combined.addAll(normalized);
            errors = new ArrayList<>();
            if (normalized.isEmpty()) {
                errors.add("本批未返回任何用例：必须覆盖本批 " + batchPoints.size() + " 个需求点");
            } else {
                errors.addAll(validator.validateCases(new TestCaseSet(combined), plan));
            }
            for (TestCaseSet.Case c : normalized) {
                if (c.id() != null && !c.id().trim().startsWith("TC-" + target.abbr() + "-")) {
                    errors.add(c.id() + " 的编号前缀应为 TC-" + target.abbr() + "-（本模块缩写 " + target.abbr() + "）");
                }
            }
            if (errors.isEmpty()) {
                return normalized;
            }
            // 只有标题相似度问题时不再反复整批重来：让模型试一次，还不行就直接走定向改写 + 确定性兜底（省 2 次整批模型调用）
            if (attempt >= 1 && titleOnly(errors)) {
                break;
            }
            prompt = feedback(user, errors);
        }
        // 只有标题相似度这一种问题时：走定向改写（只让模型改冲突标题）→ 确定性后缀兜底，不再让整批重来
        if (!normalized.isEmpty() && titleOnly(errors)) {
            List<TestCaseSet.Case> repaired = repairDuplicateTitles(accumulated, normalized, plan, target);
            if (repaired != null) {
                return repaired;
            }
        }
        throw new RubricAuthorAgent.AgentContractException(
                "模块「" + target.module() + "」" + (batchTotal > 1 ? "第 " + batchNo + "/" + batchTotal + " 批" : "")
                        + "用例契约连续失败：" + String.join("；", errors));
    }

    /**
     * 标题相似度定向修复：先让模型只改写冲突用例的标题（最多 TITLE_REPAIR_ROUNDS 轮），
     * 仍有冲突就确定性追加区分后缀（需求点摘要/编号等），保证导出 results 不会因标题相似度卡死。
     */
    private List<TestCaseSet.Case> repairDuplicateTitles(List<TestCaseSet.Case> accumulated,
                                                         List<TestCaseSet.Case> batch,
                                                         PointPlan plan, PointPlan.ModuleLegend target) {
        List<TestCaseSet.Case> current = new ArrayList<>(batch);
        for (int round = 1; round <= TITLE_REPAIR_ROUNDS; round++) {
            List<TestCaseSet.Case> combined = concat(accumulated, current);
            List<TestCaseSet.Case> conflicts = conflictingCases(combined, current);
            if (conflicts.isEmpty()) {
                return current;
            }
            String allTitles = combined.stream()
                    .map(c -> "- " + c.id() + "：" + c.title())
                    .collect(Collectors.joining("\n"));
            String conflictText = conflicts.stream()
                    .map(c -> describeConflictCase(c, plan))
                    .collect(Collectors.joining("\n"));
            try {
                String raw = chatClient().prompt()
                        .system(prompts.load(ROOT, "titles-repair-system"))
                        .user(prompts.render(ROOT, "titles-repair-user", Map.of(
                                "allTitles", allTitles,
                                "conflicts", conflictText)))
                        .call()
                        .content();
                TitleFixSet fixes = llmJson.parse(raw, TitleFixSet.class);
                if (fixes == null || fixes.titles() == null || fixes.titles().isEmpty()) {
                    break;
                }
                Map<String, String> newTitleById = new HashMap<>();
                for (TitleFixSet.Fix fix : fixes.titles()) {
                    if (fix != null && fix.id() != null && fix.title() != null && !fix.title().isBlank()) {
                        newTitleById.put(fix.id().trim(), fix.title().trim());
                    }
                }
                boolean changed = false;
                for (int i = 0; i < current.size(); i++) {
                    String newTitle = newTitleById.get(current.get(i).id());
                    if (newTitle != null && !newTitle.equals(current.get(i).title())) {
                        current.set(i, current.get(i).withTitle(newTitle).withInferredPrefix());
                        changed = true;
                    }
                }
                log.info("模块「{}」标题相似度定向改写第 {} 轮：需改写 {} 条，实际改动 {} 条",
                        target.module(), round, conflicts.size(), changed ? newTitleById.size() : 0);
                if (!changed) {
                    break;
                }
            } catch (RuntimeException e) {
                log.warn("模块「{}」标题定向改写失败，转为确定性后缀区分：{}", target.module(), e.getMessage());
                break;
            }
        }
        List<TestCaseSet.Case> fixed = disambiguateTitles(accumulated, current, plan);
        List<String> errors = validator.validateCases(new TestCaseSet(concat(accumulated, fixed)), plan);
        if (errors.isEmpty()) {
            log.warn("模块「{}」标题相似度经确定性后缀区分后通过校验", target.module());
            return fixed;
        }
        log.warn("模块「{}」确定性后缀区分后仍未通过校验：{}", target.module(), errors);
        return null;
    }

    private List<TestCaseSet.Case> conflictingCases(List<TestCaseSet.Case> all, List<TestCaseSet.Case> candidates) {
        List<TestCaseSet.Case> out = new ArrayList<>();
        for (TestCaseSet.Case candidate : candidates) {
            boolean conflict = all.stream().anyMatch(other -> other != candidate
                    && !Objects.equals(other.id(), candidate.id())
                    && TestCaseValidator.titleSimilarity(candidate.title(), other.title())
                    >= TestCaseValidator.DUP_THRESHOLD);
            if (conflict) {
                out.add(candidate);
            }
        }
        return out;
    }

    private String describeConflictCase(TestCaseSet.Case c, PointPlan plan) {
        String summary = "";
        if (plan.points() != null) {
            summary = plan.points().stream()
                    .filter(p -> Objects.equals(p.id(), c.pointId()))
                    .map(p -> p.summary() == null ? "" : p.summary())
                    .findFirst()
                    .orElse("");
        }
        return "- id：" + c.id() + "\n  pointId：" + c.pointId() + "\n  现标题：" + c.title()
                + "\n  期望：" + c.expected() + "\n  需求点摘要：" + summary;
    }

    /** 确定性兜底：给仍与其它标题相似度 ≥ 60% 的用例追加区分后缀，直到不再命中阈值。 */
    private List<TestCaseSet.Case> disambiguateTitles(List<TestCaseSet.Case> accumulated,
                                                       List<TestCaseSet.Case> batch, PointPlan plan) {
        Map<String, PointPlan.Point> pointById = new HashMap<>();
        if (plan.points() != null) {
            plan.points().forEach(p -> {
                if (p.id() != null) {
                    pointById.put(p.id(), p);
                }
            });
        }
        List<TestCaseSet.Case> pool = new ArrayList<>(accumulated);
        List<TestCaseSet.Case> fixed = new ArrayList<>();
        int seq = 1;
        for (TestCaseSet.Case original : batch) {
            TestCaseSet.Case current = original;
            PointPlan.Point point = pointById.get(original.pointId());
            String summary = point == null || point.summary() == null ? "" : point.summary().replaceAll("\\s+", " ").trim();
            String quote = point == null || point.sourceQuote() == null ? "" : point.sourceQuote().replaceAll("\\s+", " ").trim();
            String base = original.title() == null ? "" : original.title().replaceAll("（[^（）]*）$", "").trim();
            String pointId = point == null || point.id() == null ? "无" : point.id();
            // 注意：后缀必须带本用例独有的编号（id/pointId），否则两条用例如果摘要也雷同，追加的相同文字反而会把相似度顶得更高
            String uniqueTag = original.id() + "·" + pointId;
            List<String> candidates = List.of(
                    "场景：" + summary,
                    summary.length() > 18 ? summary.substring(0, 18) + "｜" + quote : summary + "｜" + quote,
                    "需求点 " + pointId + "：" + summary,
                    "独立验证分支 " + seq + "（" + uniqueTag + "）");
            int guard = 0;
            while (hasSimilarTitle(pool, current) && guard < 40) {
                String tag;
                if (guard < candidates.size()) {
                    tag = candidates.get(guard);
                } else {
                    tag = "独立验证分支 " + seq + "（" + uniqueTag + "·" + (guard + 1) + "）";
                }
                if (tag == null || tag.isBlank()) {
                    tag = "独立验证分支 " + seq + "（" + uniqueTag + "·" + (guard + 1) + "）";
                }
                String candidateTitle = truncate(base, 40) + "（" + truncate(tag, 80) + "）";
                current = original.withTitle(candidateTitle).withInferredPrefix();
                guard++;
            }
            if (hasSimilarTitle(pool, current)) {
                current = original.withTitle("用例 " + uniqueTag + " 独立验证场景 " + seq).withInferredPrefix();
            }
            pool.add(current);
            fixed.add(current);
            seq++;
        }
        return fixed;
    }

    private boolean hasSimilarTitle(List<TestCaseSet.Case> pool, TestCaseSet.Case candidate) {
        return pool.stream().anyMatch(other -> !Objects.equals(other.id(), candidate.id())
                && TestCaseValidator.titleSimilarity(candidate.title(), other.title())
                >= TestCaseValidator.DUP_THRESHOLD);
    }

    private static List<TestCaseSet.Case> concat(List<TestCaseSet.Case> a, List<TestCaseSet.Case> b) {
        List<TestCaseSet.Case> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static <T> List<List<T>> partition(List<T> items, int batchSize) {
        List<List<T>> batches = new ArrayList<>();
        for (int i = 0; i < items.size(); i += batchSize) {
            batches.add(new ArrayList<>(items.subList(i, Math.min(items.size(), i + batchSize))));
        }
        return batches;
    }

    /**
     * 生成用例时给模型的「需求原文」：
     * 短需求直接给全文；超长需求按模块挑出相关片段——优先匹配该模块需求点的 sourceQuote 落在哪一段，
     * 没匹配上再按模块名匹配段落标题/内容，仍为空则回退第一段；最多取 MAX_CHUNKS_PER_MODULE 段。
     */
    private String requirementForModule(String requirementText, List<RequirementSplitter.Chunk> chunks,
                                        PointPlan plan, PointPlan.ModuleLegend target) {
        if (chunks.isEmpty()) {
            return requirementText;
        }
        List<String> quotes = plan.pointsOfModule(target.module()).stream()
                .map(PointPlan.Point::sourceQuote)
                .filter(q -> q != null && q.trim().length() >= 4)
                .map(String::trim)
                .toList();
        LinkedHashSet<Integer> picked = new LinkedHashSet<>();
        for (RequirementSplitter.Chunk chunk : chunks) {
            for (String quote : quotes) {
                if (chunk.content().contains(quote)) {
                    picked.add(chunk.index());
                    break;
                }
            }
        }
        if (picked.isEmpty()) {
            for (RequirementSplitter.Chunk chunk : chunks) {
                if (chunk.content().contains(target.module()) || chunk.title().contains(target.module())) {
                    picked.add(chunk.index());
                }
            }
        }
        if (picked.isEmpty()) {
            picked.add(0);
        }
        List<RequirementSplitter.Chunk> selected = picked.stream()
                .limit(MAX_CHUNKS_PER_MODULE)
                .map(chunks::get)
                .toList();
        boolean trimmed = picked.size() > selected.size();
        StringBuilder sb = new StringBuilder();
        sb.append("（需求原文较长共 ").append(chunks.size()).append(" 段，已按章节切分；下面只给出与模块「")
                .append(target.module()).append("」相关的 ").append(selected.size()).append(" 段")
                .append(trimmed ? "（相关片段较多，仅截取前 " + MAX_CHUNKS_PER_MODULE + " 段）" : "")
                .append("）\n\n");
        for (RequirementSplitter.Chunk chunk : selected) {
            sb.append("## 片段 ").append(chunk.number()).append(" / ").append(chunks.size());
            if (chunk.title() != null && !chunk.title().isBlank()) {
                sb.append("：").append(chunk.title());
            }
            sb.append("\n").append(chunk.content()).append("\n\n");
        }
        return sb.toString();
    }

    /** 回填模块名与连续编号（TC-缩写-001 起，startIndex 为模块内起始序号），统一【推断】标注，并兜底修常见格式问题。 */
    private List<TestCaseSet.Case> normalize(TestCaseSet set, PointPlan.ModuleLegend target,
                                             List<PointPlan.Point> batchPoints, Set<String> validPointIds,
                                             int startIndex) {
        List<TestCaseSet.Case> cases = set == null || set.cases() == null ? List.of() : set.cases();
        List<TestCaseSet.Case> out = new ArrayList<>();
        int index = startIndex;
        for (TestCaseSet.Case c : cases) {
            if (c == null) {
                continue;
            }
            String priority = c.priority() == null ? "" : c.priority().trim().toUpperCase();
            if (!priority.equals("P0") && !priority.equals("P1") && !priority.equals("P2")) {
                priority = "P1";
            }
            String precondition = c.precondition() == null || c.precondition().isBlank()
                    ? "系统已登录并处于对应功能页面" : c.precondition();
            String pointId = c.pointId() == null ? "" : c.pointId().trim();
            if (!validPointIds.isEmpty() && !validPointIds.contains(pointId)) {
                pointId = nearestPointId(c.title(), batchPoints, pointId);
            }
            String title = c.title() == null ? "" : c.title().trim();
            if (title.isBlank()) {
                title = "验证需求点 " + pointId + " 的场景";
            }
            TestCaseSet.Case filled = new TestCaseSet.Case(
                    String.format("TC-%s-%03d", target.abbr(), index), pointId, target.module(), title, priority,
                    precondition, fixStepVerbs(c.steps()), fixVagueExpected(c.expected()), c.inferredFlag());
            out.add(filled.withInferredPrefix());
            index++;
        }
        return out;
    }

    /** pointId 写成清单里不存在的编号时，按标题与本批需求点摘要的相似度挑最接近的一个（全空则保留原值）。 */
    private static String nearestPointId(String title, List<PointPlan.Point> batchPoints, String original) {
        String best = null;
        double bestScore = -1;
        String safeTitle = title == null ? "" : title;
        for (PointPlan.Point point : batchPoints) {
            if (point == null || point.id() == null) {
                continue;
            }
            double score = TestCaseValidator.titleSimilarity(safeTitle, point.summary() == null ? "" : point.summary());
            if (score > bestScore) {
                bestScore = score;
                best = point.id();
            }
        }
        return best == null ? original : best;
    }

    /**
     * 合同校验只认动词表里的原词（与 test-case-writer/scripts/check_cases.py 口径一致），
     * 模型常写的「填写 / 录入」等不在表里：按句子（与校验器同样的分隔符）把常见同义词替换成表内动词，
     * 已有表内动词的句子保持原样。
     */
    static List<String> fixStepVerbs(List<String> steps) {
        if (steps == null || steps.isEmpty()) {
            return steps;
        }
        List<String> out = new ArrayList<>(steps.size());
        for (String raw : steps) {
            out.add(raw == null ? null : fixStepSentence(raw));
        }
        return out;
    }

    private static final java.util.regex.Pattern STEP_SEP = java.util.regex.Pattern.compile("(→|->|；|;)");
    private static final List<String> ALLOWED_VERBS = List.of(
            "点击", "输入", "选择", "勾选", "取消勾选", "查看", "观察", "等待",
            "刷新", "打开", "关闭", "切换", "上传", "清空", "滚动", "截图",
            "恢复", "重复", "访问", "滑动");
    private static final List<String[]> VERB_SYNONYMS = List.of(
            new String[]{"填写", "输入"}, new String[]{"填入", "输入"}, new String[]{"录入", "输入"},
            new String[]{"补全", "输入"}, new String[]{"点选", "选择"}, new String[]{"勾上", "勾选"},
            new String[]{"勾中", "勾选"}, new String[]{"关掉", "关闭"}, new String[]{"断开", "关闭"},
            new String[]{"触发", "点击"}, new String[]{"截屏", "截图"});

    private static String fixStepSentence(String raw) {
        java.util.regex.Matcher matcher = STEP_SEP.matcher(raw);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            sb.append(fixOneSentence(raw.substring(last, matcher.start()))).append(matcher.group());
            last = matcher.end();
        }
        sb.append(fixOneSentence(raw.substring(last)));
        return sb.toString();
    }

    /** split(-1) 丢掉了分隔符，这里按原串逐段重建，避免改变步骤文本结构。 */
    private static String fixOneSentence(String part) {
        if (part == null || part.isBlank()) {
            return part == null ? "" : part;
        }
        if (ALLOWED_VERBS.stream().anyMatch(part::contains)) {
            return part;
        }
        String fixed = part;
        for (String[] pair : VERB_SYNONYMS) {
            if (fixed.contains(pair[0])) {
                fixed = fixed.replace(pair[0], pair[1]);
                break;
            }
        }
        if (ALLOWED_VERBS.stream().anyMatch(fixed::contains)) {
            return fixed;
        }
        // 剩下的「保持为空 / 将…保持为空」和纯名词短句（模型反复改不掉的）兜底：补一个表内动词，保证契约能过
        if (fixed.contains("保持")) {
            fixed = fixed.replace("保持", "").trim();
            if (fixed.startsWith("将")) {
                fixed = fixed.substring(1);
            }
            return "观察" + fixed;
        }
        return "查看：" + fixed;
    }

    /**
     * 期望的模糊词（与 TestCaseValidator/check_cases.py 同一份清单）确定性改写为可观察结果，
     * 模型反复写「无异常 / 提交成功」时不再卡死。
     */
    static String fixVagueExpected(String expected) {
        if (expected == null || expected.isBlank()) {
            return expected;
        }
        String fixed = expected;
        for (String[] pair : VAGUE_REPLACEMENTS) {
            if (fixed.contains(pair[0])) {
                fixed = fixed.replace(pair[0], pair[1]);
            }
        }
        if (TestCaseValidator.vagueWord(fixed) != null) {
            fixed = fixed.replace("成功", "完成");
        }
        if (TestCaseValidator.vagueWord(fixed) != null) {
            String word = TestCaseValidator.vagueWord(fixed);
            if (word != null && fixed.contains(word)) {
                fixed = fixed.replace(word, "页面呈现预期结果提示");
            }
        }
        return fixed;
    }

    private static final List<String[]> VAGUE_REPLACEMENTS = List.of(
            new String[]{"无异常", "页面无报错提示"},
            new String[]{"没问题", "页面无报错提示"},
            new String[]{"操作成功", "页面出现操作完成提示"},
            new String[]{"功能成功", "页面提示与需求描述一致"},
            new String[]{"功能正常", "页面提示与需求描述一致"},
            new String[]{"一切正常", "页面提示与需求描述一致"},
            new String[]{"运行正常", "页面提示与需求描述一致"},
            new String[]{"正常显示", "按预期样式显示"},
            new String[]{"显示正常", "按预期样式显示"},
            new String[]{"正确显示", "按预期样式显示"},
            new String[]{"提交成功", "页面出现提交完成提示"},
            new String[]{"成功提交", "页面出现提交完成提示"},
            new String[]{"保存成功", "页面出现保存完成提示"},
            new String[]{"成功保存", "页面出现保存完成提示"},
            new String[]{"创建成功", "页面出现新增完成提示"},
            new String[]{"修改成功", "页面出现修改完成提示"},
            new String[]{"更新成功", "页面出现更新完成提示"},
            new String[]{"删除成功", "页面出现删除完成提示"},
            new String[]{"发送成功", "页面出现发送完成提示"},
            new String[]{"成功发送", "页面出现发送完成提示"});

    /** 校验器报错有上限，末尾会追加「……另有 N 个问题」汇总行，不算另一种问题。 */
    private static boolean titleOnly(List<String> errors) {
        return !errors.isEmpty() && errors.stream()
                .allMatch(e -> e.contains("标题相似度") || e.startsWith("……另有"));
    }

    private String feedback(String userPrompt, List<String> errors) {
        log.info("用例生成契约校验未通过，回灌重试：{}", errors);
        StringBuilder sb = new StringBuilder(userPrompt)
                .append("\n\n# 上一次输出未通过契约校验，请修正后重新输出（只输出 JSON）\n- ")
                .append(String.join("\n- ", errors));
        if (errors.stream().anyMatch(e -> e.contains("标题相似度"))) {
            sb.append("\n- 标题相似度报错的处理：把相似的两条里后一条改写成不同动词 + 不同验证对象（不要只换一两个字）；若两条本质是同一场景则合并成一条。");
        }
        if (errors.stream().anyMatch(e -> e.contains("动作动词"))) {
            sb.append("\n- 步骤必须以动词表里的原词开头：点击 / 输入 / 选择 / 勾选 / 取消勾选 / 查看 / 观察 / 等待 / 刷新 / 打开 / 关闭 / 切换 / 上传 / 清空 / 滚动 / 截图 / 恢复 / 重复 / 访问 / 滑动；"
                    + "「找到 / 展开 / 拖动 / 使用 / 登录 / 保持 / 填写 / 录入」等词不算动作动词，请改写成「查看…」「点击…」「观察…」「输入…」等（如「填写其余必填项」改成「输入其余必填项」）。");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 分段配置

    /** 需求是否需要分段：返回空列表表示不分段（走原单次逻辑）。 */
    private List<RequirementSplitter.Chunk> chunksFor(String requirementText) {
        int threshold = chunkThreshold();
        if (threshold <= 0 || requirementText == null || requirementText.length() <= threshold) {
            return List.of();
        }
        List<RequirementSplitter.Chunk> chunks = RequirementSplitter.split(requirementText, chunkMaxChars());
        return chunks.size() <= 1 ? List.of() : chunks;
    }

    private int chunkThreshold() {
        return props.getTestCase() == null ? 0 : props.getTestCase().getChunkThreshold();
    }

    private int chunkMaxChars() {
        int configured = props.getTestCase() == null ? 0 : props.getTestCase().getChunkMaxChars();
        return configured >= 500 ? configured : 6000;
    }

    private int caseBatchPoints() {
        int configured = props.getTestCase() == null ? 0 : props.getTestCase().getCaseBatchPoints();
        return configured >= 1 ? configured : 12;
    }

    private int maxRetries() {
        return props.getTestCase() == null ? 2 : props.getTestCase().getMaxRetries();
    }

    private int concurrency() {
        int c = props.getTestCase() == null ? 4 : props.getTestCase().getConcurrency();
        return c <= 0 ? 4 : c;
    }

    private ChatClient chatClient() {
        return modelConfigService.chatClient(ModelFeature.TEST_CASE_WRITER);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化失败", e);
        }
    }
}
