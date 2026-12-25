package com.aitest.platform.user.dto;

import com.aitest.platform.user.entity.UserStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Set;

public record CreateUserRequest(
        @NotBlank @Size(min = 3, max = 64) String username,
        @NotBlank @Size(min = 6, max = 64) String password,
        @Size(max = 64) String nickname,
        @Email @Size(max = 128) String email,
        Set<String> roleCodes,
        UserStatus status
) {
}
