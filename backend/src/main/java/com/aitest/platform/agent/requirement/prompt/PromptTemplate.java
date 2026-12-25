package com.aitest.platform.agent.requirement.prompt;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Prompt 模板加载与渲染。
 * 刻意不做模板引擎：评测 prompt 里本身有大量花括号，Thymeleaf/FreeMarker 会误解析。
 * 用 {{var}} 占位，单遍替换即可。
 * <p>
 * 模板按功能分目录放在 resources/prompts/<root>/ 下，默认 root 是 requirement-rubric（兼容旧调用）。
 */
@Component
public class PromptTemplate {

    public static final String REQUIREMENT_RUBRIC = "requirement-rubric";
    public static final String TEST_CASE = "test-case";
    public static final String ACCEPTANCE_CASE = "acceptance-case";
    public static final String TEST_CASE_RUNNER = "test-case-runner";

    public String load(String name) {
        return load(REQUIREMENT_RUBRIC, name);
    }

    public String load(String root, String name) {
        String path = "prompts/" + root + "/" + name + ".md";
        ClassPathResource resource = new ClassPathResource(path);
        try (var in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Prompt 模板缺失：" + path, e);
        }
    }

    public String render(String name, Map<String, String> variables) {
        return render(REQUIREMENT_RUBRIC, name, variables);
    }

    public String render(String root, String name, Map<String, String> variables) {
        return renderText(load(root, name), variables);
    }

    public String renderText(String template, Map<String, String> variables) {
        String out = template;
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            out = out.replace("{{" + entry.getKey() + "}}", entry.getValue() == null ? "" : entry.getValue());
        }
        return out;
    }
}
