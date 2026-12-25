package com.aitest.platform.auth.dto;

import com.aitest.platform.user.dto.UserVO;

public record TokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        UserVO user
) {
}
