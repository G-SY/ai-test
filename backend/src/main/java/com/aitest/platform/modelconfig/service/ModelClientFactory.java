package com.aitest.platform.modelconfig.service;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按运行时配置（存库的接口地址 / 模型 / API Key）构建 ChatClient。
 * <p>
 * 不使用 Spring AI 的自动配置，因为模型连接信息是管理员在页面上维护的、可在运行时切换的；
 * 相同配置复用同一个客户端，配置一改指纹就变，自然拿到新客户端。
 */
@Component
public class ModelClientFactory {

    /** 评测类调用单次请求最长等待时间（长 rubric 生成 + 思考模式可能跑几分钟） */
    public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofMinutes(5);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_CACHED = 32;

    private final Map<String, ChatClient> cache = new ConcurrentHashMap<>();

    public ChatClient clientFor(ModelSettings settings) {
        return clientFor(settings, DEFAULT_READ_TIMEOUT);
    }

    public ChatClient clientFor(ModelSettings settings, Duration readTimeout) {
        String key = fingerprint(settings, readTimeout);
        if (cache.size() > MAX_CACHED) {
            cache.clear();
        }
        return cache.computeIfAbsent(key, k -> build(settings, readTimeout));
    }

    private ChatClient build(ModelSettings settings, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);

        OpenAiApi api = OpenAiApi.builder()
                .baseUrl(normalizeBaseUrl(settings.baseUrl()))
                .apiKey(settings.apiKey())
                .restClientBuilder(RestClient.builder().requestFactory(requestFactory))
                .build();
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(settings.modelName())
                .temperature(settings.temperature())
                .build();
        if (!settings.thinkingEnabled()) {
            // DeepSeek V4.x 默认开启深度思考（effort=high），一次请求要多等几十秒到几分钟；
            // 显式 disabled 后直接出结果，评测这类结构化任务提速明显
            options.setExtraBody(Map.of("thinking", Map.of("type", "disabled")));
        }
        OpenAiChatModel model = OpenAiChatModel.builder()
                .openAiApi(api)
                .defaultOptions(options)
                .build();
        return ChatClient.builder(model).build();
    }

    /** 去掉末尾斜杠，避免拼出 https://host//v1/chat/completions */
    static String normalizeBaseUrl(String baseUrl) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private String fingerprint(ModelSettings settings, Duration timeout) {
        return normalizeBaseUrl(settings.baseUrl()) + "|" + settings.modelName() + "|"
                + settings.temperature() + "|" + settings.thinkingEnabled() + "|"
                + timeout.toMillis() + "|" + hashCode(settings.apiKey());
    }

    private int hashCode(String value) {
        return value == null ? 0 : value.hashCode();
    }
}
