package com.github.springhotreload.spring;

import com.github.springhotreload.core.ChangedClass;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 分析改动类中的 Spring 组件，给出热替换后的语义提示：
 * - 普通 @Component/@Service/@Repository/@Controller：方法体热替换后，
 *   已注入的单例 Bean 引用不变，下一次调用即走新逻辑（无需重启）；
 * - @Configuration / @Bean 方法改动：Bean 定义在启动期已固化，HotSwap 不会重新执行 @Bean 方法，
 *   新逻辑只对"方法体内部行为"生效，Bean 结构变化需要重启；
 * - 新增类（VM 未加载）：Spring 容器不会自动扫描注册新 Bean，需要重启或 devtools。
 */
public final class SpringClassAnalyzer {

    private static final Set<String> COMPONENT_ANNOTATIONS = Set.of(
            "org.springframework.stereotype.Component",
            "org.springframework.stereotype.Service",
            "org.springframework.stereotype.Repository",
            "org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController",
            "org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.SpringBootApplication",
            "org.springframework.boot.context.properties.ConfigurationProperties"
    );

    private static final Set<String> CONFIG_ANNOTATIONS = Set.of(
            "org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.SpringBootApplication"
    );

    public static final class Analysis {
        /** 类名 -> Spring 注解简名列表 */
        public final Map<String, List<String>> springBeans = new LinkedHashMap<>();
        public final List<String> configurationClasses = new ArrayList<>();

        public boolean hasSpringBeans() {
            return !springBeans.isEmpty();
        }

        public String toHint() {
            StringBuilder sb = new StringBuilder();
            if (!springBeans.isEmpty()) {
                sb.append("Spring 组件: ").append(springBeans.size()).append(" 个");
            }
            if (!configurationClasses.isEmpty()) {
                sb.append(sb.length() > 0 ? "；" : "")
                        .append("含 @Configuration 类（@Bean 结构变化需重启）: ")
                        .append(String.join(", ", configurationClasses));
            }
            return sb.toString();
        }
    }

    private SpringClassAnalyzer() {
    }

    @NotNull
    public static Analysis analyze(@NotNull Project project, @NotNull List<ChangedClass> classes) {
        return ReadAction.compute(() -> {
            Analysis analysis = new Analysis();
            JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
            GlobalSearchScope scope = GlobalSearchScope.allScope(project);
            for (ChangedClass changed : classes) {
                if (changed.isInnerClass()) {
                    continue; // 内部类跟随顶层类的分析
                }
                PsiClass psiClass = facade.findClass(changed.getQualifiedName(), scope);
                if (psiClass == null) {
                    continue;
                }
                PsiModifierList modifiers = psiClass.getModifierList();
                if (modifiers == null) {
                    continue;
                }
                List<String> found = new ArrayList<>();
                boolean isConfig = false;
                for (PsiAnnotation annotation : modifiers.getAnnotations()) {
                    String qName = annotation.getQualifiedName();
                    if (qName == null) {
                        continue;
                    }
                    if (COMPONENT_ANNOTATIONS.contains(qName)) {
                        found.add(qName.substring(qName.lastIndexOf('.') + 1));
                    }
                    if (CONFIG_ANNOTATIONS.contains(qName)) {
                        isConfig = true;
                    }
                }
                if (!found.isEmpty()) {
                    analysis.springBeans.put(changed.getQualifiedName(), found);
                }
                if (isConfig) {
                    analysis.configurationClasses.add(psiClass.getName());
                }
            }
            return analysis;
        });
    }
}