package com.aitest.platform.acceptance.service;

import com.aitest.platform.acceptance.dto.AcceptanceTaskDetailVO;
import com.aitest.platform.acceptance.dto.AcceptanceTaskVO;
import com.aitest.platform.acceptance.dto.CreateAcceptanceRequest;
import com.aitest.platform.acceptance.entity.AcceptanceStatus;
import com.aitest.platform.acceptance.entity.AcceptanceTask;
import com.aitest.platform.acceptance.provider.AcceptanceProvider;
import com.aitest.platform.acceptance.repository.AcceptanceTaskRepository;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.service.OperationLogService;
import com.aitest.platform.testcase.dto.TestCaseExportVO;
import com.aitest.platform.testcase.service.TestCaseMarkdownExporter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 变更验收用例生成的编排层：任务状态机 + 两段执行（拆验收点 → 按模块生成验收用例） + 导出 cases.md。
 * <p>
 * 状态：CREATED → POINTS_READY → CASES_READY，任一步失败落 FAILED 并保留中间产物。
 * 提供方（MOCK / LLM）由任务上的 provider 决定，编排层不感知。
 * <p>
 * <b>事务边界</b>：调用模型（可能几分钟）绝不能被数据库事务包住——SQLite 连接池只有 1 个连接，
 * 事务里等模型会把整个平台的读写堵死。所以每个动作都是「短读 → 事务外调模型 → 短事务落库」。
 */
@Service
public class AcceptanceService {

    private static final Logger log = LoggerFactory.getLogger(AcceptanceService.class);

    private final AcceptanceTaskRepository taskRepository;
    private final TestCaseMarkdownExporter exporter;
    private final ObjectMapper objectMapper;
    private final OperationLogService operationLogService;
    private final Map<String, AcceptanceProvider> providers;
    private final TransactionTemplate tx;
    /** 正在执行的耗时动作：任务 id → 动作名（防重复点击把同一份变更说明并发跑两遍） */
    private final Map<Long, String> running = new ConcurrentHashMap<>();

    public AcceptanceService(AcceptanceTaskRepository taskRepository,
                             TestCaseMarkdownExporter exporter,
                             ObjectMapper objectMapper,
                             OperationLogService operationLogService,
                             List<AcceptanceProvider> providerList,
                             TransactionTemplate tx) {
        this.taskRepository = taskRepository;
        this.exporter = exporter;
        this.objectMapper = objectMapper;
        this.operationLogService = operationLogService;
        this.providers = new LinkedHashMap<>();
        providerList.forEach(p -> this.providers.put(p.name(), p));
        this.tx = tx;
    }

    // ------------------------------------------------------------------ 任务

    @Transactional
    public AcceptanceTaskVO create(CreateAcceptanceRequest request, String username, String providerName) {
        AcceptanceTask task = new AcceptanceTask();
        task.setTitle(request.title().trim());
        task.setChangeText(request.changeText());
        task.setChangeFileName(defaultIfBlank(request.changeFileName(), "change.md"));
        task.setCreatedBy(username);
        task.setProvider(resolveProvider(providerName).name());
        task.setStatus(AcceptanceStatus.CREATED);
        task.setMessage("任务已创建，可先拆分验收点");
        AcceptanceTask saved = taskRepository.save(task);
        operationLogService.recordSuccess(OperationActions.TASK_ACCEPTANCE, saved.getId(), OperationActions.CREATE,
                saved.getProvider(), username, 0L,
                "任务已创建，导入变更说明 " + saved.getChangeFileName()
                        + "（" + saved.getChangeText().length() + " 字），可先拆分验收点");
        return AcceptanceTaskVO.from(saved);
    }

    @Transactional(readOnly = true)
    public PageResult<AcceptanceTaskVO> page(int page, int size) {
        PageRequest pageable = PageRequest.of(page <= 1 ? 0 : page - 1, size <= 0 ? 10 : Math.min(size, 100));
        var result = taskRepository.findAllByOrderByIdDesc(pageable);
        return PageResult.of(result.map(AcceptanceTaskVO::from));
    }

    @Transactional(readOnly = true)
    public AcceptanceTaskDetailVO detail(Long id) {
        AcceptanceTask task = get(id);
        PointPlan plan = readPlan(task);
        TestCaseSet set = readCases(task);
        return new AcceptanceTaskDetailVO(
                AcceptanceTaskVO.from(task),
                task.getChangeText(),
                plan == null || plan.modules() == null ? List.of() : plan.modules(),
                plan == null || plan.points() == null ? List.of() : plan.points(),
                set == null || set.cases() == null ? List.of() : set.cases(),
                operationLogService.list(OperationActions.TASK_ACCEPTANCE, id));
    }

    @Transactional
    public void delete(Long id) {
        requireIdle(id, "删除");
        taskRepository.delete(get(id));
        operationLogService.deleteAll(OperationActions.TASK_ACCEPTANCE, id);
    }

    // ------------------------------------------------------------- 两段执行

    /** 阶段 1：拆分验收点（重跑会覆盖旧清单与旧验收用例）。 */
    public AcceptanceTaskVO plan(Long id, String username) {
        return guarded(id, "拆分验收点", () -> {
            AcceptanceTask task = get(id);
            if (!task.getStatus().canPlan()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "当前状态 " + task.getStatus() + " 不能拆分验收点");
            }
            // 事务外调模型：耗时不可控，不能占着数据库连接
            long startedAt = System.currentTimeMillis();
            PointPlan plan = resolveProvider(task.getProvider()).plan(task.getTitle(), task.getChangeText());
            log.info("验收任务 {} 拆分验收点完成：{} 个验收点（{} 个模块），耗时 {}s", id,
                    plan.points() == null ? 0 : plan.points().size(),
                    plan.modules() == null ? 0 : plan.modules().size(), elapsedSeconds(startedAt));

            AcceptanceTaskVO vo = tx.execute(status -> {
                AcceptanceTask fresh = get(id);
                fresh.setPointsJson(writeJson(plan));
                fresh.setCasesJson(null);
                fresh.setModuleCount(plan.modules() == null ? 0 : plan.modules().size());
                fresh.setPointCount(plan.points() == null ? 0 : plan.points().size());
                fresh.setCaseCount(0);
                fresh.setStatus(AcceptanceStatus.POINTS_READY);
                fresh.setMessage("已拆出 " + fresh.getPointCount() + " 个验收点（覆盖 " + fresh.getModuleCount()
                        + " 个模块），可生成验收用例");
                return AcceptanceTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_ACCEPTANCE, id, OperationActions.PLAN,
                    task.getProvider(), operator(username, task), System.currentTimeMillis() - startedAt,
                    vo == null ? "验收点拆分完成" : vo.message());
            return vo;
        });
    }

    /** 阶段 2：按验收点清单生成验收用例（按模块并行，并发度见 app.agent.acceptance-case.concurrency）。 */
    public AcceptanceTaskVO author(Long id, String username) {
        return guarded(id, "生成验收用例", () -> {
            AcceptanceTask task = get(id);
            if (!task.getStatus().canAuthor()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "请先拆分验收点");
            }
            PointPlan plan = readPlan(task);
            if (plan == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "任务还没有验收点清单，请先拆分验收点");
            }
            long startedAt = System.currentTimeMillis();
            TestCaseSet set = resolveProvider(task.getProvider())
                    .cases(task.getTitle(), task.getChangeText(), plan);
            log.info("验收任务 {} 生成验收用例完成：{} 条用例（覆盖 {} 个验收点），耗时 {}s", id,
                    set.cases() == null ? 0 : set.cases().size(),
                    plan.points() == null ? 0 : plan.points().size(), elapsedSeconds(startedAt));

            AcceptanceTaskVO vo = tx.execute(status -> {
                AcceptanceTask fresh = get(id);
                fresh.setCasesJson(writeJson(set));
                fresh.setCaseCount(set.cases() == null ? 0 : set.cases().size());
                fresh.setStatus(AcceptanceStatus.CASES_READY);
                fresh.setMessage("已生成 " + fresh.getCaseCount() + " 条验收用例，可导出 cases.md");
                return AcceptanceTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_ACCEPTANCE, id, OperationActions.AUTHOR,
                    task.getProvider(), operator(username, task), System.currentTimeMillis() - startedAt,
                    vo == null ? "验收用例生成完成" : vo.message());
            return vo;
        });
    }

    /** 导出 cases.md（6 列验收用例表 + 验收点清单 + 推断项），与 acceptance-case-writer skill 输出契约一致。 */
    @Transactional(readOnly = true)
    public TestCaseExportVO export(Long id) {
        AcceptanceTask task = get(id);
        TestCaseSet set = readCases(task);
        if (set == null || set.cases() == null || set.cases().isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请先生成验收用例再导出");
        }
        PointPlan plan = readPlan(task);
        String markdown = exporter.toMarkdown(task.getTitle(), task.getProvider(), plan, set, "验收点清单", "验收点");
        return new TestCaseExportVO(exportFileName(task.getTitle()), markdown);
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 任务级互斥：同一任务同一时刻只允许一个耗时动作在跑，重复点击直接给出可读提示，
     * 而不是把同一份变更说明重复发给模型。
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

    /** 删除类操作不允许在模型执行期间改同一任务，避免结果互相覆盖。 */
    private void requireIdle(Long id, String action) {
        String current = running.get(id);
        if (current != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "任务正在执行「" + current + "」，请等待完成后再" + action);
        }
    }

    private AcceptanceTask get(Long id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "验收任务不存在"));
    }

    private AcceptanceProvider resolveProvider(String name) {
        if (name != null && !name.isBlank()) {
            AcceptanceProvider direct = providers.get(name.trim().toUpperCase());
            if (direct != null) {
                return direct;
            }
        }
        AcceptanceProvider mock = providers.get("MOCK");
        if (mock == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "未找到可用的验收用例提供方");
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

    private PointPlan readPlan(AcceptanceTask task) {
        if (task.getPointsJson() == null || task.getPointsJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(task.getPointsJson(), PointPlan.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "验收点数据损坏");
        }
    }

    private TestCaseSet readCases(AcceptanceTask task) {
        if (task.getCasesJson() == null || task.getCasesJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(task.getCasesJson(), TestCaseSet.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "验收用例数据损坏");
        }
    }

    private static String exportFileName(String title) {
        String raw = title == null ? "" : title.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            boolean illegal = ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?'
                    || ch == '"' || ch == '<' || ch == '>' || ch == '|' || Character.isWhitespace(ch);
            sb.append(illegal ? '-' : ch);
        }
        String base = sb.toString().replaceAll("-+", "-").replaceAll("^-|-$", "");
        if (base.isBlank()) {
            base = "acceptance-cases";
        }
        if (base.length() > 80) {
            base = base.substring(0, 80);
        }
        return base + "-验收用例.md";
    }

    private static long elapsedSeconds(long startedAt) {
        return (System.currentTimeMillis() - startedAt) / 1000;
    }

    private static String operator(String username, AcceptanceTask task) {
        if (username != null && !username.isBlank()) {
            return username;
        }
        return task.getCreatedBy() == null ? "system" : task.getCreatedBy();
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
