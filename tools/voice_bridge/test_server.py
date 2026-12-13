#!/usr/bin/env python3
"""Offline stdlib-only unit tests for tools/voice_bridge/server.py."""

from __future__ import annotations

import io
import struct
import sys
import unittest
import wave
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import server


def _make_wav_bytes(samples: list[int], sample_rate: int = 16000, channels: int = 1) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(channels)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(struct.pack(f"<{len(samples)}h", *samples))
    return buf.getvalue()


class VoiceBridgeUnitTests(unittest.TestCase):
    def test_decode_pcm16_wav_mono_and_stereo(self) -> None:
        wav_mono = _make_wav_bytes([0, 16384, -16384, 32767], sample_rate=16000, channels=1)
        mono, sr = server.decode_pcm16_wav_to_float32(wav_mono)
        self.assertEqual(sr, 16000)
        self.assertEqual(len(mono), 4)
        self.assertAlmostEqual(mono[1], 0.5, places=3)
        self.assertAlmostEqual(mono[2], -0.5, places=3)

        wav_stereo = _make_wav_bytes([16384, 0, -16384, -16384], sample_rate=16000, channels=2)
        downmixed, _ = server.decode_pcm16_wav_to_float32(wav_stereo)
        self.assertEqual(len(downmixed), 2)
        self.assertAlmostEqual(downmixed[0], 0.25, places=3)
        self.assertAlmostEqual(downmixed[1], -0.5, places=3)

    def test_parse_multipart_form_extracts_file_and_metadata(self) -> None:
        boundary = "----TestBoundary123"
        wav = _make_wav_bytes([100, -100])
        body = (
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="language"\r\n\r\nzh\r\n'
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="prompt"\r\n\r\n你好星澜\r\n'
            f"--{boundary}\r\n"
            f'Content-Disposition: form-data; name="file"; filename="voice.wav"\r\n'
            f"Content-Type: audio/wav\r\n\r\n"
        ).encode("utf-8") + wav + f"\r\n--{boundary}--\r\n".encode("utf-8")

        fields = server.parse_multipart_form(f"multipart/form-data; boundary={boundary}", body)
        self.assertEqual(fields["language"].decode("utf-8"), "zh")
        self.assertEqual(fields["prompt"].decode("utf-8"), "你好星澜")
        self.assertEqual(fields["file"], wav)

    def test_hallucination_filter_and_voice_mapping(self) -> None:
        self.assertEqual(server.filter_whisper_hallucination("谢谢观看。"), "")
        self.assertEqual(server.filter_whisper_hallucination("字幕由Amara.org社区提供"), "")
        self.assertEqual(server.filter_whisper_hallucination("  你好星澜，切到巨幕影院  "), "你好星澜，切到巨幕影院")

        self.assertEqual(server.resolve_edge_voice("alloy", "我在，请说。"), "zh-CN-XiaoyiNeural")
        self.assertEqual(server.resolve_edge_voice("alloy", "I am listening."), "en-US-AnaNeural")
        self.assertEqual(server.resolve_edge_voice("zh-CN-XiaoyiNeural", "测试"), "zh-CN-XiaoyiNeural")
        wav = server.wrap_pcm16_as_wav(b"\x00\x00\x01\x00", sample_rate=22050, channels=1)
        self.assertTrue(wav.startswith(b"RIFF"))

    def test_qwen3_tts_payload_and_audio_normalization(self) -> None:
        zh_payload = server.build_qwen3_tts_payload("好嘞，已经帮你切到巨幕影院啦。", voice="alloy")
        self.assertEqual(zh_payload["model"], "qwen3-tts-1.7b")
        self.assertEqual(zh_payload["voice"], "vivian")
        self.assertEqual(zh_payload["language"], "Chinese")
        self.assertEqual(zh_payload["response_format"], "pcm")
        self.assertFalse(zh_payload["stream"])
        self.assertIn("口播", zh_payload["instructions"])

        en_payload = server.build_qwen3_tts_payload("Switched to Cinema Theater.", voice="serena")
        self.assertEqual(en_payload["voice"], "serena")
        self.assertEqual(en_payload["language"], "English")
        self.assertIn("broadcast", en_payload["instructions"].lower())

        pcm_wav = server.normalize_qwen3_audio_to_wav(b"\x01\x00\x02\x00", content_type="audio/pcm")
        self.assertTrue(pcm_wav.startswith(b"RIFF"))
        samples, sr = server.decode_pcm16_wav_to_float32(pcm_wav)
        self.assertEqual(sr, 24000)
        self.assertEqual(len(samples), 2)

        sse_body = b'event: speech.audio.delta\ndata: {"audio": "AQACAA=="}\n\ndata: [DONE]\n'
        sse_wav = server.normalize_qwen3_audio_to_wav(sse_body, content_type="text/event-stream")
        self.assertTrue(sse_wav.startswith(b"RIFF"))
        self.assertEqual(server.normalize_qwen3_audio_to_wav(pcm_wav, content_type="audio/wav"), pcm_wav)

        mp_body, mp_ctype = server.encode_multipart_wav_request(pcm_wav, model="qwen3-asr-1.7b")
        parsed = server.parse_multipart_form(mp_ctype, mp_body)
        self.assertEqual(parsed["model"].decode("utf-8"), "qwen3-asr-1.7b")
        self.assertEqual(parsed["file"], pcm_wav)


if __name__ == "__main__":
    unittest.main()
