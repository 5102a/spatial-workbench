# Tools

English · [简体中文](README.zh-CN.md)

This directory holds development, debugging, and maintenance tools. Document each tool's runtime, commands, inputs, outputs, files it may write, and cleanup steps. User-facing programs belong in [apps](../apps/README.md).

## Companion Host & Agent Bus

- [companion_host](companion_host/README.md) — local PC companion server for live JPEG screen streaming, normalized input forwarding, and Live Agent Bus verification.
- `generate_panoramas.py` — reproducible Pillow script that synthesizes the four `2048x1024` equirectangular 360-degree environment maps into `apps/agent-workbench/app/src/main/assets/environments/` (`python tools/generate_panoramas.py`).

## Reproduce the bundled demo media offline

The app ships four 2048×1024 panoramas and a six-second 640×360 test clip with a 220 Hz tone. Only verification needs Python 3.12.10, Pillow 12.3.0 (libjpeg-turbo 3.1.4.1) and FFmpeg 9.0 full build (libx264 core 165 r3223) on PATH. Run this Python snippet from the repository root. It compares five files byte for byte in a temporary directory and cleans up automatically. Expect five OK lines. If bytes differ, check the encoder builds before replacing assets.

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

## Offline checks

Run these commands from the [repository root](../README.md) with Python 3.12 or later. Both use only the standard library. The first command is read-only. The second tests valid and broken links, case mismatches, missing directories, and recovery from a damaged document in temporary directories that it cleans up.

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
```

The checker requires the root README.md, LICENSE, [contributing guide (Chinese)](../CONTRIBUTING.md), and a README.md in each of the three directories. It checks relative links and images in Markdown files against the exact names on disk, including uncommitted files. Use `/` and start from the document's directory. Stay inside the repository and avoid drive letters and `file:` URLs. Include new targets in your commit.

Use single-line inline links or single-line reference definitions. Encode spaces as `%20` or enclose the path in angle brackets. The checker skips fenced code blocks and simple inline code. It ignores external URLs, query strings, and fragments. It does not validate full Markdown syntax, HTML, reference label matching, or nested parentheses in links. It skips symlinks, directory junctions, node_modules, and hidden directories except .github.

## Troubleshooting

The checker prints `OK: layout and local Markdown paths` and exits with 0 on success. It exits with 1 on failure. It never rewrites files.

- `Missing file` — Check directory and file names.
- `invalid local path` — Go to the reported file and line. Check the target, capitalization, and number of parent directories in the path.
- `invalid UTF-8` — Save your local changes first. Compare the file with a known good copy to check for truncation or a different encoding. Save Markdown as UTF-8.

Review your changes and rerun the check.
