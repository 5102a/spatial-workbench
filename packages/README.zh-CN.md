# 共享库

[English](README.md) · 简体中文

这里存放可由[应用](../apps/README.zh-CN.md)或[工具](../tools/README.zh-CN.md)复用的库和模块。仅有一个使用方的内部实现可以先留在原处。

## 当前共享库

- [spatial-core](spatial-core/README.zh-CN.md) — 纯 Kotlin/JVM 空间平台核心库（多容器注册表、场景预设、多端输入桥协议、多主题 3D/MR 锚点模型与中英双语本地化）。
- [spatial-agent-core](spatial-agent-core/README.zh-CN.md) — 纯 Kotlin/JVM 极简 Pi-Core（`pi-agent-core` + `pi-ai`）Agent 内核、多厂商 LLM 适配层、运行中 `steer()`/`abort()` 打断与入站 A2A JSON-RPC 2.0 调度。
- [spatial-acp](spatial-acp/README.zh-CN.md) — 自描述应用控制协议（ACP）注册表，向内置与远端智能体开放 31 项布局、主题、MR、输入、串流、影院、联网、沙箱文件、子智能体、MCP/技能与 AetherDesk A2A 控制能力并支持撤销。

在每个库的子目录说明用途、公开接口、依赖和适用的运行时。给一个最小调用示例，写出合成输入、预期输出和错误示例。例如，假设有一个颜色转换库，可以说明纯红色如何转换，以及越界输入如何处理。

有了实现后，从使用方运行示例和相关测试。需要构建或分发时，再从干净环境构建并用实际产物验证导入。对照当前公开接口，检查首次调用的返回值、无效输入的错误行为，以及出错后再次调用的结果。
