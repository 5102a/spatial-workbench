# 工具

[English](README.md) · 简体中文

这里放开发、调试和仓库维护工具。新增工具时说明运行环境、命令、输入输出、可能写入的文件和清理方法。面向用户的程序放在[应用目录](../apps/README.zh-CN.md)。

## 宿主机伴侣与实时 Agent 总线

- [companion_host](companion_host/README.zh-CN.md) — 本地 PC 伴侣服务，提供实时 JPEG 画面串流、归一化输入事件接收与实时 Agent 总线联调。
- `generate_panoramas.py` — 离线兜底的程序化 Pillow 脚本，用于生成 `2048×1024` 合成 360° 全景天空球（`python tools/generate_panoramas.py`）。
- `build_spatial_assets.py` — 纯 Python 标准库 OpenUSD `.usdz` 前景道具生成器（`status_pedestal.usdz`、`atelier_desk.usdz`、`mr_desk_badge.usdz`），并支持 `--fetch-polyhaven-cc0` 从 Poly Haven CC0 实拍等距全景母版（`lago_disola`、`rogland_clear_night`、`aft_lounge`、`shanghai_bund`）生成 `4096×2048` 无畸变 360° 全景图。

## 离线复现内置 OpenUSD 道具与 4K CC0 全景

运行 `python tools/build_spatial_assets.py --props-dir <临时目录>` 仅靠 Python 3.12+ 标准库即可逐字节复现 3 个 OpenUSD `.usdz` 前景道具。`apps/agent-workbench/app/src/main/assets/environments/` 下的 4 套 `4096×2048` 实拍无畸变 360° 全景图源自 **Poly Haven** CC0 公有领域资产（`lago_disola`、`rogland_clear_night`、`aft_lounge`、`shanghai_bund`），可由 `python tools/build_spatial_assets.py --fetch-polyhaven-cc0` 一键生成（`generate_panoramas.py` 保留作程序化离线兜底）。6 秒 `640×360` H.264 演示片（`demo_cinema.mp4`）可由 FFmpeg（`libx264` baseline + 220 Hz 测试音）复现。

## 可选的评审并读提示

在可信检出目录用 Python 3.12+ 运行 `python -I -B tools/review_pair_advisory.py INPUT.json`。先按[评审流程](../docs/pr-review.md)核实产物来源和 PR，再将完整未改的 `review.json` 对象放入 `review`，独立核验的提交 SHA 放入 `head`，差异右侧有效行按路径映射为整数数组放入 `anchors`。离线工具无法认证产物或检查实时 PR。它复用角色和发现校验，输出含从零开始的来源编号的本地 JSON，不写文件、不联网，不改变去重或审批结果。

默认请求为空。只有获得外发授权并手工脱敏后才把 `authorized` 和 `redacted` 都设为 true。以字符串形式的发现编号为 `summaries` 的键，每项用短句填写触发条件 `trigger`、受影响行为 `behavior` 和证据 `evidence`，禁止写入代码、原评论、标识符或补丁。仅比较同文件、触发文字一致且来源角色无交集的两项。每个角色最多六项，每批最多 36 对。发送前按请求编号查重，回放总是返回空请求列表。逐条核对后只向指定工具传入 `arguments`，回执原文、路径和请求编号留在本地。

加 `--receipts RECEIPTS.json` 回放同序数组。每项含带编号的原始 `request` 和 `reply`，后者含 `isError=false` 及 `structuredContent`（model、answer、p_yes、confidence、needs_review、cost_usd、elapsed_ms）。输入无效或批次不符退出 1。查看本地 `pairs`，仅在置信度至少 0.9 且未标记复核时，肯定概率达到 0.9 才提示并读 `read_together`，不高于 0.1 才提示分开看 `separate`。其余逐项复核。合成测试运行 `python -I -B tools/test_review_pair_advisory.py`。

## 离线检查

在[仓库根目录](../README.zh-CN.md)用 Python 3.12 或更高版本执行。第一条只读，第二条在自动清理的临时目录中测试正常链接、断链、大小写错误、缺失目录和损坏文档的恢复。两条命令都只用标准库。

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
```

检查器确认根目录的 README.md、LICENSE、[贡献指南](../CONTRIBUTING.md) 和三个目录的 README.md 存在。它按磁盘上的实际拼写检查 Markdown 链接和图片的相对路径，包括尚未提交的文件。以源文档所在目录为起点，用 `/` 分隔，不要越出仓库或使用本机盘符、`file:` 链接。提交前确认新增的目标文件也已纳入版本控制。

检查器还会验证[技能清单](../.harness/skills.json)和 [AGENTS.md](../AGENTS.md) 中指向它的链接。它核对 schema 1、四项技能名称、SHA-256 格式和指南及检查器路径，无需安装技能。通过检查不代表已核实外部技能目录内容或实际加载情况。

请使用单行行内链接或单行引用定义。空格可写成 `%20`，也可用尖括号包住路径。检查器跳过围栏代码块和简单的行内代码，忽略外部网址、查询参数和页内锚点。它不验证完整 Markdown 语法、HTML、引用标签配对或带嵌套括号的链接。扫描跳过符号链接、目录联接和 node_modules。隐藏目录中仅检查 `.github` 目录及根目录下的 `.harness/skills.json`。

## 排查问题

成功时检查器输出 `OK: layout and local Markdown paths`，退出码为 0。失败时退出码为 1。看到 `Missing file` 时检查目录和文件名。看到 `invalid local path` 时按文件名和行号核对目标、大小写和相对层级，修正后重跑。

文档使用 UTF-8 编码。遇到 `invalid UTF-8` 时，先保留本地修改，再对照完整副本检查报错文件是否被截断或使用了其他编码。修复后核对差异并重跑检查。检查器只报告错误，不会自动改写文件。
