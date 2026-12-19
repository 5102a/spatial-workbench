# 参与 Spatial Workbench

先查已有 Issue、PR 和最近提交，避免重复。小修正可直接提 PR。调整目录、依赖或公开接口前，请先说明场景和备选方案。

## 从分支开始

外部贡献者可先 fork 仓库并同步主线。在仓库根目录从最新的 `main` 开始，用 Python 3.12 或更高版本运行 `python tools/check_conventions.py --create-branch docs/app-example`。它检查短名，通过后才调用 Git 创建并切换分支。

- 分支短名为 `类型/主题`，恰好一个 ASCII 斜杠 `/`，不加作者或工具前缀。类型用 `docs`、`fix`、`feat`、`test` 或 `ci`。主题由小写英文字母和数字组成，至少含一个字母，词间用单个连字符。
- 修正链接大小写用 `fix/link-case`，更新命名说明用 `docs/branch-naming`。`fix/link/case`、`fix/123`、`docs/Update_ALL` 均不合格。不要把个人信息写进名称。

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

1. 只暂存有权分享的本次改动，用 `git diff --cached` 核对差异。一个 PR 解决一个问题，治理与功能改动分开。
2. 提交标题用 `type(scope): summary`。类型与分支可用类型相同，范围可省，写括号时范围不能为空。破坏性改动在冒号前加 `!`。冒号后用一个空格再写中英文摘要，摘要首尾不留空白，例如 `fix(tools): 拒绝大小写错误的文件路径`。改工作流的提交用 `ci:`，改本指南的提交用 `docs(contributing):`，两者分开提交。
3. 提交后运行下列检查，再推送分支，向本仓库 `main` 提 PR。写明目的、验证结果、未测项和撤销方法。失败时附最小复现、退出码和脱敏输出。按审查意见修订，等检查通过、分歧解决后由维护者合入。

### 本地检查与 PR 验证

在完整克隆的根目录运行。先确认 `origin/main` 对应最新目标主线，必要时同步该引用。离线检查本身不会抓取远端。

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
python -I tools/check_conventions.py
python -B tools/test_check_conventions.py
python -I -B tools/check_contract_matrix.py --json
python -B tools/test_check_contract_matrix.py
python -B tools/test_check_ci_workflows.py
```

[规范检查器](tools/check_conventions.py)检查当前工作分支短名和 `origin/main..HEAD` 中的每个非合并提交，包括机器人提交。只有多父提交免检标题。缺失基线或历史不完整时检查失败。修正未推送的错误标题后再检查，不要改写已共享的历史。

文件检查以共同祖先到已提交的分支头为准。它检查 README 成对变更、Python 缓存文件、Python 语法、模块和函数名及模块顶层直接赋值的常量名。改动 `tools/check_*.py` 时同一 PR 也要更新对应的 `test_check_*.py`。检查通过返回 0，发现问题返回 1。

[只读 CI](.github/workflows/docs.yml) 在 PR 上运行文档与规范检查，[Android CI](.github/workflows/android.yml) 运行契约矩阵与 Android 构建；`CI Complete` 核对当前运行的作业，并等待、校验同一 PR head 的最新 Android CI。

- `docs` 运行文档检查、文档测试与 CI 工作流门禁测试；`Contract matrix` 另运行契约矩阵测试与同一份门禁测试。
- `conventions` 从目标分支的基线提交读取检查器，按 GitHub 事件中的短名、基线和头提交检查本次 PR，再运行候选版本的规范测试。修改检查器时，新的判据要在合入后才用于后续 PR。
- `Contract matrix` 运行离线契约矩阵检查；`Android unit tests, lint and debug APK` 使用 Temurin JDK 21 与 Android SDK 35 运行 Gradle 单测、Lint 与调试 APK 构建，并校验产物。任一作业失败时，`CI Complete` 必须失败。
- `com.aetherdesk:aether-client-sdk:0.6.1` 仅从 `mavenLocal()` 解析、三项冻结常量尚未交付时，H1/M1 保持真实失败；不得注入假常量、跳过检查或伪造成功，需由 AD 与首席协调最小方案后再解除。

外部贡献需维护者独立审阅。主线要求 `docs`、`conventions`、Android CI 的 `Contract matrix` 与 `Android unit tests, lint and debug APK` 以及 `CI Complete` 全部通过，管理员也要通过。审查者判断改动范围、摘要是否清楚、两版内容是否一致，以及测试和恢复证据是否充分。

## 如何回应行内评审

各角色的分工、结果解读和调整方法见[评审角色与配置](docs/pr-review.md)。

**自动评审已暂停。** 请解决未关闭的讨论并等待必需业务检查通过。下面的机器人流程仅在启用自动评审时适用。

维护者本人从本仓提交的 PR 准备好评审后，[云端机器人](.github/workflows/pr-agent-review.yml)会检查本次差异。未展示的工具实现仍需维护者查阅源码并实测。例如更改目录示例时，请确认中英文说明指向同一个实际目录。

机器人在可定位的问题行上留言，并在 PR 中更新同一份汇总。本机 Codex 核验并提交符合条件的小修复后，可用维护者账号回复仍开放的机器人讨论。本机离线时云端仍会评审，修复和答复会延后。

推送后会重新评审，请核对评审指向的提交。机器人只能关闭自己发起且复验通过的讨论。有人手动回复时，请在原讨论中附上修复提交和检查结果，由维护者核实并关闭。证据不足或意见有分歧时，由维护者复核。自动评论不计为批准，来自 fork 的贡献由维护者独立审查，无法使用带凭据的工作流。

普通问题可在 Issues 中说明目标、环境、复现步骤、预期和实际结果。疑似漏洞请先阅读[安全报告指南](SECURITY.md)，不要公开细节。讨论时请遵守[行为准则](CODE_OF_CONDUCT.md)。
