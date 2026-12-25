package com.aitest.platform.testcase.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateCaseTaskRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank String requirementText,
        @Size(max = 200) String requirementFileName) {
}
