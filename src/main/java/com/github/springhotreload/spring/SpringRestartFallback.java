package com.github.springhotreload.spring;

import com.github.springhotreload.core.ChangedClass;
import com.github.springhotreload.settings.HotReloadSettings;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * HotSwap 无法处理的变更（新增类 / 增删方法字段 / Bean 结构变化）时的兜底：
 * <p>
 * 方案 A：Spring Boot DevTools —— 编译输出已在 classpath 上，
 * touch 一个 trigger 文件（默认 .reloadtrigger）即可让 RestartClassLoader 重启应用上下文，
 * 新增的 @Component 会被重新扫描注册。
 * 需要在 application 配置：spring.devtools.restart.trigger-file=.reloadtrigger
 * <p>
 * 方案 B：Actuator restart 端点 —— POST /actuator/restart
 * （spring-cloud-context 提供，需 management.endpoint.restart.enabled=true）。
 */
public final class SpringRestartFallback {

    private static final Logger LOG = Logger.getInstance(SpringRestartFallback.class);

    private SpringRestartFallback() {
    }

    /** 返回执行了哪种兜底；都没启用/都失败返回 null */
    public static String tryRestart(@NotNull Project project,
                                    @NotNull Module[] modules,
                                    @NotNull List<ChangedClass> classes) {
        HotReloadSettings.State settings = HotReloadSettings.getInstance().getState();
        if (settings == null) {
            return null;
        }
        if (settings.devtoolsFallbackEnabled && touchDevtoolsTrigger(project, modules, settings.devtoolsTriggerFile)) {
            return "DevTools";
        }
        if (settings.actuatorRestartEnabled && callActuatorRestart(settings.actuatorRestartUrl)) {
            return "Actuator";
        }
        return null;
    }

    /** 在每个模块输出目录写入/更新 trigger 文件，DevTools 监测到变化后重启上下文 */
    private static boolean touchDevtoolsTrigger(Project project, Module[] modules, String triggerFile) {
        if (triggerFile == null || triggerFile.isBlank()) {
            triggerFile = ".reloadtrigger";
        }
        boolean touched = false;
        for (Module module : modules) {
            for (Path root : com.github.springhotreload.core.ChangedClassCollector.outputRoots(project, module)) {
                Path trigger = root.resolve(triggerFile);
                try {
                    Files.createDirectories(trigger.getParent());
                    Files.writeString(trigger, String.valueOf(System.currentTimeMillis()), StandardCharsets.UTF_8);
                    VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(trigger);
                    if (vf != null) {
                        vf.refresh(false, false);
                    }
                    touched = true;
                } catch (Exception e) {
                    LOG.warn("touch devtools trigger failed: " + trigger, e);
                }
            }
        }
        return touched;
    }

    private static boolean callActuatorRestart(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(10000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = conn.getOutputStream()) {
                os.write("{}".getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            return code >= 200 && code < 300;
        } catch (Exception e) {
            LOG.info("actuator restart failed: " + e.getMessage());
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}