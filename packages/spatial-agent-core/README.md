# spatial-agent-core

English · [简体中文](README.zh-CN.md)

Pure Kotlin/JVM Pi-Core (`pi-agent-core` + `pi-ai`) minimalist agent runtime shared by [apps](../../apps/README.md) on Pico Space Pro (Android API 35 / JVM 11) with zero external runtime dependencies.

## Public API

- `com.spatialworkbench.agentcore.json.MiniJson` — strict RFC-8259 JSON parser/serializer and builder DSL.
- `com.spatialworkbench.agentcore.ai.PiAiClient` / `HttpPiAiClient` / `LlmEndpointConfig` / `LlmReasoningEffort` — unified multi-provider LLM client (`OPENAI_COMPATIBLE`, `ANTHROPIC`, `GEMINI`) supporting configurable reasoning effort (`off`/`low`/`medium`/`high`), streaming SSE, reasoning-delta filtering, and tool calling.
- `com.spatialworkbench.agentcore.loop.PiAgentRuntime` — multi-turn tool-calling agent loop with reactive `PiAgentEvent` callbacks, mid-run `steer()`, `abort()`, sliding context pruning, and inbound A2A JSON-RPC 2.0 (`handleA2aJsonRpc`) dispatch.

## Dependencies & Supported Runtimes

- Runtime: Kotlin 2.1 / JVM 11+ and Android API 35+ (PICO OS 6).
- Dependencies: JDK standard library only (`junit` for unit tests).

## Minimal Example

```kotlin
val runtime = PiAgentRuntime(
    initialConfig = PiAgentConfig(
        llmConfig = LlmEndpointConfig(
            provider = LlmProviderKind.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-...",
            model = "gpt-4o-mini",
        ),
    ),
    toolProvider = { registeredAcpTools },
)
// Synthetic input: direct A2A ACP call
val reply = runtime.handleA2aJsonRpc(
    """{"jsonrpc":"2.0","id":"1","method":"message/send","params":{"message":{"role":"user","parts":[{"kind":"data","data":{"acpCall":{"tool":"workspace.get_state","args":{}}}}]}}}""",
)
// Expected output: JSON-RPC 2.0 result with status.state == "completed"
// Error case: malformed JSON returns {"jsonrpc":"2.0","id":null,"error":{"code":-32700,...}}
```
