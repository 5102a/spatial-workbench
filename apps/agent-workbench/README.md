# Agent Workbench (PICO Spatial SDK)

English · [简体中文](README.zh-CN.md)

Native PICO OS 6 Spatial SDK (Kotlin + Jetpack Compose) AI Agent workbench for Pico Space Pro.

## Architecture and Extensibility

This app starts with a **Planar** `DefaultWindowContainer` in Shared Space so the workbench can run side-by-side with other windows and remain readable at any distance. The container state machine in [WorkspaceSpaceContract.kt](app/src/main/java/com/spatialworkbench/agentworkbench/workspace/WorkspaceSpaceContract.kt) models PICO OS 6's non-exclusive container rules so future phases can register additional `WindowContainer` (`Planar` / `Volumetric`) and `Stage` (`Mixed` / `Progressive` / `Full`) entries in [Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) without rewriting the core workspace.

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

- Host JVM unit tests (`WorkspaceReducerTest`) and debug APK compilation verify Kotlin logic and PICO Spatial SDK 6.3.4 build integration.
- Real-device visual comfort, gaze/pinch ergonomics, Spatial Mesh, and MR passthrough remain hardware-verified items on Pico Space Pro.
