# 工具

[English](README.md) · 简体中文

这里放开发、调试和仓库维护工具。新增工具时说明运行环境、命令、输入输出、可能写入的文件和清理方法。面向用户的程序放在[应用目录](../apps/README.zh-CN.md)。

## 宿主机伴侣与实时 Agent 总线

- [companion_host](companion_host/README.zh-CN.md) — 本地 PC 伴侣服务，提供实时 JPEG 画面串流、归一化输入事件接收与实时 Agent 总线联调。
- [voice_bridge](voice_bridge/README.zh-CN.md) — 仅监听本机回环的 OpenAI 兼容本地 Whisper CUDA 语音识别与 Edge-TTS 服务（`127.0.0.1:18086`），为 Pico Space Pro 提供免触控口令唤醒与拟人播报。
- `generate_panoramas.py` — 离线兜底的程序化 Pillow 脚本，用于生成 `2048×1024` 合成 360° 全景天空球（`python tools/generate_panoramas.py`）。
- `build_spatial_assets.py` — 纯 Python 标准库 OpenUSD `.usdz` 前景道具生成器（`status_pedestal.usdz`、`atelier_desk.usdz`、`mr_desk_badge.usdz`），并保留可选 `--fetch-polyhaven-cc0` 本地全景生成能力。在 PICO OS 6 真机运行时，`agent-workbench` 直接复用系统原生 360° 环境（`com.picoxr.systemenv`）与 MR 实景透视，避免打包大体积壁纸导致 APK 膨胀。
- `pair_aetherdesk_pico.py` — 纯 Python 标准库 ADB 配对辅助脚本，读取 `aether-host --print-addr-file` 输出并将设备本地 `aether_autopair.json` 推送至头显应用外部目录，使 `StreamSurfaceWindow` 打开时自动连接已配对的本机 PC，同时不在 Git 仓库中硬编码任何主机 ID 或局域网 IP。

## 离线复现内置 OpenUSD 道具

运行 `python tools/build_spatial_assets.py --props-dir <临时目录>` 仅靠 Python 3.12+ 标准库即可逐字节复现 3 个 OpenUSD `.usdz` 前景道具。运行态 360° 空间环境直接复用 PICO OS 6 原生系统环境（`com.picoxr.systemenv`）与 MR 实景透视，不再在 APK 内打包大体积壁纸贴图（如需本地测试离线全景，仍可按需运行 `build_spatial_assets.py --fetch-polyhaven-cc0` 或 `generate_panoramas.py`）。6 秒 `640×360` H.264 演示片（`demo_cinema.mp4`）可由 FFmpeg（`libx264` baseline + 220 Hz 测试音）复现。

## 可选的评审并读提示

在可信检出目录用 Python 3.12+ 运行 `python -I -B tools/review_pair_advisory.py INPUT.json`。先按[评审流程](../docs/pr-review.md)核实产物来源和 PR，再将完整未改的 `review.json` 对象放入 `review`，独立核验的提交 SHA 放入 `head`，差异右侧有效行按路径映射为整数数组放入 `anchors`。离线工具无法认证产物或检查实时 PR。它复用角色和发现校验，输出含从零开始的来源编号的本地 JSON，不写文件、不联网，不改变去重或审批结果。

默认请求为空。只有获得外发授权并手工脱敏后才把 `authorized` 和 `redacted` 都设为 true。以字符串形式的发现编号为 `summaries` 的键，每项用短句填写触发条件 `trigger`、受影响行为 `behavior` 和证据 `evidence`，禁止写入代码、原评论、标识符或补丁。仅比较同文件、触发文字一致且来源角色无交集的两项。每个角色最多六项，每批最多 36 对。发送前按请求编号查重，回放总是返回空请求列表。逐条核对后只向指定工具传入 `arguments`，回执原文、路径和请求编号留在本地。

加 `--receipts RECEIPTS.json` 回放同序数组。每项含带编号的原始 `request` 和 `reply`，后者含 `isError=false` 及 `structuredContent`（model、answer、p_yes、confidence、needs_review、cost_usd、elapsed_ms）。输入无效或批次不符退出 1。查看本地 `pairs`，仅在置信度至少 0.9 且未标记复核时，肯定概率达到 0.9 才提示并读 `read_together`，不高于 0.1 才提示分开看 `separate`。其余逐项复核。合成测试运行 `python -I -B tools/test_review_pair_advisory.py`。

## 离线检查

在[仓库根目录](../README.zh-CN.md)用 Python 3.12 或更高版本执行。第一条只读，第二条在自动清理的临时目录中测试正常链接、断链、大小写错误、缺失目录和损坏文档的恢复。两条命令都只用标准库。

```sh
python tools/check_docs.py
python -B tools/test_check_docs.py
python -I -B tools/check_contract_matrix.py --json
python -B tools/test_check_contract_matrix.py
python -B tools/test_check_contract_gate.py
python -I -B tools/check_h1_preflight.py --help
python -B tools/test_check_h1_preflight.py
python -B tools/test_check_ci_workflows.py
python -I -B tools/check_design_tokens.py --json
python -B tools/test_check_design_tokens.py
```

`check_design_tokens.py` 是 KR1.1 WP-08 设计令牌的只读、fail-closed 离线门禁。它按检查器与 `SpatialDesignTokensV2` 中的 SHA-256 锚点（LF 归一化 Git blob 内容）校验 `packages/spatial-core/src/test/resources/design-system-upstream/` 下的 5 份上游快照，并将 `SpatialDesignTokensV2.kt` 的 WP-01 字段与 `design-tokens.json` 逐项比对：明/暗/Always-Dark 颜色、字体族与排版比例、字重、间距、圆角、控件矩阵、动效、图标库和角色域。任何缺失、无法解析、数值漂移或快照哈希不符均退出 1。它还会扫描 `apps/` 下 UI 源码（忽略注释、测试与构建产物）中的 `Color(0x...)`、`#RRGGBB`/`#RRGGBBAA` 与 `rgb()/rgba()` 字面量，并在掩码注释、字面量与 import 行后扫描 Kotlin 源码中的命名 `Color.<Name>` 访问（如 `Color.White`，类别 `named_color`；链式 `Color.Companion.<Name>` 规范化为 `Color.<Name>`，裸 `Color.Companion` 不命中）；既有迁移欠账仅由 `tools/design_token_color_whitelist.json` 豁免，条目必须带 `owner`、`expiresOn`（含当日 UTC 有效）和 `ticket`。当前实测基线为 18 处，覆盖 77 个扫描文件、5 个欠账文件（`color_int` 2、`hex_literal` 12、`rgba_literal` 0、`named_color` 4；较 WP-02A 迁移 `SpatialUiKit.kt`、WP-02A/WP-02B 新增 6 个 UI 文件前的 148 处 / 48 个扫描文件 / 11 个欠账文件下降 130 处，其中 WP-04 迁移 `StreamSurfaceWindow.kt` 与 `EmbeddedCockpitDecks.kt`、WP-07A 迁移 `DevToolsWindow.kt`、WP-03 迁移 `HomePage.kt` 与 `CockpitWingPanels.kt`、WP-06 迁移 `AgentVoiceAndHubUi.kt` 与 `VisualDashboardWindow.kt`）；数值随迁移递减，始终以 `check_design_tokens.py --json` 的实时输出为准。新增、超额、过期或陈旧白名单条目均退出 1；陈旧条目指允许上限大于当前实际出现次数（或指向已无对应违规的文件/字面量），欠账迁移后必须调低或删除。可用 `--base-state FILE` 改用基线 JSON 比对（此时不加载白名单，陈旧基线条目仅作信息报告），用 `--today YYYY-MM-DD` 固定到期判定日期。基线文件格式为 `{"schemaVersion": 1, "baseline": [{"file": "apps/...", "literal": "Color(0x...)", "count": 1}]}`，由 `hardcodedColors.occurrences` 按文件与字面量聚合得到。退出码：0 通过，1 失败（含缺失或非法输入），2 命令行用法错误。`--json` 输出单个确定性对象，包含 `ok`、`verdict`、`exitCode`、`upstreamLock`、`tokenParity`、`hardcodedColors`（基线计数、豁免数、违规与全部出现）和 `failures`。检查器不写任何文件。

`check_contract_matrix.py` 为只读离线检查（不联网、不启动 Gradle）。它通过 `tomllib` 解析 `apps/agent-workbench/gradle/libs.versions.toml`，按 YAML 结构解析 `.github/workflows/android.yml`，并对 Kotlin 源码做词法解析，核对 `com.aetherdesk:aether-client-sdk` 版本锁、`spatial-acp/1.1` 自描述协议与 31 项命令注册、A2A JSON-RPC 处理分支、MCP 客户端声明、Aether Agent Hub SDK 实引用（排除未使用 `import`）、Android 构建入口与工作流结构，以及绑定到明确生产文件和符号的上游冻结基线常量（`0.3.0`、`aether-tunnel/1`、`127.0.0.1:17860`）。依据 PR #38（`882ac39`，源提交 `a91048e`）与 `hitl_design.md` 第 439–441、462 行，ACP 基线已显式由 `spatial-acp/1.0` 升版至 `spatial-acp/1.1`（`spatial-acp/1.0` 仅保留作 wire 降级参数，绝不降级服务端安全门禁）：`catalogJson(ctx: ExecutionContext, protocolVersion: String = "spatial-acp/1.1")` 必须保持该精确默认值、发出唯一顶层 `put("protocol", protocolVersion)`、在 `putStringArray("capabilities", listOf(...))` 中声明 `urn:spatial-workbench:hitl:v1`、将 `commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }` 绑定为不可变且未遮蔽的 `val visible`，并成对发出 `put("count", visible.size)` 与 `putArray("tools", visible.map { ... })`；31 项 `registerAll()` 命令校验保持不变。三项冻结常量无论可见性如何，都必须在可达的生产代码中被引用：完全未被引用的声明，以及仅被文件内无其他位置可达的 `private` 函数或 `private` 属性引用的声明，都不能满足契约；恒假分支（`if (false)`、`if (!true)`、`if (false && true)`、`if (1 == 2)`）中的证据同样不能满足契约；条件会在括号、链式 `==`/`!=` 比较、中缀 `and`/`or`/`xor` 与 `equals`/`not` 调用上做常量折叠，因此 `(true) == false`、`true == true == false`、`true and false`、`true.equals(false)`、`true.not()` 同样被判为恒假；允许的生产类的 `companion object` 与全限定 `kotlin.String` 类型属于合法写法。A2A JSON-RPC 方法必须出现在带 `ctx: ExecutionContext` 参数的 `handleA2aJsonRpc` 重载的可达块体中，仅存在于其他重载、恒假分支或语句级 `throw` 之后的方法不能满足契约。缺失或漂移均以退出码 `1` 如实报告，不会记为通过。它是静态词法与结构检查，不等同于编译器或运行时行为证明。

[Android CI 工作流](../.github/workflows/android.yml)在推送到 `main`、针对 `main` 的 PR、每日 UTC `01:00` 巡检（`cron: "0 1 * * *"`，D6）及手动触发时并行运行独立的 `contract-matrix` 与 `android` 作业。两作业均以 `fetch-depth: 0` 拉取完整 Git 历史，确保 PR 基线防篡改对比不会因浅克隆静默跳过。工作流中的 action 必须固定到 40 位提交 SHA；吞错写法（`|| :`、`|| true`、`|| /bin/true`、`|| echo`、`|| (exit 0)`、`; true`、`; :`、`|| exit 0`、`; exit 0`、`set +euo`、`continue-on-error: true`、`if: false`、死分支及关键命令串联或管道）与绕过写法（`2>/dev/null`、`python -c`、`LD_PRELOAD`、`faketime`）会在所有作业中被检查器拒绝；藏在 shell 注释里的证据一律不计入。步骤级或工作流/作业级 `defaults.run` 的 `shell:` 覆盖只接受精确的预定义 `bash` 值（带前后空白即拒绝）。

契约检查按首席裁决 `chief:msg_233117bfc4b1`（D1–D9）与 `chief:msg_c5f24f8a5da3`（M1 退役归零）解耦为两层：

1. **真值层（`check_contract_matrix.py`）**：真值判定逻辑不变，始终如实报告 17 项冻结检查（PR #45 `5a889b4` 对齐三项 M1 冻结常量后，当前为 17 项 `ok` / 0 项 `missing`），任一项非 `ok` 均返回退出码 `1`，绝不将缺失或漂移伪装为 `ok`。
2. **外部阻塞门禁层（`check_contract_gate.py` + `check_h1_preflight.py`）**：基于受保护版本化 allowlist [`.github/scripts/contract-external-blockers.json`](../.github/scripts/contract-external-blockers.json)（D3，位于 `.github/scripts/`，提交标题须以 `ci:` 开头）做双向精确集合判定，并强制 `--base-allowlist`/`--base-state` fail-closed 防篡改、只增 `changelog`、不可变 `retiredBlockerHistory`（封堵删后重加重置计数）、逐项 `entryUpdatedAt`，且受保护脚本硬编码 `ALLOWED_EXTERNAL_BLOCKER_IDS` 仅允许 3 项 M1（`contract.a2a.baselineVersion` = `0.3.0`、`contract.tunnel.alpn` = `aether-tunnel/1`、`contract.gateway.loopback` = `127.0.0.1:17860`；D9）。当前 D1/D4/D9 取值：`MAX_HARD_TTL_DAYS = 14`、`MAX_CUMULATIVE_TTL_DAYS = 28`、`MAX_RENEWAL_COUNT = 2`，审批人为 chief + `@5102a`，T-48h 预警（`[EXPIRY SOON: <=2d]`），T+0 4h 升级 SLA（`[ESCALATE TO chief-assistant]`）。自 `policyVersion` `1.1.0`（`updatedAt = 2026-12-20`，`approvedBy` 与新增 `changelog` 的 `rulingRef` 均为 `chief:msg_c5f24f8a5da3`，原样保留 `1.0.0` 的 `chief:msg_233117bfc4b1` 记录）起，`contractBlockers` 已归零为 `[]`，3 项 M1 全部归档至 `retiredBlockerHistory`（`firstRecordedOn = 2026-12-20`、`maxRenewalCount = 0`、`retiredOn = 2026-12-20`）；`h1PreflightBlocker`（`mode: "keep_fail"`、`firstRecordedOn = entryUpdatedAt = 2026-12-20`、`upstreamCommittedEta = 2026-12-23`、`expiresOn = 2026-12-27`）保持生效。
3. **退出码语义**：`0`（`PASSED` / `READY`）、`1`（`FAIL_UNEXPECTED_NON_OK` 回归或 `H1_UPSTREAM_MISSING`）、`2`（`FAIL_STALE_ALLOWLIST` / `H1_ALLOWLIST_STALE`，上游交付后反向变红提醒清理）、`3`（`FAIL_ALLOWLIST_EXPIRED` / `H1_EXPIRED_ESCALATE_CHIEF`，UTC 超过 `expiresOn` 阻断并升级）、`4`（`FAIL_STATUS_OR_VALUE_MISMATCH`）、`5`（`FAIL_ALLOWLIST_INVALID`，Schema/未来日期/累计 TTL/凭据/基线状态异常）、`6`（`FAIL_CHECKER_ERROR`，真值脚本崩溃/超时/stderr 污染/JSON 损坏/17 项 ID 漂移/写盘失败）、`10`（`EXTERNAL_BLOCKED_NON_BLOCKING`，仅已登记未过期 M1 双向全等且 0 回归；默认 `strict` 返回 `10`，CI `ci-allow-documented-blockers` 返回 `0` 并输出 `::warning::` 与显式 `NOT PASS` 摘要）、`11`（`H1_BLOCKED_BY_UPSTREAM`，保留给 Option B）。

针对 H1（`com.aetherdesk:aether-client-sdk:0.8.4`），首席裁决 D2 选定 **Option A（`mode: "keep_fail"`）**：`tools/check_h1_preflight.py`（在 `python3 -I -B` 下通过 `importlib.util.spec_from_file_location` 显式加载同级 `check_contract_gate.py`，不污染 `sys.path`）校验精确固定非空 `.pom` 与 `.aar`/`.jar`，当 artifact 缺失时保持真实失败退出 `1`（到期后退出 `3` 升级首席），制品非空就位后放行 Gradle。在 `Preflight mavenLocal Aether SDK dependency` 之前，`android` 作业执行 `Download pinned Aether SDK 0.8.4 from aether-desk static dir` 步骤，仅通过无需凭据（零 `secrets.`/token）的公开 `raw.githubusercontent.com` 地址从 `5102a/aether-desk` 固定提交 `d08e1fda633a8ad3d09674634bfd5a9e56290613`（PR #68 `d08e1fd`，路径 `sdk/android/maven/com/aetherdesk/aether-client-sdk/0.8.4/`）拉取三件制品到暂存目录并逐一校验非空、字节数与精确 SHA-256：`curl` 下载失败时输出 `::error::H1_SDK_DOWNLOAD_FAILED ...` 并 `exit 1`，当 artifact 缺失、字节数或哈希不匹配时即输出 `::error::H1_SDK_PIN_MISMATCH ...` 并 `exit 1`（fail-closed），全部通过后再移入 `$HOME/.m2/repository/com/aetherdesk/aether-client-sdk/0.8.4/`：`aether-client-sdk-0.8.4.aar` 固定为权威 SHA-256 `b1ea910625662f50da6220f95f5456b9e446b0f370678c5e1f5232f2183dfce9`（9,019,170 bytes，与上游 `SHA256SUMS.txt` 一致，不含 HITL T+1）；`aether-client-sdk-0.8.4.module` 固定为 `dee70132c1565ae9fd1fa8647a15424311b3b1b3b1e684dc392a6efd2102fc5e`（与上游 `SHA256SUMS.txt` 一致）；`aether-client-sdk-0.8.4.pom` 固定为该不可变提交 raw Git blob（LF 换行）的实际 SHA-256 `636f44cf0f1c6fe67c6948f28b3e2393d198fba44bf195867c8f8d1ea3d658f3`（上游 `SHA256SUMS.txt` 所记 `28567220ef0341b15f31181e1a0823b1fb7ef9e61e8dca35d89d548f078d3af8` 系 Windows CRLF 副本哈希，与 LF Git blob 二者不可混写，亦严禁跨版本混用哈希）。`android` 作业按仓库 README 安装 Temurin JDK 21 与 Android SDK 35，以 `bash ./gradlew` 执行 `:spatial-core:test`、`:spatial-agent-core:test`、`:spatial-acp:test`、`:app:testDebugUnitTest`、`:app:lintDebug` 与 `:app:assembleDebug`（`--no-daemon --console=plain`），在 Gradle 之后用 `test -s` 断言 APK 与报告存在，在摘要中记录 `HEAD_SHA`/`MERGE_SHA`/`BASE_SHA`、预检状态、退出码、APK 字节大小及 SHA-256，并以 `if-no-files-found: error` 上传产物。`PICO_HOME` 仅 `pico-cli` 设备/模拟器工具需要，CI 中 Gradle JVM 任务不依赖它。

**分阶段窗口期现状（路线 A Stage 1–3）**：依据 D5，[文档工作流](../.github/workflows/docs.yml) 的 `CI Complete` 在 Stage 1–3 窗口期内仅校验 `docs` 与 `conventions`（暂不强绑定 `Android CI`）；同期 H1 受控 Maven 仓（D7）与分支保护 CODEOWNERS 强审（D8）仍待用户/首席决策。窗口期内 `Android CI` 作为可见检查运行：`Contract matrix` 在 17 项全 `ok` 与 allowlist 归零后为 `PASSED`（对任一回归硬阻断），而 `Android unit tests, lint and debug APK` 仍因 H1 Option A `keep_fail` 保持真实失败（Android 构建与 Gradle 单测尚未通过）；修改 `apps/`/`packages/`/`tools/` 的 PR 须由评审者人工核验 `Android CI` 结果。待 H1 解除后将在独立 Stage 4 PR 中恢复 `docs.yml` 的 `valid_android()` 强绑定。Gradle 依赖缓存亦待 H1 解除后再评估启用。

检查器确认根目录的 README.md、LICENSE、[贡献指南](../CONTRIBUTING.md) 和三个目录的 README.md 存在。它按磁盘上的实际拼写检查 Markdown 链接和图片的相对路径，包括尚未提交的文件。以源文档所在目录为起点，用 `/` 分隔，不要越出仓库或使用本机盘符、`file:` 链接。提交前确认新增的目标文件也已纳入版本控制。

检查器还会验证[技能清单](../.harness/skills.json)和 [AGENTS.md](../AGENTS.md) 中指向它的链接。它核对 schema 1、四项技能名称、SHA-256 格式和指南及检查器路径，无需安装技能。通过检查不代表已核实外部技能目录内容或实际加载情况。

请使用单行行内链接或单行引用定义。空格可写成 `%20`，也可用尖括号包住路径。检查器跳过围栏代码块和简单的行内代码，忽略外部网址、查询参数和页内锚点。它不验证完整 Markdown 语法、HTML、引用标签配对或带嵌套括号的链接。扫描跳过符号链接、目录联接和 node_modules。隐藏目录中仅检查 `.github` 目录及根目录下的 `.harness/skills.json`。

## AgentOS 契约消费方

运行 `python3 -I -B tools/agentos_contract_consumer/verify.py`，按已内置并经 SHA-256 锚定的 Schema 核对 `decision-receipt/v1`、`resource-lease/v1`、`action-receipt/v1` 的合成空间工作台样例，详见[目录说明](agentos_contract_consumer/README.zh-CN.md)。加 `--upstream <AgentOS 检出目录>` 可只读复核冻结的上游检出并回放其样例。它不写入任何文件。

## 排查问题

成功时检查器输出 `OK: layout and local Markdown paths`，退出码为 0。失败时退出码为 1。看到 `Missing file` 时检查目录和文件名。看到 `invalid local path` 时按文件名和行号核对目标、大小写和相对层级，修正后重跑。

文档使用 UTF-8 编码。遇到 `invalid UTF-8` 时，先保留本地修改，再对照完整副本检查报错文件是否被截断或使用了其他编码。修复后核对差异并重跑检查。检查器只报告错误，不会自动改写文件。
