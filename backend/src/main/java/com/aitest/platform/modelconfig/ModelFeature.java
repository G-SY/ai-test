package com.aitest.platform.modelconfig;

import java.util.Arrays;
import java.util.Optional;

/**
 * 平台上「按功能分别配置模型」的功能清单。
 * <p>
 * 每新增一个会调用模型的功能（如用例生成、UI 对比），在这里加一个枚举项，
 * 模型配置页会自动多出一张卡片，无需改页面代码。
 */
public enum ModelFeature {

    REQUIREMENT_RUBRIC(
            "requirement-rubric",
            "规范需求评测",
            "评测要点生成 / 候选需求校验 / 标准自审（Agent A + Agent B）",
            "https://api.deepseek.com",
            "deepseek-flash"),

    TEST_CASE_WRITER(
            "test-case-writer",
            "测试用例生成",
            "需求文档拆需求点清单 + 生成中文测试用例（正常 / 边界 / 异常 / 权限）",
            "https://api.deepseek.com",
            "deepseek-flash"),

    ACCEPTANCE_CASE_WRITER(
            "acceptance-case-writer",
            "变更验收用例",
            "变更说明 / Spec 拆验收点清单 + 生成验收用例（正常路径 + 边界 + 异常）",
            "https://api.deepseek.com",
            "deepseek-flash"),

    TEST_CASE_RUNNER(
            "test-case-runner",
            "用例执行",
            "用浏览器逐条执行 cases.md，对照期望判定通过 / 失败 / 阻塞并出执行报告",
            "https://api.deepseek.com",
            "deepseek-flash");

    private final String code;
    private final String title;
    private final String description;
    private final String defaultBaseUrl;
    private final String defaultModel;

    ModelFeature(String code, String title, String description, String defaultBaseUrl, String defaultModel) {
        this.code = code;
        this.title = title;
        this.description = description;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModel = defaultModel;
    }

    public String getCode() {
        return code;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getDefaultBaseUrl() {
        return defaultBaseUrl;
    }

    public String getDefaultModel() {
        return defaultModel;
    }

    public static Optional<ModelFeature> fromCode(String code) {
        if (code == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(f -> f.code.equalsIgnoreCase(code.trim()))
                .findFirst();
    }
}
