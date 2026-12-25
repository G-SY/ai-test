package com.aitest.platform.user.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.user.dto.CreatePermissionRequest;
import com.aitest.platform.user.dto.PermissionVO;
import com.aitest.platform.user.dto.UpdatePermissionRequest;
import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.PermissionType;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.RoleCode;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.repository.PermissionRepository;
import com.aitest.platform.user.repository.RoleRepository;
import com.aitest.platform.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PermissionService {

    private static final Comparator<Permission> SORT = Comparator
            .comparing(Permission::getSortNo, Comparator.nullsLast(Integer::compareTo))
            .thenComparing(Permission::getId);

    private final PermissionRepository permissionRepository;
    private final RoleRepository roleRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public List<PermissionVO> tree() {
        return buildTree(permissionRepository.findAll());
    }

    @Transactional
    public PermissionVO create(CreatePermissionRequest request) {
        if (permissionRepository.existsByCode(request.code())) {
            throw new BusinessException(ErrorCode.CONFLICT, "权限编码已存在");
        }
        resolveParent(request.parentId());
        validateShape(request.type(), request.path(), request.component());

        Permission permission = new Permission();
        permission.setParentId(request.parentId());
        permission.setCode(request.code());
        permission.setName(request.name());
        permission.setType(request.type());
        permission.setPath(request.type() == PermissionType.BUTTON ? null : trimToNull(request.path()));
        permission.setComponent(request.type() == PermissionType.MENU ? trimToNull(request.component()) : null);
        permission.setIcon(trimToNull(request.icon()));
        permission.setSortNo(request.sortNo() == null ? 0 : request.sortNo());
        permission.setVisible(request.visible() == null || request.visible());

        Permission saved = permissionRepository.save(permission);
        grantToAdmin(saved);
        return PermissionVO.from(saved);
    }

    @Transactional
    public PermissionVO update(Long id, UpdatePermissionRequest request) {
        Permission permission = get(id);
        if (id.equals(request.parentId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "父级不能是自身");
        }
        resolveParent(request.parentId());
        ensureNoCycle(id, request.parentId());
        validateShape(permission.getType(), request.path(), request.component());

        permission.setParentId(request.parentId());
        permission.setName(request.name());
        permission.setPath(permission.getType() == PermissionType.BUTTON ? null : trimToNull(request.path()));
        permission.setComponent(permission.getType() == PermissionType.MENU ? trimToNull(request.component()) : null);
        permission.setIcon(trimToNull(request.icon()));
        permission.setSortNo(request.sortNo() == null ? 0 : request.sortNo());
        permission.setVisible(request.visible() == null || request.visible());
        return PermissionVO.from(permission);
    }

    @Transactional
    public void delete(Long id) {
        Permission permission = get(id);
        if (permissionRepository.existsByParentId(id)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请先删除子节点");
        }
        for (Role role : roleRepository.findAll()) {
            if (role.getPermissions().remove(permission)) {
                roleRepository.save(role);
            }
        }
        permissionRepository.delete(permission);
    }

    /**
     * 当前用户可见的菜单树（目录 + 菜单，不含按钮）。
     */
    @Transactional(readOnly = true)
    public List<PermissionVO> menuTreeFor(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));

        Set<Long> granted = user.getRoles().stream()
                .flatMap(role -> role.getPermissions() == null
                        ? Set.<Permission>of().stream()
                        : role.getPermissions().stream())
                .map(Permission::getId)
                .collect(Collectors.toSet());

        List<Permission> all = permissionRepository.findAll();
        Map<Long, Permission> byId = all.stream().collect(Collectors.toMap(Permission::getId, p -> p));

        // 菜单可见即附带其祖先目录，避免父级未授权导致菜单丢失
        Set<Long> included = new HashSet<>();
        for (Permission permission : all) {
            if (permission.getType() == PermissionType.BUTTON || !permission.isVisible()
                    || !granted.contains(permission.getId())) {
                continue;
            }
            included.add(permission.getId());
            Long parentId = permission.getParentId();
            while (parentId != null && byId.containsKey(parentId) && included.add(parentId)) {
                parentId = byId.get(parentId).getParentId();
            }
        }

        List<Permission> nodes = all.stream()
                .filter(permission -> included.contains(permission.getId()))
                .toList();
        return buildTree(nodes);
    }

    private List<PermissionVO> buildTree(List<Permission> permissions) {
        Map<Long, PermissionVO> nodes = new LinkedHashMap<>();
        permissions.stream()
                .sorted(SORT)
                .forEach(permission -> nodes.put(permission.getId(), PermissionVO.from(permission)));

        List<PermissionVO> roots = new ArrayList<>();
        for (PermissionVO node : nodes.values()) {
            PermissionVO parent = node.parentId() == null ? null : nodes.get(node.parentId());
            if (parent == null) {
                roots.add(node);
            } else {
                parent.children().add(node);
            }
        }
        return roots;
    }

    private Permission resolveParent(Long parentId) {
        if (parentId == null) {
            return null;
        }
        Permission parent = permissionRepository.findById(parentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.BAD_REQUEST, "父级节点不存在"));
        if (parent.getType() == PermissionType.BUTTON) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "按钮节点不能作为父级");
        }
        return parent;
    }

    /**
     * 防止把节点挂到自己的子孙下面造成环。
     */
    private void ensureNoCycle(Long id, Long parentId) {
        Long cursor = parentId;
        while (cursor != null) {
            if (cursor.equals(id)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "父级不能是自身或其子节点");
            }
            cursor = permissionRepository.findById(cursor)
                    .map(Permission::getParentId)
                    .orElse(null);
        }
    }

    private void validateShape(PermissionType type, String path, String component) {
        if (type == PermissionType.MENU) {
            if (path == null || path.isBlank()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "菜单必须配置路由地址");
            }
            if (component == null || component.isBlank()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "菜单必须配置前端组件");
            }
        }
    }

    private void grantToAdmin(Permission permission) {
        roleRepository.findByCode(RoleCode.ADMIN.name()).ifPresent(role -> {
            role.getPermissions().add(permission);
            roleRepository.save(role);
        });
    }

    private Permission get(Long id) {
        return permissionRepository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "权限节点不存在"));
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
