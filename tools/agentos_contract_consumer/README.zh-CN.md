# AgentOS 契约消费方

[English](README.md) · 简体中文

公共关联字段 E（`correlation-v1`）之上三份 AgentOS 底座契约的离线消费方校验器：`decision-receipt/v1`（D）、`resource-lease/v1`（L）、`action-receipt/v1`（A）。仅用 Python 3.12+ 标准库：不联网、不读时钟、不运行 Gradle，不写入任何文件。

- `verify.py`：Draft 2020-12 子集引擎加 E、D、L、A 的接收方规则，返回 `accept` 或首个契约错误码。
- `fixtures.py`：合成的空间工作台场景（接管审批、头显租约、急停审计），含接受与拒收样例。全部取值为合成值，仅有的绝对路径使用 `/tmp/sw-synthetic/`。
- `schemas/`：四份冻结上游 Schema 的逐字节副本，由 `verify.py` 中的 SHA-256 锚定并在使用前校验。MIT 许可，版权 2026 5102a 与 AgentOS 贡献者。
- `test_verify.py`：覆盖矩阵、严格 RFC 3339 解析、摘要锚点与上游复核的单元测试。

在[仓库根目录](../../README.zh-CN.md)运行：

```sh
python3 -I -B tools/agentos_contract_consumer/verify.py
python3 -B tools/agentos_contract_consumer/test_verify.py
python3 -I -B tools/agentos_contract_consumer/verify.py --upstream <AgentOS 检出目录>
```

第一条命令按格打印每个样例及其预期拒收码，任一不符即退出 `1`。第三条命令额外只读复核冻结的上游检出：`HEAD` 是否等于锚定提交、三份 `manifest.json` 摘要、各清单内列出的每个摘要、未登记文件，并用本校验器回放上游 `fixtures/index.json` 样本。检出目录由调用方传入，不写入仓库。退出码：`0` 通过，`1` 不符，`2` 用法错误。
