# Spatial Workbench Design System Specification

面向 **Pico Space Pro（PICO OS 6）** 的空间计算设计系统与前端组件规范。本规范以 **AetherDesk Unified Design System v2.0 / Spatial Bento Glass** 为规范视觉基线，同时保留 PICO OS 6 光学与空间交互例外（最小可读字号、4dp 逻辑栅格、125° 凹面驾驶舱、90Hz 合成器与 16ms 眼动延迟）。

> **状态（2026-12-20）**：KR1.1 设计系统切片 WP-01、WP-02A、WP-02B、WP-03、WP-04、WP-06、WP-07A、WP-08 已合入 `main`；WP-05 Safety Orb 宿主集成**未实施**；WP-07B 为文档与口径收口。已实现/未验证边界见 §6。

---

## 1. 核心设计原则（Design Principles）

1. **安静优先（Calm Canvas First）**
   - 画面主角永远是**用户当前工作内容**（16:9 4K 桌面、AI 编排流或巨幕内容），而非控件本身。
   - **去盒化（Zero Box-Soup）**：静止状态下，次要与工具型操作**不绘制实体边框与填充底色**（使用 Ghost 幽灵按钮），只在眼动注视或指针悬停时通过 90Hz 合成器浮现玻璃高光胶囊。
2. **希克定律与按钮上限（Hick's Law & Action Budget）**
   - 每个可见区域最多 **1 个** 主行动按钮（Primary CTA，实心强调色）。
   - 主屏顶栏最多 **3 组** 元素：左侧身份标题、居中 **1 个** 统一分段胶囊（Segmented Control）、右侧不超过 **3 个** 幽灵图标入口。
   - 串流画布顶条常规态仅保留 **状态信息 + 1 个交互模式胶囊 + 1 个 `•••` 溢出菜单**，将低频运维项折叠按需展开。
3. **渐进披露（Progressive Disclosure）**
   - **L0 高频层（常驻）**：核心模式切换、侧翼展开/收起、眼动光标开关、主内容直接操作。
   - **L1 语境层（按场景浮现）**：串流顶条的 `•••` 操控抽屉、AI 卡片的审批入口（仅在待审批状态出现）。
   - **L2 控制中心层**：PICO 系统环境 / MR 透视、外观主题（双模式 + 6 个旧主题兼容别名）、布局拓扑、侧翼宽度与弧度、多屏副屏绑定、语言与调试控制台。
4. **光学与人体工学舒适区（Ergonomic Optics）**
   - **125° 前向凹面驾驶舱**：主屏 `1120×630dp`（标准 `16:9`），左右翼默认 `360×630dp`（可调 `280–520dp`），以主屏左右边界为铰链轴向人眼圆心内弯。该几何仍由 `CockpitWingPanels.kt` 保留，不被 v2 平面参考布局替代。
   - **抗眩光烟熏玻璃**：在 4K Micro-OLED 与高亮原生 3D 系统环境下，拒绝高透乳白底板导致文字泛白；采用 `Material.Thick` 硬件磨砂 + 烟熏半透基底与受控字重。

---

## 2. 设计令牌体系（Design Tokens v2）

### 2.1 事实来源与离线门禁（WP-01 / WP-08）

- **唯一规范令牌文件**：`packages/spatial-core/src/main/kotlin/com/spatialworkbench/agentworkbench/spatialkit/SpatialDesignTokensV2.kt`（schema `2.0.0`）；兼容解析与旧主题映射位于 `SpatialDesignSystemContract.kt`。业务组件应读取 `LocalSpatialV2Tokens.current` / `SpatialDesignTokensV2`，不再以旧 PICO 组件作为规范视觉事实来源。
- **上游锁定**：5 份 vendored 快照位于 `packages/spatial-core/src/test/resources/design-system-upstream/`（`design-tokens.json`、`tokens.css`、`icons.rs`、`tokens-index.ts`、`contracts-config.ts`），来源为 `aether-desk` 提交 `6627c9e80a33c16e87f80db86dc187a289414219`。`SpatialDesignTokensV2` 与检查器同时保存 LF 归一化 Git blob 的 SHA-256 锚点。
- **一致性范围**：WP-08 检查器逐项比对 **132 个字段**（schemaVersion 1、colors 30、alwaysDarkSurfaces 5、typography 32、weights 3、spacing 7、radii 9、controlScale 24、motion 13、iconLibrary 7、roleDomains 1）；任何缺失、无法解析或数值漂移均失败退出。
- **门禁命令**：`python -I -B tools/check_design_tokens.py --json`（只读、离线、fail-closed；退出码 `0` PASSED、`1` FAILED、`2` 用法错误）。CI 在 `.github/workflows/docs.yml` 的 `docs` job 中运行该检查与 `tools/test_check_design_tokens.py`。
- **硬编码色扫描与白名单**：检查器扫描 `apps/` 下 UI 源码（忽略注释、`src/test/`、`src/androidTest/` 与构建产物）中的 `Color(0x...)`、`#RRGGBB`/`#RRGGBBAA` 与 `rgb()/rgba()` 字面量（类别 `color_int`、`hex_literal`、`rgba_literal`），并在掩码注释、字面量与 import 行后扫描 Kotlin 源码中的命名 `Color.<Name>` 访问（如 `Color.White`；链式 `Color.Companion.<Name>` 规范化为 `Color.<Name>`，裸 `Color.Companion` 不命中；类别 `named_color`）。既有迁移欠账仅由 `tools/design_token_color_whitelist.json` 豁免，条目须含 `owner`、`expiresOn`（含当日 UTC 有效）、`ticket` 与精确字面量计数；新增、超额、过期或陈旧条目都会使门禁失败。也可用 `--base-state FILE` 改用基线 JSON 比对（此时不加载白名单，陈旧基线条目仅作信息报告），并以 `--json` 实时输出为准。
- **当前 main 实测基线（2026-12-21）**：`verdict PASSED`，`ok true`，`tokenParity.checkedFields 132`，`upstreamLock.ok true`；硬编码色 **18 处 / 77 个扫描文件 / 5 个欠账文件**（`color_int` 2、`hex_literal` 12、`rgba_literal` 0、`named_color` 4；waived 18、stale 0、violations 0）。5 个欠账文件为 `CinemaPlayerWindow.kt`（2 处 `Color(0x...)`，owner `workbench-ui-maintainers`）、`res/drawable/sci_fi_box.xml`（5 处 `#989898`，owner `WP-02A-primitives`）、`res/values/colors.xml`（7 处颜色资源，owner `WP-02A-primitives`）、`AgentVoiceAndHubUi.kt`（3 处 `Color.Transparent`，owner `workbench-ui-maintainers`）与 `SpatialIcon.kt`（1 处 `Color.Black`，owner `WP-02A-primitives`），白名单到期日均为 `2027-03-31`、ticket `KR1.1-WP-08`。数值随迁移递减，始终以 `--json` 实时输出为准。

### 2.2 主题与 Always-Dark 边界

- **规范双模式**（`SpatialDesignThemeV2`）：`SPATIAL_DARK`（Spatial Dark，默认）与 `PORCELAIN_LIGHT`（Porcelain Light）。两者各定义 15 个语义色令牌：`bg`、`surface`、`surfaceWarm`、`fg`、`fg2`、`muted`、`meta`、`border`、`borderSoft`、`accent`、`accentCyan`、`aiAccent`、`success`、`warn`、`danger`。
  - Spatial Dark 关键值：`bg #0A0E17`、`fg #F4F7FC`、`accent #3B82F6`、`success #34D399`、`warn #FBBF24`、`danger #FB7185`。
  - Porcelain Light 关键值：`bg #F3F6FB`、`fg #0F172A`、`accent #2563EB`、`success #16A34A`、`warn #D97706`、`danger #DC2626`。
- **6 个旧主题 id 仅作迁移期兼容别名**：`SpatialUiThemeId` 保留 `ALPINE_GLASS`、`MIDNIGHT_COCKPIT`、`WARM_ATELIER`、`MR_ADAPTIVE`、`CYBER_HUD`、`ZEN_PAPER`。`SpatialDesignSystemRegistry.resolveV2Theme` 将 `ALPINE_GLASS`、`MIDNIGHT_COCKPIT`、`CYBER_HUD`、`MR_ADAPTIVE` 解析为 `SPATIAL_DARK`，将 `WARM_ATELIER`、`ZEN_PAPER` 解析为 `PORCELAIN_LIGHT`。这些旧 id 不再新增 v2 调色板，仅保留持久化键兼容与控制中心 6 个 legacy swatch。
- **场景联动解析**：`resolveTheme` 在 `StageImmersionMode.MIXED` 或 `EnvironmentPackSourceType.PASSTHROUGH` 下解析到 `MR_ADAPTIVE`（映射到 Spatial Dark），影院调光（`theaterDimActive`）下解析到 `MIDNIGHT_COCKPIT`（映射到 Spatial Dark）；用户显式锁定优先于场景默认。
- **Always-Dark 边界**（与全局主题无关，`SpatialAlwaysDarkTokensV2`）：远端画布 `REMOTE_CANVAS_BG = #08101E`、遥测/浮层 `TELEMETRY_BG = rgba(10, 14, 22, 0.64)`、Safety Orb `SAFETY_ORB_BG = rgba(12, 18, 32, 0.90)`、`SAFETY_ORB_SIZE_PT = 46`、`CSS_COLOR_SCHEME = "only dark"`。遥测 HUD、远端串流画布、可视化面板 WebView 画布、DevTools 路由事件日志与 Safety Orb 使用该边界；不引入浅色画布。
- **旧 `SpatialSurfaceTokens` 平台容器字段**：`SpatialDesignSystemRegistry.tokensFor(...)` 仍保留 PICO 外窗几何（`windowCornerRadiusDp = 32`、`multiWindowGapDp = 56` 等）供 `CockpitWingPanels.kt` 等既有页面使用；它们不属于 v2 语义调色板。旧 `LocalSpatialThemeTokens` 仍被 5 个既有页面读取：`CockpitWingPanels.kt` 仅消费 PICO 容器几何（`compactDensity` / `windowCornerRadiusDp` / `panelBorderWidthDp`）；`StreamSurfaceWindow.kt`、`CinemaPlayerWindow.kt`、`AssetVolumeWindow.kt` 与 `EmbeddedCockpitDecks.kt` 仍消费旧文本与表面色字段（`primaryText` / `secondaryText` / `cardFill` / `panelFill` / `borderColor` / `accent` 等），其中 `EmbeddedCockpitDecks.kt` 同时读取 `cardCornerRadiusDp` / `cardBorderWidthDp` / `panelBorderWidthDp` 等旧几何；`CinemaPlayerWindow.kt` 含 2 处白名单欠账色，其余 4 个文件无硬编码色。
- **PICO 光学覆盖**（`SpatialOpticalOverridesV2` / `SpatialTypographyScaleV2.ANDROID_PICO`）：
  - 最小可读字号 `PICO_MIN_READABLE_FONT_SP = 12.5sp`，只抬升低于该值的字号，不改上游参考令牌、字重、行高、字距与 mono/tabular 标记；当前抬升项为 `caption 11.5→12.5sp`、`telemetryMono 11→12.5sp`，控件矩阵 `XS 11→12.5sp`、`SM 12→12.5sp`。
  - 4dp 逻辑栅格（`SpatialGridV2`，`round-half-up` 换算设备像素，描边至少 1px）；`SpatialMotionTokensV2.picoCompositorEyeGazeLatencyMs = 16` 在 reduced-motion 下也不清零；125° 凹面驾驶舱与 `32dp` 外窗圆角、`56dp` 多窗间距属于平台容器例外。

### 2.3 字体排版尺度（Micro-OLED Spatial Typography）

字体族（`SpatialFontFamiliesV2.REFERENCE`）：sans/display 优先 Inter，后备 SF Pro / Segoe UI Variable / MiSans / PingFang SC / Noto Sans SC / Microsoft YaHei UI / sans-serif；mono 优先 JetBrains Mono，后备 SF Mono / Cascadia Mono / Consolas / monospace，并强制 `tabular-nums`。允许字重仅 **400 / 500 / 600**（Regular / Medium / SemiBold），禁止 Light/Thin。

上游参考排版尺度如下；PICO 上实际消费 `typographyAndroidPico`（低于 12.5sp 的字号被抬到 12.5sp）：

| 角色 Token | 参考字号 / 行高倍数 / 字距 | 字重 | 使用场景 |
| --- | --- | --- | --- |
| `pageTitle` | `20sp / 1.25 / -0.02em` | SemiBold | 主窗口标题 |
| `sectionTitle` | `16sp / 1.30 / -0.015em` | SemiBold | 侧翼标题、区块标题 |
| `cardTitle` | `14sp / 1.35 / -0.01em` | SemiBold | 卡片标题、设置行主标签 |
| `body` | `13sp / 1.48 / 0` | Regular | 会话内容、正文 |
| `control` | `13sp / 1.35 / 0` | Medium | 按钮与分段标签 |
| `caption` | `11.5sp / 1.42 / 0`（PICO `12.5sp`） | Regular | 副标题、眉标、说明 |
| `telemetryMono` | `11sp / 1.42 / -0.01em`（PICO `12.5sp`） | Medium | 遥测、日志、DevTools（mono + tabular） |

`SpatialTypography` 的旧字段名（`windowTitle` / `button` / `meta` / `badge` 等）保留兼容，但底层已改读 v2 令牌。

### 2.4 间距、圆角与控件矩阵

- **间距**（`SpatialSpacingTokensV2.REFERENCE`）：`inlineIconTextDp 6`、`siblingControlsDp 8`、`bentoGridGapDp 12`、`bentoGridGapMobileDp 10`、`cardPadSmDp 14`、`cardPadLgDp 18`、`sectionGapDp 18`；标尺 `4 / 8 / 12 / 16 / 20 / 24 / 32 / 48`（4dp 基准）。
- **圆角**（`SpatialRadiusTokensV2.REFERENCE`）：卡片 `cardSm 8` / `cardMd 14` / `cardLg 18` / `cardPill 9999`；控件 `XS 999` / `SM 7` / `MD 9` / `LG 11`；HUD 浮层 `hudOverlayDp 14`。旧文档中的“外窗 32dp、内层卡片 20dp、按钮 999dp”已由 v2 圆角体系取代；32dp 仅保留为 PICO 平台外窗容器值（见 §2.2）。
- **控件矩阵**（`SpatialControlScaleV2`，PICO 字号经 `androidPicoFontSizeSp` 抬升到不低于 12.5sp）：

| 尺寸 | 高度（桌面 / mobile） | 参考字号（PICO） | 图标 | 水平内距 | 圆角 |
| --- | --- | --- | --- | --- | --- |
| `XS` | `22 / 22dp` | `11sp`（`12.5sp`） | `12px` | `8dp` | `999dp` |
| `SM` | `28 / 32dp` | `12sp`（`12.5sp`） | `14px` | `10dp` | `7dp` |
| `MD` | `34 / 38dp` | `13sp` | `16px` | `14dp` | `9dp` |
| `LG` | `40 / 48dp` | `14sp` | `17px` | `16dp` | `11dp` |

### 2.5 图标、动效与角色域

- **图标**（`SpatialIconTokensV2` + `SpatialIcon.kt`）：Phosphor Icons **Regular v2.1.1**（MIT），`viewBox = 0 0 256 256`。冻结 **59 个**图标名称与路径数据，离线嵌入 `SpatialIcon.kt`（来源 `@phosphor-icons/core@2.1.1`，包 SHA-256 固定于 `SpatialIcons.CORE_PACKAGE_SHA256`）；许可证与来源清单位于 `app/src/main/assets/licenses/phosphor/NOTICE.txt`。显示尺寸允许 `12 / 14 / 16 / 17 / 18 / 19px`（JSON 声明 `12/14/16/18/19`，17px 来自 LG 控件图标）。缺失名称回退到 `warning-circle`，警告码 `SPATIAL_ICON_MISSING_FALLBACK`（每个名称至多告警一次，不在 composition 中告警）。禁止 emoji、Lucide、原始 Unicode 符号与混用描边粗细；图标来源仅允许 `phosphor-regular-svg`。运行时零网络请求、不使用图标字体；仓库尚未包含从 tarball 重新生成路径数据的脚本（列为后续事项）。
- **动效**（`SpatialMotionTokensV2.REFERENCE` + `SpatialMotion.kt`）：`fast 150ms`、`base 220ms`、标准缓动 `cubic-bezier(0.2, 0, 0, 1)`、`springSnappy (damping 26, stiffness 320, mass 0.9)`、`springGentle (24, 220, 1.0)`。Reduced-motion 下 `fast/base` 时长归零、弹簧禁用，但 PICO 合成器眼动延迟 `16ms` 例外保留。组件通过 `SpatialThemeProvider` 注入的 `LocalSpatialReducedMotion` 读取偏好。
- **角色域**（`SpatialRoleDomainV2`）：`VIEWER`（查看者）、`HOST`（宿主）、`APP`（应用）、`DIAGNOSTICS`（诊断）。控制中心 14 个入口各归唯一域（VIEWER 4、HOST 1、APP 7、DIAGNOSTICS 2）。每主机查看者覆盖（`SpatialPerHostViewerOverridesV2`）为 7 个可空字段（目标 FPS 合约范围 `15..240`），只读消费 Host 默认且不回写；WP-03 的 `ViewerOverrideState` 区分 session 与 persisted，并标记 `UI_PREWIRING_ONLY = true`，尚未有宿主运行态消费验证。

---

## 3. 组件库与已落地切片

所有共享组件位于 `apps/agent-workbench/app/src/main/java/com/spatialworkbench/agentworkbench/spatialkit/` 与 `content/`：

| 类别 | 组件 | 说明 |
| --- | --- | --- |
| **基础原语（WP-02A）** | `SpatialThemeProvider`、`SpatialPanelScaffold`、`SpatialGlassCard`、`SpatialGlassButton`（`PRIMARY` / `SELECTED` / `SECONDARY` / `SUBTLE`）、`SpatialSegmentedControl`、`SpatialTabs`、`SpatialGhostIconButton`、`SpatialToggleRow`、`SpatialSectionHeader`、`SpatialThemeSwatchItem`、`SpatialStatusDot`、`SpatialStatusTag`、`SpatialProgressBar`、`SpatialSpinner`、`SpatialLoadingPill`、`SpatialEyeGazeCursorGrid`、`SpatialHandLaserOverlay` | `SpatialThemeProvider` 同时提供 `LocalSpatialThemeTokens`（旧几何兼容）与 `LocalSpatialV2Tokens`（v2 语义令牌）及 `LocalSpatialReducedMotion`；`SpatialTabs` 使用 `Role.Tab` + `selected` + 可见指示器；基础组件均消费 v2 令牌。 |
| **专用组件（WP-02B）** | `SpatialTelemetryHudOverlay`、`HostSafetyOrb`（仅组件）、`HitlApprovalCard`、`SpatialErrorBanner` | HUD 为 Always-Dark 且仅布局/裁剪/背景/边框修饰，不附加输入或无障碍修饰；`SpatialHudPassThroughRouter` 是纯 JVM 合成事件模型，真实 Compose 命中测试未验证。`SpatialErrorBanner` 提供 SUCCESS / WARNING / ERROR 三级、文本标签 + ASCII 标记（颜色不是唯一载体）、长消息滚动且动作行固定。 |
| **主控台与控制中心（WP-03）** | `HomePage.kt`、`CockpitWingPanels.kt` | 控制中心按 4 个角色域分组，使用 `SpatialTabs`（`Role.Tab` + `selected` + 可见指示器）；抽屉使用 `focusRequester` + `focusable()` + `onPreviewKeyEvent(Escape)` + `semantics`，当前 Compose 版本未提供 `isDialog` 语义；主题选择为双模式分段控件映射到 6 个持久化旧 id；`CockpitWingPanels.kt` 的外窗圆角/边框/紧凑度等 PICO 容器几何仍读旧 `LocalSpatialThemeTokens`（`compactDensity` / `windowCornerRadiusDp` / `panelBorderWidthDp`），`HomePage.kt` 自身不读取旧令牌。 |
| **串流与嵌入舱（WP-04）** | `StreamSurfaceWindow.kt`、`EmbeddedCockpitDecks.kt`、`AetherSpatialVideoSlot.kt` | 画布 Always-Dark（`REMOTE_CANVAS_BG` / `TELEMETRY_BG`）；嵌入 `SpatialTelemetryHudOverlay` 与 `SpatialErrorBanner`（Retry / Cancel）；遥测 9 字段 PATH / DELIVERY / CODEC / RTT / FPS / BITRATE / DECODE / LOSS / FEC，SDK 无解码延迟遥测时 `DECODE` 显示 `--`；目标 FPS 产品契约钳制 `15..60`；画布之外的页面 chrome 仍读旧 `LocalSpatialThemeTokens` 的 `primaryText` / `secondaryText` / `cardFill` / `panelFill` / `borderColor` / `accent` 及旧圆角/边框宽度字段。 |
| **Agent Hub 与可视化面板（WP-06）** | `AgentVoiceAndHubUi.kt`、`VisualDashboardWindow.kt`、`SpatialAgentCoordinator.kt` | 全部消费 v2 令牌；A2A 任务状态 7 态（submitted / working / input-required / completed / failed / canceled / unknown，未知态非终态、非成功）；Agent Hub 状态 9 态使用文字标签 + Phosphor 图标 + 角色色三重编码；`VisualDashboardSpec` 主域 APP、次域 DIAGNOSTICS、`WRITES_HOST_DEFAULTS = false`、`USES_V2_TOKENS = true`；嵌入 WebView 画布使用 Always-Dark。 |
| **诊断控制台（WP-07A）** | `DevToolsWindow.kt` | 归属 DIAGNOSTICS 域；面板跟随双模式 v2 令牌，路由事件日志使用 Always-Dark `TELEMETRY_BG` + Spatial Dark 状态令牌；遥测与路由历史只读，不写 Host 默认。 |
| **Safety Orb 宿主集成（WP-05）** | **未实施** | 仅存在 WP-02B 组件/状态机（`HostSafetyOrb.kt`：46pt、吸边/半隐藏/召回、LOCAL_PHYSICAL vs REMOTE 输入策略、紧急释放回执模型）。宿主 overlay/window API、顶层挂载、本机物理输入路由与紧急快捷键拦截归 WP-05，待 PICO/AetherDesk 宿主 API 与输入隔离冻结后实施；仓库中不存在 `HostSafetyOrbOverlayController.kt`。 |

**HUD 规格**：宽 `232dp`、边距 `18dp`、水平内距 `12dp`、垂直内距 `10dp`、行距 `3dp`、圆角 `14dp`；`COMPOSE_SEMANTICS_TREE_VERIFIED = false`。

**WP 落地清单**：WP-01（PR #36，`9a6af7a`）、WP-02B（PR #49，`7f21c4d`）、WP-08（PR #50，`81bc01b`）、WP-02A（PR #51，`be218f2`）、WP-07A（PR #52，`327bf37`）、WP-04（PR #53，`7270b8c`）、WP-03（PR #54，`2d9f1bb`）、WP-06（PR #55，`b5461e7`）。WP-05 未实施；WP-07B 仅文档收口。

---

## 4. 多模态空间交互规范（Spatial Interaction）

1. **90Hz 眼动注视反馈**：可交互控件通过 PICO 合成器高亮与受控动效提供低延迟反馈；16ms 眼动准星延迟作为合成器例外保留。
2. **串流 16ms 瞬态眼动准星与零印记原则**：`SpatialEyeGazeCursorGrid` 采用短时过渡 + 单节点 `drawBehind` + `clearAndSetSemantics`，避免拖尾与无障碍树膨胀；松手即消失，不在桌面画面残留圆点。
3. **统一捏合手势状态机 & 原生射线协同**：短捏单击、捏合移动拖拽、原地长按触发右键菜单；精确操控可切换手势激光并请求 PICO OS 6 原生交互弹窗。相关体感与真机表现仍属未验证项（§6）。

---

## 5. HITL 与安全边界

- **仅 UI 预接线，不是服务端安全闭环**：`HitlApprovalSpec.BACKEND_ENFORCED = false`；`HitlApprovalCard` 显示中英文边界提示“仅 UI 预接线：后端未强制审批（T+1 未交付）”。AetherDesk HITL T+1 真实映射与后端强制未交付，Rust Gateway 不强制拦截 `ToolApprovalRequest` / `pendingApprovals`。
- **风险与状态**：风险 4 级 `LOW`（T0）/ `MEDIUM`（T1）/ `HIGH`（T2，二次确认）/ `CRITICAL`（T3，二次确认）；状态 `PENDING` / `APPROVED` / `DENIED` / `EXPIRED`；决定 `APPROVE_ONCE` / `DENY`。风险由标签、层级码与标记共同编码，颜色不是唯一载体。
- **预算与常量**：T1/T2 TTL `120_000ms`、T3 TTL `60_000ms`、grant TTL `15_000ms`、全局待审批上限 `8`、单任务上限 `1`、绕过拒绝码 `-32011`。规范化错误码 `-32003` 与 `-32005..-32011` 位于 `packages/spatial-agent-core` 的 `A2aHitlErrorCodes`（`ExecutionContext.kt`）。
- **提交守卫**：`HitlApprovalSubmissionGuard` 对相同 `requestId` 且内容一致的重复提交返回幂等重放（不重复调用 host 回调）；同一 `requestId` 但 payload/decision 不同时拒绝并返回 `-32011`。调用方须把 `session + callerPeer + task`（WP-06 的 `AgentHubApprovalScope.compose` 另含 `requestId`，用 `\u001F` 分隔）编入 scoped requestId；过期或终态请求禁用提交；host 异常时不记录决定、保持 pending，并通过可重试 `SpatialErrorBanner` 展示 RETRY / CANCEL。
- **槽位能力接线边界（WP-04）**：`AetherSpatialVideoSlotCapabilities` 台账区分真实接线与仅 API 暴露：`WIRED_IN_UI` 为 `pointerAndKeyboard`（`sendPointerMove` / `sendMouseButton` / `sendMouseScroll` / `sendAndroidKeyCode` / `sendText` / `sendVirtualShortcut`）、`qualityAndFps`（`updateQuality`）、`displaySelection`（`selectDisplay`）、`keyframeRequest`（`requestKeyframe`）；`API_ONLY_NOT_WIRED` 为 `clipboard`（`sendClipboardText` / `clipboardEvents`，`sendText` 仅对无 HID 映射字符内部回退剪贴板）、`privacyScreen`（`setPrivacyScreen` / `privacyActive` 仅作状态观察）、`viewOnly`（`setViewOnly`，UI 不传 `viewOnly = true`）、`power`（`sendPowerAction`）。任何预接线 API-only 项的 UI 必须显示“仅 UI 预接线 / API-only 未接线”。`sendSystemShortcut` 在槽位 API 暴露但无 UI 调用，也不在 8 项台账内。

---

## 6. 验证状态与未验证项

- **已由 JVM 单测/离线门禁覆盖（各 WP PR 记录）**：v2 令牌与 132 字段上游一致性、上游 5 快照 SHA-256 锁、硬编码色扫描与白名单、基础原语/专用组件模型、控制中心角色域与双模式映射、A2A 状态归一化、HITL 提交守卫与能力接线台账。CI 的 `docs` job 运行 `check_design_tokens.py` 与测试，`android` job 运行 `:spatial-core:test :spatial-agent-core:test :spatial-acp:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`。
- **本轮 WP-07B（docs-only）**：只修改文档；提交后实跑 `check_docs.py`、`test_check_docs.py`、`check_conventions.py`、`test_check_conventions.py`、`check_design_tokens.py --json` 与 `git diff --check`，结果记录在 PR 描述中。
- **未验证项（不得视为已通过）**：
  - Compose 运行时语义树未验证（无 Compose UI/Robolectric 运行时测试；`DevToolsDiagnosticsSpec`、`VisualDashboardSpec` 与 `SpatialTelemetryHudSpec` 的 `COMPOSE_SEMANTICS_TREE_VERIFIED` 均为 `false`；控制中心 Tabs/抽屉仅源码与模型断言）。
  - 截图/视觉 Golden 基线未建立（仓库尚无 Golden 框架；`VISUAL_SNAPSHOT_VERIFIED = false`）。
  - 模拟器/真机验证未做：PICO OS 6 多窗口失焦、真机双目舒适度、眼手交互、虚拟键盘、Spatial Mesh、MR 透视、HUD 真实命中穿透、HEVC/H.264 硬解均未验证；`c2.goldfish.*` 回退边界未验证。
  - WP-05 Safety Orb 宿主 overlay/输入隔离未实施。
  - A2A Hub 发现/RPC 运行态未验证；本地 `:app:lintDebug` 因离线依赖缓存缺口未在 WP 轮次运行（CI 在线运行）。
  - WP-06 独立复核记录的已知残余：Rejected/Disabled 错误横幅无可用动作且不能手动关闭；新增测试较多依赖源码字符串断言，Compose 面板接线缺行为测试（`XinglanOrbAvatar` 的命名色 `Color.White` 已改为 `colors.fg` 语义令牌）。
- **迁移欠账**：`CinemaPlayerWindow.kt`、`res/drawable/sci_fi_box.xml`、`res/values/colors.xml`、`AgentVoiceAndHubUi.kt`、`SpatialIcon.kt` 的 18 处硬编码色（含 3 处 `Color.Transparent` 与 1 处 `Color.Black` 命名色）已登记白名单（到期 `2027-03-31`），随后续迁移递减。

---

## 7. 工程红线（Engineering Guardrails）

- **禁止裸堆按钮**：任何卡片或工具栏若并列超过 4 个按钮，必须改用 `SpatialSegmentedControl` / `SpatialTabs` 或收进 `•••` / 控制中心。
- **语义与性能**：高频自定义绘制使用 `drawBehind` / `Canvas`；纯装饰或覆盖层按需 `clearAndSetSemantics` 或保持无输入修饰，避免阻塞 `pico-cli interact` 与无障碍遍历；禁止用颜色作为状态唯一载体。
- **双语与零硬编码**：可见文案通过 `WorkbenchStrings` / `WorkbenchLocalizer` 中英双语输出；新代码的色彩、圆角、间距、排版与动效一律读取 `LocalSpatialV2Tokens.current` / `SpatialDesignTokensV2` 与 `SpatialMotion`，不得新增硬编码色（WP-08 门禁 fail-closed）；旧 `LocalSpatialThemeTokens`（旧 `SpatialSurfaceTokens`，仅含几何、颜色及 `themeId`/`isDarkSurface`/`useAccentTopBar`/`compactDensity` 等标记字段，无排版字段）仍用于尚未迁移的 PICO 平台容器几何（`CockpitWingPanels.kt`）及历史页面（`StreamSurfaceWindow.kt`、`EmbeddedCockpitDecks.kt`、`CinemaPlayerWindow.kt`、`AssetVolumeWindow.kt`）兼容的旧几何/颜色字段（`primaryText` / `secondaryText` / `cardFill` / `panelFill` / `borderColor` / `accent` 等）；新代码不得使用。
- **分区与验证**：受保护治理路径与 `apps/`/`packages/` 业务改动必须分 PR（见 `docs/control-partition.md`）；禁止新增 `@Suppress` / `@Ignore` / 跳过测试或净减少断言；双语 README 同 PR 同步；未验证项必须如实标注，不得把 UI 预接线写成服务端强制审批或把 API-only 能力写成已接线。
