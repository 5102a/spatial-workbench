# Local Voice Bridge (`tools/voice_bridge`)

English · [简体中文](README.zh-CN.md)

Loopback-only (`127.0.0.1:18086`) OpenAI-compatible Speech-to-Text (`/v1/audio/transcriptions`) and Text-to-Speech (`/v1/audio/speech`) bridge for Pico Space Pro (`apps/agent-workbench`), working around PICO OS 6's empty Qualcomm QASR DSP stub (`status -22`).

## Runtime & Dependencies

- Python 3.12+ with optional local GPU `Qwen3-ASR-1.7B` (`127.0.0.1:8010`, flagship low-latency ZH+EN STT) + `Qwen3-TTS-12Hz-1.7B-CustomVoice` (`127.0.0.1:8012`, cute young girl voice `vivian`), with automatic fallback to `openai-whisper` (`torch` CUDA) and Windows OneCore SAPI / `edge-tts`.
- Binds strictly to `127.0.0.1:18086` (never exposed directly to LAN). Reached from Pico Space Pro via `adb reverse tcp:18086 tcp:18086` or AetherDesk E2EE QUIC local port forwarding.

## Commands

Fetch embedded on-device Sherpa-ONNX Android AAR + offline ZH/EN models (`silero_vad.onnx`, Alibaba FunASR `SenseVoiceSmall int8`, `Kokoro-82M v1.1-zh int8`) into gitignored paths under `apps/agent-workbench/app/` so Pico Space Pro runs 100% standalone offline voice STT/TTS + duplex barge-in with zero PC dependency:

```sh
python tools/voice_bridge/fetch_ondevice_voice_models.py
```

Optional PC loopback voice bridge (only needed when using `OPENAI_API` voice mode):

```sh
python tools/voice_bridge/server.py --port 18086 --model small --tts auto --qwen-tts-url http://127.0.0.1:8012/v1/audio/speech
```

Offline stdlib unit tests:

```sh
python -B tools/voice_bridge/test_server.py
```

## Files Written & Cleanup

- Writes no project files; reads Whisper weights from the user's standard cache (`~/.cache/whisper`). Stop the process with `Ctrl+C` or terminate the background task.
