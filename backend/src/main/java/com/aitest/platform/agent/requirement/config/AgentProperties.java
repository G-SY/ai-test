package com.aitest.platform.agent.requirement.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 评测 Agent 的可调参数，对应 application.yml 中的 app.agent.*
 */
@Data
@Component
@ConfigurationProperties(prefix = "app.agent")
public class AgentProperties {

    private Retry rubricAuthor = new Retry();
    private Retry rubricJudge = new Retry();
    /** 测试用例生成（需求点清单 + 按模块并行铺用例） */
    private Retry testCase = new Retry();
    /** 变更验收用例（验收点清单 + 按模块并行铺验收用例） */
    private Retry acceptanceCase = new Retry();
    /** 用例执行（浏览器逐条执行 + 模型判定通过/失败/阻塞） */
    private Retry testRun = new Retry();

    @Data
    public static class Retry {
        /** 契约校验失败后的回灌重试次数 */
        private int maxRetries = 2;
        /** 领域并行度 */
        private int concurrency = 4;
        /** 单次调用最多包含多少条检查点，超过则按需求组分片 */
        private int maxCheckpointsPerCall = 60;
        /** 单条用例最多执行多少步浏览器动作（含判定调用） */
        private int maxSteps = 8;
        /** 需求 / 变更说明超过多少字符时启用分段拆分（<= 0 表示不拆分） */
        private int chunkThreshold = 8000;
        /** 分段拆分时每段最多字符数（超长需求按章节切成多段，分别让模型拆需求点再合并） */
        private int chunkMaxChars = 6000;
        /** 生成用例时单次模型调用最多放多少个需求点，超过则按批拆分（避免输出 JSON 被截断、标题雷同） */
        private int caseBatchPoints = 12;
    }
}
