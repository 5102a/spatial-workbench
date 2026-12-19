# Tools

English · [简体中文](README.zh-CN.md)

This directory holds development, debugging, and maintenance tools. Document each tool's runtime, commands, inputs, outputs, files it may write, and cleanup steps. User-facing programs belong in [apps](../apps/README.md).

## Companion Host & Agent Bus

- [companion_host](companion_host/README.md) — local PC companion server for live JPEG screen streaming, normalized input forwarding, and Live Agent Bus verification.
- [voice_bridge](voice_bridge/README.md) — loopback-only OpenAI-compatible local Whisper CUDA STT + Edge-TTS server (`127.0.0.1:18086`) powering hands-free wake-word standby on Pico Space Pro.
- `generate_panoramas.py` — fallback procedural Pillow generator for synthetic `2048x1024` equirectangular skyboxes (`python tools/generate_panoramas.py`).
- `build_spatial_assets.py` — pure-stdlib OpenUSD `.usdz` prop builder (`status_pedestal.usdz`, `atelier_desk.usdz`, `mr_desk_badge.usdz`) plus optional `--fetch-polyhaven-cc0` helper for local `8192x4096` panorama tests. At runtime on PICO OS 6, `agent-workbench` uses native PICO System Environments (`com.picoxr.systemenv`) and MR Passthrough directly to keep the APK lightweight and sharp.
- `pair_aetherdesk_pico.py` — pure-stdlib ADB provisioning helper that reads an `aether-host --print-addr-file` output and writes a device-local `aether_autopair.json` into the headset's app-external storage so `StreamSurfaceWindow` auto-connects to the paired PC without storing host IDs or LAN IPs in git.

## Reproduce the bundled OpenUSD props

Run `python tools/build_spatial_assets.py --props-dir <tmp>` to reproduce the three OpenUSD `.usdz` foreground props byte for byte using only Python 3.12+ standard library. Runtime 360-degree environments rely on PICO OS 6's native System Environments (`com.picoxr.systemenv`) and MR Passthrough instead of bundling large panorama JPEGs in the APK (optional local panorama generation remains available via `build_spatial_assets.py --fetch-polyhaven-cc0` and `generate_panoramas.py`). The six-second `640×360` H.264 clip (`demo_cinema.mp4`) can be reproduced with FFmpeg (`libx264` baseline, 220 Hz sine tone).

## Optional review pair hints

Run `python -I -B tools/review_pair_advisory.py INPUT.json` in a trusted checkout with Python 3.12+. After the [review](../docs/pr-review.md) artifact has passed its normal provenance and PR checks, put the complete unchanged `review.json` object under `review`, the independently verified commit SHA under `head`, and right-side changed lines under `anchors` (path to integer array). This offline step cannot authenticate an artifact or check the live PR. It reuses role and finding validation and prints local JSON with zero-based sources. It never writes files, contacts services, changes deduplication or affects approval.

Requests default to empty. Only after obtaining permission and manually redacting the summaries, set both `authorized` and `redacted` to true. Key `summaries` by finding index as a string. Provide short prose for `trigger`, `behavior` and `evidence` without code, comments, identifiers or patches. Only disjoint roles in the same file with matching trigger text qualify. Each role contributes up to six findings, so at most 36 pairs qualify. Deduplicate by request ID before dispatch. Replay always returns an empty request list. Inspect each request and share only its `arguments` with the specified tool. Keep the report, paths and request IDs local.

Add `--receipts RECEIPTS.json` to replay an ordered array of objects containing the exact `request` including ID and a `reply` with `isError=false` and `structuredContent` (model, answer, p_yes, confidence, needs_review, cost_usd, elapsed_ms). Invalid input or a mismatched batch exits 1. Inspect `pairs` locally. Only confidence ≥ 0.9 without a review flag and p_yes ≥ 0.9 or ≤ 0.1 yields `read_together` or `separate` respectively. Otherwise review both items individually. Run `python -I -B tools/test_review_pair_advisory.py` for synthetic checks.

## Offline checks

Run these commands from the [repository root](../README.md) with Python 3.12 or later. Both use only the standard library. The first command is read-only. The second tests valid and broken links, case mismatches, missing directories, and recovery from a damaged document in temporary directories that it cleans up.

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
python -I -B tools/check_contract_matrix.py --json
python -B tools/test_check_contract_matrix.py
```

`check_contract_matrix.py` is read-only and offline (no network, no Gradle). It parses `apps/agent-workbench/gradle/libs.versions.toml` via `tomllib` and lexes Kotlin sources to check the pinned `com.aetherdesk:aether-client-sdk` version, the 31-command `spatial-acp/1.0` registry and self-description, A2A JSON-RPC handlers, MCP client declarations, Aether Agent Hub SDK references (excluding dead imports), Android build entrypoints and `.github/workflows/android.yml`, plus frozen upstream baseline constants (`0.3.0`, `aether-tunnel/1`, `127.0.0.1:17860`). Missing or drifted items exit `1` rather than being reported as passed.

The [Android CI workflow](../.github/workflows/android.yml) runs `contract-matrix` and `android` as independent jobs on pull requests to `main` and manual dispatch, leaving `docs.yml`'s `CI Complete` untouched. The `android` job sets up JDK 17 and Android SDK 35, runs `:spatial-core:test`, `:spatial-agent-core:test`, `:spatial-acp:test`, `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleDebug` with `--no-daemon --console=plain`, records the commit SHA, exit code, APK byte size, and SHA-256 hash in the step summary, and uploads the APK and test/lint reports. Note: `apps/agent-workbench` currently resolves `com.aetherdesk:aether-client-sdk:0.6.1` from `mavenLocal()`, so hosted runners require a published Maven coordinate or pre-seeded repository artifact to complete the Gradle build.

The checker requires the root README.md, LICENSE, [contributing guide (Chinese)](../CONTRIBUTING.md), and a README.md in each of the three directories. It checks relative links and images in Markdown files against the exact names on disk, including uncommitted files. Use `/` and start from the document's directory. Stay inside the repository and avoid drive letters and `file:` URLs. Include new targets in your commit.

The checker also validates the [skill manifest](../.harness/skills.json) and its link from [AGENTS.md (Chinese)](../AGENTS.md). It checks schema 1, four skill names, SHA-256 formatting, and the guide and checker paths. It works without installing skills. A pass does not verify the contents of external skill directories or show which skills were loaded.

Use single-line inline links or single-line reference definitions. Encode spaces as `%20` or enclose the path in angle brackets. The checker skips fenced code blocks and simple inline code. It ignores external URLs, query strings, and fragments. It does not validate full Markdown syntax, HTML, reference label matching, or nested parentheses in links. It skips symlinks, directory junctions, node_modules, and hidden directories except `.github` and the manifest in `.harness`.

## Troubleshooting

The checker prints `OK: layout and local Markdown paths` and exits with 0 on success. It exits with 1 on failure. It never rewrites files.

- `Missing file` — Check directory and file names.
- `invalid local path` — Go to the reported file and line. Check the target, capitalization, and number of parent directories in the path.
- `invalid UTF-8` — Save your local changes first. Compare the file with a known good copy to check for truncation or a different encoding. Save Markdown as UTF-8.

Review your changes and rerun the check.
