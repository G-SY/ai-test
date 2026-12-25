package com.aitest.platform.config;

import com.aitest.platform.user.entity.AuthProvider;
import com.aitest.platform.user.entity.Permission;
import com.aitest.platform.user.entity.PermissionType;
import com.aitest.platform.user.entity.Role;
import com.aitest.platform.user.entity.RoleCode;
import com.aitest.platform.user.entity.User;
import com.aitest.platform.user.entity.UserStatus;
import com.aitest.platform.user.repository.PermissionRepository;
import com.aitest.platform.user.repository.RoleRepository;
import com.aitest.platform.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 启动时初始化内置角色、资源/权限树与管理员账号（幂等）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements ApplicationRunner {

    private record Seed(String code, String parent, PermissionType type, String name,
                        String path, String component, String icon, int sortNo) {
    }

    private static final List<Seed> SEEDS = List.of(
            new Seed("dashboard", null, PermissionType.MENU, "概览",
                    "/dashboard", "DashboardView", "Odometer", 1),
            new Seed("system", null, PermissionType.DIR, "系统管理",
                    "/system", null, "Setting", 90),

            new Seed("system:user", "system", PermissionType.MENU, "用户管理",
                    "/system/users", "system/UserView", "UserFilled", 1),
            new Seed("system:user:create", "system:user", PermissionType.BUTTON, "新建用户",
                    null, null, null, 1),
            new Seed("system:user:update", "system:user", PermissionType.BUTTON, "编辑用户",
                    null, null, null, 2),
            new Seed("system:user:reset", "system:user", PermissionType.BUTTON, "重置密码",
                    null, null, null, 3),
            new Seed("system:user:delete", "system:user", PermissionType.BUTTON, "删除用户",
                    null, null, null, 4),

            new Seed("system:role", "system", PermissionType.MENU, "角色管理",
                    "/system/roles", "system/RoleView", "Avatar", 2),
            new Seed("system:role:create", "system:role", PermissionType.BUTTON, "新建角色",
                    null, null, null, 1),
            new Seed("system:role:update", "system:role", PermissionType.BUTTON, "编辑角色",
                    null, null, null, 2),
            new Seed("system:role:delete", "system:role", PermissionType.BUTTON, "删除角色",
                    null, null, null, 3),
            new Seed("system:role:assign", "system:role", PermissionType.BUTTON, "分配权限",
                    null, null, null, 4),

            new Seed("system:permission", "system", PermissionType.MENU, "资源管理",
                    "/system/permissions", "system/PermissionView", "Menu", 3),
            new Seed("system:permission:create", "system:permission", PermissionType.BUTTON, "新建资源",
                    null, null, null, 1),
            new Seed("system:permission:update", "system:permission", PermissionType.BUTTON, "编辑资源",
                    null, null, null, 2),
            new Seed("system:permission:delete", "system:permission", PermissionType.BUTTON, "删除资源",
                    null, null, null, 3),

            new Seed("system:model", "system", PermissionType.MENU, "模型配置",
                    "/system/models", "system/ModelConfigView", "Cpu", 4),
            new Seed("system:model:edit", "system:model", PermissionType.BUTTON, "保存模型配置",
                    null, null, null, 1),

            new Seed("eval", null, PermissionType.DIR, "质量评测", "/eval", null, "DataAnalysis", 80),
            new Seed("eval:requirement", "eval", PermissionType.MENU, "规范需求评测",
                    "/eval/requirement", "eval/RequirementEvalView", "Document", 1),
            new Seed("eval:requirement:create", "eval:requirement", PermissionType.BUTTON, "新建评测任务",
                    null, null, null, 1),
            new Seed("eval:requirement:run", "eval:requirement", PermissionType.BUTTON, "执行评测",
                    null, null, null, 2),
            new Seed("eval:requirement:delete", "eval:requirement", PermissionType.BUTTON, "删除评测任务",
                    null, null, null, 3),
            new Seed("eval:requirement:edit", "eval:requirement", PermissionType.BUTTON, "编辑评测要点",
                    null, null, null, 4),
            new Seed("eval:requirement:review", "eval:requirement", PermissionType.BUTTON, "AI 审计要点",
                    null, null, null, 5),

            new Seed("eval:testcase", "eval", PermissionType.MENU, "测试用例生成",
                    "/eval/testcase", "eval/TestCaseView", "Tickets", 2),
            new Seed("eval:testcase:create", "eval:testcase", PermissionType.BUTTON, "新建用例任务",
                    null, null, null, 1),
            new Seed("eval:testcase:run", "eval:testcase", PermissionType.BUTTON, "拆需求点/生成用例",
                    null, null, null, 2),
            new Seed("eval:testcase:delete", "eval:testcase", PermissionType.BUTTON, "删除用例任务",
                    null, null, null, 3),

            new Seed("eval:acceptance", "eval", PermissionType.MENU, "变更验收用例",
                    "/eval/acceptance", "eval/AcceptanceCaseView", "Finished", 3),
            new Seed("eval:acceptance:create", "eval:acceptance", PermissionType.BUTTON, "新建验收任务",
                    null, null, null, 1),
            new Seed("eval:acceptance:run", "eval:acceptance", PermissionType.BUTTON, "拆验收点/生成验收用例",
                    null, null, null, 2),
            new Seed("eval:acceptance:delete", "eval:acceptance", PermissionType.BUTTON, "删除验收任务",
                    null, null, null, 3),

            new Seed("eval:testrun", "eval", PermissionType.MENU, "用例执行",
                    "/eval/testrun", "eval/TestCaseRunView", "VideoPlay", 4),
            new Seed("eval:testrun:create", "eval:testrun", PermissionType.BUTTON, "新建执行任务",
                    null, null, null, 1),
            new Seed("eval:testrun:run", "eval:testrun", PermissionType.BUTTON, "执行用例",
                    null, null, null, 2),
            new Seed("eval:testrun:delete", "eval:testrun", PermissionType.BUTTON, "删除执行任务",
                    null, null, null, 3)
    );

    private final RoleRepository roleRepository;
    private final PermissionRepository permissionRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SeedProperties seedProperties;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seedRoles();
        Map<String, Permission> permissions = seedPermissions();
        grantPermissions(permissions);
        createAdminIfNeeded();
    }

    private void seedRoles() {
        for (RoleCode roleCode : RoleCode.values()) {
            roleRepository.findByCode(roleCode.name())
                    .orElseGet(() -> roleRepository.save(
                            new Role(roleCode.name(), roleCode.getDisplayName(), roleCode.getDescription())));
        }
    }

    private Map<String, Permission> seedPermissions() {
        Map<String, Permission> byCode = new LinkedHashMap<>();
        for (Seed seed : SEEDS) {
            Permission permission = permissionRepository.findByCode(seed.code()).orElseGet(Permission::new);
            permission.setCode(seed.code());
            permission.setName(seed.name());
            permission.setType(seed.type());
            permission.setPath(seed.path());
            permission.setComponent(seed.component());
            permission.setIcon(seed.icon());
            permission.setSortNo(seed.sortNo());
            permission.setVisible(true);
            if (seed.parent() != null) {
                Permission parent = byCode.get(seed.parent());
                if (parent == null) {
                    throw new IllegalStateException("资源初始化顺序错误，父节点不存在: " + seed.parent());
                }
                permission.setParentId(parent.getId());
            } else {
                permission.setParentId(null);
            }
            byCode.put(seed.code(), permissionRepository.save(permission));
        }
        return byCode;
    }

    private void grantPermissions(Map<String, Permission> byCode) {
        Set<Permission> all = new HashSet<>(permissionRepository.findAll());
        roleRepository.findByCode(RoleCode.ADMIN.name()).ifPresent(role -> {
            role.getPermissions().addAll(all);
            roleRepository.save(role);
        });

        Permission dashboard = byCode.get("dashboard");
        for (String code : List.of(RoleCode.TESTER.name(), RoleCode.VIEWER.name())) {
            roleRepository.findByCode(code).ifPresent(role -> {
                if (dashboard != null) {
                    role.getPermissions().add(dashboard);
                }
                roleRepository.save(role);
            });
        }
    }

    private void createAdminIfNeeded() {
        if (!seedProperties.enabled()) {
            return;
        }
        String username = seedProperties.adminUsername();
        if (username == null || username.isBlank() || userRepository.existsByUsername(username)) {
            return;
        }

        User admin = new User();
        admin.setUsername(username);
        admin.setPassword(passwordEncoder.encode(seedProperties.adminPassword()));
        admin.setNickname(seedProperties.adminNickname());
        admin.setStatus(UserStatus.ACTIVE);
        admin.setProvider(AuthProvider.LOCAL);
        admin.setRoles(new HashSet<>(List.of(
                roleRepository.findByCode(RoleCode.ADMIN.name()).orElseThrow())));
        userRepository.save(admin);
        log.info("已创建内置管理员账号: {} / {} ，请登录后尽快修改密码", username, seedProperties.adminPassword());
    }
}
