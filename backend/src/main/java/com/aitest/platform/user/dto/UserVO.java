package com.aitest.platform.user.dto;

import com.aitest.platform.user.entity.AuthProvider;
import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.entity.UserStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

public record UserVO(
        Long id,
        String username,
        String nickname,
        String email,
        String avatar,
        UserStatus status,
        AuthProvider provider,
        List<String> roles,
        List<String> permissions,
        LocalDateTime lastLoginAt,
        LocalDateTime createdAt
) {

    public static UserVO from(User user) {
        List<String> roleCodes = user.getRoles() == null
                ? List.of()
                : user.getRoles().stream().map(Role::getCode).sorted().toList();
        List<String> permissionCodes = user.getRoles() == null
                ? List.of()
                : user.getRoles().stream()
                        .flatMap(role -> role.getPermissions() == null
                                ? Stream.<Permission>empty()
                                : role.getPermissions().stream())
                        .map(Permission::getCode)
                        .distinct()
                        .sorted()
                        .toList();
        return new UserVO(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getEmail(),
                user.getAvatar(),
                user.getStatus(),
                user.getProvider(),
                roleCodes,
                permissionCodes,
                user.getLastLoginAt(),
                user.getCreatedAt()
        );
    }
}
