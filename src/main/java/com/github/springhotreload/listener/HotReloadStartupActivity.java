package com.github.springhotreload.listener;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.ProjectActivity;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 项目启动后注册"保存自动热编译"监听器（全局只注册一次）。
 */
public final class HotReloadStartupActivity implements ProjectActivity {

    private static volatile boolean registered = false;

    @Nullable
    @Override
    public Object execute(@NotNull Project project, @NotNull Continuation<? super Unit> continuation) {
        if (!registered) {
            synchronized (HotReloadStartupActivity.class) {
                if (!registered) {
                    AutoHotReloadListener.register();
                    registered = true;
                }
            }
        }
        return Unit.INSTANCE;
    }
}