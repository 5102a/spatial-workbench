# Agent Workbench (PICO Spatial SDK)

English · [简体中文](README.zh-CN.md)

Native PICO OS 6 Spatial SDK (Kotlin + Jetpack Compose) AI Agent workbench for Pico Space Pro.

## Architecture and Extensibility

This app starts with a **Planar** `DefaultWindowContainer` in Shared Space so the workbench can run side-by-side with other windows and remain readable at any distance.

- **Full Spatial Container Mixing (Planar + Stream Windows + 3D Volume + Multi-Theme Stage)**: [Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt), [StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt), [AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt), and [AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt) register movable/resizable Planar streaming windows (supporting multi-instance streaming + linked mouse/keyboard input), a scalable 3D Volumetric container, and a multi-theme (`Twilight Studio` / `Cyber Ops` / `Warm Atelier` / `MR Room`) Stage with app-stateful 3D beacons, USDZ totem, and telemetry panel.
- **Unified Multimodal Input (Gesture / Mouse / Keyboard)**: [InputBridgeContract.kt](app/src/main/java/com/spatialworkbench/agentworkbench/input/InputBridgeContract.kt) and [HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt) combine native PICO Spatial UI `TextField` input (virtual & hardware keyboard + shortcuts), a virtual control keybar (`Ctrl`, `Ctrl+C`, `Tab`, `Esc`, `Enter`), and an interactive **Remote Surface Loopback** canvas that normalizes hand-gesture / mouse clicks, drags, and scroll events into deterministic wire lines ready for WebSocket / WebRTC host forwarding.
- **Bilingual Localization (Chinese & English)**: Android system string resources (`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) paired with [WorkbenchStrings.kt](app/src/main/java/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) default to Simplified Chinese for Chinese locales and English otherwise. Use **中文** or **EN** on the main workbench to switch labels and status panels across open containers without restarting. The choice lasts for the current process. Launcher labels follow Android settings. Prompts, terminal output and wire events stay unchanged.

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

- Host JVM unit tests (`WorkspaceReducerTest`, `InputBridgeContractTest`, `SpatialSceneContractTest`, and `WorkbenchStringsTest`) and debug APK compilation verify container coexistence rules, normalized pointer/keyboard input routing, reusable 3D scene layout/state sync, bilingual `zh-CN`/`en-US` localization, and PICO Spatial SDK 6.3.4 build integration.
- Real-device visual comfort, gaze/pinch ergonomics, virtual keyboard input, Spatial Mesh, and MR passthrough remain hardware-verified items on Pico Space Pro.
