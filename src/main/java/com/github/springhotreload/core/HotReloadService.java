package com.github.springhotreload.core;

import com.github.springhotreload.notify.HotReloadNotifier;
import com.github.springhotreload.settings.HotReloadSettings;
import com.github.springhotreload.spring.SpringClassAnalyzer;
import com.github.springhotreload.spring.SpringRestartFallback;
import com.intellij.compiler.impl.ModuleCompileScope;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.compiler.CompileScope;
import com.intellij.openapi.compiler.CompilerManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 热编译主编排（项目级服务）：
 * <pre>
 * 1. 快照模块输出目录
 * 2. CompilerManager.make 增量编译（自动处理依赖链）
 * 3. 对比快照收集改动 .class（含内部类）
 * 4. Spring 组件分析（PSI）
 * 5. JDI HotSwap 到 Debug 中的目标 JVM（整批 -> 逐类降级）
 * 6. 失败类走 DevTools / Actuator 重启兜底
 * </pre>
 */
public final class HotReloadService {

    private static final Logger LOG = Logger.getInstance(HotReloadService.class);

    private final Project project;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public HotReloadService(@NotNull Project project) {
        this.project = project;
    }

    public static HotReloadService getInstance(@NotNull Project project) {
        return project.getService(HotReloadService.class);
    }

    /**
     * 入口：异步执行热编译。
     *
     * @param modules 目标模块；null 表示全项目
     */
    public void hotReload(@Nullable Module[] modules) {
        if (project.isDisposed()) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            HotReloadNotifier.info(project, "Spring 热编译", "上一次热编译尚未结束，本次跳过");
            return;
        }
        try {
            Module[] targetModules = modules != null ? modules
                    : com.intellij.openapi.module.ModuleManager.getInstance(project).getModules();
            if (targetModules.length == 0) {
                HotReloadNotifier.warn(project, "Spring 热编译", "项目中没有可编译的模块");
                running.set(false);
                return;
            }

            CompilerManager compilerManager = CompilerManager.getInstance(project);
            if (compilerManager.isCompilationActive()) {
                HotReloadNotifier.info(project, "Spring 热编译", "IDE 正在编译，请稍后重试");
                running.set(false);
                return;
            }

            // 保存所有未保存文档，确保编译的是最新源码
            ApplicationManager.getApplication().invokeAndWait(
                    () -> com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments());

            Map<Path, Long> before = ChangedClassCollector.snapshot(project, targetModules);
            CompileScope scope = new ModuleCompileScope(project, targetModules, true);

            compilerManager.make(scope, (aborted, errors, warnings, compileContext) -> {
                // 回调在 EDT
                try {
                    if (aborted) {
                        HotReloadNotifier.warn(project, "Spring 热编译", "编译被取消");
                        return;
                    }
                    if (errors > 0) {
                        HotReloadNotifier.error(project, "Spring 热编译", "编译失败（" + errors + " 个错误），已中止热替换");
                        return;
                    }
                    List<ChangedClass> changed = ChangedClassCollector.collectChanges(project, targetModules, before);
                    if (changed.isEmpty()) {
                        HotReloadNotifier.info(project, "Spring 热编译", "没有检测到类变更，无需热替换");
                        return;
                    }
                    reloadClasses(targetModules, changed);
                } finally {
                    running.set(false);
                }
            });
        } catch (Throwable t) {
            running.set(false);
            LOG.warn("hot reload failed", t);
            HotReloadNotifier.error(project, "Spring 热编译", "执行失败: " + t.getMessage());
        }
    }

    /** 编译完成后：分析 + HotSwap + 兜底（后台任务） */
    private void reloadClasses(Module[] modules, List<ChangedClass> changed) {
        ProgressManager.getInstance().run(new Task.Backgroundable(project, "Spring 热替换 " + changed.size() + " 个类", false) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setText("分析 Spring 组件...");
                HotReloadSettings.State settings = HotReloadSettings.getInstance().getState();
                SpringClassAnalyzer.Analysis analysis = settings != null && settings.springAnalysisEnabled
                        ? SpringClassAnalyzer.analyze(project, changed)
                        : new SpringClassAnalyzer.Analysis();

                indicator.setText("查找 Debug 中的目标 JVM...");
                // findTargets 内部不强制 EDT，直接在后台线程查询即可
                List<DebugVmLocator.Target> targets = DebugVmLocator.findTargets(project);

                if (targets.isEmpty()) {
                    // 没有 Debug 会话：仍尝试 DevTools（不依赖调试器的重启方式）
                    String fallback = SpringRestartFallback.tryRestart(project, modules, changed);
                    if (fallback != null) {
                        HotReloadNotifier.warn(project, "Spring 热编译",
                                "没有 Debug 会话，无法 HotSwap；已通过 " + fallback + " 触发重启加载新类");
                    } else {
                        HotReloadNotifier.warn(project, "Spring 热编译",
                                "编译完成，但没有可用的 Debug 会话。请以 Debug 模式启动 Spring 应用后重试");
                    }
                    return;
                }

                int okTotal = 0;
                int failTotal = 0;
                int notLoadedTotal = 0;
                StringBuilder detail = new StringBuilder();
                boolean anyFail = false;

                for (DebugVmLocator.Target target : targets) {
                    indicator.setText("HotSwap -> " + target.displayName());
                    HotSwapExecutor.Result result = HotSwapExecutor.execute(target, changed);
                    okTotal += result.redefined.size();
                    failTotal += result.failed.size();
                    notLoadedTotal += result.notLoaded.size();
                    anyFail |= !result.allSucceeded();
                    detail.append(target.displayName()).append(": 成功 ")
                            .append(result.redefined.size())
                            .append(" / 未加载 ").append(result.notLoaded.size())
                            .append(" / 失败 ").append(result.failed.size()).append('\n');
                    if (!result.failed.isEmpty()) {
                        result.failed.forEach((name, reason) ->
                                detail.append("  ✗ ").append(name).append(" — ").append(reason).append('\n'));
                    }
                }

                String springHint = analysis.hasSpringBeans() ? "\n" + analysis.toHint() : "";

                if (!anyFail && notLoadedTotal == 0) {
                    HotReloadNotifier.info(project, "Spring 热编译完成",
                            "已热替换 " + okTotal + " 个类\n" + detail + springHint);
                    return;
                }

                // 有失败或新类未加载 -> 兜底重启
                indicator.setText("尝试 Spring 重启兜底...");
                String fallback = SpringRestartFallback.tryRestart(project, modules, changed);
                String head = "热替换 " + okTotal + " 个类，失败 " + failTotal + " 个，未加载 " + notLoadedTotal + " 个";
                if (fallback != null) {
                    HotReloadNotifier.warn(project, "Spring 热编译（部分成功）",
                            head + "；已通过 " + fallback + " 触发应用上下文重启加载全部新类\n" + detail + springHint);
                } else {
                    HotReloadNotifier.warn(project, "Spring 热编译（部分成功）",
                            head + "\n结构性变更（增删方法/字段）与新增 Bean 无法 HotSwap，" +
                                    "可在设置中启用 DevTools/Actuator 兜底，或手动重启\n" + detail + springHint);
                }
            }
        });
    }
}