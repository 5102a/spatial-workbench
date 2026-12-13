# Shared libraries

English · [简体中文](README.zh-CN.md)

Use this directory for libraries and modules shared by [apps](../apps/README.md) and [tools](../tools/README.md). Code used in only one place can stay with its caller.

## Current libraries

- [spatial-core](spatial-core/README.md) — pure Kotlin/JVM spatial platform core (container registry, presets, multi-endpoint input bridge protocol, multi-theme 3D/MR anchor models, and bilingual `zh-CN`/`en-US` localizer).
- [spatial-agent-core](spatial-agent-core/README.md) — pure Kotlin/JVM Pi-Core (`pi-agent-core` + `pi-ai`) minimalist agent loop, multi-provider LLM client, mid-run `steer()`/`abort()`, and inbound A2A JSON-RPC 2.0 runtime.
- [spatial-acp](spatial-acp/README.md) — self-describing App Control Protocol (ACP) registry exposing 31 workspace, layout, theme, MR, input, streaming, cinema, web, sandbox file, subagent, MCP/skill, and AetherDesk A2A commands with undo support.

In each library's directory, document its purpose, public API, dependencies, and supported runtimes. Give a minimal example with synthetic input, the expected output, and an error case. For example, a color conversion library could show how it converts pure red and handles an out-of-range value.

Once the library exists, run the example and tests from a consumer's perspective. If a build or distribution step is needed, build in a clean environment and import the resulting artifact. Check the first call's return value, the error for invalid input, and the next call after an error against the documented API.
