package com.spatialworkbench.agentworkbench.i18n

import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.MrSurfaceKind
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspacePreset
import java.util.Locale

enum class AppLanguage {
    SYSTEM,
    ZH_CN,
    EN_US;

    fun resolve(systemLanguage: String = Locale.getDefault().language): ResolvedLanguage = when (this) {
        ZH_CN -> ResolvedLanguage.ZH_CN
        EN_US -> ResolvedLanguage.EN_US
        SYSTEM -> if (systemLanguage.lowercase(Locale.ROOT).startsWith("zh")) {
            ResolvedLanguage.ZH_CN
        } else {
            ResolvedLanguage.EN_US
        }
    }

    fun toggle(systemLanguage: String = Locale.getDefault().language): AppLanguage =
        when (resolve(systemLanguage)) {
            ResolvedLanguage.ZH_CN -> EN_US
            ResolvedLanguage.EN_US -> ZH_CN
        }
}

enum class ResolvedLanguage(val bcp47Tag: String) {
    ZH_CN("zh-CN"),
    EN_US("en-US"),
}

data class WorkbenchStrings(
    val language: ResolvedLanguage,
    val appTitle: String,
    val languageButtonLabel: String,
    val openStreamWindow: String,
    val closeStreamWindow: String,
    val openVolumeWindow: String,
    val closeVolumeWindow: String,
    val openCinemaWindow: String,
    val closeCinemaWindow: String,
    val openDashboardWindow: String,
    val closeDashboardWindow: String,
    val openDevToolsWindow: String,
    val closeDevToolsWindow: String,
    val enterMrSpace: String,
    val exitMrSpace: String,
    val enterVrSpace: String,
    val exitVrSpace: String,
    val themePrefix: String,
    val hideKeys: String,
    val showKeys: String,
    val agentsHeading: String,
    val containersHeading: String,
    val approveButton: String,
    val sendButton: String,
    val promptPlaceholder: String,
    val virtualKeybarCaption: String,
    val remoteSurfaceTitle: String,
    val leftClickLabel: String,
    val rightClickLabel: String,
    val typeToRemoteLabel: String,
    val wireEventsHeading: String,
    val streamWindowDefaultTitle: String,
    val addStreamButton: String,
    val closeButton: String,
    val streamPromptPlaceholder: String,
    val sendKeyButton: String,
    val connectHostButton: String,
    val disconnectHostButton: String,
    val livePcFeedBadge: String,
    val loopbackFeedBadge: String,
    val volumeWindowLabel: String,
    val volumeActivePrefix: String,
    val rotateButton: String,
    val themeShortButton: String,
    val appStatusLabel: String,
    val nextThemeButton: String,
    val focusedButton: String,
    val focusButton: String,
    val cinemaTitle: String,
    val playButton: String,
    val pauseButton: String,
    val theaterDimOn: String,
    val theaterDimOff: String,
    val duckingOn: String,
    val duckingOff: String,
    val cinemaUrlPlaceholder: String,
    val loadUrlButton: String,
    val dashboardTitle: String,
    val metricsTab: String,
    val webAppTab: String,
    val addPanelButton: String,
    val reloadButton: String,
    val presetsHeading: String,
    val devToolsTitle: String,
    val injectClickButton: String,
    val injectInterruptButton: String,
    val pingHostButton: String,
    val saveMrAnchorButton: String,
    val mrAnchorsHeading: String,
    val inputRouterHeading: String,
    val environmentPacksHeading: String,
    val customLayoutHeading: String,
    val nextEnvButton: String,
    val nextLayoutButton: String,
    val widerLayoutButton: String,
    val closerLayoutButton: String,
    val toggleWingsButton: String,
    val importPackButton: String,
    val leftWingTitle: String,
    val rightWingTitle: String,
    val swapSlotButton: String,
    val autoSkinButton: String,
    val nextSkinButton: String,
    val initialSystemLog: String,
    val initialLastEvent: String,
) {
    fun spaceModeLabel(mode: StageImmersionMode?): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (mode) {
            null -> "共享空间 · 平面窗口"
            StageImmersionMode.MIXED -> "全空间 · MR 透视舞台"
            StageImmersionMode.PROGRESSIVE -> "全空间 · 渐进式舞台"
            StageImmersionMode.FULL -> "全空间 · VR 沉浸舞台"
        }

        ResolvedLanguage.EN_US -> when (mode) {
            null -> "Shared Space · Planar"
            StageImmersionMode.MIXED -> "Full Space · Stage (Mixed)"
            StageImmersionMode.PROGRESSIVE -> "Full Space · Stage (Progressive)"
            StageImmersionMode.FULL -> "Full Space · Stage (Full VR)"
        }
    }

    fun themeName(theme: SpatialBackdropTheme): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (theme) {
            SpatialBackdropTheme.MR_PASSTHROUGH -> "MR 实景"
            SpatialBackdropTheme.STUDIO_TWILIGHT -> "暮光工作室"
            SpatialBackdropTheme.CYBER_OPS -> "赛博运维"
            SpatialBackdropTheme.WARM_ATELIER -> "暖色工坊"
            SpatialBackdropTheme.CINEMA_DARK -> "影院暗场"
        }

        ResolvedLanguage.EN_US -> theme.displayName
    }

    fun environmentPackName(pack: EnvironmentPackSpec): String = when (language) {
        ResolvedLanguage.ZH_CN -> pack.nameZh
        ResolvedLanguage.EN_US -> pack.nameEn
    }

    fun layoutProfileName(profile: SpatialLayoutProfile): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (profile) {
            SpatialLayoutProfile.CURVED_SURROUND -> "环绕弧形"
            SpatialLayoutProfile.CINEMA_FOCUS -> "影院巨幕焦点"
            SpatialLayoutProfile.WIDE_TRIPTYCH -> "宽屏三联"
            SpatialLayoutProfile.COMPACT_DESK -> "紧凑桌面"
        }

        ResolvedLanguage.EN_US -> when (profile) {
            SpatialLayoutProfile.CURVED_SURROUND -> "Curved Surround"
            SpatialLayoutProfile.CINEMA_FOCUS -> "Cinema Focus"
            SpatialLayoutProfile.WIDE_TRIPTYCH -> "Wide Triptych"
            SpatialLayoutProfile.COMPACT_DESK -> "Compact Desk"
        }
    }

    fun sceneDirectionLabel(direction: SceneDirectionPreset): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (direction) {
            SceneDirectionPreset.SCHEME_A_ALPINE_GLASS -> "A·自然玻璃"
            SceneDirectionPreset.SCHEME_B_MIDNIGHT_CINEMA -> "B·暗夜影院"
            SceneDirectionPreset.SCHEME_C_WARM_ATELIER -> "C·暖调工坊"
            SceneDirectionPreset.SCHEME_D_MR_HYBRID -> "D·MR透视"
        }

        ResolvedLanguage.EN_US -> when (direction) {
            SceneDirectionPreset.SCHEME_A_ALPINE_GLASS -> "A · Alpine"
            SceneDirectionPreset.SCHEME_B_MIDNIGHT_CINEMA -> "B · Cinema"
            SceneDirectionPreset.SCHEME_C_WARM_ATELIER -> "C · Atelier"
            SceneDirectionPreset.SCHEME_D_MR_HYBRID -> "D · MR Desk"
        }
    }

    fun uiThemeLabel(themeId: SpatialUiThemeId): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (themeId) {
            SpatialUiThemeId.ALPINE_GLASS -> "冰川玻璃"
            SpatialUiThemeId.MIDNIGHT_COCKPIT -> "暗夜影院"
            SpatialUiThemeId.WARM_ATELIER -> "暖木工坊"
            SpatialUiThemeId.MR_ADAPTIVE -> "MR 高对比"
            SpatialUiThemeId.CYBER_HUD -> "战术 HUD"
            SpatialUiThemeId.ZEN_PAPER -> "极简纸墨"
        }

        ResolvedLanguage.EN_US -> when (themeId) {
            SpatialUiThemeId.ALPINE_GLASS -> "Vision Glass"
            SpatialUiThemeId.MIDNIGHT_COCKPIT -> "Midnight"
            SpatialUiThemeId.WARM_ATELIER -> "Warm Atelier"
            SpatialUiThemeId.MR_ADAPTIVE -> "MR Adaptive"
            SpatialUiThemeId.CYBER_HUD -> "Tactical HUD"
            SpatialUiThemeId.ZEN_PAPER -> "Zen Paper"
        }
    }

    fun centerDeckLabel(module: CenterDeckModule): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (module) {
            CenterDeckModule.AGENT_WORKBENCH -> "AI 工作台"
            CenterDeckModule.PC_STREAM_FULL -> "4K 电脑桌面"
            CenterDeckModule.CINEMA_THEATER -> "空间巨幕"
            CenterDeckModule.HYBRID_SPLIT -> "双联驾驶舱"
        }

        ResolvedLanguage.EN_US -> when (module) {
            CenterDeckModule.AGENT_WORKBENCH -> "AI Workbench"
            CenterDeckModule.PC_STREAM_FULL -> "4K PC Desktop"
            CenterDeckModule.CINEMA_THEATER -> "Spatial Cinema"
            CenterDeckModule.HYBRID_SPLIT -> "Dual Cockpit"
        }
    }

    fun windowTopologyName(topology: WorkspaceWindowTopology): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (topology) {
            WorkspaceWindowTopology.SOLO_COCKPIT -> "AI 三联舱"
            WorkspaceWindowTopology.STREAM_WORKSTATION -> "PC 串流主驾"
            WorkspaceWindowTopology.CINEMA_MONITOR -> "影院盯盘舱"
            WorkspaceWindowTopology.MULTI_WINDOW_PRO -> "全能驾驶舱"
            WorkspaceWindowTopology.FOCUS_SINGLE -> "专注单屏"
            WorkspaceWindowTopology.CUSTOM_COCKPIT -> "自定义布局"
        }

        ResolvedLanguage.EN_US -> when (topology) {
            WorkspaceWindowTopology.SOLO_COCKPIT -> "AI Trio"
            WorkspaceWindowTopology.STREAM_WORKSTATION -> "PC Stream Deck"
            WorkspaceWindowTopology.CINEMA_MONITOR -> "Cinema Watch"
            WorkspaceWindowTopology.MULTI_WINDOW_PRO -> "Full Cockpit"
            WorkspaceWindowTopology.FOCUS_SINGLE -> "Focus Single"
            WorkspaceWindowTopology.CUSTOM_COCKPIT -> "Custom Layout"
        }
    }

    fun wingModuleLabel(module: WingSlotModule): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (module) {
            WingSlotModule.AGENT_QUEUE -> "智能体队列"
            WingSlotModule.ENVIRONMENT_CONTROLS -> "环境与布局"
            WingSlotModule.PC_STREAM_PREVIEW -> "PC 串流"
            WingSlotModule.CINEMA_NOW_PLAYING -> "空间影院"
            WingSlotModule.TELEMETRY_SUMMARY -> "实时遥测"
        }

        ResolvedLanguage.EN_US -> when (module) {
            WingSlotModule.AGENT_QUEUE -> "Agent Queue"
            WingSlotModule.ENVIRONMENT_CONTROLS -> "Env & Layout"
            WingSlotModule.PC_STREAM_PREVIEW -> "PC Stream"
            WingSlotModule.CINEMA_NOW_PLAYING -> "Cinema"
            WingSlotModule.TELEMETRY_SUMMARY -> "Telemetry"
        }
    }

    fun presetName(preset: WorkspacePreset): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (preset) {
            WorkspacePreset.CINEMA_AND_WATCH -> "观影+AI盯盘"
            WorkspacePreset.MULTI_SCREEN_DEV -> "多屏开发"
            WorkspacePreset.MR_DESK_COMPANION -> "MR桌面伴侣"
            WorkspacePreset.ALL_IN_ONE -> "全能混排"
        }

        ResolvedLanguage.EN_US -> when (preset) {
            WorkspacePreset.CINEMA_AND_WATCH -> "Cinema + Watch"
            WorkspacePreset.MULTI_SCREEN_DEV -> "Multi-Screen Dev"
            WorkspacePreset.MR_DESK_COMPANION -> "MR Desk"
            WorkspacePreset.ALL_IN_ONE -> "All-in-One"
        }
    }

    fun endpointLabel(endpoint: InputTargetEndpoint): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (endpoint) {
            InputTargetEndpoint.LOOPBACK -> "本地回环"
            InputTargetEndpoint.REMOTE_PC -> "宿主机 PC"
            InputTargetEndpoint.AGENT_TERMINAL -> "Agent 终端"
            InputTargetEndpoint.WEB_PANEL -> "Web 面板"
            InputTargetEndpoint.CINEMA_PLAYER -> "观影播放器"
        }

        ResolvedLanguage.EN_US -> when (endpoint) {
            InputTargetEndpoint.LOOPBACK -> "Loopback"
            InputTargetEndpoint.REMOTE_PC -> "Remote PC"
            InputTargetEndpoint.AGENT_TERMINAL -> "Agent Terminal"
            InputTargetEndpoint.WEB_PANEL -> "Web Panel"
            InputTargetEndpoint.CINEMA_PLAYER -> "Cinema Player"
        }
    }

    fun surfaceKindLabel(kind: MrSurfaceKind): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (kind) {
            MrSurfaceKind.DESK_HORIZONTAL -> "水平桌面"
            MrSurfaceKind.WALL_VERTICAL -> "垂直墙面"
            MrSurfaceKind.WORLD_FREE -> "自由空间"
        }

        ResolvedLanguage.EN_US -> when (kind) {
            MrSurfaceKind.DESK_HORIZONTAL -> "Desk Surface"
            MrSurfaceKind.WALL_VERTICAL -> "Wall Surface"
            MrSurfaceKind.WORLD_FREE -> "Free Space"
        }
    }

    fun healthLabel(health: AppHealthState): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (health) {
            AppHealthState.NOMINAL -> "正常待机"
            AppHealthState.ACTIVE_WORK -> "活跃运行"
            AppHealthState.ATTENTION_NEEDED -> "待审批"
            AppHealthState.INTERRUPTED -> "已中断"
        }

        ResolvedLanguage.EN_US -> when (health) {
            AppHealthState.NOMINAL -> "Nominal"
            AppHealthState.ACTIVE_WORK -> "Active Work"
            AppHealthState.ATTENTION_NEEDED -> "Attention Needed"
            AppHealthState.INTERRUPTED -> "Interrupted"
        }
    }

    fun agentStatusLabel(status: AgentSessionStatus): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (status) {
            AgentSessionStatus.IDLE -> "空闲"
            AgentSessionStatus.RUNNING -> "运行中"
            AgentSessionStatus.AWAITING_APPROVAL -> "待审批"
            AgentSessionStatus.COMPLETED -> "已完成"
        }

        ResolvedLanguage.EN_US -> when (status) {
            AgentSessionStatus.IDLE -> "Idle"
            AgentSessionStatus.RUNNING -> "Running"
            AgentSessionStatus.AWAITING_APPROVAL -> "Awaiting Approval"
            AgentSessionStatus.COMPLETED -> "Completed"
        }
    }

    fun agentName(agent: AgentSession): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (agent.id) {
            "architect" -> "架构师"
            "coder" -> "开发助手"
            "asset-qa" -> "素材质检"
            else -> agent.name
        }

        ResolvedLanguage.EN_US -> agent.name
    }

    fun agentRole(agent: AgentSession): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (agent.id) {
            "architect" -> "空间架构与工程治理"
            "coder" -> "PICO Spatial SDK 实现"
            "asset-qa" -> "VR/MR 素材与空间预览"
            else -> agent.role
        }

        ResolvedLanguage.EN_US -> agent.role
    }

    fun agentSummary(agent: AgentSession): String {
        if (language == ResolvedLanguage.EN_US) return agent.summary
        return when {
            agent.summary == "Tracking Planar-first container topology and future Volumetric/Stage slots." ->
                "正在跟踪平面优先容器拓扑与 Volumetric / Stage 扩展槽位。"
            agent.summary == "Ready to run Gradle unit tests and assemble the debug APK." ->
                "已就绪，等待批准后执行 Gradle 单元测试并构建调试包。"
            agent.summary == "Waiting for the first 3D / Spatial Editor asset bundle." ->
                "等待首批 3D 与 Spatial Editor 素材包导入预览。"
            agent.summary == "Approved and running requested verification." ->
                "已获批准，正在执行请求的验证任务。"
            agent.summary.startsWith("Last command: ") ->
                "最近指令：${agent.summary.removePrefix("Last command: ")}"
            else -> agent.summary
        }
    }

    fun pointerButtonLabel(button: PointerButton): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (button) {
            PointerButton.PRIMARY -> "左键"
            PointerButton.SECONDARY -> "右键"
            PointerButton.MIDDLE -> "中键"
        }

        ResolvedLanguage.EN_US -> button.name
    }

    fun remoteTargetLabel(targetId: String, fallbackLabel: String): String = when (language) {
        ResolvedLanguage.ZH_CN -> when (targetId) {
            "btn_run_tests", "run_tests" -> "运行测试"
            "btn_inspect_ui", "inspect_ui" -> "检查界面"
            "remote_terminal" -> "远端终端"
            else -> fallbackLabel
        }

        ResolvedLanguage.EN_US -> fallbackLabel
    }

    fun containerLabel(containerId: String): String {
        val baseId = containerId.substringBefore(":")
        val suffix = containerId.substringAfter(":", "")
        val baseName = when (language) {
            ResolvedLanguage.ZH_CN -> when (baseId) {
                WorkspaceContainerId.MAIN_PLANAR -> "主平面工作台"
                WorkspaceContainerId.AUX_LOG_PLANAR -> "独立串流窗"
                WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC -> "3D 体积窗"
                WorkspaceContainerId.IMMERSIVE_STAGE -> "沉浸舞台空间"
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR -> "空间观影窗"
                WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR -> "可视化应用面板"
                WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR -> "底层调试台"
                else -> baseId
            }

            ResolvedLanguage.EN_US -> when (baseId) {
                WorkspaceContainerId.MAIN_PLANAR -> "Main Planar Workbench"
                WorkspaceContainerId.AUX_LOG_PLANAR -> "Stream Surface"
                WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC -> "3D Volume"
                WorkspaceContainerId.IMMERSIVE_STAGE -> "Immersive Stage"
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR -> "Cinema Player"
                WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR -> "Visual Dashboard"
                WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR -> "Spatial DevTools"
                else -> baseId
            }
        }
        return if (suffix.isEmpty()) baseName else "$baseName ($suffix)"
    }

    fun remoteStatusLine(cursorText: String, hitCount: Int, button: PointerButton): String = when (language) {
        ResolvedLanguage.ZH_CN -> "光标 $cursorText · 命中 $hitCount · 按键 ${pointerButtonLabel(button)}"
        ResolvedLanguage.EN_US -> "Cursor $cursorText · Hits $hitCount · Btn ${pointerButtonLabel(button)}"
    }

    fun streamSubtitle(cursorText: String, hitCount: Int, button: PointerButton): String = when (language) {
        ResolvedLanguage.ZH_CN -> "键鼠联动 · ${remoteStatusLine(cursorText, hitCount, button)}"
        ResolvedLanguage.EN_US -> "Linked Mouse/Keyboard · ${remoteStatusLine(cursorText, hitCount, button)}"
    }

    fun streamTitleWithIndex(index: Int): String = "$streamWindowDefaultTitle #$index"

    fun appStatusTitle(summary: AppRuntimeSummary): String =
        "$appStatusLabel · ${healthLabel(summary.health)} · $themePrefix${themeName(summary.theme)}"

    fun appStatusMetrics(summary: AppRuntimeSummary): String = when (language) {
        ResolvedLanguage.ZH_CN ->
            "运行 ${summary.runningAgents} · 待批 ${summary.pendingApprovals} · 容器 ${summary.openContainers} · 命中 ${summary.remoteHits}"
        ResolvedLanguage.EN_US ->
            "Running ${summary.runningAgents} · Pending ${summary.pendingApprovals} · Containers ${summary.openContainers} · Hits ${summary.remoteHits}"
    }

    fun volumeHeader(summary: AppRuntimeSummary, activeAgent: AgentSession): String =
        "$volumeWindowLabel · ${healthLabel(summary.health)} · $volumeActivePrefix${agentName(activeAgent)}"

    fun localizeLogEntry(entry: String): String {
        if (language == ResolvedLanguage.EN_US) return entry
        return when {
            entry == "[System] Planar workbench ready. Supports hand gesture, mouse, and virtual/hardware keyboard." ->
                initialSystemLog
            entry.startsWith("[You -> ") -> {
                // Translate only the generated header. A prompt can itself contain log markers.
                val header = entry.substringBefore("] ", missingDelimiterValue = "").removePrefix("[You -> ")
                val modality = InputSourceModality.entries.firstOrNull { header.endsWith(" | ${it.name}") }
                    ?: return entry
                val name = localizeKnownAgentName(header.removeSuffix(" | ${modality.name}"))
                val source = when (modality) {
                    InputSourceModality.GESTURE_PINCH -> "捏合手势"
                    InputSourceModality.HAND_DIRECT -> "手部直触"
                    InputSourceModality.VIRTUAL_MOUSE -> "虚拟鼠标"
                    InputSourceModality.HARDWARE_MOUSE -> "实体鼠标"
                    InputSourceModality.VIRTUAL_KEYBOARD -> "虚拟键盘"
                    InputSourceModality.HARDWARE_KEYBOARD -> "实体键盘"
                }
                "[你 -> $name | $source] ${entry.substringAfter("] ")}"
            }
            entry.startsWith("[Approve] ") && entry.endsWith(" authorized to run.") -> {
                val name = entry.removePrefix("[Approve] ").removeSuffix(" authorized to run.")
                "[审批] 已授权 ${localizeKnownAgentName(name)} 执行任务。"
            }
            else -> entry
        }
    }

    fun localizeLastEvent(event: String): String {
        if (language == ResolvedLanguage.EN_US) return event
        return when {
            event == "Shared Space (Planar) ready" -> initialLastEvent
            event == "Already in Shared Space" -> "当前已在共享空间"
            event == "Exited Stage; returned to Shared Space" -> "已退出沉浸舞台，返回共享空间"
            event == "Virtual keybar shown" -> "已显示虚拟控制键条"
            event == "Virtual keybar hidden" -> "已隐藏虚拟控制键条"
            event == "Sticky modifiers: none" -> "粘滞修饰键：无"
            event.startsWith("Sticky modifiers: ") -> "粘滞修饰键：${event.removePrefix("Sticky modifiers: ")}"
            event.startsWith("Pointer click mode: ") -> {
                val button = PointerButton.entries.firstOrNull { it.name == event.removePrefix("Pointer click mode: ") }
                    ?: return event
                "点击模式：${pointerButtonLabel(button)}"
            }
            event.startsWith("Ignored unknown agent: ") -> "已忽略未知智能体：${event.removePrefix("Ignored unknown agent: ")}"
            event.endsWith(" is not awaiting approval") ->
                "${localizeKnownAgentName(event.removeSuffix(" is not awaiting approval"))} 当前无需审批"
            event == "Stage requires EnterStage instead of OpenAuxWindow" -> "请使用进入舞台操作打开沉浸舞台"
            event == "Primary planar workbench window cannot be closed as auxiliary" -> "主工作台无法作为辅助窗口关闭"
            event.startsWith("Container already closed: ") ->
                "容器已关闭：${containerLabel(event.removePrefix("Container already closed: "))}"
            event == "Ignored empty prompt" -> "已忽略空白指令"
            event == "Cinema paused" -> "观影已暂停"
            event == "Companion offline" -> "宿主机伴侣已断开"
            event.startsWith("Cinema playing") -> "正在播放观影画面"
            event.startsWith("Companion connected") -> "已连接宿主机伴侣"
            event.startsWith("Live Agent Bus synced") -> "实时 Agent 总线已同步"
            event.startsWith("MR anchor saved: ") -> "已保存 MR 锚点：${event.removePrefix("MR anchor saved: ")}"
            event == "Custom layout updated" -> "已更新自定义空间布局"
            event.startsWith("360° Environment: ") -> "360° 全景环境：${event.removePrefix("360° Environment: ")}"
            event.startsWith("Scene direction: ") -> {
                val raw = event.removePrefix("Scene direction: ")
                val dir = SceneDirectionPreset.entries.firstOrNull { it.name == raw }
                "已切换空间方案：${dir?.let(::sceneDirectionLabel) ?: raw}"
            }
            event == "UI skin: Auto (follow environment)" -> "界面皮肤：跟随环境自动切换"
            event.startsWith("UI skin: ") -> {
                val raw = event.removePrefix("UI skin: ")
                val skin = SpatialUiThemeId.entries.firstOrNull { it.name == raw }
                "界面皮肤：${skin?.let(::uiThemeLabel) ?: raw}"
            }
            event.startsWith("Wing slot ") -> {
                val modName = event.substringAfter("-> ", "")
                val mod = WingSlotModule.entries.firstOrNull { it.name == modName }
                val sideZh = if (event.contains("LEFT")) "左翼" else "右翼"
                "${sideZh}槽位已切换：${mod?.let(::wingModuleLabel) ?: modName}"
            }
            event.startsWith("Layout profile: ") -> {
                val raw = event.removePrefix("Layout profile: ")
                val p = SpatialLayoutProfile.entries.firstOrNull { it.name == raw }
                "空间布局：${p?.let(::layoutProfileName) ?: raw}"
            }
            event.startsWith("Layout topology: ") -> {
                val raw = event.removePrefix("Layout topology: ")
                val t = WorkspaceWindowTopology.entries.firstOrNull { it.name == raw }
                "布局方案：${t?.let(::windowTopologyName) ?: raw}"
            }
            event.startsWith("Preset applied: ") -> {
                val raw = event.removePrefix("Preset applied: ")
                val preset = WorkspacePreset.entries.firstOrNull { it.name == raw }
                "已切换场景预设：${preset?.let(::presetName) ?: raw}"
            }
            event.startsWith("Input focus: ") -> {
                val raw = event.removePrefix("Input focus: ")
                val ep = InputTargetEndpoint.entries.firstOrNull { it.name == raw }
                "输入焦点：${ep?.let(::endpointLabel) ?: raw}"
            }
            event.startsWith("Focused agent: ") ->
                "已聚焦智能体：${localizeKnownAgentName(event.removePrefix("Focused agent: "))}"
            event.startsWith("Approved action for ") ->
                "已批准执行：${localizeKnownAgentName(event.removePrefix("Approved action for "))}"
            event.startsWith("Sent prompt to ") ->
                "已发送指令给 ${localizeKnownAgentName(event.removePrefix("Sent prompt to "))}"
            event.startsWith("Backdrop theme: ") -> {
                val raw = event.removePrefix("Backdrop theme: ")
                val matched = SpatialBackdropTheme.entries.firstOrNull { it.displayName == raw }
                "背景主题：${matched?.let(::themeName) ?: raw}"
            }
            event.startsWith("Language: ") -> {
                val tag = event.removePrefix("Language: ")
                if (tag.startsWith("zh")) "界面语言：简体中文" else "界面语言：English"
            }
            event.startsWith("Opened ") && event.contains(" container: ") -> {
                val cid = event.substringAfter(" container: ")
                "已打开容器：${containerLabel(cid)}"
            }
            event.startsWith("Closed container: ") -> {
                val cid = event.removePrefix("Closed container: ")
                "已关闭容器：${containerLabel(cid)}"
            }
            event.startsWith("Entered ${WorkspaceContainerId.IMMERSIVE_STAGE} (") -> {
                val modeName = event.substringAfter("(").substringBefore(")")
                val mode = StageImmersionMode.entries.firstOrNull { it.name == modeName }
                "已进入${spaceModeLabel(mode)}"
            }
            else -> event
        }
    }

    private fun localizeKnownAgentName(name: String): String = when (name) {
        "Architect" -> "架构师"
        "Coder" -> "开发助手"
        "Asset QA" -> "素材质检"
        else -> name
    }
}

object WorkbenchLocalizer {
    val zhCn = WorkbenchStrings(
        language = ResolvedLanguage.ZH_CN,
        appTitle = "空间工作台 · AI 与娱乐平台",
        languageButtonLabel = "EN",
        openStreamWindow = "串流窗",
        closeStreamWindow = "关串流",
        openVolumeWindow = "3D 体积",
        closeVolumeWindow = "关体积",
        openCinemaWindow = "观影窗",
        closeCinemaWindow = "关观影",
        openDashboardWindow = "应用面板",
        closeDashboardWindow = "关面板",
        openDevToolsWindow = "调试台",
        closeDevToolsWindow = "关调试",
        enterMrSpace = "MR 空间",
        exitMrSpace = "退 MR",
        enterVrSpace = "VR 空间",
        exitVrSpace = "退 VR",
        themePrefix = "主题：",
        hideKeys = "隐键条",
        showKeys = "显键条",
        agentsHeading = "智能体",
        containersHeading = "活跃容器：",
        approveButton = "批准",
        sendButton = "发送",
        promptPlaceholder = "输入指令或提示词（支持虚拟/实体键盘）",
        virtualKeybarCaption = "虚拟控制键（直达远端画面 / 终端）",
        remoteSurfaceTitle = "远端画面联调面",
        leftClickLabel = "左键",
        rightClickLabel = "右键",
        typeToRemoteLabel = "输入->远端",
        wireEventsHeading = "归一化输入事件流（可直连 WebSocket / WebRTC）：",
        streamWindowDefaultTitle = "独立串流窗",
        addStreamButton = "+ 串流",
        closeButton = "关闭",
        streamPromptPlaceholder = "向远端串流窗输入（键鼠联动）",
        sendKeyButton = "发按键",
        connectHostButton = "连宿主机",
        disconnectHostButton = "断宿主机",
        livePcFeedBadge = "实时 PC 串流",
        loopbackFeedBadge = "本地回环画布",
        volumeWindowLabel = "3D 体积窗",
        volumeActivePrefix = "当前：",
        rotateButton = "旋转",
        themeShortButton = "主题",
        appStatusLabel = "应用状态",
        nextThemeButton = "切主题",
        focusedButton = "已聚焦",
        focusButton = "聚焦",
        cinemaTitle = "空间观影厅",
        playButton = "播放",
        pauseButton = "暂停",
        theaterDimOn = "影院调光:开",
        theaterDimOff = "影院调光:关",
        duckingOn = "AI避让:开",
        duckingOff = "AI避让:关",
        cinemaUrlPlaceholder = "输入视频/NAS/HLS URL（留空播内置演示片）",
        loadUrlButton = "加载",
        dashboardTitle = "可视化应用面板",
        metricsTab = "可视化看板",
        webAppTab = "空间 Web 应用",
        addPanelButton = "+ 面板",
        reloadButton = "刷新",
        presetsHeading = "一键场景预设",
        devToolsTitle = "底层空间调试台",
        injectClickButton = "注入捏合点击",
        injectInterruptButton = "注入 Ctrl+C",
        pingHostButton = "探测宿主机 RTT",
        saveMrAnchorButton = "固化桌面/墙面锚点",
        mrAnchorsHeading = "MR 空间锚点注册表",
        inputRouterHeading = "多端输入桥焦点与抓包",
        environmentPacksHeading = "360° 全景环境包（内置 + 自定义导入）",
        customLayoutHeading = "自定义环绕空间布局",
        nextEnvButton = "切360°环境",
        nextLayoutButton = "切布局",
        widerLayoutButton = "展开间距+",
        closerLayoutButton = "收拢间距-",
        toggleWingsButton = "显/隐侧翼",
        importPackButton = "导入自定义包",
        leftWingTitle = "左侧环绕翼 · AI 智能体",
        rightWingTitle = "右侧环绕翼 · 环境与面板",
        swapSlotButton = "换槽位",
        autoSkinButton = "皮肤随环境",
        nextSkinButton = "切皮肤",
        initialSystemLog = "[系统] 平面工作台已就绪，支持手势、鼠标及虚拟/实体键盘输入。",
        initialLastEvent = "共享空间（平面窗口）已就绪",
    )

    val enUs = WorkbenchStrings(
        language = ResolvedLanguage.EN_US,
        appTitle = "Spatial Workbench · AI & Media",
        languageButtonLabel = "中文",
        openStreamWindow = "Stream",
        closeStreamWindow = "Close Stream",
        openVolumeWindow = "3D Vol",
        closeVolumeWindow = "Close Vol",
        openCinemaWindow = "Cinema",
        closeCinemaWindow = "Close Cinema",
        openDashboardWindow = "Dashboard",
        closeDashboardWindow = "Close Dash",
        openDevToolsWindow = "DevTools",
        closeDevToolsWindow = "Close Debug",
        enterMrSpace = "MR Space",
        exitMrSpace = "Exit MR",
        enterVrSpace = "VR Space",
        exitVrSpace = "Exit VR",
        themePrefix = "Theme: ",
        hideKeys = "Hide Keys",
        showKeys = "Show Keys",
        agentsHeading = "Agents",
        containersHeading = "Containers:",
        approveButton = "Approve",
        sendButton = "Send",
        promptPlaceholder = "Command / prompt (virtual or physical keyboard)",
        virtualKeybarCaption = "Virtual Control Keys (routes to Remote Surface / terminal)",
        remoteSurfaceTitle = "Remote Surface Loopback",
        leftClickLabel = "Left Click",
        rightClickLabel = "Right Click",
        typeToRemoteLabel = "Type->Remote",
        wireEventsHeading = "Normalized Wire Events (ready for WebSocket / WebRTC):",
        streamWindowDefaultTitle = "Stream Surface",
        addStreamButton = "+ Stream",
        closeButton = "Close",
        streamPromptPlaceholder = "Type into remote stream (linked keyboard)",
        sendKeyButton = "Send Key",
        connectHostButton = "Connect PC",
        disconnectHostButton = "Disconnect",
        livePcFeedBadge = "Live PC Feed",
        loopbackFeedBadge = "Loopback Canvas",
        volumeWindowLabel = "3D Volume",
        volumeActivePrefix = "Active: ",
        rotateButton = "Rotate",
        themeShortButton = "Theme",
        appStatusLabel = "App Status",
        nextThemeButton = "Next Theme",
        focusedButton = "Focused",
        focusButton = "Focus",
        cinemaTitle = "Spatial Cinema",
        playButton = "Play",
        pauseButton = "Pause",
        theaterDimOn = "Dim: ON",
        theaterDimOff = "Dim: OFF",
        duckingOn = "Ducking: ON",
        duckingOff = "Ducking: OFF",
        cinemaUrlPlaceholder = "Video / NAS / HLS URL (blank for built-in demo)",
        loadUrlButton = "Load",
        dashboardTitle = "Visual App Dashboard",
        metricsTab = "Live Metrics",
        webAppTab = "Spatial WebView",
        addPanelButton = "+ Panel",
        reloadButton = "Reload",
        presetsHeading = "Workspace Presets",
        devToolsTitle = "Spatial DevTools Console",
        injectClickButton = "Inject Pinch Click",
        injectInterruptButton = "Inject Ctrl+C",
        pingHostButton = "Ping Host RTT",
        saveMrAnchorButton = "Save MR Anchors",
        mrAnchorsHeading = "MR Spatial Anchor Registry",
        inputRouterHeading = "Multi-Endpoint Input Router & Capture",
        environmentPacksHeading = "360° Panoramic Environment Packs (Built-in + Custom)",
        customLayoutHeading = "Custom Surround Spatial Layout",
        nextEnvButton = "Next 360° Env",
        nextLayoutButton = "Next Layout",
        widerLayoutButton = "Spread +",
        closerLayoutButton = "Spread -",
        toggleWingsButton = "Toggle Wings",
        importPackButton = "Import Pack",
        leftWingTitle = "Left Surround Wing · AI Agents",
        rightWingTitle = "Right Surround Wing · Env & Layout",
        swapSlotButton = "Swap Slot",
        autoSkinButton = "Auto Skin",
        nextSkinButton = "Next Skin",
        initialSystemLog = "[System] Planar workbench ready. Supports hand gesture, mouse, and virtual/hardware keyboard.",
        initialLastEvent = "Shared Space (Planar) ready",
    )

    fun stringsFor(
        preference: AppLanguage,
        systemLanguage: String = Locale.getDefault().language,
    ): WorkbenchStrings = when (preference.resolve(systemLanguage)) {
        ResolvedLanguage.ZH_CN -> zhCn
        ResolvedLanguage.EN_US -> enUs
    }
}
