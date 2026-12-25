package com.aitest.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.frontend")
public record FrontendProperties(String baseUrl, String oauth2CallbackPath) {

    public String baseUrl() {
        return baseUrl == null ? "http://localhost:5173" : baseUrl;
    }

    public String oauth2CallbackPath() {
        return oauth2CallbackPath == null ? "/oauth2/callback" : oauth2CallbackPath;
    }
}
