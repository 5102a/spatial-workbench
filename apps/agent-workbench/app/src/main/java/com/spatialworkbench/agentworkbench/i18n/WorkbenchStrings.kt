package com.spatialworkbench.agentworkbench.i18n

import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import java.util.Locale

/**
 * User-selectable language preference. [SYSTEM] follows the device/OS locale
 * (Simplified Chinese for `zh*` locales, English otherwise).
 */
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
    val volumeWindowLabel: String,
    val volumeActivePrefix: String,
    val rotateButton: String,
    val themeShortButton: String,
    val appStatusLabel: String,
    val nextThemeButton: String,
    val focusedButton: String,
    val focusButton: String,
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
        }

        ResolvedLanguage.EN_US -> theme.displayName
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
                else -> baseId
            }

            ResolvedLanguage.EN_US -> when (baseId) {
                WorkspaceContainerId.MAIN_PLANAR -> "Main Planar Workbench"
                WorkspaceContainerId.AUX_LOG_PLANAR -> "Stream Surface"
                WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC -> "3D Volume"
                WorkspaceContainerId.IMMERSIVE_STAGE -> "Immersive Stage"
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

    fun appStatusTitle(summary: AppRuntimeSummary): String = when (language) {
        ResolvedLanguage.ZH_CN ->
            "$appStatusLabel · ${healthLabel(summary.health)} · $themePrefix${themeName(summary.theme)}"
        ResolvedLanguage.EN_US ->
            "$appStatusLabel · ${healthLabel(summary.health)} · $themePrefix${themeName(summary.theme)}"
    }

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
        appTitle = "空间工作台 · AI Agent",
        languageButtonLabel = "EN",
        openStreamWindow = "串流窗",
        closeStreamWindow = "关串流",
        openVolumeWindow = "3D 体积",
        closeVolumeWindow = "关体积",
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
        volumeWindowLabel = "3D 体积窗",
        volumeActivePrefix = "当前：",
        rotateButton = "旋转",
        themeShortButton = "主题",
        appStatusLabel = "应用状态",
        nextThemeButton = "切主题",
        focusedButton = "已聚焦",
        focusButton = "聚焦",
        initialSystemLog = "[系统] 平面工作台已就绪，支持手势、鼠标及虚拟/实体键盘输入。",
        initialLastEvent = "共享空间（平面窗口）已就绪",
    )

    val enUs = WorkbenchStrings(
        language = ResolvedLanguage.EN_US,
        appTitle = "Spatial Workbench · AI Agent",
        languageButtonLabel = "中文",
        openStreamWindow = "Stream Win",
        closeStreamWindow = "Close Stream",
        openVolumeWindow = "3D Volume",
        closeVolumeWindow = "Close Volume",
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
        volumeWindowLabel = "3D Volume",
        volumeActivePrefix = "Active: ",
        rotateButton = "Rotate",
        themeShortButton = "Theme",
        appStatusLabel = "App Status",
        nextThemeButton = "Next Theme",
        focusedButton = "Focused",
        focusButton = "Focus",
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
