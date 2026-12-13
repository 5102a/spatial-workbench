# 本地语音桥接服务（`tools/voice_bridge`）

[English](README.md) · 简体中文

仅监听本机回环（`127.0.0.1:18086`）的 OpenAI 兼容语音识别（`/v1/audio/transcriptions`）与语音合成（`/v1/audio/speech`）服务，为 Pico Space Pro（`apps/agent-workbench`）提供低延迟免触控口令唤醒与拟人化中文播报（绕过 PICO OS 6 固件中 Qualcomm QASR 空模型桩 `status -22` 限制）。

## 运行环境与依赖

- Python 3.12+，优先接入本机 GPU `Qwen3-ASR-1.7B`（`127.0.0.1:8010`，低延迟高准确中英双语识别）与 `Qwen3-TTS-12Hz-1.7B-CustomVoice`（`127.0.0.1:8012`，可爱少女声线 `vivian`），未启动时自动回退本机 `openai-whisper`（CUDA）与 Windows OneCore SAPI / `edge-tts`。
- 仅绑定 `127.0.0.1:18086`，不向局域网暴露明文端口；头显通过 `adb reverse tcp:18086 tcp:18086` 或 AetherDesk 端到端加密 QUIC 本地端口转发访问。

## 运行命令

拉取片上内置离线语音包（Sherpa-ONNX Android AAR + `silero_vad.onnx` + 阿里 FunASR `SenseVoiceSmall int8` + `Kokoro-82M v1.1-zh int8`）到 `apps/agent-workbench/app/` 下已忽略的目录，使 Pico Space Pro 彻底摆脱 PC 依赖，实现纯头显离线唤醒、识别、可爱少女播报与半全双工随时打断：

```sh
python tools/voice_bridge/fetch_ondevice_voice_models.py
```

可选本机 PC 回环语音桥（仅在使用 `OPENAI_API` 外部语音模式时需要）：

```sh
python tools/voice_bridge/server.py --port 18086 --model small --tts auto --qwen-tts-url http://127.0.0.1:8012/v1/audio/speech
```

离线纯标准库单测：

```sh
python -B tools/voice_bridge/test_server.py
```

## 写入文件与清理

- 不向仓库写入任何临时文件；仅从用户默认缓存（`~/.cache/whisper`）加载 Whisper 模型。按 `Ctrl+C` 或停止后台任务即可退出清理。
