# PC Companion Host & Live Agent Bus

English · [简体中文](README.zh-CN.md)

Local companion HTTP service that bridges a Windows/macOS/Linux host with [apps/agent-workbench](../../apps/agent-workbench/README.md) over LAN or the Android Emulator loopback (`http://10.0.2.2:8765`).

## Runtime and Commands

Requires Python 3.12+ (standard library only; optional `Pillow` enables live desktop/HUD JPEG rendering). Writes no files to disk.

```sh
python tools/companion_host/server.py --host 127.0.0.1 --port 8765 --input-mode dry-run --frame-mode synthetic
```

- `--input-mode native` enables Windows pointer movement and clicks via Win32 (defaults to safe `dry-run`).
- `--frame-mode desktop` captures live desktop frames via `PIL.ImageGrab` (defaults to privacy-safe `synthetic` telemetry HUD).
- Stop with `Ctrl+C`; no temporary files require cleanup.

Native input and desktop frames require a loopback listener. For a LAN listener keep both defaults. Restrict access to trusted clients because the companion has no authentication.

## Tests

```sh
python -B -m unittest discover -s tools/companion_host -p "test_*.py"
```
