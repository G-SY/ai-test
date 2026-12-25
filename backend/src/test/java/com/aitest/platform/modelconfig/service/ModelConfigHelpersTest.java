package com.aitest.platform.modelconfig.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 模型配置的两个纯函数：Key 掩码（页面只回显后四位）与接口地址归一化。
 */
class ModelConfigHelpersTest {

    @Test
    void maskShowsOnlyHeadAndTail() {
        assertEquals("sk-••••cdef", ModelConfigService.mask("sk-test-1234567890abcdef"));
        assertEquals("••••", ModelConfigService.mask("short"));
        assertNull(ModelConfigService.mask("  "));
        assertNull(ModelConfigService.mask(null));
    }

    @Test
    void normalizeBaseUrlStripsTrailingSlashes() {
        assertEquals("https://api.deepseek.com", ModelClientFactory.normalizeBaseUrl("https://api.deepseek.com/"));
        assertEquals("https://api.deepseek.com", ModelClientFactory.normalizeBaseUrl("  https://api.deepseek.com//  "));
        assertEquals("", ModelClientFactory.normalizeBaseUrl(null));
    }
}
