package com.aitest.platform.testrun.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建用例执行任务。被测地址必填（skill 输入契约：没给地址就停下询问，不猜）；
 * casesMarkdown 为上游 cases.md 原文；其余可选。
 */
public record CreateRunRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 500) String targetUrl,
        @NotBlank String casesMarkdown,
        @Size(max = 200) String casesFileName,
        @Size(max = 500) String assetsPath,
        @Size(max = 120) String loginAccount,
        @Size(max = 120) String loginPassword,
        Boolean allowIrreversible) {
}
