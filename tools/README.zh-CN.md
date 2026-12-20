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
python -B tools/test_check_ci_workflows.py
```

`check_contract_matrix.py` 为只读离线检查（不联网、不启动 Gradle）。它通过 `tomllib` 解析 `apps/agent-workbench/gradle/libs.versions.toml`，按 YAML 结构解析 `.github/workflows/android.yml`，并对 Kotlin 源码做词法解析，核对 `com.aetherdesk:aether-client-sdk` 版本锁、`spatial-acp/1.1` 自描述协议与 31 项命令注册、A2A JSON-RPC 处理分支、MCP 客户端声明、Aether Agent Hub SDK 实引用（排除未使用 `import`）、Android 构建入口与工作流结构，以及绑定到明确生产文件和符号的上游冻结基线常量（`0.3.0`、`aether-tunnel/1`、`127.0.0.1:17860`）。依据 PR #38（`882ac39`，源提交 `a91048e`）与 `hitl_design.md` 第 439–441、462 行，ACP 基线已显式由 `spatial-acp/1.0` 升版至 `spatial-acp/1.1`（`spatial-acp/1.0` 仅保留作 wire 降级参数，绝不降级服务端安全门禁）：`catalogJson(ctx: ExecutionContext, protocolVersion: String = "spatial-acp/1.1")` 必须保持该精确默认值、发出唯一顶层 `put("protocol", protocolVersion)`、在 `putStringArray("capabilities", listOf(...))` 中声明 `urn:spatial-workbench:hitl:v1`、将 `commands.values.filter { policyEngine.isVisibleTo(ctx, it.spec.name) }` 绑定为不可变且未遮蔽的 `val visible`，并成对发出 `put("count", visible.size)` 与 `putArray("tools", visible.map { ... })`；31 项 `registerAll()` 命令校验保持不变。三项冻结常量无论可见性如何，都必须在可达的生产代码中被引用：完全未被引用的声明，以及仅被文件内无其他位置可达的 `private` 函数或 `private` 属性引用的声明，都不能满足契约；恒假分支（`if (false)`、`if (!true)`、`if (false && true)`、`if (1 == 2)`）中的证据同样不能满足契约；条件会在括号、链式 `==`/`!=` 比较、中缀 `and`/`or`/`xor` 与 `equals`/`not` 调用上做常量折叠，因此 `(true) == false`、`true == true == false`、`true and false`、`true.equals(false)`、`true.not()` 同样被判为恒假；允许的生产类的 `companion object` 与全限定 `kotlin.String` 类型属于合法写法。A2A JSON-RPC 方法必须出现在带 `ctx: ExecutionContext` 参数的 `handleA2aJsonRpc` 重载的可达块体中，仅存在于其他重载、恒假分支或语句级 `throw` 之后的方法不能满足契约。缺失或漂移均以退出码 `1` 如实报告，不会记为通过。它是静态词法与结构检查，不等同于编译器或运行时行为证明。

[Android CI 工作流](../.github/workflows/android.yml)在推送到 `main`、针对 `main` 的 PR 及手动触发时并行运行独立的 `contract-matrix` 与 `android` 作业。工作流中的 action 必须固定到 40 位提交 SHA；`|| :`、`|| true`、`|| /bin/true`、`|| echo`、`|| (exit 0)`、`; true`、`; :`、`|| exit 0`、`; exit 0`、`set +euo`、`continue-on-error: true`、`if: false` 禁用步骤、死分支以及关键命令上的串联或管道等吞错写法，会在所有作业中被检查器拒绝；藏在 shell 注释里的证据一律不计入。步骤级或工作流/作业级 `defaults.run` 的 `shell:` 覆盖只接受精确的预定义 `bash` 值（带前后空白即拒绝），H1 预检必须用 `-f` 校验每一个精确的固定制品文件名（`aether-client-sdk-0.8.4.pom` 与 `aether-client-sdk-0.8.4.aar` 或 `.jar`），并在每个此类判定的失败分支内 `exit 1`；目录（`-d`）判定与仅 `echo` 的检查一律不计入。`android` 作业按仓库 README 安装 Temurin JDK 21 与 Android SDK 35，统一以 `bash ./gradlew` 调用（仓库内 `gradlew` 保持 `100644`，Ubuntu runner 无需可执行位变更），以 `--no-daemon --console=plain` 执行 `:spatial-core:test`、`:spatial-agent-core:test`、`:spatial-acp:test`、`:app:testDebugUnitTest`、`:app:lintDebug` 与 `:app:assembleDebug`，在 Gradle 之后用 `test -s` 断言 APK 与报告存在，在摘要中记录 `HEAD_SHA`/`MERGE_SHA`/`BASE_SHA`、退出码、APK 字节大小及 SHA-256 哈希，并以 `if-no-files-found: error` 上传产物；产物名包含 head、merge 和 base SHA。[文档工作流](../.github/workflows/docs.yml)的 `CI Complete` 会等待并校验同一 PR head 的最新 Android CI，要求 `Contract matrix` 与 `Android unit tests, lint and debug APK` 两个作业均成功；任一失败则 `CI Complete` 失败。`PICO_HOME` 仅 `pico-cli` 的设备/模拟器工具需要，CI 中的 Gradle JVM 任务不设置也不依赖它。

两项上游阻塞保持真实失败，不以绕过处理。`com.aetherdesk:aether-client-sdk:0.8.4` 当前仅从 `mavenLocal()` 解析，托管 runner 无法获取，因此工作流在 Gradle 前执行明确预检，校验精确的固定制品文件名并给出失败提示。最小协调方案是由 AD 将该固定坐标发布到受控 Maven 仓库，或提供固定制品来源并配合 SHA-256 校验与仓库配置。三项冻结生产常量（`A2A_BASELINE = "0.3.0"`、`TUNNEL_ALPN = "aether-tunnel/1"`、`GATEWAY_ADDRESS = "127.0.0.1:17860"`）尚未在生产代码中交付，因此在显式将 ACP 基线升版至 `spatial-acp/1.1` 与按调用方 `visible` 裁剪后，契约矩阵如实报告 14/17 通过，上述三项常量仍为缺失；不接受注入假常量或放宽门禁。当前未启用 Gradle 依赖缓存，待 H1 依赖路径解除后再评估官方 `setup-gradle` 缓存。

检查器确认根目录的 README.md、LICENSE、[贡献指南](../CONTRIBUTING.md) 和三个目录的 README.md 存在。它按磁盘上的实际拼写检查 Markdown 链接和图片的相对路径，包括尚未提交的文件。以源文档所在目录为起点，用 `/` 分隔，不要越出仓库或使用本机盘符、`file:` 链接。提交前确认新增的目标文件也已纳入版本控制。

检查器还会验证[技能清单](../.harness/skills.json)和 [AGENTS.md](../AGENTS.md) 中指向它的链接。它核对 schema 1、四项技能名称、SHA-256 格式和指南及检查器路径，无需安装技能。通过检查不代表已核实外部技能目录内容或实际加载情况。

请使用单行行内链接或单行引用定义。空格可写成 `%20`，也可用尖括号包住路径。检查器跳过围栏代码块和简单的行内代码，忽略外部网址、查询参数和页内锚点。它不验证完整 Markdown 语法、HTML、引用标签配对或带嵌套括号的链接。扫描跳过符号链接、目录联接和 node_modules。隐藏目录中仅检查 `.github` 目录及根目录下的 `.harness/skills.json`。

## 排查问题

成功时检查器输出 `OK: layout and local Markdown paths`，退出码为 0。失败时退出码为 1。看到 `Missing file` 时检查目录和文件名。看到 `invalid local path` 时按文件名和行号核对目标、大小写和相对层级，修正后重跑。

文档使用 UTF-8 编码。遇到 `invalid UTF-8` 时，先保留本地修改，再对照完整副本检查报错文件是否被截断或使用了其他编码。修复后核对差异并重跑检查。检查器只报告错误，不会自动改写文件。
