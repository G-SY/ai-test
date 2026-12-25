package com.aitest.platform.acceptance.controller;

import com.aitest.platform.acceptance.dto.AcceptanceTaskDetailVO;
import com.aitest.platform.acceptance.dto.AcceptanceTaskVO;
import com.aitest.platform.acceptance.dto.CreateAcceptanceRequest;
import com.aitest.platform.acceptance.service.AcceptanceFailureRecorder;
import com.aitest.platform.acceptance.service.AcceptanceService;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.common.Result;
import com.aitest.platform.eval.dto.ParsedDocumentVO;
import com.aitest.platform.eval.service.DocumentTextExtractor;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.aitest.platform.security.UserPrincipal;
import com.aitest.platform.testcase.dto.TestCaseExportVO;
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
 * 变更验收用例生成接口（对应 acceptance-case-writer skill）。
 * 权限码：eval:acceptance（查看/导出）/ :create（建任务）/ :run（拆验收点、生成验收用例）/ :delete。
 */
@RestController
@RequestMapping("/api/eval/acceptance")
@RequiredArgsConstructor
public class AcceptanceController {

    private final AcceptanceService acceptanceService;
    private final AcceptanceFailureRecorder failureRecorder;
    private final ModelConfigService modelConfigService;
    private final DocumentTextExtractor documentTextExtractor;

    @GetMapping
    @PreAuthorize("hasAuthority('eval:acceptance')")
    public Result<PageResult<AcceptanceTaskVO>> page(@RequestParam(defaultValue = "1") int page,
                                                     @RequestParam(defaultValue = "10") int size) {
        return Result.ok(acceptanceService.page(page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:acceptance')")
    public Result<AcceptanceTaskDetailVO> detail(@PathVariable Long id) {
        return Result.ok(acceptanceService.detail(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('eval:acceptance:create')")
    public Result<AcceptanceTaskVO> create(@Valid @RequestBody CreateAcceptanceRequest request,
                                           @AuthenticationPrincipal UserPrincipal principal,
                                           @RequestParam(required = false) String provider) {
        String username = principal == null ? "system" : principal.getUsername();
        // 不指定提供方时：已启用真实模型就走真实模型，否则退回演示数据（避免开箱即报错）
        String selected = (provider == null || provider.isBlank())
                ? (modelConfigService.isEnabled(ModelFeature.ACCEPTANCE_CASE_WRITER) ? "LLM" : "MOCK")
                : provider;
        return Result.ok(acceptanceService.create(request, username, selected));
    }

    /** 上传变更说明文件并解析成纯文本（.md / .txt / .docx / .pdf），只回填不落库。 */
    @PostMapping(value = "/parse-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('eval:acceptance:create', 'eval:acceptance:run')")
    public Result<ParsedDocumentVO> parseFile(@RequestParam("file") MultipartFile file) {
        return Result.ok(documentTextExtractor.extract(file));
    }

    @PostMapping("/{id}/plan")
    @PreAuthorize("hasAuthority('eval:acceptance:run')")
    public Result<AcceptanceTaskVO> plan(@PathVariable Long id,
                                         @AuthenticationPrincipal UserPrincipal principal) {
        return run(id, OperationActions.PLAN, () -> acceptanceService.plan(id, username(principal)));
    }

    @PostMapping("/{id}/author")
    @PreAuthorize("hasAuthority('eval:acceptance:run')")
    public Result<AcceptanceTaskVO> author(@PathVariable Long id,
                                           @AuthenticationPrincipal UserPrincipal principal) {
        return run(id, OperationActions.AUTHOR, () -> acceptanceService.author(id, username(principal)));
    }

    @GetMapping("/{id}/export")
    @PreAuthorize("hasAuthority('eval:acceptance')")
    public Result<TestCaseExportVO> export(@PathVariable Long id) {
        return Result.ok(acceptanceService.export(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:acceptance:delete')")
    public Result<Void> delete(@PathVariable Long id) {
        acceptanceService.delete(id);
        return Result.ok(null);
    }

    /**
     * 执行两段之一。失败时把任务标记成 FAILED 并保留原因——
     * 必须在本方法（事务已回滚）里记录，不能在执行方法的事务内部写，否则会被一起回滚。
     * 业务校验类错误（未配置模型、正在执行中、状态不允许）不算任务失败，保持原状态可直接重试。
     */
    private Result<AcceptanceTaskVO> run(Long id, String action, Supplier<AcceptanceTaskVO> body) {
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
