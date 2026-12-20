# Universal Spatial Runtime Architecture (L1–L5)

本文档定义 Spatial Workbench 面向 PICO OS 6（及后续空间计算平台）的 **5 层通用渲染、主题与布局解耦架构**，确保切换 360° 全景环境、MR 透视、UI 玻璃皮肤、3D 实体道具或空间布局时，底层业务能力（AI Agent 总线、PC 串流、空间影院、可视化面板、多端输入桥、DevTools）零中断且无需重复开发。

## 1. 分层边界

```mermaid
flowchart TB
    L5["L5 · 业务能力模块层 (apps/agent-workbench 等)<br/>AI Agent / PC Stream / Cinema / Dashboard / WebView / DevTools"]
    L4["L4 · 通用空间 UI 设计系统 (SpatialUiKit + Design Tokens v2)<br/>AetherDesk v2 双模式（Spatial Dark / Porcelain Light）· 6 旧主题兼容别名 · Always-Dark 边界 · 4dp 栅格"]
    L3["L3 · 空间槽位与布局编排层 (SpatialLayoutEngine + WingSlotModule)<br/>弧形环绕 / 影院主位 / 宽屏三联 / 紧凑桌面 · 槽位动态绑定"]
    L2["L2 · 通用 3D 场景运行时 (SpatialSceneRuntime)<br/>360° SkySphere + IBL · OpenUSD (.usdz/.usda) 道具槽 · 暗场与状态光效"]
    L1["L1 · 纯 Kotlin 空间契约内核 (packages/spatial-core)<br/>ScenePack Manifest · Design Tokens v2 · SlotBinding · State Reducer · i18n"]

    L5 --> L4
    L5 --> L3
    L4 --> L1
    L3 --> L1
    L2 --> L1
```

## 2. 核心解耦协议（L1）

1. **Scene Pack 清单（`EnvironmentPackSpec`）**：
   - 将视觉环境收敛为纯数据描述：`sourceType`（`ASSET_PANORAMA` / `FILE_PANORAMA` / `PASSTHROUGH`）、`panoramaPath`、`iblIntensity`、`theaterDimIblIntensity`、默认 `uiThemeId`、默认 `defaultLayoutProfile` 以及前景 OpenUSD 3D 道具槽（`foregroundPropAsset` / `foregroundPropScale`）。
   - 新增一套 360° 环境或 3D 工作室，只需提供资产文件与清单项，不改动场景渲染代码。
2. **空间 UI 设计 Token（`SpatialDesignTokensV2` + `SpatialDesignSystemRegistry`）**：
   - 唯一规范视觉为 AetherDesk Unified Design System v2.0 双模式：`SPATIAL_DARK`（Spatial Dark，默认）与 `PORCELAIN_LIGHT`（Porcelain Light）。事实来源在 `SpatialDesignTokensV2.kt`，上游 5 份快照锁定于 `aether-desk` 提交 `6627c9e80a33c16e87f80db86dc187a289414219`（schema `2.0.0`），详见[设计系统规范](../apps/agent-workbench/DESIGN_SYSTEM.md)。
   - `SpatialUiThemeId` 的 6 个旧标识（`ALPINE_GLASS`、`MIDNIGHT_COCKPIT`、`WARM_ATELIER`、`MR_ADAPTIVE`、`CYBER_HUD`、`ZEN_PAPER`）仅作迁移期兼容别名：前四者解析到 Spatial Dark，`WARM_ATELIER` / `ZEN_PAPER` 解析到 Porcelain Light，不再定义额外调色板。旧 `SpatialSurfaceTokens` 仍保留外窗圆角 `32dp`、多窗间距 `56dp` 等平台容器几何字段。
   - 与全局主题无关的 Always-Dark 面由 `SpatialAlwaysDarkTokensV2` 固定：远端画布 `#08101E`、遥测 HUD `rgba(10, 14, 22, 0.64)`、Safety Orb `rgba(12, 18, 32, 0.90)`（46pt 仅组件，宿主集成 WP-05 未实施）。PICO 光学覆盖将低于 `12.5sp` 的字号抬到 `12.5sp`，并保留 4dp 逻辑栅格、150/220ms 动效与 16ms 眼动例外。
   - 支持跟随 Scene Pack 与舞台模式自动解析主题，也支持用户独立锁定任意旧主题别名（控制中心以双模式选择器映射到 6 个持久化 id）；所有窗口共享同一套 v2 Token。当前已合入 `main` 的切片为 WP-01、WP-02A、WP-02B、WP-03、WP-04、WP-06、WP-07A、WP-08；WP-05 Safety Orb 宿主集成未实施。
3. **动态槽位编排（`SpatialLayoutProfile` + `WingSlotModule`）**：
   - 将 3D 空间位姿与具体业务内容解耦。左右环绕翼（`LEFT_WING` / `RIGHT_WING`）可动态绑定到 `AGENT_QUEUE`、`ENVIRONMENT_CONTROLS`、`PC_STREAM_PREVIEW`、`CINEMA_NOW_PLAYING` 或 `TELEMETRY_SUMMARY`。
   - 一键切换 **方案 A / B / C / D**（`ApplySceneDirection`）只更新空间呈现配置，不中断进行中的 Agent 会话、PC 串流连接或影院播放进度。

## 3. 资产规范与复用约定（L2 + 资产管线）

- **360° 全景图**：`2:1` Equirectangular（推荐 `2048×1024` 或 `4096×2048`），地平线严格位于垂直中线（50%），左右边缘无缝拼接；SkySphere 在 PICO Spatial SDK 6.3 上配合 `EulerAngles(90f, 0f, 0f)` 与 `MaterialCullingMode.FRONT` 渲染，并生成 IBL 供 3D 物体反射。
- **前景 3D 实体道具**：统一采用 OpenUSD `.usdz` / `.usda`（`UsdPreviewSurface` PBR 材质），使用真实米制尺寸与合理面数以保障多窗 90Hz 渲染。可由 `tools/build_spatial_assets.py` 或 PICO Spatial Editor (`pico-cli editor pack`) 生成与打包。
- **验证分层**：
  - 确定性契约（L1）：`packages/spatial-core` JVM 单测与离线门禁 `python -I -B tools/check_design_tokens.py --json` 覆盖红绿正反例、编解码不变量与 v2 令牌一致性；
  - 空间呈现（L2–L4）：PICO Emulator 6.3.1 `--spatial` 多主题实机截图验收**尚未完成**；Compose 运行时语义树、HUD 真实命中穿透与截图 Golden 基线均未验证；
  - 物理硬件体感（MR 透视融合、真机 90Hz 与双目舒适度）：明确单列待 Pico Space Pro 真机复核。
