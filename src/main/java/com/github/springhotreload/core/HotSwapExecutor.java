package com.github.springhotreload.core;

import com.intellij.debugger.engine.events.DebuggerCommandImpl;
import com.intellij.openapi.diagnostic.Logger;
import com.sun.jdi.ReferenceType;
import com.sun.jdi.VMDisconnectedException;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 在调试器 Manager 线程上执行 JDI redefineClasses。
 * <p>
 * 关键点：
 * 1. JDI 调用必须发生在 DebuggerManagerThread（IDEA 调试器的命令线程），否则代理会断言失败；
 * 2. 只 redefine 目标 VM 中"已加载"的类——未加载的类无需替换（下次加载自然用新字节码，
 *    但注意 Spring Boot fat-jar / devtools RestartClassLoader 场景类加载器隔离问题）；
 * 3. 整批失败（通常是增删方法/字段等结构性变更，JVM HotSwap 限制）时退化为逐类替换，
 *    最大化成功数量，并把失败类回报给上层走重启兜底。
 */
public final class HotSwapExecutor {

    private static final Logger LOG = Logger.getInstance(HotSwapExecutor.class);
    private static final long TIMEOUT_SECONDS = 60;

    public static final class Result {
        public final List<String> redefined = new ArrayList<>();
        public final List<String> notLoaded = new ArrayList<>();
        public final Map<String, String> failed = new LinkedHashMap<>(); // className -> reason
        public boolean vmDisconnected;

        public boolean allSucceeded() {
            return failed.isEmpty() && !vmDisconnected;
        }
    }

    private HotSwapExecutor() {
    }

    public static Result execute(@NotNull DebugVmLocator.Target target,
                                 @NotNull List<ChangedClass> classes) {
        Result result = new Result();
        CompletableFuture<Void> done = new CompletableFuture<>();

        target.debuggerSession.getProcess().getManagerThread().invoke(new DebuggerCommandImpl() {
            @Override
            protected void action() {
                try {
                    doRedefine(target, classes, result);
                    done.complete(null);
                } catch (VMDisconnectedException e) {
                    result.vmDisconnected = true;
                    done.complete(null);
                } catch (Throwable t) {
                    LOG.warn("HotSwap command failed", t);
                    for (ChangedClass c : classes) {
                        result.failed.putIfAbsent(c.getQualifiedName(), String.valueOf(t.getMessage()));
                    }
                    done.complete(null);
                }
            }

            @Override
            protected void commandCancelled() {
                for (ChangedClass c : classes) {
                    result.failed.putIfAbsent(c.getQualifiedName(), "调试器命令被取消");
                }
                done.complete(null);
            }
        });

        try {
            done.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOG.warn("HotSwap wait failed", e);
            for (ChangedClass c : classes) {
                result.failed.putIfAbsent(c.getQualifiedName(), "等待超时: " + e.getMessage());
            }
        }
        return result;
    }

    /** 该方法运行在 DebuggerManagerThread 上 */
    private static void doRedefine(DebugVmLocator.Target target, List<ChangedClass> classes, Result result) {
        // 1. 过滤出 VM 已加载的类，读取字节码
        Map<ReferenceType, byte[]> batch = new LinkedHashMap<>();
        Map<ReferenceType, String> names = new LinkedHashMap<>();
        for (ChangedClass changed : classes) {
            List<ReferenceType> loaded;
            try {
                loaded = target.virtualMachine.classesByName(changed.getQualifiedName());
            } catch (VMDisconnectedException e) {
                throw e;
            }
            if (loaded == null || loaded.isEmpty()) {
                result.notLoaded.add(changed.getQualifiedName());
                continue;
            }
            byte[] bytes;
            try {
                bytes = Files.readAllBytes(changed.getClassFile());
            } catch (Exception e) {
                result.failed.put(changed.getQualifiedName(), "读取 class 文件失败: " + e.getMessage());
                continue;
            }
            // 同名类可能被多个 ClassLoader 加载（如 devtools RestartClassLoader），全部替换
            for (ReferenceType ref : loaded) {
                batch.put(ref, bytes);
                names.put(ref, changed.getQualifiedName());
            }
        }

        if (batch.isEmpty()) {
            return;
        }

        // 2. 整批 redefine
        try {
            target.vmProxy.redefineClasses(batch);
            result.redefined.addAll(names.values());
            return;
        } catch (VMDisconnectedException e) {
            throw e;
        } catch (Throwable batchError) {
            LOG.info("Batch redefine failed, fallback to per-class: " + batchError.getMessage());
        }

        // 3. 整批失败 -> 按"顶层类+其内部类"分组逐组替换，隔离结构性变更的类
        Map<String, Map<ReferenceType, byte[]>> groups = new LinkedHashMap<>();
        Map<String, String> groupTopLevel = new LinkedHashMap<>();
        for (Map.Entry<ReferenceType, byte[]> e : batch.entrySet()) {
            String name = names.get(e.getKey());
            String top = name.contains("$") ? name.substring(0, name.indexOf('$')) : name;
            groups.computeIfAbsent(top, k -> new LinkedHashMap<>()).put(e.getKey(), e.getValue());
            groupTopLevel.put(top, name);
        }
        for (Map.Entry<String, Map<ReferenceType, byte[]>> group : groups.entrySet()) {
            try {
                target.vmProxy.redefineClasses(group.getValue());
                for (ReferenceType ref : group.getValue().keySet()) {
                    result.redefined.add(names.get(ref));
                }
            } catch (VMDisconnectedException e) {
                throw e;
            } catch (Throwable t) {
                String reason = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                for (ReferenceType ref : group.getValue().keySet()) {
                    result.failed.put(names.get(ref), reason);
                }
            }
        }
    }
}