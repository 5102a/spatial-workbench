# Shared libraries

English · [简体中文](README.zh-CN.md)

Use this directory for libraries and modules shared by [apps](../apps/README.md) and [tools](../tools/README.md). Code used in only one place can stay with its caller. No libraries have been published yet.

In each library's directory, document its purpose, public API, dependencies, and supported runtimes. Give a minimal example with synthetic input, the expected output, and an error case. For example, a color conversion library could show how it converts pure red and handles an out-of-range value.

Once the library exists, run the example and tests from a consumer's perspective. If a build or distribution step is needed, build in a clean environment and import the resulting artifact. Check the first call's return value, the error for invalid input, and the next call after an error against the documented API.
