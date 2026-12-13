安全问题只走[私密报告](https://github.com/5102a/spatial-workbench/blob/main/SECURITY.md)。请勿在公开 Issue 或 PR 披露细节。
Report security issues only through [private channels](https://github.com/5102a/spatial-workbench/blob/main/SECURITY.md). Keep details out of public issues and PRs.

<!-- 用一种语言替换花括号。只勾选属实项，标注未测或不适用的原因。Fill in one language. Check only verified items and explain omissions. -->

[场景与评审模板 / PR and review templates](https://github.com/5102a/spatial-workbench/blob/main/docs/pr-review.md#templates) · [贡献指南 / Contributing](https://github.com/5102a/spatial-workbench/blob/main/CONTRIBUTING.md)

## 目的与范围 / Scope

- {相关 Issue 或背景、解决的问题、涉及目录 / issue or context, problem and directories}
- {预期变化与应保留的行为 / expected change and preserved behavior}

## 验证 / Verification

- {base SHA} → {head SHA}
- {未测或不适用的检查及原因，无则填“无” / List untested or inapplicable checks and reasons, or write “none”}

在完整克隆根目录核对最新 `origin/main`，记录各项结果。 / Use a full clone with current `origin/main`. Record each result.

- [ ] `python tools/check_docs.py`
- [ ] `python -B tools/test_check_docs.py`
- [ ] `python -I tools/check_conventions.py`
- [ ] `python -B tools/test_check_conventions.py`
- {实跑命令、退出码、失败样例、脱敏输出与未测原因 / commands, exit codes, failing example, sanitized output and gaps}
- {如改 README，附中英文对应示例及每个链接的检查结果 / for README changes, include both language examples and the result of checking each link}

## 风险与恢复 / Risk and recovery

- {受影响行为、撤销方法或损坏输入的恢复步骤 / affected behavior, rollback or recovery from damaged input}
