package com.aitest.platform.modelconfig.service;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.common.ErrorCode;
import com.aitest.platform.modelconfig.ModelFeature;
import com.aitest.platform.modelconfig.dto.ModelConfigVO;
import com.aitest.platform.modelconfig.dto.ModelTestResultVO;
import com.aitest.platform.modelconfig.dto.TestModelRequest;
import com.aitest.platform.modelconfig.dto.UpdateModelConfigRequest;
import com.aitest.platform.modelconfig.entity.AiModelConfig;
import com.aitest.platform.modelconfig.repository.AiModelConfigRepository;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * 按功能维护模型连接信息，并对外提供「已配置好的 ChatClient」。
 * <p>
 * 没配置或没启用时给出可操作的中文报错（指向配置页），绝不静默降级成演示数据。
 */
@Service
public class ModelConfigService {

    private static final double DEFAULT_TEMPERATURE = 0.2;
    private static final Duration TEST_READ_TIMEOUT = Duration.ofSeconds(30);
    /** 测试用例/验收生成单次输出 JSON 较大，正常 10~60s；卡死时 90s 就判超时重试，避免 5 分钟才失败 */
    private static final Duration TEST_CASE_READ_TIMEOUT = Duration.ofSeconds(90);

    private final AiModelConfigRepository repository;
    private final ModelClientFactory clientFactory;

    public ModelConfigService(AiModelConfigRepository repository, ModelClientFactory clientFactory) {
        this.repository = repository;
        this.clientFactory = clientFactory;
    }

    @Transactional(readOnly = true)
    public List<ModelConfigVO> list() {
        return Arrays.stream(ModelFeature.values()).map(this::toVO).toList();
    }

    @Transactional
    public ModelConfigVO update(String featureCode, UpdateModelConfigRequest request, String username) {
        ModelFeature feature = requireFeature(featureCode);
        AiModelConfig config = repository.findByFeatureCode(feature.getCode())
                .orElseGet(() -> newConfig(feature));
        config.setBaseUrl(request.baseUrl().trim());
        config.setModelName(request.modelName().trim());
        // API Key 留空表示沿用已保存的值（页面不回显明文，避免误清空）
        if (hasText(request.apiKey())) {
            config.setApiKey(request.apiKey().trim());
        }
        if (request.temperature() != null) {
            config.setTemperature(request.temperature());
        }
        if (request.thinkingEnabled() != null) {
            config.setThinkingEnabled(request.thinkingEnabled());
        }
        if (request.enabled() != null) {
            config.setEnabled(request.enabled());
        }
        config.setUpdatedBy(username);
        AiModelConfig saved = repository.save(config);
        return toVO(feature, saved);
    }

    /** 是否已启用可用模型（用于决定新建评测任务默认走真实模型还是演示数据）。 */
    @Transactional(readOnly = true)
    public boolean isEnabled(ModelFeature feature) {
        AiModelConfig config = repository.findByFeatureCode(feature.getCode()).orElse(null);
        return config != null && isUsable(config);
    }

    /** 取某功能的连接信息；未配置/未启用直接抛可读业务异常。 */
    @Transactional(readOnly = true)
    public ModelSettings resolve(ModelFeature feature) {
        AiModelConfig config = repository.findByFeatureCode(feature.getCode()).orElse(null);
        if (config == null || !isUsable(config)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "「" + feature.getTitle() + "」未配置可用模型：请到「系统管理 → 模型配置」填写接口地址、模型与 API Key 并打开启用");
        }
        return new ModelSettings(
                config.getBaseUrl().trim(),
                config.getModelName().trim(),
                config.getApiKey().trim(),
                config.getTemperature() == null ? DEFAULT_TEMPERATURE : config.getTemperature(),
                Boolean.TRUE.equals(config.getThinkingEnabled()));
    }

    @Transactional(readOnly = true)
    public ChatClient chatClient(ModelFeature feature) {
        boolean bulkJson = feature == ModelFeature.TEST_CASE_WRITER || feature == ModelFeature.ACCEPTANCE_CASE_WRITER;
        return clientFactory.clientFor(resolve(feature), bulkJson ? TEST_CASE_READ_TIMEOUT : ModelClientFactory.DEFAULT_READ_TIMEOUT);
    }

    /**
     * 测试连通：请求体里填了的值优先，没填的沿用已保存的配置。
     * 失败不抛异常，返回可读原因（页面直接显示）。
     */
    @Transactional(readOnly = true)
    public ModelTestResultVO test(String featureCode, TestModelRequest request) {
        ModelFeature feature = requireFeature(featureCode);
        AiModelConfig stored = repository.findByFeatureCode(feature.getCode()).orElse(null);
        String baseUrl = firstNonBlank(request == null ? null : request.baseUrl(),
                stored == null ? null : stored.getBaseUrl(), feature.getDefaultBaseUrl());
        String modelName = firstNonBlank(request == null ? null : request.modelName(),
                stored == null ? null : stored.getModelName(), feature.getDefaultModel());
        String apiKey = firstNonBlank(request == null ? null : request.apiKey(),
                stored == null ? null : stored.getApiKey(), null);

        if (!hasText(apiKey)) {
            return new ModelTestResultVO(false, "请先填写 API Key", 0L, null);
        }

        long start = System.currentTimeMillis();
        try {
            ChatClient client = clientFactory.clientFor(
                    new ModelSettings(baseUrl, modelName, apiKey, 0.0, false), TEST_READ_TIMEOUT);
            String reply = client.prompt()
                    .user("连通性测试，请只回复：ok")
                    .call()
                    .content();
            long elapsed = System.currentTimeMillis() - start;
            return new ModelTestResultVO(true, "连通成功", elapsed, truncate(reply, 120));
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - start;
            return new ModelTestResultVO(false, readableError(e), elapsed, null);
        }
    }

    private ModelFeature requireFeature(String featureCode) {
        return ModelFeature.fromCode(featureCode)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "未知的模型功能：" + featureCode));
    }

    private AiModelConfig newConfig(ModelFeature feature) {
        AiModelConfig config = new AiModelConfig();
        config.setFeatureCode(feature.getCode());
        config.setBaseUrl(feature.getDefaultBaseUrl());
        config.setModelName(feature.getDefaultModel());
        config.setTemperature(DEFAULT_TEMPERATURE);
        config.setThinkingEnabled(false);
        config.setEnabled(false);
        return config;
    }

    private boolean isUsable(AiModelConfig config) {
        return config.isEnabled() && hasText(config.getBaseUrl()) && hasText(config.getModelName())
                && hasText(config.getApiKey());
    }

    private ModelConfigVO toVO(ModelFeature feature) {
        return toVO(feature, repository.findByFeatureCode(feature.getCode()).orElse(null));
    }

    private ModelConfigVO toVO(ModelFeature feature, AiModelConfig config) {
        if (config == null) {
            return new ModelConfigVO(feature.getCode(), feature.getTitle(), feature.getDescription(),
                    feature.getDefaultBaseUrl(), feature.getDefaultModel(),
                    null, false, false, DEFAULT_TEMPERATURE, false, null, null);
        }
        return new ModelConfigVO(feature.getCode(), feature.getTitle(), feature.getDescription(),
                config.getBaseUrl(), config.getModelName(), mask(config.getApiKey()), hasText(config.getApiKey()),
                config.isEnabled(),
                config.getTemperature() == null ? DEFAULT_TEMPERATURE : config.getTemperature(),
                Boolean.TRUE.equals(config.getThinkingEnabled()),
                config.getUpdatedBy(), config.getUpdatedAt());
    }

    /** sk-abcdef123456 -> sk-••••3456 */
    static String mask(String apiKey) {
        if (!hasText(apiKey)) {
            return null;
        }
        String key = apiKey.trim();
        if (key.length() <= 8) {
            return "••••";
        }
        return key.substring(0, 3) + "••••" + key.substring(key.length() - 4);
    }

    private String readableError(Throwable error) {
        Throwable current = error;
        String message = null;
        while (current != null) {
            if (hasText(current.getMessage())) {
                message = current.getMessage();
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        if (!hasText(message)) {
            return error.getClass().getSimpleName();
        }
        return truncate(message.trim(), 400);
    }

    private static String firstNonBlank(String first, String second, String third) {
        for (String value : new String[]{first, second, third}) {
            if (hasText(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max) + "…";
    }
}
