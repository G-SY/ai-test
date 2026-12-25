package com.aitest.platform.user.dto;

import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.RoleCode;

import java.util.Arrays;
import java.util.List;

public record RoleVO(
        Long id,
        String code,
        String name,
        String description,
        boolean builtin,
        List<Long> permissionIds
) {

    public static RoleVO from(Role role) {
        boolean builtin = Arrays.stream(RoleCode.values())
                .anyMatch(code -> code.name().equals(role.getCode()));
        List<Long> permissionIds = role.getPermissions() == null
                ? List.of()
                : role.getPermissions().stream().map(Permission::getId).sorted().toList();
        return new RoleVO(role.getId(), role.getCode(), role.getName(), role.getDescription(), builtin, permissionIds);
    }
}
