package com.aitest.platform.security.oauth2;

import com.aitest.platform.auth.dto.TokenResponse;
import com.aitest.platform.auth.service.AuthService;
import com.aitest.platform.config.FrontendProperties;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.io.IOException;
import java.util.Map;

/**
 * SSO 登录成功后：同步本地用户 -> 签发平台自有 JWT -> 重定向回前端回调页。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuth2LoginSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final UserService userService;
    private final AuthService authService;
    private final FrontendProperties frontendProperties;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        OAuth2AuthenticationToken authenticationToken = (OAuth2AuthenticationToken) authentication;
        String registrationId = authenticationToken.getAuthorizedClientRegistrationId();
        Map<String, Object> attributes = authenticationToken.getPrincipal().getAttributes();

        String subject = firstNonBlank(asText(attributes.get("sub")), authenticationToken.getPrincipal().getName());
        String email = asText(attributes.get("email"));
        String preferredUsername = firstNonBlank(asText(attributes.get("preferred_username")), email, subject);
        String nickname = firstNonBlank(asText(attributes.get("name")), preferredUsername);
        String avatar = firstNonBlank(asText(attributes.get("picture")), asText(attributes.get("avatar_url")));

        String providerId = registrationId + ":" + subject;
        User user = userService.findOrCreateOauthUser(providerId, preferredUsername, email, nickname, avatar);
        TokenResponse tokens = authService.issueTokens(user);
        log.info("SSO 登录成功: registration={}, username={}", registrationId, user.getUsername());

        String redirectUrl = UriComponentsBuilder.fromUriString(frontendProperties.baseUrl())
                .path(frontendProperties.oauth2CallbackPath())
                .queryParam("accessToken", tokens.accessToken())
                .queryParam("refreshToken", tokens.refreshToken())
                .build()
                .encode()
                .toUriString();
        getRedirectStrategy().sendRedirect(request, response, redirectUrl);
    }

    private static String asText(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }
}
