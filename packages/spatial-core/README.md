# spatial-core

English · [简体中文](README.zh-CN.md)

Pure Kotlin/JVM shared platform core for PICO Spatial SDK apps in this repository. It contains zero Android framework dependencies so any app or tool can share deterministic state reducers, multi-endpoint input bridge contracts, themed 3D scene/MR anchor models, and bilingual localization.

## Public API

- `com.spatialworkbench.agentworkbench.workspace.*`: `WorkspaceState`, `WorkspaceAction`, `WorkspaceReducer`, `SurfaceModuleKind`, `WorkspacePreset`, `CinemaPlaybackState`, `CompanionConnectionState`, `DevToolsTelemetry`, `MrAnchorState`.
- `com.spatialworkbench.agentworkbench.input.*`: `NormalizedPoint`, `RemoteInputEvent`, `RemoteInputProtocol` (`formatWireLine`, `toJson`), `InputFocusRouterState`, `SurfaceInputReducer`.
- `com.spatialworkbench.agentworkbench.spatialkit.*`: `SpatialBackdropTheme`, `AppRuntimeSummary`, `SpatialScenePalette`, `SpatialSceneLayout`, `SpatialAnchorBinding`, `MrAnchorCodec`, `EnvironmentPackSpec`, `EnvironmentPackRegistry`, `SpatialLayoutProfile`, `CustomLayoutConfig`, `SpatialLayoutEngine`, `CustomLayoutCodec`, `SpatialUiThemeId`, `SceneDirectionPreset`, `WingSlotSide`, `WingSlotModule`, `SpatialSurfaceTokens`, `SpatialDesignSystemRegistry`.
- `com.spatialworkbench.agentworkbench.streaming.*`: `StreamTransportMode`, `AetherTargetInput`, `AetherTargetValidator`, `AetherReconnectPolicy`, `AetherReconnectState`.
- `com.spatialworkbench.agentworkbench.i18n.*`: `AppLanguage`, `WorkbenchStrings`, `WorkbenchLocalizer`.

## Dependencies and Runtime

- Kotlin 2.1.20 (JVM 11 bytecode target), JUnit 4 for tests, zero runtime third-party dependencies.
- Consumed via Gradle project dependency (`include(":spatial-core")`) from [apps/agent-workbench](../../apps/agent-workbench/README.md).

## Minimal Example (Normal & Error Case)

- **Valid synthetic input**: `NormalizedPoint.fromSurface(rawX = 320f, rawY = 180f, width = 640f, height = 360f)` returns `NormalizedPoint(0.5f, 0.5f)`; `MrAnchorCodec.decode("cinema|wall_1|WALL_VERTICAL|0.0,1.6,-2.4")` returns a 1-element list.
- **Invalid input handling**: `NormalizedPoint.fromSurface(Float.NaN, 10f, 0f, 360f)` safely clamps to `NormalizedPoint(0f, 0f)`; `MrAnchorCodec.decode("corrupt_line")` ignores malformed rows and returns an empty list, and subsequent valid calls continue normally.

## Verify

Run from `apps/agent-workbench/`:

```sh
./gradlew :spatial-core:test
```

## Reconnect policy and target contract

- `AetherReconnectPolicy` lives in one file (`AetherReconnectPolicy.kt`) and defines the unified Spatial Workbench host policy: three normal reconnect attempts with `1s / 2s / 4s` delays (`MAX_ATTEMPTS = 3`). `AetherReconnectState` is the UI-facing snapshot surfaced by the stream window. Manual disconnect/release never retries, and a verified connection resets the budget.
- `AetherTargetValidator.QUALITY_PRESETS` is `smooth`, `sharp`, and `bandwidth_saver`; legacy aliases are normalized by `normalizeQualityPreset` at every ingress. The product-level target FPS contract is unified to `15..60` in both `AetherTargetValidator` and `AetherSpatialVideoSlot`.
- The custom stream slot layers one-shot HEVC fallback and finite retry reporting (`reconnectState`) on top of the AetherDesk 0.8.4 lock-free `DecodeOutcome` and held-input lifecycle (`releaseHeldInputs`). SDK 0.8.4 itself does not provide client-side codec negotiation.
