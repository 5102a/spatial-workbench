#!/usr/bin/env python3
"""Fetch & unpack official Apache-2.0 Sherpa-ONNX Android AAR and on-device voice models.

Downloads into gitignored paths under apps/agent-workbench/app/:
  - app/libs/sherpa-onnx-2.0.4.aar
  - app/src/main/assets/sherpa-models/silero_vad.onnx
  - app/src/main/assets/sherpa-models/sense-voice/       (Alibaba FunASR SenseVoiceSmall int8 ZH+EN STT)
  - app/src/main/assets/sherpa-models/kokoro-v1_1/       (Kokoro-82M v1.1 int8 ZH+EN neural TTS)
"""

from __future__ import annotations

import argparse
import hashlib
import shutil
import tarfile
import urllib.request
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
APP_DIR = REPO_ROOT / "apps" / "agent-workbench" / "app"
LIBS_DIR = APP_DIR / "libs"
ASSETS_DIR = APP_DIR / "src" / "main" / "assets" / "sherpa-models"
CACHE_DIR = Path.home() / ".cache" / "spatial-workbench-sherpa"

ASSETS = {
    "aar": (
        "sherpa-onnx-2.0.4.aar",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar",
        "1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc",
    ),
    "vad": (
        "silero_vad.onnx",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
        "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
    ),
    "stt": (
        "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2",
        "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e",
    ),
    "tts": (
        "kokoro-int8-multi-lang-v1_1.tar.bz2",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_1.tar.bz2",
        "259c9c8bc906d6078e4e0570421885dabb68b539c2f970fcbb890a58eeaf3e9c",
    ),
}


def compute_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(1024 * 256)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def verify_sha256(path: Path, expected_sha256: str) -> None:
    actual = compute_sha256(path)
    if actual.lower() != expected_sha256.lower():
        raise ValueError(f"SHA-256 mismatch for {path.name}: expected {expected_sha256}, got {actual}")


def download_file(url: str, dest: Path, expected_sha256: str) -> Path:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and dest.stat().st_size > 0:
        verify_sha256(dest, expected_sha256)
        print(f"[cached+verified] {dest.name} ({dest.stat().st_size / 1e6:.1f} MB)")
        return dest
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"[download] {url} -> {dest.name}")
    req = urllib.request.Request(url, headers={"User-Agent": "spatial-workbench-fetcher/1.0"})
    h = hashlib.sha256()
    with urllib.request.urlopen(req, timeout=180) as resp, tmp.open("wb") as out:
        total = int(resp.headers.get("Content-Length") or 0)
        done = 0
        last_pct = -10
        while True:
            chunk = resp.read(1024 * 256)
            if not chunk:
                break
            out.write(chunk)
            h.update(chunk)
            done += len(chunk)
            if total > 0:
                pct = int(done * 100 / total)
                if pct >= last_pct + 20:
                    print(f"  {dest.name}: {pct}% ({done / 1e6:.1f}/{total / 1e6:.1f} MB)", flush=True)
                    last_pct = pct
    actual = h.hexdigest()
    if actual.lower() != expected_sha256.lower():
        tmp.unlink(missing_ok=True)
        raise ValueError(f"SHA-256 mismatch for downloaded {dest.name}: expected {expected_sha256}, got {actual}")
    tmp.replace(dest)
    print(f"[done+verified] {dest.name} ({dest.stat().st_size / 1e6:.1f} MB)", flush=True)
    return dest


def extract_tar_bz2(archive: Path, target_dir: Path) -> None:
    if target_dir.exists():
        shutil.rmtree(target_dir)
    target_dir.mkdir(parents=True, exist_ok=True)
    target_root = target_dir.resolve()
    with tarfile.open(archive, "r:bz2") as tf:
        members = [m for m in tf.getmembers() if not m.name.endswith(".wav")]
        for member in members:
            if member.issym() or member.islnk() or not (member.isdir() or member.isfile()):
                raise ValueError(f"Refusing unsafe tar entry type: {member.name}")
            raw_parts = Path(member.name).parts
            if len(raw_parts) <= 1:
                continue
            if raw_parts[0] in ("/", "\\") or ":" in raw_parts[0] or ".." in raw_parts:
                raise ValueError(f"Refusing unsafe tar path: {member.name}")
            rel = Path(*raw_parts[1:])
            if rel.is_absolute() or ".." in rel.parts:
                raise ValueError(f"Refusing traversal tar path: {member.name}")
            if rel.name.startswith(".") or rel.suffix == ".wav":
                continue
            dest = (target_root / rel).resolve()
            if not dest.is_relative_to(target_root):
                raise ValueError(f"Tar entry escapes target directory: {member.name}")
            if member.isdir():
                dest.mkdir(parents=True, exist_ok=True)
            elif member.isfile():
                dest.parent.mkdir(parents=True, exist_ok=True)
                src = tf.extractfile(member)
                if src is not None:
                    with src, dest.open("wb") as out:
                        shutil.copyfileobj(src, out)


def main() -> int:
    parser = argparse.ArgumentParser(description="Download embedded Sherpa-ONNX Android AAR + offline STT/TTS models")
    parser.add_argument("--cache-dir", type=Path, default=CACHE_DIR)
    parser.add_argument("--force-extract", action="store_true")
    args = parser.parse_args()

    LIBS_DIR.mkdir(parents=True, exist_ok=True)
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)

    aar_file = download_file(ASSETS["aar"][1], args.cache_dir / ASSETS["aar"][0], ASSETS["aar"][2])
    shutil.copy2(aar_file, LIBS_DIR / aar_file.name)

    vad_file = download_file(ASSETS["vad"][1], args.cache_dir / ASSETS["vad"][0], ASSETS["vad"][2])
    shutil.copy2(vad_file, ASSETS_DIR / vad_file.name)

    stt_dir = ASSETS_DIR / "sense-voice"
    if args.force_extract or not (stt_dir / "model.int8.onnx").exists():
        stt_archive = download_file(ASSETS["stt"][1], args.cache_dir / ASSETS["stt"][0], ASSETS["stt"][2])
        print(f"[extract] {stt_archive.name} -> {stt_dir}", flush=True)
        extract_tar_bz2(stt_archive, stt_dir)
    else:
        print(f"[ready] {stt_dir}")

    tts_dir = ASSETS_DIR / "kokoro-v1_1"
    if args.force_extract or not (tts_dir / "model.int8.onnx").exists():
        tts_archive = download_file(ASSETS["tts"][1], args.cache_dir / ASSETS["tts"][0], ASSETS["tts"][2])
        print(f"[extract] {tts_archive.name} -> {tts_dir}", flush=True)
        extract_tar_bz2(tts_archive, tts_dir)
    else:
        print(f"[ready] {tts_dir}")

    print("ONDEVICE_VOICE_MODELS_READY")
    for p in sorted(ASSETS_DIR.rglob("*")):
        if p.is_file():
            print(f"  {p.relative_to(ASSETS_DIR)} ({p.stat().st_size / 1e6:.2f} MB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
