package com.aitest.platform.eval.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record JudgeRequest(
        @NotBlank String candidateText,
        @Size(max = 200) String candidateFileName) {
}
