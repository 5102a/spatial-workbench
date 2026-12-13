# Spatial Workbench Agent Guide

面向 Pico Space Pro（PICO OS 6）的开源多包仓库。首个原生应用方向为运行在头显上的 VR/MR AI Agent 工作台，并逐步沉淀可复用共享库、工具与 VR/MR 素材。

## 目录归属

| 目录 | 放什么 |
| --- | --- |
| [apps/](apps/README.zh-CN.md) | 独立可运行应用（先从 PICO Spatial SDK 原生应用起步） |
| [packages/](packages/README.zh-CN.md) | 跨应用共享库与公共契约 |
| [tools/](tools/README.zh-CN.md) | 开发、检查与维护脚本（优先 Python 3.12+ 标准库） |
| [docs/](docs/control-partition.md) | 治理分区、风险路由与架构规范 |

## 最短本地验证命令

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
python -I tools/check_conventions.py
python -B tools/test_check_conventions.py
```

## 红线与工作原则

- **分支与提交**：从最新 `main` 使用 `python tools/check_conventions.py --create-branch <type>/<topic>` 建分支；详见 [CONTRIBUTING.md](CONTRIBUTING.md)。
- **防改闸与分区**：受保护治理路径与 `apps/`、`packages/` 业务变更必须分 PR 提交，禁止在业务 PR 中新增检查抑制、跳过测试或净减少断言；详见 [docs/control-partition.md](docs/control-partition.md)。
- **双语文档同步**：修改任意 `README.md` 或 `README.zh-CN.md` 时，同 PR 同步更新对应语言版本。
- **空间工具链复用**：优先复用 `pico-cli`（`doctor`、`project`、`emulator`、`app`、`interact`、`accessibility`、`capture`、`editor`），未见真实痛点不预建重型封装。
- **证据口径**：只认实际执行的命令、退出码与关键输出；未验证项明确标未知，不把未跑的检查记为通过。
