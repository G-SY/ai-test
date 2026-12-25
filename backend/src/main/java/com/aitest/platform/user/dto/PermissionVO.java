package com.aitest.platform.user.dto;

import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.PermissionType;

import java.util.ArrayList;
import java.util.List;

public record PermissionVO(
        Long id,
        Long parentId,
        String code,
        String name,
        PermissionType type,
        String path,
        String component,
        String icon,
        Integer sortNo,
        boolean visible,
        List<PermissionVO> children
) {

    public static PermissionVO from(Permission permission) {
        return new PermissionVO(
                permission.getId(),
                permission.getParentId(),
                permission.getCode(),
                permission.getName(),
                permission.getType(),
                permission.getPath(),
                permission.getComponent(),
                permission.getIcon(),
                permission.getSortNo(),
                permission.isVisible(),
                new ArrayList<>()
        );
    }
}
