package com.aitest.platform.user.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.user.dto.CreateRoleRequest;
import com.aitest.platform.user.dto.RoleVO;
import com.aitest.platform.user.dto.UpdateRoleRequest;
import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.RoleCode;
import com.aitest.platform.user.repository.PermissionRepository;
import com.aitest.platform.user.repository.RoleRepository;
import com.aitest.platform.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class RoleService {

    private final RoleRepository roleRepository;
    private final PermissionRepository permissionRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<RoleVO> list() {
        return roleRepository.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .map(RoleVO::from)
                .toList();
    }

    @Transactional
    public RoleVO create(CreateRoleRequest request) {
        if (roleRepository.findByCode(request.code()).isPresent()) {
            throw new BusinessException(ErrorCode.CONFLICT, "角色编码已存在");
        }
        Role role = new Role(request.code(), request.name(), request.description());
        role.setPermissions(resolvePermissions(request.permissionIds()));
        return RoleVO.from(roleRepository.save(role));
    }

    @Transactional
    public RoleVO update(Long id, UpdateRoleRequest request) {
        Role role = get(id);
        role.setName(request.name());
        role.setDescription(request.description());
        return RoleVO.from(role);
    }

    @Transactional
    public void delete(Long id) {
        Role role = get(id);
        if (isBuiltin(role)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "内置角色不可删除");
        }
        if (userRepository.existsByRoles_Id(id)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该角色下仍有用户，无法删除");
        }
        role.getPermissions().clear();
        roleRepository.save(role);
        roleRepository.delete(role);
    }

    @Transactional
    public RoleVO assignPermissions(Long id, Set<Long> permissionIds) {
        Role role = get(id);
        if (RoleCode.ADMIN.name().equals(role.getCode())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "ADMIN 角色默认拥有全部权限，不可修改");
        }
        role.setPermissions(resolvePermissions(permissionIds));
        return RoleVO.from(role);
    }

    private Set<Permission> resolvePermissions(Set<Long> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return new HashSet<>();
        }
        List<Permission> permissions = permissionRepository.findAllById(permissionIds);
        if (permissions.size() != permissionIds.size()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "部分权限节点不存在");
        }
        return new HashSet<>(permissions);
    }

    private boolean isBuiltin(Role role) {
        return Arrays.stream(RoleCode.values()).anyMatch(code -> code.name().equals(role.getCode()));
    }

    private Role get(Long id) {
        return roleRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "角色不存在"));
    }
}
