# Spatial Workbench

面向 Pico Space Pro 的**非官方、实验性**开源多包仓库。目前只有目录说明和文档检查工具，没有可安装的应用、已发布的库或经过验证的设备兼容清单。

## 第一次贡献

想先做个小改动？选一份目录说明，补一个能帮助读者判断代码归属的例子。按[贡献指南](CONTRIBUTING.md)在本地演练，再决定是否提交。

在仓库根目录使用 Python 3.12 或更高版本运行以下命令。只用标准库，无需联网、账号或设备。

```sh
python tools/check_docs.py
```

看到 `OK: layout and local Markdown paths` 表示必需文件和本地链接路径通过检查。[工具说明](tools/README.md)列出了检查范围、排错办法和测试命令。

| 路径 | 放什么 |
| --- | --- |
| [apps/](apps/README.md) | 用户直接运行的应用 |
| [packages/](packages/README.md) | 应用和工具可以复用的库与模块 |
| [tools/](tools/README.md) | 开发、调试和仓库维护工具 |

参与讨论请阅读[行为准则](CODE_OF_CONDUCT.md)。疑似漏洞请先看[安全报告指南](SECURITY.md)，不要公开复现细节。

仓库采用 [MIT 许可证](LICENSE)。
