# Spatial Workbench 设计令牌 v2（WP-01）

本文件记录 `SpatialDesignTokensV2` 的强类型契约来源、双模式令牌、平台光学覆盖、兼容策略，以及留给后续 WP 的契约边界。范围仅包含 `packages/spatial-core` 内核与单测；不包含 Compose 资源生成、页面改造或运行时联网。

## 1. 版本与上游来源

- Schema 版本：`2.0.0`
- 上游仓库：`aether-desk`
- 上游 commit：`6627c9e80a33c16e87f80db86dc187a289414219`
- `design/design-tokens.json` SHA-256：`E064AC5FD228626EAA00893B815EAF2F2666779B67F9A30517B9753D88F0027E`
- `design/tokens.css` SHA-256：`72B585609036506750D84D2BD88D608B23A236F1C73E452E1F0F31404DFFCE7F`
- `icons.rs` SHA-256：`699D07F2E3FD3ACB834B605ABFE360B0875940EAFFA32AA2AAA6BCA3AA600AAF`
- `tokens-index.ts` SHA-256：`B5F23D35C09353D65836B07197FABD9C0E90462A04E6723A0BD1EE1248B36BE8`
- `contracts-config.ts` SHA-256：`7280A13FB525A9EA22A4051619A5B3F2BB93D1A5100A5BFD6E15E15F46547B76`
- 以上五份冻结快照位于 `src/test/resources/design-system-upstream/`，由 `SpatialUpstreamTokenParityV2` 在单测中离线校验。
- 参考嵌入字体 `Phosphor.ttf` SHA-256：`06B91E022B7EE899A63EFCED879392A74F0BACBDA54E4467E9F663220D173A10`
- `@phosphor-icons/web@2.1.1` npm tarball SHA-256：上游未发布可核验摘要，契约保留 `VERIFIED_PACKAGE_TARBALL_SHA256 = null`，不填写推测值。

入口对象为 `SpatialDesignTokensV2`；颜色、字体、间距、圆角、控件、布局、动效、图标、角色域和 WP-00 契约均以强类型对象提供。

## 2. 双模式颜色令牌

唯一规范主题为 `SPATIAL_DARK`（默认，`#0A0E17`）与 `PORCELAIN_LIGHT`（`#F3F6FB`）。每个 `SpatialColorTokenV2` 同时保留上游 canonical 字符串、RGB 通道、alpha、ARGB 与 `SpatialColorRgba`。

| Token | Spatial Dark | Porcelain Light |
| --- | --- | --- |
| `bg` | `#0A0E17` | `#F3F6FB` |
| `surface` | `rgba(22, 29, 44, 0.74)` | `rgba(255, 255, 255, 0.88)` |
| `surfaceWarm` | `rgba(34, 44, 66, 0.68)` | `rgba(235, 241, 250, 0.85)` |
| `fg` | `#F4F7FC` | `#0F172A` |
| `fg2` | `#C7D2E3` | `#334155` |
| `muted` | `#8494AD` | `#64748B` |
| `meta` | `#5D6D86` | `#94A3B8` |
| `border` | `rgba(255, 255, 255, 0.11)` | `rgba(15, 23, 42, 0.09)` |
| `borderSoft` | `rgba(255, 255, 255, 0.06)` | `rgba(15, 23, 42, 0.05)` |
| `accent` | `#3B82F6` | `#2563EB` |
| `accentCyan` | `#38BDF8` | `#0EA5E9` |
| `aiAccent` | `#818CF8` | `#6366F1` |
| `success` | `#34D399` | `#16A34A` |
| `warn` | `#FBBF24` | `#D97706` |
| `danger` | `#FB7185` | `#DC2626` |

Always-Dark 面不随双模式切换：`remoteCanvasBg = #08101E`、`telemetryBg = rgba(10, 14, 22, 0.64)`、`safetyOrbBg = rgba(12, 18, 32, 0.90)`，并保留 `color-scheme: only dark` 语义。

## 3. 旧 6 主题兼容别名

`SpatialUiThemeId` 保留全部旧枚举、旧 `SpatialSurfaceTokens` 和 `tokensFor(themeId)` 行为，用于迁移期兼容。`SpatialDesignSystemRegistry.resolveV2Theme` / `resolveV2Tokens` 将旧主题映射到唯一双模式，不再新增旧主题 token：

| 旧主题 ID | v2 规范主题 |
| --- | --- |
| `ALPINE_GLASS` | Spatial Dark |
| `MIDNIGHT_COCKPIT` | Spatial Dark |
| `CYBER_HUD` | Spatial Dark |
| `MR_ADAPTIVE` | Spatial Dark |
| `WARM_ATELIER` | Porcelain Light |
| `ZEN_PAPER` | Porcelain Light |

迁移完成前，调用方可以继续读取旧枚举和旧 surface token；新代码应直接消费 `SpatialDesignTokensV2`。

## 4. 字体、字号、字重与 PICO 光学覆盖

- Sans：`Inter / SF Pro Text / Segoe UI Variable / MiSans / PingFang SC / Noto Sans SC / Microsoft YaHei UI / sans-serif`
- Display：`Inter / SF Pro Display / Segoe UI Variable / MiSans / PingFang SC / Noto Sans SC / Microsoft YaHei UI / sans-serif`
- Mono：`JetBrains Mono / SF Mono / Cascadia Mono / Consolas / monospace`
- 遥测使用等宽字体并启用 `tabular-nums`。
- 字重仅允许 `400 / 500 / 600`；`SpatialWeightsV2.requireValid` 与其他入口拒绝其他值。

上游参考字号（保持只读参考，不被平台覆盖改写）：

| 角色 | 字号 sp | 字重 | 行高 | 字距 em |
| --- | ---: | ---: | ---: | ---: |
| `pageTitle` | 20 | 600 | 1.25 | -0.02 |
| `sectionTitle` | 16 | 600 | 1.30 | -0.015 |
| `cardTitle` | 14 | 600 | 1.35 | -0.01 |
| `body` | 13 | 400 | 1.48 | 0 |
| `control` | 13 | 500 | 1.35 | 0 |
| `caption` | 11.5 | 400 | 1.42 | 0 |
| `telemetryMono` | 11 | 500 | 1.42 | -0.01 |

Android/PICO 光学覆盖（`SpatialOpticalOverridesV2` 与 `SpatialTypographyScaleV2.ANDROID_PICO`）：低于 `12.5sp` 的字号抬到 `12.5sp`。因此 `caption`（11.5）、`telemetryMono`（11）与 XS/SM 控件字号映射到 12.5sp；`body`、`control`、`MD/LG` 及以上保持原值。控件矩阵的 `controlsAndroidPico` 同步提供覆盖结果，原始 `controls` 和 `typography` 不被修改。

## 5. 间距、圆角、控件与布局

- 逻辑栅格：`4dp` 栅格；`SpatialGridV2.gridStepDevicePx(density) = round-half-up(4 * density)`；`dpToDevicePx` 和 `roundHalfUpToDevicePx` 采用十进制 `HALF_UP`；`strokeWidthPx` 最低返回 `1px`，非法非有限/负输入抛 `IllegalArgumentException`。
- 间距（dp）：inline 6、sibling 8、bento gap 12（移动 10）、cardPad 14/18、sectionGap 18；刻度 `4/8/12/16/20/24/32/48`。
- 圆角（dp）：卡片 `8/14/18/9999`；控件 `999/7/9/11`；HUD `14`。保留 PICO 外窗 32dp、多窗间距 56dp 等平台常量。

| 控件 | height | mobileHeight | fontSize | icon | padX | radius |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| XS | 22 | 22 | 11 | 12 | 8 | 999 |
| SM | 28 | 32 | 12 | 14 | 10 | 7 |
| MD | 34 | 38 | 13 | 16 | 14 | 9 |
| LG | 40 | 48 | 14 | 17 | 16 | 11 |

布局常量：titlebar 36、PC sidebar 190、inspector 252、workbench 2 列、preview `16 / 9.5`、Safety Orb 46pt、移动设置行 50、移动主 CTA 48、移动浮动 tab 56。

## 6. 动效、角色域与 Phosphor 图标

- 动效：`fastMs = 150`、`baseMs = 220`、`cubic-bezier(0.2, 0, 0, 1)`；springSnappy `(26, 320, 0.9)`、springGentle `(24, 220, 1.0)`；PICO 合成器眼动延迟 `16ms` 作为平台例外保留。
- `SpatialMotionPreferenceV2.REDUCED` 将 fast/base 解析为 `0ms` 并禁用 spring；标准模式保持 150/220ms。
- 角色域：`viewer`、`host`、`app`、`diagnostics`（`SpatialRoleDomainV2.wireName`）。
- 图标：Phosphor Icons Regular `v2.1.1`、`0 0 256 256`、MIT `Copyright (c) 2020-2021 Phosphor Icons`；冻结 59 个图标名。显示尺寸允许 `12/14/16/17/18/19`（显式合并 JSON 与控件矩阵差异）。
- 缺失图标：返回 `SpatialIconResolutionV2.Missing`，fallback 为 `warning-circle`，告警码 `SPATIAL_ICON_MISSING_FALLBACK`，且始终 `emitWarning = true`。
- 禁止来源：`emoji`、`lucide`、`raw-unicode-symbols`、`mixed-stroke-weights`；`requireAllowedSourceUsage` 采用显式白名单 `ALLOWED_SOURCE_USAGES = ["phosphor-regular-svg"]`，拒绝一切未列明来源及裸 Unicode。WP-01 不生成资源、不联网；离线 SVG 转 Compose ImageVector 与缓存属于 WP-02A。

## 7. WP-00 冻结契约（仅常量与断言，不实现 UI 控件）

### 7.1 遥测 HUD

`SpatialHudContractV2` 冻结原生命中规范：

- 原生 Compose overlay，事件透传到底层，不等价于可交互浮层。
- `pointerEventsNoneEquivalent = true`、`capturesPointerInput = false`、`focusable = false`、`exposesSemanticsNode = false`。
- 禁止 modifier：`pointerInput`、`clickable`、`focusable`、`semantics`。
- WebView 默认禁止；仅当 AD 与首席均批准（`canEmbedWebView(true, true)`）且保持非交互时允许。
- 9 个遥测字段：PATH、DELIVERY、CODEC、RTT、FPS、BITRATE、DECODE、LOSS、FEC；背景始终为 `telemetryBg`，14dp 圆角，mono + tabular，非 selectable；验收覆盖 touch/scroll/key 穿透。

### 7.2 Host Safety Orb

`SpatialHostSafetyOrbContractV2` 冻结宿主控制边界：

- 46pt、always-dark、`border-emerald-400/60` 描边、宿主窗口原生顶层。
- 默认仅本机物理输入，除紧急断开按钮外输入隔离；本地优先命中，远端不可禁用、不可点击。
- 紧急断开始终本机可达、锁键鼠状态下仍可点击，立即断开并释放所有键鼠与输入捕获。
- 8dp 边距吸边并支持拖拽召回。
- 锁键鼠策略仅为转发远端输入，禁止系统级不可退出锁；本机光标在 viewer 窗口内自由移动。
- 本地紧急快捷键始终拦截：Esc 按住 `1000ms` 或约定的 PICO 控制器组合。

### 7.3 控制端覆盖边界（`PerHostViewerOverrides`）

`SpatialPerHostViewerOverridesV2`（别名 `PerHostViewerOverrides`）镜像上游 `contracts-config.ts` 的 7 字段契约：

- 字段：`quality_preset`（`Smooth` / `CodingSharp` / `BandwidthSaver`）、`target_fps`（整数 `15..240`）、`display_scale_mode`（`fit` / `actual` / `stretch`）、`enable_audio`、`enable_clipboard_sync`、`privacy_screen`、`view_only`。
- 继承语义：所有字段可空，`null` 继承 Host 默认值；`resolveAgainst(hostDefaults)` 返回独立值对象 `SpatialEffectiveViewerConfigV2`，不写回 Host 默认配置。
- 权限边界：`CONTROLLER_SIDE_ONLY = true`、`MUTATES_REMOTE_HOST_DEFAULTS = false`、`PERSISTS_ON_CONTROLLER_LOCAL_DEVICE = true`、`WRITES_SESSION_LOG = false`、`WRITES_CREDENTIALS = false`，归属 `viewer` 角色域。
- 线格式校验：`fromWireMap` / `decodeWireJson` 拒绝未知键、重复键、非整数 `target_fps`、越界值、非法枚举、非法 JSON 数字与尾随数据；`decodeWireJson` 复用 `SpatialMiniJsonParser`。

## 8. 上游差异与记录

核对上游 JSON 与 CSS 后发现以下差异，内核按任务要求以实际文件和 WP 计划为准显式记录：

1. 控件 XS 圆角：JSON 与 WP 计划为 `999`，CSS `--radius-ctrl-xs` 为 `9999px`；内核按 JSON/计划取 `999`，Card pill 单独为 `9999`。
2. 图标尺寸：JSON `iconLibrary.sizesPx` 不含 17，但 `controlScale.lg.icon = 17`；内核将 17 纳入允许显示尺寸并保留 JSON 原始列表常量。
3. 控件移动高度：JSON 给出 XS/SM/MD/LG 四档 `mobileHeight`（22/32/38/48），CSS 仅显式列出 LG 48；内核按完整 JSON 控件矩阵。
4. npm tarball SHA：上游未提供可核验摘要；内核保留字体参考 SHA，包 tarball SHA 不伪造。

## 9. 验证

`SpatialDesignTokensV2Test` 覆盖默认主题、全部颜色与 alpha、Always-Dark、六主题别名、旧 token 兼容、字体栈、三档字重、排版参数、PICO 光学覆盖边界、间距/圆角/控件/布局、动效与 reduced-motion、栅格取整和 1px 线宽边界、角色域、Phosphor 契约/fallback/白名单来源（`Locale.ROOT`）、HUD/Safety Orb 及各 token `init` 非法值边界断言、`PerHostViewerOverrides` 控制端覆盖边界与 RFC 8259 严格 JSON 异常报文校验，以及五份上游冻结快照的 SHA-256 与离线一致性校验（含对象类型错位、`TYPOGRAPHY_WEIGHTS`、调色板额外键、CSS 声明级校验与注释遮蔽反例）。执行方式：

```sh
python -B tools/check_docs.py
python -B tools/test_check_docs.py
python -I tools/check_conventions.py
python -B tools/test_check_conventions.py
git diff --check
```

Gradle 测试请在 `apps/agent-workbench` 目录使用项目 JDK 执行 `gradlew.bat --offline :spatial-core:test`。
