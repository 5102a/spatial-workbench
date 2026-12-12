# Agent Workbench (PICO Spatial SDK)

English · [简体中文](README.zh-CN.md)

Native PICO OS 6 Spatial SDK (Kotlin + Jetpack Compose) AI Agent workbench for Pico Space Pro.

## Architecture and Extensibility

This app starts with a **Planar** `DefaultWindowContainer` in Shared Space so the workbench can run side-by-side with other windows and remain readable at any distance.

- **Extensible Space Containers & Stateful 3D Stage**: [WorkspaceSpaceContract.kt](app/src/main/java/com/spatialworkbench/agentworkbench/workspace/WorkspaceSpaceContract.kt), [SpatialEntityFactory.kt](app/src/main/java/com/spatialworkbench/agentworkbench/spatialkit/SpatialEntityFactory.kt), and [AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt) provide a reusable `spatialkit` foundation (`CollisionComponent`, `InteractableComponent`, `HoverEffectComponent`, `AttachmentPanel`, studio VR backdrop, and shared reactive store) so `Planar` windows and `Stage` (`MR Space` / `VR Space`) stateful 3D entities stay bidirectionally synchronized.
- **Unified Multimodal Input (Gesture / Mouse / Keyboard)**: [InputBridgeContract.kt](app/src/main/java/com/spatialworkbench/agentworkbench/input/InputBridgeContract.kt) and [HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt) combine native PICO Spatial UI `TextField` input (virtual & hardware keyboard + shortcuts), a virtual control keybar (`Ctrl`, `Ctrl+C`, `Tab`, `Esc`, `Enter`), and an interactive **Remote Surface Loopback** canvas that normalizes hand-gesture / mouse clicks, drags, and scroll events into deterministic wire lines ready for WebSocket / WebRTC host forwarding.

## Prerequisites

- JDK 21 (`JAVA_HOME`)
- Android SDK Platform 35 and Build Tools (`ANDROID_HOME`)
- `pico-cli` with PICO Spatial SDK 6.3 (`PICO_HOME`)

## Permissions

Phase 1 requests no extra dangerous Android permissions beyond standard spatial app launch.

## Build and Verify

Run from `apps/agent-workbench/`:

```sh
./gradlew testDebugUnitTest assembleDebug
```

On Windows:

```sh
.\gradlew.bat testDebugUnitTest assembleDebug
```

Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.

To install and launch on a connected Pico Space Pro or PICO Emulator:

```sh
pico-cli device list --format json
pico-cli app install app/build/outputs/apk/debug/app-debug.apk --device <DEVICE_ID>
pico-cli app launch com.spatialworkbench.agentworkbench --device <DEVICE_ID>
```

## Verification Boundary

- Host JVM unit tests (`WorkspaceReducerTest`, `InputBridgeContractTest`, and `SpatialSceneContractTest`) and debug APK compilation verify container coexistence rules, normalized pointer/keyboard input routing, reusable 3D scene layout/state sync, and PICO Spatial SDK 6.3.4 build integration.
- Real-device visual comfort, gaze/pinch ergonomics, virtual keyboard input, Spatial Mesh, and MR passthrough remain hardware-verified items on Pico Space Pro.
