# PC 伴侣服务与实时 Agent 总线

[English](README.md) · 简体中文

面向 Windows / macOS / Linux 宿主机的本地伴侣 HTTP 服务，通过局域网或 Android 模拟器回环地址（`http://10.0.2.2:8765`）为 [apps/agent-workbench](../../apps/agent-workbench/README.zh-CN.md) 提供实时画面帧流、统一键鼠输入桥接收端与实时 AI Agent 总线。

## 运行环境与命令

需要 Python 3.12+（仅依赖标准库；安装 `Pillow` 时支持实时桌面抓取与动态 HUD 画面帧）。不向磁盘写入文件。

```sh
python tools/companion_host/server.py --host 127.0.0.1 --port 8765 --input-mode dry-run --frame-mode synthetic
```

- `--input-mode native` 在 Windows 上通过 `user32.SendInput` 执行真实鼠标注入（默认安全 `dry-run` 模式）。
- `--frame-mode desktop` 使用 `PIL.ImageGrab` 实时抓取宿主机桌面帧（默认隐私安全的 `synthetic` 动态遥测画布）。
- 按 `Ctrl+C` 停止进程，无残留临时文件。

## 单元测试

```sh
python -B -m unittest discover -s tools/companion_host -p "test_*.py"
```
