# Spatial Workbench Agent Guide

面向 Pico Space Pro（PICO OS 6）的开源多包仓库。首个原生应用方向为运行在头显上的 VR/MR AI Agent 工作台，并逐步沉淀可复用共享库、工具与 VR/MR 素材。

## 目录归属

| 目录 | 放什么 |
| --- | --- |
| [apps/](apps/README.zh-CN.md) | 独立可运行应用（先从 PICO Spatial SDK 原生应用起步） |
| [packages/](packages/README.zh-CN.md) | 跨应用共享库与公共契约 |
| [tools/](tools/README.zh-CN.md) | 开发、检查与维护脚本（优先 Python 3.12+ 标准库） |
| [docs/](docs/control-partition.md) | 治理分区、风险路由与架构规范 |

## 接手与验证

接手前核对任务版本、负责人、目标分支、基线和已有 PR。PR 作者交接时注明候选提交、实际命令、退出码、未测项和下一位负责人。基线或候选变化后重新验证受影响的范围。

[技能版本清单](.harness/skills.json)记录四项已评估的目录 SHA-256。清单不证明技能已安装或加载。使用时记录实际读取的版本和适用范围，无法核实就标为未知。维护者更新基线时对照原始目录复核指纹。

在仓库根目录用 Python 3.12+ 运行第一条命令即可离线核对清单、目录和链接，无需安装技能。推送前在完整克隆的工作分支上同步 `origin/main`，提交改动后运行全部四项。

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
python -I tools/check_conventions.py
python -B tools/test_check_conventions.py
```

合入前须确认最新提交的 `docs`、`conventions`、`CI Complete` 全部通过，且所有讨论已解决。[可选自动评审](docs/pr-review.md)暂停期间不等待或重启它，按[风险分区](docs/control-partition.md)补充验证。

出现漏检、误报、重复返工或技能版本偏差时，保留脱敏的最小输入、实际版本、预期与结果、复验条件。区分项目缺口、环境故障与技能问题，避免记录凭据、个人路径或原始日志。

## 红线与工作原则

- **分支与提交**：从最新 `main` 使用 `python tools/check_conventions.py --create-branch <type>/<topic>` 建分支；详见 [CONTRIBUTING.md](CONTRIBUTING.md)。
- **防改闸与分区**：受保护治理路径与 `apps/`、`packages/` 业务变更必须分 PR 提交，禁止在业务 PR 中新增检查抑制、跳过测试或净减少断言；详见 [docs/control-partition.md](docs/control-partition.md)。
- **双语文档同步**：修改任意 `README.md` 或 `README.zh-CN.md` 时，同 PR 同步更新对应语言版本。
- **空间工具链复用**：优先复用 `pico-cli`（`doctor`、`project`、`emulator`、`app`、`interact`、`accessibility`、`capture`、`editor`），未见真实痛点不预建重型封装。
- **证据口径**：只认实际执行的命令、退出码与关键输出；未验证项明确标未知，不把未跑的检查记为通过。
