package com.github.springhotreload.action;

import com.github.springhotreload.core.HotReloadService;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

/**
 * 手动触发热编译：
 * - 编辑器里有 Java 文件时，只编译该文件所在模块；
 * - 否则编译整个项目。
 */
public class SpringHotReloadAction extends AnAction implements DumbAware {

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) {
            return;
        }
        Module[] modules = null;
        VirtualFile file = e.getData(CommonDataKeys.VIRTUAL_FILE);
        if (file != null && "java".equals(file.getExtension())) {
            Module module = ModuleUtilCore.findModuleForFile(file, project);
            if (module != null) {
                modules = new Module[]{module};
            }
        }
        HotReloadService.getInstance(project).hotReload(modules);
    }

    @Override
    public void update(@NotNull AnActionEvent e) {
        Project project = e.getProject();
        e.getPresentation().setEnabledAndVisible(project != null);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }
}