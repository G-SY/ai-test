package com.aitest.platform.testrun;

import com.aitest.platform.testrun.dto.RunCase;
import com.aitest.platform.testrun.dto.RunResult;
import com.aitest.platform.testrun.entity.TestRunTask;
import com.aitest.platform.testrun.service.RunReportExporter;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RunReportExporterTest {

    private final RunReportExporter exporter = new RunReportExporter();

    private TestRunTask task() {
        TestRunTask task = new TestRunTask();
        task.setTitle("头像上传执行");
        task.setTargetUrl("http://127.0.0.1:8799/");
        task.setCasesFileName("cases.md");
        task.setProvider("LLM");
        task.setUpdatedAt(LocalDateTime.of(2026, 12, 17, 16, 0, 0));
        return task;
    }

    @Test
    void reportMatchesCheckReportContract() {
        List<RunCase> cases = List.of(
                new RunCase("TC-UPLOAD-001", "上传 500KB png", "P0", "已登录", List.of("点击「上传」"), "页面出现「上传成功」提示"),
                new RunCase("TC-UPLOAD-002", "上传超 2MB 拦截", "P1", "已登录", List.of("上传 b.png"), "页面提示「文件不能超过 2MB」"),
                new RunCase("TC-UPLOAD-003", "gif 格式拦截", "P1", "已登录", List.of("上传 c.gif"), "页面提示「仅支持 jpg / png」"),
                new RunCase("TC-UPLOAD-004", "刷新后头像保留", "P1", "已上传头像", List.of("刷新页面"), "头像仍显示上次上传的图片"));
        List<RunResult> results = List.of(
                new RunResult("TC-UPLOAD-001", "上传 500KB png", "P0", "通过", "页面显示与期望一致", "页面文本：上传成功", "/tmp/s/001.png"),
                new RunResult("TC-UPLOAD-002", "上传超 2MB 拦截", "P1", "失败", "期望「文件不能超过 2MB」，实际页面提示「上传成功」", "页面文本：上传成功", "/tmp/s/002.png"),
                new RunResult("TC-UPLOAD-003", "gif 格式拦截", "P1", "阻塞", "卡在步骤「上传 c.gif」：页面找不到对应输入框", "", ""),
                new RunResult("TC-UPLOAD-004", "刷新后头像保留", "P1", "通过", "页面显示头像", "页面文本：头像图片地址 /a.png", "/tmp/s/004.png"));

        String md = exporter.toMarkdown(task(), cases, results);

        assertThat(md).contains("## 汇总");
        assertThat(md).contains("| 总用例数 | 通过 | 失败 | 阻塞 | 通过率 |");
        assertThat(md).contains("| 4 | 2 | 1 | 1 | 50.0% |");
        assertThat(md).contains("| 编号 | 结论 | 实际结果 | 截图路径 |");
        assertThat(md).contains("| TC-UPLOAD-002 | 失败 |");
        assertThat(md).contains("## 失败清单");
        assertThat(md).contains("- TC-UPLOAD-002 上传超 2MB 拦截");
        // 分隔行不带空格，和 check_report.py / check_cases.py 的解析口径一致
        assertThat(md).contains("|---|---|---|---|");
    }

    @Test
    void noFailureSectionWhenAllPassAndSanitizesCells() {
        List<RunCase> cases = List.of(
                new RunCase("TC-A-001", "标题", "P0", "前置", List.of("点击"), "页面显示 A"));
        List<RunResult> results = List.of(
                new RunResult("TC-A-001", "标题", "P0", "通过", "页面显示 A | 换行\n第二行", "证据", ""));
        String md = exporter.toMarkdown(task(), cases, results);
        assertThat(md).doesNotContain("## 失败清单");
        assertThat(md).contains("页面显示 A ｜ 换行 第二行");
        assertThat(md).contains("| 1 | 1 | 0 | 0 | 100.0% |");
        assertThat(RunReportExporter.fileName("头像/上传 执行")).isEqualTo("头像-上传-执行-执行报告.md");
    }
}
