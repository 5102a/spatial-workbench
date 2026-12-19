# Agent Workbench (PICO Spatial SDK)

English · [简体中文](README.zh-CN.md)

Native PICO OS 6 Spatial SDK (Kotlin + Jetpack Compose) AI Agent workbench for Pico Space Pro.

## Architecture and Extensibility

This app starts with a **Planar** `DefaultWindowContainer` in Shared Space so the workbench can run side-by-side with other windows and remain readable at any distance.

- **Full Spatial Platform Mixing & 125° Concave Cockpit (P1–P4)**: [Main.kt](app/src/main/java/com/spatialworkbench/agentworkbench/Main.kt) registers coexisting spatial containers — primary 16:9 AI Agent & streaming cockpit ([HomePage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt)) with closable/detachable inward-curved Left & Right Wing windows ([CockpitWingPanels.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt)), multi-instance PC streaming windows ([StreamSurfaceWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/StreamSurfaceWindow.kt)), Spatial Cinema player with Theater Dimming & AI audio ducking ([CinemaPlayerWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/CinemaPlayerWindow.kt)), multi-instance Visual App Dashboard & Spatial WebView ([VisualDashboardWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/VisualDashboardWindow.kt)), built-in Spatial DevTools & MR Anchor Console ([DevToolsWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt)), scalable 3D Volumetric container ([AssetVolumeWindow.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AssetVolumeWindow.kt)), and dedicated Full VR / MR Passthrough Stages ([AgentSpaceStage.kt](app/src/main/java/com/spatialworkbench/agentworkbench/content/AgentSpaceStage.kt)). See [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md) for the calm spatial UI specification.
- **Shared Core, Nova (`星澜`) Built-in Pi-Core Voice Companion, ACP & AetherDesk A2A Hub**: Reusable pure-Kotlin workspace state, input bridge, MR anchor codec, and bilingual localizer live in [packages/spatial-core](../../packages/spatial-core/README.md); the built-in Pi-Core minimalist LLM agent loop with configurable `LlmReasoningEffort` lives in [packages/spatial-agent-core](../../packages/spatial-agent-core/README.md); and the 31-command self-describing App Control Protocol (ACP) registry lives in [packages/spatial-acp](../../packages/spatial-acp/README.md). [SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt), [SpatialVoiceAssistant.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialVoiceAssistant.kt), and [WakeWordMatcher.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WakeWordMatcher.kt) power the anthropomorphic **星澜 · Nova** assistant with hands-free wake-word standby (`"你好星澜"` / `"Hey Nova"`), on-device Qualcomm VoiceAI STT/TTS (plus optional OpenAI-compatible Whisper/TTS API), automatic E2EE QUIC local loopback LLM gateway forwarding, and `com.aetherdesk:aether-client-sdk:0.8.4` (MIT/Apache-2.0) for both 4K HEVC/H.264 desktop streaming ([AetherStreamBridge.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/AetherStreamBridge.kt)) and bidirectional AetherDesk A2A Hub discovery, remote delegation, and headset agent registration. HTTP fallback via [CompanionBridgeClient.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/CompanionBridgeClient.kt) and [tools/companion_host](../../tools/companion_host/README.md) remains supported.
- **Bilingual Localization (Chinese & English) & Persistence** — The [shared localizer](../../packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/i18n/WorkbenchStrings.kt) defaults to Simplified Chinese for Chinese locales and English otherwise. Scroll either action row horizontally in narrow windows. Use **中文** or **EN** in the second row to switch labels and status panels across open containers without restarting. [WorkspacePrefsStore.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt) saves the language choice, theme, cinema settings and MR anchors. Launcher labels follow Android settings. Prompts, terminal output and wire events stay unchanged.

Android resources (`res/values/strings.xml`, `res/values-zh/strings.xml`, `res/values-zh-rCN/strings.xml`) provide the launcher labels.

## AetherDesk 0.8.4 Alignment and Operating Boundaries

- **SDK baselines**: Android AAR `com.aetherdesk:aether-client-sdk:0.8.4` (namespace `com.aetherdesk.sdk`, minSdk 26, compileSdk 35, `arm64-v8a` only, Java/Kotlin 11, no `androidx.compose.*` dependency; JNA 5.17.0@aar, Coroutines 1.9.0, Annotation 1.8.2), Mobile FFI `aether-mobile-ffi` 0.8.4 (UniFFI 0.33, Kotlin package `com.aetherdesk.ffi`, cdylib `aether_mobile_ffi`), and the reference JS Agent SDK `@5102a/aetherdesk-sdk` 0.8.4 (Node >=18.18.0, ESM, CLI `aether-hub` / `aether-mcp-hub`; this repo does not fully integrate the JS SDK).
- **Dependency and artifacts**: [libs.versions.toml](gradle/libs.versions.toml) pins `com.aetherdesk:aether-client-sdk:0.8.4`, resolved from the local Maven repository after publishing from `aether-desk` (`./gradlew :aether-client-sdk:publishToMavenLocal`). The `0.8.4` AAR targets `minSdk 26`, `compileSdk 35`, `arm64-v8a` only, Java/Kotlin 11, and has no `androidx.compose.*` dependency; its companion dependencies include JNA 5.17.0@aar, Coroutines 1.9.0, and Annotation 1.8.2. Mobile FFI `aether-mobile-ffi` 0.8.4 uses UniFFI 0.33 (Kotlin package `com.aetherdesk.ffi`, cdylib `aether_mobile_ffi`). The reference JS Agent SDK `@5102a/aetherdesk-sdk` 0.8.4 (Node >=18.18.0, ESM, CLI `aether-hub` / `aether-mcp-hub`) is not fully integrated in this repo. Protocol constants and Agent Hub interfaces follow the `0.8.4` sources, not older 0.5.1 documents.
- **Stream controls**: quality presets are `smooth` (default), `sharp`, and `bandwidth_saver`; legacy aliases (`coding_sharp`, `coding`, `high`, `quality`, `clear`, `balanced`, `balance`, `medium`, `auto`, `saver`, `low`, `low_bandwidth`) are normalized at every ingress. The Spatial Workbench target contract clamps target FPS to `15..60` in both `AetherTargetValidator` and `AetherSpatialVideoSlot`; this is a product-layer contract rather than an AetherDesk SDK capability claim. Initial display selection and privacy-screen override are replayed after connect.
- **Business-layer reconnect and codec fallback**: SDK 0.8.4 high-level `connect` has no automatic backoff reconnect, so the custom spatial slot implements a finite `1s / 2s / 4s` retry policy (at most 3 attempts); a manual connect resets the budget. A one-shot HEVC fallback is tracked separately from the ordinary retry budget: if the fallback session connects, later transport disconnects return to the bounded policy; if the fallback fails, the slot increments its generation, releases the old session, resets the codec, clears the session reference, and shows an explicit terminal error. Network failures during the fallback reconnect keep the original error and use the ordinary retries. SDK 0.8.4 has no codec-negotiation parameter, so the business layer cannot force the host to switch to H.264.
- **Surface, focus, and held-input lifecycle**: the custom `AetherSpatialVideoSlot` wraps `AetherMobileCore` directly and exposes `attachSurface()` / `detachSurface()` hot-swap semantics (equivalent intent to the SDK's `AetherStreamSlot`, not SDK `slotMap` / `rerouteSlotSurface()`, which are not used because this slot is not registered in the SDK slot map). `StreamSurfaceWindow` and `EmbeddedAetherDesktopDeck` call `setFocusActive(true)` synchronously on press before requesting focus, so the first tap is not swallowed. Losing focus, `ON_PAUSE` / `ON_STOP` / lifecycle destruction, disconnect, display switch, surface detach, geometry change, or `sendText` interruption releases all tracked `heldMouseButtons` and `heldKeys`. Focus loss no longer sets view-only: hand-laser, ACP, and pointer input remain usable when focus is inactive. Letterbox pointer mapping is provided by `mapViewportPoint`.
- **Agent Hub and security boundary**: A2A protocol 0.3.0; virtual URL `aether://{endpoint_id}/a2a/{agent.id}`; JSON-RPC `message/send`, `message/stream`, `tasks/get`, `tasks/cancel`, `tasks/resubscribe`. The local gateway binds only `127.0.0.1` (preferred port 17860, temporary fallback), stores its Bearer token in `<config_dir>/agent-hub.json`, and rejects non-localhost Origin. Inbound RPC requires Bearer plus `Content-Length` (rejects chunked, 8 MiB body limit), allows 8 concurrent bridge RPCs, and uses a 180-second stream idle timeout. `ToolApprovalRequest` / `pendingApprovals` exist only in the frontend TS contract; the Rust Gateway does not enforce them, so they are not a server-side security boundary. `allowRemoteControl` is only a local UI/tool entry policy, not a server-side security boundary.
- **Remote A2A task and discovery guards**: remote task submission uses a single-flight lease; a concurrent second send is rejected before it touches UI state, and only the lease owner may publish its terminal state or append its result, so an older completion cannot overwrite a newer task. Remote discovery issues a monotonic generation token; stale responses are ignored and errors preserve the previous agent list. The hub UI clears the draft only when `sendRemoteTaskFromHub` actually accepts the task.
- **Slot API vs. UI wiring status**: `clipboardEvents`, `setViewOnly`, `setPrivacyScreen`, `sendSystemShortcut`, `sendPowerAction`, and standalone `sendClipboardText` (also used internally as the non-ASCII fallback inside `sendText`) are exposed as `AetherSpatialVideoSlot` APIs; UI/control-plane wiring is not yet connected in `StreamSurfaceWindow` or `EmbeddedCockpitDecks`.
- **Not fully integrated yet**: SDK `slotMap` / `rerouteSlotSurface()`, codec negotiation, and backup relay fields (`backupRelayUrls` / `backupRelayTokens`) remain outside the current custom target contract. `AetherAgentHubClient` and `MobileAgentHostSession` are wired in [SpatialAgentCoordinator.kt](app/src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt) for A2A discovery, remote RPC, and local agent hosting.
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
- AetherDesk 0.8.4 compilation and host JVM unit tests cover bounded reconnect backoff (`AetherReconnectPolicy`, three attempts with `1s / 2s / 4s` delays), slot reconnect epoch/settings-change/retry-count/reset/disconnect semantics, one-shot HEVC fallback handling, paired right-click long-press release on cancellation (`LongPressRightClickTest`), A2A remote task/discovery guards, and debug APK assembly; PICO OS 6 multi-window focus-loss dispatch, end-to-end UI wiring for the API-only slot controls, error banners, A2A Hub discovery/RPC runtime behavior, `c2.goldfish.*` fallback behavior, and real HEVC/H.264 hardware decoding remain hardware/runtime-verified items.
- Real-device visual comfort, gaze/pinch ergonomics, virtual keyboard input, Spatial Mesh, and MR passthrough remain hardware-verified items on Pico Space Pro.
