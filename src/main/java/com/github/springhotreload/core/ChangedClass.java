package com.github.springhotreload.core;

import java.nio.file.Path;

/**
 * 一个编译产出的改动类：全限定名 + 最新 .class 字节码路径。
 */
public final class ChangedClass {

    private final String qualifiedName;
    private final Path classFile;

    public ChangedClass(String qualifiedName, Path classFile) {
        this.qualifiedName = qualifiedName;
        this.classFile = classFile;
    }

    public String getQualifiedName() {
        return qualifiedName;
    }

    public Path getClassFile() {
        return classFile;
    }

    /** 顶层类名（去掉内部类后缀），用于按源码文件归组 */
    public String getTopLevelName() {
        int idx = qualifiedName.indexOf('$');
        return idx < 0 ? qualifiedName : qualifiedName.substring(0, idx);
    }

    public boolean isInnerClass() {
        return qualifiedName.indexOf('$') >= 0;
    }

    @Override
    public String toString() {
        return qualifiedName;
    }
}