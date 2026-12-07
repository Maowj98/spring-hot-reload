package com.github.springhotreload.core;

import com.intellij.debugger.DebuggerManagerEx;
import com.intellij.debugger.impl.DebuggerSession;
import com.intellij.debugger.jdi.VirtualMachineProxyImpl;
import com.intellij.openapi.project.Project;
import com.sun.jdi.VirtualMachine;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * 定位当前项目中处于 Debug 状态的目标 JVM。
 * 支持本地 Debug 启动与 Remote JVM Debug（attach 到远端 Spring Boot 进程）。
 */
public final class DebugVmLocator {

    public static final class Target {
        public final DebuggerSession debuggerSession;
        public final VirtualMachineProxyImpl vmProxy;
        public final VirtualMachine virtualMachine;

        Target(DebuggerSession debuggerSession, VirtualMachineProxyImpl vmProxy, VirtualMachine virtualMachine) {
            this.debuggerSession = debuggerSession;
            this.vmProxy = vmProxy;
            this.virtualMachine = virtualMachine;
        }

        public String displayName() {
            return debuggerSession.getSessionName();
        }
    }

    private DebugVmLocator() {
    }

    /** 列出所有已 attach 且支持 HotSwap 的调试会话 */
    @NotNull
    public static List<Target> findTargets(@NotNull Project project) {
        List<Target> targets = new ArrayList<>();
        for (DebuggerSession session : DebuggerManagerEx.getInstanceEx(project).getSessions()) {
            if (!session.isAttached()) {
                continue;
            }
            VirtualMachineProxyImpl proxy = session.getProcess().getVirtualMachineProxy();
            if (proxy == null || !proxy.canRedefineClasses()) {
                continue;
            }
            targets.add(new Target(session, proxy, proxy.getVirtualMachine()));
        }
        return targets;
    }
}