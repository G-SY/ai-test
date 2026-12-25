package com.aitest.platform.user.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.common.PageResult;
import com.aitest.platform.user.dto.CreateUserRequest;
import com.aitest.platform.user.dto.UpdateUserRequest;
import com.aitest.platform.user.dto.UserVO;
import com.aitest.platform.user.entity.AuthProvider;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.RoleCode;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.entity.UserStatus;
import com.aitest.platform.user.repository.RoleRepository;
import com.aitest.platform.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public PageResult<UserVO> page(int page, int size, String keyword) {
        Pageable pageable = PageRequest.of(
                page <= 1 ? 0 : page - 1,
                size <= 0 ? 10 : Math.min(size, 100),
                Sort.by(Sort.Direction.ASC, "id"));
        Page<User> result = (keyword == null || keyword.isBlank())
                ? userRepository.findAll(pageable)
                : userRepository.search(keyword.trim(), pageable);
        return PageResult.of(result.map(UserVO::from));
    }

    @Transactional
    public UserVO create(CreateUserRequest request) {
        if (userRepository.existsByUsername(request.username())) {
            throw new BusinessException(ErrorCode.CONFLICT, "用户名已存在");
        }
        User user = new User();
        user.setUsername(request.username());
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setNickname(defaultIfBlank(request.nickname(), request.username()));
        user.setEmail(request.email());
        user.setStatus(request.status() == null ? UserStatus.ACTIVE : request.status());
        user.setProvider(AuthProvider.LOCAL);
        user.setRoles(resolveRoles(request.roleCodes()));
        return UserVO.from(userRepository.save(user));
    }

    @Transactional
    public UserVO update(Long id, UpdateUserRequest request) {
        User user = get(id);
        if (request.nickname() != null) {
            user.setNickname(request.nickname());
        }
        if (request.email() != null) {
            user.setEmail(request.email());
        }
        if (request.status() != null) {
            user.setStatus(request.status());
        }
        if (request.roleCodes() != null && !request.roleCodes().isEmpty()) {
            user.setRoles(resolveRoles(request.roleCodes()));
        }
        return UserVO.from(user);
    }

    @Transactional
    public void resetPassword(Long id, String rawPassword) {
        get(id).setPassword(passwordEncoder.encode(rawPassword));
    }

    @Transactional
    public void delete(Long id) {
        User user = get(id);
        if ("admin".equalsIgnoreCase(user.getUsername())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "内置管理员不可删除");
        }
        userRepository.delete(user);
    }

    /**
     * SSO 登录时按 providerId 查找或创建本地用户，并同步基础资料。
     */
    @Transactional
    public User findOrCreateOauthUser(String providerId, String preferredUsername, String email,
                                      String nickname, String avatar) {
        User user = userRepository.findByProviderAndProviderId(AuthProvider.OIDC, providerId).orElse(null);
        if (user == null) {
            user = new User();
            user.setUsername(uniqueUsername(preferredUsername, email));
            user.setProvider(AuthProvider.OIDC);
            user.setProviderId(providerId);
            user.setStatus(UserStatus.ACTIVE);
            user.setRoles(new HashSet<>(List.of(requireRole(RoleCode.VIEWER))));
        }
        if (nickname != null && !nickname.isBlank()) {
            user.setNickname(nickname);
        }
        if (email != null && !email.isBlank()) {
            user.setEmail(email);
        }
        if (avatar != null && !avatar.isBlank()) {
            user.setAvatar(avatar);
        }
        user.setLastLoginAt(LocalDateTime.now());
        return userRepository.save(user);
    }

    private User get(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "用户不存在"));
    }

    private Set<Role> resolveRoles(Collection<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            return new HashSet<>(List.of(requireRole(RoleCode.VIEWER)));
        }
        Set<Role> roles = new HashSet<>();
        for (String code : roleCodes) {
            Role role = code == null ? null : roleRepository.findByCode(code).orElse(null);
            if (role == null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "未知角色: " + code);
            }
            roles.add(role);
        }
        return roles;
    }

    private Role requireRole(RoleCode roleCode) {
        return roleRepository.findByCode(roleCode.name())
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR, "角色未初始化: " + roleCode));
    }

    private String uniqueUsername(String preferred, String email) {
        String base = preferred;
        if (base == null || base.isBlank()) {
            base = email != null && email.contains("@") ? email.substring(0, email.indexOf('@')) : null;
        }
        if (base == null || base.isBlank()) {
            base = "sso_user";
        }
        base = base.replaceAll("[^A-Za-z0-9_.-]", "_");
        if (base.length() > 50) {
            base = base.substring(0, 50);
        }
        String candidate = base;
        int suffix = 1;
        while (userRepository.existsByUsername(candidate)) {
            candidate = base + "_" + suffix++;
        }
        return candidate;
    }

    private String defaultIfBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
