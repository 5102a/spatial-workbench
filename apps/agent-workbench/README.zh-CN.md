# Agent 工作台（PICO Spatial SDK 原生应用）

[English](README.md) · 简体中文

面向 Pico Space Pro（PICO OS 6）的原生 AI Agent 工作台应用，基于 PICO Spatial SDK（Kotlin + Jetpack Compose）。

## 架构与扩展设计

首版默认以 **Shared Space 的 `Planar`（平面空间窗口）** 起步，便于与其他系统窗口并排协作并保证文字、日志与审批信息清晰可读。

- **一站式空间工作与娱乐多容器混排与 125° 凹面驾驶舱（P1–P4）**：[Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) 注册多类可同屏共存的空间容器——16:9 AI Agent 与串流主控台（[HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt)）、可独立关闭或拆为浮动窗的左右内弯侧翼（[CockpitWingPanels.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt)）、多实例可自由缩放串流窗（[StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)）、支持影院调光与 AI 提示音避让的观影厅（[CinemaPlayerWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CinemaPlayerWindow.kt)）、多实例可视化应用面板与空间 WebView（[VisualDashboardWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/VisualDashboardWindow.kt)）、内置底层空间调试台与 MR 锚点注册表（[DevToolsWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt)）、3D 体积窗（[AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt)）与 VR/MR 独立舞台（[AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt)）。宁静空间界面设计规范见 [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md)。
- **共享核心库、星澜（Nova）内置 Pi-Core 语音伙伴、ACP 控制面与 AetherDesk A2A Hub**：纯 Kotlin 状态机与双语词表在 [packages/spatial-core](../../packages/spatial-core/README.zh-CN.md)，支持思考强度（`LlmReasoningEffort`）的内置 Pi-Core 极简 LLM 代理循环在 [packages/spatial-agent-core](../../packages/spatial-agent-core/README.zh-CN.md)，31 项自描述应用控制协议（ACP）注册表在 [packages/spatial-acp](../../packages/spatial-acp/README.zh-CN.md)。[SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt)、[SpatialVoiceAssistant.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialVoiceAssistant.kt) 与 [WakeWordMatcher.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WakeWordMatcher.kt) 驱动拟人化助手**星澜 · Nova**，提供免触控口令唤醒待命（「你好星澜」/「Hey Nova」）、高通端侧 STT/TTS（及可选 OpenAI 兼容 Whisper/TTS API）、本地回环 LLM 网关 E2EE QUIC 自动转发，并基于 `com.aetherdesk:aether-client-sdk:0.8.4`（MIT/Apache-2.0）同时支撑 4K HEVC/H.264 桌面串流（[AetherStreamBridge.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherStreamBridge.kt)）与端到端加密 QUIC 双向 AetherDesk A2A Hub（发现/调用远端 Agent 及把头显助手注册进 PC A2A 列表），并保留 [CompanionBridgeClient.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/CompanionBridgeClient.kt) HTTP 回退模式。
- **中英双语（`zh-CN` / `en-US`）与配置持久化**　[共享词表](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) 默认在中文系统下使用简体中文，其他语言下使用英文。窄窗口中可分别横向滚动两排操作按钮。点击第二排的 **中文** 或 **EN**，即可切换已打开容器的界面标签和状态牌，无需重启。[WorkspacePrefsStore.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt) 保存语言、主题、影院设置和 MR 锚点。启动器名称跟随 Android 设置，提示词、终端输出和输入协议事件保持原文。

Android 系统资源(`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) 提供启动器名称。

## AetherDesk 0.8.4 对齐与运行边界

- **SDK 基线**：Android AAR `com.aetherdesk:aether-client-sdk:0.8.4`（namespace `com.aetherdesk.sdk`，minSdk 26、compileSdk 35、仅 `arm64-v8a`、Java/Kotlin 11、零 `androidx.compose.*` 依赖；JNA 5.17.0@aar、Coroutines 1.9.0、Annotation 1.8.2）；Mobile FFI `aether-mobile-ffi` 0.8.4（UniFFI 0.33，Kotlin 包 `com.aetherdesk.ffi`，cdylib `aether_mobile_ffi`）；参考 JS Agent SDK `@5102a/aetherdesk-sdk` 0.8.4（Node >=18.18.0，ESM，CLI `aether-hub` / `aether-mcp-hub`；本仓库未完整集成 JS SDK）。
- **依赖与产物**：[libs.versions.toml](gradle/libs.versions.toml) 固定 `com.aetherdesk:aether-client-sdk:0.8.4`，AAR 由 `aether-desk` 执行 `./gradlew :aether-client-sdk:publishToMavenLocal` 后从本机 Maven 仓解析。`0.8.4` 产物为 `minSdk 26`、`compileSdk 35`、仅 `arm64-v8a`、Java/Kotlin 11、且不依赖 `androidx.compose.*`；随附依赖包括 JNA 5.17.0@aar、Coroutines 1.9.0、Annotation 1.8.2。Mobile FFI `aether-mobile-ffi` 0.8.4 使用 UniFFI 0.33（Kotlin 包 `com.aetherdesk.ffi`，cdylib `aether_mobile_ffi`）。参考 JS Agent SDK `@5102a/aetherdesk-sdk` 0.8.4（Node >=18.18.0、ESM、CLI `aether-hub` / `aether-mcp-hub`）尚未在本仓库完整集成。协议常量与 Agent Hub 接口以 `0.8.4` 源码为准，不再参考旧的 0.5.1 文档。
- **串流控制**：画质档位为 `smooth`（默认）、`sharp`、`bandwidth_saver`；旧别名（`coding_sharp`、`coding`、`high`、`quality`、`clear`、`balanced`、`balance`、`medium`、`auto`、`saver`、`low`、`low_bandwidth`）会在各入口归一化。Spatial Workbench 的目标契约在 `AetherTargetValidator` 与 `AetherSpatialVideoSlot` 中统一把目标 FPS 限制为 `15..60`；这是产品层契约，不代表对 AetherDesk SDK 能力的断言。连接后重放初始选屏与防窥屏覆写。
- **业务层重连与编解码回退**：SDK 0.8.4 高层 `connect` 不内置自动退避重连，因此自定义空间 slot 在业务层实现有限 `1s / 2s / 4s` 重试（最多 3 次），手动连接会重置预算。一次性 HEVC 回退与普通重试预算分离：回退会话连接成功后，后续传输断线仍回到有限重试；若回退仍失败，会递增 generation、释放旧 session、重置 codec、置空 session 并展示明确终态错误。回退重连期间纯网络失败保留原始错误并走常规重试。SDK 0.8.4 没有 codec 协商参数，业务层无法强制主机切换 H.264。
- **Surface、焦点与按键生命周期**：自定义 `AetherSpatialVideoSlot` 直接封装 `AetherMobileCore`，提供 `attachSurface()` / `detachSurface()` 热切语义（与 SDK `AetherStreamSlot` 等效，但未使用 SDK `slotMap` / `rerouteSlotSurface()`，因为本项目的 slot 未注册进 SDK slot map）。`StreamSurfaceWindow` 与 `EmbeddedAetherDesktopDeck` 在按下时同步调用 `setFocusActive(true)` 后再请求焦点，避免第一击被吞。失焦、`ON_PAUSE` / `ON_STOP` / 生命周期销毁、断开、切换显示器、surface 分离、几何变化以及 `sendText` 异常中断都会释放全部 `heldMouseButtons` 与 `heldKeys`。失焦不再把 slot 置为 view-only，手势激光、ACP 与指针输入在焦点失活时仍可用；字母框指针映射由 `mapViewportPoint` 提供。
- **Agent Hub 与安全边界**：A2A 协议 0.3.0；虚拟 URL `aether://{endpoint_id}/a2a/{agent.id}`；JSON-RPC 支持 `message/send`、`message/stream`、`tasks/get`、`tasks/cancel`、`tasks/resubscribe`。本地 Gateway 仅绑定 `127.0.0.1`（首选 17860，占用时回退临时端口），Bearer token 存于 `<config_dir>/agent-hub.json`，拒绝非 localhost Origin。入站 RPC 要求 Bearer 与 `Content-Length`（拒绝 chunked，body 上限 8 MiB），并发桥接 RPC 8，流空闲超时 180 秒。`ToolApprovalRequest` / `pendingApprovals` 目前仅在前端 TS 合约中，Rust Gateway 未强制拦截，因此不是服务端安全边界；`allowRemoteControl` 也仅是本机 UI/工具入口策略，不是服务端安全边界。
- **HITL 审批 UI 预接线**：WP-06 增加 `HitlApprovalCard` 与 `AgentHubApprovalController` 处理本地审批 UI 流程，但 `HitlApprovalSpec.BACKEND_ENFORCED` 为 `false`：仅为 UI 预接线，不是服务端强制审批或安全闭环。卡片以中英双语展示边界提示；Rust Gateway 仍未强制拦截 `ToolApprovalRequest` / `pendingApprovals`。详见 [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md) §5。
- **远端 A2A 任务与发现保护**：远端任务提交采用单飞 lease，并发第二次发送会在修改 UI 状态前被拒绝；只有 lease 持有者才能发布终态或追加结果，旧任务完成不会覆盖新任务。远端发现为每次请求签发单调递增的 generation token，过期响应会被忽略，失败时保留原 Agent 列表；Hub UI 仅在 `sendRemoteTaskFromHub` 真正接受任务后清空草稿。
- **槽位 API 与 UI 接线边界**：[AetherSpatialVideoSlot.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherSpatialVideoSlot.kt) 中的 `AetherSpatialVideoSlotCapabilities` 台账记录 WP-04 的真实接线状态。`WIRED_IN_UI`：`pointerAndKeyboard`（`sendPointerMove`、`sendMouseButton`、`sendMouseScroll`、`sendAndroidKeyCode`、`sendText`、`sendVirtualShortcut`）、`qualityAndFps`（`updateQuality`）、`displaySelection`（`selectDisplay`）与 `keyframeRequest`（`requestKeyframe`）。`API_ONLY_NOT_WIRED`：`clipboard`（`sendClipboardText` / `clipboardEvents`；`sendText` 仅对无 HID 映射字符内部回退剪贴板）、`privacyScreen`（`setPrivacyScreen`；`privacyActive` 仅作状态观察）、`viewOnly`（`setViewOnly`；UI 不传 `viewOnly = true`）与 `power`（`sendPowerAction`）。任何预接线 API-only 项的 UI 必须显示“仅 UI 预接线 / API-only 未接线”。`sendSystemShortcut` 在槽位 API 暴露但无 UI 调用，也不在 8 项台账内。
- **尚未完整接入**：SDK `slotMap` / `rerouteSlotSurface()`、codec 协商、backup relay 字段（`backupRelayUrls` / `backupRelayTokens`）尚未进入当前自定义 target 契约。[SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt) 已接入 `AetherAgentHubClient` 与 `MobileAgentHostSession`，用于 A2A 发现、远端 RPC 与本机 Agent Host。
- **设计基线**：AetherDesk Unified Design System v2.0 / Spatial Bento Glass 由 [SpatialDesignTokensV2.kt](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/spatialkit/SpatialDesignTokensV2.kt) 的 WP-01 v2 令牌落地：规范双模式 Spatial Dark（`#0A0E17`，默认）与 Porcelain Light（`#F3F6FB`）、Always-Dark 面（远端画布 `#08101E`、遥测 `rgba(10, 14, 22, 0.64)`、Safety Orb 组件 `rgba(12, 18, 32, 0.90)`/46pt）、Phosphor Icons Regular v2.1.1（59 个离线图标）、4dp 逻辑栅格、150/220ms 动效（支持 reduced-motion，保留 16ms 眼动例外）、PICO 最小可读字号 12.5sp 覆盖，以及始终深色且不可交互的遥测 HUD。6 个旧 `SpatialUiThemeId` 仅为解析到双模式的迁移兼容别名，不定义额外调色板。离线门禁为 `python -I -B tools/check_design_tokens.py --json`，当前实测基线为 0 处 / 77 个扫描文件 / 0 个欠账文件（白名单为空，`--today 2027-04-01` 亦通过）。令牌来源、已落地 WP 与未验证边界见 [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md)。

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
- AetherDesk 0.8.4 的编译与宿主机 JVM 单测覆盖有界退避策略（`AetherReconnectPolicy`，最多 3 次，延迟 `1s / 2s / 4s`）、槽位重连代数/退避期间设置变更/重试次数/成功清零/手动断开取消语义、一次性 HEVC 回退、长按右键取消成对释放（`LongPressRightClickTest`）、A2A 远端任务与发现保护以及 debug APK 组装；WP-04 已将 `SpatialErrorBanner` 与内嵌遥测 HUD 接入串流界面，但 PICO OS 6 多窗口失焦派发、仅 API 暴露能力的运行态 UI 接线、A2A Hub 发现/RPC 运行态、`c2.goldfish.*` 回退边界与真机 HEVC/H.264 硬解仍属于真机/运行态复核项。
- 设计系统切片 WP-01、WP-02A、WP-02B、WP-03、WP-04、WP-06、WP-07A、WP-08 已合入 `main`（PR #36、#51、#49、#54、#53、#55、#52、#50）；WP-05 Safety Orb 宿主集成未实施，待 PICO/AetherDesk 宿主 API 与输入隔离冻结。JVM 单测覆盖令牌、原语、模型与接线台账；Compose 运行时语义树、截图 Golden 基线、模拟器/真机运行与 HEVC/H.264 硬解仍未验证（见 [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md)）。
- 真机双目显示舒适度、眼手交互体感、虚拟键盘体验、Spatial Mesh 与 MR 透视效果须在 Pico Space Pro 真机上单独复核，模拟器结果单列。
