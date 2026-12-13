# Apps

English · [简体中文](README.zh-CN.md)

Give each user-facing app its own directory. Put development utilities in [tools](../tools/README.md) and reusable code in [packages](../packages/README.md).

## Apps

| App | Runtime | Purpose |
| --- | --- | --- |
| [agent-workbench/](agent-workbench/README.md) | PICO Spatial SDK 6.3 (Kotlin / Compose) | Planar-first AI Agent workbench for Pico Space Pro, extensible to Volumetric and Stage containers |

## What to verify when an app exists

In the app's README, describe how to start it, what environment it needs, which permissions it requests and why, and how to reproduce the results. Use every row that applies.

| When | What to verify and record |
| --- | --- |
| The app runs | Start from a clean checkout and exercise the main workflow with synthetic inputs. If a build or packaging step is needed, record the toolchain, commands, and output location. |
| Behavior depends on a browser, runtime, or OS | List target and tested combinations separately. For each, record versions, steps, expected and actual results, and any gaps. |
| The app uses spatial input, sensors, or device permissions | Record the device model, OS, and runtime. Test input, denied permissions, and recovery after interruptions on real hardware. Report simulator results separately. |
| An installable package is available | Record the package ID and version. If the distribution channel requires signing, verify the signing identity and final package. Test a clean install, launch, permissions, and what remains after uninstalling. |
| The app stores data or settings | Start with synthetic data in a clean environment. Interrupt a write or damage a file in an isolated copy. After a restart, verify error detection and compare the recovered data with the original. |

See each app's README for its currently verified checks and unverified hardware items. The project name alone does not imply device support.
