package com.github.springhotreload.settings;

import com.intellij.openapi.options.Configurable;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings -> Tools -> Spring Hot Reload
 */
public final class HotReloadConfigurable implements Configurable {

    private JBCheckBox autoReloadOnSave;
    private JBTextField debounceMs;
    private JBCheckBox devtoolsFallback;
    private JBTextField devtoolsTriggerFile;
    private JBCheckBox actuatorRestart;
    private JBTextField actuatorUrl;
    private JBCheckBox springAnalysis;

    @Override
    public @Nls(capitalization = Nls.Capitalization.Title) String getDisplayName() {
        return "Spring Hot Reload";
    }

    @Override
    public @Nullable JComponent createComponent() {
        autoReloadOnSave = new JBCheckBox("保存 Java 文件后自动热编译");
        debounceMs = new JBTextField();
        devtoolsFallback = new JBCheckBox("HotSwap 失败时写入 DevTools trigger 文件触发重启");
        devtoolsTriggerFile = new JBTextField();
        actuatorRestart = new JBCheckBox("HotSwap 失败时调用 Actuator restart 端点");
        actuatorUrl = new JBTextField();
        springAnalysis = new JBCheckBox("热替换时分析并提示 Spring 组件（@Service/@Configuration 等）");

        JPanel panel = FormBuilder.createFormBuilder()
                .addComponent(autoReloadOnSave)
                .addLabeledComponent(new JBLabel("自动触发防抖间隔 (ms):"), debounceMs)
                .addSeparator()
                .addComponent(devtoolsFallback)
                .addLabeledComponent(new JBLabel("DevTools trigger 文件:"), devtoolsTriggerFile)
                .addTooltip("需配置 spring.devtools.restart.trigger-file 与之相同，且应用带 spring-boot-devtools 依赖")
                .addSeparator()
                .addComponent(actuatorRestart)
                .addLabeledComponent(new JBLabel("Actuator restart URL:"), actuatorUrl)
                .addTooltip("需引入 spring-cloud-context 并开启 management.endpoint.restart.enabled=true")
                .addSeparator()
                .addComponent(springAnalysis)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        HotReloadSettings.State state = HotReloadSettings.getInstance().getState();
        if (state == null) {
            return false;
        }
        return autoReloadOnSave.isSelected() != state.autoReloadOnSave
                || !debounceMs.getText().equals(String.valueOf(state.autoReloadDebounceMs))
                || devtoolsFallback.isSelected() != state.devtoolsFallbackEnabled
                || !devtoolsTriggerFile.getText().equals(state.devtoolsTriggerFile)
                || actuatorRestart.isSelected() != state.actuatorRestartEnabled
                || !actuatorUrl.getText().equals(state.actuatorRestartUrl)
                || springAnalysis.isSelected() != state.springAnalysisEnabled;
    }

    @Override
    public void apply() {
        HotReloadSettings.State state = HotReloadSettings.getInstance().getState();
        if (state == null) {
            return;
        }
        state.autoReloadOnSave = autoReloadOnSave.isSelected();
        try {
            state.autoReloadDebounceMs = Math.max(300, Integer.parseInt(debounceMs.getText().trim()));
        } catch (NumberFormatException ignored) {
            state.autoReloadDebounceMs = 1500;
        }
        state.devtoolsFallbackEnabled = devtoolsFallback.isSelected();
        state.devtoolsTriggerFile = devtoolsTriggerFile.getText().trim();
        state.actuatorRestartEnabled = actuatorRestart.isSelected();
        state.actuatorRestartUrl = actuatorUrl.getText().trim();
        state.springAnalysisEnabled = springAnalysis.isSelected();
    }

    @Override
    public void reset() {
        HotReloadSettings.State state = HotReloadSettings.getInstance().getState();
        if (state == null) {
            state = new HotReloadSettings.State();
        }
        autoReloadOnSave.setSelected(state.autoReloadOnSave);
        debounceMs.setText(String.valueOf(state.autoReloadDebounceMs));
        devtoolsFallback.setSelected(state.devtoolsFallbackEnabled);
        devtoolsTriggerFile.setText(state.devtoolsTriggerFile);
        actuatorRestart.setSelected(state.actuatorRestartEnabled);
        actuatorUrl.setText(state.actuatorRestartUrl);
        springAnalysis.setSelected(state.springAnalysisEnabled);
    }
}