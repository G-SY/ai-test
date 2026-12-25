package com.aitest.platform.testcase.service;

import com.aitest.platform.agent.testcase.dto.TestCaseSet;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.oplog.service.OperationLogService;
import com.aitest.platform.testcase.dto.TestCaseTaskVO;
import com.aitest.platform.testcase.entity.CaseStatus;
import com.aitest.platform.testcase.entity.TestCaseTask;
import com.aitest.platform.testcase.provider.CaseProvider;
import com.aitest.platform.testcase.provider.MockCaseProvider;
import com.aitest.platform.testcase.repository.TestCaseTaskRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 用例「暂存 → 确认入库 → 持久态」状态流转：
 * 生成只写暂存区，确认才搬进 cases_json/caseCount；重新生成不覆盖已入库用例；丢弃暂存保留已入库用例。
 */
class TestCaseStagingTest {

    private static final String REQUIREMENT = """
            ## 登录
            - 支持手机号与密码登录并跳转到工作台
            - 密码错误时提示重新输入
            ## 订单
            - 提交订单生成唯一订单号并展示结果
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<TestCaseTask> store = new AtomicReference<>();
    private final AtomicLong ids = new AtomicLong(1);
    private TestCaseService service;

    @BeforeEach
    void setUp() {
        TestCaseTaskRepository repository = mock(TestCaseTaskRepository.class);
        when(repository.save(any(TestCaseTask.class))).thenAnswer(inv -> {
            TestCaseTask task = inv.getArgument(0);
            if (task.getId() == null) {
                task.setId(ids.getAndIncrement());
            }
            store.set(task);
            return task;
        });
        when(repository.findById(any(Long.class))).thenAnswer(inv -> Optional.ofNullable(store.get()));

        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any(TransactionCallback.class))).thenAnswer(inv -> {
            TransactionCallback<?> callback = inv.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });

        List<CaseProvider> providers = List.of(new MockCaseProvider());
        service = new TestCaseService(repository, new TestCaseMarkdownExporter(), objectMapper,
                mock(OperationLogService.class), providers, tx);

        TestCaseTask task = new TestCaseTask();
        task.setId(1L);
        task.setTitle("暂存流转测试");
        task.setProvider("MOCK");
        task.setRequirementText(REQUIREMENT);
        task.setRequirementFileName("requirement.md");
        task.setStatus(CaseStatus.CREATED);
        store.set(task);
    }

    @Test
    void authorWritesStagedOnlyAndConfirmMovesItToPersisted() {
        service.plan(1L, "tester");
        assertEquals(CaseStatus.POINTS_READY, store.get().getStatus());

        TestCaseTaskVO authored = service.author(1L, "tester");
        TestCaseTask task = store.get();
        assertEquals("CASES_STAGED", authored.status());
        assertEquals(CaseStatus.CASES_STAGED, task.getStatus());
        assertNotNull(task.getStagedCasesJson());
        assertTrue(task.getStagedCaseCount() > 0);
        // 未确认前不写持久列
        assertNull(task.getCasesJson());
        assertEquals(0, task.getCaseCount());
        assertEquals(task.getStagedCaseCount(), authored.stagedCaseCount());
        assertEquals(0, authored.caseCount());

        // 暂存态不可导出
        BusinessException exportError = assertThrows(BusinessException.class, () -> service.export(1L));
        assertTrue(exportError.getMessage().contains("尚未确认入库"), exportError.getMessage());

        // 确认入库：暂存 → 持久态
        int stagedCount = task.getStagedCaseCount();
        String stagedJson = task.getStagedCasesJson();
        TestCaseTaskVO confirmed = service.confirmCases(1L, "tester");
        task = store.get();
        assertEquals("CASES_READY", confirmed.status());
        assertEquals(CaseStatus.CASES_READY, task.getStatus());
        assertEquals(stagedJson, task.getCasesJson());
        assertEquals(stagedCount, task.getCaseCount());
        assertNull(task.getStagedCasesJson());
        assertEquals(0, task.getStagedCaseCount());
        assertEquals(stagedCount, confirmed.caseCount());
        assertEquals(0, confirmed.stagedCaseCount());

        // 入库后可导出
        String markdown = service.export(1L).content();
        assertTrue(markdown.contains("测试用例"), "导出内容应包含用例表");
    }

    @Test
    void regenerateKeepsPersistedCasesUntilConfirmedAndDiscardKeepsPersisted() {
        service.plan(1L, "tester");
        service.author(1L, "tester");
        service.confirmCases(1L, "tester");
        TestCaseTask persisted = store.get();
        String persistedJson = persisted.getCasesJson();
        int persistedCount = persisted.getCaseCount();
        assertNotNull(persistedJson);

        // 重新生成：只覆盖暂存，不影响已入库持久用例
        service.author(1L, "tester");
        TestCaseTask staged = store.get();
        assertEquals(CaseStatus.CASES_STAGED, staged.getStatus());
        assertEquals(persistedJson, staged.getCasesJson());
        assertEquals(persistedCount, staged.getCaseCount());
        assertNotNull(staged.getStagedCasesJson());
        assertTrue(staged.getStagedCaseCount() > 0);

        // 暂存未确认时不可导出（避免导出旧持久用例与页面预览不一致），确认或丢弃后才恢复
        BusinessException stagedExport = assertThrows(BusinessException.class, () -> service.export(1L));
        assertTrue(stagedExport.getMessage().contains("尚未确认入库"), stagedExport.getMessage());

        // 丢弃暂存：回到 CASES_READY，已入库用例保持不变
        TestCaseTaskVO discarded = service.discardStaged(1L, "tester");
        TestCaseTask afterDiscard = store.get();
        assertEquals("CASES_READY", discarded.status());
        assertEquals(CaseStatus.CASES_READY, afterDiscard.getStatus());
        assertEquals(persistedJson, afterDiscard.getCasesJson());
        assertEquals(persistedCount, afterDiscard.getCaseCount());
        assertNull(afterDiscard.getStagedCasesJson());
        assertEquals(0, afterDiscard.getStagedCaseCount());

        // 没有暂存时丢弃 / 确认都应给出可读报错
        assertThrows(BusinessException.class, () -> service.discardStaged(1L, "tester"));
        assertThrows(BusinessException.class, () -> service.confirmCases(1L, "tester"));
    }

    @Test
    void replanClearsStagedAndPersistedCases() {
        service.plan(1L, "tester");
        service.author(1L, "tester");
        service.confirmCases(1L, "tester");
        service.author(1L, "tester");
        assertNotNull(store.get().getStagedCasesJson());

        service.plan(1L, "tester");
        TestCaseTask task = store.get();
        assertEquals(CaseStatus.POINTS_READY, task.getStatus());
        assertNull(task.getCasesJson());
        assertNull(task.getStagedCasesJson());
        assertEquals(0, task.getCaseCount());
        assertEquals(0, task.getStagedCaseCount());
    }
}
