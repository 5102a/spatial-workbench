# Spatial Workbench 主线 OKR 阶段执行状态（2026-12-22）

版本 1.0 · 2026 年 12 月 22 日 · SPATIAL-OKR-EXECUTION-20261222

**性质与口径**　本文件以 [SPATIAL-MAINLINE-20261220.md](SPATIAL-MAINLINE-20261220.md) 为唯一口径，汇总 16 条 KR 与 29 项验收的阶段状态、已合入证据、未验证边界与残余风险；不新增、不重编 KR 或验收项。**`OKR-GOAL-COMPLETE.md` 未创建，本阶段未宣称 OKR 全部完成**；本文件只是阶段执行状态与证据汇总。

**基线与时间**　截至 `main` 提交 `4f823f1e`（PR #94 合入后；核对日期 2026-12-22，CST）。PR #33–#94 的关键里程碑已合入，当前无未合并 PR。

**证据口径**　只认仓库可见的提交、PR、测试计数、检查器输出与 CI 运行记录。离线 JVM、源码契约、合成夹具与云 CI 证据**不等于** Compose 运行时、PICO 真机、真实媒体/SAF/MediaPlayer、真实 Host/串流、远端/语音端到端或新版 AD 端到端。仓库外设备侧记录仅作过程参考，不改变分层。设计系统与治理边界见 [apps/agent-workbench/DESIGN_SYSTEM.md](../apps/agent-workbench/DESIGN_SYSTEM.md) 与 [docs/control-partition.md](control-partition.md)。

## 1. 阶段状态汇总

### 1.1 29 项验收分层

| 分层 | 数量 | 验收项 |
| --- | --- | --- |
| 通过 | 0 | — |
| 部分 | 17 | BASE-01、BASE-02、HUB-02、HUB-04、GUARD-01、GUARD-02、SPACE-01、SPACE-03、SPACE-04、MEDIA-01、MEDIA-02、MEDIA-03、MEDIA-04、REVIEW-01、REVIEW-02、REVIEW-03、REVIEW-04 |
| 缺口阻塞 | 1 | SPACE-02 |
| 等待新版 AD | 11 | LINK-01、LINK-02、LINK-03、LINK-04、LINK-05、HUB-01、HUB-03、GUARD-03、MULTI-01、MULTI-02、MULTI-03 |

### 1.2 16 条 KR 状态

| 阶段状态 | 数量 | KR |
| --- | --- | --- |
| 进行中 | 1 | KR3.1 |
| 进行中-部分 | 4 | KR1.1、KR3.2、KR3.3、KR3.4 |
| 部分 | 5 | KR1.3、KR1.4、KR1.5、KR1.7、KR1.8 |
| 等待新版 AD | 6 | KR1.2、KR1.6、KR2.1、KR2.2、KR2.3、KR2.4 |

0 项验收达到“通过”；16 条 KR 均未完成独立验收闭环。

### 1.3 29 项验收速览

| 验收编号 | 主责 KR | 状态 | 证据与缺口摘要 |
| --- | --- | --- | --- |
| BASE-01 | KR1.1 | 部分 | PR #52–#57 设计系统 v2、#61/#62/#69 审批与控制中心、#71–#81 国际化/响应式/焦点、#82/#84/#87；按 BASE-01 复验基线 `dd63507b`（历史证据，未在后续 main 重跑）：离线 JVM 29 个纯 Kotlin/JUnit 测试类共 252 测试通过；无 Compose 运行时与真机四场景（窄窗、字体放大、语言切换、错误恢复）证据 |
| BASE-02 | KR1.1 | 部分（等待新版 AD） | SDK 0.8.4（PR #34）、H1 SDK pin（#44）、M1 常量对齐（#45）、路线 A 门禁与契约矩阵（#40–#43、#47、#48）、WP-08 设计令牌检查器（#50）；新版 AD 匹配/不兼容/迁移/回滚未开始 |
| LINK-01 | KR1.2 | 等待新版 AD | PR #35 串流中心、#62 控制中心布局；真实 AD 授权清单映射未开始 |
| LINK-02 | KR1.2 | 等待新版 AD | 代码含键鼠/预览与重连策略；真实首帧加有效输入、首次可操作 P50≤10 秒/P95≤15 秒未测 |
| LINK-03 | KR1.2 | 等待新版 AD | 重连策略 1/2/4 秒共 3 次与断连/重连界面；恢复首帧 P50≤2 秒/P95≤5 秒、取消 P95≤100 毫秒、零遗留会话未测 |
| LINK-04 | KR1.2 | 等待新版 AD | 输入桥与焦点代码；真实远端键鼠、系统快捷键、剪贴板传递、失焦/断线释放零卡键未验 |
| LINK-05 | KR1.2 | 等待新版 AD | 无逐台逐屏对照矩阵；需 AD 底册与真机 |
| HUB-01 | KR1.3 | 等待新版 AD | WP-06 状态矩阵 PR #55、本地任务矩阵/只读面 PR #65；真实发现、同名、未授权、离线清单未验 |
| HUB-02 | KR1.3 | 部分 | PR #65 `369f7fb`（复核 PASS_WITH_NOTES 0B/0M/0m + 2 备注）、PR #76 响应式；Compose 运行时/真机渲染、Android 持久化、真实目标端记录未验 |
| HUB-03 | KR1.3 | 等待新版 AD | 无真实派发、并行、取消与不重复派单证据 |
| HUB-04 | KR1.3 | 部分 | PR #61 审批浮层、#65 只读任务/成果面、#76 语音响应式、#82 提示分类、#87 接线契约测试；真实语音、工具回执、成果返回待新版 AD |
| GUARD-01 | KR1.4 | 部分 | PR #38/#58/#59/#60/#61/#69/#82；`HitlSecurityGateTest` 28 测试；`HitlApprovalSpec.BACKEND_ENFORCED=false`，跨端执行、撤权、交还未验 |
| GUARD-02 | KR1.4 | 部分 | PR #63 脱敏加固、#64 确定性拦截验收（`HitlDangerInterceptionAcceptanceTest` 4 测试，89/89 拦截、副作用 0）；真实服务端拒绝记录、断线补送、跨设备复用、撤权未验 |
| GUARD-03 | KR1.4 | 等待新版 AD | 无真实两路接管与交还证据 |
| SPACE-01 | KR1.5 | 部分 | PR #66 `726795e`（`SpaceLayoutRestoreContract`、生命周期接线、SharedPreferences fail-closed 编解码；复核 PASS 0B/0M/0m；`SpaceLayoutRestoreTest` 20 测试）；真机/Compose 运行时、真实持久化、WindowContainer 几何未验 |
| SPACE-02 | KR1.5 | 缺口阻塞 | `HostSafetyOrb` 主源码调用点 0；WP-05 宿主集成待 PICO/AD 宿主 API 与输入隔离冻结；真机手眼、误触、追踪丢失需佩戴者 |
| SPACE-03 | KR1.5 | 部分 | PR #66 场景切换状态保持与生命周期快照恢复；视觉舒适度、追踪、体感未验，需真机佩戴 |
| SPACE-04 | KR1.5 | 部分 | PR #66 离开/恢复快照与在线/离线/待决定三路重入模型、fail-closed、不自动重放旧操作（`SpaceSnapshotPrefsCodecTest` 11 测试）；真实 PICO 生命周期、跨进程、真实持久化未验 |
| MULTI-01 | KR1.6 | 等待新版 AD | 无真实双设备并行证据 |
| MULTI-02 | KR1.6 | 等待新版 AD | 无真实多显示器逐屏绑定、交换、移除、缩放证据 |
| MULTI-03 | KR1.6 | 等待新版 AD | 无真实单路失效、重连、资源释放证据 |
| MEDIA-01 | KR1.7 | 部分 | PR #68 `90e275b` 本地选片/离线播放/暂停恢复/取消/拒绝权限不误读；复核 PASS_WITH_NOTES 0B/0M/2m + 既有 m3；真实 SAF/MediaPlayer/真机播放未验 |
| MEDIA-02 | KR1.7 | 部分 | PR #68 错误分类/安全提示/fail-closed 脱敏与远端 `NOT_IMPLEMENTED_UPSTREAM` 标注；真实网络源与 Agent 成果返回待新版 AD |
| MEDIA-03 | KR1.7 | 部分 | PR #68 自由窗口/影院状态机、状态保持、暂停/进度/音量与单实例控制；真机舞台/影院切换未验 |
| MEDIA-04 | KR1.7 | 部分 | PR #68 提醒优先级稳定排序/去重上限/有界音量闪避与精确恢复/零自动批准；PR #83 `0eccd5a` 收口提醒 Minor；`CinemaTaskReminderTest` 13 测试；真实提醒源与真机音量未验 |
| REVIEW-01 | KR1.8 | 部分 | PR #67 `276fbf9` 本地两版作品/版本/来源映射与 UI 接线、#71/#72 双语化；真实远端任务打开与 Compose 真机渲染未验 |
| REVIEW-02 | KR1.8 | 部分 | PR #67 时间点/区域意见模型、版本绑定、歧义更正、保存重开、#79 行响应式；真实媒体与真机未验 |
| REVIEW-03 | KR1.8 | 部分 | PR #67 同轮修改请求幂等、两版对照、跨源 fallback 去除与远端 `NOT_IMPLEMENTED_UPSTREAM`；PR #85 `53c73ce` 语义决策、#88 `855a784` 测试；真实回执与远端派发待新版 AD |
| REVIEW-04 | KR1.8 | 部分 | PR #67 待看/需修改/通过绑定所选版本、显式确认、切版清零、零自动批准与 6 项禁止动作禁用；真机与远端未验 |

## 2. 逐条 KR 与验收清单

### KR1.1　SDK、设计系统和可达性

- **主责验收**：BASE-01、BASE-02
- **阶段状态**：进行中-部分
- **BASE-01（部分）**：设计系统 v2 与入口迁移已合入 PR #36、#49–#57；HITL 审批浮层 PR #61 `4b51087`、控制中心 16:9 布局 PR #62 `de37e01`、P1-C Minor PR #69 `9d2e20a`；BASE-01 国际化 PR #71 `e45efd7`、#72 `d237ee2`，焦点所有权契约 PR #73 `008f7d9`，响应式 R-0 至 R-3c PR #74 `1842c2d`、#75 `43eae47`、#76 `bf8c6bb`、#77 `d1d32ee`、#78 `cbe0509`、#79 `719aaa0`、#80 `2c79980`、#81 `0cb7576`；审批提示分类 PR #82 `9ebfa11`，源码契约测试加固 PR #84 `c08bd0e`，审批播报接线契约测试 PR #87 `fbfa363`。按 BASE-01 复验基线 `dd63507b`（历史证据，未在后续 main 重跑）：离线 JVM 29 个纯 Kotlin/JUnit 测试类共 252 测试通过，当时另有 25 个 Compose/Android 测试类未能在离线环境逐类复跑，现由 CI `:app:testDebugUnitTest` 全量套件覆盖。设计令牌检查器 `check_design_tokens.py --json` 当前 PASSED：132 字段 parity、上游锁通过、硬编码色 18 处/77 个扫描文件/5 个白名单文件（waived 18、stale 0、violations 0）。
- **BASE-02（部分，等待新版 AD）**：当前 SDK 0.8.4（PR #34 `44ddb94`）、H1 SDK 静态目录 pin（PR #44 `e7f22c9`）、M1 冻结常量对齐（PR #45 `5a889b4`）、外部阻塞 allowlist 归零（PR #46 `115a623`）、路线 A 门禁与契约矩阵（PR #40 `a54ca63`、#41 `8ae9aae`、#42 `ebbf0e1`、#43 `c2b0845`、#47 `fddd792`、#48 `22cbc30`）；`check_contract_matrix.py --json` 17/17 项 ok。H1 的 `mavenLocal()` 依赖与 M1 冻结常量未交付时保持真实失败，不注入假常量。
- **未验证边界**：Compose 运行时渲染与焦点遍历、按键激活、系统字体缩放（`fontScale`/`WindowSizeClass`/`LocalConfiguration` 仍未接入）、真机窄窗/字体放大/语言切换/错误恢复四类场景；新版 AD 版本匹配、不兼容正反例、迁移与回滚。
- **下一步/等待条件**：真机 BASE-01 矩阵需用户物理操作；等待新版 AD 可消费制品与兼容资料后开展版本匹配、迁移与回滚验证，不提前适配。

### KR1.2　设备发现和可操作串流

- **主责验收**：LINK-01、LINK-02、LINK-03、LINK-04、LINK-05
- **阶段状态**：等待新版 AD
- **证据**：串流中心 PR #35 `68bbb7b`、SDK 0.8.4 PR #34、控制中心布局 PR #62 `de37e01`；代码保留 `AetherReconnectPolicy`（1/2/4 秒共 3 次）与断连/错误横幅/重连界面。真实 AD 设备清单、首帧、远端输入与逐台逐屏矩阵均无仓库内证据。
- **未验证边界**：授权设备清单映射与重名不串线；真实首帧加有效输入的双条件与首次可操作时长；恢复首帧 P50≤2 秒/P95≤5 秒、取消 P95≤100 毫秒；键鼠/滚动/系统快捷键/剪贴板双向传递与释放零卡键；三项覆盖率按同一底册达到 100%。
- **下一步/等待条件**：等待新版 AD SDK 与兼容资料；首批完成清单映射、首帧、输入及恢复验证，再按 LINK-05 逐设备逐显示器对照。

### KR1.3　全网 Agent 和任务状态

- **主责验收**：HUB-01、HUB-02、HUB-03、HUB-04
- **阶段状态**：部分
- **HUB-01（等待新版 AD）**：WP-06 Agent Hub 状态矩阵 PR #55 `b5461e7`、本地任务矩阵/只读面 PR #65 `369f7fb`；真实跨设备发现、同名、未授权与离线清单待上游。
- **HUB-02（部分）**：PR #65 `369f7fb` 合入本地任务状态矩阵、离线/过期/未知 fail-closed、任务标识映射与只读界面；异模型复核 PASS_WITH_NOTES 0B/0M/0m 加 2 项非阻塞备注；`LocalAgentHubTaskTest` 9 测试；PR #76 `bf8c6bb` 补窄窗响应式。
- **HUB-03（等待新版 AD）**：无真实派发、并行、取消与不重复派单证据。
- **HUB-04（部分）**：PR #61 `4b51087` 审批浮层、PR #65 `369f7fb` 只读任务/成果面、PR #76 `bf8c6bb` 语音区响应式、PR #82 `9ebfa11` 审批提示分类、PR #87 `fbfa363` 播报接线契约测试。
- **未验证边界**：Compose 运行时与真机渲染、Android 持久化、真实目标端记录、真实语音端口、工具回执与成果返回、真实全网发现与派发。
- **下一步/等待条件**：本地继续补离线/过期/未知语义边界与只读成果入口测试；真实发现、派发、取消、语音、工具与成果返回等待新版 AD 联调。

### KR1.4　人工接管、审批和权限

- **主责验收**：GUARD-01、GUARD-02、GUARD-03
- **阶段状态**：部分
- **GUARD-01（部分）**：HITL P0 安全闸门 PR #38 `882ac39`、MCP/沙箱加固 PR #58 `e9e20e7`、fail-closed 偏好与本地策略执行 PR #59 `c4a5325`、P1-B Minor PR #60 `3a0c96c`、审批浮层 UI PR #61 `4b51087`、P1-C Minor PR #69 `9d2e20a`、提示分类 PR #82 `9ebfa11`；`HitlSecurityGateTest` 28 测试。`HitlApprovalSpec.BACKEND_ENFORCED=false`，当前为 UI 预接线，不是服务端闭环。
- **GUARD-02（部分）**：MCP URL 与错误片段脱敏 PR #63 `5be1e1e`（复核 PASS_WITH_NOTES 0B/0M/1m，保留 1 项已接受的构造性残余）；确定性危险调用拦截验收 PR #64 `3b11c07`（`HitlDangerInterceptionAcceptanceTest` 4 测试，89/89 拦截、副作用 0，复核 PASS 0B/0M/0m 加 1 项非阻塞建议）。
- **GUARD-03（等待新版 AD）**：无真实两路任务接管、停止新增输入、交还再继续的证据。
- **未验证边界**：真实服务端拒绝记录、跨设备复用、重复批准、断线补送、改参数、临时撤权、跨端执行与交还；`BACKEND_ENFORCED=false` 下的 T+1 后端强制映射等待 AD。
- **下一步/等待条件**：本地可继续补离线审批/脱敏边界测试；跨端执行、撤权与交还等待新版 AD 联调。

### KR1.5　PICO 原生空间交互和现场恢复

- **主责验收**：SPACE-01、SPACE-02、SPACE-03、SPACE-04
- **阶段状态**：部分（SPACE-02 阻塞）
- **SPACE-01（部分）**：PR #66 `726795e` 合入 `SpaceLayoutRestoreContract`、生命周期接线与 SharedPreferences fail-closed 编解码；异模型复核 PASS 0B/0M/0m；`SpaceLayoutRestoreTest` 20 测试。
- **SPACE-02（缺口阻塞）**：`HostSafetyOrb` 主源码调用点 0；WP-05 Safety Orb 宿主集成等待 PICO/AD 宿主 API 与输入隔离冻结；手眼协同、追踪丢失、误触与替代入口需真机佩戴者确认。
- **SPACE-03（部分）**：PR #66 `726795e` 合入场景切换状态保持与生命周期快照恢复；视觉舒适度、追踪与体感未实测。
- **SPACE-04（部分）**：PR #66 `726795e` 合入离开/恢复快照与在线/离线/待决定三路重入模型、fail-closed 与不自动重放旧操作；`SpaceSnapshotPrefsCodecTest` 11 测试。
- **未验证边界**：Compose/PICO 运行时、真实 SharedPreferences 持久化与损坏恢复、跨进程生命周期、WindowContainer 几何、视觉舒适度/追踪/体感。
- **下一步/等待条件**：SPACE-02 等待宿主 API 与输入隔离冻结；真机佩戴与生命周期验证需用户物理操作；本地可继续补持久化损坏与状态保持边界测试。

### KR1.6　多设备、多屏并行与输入隔离

- **主责验收**：MULTI-01、MULTI-02、MULTI-03
- **阶段状态**：等待新版 AD
- **证据**：代码保留多实例串流容器、显示器选择与错误横幅；无真实双设备、双屏或单路故障注入的仓库内证据。
- **未验证边界**：两台获准设备并行隔离与错误输入 0；多显示器逐屏绑定、交换、移除、缩放与点击准确；单路失效时另一路不中断、旧事件不串目标、资源按路释放。
- **下一步/等待条件**：等待新版 AD 接入，与 KR1.2 同批验证；当前不重写串流、选屏或会话接入层。

### KR1.7　本地内容与空间影院

- **主责验收**：MEDIA-01、MEDIA-02、MEDIA-03、MEDIA-04
- **阶段状态**：部分
- **MEDIA-01（部分）**：PR #68 `90e275b` 合入本地选片、离线播放、暂停恢复、取消与拒绝权限不误读、播放引擎真实授权校验；异模型复核 PASS_WITH_NOTES 0B/0M/2m 加既有 m3；`MediaErrorRedactionTest` 10 测试、`MediaWiringContractTest` 5 测试。
- **MEDIA-02（部分）**：PR #68 合入本地错误分类、安全提示、fail-closed 诊断脱敏与远端成果 `NOT_IMPLEMENTED_UPSTREAM` 标注；真实网络媒体源与 Agent 成果返回待新版 AD。
- **MEDIA-03（部分）**：PR #68 合入本地自由窗口/影院状态机、状态保持、暂停/进度/音量与单实例控制；`CinemaModeControllerTest` 5 测试；真机舞台/影院切换与音频行为未验。
- **MEDIA-04（部分）**：PR #68 合入提醒优先级稳定排序、去重上限、有界音量闪避与精确恢复、零自动批准与源码契约；PR #83 `0eccd5a` 收口 KDoc 与参数解析 Minor（复核 PASS 0B/0M/0m）；`CinemaTaskReminderTest` 13 测试。
- **未验证边界**：真实 SAF 选片、MediaPlayer 播放、舞台/影院切换、环境亮度与音量、真实提醒源与 Agent 事件、真机音频行为。
- **下一步/等待条件**：真机 SAF/MediaPlayer/舞台与音量验证需用户物理操作；真实网络源、成果返回与任务提醒源等待新版 AD。

### KR1.8　AIGC 成果查看与验收

- **主责验收**：REVIEW-01、REVIEW-02、REVIEW-03、REVIEW-04
- **阶段状态**：部分
- **REVIEW-01（部分）**：PR #67 `276fbf9` 合入本地两版作品/版本/来源映射、同名版本区分、目录与 UI 接线；PR #71 `e45efd7`、#72 `d237ee2` 完成 Review 面板双语化（`ReviewWorkspaceCopyTest` 9 测试）；异模型复核 PASS 0B/0M/0m 加 2 项非阻塞观察。
- **REVIEW-02（部分）**：PR #67 合入暂停选时间点/区域意见模型、版本归属绑定、歧义更正、保存重开与 UI 接线；PR #79 `719aaa0` 行响应式（`ReviewResponsiveSourceTest` 8 测试）。
- **REVIEW-03（部分）**：PR #67 合入同轮修改请求幂等、前后两版对照、跨源 fallback 去除与远端 `NOT_IMPLEMENTED_UPSTREAM` 标注；PR #85 `53c73ce` 按当前版本收窄对照范围并在缺失状态时给出 warning，PR #88 `855a784` 补 warning 后成功提示清除 `isWarning` 的断言（`ReviewVersionComparisonDecisionTest` 3 测试）。
- **REVIEW-04（部分）**：PR #67 合入待看/需修改/通过绑定所选版本、显式确认、切版清零、零自动批准与 6 项禁止动作禁用（`ReviewDecisionTest` 3 测试）。
- **未验证边界**：Compose 真机渲染、真实媒体时间轴/区域定位、真实版本时长变化、真实回执丢失与重复点击、远端修改请求派发、重进保持与外部动作计数。
- **下一步/等待条件**：真机 Compose 渲染与真实媒体定位需用户物理操作或设备切片；远端任务、回执与派发等待新版 AD。

### KR2.1　串流帧率与抖动

- **主责验收**：LINK-02、MULTI-01、SPACE-03
- **阶段状态**：等待新版 AD
- **证据**：无仓库内性能测量；量化门槛保留（静态多窗、快速视频、连续交互各 3 轮 × 60 秒；P95 抖动下降至少 20%，掉帧率下降至少 50%，P99 抖动回退不超过 5%）。
- **未验证边界**：真实串流帧率、抖动、掉帧与慢帧；当前无真机性能基线。
- **下一步/等待条件**：新版 AD 联调后按同设备、同画质、同码率、同刷新率与同场景复测并保留慢帧。

### KR2.2　解码与呈现延迟

- **主责验收**：LINK-02、MULTI-02
- **阶段状态**：等待新版 AD
- **证据**：无仓库内性能测量；门槛保留（编码至呈现内部延迟与外部相机实测延迟的中位数及 P95 分别降低至少 15%，获准硬解路径覆盖 100%）。
- **未验证边界**：内部与外部延迟校准、硬解路径覆盖率；既有设备侧记录仅说明解码器空壳，不构成性能证据。
- **下一步/等待条件**：新版 AD 联调后分别校准内部与外部延迟，并冻结绝对阈值。

### KR2.3　剪贴板、快捷键和按键释放

- **主责验收**：LINK-04、MULTI-03、GUARD-03
- **阶段状态**：等待新版 AD
- **证据**：无真实往返/注入测量；门槛保留（往返与快捷键正确率 100%；剪贴板 P95 不超过 300 毫秒；失焦等场景 100 毫秒内释放；100 轮注入零残留、零卡键）。
- **未验证边界**：各方向剪贴板传递、系统快捷键、修饰键中断与释放；缺一个方向时单列，不报告双向通过。
- **下一步/等待条件**：新版 AD 联调后测量；首轮真机测量后冻结阈值。

### KR2.4　重连、内存和功耗

- **主责验收**：LINK-03、MULTI-03、MEDIA-03
- **阶段状态**：等待新版 AD
- **证据**：无仓库内性能测量；门槛保留（100 轮故障注入、退避合规 100%、零遗留会话；恢复首帧 P50≤2 秒/P95≤5 秒；取消 P95≤100 毫秒；空闲、串流、Agent、语音各 30 分钟 × 3，峰值内存增长至多 10%，平均功耗增长至多 5%，无新增未解释热降频）。
- **未验证边界**：真实退避合规、恢复首帧、取消延迟、内存与功耗、热降频；既有断连/重连界面记录不替代精确打点与性能测量。
- **下一步/等待条件**：新版 AD 联调后按同一设备与设置复测；不得用缩短时长、关闭功能或降低画质换取达标。

### KR3.1　开发到独立验收

- **主责验收**：BASE-01、HUB-04、REVIEW-04
- **阶段状态**：进行中
- **证据**：回执校验器 PR #39 `2f642f6`、PICO 证据采集器 PR #37 `d52a5c1`、确定性拦截验收 PR #64 `3b11c07`；P0 静态追踪矩阵（6 项 P0：accepted 0、blocked 1、unverified 5）；首轮基线已冻结：开发到独立验收周期 P50=106.85 分钟（n=35，PR #36–#70）；严格 P0 逃逸率为 data_insufficient（无发布后观察窗、分母 0，不宣称 ≤5% 达标）；替代观测为首轮复核 FAIL 8/35=22.86%、B/M 7/35=20.00%、合并前异模型复核 34/35=97.14%、最终 35/35=100%。PR #62–#94 均经异模型只读复核后合入。
- **未验证边界**：后续周期缩短至少 30% 尚无后续对比窗口；严格 P0 逃逸率仍缺发布后观察窗与分母。
- **下一步/等待条件**：预注册后续对比窗口后度量，不得事后挑样本；每个切片继续独立复核，同一执行者不独立验收自己的改动。

### KR3.2　SDK 与 Agent 契约

- **主责验收**：BASE-02、HUB-01、GUARD-02
- **阶段状态**：进行中-部分
- **证据**：路线 A Stage 1–4（PR #40 `a54ca63`、#41 `8ae9aae`、#42 `ebbf0e1`、#43 `c2b0845`、#47 `fddd792`、#48 `22cbc30`）、H1 pin PR #44 `e7f22c9`、M1 常量 PR #45 `5a889b4`、allowlist 归零 PR #46 `115a623`、WP-08 设计令牌检查器 PR #50 `81bc01b`；PR #33 `06ecee5` 含 31 工具 ACP、A2A Hub 与双工语音基线；`check_contract_matrix.py --json` 17/17 项 ok；PR #63 脱敏/安全测试、#65 本地 HUB 编解码、#67 评审编解码已合入。
- **未验证边界**：H1 `mavenLocal()` SDK 依赖与 M1 冻结常量未交付，相关门禁保持真实失败；31 项能力、FFI、A2A、MCP、审批与工件契约的真实上游对齐；版本未知时不得声称已支持。
- **下一步/等待条件**：维持离线契约门禁与真实失败边界，不注入假常量、不跳过检查；等待 AD 实际交付后核对版本与兼容范围。

### KR3.3　模拟器和真机回归

- **主责验收**：SPACE-02、SPACE-03、MULTI-01、MEDIA-01
- **阶段状态**：进行中-部分
- **证据**：证据采集器 PR #37 `d52a5c1`、回执校验器 PR #39 `2f642f6`；PR #62 `de37e01` 为控制中心布局修复（设备侧过程记录不在仓库内）；PR #66/#67/#68 新增本地模型与接线均仅离线 JVM/CI 证据，需真机回归。
- **未验证边界**：6 项真机剧本待 Host/Gateway 可交互；手眼追踪、透视、双目舒适度与热表现尚未实测；每个候选的必需模拟器/真机项可追溯性尚未闭环。
- **下一步/等待条件**：真机佩戴与交互验证需用户物理操作；Host/Gateway 联调等待新版 AD；每个候选保留必需模拟器/真机项与过期/缺失回执检查。

### KR3.4　构建和交付效率

- **主责验收**：BASE-02、SPACE-04、REVIEW-01
- **阶段状态**：进行中-部分
- **证据**：路线 A 门禁与必需检查已生效；PR #62–#68 合并前均为 5/5 检查通过；Q1–Q13 的 PR #82–#94 同样通过 5 项检查与 main push CI。首轮基线已冻结：冷流水线（PR #47–#71 最终 head 成功 Android 作业）P50=4.12 分钟（n=25），首次干净子集 n=21 P50=4.12 分钟；docs 工作流 wall P50=4.33 分钟（n=21）；近期 PR #62–#71 n=10 P50=4.51 分钟；main push n=23 P50=4.32 分钟；必需检查 3 项（conventions、docs、CI Complete）36/36=100%，全套 5 项 26/36，强绑定代际 PR #47–#71 25/25；APK debug 基线 61,645,137 字节（58.79 MiB，main `e45efd75`）；暖构建与严格不稳定用例率为 data_insufficient（观测 0/65=0%，但 95% 上界 4.50% 大于 2%）；外部瞬态失败 5/65=7.69%（4 次 Maven Central 429、1 次依赖解析失败）。
- **未验证边界**：暖构建中位数缩短至少 25%、冷流水线中位数缩短至少 20% 的后续对比窗口；严格不稳定用例率；包体不超过基线或获准预算的后续对比。
- **下一步/等待条件**：预注册后续对比窗口后测量；不减少测试、静态检查、ABI 或变体，不以跳过检查换取通过。

## 3. 已收口验证证据摘要

### 3.1 合入 PR 里程碑（#33–#94）

| 批次 | PR 与短提交 | 内容 |
| --- | --- | --- |
| 基础能力与安全闸门 | #33 `06ecee5`、#34 `44ddb94`、#35 `68bbb7b`、#36 `9a6af7a`、#37 `d52a5c1`、#38 `882ac39`、#39 `2f642f6` | 内置 Agent 与 31 工具 ACP/A2A/语音、SDK 0.8.4、串流中心、设计令牌 v2 内核、PICO 证据采集器、HITL P0 安全闸门、KR3.1 回执校验器 |
| 路线 A 门禁与契约 | #40 `a54ca63`、#41 `8ae9aae`、#42 `ebbf0e1`、#43 `c2b0845`、#44 `e7f22c9`、#45 `5a889b4`、#46 `115a623`、#47 `fddd792`、#48 `22cbc30` | 契约矩阵检查器与 Android CI 加固、ACP 契约基线升版、外部阻塞门禁层、H1 SDK pin、M1 冻结常量、allowlist 归零、Android CI Complete 强绑定与 docs 工作流恢复 |
| 设计系统 v2 迁移 | #49 `7f21c4d`、#50 `81bc01b`、#51 `be218f2`、#52 `327bf37`、#53 `7270b8c`、#54 `2d9f1bb`、#55 `b5461e7`、#56 `6467079`、#57 `4546064` | WP-02B 专用组件、WP-08 令牌与硬编码色检查器、WP-02A 基础原语、WP-07A 诊断 DevTools、WP-04 串流与驾驶舱、WP-03 首页与侧翼、WP-06 Agent Hub 与 HITL 预接线、WP-07B 文档收口、KR1.1 Minor 清理 |
| HITL 与本地功能 | #58 `e9e20e7`、#59 `c4a5325`、#60 `3a0c96c`、#61 `4b51087`、#62 `de37e01`、#63 `5be1e1e`、#64 `3b11c07`、#65 `369f7fb`、#66 `726795e`、#67 `276fbf9`、#68 `90e275b`、#69 `9d2e20a` | MCP/沙箱加固、fail-closed 偏好与本地策略执行、P1-B Minor、审批浮层、控制中心布局、脱敏加固、确定性拦截验收、本地 HUB 任务矩阵与只读面、空间布局恢复契约与生命周期接线、本地两版评审模型与 UI 接线、本地影音选片/播放/提醒、P1-C Minor |
| 主线文档与 BASE-01 整改 | #70 `dd63507`、#71 `e45efd7`、#72 `d237ee2`、#73 `008f7d9`、#74 `1842c2d`、#75 `43eae47`、#76 `bf8c6bb`、#77 `d1d32ee`、#78 `cbe0509`、#79 `719aaa0`、#80 `2c79980`、#81 `0cb7576` | 主线文档入库；Review 面板双语化与英文 wire 错误；焦点所有权契约；响应式断点分类器；公共控件与按钮文本弹性；审批 Sheet 与语音 Hub 响应式；首页布局响应式；次级窗口约束；Review 行响应式；KPI 两行换行；catalog 标签与窄行约束收口 |
| 残余队列与治理收口 | #82 `9ebfa11`、#83 `0eccd5a`、#84 `c08bd0e`、#85 `53c73ce`、#86 `d7256a7`、#87 `fbfa363`、#88 `855a784`、#89 `a0466ac`、#90 `5d0c8d8`、#91 `aa84bfb`、#92 `a220de0`、#93 `d3ee094`、#94 `4f823f1` | 审批提示按 reason 分类；MEDIA 提醒 Minor；源码契约测试加固；Review 语义决策；文档与 DevTools 卫生；审批播报接线契约测试；warning 复位断言；旧表面令牌措辞精确化；JUnit assume 跳过检测与残余 Minor；命名色 `Color.*` 扫描与残余 Minor；设计系统文档基线同步 |

### 3.2 独立异模型复核结论

§3.2 所列 PR #62–#94 与三项基线交付均经过独立异模型只读复核；§3.1 早期 PR #33–#61 不在本复核覆盖声明内（其中 PR #33 未见独立异模型复核记录，PR #48 的异模型复核发生在合并后，为 KR3.1 基线 34/35 口径中唯一的合并前例外）。仅列结论与计数（Blocker/Major/Minor）：

- **PR #62–#68**：#62 PASS_WITH_NOTES 0B/0M/2m；#63 PASS_WITH_NOTES 0B/0M/1m；#64 PASS 0B/0M/0m 加 1 项非阻塞建议；#65 PASS_WITH_NOTES 0B/0M/0m 加 2 项非阻塞备注；#66 PASS 0B/0M/0m；#67 PASS 0B/0M/0m 加 2 项非阻塞观察；#68 PASS_WITH_NOTES 0B/0M/2m 加既有 m3。#65 断言同步与 #68 冲突解决的增量复核 PASS_WITH_NOTES 0B/0M/2m。
- **PR #69–#81**：#69 PASS_WITH_NOTES 0B/0M/2m；#70 PASS_WITH_NOTES 0B/0M/3 非阻塞备注；#71 PASS_WITH_NOTES 0B/0M/2m；#72 PASS 0B/0M/0m；#73 首轮 FAIL 0B/1M/2m，整改后 PASS 0B/0M/0m；#74 PASS 0B/0M/0m；#75 首轮 FAIL 1B/0M/2m，整改后 PASS_WITH_NOTES 0B/0M/1m；#76 PASS 0B/0M/0m；#77 PASS_WITH_NOTES 0B/0M/1m；#78 PASS_WITH_NOTES 0B/0M/1m；#79 PASS_WITH_NOTES 0B/0M/1m；#80 PASS 0B/0M/0m；#81 首轮因与 main 重复冲突 FAIL，rebase 去重后 PASS 0B/0M/0m。
- **PR #82–#94**：#82 PASS_WITH_NOTES 0B/0M/1m（由 #87 收口）；#83 PASS 0B/0M/0m；#84 PASS 0B/0M/0m；#85 PASS_WITH_NOTES 0B/0M/2m（由 #88 收口）；#86 PASS_WITH_NOTES 0B/0M/2m（由 #89 收口）；#87 PASS_WITH_NOTES 0B/0M/0m 加 3 项非阻塞备注；#88 PASS 0B/0M/0m 加 3 项非阻塞备注；#89 PASS 0B/0M/0m；#90 PASS_WITH_NOTES 0B/0M/3m（由 #91 收口）；#91 PASS 0B/0M/0m；#92 PASS_WITH_NOTES 0B/0M/3m（由 #93/#94 收口）；#93 PASS 0B/0M/0m；#94 PASS_WITH_NOTES 0B/0M/1m。
- **KR3.1/KR3.4 基线**：P0 静态追踪矩阵首轮 PASS_WITH_NOTES 0B/0M/4m，重锚后 0B/0M/3m，修订确认 PASS 0B/0M/0m；KR3.1 首轮基线冻结 PASS_WITH_NOTES 0B/0M/5m，修订确认 PASS 0B/0M/0m；KR3.4 构建效率首轮基线 PASS_WITH_NOTES 0B/1M/4m，修订确认 PASS 0B/0M/0m。

### 3.3 门禁与 CI 事实

- 分支保护（ruleset `Main pull request and CI requirements`，`strict=true`）的必需检查为 `docs`、`conventions`、`CI Complete` 三项；PR 实际通过的全套 5 项检查另含 `Contract matrix` 与 `Android unit tests, lint and debug APK`。PR #71–#94 合入前均通过全套 5 项检查，main push CI 对最新提交 `4f823f1e` 的运行记录为成功（run `50804351443`），#93 `d3ee0949`（run `50801637106`）、#92 `a220de01`（run `50791055124`）、#91 `aa84bfbc`（run `50782298562`）、#90 `5d0c8d8b`（run `50775293276`）等同样为成功。
- `docs` 作业运行 `check_docs.py`、`test_check_docs.py`、`check_design_tokens.py`、`test_check_design_tokens.py` 与 CI 工作流门禁测试；`Contract matrix` 运行离线契约矩阵检查；Android 作业运行 `:spatial-core:test`、`:spatial-agent-core:test`、`:spatial-acp:test`、`:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug` 并校验测试报告非空。
- 当前基线：`check_contract_matrix.py --json` 17/17 项 ok；`check_design_tokens.py --json` 为 PASSED（token parity 132 字段、上游锁通过、硬编码色 18 处、waived 18、stale 0、violations 0）。
- 外部瞬态失败（Maven Central 429、Gradle 依赖解析失败）通过重跑 CI 处理，不通过跳过检查或放宽门禁处理；H1 与 M1 外部阻塞保持真实失败。

### 3.4 证据边界声明

以上全部离线 JVM、源码契约、合成夹具与云 CI 证据**不等于**：

- Compose 运行时渲染、焦点遍历、按键激活或视觉截图；
- PICO 真机、佩戴舒适度、手眼追踪、透视、热表现或真机 SAF/MediaPlayer；
- 真实 Host、真实串流首帧、真实远端输入、剪贴板或按键释放；
- 真实语音、工具回执、Agent 成果返回或远端修改请求；
- 新版 AD 端到端、设备发现、多设备并行或性能量化门槛。

## 4. 未验证与 pending_user

1. **PICO 真机矩阵与用户物理操作**：BASE-01 窄窗/字体放大/语言切换/错误恢复真机复测；SPACE-02 手眼协同、追踪丢失、误触与替代入口；SPACE-03 视觉舒适度、追踪与体感；SPACE-04 真机生命周期与跨进程恢复；MEDIA-01/03/04 真实 SAF/MediaPlayer/舞台/音量；REVIEW 真机渲染；KR3.3 六项真机剧本、手眼/透视/双目舒适度与热表现。
2. **SPACE-02 阻塞**：`HostSafetyOrb` 无主源码调用点，WP-05 宿主集成等待 PICO/AD 宿主 API 与输入隔离冻结。
3. **WP-05 host API 冻结**：待决策/上游依赖，未实施。
4. **WP-08 Golden 框架决策**：Robolectric 或 compose-ui-test 选型待决策，尚未接入自动化。
5. **KR3.1/KR3.4 后续对比窗口**：须先预注册再测量，不得事后挑样本；严格 P0 逃逸率、暖构建与严格不稳定用例率仍为 data_insufficient。
6. **等待新版 AD**：LINK-01..05、HUB-01、HUB-03、GUARD-03、MULTI-01..03、KR2.1–2.4、BASE-02 迁移、KR1.3/KR1.4/KR1.8 远端部分与 KR3.2 上游契约对齐；不改 AD、不升级 SDK 0.8.4。
7. **服务端强制边界**：`HitlApprovalSpec.BACKEND_ENFORCED=false`，T+1 后端强制映射与真实服务端拒绝记录等待 AD。

## 5. 残余风险与边界

- **设计令牌白名单到期**：`tools/design_token_color_whitelist.json` 中 5 个文件、18 处硬编码色（`color_int` 2、`hex_literal` 12、`named_color` 4、`rgba_literal` 0）豁免到期日为 2027-03-31；过期、超额、陈旧或新增未豁免均使门禁失败。若 token 化，需与白名单治理路径分 PR 提交，不得与 `apps/` 业务改动混改。
- **命名色扫描边界**：`named_color` 仅扫描 `apps/` 下 Kotlin `.kt` 源码，先掩码注释、字面量与 import 行；`Color.Companion.<Name>` 链式访问规范化为 `Color.<Name>`，裸 `Color.Companion` 不命中；模板字符串内嵌字符串是已测试钉住的掩码边界；XML 颜色资源仅按 `hex_literal` 扫描。
- **检查器模式边界**：`check_design_tokens.py --base-state` 模式跳过白名单 owner/ticket/到期校验；默认与 CI 白名单模式正常校验，门禁使用默认模式。
- **响应式与文本边界**：`fontScale`、`WindowSizeClass`、`LocalConfiguration` 尚未接入，当前使用自有宽度断点（小于 600dp 为 COMPACT、小于 960dp 为 MEDIUM、其余为 EXPANDED，fail-safe 为 COMPACT）；按 BASE-01 复验刷新记录（main `0cb75768`）仍有 5 处有界 `maxLines` 未声明 `overflow = TextOverflow.Ellipsis`（`StreamSurfaceWindow` 2 处、`HostSafetyOrb` 1 处、`SpatialTelemetryHud` 2 处）；源码仍存在 inline `if (isZh)` 与个别固定英文标签，Compose 重组后的语言切换未真机验证。
- **审批闭环边界**：`HitlApprovalSpec.BACKEND_ENFORCED=false`，当前审批为 UI 预接线与本地合成正反例，不是服务端强制闭环；真实远端写入、控制与高风险动作仍须由服务端按现有权限验证。
- **已接受的构造性残余**：MCP 敏感脱敏对“短前缀紧邻 token 正文且无分隔符”保守不删除（`SpatialMcpClient.kt`），为已接受的书面残余，非阻断。
- **无 Compose 运行时自动化**：当前无 Robolectric/compose-ui-test/模拟器自动化；按 BASE-01 复验基线 `dd63507b`（历史快照）当时有 25 个 Compose/Android 测试类未能在离线环境逐类复跑，现由 CI `:app:testDebugUnitTest` 全量套件覆盖（截至 `4f823f1e` 仓库 Kotlin 测试源码实测 64 个测试类 / 561 个 `@Test`，其中 app 模块 56 个测试类 / 445 个 `@Test`）；真机与运行时行为保持未验证。
- **外部依赖与瞬态**：H1 `mavenLocal()` SDK 依赖与 M1 冻结常量未交付时门禁保持真实失败；外部 Maven Central 429 或依赖解析失败可能造成 CI 瞬态红灯，需重跑而非跳过。
- **残余非阻塞项**：Q1–Q13 残余队列已合入（Q9 3 项 Minor 由 PR #91 清零；Q12 的 m-1/m-2 由 PR #93/#94 收口，m-3 为报告字段写法而非仓库代码）；仍保留 PR #63 已接受构造性残余与 PR #68 Minor-3（白名单硬编码色，到期前处理）。

## 6. 声明

- `OKR-GOAL-COMPLETE.md` **未创建**。
- 本阶段**未宣称 OKR 全部完成**；29 项验收通过 0 项，16 条 KR 均未完成独立验收闭环。
- 本文件仅记录截至 `main` 提交 `4f823f1e` 的阶段执行状态、已合入证据、未验证边界与残余风险；后续状态以新的提交与独立复核证据为准。
