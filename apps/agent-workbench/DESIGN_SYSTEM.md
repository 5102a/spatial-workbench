# Spatial Workbench Design System Specification

面向 **Pico Space Pro（PICO OS 6）** 的空间计算设计系统与前端组件规范。本规范融合 **Apple visionOS Human Interface Guidelines**、**PICO OS 6 Spatial UI 规范**、**Linear / Raycast 信息层级方法论** 与 Micro-OLED + Pancake 光学实测经验，旨在打造**安静、克制、零按钮堆砌、高辨识度**的生产力空间界面。

---

## 1. 核心设计原则（Design Principles）

1. **安静优先（Calm Canvas First）**
   - 画面主角永远是**用户当前工作内容**（16:9 4K 桌面、AI 编排流或巨幕内容），而非控件本身。
   - **去盒化（Zero Box-Soup）**：静止状态下，次要与工具型操作**不绘制实体边框与填充底色**（使用 Ghost 幽灵按钮），只在眼动注视或指针悬停时通过 90Hz 合成器浮现玻璃高光胶囊。
2. **希克定律与按钮上限（Hick's Law & Action Budget）**
   - 每个可见区域最多 **1 个** 主行动按钮（Primary CTA，实心强调色）。
   - 主屏顶栏最多 **3 组** 元素：左侧身份标题、居中 **1 个** 统一分段胶囊（Segmented Control，承载 4 个核心模式）、右侧不超过 **3 个** 幽灵图标入口（侧翼开关 / 眼动光标 / 控制中心）。
   - 串流画布顶条常规态仅保留 **状态信息 + 1 个交互模式胶囊 + 1 个 `•••` 溢出菜单**，将低频运维项（归中、系统射线、长按右键、关键帧、断开、独立窗）折叠按需展开。
3. **渐进披露（Progressive Disclosure）**
   - **L0 高频层（常驻）**：核心模式切换（`AI` / `桌面` / `双联` / `影院`）、侧翼展开/收起、眼动光标开关、主内容直接操作。
   - **L1 语境层（按场景浮现）**：串流顶条的 `•••` 操控抽屉、AI 卡片的 `批准` 按钮（仅在 `待审批` 状态出现）。
   - **L2 控制中心层（点击 `⚙` 呼出）**：PICO 系统环境 / MR 透视、6 套空间组件主题、布局拓扑、侧翼宽度与弧度调节、多屏副屏绑定、语言与调试控制台。
4. **光学与人体工学舒适区（Ergonomic Optics）**
   - **125° 前向凹面驾驶舱**：主屏 `1120×630dp`（标准 `16:9`），左右翼默认 `360×630dp`（可调 `280–520dp`），严格以主屏左右边界为铰链轴（`pivot = Right / Left`，`z = 0.dp`，细缝 `6.dp`）向人眼圆心内弯（默认 `22°`，可调 `10°–38°`）。
   - **抗眩光烟熏玻璃**：在 4K Micro-OLED 与高亮原生 3D 系统环境下，拒绝高透乳白底板导致文字泛白；采用 `Material.Thick` 硬件磨砂 + 深色烟熏半透基底（`alpha 0.86–0.96`）与高对比半粗体字重（`Medium / SemiBold`）。

---

## 2. 设计令牌体系（Design Tokens）

### 2.1 色彩与表面层级（Surface Elevation）
所有色值由 `packages/spatial-core` 中的 `SpatialDesignSystemRegistry` 统一分发，禁止业务组件硬编码散落色值：

| 层级 | Token | 用途 | 光学规范 |
| --- | --- | --- | --- |
| **L0 窗口基底** | `panelFill` + `Material.Thick` | 主窗、左右翼、顶部状态胶囊 | 深色主题 `alpha 0.94–0.96`，亮色纸墨主题采用低眩光雾灰 `#EAECEF` |
| **L1 卡片容器** | `cardFill` + `borderColor` | KPI 卡片、会话卡、设置分组卡 | 与基底形成微妙明度差，边框 `1.0dp` 细线（战术 HUD `1.25dp`） |
| **L2 悬浮/选中态** | `elevatedFill` / `accent` | 分段选中胶囊、Control Center 浮层 | 保证文字对比度 `>= 7:1`（AAA 级空间可读性） |
| **语义状态色** | 翡翠绿 `#23D19E` / 琥珀 `#F5A629` / 冰蓝 `#38BDF8` / 珊瑚红 `#EB4752` | 运行中 / 待审批 / 就绪 / 异常 | 仅用于状态点、进度条与待审批高亮，不大面积铺底 |

### 2.2 字体排版尺度（Micro-OLED Spatial Typography）
以 `1.5m–1.8m` 观看距离校准，禁止使用低于 `12.5sp` 或 `Light/Thin` 细字重：

| 样式 Token | 字号 / 行高 | 字重 | 使用场景 |
| --- | --- | --- | --- |
| `windowTitle` | `22sp / 28sp` | SemiBold | 主窗口标题 |
| `sectionTitle` | `18sp / 24sp` | SemiBold | 侧翼标题、大盘 KPI 数值 |
| `cardTitle` | `16sp / 22sp` | SemiBold | 卡片标题、设置行主标签 |
| `body` | `15sp / 21sp` | Medium | 实时会话内容、主体正文 |
| `button` / `buttonCompact` | `15sp / 20sp` · `14sp / 18sp` | SemiBold | 胶囊按钮与分段标签 |
| `meta` / `badge` | `13.5sp / 18sp` · `13sp / 16sp` | Medium / SemiBold | 副标题、区块眉标、状态徽章 |

### 2.3 间距与圆角规范（4dp Grid & Concentric Radii）
- **网格基准**：统一 `4dp` 倍数（元素内距 `8dp/12dp`，卡片内边距 `14dp/16dp`，窗口外边距 `16dp/20dp`，模块间距 `12dp/14dp`）。
- **同心圆角（Concentric Radii）**：外窗 `32dp`（战术 HUD 紧凑模式 `18dp`），内层卡片 `20dp`（HUD `8dp`），按钮与分段胶囊 `999dp` 全圆角（HUD `8dp`），确保内外圆角视觉同心。

---

## 3. 组件库规范与 4 级交互层级（Component Library）

所有交互组件统一收敛至 `apps/agent-workbench/.../spatialkit/SpatialUiKit.kt`：

| 层级 | 组件 | 视觉特征 | 适用范围 |
| --- | --- | --- | --- |
| **Tier 1 主行动** | `SpatialGlassButton(PRIMARY)` | 实心强调色胶囊，高对比文字 | 单屏唯一核心确认：`发送`、`批准`、`连接` |
| **Tier 2 分段导航** | `SpatialSegmentedControl` | 单一深色玻璃轨道 + 单个高亮选中胶囊，未选中项无框 | 主模式切换（`AI / 桌面 / 双联 / 影院`）、控制中心分 Tab、双联/叠加切换 |
| **Tier 3 幽灵图标** | `SpatialGhostIconButton` | **静止无背景、无边框**；注视时 90Hz 合成器亮起发光玻璃胶囊 | 窗口控制（`⇄` / `↗` / `✕`）、溢出菜单（`•••`）、顶栏工具图标（`◫` / `◎` / `⚙`） |
| **Tier 4 开关与分组** | `SpatialToggleRow` + `SpatialSectionHeader` | 左侧主副文案 + 右侧现代拨片开关；分组眉标 + 细分隔线 | 控制中心内所有二元开关（实时眼动光标、长按右键、左右翼开关、顶栏仪表） |

---

## 4. 多模态空间交互规范（Spatial Interaction）

1. **90Hz 眼动注视反馈（Eye-Gaze Activation）**
   - 所有可交互控件通过 `SpatialHoverEffectGroup`（`TriggerAndResponder` + `Responder`）在 PICO OS 6 合成器中实现 **零主线程延迟** 激活反馈：注视时瞬间亮起 `2.2dp` 强调描边 + `1.05x–1.07x` 轻盈上浮，文字绝不泛白。
2. **串流 16ms 瞬态眼动准星与零印记原则**
   - `SpatialEyeGazeCursorGrid` 采用 `spatialHoverTween(16ms, LinearEasing)` + 单节点 `drawBehind` + `clearAndSetSemantics`，消除 250ms 拖尾与无障碍树膨胀。
   - **零残留印记**：点击松手瞬间按压反馈环立即消失，绝不在桌面画面滞留圆点。
3. **统一捏合手势状态机 & 原生射线协同**
   - **短捏（`< 420ms`）** = 左键单击；**捏合移动（`> 14px`）** = 左键拖拽；**原地长按（`>= 420ms`）** = 自动触发右键菜单。
   - 精确操控场景支持一键切入 **`手势激光`**，并支持直达 PICO OS 6 原生交互弹窗（`com.picovr.settings.action.INTERACTION`）启用系统级真实 3D 手部激光射线。

---

## 5. 前端实现与代码评审红线（Engineering Guardrails）

- **禁止裸堆按钮**：任何卡片或工具栏若并列超过 4 个按钮，必须改用 `SpatialSegmentedControl` 或收进 `•••` / `⚙` 控制中心。
- **语义与性能**：所有高频自定义绘制使用 `drawBehind` / `Canvas`，纯装饰性或覆盖层组件必须加 `clearAndSetSemantics` 避免阻塞 `pico-cli interact` 与无障碍遍历。
- **双语与零硬编码**：所有可见文案优先通过 `WorkbenchStrings` / `isZh` 中英双语输出；色彩与圆角一律读取 `LocalSpatialThemeTokens.current`。
