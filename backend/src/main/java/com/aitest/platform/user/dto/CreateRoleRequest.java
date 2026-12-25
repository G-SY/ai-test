package com.aitest.platform.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record CreateRoleRequest(
        @NotBlank
        @Pattern(regexp = "^[A-Z][A-Z0-9_]{1,31}$", message = "角色编码需为大写字母开头，可含大写字母/数字/下划线")
        String code,
        @NotBlank @Size(max = 64) String name,
        @Size(max = 255) String description,
        Set<Long> permissionIds
) {
}
