package com.aitest.platform.oplog;

import com.aitest.platform.oplog.service.ErrorText;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 操作记录里的错误摘要/堆栈整理，以及动作中文标签。 */
class ErrorTextTest {

    @Test
    void headlineAppendsRootCause() {
        RuntimeException error = new RuntimeException("Error while extracting response",
                new IllegalStateException("JSON 被截断"));
        String headline = ErrorText.headline(error);
        assertTrue(headline.contains("Error while extracting response"));
        assertTrue(headline.contains("根因：IllegalStateException: JSON 被截断"));
    }

    @Test
    void headlineFallsBackToClassNameWhenNoMessage() {
        assertEquals("IllegalStateException", ErrorText.headline(new IllegalStateException()));
        assertEquals("执行失败", ErrorText.headline(null));
    }

    @Test
    void detailContainsChainAndStack() {
        RuntimeException error = new RuntimeException("外层失败", new IllegalStateException("内层原因"));
        String detail = ErrorText.detail(error);
        assertTrue(detail.contains("java.lang.RuntimeException: 外层失败"));
        assertTrue(detail.contains("Caused by: java.lang.IllegalStateException: 内层原因"));
        assertTrue(detail.contains("--- 堆栈 ---"));
    }

    @Test
    void actionLabelsFollowTaskType() {
        assertEquals("拆分需求点", OperationActions.label(OperationActions.TASK_TESTCASE, OperationActions.PLAN));
        assertEquals("拆分验收点", OperationActions.label(OperationActions.TASK_ACCEPTANCE, OperationActions.PLAN));
        assertEquals("生成验收用例", OperationActions.label(OperationActions.TASK_ACCEPTANCE, OperationActions.AUTHOR));
        assertEquals("生成测试用例", OperationActions.label(OperationActions.TASK_TESTCASE, OperationActions.AUTHOR));
        assertEquals("执行用例", OperationActions.label(OperationActions.TASK_TESTRUN, OperationActions.RUN));
        assertEquals("历史状态", OperationActions.label(OperationActions.TASK_TESTCASE, OperationActions.LEGACY));
    }
}
