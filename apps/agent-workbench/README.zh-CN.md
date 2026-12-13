# Agent 工作台（PICO Spatial SDK 原生应用）

[English](README.md) · 简体中文

面向 Pico Space Pro（PICO OS 6）的原生 AI Agent 工作台应用，基于 PICO Spatial SDK（Kotlin + Jetpack Compose）。

## 架构与扩展设计

首版默认以 **Shared Space 的 `Planar`（平面空间窗口）** 起步，便于与其他系统窗口并排协作并保证文字、日志与审批信息清晰可读。

- **一站式空间工作与娱乐多容器混排（P1–P4）**：[Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) 同屏注册 7 类空间容器——AI Agent 主控台（[HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt)）、多实例可自由缩放串流窗（[StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)）、支持影院调光与 AI 提示音避让的观影厅（[CinemaPlayerWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CinemaPlayerWindow.kt)）、多实例可视化应用面板与空间 WebView（[VisualDashboardWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/VisualDashboardWindow.kt)）、内置底层空间调试台与 MR 锚点注册表（[DevToolsWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt)）、3D 体积窗（[AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt)）与 5 套主题（`暮光工作室` / `赛博运维` / `暖色工坊` / `影院暗场` / `MR 实景`）有状态 3D 舞台（[AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt)）。
- **共享核心库、AetherDesk SDK 与宿主机伴侣**：纯 Kotlin 状态机、多端输入桥、AetherDesk 目标校验、MR 锚点编解码与双语词表已抽离至 [packages/spatial-core](../../packages/spatial-core/README.zh-CN.md)。[StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt) 通过 [AetherStreamBridge.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherStreamBridge.kt) 与 [AetherSpatialVideoSlot.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherSpatialVideoSlot.kt) 真实集成 `com.aetherdesk:aether-client-sdk:0.5.1`（MIT/Apache-2.0），支持 QUIC 直连 P2P + HEVC/H.264 `MediaCodec -> TextureView` 实时桌面串流与完整键鼠/快捷键转发，同时保留 [CompanionBridgeClient.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/CompanionBridgeClient.kt) HTTP 伴侣回退模式。
- **中英双语（`zh-CN` / `en-US`）与配置持久化**　[共享词表](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) 默认在中文系统下使用简体中文，其他语言下使用英文。窄窗口中可分别横向滚动两排操作按钮。点击第二排的 **中文** 或 **EN**，即可切换已打开容器的界面标签和状态牌，无需重启。[WorkspacePrefsStore.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt) 保存语言、主题、影院设置和 MR 锚点。启动器名称跟随 Android 设置，提示词、终端输出和输入协议事件保持原文。

Android 系统资源(`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) 提供启动器名称。

## 运行与构建环境

- JDK 21（`JAVA_HOME`）
- Android SDK Platform 35 与 Build Tools（`ANDROID_HOME`）
- `pico-cli` 及 PICO Spatial SDK 6.3（`PICO_HOME`）
- 本机 Maven 仓已发布的 `com.aetherdesk:aether-client-sdk:0.5.1`（在 `aether-desk/apps/android` 执行 `./gradlew :aether-client-sdk:publishToMavenLocal`）

## 所需权限

申请标准 `android.permission.INTERNET` 权限，用于局域网 / 模拟器宿主机伴侣串流、实时 Agent 总线、空间 WebView 面板与网络视频播放，不申请任何敏感运行时权限。

## 本地测试与打包

在 `apps/agent-workbench/` 目录运行：

```sh
./gradlew testDebugUnitTest assembleDebug
```

Windows 下使用：

```sh
.\gradlew.bat testDebugUnitTest assembleDebug
```

调试包产物路径：`app/build/outputs/apk/debug/app-debug.apk`。

在已连接的 Pico Space Pro 真机或 PICO 模拟器上安装启动：

```sh
pico-cli device list --format json
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device <DEVICE_ID>
pico-cli app launch com.spatialworkbench.agentworkbench --device <DEVICE_ID>
```

## 验证口径

- 宿主机 JVM 单测（`:spatial-core:test` + `:app:testDebugUnitTest`）、Python 伴侣服务单测（`tools/companion_host/test_server.py`）与 `assembleDebug` 验证多容器混排、场景预设、观影调光/避让、多端输入桥路由、实时 Agent 总线、MR 锚点持久化及中英双语本地化。
- 真机双目显示舒适度、眼手交互体感、虚拟键盘体验、Spatial Mesh 与 MR 透视效果须在 Pico Space Pro 真机上单独复核，模拟器结果单列。
