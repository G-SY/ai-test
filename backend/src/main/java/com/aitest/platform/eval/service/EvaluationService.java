package com.aitest.platform.eval.service;

import com.aitest.platform.agent.requirement.config.AgentProperties;
import com.aitest.platform.agent.requirement.contract.RubricValidator;
import com.aitest.platform.agent.requirement.dto.DomainRubric;
import com.aitest.platform.agent.requirement.dto.JudgeReport;
import com.aitest.platform.agent.requirement.dto.RubricReview;
import com.aitest.platform.agent.requirement.service.EvaluationScorer;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.eval.dto.CreateTaskRequest;
import com.aitest.platform.eval.dto.EvalDomainVO;
import com.aitest.platform.eval.dto.EvalTaskDetailVO;
import com.aitest.platform.eval.dto.EvalTaskVO;
import com.aitest.platform.eval.dto.JudgeRequest;
import com.aitest.platform.eval.entity.EvalStatus;
import com.aitest.platform.eval.entity.EvaluationDomain;
import com.aitest.platform.eval.entity.EvaluationReport;
import com.aitest.platform.eval.entity.EvaluationTask;
import com.aitest.platform.eval.provider.RubricProvider;
import com.aitest.platform.eval.repository.EvaluationDomainRepository;
import com.aitest.platform.eval.repository.EvaluationReportRepository;
import com.aitest.platform.eval.repository.EvaluationTaskRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 规范需求评测的编排层：任务状态机 + 三段执行（规划 → 生成要点 → 校验） + 结果聚合。
 * <p>
 * 状态：CREATED → PLANNED → RUBRIC_READY → JUDGED，任一步失败落 FAILED 并保留中间产物。
 * 提供方（MOCK / LLM）由任务上的 provider 决定，编排层不感知。
 * <p>
 * <b>事务边界</b>：调用模型（可能几分钟）绝不能被数据库事务包住——SQLite 连接池只有 1 个连接，
 * 事务里等模型会把整个平台的读写堵死（任何其它请求 10s 后报「网络异常」）。
 * 所以每个动作都是「短读 → 事务外调模型 → 短事务落库」，写库统一走 {@link TransactionTemplate}。
 */
@Service
public class EvaluationService {

    private static final Logger log = LoggerFactory.getLogger(EvaluationService.class);

    private final EvaluationTaskRepository taskRepository;
    private final EvaluationDomainRepository domainRepository;
    private final EvaluationReportRepository reportRepository;
    private final EvaluationScorer scorer;
    private final RubricValidator rubricValidator;
    private final ObjectMapper objectMapper;
    private final Map<String, RubricProvider> providers;
    private final TransactionTemplate tx;
    private final AgentProperties agentProperties;
    /** 正在执行的耗时动作：任务 id → 动作名（防重复点击/多标签页把同一任务并发跑两遍） */
    private final Map<Long, String> running = new ConcurrentHashMap<>();

    public EvaluationService(EvaluationTaskRepository taskRepository,
                             EvaluationDomainRepository domainRepository,
                             EvaluationReportRepository reportRepository,
                             EvaluationScorer scorer,
                             RubricValidator rubricValidator,
                             ObjectMapper objectMapper,
                             List<RubricProvider> providerList,
                             TransactionTemplate tx,
                             AgentProperties agentProperties) {
        this.taskRepository = taskRepository;
        this.domainRepository = domainRepository;
        this.reportRepository = reportRepository;
        this.scorer = scorer;
        this.rubricValidator = rubricValidator;
        this.objectMapper = objectMapper;
        this.providers = new LinkedHashMap<>();
        providerList.forEach(p -> this.providers.put(p.name(), p));
        this.tx = tx;
        this.agentProperties = agentProperties;
    }

    // ------------------------------------------------------------------ 任务

    @Transactional
    public EvalTaskVO create(CreateTaskRequest request, String username, String providerName) {
        EvaluationTask task = new EvaluationTask();
        task.setTitle(request.title());
        task.setPrdText(request.prdText());
        task.setPrdFileName(defaultIfBlank(request.prdFileName(), "spec.md"));
        task.setCreatedBy(username);
        task.setProvider(resolveProvider(providerName).name());
        task.setStatus(EvalStatus.CREATED);
        task.setMessage("任务已创建，可开始生成评测要点");
        return EvalTaskVO.from(taskRepository.save(task));
    }

    @Transactional(readOnly = true)
    public PageResult<EvalTaskVO> page(int page, int size) {
        PageRequest pageable = PageRequest.of(page <= 1 ? 0 : page - 1, size <= 0 ? 10 : Math.min(size, 100));
        var result = taskRepository.findAllByOrderByIdDesc(pageable);
        return PageResult.of(result.map(EvalTaskVO::from));
    }

    @Transactional(readOnly = true)
    public EvalTaskDetailVO detail(Long id) {
        EvaluationTask task = get(id);
        List<EvalDomainVO> domains = domainRepository.findByTaskIdOrderByDomainIndexAsc(id).stream()
                .map(d -> new EvalDomainVO(
                        d.getDomainId(), d.getDomainIndex(), d.getLetter(), d.getTitle(), d.getDescription(),
                        d.getCheckpointCount(), readRubric(d.getRubricJson()),
                        readReview(d.getReviewJson()), findReport(id, d.getDomainId())))
                .toList();
        return new EvalTaskDetailVO(EvalTaskVO.from(task), task.getPrdText(), domains);
    }

    @Transactional
    public void delete(Long id) {
        requireIdle(id, "删除");
        EvaluationTask task = get(id);
        domainRepository.deleteByTaskId(id);
        reportRepository.deleteByTaskId(id);
        taskRepository.delete(task);
    }

    // ------------------------------------------------------------- 三段执行

    /** 阶段 1：规划领域（重跑会覆盖已有领域与报告）。 */
    public EvalTaskVO plan(Long id) {
        return guarded(id, "规划领域", () -> {
            EvaluationTask task = get(id);
            if (!task.getStatus().canPlan()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "当前状态 " + task.getStatus() + " 不能执行规划");
            }
            // 事务外调模型：耗时不可控，不能占着数据库连接
            long startedAt = System.currentTimeMillis();
            List<RubricProvider.DomainBrief> plan = resolveProvider(task.getProvider())
                    .plan(task.getTitle(), task.getPrdText());
            log.info("任务 {} 规划领域完成：{} 个领域，耗时 {}s", id, plan.size(), elapsedSeconds(startedAt));

            return tx.execute(status -> {
                EvaluationTask fresh = get(id);
                domainRepository.deleteByTaskId(id);
                reportRepository.deleteByTaskId(id);
                int index = 1;
                for (RubricProvider.DomainBrief brief : plan) {
                    EvaluationDomain domain = new EvaluationDomain();
                    domain.setTaskId(id);
                    domain.setDomainId(brief.domainId());
                    domain.setDomainIndex(index);
                    domain.setLetter(String.valueOf((char) ('A' + index - 1)));
                    domain.setTitle(brief.title());
                    domain.setDescription(brief.description());
                    domainRepository.save(domain);
                    index++;
                }
                fresh.setDomainCount(plan.size());
                fresh.setCheckpointCount(0);
                fresh.setPassCount(0);
                fresh.setFailCount(0);
                fresh.setParts(null);
                fresh.setPriorityFailCount(0);
                fresh.setStatus(EvalStatus.PLANNED);
                fresh.setMessage("已规划 " + plan.size() + " 个业务领域，可生成评测要点");
                return EvalTaskVO.from(taskRepository.save(fresh));
            });
        });
    }

    /** 阶段 2：按领域生成检查点（领域之间并行，并发度见 app.agent.rubric-author.concurrency）。 */
    public EvalTaskVO author(Long id) {
        return guarded(id, "生成评测要点", () -> {
            EvaluationTask task = get(id);
            if (!task.getStatus().canAuthor()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "请先完成领域规划");
            }
            List<EvaluationDomain> domains = domainRepository.findByTaskIdOrderByDomainIndexAsc(id);
            if (domains.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "任务还没有领域规划结果");
            }
            RubricProvider provider = resolveProvider(task.getProvider());
            List<RubricProvider.DomainBrief> briefs = domains.stream()
                    .map(d -> new RubricProvider.DomainBrief(d.getDomainId(), d.getTitle(), d.getDescription()))
                    .toList();
            Map<String, RubricProvider.DomainBrief> briefByDomain = briefs.stream()
                    .collect(Collectors.toMap(RubricProvider.DomainBrief::domainId, Function.identity()));

            long startedAt = System.currentTimeMillis();
            Map<String, DomainRubric> rubrics = mapByDomain(domains, agentProperties.getRubricAuthor().getConcurrency(),
                    domain -> provider.author(task.getTitle(), briefByDomain.get(domain.getDomainId()),
                            domain.getDomainIndex(), briefs, task.getPrdText()));
            log.info("任务 {} 生成要点完成：{} 个领域（并发 {}），耗时 {}s", id, rubrics.size(),
                    agentProperties.getRubricAuthor().getConcurrency(), elapsedSeconds(startedAt));

            return tx.execute(status -> {
                int total = 0;
                for (EvaluationDomain domain : domainRepository.findByTaskIdOrderByDomainIndexAsc(id)) {
                    DomainRubric rubric = rubrics.get(domain.getDomainId());
                    if (rubric == null) {
                        continue;
                    }
                    domain.setRubricJson(writeJson(rubric));
                    domain.setCheckpointCount(rubric.allCheckpoints().size());
                    total += domain.getCheckpointCount();
                    domainRepository.save(domain);
                }
                EvaluationTask fresh = get(id);
                fresh.setCheckpointCount(total);
                fresh.setStatus(EvalStatus.RUBRIC_READY);
                fresh.setMessage("已生成 " + total + " 条评测要点，可开始校验候选需求");
                return EvalTaskVO.from(taskRepository.save(fresh));
            });
        });
    }

    /**
     * 标准自审：让 Agent 审计检查点本身，只存意见。
     * <p>
     * 刻意不改 rubric、不降级任务状态、不清空校验结果——尺子没有被改动，旧分数仍然成立。
     * 是否采纳由人决定（采纳即走人工编辑接口）。
     */
    public EvalTaskDetailVO review(Long id) {
        return guarded(id, "AI 审计", () -> {
            EvaluationTask task = get(id);
            List<EvaluationDomain> all = domainRepository.findByTaskIdOrderByDomainIndexAsc(id);
            List<EvaluationDomain> withRubric = all.stream()
                    .filter(d -> readRubric(d.getRubricJson()) != null)
                    .toList();
            if (withRubric.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "请先生成评测要点再自审");
            }
            RubricProvider provider = resolveProvider(task.getProvider());
            long startedAt = System.currentTimeMillis();
            Map<String, RubricReview> reviews = mapByDomain(withRubric,
                    agentProperties.getRubricAuthor().getConcurrency(),
                    domain -> provider.review(task.getTitle(), readRubric(domain.getRubricJson()), task.getPrdText()));
            log.info("任务 {} AI 审计完成：{} 个领域（并发 {}），耗时 {}s", id, reviews.size(),
                    agentProperties.getRubricAuthor().getConcurrency(), elapsedSeconds(startedAt));

            tx.executeWithoutResult(status -> {
                int revise = 0;
                int total = 0;
                for (EvaluationDomain domain : domainRepository.findByTaskIdOrderByDomainIndexAsc(id)) {
                    RubricReview review = reviews.get(domain.getDomainId());
                    if (review == null) {
                        continue;
                    }
                    domain.setReviewJson(writeJson(review));
                    domain.setReviewVerdict(review.verdict());
                    domainRepository.save(domain);
                    total++;
                    if (!review.isPass()) {
                        revise++;
                    }
                }
                EvaluationTask fresh = get(id);
                fresh.setMessage("自审完成：" + (revise == 0 ? "全部领域 PASS"
                        : revise + "/" + total + " 个领域有建议待人工确认") + "（自审不修改要点）");
                taskRepository.save(fresh);
            });
            return detail(id);
        });
    }

    /**
     * 人工修改某领域的评测要点。
     * <p>
     * 校验规则与 Agent 产出完全一致（锚点必须落在 PRD 真实行号内、编号连续、一条只测一个语义点），
     * 避免人工改动把尺子改坏。修改成功后原有校验结果全部失效——尺子变了，旧分数不再成立。
     */
    @Transactional
    public EvalTaskDetailVO updateRubric(Long id, String domainId, DomainRubric rubric) {
        requireIdle(id, "编辑要点");
        EvaluationTask task = get(id);
        EvaluationDomain domain = domainRepository.findByTaskIdAndDomainId(id, domainId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "领域不存在：" + domainId));
        if (task.getStatus() == EvalStatus.CREATED) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请先生成评测要点再编辑");
        }

        DomainRubric normalized = new DomainRubric(
                domain.getDomainId(), domain.getDomainIndex(), domain.getLetter(),
                rubric.title() == null || rubric.title().isBlank() ? domain.getTitle() : rubric.title(),
                rubric.boundary(), rubric.groups());

        List<com.aitest.platform.agent.requirement.dto.SourceFile> sources = List.of(
                new com.aitest.platform.agent.requirement.dto.SourceFile(
                        task.getPrdFileName() == null ? "spec.md" : task.getPrdFileName(), task.getPrdText()));
        List<String> errors = rubricValidator.validate(normalized, sources, domain.getDomainIndex(), domain.getLetter());
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, String.join("；", errors));
        }

        domain.setRubricJson(writeJson(normalized));
        domain.setCheckpointCount(normalized.allCheckpoints().size());
        domainRepository.save(domain);

        // 尺子变了：清掉旧校验结果，回到「要点就绪」等人重新校验
        reportRepository.deleteByTaskId(id);
        List<EvaluationDomain> domains = domainRepository.findByTaskIdOrderByDomainIndexAsc(id);
        task.setCheckpointCount(domains.stream().mapToInt(EvaluationDomain::getCheckpointCount).sum());
        task.setPassCount(0);
        task.setFailCount(0);
        task.setPriorityFailCount(0);
        task.setParts(null);
        task.setStatus(EvalStatus.RUBRIC_READY);
        task.setMessage("人工修改了领域「" + domain.getTitle() + "」的要点（共 "
                + domain.getCheckpointCount() + " 条），原校验结果已失效");
        taskRepository.save(task);

        return detail(id);
    }

    /** 阶段 3：用检查点校验候选需求，并聚合计分（领域之间并行）。 */
    public EvalTaskVO judge(Long id, JudgeRequest request) {
        return guarded(id, "校验候选需求", () -> {
            EvaluationTask task = get(id);
            if (!task.getStatus().canJudge()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "请先生成评测要点");
            }
            RubricProvider provider = resolveProvider(task.getProvider());
            List<EvaluationDomain> withRubric = domainRepository.findByTaskIdOrderByDomainIndexAsc(id).stream()
                    .filter(d -> d.getRubricJson() != null)
                    .toList();
            Map<String, DomainRubric> rubricByDomain = new LinkedHashMap<>();
            for (EvaluationDomain domain : withRubric) {
                DomainRubric rubric = readRubric(domain.getRubricJson());
                if (rubric != null) {
                    rubricByDomain.put(domain.getDomainId(), rubric);
                }
            }
            if (rubricByDomain.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "任务还没有评测要点，请先生成要点");
            }

            String candidateFileName = defaultIfBlank(request.candidateFileName(), "candidate.md");
            long startedAt = System.currentTimeMillis();
            Map<String, JudgeReport> reports = mapByDomain(withRubric,
                    agentProperties.getRubricJudge().getConcurrency(),
                    domain -> provider.judge(task.getTitle(), rubricByDomain.get(domain.getDomainId()),
                            task.getPrdText(), request.candidateText()));
            log.info("任务 {} 校验候选完成：{} 个领域（并发 {}），耗时 {}s", id, reports.size(),
                    agentProperties.getRubricJudge().getConcurrency(), elapsedSeconds(startedAt));

            return tx.execute(status -> {
                reportRepository.deleteByTaskId(id);
                List<JudgeReport> savedReports = new ArrayList<>();
                List<DomainRubric> savedRubrics = new ArrayList<>();
                for (EvaluationDomain domain : domainRepository.findByTaskIdOrderByDomainIndexAsc(id)) {
                    JudgeReport report = reports.get(domain.getDomainId());
                    if (report == null) {
                        continue;
                    }
                    EvaluationReport entity = new EvaluationReport();
                    entity.setTaskId(id);
                    entity.setDomainId(domain.getDomainId());
                    entity.setReportJson(writeJson(report));
                    entity.setCandidateText(request.candidateText());
                    entity.setCandidateFileName(candidateFileName);
                    entity.setPassCount((int) report.items().stream().filter(JudgeReport.Item::isPass).count());
                    entity.setFailCount(report.items().size() - entity.getPassCount());
                    reportRepository.save(entity);
                    savedReports.add(report);
                    savedRubrics.add(rubricByDomain.get(domain.getDomainId()));
                }

                Map<String, Boolean> priority = scorer.selectPriority(savedRubrics);
                EvaluationScorer.Score score = scorer.score(savedReports, priority);
                EvaluationTask fresh = get(id);
                fresh.setPassCount(score.passCount());
                fresh.setFailCount(score.failCount());
                fresh.setParts(score.parts());
                fresh.setPriorityFailCount(score.priorityFailCount());
                fresh.setStatus(EvalStatus.JUDGED);
                fresh.setMessage("校验完成：" + score.passCount() + " pass / " + score.failCount()
                        + " fail，通过率 " + Math.round(score.parts() * 100) + "%");
                return EvalTaskVO.from(taskRepository.save(fresh));
            });
        });
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 任务级互斥：同一任务同一时刻只允许一个耗时动作在跑，重复点击直接给出可读提示，
     * 而不是把同一份 PRD 重复发给模型。
     */
    private <T> T guarded(Long id, String action, Supplier<T> body) {
        String current = running.putIfAbsent(id, action);
        if (current != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "任务正在执行「" + current + "」，请等待当前操作完成后再试");
        }
        try {
            return body.get();
        } finally {
            running.remove(id);
        }
    }

    /** 只读/写库类操作不允许在模型执行期间改同一任务，避免结果互相覆盖。 */
    private void requireIdle(Long id, String action) {
        String current = running.get(id);
        if (current != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "任务正在执行「" + current + "」，请等待完成后再" + action);
        }
    }

    /** 按领域并行执行（每个领域一次独立模型调用），返回 domainId → 结果。任一失败则抛出该异常。 */
    private <R> Map<String, R> mapByDomain(List<EvaluationDomain> domains, int concurrency,
                                           Function<EvaluationDomain, R> action) {
        Map<String, R> results = new LinkedHashMap<>();
        if (domains.isEmpty()) {
            return results;
        }
        int threads = Math.max(1, Math.min(concurrency <= 0 ? 1 : concurrency, domains.size()));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Map.Entry<String, R>>> futures = new ArrayList<>();
            for (EvaluationDomain domain : domains) {
                futures.add(pool.submit(() -> {
                    long startedAt = System.currentTimeMillis();
                    R value = action.apply(domain);
                    log.info("  └ 领域 {} 模型调用耗时 {}s", domain.getDomainId(), elapsedSeconds(startedAt));
                    return Map.entry(domain.getDomainId(), value);
                }));
            }
            for (Future<Map.Entry<String, R>> future : futures) {
                try {
                    Map.Entry<String, R> entry = future.get();
                    results.put(entry.getKey(), entry.getValue());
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
        return results;
    }

    private EvaluationTask get(Long id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "评测任务不存在"));
    }

    private RubricProvider resolveProvider(String name) {
        if (name != null && !name.isBlank()) {
            RubricProvider direct = providers.get(name.trim().toUpperCase());
            if (direct != null) {
                return direct;
            }
        }
        RubricProvider mock = providers.get("MOCK");
        if (mock == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "未找到可用的评测提供方");
        }
        return mock;
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "结果序列化失败");
        }
    }

    private DomainRubric readRubric(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, DomainRubric.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "检查点数据损坏");
        }
    }

    private RubricReview readReview(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, RubricReview.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "自审意见数据损坏");
        }
    }

    private JudgeReport findReport(Long taskId, String domainId) {
        return reportRepository.findByTaskIdOrderByIdAsc(taskId).stream()
                .filter(r -> r.getDomainId().equals(domainId))
                .findFirst()
                .map(r -> {
                    try {
                        return objectMapper.readValue(r.getReportJson(), JudgeReport.class);
                    } catch (JsonProcessingException e) {
                        throw new BusinessException(ErrorCode.INTERNAL_ERROR, "校验结果数据损坏");
                    }
                })
                .orElse(null);
    }

    private static long elapsedSeconds(long startedAt) {
        return (System.currentTimeMillis() - startedAt) / 1000;
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
