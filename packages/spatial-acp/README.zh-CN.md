# spatial-acp

[English](README.md) · 简体中文

自描述的 Spatial Workbench 应用控制协议（ACP）注册表，向内置 Pi-Core 语音助手与远端 AetherDesk A2A 智能体统一暴露布局、主题、MR 环境、空间输入、影院、PC 串流与跨设备 A2A 编排能力。

## 公开接口

- `com.spatialworkbench.acp.SpatialAcpHost` — 由 `apps/agent-workbench` 实现的宿主绑定接口。
- `com.spatialworkbench.acp.SpatialAcpRegistry` — 注册 31 项强类型 ACP 指令，支持 `READ` / `UI_WRITE` / `REMOTE_CONTROL` / `DESTRUCTIVE` 副作用分级、撤销栈（`workspace.undo`）、`catalogJson(ctx)`、`execute(toolName, args)` 与 `asPiAgentTools()`。

## 协议与目录

- 当前 wire 协议为 `spatial-acp/1.1`：`catalogJson(ctx, protocolVersion)` 默认使用 `spatial-acp/1.1`，返回 `protocol`、`count`、`capabilities` 与 `tools`。旧版无参 `catalogJson()` 采用 fail-closed 方式投影 `ExecutionContext.unverifiedRemotePeer()`。
- 每次目录响应均声明能力 `urn:spatial-workbench:hitl:v1`，并为每个工具附带按调用方计算的 risk 与审批元数据（`riskTier`、`effectiveRiskForDefaultArgs`、`riskSemantics`、`approvalPolicy`、`requiresApprovalForCaller`）。
- `spatial-acp/1.1` 的 `effect` 新增 `destructive`。仅声明支持 `spatial-acp/1.0` 的调用方会得到 wire 降级：`destructive` 序列化为 `remote_control`，而 `workspace.delete_file` 等 `workspace.*` 指令序列化为 `ui_write`。该降级仅改变 wire 序列化，服务端安全判定始终使用真实的 `DESTRUCTIVE` 效果分级与 `RiskTier`。
- `acp.catalog` 按 `SpatialPolicyEngine.isVisibleTo(ctx, tool)` 过滤工具，仅返回调用方可见的 `visible` 集合；响应满足 `count == visible.size == tools.length`，不把隐藏工具计入 `count`，也不会固定返回全量注册数 `31`。`spatial-acp/1.0` 降级仅改变 wire 上的 `effect` 字符串，不改变可见集合、`count` 或内部 `RiskTier` 判定。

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
