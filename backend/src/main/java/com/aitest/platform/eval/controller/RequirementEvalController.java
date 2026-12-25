package com.aitest.platform.eval.controller;

import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.common.Result;
import com.aitest.platform.eval.dto.CreateTaskRequest;
import com.aitest.platform.eval.dto.EvalTaskDetailVO;
import com.aitest.platform.eval.dto.EvalTaskVO;
import com.aitest.platform.eval.dto.JudgeRequest;
import com.aitest.platform.eval.dto.ParsedDocumentVO;
import com.aitest.platform.eval.dto.UpdateRubricRequest;
import com.aitest.platform.eval.service.DocumentTextExtractor;
import com.aitest.platform.eval.service.EvalFailureRecorder;
import com.aitest.platform.eval.service.EvaluationService;
import com.aitest.platform.security.UserPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 规范需求评测接口。
 * 权限码：eval:requirement（查看）/ :create（建任务）/ :run（执行三段）/ :delete。
 */
@RestController
@RequestMapping("/api/eval/requirement")
@RequiredArgsConstructor
public class RequirementEvalController {

    private final EvaluationService evaluationService;
    private final EvalFailureRecorder failureRecorder;
    private final ModelConfigService modelConfigService;
    private final DocumentTextExtractor documentTextExtractor;

    @GetMapping
    @PreAuthorize("hasAuthority('eval:requirement')")
    public Result<PageResult<EvalTaskVO>> page(@RequestParam(defaultValue = "1") int page,
                                               @RequestParam(defaultValue = "10") int size) {
        return Result.ok(evaluationService.page(page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:requirement')")
    public Result<EvalTaskDetailVO> detail(@PathVariable Long id) {
        return Result.ok(evaluationService.detail(id));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('eval:requirement:create')")
    public Result<EvalTaskVO> create(@Valid @RequestBody CreateTaskRequest request,
                                     @AuthenticationPrincipal UserPrincipal principal,
                                     @RequestParam(required = false) String provider) {
        String username = principal == null ? "system" : principal.getUsername();
        // 不指定提供方时：已启用真实模型就走真实模型，否则退回演示数据（避免开箱即报错）
        String selected = (provider == null || provider.isBlank())
                ? (modelConfigService.isEnabled(ModelFeature.REQUIREMENT_RUBRIC) ? "LLM" : "MOCK")
                : provider;
        return Result.ok(evaluationService.create(request, username, selected));
    }

    /**
     * 上传 PRD / 候选文件并解析成纯文本（.md / .txt / .docx / .pdf）。
     * 只做解析回填，不落库；用户在弹窗里确认/修改后再走正常的新建或校验接口。
     */
    @PostMapping(value = "/parse-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyAuthority('eval:requirement:create', 'eval:requirement:run')")
    public Result<ParsedDocumentVO> parseFile(@RequestParam("file") MultipartFile file) {
        return Result.ok(documentTextExtractor.extract(file));
    }

    @PostMapping("/{id}/plan")
    @PreAuthorize("hasAuthority('eval:requirement:run')")
    public Result<EvalTaskVO> plan(@PathVariable Long id) {
        return run(id, () -> evaluationService.plan(id));
    }

    @PostMapping("/{id}/author")
    @PreAuthorize("hasAuthority('eval:requirement:run')")
    public Result<EvalTaskVO> author(@PathVariable Long id) {
        return run(id, () -> evaluationService.author(id));
    }

    @PostMapping("/{id}/judge")
    @PreAuthorize("hasAuthority('eval:requirement:run')")
    public Result<EvalTaskVO> judge(@PathVariable Long id, @Valid @RequestBody JudgeRequest request) {
        return run(id, () -> evaluationService.judge(id, request));
    }

    /**
     * 执行三段之一。失败时把任务标记成 FAILED 并保留原因——
     * 必须在本方法（事务已回滚）里记录，不能在执行方法的事务内部写，否则会被一起回滚。
     */
    private Result<EvalTaskVO> run(Long id, java.util.function.Supplier<EvalTaskVO> action) {
        try {
            return Result.ok(action.get());
        } catch (RuntimeException e) {
            failureRecorder.record(id, e.getMessage());
            throw e;
        }
    }

    /**
     * 标准自审：只出意见，不改要点、不影响已有校验结果。
     * 失败不把任务标成 FAILED（现有产物仍然有效）。
     */
    @PostMapping("/{id}/review")
    @PreAuthorize("hasAuthority('eval:requirement:review')")
    public Result<EvalTaskDetailVO> review(@PathVariable Long id) {
        return Result.ok(evaluationService.review(id));
    }

    /** 人工编辑某领域的评测要点（覆盖式提交）。 */
    @PutMapping("/{id}/domains/{domainId}")
    @PreAuthorize("hasAuthority('eval:requirement:edit')")
    public Result<EvalTaskDetailVO> updateRubric(@PathVariable Long id,
                                                 @PathVariable String domainId,
                                                 @Valid @RequestBody UpdateRubricRequest request) {
        return Result.ok(evaluationService.updateRubric(id, domainId, request.rubric()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('eval:requirement:delete')")
    public Result<Void> delete(@PathVariable Long id) {
        evaluationService.delete(id);
        return Result.ok(null);
    }
}
