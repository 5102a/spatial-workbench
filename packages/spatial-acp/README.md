# spatial-acp

English · [简体中文](README.zh-CN.md)

Self-describing App Control Protocol (ACP) registry exposing Spatial Workbench's runtime state, layout, theme, MR environment, spatial input, cinema, PC streaming, and AetherDesk A2A Hub actions to built-in and remote AI agents.

## Public API

- `com.spatialworkbench.acp.SpatialAcpHost` — host adapter contract implemented by `apps/agent-workbench`.
- `com.spatialworkbench.acp.SpatialAcpRegistry` — registers 31 typed ACP commands with `READ` / `UI_WRITE` / `REMOTE_CONTROL` side-effect classes, undo history (`workspace.undo`), `catalogJson()`, `execute(toolName, args)`, and `asPiAgentTools()`.

## Dependencies & Supported Runtimes

- Runtime: Kotlin 2.1 / JVM 11+ and Android API 35+ (PICO OS 6).
- Dependencies: `spatial-core`, `spatial-agent-core` (`junit` for tests).

## Minimal Example

```kotlin
val registry = SpatialAcpRegistry(host)
// Synthetic input: switch cockpit layout
val ok = registry.execute("layout.apply_topology", jsonObject { put("topology", "STREAM_WORKSTATION") })
// Expected output: ok.ok == true, ok.result.str("centerDeck") == "PC_STREAM_FULL"
// Error case: unknown topology returns ok.ok == false with fixHint listing valid enum values
```
