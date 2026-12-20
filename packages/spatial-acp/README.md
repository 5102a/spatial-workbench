# spatial-acp

English · [简体中文](README.zh-CN.md)

Self-describing App Control Protocol (ACP) registry exposing Spatial Workbench's runtime state, layout, theme, MR environment, spatial input, cinema, PC streaming, and AetherDesk A2A Hub actions to built-in and remote AI agents.

## Public API

- `com.spatialworkbench.acp.SpatialAcpHost` — host adapter contract implemented by `apps/agent-workbench`.
- `com.spatialworkbench.acp.SpatialAcpRegistry` — registers 31 typed ACP commands with `READ` / `UI_WRITE` / `REMOTE_CONTROL` / `DESTRUCTIVE` side-effect classes, undo history (`workspace.undo`), `catalogJson(ctx)`, `execute(toolName, args)`, and `asPiAgentTools()`.

## Protocol & Catalog

- Current wire protocol is `spatial-acp/1.1`: `catalogJson(ctx, protocolVersion)` defaults to `spatial-acp/1.1` and returns `protocol`, `count`, `capabilities`, and `tools`. The legacy no-argument `catalogJson()` fails closed by projecting `ExecutionContext.unverifiedRemotePeer()`.
- Every catalog response declares the `urn:spatial-workbench:hitl:v1` capability and annotates each tool with per-caller risk and approval metadata (`riskTier`, `effectiveRiskForDefaultArgs`, `riskSemantics`, `approvalPolicy`, `requiresApprovalForCaller`).
- The `spatial-acp/1.1` `effect` field adds `destructive`. Callers that declare only `spatial-acp/1.0` receive a wire downgrade: `destructive` is serialized as `remote_control`, while `workspace.*` commands such as `workspace.delete_file` are serialized as `ui_write`. The downgrade changes wire serialization only; server-side safety evaluation always uses the true `DESTRUCTIVE` effect class and `RiskTier`.
- `acp.catalog` filters tools with `SpatialPolicyEngine.isVisibleTo(ctx, tool)` and returns only the caller's `visible` set; the response satisfies `count == visible.size == tools.length`, does not count hidden tools, and never reports a fixed `count` of `31`. A `spatial-acp/1.0` downgrade changes only wire `effect` strings, never the visible set, `count`, or internal `RiskTier` decisions.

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
