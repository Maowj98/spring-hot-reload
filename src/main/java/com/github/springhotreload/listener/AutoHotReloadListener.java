package com.github.springhotreload.listener;

import com.github.springhotreload.core.HotReloadService;
import com.github.springhotreload.settings.HotReloadSettings;
import com.intellij.AppTopics;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileDocumentManagerListener;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.Alarm;
import org.jetbrains.annotations.NotNull;

/**
 * 保存 Java 文件后自动热编译（可在设置中关闭）。
 * 使用防抖：连续保存多个文件只在最后一次保存后触发一次。
 */
public final class AutoHotReloadListener implements FileDocumentManagerListener {

    private final Alarm alarm = new Alarm(Alarm.ThreadToUse.POOLED_THREAD);

    public static void register() {
        ApplicationManager.getApplication().getMessageBus()
                .connect()
                .subscribe(AppTopics.FILE_DOCUMENT_SYNC, new AutoHotReloadListener());
    }

    @Override
    public void beforeDocumentSaving(@NotNull Document document) {
        HotReloadSettings.State settings = HotReloadSettings.getInstance().getState();
        if (settings == null || !settings.autoReloadOnSave) {
            return;
        }
        VirtualFile file = FileDocumentManager.getInstance().getFile(document);
        if (file == null || !"java".equals(file.getExtension())) {
            return;
        }
        // 找到该文件所属项目与模块
        for (Project project : ProjectManager.getInstance().getOpenProjects()) {
            if (project.isDisposed()) {
                continue;
            }
            Module module = ModuleUtilCore.findModuleForFile(file, project);
            if (module == null) {
                continue;
            }
            alarm.cancelAllRequests();
            alarm.addRequest(() -> ApplicationManager.getApplication().invokeLater(() -> {
                if (!project.isDisposed()) {
                    HotReloadService.getInstance(project).hotReload(new Module[]{module});
                }
            }), settings.autoReloadDebounceMs);
            return;
        }
    }
}