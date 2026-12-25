package com.aitest.platform.testcase.controller;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.common.Result;
import com.aitest.platform.eval.dto.ParsedDocumentVO;
import com.aitest.platform.eval.service.DocumentTextExtractor;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.aitest.platform.security.UserPrincipal;
import com.aitest.platform.agent.testcase.dto.ModuleTopology;
import com.aitest.platform.testcase.dto.CreateCaseTaskRequest;
import com.aitest.platform.testcase.dto.TestCaseExportVO;
import com.aitest.platform.testcase.dto.TestCaseTaskDetailVO;
import com.aitest.platform.testcase.dto.TestCaseTaskVO;
import com.aitest.platform.testcase.service.CaseFailureRecorder;
import com.aitest.platform.testcase.service.TestCaseService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.function.Supplier;

/**
 * 测试用例生成接口（对应 test-case-writer skill）。
 * 权限码：eval:testcase（查看/导出）/ :create（建任务）/ :run（拆需求点、生成用例）/ :delete。
 */
@RestController
@RequestMapping("/api/eval/testcase")
@RequiredArgsConstructor
public class TestCaseController {

    private final TestCaseService testCaseService;
    private final CaseFailureRecorder failureRecorder;
    private final ModelConfigService modelConfigService;
    private final DocumentTextExtractor documentTextExtractor;

    @GetMapping
    @PreAuthorize("hasAuthority('eval:testcase')")
    public Result<PageResult<TestCaseTaskVO>> page(@RequestParam(defaultValue = "1") int page,
                                                 @RequestParam(defaultValue = "10") int size) {
        return Result.ok(testCaseService.page(page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:testcase')")
    public Result<TestCaseTaskDetailVO> detail(@PathVariable Long id) {
        return Result.ok(testCaseService.detail(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('eval:testcase:create')")
    public Result<TestCaseTaskVO> create(@Valid @RequestBody CreateCaseTaskRequest request,
                                         @AuthenticationPrincipal UserPrincipal principal,
                                         @RequestParam(required = false) String provider) {
        String username = principal == null ? "system" : principal.getUsername();
        // 不指定提供方时：已启用真实模型就走真实模型，否则退回演示数据（避免开箱即报错）
        String selected = (provider == null || provider.isBlank())
                ? (modelConfigService.isEnabled(ModelFeature.TEST_CASE_WRITER) ? "LLM" : "MOCK")
                : provider;
        return Result.ok(testCaseService.create(request, username, selected));
    }

    /** 上传需求文件并解析成纯文本（.md / .txt / .docx / .pdf），只回填不落库。 */
    @PostMapping(value = "/parse-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('eval:testcase:create', 'eval:testcase:run')")
    public Result<ParsedDocumentVO> parseFile(@RequestParam("file") MultipartFile file) {
        return Result.ok(documentTextExtractor.extract(file));
    }

    @PostMapping("/{id}/plan")
    @PreAuthorize("hasAuthority('eval:testcase:run')")
    public Result<TestCaseTaskVO> plan(@PathVariable Long id,
                                       @AuthenticationPrincipal UserPrincipal principal) {
        return run(id, OperationActions.PLAN, () -> testCaseService.plan(id, username(principal)));
    }

    @PostMapping("/{id}/author")
    @PreAuthorize("hasAuthority('eval:testcase:run')")
    public Result<TestCaseTaskVO> author(@PathVariable Long id,
                                         @AuthenticationPrincipal UserPrincipal principal) {
        return run(id, OperationActions.AUTHOR, () -> testCaseService.author(id, username(principal)));
    }

    /** 确认入库：把暂存待确认的用例写入持久态（CASES_READY），清空暂存区。 */
    @PostMapping("/{id}/confirm-cases")
    @PreAuthorize("hasAuthority('eval:testcase:run')")
    public Result<TestCaseTaskVO> confirmCases(@PathVariable Long id,
                                            @AuthenticationPrincipal UserPrincipal principal) {
        return Result.ok(testCaseService.confirmCases(id, username(principal)));
    }

    /** 丢弃暂存用例：只清暂存区，已入库的用例保留。 */
    @PostMapping("/{id}/discard-staged")
    @PreAuthorize("hasAuthority('eval:testcase:run')")
    public Result<TestCaseTaskVO> discardStaged(@PathVariable Long id,
                                             @AuthenticationPrincipal UserPrincipal principal) {
        return Result.ok(testCaseService.discardStaged(id, username(principal)));
    }

    /** 重新分析模块职责摘要与依赖拓扑（不改变任务状态；模型不可用时服务端会退回确定性引用依赖）。 */
    @PostMapping("/{id}/topology")
    @PreAuthorize("hasAuthority('eval:testcase:run')")
    public Result<ModuleTopology> topology(@PathVariable Long id,
                                            @AuthenticationPrincipal UserPrincipal principal) {
        return Result.ok(testCaseService.topology(id, username(principal)));
    }

    @GetMapping("/{id}/export")
    @PreAuthorize("hasAuthority('eval:testcase')")
    public Result<TestCaseExportVO> export(@PathVariable Long id) {
        return Result.ok(testCaseService.export(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:testcase:delete')")
    public Result<Void> delete(@PathVariable Long id) {
        testCaseService.delete(id);
        return Result.ok(null);
    }

    /**
     * 执行两段之一。失败时把任务标记成 FAILED 并保留原因——
     * 必须在本方法（事务已回滚）里记录，不能在执行方法的事务内部写，否则会被一起回滚。
     * 业务校验类错误（未配置模型、正在执行中、状态不允许）不算任务失败，保持原状态可直接重试。
     */
    private Result<TestCaseTaskVO> run(Long id, String action, Supplier<TestCaseTaskVO> body) {
        long startedAt = System.currentTimeMillis();
        try {
            return Result.ok(body.get());
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            failureRecorder.record(id, action, e, System.currentTimeMillis() - startedAt);
            throw e;
        }
    }

    private static String username(UserPrincipal principal) {
        return principal == null ? "system" : principal.getUsername();
    }
}
