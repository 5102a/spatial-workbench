# Tools

English · [简体中文](README.zh-CN.md)

This directory holds development, debugging, and maintenance tools. Document each tool's runtime, commands, inputs, outputs, files it may write, and cleanup steps. User-facing programs belong in [apps](../apps/README.md).

## Companion Host & Agent Bus

- [companion_host](companion_host/README.md) — local PC companion server for live JPEG screen streaming, normalized input forwarding, and Live Agent Bus verification.
- `generate_panoramas.py` — fallback procedural Pillow generator for synthetic `2048x1024` equirectangular skyboxes (`python tools/generate_panoramas.py`).
- `build_spatial_assets.py` — pure-stdlib OpenUSD `.usdz` prop builder (`status_pedestal.usdz`, `atelier_desk.usdz`, `mr_desk_badge.usdz`) plus optional `--fetch-polyhaven-cc0` helper for local `8192x4096` panorama tests. At runtime on PICO OS 6, `agent-workbench` uses native PICO System Environments (`com.picoxr.systemenv`) and MR Passthrough directly to keep the APK lightweight and sharp.
- `pair_aetherdesk_pico.py` — pure-stdlib ADB provisioning helper that reads an `aether-host --print-addr-file` output and writes a device-local `aether_autopair.json` into the headset's app-external storage so `StreamSurfaceWindow` auto-connects to the paired PC without storing host IDs or LAN IPs in git.

## Reproduce the bundled OpenUSD props

Run `python tools/build_spatial_assets.py --props-dir <tmp>` to reproduce the three OpenUSD `.usdz` foreground props byte for byte using only Python 3.12+ standard library. Runtime 360-degree environments rely on PICO OS 6's native System Environments (`com.picoxr.systemenv`) and MR Passthrough instead of bundling large panorama JPEGs in the APK (optional local panorama generation remains available via `build_spatial_assets.py --fetch-polyhaven-cc0` and `generate_panoramas.py`). The six-second `640×360` H.264 clip (`demo_cinema.mp4`) can be reproduced with FFmpeg (`libx264` baseline, 220 Hz sine tone).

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
