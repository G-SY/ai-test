package com.aitest.platform.acceptance.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateAcceptanceRequest(
        @NotBlank @Size(max = 200) String title,
        @NotBlank String changeText,
        @Size(max = 200) String changeFileName) {
}
