package com.github.springhotreload.core;

import com.intellij.openapi.compiler.CompilerPaths;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 收集"本次编译真正更新过"的 .class 文件。
 * <p>
 * 思路：编译前记录各模块输出目录中所有 .class 的 (路径 -> lastModified) 快照，
 * 编译后再扫描一次，新增或 mtime 变化的即为改动类；
 * 同时把与改动顶层类同前缀的内部类（Foo$Bar、Foo$1、Lambda 等）一并带上，
 * 避免 JVM redefine 时因内部类版本不一致抛 ClassFormatError / NoClassDefFoundError。
 */
public final class ChangedClassCollector {

    private ChangedClassCollector() {
    }

    /** 编译前快照：classFile 路径 -> lastModifiedMillis */
    public static Map<Path, Long> snapshot(@NotNull Project project, @NotNull Module[] modules) {
        Map<Path, Long> result = new LinkedHashMap<>();
        for (Module module : modules) {
            for (Path outputRoot : outputRoots(project, module)) {
                scan(outputRoot, result);
            }
        }
        return result;
    }

    /** 编译后对比快照，返回改动的类（含关联内部类） */
    public static List<ChangedClass> collectChanges(@NotNull Project project,
                                                    @NotNull Module[] modules,
                                                    @NotNull Map<Path, Long> before) {
        Map<Path, Long> after = snapshot(project, modules);
        Map<String, ChangedClass> changed = new LinkedHashMap<>();

        // 1. 找出新增 / mtime 变化的 class
        List<String> changedTopLevels = new ArrayList<>();
        for (Map.Entry<Path, Long> entry : after.entrySet()) {
            Long old = before.get(entry.getKey());
            if (old == null || !old.equals(entry.getValue())) {
                String qName = toQualifiedName(project, modules, entry.getKey());
                if (qName == null) {
                    continue;
                }
                changed.put(qName, new ChangedClass(qName, entry.getKey()));
                if (qName.indexOf('$') < 0) {
                    changedTopLevels.add(qName);
                }
            }
        }

        // 2. 把改动顶层类的全部内部类带上（即使字节码没变，保持同批 redefine 更安全）
        for (Map.Entry<Path, Long> entry : after.entrySet()) {
            String qName = toQualifiedName(project, modules, entry.getKey());
            if (qName == null || changed.containsKey(qName)) {
                continue;
            }
            int idx = qName.indexOf('$');
            if (idx > 0 && changedTopLevels.contains(qName.substring(0, idx))) {
                changed.put(qName, new ChangedClass(qName, entry.getKey()));
            }
        }
        return new ArrayList<>(changed.values());
    }

    /** 模块的编译输出目录（production + test） */
    public static List<Path> outputRoots(@NotNull Project project, @NotNull Module module) {
        List<Path> roots = new ArrayList<>();
        VirtualFile out = CompilerPaths.getModuleOutputDirectory(module, false);
        if (out != null) {
            roots.add(Path.of(out.getPath()));
        }
        VirtualFile testOut = CompilerPaths.getModuleOutputDirectory(module, true);
        if (testOut != null) {
            roots.add(Path.of(testOut.getPath()));
        }
        return roots;
    }

    private static void scan(Path root, Map<Path, Long> sink) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                try {
                    sink.put(p, Files.getLastModifiedTime(p).toMillis());
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    /** 由输出目录相对路径推导全限定名：com/foo/Bar$1.class -> com.foo.Bar$1 */
    private static String toQualifiedName(Project project, Module[] modules, Path classFile) {
        for (Module module : modules) {
            for (Path root : outputRoots(project, module)) {
                if (classFile.startsWith(root)) {
                    String rel = root.relativize(classFile).toString();
                    rel = rel.substring(0, rel.length() - ".class".length());
                    return rel.replace('/', '.').replace('\\', '.');
                }
            }
        }
        return null;
    }

    /** 判断模块是否有 Spring 相关依赖（粗判：依赖库名中出现 spring 关键字） */
    public static boolean looksLikeSpringModule(@NotNull Module module) {
        boolean[] found = {false};
        ModuleRootManager.getInstance(module)
                .orderEntries()
                .librariesOnly()
                .forEachLibrary(library -> {
                    String name = library.getName();
                    if (name != null && name.toLowerCase().contains("spring")) {
                        found[0] = true;
                        return false;
                    }
                    return true;
                });
        return found[0];
    }

}