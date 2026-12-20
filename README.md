# Spatial Workbench

English · [简体中文](README.zh-CN.md)

Spatial Workbench is an **unofficial, experimental** open-source monorepo for Pico Space Pro. It contains the native PICO OS 6 Spatial SDK workbench app under [apps/agent-workbench/](apps/agent-workbench/README.md), shared Kotlin modules under [packages/](packages/README.md), offline Python checks and maintenance tools under [tools/](tools/README.md), and architecture and governance notes under [docs/](docs/spatial-runtime-architecture.md). No store release or published library is distributed yet, and device compatibility is unverified.

## Check your first change

From the repository root, run the following command with Python 3.12 or later. Use `python3` if needed. The check is read-only and uses only the standard library. You don't need a network connection, an account, or a device.

```sh
python tools/check_docs.py
```

`OK: layout and local Markdown paths` means the required files and local link paths passed. See [Tools](tools/README.md) for troubleshooting, tests, and what the checker skips.

Before opening a pull request, also run the conventions and design-token gates from the repository root: `python -I tools/check_conventions.py`, `python -B tools/test_check_conventions.py`, and `python -I -B tools/check_design_tokens.py --json`.

| Directory | What belongs here |
| --- | --- |
| [apps/](apps/README.md) | Apps people run directly, including [Agent Workbench](apps/agent-workbench/README.md) and its [design system specification](apps/agent-workbench/DESIGN_SYSTEM.md) |
| [packages/](packages/README.md) | Shared Kotlin libraries (`spatial-core`, `spatial-agent-core`, `spatial-acp`) |
| [tools/](tools/README.md) | Development, debugging, and maintenance tools, including the offline design-token gate |
| [docs/](docs/spatial-runtime-architecture.md) | Runtime architecture, [control partition](docs/control-partition.md), and review notes |

The workbench design system status (v2 tokens, landed work packages, and unverified boundaries) is summarized in [DESIGN_SYSTEM.md](apps/agent-workbench/DESIGN_SYSTEM.md).

For a small first contribution, add an example that clarifies where code belongs. For instance, a fictional color palette app belongs in `apps/`, while a color converter shared by several programs belongs in `packages/`. Update both README versions together. Run the check again and then `python -B tools/test_check_docs.py`. Open a focused pull request against `main` and describe what you tested. The [contributing guide (Chinese)](CONTRIBUTING.md) includes a practice exercise.

## Questions and security

Use GitHub Issues for ordinary questions. Remove personal data and credentials from examples and logs. Please follow the [code of conduct (Chinese)](CODE_OF_CONDUCT.md).

**Keep suspected vulnerabilities private.** Check the repository's Security tab for “Report a vulnerability”. If that option is missing, there is no confirmed private channel here. You can ask in Issues how to contact a maintainer privately, without disclosing any details. See [security reporting (Chinese)](SECURITY.md).

[MIT License](LICENSE)
