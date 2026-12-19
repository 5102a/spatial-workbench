# Agent 工作台（PICO Spatial SDK 原生应用）

[English](README.md) · 简体中文

面向 Pico Space Pro（PICO OS 6）的原生 AI Agent 工作台应用，基于 PICO Spatial SDK（Kotlin + Jetpack Compose）。

## 架构与扩展设计

首版默认以 **Shared Space 的 `Planar`（平面空间窗口）** 起步，便于与其他系统窗口并排协作并保证文字、日志与审批信息清晰可读。

- **一站式空间工作与娱乐多容器混排与 125° 凹面驾驶舱（P1–P4）**：[Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) 注册多类可同屏共存的空间容器——16:9 AI Agent 与串流主控台（[HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt)）、可独立关闭或拆为浮动窗的左右内弯侧翼（[CockpitWingPanels.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt)）、多实例可自由缩放串流窗（[StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)）、支持影院调光与 AI 提示音避让的观影厅（[CinemaPlayerWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CinemaPlayerWindow.kt)）、多实例可视化应用面板与空间 WebView（[VisualDashboardWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/VisualDashboardWindow.kt)）、内置底层空间调试台与 MR 锚点注册表（[DevToolsWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt)）、3D 体积窗（[AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt)）与 VR/MR 独立舞台（[AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt)）。宁静空间界面设计规范见 [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md)。
- **共享核心库、星澜（Nova）内置 Pi-Core 语音伙伴、ACP 控制面与 AetherDesk A2A Hub**：纯 Kotlin 状态机与双语词表在 [packages/spatial-core](../../packages/spatial-core/README.zh-CN.md)，支持思考强度（`LlmReasoningEffort`）的内置 Pi-Core 极简 LLM 代理循环在 [packages/spatial-agent-core](../../packages/spatial-agent-core/README.zh-CN.md)，31 项自描述应用控制协议（ACP）注册表在 [packages/spatial-acp](../../packages/spatial-acp/README.zh-CN.md)。[SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt)、[SpatialVoiceAssistant.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialVoiceAssistant.kt) 与 [WakeWordMatcher.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WakeWordMatcher.kt) 驱动拟人化助手**星澜 · Nova**，提供免触控口令唤醒待命（「你好星澜」/「Hey Nova」）、高通端侧 STT/TTS（及可选 OpenAI 兼容 Whisper/TTS API）、本地回环 LLM 网关 E2EE QUIC 自动转发，并基于 `com.aetherdesk:aether-client-sdk:0.8.4`（MIT/Apache-2.0）同时支撑 4K HEVC/H.264 桌面串流（[AetherStreamBridge.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherStreamBridge.kt)）与端到端加密 QUIC 双向 AetherDesk A2A Hub（发现/调用远端 Agent 及把头显助手注册进 PC A2A 列表），并保留 [CompanionBridgeClient.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/CompanionBridgeClient.kt) HTTP 回退模式。
- **中英双语（`zh-CN` / `en-US`）与配置持久化**　[共享词表](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) 默认在中文系统下使用简体中文，其他语言下使用英文。窄窗口中可分别横向滚动两排操作按钮。点击第二排的 **中文** 或 **EN**，即可切换已打开容器的界面标签和状态牌，无需重启。[WorkspacePrefsStore.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt) 保存语言、主题、影院设置和 MR 锚点。启动器名称跟随 Android 设置，提示词、终端输出和输入协议事件保持原文。

Android 系统资源(`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) 提供启动器名称。

## AetherDesk SDK 0.8.4 集成

- **依赖与产物**：[libs.versions.toml](gradle/libs.versions.toml) 固定 `com.aetherdesk:aether-client-sdk:0.8.4`。AAR 由 `aether-desk` 执行 `./gradlew :aether-client-sdk:publishToMavenLocal` 后从本机 Maven 仓解析；`0.8.4` 产物为 `minSdk 26`、`compileSdk 35`、仅 `arm64-v8a`，且不依赖 `androidx.compose.*`。协议常量与 Agent Hub 接口以 `0.8.4` 源码为准，不再参考旧的 0.5.1 文档。
- **重连与输入清理**：[AetherSpatialVideoSlot.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherSpatialVideoSlot.kt) 保留 PICO `TextureView` 解码定制，并在业务层增加有界退避重连（`1/2/4/8/16s`，最多 5 次；见 [AetherReconnectPolicy.kt](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/streaming/AetherReconnectPolicy.kt)）。重连调度使用稳定的连接代数（仅在显式 `connect`/`disconnect`/`release` 时递增），因此在退避或握手期间修改显示、画质、只读或防窥设置不会静默取消重试，也不会被旧目标快照覆盖。手动断开/释放会取消重试，连接成功会清零计数；断线、切屏、只读、窗口/表面失焦（`LocalWindowInfo.isWindowFocused` 与 `.onFocusChanged`）、后台暂停/停止、`PointerEventType.Exit`、切换模式与窗口销毁时释放按住的远端鼠标按键和键盘按键。右键长按使用成对 down/up 清理，避免在 30ms 点击窗口内取消时遗留右键按下状态。SDK 本身不会自动重连。
- **Surface 路由与解码**：每个窗口保留自己的 PICO WindowContainer/slot ID，通过 `attachSurface`/`detachSurface` 绑定或热切 `TextureView` 的 `Surface`；指针坐标经 `mapViewportPoint` 适配字母框视口。自定义 `MediaCodec` 路径优先真实硬件解码器，并在候选筛选阶段跳过模拟器 `c2.goldfish.*`（若没有非 goldfish 候选，`MediaCodec.createDecoderByType` 回退路径仍可能选中平台默认解码器）。HEVC 初始化或运行失败会写入 `AetherStreamState.lastError`，并在画面上显示可见错误条。0.8.4 SDK viewer 的协商能力固定为 `[H264, HEVC]` 且优先 HEVC，当前没有客户端 codec 选择入口；自动从 HEVC 回退到 H.264 需要上游 SDK 补齐协商能力。
- **槽位 API 与 UI 接线边界**：`clipboardEvents`、`setViewOnly`、`setPrivacyScreen`、`sendSystemShortcut`、`sendPowerAction` 以及独立调用的 `sendClipboardText`（当前仅在 `sendText` 遇到非 ASCII 字符时作为内部回退调用）目前属于 **API 已提供、UI/控制面尚未接线**（`StreamSurfaceWindow` 与 `EmbeddedCockpitDecks` 中暂无对应 collector 或控制按钮）。
- **帧率与 Agent Hub 边界**：SDK 会把 viewer 帧率限制在 `15..60`；仓库现有 `AetherTargetValidator` 兼容契约仍为 `15..120`，两者差异在此说明。[SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt) 已接入 `AetherAgentHubClient` 与 `MobileAgentHostSession`，用于 A2A 发现、远端 RPC 与本机 Agent Host。
- **HITL 安全边界**：`ToolApprovalRequest` 与 `pendingApprovals` 目前仅是前端 TypeScript 合约/统计字段，Rust Gateway 未强制拦截审批，不能视为服务端安全边界；涉及高权限工具时必须在宿主/运行时补齐强制执行。
- **设计基线**：AetherDesk Unified Design System v2.0 / Spatial Bento Glass 采用 Spatial Dark `#0A0E17`、Porcelain Light `#F3F6FB`、远端画布 `#08101E`、Phosphor Icons Regular v2.1.1、4px 间距栅格、150/220ms 动效（支持 reduced-motion），以及始终深色且不可交互的遥测 HUD。本应用现有 PICO Spatial 组件仍是 UI 事实来源。

## 运行与构建环境

- JDK 21（`JAVA_HOME`）
- Android SDK Platform 35 与 Build Tools（`ANDROID_HOME`）
- `pico-cli` 及 PICO Spatial SDK 6.3（`PICO_HOME`）
- 本机 Maven 仓已发布的 `com.aetherdesk:aether-client-sdk:0.8.4`（在 `aether-desk/apps/android` 执行 `./gradlew :aether-client-sdk:publishToMavenLocal`；本地仓路径不同时核对 `~/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4/`）

## 所需权限

申请标准 `android.permission.INTERNET` 权限（用于 AetherDesk 串流、A2A Hub、LLM API 调用与网络视频播放）、按需运行时申请的 `android.permission.RECORD_AUDIO`（空间语音助手），并声明可选 PICO 空间追踪权限 `com.pico.permission.EYE_TRACKING` 与按需申请的 `com.picovr.permission.HAND_TRACKING`（仅在用户主动切换「手势激光」精确模式时请求）。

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

- 宿主机 JVM 单测（`:spatial-core:test`、`:spatial-agent-core:test`、`:spatial-acp:test`、`:app:testDebugUnitTest`）、Python 伴侣服务单测（`tools/companion_host/test_server.py`）与 `assembleDebug` 验证多容器混排、Pi-Core 工具调用与运行中 `steer()`、ACP 指令与撤销栈、观影调光/避让、多端输入桥路由、MR 锚点持久化及中英双语本地化。
- AetherDesk 0.8.4 的编译与宿主机 JVM 单测覆盖有界退避策略（`AetherReconnectPolicy`）、槽位重连代数/退避期间设置变更/重试次数/成功清零/手动断开取消语义（`AetherSpatialVideoSlotReconnectTest`）、长按右键取消成对释放（`LongPressRightClickTest`）与 debug APK 组装；PICO OS 6 多窗口失焦派发、仅 API 暴露控制项的 UI 接线、错误条展示、A2A Hub 发现/RPC、`c2.goldfish.*` 回退边界与真机 HEVC/H.264 硬解仍属于真机/运行态复核项。
- 真机双目显示舒适度、眼手交互体感、虚拟键盘体验、Spatial Mesh 与 MR 透视效果须在 Pico Space Pro 真机上单独复核，模拟器结果单列。
