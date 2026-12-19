# spatial-core 共享核心库

[English](README.md) · 简体中文

面向本仓库 PICO Spatial SDK 应用的纯 Kotlin/JVM 共享核心库，零 Android 依赖，供多个空间应用与工具复用确定性状态机、多端输入桥协议、多主题 3D/MR 锚点模型与中英双语本地化契约。

## 公开接口

- `com.spatialworkbench.agentworkbench.workspace.*`：`WorkspaceState`、`WorkspaceAction`、`WorkspaceReducer`、`SurfaceModuleKind`、`WorkspacePreset`、`CinemaPlaybackState`、`CompanionConnectionState`、`DevToolsTelemetry`、`MrAnchorState`。
- `com.spatialworkbench.agentworkbench.input.*`：`NormalizedPoint`、`RemoteInputEvent`、`RemoteInputProtocol`（`formatWireLine`、`toJson`）、`InputFocusRouterState`、`SurfaceInputReducer`。
- `com.spatialworkbench.agentworkbench.spatialkit.*`：`SpatialBackdropTheme`、`AppRuntimeSummary`、`SpatialScenePalette`、`SpatialSceneLayout`、`SpatialAnchorBinding`、`MrAnchorCodec`、`EnvironmentPackSpec`、`EnvironmentPackRegistry`、`SpatialLayoutProfile`、`CustomLayoutConfig`、`SpatialLayoutEngine`、`CustomLayoutCodec`、`SpatialUiThemeId`、`SceneDirectionPreset`、`WingSlotSide`、`WingSlotModule`、`SpatialSurfaceTokens`、`SpatialDesignSystemRegistry`。
- `com.spatialworkbench.agentworkbench.streaming.*`：`StreamTransportMode`、`AetherTargetInput`、`AetherTargetValidator`、`AetherReconnectPolicy`、`AetherReconnectState`。
- `com.spatialworkbench.agentworkbench.i18n.*`：`AppLanguage`、`WorkbenchStrings`、`WorkbenchLocalizer`。

## 依赖与运行时

- Kotlin 2.1.20（JVM 11 目标字节码），测试依赖 JUnit 4，无第三方运行时依赖。
- 由 [apps/agent-workbench](../../apps/agent-workbench/README.zh-CN.md) 通过 Gradle 模块（`include(":spatial-core")`）直接引用。

## 最小示例（正常与错误输入）

- **合法合成输入**：`NormalizedPoint.fromSurface(rawX = 320f, rawY = 180f, width = 640f, height = 360f)` 返回 `NormalizedPoint(0.5f, 0.5f)`；`MrAnchorCodec.decode("cinema|wall_1|WALL_VERTICAL|0.0,1.6,-2.4")` 返回包含 1 个锚点的列表。
- **无效输入处理**：`NormalizedPoint.fromSurface(Float.NaN, 10f, 0f, 360f)` 安全归零返回 `NormalizedPoint(0f, 0f)`；`MrAnchorCodec.decode("corrupt_line")` 忽略损坏行返回空列表，且不影响后续正常调用。

## 验证命令

在 `apps/agent-workbench/` 目录运行：

```sh
./gradlew :spatial-core:test
```

## 重连策略与目标契约

- `AetherReconnectPolicy` 只保留一份实现（`AetherReconnectPolicy.kt`），定义统一的 Spatial Workbench 本机策略：普通重连最多 3 次，延迟为 `1s / 2s / 4s`（`MAX_ATTEMPTS = 3`）；`AetherReconnectState` 是暴露给串流窗的状态快照。手动断开/释放不会重试，验证成功的连接会重置预算。
- `AetherTargetValidator.QUALITY_PRESETS` 为 `smooth`、`sharp`、`bandwidth_saver`，旧别名会在各入口通过 `normalizeQualityPreset` 归一化。目标 FPS 的产品层契约统一为 `15..60`，`AetherTargetValidator` 与 `AetherSpatialVideoSlot` 使用同一范围。
- 自定义串流 slot 在 AetherDesk 0.8.4 无锁 `DecodeOutcome` 与 held-input 生命周期（`releaseHeldInputs`）之上叠加一次性 HEVC 回退与有限重试状态（`reconnectState`）。SDK 0.8.4 本身没有客户端 codec 协商入口。
