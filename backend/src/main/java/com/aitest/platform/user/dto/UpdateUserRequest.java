package com.aitest.platform.user.dto;

import com.aitest.platform.user.entity.UserStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record UpdateUserRequest(
        @Size(max = 64) String nickname,
        @Email @Size(max = 128) String email,
        UserStatus status,
        Set<String> roleCodes
) {
}
