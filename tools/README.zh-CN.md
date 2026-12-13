# 工具

[English](README.md) · 简体中文

这里放开发、调试和仓库维护工具。新增工具时说明运行环境、命令、输入输出、可能写入的文件和清理方法。面向用户的程序放在[应用目录](../apps/README.zh-CN.md)。

## 宿主机伴侣与实时 Agent 总线

- [companion_host](companion_host/README.zh-CN.md) — 本地 PC 伴侣服务，提供实时 JPEG 画面串流、归一化输入事件接收与实时 Agent 总线联调。
- `generate_panoramas.py` — 可复现的 Pillow 生成脚本，用于在 `apps/agent-workbench/app/src/main/assets/environments/` 生成 4 套 `2048×1024` 360° 等距柱状全景环境贴图（`python tools/generate_panoramas.py`）。

## 离线复现内置演示媒体

应用内置四张 2048×1024 全景图，以及一段带 220 Hz 测试音的 640×360 六秒视频。仅复验时需要 Python 3.12.10、Pillow 12.3.0（libjpeg-turbo 3.1.4.1）和 PATH 中的 FFmpeg 9.0 full build（libx264 core 165 r3223）。在仓库根目录运行下列 Python 代码。脚本在自动清理的临时目录生成文件，逐字节比对后应显示五行 OK。若有差异，请先核对编码器版本，保留原始资源。

```python
from pathlib import Path
from tempfile import TemporaryDirectory
import runpy
import subprocess

media = Path("apps/agent-workbench/app/src/main")
with TemporaryDirectory() as tmp:
    files = runpy.run_path("tools/generate_panoramas.py")["generate_all"](Path(tmp))
    clip = Path(tmp) / "demo_cinema.mp4"
    options = (
        "-nostdin -v error -f lavfi -i testsrc2=size=640x360:rate=24:duration=6 "
        "-f lavfi -i sine=frequency=220:sample_rate=44100:duration=6 "
        "-c:v libx264 -profile:v baseline -level 3.0 -crf 28 -threads:v 11 "
        "-pix_fmt yuv420p -c:a aac -b:a 64k -movflags +faststart"
    )
    subprocess.run(["ffmpeg", *options.split(), clip], check=True, timeout=30,
                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    for generated in [*files, clip]:
        folder = "res/raw" if generated == clip else "assets/environments"
        if generated.read_bytes() != (media / folder / generated.name).read_bytes():
            raise SystemExit(f"Mismatch: {generated.name}")
        print("OK", generated.name)
```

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
