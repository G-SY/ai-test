package com.aitest.platform.security;

import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.entity.UserStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 登录态主体，携带业务用户 id、角色编码与权限码。
 */
public class UserPrincipal implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final String nickname;
    private final Set<String> roles;
    private final Set<String> permissions;
    private final boolean enabled;

    private UserPrincipal(Long id, String username, String password, String nickname,
                          Set<String> roles, Set<String> permissions, boolean enabled) {
        this.id = id;
        this.username = username;
        this.password = password;
        this.nickname = nickname;
        this.roles = roles;
        this.permissions = permissions;
        this.enabled = enabled;
    }

    public static UserPrincipal from(User user) {
        Set<String> roles = user.getRoles() == null
                ? Set.of()
                : user.getRoles().stream().map(Role::getCode).collect(Collectors.toUnmodifiableSet());
        Set<String> permissions = user.getRoles() == null
                ? Set.of()
                : user.getRoles().stream()
                        .flatMap(role -> role.getPermissions() == null ? Set.<Permission>of().stream() : role.getPermissions().stream())
                        .map(Permission::getCode)
                        .collect(Collectors.toUnmodifiableSet());
        return new UserPrincipal(
                user.getId(),
                user.getUsername(),
                user.getPassword(),
                user.getNickname(),
                roles,
                permissions,
                user.getStatus() == UserStatus.ACTIVE
        );
    }

    public Long getId() {
        return id;
    }

    public String getNickname() {
        return nickname;
    }

    public Set<String> getRoles() {
        return roles;
    }

    public Set<String> getPermissions() {
        return permissions;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        Collection<GrantedAuthority> authorities = new ArrayList<>();
        roles.forEach(role -> authorities.add(new SimpleGrantedAuthority("ROLE_" + role)));
        new LinkedHashSet<>(permissions).forEach(code -> authorities.add(new SimpleGrantedAuthority(code)));
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
