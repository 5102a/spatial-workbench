# spatial-core

English · [简体中文](README.zh-CN.md)

Pure Kotlin/JVM shared platform core for PICO Spatial SDK apps in this repository. It contains zero Android framework dependencies so any app or tool can share deterministic state reducers, multi-endpoint input bridge contracts, themed 3D scene/MR anchor models, and bilingual localization.

## Public API

- `com.spatialworkbench.agentworkbench.workspace.*`: `WorkspaceState`, `WorkspaceAction`, `WorkspaceReducer`, `SurfaceModuleKind`, `WorkspacePreset`, `CinemaPlaybackState`, `CompanionConnectionState`, `DevToolsTelemetry`, `MrAnchorState`.
- `com.spatialworkbench.agentworkbench.input.*`: `NormalizedPoint`, `RemoteInputEvent`, `RemoteInputProtocol` (`formatWireLine`, `toJson`), `InputFocusRouterState`, `SurfaceInputReducer`.
- `com.spatialworkbench.agentworkbench.spatialkit.*`: `SpatialBackdropTheme`, `AppRuntimeSummary`, `SpatialScenePalette`, `SpatialSceneLayout`, `SpatialAnchorBinding`, `MrAnchorCodec`, `EnvironmentPackSpec`, `EnvironmentPackRegistry`, `SpatialLayoutProfile`, `CustomLayoutConfig`, `SpatialLayoutEngine`, `CustomLayoutCodec`, `SpatialUiThemeId`, `SceneDirectionPreset`, `WingSlotSide`, `WingSlotModule`, `SpatialSurfaceTokens`, `SpatialDesignSystemRegistry`.
- `com.spatialworkbench.agentworkbench.streaming.*`: `StreamTransportMode`, `AetherTargetInput`, `AetherTargetValidator`.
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
