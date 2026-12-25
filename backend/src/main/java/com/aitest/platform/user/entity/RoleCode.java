package com.aitest.platform.user.entity;

/**
 * 内置角色编码，权限判断统一使用 ROLE_{code}。
 */
public enum RoleCode {

    ADMIN("管理员", "平台全部权限"),
    TESTER("测试人员", "用例、计划、执行等测试相关权限"),
    VIEWER("只读用户", "仅可查看平台数据");

    private final String displayName;
    private final String description;

    RoleCode(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }
}
