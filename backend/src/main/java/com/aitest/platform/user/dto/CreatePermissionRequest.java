package com.aitest.platform.user.dto;

import com.aitest.platform.user.entity.PermissionType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreatePermissionRequest(
        Long parentId,
        @NotBlank
        @Pattern(regexp = "^[A-Za-z][A-Za-z0-9:_-]{1,95}$", message = "编码需以字母开头，可含字母数字及 : _ -")
        String code,
        @NotBlank @Size(max = 64) String name,
        @NotNull PermissionType type,
        @Size(max = 128) String path,
        @Size(max = 128) String component,
        @Size(max = 64) String icon,
        Integer sortNo,
        Boolean visible
) {
}
