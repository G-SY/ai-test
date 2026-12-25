package com.aitest.platform.auth.controller;

import com.aitest.platform.auth.dto.LoginRequest;
import com.aitest.platform.auth.dto.LogoutRequest;
import com.aitest.platform.auth.dto.RefreshTokenRequest;
import com.aitest.platform.auth.dto.SsoProviderVO;
import com.aitest.platform.auth.dto.TokenResponse;
import com.aitest.platform.auth.service.AuthService;
import com.aitest.platform.common.Result;
import com.aitest.platform.security.UserPrincipal;
import com.aitest.platform.user.dto.PermissionVO;
import com.aitest.platform.user.dto.UserVO;
import com.aitest.platform.user.service.PermissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final AuthService authService;
    private final PermissionService permissionService;
    private final ObjectProvider<ClientRegistrationRepository> clientRegistrationRepositoryProvider;

    @PostMapping("/login")
    public Result<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request));
    }

    @PostMapping("/refresh")
    public Result<TokenResponse> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        return Result.ok(authService.refresh(request.refreshToken()));
    }

    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
                               @RequestBody(required = false) LogoutRequest request) {
        String accessToken = resolveBearer(authorization);
        authService.logout(accessToken, request == null ? null : request.refreshToken());
        return Result.ok();
    }

    @GetMapping("/me")
    public Result<UserVO> me(@AuthenticationPrincipal UserPrincipal principal) {
        return Result.ok(authService.currentUser(principal));
    }

    /**
     * 当前用户可见的菜单树，前端据此动态注册路由与侧边栏。
     */
    @GetMapping("/menus")
    public Result<List<PermissionVO>> menus(@AuthenticationPrincipal UserPrincipal principal) {
        return Result.ok(permissionService.menuTreeFor(principal.getUsername()));
    }

    /**
     * 前端据此动态渲染 SSO 登录按钮；未配置 SSO 时返回空列表。
     */
    @GetMapping("/sso/providers")
    public Result<List<SsoProviderVO>> ssoProviders() {
        ClientRegistrationRepository repository = clientRegistrationRepositoryProvider.getIfAvailable();
        List<SsoProviderVO> providers = new ArrayList<>();
        if (repository instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (item instanceof ClientRegistration registration) {
                    String name = registration.getClientName() == null
                            ? registration.getRegistrationId()
                            : registration.getClientName();
                    providers.add(new SsoProviderVO(registration.getRegistrationId(), name));
                }
            }
        }
        return Result.ok(providers);
    }

    private String resolveBearer(String authorization) {
        if (authorization == null || !authorization.startsWith(BEARER_PREFIX)) {
            return null;
        }
        return authorization.substring(BEARER_PREFIX.length()).trim();
    }
}
