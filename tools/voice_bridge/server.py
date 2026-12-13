#!/usr/bin/env python3
"""Local OpenAI-compatible Voice Bridge (Whisper CUDA STT + Qwen3-TTS / SAPI) for Pico Space Pro.

Binds strictly to 127.0.0.1 (loopback-only) so headsets connect securely over
ADB reverse (`adb reverse tcp:18086 tcp:18086`) or AetherDesk E2EE QUIC port
forwarding without exposing a LAN speech endpoint.

Endpoints:
  GET  /health                  -> {"ok": true, "stt": ..., "tts": ...}
  POST /v1/audio/transcriptions -> OpenAI Whisper-compatible multipart STT
  POST /v1/audio/speech         -> OpenAI TTS-compatible WAV/MP3 synthesis (Qwen3-TTS cute girl voice + fallback)
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import email.parser
import email.policy
import io
import json
import logging
import re
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

LOG = logging.getLogger("voice_bridge")

DEFAULT_QWEN_ASR_URL = "http://127.0.0.1:8010/v1/audio/transcriptions"
DEFAULT_QWEN_ASR_MODEL = "qwen3-asr-1.7b"
DEFAULT_QWEN_TTS_URL = "http://127.0.0.1:8012/v1/audio/speech"
DEFAULT_QWEN_TTS_VOICE = "vivian"
DEFAULT_CUTE_GIRL_STYLE_ZH = (
    "自然清晰、平稳亲切的标准普通话女声口播风格，咬字准确，语速适中，语气专业自然像真人助手对话，不做作不发嗲"
)
DEFAULT_CUTE_GIRL_STYLE_EN = (
    "Clear, calm, natural conversational female broadcast voice with crisp articulation and balanced pace"
)

# Common Whisper hallucinations emitted on near-silent clips.
SILENCE_HALLUCINATIONS = {
    "字幕由amara.org社区提供",
    "字幕由索兰娅提供",
    "谢谢观看",
    "感谢观看",
    "请不吝点赞订阅转发打赏支持明镜与点点栏目",
    "由amara.org社区提供的字幕",
    "thank you for watching",
    "thanks for watching",
    "you",
    ".",
    "。",
}


def decode_pcm16_wav_to_float32(wav_bytes: bytes) -> tuple[list[float], int]:
    """Decode a 16-bit PCM WAV byte buffer into normalized [-1.0, 1.0] mono float samples."""
    with wave.open(io.BytesIO(wav_bytes), "rb") as wf:
        channels = wf.getnchannels()
        sampwidth = wf.getsampwidth()
        framerate = wf.getframerate()
        nframes = wf.getnframes()
        if sampwidth != 2:
            raise ValueError(f"Unsupported WAV sample width: {sampwidth} bytes (expected 16-bit PCM)")
        if channels < 1:
            raise ValueError("Invalid WAV channel count")
        raw = wf.readframes(nframes)

    import array

    samples = array.array("h")
    samples.frombytes(raw)
    if sys.byteorder == "big":
        samples.byteswap()

    if channels == 1:
        mono = [s / 32768.0 for s in samples]
    else:
        mono = []
        for idx in range(0, len(samples), channels):
            frame_sum = 0
            for ch in range(channels):
                frame_sum += samples[idx + ch]
            mono.append((frame_sum / channels) / 32768.0)
    return mono, framerate


def parse_multipart_form(content_type: str, body: bytes) -> dict[str, bytes]:
    """Parse multipart/form-data using Python's stdlib email parser (Python 3.12+ safe)."""
    header_block = f"Content-Type: {content_type}\r\nMIME-Version: 1.0\r\n\r\n".encode("utf-8")
    msg = email.parser.BytesParser(policy=email.policy.default).parsebytes(header_block + body)
    fields: dict[str, bytes] = {}
    if not msg.is_multipart():
        return fields
    for part in msg.iter_parts():
        name = part.get_param("name", header="content-disposition")
        if not name:
            continue
        payload = part.get_payload(decode=True)
        if payload is not None:
            fields[str(name)] = payload
    return fields


def filter_whisper_hallucination(text: str) -> str:
    """Drop known Whisper silence hallucinations and excess whitespace."""
    cleaned = re.sub(r"\s+", " ", text).strip()
    if not cleaned:
        return ""
    norm = re.sub(r"[\s,，.。!！?？~～]+", "", cleaned).lower()
    if norm in SILENCE_HALLUCINATIONS:
        return ""
    if "字幕由" in norm and len(norm) <= 22:
        return ""
    return cleaned


def resolve_edge_voice(requested_voice: str, text: str) -> str:
    """Map OpenAI voice aliases (alloy/nova/...) to cute, lively natural Edge-TTS voices."""
    req = (requested_voice or "").strip()
    if req.endswith("Neural"):
        return req
    has_cjk = any("\u4e00" <= ch <= "\u9fff" for ch in text)
    if has_cjk:
        if req.lower() in ("onyx", "echo"):
            return "zh-CN-YunxiNeural"
        return "zh-CN-XiaoyiNeural"
    if req.lower() in ("onyx", "echo"):
        return "en-US-GuyNeural"
    return "en-US-AnaNeural"


def wrap_pcm16_as_wav(pcm_bytes: bytes, sample_rate: int = 22050, channels: int = 1) -> bytes:
    """Wrap raw 16-bit little-endian PCM bytes in a standard RIFF/WAV header."""
    if len(pcm_bytes) % 2:
        pcm_bytes = pcm_bytes[:-1]
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(channels)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm_bytes)
    return buf.getvalue()


def build_qwen3_tts_payload(
    text: str,
    voice: str = DEFAULT_QWEN_TTS_VOICE,
    style_zh: str = DEFAULT_CUTE_GIRL_STYLE_ZH,
    style_en: str = DEFAULT_CUTE_GIRL_STYLE_EN,
    model: str = "qwen3-tts-1.7b",
) -> dict[str, Any]:
    """Build an OpenAI-compatible vLLM-Omni Qwen3-TTS-12Hz-1.7B-CustomVoice request payload."""
    has_cjk = any("\u4e00" <= ch <= "\u9fff" for ch in text)
    clean_voice = (voice or DEFAULT_QWEN_TTS_VOICE).strip().lower()
    if clean_voice in ("", "alloy", "nova", "shimmer", "coral", "sage", "fable"):
        clean_voice = DEFAULT_QWEN_TTS_VOICE
    payload: dict[str, Any] = {
        "model": model,
        "input": text,
        "voice": clean_voice,
        "language": "Chinese" if has_cjk else "English",
        "response_format": "pcm",
        "stream": False,
    }
    style = style_zh.strip() if has_cjk else style_en.strip()
    if style:
        payload["instructions"] = style
    return payload


def normalize_qwen3_audio_to_wav(
    raw_bytes: bytes,
    content_type: str = "",
    sample_rate: int = 24000,
) -> bytes:
    """Normalize Qwen3-TTS output (raw PCM16, RIFF WAV, or SSE audio deltas) into RIFF/WAV."""
    if not raw_bytes:
        return b""
    if raw_bytes.startswith(b"RIFF"):
        return raw_bytes
    if "text/event-stream" in (content_type or "").lower() or raw_bytes.lstrip().startswith(b"data:"):
        pcm_chunks: list[bytes] = []
        for line in raw_bytes.decode("utf-8", errors="ignore").splitlines():
            if not line.startswith("data:"):
                continue
            item = line[5:].strip()
            if not item or item == "[DONE]":
                continue
            try:
                ev = json.loads(item)
            except Exception:
                continue
            b64 = ev.get("audio") or ""
            if b64:
                pcm_chunks.append(base64.b64decode(b64))
        pcm = b"".join(pcm_chunks)
        return wrap_pcm16_as_wav(pcm, sample_rate=sample_rate, channels=1) if pcm else b""
    return wrap_pcm16_as_wav(raw_bytes, sample_rate=sample_rate, channels=1)


def encode_multipart_wav_request(
    wav_bytes: bytes,
    model: str = DEFAULT_QWEN_ASR_MODEL,
    boundary: str = "----SpatialVoiceBridgeQwenAsr",
) -> tuple[bytes, str]:
    """Encode an OpenAI-compatible multipart/form-data payload for Qwen3-ASR /v1/audio/transcriptions."""
    parts = [
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="model"\r\n\r\n{model}\r\n'.encode("utf-8"),
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="temperature"\r\n\r\n0\r\n'.encode("utf-8"),
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="speech.wav"\r\n'
        f"Content-Type: audio/wav\r\n\r\n".encode("utf-8"),
        wav_bytes,
        f"\r\n--{boundary}--\r\n".encode("utf-8"),
    ]
    return b"".join(parts), f"multipart/form-data; boundary={boundary}"


class Qwen3LocalAsrClient:
    """Loopback HTTP client for local GPU Qwen3-ASR-1.7B (vLLM OpenAI /v1/audio/transcriptions)."""

    def __init__(
        self,
        asr_url: str = DEFAULT_QWEN_ASR_URL,
        model: str = DEFAULT_QWEN_ASR_MODEL,
        timeout_sec: float = 20.0,
    ) -> None:
        self.asr_url = asr_url.strip()
        self.model = model.strip() or DEFAULT_QWEN_ASR_MODEL
        self.timeout_sec = timeout_sec
        self._health_url = re.sub(r"/v1/audio/transcriptions/?$", "/health", self.asr_url)
        self._health_lock = threading.Lock()
        self._last_check_ts = 0.0
        self._last_healthy = False

    def is_healthy(self, force: bool = False) -> bool:
        if not self.asr_url:
            return False
        now = time.monotonic()
        with self._health_lock:
            if not force and (now - self._last_check_ts) < 10.0:
                return self._last_healthy
        ok = False
        try:
            req = urllib.request.Request(self._health_url, method="GET")
            with urllib.request.urlopen(req, timeout=1.2) as resp:
                ok = 200 <= resp.status < 300
        except Exception:
            ok = False
        with self._health_lock:
            self._last_check_ts = now
            self._last_healthy = ok
        return ok

    def transcribe_wav(self, wav_bytes: bytes) -> str:
        body, ctype = encode_multipart_wav_request(wav_bytes, model=self.model)
        req = urllib.request.Request(
            self.asr_url,
            data=body,
            headers={"Content-Type": ctype},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_sec) as resp:
                payload = json.loads(resp.read().decode("utf-8", errors="ignore"))
        except Exception:
            with self._health_lock:
                self._last_check_ts = time.monotonic()
                self._last_healthy = False
            raise
        with self._health_lock:
            self._last_check_ts = time.monotonic()
            self._last_healthy = True
        raw_text = str(payload.get("text") or "").strip()
        return filter_whisper_hallucination(raw_text)


class Qwen3LocalTtsClient:
    """Loopback HTTP client for local GPU Qwen3-TTS-12Hz-1.7B-CustomVoice (vLLM-Omni)."""

    def __init__(
        self,
        speech_url: str = DEFAULT_QWEN_TTS_URL,
        voice: str = DEFAULT_QWEN_TTS_VOICE,
        style_zh: str = DEFAULT_CUTE_GIRL_STYLE_ZH,
        style_en: str = DEFAULT_CUTE_GIRL_STYLE_EN,
        model: str = "qwen3-tts-1.7b",
        timeout_sec: float = 20.0,
    ) -> None:
        self.speech_url = speech_url.strip()
        self.voice = voice.strip() or DEFAULT_QWEN_TTS_VOICE
        self.style_zh = style_zh
        self.style_en = style_en
        self.model = model
        self.timeout_sec = timeout_sec
        self._health_url = re.sub(r"/v1/audio/speech/?$", "/health", self.speech_url)
        self._health_lock = threading.Lock()
        self._last_check_ts = 0.0
        self._last_healthy = False

    def is_healthy(self, force: bool = False) -> bool:
        if not self.speech_url:
            return False
        now = time.monotonic()
        with self._health_lock:
            if not force and (now - self._last_check_ts) < 10.0:
                return self._last_healthy
        ok = False
        try:
            req = urllib.request.Request(self._health_url, method="GET")
            with urllib.request.urlopen(req, timeout=1.2) as resp:
                ok = 200 <= resp.status < 300
        except Exception:
            ok = False
        with self._health_lock:
            self._last_check_ts = now
            self._last_healthy = ok
        return ok

    def synthesize_wav(self, text: str, requested_voice: str = "") -> bytes:
        payload = build_qwen3_tts_payload(
            text=text,
            voice=requested_voice or self.voice,
            style_zh=self.style_zh,
            style_en=self.style_en,
            model=self.model,
        )
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        req = urllib.request.Request(
            self.speech_url,
            data=body,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_sec) as resp:
                raw = resp.read()
                ctype = resp.headers.get("Content-Type", "")
        except Exception:
            with self._health_lock:
                self._last_check_ts = time.monotonic()
                self._last_healthy = False
            raise
        wav = normalize_qwen3_audio_to_wav(raw, content_type=ctype, sample_rate=24000)
        if not wav:
            raise RuntimeError("Qwen3-TTS returned empty audio payload")
        with self._health_lock:
            self._last_check_ts = time.monotonic()
            self._last_healthy = True
        return wav


class PersistentWindowsSapiTts:
    """Zero-popup persistent OneCore/SAPI synthesizer preferring Microsoft Yaoyao (cute young zh-CN)."""

    _WORKER_SCRIPT = r"""
$utf8 = [System.Text.Encoding]::UTF8
[Console]::InputEncoding = $utf8
[Console]::OutputEncoding = $utf8
$sp = New-Object -ComObject SAPI.SpVoice
$yaoyao = $null
$huihui = $null
$enVoice = $null
try {
    $cat = New-Object -ComObject SAPI.SpObjectTokenCategory
    $cat.SetId('HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Speech_OneCore\Voices', $false)
    $tokens = $cat.EnumerateTokens()
    for ($i = 0; $i -lt $tokens.Count; $i++) {
        $t = $tokens.Item($i)
        if ($t.Id -like '*Yaoyao*') { $yaoyao = $t }
        elseif ($t.Id -like '*Huihui*') { $huihui = $t }
    }
} catch {}
try {
    $stdTokens = $sp.GetVoices()
    for ($i = 0; $i -lt $stdTokens.Count; $i++) {
        $t = $stdTokens.Item($i)
        if ($null -eq $huihui -and $t.Id -like '*ZH-CN*') { $huihui = $t }
        if ($null -eq $enVoice -and $t.Id -like '*EN-US*') { $enVoice = $t }
    }
} catch {}
$zhVoice = if ($null -ne $yaoyao) { $yaoyao } else { $huihui }
$zhName = if ($null -ne $zhVoice) { $zhVoice.GetDescription() } else { 'default' }
[Console]::Out.WriteLine("READY:" + $zhName)
[Console]::Out.Flush()
while ($true) {
    $line = [Console]::In.ReadLine()
    if ($null -eq $line) { break }
    if ($line.Trim().Length -eq 0) { continue }
    try {
        $req = $line | ConvertFrom-Json
        $text = [string]$req.text
        $lang = [string]$req.lang
        if ($lang -eq "en" -and $null -ne $enVoice) {
            $sp.Voice = $enVoice
        } elseif ($null -ne $zhVoice) {
            $sp.Voice = $zhVoice
        }
        $escaped = [System.Security.SecurityElement]::Escape($text)
        $ssml = '<pitch absmiddle="2"/><rate absspeed="1"/>' + $escaped
        $ms = New-Object -ComObject SAPI.SpMemoryStream
        $fmt = New-Object -ComObject SAPI.SpAudioFormat
        $fmt.Type = 22
        $ms.Format = $fmt
        $sp.AudioOutputStream = $ms
        $sp.Speak($ssml, 8) | Out-Null
        $pcm = [byte[]]$ms.GetData()
        $b64 = [Convert]::ToBase64String($pcm)
        [Console]::Out.WriteLine("OK:" + $b64)
        [Console]::Out.Flush()
    } catch {
        [Console]::Out.WriteLine("ERR:" + $_.Exception.Message.Replace("`n", " "))
        [Console]::Out.Flush()
    }
}
"""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._proc: subprocess.Popen[str] | None = None
        self.available = False
        self.voice_label = "sapi"
        if sys.platform == "win32":
            self._start_locked()

    def _start_locked(self) -> None:
        self._close_locked()
        encoded = base64.b64encode(self._WORKER_SCRIPT.encode("utf-16le")).decode("ascii")
        try:
            proc = subprocess.Popen(
                [
                    "powershell.exe",
                    "-NoProfile",
                    "-NonInteractive",
                    "-WindowStyle",
                    "Hidden",
                    "-EncodedCommand",
                    encoded,
                ],
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                text=True,
                encoding="utf-8",
                errors="replace",
                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000),
            )
            ready = proc.stdout.readline().strip() if proc.stdout else ""
            if ready.startswith("READY"):
                self._proc = proc
                self.available = True
                self.voice_label = ready.split(":", 1)[1].strip() if ":" in ready else "sapi"
                LOG.info("Initialized persistent offline Windows OneCore/SAPI TTS worker (%s)", self.voice_label)
            else:
                LOG.warning("Windows SAPI TTS worker failed to become ready (got=%r)", ready)
                proc.kill()
        except Exception as exc:
            LOG.warning("Windows SAPI TTS unavailable: %s", exc)
            self.available = False

    def _close_locked(self) -> None:
        if self._proc is not None:
            try:
                self._proc.kill()
            except Exception:
                pass
            self._proc = None

    def synthesize_wav(self, text: str) -> bytes:
        has_cjk = any("\u4e00" <= ch <= "\u9fff" for ch in text)
        lang = "zh" if has_cjk else "en"
        payload = json.dumps({"text": text, "lang": lang}, ensure_ascii=False)
        with self._lock:
            if self._proc is None or self._proc.poll() is not None:
                self._start_locked()
            if self._proc is None or self._proc.stdin is None or self._proc.stdout is None:
                raise RuntimeError("Windows SAPI TTS worker unavailable")
            try:
                self._proc.stdin.write(payload + "\n")
                self._proc.stdin.flush()
                resp = self._proc.stdout.readline().strip()
            except Exception as exc:
                self._close_locked()
                raise RuntimeError(f"SAPI TTS worker I/O failed: {exc}") from exc
            if not resp:
                self._close_locked()
                raise RuntimeError("SAPI TTS worker exited unexpectedly (EOF)")
            if resp.startswith("OK:"):
                pcm_bytes = base64.b64decode(resp[3:])
                return wrap_pcm16_as_wav(pcm_bytes, sample_rate=22050, channels=1)
            raise RuntimeError(f"SAPI TTS synthesis failed: {resp[:160]}")

    def close(self) -> None:
        with self._lock:
            self._close_locked()


class VoiceEngineRuntime:
    """Thread-safe holder around RTX GPU Qwen3-ASR / Whisper STT and Qwen3-TTS / SAPI / Edge TTS."""

    def __init__(
        self,
        model_name: str = "small",
        device: str = "auto",
        stt_backend: str = "auto",
        tts_backend: str = "auto",
        qwen_asr_url: str = DEFAULT_QWEN_ASR_URL,
        qwen_tts_url: str = DEFAULT_QWEN_TTS_URL,
        qwen_voice: str = DEFAULT_QWEN_TTS_VOICE,
        qwen_style_zh: str = DEFAULT_CUTE_GIRL_STYLE_ZH,
    ) -> None:
        self.model_name = model_name
        self.device = device
        self.stt_backend = stt_backend
        self.tts_backend = tts_backend
        self.qwen_asr_url = qwen_asr_url
        self.qwen_tts_url = qwen_tts_url
        self.qwen_voice = qwen_voice
        self.qwen_style_zh = qwen_style_zh
        self._whisper_lock = threading.Lock()
        self._model: Any = None
        self._resolved_device: str = "cpu"
        self._edge_tts_available = False
        self._sapi_tts: PersistentWindowsSapiTts | None = None
        self._qwen_asr: Qwen3LocalAsrClient | None = None
        self._qwen_tts: Qwen3LocalTtsClient | None = None
        self._init_backends()

    def _ensure_whisper_loaded(self) -> None:
        if self._model is not None:
            return
        with self._whisper_lock:
            if self._model is not None:
                return
            import torch
            import whisper

            if self.device == "auto":
                self._resolved_device = "cuda" if torch.cuda.is_available() else "cpu"
            else:
                self._resolved_device = self.device
            t0 = time.perf_counter()
            self._model = whisper.load_model(self.model_name, device=self._resolved_device)
            LOG.info(
                "Loaded Whisper fallback model=%s device=%s in %.2fs",
                self.model_name,
                self._resolved_device,
                time.perf_counter() - t0,
            )

    def _init_backends(self) -> None:
        if self.stt_backend in ("auto", "qwen3") and self.qwen_asr_url:
            self._qwen_asr = Qwen3LocalAsrClient(asr_url=self.qwen_asr_url)
            if self._qwen_asr.is_healthy(force=True):
                LOG.info("Connected to local neural Qwen3-ASR (%s)", self.qwen_asr_url)
            else:
                LOG.info("Qwen3-ASR (%s) not ready yet; will auto-activate once healthy", self.qwen_asr_url)

        if self.stt_backend == "whisper" or (self._qwen_asr is None) or (
            self.stt_backend == "auto" and not self._qwen_asr.is_healthy()
        ):
            try:
                self._ensure_whisper_loaded()
            except Exception as exc:
                LOG.warning("Whisper fallback unavailable during startup: %s", exc)

        if self.tts_backend in ("auto", "qwen3") and self.qwen_tts_url:
            self._qwen_tts = Qwen3LocalTtsClient(
                speech_url=self.qwen_tts_url,
                voice=self.qwen_voice,
                style_zh=self.qwen_style_zh,
            )
            if self._qwen_tts.is_healthy(force=True):
                LOG.info("Connected to local neural Qwen3-TTS (%s, voice=%s)", self.qwen_tts_url, self.qwen_voice)
            else:
                LOG.info("Qwen3-TTS (%s) not ready yet; will auto-activate once healthy", self.qwen_tts_url)

        if sys.platform == "win32" and self.tts_backend in ("auto", "qwen3", "sapi"):
            self._sapi_tts = PersistentWindowsSapiTts()

        try:
            import importlib.util

            self._edge_tts_available = importlib.util.find_spec("edge_tts") is not None
        except Exception:
            self._edge_tts_available = False

    def health_payload(self) -> dict[str, Any]:
        stt_name = "unavailable"
        if self._qwen_asr and self._qwen_asr.is_healthy():
            stt_name = "qwen3-asr-1.7b"
        elif self._model is not None:
            stt_name = f"whisper:{self.model_name}:{self._resolved_device}"

        tts_name = "unavailable"
        if self._qwen_tts and self._qwen_tts.is_healthy():
            tts_name = f"qwen3-tts-1.7b:{self.qwen_voice}"
        elif self._sapi_tts and self._sapi_tts.available:
            tts_name = "windows-sapi-offline"
        elif self._edge_tts_available:
            tts_name = "edge-tts"
        return {
            "ok": True,
            "stt": stt_name,
            "tts": tts_name,
        }

    def transcribe_wav(self, wav_bytes: bytes, language: str | None, prompt: str | None) -> str:
        # 1. Prefer local RTX GPU Qwen3-ASR-1.7B (~100ms, flagship ZH+EN accuracy, zero hallucination).
        if self.stt_backend in ("auto", "qwen3") and self._qwen_asr and self._qwen_asr.is_healthy():
            t0 = time.perf_counter()
            try:
                text = self._qwen_asr.transcribe_wav(wav_bytes)
                LOG.info("STT(qwen3-asr) %.0fms -> %r", (time.perf_counter() - t0) * 1000.0, text)
                return text
            except Exception as exc:
                LOG.warning("Qwen3-ASR failed, falling back to Whisper: %s", exc)
                if self.stt_backend == "qwen3":
                    raise

        # 2. Fallback to local Whisper CUDA/CPU.
        self._ensure_whisper_loaded()
        import numpy as np

        mono_list, sample_rate = decode_pcm16_wav_to_float32(wav_bytes)
        if not mono_list:
            return ""
        audio = np.asarray(mono_list, dtype=np.float32)
        if sample_rate != 16000 and sample_rate > 0:
            target_len = max(1, int(round(len(audio) * 16000.0 / sample_rate)))
            x_old = np.linspace(0.0, 1.0, num=len(audio), endpoint=False)
            x_new = np.linspace(0.0, 1.0, num=target_len, endpoint=False)
            audio = np.interp(x_new, x_old, audio).astype(np.float32)

        options: dict[str, Any] = {
            "fp16": self._resolved_device == "cuda",
            "condition_on_previous_text": False,
            "no_speech_threshold": 0.65,
            "temperature": 0.0,
            "beam_size": 1,
            "best_of": 1,
        }
        if language:
            lang = language.split("-")[0].strip().lower()
            if lang in ("zh", "en"):
                options["language"] = lang
        if prompt and prompt.strip():
            options["initial_prompt"] = prompt.strip()[:220]

        t0 = time.perf_counter()
        with self._whisper_lock:
            result = self._model.transcribe(audio, **options)
        raw_text = str(result.get("text") or "")
        cleaned = filter_whisper_hallucination(raw_text)
        LOG.info(
            "STT %.0fms (%.2fs audio, lang=%s) -> %r",
            (time.perf_counter() - t0) * 1000.0,
            len(audio) / 16000.0,
            options.get("language", "auto"),
            cleaned,
        )
        return cleaned

    def synthesize_audio(self, text: str, requested_voice: str) -> tuple[bytes, str]:
        # 1. Prefer local GPU neural Qwen3-TTS-12Hz-1.7B-CustomVoice (cute young girl voice) when live.
        if self.tts_backend in ("auto", "qwen3") and self._qwen_tts and self._qwen_tts.is_healthy():
            t0 = time.perf_counter()
            effective_voice = (requested_voice or "").strip() or self.qwen_voice
            try:
                wav = self._qwen_tts.synthesize_wav(text, requested_voice=effective_voice)
                LOG.info(
                    "TTS(qwen3:%s) %.0fms chars=%d bytes=%d",
                    effective_voice,
                    (time.perf_counter() - t0) * 1000.0,
                    len(text),
                    len(wav),
                )
                return wav, "audio/wav"
            except Exception as exc:
                LOG.warning("Qwen3-TTS synthesis failed, falling back to local SAPI: %s", exc)
                if self.tts_backend == "qwen3" and (not self._sapi_tts or not self._sapi_tts.available):
                    raise

        # 2. Instant offline Windows OneCore/SAPI fallback (~60ms, zero network / zero 403).
        if self.tts_backend in ("auto", "qwen3", "sapi") and self._sapi_tts and self._sapi_tts.available:
            t0 = time.perf_counter()
            wav = self._sapi_tts.synthesize_wav(text)
            LOG.info("TTS(sapi) %.0fms chars=%d bytes=%d", (time.perf_counter() - t0) * 1000.0, len(text), len(wav))
            return wav, "audio/wav"

        if not self._edge_tts_available:
            raise RuntimeError("No TTS backend available")
        import edge_tts

        voice = resolve_edge_voice(requested_voice, text)

        async def _synth() -> bytes:
            comm = edge_tts.Communicate(text=text, voice=voice, rate="+6%")
            chunks: list[bytes] = []
            async for chunk in comm.stream():
                if chunk.get("type") == "audio":
                    data = chunk.get("data")
                    if isinstance(data, (bytes, bytearray)):
                        chunks.append(bytes(data))
            return b"".join(chunks)

        t0 = time.perf_counter()
        mp3 = asyncio.run(_synth())
        LOG.info("TTS(edge) %.0fms voice=%s chars=%d bytes=%d", (time.perf_counter() - t0) * 1000.0, voice, len(text), len(mp3))
        return mp3, "audio/mpeg"

    def close(self) -> None:
        if self._sapi_tts is not None:
            self._sapi_tts.close()


def make_handler(runtime: VoiceEngineRuntime) -> type[BaseHTTPRequestHandler]:
    class VoiceBridgeHandler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt: str, *args: Any) -> None:
            LOG.debug("HTTP %s - " + fmt, self.address_string(), *args)

        def _send_bytes(self, status: int, content_type: str, data: bytes) -> None:
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(data)

        def _send_json(self, status: int, obj: dict[str, Any]) -> None:
            data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self._send_bytes(status, "application/json; charset=utf-8", data)

        def _handle_get(self) -> None:
            if self.path.rstrip("/") in ("", "/health", "/v1/health"):
                self._send_json(200, runtime.health_payload())
                return
            self._send_json(404, {"error": {"message": f"Unknown path {self.path}"}})

        def _handle_post(self) -> None:
            try:
                content_length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                self._send_json(400, {"error": {"message": "Invalid Content-Length"}})
                return
            if content_length <= 0 or content_length > 25 * 1024 * 1024:
                self._send_json(413, {"error": {"message": "Payload empty or exceeds 25MB limit"}})
                return

            body = self.rfile.read(content_length)
            path = self.path.split("?")[0].rstrip("/")

            if path in ("/v1/audio/transcriptions", "/audio/transcriptions"):
                ctype = self.headers.get("Content-Type", "")
                try:
                    fields = parse_multipart_form(ctype, body)
                    wav_bytes = fields.get("file")
                    if not wav_bytes:
                        self._send_json(400, {"error": {"message": "Missing multipart 'file' WAV payload"}})
                        return
                    lang = fields.get("language", b"").decode("utf-8", errors="ignore").strip() or None
                    prompt = fields.get("prompt", b"").decode("utf-8", errors="ignore").strip() or None
                    text = runtime.transcribe_wav(wav_bytes, language=lang, prompt=prompt)
                    self._send_json(200, {"text": text})
                except Exception as exc:
                    LOG.warning("STT error: %s", exc)
                    self._send_json(500, {"error": {"message": str(exc)}})
                return

            if path in ("/v1/audio/speech", "/audio/speech"):
                try:
                    req_obj = json.loads(body.decode("utf-8"))
                    text = str(req_obj.get("input") or "").strip()
                    voice = str(req_obj.get("voice") or "")
                    if not text:
                        self._send_json(400, {"error": {"message": "Missing 'input' text"}})
                        return
                    audio_bytes, mime = runtime.synthesize_audio(text, voice)
                    if not audio_bytes:
                        self._send_json(503, {"error": {"message": "Empty TTS output"}})
                        return
                    self._send_bytes(200, mime, audio_bytes)
                except Exception as exc:
                    LOG.warning("TTS error: %s", exc)
                    self._send_json(503, {"error": {"message": str(exc)}})
                return

            self._send_json(404, {"error": {"message": f"Unknown endpoint {path}"}})

        do_GET = _handle_get
        do_POST = _handle_post

    return VoiceBridgeHandler


def main() -> int:
    parser = argparse.ArgumentParser(description="Local OpenAI-compatible Voice Bridge for Pico Space Pro")
    parser.add_argument("--host", default="127.0.0.1", help="Bind address (default loopback 127.0.0.1)")
    parser.add_argument("--port", type=int, default=18086, help="Listen port (default 18086)")
    parser.add_argument("--model", default="small", help="Whisper model size (tiny/base/small/medium)")
    parser.add_argument("--device", default="auto", help="Compute device (auto/cuda/cpu)")
    parser.add_argument("--stt", default="auto", choices=["auto", "qwen3", "whisper"], help="STT backend")
    parser.add_argument("--qwen-asr-url", default=DEFAULT_QWEN_ASR_URL, help="Local Qwen3-ASR /v1/audio/transcriptions URL")
    parser.add_argument("--tts", default="auto", choices=["auto", "qwen3", "sapi", "edge"], help="TTS backend")
    parser.add_argument("--qwen-tts-url", default=DEFAULT_QWEN_TTS_URL, help="Local Qwen3-TTS /v1/audio/speech URL")
    parser.add_argument("--qwen-voice", default=DEFAULT_QWEN_TTS_VOICE, help="Qwen3-TTS speaker voice (default vivian)")
    parser.add_argument("--qwen-style", default=DEFAULT_CUTE_GIRL_STYLE_ZH, help="Qwen3-TTS Chinese style instruction")
    args = parser.parse_args()

    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
    )

    runtime = VoiceEngineRuntime(
        model_name=args.model,
        device=args.device,
        stt_backend=args.stt,
        tts_backend=args.tts,
        qwen_asr_url=args.qwen_asr_url,
        qwen_tts_url=args.qwen_tts_url,
        qwen_voice=args.qwen_voice,
        qwen_style_zh=args.qwen_style,
    )
    server = ThreadingHTTPServer((args.host, args.port), make_handler(runtime))
    LOG.info("Voice Bridge listening on http://%s:%d/v1 (Ctrl+C to stop)", args.host, args.port)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        LOG.info("Shutting down Voice Bridge")
    finally:
        server.server_close()
        runtime.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
