package com.aitest.platform.testcase.service;

import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.agent.testcase.dto.PointPlan;
import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.agent.testcase.support.ModuleTopologyBuilder;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.service.OperationLogService;
import com.aitest.platform.testcase.dto.CreateCaseTaskRequest;
import com.aitest.platform.testcase.dto.TestCaseExportVO;
import com.aitest.platform.testcase.dto.TestCaseTaskDetailVO;
import com.aitest.platform.testcase.dto.TestCaseTaskVO;
import com.aitest.platform.testcase.entity.CaseStatus;
import com.aitest.platform.testcase.entity.TestCaseTask;
import com.aitest.platform.testcase.provider.CaseProvider;
import com.aitest.platform.testcase.repository.TestCaseTaskRepository;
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
 * 测试用例生成的编排层：任务状态机 + 两段执行（拆需求点 → 按模块生成用例） + 导出 cases.md。
 * <p>
 * 状态：CREATED → POINTS_READY → CASES_STAGED（用例暂存待确认）→ CASES_READY（确认后入库，持久态），任一步失败落 FAILED 并保留中间产物。
 * 生成用例只写暂存列 staged_cases_json；用户确认后才搬进 cases_json（持久态），重新生成不会覆盖已入库用例。
 * 提供方（MOCK / LLM）由任务上的 provider 决定，编排层不感知。
 * <p>
 * <b>事务边界</b>：调用模型（可能几分钟）绝不能被数据库事务包住——SQLite 连接池只有 1 个连接，
 * 事务里等模型会把整个平台的读写堵死。所以每个动作都是「短读 → 事务外调模型 → 短事务落库」。
 */
@Service
public class TestCaseService {

    private static final Logger log = LoggerFactory.getLogger(TestCaseService.class);

    private final TestCaseTaskRepository taskRepository;
    private final TestCaseMarkdownExporter exporter;
    private final ObjectMapper objectMapper;
    private final OperationLogService operationLogService;
    private final Map<String, CaseProvider> providers;
    private final TransactionTemplate tx;
    /** 正在执行的耗时动作：任务 id → 动作名（防重复点击把同一份需求并发跑两遍） */
    private final Map<Long, String> running = new ConcurrentHashMap<>();

    public TestCaseService(TestCaseTaskRepository taskRepository,
                           TestCaseMarkdownExporter exporter,
                           ObjectMapper objectMapper,
                           OperationLogService operationLogService,
                           List<CaseProvider> providerList,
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
    public TestCaseTaskVO create(CreateCaseTaskRequest request, String username, String providerName) {
        TestCaseTask task = new TestCaseTask();
        task.setTitle(request.title().trim());
        task.setRequirementText(request.requirementText());
        task.setRequirementFileName(defaultIfBlank(request.requirementFileName(), "requirement.md"));
        task.setCreatedBy(username);
        task.setProvider(resolveProvider(providerName).name());
        task.setStatus(CaseStatus.CREATED);
        task.setMessage("任务已创建，可先拆分需求点");
        TestCaseTask saved = taskRepository.save(task);
        operationLogService.recordSuccess(OperationActions.TASK_TESTCASE, saved.getId(), OperationActions.CREATE,
                saved.getProvider(), username, 0L,
                "任务已创建，导入需求文件 " + saved.getRequirementFileName()
                        + "（" + saved.requirementLineCount() + " 行 / " + saved.getRequirementText().length() + " 字），可先拆分需求点");
        return TestCaseTaskVO.from(saved);
    }

    @Transactional(readOnly = true)
    public PageResult<TestCaseTaskVO> page(int page, int size) {
        PageRequest pageable = PageRequest.of(page <= 1 ? 0 : page - 1, size <= 0 ? 10 : Math.min(size, 100));
        var result = taskRepository.findAllByOrderByIdDesc(pageable);
        return PageResult.of(result.map(TestCaseTaskVO::from));
    }

    @Transactional(readOnly = true)
    public TestCaseTaskDetailVO detail(Long id) {
        TestCaseTask task = get(id);
        PointPlan plan = readPlan(task);
        TestCaseSet set = readCases(task);
        TestCaseSet staged = readStagedCases(task);
        return new TestCaseTaskDetailVO(
                TestCaseTaskVO.from(task),
                task.getRequirementText(),
                plan == null || plan.modules() == null ? List.of() : plan.modules(),
                plan == null || plan.points() == null ? List.of() : plan.points(),
                set == null || set.cases() == null ? List.of() : set.cases(),
                staged == null || staged.cases() == null ? List.of() : staged.cases(),
                readTopology(task),
                operationLogService.list(OperationActions.TASK_TESTCASE, id));
    }

    @Transactional
    public void delete(Long id) {
        requireIdle(id, "删除");
        taskRepository.delete(get(id));
        operationLogService.deleteAll(OperationActions.TASK_TESTCASE, id);
    }

    // ------------------------------------------------------------- 两段执行

    /** 阶段 1：拆分需求点（重跑会覆盖旧清单与旧用例）。 */
    public TestCaseTaskVO plan(Long id, String username) {
        return guarded(id, "拆分需求点", () -> {
            TestCaseTask task = get(id);
            if (!task.getStatus().canPlan()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "当前状态 " + task.getStatus() + " 不能拆分需求点");
            }
            // 事务外调模型：耗时不可控，不能占着数据库连接
            long startedAt = System.currentTimeMillis();
            PointPlan plan = resolveProvider(task.getProvider()).plan(task.getTitle(), task.getRequirementText());
            log.info("用例任务 {} 拆分需求点完成：{} 个需求点（{} 个模块），耗时 {}s", id,
                    plan.points() == null ? 0 : plan.points().size(),
                    plan.modules() == null ? 0 : plan.modules().size(), elapsedSeconds(startedAt));
            // 顺带分析模块职责与依赖拓扑（失败不影响拆点结果，用确定性引用依赖兜底）
            ModuleTopology topology = safeTopology(id, task, plan);

            TestCaseTaskVO vo = tx.execute(status -> {
                TestCaseTask fresh = get(id);
                fresh.setPointsJson(writeJson(plan));
                fresh.setTopologyJson(writeJson(topology));
                fresh.setCasesJson(null);
                fresh.setStagedCasesJson(null);
                fresh.setStagedCaseCount(0);
                fresh.setModuleCount(plan.modules() == null ? 0 : plan.modules().size());
                fresh.setPointCount(plan.points() == null ? 0 : plan.points().size());
                fresh.setCaseCount(0);
                fresh.setStatus(CaseStatus.POINTS_READY);
                fresh.setMessage("已拆分 " + fresh.getPointCount() + " 个需求点（覆盖 " + fresh.getModuleCount()
                        + " 个模块），可生成测试用例");
                return TestCaseTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_TESTCASE, id, OperationActions.PLAN,
                    task.getProvider(), operator(username, task), System.currentTimeMillis() - startedAt,
                    vo == null ? "需求点拆分完成" : vo.message());
            return vo;
        });
    }

    /** 附加分析：重新生成模块职责摘要与依赖拓扑（不改任务主状态，失败时用确定性引用依赖兜底）。 */
    public ModuleTopology topology(Long id, String username) {
        return guarded(id, "分析依赖关系", () -> {
            TestCaseTask task = get(id);
            PointPlan plan = readPlan(task);
            if (plan == null || plan.modules() == null || plan.modules().isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "任务还没有需求点清单，请先拆分需求点，再分析模块依赖关系");
            }
            long startedAt = System.currentTimeMillis();
            ModuleTopology topology = safeTopology(id, task, plan);
            tx.execute(status -> {
                TestCaseTask fresh = get(id);
                fresh.setTopologyJson(writeJson(topology));
                taskRepository.save(fresh);
                return null;
            });
            operationLogService.recordSuccess(OperationActions.TASK_TESTCASE, id, OperationActions.TOPOLOGY,
                    task.getProvider(), operator(username, task), System.currentTimeMillis() - startedAt,
                    "已分析 " + topology.nodes().size() + " 个模块的职责与 " + topology.edges().size() + " 条模块间依赖关系");
            return topology;
        });
    }

    /** 阶段 2：按需求点清单生成测试用例（按模块并行，并发度见 app.agent.test-case.concurrency）。 */
    public TestCaseTaskVO author(Long id, String username) {
        return guarded(id, "生成测试用例", () -> {
            TestCaseTask task = get(id);
            if (!task.getStatus().canAuthor()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "请先拆分需求点");
            }
            PointPlan plan = readPlan(task);
            if (plan == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "任务还没有需求点清单，请先拆分需求点");
            }
            long startedAt = System.currentTimeMillis();
            TestCaseSet set = resolveProvider(task.getProvider())
                    .cases(task.getTitle(), task.getRequirementText(), plan);
            log.info("用例任务 {} 生成用例完成：{} 条用例（覆盖 {} 个需求点），耗时 {}s", id,
                    set.cases() == null ? 0 : set.cases().size(),
                    plan.points() == null ? 0 : plan.points().size(), elapsedSeconds(startedAt));

            int stagedCount = set.cases() == null ? 0 : set.cases().size();
            TestCaseTaskVO vo = tx.execute(status -> {
                TestCaseTask fresh = get(id);
                // 生成结果先落暂存区，不动已入库的 casesJson/caseCount；用户确认后才入库成为持久态
                fresh.setStagedCasesJson(writeJson(set));
                fresh.setStagedCaseCount(stagedCount);
                fresh.setStatus(CaseStatus.CASES_STAGED);
                fresh.setMessage("已生成 " + stagedCount + " 条测试用例（暂存待确认），确认入库后才会持久保存并可导出 cases.md");
                return TestCaseTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_TESTCASE, id, OperationActions.AUTHOR,
                    task.getProvider(), operator(username, task), System.currentTimeMillis() - startedAt,
                    vo == null ? "测试用例生成完成（暂存待确认）" : vo.message());
            return vo;
        });
    }

    /**
     * 确认入库：把暂存用例搬进 cases_json 并置为 CASES_READY（持久态），清空暂存区。
     * 已入库的旧用例会被本次确认结果替换；重新生成但未确认时旧持久用例保持不变。
     */
    public TestCaseTaskVO confirmCases(Long id, String username) {
        return guarded(id, "确认用例入库", () -> {
            TestCaseTask task = get(id);
            TestCaseSet staged = readStagedCases(task);
            int stagedCount = staged == null || staged.cases() == null ? 0 : staged.cases().size();
            if (task.getStagedCasesJson() == null || task.getStagedCasesJson().isBlank() || stagedCount == 0) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "当前没有待确认的暂存用例，请先生成测试用例");
            }
            TestCaseTaskVO vo = tx.execute(status -> {
                TestCaseTask fresh = get(id);
                fresh.setCasesJson(fresh.getStagedCasesJson());
                fresh.setCaseCount(stagedCount);
                fresh.setStagedCasesJson(null);
                fresh.setStagedCaseCount(0);
                fresh.setStatus(CaseStatus.CASES_READY);
                fresh.setMessage("已确认入库 " + stagedCount + " 条测试用例，可导出 cases.md");
                return TestCaseTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_TESTCASE, id, OperationActions.CONFIRM,
                    task.getProvider(), operator(username, task), 0L,
                    "确认入库 " + stagedCount + " 条测试用例（暂存 → 持久态）");
            return vo;
        });
    }

    /** 丢弃暂存：只清暂存区，已入库的持久态用例保留；状态回到 CASES_READY（有持久用例）或 POINTS_READY。 */
    public TestCaseTaskVO discardStaged(Long id, String username) {
        return guarded(id, "丢弃暂存用例", () -> {
            TestCaseTask task = get(id);
            boolean hasStaged = (task.getStagedCasesJson() != null && !task.getStagedCasesJson().isBlank())
                    || (task.getStagedCaseCount() != null && task.getStagedCaseCount() > 0);
            if (!hasStaged) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "当前没有暂存用例可丢弃");
            }
            TestCaseTaskVO vo = tx.execute(status -> {
                TestCaseTask fresh = get(id);
                boolean hasPersisted = fresh.getCasesJson() != null && !fresh.getCasesJson().isBlank()
                        && fresh.getCaseCount() > 0;
                fresh.setStagedCasesJson(null);
                fresh.setStagedCaseCount(0);
                fresh.setStatus(hasPersisted ? CaseStatus.CASES_READY : CaseStatus.POINTS_READY);
                fresh.setMessage(hasPersisted
                        ? "已丢弃暂存用例，保留已入库的 " + fresh.getCaseCount() + " 条测试用例，可导出 cases.md"
                        : "已丢弃暂存用例，可重新生成测试用例");
                return TestCaseTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_TESTCASE, id, OperationActions.DISCARD,
                    task.getProvider(), operator(username, task), 0L,
                    vo == null ? "已丢弃暂存用例" : vo.message());
            return vo;
        });
    }

    /** 导出 cases.md（6 列用例表 + 需求点清单），与 test-case-writer skill 输出契约一致。 */
    @Transactional(readOnly = true)
    public TestCaseExportVO export(Long id) {
        TestCaseTask task = get(id);
        // 有暂存待确认的结果时一律不可导出：即便库里已有旧的持久用例，页面上展示的是暂存版本，
        // 直接导出旧用例会和用户看到的内容不一致，必须先确认入库或丢弃暂存。
        TestCaseSet staged = readStagedCases(task);
        if (staged != null && staged.cases() != null && !staged.cases().isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "测试用例尚未确认入库（暂存 " + staged.cases().size() + " 条），请先确认入库或丢弃暂存再导出");
        }
        TestCaseSet set = readCases(task);
        if (set == null || set.cases() == null || set.cases().isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请先生成测试用例再导出");
        }
        PointPlan plan = readPlan(task);
        return new TestCaseExportVO(exportFileName(task.getTitle()), exporter.toMarkdown(task, plan, set));
    }

    // ------------------------------------------------------------------ 内部

    /**
     * 任务级互斥：同一任务同一时刻只允许一个耗时动作在跑，重复点击直接给出可读提示，
     * 而不是把同一份需求重复发给模型。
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

    private TestCaseTask get(Long id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "用例任务不存在"));
    }

    private CaseProvider resolveProvider(String name) {
        if (name != null && !name.isBlank()) {
            CaseProvider direct = providers.get(name.trim().toUpperCase());
            if (direct != null) {
                return direct;
            }
        }
        CaseProvider mock = providers.get("MOCK");
        if (mock == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "未找到可用的用例生成提供方");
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

    private PointPlan readPlan(TestCaseTask task) {
        if (task.getPointsJson() == null || task.getPointsJson().isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(task.getPointsJson(), PointPlan.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "需求点数据损坏");
        }
    }

    private ModuleTopology readTopology(TestCaseTask task) {
        if (task.getTopologyJson() == null || task.getTopologyJson().isBlank()) {
            return ModuleTopology.empty();
        }
        try {
            ModuleTopology topology = objectMapper.readValue(task.getTopologyJson(), ModuleTopology.class);
            return topology == null ? ModuleTopology.empty() : topology;
        } catch (JsonProcessingException e) {
            log.warn("用例任务 {} 的依赖拓扑数据损坏，按空拓扑处理：{}", task.getId(), e.getMessage());
            return ModuleTopology.empty();
        }
    }

    /** 生成依赖拓扑；模型不可用/调用失败都不影响主流程，退回确定性引用依赖。 */
    private ModuleTopology safeTopology(Long id, TestCaseTask task, PointPlan plan) {
        try {
            ModuleTopology topology = resolveProvider(task.getProvider()).topology(task.getTitle(), plan);
            if (topology != null && !topology.isEmpty()) {
                return topology;
            }
        } catch (RuntimeException e) {
            log.warn("用例任务 {} 自动分析模块依赖失败，改用确定性引用依赖：{}", id, e.getMessage());
        }
        return ModuleTopologyBuilder.fallback(plan);
    }

    private TestCaseSet readCases(TestCaseTask task) {
        return parseCases(task.getCasesJson(), "测试用例数据损坏");
    }

    /** 读取暂存待确认的用例（生成后未确认前只写这里，不影响已入库的 casesJson）。 */
    private TestCaseSet readStagedCases(TestCaseTask task) {
        return parseCases(task.getStagedCasesJson(), "暂存测试用例数据损坏");
    }

    private TestCaseSet parseCases(String json, String errorMessage) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, TestCaseSet.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, errorMessage);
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
            base = "test-cases";
        }
        if (base.length() > 80) {
            base = base.substring(0, 80);
        }
        return base + "-测试用例.md";
    }

    private static long elapsedSeconds(long startedAt) {
        return (System.currentTimeMillis() - startedAt) / 1000;
    }

    private static String operator(String username, TestCaseTask task) {
        if (username != null && !username.isBlank()) {
            return username;
        }
        return task.getCreatedBy() == null ? "system" : task.getCreatedBy();
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
