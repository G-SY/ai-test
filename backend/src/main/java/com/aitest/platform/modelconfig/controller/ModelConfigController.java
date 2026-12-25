package com.aitest.platform.modelconfig.controller;

import com.aitest.platform.common.Result;
import com.aitest.platform.modelconfig.dto.ModelConfigVO;
import com.aitest.platform.modelconfig.dto.ModelTestResultVO;
import com.aitest.platform.modelconfig.dto.TestModelRequest;
import com.aitest.platform.modelconfig.dto.UpdateModelConfigRequest;
import com.aitest.platform.modelconfig.service.ModelConfigService;
import com.aitest.platform.security.UserPrincipal;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模型配置接口：按功能（requirement-rubric 等）维护接口地址 / 模型 / API Key。
 * 权限码：system:model（查看）/ system:model:edit（保存与测试连通）。
 */
@RestController
@RequestMapping("/api/model-configs")
@RequiredArgsConstructor
public class ModelConfigController {

    private final ModelConfigService modelConfigService;

    @GetMapping
    @PreAuthorize("hasAuthority('system:model')")
    public Result<List<ModelConfigVO>> list() {
        return Result.ok(modelConfigService.list());
    }

    @PutMapping("/{featureCode}")
    @PreAuthorize("hasAuthority('system:model:edit')")
    public Result<ModelConfigVO> update(@PathVariable String featureCode,
                                        @Valid @RequestBody UpdateModelConfigRequest request,
                                        @AuthenticationPrincipal UserPrincipal principal) {
        String username = principal == null ? "system" : principal.getUsername();
        return Result.ok(modelConfigService.update(featureCode, request, username));
    }

    @PostMapping("/{featureCode}/test")
    @PreAuthorize("hasAuthority('system:model:edit')")
    public Result<ModelTestResultVO> test(@PathVariable String featureCode,
                                          @RequestBody(required = false) TestModelRequest request) {
        return Result.ok(modelConfigService.test(featureCode, request));
    }
}
