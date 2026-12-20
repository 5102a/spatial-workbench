# Spatial Workbench

[English](README.md) · 简体中文

Spatial Workbench 是面向 Pico Space Pro 的**非官方、实验性**开源多包仓库。仓库包含 [apps/agent-workbench/](apps/agent-workbench/README.zh-CN.md) 下的 PICO OS 6 Spatial SDK 原生工作台应用、[packages/](packages/README.zh-CN.md) 下的共享 Kotlin 模块、[tools/](tools/README.zh-CN.md) 下的离线 Python 检查与维护工具，以及 [docs/](docs/spatial-runtime-architecture.md) 下的架构与治理说明。目前尚未发布商店版本或公共库，设备兼容性未验证。

## 第一次贡献

在仓库根目录使用 Python 3.12 或更高版本运行以下命令。如果本机只有 `python3`，请用它替换 `python`。检查只读，仅用标准库，无需联网、账号或设备。

```sh
python tools/check_docs.py
```

看到 `OK: layout and local Markdown paths` 表示必需文件和本地链接路径通过检查。[工具说明](tools/README.zh-CN.md)列出了检查范围、排错办法和测试命令。

提交 PR 前，还应在仓库根目录运行约定与设计令牌门禁：`python -I tools/check_conventions.py`、`python -B tools/test_check_conventions.py` 与 `python -I -B tools/check_design_tokens.py --json`。

| 路径 | 放什么 |
| --- | --- |
| [apps/](apps/README.zh-CN.md) | 用户直接运行的应用，包括 [Agent 工作台](apps/agent-workbench/README.zh-CN.md)及其[设计系统规范](apps/agent-workbench/DESIGN_SYSTEM.md) |
| [packages/](packages/README.zh-CN.md) | 共享 Kotlin 库（`spatial-core`、`spatial-agent-core`、`spatial-acp`） |
| [tools/](tools/README.zh-CN.md) | 开发、调试和仓库维护工具，包括离线设计令牌门禁 |
| [docs/](docs/spatial-runtime-architecture.md) | 运行时架构、[治理分区](docs/control-partition.md)与评审说明 |

工作台设计系统状态（v2 令牌、已落地工作包与未验证边界）汇总在 [DESIGN_SYSTEM.md](apps/agent-workbench/DESIGN_SYSTEM.md)。

想先做个小改动？选一份目录说明，补一个能帮助读者判断代码归属的例子。例如，假设有一个色卡应用，它适合放进 `apps/`，多个程序共用的颜色转换函数则放进 `packages/`。请同步更新中英文两版。重新检查后运行 `python -B tools/test_check_docs.py`，再向 `main` 提交一个主题的 PR，说明验证结果。也可以先按[贡献指南](CONTRIBUTING.md)在本地演练。

## 提问与安全报告

普通问题可在 GitHub Issues 中提出。请去掉示例和日志中的个人信息与凭据，参与讨论时遵守[行为准则](CODE_OF_CONDUCT.md)。

**疑似漏洞请勿公开细节。** 先在仓库的 Security 页查看是否有 “Report a vulnerability” 按钮。如果没有，本仓库目前没有可确认的私密报告入口。可以在 Issues 中仅询问如何私下联系维护者。详见[安全报告指南](SECURITY.md)。

仓库采用 [MIT 许可证](LICENSE)。
