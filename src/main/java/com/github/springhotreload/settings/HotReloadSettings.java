package com.github.springhotreload.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 插件全局设置（持久化到 springHotReload.xml）。
 */
@State(name = "SpringHotReloadSettings", storages = @Storage("springHotReload.xml"))
public final class HotReloadSettings implements PersistentStateComponent<HotReloadSettings.State> {

    public static class State {
        /** 保存 Java 文件后自动触发热编译 */
        public boolean autoReloadOnSave = false;
        /** 自动触发防抖间隔（毫秒） */
        public int autoReloadDebounceMs = 1500;
        /** HotSwap 失败（结构性变更）时，尝试 Spring DevTools 触发文件 */
        public boolean devtoolsFallbackEnabled = true;
        /** DevTools trigger 文件相对路径（相对 classpath 输出目录） */
        public String devtoolsTriggerFile = ".reloadtrigger";
        /** HotSwap 失败时，尝试调用 Actuator /actuator/restart */
        public boolean actuatorRestartEnabled = false;
        /** Actuator restart 端点 */
        public String actuatorRestartUrl = "http://localhost:8080/actuator/restart";
        /** 热替换时是否同时输出 Spring 组件分析 */
        public boolean springAnalysisEnabled = true;
    }

    private State myState = new State();

    public static HotReloadSettings getInstance() {
        return ApplicationManager.getApplication().getService(HotReloadSettings.class);
    }

    @Override
    public @Nullable State getState() {
        return myState;
    }

    @Override
    public void loadState(@NotNull State state) {
        myState = state;
    }
}