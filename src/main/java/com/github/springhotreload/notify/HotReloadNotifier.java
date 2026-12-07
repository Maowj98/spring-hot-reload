package com.github.springhotreload.notify;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.project.Project;

/**
 * 统一的气泡通知出口。
 */
public final class HotReloadNotifier {

    private static final String GROUP_ID = "Spring Hot Reload";

    private HotReloadNotifier() {
    }

    public static void info(Project project, String title, String content) {
        notify(project, title, content, NotificationType.INFORMATION);
    }

    public static void warn(Project project, String title, String content) {
        notify(project, title, content, NotificationType.WARNING);
    }

    public static void error(Project project, String title, String content) {
        notify(project, title, content, NotificationType.ERROR);
    }

    private static void notify(Project project, String title, String content, NotificationType type) {
        NotificationGroupManager.getInstance()
                .getNotificationGroup(GROUP_ID)
                .createNotification(title, content, type)
                .notify(project);
    }
}