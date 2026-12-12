# 参与 Spatial Workbench

先查已有 Issue、PR 和最近提交，避免重复。小修正可直接提 PR。调整目录、依赖或公开接口前，请先说明场景和备选方案。

## 从分支开始

从最新的默认分支 `main` 创建短期分支。外部贡献者可先 fork 仓库，将 fork 的主线同步后克隆到本地。在已同步的 `main` 上运行 `git switch -c docs/app-example`，就能开始下面的练习。

- 一个分支解决一个问题。分支名用 `类型/英文小写短语`，单词用连字符连接，例如 `fix/link-case`。Codex 分支保留前缀，例如 `codex/docs/contribution-conventions`。
- 避免 `fix/123`、`docs/Update_ALL` 或含个人信息的名字。编号可放在 PR 描述中。已推送的历史用新提交修正。

## 在本地试一次

在干净的仓库根目录用 Python 3.12 或更高版本运行 `python tools/check_docs.py`，确认起点通过。如果只有 `python3` 命令，相应替换 `python`。

1. 打开 [apps/README.zh-CN.md](apps/README.zh-CN.md)，在末尾另起一段加入下面这行。示例中的色卡应用是虚构的。
2. 再运行一次检查，应显示 `OK: layout and local Markdown paths`。
3. 试着把新增链接中的 `packages` 改成 `Packages`。检查应返回 1，指出文件、行号和错误路径。在大小写不敏感的系统上也应如此。
4. 改回小写并复查。只想练习时，删掉自己添加的段落和空行，用 `git diff` 确认恢复原状。无需提交练习内容。

```md
例如，色卡应用可放在这里，多个程序共用的颜色转换函数可放入[共享库](../packages/README.zh-CN.md)。
```

## 写文档或工具

- 修改 README 时，在同一个 PR 中同步更新同目录的英文版 `README.md` 和简体中文版 `README.zh-CN.md`，核对语言切换、命令和限制说明。
- [应用](apps/README.zh-CN.md)放用户直接运行的程序，[共享库](packages/README.zh-CN.md)放可复用模块，[工具](tools/README.zh-CN.md)放开发和维护脚本。用 UTF-8 写文档，从当前文件所在目录写相对链接，逐级匹配大小写。新增目标文件也要提交。
- 小工具优先用 Python 标准库。模块和函数用 `snake_case`，常量用大写下划线。参照 [check_docs.py](tools/check_docs.py)，让 `check(root)` 只读并返回问题列表，由命令行入口输出结果，成功退出 0，发现问题或读取失败退出 1。
- 改动检查规则时，在 [test_check_docs.py](tools/test_check_docs.py) 补一个应通过和一个应拒绝的样例。用 `TemporaryDirectory` 隔离合成数据，确保失败也会清理。涉及损坏或中断时，验证原输入未被改写，恢复后核对内容并重跑。不要用真实账号、设备标识或令牌做测试，也不要提交缓存、生成物或私人数据。

## 提交与合入

1. 在根目录运行 `python tools/check_docs.py` 和 `python -B tools/test_check_docs.py`。只暂存有权分享的本次改动，用 `git diff --cached` 核对差异。
2. 提交标题用 `type(scope): summary`，范围可省。分支和提交类型可用 `docs`（文档）、`fix`（修复）、`feat`（功能）、`test`（测试）、`ci`（工作流）。写清变化，例如 `fix(tools): 拒绝大小写错误的文件路径`，避免 `fix: 修改问题`。正文按需说明原因与风险。破坏性改动在冒号前加 `!` 并说明影响。
3. 用 `git commit` 提交，推送到自己可写的远端，向本仓库 `main` 提 PR。治理改动与功能改动分开，工作流用 `ci:`，贡献规则用 `docs(contributing):`。平台合并消息和机器人生成的标题可保留原格式。
4. 在 PR 写明目的、实际命令、结果、未测项和撤销方法。失败时附最小复现、退出码和脱敏输出。按审查意见修订，等检查通过、分歧解决后由维护者合入。

[只读 CI](.github/workflows/docs.yml) 的 `docs` 任务用 `python3` 运行上述两条 Python 命令。外部 PR 可能需要等待批准。分支和提交命名由审查者核对，当前没有自动命名检查或强制合入门禁。

普通问题可在 Issues 中说明目标、环境、复现步骤、预期和实际结果。疑似漏洞请先阅读[安全报告指南](SECURITY.md)，不要公开细节。讨论时请遵守[行为准则](CODE_OF_CONDUCT.md)。
