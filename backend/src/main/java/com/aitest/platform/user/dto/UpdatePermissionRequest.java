package com.aitest.platform.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdatePermissionRequest(
        Long parentId,
        @NotBlank @Size(max = 64) String name,
        @Size(max = 128) String path,
        @Size(max = 128) String component,
        @Size(max = 64) String icon,
        Integer sortNo,
        Boolean visible
) {
}
