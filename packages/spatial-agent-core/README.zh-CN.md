# spatial-agent-core

[English](README.md) · 简体中文

面向 [apps](../../apps/README.zh-CN.md)（Pico Space Pro Android API 35 / JVM 11）的纯 Kotlin/JVM 极简 Pi-Core（`pi-agent-core` + `pi-ai`）Agent 运行时，零第三方运行时依赖。

## 公开接口

- `com.spatialworkbench.agentcore.json.MiniJson` — 严格遵循 RFC-8259 的零依赖 JSON 解析、序列化与构建 DSL。
- `com.spatialworkbench.agentcore.ai.PiAiClient` / `HttpPiAiClient` / `LlmEndpointConfig` / `LlmReasoningEffort` — 统一多厂商 LLM API 适配层（`OPENAI_COMPATIBLE`、`ANTHROPIC`、`GEMINI`），支持思考强度（`off`/`low`/`medium`/`high`）、SSE 流式输出、思考过程防朗读过滤与 Function Calling。
- `com.spatialworkbench.agentcore.loop.PiAgentRuntime` — 多轮工具调用循环，提供细粒度 `PiAgentEvent` 事件回调、运行中语音插话纠偏 `steer()`、随时中断 `abort()`、上下文窗口裁剪，以及标准 A2A JSON-RPC 2.0 入口（`handleA2aJsonRpc`）。

## 依赖与支持运行时

- 运行时：Kotlin 2.1 / JVM 11+、Android API 35+（PICO OS 6）。
- 依赖：仅使用 JDK 标准库（单测依赖 `junit`）。

## 最小示例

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
// 合成输入：结构化 A2A ACP 直调
val reply = runtime.handleA2aJsonRpc(
    """{"jsonrpc":"2.0","id":"1","method":"message/send","params":{"message":{"role":"user","parts":[{"kind":"data","data":{"acpCall":{"tool":"workspace.get_state","args":{}}}}]}}}""",
)
// 预期输出：JSON-RPC 2.0 响应且 result.status.state == "completed"
// 错误示例：非法 JSON 返回 {"jsonrpc":"2.0","id":null,"error":{"code":-32700,...}}
```
