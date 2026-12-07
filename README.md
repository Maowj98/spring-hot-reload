# Spring Hot Reload

一个面向 Spring 项目的 **IntelliJ IDEA 热编译插件**：改动 Java 代码后，增量编译并把新字节码直接热替换进正在 Debug 运行的 Spring 应用，无需重启服务。

同时它也是一份**可参考的实现样例**——完整演示了如何基于 IntelliJ Platform 的编译器 API、调试器 API 与 JDI（Java Debug Interface）实现 HotSwap，以及 Spring 场景下如何处理 HotSwap 做不到的部分。

---

## 一、为什么做这个

IDEA 自带的 *Reload Changed Classes* 只做类重定义，不关心 Spring 语境：

| 场景 | 插件行为 |
| --- | --- |
| 改了 `@Service` 里的方法体 | 热替换即可生效，已有单例 Bean 引用不变，下次调用走新逻辑 |
| 改了 `@Configuration` 里的 `@Bean` 结构 | 明确提示 Bean 定义在启动期已固化，需要重启 |
| 新增了一个 `@Component` 类 | 目标 VM 里该类未加载，容器也不会重新扫描，自动走重启兜底 |
| 增删方法 / 字段 | JVM HotSwap 硬限制，自动降级为逐类替换并提供 DevTools / Actuator 重启兜底 |

目标：**能热替换的原子化完成，不能热替换的给出明确原因和自动兜底**，而不是静默失败。

---

## 二、功能特性

- ✅ **增量编译**：调用 `CompilerManager.make()`，自动处理模块依赖链，只编译受影响的文件
- ✅ **改动类精确收集**：编译前后对输出目录做 mtime 快照对比，自动带上内部类 / 匿名类 / Lambda 类
- ✅ **JDI HotSwap**：在调试器 Manager 线程上执行 `redefineClasses`，支持多 ClassLoader 同名类（devtools RestartClassLoader）
- ✅ **失败降级**：整批 redefine 失败时按顶层类分组逐组重试，最大化成功数量并精确定位失败类
- ✅ **Spring 感知**：PSI 分析 8 类 Spring 注解，给出 Bean / Configuration 语义提示
- ✅ **重启兜底**：DevTools trigger 文件、`/actuator/restart` 两种可选策略
- ✅ **自动模式**：保存 Java 文件后防抖触发（默认关闭）
- ✅ **多调试会话**：本地 Debug 与 Remote JVM Debug 均支持，逐个目标执行

---

## 三、快速开始

### 1. 安装

```
Settings → Plugins → ⚙️ → Install Plugin from Disk…
```

获取插件包，二选一：

- **直接下载**：[`dist/spring-hot-reload-1.0.0.zip`](dist/spring-hot-reload-1.0.0.zip)（仓库内已附带构建好的安装包）
- **自行构建**：`./gradlew buildPlugin`，产物在 `build/distributions/`（见第九节）

然后重启 IDEA。

> 兼容版本：`sinceBuild = 241`，`untilBuild = 253.*`，即 IDEA 2024.1 ~ 2025.3（Community / Ultimate 均可）。

### 2. 使用

1. **以 Debug 模式启动 Spring 应用**（本地 Debug 或 Remote JVM Debug，这是 JDI HotSwap 的前提）
2. 修改任意 Java 代码
3. 触发热编译，三选一：
   - 快捷键 `Ctrl + Alt + Shift + F9`（macOS 用 `⌃⌥⇧F9`）
   - 菜单 `Run → Spring 热编译 (Hot Reload)`
   - 编辑器右键菜单最后一项
4. 查看右下角气泡通知，会列出 **成功 / 未加载 / 失败** 的类明细

> 在 Java 文件中触发时只编译该文件所在模块；在其它位置（如 Project 视图）触发时编译整个项目。

### 3. 开启自动模式

`Settings → Tools → Spring Hot Reload` → 勾选「保存 Java 文件后自动热编译」。连续保存多个文件会在最后一次保存后延迟触发一次。

---

## 四、配置项

配置持久化在 `springHotReload.xml`，界面位于 `Settings → Tools → Spring Hot Reload`。

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `autoReloadOnSave` | `false` | 保存 Java 文件后自动热编译 |
| `autoReloadDebounceMs` | `1500` | 自动触发防抖间隔，最小 300ms |
| `devtoolsFallbackEnabled` | `true` | HotSwap 失败时写 DevTools trigger 文件 |
| `devtoolsTriggerFile` | `.reloadtrigger` | trigger 文件名（相对模块输出目录） |
| `actuatorRestartEnabled` | `false` | HotSwap 失败时调用 Actuator restart |
| `actuatorRestartUrl` | `http://localhost:8080/actuator/restart` | restart 端点 |
| `springAnalysisEnabled` | `true` | 热替换时分析并提示 Spring 组件 |

**兜底策略的应用侧配置**（按需）：

```yaml
# 方案 A：spring-boot-devtools
spring:
  devtools:
    restart:
      trigger-file: .reloadtrigger
```

```yaml
# 方案 B：需引入 spring-cloud-context
management:
  endpoint:
    restart:
      enabled: true
```

---

## 五、工作原理

```mermaid
flowchart TD
    A[触发: 快捷键 / 菜单 / 保存事件] --> B[保存所有未保存文档]
    B --> C[快照: 各模块输出目录 .class → mtime]
    C --> D[CompilerManager.make 增量编译]
    D --> E{编译有错误?}
    E -->|是| F[通知失败, 中止]
    E -->|否| G[再扫描输出目录, 对比快照]
    G --> H[收集改动类 + 关联内部类]
    H --> I[PSI 分析 Spring 注解]
    I --> J[DebuggerManagerEx 查找已 attach 的会话]
    J --> K{找到目标 VM?}
    K -->|否| L[尝试 DevTools / Actuator 兜底]
    K -->|是| M[DebuggerManagerThread<br/>整批 redefineClasses]
    M --> N{整批成功?}
    N -->|是| O[通知成功 + Spring 提示]
    N -->|否| P[按顶层类分组逐组重试]
    P --> Q{仍有失败 / 未加载?}
    Q -->|是| L
    Q -->|否| O
```

### 关键设计决策（二次开发重点）

1. **为什么用输出目录 mtime 快照，而不是监听编译事件？**
   编译事件无法直接给出「本次真正产出了哪些 .class」。快照法不依赖编译器内部实现，对 javac / Eclipse 编译器、Lombok 注解处理、增量编译都成立，且天然能发现内部类。

2. **为什么必须带上内部类？**
   只替换 `Foo.class` 而不替换 `Foo$1.class` 时，匿名类仍持有旧版本外层类的引用，容易触发 `ClassFormatError` / `NoClassDefFoundError`。收集器会把改动顶层类的全部 `$` 后缀类一并纳入。

3. **为什么要在 DebuggerManagerThread 上重定义？**
   `VirtualMachineProxyImpl.redefineClasses()` 内部有 `DebuggerManagerThreadImpl.assertIsManagerThread()` 断言，直接调用会崩溃。插件通过 `getManagerThread().invoke(DebuggerCommandImpl)` 投递命令，并用 `CompletableFuture` 等待结果（60s 超时）。

4. **为什么要处理多个同名 ReferenceType？**
   `VirtualMachine.classesByName()` 可能返回多个结果（如 devtools 的 RestartClassLoader 与基础 ClassLoader 各加载一份），全部替换才能保证运行中的 Bean 用的是新逻辑。

5. **为什么要整批失败后逐组重试？**
   `redefineClasses(Map)` 中只要有一个类是结构性变更（增删方法/字段），整批就会抛 `UnsupportedOperationException`。按顶层类分组重试可隔离坏类，让其余类正常生效，并精确报告失败原因。

6. **编译回调在 EDT**：`CompileStatusNotification.finished(...)` 在 Swing 事件派发线程触发，插件在此只做分支判断，真正的 HotSwap 放进 `Task.Backgroundable`。

7. **API 位置提醒**：`VirtualMachineProxyImpl` 在 `com.intellij.debugger.jdi` 包（不是 `engine` 包）；`DebuggerManagerEx.getInstanceEx(project).getSessions()` 才是拿到 `DebuggerSession` 的入口。

---

## 六、代码结构

```
src/main/java/com/github/springhotreload/
├── action/
│   └── SpringHotReloadAction.java       # 菜单/快捷键入口，按上下文选择模块范围
├── core/
│   ├── HotReloadService.java            # 主编排：编译 → 收集 → 分析 → 替换 → 兜底
│   ├── ChangedClass.java                # 改动类模型（全限定名 + .class 路径）
│   ├── ChangedClassCollector.java       # 输出目录快照 / diff / 内部类归组
│   ├── DebugVmLocator.java              # 定位已 attach 且支持 HotSwap 的目标 JVM
│   └── HotSwapExecutor.java             # JDI redefine，整批 → 逐组降级
├── spring/
│   ├── SpringClassAnalyzer.java         # PSI 识别 Spring 注解并生成语义提示
│   └── SpringRestartFallback.java       # DevTools trigger / Actuator restart
├── settings/
│   ├── HotReloadSettings.java           # PersistentStateComponent 持久化
│   └── HotReloadConfigurable.java       # Settings 界面
├── listener/
│   ├── AutoHotReloadListener.java       # 文件保存监听 + 防抖
│   └── HotReloadStartupActivity.java    # 项目启动时注册监听器
└── notify/
    └── HotReloadNotifier.java           # 统一气泡通知
```

`src/main/resources/META-INF/plugin.xml` 注册了 service、configurable、notificationGroup、startupActivity 和 action。

---

## 七、能力边界与方案对比

JVM 标准 HotSwap 只允许**修改方法体**，这是 JVM 规范限制，不是插件缺陷。

| 变更类型 | 是否可直接热替换 | 插件行为 |
| --- | --- | --- |
| 方法体逻辑、返回值、异常 | ✅ | 直接 redefine |
| 静态常量内联值、字符串常量 | ✅ | 直接 redefine（注意调用方可能已被 JIT 内联） |
| 新增 / 删除方法、字段 | ❌ | 报告失败 → 重启兜底 |
| 修改方法签名、类继承关系 | ❌ | 报告失败 → 重启兜底 |
| 新增类（VM 未加载） | ❌ | 标记为「未加载」→ 重启兜底 |
| 新增 `@Component` / `@Bean` | ❌ | 容器不重新扫描 → 重启兜底 |
| `@RequestMapping` 映射变更 | ⚠️ | 方法体可换，但 HandlerMapping 注册表不刷新 |

| 方案 | 结构性变更 | 速度 | 成本 |
| --- | --- | --- | --- |
| **本插件** | 靠兜底重启 | 毫秒级（方法体） | 免费 / 开源 |
| IDEA 自带 Reload Changed Classes | 不支持，仅提示 | 毫秒级 | 内置 |
| spring-boot-devtools | 支持（重启上下文） | 秒级 | 内置 |
| JRebel | 支持 | 毫秒级 | 商业授权 |
| DCEVM + HotswapAgent | 支持 | 毫秒级 | 需替换 JDK |

> 若要实现无感知的结构级热替换，可以基于本项目的 `HotSwapExecutor` 扩展 DCEVM/JBR 增强类重定义能力。

---

## 八、常见问题

**Q：提示「没有可用的 Debug 会话」？**
JDI 只能作用于带 JDWP 的进程。请以 Debug 模式启动；远程应用需加 `-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005` 并在 IDEA 里用 Remote JVM Debug 连上。

**Q：提示「编译失败」？**
插件会先执行完整增量编译，编译不过不会替换任何类，避免把不一致的字节码灌进运行中的 JVM。

**Q：代码换了但行为没变？**
常见于常量被 JIT 内联、或改动落在未加载的类上；也可能是 Spring AOP 代理对象缓存了旧方法引用。查看通知中的「未加载」列表确认。

**Q：Gradle / Maven 项目输出目录不在 `out/`？**
收集器通过 `CompilerPaths.getModuleOutputDirectory()` 取输出路径，会跟随 IDE 的模块配置，不需要手写路径。

**Q：多个调试会话会重复替换吗？**
会逐个会话执行并在通知里分别汇总，这是有意为之（多实例调试时保持一致）。

---

## 九、本地构建与二次开发

### 环境

- JDK 17（IDEA 自带 JBR 也可以）
- Gradle Wrapper 已内置（`gradle/wrapper/gradle-wrapper.jar`，8.10.2），无需预装 Gradle

```bash
git clone https://github.com/Maowj98/spring-hot-reload.git
cd spring-hot-reload
./gradlew buildPlugin
```

产物：`build/distributions/spring-hot-reload-1.0.0.zip`

> 首次构建会下载 IntelliJ IDEA Community 发行包（约 700MB），耗时较长，之后增量构建约 1 分钟。

调试插件本身：

```bash
./gradlew runIde
```

会启动一个装好本插件的沙箱 IDEA，可直接断点调试。

### 主要依赖

| 依赖 | 用途 |
| --- | --- |
| `org.jetbrains.intellij.platform` 2.1.0 | 插件构建、平台依赖解析 |
| `com.intellij.java`（bundled plugin） | 编译器 API、调试器 API、PSI |
| `com.sun.jdi`（JDK 自带） | HotSwap / 目标 VM 操作 |

版本参数集中在 `gradle.properties`：`platformVersion`、`pluginSinceBuild`、`pluginUntilBuild`、`javaVersion`。

---

## 十、参与贡献

欢迎提 Issue / PR。比较值得继续做的方向：

- [ ] 接入 DCEVM / JBR 增强类重定义，支持结构性变更
- [ ] Spring 上下文级刷新（`RequestMappingHandlerMapping`、Bean 定义重载）
- [ ] 支持 Gradle/Maven 委托构建下的输出目录发现
- [ ] 工具窗口展示历史热替换记录与类级别 diff
- [ ] 单元测试与 UI 测试覆盖

---

## License

[MIT](LICENSE) © 2026 JasonMao (Maowj98) — 可自由使用、修改、分发，包括商用，只需保留版权声明。
