# Agent Workbench (PICO Spatial SDK)

English · [简体中文](README.zh-CN.md)

Native PICO OS 6 Spatial SDK (Kotlin + Jetpack Compose) AI Agent workbench for Pico Space Pro.

## Architecture and Extensibility

This app starts with a **Planar** `DefaultWindowContainer` in Shared Space so the workbench can run side-by-side with other windows and remain readable at any distance.

- **Full Spatial Platform Mixing & 125° Concave Cockpit (P1–P4)**: [Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) registers coexisting spatial containers — primary 16:9 AI Agent & streaming cockpit ([HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt)) with closable/detachable inward-curved Left & Right Wing windows ([CockpitWingPanels.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt)), multi-instance PC streaming windows ([StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)), Spatial Cinema player with Theater Dimming & AI audio ducking ([CinemaPlayerWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CinemaPlayerWindow.kt)), multi-instance Visual App Dashboard & Spatial WebView ([VisualDashboardWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/VisualDashboardWindow.kt)), built-in Spatial DevTools & MR Anchor Console ([DevToolsWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt)), scalable 3D Volumetric container ([AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt)), and dedicated Full VR / MR Passthrough Stages ([AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt)). See [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md) for the calm spatial UI specification.
- **Shared Core, Nova (`星澜`) Built-in Pi-Core Voice Companion, ACP & AetherDesk A2A Hub**: Reusable pure-Kotlin workspace state, input bridge, MR anchor codec, and bilingual localizer live in [packages/spatial-core](../../packages/spatial-core/README.md); the built-in Pi-Core minimalist LLM agent loop with configurable `LlmReasoningEffort` lives in [packages/spatial-agent-core](../../packages/spatial-agent-core/README.md); and the 31-command self-describing App Control Protocol (ACP) registry lives in [packages/spatial-acp](../../packages/spatial-acp/README.md). [SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt), [SpatialVoiceAssistant.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialVoiceAssistant.kt), and [WakeWordMatcher.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WakeWordMatcher.kt) power the anthropomorphic **星澜 · Nova** assistant with hands-free wake-word standby (`"你好星澜"` / `"Hey Nova"`), on-device Qualcomm VoiceAI STT/TTS (plus optional OpenAI-compatible Whisper/TTS API), automatic E2EE QUIC local loopback LLM gateway forwarding, and `com.aetherdesk:aether-client-sdk:0.8.4` (MIT/Apache-2.0) for both 4K HEVC/H.264 desktop streaming ([AetherStreamBridge.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherStreamBridge.kt)) and bidirectional AetherDesk A2A Hub discovery, remote delegation, and headset agent registration. HTTP fallback via [CompanionBridgeClient.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/CompanionBridgeClient.kt) and [tools/companion_host](../../tools/companion_host/README.md) remains supported.
- **Bilingual Localization (Chinese & English) & Persistence** — The [shared localizer](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) defaults to Simplified Chinese for Chinese locales and English otherwise. Scroll either action row horizontally in narrow windows. Use **中文** or **EN** in the second row to switch labels and status panels across open containers without restarting. [WorkspacePrefsStore.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt) saves the language choice, theme, cinema settings and MR anchors. Launcher labels follow Android settings. Prompts, terminal output and wire events stay unchanged.

Android resources (`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) provide the launcher labels.

## AetherDesk SDK 0.8.4 Integration

- **Dependency and artifacts**: [libs.versions.toml](gradle/libs.versions.toml) pins `com.aetherdesk:aether-client-sdk:0.8.4`. The AAR is resolved from the local Maven repository after publishing from `aether-desk` (`./gradlew :aether-client-sdk:publishToMavenLocal`); the `0.8.4` artifact targets `minSdk 26`, `compileSdk 35`, `arm64-v8a`, and has no `androidx.compose.*` dependency. Protocol constants and Agent Hub interfaces follow the `0.8.4` sources, not older 0.5.1 documents.
- **Reconnect and input cleanup**: [AetherSpatialVideoSlot.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherSpatialVideoSlot.kt) keeps the PICO `TextureView` decoder customizations while adding bounded backoff in the workbench layer (`1/2/4/8/16s`, at most 5 retries; see [AetherReconnectPolicy.kt](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/streaming/AetherReconnectPolicy.kt)). Reconnect scheduling tracks a stable connection epoch (bumped only on explicit `connect`/`disconnect`/`release`) so changing display, quality, view-only, or privacy settings during backoff or handshake never cancels retries and never gets overwritten by a stale target snapshot. Manual disconnect/release cancels retries, a successful connection resets the counter, and held remote mouse buttons/keys are released on disconnect, display switch, view-only mode, window/surface focus loss (`LocalWindowInfo.isWindowFocused` and `.onFocusChanged`), lifecycle pause/stop, `PointerEventType.Exit`, mode switch, and window disposal. Right-click long-press uses paired down/up cleanup so cancelling during the 30ms click window cannot leave the right button held. The SDK itself does not reconnect automatically.
- **Surface routing and decoding**: each window keeps its own PICO WindowContainer/slot ID and attaches or hot-swaps its `TextureView` `Surface` through `attachSurface`/`detachSurface`; pointer coordinates go through `mapViewportPoint` for letterboxed viewports. The custom `MediaCodec` path prefers real hardware decoders and filters out emulator `c2.goldfish.*` during candidate selection (if no non-goldfish candidate matches, the `MediaCodec.createDecoderByType` fallback may still pick the platform default). HEVC initialization or runtime failure is surfaced through `AetherStreamState.lastError` and a visible on-stage error banner. The 0.8.4 SDK viewer hard-codes `[H264, HEVC]` capabilities and its negotiation prefers HEVC, so there is no client-side codec selector yet; automatic HEVC-to-H.264 fallback requires an upstream SDK negotiation capability change.
- **Slot API vs. UI wiring status**: `clipboardEvents`, `setViewOnly`, `setPrivacyScreen`, `sendSystemShortcut`, `sendPowerAction`, and standalone `sendClipboardText` (currently only invoked internally as the non-ASCII fallback inside `sendText`) are **exposed as `AetherSpatialVideoSlot` APIs only — UI/control-plane wiring is not yet connected** in `StreamSurfaceWindow` or `EmbeddedCockpitDecks`.
- **Rate and Agent Hub boundaries**: the SDK clamps viewer FPS to `15..60`; the existing `AetherTargetValidator` compatibility contract remains `15..120` and documents this difference. `AetherAgentHubClient` and `MobileAgentHostSession` are wired in [SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt) for A2A discovery, remote RPC, and local agent hosting.
- **HITL safety boundary**: `ToolApprovalRequest` and `pendingApprovals` are currently front-end TypeScript contract/statistics fields only. The Rust Gateway does not enforce an approval interception, so they must not be treated as a server-side security boundary; enforcement must be added in the host/runtime before relying on them for privileged tools.
- **Design baseline**: AetherDesk Unified Design System v2.0 / Spatial Bento Glass uses Spatial Dark `#0A0E17`, Porcelain Light `#F3F6FB`, remote canvas `#08101E`, Phosphor Icons Regular v2.1.1, 4px spacing grid, 150/220ms motion with reduced-motion support, and an always-dark non-interactive telemetry HUD. Existing PICO Spatial components remain the source of truth for this app's UI.

## Prerequisites

- JDK 21 (`JAVA_HOME`)
- Android SDK Platform 35 and Build Tools (`ANDROID_HOME`)
- `pico-cli` with PICO Spatial SDK 6.3 (`PICO_HOME`)
- Local Maven artifact `com.aetherdesk:aether-client-sdk:0.8.4` published from `aether-desk` (`./gradlew :aether-client-sdk:publishToMavenLocal`); verify the artifact under `~/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4/` when the local repository differs.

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
- AetherDesk 0.8.4 compilation and host JVM unit tests cover bounded reconnect backoff (`AetherReconnectPolicy`), slot reconnect epoch/settings-change/retry-count/reset/disconnect semantics (`AetherSpatialVideoSlotReconnectTest`), paired right-click long-press release on cancellation (`LongPressRightClickTest`), and debug APK assembly; PICO OS 6 multi-window focus-loss dispatch, end-to-end UI wiring for the API-only slot controls, error banners, A2A Hub discovery/RPC, `c2.goldfish.*` fallback behavior, and real HEVC/H.264 hardware decoding remain hardware/runtime-verified items.
- Real-device visual comfort, gaze/pinch ergonomics, virtual keyboard input, Spatial Mesh, and MR passthrough remain hardware-verified items on Pico Space Pro.
