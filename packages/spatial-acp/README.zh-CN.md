# spatial-acp

[English](README.md) · 简体中文

自描述的 Spatial Workbench 应用控制协议（ACP）注册表，向内置 Pi-Core 语音助手与远端 AetherDesk A2A 智能体统一暴露布局、主题、MR 环境、空间输入、影院、PC 串流与跨设备 A2A 编排能力。

## 公开接口

- `com.spatialworkbench.acp.SpatialAcpHost` — 由 `apps/agent-workbench` 实现的宿主绑定接口。
- `com.spatialworkbench.acp.SpatialAcpRegistry` — 注册 31 项强类型 ACP 指令，支持 `READ` / `UI_WRITE` / `REMOTE_CONTROL` 副作用分级、撤销栈（`workspace.undo`）、`catalogJson()`、`execute(toolName, args)` 与 `asPiAgentTools()`。

## 依赖与支持运行时

- 运行时：Kotlin 2.1 / JVM 11+、Android API 35+（PICO OS 6）。
- 依赖：`spatial-core`、`spatial-agent-core`（单测依赖 `junit`）。

## 最小示例

```kotlin
val registry = SpatialAcpRegistry(host)
// 合成输入：切换驾驶舱布局拓扑
val ok = registry.execute("layout.apply_topology", jsonObject { put("topology", "STREAM_WORKSTATION") })
// 预期输出：ok.ok == true 且 ok.result.str("centerDeck") == "PC_STREAM_FULL"
// 错误示例：传入未知拓扑名返回 ok.ok == false，并在 fixHint 中列出合法枚举值
```
