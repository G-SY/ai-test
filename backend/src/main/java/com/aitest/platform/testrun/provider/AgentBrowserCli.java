package com.aitest.platform.testrun.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * agent-browser CLI 的薄封装：平台通过它驱动真实浏览器（打开页面 / 快照 / 点击 / 输入 / 截图）。
 * <p>
 * 可执行文件查找顺序：环境变量 {@code AGENT_BROWSER_BIN} → PATH → 常见安装位置
 * （fnm / nvm / homebrew）。找不到时由调用方给出可读提示，不静默降级。
 */
@Component
public class AgentBrowserCli {

    private final ObjectMapper objectMapper;

    public AgentBrowserCli(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record CliResult(int exitCode, String output) {
        public boolean ok() {
            return exitCode == 0;
        }
    }

    public java.util.Optional<Path> binaryPath() {
        String env = System.getenv("AGENT_BROWSER_BIN");
        if (env != null && !env.isBlank()) {
            Path p = Paths.get(env.trim());
            if (Files.isExecutable(p)) {
                return java.util.Optional.of(p);
            }
        }
        List<Path> candidates = new ArrayList<>();
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
                if (!dir.isBlank()) {
                    candidates.add(Paths.get(dir, "agent-browser"));
                }
            }
        }
        candidates.add(Paths.get("/opt/homebrew/bin/agent-browser"));
        candidates.add(Paths.get("/usr/local/bin/agent-browser"));
        candidates.addAll(glob(Paths.get(System.getProperty("user.home"), ".local/state/fnm_multishells")));
        candidates.addAll(glob(Paths.get(System.getProperty("user.home"), ".nvm/versions/node")));
        for (Path c : candidates) {
            if (Files.isExecutable(c)) {
                return java.util.Optional.of(c);
            }
        }
        return java.util.Optional.empty();
    }

    private static List<Path> glob(Path base) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(base)) {
            return out;
        }
        try (Stream<Path> dirs = Files.list(base)) {
            dirs.forEach(dir -> {
                Path candidate = dir.resolve("bin/agent-browser");
                if (Files.isExecutable(candidate)) {
                    out.add(candidate);
                }
                Path candidate2 = dir.resolve("agent-browser");
                if (Files.isExecutable(candidate2)) {
                    out.add(candidate2);
                }
            });
        } catch (IOException ignored) {
            // 尽力而为
        }
        return out;
    }

    /** 执行一条 agent-browser 命令（自动带上 --session），超时后强制结束进程。 */
    public CliResult exec(String session, long timeoutSeconds, String... args) {
        Path bin = binaryPath().orElseThrow(() -> new IllegalStateException(
                "未找到 agent-browser CLI：请执行 npm i -g agent-browser，或用环境变量 AGENT_BROWSER_BIN 指定路径"));
        List<String> cmd = new ArrayList<>();
        cmd.add(bin.toString());
        cmd.add("--session");
        cmd.add(session);
        cmd.addAll(Arrays.asList(args));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        try {
            Process process = pb.start();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (InputStream in = process.getInputStream()) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    }
                } catch (IOException ignored) {
                    // 进程结束时流关闭属正常
                }
            });
            reader.setDaemon(true);
            reader.start();
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                reader.join(2000);
                return new CliResult(124, "命令超时（" + timeoutSeconds + "s）：" + String.join(" ", Arrays.asList(args)) + "\n" + out);
            }
            reader.join(3000);
            return new CliResult(process.exitValue(), out.toString());
        } catch (IOException e) {
            throw new IllegalStateException("执行 agent-browser 失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("执行 agent-browser 被中断", e);
        }
    }

    /** 取当前页面的可访问性快照文本（含 ref，可直接用于 click/fill）。 */
    public String snapshot(String session) {
        CliResult r = exec(session, 60, "snapshot", "--json");
        if (r.ok()) {
            try {
                JsonNode root = objectMapper.readTree(r.output());
                JsonNode snap = root.path("data").path("snapshot");
                if (snap.isTextual() && !snap.asText().isBlank()) {
                    return snap.asText();
                }
            } catch (Exception ignored) {
                // 回退到原始输出
            }
        }
        return r.output();
    }
}
