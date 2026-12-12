# Spatial Workbench

[English](README.md) · 简体中文

Spatial Workbench 是面向 Pico Space Pro 的**非官方、实验性**开源多包仓库。目前只有目录说明和文档检查工具，没有可安装的应用、已发布的库或经过验证的设备兼容清单。

## 第一次贡献

在仓库根目录使用 Python 3.12 或更高版本运行以下命令。如果本机只有 `python3`，请用它替换 `python`。检查只读，仅用标准库，无需联网、账号或设备。

```sh
python tools/check_docs.py
```

看到 `OK: layout and local Markdown paths` 表示必需文件和本地链接路径通过检查。[工具说明](tools/README.zh-CN.md)列出了检查范围、排错办法和测试命令。

| 路径 | 放什么 |
| --- | --- |
| [apps/](apps/README.zh-CN.md) | 用户直接运行的应用 |
| [packages/](packages/README.zh-CN.md) | 应用和工具可以复用的库与模块 |
| [tools/](tools/README.zh-CN.md) | 开发、调试和仓库维护工具 |

想先做个小改动？选一份目录说明，补一个能帮助读者判断代码归属的例子。例如，假设有一个色卡应用，它适合放进 `apps/`，多个程序共用的颜色转换函数则放进 `packages/`。请同步更新中英文两版。重新检查后运行 `python -B tools/test_check_docs.py`，再向 `main` 提交一个主题的 PR，说明验证结果。也可以先按[贡献指南](CONTRIBUTING.md)在本地演练。

## 提问与安全报告

普通问题可在 GitHub Issues 中提出。请去掉示例和日志中的个人信息与凭据，参与讨论时遵守[行为准则](CODE_OF_CONDUCT.md)。

**疑似漏洞请勿公开细节。** 先在仓库的 Security 页查看是否有 “Report a vulnerability” 按钮。如果没有，本仓库目前没有可确认的私密报告入口。可以在 Issues 中仅询问如何私下联系维护者。详见[安全报告指南](SECURITY.md)。

仓库采用 [MIT 许可证](LICENSE)。
