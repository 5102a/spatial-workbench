# Control Partition & Risk Routing

本文件定义 Spatial Workbench 的受保护治理边界、可替换黑盒边界、风险路由及面向 VR/MR 空间应用的验收原语。

## 1. 受保护内核与门禁路径（Owner: `@5102a`）

[CODEOWNERS](../.github/CODEOWNERS) 标明以下路径的维护归属。PR 使用目标分支的 [check_conventions.py](../tools/check_conventions.py) 检查提交和差异。新规则合入后用于后续 PR。

- `.github/workflows/**` — CI 工作流与权限配置
- `.github/scripts/**` — CI 辅助检查与审查脚本
- `.github/CODEOWNERS` — 所有权边界
- `tools/check_*.py` 和 `tools/test_check_*.py` — 仓库级检查器及回归测试。修改检查器时同步更新对应的测试。
- `AGENTS.md`、`CONTRIBUTING.md`、`docs/control-partition.md` — 仓库级常驻规则、贡献规范与分区定义
- `LICENSE`、`SECURITY.md` — 许可证与安全报告政策

**提交要求**

1. 上述受保护路径的改动必须与 `apps/`、`packages/`、`assets/` 的业务或素材变更分开提交并分别开 PR。
2. 业务 PR 禁止新增静态检查抑制（如 `# noqa`、`# type: ignore`、`@Suppress`、`ktlint-disable`、`@ts-ignore`、`eslint-disable`）、禁止新增测试跳过标记（如 `@unittest.skip`、`@Ignore`、`@Disabled`、`.skip(`），并禁止净减少测试断言。
3. `.github/workflows/**`、`.github/scripts/**` 与 `.github/CODEOWNERS` 的提交标题须以 `ci:` 开头。`CONTRIBUTING.md` 须以 `docs(contributing):` 开头。其余受保护治理路径须使用 `ci:`、`ci(<scope>):` 或 `docs(governance):` 前缀。破坏性改动可在冒号前加 `!`。

检查器按语言识别常见抑制和跳过标记，检查新增行中的疑似凭据。比较同一测试文件改动前后的断言时，Python 按语法树计数，其他支持的语言在排除注释和字符串后按含断言的代码行计数。提交标题不提供豁免。检查覆盖 Python、Kotlin、Java 和部分 JavaScript、TypeScript 后缀，具体见 `CODE_SUFFIXES`。评审还要核对断言是否弱化、测试是否实际执行，以及未覆盖的文件。

## 2. 可替换黑盒边界

以下路径属于可独立演进、可按需整块替换或回滚的黑盒范围：

- `apps/<app-name>/**` — 单个空间应用实现（如 PICO Spatial SDK 原生应用、后续 WebSpatial 或引擎应用）
- 后续按需引入的 `assets/catalog/**` 与 `assets/pipelines/**` — 单个 VR/MR 素材产物与烘焙脚本

黑盒模块不得修改或绕过受保护门禁，也不得跨应用直接耦合内部实现；跨应用复用逻辑统一抽入 [packages/](../packages/README.zh-CN.md)。

## 3. 变更风险路由

| 风险等级 | 典型变更范围 | 必需本地验证 | 治理约束 |
| --- | --- | --- | --- |
| **Low** | 单目录文档同步、黑盒内部局部调整、无契约变更的纯函数或非核心 UI | `check_docs.py` + `check_conventions.py` + 受影响模块构建/单测 | 豁免三态；UI/空间视觉改动附预览或运行截图 |
| **Medium** | 新增应用或共享库、跨模块契约变更、新增外部依赖、常规重构 | 上述全部 + 契约正反例单测 + `pico-cli` 模拟器或真机运行回执 | 契约变更走 Red/Green/Dispute；禁止新增抑制、跳过或净减断言 |
| **High** | 受保护门禁、CI 工作流、`CODEOWNERS`、本分区清单、持久化 Schema 或对外公共协议 | 全部离线门禁 + 对应单测 + 防改闸与反假绿探针实测 | 治理改动独立提交和开 PR，按主线必需检查和讨论状态决定能否合入 |

## 4. 重视觉 / XR 验收原语与 Red/Green/Dispute

本仓库面向 Pico Space Pro（PICO OS 6）的 VR/MR 应用与素材，属于**重视觉与空间交互**形态，不以脆弱的 UI 渲染单测替代空间体验验证，而是采用三层原语：

1. **确定性逻辑与契约层**：状态机、数据解析、Agent 工具编排协议、元数据 Schema 用离线单测验证。涉及跨模块契约新增或变更时走三态：
   - **Red**：先构造至少一个当前实现必败的负例并实跑变红（需求模糊时先在丢弃式分支探索，不合入主干）。
   - **Green**：仅以实际执行的命令、退出码与关键输出作为通过凭据。
   - **Dispute**：若发现既有测试或门禁本身与契约冲突，停止实现并提出争议由维护者裁决，禁止绕过门禁或扭曲业务逻辑。
2. **PICO 工具链运行层**：直接复用 `pico-cli` 获取可复核的机器输出，包括 `doctor`、`emulator` / `device`、`app install` / `launch`、`interact`、`accessibility`、`camera` / `capture`、`log` 与 `perf`。
3. **真机体感确认层**：以下能力属于 PICO Emulator 盲区，验收时须明确标注并在 Pico Space Pro 真机复核：Spatial Mesh、MR 透视融合效果、SpatialML、双目 4K Micro-OLED 视觉舒适度、手眼追踪延迟与真机热节流。

## 5. 执行安全、合规与平台保护状态

- **执行安全**：避免在同一 Agent 会话中同时暴露不可信外部文本、敏感凭据与外部写副作用；严禁向仓库提交私钥、令牌、个人路径或未脱敏的设备日志。
- **依赖与素材合规**：新增外部库或第三方 VR/MR 素材前须核验官方来源与许可证兼容性（仓库采用 [MIT 许可证](../LICENSE)），不得混入无授权或与公开仓库冲突的资产。
- 自动代码评审暂停期间，所有改动都通过 PR 合入 `main`，禁止直推。必须核对最新提交的 `docs`、`conventions`、Android CI 的 `Contract matrix` 与 `Android unit tests, lint and debug APK` 以及 `CI Complete` 全部通过，并在 GitHub 解决所有讨论。`CI Complete` 同时校验 `docs`、`conventions` 及同一 PR head 的最新 Android CI 两个作业，任一失败即失败。H1 `mavenLocal()` 依赖与 M1 冻结常量未解除时保持真实失败，不得注入假常量、跳过检查或伪造成功。
- 重新启用自动评审后，按[评审说明](pr-review.md)和实际生效的分支保护规则核对 `Agent Review Complete`。
