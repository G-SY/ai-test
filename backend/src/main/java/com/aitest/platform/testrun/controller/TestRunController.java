package com.aitest.platform.testrun.controller;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.common.Result;
import com.aitest.platform.eval.dto.ParsedDocumentVO;
import com.aitest.platform.eval.service.DocumentTextExtractor;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.oplog.OperationActions;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.aitest.platform.security.UserPrincipal;
import com.aitest.platform.testrun.dto.CreateRunRequest;
import com.aitest.platform.testrun.dto.RunReportVO;
import com.aitest.platform.testrun.dto.RunTaskDetailVO;
import com.aitest.platform.testrun.dto.RunTaskVO;
import com.aitest.platform.testrun.service.RunFailureRecorder;
import com.aitest.platform.testrun.service.TestRunService;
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
 * 用例执行接口（对应 test-case-runner skill）：输入 cases.md + 被测地址，输出执行报告。
 * 权限码：eval:testrun（查看/导出）/ :create（建任务）/ :run（执行）/ :delete。
 */
@RestController
@RequestMapping("/api/eval/testrun")
@RequiredArgsConstructor
public class TestRunController {

    private final TestRunService testRunService;
    private final RunFailureRecorder failureRecorder;
    private final ModelConfigService modelConfigService;
    private final DocumentTextExtractor documentTextExtractor;

    @GetMapping
    @PreAuthorize("hasAuthority('eval:testrun')")
    public Result<PageResult<RunTaskVO>> page(@RequestParam(defaultValue = "1") int page,
                                              @RequestParam(defaultValue = "10") int size) {
        return Result.ok(testRunService.page(page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:testrun')")
    public Result<RunTaskDetailVO> detail(@PathVariable Long id) {
        return Result.ok(testRunService.detail(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('eval:testrun:create')")
    public Result<RunTaskVO> create(@Valid @RequestBody CreateRunRequest request,
                                    @AuthenticationPrincipal UserPrincipal principal,
                                    @RequestParam(required = false) String provider) {
        String username = principal == null ? "system" : principal.getUsername();
        // 不指定提供方时：已启用模型就走真实浏览器执行，否则退回演示数据
        String selected = (provider == null || provider.isBlank())
                ? (modelConfigService.isEnabled(ModelFeature.TEST_CASE_RUNNER) ? "LLM" : "MOCK")
                : provider;
        return Result.ok(testRunService.create(request, username, selected));
    }

    /** 上传 cases.md（.md / .txt / .docx / .pdf）解析成纯文本，回填到输入框。 */
    @PostMapping(value = "/parse-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('eval:testrun:create', 'eval:testrun:run')")
    public Result<ParsedDocumentVO> parseFile(@RequestParam("file") MultipartFile file) {
        return Result.ok(documentTextExtractor.extract(file));
    }

    @PostMapping("/{id}/run")
    @PreAuthorize("hasAuthority('eval:testrun:run')")
    public Result<RunTaskVO> run(@PathVariable Long id,
                                 @AuthenticationPrincipal UserPrincipal principal) {
        String username = principal == null ? "system" : principal.getUsername();
        return execute(id, () -> testRunService.run(id, username));
    }

    @GetMapping("/{id}/export")
    @PreAuthorize("hasAuthority('eval:testrun')")
    public Result<RunReportVO> export(@PathVariable Long id) {
        return Result.ok(testRunService.export(id));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:testrun:delete')")
    public Result<Void> delete(@PathVariable Long id) {
        testRunService.delete(id);
        return Result.ok(null);
    }

    /**
     * 执行用例。失败时把任务标记成 FAILED 并保留原因（在本方法、事务已回滚后记录）；
     * 业务校验类错误（未配置模型、找不到浏览器、正在执行中）不算任务失败，保持原状态可直接重试。
     */
    private Result<RunTaskVO> execute(Long id, Supplier<RunTaskVO> body) {
        long startedAt = System.currentTimeMillis();
        try {
            return Result.ok(body.get());
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            failureRecorder.record(id, OperationActions.RUN, e, System.currentTimeMillis() - startedAt);
            throw e;
        }
    }
}
