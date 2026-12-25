package com.aitest.platform.testrun;

import com.aitest.platform.common.BusinessException;
import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.service.MarkdownCaseParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarkdownCaseParserTest {

    private final MarkdownCaseParser parser = new MarkdownCaseParser();

    private static final String CASES = """
            # 头像上传 测试用例

            - 生成方式：模型生成（LLM）

            ## 测试用例

            | 编号 | 标题 | 优先级 | 前置 | 步骤 | 期望 |
            |---|---|---|---|---|---|
            | TC-UPLOAD-001 | 上传 500KB png 后头像更新 | P0 | 已登录并进入个人资料页 | 点击「上传头像」按钮 → 在「选择文件」输入框上传 a.png → 点击「保存」按钮 | 页面出现「上传成功」提示，头像图片 src 变为新地址 |
            | 【推断】TC-UPLOAD-002 | 刷新后头像保留 | P1 | 已上传头像 | 刷新页面 | 头像仍显示上次上传的图片 |

            ## 需求点清单

            | 需求点 | 模块 | 说明 | 来源原文 |
            |---|---|---|---|
            | RP-1 | 上传 | 支持 jpg / png | 支持 jpg / png |
            """;

    @Test
    void parsesSixColumnTableAndSplitsSteps() {
        List<RunCase> cases = parser.parse(CASES);
        assertThat(cases).hasSize(2);
        RunCase first = cases.get(0);
        assertThat(first.id()).isEqualTo("TC-UPLOAD-001");
        assertThat(first.title()).isEqualTo("上传 500KB png 后头像更新");
        assertThat(first.priority()).isEqualTo("P0");
        assertThat(first.precondition()).isEqualTo("已登录并进入个人资料页");
        assertThat(first.steps()).containsExactly(
                "点击「上传头像」按钮", "在「选择文件」输入框上传 a.png", "点击「保存」按钮");
        assertThat(first.expected()).contains("上传成功");

        // 【推断】前缀原样保留，报告里也在编号列保留（check_report.py 会归一化比较）
        assertThat(cases.get(1).id()).isEqualTo("【推断】TC-UPLOAD-002");
        assertThat(cases.get(1).steps()).containsExactly("刷新页面");
    }

    @Test
    void ignoresOtherTablesAndRejectsMissingCaseTable() {
        assertThat(parser.parseQuietly("""
                | 需求点 | 模块 | 说明 | 来源原文 |
                |---|---|---|---|
                | RP-1 | 上传 | 支持 jpg / png | 支持 jpg / png |
                """)).isEmpty();

        assertThatThrownBy(() -> parser.parse("# 空文档\n没有表格"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("没解析到用例表");
    }
}
