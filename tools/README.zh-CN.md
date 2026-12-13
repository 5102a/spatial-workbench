# 工具

[English](README.md) · 简体中文

这里放开发、调试和仓库维护工具。新增工具时说明运行环境、命令、输入输出、可能写入的文件和清理方法。面向用户的程序放在[应用目录](../apps/README.zh-CN.md)。

## 宿主机伴侣与实时 Agent 总线

- [companion_host](companion_host/README.zh-CN.md) — 本地 PC 伴侣服务，提供实时 JPEG 画面串流、归一化输入事件接收与实时 Agent 总线联调。
- `generate_panoramas.py` — 离线兜底的程序化 Pillow 脚本，用于生成 `2048×1024` 合成 360° 全景天空球（`python tools/generate_panoramas.py`）。
- `build_spatial_assets.py` — 纯 Python 标准库 OpenUSD `.usdz` 前景道具生成器（`status_pedestal.usdz`、`atelier_desk.usdz`、`mr_desk_badge.usdz`），并保留可选 `--fetch-polyhaven-cc0` 本地全景生成能力。在 PICO OS 6 真机运行时，`agent-workbench` 直接复用系统原生 360° 环境（`com.picoxr.systemenv`）与 MR 实景透视，避免打包大体积壁纸导致 APK 膨胀。
- `pair_aetherdesk_pico.py` — 纯 Python 标准库 ADB 配对辅助脚本，读取 `aether-host --print-addr-file` 输出并将设备本地 `aether_autopair.json` 推送至头显应用外部目录，使 `StreamSurfaceWindow` 打开时自动连接已配对的本机 PC，同时不在 Git 仓库中硬编码任何主机 ID 或局域网 IP。

## 离线复现内置 OpenUSD 道具

运行 `python tools/build_spatial_assets.py --props-dir <临时目录>` 仅靠 Python 3.12+ 标准库即可逐字节复现 3 个 OpenUSD `.usdz` 前景道具。运行态 360° 空间环境直接复用 PICO OS 6 原生系统环境（`com.picoxr.systemenv`）与 MR 实景透视，不再在 APK 内打包大体积壁纸贴图（如需本地测试离线全景，仍可按需运行 `build_spatial_assets.py --fetch-polyhaven-cc0` 或 `generate_panoramas.py`）。6 秒 `640×360` H.264 演示片（`demo_cinema.mp4`）可由 FFmpeg（`libx264` baseline + 220 Hz 测试音）复现。

## 离线检查

在[仓库根目录](../README.zh-CN.md)用 Python 3.12 或更高版本执行。第一条只读，第二条在自动清理的临时目录中测试正常链接、断链、大小写错误、缺失目录和损坏文档的恢复。两条命令都只用标准库。

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
```

检查器确认根目录的 README.md、LICENSE、[贡献指南](../CONTRIBUTING.md) 和三个目录的 README.md 存在。它按磁盘上的实际拼写检查 Markdown 链接和图片的相对路径，包括尚未提交的文件。以源文档所在目录为起点，用 `/` 分隔，不要越出仓库或使用本机盘符、`file:` 链接。提交前确认新增的目标文件也已纳入版本控制。

请使用单行行内链接或单行引用定义。空格可写成 `%20`，也可用尖括号包住路径。检查器跳过围栏代码块和简单的行内代码，忽略外部网址、查询参数和页内锚点。它不验证完整 Markdown 语法、HTML、引用标签配对或带嵌套括号的链接。扫描跳过符号链接、目录联接、node_modules 和除 .github 外的隐藏目录。

## 排查问题

成功时检查器输出 `OK: layout and local Markdown paths`，退出码为 0。失败时退出码为 1。看到 `Missing file` 时检查目录和文件名。看到 `invalid local path` 时按文件名和行号核对目标、大小写和相对层级，修正后重跑。

文档使用 UTF-8 编码。遇到 `invalid UTF-8` 时，先保留本地修改，再对照完整副本检查报错文件是否被截断或使用了其他编码。修复后核对差异并重跑检查。检查器只报告错误，不会自动改写文件。
