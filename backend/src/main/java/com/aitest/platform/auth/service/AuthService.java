package com.aitest.platform.auth.service;

import com.aitest.platform.auth.dto.LoginRequest;
import com.aitest.platform.auth.dto.TokenResponse;
import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.security.JwtTokenProvider;
import com.aitest.platform.security.TokenBlacklistService;
import com.aitest.platform.security.UserPrincipal;
import com.aitest.platform.user.dto.UserVO;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.entity.UserStatus;
import com.aitest.platform.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final TokenBlacklistService tokenBlacklistService;

    @Transactional
    public TokenResponse login(LoginRequest request) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.username(), request.password()));
        } catch (DisabledException e) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }

        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        User user = userRepository.findById(principal.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));

        user.setLastLoginAt(LocalDateTime.now());
        userRepository.save(user);
        return issueTokens(user);
    }

    @Transactional(readOnly = true)
    public TokenResponse refresh(String refreshToken) {
        Claims claims = parseSafely(refreshToken);
        if (!JwtTokenProvider.TYPE_REFRESH.equals(claims.get(JwtTokenProvider.CLAIM_TYPE, String.class))) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
        if (tokenBlacklistService.isRevoked(claims.getId())) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }

        User user = userRepository.findByUsername(claims.getSubject())
                .orElseThrow(() -> new BusinessException(ErrorCode.TOKEN_INVALID));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }

        // 刷新即轮换：旧 refresh token 立即失效
        tokenBlacklistService.revoke(claims.getId(), claims.getExpiration().toInstant());
        return issueTokens(user);
    }

    public void logout(String accessToken, String refreshToken) {
        revokeQuietly(accessToken);
        revokeQuietly(refreshToken);
    }

    @Transactional(readOnly = true)
    public UserVO currentUser(UserPrincipal principal) {
        User user = userRepository.findById(principal.getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        return UserVO.from(user);
    }

    public TokenResponse issueTokens(User user) {
        UserPrincipal principal = UserPrincipal.from(user);
        String accessToken = jwtTokenProvider.createAccessToken(principal);
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getUsername());
        return new TokenResponse(
                accessToken,
                refreshToken,
                "Bearer",
                jwtTokenProvider.accessTokenTtl().toSeconds(),
                UserVO.from(user)
        );
    }

    private Claims parseSafely(String token) {
        try {
            return jwtTokenProvider.parse(token);
        } catch (ExpiredJwtException e) {
            throw new BusinessException(ErrorCode.TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.TOKEN_INVALID);
        }
    }

    private void revokeQuietly(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            Claims claims = jwtTokenProvider.parse(token);
            tokenBlacklistService.revoke(claims.getId(), claims.getExpiration().toInstant());
        } catch (JwtException | IllegalArgumentException ignored) {
            // 已过期或非法的 Token 无需吊销
        }
    }
}
