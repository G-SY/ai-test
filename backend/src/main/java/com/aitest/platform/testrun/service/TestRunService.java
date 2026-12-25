package com.aitest.platform.testrun.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.oplog.service.OperationLogService;
import com.aitest.platform.testrun.dto.CreateRunRequest;
import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunContext;
import com.aitest.platform.testrun.dto.RunReportVO;
import com.aitest.platform.testrun.dto.RunResult;
import com.aitest.platform.testrun.dto.RunTaskDetailVO;
import com.aitest.platform.testrun.dto.RunTaskVO;
import com.aitest.platform.testrun.entity.RunStatus;
import com.aitest.platform.testrun.entity.TestRunTask;
import com.aitest.platform.testrun.provider.RunProvider;
import com.aitest.platform.testrun.repository.TestRunTaskRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 用例执行的编排层：解析 cases.md → 逐条执行（浏览器 + 模型判定，或演示数据）→ 出执行报告。
 * <p>
 * 与用例生成同构：<b>执行期间不包数据库事务</b>（一次浏览器执行可能几分钟），
 * 「短读 → 事务外执行 → 短事务落结果与报告」；running map 做任务级互斥，防重复点击跑两遍。
 */
@Service
public class TestRunService {

    private static final Logger log = LoggerFactory.getLogger(TestRunService.class);

    private final TestRunTaskRepository taskRepository;
    private final MarkdownCaseParser parser;
    private final RunReportExporter exporter;
    private final ObjectMapper objectMapper;
    private final OperationLogService operationLogService;
    private final Map<String, RunProvider> providers;
    private final TransactionTemplate tx;
    private final Map<Long, String> running = new ConcurrentHashMap<>();

    public TestRunService(TestRunTaskRepository taskRepository, MarkdownCaseParser parser,
                          RunReportExporter exporter, ObjectMapper objectMapper,
                          OperationLogService operationLogService,
                          List<RunProvider> providerList, TransactionTemplate tx) {
        this.taskRepository = taskRepository;
        this.parser = parser;
        this.exporter = exporter;
        this.objectMapper = objectMapper;
        this.operationLogService = operationLogService;
        this.providers = new LinkedHashMap<>();
        providerList.forEach(p -> this.providers.put(p.name(), p));
        this.tx = tx;
    }

    // ------------------------------------------------------------------ 任务

    @Transactional
    public RunTaskVO create(CreateRunRequest request, String username, String providerName) {
        List<RunCase> cases = parser.parse(request.casesMarkdown());
        TestRunTask task = new TestRunTask();
        task.setTitle(request.title().trim());
        task.setTargetUrl(request.targetUrl().trim());
        task.setCasesMarkdown(request.casesMarkdown());
        task.setCasesFileName(defaultIfBlank(request.casesFileName(), "cases.md"));
        task.setAssetsPath(trimToNull(request.assetsPath()));
        task.setLoginAccount(trimToNull(request.loginAccount()));
        task.setLoginPassword(trimToNull(request.loginPassword()));
        task.setAllowIrreversible(Boolean.TRUE.equals(request.allowIrreversible()));
        task.setProvider(resolveProvider(providerName).name());
        task.setStatus(RunStatus.CREATED);
        task.setCaseCount(cases.size());
        task.setCasesJson(writeJson(cases));
        task.setMessage("任务已创建，共解析到 " + cases.size() + " 条用例，可开始执行");
        TestRunTask saved = taskRepository.save(task);
        operationLogService.recordSuccess(OperationActions.TASK_TESTRUN, saved.getId(), OperationActions.CREATE,
                saved.getProvider(), username, 0L,
                "任务已创建，解析到 " + saved.getCaseCount() + " 条用例，被测地址 " + saved.getTargetUrl() + "，可开始执行");
        return RunTaskVO.from(saved);
    }

    @Transactional(readOnly = true)
    public PageResult<RunTaskVO> page(int page, int size) {
        PageRequest pageable = PageRequest.of(page <= 1 ? 0 : page - 1, size <= 0 ? 10 : Math.min(size, 100));
        var result = taskRepository.findAllByOrderByIdDesc(pageable);
        return PageResult.of(result.map(RunTaskVO::from));
    }

    @Transactional(readOnly = true)
    public RunTaskDetailVO detail(Long id) {
        TestRunTask task = get(id);
        return new RunTaskDetailVO(
                RunTaskVO.from(task),
                readCases(task),
                readResults(task),
                task.getAssetsPath(),
                task.isAllowIrreversible(),
                task.getReportMarkdown(),
                operationLogService.list(OperationActions.TASK_TESTRUN, id));
    }

    @Transactional
    public void delete(Long id) {
        requireIdle(id, "删除");
        taskRepository.delete(get(id));
        operationLogService.deleteAll(OperationActions.TASK_TESTRUN, id);
        deleteScreenshots(id);
    }

    /** 顺手清掉该任务的截图目录（失败不影响删除结果）。 */
    private void deleteScreenshots(Long id) {
        Path dir = Path.of("data", "run-screenshots", String.valueOf(id));
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 单个文件删不掉就留着，不阻塞任务删除
                }
            });
        } catch (IOException e) {
            log.warn("清理任务 {} 的截图目录失败: {}", id, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 执行

    /** 逐条执行用例并生成报告（重复执行会覆盖上次结果）。 */
    public RunTaskVO run(Long id, String username) {
        return guarded(id, "执行用例", () -> {
            TestRunTask task = get(id);
            List<RunCase> cases = readCases(task);
            if (cases.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "任务里没有用例，无法执行");
            }
            RunContext context = new RunContext(
                    id,
                    task.getTargetUrl(),
                    cases,
                    task.getAssetsPath(),
                    task.isAllowIrreversible(),
                    task.getLoginAccount(),
                    task.getLoginPassword(),
                    "data/run-screenshots/" + id);
            long startedAt = System.currentTimeMillis();
            List<RunResult> raw = resolveProvider(task.getProvider()).run(context);
            List<RunResult> results = normalizeResults(cases, raw);
            log.info("执行任务 {} 完成：{} 条用例（通过 {} / 失败 {} / 阻塞 {}），耗时 {}s", id,
                    results.size(), count(results, "通过"), count(results, "失败"), count(results, "阻塞"),
                    elapsedSeconds(startedAt));

            RunTaskVO vo = tx.execute(status -> {
                TestRunTask fresh = get(id);
                fresh.setResultsJson(writeJson(results));
                fresh.setPassCount(count(results, "通过"));
                fresh.setFailCount(count(results, "失败"));
                fresh.setBlockedCount(count(results, "阻塞"));
                fresh.setStatus(RunStatus.REPORT_READY);
                fresh.setUpdatedAt(LocalDateTime.now());
                fresh.setReportMarkdown(exporter.toMarkdown(fresh, cases, results));
                fresh.setMessage("执行完成：通过 " + fresh.getPassCount() + " / 失败 " + fresh.getFailCount()
                        + " / 阻塞 " + fresh.getBlockedCount() + "（共 " + results.size() + " 条）");
                return RunTaskVO.from(taskRepository.save(fresh));
            });
            operationLogService.recordSuccess(OperationActions.TASK_TESTRUN, id, OperationActions.RUN,
                    task.getProvider(), operator(username, task), System.currentTimeMillis() - startedAt,
                    vo == null ? "用例执行完成" : vo.message());
            return vo;
        });
    }

    /** 导出执行报告 markdown（契约见 scripts/check_report.py）。 */
    @Transactional(readOnly = true)
    public RunReportVO export(Long id) {
        TestRunTask task = get(id);
        if (task.getReportMarkdown() == null || task.getReportMarkdown().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请先执行用例再导出执行报告");
        }
        return new RunReportVO(RunReportExporter.fileName(task.getTitle()), task.getReportMarkdown());
    }

    // ------------------------------------------------------------------ 内部

    /** 保证每条用例都有结论：提供方漏返回的补「阻塞」，不出现「没跑到」而没有原因。 */
    private static List<RunResult> normalizeResults(List<RunCase> cases, List<RunResult> raw) {
        Map<String, RunResult> byId = new LinkedHashMap<>();
        if (raw != null) {
            for (RunResult r : raw) {
                if (r != null && r.id() != null) {
                    byId.put(normalizeId(r.id()), r);
                }
            }
        }
        List<RunResult> out = new ArrayList<>();
        for (RunCase c : cases) {
            RunResult r = byId.remove(normalizeId(c.id()));
            if (r == null) {
                out.add(new RunResult(c.id(), c.title(), c.priority(), "阻塞",
                        "执行提供方未返回该条用例的结果", "", ""));
            } else {
                out.add(new RunResult(c.id(), c.title(), c.priority(), r.conclusion(),
                        r.actual() == null ? "" : r.actual(),
                        r.evidence() == null ? "" : r.evidence(),
                        r.screenshotPath() == null ? "" : r.screenshotPath()));
            }
        }
        return out;
    }

    private static String normalizeId(String id) {
        return id.replace("【推断】", "").replace("【待确认】", "").trim();
    }

    private static int count(List<RunResult> results, String conclusion) {
        return (int) results.stream().filter(r -> conclusion.equals(r.conclusion())).count();
    }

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

    private void requireIdle(Long id, String action) {
        String current = running.get(id);
        if (current != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "任务正在执行「" + current + "」，请等待完成后再" + action);
        }
    }

    private TestRunTask get(Long id) {
        return taskRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "执行任务不存在"));
    }

    private RunProvider resolveProvider(String name) {
        if (name != null && !name.isBlank()) {
            RunProvider direct = providers.get(name.trim().toUpperCase());
            if (direct != null) {
                return direct;
            }
        }
        RunProvider mock = providers.get("MOCK");
        if (mock == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "未找到可用的用例执行提供方");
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

    private List<RunCase> readCases(TestRunTask task) {
        if (task.getCasesJson() == null || task.getCasesJson().isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(task.getCasesJson(), new TypeReference<List<RunCase>>() {
            });
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "用例数据损坏");
        }
    }

    private List<RunResult> readResults(TestRunTask task) {
        if (task.getResultsJson() == null || task.getResultsJson().isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(task.getResultsJson(), new TypeReference<List<RunResult>>() {
            });
        } catch (JsonProcessingException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "执行结果数据损坏");
        }
    }

    private static long elapsedSeconds(long startedAt) {
        return (System.currentTimeMillis() - startedAt) / 1000;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String operator(String username, TestRunTask task) {
        if (username != null && !username.isBlank()) {
            return username;
        }
        return task.getCreatedBy() == null ? "system" : task.getCreatedBy();
    }

    private static String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
