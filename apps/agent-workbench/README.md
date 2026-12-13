# Agent Workbench (PICO Spatial SDK)

English · [简体中文](README.zh-CN.md)

Native PICO OS 6 Spatial SDK (Kotlin + Jetpack Compose) AI Agent workbench for Pico Space Pro.

## Architecture and Extensibility

This app starts with a **Planar** `DefaultWindowContainer` in Shared Space so the workbench can run side-by-side with other windows and remain readable at any distance.

- **Full Spatial Platform Mixing & 125° Concave Cockpit (P1–P4)**: [Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) registers coexisting spatial containers — primary 16:9 AI Agent & streaming cockpit ([HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt)) with closable/detachable inward-curved Left & Right Wing windows ([CockpitWingPanels.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt)), multi-instance PC streaming windows ([StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)), Spatial Cinema player with Theater Dimming & AI audio ducking ([CinemaPlayerWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CinemaPlayerWindow.kt)), multi-instance Visual App Dashboard & Spatial WebView ([VisualDashboardWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/VisualDashboardWindow.kt)), built-in Spatial DevTools & MR Anchor Console ([DevToolsWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt)), scalable 3D Volumetric container ([AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt)), and dedicated Full VR / MR Passthrough Stages ([AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt)). See [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md) for the calm spatial UI specification.
- **Shared Core, Nova (`星澜`) Built-in Pi-Core Voice Companion, ACP & AetherDesk A2A Hub**: Reusable pure-Kotlin workspace state, input bridge, MR anchor codec, and bilingual localizer live in [packages/spatial-core](../../packages/spatial-core/README.md); the built-in Pi-Core minimalist LLM agent loop with configurable `LlmReasoningEffort` lives in [packages/spatial-agent-core](../../packages/spatial-agent-core/README.md); and the 31-command self-describing App Control Protocol (ACP) registry lives in [packages/spatial-acp](../../packages/spatial-acp/README.md). [SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt), [SpatialVoiceAssistant.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialVoiceAssistant.kt), and [WakeWordMatcher.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WakeWordMatcher.kt) power the anthropomorphic **星澜 · Nova** assistant with hands-free wake-word standby (`"你好星澜"` / `"Hey Nova"`), on-device Qualcomm VoiceAI STT/TTS (plus optional OpenAI-compatible Whisper/TTS API), automatic E2EE QUIC local loopback LLM gateway forwarding, and `com.aetherdesk:aether-client-sdk:0.6.1` (MIT/Apache-2.0) for both 4K HEVC/H.264 desktop streaming ([AetherStreamBridge.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherStreamBridge.kt)) and bidirectional AetherDesk A2A Hub discovery, remote delegation, and headset agent registration. HTTP fallback via [CompanionBridgeClient.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/CompanionBridgeClient.kt) and [tools/companion_host](../../tools/companion_host/README.md) remains supported.
- **Bilingual Localization (Chinese & English) & Persistence** — The [shared localizer](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) defaults to Simplified Chinese for Chinese locales and English otherwise. Scroll either action row horizontally in narrow windows. Use **中文** or **EN** in the second row to switch labels and status panels across open containers without restarting. [WorkspacePrefsStore.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt) saves the language choice, theme, cinema settings and MR anchors. Launcher labels follow Android settings. Prompts, terminal output and wire events stay unchanged.

Android resources (`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) provide the launcher labels.

## Prerequisites

- JDK 21 (`JAVA_HOME`)
- Android SDK Platform 35 and Build Tools (`ANDROID_HOME`)
- `pico-cli` with PICO Spatial SDK 6.3 (`PICO_HOME`)
- Local Maven artifact `com.aetherdesk:aether-client-sdk:0.6.1` published from `aether-desk` (`./gradlew :aether-client-sdk:publishToMavenLocal`)

## Permissions

Requests `android.permission.INTERNET` for AetherDesk LAN/relay streaming, A2A Hub, LLM API calls, and network video URLs; runtime-requested `android.permission.RECORD_AUDIO` for the spatial voice assistant; plus optional PICO spatial tracking permissions `com.pico.permission.EYE_TRACKING` and runtime-requested `com.picovr.permission.HAND_TRACKING` (prompted only when enabling Precision Hand-Laser mode).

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

- Host JVM unit tests (`:spatial-core:test`, `:spatial-agent-core:test`, `:spatial-acp:test`, `:app:testDebugUnitTest`), Python Companion Host tests (`tools/companion_host/test_server.py`), and debug APK compilation verify container coexistence, Pi-Core agent tool-calling & steering, ACP commands & undo, Cinema ducking/dimming, multi-endpoint input bridge routing, MR anchor persistence, and bilingual `zh-CN`/`en-US` localization.
- Real-device visual comfort, gaze/pinch ergonomics, virtual keyboard input, Spatial Mesh, and MR passthrough remain hardware-verified items on Pico Space Pro.
