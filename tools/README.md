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
python -B tools/test_check_ci_workflows.py
```

`check_contract_matrix.py` is read-only and offline (no network, no Gradle). It parses `apps/agent-workbench/gradle/libs.versions.toml` via `tomllib`, parses `.github/workflows/android.yml` by YAML structure, and lexes Kotlin sources to check the pinned `com.aetherdesk:aether-client-sdk` version, the 31-command `spatial-acp/1.0` registry and self-description, A2A JSON-RPC handlers, MCP client declarations, Aether Agent Hub SDK references (excluding dead imports), Android build entrypoints and workflow structure, plus frozen upstream baseline constants (`0.3.0`, `aether-tunnel/1`, `127.0.0.1:17860`) bound to their production files and symbols. Every frozen constant must be referenced from reachable production code whatever its visibility: a declaration nothing references, or one referenced only from a `private` function or `private` property that nothing else in the file can reach, never satisfies a contract. Evidence inside constant-false branches (`if (false)`, `if (!true)`, `if (false && true)`, `if (1 == 2)`) never satisfies a contract either; conditions are constant-folded across parentheses, chained `==`/`!=` comparisons, infix `and`/`or`/`xor`, and `equals`/`not` calls, so `(true) == false`, `true == true == false`, `true and false`, `true.equals(false)` and `true.not()` are recognised as constant false, while companion objects of the allowed production classes and fully qualified `kotlin.String` types are accepted. A2A JSON-RPC methods must appear in a reachable block body of the `handleA2aJsonRpc` overload that takes `ctx: ExecutionContext`; a method that only exists in another overload, in a constant-false branch, or after a statement-level `throw` never satisfies the contract. Missing or drifted items exit `1` rather than being reported as passed. This is a static lexical and structural checker, not a compiler or runtime behavior proof.

The [Android CI workflow](../.github/workflows/android.yml) runs `contract-matrix` and `android` as independent jobs on pushes to `main`, pull requests to `main`, and manual dispatch. Its actions must be pinned to 40-character commit SHAs; failure-swallowing patterns such as `|| :`, `|| true`, `|| /bin/true`, `|| echo`, `|| (exit 0)`, `; true`, `; :`, `|| exit 0`, `; exit 0`, `set +euo`, `continue-on-error: true`, disabled `if: false` steps, dead shell branches and chained or piped critical commands are rejected by the checker in every job, and evidence hidden in shell comments never counts. A `shell:` override at step level or in workflow/job `defaults.run` is accepted only for the exact predefined `bash` value (surrounding whitespace is rejected), and the H1 preflight must test every exact pinned artifact filename with `-f` (`aether-client-sdk-0.8.4.pom` and `aether-client-sdk-0.8.4.aar` or `.jar`) and `exit 1` from the failing branch of each such test; directory (`-d`) tests and `echo`-only checks never count. The `android` job sets up Temurin JDK 21 and Android SDK 35 to match the repository README, invokes Gradle as `bash ./gradlew` (the checked-in `gradlew` stays mode `100644`, so no executable-bit change is required on Ubuntu runners), runs `:spatial-core:test`, `:spatial-agent-core:test`, `:spatial-acp:test`, `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:assembleDebug` with `--no-daemon --console=plain`, asserts the expected APK and reports with `test -s` after Gradle, records `HEAD_SHA`/`MERGE_SHA`/`BASE_SHA`, exit codes, APK byte size, and SHA-256 hash in the step summary, and uploads artifacts with `if-no-files-found: error`. Artifact names include the head, merge, and base SHAs. The [documentation workflow](../.github/workflows/docs.yml) `CI Complete` job waits for and verifies the latest Android CI run for the exact same PR head and requires both the `Contract matrix` and `Android unit tests, lint and debug APK` jobs to succeed; if either fails, `CI Complete` fails. `PICO_HOME` is only needed by `pico-cli` device/emulator tooling; the Gradle JVM tasks in CI do not set or require it.

Two upstream blockers are kept visible rather than bypassed. The `com.aetherdesk:aether-client-sdk:0.8.4` coordinate is resolved from `mavenLocal()` only, so hosted runners cannot fetch it: the workflow runs an explicit preflight that checks the exact pinned artifact filenames and fails with a clear message before Gradle. The minimum coordination path is for AD to publish that fixed coordinate to a controlled Maven repository, or provide a pinned artifact source with SHA-256 verification and repository configuration. Three frozen production constants (`A2A_BASELINE = "0.3.0"`, `TUNNEL_ALPN = "aether-tunnel/1"`, and `GATEWAY_ADDRESS = "127.0.0.1:17860"`) are not yet delivered in production code, and PR #38 changed the production ACP catalog (`SpatialAcpRegistry.catalogJson` defaults to `spatial-acp/1.1` and reports `visible.size` as `count`), so the matrix truthfully reports 12/17 passing: two ACP drifts pending baseline reconciliation plus the three missing constants; fake constants or relaxed gates are not accepted. Gradle dependency caching is currently not enabled; evaluate the official `setup-gradle` cache only after the H1 dependency path is unblocked.

The checker requires the root README.md, LICENSE, [contributing guide (Chinese)](../CONTRIBUTING.md), and a README.md in each of the three directories. It checks relative links and images in Markdown files against the exact names on disk, including uncommitted files. Use `/` and start from the document's directory. Stay inside the repository and avoid drive letters and `file:` URLs. Include new targets in your commit.

The checker also validates the [skill manifest](../.harness/skills.json) and its link from [AGENTS.md (Chinese)](../AGENTS.md). It checks schema 1, four skill names, SHA-256 formatting, and the guide and checker paths. It works without installing skills. A pass does not verify the contents of external skill directories or show which skills were loaded.

Use single-line inline links or single-line reference definitions. Encode spaces as `%20` or enclose the path in angle brackets. The checker skips fenced code blocks and simple inline code. It ignores external URLs, query strings, and fragments. It does not validate full Markdown syntax, HTML, reference label matching, or nested parentheses in links. It skips symlinks, directory junctions, node_modules, and hidden directories except `.github` and the manifest in `.harness`.

## Troubleshooting

The checker prints `OK: layout and local Markdown paths` and exits with 0 on success. It exits with 1 on failure. It never rewrites files.

- `Missing file` — Check directory and file names.
- `invalid local path` — Go to the reported file and line. Check the target, capitalization, and number of parent directories in the path.
- `invalid UTF-8` — Save your local changes first. Compare the file with a known good copy to check for truncation or a different encoding. Save Markdown as UTF-8.

Review your changes and rerun the check.
