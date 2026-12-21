package com.spatialworkbench.agentworkbench.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.aetherdesk.ffi.MobileAgentHostSession
import com.aetherdesk.ffi.MobileLocalAgentSpec
import com.aetherdesk.ffi.MobileTunnelSession
import com.aetherdesk.sdk.AetherAgentHubClient
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton
import com.spatialworkbench.acp.AcpA2aTaskResult
import com.spatialworkbench.acp.AcpActionOutcome
import com.spatialworkbench.acp.AcpExecutionEnvelope
import com.spatialworkbench.acp.AcpMcpServerInfo
import com.spatialworkbench.acp.AcpRemoteAgentSummary
import com.spatialworkbench.acp.AcpSkillDocument
import com.spatialworkbench.acp.AcpSkillSummary
import com.spatialworkbench.acp.AcpStreamStatusSnapshot
import com.spatialworkbench.acp.AcpSubagentTaskReport
import com.spatialworkbench.acp.AcpSubagentTaskSpec
import com.spatialworkbench.acp.AcpWebFetchResult
import com.spatialworkbench.acp.AcpWebSearchItem
import com.spatialworkbench.acp.AcpWorkspaceFileEntry
import com.spatialworkbench.acp.SpatialAcpHost
import com.spatialworkbench.acp.SpatialAcpRegistry
import com.spatialworkbench.acp.security.ApprovalBroker
import com.spatialworkbench.acp.security.AuditLogSink
import com.spatialworkbench.acp.security.FileAuditSink
import com.spatialworkbench.acp.security.InMemoryAuditSink
import com.spatialworkbench.acp.security.SpatialPolicyEngine
import com.spatialworkbench.acp.security.TamperEvidentAuditLogger
import com.spatialworkbench.agentcore.ai.HttpPiAiClient
import com.spatialworkbench.agentcore.ai.PiMessage
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.loop.PiAgentConfig
import com.spatialworkbench.agentcore.loop.PiAgentEvent
import com.spatialworkbench.agentcore.loop.PiAgentRuntime
import com.spatialworkbench.agentcore.loop.PiToolOutput
import com.spatialworkbench.agentcore.loop.SpokenSpeechRewriter
import com.spatialworkbench.agentcore.security.ExecutionContext
import com.spatialworkbench.agentcore.security.SensitiveRedactor
import com.spatialworkbench.agentcore.loop.WakeDecisionClassifier
import com.spatialworkbench.agentworkbench.content.ApprovalSheetNoticeKind
import com.spatialworkbench.agentworkbench.content.ApprovalSheetSpec
import com.spatialworkbench.agentworkbench.content.SpatialApprovalController
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.openPicoInteractionModeDialog
import com.spatialworkbench.agentworkbench.spatialkit.openPicoSystemEnvironmentPicker
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import com.spatialworkbench.agentworkbench.streaming.AetherTargetValidator
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AgentMessageRole {
    USER,
    ASSISTANT,
    TOOL,
    A2A_REMOTE,
    SYSTEM,
}

data class AgentChatEntry(
    val id: String = UUID.randomUUID().toString(),
    val role: AgentMessageRole,
    val text: String,
    val meta: String = "",
    val toolsUsed: List<String> = emptyList(),
    val isError: Boolean = false,
)

/**
 * Normalized A2A task state for the Agent Hub status matrix.
 *
 * Wire ids mirror the frozen A2A task states (`submitted`, `working`, `input-required`,
 * `completed`, `failed`, `canceled`). Any null, blank or unrecognized wire value maps to
 * [UNKNOWN] so the UI never renders an unverified state as success or completion.
 */
enum class A2aTaskState(val wireId: String) {
    SUBMITTED("submitted"),
    WORKING("working"),
    INPUT_REQUIRED("input-required"),
    COMPLETED("completed"),
    FAILED("failed"),
    CANCELED("canceled"),
    UNKNOWN("unknown"),
    ;

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELED

    val isSuccess: Boolean
        get() = this == COMPLETED

    val needsAttention: Boolean
        get() = this == INPUT_REQUIRED

    val isRecoverable: Boolean
        get() = this == FAILED || this == CANCELED

    companion object {
        fun fromWire(value: String?): A2aTaskState {
            val normalized = value?.trim()?.lowercase(Locale.ROOT)
            if (normalized.isNullOrEmpty()) return UNKNOWN
            if (normalized == "cancelled") return CANCELED
            return entries.firstOrNull { it != UNKNOWN && it.wireId == normalized } ?: UNKNOWN
        }
    }
}

data class AgentCoordinatorUiState(
    val settings: AgentRuntimeSettings = AgentRuntimeSettings(),
    val messages: List<AgentChatEntry> = listOf(
        AgentChatEntry(
            role = AgentMessageRole.SYSTEM,
            text = "嗨，我是星澜。直接喊「星澜同学」就能语音控制布局、主题、串流，也支持联网搜索、子智能体调研、MCP 与电脑端 A2A 联动。",
            meta = "星澜 · 语音助手",
        ),
    ),
    val isRunning: Boolean = false,
    val streamingText: String = "",
    val activeToolLabel: String? = null,
    val activeTurnTools: List<String> = emptyList(),
    val a2aHostRunning: Boolean = false,
    val a2aEndpointId: String = "",
    val a2aLocalAddrs: List<String> = emptyList(),
    val a2aHostStatus: String = "A2A 节点未启动",
    val llmTunnelActive: Boolean = false,
    val llmTunnelStatus: String = "",
    val remoteAgents: List<AcpRemoteAgentSummary> = emptyList(),
    val discoveringRemote: Boolean = false,
    val remoteDiscoveryCompleted: Boolean = false,
    val remoteDiscoveryError: String? = null,
    val selectedRemoteAgentId: String? = null,
    val selectedRemotePeerId: String? = null,
    val remoteTaskRunning: Boolean = false,
    val remoteTaskReply: String? = null,
    val remoteTaskError: String? = null,
    val remoteTaskAgentId: String? = null,
    val remoteTaskState: A2aTaskState = A2aTaskState.UNKNOWN,
    val lastTestStatus: String? = null,
)

interface SpatialUiBridge {
    fun dispatchAction(action: WorkspaceAction)
    fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome
}

/**
 * Process-scoped coordinator unifying:
 * - Built-in Pi-Core Kotlin agent (`PiAgentRuntime`)
 * - 31-command App Control Protocol (`SpatialAcpRegistry`)
 * - Dual-backend Spatial Voice Assistant (`SpatialVoiceAssistant`)
 * - Bidirectional AetherDesk A2A Hub over E2EE QUIC (`AetherAgentHubClient` + `MobileAgentHostSession`)
 */
object SpatialAgentCoordinator {
    private const val TAG = "SpatialAgentCoordinator"
    const val TUNNEL_ALPN: String = "aether-tunnel/1"
    const val GATEWAY_ADDRESS: String = "127.0.0.1:17860"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initLock = Any()
    private val a2aHostMutex = Mutex()
    private val llmTunnelMutex = Mutex()
    private val a2aHostGen = AtomicLong(0L)
    private val wakeGreetingIndex = AtomicLong(0L)
    private val remoteDiscoveryGen = DiscoveryGenerationGuard()
    private val remoteTaskGate = RemoteTaskGate()
    private data class PendingSupersededPrompt(
        val text: String,
        val fromVoice: Boolean,
        val skipUserAppend: Boolean,
    )

    private val localTurnRunning = AtomicBoolean(false)
    private val turnAbortFlag = AtomicBoolean(false)
    private val inRewritingPhase = AtomicBoolean(false)
    private val activeReplySeq = AtomicLong(0L)
    private val queuedSupersededPrompt = AtomicReference<PendingSupersededPrompt?>(null)
    private val activeSubagentRuntimes = java.util.concurrent.ConcurrentHashMap.newKeySet<PiAgentRuntime>()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var voiceAssistant: SpatialVoiceAssistant? = null
    @Volatile
    private var foregroundActive: Boolean = false
    @Volatile
    private var uiBridge: SpatialUiBridge? = null
    @Volatile
    private var a2aHostSession: MobileAgentHostSession? = null
    @Volatile
    private var llmTunnelSession: MobileTunnelSession? = null
    private val llmTunnelBoundPorts = LinkedHashSet<Int>()
    @Volatile
    private var llmTunnelHostId: String = ""
    @Volatile
    private var activeRelayUrlSpec: String = ""
    @Volatile
    private var activeRelayTokenSpec: String = ""

    private val _state = MutableStateFlow(AgentCoordinatorUiState())
    val state: StateFlow<AgentCoordinatorUiState> = _state.asStateFlow()

    private val _voiceState = MutableStateFlow(VoiceAssistantUiState())
    val voiceState: StateFlow<VoiceAssistantUiState> = _voiceState.asStateFlow()

    /**
     * Execute [block] synchronously on the Android main thread without ever deadlocking when
     * already called from the main looper, and explicitly distinguishing timeout vs success.
     */
    private fun <T> runOnMainSync(timeoutMs: Long = 2_000L, block: () -> T): Result<T> {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return runCatching(block)
        }
        val ref = AtomicReference<Result<T>>()
        val latch = CountDownLatch(1)
        mainHandler.post {
            ref.set(runCatching(block))
            latch.countDown()
        }
        val completed = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        if (!completed) {
            return Result.failure(IllegalStateException("MAIN_THREAD_TIMEOUT"))
        }
        return ref.get() ?: Result.failure(IllegalStateException("MAIN_THREAD_EMPTY_RESULT"))
    }

    private val acpHost: SpatialAcpHost = object : SpatialAcpHost {
        override fun getState(): WorkspaceState = SpatialWorkspaceStore.state.value

        /**
         * Single-path dispatch: when [uiBridge] is bound, route exclusively through `bridge.dispatchAction`
         * on the main thread (which performs both `SpatialWorkspaceStore.dispatch` and PICO Stage/Window
         * side effects) so toggle actions NEVER double-fire and `SwitchSceneOnly` always sees the true
         * pre-transition `previousMode`.
         */
        override fun dispatch(action: WorkspaceAction): WorkspaceState {
            val bridge = uiBridge ?: return SpatialWorkspaceStore.dispatch(action)
            val res = runOnMainSync {
                bridge.dispatchAction(action)
                SpatialWorkspaceStore.state.value
            }
            return res.getOrElse {
                Log.w(TAG, "UI bridge dispatch fallback for $action: ${it.message}")
                SpatialWorkspaceStore.dispatch(action)
            }
        }

        /**
         * Selective undo restoration: restores reversible layout/theme/wing/input/cinema/environment
         * preferences without wiping live discovered `agents`, `companionState`, or `promptDraft`,
         * and syncs PICO Stage transitions through [dispatch] if `activeStageMode` changed.
         */
        override fun restoreState(snapshot: WorkspaceState): WorkspaceState {
            val current = SpatialWorkspaceStore.state.value
            val stageChanged = current.activeStageMode != snapshot.activeStageMode ||
                (snapshot.activeStageMode != null && current.activeEnvironmentPackId != snapshot.activeEnvironmentPackId)
            val merged = current.copy(
                activeWindowTopology = snapshot.activeWindowTopology,
                centerDeckModule = snapshot.centerDeckModule,
                customLayout = snapshot.customLayout,
                leftWingModule = snapshot.leftWingModule,
                rightWingModule = snapshot.rightWingModule,
                leftWingVisible = snapshot.leftWingVisible,
                rightWingVisible = snapshot.rightWingVisible,
                expandedTopDeck = snapshot.expandedTopDeck,
                wingCurveDegreesOverride = snapshot.wingCurveDegreesOverride,
                wingWidthDpOverride = snapshot.wingWidthDpOverride,
                uiThemeOverride = snapshot.uiThemeOverride,
                backdropTheme = snapshot.backdropTheme,
                activeEnvironmentPackId = snapshot.activeEnvironmentPackId,
                language = snapshot.language,
                streamControlMode = snapshot.streamControlMode,
                eyeGazeCursorEnabled = snapshot.eyeGazeCursorEnabled,
                longPinchRightClickEnabled = snapshot.longPinchRightClickEnabled,
                streamMouseModeEnabled = snapshot.streamMouseModeEnabled,
                hybridOverlayMode = snapshot.hybridOverlayMode,
                cinemaState = snapshot.cinemaState,
            )
            SpatialWorkspaceStore.restoreSnapshot(merged)
            if (stageChanged) {
                if (snapshot.activeStageMode == null) {
                    dispatch(WorkspaceAction.ExitStage)
                } else {
                    dispatch(WorkspaceAction.SwitchSceneOnly(snapshot.activeEnvironmentPackId))
                }
            }
            return SpatialWorkspaceStore.state.value
        }

        override fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome {
            val bridge = uiBridge
                ?: return AcpActionOutcome(ok = false, summary = "Window bridge inactive", error = "UI_BRIDGE_UNBOUND")
            return runOnMainSync { bridge.openOrCloseWindow(windowKey, open) }.getOrElse { err ->
                AcpActionOutcome(
                    ok = false,
                    summary = "Window operation failed (${err.message})",
                    error = err.message ?: "MAIN_THREAD_ERROR",
                )
            }
        }

        override fun openPicoSystemEnvironmentPicker(): AcpActionOutcome {
            val ctx = appContext ?: return AcpActionOutcome(ok = false, summary = "Context unavailable", error = "NO_CONTEXT")
            return runOnMainSync { openPicoSystemEnvironmentPicker(ctx) }.fold(
                onSuccess = { ok ->
                    AcpActionOutcome(
                        ok = ok,
                        summary = if (ok) "Opened PICO OS 6 System Environment Picker" else "Could not open System Environment Picker",
                        error = if (ok) null else "PICKER_LAUNCH_FAILED",
                    )
                },
                onFailure = { err ->
                    AcpActionOutcome(ok = false, summary = "System picker timeout/error", error = err.message)
                },
            )
        }

        override fun openPicoInteractionDialog(): AcpActionOutcome {
            val ctx = appContext ?: return AcpActionOutcome(ok = false, summary = "Context unavailable", error = "NO_CONTEXT")
            return runOnMainSync { openPicoInteractionModeDialog(ctx) }.fold(
                onSuccess = { ok ->
                    AcpActionOutcome(
                        ok = ok,
                        summary = if (ok) "Opened PICO OS 6 Interaction Mode Settings" else "Could not open Interaction Settings",
                        error = if (ok) null else "INTERACTION_DIALOG_FAILED",
                    )
                },
                onFailure = { err ->
                    AcpActionOutcome(ok = false, summary = "Interaction dialog timeout/error", error = err.message)
                },
            )
        }

        override fun getStreamStatus(): AcpStreamStatusSnapshot {
            val hostSummary = SpatialWorkspaceStore.aetherHost.value
            val ctx = appContext
            val slotState = ctx?.let { AetherStreamBridge.slotFor(it, "cockpit_pc_main")?.state?.value }
            return AcpStreamStatusSnapshot(
                paired = hostSummary.isPaired,
                hostId = hostSummary.hostId,
                hostName = slotState?.hostName?.ifBlank { hostSummary.hostName } ?: hostSummary.hostName,
                directAddr = hostSummary.directAddr,
                connected = slotState?.connectionState == AetherConnectionState.CONNECTED || hostSummary.connected,
                connecting = slotState?.connectionState == AetherConnectionState.CONNECTING || hostSummary.connecting,
                fps = slotState?.telemetry?.fps ?: 0f,
                rttMs = slotState?.telemetry?.rttMs ?: 0f,
                qualityPreset = AetherTargetValidator.normalizeQualityPreset(slotState?.qualityPreset),
            )
        }

        override fun controlStream(command: String, qualityPreset: String?): AcpActionOutcome {
            val ctx = appContext ?: return AcpActionOutcome(ok = false, summary = "Context unavailable", error = "NO_CONTEXT")
            val slot = AetherStreamBridge.slotFor(ctx, "cockpit_pc_main")
                ?: return AcpActionOutcome(ok = false, summary = "AetherDesk SDK unavailable", error = "SDK_UNAVAILABLE")
            return when (command) {
                "connect" -> {
                    val saved = WorkspacePrefsStore.loadAetherTarget(ctx)
                    if (saved.hostId.isBlank()) {
                        AcpActionOutcome(ok = false, summary = "No paired PC host found", error = "NO_PAIRED_HOST")
                    } else {
                        slot.connect(
                            AetherConnectTarget(
                                hostId = saved.hostId,
                                directAddr = saved.directAddr,
                                relayUrl = saved.relayUrl,
                                qualityPreset = AetherTargetValidator.normalizeQualityPreset(qualityPreset),
                            ),
                        )
                        AcpActionOutcome(ok = true, summary = "Connecting to PC stream (${saved.hostName.ifBlank { saved.hostId.take(8) }})")
                    }
                }
                "disconnect" -> {
                    slot.disconnect()
                    AcpActionOutcome(ok = true, summary = "Disconnected PC stream")
                }
                "set_quality" -> {
                    val preset = AetherTargetValidator.normalizeQualityPreset(qualityPreset)
                    slot.updateQuality(preset, 60)
                    AcpActionOutcome(ok = true, summary = "Updated stream quality preset to $preset")
                }
                else -> AcpActionOutcome(ok = false, summary = "Unsupported stream command '$command'", error = "INVALID_CMD")
            }
        }

        override fun sendStreamInput(
            action: String,
            x: Float?,
            y: Float?,
            button: String?,
            text: String?,
            shortcut: String?,
        ): AcpActionOutcome {
            val ctx = appContext ?: return AcpActionOutcome(ok = false, summary = "Context unavailable", error = "NO_CONTEXT")
            val slot = AetherStreamBridge.slotFor(ctx, "cockpit_pc_main")
                ?: return AcpActionOutcome(ok = false, summary = "Stream slot unavailable", error = "NO_SLOT")
            if (slot.state.value.connectionState != AetherConnectionState.CONNECTED) {
                return AcpActionOutcome(
                    ok = false,
                    summary = "PC stream is not connected",
                    error = "STREAM_DISCONNECTED",
                    fixHint = "Call stream.control with command='connect' first.",
                )
            }
            if (slot.state.value.viewOnly) {
                return AcpActionOutcome(
                    ok = false,
                    summary = "PC stream is view-only; remote input is disabled",
                    error = "STREAM_VIEW_ONLY",
                    fixHint = "Turn off view-only mode before sending stream input.",
                )
            }
            return when (action) {
                "click", "right_click" -> {
                    val nx = (x ?: slot.state.value.cursorNormX).coerceIn(0f, 1f)
                    val ny = (y ?: slot.state.value.cursorNormY).coerceIn(0f, 1f)
                    val btn = if (action == "right_click" || button == "right") AetherMouseButton.RIGHT else AetherMouseButton.LEFT
                    val sent = slot.sendMouseClick(nx, ny, btn)
                    AcpActionOutcome(
                        ok = sent,
                        summary = if (sent) {
                            "Sent ${btn.name.lowercase()} click at (${"%.2f".format(nx)}, ${"%.2f".format(ny)})"
                        } else {
                            "PC stream rejected the click input"
                        },
                        error = if (sent) null else "STREAM_INPUT_REJECTED",
                    )
                }
                "type_text" -> {
                    val payload = text.orEmpty()
                    if (payload.isEmpty()) {
                        AcpActionOutcome(ok = false, summary = "Missing text", error = "EMPTY_TEXT")
                    } else {
                        val sent = slot.sendText(payload)
                        AcpActionOutcome(
                            ok = sent,
                            summary = if (sent) {
                                "Typed ${payload.length} characters into PC stream"
                            } else {
                                "PC stream rejected the text input"
                            },
                            error = if (sent) null else "STREAM_INPUT_REJECTED",
                        )
                    }
                }
                "shortcut" -> {
                    val sc = shortcut.orEmpty().trim()
                    if (sc.isEmpty()) {
                        AcpActionOutcome(ok = false, summary = "Missing shortcut name", error = "EMPTY_SHORTCUT")
                    } else {
                        val sent = slot.sendVirtualShortcut(sc)
                        AcpActionOutcome(
                            ok = sent,
                            summary = if (sent) {
                                "Sent shortcut '$sc' to PC stream"
                            } else {
                                "PC stream rejected shortcut '$sc'"
                            },
                            error = if (sent) null else "STREAM_INPUT_REJECTED",
                        )
                    }
                }
                else -> AcpActionOutcome(ok = false, summary = "Unsupported stream input '$action'", error = "INVALID_INPUT")
            }
        }

        override fun discoverRemoteAgents(skillFilter: String?): List<AcpRemoteAgentSummary> =
            discoverRemoteAgentsBlocking(skillFilter).agents

        override fun sendRemoteA2aTask(agentId: String, prompt: String, peerRef: String?): AcpA2aTaskResult =
            sendRemoteA2aTaskBlocking(agentId, prompt, peerRef)

        override fun queryOrCancelRemoteA2aTask(
            taskId: String,
            agentId: String,
            cancel: Boolean,
            peerRef: String?,
        ): AcpA2aTaskResult = queryOrCancelRemoteTaskBlocking(taskId, agentId, cancel, peerRef)

        override fun webSearch(query: String, maxResults: Int, lang: String): List<AcpWebSearchItem> =
            SpatialWebSearchClient.search(query, maxResults, lang)

        override fun webFetch(url: String, maxChars: Int): AcpWebFetchResult =
            SpatialWebSearchClient.fetchPublicUrl(url, maxChars)

        override fun listWorkspaceFiles(subDir: String): List<AcpWorkspaceFileEntry> =
            workspaceSandbox()?.listFiles(subDir).orEmpty()

        override fun readWorkspaceFile(relativePath: String, maxChars: Int): AcpActionOutcome =
            workspaceSandbox()?.readFile(relativePath, maxChars)
                ?: AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "NO_CONTEXT")

        override fun writeWorkspaceFile(relativePath: String, content: String, append: Boolean): AcpActionOutcome =
            workspaceSandbox()?.writeFile(relativePath, content, append)
                ?: AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "NO_CONTEXT")

        override fun deleteWorkspaceFile(relativePath: String): AcpActionOutcome =
            workspaceSandbox()?.deleteFile(relativePath)
                ?: AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "NO_CONTEXT")

        override fun runSubagents(tasks: List<AcpSubagentTaskSpec>): List<AcpSubagentTaskReport> =
            runParallelSubagentsBlocking(tasks)

        override fun listMcpServers(): List<AcpMcpServerInfo> =
            SpatialMcpClient.inspectServers(_state.value.settings.mcpServersSpec)

        override fun callMcpTool(serverName: String, toolName: String, arguments: JsonObject): AcpActionOutcome =
            SpatialMcpClient.callTool(_state.value.settings.mcpServersSpec, serverName, toolName, arguments)

        override fun listSkills(): List<AcpSkillSummary> =
            SpatialSkillRegistry.listSkills(
                skillsDir = appContext?.let { File(it.filesDir, "agent-workspace/skills") },
                remoteAgents = _state.value.remoteAgents,
                extraSkillsDirs = listOfNotNull(appContext?.let { File(it.filesDir, "skills") }),
            )

        override fun loadSkill(skillId: String): AcpSkillDocument? =
            SpatialSkillRegistry.loadSkill(
                skillId = skillId,
                skillsDir = appContext?.let { File(it.filesDir, "agent-workspace/skills") },
                remoteAgents = _state.value.remoteAgents,
                extraSkillsDirs = listOfNotNull(appContext?.let { File(it.filesDir, "skills") }),
            )
    }

    /**
     * Shared local HITL security runtime: one real [TamperEvidentAuditLogger], [ApprovalBroker],
     * [SpatialPolicyEngine] and [SpatialAcpRegistry] instance. Replaced once during
     * [ensureInitialized] with a file-backed audit sink under `filesDir/security-audit`.
     */
    @Volatile
    private var securityWiring: AgentSecurityWiring = AgentSecurityWiring(
        host = acpHost,
        allowRemoteControl = { _state.value.settings.allowRemoteControl },
        auditSink = InMemoryAuditSink(),
    )

    val acpRegistry: SpatialAcpRegistry
        get() = securityWiring.registry

    internal val approvalBroker: ApprovalBroker
        get() = securityWiring.approvalBroker

    internal val policyEngine: SpatialPolicyEngine
        get() = securityWiring.policyEngine

    internal val auditLogger: TamperEvidentAuditLogger
        get() = securityWiring.auditLogger

    private val approvalSheetControllerLock = Any()

    @Volatile
    private var approvalSheetControllerRef: SpatialApprovalController? = null

    /**
     * Returns the single trusted host approval controller bound to the current real
     * [ApprovalBroker]. Recreated lazily if the security wiring is replaced during init.
     */
    internal fun approvalSheetController(): SpatialApprovalController {
        approvalSheetControllerRef?.let { return it }
        return synchronized(approvalSheetControllerLock) {
            approvalSheetControllerRef?.let { return@synchronized it }
            SpatialApprovalController(broker = securityWiring.approvalBroker)
                .also { approvalSheetControllerRef = it }
        }
    }

    /**
     * Announces a denied or timed-out approval through the existing chat feed and optional TTS
     * path. Never mints or submits an approval decision.
     */
    fun announceApprovalOutcome(kind: ApprovalSheetNoticeKind, language: ResolvedLanguage) {
        val text = ApprovalSheetSpec.noticeText(kind, language)
        appendChat(
            AgentChatEntry(
                role = AgentMessageRole.SYSTEM,
                text = text,
                meta = "HITL",
            ),
        )
        val settings = _state.value.settings
        if (settings.ttsReplyEnabled) {
            voiceAssistant?.speakSummary(text, settings, language.bcp47Tag)
        }
    }

    private fun initializeSecurityWiring(context: Context) {
        val auditDir = File(context.filesDir, "security-audit")
        val fileSink: AuditLogSink = runCatching {
            if (!auditDir.exists() && !auditDir.mkdirs() && !auditDir.isDirectory) {
                throw IOException("Unable to create security audit directory")
            }
            FileAuditSink(File(auditDir, "audit.jsonl"))
        }.getOrElse { err ->
            Log.e(TAG, "Security audit file sink unavailable; T2/T3 will fail closed", err)
            UnavailableAuditSink(err)
        }
        securityWiring = runCatching {
            AgentSecurityWiring(
                host = acpHost,
                allowRemoteControl = { _state.value.settings.allowRemoteControl },
                auditSink = fileSink,
            )
        }.getOrElse { err ->
            Log.e(TAG, "Security audit logger recovery failed; T2/T3 will fail closed", err)
            AgentSecurityWiring(
                host = acpHost,
                allowRemoteControl = { _state.value.settings.allowRemoteControl },
                auditSink = UnavailableAuditSink(err),
            )
        }
        approvalSheetControllerRef = null
    }

    private val rewriterAiClient: HttpPiAiClient = HttpPiAiClient()
    private val speechRewriter: SpokenSpeechRewriter = SpokenSpeechRewriter(rewriterAiClient)
    private val wakeDecisionClassifier: WakeDecisionClassifier = WakeDecisionClassifier(HttpPiAiClient())

    private fun workspaceSandbox(): SpatialWorkspaceSandbox? =
        appContext?.let { SpatialWorkspaceSandbox(File(it.filesDir, "agent-workspace")) }

    val piRuntime: PiAgentRuntime = PiAgentRuntime(
        initialConfig = PiAgentConfig(),
        aiClient = HttpPiAiClient(),
        toolProvider = { emptyList() },
        acpExecutor = { ctx, tool, args -> securityWiring.executeAsToolOutput(ctx, tool, args) },
        visibleToolsProvider = { ctx -> securityWiring.registry.asVisiblePiAgentTools(ctx) },
        onTaskCanceled = { taskId ->
            securityWiring.approvalBroker.cancelForTaskWithAudit(taskId).getOrThrow()
        },
    )

    fun ensureInitialized(context: Context) {
        val ctx = context.applicationContext
        synchronized(initLock) {
            if (appContext != null) return
            appContext = ctx
            initializeSecurityWiring(ctx)
            val loaded = AgentRuntimePrefsStore.load(ctx)
            applySettingsInternal(loaded, persist = false)

            val voice = SpatialVoiceAssistant(ctx)
            voiceAssistant = voice
            // Replay cached foreground state so cold-start wake-word standby starts immediately
            // even when HomePage's DisposableEffect(lifecycleOwner) fired before LaunchedEffect.
            voice.setForegroundActive(foregroundActive)
            scope.launch {
                voice.state.collect { vs -> _voiceState.value = vs }
            }
            configureWakeStandbyFor(loaded)
            scope.launch {
                SpatialWorkspaceStore.state
                    .map { it.language.resolve() }
                    .distinctUntilChanged()
                    .collect { lang ->
                        configureWakeStandbyFor(_state.value.settings)
                        localizeInitialWelcomeMessageIfUntouched(lang)
                    }
            }

            // Start A2A Host automatically only when a paired peer already exists so we never
            // lock EndpointPool with an incompatible empty relay spec before first pairing.
            val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
            activeRelayUrlSpec = paired.relayUrl
            if (loaded.a2aHostEnabled && paired.hostId.isNotBlank()) {
                scope.launch { startOrRestartA2aHostSerialized(ctx, loaded, paired.relayUrl, "") }
            }
            if (requiredLoopbackPorts(loaded).isNotEmpty()) {
                scope.launch { ensureLlmLocalTunnelIfNeeded() }
            }
        }
    }

    fun bindUiBridge(bridge: SpatialUiBridge) {
        uiBridge = bridge
    }

    fun unbindUiBridge(bridge: SpatialUiBridge) {
        if (uiBridge === bridge) uiBridge = null
    }

    fun setForegroundActive(active: Boolean) {
        foregroundActive = active
        voiceAssistant?.setForegroundActive(active)
    }

    private fun localizeInitialWelcomeMessageIfUntouched(lang: ResolvedLanguage) {
        _state.update { st ->
            if (st.messages.size == 1 && st.messages[0].role == AgentMessageRole.SYSTEM) {
                val text = if (lang == ResolvedLanguage.ZH_CN) {
                    "嗨，我是星澜。直接喊「星澜同学」就能语音控制布局、主题、串流，也支持联网搜索、子智能体调研、MCP 与电脑端 A2A 联动。"
                } else {
                    "Hi, I'm Nova (星澜). Say \"Hey Nova\" or \"星澜同学\" anytime for layouts, themes, streaming, web search, subagents, MCP, or PC A2A."
                }
                val meta = if (lang == ResolvedLanguage.ZH_CN) "星澜 · 语音助手" else "Nova · Voice Assistant"
                st.copy(messages = listOf(st.messages[0].copy(text = text, meta = meta)))
            } else {
                st
            }
        }
    }

    fun refreshVoicePermissions() {
        voiceAssistant?.refreshCapabilities()
        configureWakeStandbyFor(_state.value.settings)
    }

    fun clearVoiceError() {
        voiceAssistant?.clearError()
    }

    private fun configureWakeStandbyFor(settings: AgentRuntimeSettings) {
        val voice = voiceAssistant ?: return
        val resolvedLang = SpatialWorkspaceStore.state.value.language.resolve()
        val isZh = resolvedLang == ResolvedLanguage.ZH_CN
        val localeTag = if (isZh) "zh-CN" else "en-US"
        voice.configureWakeStandby(
            settings = settings,
            localeTag = localeTag,
            onWakeOnly = {
                voice.playSpatialChime(ascending = true)
                val curSettings = _state.value.settings
                val curZh = SpatialWorkspaceStore.state.value.language.resolve() == ResolvedLanguage.ZH_CN
                val curLocale = if (curZh) "zh-CN" else "en-US"
                val greetingsZh = listOf("我在，请说。", "请讲。", "我在听。")
                val greetingsEn = listOf("I'm here, go ahead.", "Yes, listening.", "Go ahead.")
                val idx = (wakeGreetingIndex.getAndIncrement() % 3L).toInt()
                val greeting = if (curZh) greetingsZh[idx] else greetingsEn[idx]
                voice.speakWakeGreetingAndListen(
                    greeting = greeting,
                    settings = curSettings,
                    localeTag = curLocale,
                    onTranscript = { spoken -> submitPrompt(spoken, fromVoice = true) },
                )
            },
            onWakeCommand = { command ->
                voice.playSpatialChime(ascending = false)
                submitPrompt(command, fromVoice = true)
            },
            onBargeIn = {
                // User spoke while星澜 was speaking or working: interrupt current LLM turn immediately
                // (audio playback is already halted by SpatialVoiceAssistant before firing this callback).
                turnAbortFlag.set(true)
                piRuntime.abort()
                rewriterAiClient.abortRequest(turnAbortFlag)
                activeSubagentRuntimes.forEach { it.abort() }
                _state.update {
                    it.copy(
                        isRunning = false,
                        streamingText = "",
                        activeToolLabel = null,
                        activeTurnTools = emptyList(),
                    )
                }
            },
            onFuzzyWakeDecision = { transcript, wakeWords ->
                val curCfg = _state.value.settings.llmConfig
                val t0 = System.currentTimeMillis()
                val decision = wakeDecisionClassifier.decide(
                    transcript = transcript,
                    wakeWords = wakeWords,
                    baseConfig = curCfg,
                )
                Log.i(
                    TAG,
                    "WakeDecisionModel '${transcript.take(24)}' -> wake=${decision.shouldWake} cmd='${decision.command.take(24)}' err=${decision.error ?: "none"} (${System.currentTimeMillis() - t0}ms)",
                )
                if (!decision.shouldWake) {
                    null
                } else if (decision.command.isNotBlank()) {
                    WakeWordMatch.WakeWithCommand(
                        matchedPhrase = "LLM:${transcript.take(8)}",
                        command = decision.command,
                    )
                } else {
                    WakeWordMatch.WakeOnly(matchedPhrase = "LLM:${transcript.take(8)}")
                }
            },
        )
    }

    private fun requiredLoopbackPorts(settings: AgentRuntimeSettings): List<Int> {
        val ports = LinkedHashSet<Int>()
        WakeWordMatcher.extractLocalLoopbackPort(settings.llmConfig.baseUrl)?.let { ports += it }
        if (settings.voiceEngineMode == VoiceEngineMode.OPENAI_API) {
            WakeWordMatcher.extractLocalLoopbackPort(settings.effectiveVoiceBaseUrl())?.let { ports += it }
        }
        SpatialMcpClient.parseServerList(settings.mcpServersSpec).forEach { srv ->
            WakeWordMatcher.extractLocalLoopbackPort(srv.endpointUrl)?.let { ports += it }
        }
        return ports.toList()
    }

    /**
     * Keep A2A Hub Host allowlist & relay spec strictly synchronized whenever the user pairs a
     * PC or connects with a fresh invite relay/token (prevents EndpointPool relay conflicts).
     */
    fun syncPairedPeer(hostId: String, relayUrl: String = "", relayToken: String = "") {
        val ctx = appContext ?: return
        val cleanHost = hostId.trim()
        val settings = _state.value.settings
        val relayChanged = relayUrl.trim() != activeRelayUrlSpec || relayToken.trim() != activeRelayTokenSpec
        if (relayChanged) {
            activeRelayUrlSpec = relayUrl.trim()
            activeRelayTokenSpec = relayToken.trim()
        }

        // Always keep local LLM/Voice QUIC tunnels in sync with peer changes, independent of a2aHostEnabled.
        scope.launch {
            if (cleanHost.isNotEmpty() && requiredLoopbackPorts(settings).isNotEmpty()) {
                ensureLlmLocalTunnelIfNeeded(forceReconnect = cleanHost != llmTunnelHostId || relayChanged)
            } else if (cleanHost.isEmpty()) {
                closeLlmLocalTunnelSerialized()
            }
        }

        if (!settings.a2aHostEnabled) return
        val currentSession = a2aHostSession
        if (currentSession != null && !relayChanged && cleanHost.isNotEmpty()) {
            currentSession.setAllowedPeers(listOf(cleanHost))
            return
        }
        scope.launch {
            if (cleanHost.isNotEmpty()) {
                startOrRestartA2aHostSerialized(ctx, settings, relayUrl.trim(), relayToken.trim())
            } else {
                stopA2aHostSerialized()
            }
        }
    }

    fun updateSettings(transform: (AgentRuntimeSettings) -> AgentRuntimeSettings) {
        val prev = _state.value.settings
        val next = transform(prev)
        applySettingsInternal(next, persist = true)
        if (prev.wakeWordEnabled != next.wakeWordEnabled ||
            prev.wakeWords != next.wakeWords ||
            prev.voiceEngineMode != next.voiceEngineMode ||
            prev.voiceApiBaseUrl != next.voiceApiBaseUrl ||
            prev.voiceApiKey != next.voiceApiKey ||
            prev.sttModel != next.sttModel
        ) {
            configureWakeStandbyFor(next)
        }
        if (prev.llmConfig.baseUrl != next.llmConfig.baseUrl ||
            prev.voiceEngineMode != next.voiceEngineMode ||
            prev.voiceApiBaseUrl != next.voiceApiBaseUrl ||
            prev.mcpServersSpec != next.mcpServersSpec
        ) {
            scope.launch { ensureLlmLocalTunnelIfNeeded() }
        }
        val ctx = appContext ?: return
        if (prev.a2aHostEnabled != next.a2aHostEnabled ||
            prev.a2aAgentId != next.a2aAgentId ||
            prev.a2aAgentName != next.a2aAgentName
        ) {
            scope.launch {
                if (next.a2aHostEnabled) {
                    val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
                    startOrRestartA2aHostSerialized(
                        ctx,
                        next,
                        activeRelayUrlSpec.ifBlank { paired.relayUrl },
                        activeRelayTokenSpec,
                    )
                } else {
                    stopA2aHostSerialized()
                }
            }
        }
    }

    private fun applySettingsInternal(settings: AgentRuntimeSettings, persist: Boolean) {
        piRuntime.updateConfig { cfg ->
            cfg.copy(
                agentId = settings.a2aAgentId,
                agentName = settings.a2aAgentName,
                llmConfig = settings.llmConfig,
            )
        }
        _state.update { it.copy(settings = settings) }
        if (persist) {
            appContext?.let { AgentRuntimePrefsStore.save(it, settings) }
        }
    }

    fun toggleVoiceCapture() {
        val voice = voiceAssistant ?: return
        val currentVoice = _voiceState.value
        val activeState = _state.value
        val resolvedLang = SpatialWorkspaceStore.state.value.language.resolve()
        val localeTag = if (resolvedLang == ResolvedLanguage.ZH_CN) "zh-CN" else "en-US"

        when {
            currentVoice.phase == VoiceAssistantPhase.LISTENING -> {
                voice.stopListening()
            }
            currentVoice.phase == VoiceAssistantPhase.SPEAKING -> {
                voice.stopSpeaking()
            }
            else -> {
                voice.startListening(
                    settings = activeState.settings,
                    localeTag = localeTag,
                    onTranscript = { spoken -> submitPrompt(spoken, fromVoice = true) },
                )
            }
        }
    }

    fun abortCurrentRun() {
        turnAbortFlag.set(true)
        piRuntime.abort()
        rewriterAiClient.abortRequest(turnAbortFlag)
        activeSubagentRuntimes.forEach { it.abort() }
        voiceAssistant?.cancelAll()
        _state.update {
            it.copy(
                isRunning = false,
                streamingText = "",
                activeToolLabel = null,
                activeTurnTools = emptyList(),
            )
        }
    }

    fun submitPrompt(rawInput: String, fromVoice: Boolean = false, skipUserAppend: Boolean = false) {
        val text = rawInput.trim()
        if (text.isEmpty()) return

        val settings = _state.value.settings
        val resolvedLang = SpatialWorkspaceStore.state.value.language.resolve()
        val isZh = resolvedLang == ResolvedLanguage.ZH_CN
        val localeTag = if (isZh) "zh-CN" else "en-US"
        val shouldSpeakReply = fromVoice || (voiceAssistant?.isSessionActive() == true)

        if (WakeWordMatcher.isDismissalCommand(text)) {
            queuedSupersededPrompt.set(null)
            activeReplySeq.incrementAndGet()
            turnAbortFlag.set(true)
            piRuntime.abort()
            rewriterAiClient.abortRequest(turnAbortFlag)
            activeSubagentRuntimes.forEach { it.abort() }
            val bye = if (isZh) "好的，已回到待命状态。" else "Okay, returning to standby."
            if (!skipUserAppend) {
                appendChat(AgentChatEntry(role = AgentMessageRole.USER, text = text, meta = if (fromVoice) "语音" else "输入"))
            }
            appendChat(AgentChatEntry(role = AgentMessageRole.ASSISTANT, text = bye))
            voiceAssistant?.returnToStandby(speakGoodbye = shouldSpeakReply, settings = settings, localeTag = localeTag)
            return
        }

        if (shouldSpeakReply) {
            voiceAssistant?.activateSessionWindow()
        }

        if (!localTurnRunning.compareAndSet(false, true)) {
            voiceAssistant?.stopSpeaking()
            appendChat(AgentChatEntry(role = AgentMessageRole.USER, text = text, meta = if (fromVoice) "语音插话" else "插话"))
            if (inRewritingPhase.get()) {
                // Previous turn already finished reasoning and is rewriting/speaking an outdated reply:
                // skip that stale reply/TTS completely and immediately supersede with the new input!
                activeReplySeq.incrementAndGet()
                turnAbortFlag.set(true)
                rewriterAiClient.abortRequest(turnAbortFlag)
                queuedSupersededPrompt.set(PendingSupersededPrompt(text = text, fromVoice = fromVoice, skipUserAppend = true))
            } else {
                // Still executing tools/LLM: steer seamlessly so the running agent incorporates the
                // inserted input and produces ONE unified final conclusion.
                piRuntime.steer(text)
            }
            return
        }

        val mySeq = activeReplySeq.incrementAndGet()
        if (!skipUserAppend) {
            appendChat(
                AgentChatEntry(
                    role = AgentMessageRole.USER,
                    text = text,
                    meta = if (fromVoice) "语音" else "输入",
                ),
            )
        }
        turnAbortFlag.set(false)
        inRewritingPhase.set(false)
        val turnTraceId = newUuidV7TraceId()
        val turnTaskId = ExecutionContext.newTaskId()
        val turnContextId = "ctx_${turnTaskId.takeLast(8)}"

        scope.launch {
            voiceAssistant?.setAgentBusy(true)
            val turnTools = mutableListOf<String>()
            _state.update {
                it.copy(
                    isRunning = true,
                    streamingText = "",
                    activeToolLabel = null,
                    activeTurnTools = emptyList(),
                )
            }

            try {
                val voiceReflexCtx = securityWiring.localVoiceReflexContext(
                    traceId = turnTraceId,
                    taskId = turnTaskId,
                    contextId = turnContextId,
                )
                val localUiCtx = securityWiring.localUserUiContext(
                    traceId = turnTraceId,
                    taskId = turnTaskId,
                    contextId = turnContextId,
                )
                val localAgentCtx = securityWiring.localAgentContext(
                    agentId = settings.a2aAgentId,
                    traceId = turnTraceId,
                    taskId = turnTaskId,
                    contextId = turnContextId,
                )
                // Fast-path local ACP reflex (<20ms, zero LLM thinking wait) for crisp, unambiguous voice UI actions.
                if (fromVoice) {
                    tryInstantVoiceAcpReflex(text, isZh, voiceReflexCtx)?.let { (instantReply, usedTools) ->
                        _state.update {
                            it.copy(
                                isRunning = false,
                                streamingText = "",
                                activeToolLabel = null,
                                activeTurnTools = emptyList(),
                            )
                        }
                        if (activeReplySeq.get() == mySeq) {
                            appendChat(
                                AgentChatEntry(
                                    role = AgentMessageRole.ASSISTANT,
                                    text = instantReply,
                                    toolsUsed = usedTools,
                                ),
                            )
                            if (shouldSpeakReply) voiceAssistant?.speakSummary(instantReply, settings, localeTag)
                        }
                        return@launch
                    }
                }

                if (!settings.llmConfig.isConfigured()) {
                    val (quickReply, usedTools) = tryOfflineQuickAcpCommand(
                        text,
                        isZh,
                        if (fromVoice) voiceReflexCtx else localUiCtx,
                    )
                    _state.update {
                        it.copy(
                            isRunning = false,
                            streamingText = "",
                            activeToolLabel = null,
                            activeTurnTools = emptyList(),
                        )
                    }
                    if (activeReplySeq.get() == mySeq) {
                        appendChat(
                            AgentChatEntry(
                                role = AgentMessageRole.ASSISTANT,
                                text = quickReply,
                                toolsUsed = usedTools,
                            ),
                        )
                        if (shouldSpeakReply) voiceAssistant?.speakSummary(quickReply, settings, localeTag)
                    }
                    return@launch
                }

                ensureLlmLocalTunnelIfNeeded()

                val firstVisibleOutput = AtomicBoolean(false)
                val bridgeJob = if (shouldSpeakReply) {
                    scope.launch {
                        delay(1100L)
                        if (!firstVisibleOutput.get() && localTurnRunning.get() && !turnAbortFlag.get() && activeReplySeq.get() == mySeq) {
                            val fillersZh = listOf("收到，正在处理。", "好的，稍等一下。", "正在帮你查询。")
                            val fillersEn = listOf("On it, one moment.", "Checking now.", "Let me look into that.")
                            val idx = (wakeGreetingIndex.getAndIncrement() % 3L).toInt()
                            voiceAssistant?.speakSummary(
                                if (isZh) fillersZh[idx] else fillersEn[idx],
                                settings,
                                localeTag,
                            )
                        }
                    }
                } else {
                    null
                }

                val finalEvent = try {
                    piRuntime.runTurn(text, ctx = localAgentCtx) { ev ->
                        when (ev) {
                            is PiAgentEvent.TurnStart -> Unit
                            is PiAgentEvent.TextDelta -> {
                                // Keep raw intermediate LLM prose hidden from the clean spoken feed.
                                firstVisibleOutput.set(true)
                            }
                            is PiAgentEvent.ToolExecutionStart -> {
                                synchronized(turnTools) {
                                    turnTools.add(ev.toolName)
                                }
                                val snapshot = synchronized(turnTools) { turnTools.distinct() }
                                _state.update { st ->
                                    st.copy(
                                        activeToolLabel = friendlyToolLabel(ev.toolName, isZh),
                                        activeTurnTools = snapshot,
                                    )
                                }
                            }
                            is PiAgentEvent.ToolExecutionEnd -> {
                                // Hide raw tool output/details; only tool count & names are summarized on the final reply.
                                _state.update { st -> st.copy(activeToolLabel = null) }
                            }
                            is PiAgentEvent.SteerInjected -> Unit
                            else -> Unit
                        }
                    }
                } finally {
                    firstVisibleOutput.set(true)
                    bridgeJob?.cancel()
                }

                val usedToolsSnapshot = synchronized(turnTools) { turnTools.distinct() }
                when (finalEvent) {
                    is PiAgentEvent.Completed -> {
                        if (turnAbortFlag.get() || activeReplySeq.get() != mySeq) {
                            Log.i(TAG, "Skipping superseded turn reply (seq=$mySeq, latest=${activeReplySeq.get()})")
                            return@launch
                        }
                        inRewritingPhase.set(true)
                        val rawReply = finalEvent.finalText.ifBlank {
                            if (isZh) "已完成处理。" else "Done."
                        }
                        _state.update {
                            it.copy(
                                activeToolLabel = if (isZh) "星澜 · 整理回复中" else "Nova · Polishing reply",
                            )
                        }
                        // Dedicated fast no-thinking rewriter (DeepSeek V4.1 Flash, reasoningEffort=OFF)
                        // produces natural human broadcast spoken text displayed identically on screen & TTS.
                        val spokenText = speechRewriter.rewriteForSpeech(
                            rawReply = rawReply,
                            baseConfig = settings.llmConfig,
                            isZh = isZh,
                            abortFlag = turnAbortFlag,
                        ).ifBlank { if (isZh) "已完成处理。" else "Done." }
                        if (turnAbortFlag.get() || activeReplySeq.get() != mySeq) {
                            Log.i(TAG, "Skipping superseded post-rewrite TTS (seq=$mySeq, latest=${activeReplySeq.get()})")
                            return@launch
                        }
                        _state.update {
                            it.copy(
                                isRunning = false,
                                streamingText = "",
                                activeToolLabel = null,
                                activeTurnTools = emptyList(),
                            )
                        }
                        appendChat(
                            AgentChatEntry(
                                role = AgentMessageRole.ASSISTANT,
                                text = spokenText,
                                toolsUsed = usedToolsSnapshot,
                            ),
                        )
                        if (shouldSpeakReply && !turnAbortFlag.get() && activeReplySeq.get() == mySeq) {
                            voiceAssistant?.speakSummary(spokenText, settings, localeTag)
                        }
                    }
                    is PiAgentEvent.Aborted -> {
                        _state.update {
                            it.copy(
                                isRunning = false,
                                streamingText = "",
                                activeToolLabel = null,
                                activeTurnTools = emptyList(),
                            )
                        }
                        if (queuedSupersededPrompt.get() == null && activeReplySeq.get() == mySeq) {
                            val msg = if (isZh) "已暂停当前操作。" else "Stopped as requested."
                            appendChat(AgentChatEntry(role = AgentMessageRole.ASSISTANT, text = msg))
                        }
                    }
                    is PiAgentEvent.Error -> {
                        _state.update {
                            it.copy(
                                isRunning = false,
                                streamingText = "",
                                activeToolLabel = null,
                                activeTurnTools = emptyList(),
                            )
                        }
                        if (llmTunnelSession != null && WakeWordMatcher.extractLocalLoopbackPort(settings.llmConfig.baseUrl) != null) {
                            closeLlmLocalTunnelSerialized()
                        }
                        val errText = if (isZh) "连接模型时出现异常：${finalEvent.message}" else "I hit a snag calling the model: ${finalEvent.message}"
                        if (activeReplySeq.get() == mySeq) {
                            appendChat(
                                AgentChatEntry(
                                    role = AgentMessageRole.ASSISTANT,
                                    text = errText,
                                    toolsUsed = usedToolsSnapshot,
                                    isError = true,
                                ),
                            )
                            if (shouldSpeakReply && !turnAbortFlag.get()) voiceAssistant?.speakSummary(errText, settings, localeTag)
                        }
                    }
                    else -> {
                        _state.update {
                            it.copy(
                                isRunning = false,
                                streamingText = "",
                                activeToolLabel = null,
                                activeTurnTools = emptyList(),
                            )
                        }
                    }
                }
            } finally {
                inRewritingPhase.set(false)
                localTurnRunning.set(false)
                voiceAssistant?.setAgentBusy(false)
                val nextSuperseded = queuedSupersededPrompt.getAndSet(null)
                if (nextSuperseded != null) {
                    submitPrompt(
                        rawInput = nextSuperseded.text,
                        fromVoice = nextSuperseded.fromVoice,
                        skipUserAppend = nextSuperseded.skipUserAppend,
                    )
                }
            }
        }
    }

    fun testLlmConnection() {
        val settings = _state.value.settings
        _state.update { it.copy(lastTestStatus = "Testing ${settings.llmConfig.model} (${settings.llmConfig.reasoningEffort.wireId})…") }
        scope.launch {
            ensureLlmLocalTunnelIfNeeded(forceReconnect = false)
            var res = runCatching {
                HttpPiAiClient().complete(
                    config = settings.llmConfig.copy(maxTokens = 256, streamingEnabled = false),
                    messages = listOf(PiMessage.User("Reply strictly with OK.")),
                    tools = emptyList(),
                    abortFlag = AtomicBoolean(false),
                    onTextDelta = {},
                )
            }
            if (res.isFailure && llmTunnelSession != null) {
                ensureLlmLocalTunnelIfNeeded(forceReconnect = true)
                res = runCatching {
                    HttpPiAiClient().complete(
                        config = settings.llmConfig.copy(maxTokens = 256, streamingEnabled = false),
                        messages = listOf(PiMessage.User("Reply strictly with OK.")),
                        tools = emptyList(),
                        abortFlag = AtomicBoolean(false),
                        onTextDelta = {},
                    )
                }
            }
            val status = res.fold(
                onSuccess = { r -> "OK · ${r.text.take(40).ifBlank { settings.llmConfig.model }} (${settings.llmConfig.reasoningEffort.wireId})" },
                onFailure = { err -> "Failed: ${err.message ?: err.javaClass.simpleName}" },
            )
            _state.update { it.copy(lastTestStatus = status) }
        }
    }

    /**
     * When the LLM API targets `http://127.0.0.1:<port>` (e.g. PC local AsterGate on 18080),
     * verify loopback reachability first (reuse an active tunnel or ADB reverse), and otherwise
     * automatically open an E2EE QUIC `MobileTunnelSession` local forward to the paired PC.
     */
    private suspend fun ensureLlmLocalTunnelIfNeeded(forceReconnect: Boolean = false) = llmTunnelMutex.withLock {
        val ctx = appContext ?: return@withLock
        val ports = requiredLoopbackPorts(_state.value.settings)
        if (ports.isEmpty()) {
            closeLlmLocalTunnelLocked()
            _state.update { it.copy(llmTunnelActive = false, llmTunnelStatus = "") }
            return@withLock
        }

        val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
        if (llmTunnelSession != null && (forceReconnect || !llmTunnelBoundPorts.containsAll(ports) || llmTunnelHostId != paired.hostId.trim())) {
            closeLlmLocalTunnelLocked()
        }

        val unreachablePorts = if (forceReconnect) ports else ports.filterNot { isLoopbackPortReachable(it) }
        if (unreachablePorts.isEmpty()) {
            val portList = ports.joinToString("/")
            val label = if (llmTunnelSession != null) {
                "QUIC 隧道 127.0.0.1:$portList 已就绪"
            } else {
                "本地网关 127.0.0.1:$portList 已连通"
            }
            _state.update { it.copy(llmTunnelActive = true, llmTunnelStatus = label) }
            return@withLock
        }

        closeLlmLocalTunnelLocked()
        val client = AetherStreamBridge.client(ctx) ?: run {
            _state.update { it.copy(llmTunnelActive = false, llmTunnelStatus = "等待本地网关 ${unreachablePorts.joinToString("/")}（SDK 未就绪）") }
            return@withLock
        }
        if (paired.hostId.isBlank()) {
            _state.update { it.copy(llmTunnelActive = false, llmTunnelStatus = "本地网关 ${unreachablePorts.joinToString("/")} 未连通（尚未配对电脑）") }
            return@withLock
        }
        val relayUrls = activeRelayUrlSpec.ifBlank { paired.relayUrl }.trim()
        val relayTokens = activeRelayTokenSpec.trim()
        runCatching {
            val loopbackHost = GATEWAY_ADDRESS.substringBefore(':')
            val session = client.core.connectTunnel(
                hostId = paired.hostId.trim(),
                directAddr = paired.directAddr.trim(),
                relayUrl = relayUrls,
                relayToken = relayTokens,
            )
            try {
                for (p in unreachablePorts) {
                    session.addLocalForward(
                        ruleId = p.toULong(),
                        listenPort = p.toUShort(),
                        targetHost = loopbackHost,
                        targetPort = p.toUShort(),
                    )
                }
            } catch (err: Throwable) {
                runCatching { session.disconnect() }
                runCatching { session.close() }
                throw err
            }
            llmTunnelSession = session
            llmTunnelBoundPorts.clear()
            llmTunnelBoundPorts.addAll(unreachablePorts)
            llmTunnelHostId = paired.hostId.trim()
            val hostLabel = paired.hostName.ifBlank { paired.hostId.take(8) }
            val portList = ports.joinToString("/")
            Log.i(TAG, "Opened E2EE QUIC (" + TUNNEL_ALPN + ") local forward $loopbackHost:$portList -> $hostLabel")
            _state.update {
                it.copy(
                    llmTunnelActive = true,
                    llmTunnelStatus = "QUIC 隧道 $loopbackHost:$portList → $hostLabel 已打通",
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "Auto QUIC tunnel ${unreachablePorts.joinToString("/")} unavailable: ${err.message}")
            _state.update {
                it.copy(
                    llmTunnelActive = false,
                    llmTunnelStatus = "QUIC 隧道 ${unreachablePorts.joinToString("/")} 待配对授权（${err.message?.take(48) ?: "未连接"}）",
                )
            }
        }
    }

    private suspend fun closeLlmLocalTunnelSerialized() = llmTunnelMutex.withLock {
        closeLlmLocalTunnelLocked()
    }

    private fun closeLlmLocalTunnelLocked() {
        val prev = llmTunnelSession
        llmTunnelSession = null
        llmTunnelBoundPorts.clear()
        llmTunnelHostId = ""
        prev?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
    }

    private fun isLoopbackPortReachable(port: Int): Boolean =
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(GATEWAY_ADDRESS.substringBefore(':'), port), 250)
                true
            }
        }.getOrDefault(false)

    fun triggerRemoteDiscovery() {
        val token = remoteDiscoveryGen.issue()
        if (!remoteDiscoveryGen.isCurrent(token)) return
        _state.update {
            if (!remoteDiscoveryGen.isCurrent(token)) return@update it
            it.copy(
                discoveringRemote = true,
                remoteDiscoveryCompleted = false,
                remoteDiscoveryError = null,
            )
        }
        scope.launch {
            val outcome = discoverRemoteAgentsBlocking(null)
            if (!remoteDiscoveryGen.isCurrent(token)) return@launch
            _state.update { cur ->
                if (!remoteDiscoveryGen.isCurrent(token)) return@update cur
                val hasError = outcome.error != null
                val nextAgents = if (hasError) cur.remoteAgents else outcome.agents
                val selectedStillPresent = hasError ||
                    cur.selectedRemoteAgentId == null ||
                    nextAgents.any { it.agentId == cur.selectedRemoteAgentId && it.peerId == cur.selectedRemotePeerId }
                cur.copy(
                    discoveringRemote = false,
                    remoteAgents = nextAgents,
                    remoteDiscoveryCompleted = true,
                    remoteDiscoveryError = outcome.error,
                    selectedRemoteAgentId = if (selectedStillPresent) cur.selectedRemoteAgentId else null,
                    selectedRemotePeerId = if (selectedStillPresent) cur.selectedRemotePeerId else null,
                )
            }
            if (!remoteDiscoveryGen.isCurrent(token)) return@launch
            if (outcome.error == null) {
                syncRemoteAgentsIntoWorkspace(outcome.agents)
            } else {
                Log.w(TAG, "A2A remote discovery error: ${outcome.error}")
            }
        }
    }

    fun selectRemoteAgent(agentId: String, peerRef: String?) {
        _state.update {
            it.copy(
                selectedRemoteAgentId = agentId.takeIf { id -> id.isNotBlank() },
                selectedRemotePeerId = peerRef?.trim()?.ifEmpty { null },
                remoteTaskReply = null,
                remoteTaskError = null,
                remoteTaskAgentId = null,
                remoteTaskState = A2aTaskState.UNKNOWN,
            )
        }
    }

    fun sendRemoteTaskFromHub(agentId: String, peerRef: String?, prompt: String): Boolean {
        val cleanPrompt = prompt.trim()
        val cleanAgentId = agentId.trim()
        val cleanPeerRef = peerRef?.trim()?.ifEmpty { null }
        if (cleanPrompt.isEmpty() || cleanAgentId.isEmpty()) return false
        // Reserve the single-flight slot before touching UI state. A concurrent second send is
        // rejected without overwriting the in-flight task's error/result fields.
        val lease = remoteTaskGate.tryStart(cleanAgentId, cleanPeerRef) ?: return false
        if (!_state.value.settings.allowRemoteControl) {
            val error = "REMOTE_CONTROL_DISABLED"
            remoteTaskGate.finish(lease) {
                _state.update {
                    it.copy(
                        remoteTaskReply = null,
                        remoteTaskError = error,
                        remoteTaskAgentId = cleanAgentId,
                        remoteTaskState = A2aTaskState.FAILED,
                    )
                }
            }
            return false
        }
        val isZh = SpatialWorkspaceStore.state.value.language.resolve() == ResolvedLanguage.ZH_CN
        appendChat(
            AgentChatEntry(
                role = AgentMessageRole.USER,
                text = cleanPrompt,
                meta = if (isZh) "A2A → $cleanAgentId" else "A2A -> $cleanAgentId",
            ),
        )
        _state.update {
            it.copy(
                remoteTaskRunning = true,
                remoteTaskReply = null,
                remoteTaskError = null,
                remoteTaskAgentId = cleanAgentId,
                remoteTaskState = A2aTaskState.WORKING,
                selectedRemoteAgentId = cleanAgentId,
                selectedRemotePeerId = cleanPeerRef ?: it.selectedRemotePeerId,
            )
        }
        val expectedPeerId = _state.value.selectedRemotePeerId
        scope.launch {
            var result: AcpA2aTaskResult? = null
            var cancelled = false
            try {
                result = sendRemoteA2aTaskBlocking(cleanAgentId, cleanPrompt, cleanPeerRef)
            } catch (c: CancellationException) {
                cancelled = true
                throw c
            } catch (t: Throwable) {
                result = AcpA2aTaskResult(
                    ok = false,
                    state = "failed",
                    error = t.message?.trim()?.takeIf { it.isNotEmpty() } ?: t.javaClass.simpleName,
                )
            } finally {
                val finalResult = when {
                    result != null -> result
                    cancelled -> AcpA2aTaskResult(
                        ok = false,
                        state = "canceled",
                        error = "Remote A2A task canceled",
                    )
                    else -> AcpA2aTaskResult(
                        ok = false,
                        state = "failed",
                        error = "Remote A2A task failed",
                    )
                }
                val finalState = A2aTaskState.fromWire(finalResult.state)
                val isAwaitingApproval = finalState == A2aTaskState.INPUT_REQUIRED
                val isFailed = finalState == A2aTaskState.FAILED ||
                    finalState == A2aTaskState.UNKNOWN ||
                    finalResult.error == "REMOTE_CONTROL_DISABLED"
                val reply = finalResult.replyText?.trim()?.takeIf { it.isNotEmpty() }
                val error = finalResult.error?.trim()?.takeIf { it.isNotEmpty() }
                val owned = remoteTaskGate.finish(lease) {
                    _state.update { cur ->
                        val selectionMatches =
                            cur.selectedRemoteAgentId == cleanAgentId &&
                                cur.selectedRemotePeerId == expectedPeerId
                        cur.copy(
                            remoteTaskRunning = false,
                            remoteTaskReply = if (selectionMatches) {
                                val replyState = finalState == A2aTaskState.COMPLETED ||
                                    finalState == A2aTaskState.SUBMITTED ||
                                    finalState == A2aTaskState.WORKING ||
                                    isAwaitingApproval
                                if (replyState) reply else null
                            } else {
                                cur.remoteTaskReply
                            },
                            remoteTaskError = if (selectionMatches) {
                                if (isFailed) (error ?: "Remote A2A task failed") else null
                            } else {
                                cur.remoteTaskError
                            },
                            remoteTaskAgentId = if (selectionMatches) cleanAgentId else cur.remoteTaskAgentId,
                            remoteTaskState = if (selectionMatches) finalState else cur.remoteTaskState,
                        )
                    }
                }
                if (owned) {
                    when {
                        finalState == A2aTaskState.COMPLETED || (finalResult.ok && !isFailed) -> {
                            appendChat(
                                AgentChatEntry(
                                    role = AgentMessageRole.A2A_REMOTE,
                                    text = reply ?: if (isZh) "远端 Agent 已完成任务。" else "Remote agent completed the task.",
                                    meta = if (finalState == A2aTaskState.COMPLETED) {
                                        "A2A · $cleanAgentId"
                                    } else {
                                        "A2A · $cleanAgentId · ${finalState.wireId}"
                                    },
                                ),
                            )
                        }
                        isAwaitingApproval -> {
                            appendChat(
                                AgentChatEntry(
                                    role = AgentMessageRole.A2A_REMOTE,
                                    text = reply ?: if (isZh) {
                                        "远端任务等待人工审批（input-required）。"
                                    } else {
                                        "Remote task is waiting for human approval (input-required)."
                                    },
                                    meta = "A2A · $cleanAgentId · ${A2aTaskState.INPUT_REQUIRED.wireId}",
                                ),
                            )
                        }
                        finalState == A2aTaskState.CANCELED -> {
                            appendChat(
                                AgentChatEntry(
                                    role = AgentMessageRole.A2A_REMOTE,
                                    text = if (isZh) "远端任务已取消。" else "Remote task was canceled.",
                                    meta = "A2A · $cleanAgentId · ${A2aTaskState.CANCELED.wireId}",
                                ),
                            )
                        }
                        else -> {
                            appendChat(
                                AgentChatEntry(
                                    role = AgentMessageRole.A2A_REMOTE,
                                    text = if (error == "REMOTE_CONTROL_DISABLED") {
                                        if (isZh) "本机已关闭远端控制策略，未发送任务。" else "Local remote-control policy is disabled; task was not sent."
                                    } else {
                                        (error ?: "Remote A2A task failed")
                                    },
                                    meta = "A2A · $cleanAgentId",
                                    isError = true,
                                ),
                            )
                        }
                    }
                }
            }
        }
        return true
    }

    fun restartA2aHost() {
        val ctx = appContext ?: return
        val settings = _state.value.settings
        scope.launch {
            if (settings.a2aHostEnabled) {
                val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
                startOrRestartA2aHostSerialized(
                    ctx,
                    settings,
                    activeRelayUrlSpec.ifBlank { paired.relayUrl },
                    activeRelayTokenSpec,
                )
            } else {
                stopA2aHostSerialized()
            }
        }
    }

    private suspend fun startOrRestartA2aHostSerialized(
        context: Context,
        settings: AgentRuntimeSettings,
        relayUrl: String,
        relayToken: String,
    ) = a2aHostMutex.withLock {
        stopA2aHostLocked()
        val gen = a2aHostGen.incrementAndGet()
        val client = AetherStreamBridge.client(context) ?: run {
            _state.update { it.copy(a2aHostRunning = false, a2aHostStatus = "AetherDesk SDK 未初始化") }
            return@withLock
        }
        val paired = WorkspacePrefsStore.loadAetherTarget(context)
        val allowedPeers = listOfNotNull(paired.hostId.trim().takeIf { it.isNotEmpty() })
        val hubClient = AetherAgentHubClient(client.core)
        val agentSpec = MobileLocalAgentSpec(
            id = settings.a2aAgentId,
            name = settings.a2aAgentName,
            description = "Pico Space Pro built-in Pi-Core spatial voice & ACP assistant",
            skills = listOf("spatial", "voice", "acp", "pico-os-6"),
            model = settings.llmConfig.model.ifBlank { "pi-core" },
            exposeToPeers = true,
        )
        activeRelayUrlSpec = relayUrl
        activeRelayTokenSpec = relayToken
        runCatching {
            val session = hubClient.startLocalAgentHost(
                allowedPeerIds = allowedPeers,
                agents = listOf(agentSpec),
                relayUrl = relayUrl,
                relayToken = relayToken,
                onStatus = { running, endpointId, localAddrs, message ->
                    if (a2aHostGen.get() != gen) return@startLocalAgentHost
                    Log.i(TAG, "A2A_HOST running=$running id=$endpointId addrs=$localAddrs msg=$message")
                    _state.update {
                        it.copy(
                            a2aHostRunning = running,
                            a2aEndpointId = endpointId,
                            a2aLocalAddrs = localAddrs,
                            a2aHostStatus = message,
                        )
                    }
                },
                onAgentRpc = { agentId, jsonRpcBody ->
                    val inboundCtx = securityWiring.unverifiedRemoteContext(
                        callerAgentId = "unknown-remote",
                    )
                    Log.i(TAG, "Inbound A2A RPC -> agent=$agentId trace=${inboundCtx.traceId} (${jsonRpcBody.length} bytes)")
                    appendChat(
                        AgentChatEntry(
                            role = AgentMessageRole.A2A_REMOTE,
                            text = "收到远端 A2A 请求 -> $agentId",
                            meta = "Inbound QUIC",
                        ),
                    )
                    piRuntime.handleA2aJsonRpc(inboundCtx, jsonRpcBody)
                },
            )
            a2aHostSession = session
            _state.update { it.copy(a2aEndpointId = session.endpointId()) }
        }.onFailure { err ->
            Log.e(TAG, "Failed to start A2A Hub Host: ${err.message}", err)
            if (a2aHostGen.get() == gen) {
                _state.update {
                    it.copy(
                        a2aHostRunning = false,
                        a2aEndpointId = client.localEndpointId,
                        a2aHostStatus = "A2A 启动失败：${err.message}",
                    )
                }
            }
        }
    }

    private suspend fun stopA2aHostSerialized() = a2aHostMutex.withLock {
        stopA2aHostLocked()
    }

    private fun stopA2aHostLocked() {
        a2aHostGen.incrementAndGet()
        val prev = a2aHostSession
        a2aHostSession = null
        prev?.let {
            runCatching { it.stop() }
            runCatching { it.close() }
        }
        _state.update { it.copy(a2aHostRunning = false, a2aHostStatus = "A2A 节点已关闭") }
    }

    private data class RemoteDiscoveryOutcome(
        val agents: List<AcpRemoteAgentSummary>,
        val error: String? = null,
    )

    private fun discoverRemoteAgentsBlocking(skillFilter: String?): RemoteDiscoveryOutcome {
        val ctx = appContext ?: return RemoteDiscoveryOutcome(emptyList(), "NO_CONTEXT")
        val client = AetherStreamBridge.client(ctx)
            ?: return RemoteDiscoveryOutcome(emptyList(), "SDK_UNAVAILABLE")
        val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
        if (paired.hostId.isBlank()) return RemoteDiscoveryOutcome(emptyList(), "NO_PAIRED_HOST")
        val target = AetherConnectTarget(
            hostId = paired.hostId,
            directAddr = paired.directAddr,
            relayUrl = activeRelayUrlSpec.ifBlank { paired.relayUrl },
            relayToken = activeRelayTokenSpec,
        )
        return runCatching {
            val catalog = runBlocking {
                AetherAgentHubClient(client.core).discoverRemoteAgents(target, skillFilter)
            }
            if (!catalog.ok) {
                return@runCatching RemoteDiscoveryOutcome(
                    agents = emptyList(),
                    error = catalog.error?.trim()?.takeIf { it.isNotEmpty() } ?: "A2A_DISCOVERY_FAILED",
                )
            }
            RemoteDiscoveryOutcome(
                agents = catalog.agents.map { a ->
                    AcpRemoteAgentSummary(
                        peerId = catalog.endpointId.ifBlank { paired.hostId },
                        peerName = catalog.deviceName.ifBlank { paired.hostName.ifBlank { "PC" } },
                        agentId = a.id,
                        name = a.name,
                        description = a.description,
                        adapter = a.adapter,
                        available = a.available,
                        skills = a.skills,
                    )
                },
            )
        }.onFailure { err ->
            Log.w(TAG, "A2A remote discovery failed: ${err.message}")
        }.getOrElse { err ->
            RemoteDiscoveryOutcome(
                agents = emptyList(),
                error = err.message?.trim()?.takeIf { it.isNotEmpty() } ?: err.javaClass.simpleName,
            )
        }
    }

    private fun sendRemoteA2aTaskBlocking(
        agentId: String,
        prompt: String,
        peerRef: String?,
    ): AcpA2aTaskResult {
        if (!_state.value.settings.allowRemoteControl) {
            return AcpA2aTaskResult(ok = false, state = "blocked", error = "REMOTE_CONTROL_DISABLED")
        }
        val ctx = appContext ?: return AcpA2aTaskResult(ok = false, error = "NO_CONTEXT")
        val client = AetherStreamBridge.client(ctx) ?: return AcpA2aTaskResult(ok = false, error = "SDK_UNAVAILABLE")
        val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
        val targetHostId = peerRef?.trim()?.takeIf { it.length == 64 } ?: paired.hostId
        if (targetHostId.isBlank()) {
            return AcpA2aTaskResult(ok = false, error = "No paired AetherDesk peer host")
        }
        val usePairedDirect = targetHostId.equals(paired.hostId, ignoreCase = true)
        val target = AetherConnectTarget(
            hostId = targetHostId,
            directAddr = if (usePairedDirect) paired.directAddr else "",
            relayUrl = activeRelayUrlSpec.ifBlank { paired.relayUrl },
            relayToken = activeRelayTokenSpec,
        )
        val rpcId = "pico-${System.currentTimeMillis()}"
        val body = jsonObject {
            put("jsonrpc", "2.0")
            put("id", rpcId)
            put("method", "message/send")
            putObject("params") {
                putObject("message") {
                    put("role", "user")
                    putArray("parts", listOf(jsonObject {
                        put("kind", "text")
                        put("text", prompt)
                    }))
                }
            }
        }.stringify()

        return runCatching {
            val resp = runBlocking {
                AetherAgentHubClient(client.core).callRemoteAgentRpc(
                    target = target,
                    agentId = agentId,
                    jsonRpcBody = body,
                    callerAgent = _state.value.settings.a2aAgentId,
                )
            }
            parseA2aRpcReply(resp.ok, resp.jsonrpcBody, resp.error)
        }.getOrElse { err ->
            AcpA2aTaskResult(ok = false, state = "failed", error = err.message ?: err.javaClass.simpleName)
        }
    }

    private fun queryOrCancelRemoteTaskBlocking(
        taskId: String,
        agentId: String,
        cancel: Boolean,
        peerRef: String?,
    ): AcpA2aTaskResult {
        val ctx = appContext ?: return AcpA2aTaskResult(ok = false, error = "NO_CONTEXT")
        val client = AetherStreamBridge.client(ctx) ?: return AcpA2aTaskResult(ok = false, error = "SDK_UNAVAILABLE")
        val paired = WorkspacePrefsStore.loadAetherTarget(ctx)
        val targetHostId = peerRef?.trim()?.takeIf { it.length == 64 } ?: paired.hostId
        if (targetHostId.isBlank()) return AcpA2aTaskResult(ok = false, error = "No paired AetherDesk peer host")
        val usePairedDirect = targetHostId.equals(paired.hostId, ignoreCase = true)
        val target = AetherConnectTarget(
            hostId = targetHostId,
            directAddr = if (usePairedDirect) paired.directAddr else "",
            relayUrl = activeRelayUrlSpec.ifBlank { paired.relayUrl },
            relayToken = activeRelayTokenSpec,
        )
        val body = jsonObject {
            put("jsonrpc", "2.0")
            put("id", "pico-task-${System.currentTimeMillis()}")
            put("method", if (cancel) "tasks/cancel" else "tasks/get")
            putObject("params") { put("id", taskId) }
        }.stringify()

        return runCatching {
            val resp = runBlocking {
                AetherAgentHubClient(client.core).callRemoteAgentRpc(
                    target = target,
                    agentId = agentId,
                    jsonRpcBody = body,
                    callerAgent = _state.value.settings.a2aAgentId,
                )
            }
            parseA2aRpcReply(resp.ok, resp.jsonrpcBody, resp.error)
        }.getOrElse { err ->
            AcpA2aTaskResult(ok = false, state = "failed", error = err.message ?: err.javaClass.simpleName)
        }
    }

    private fun parseA2aRpcReply(ok: Boolean, jsonRpcBody: String, transportError: String?): AcpA2aTaskResult =
        parseA2aTaskRpcReply(ok, jsonRpcBody, transportError)

    private fun syncRemoteAgentsIntoWorkspace(remoteAgents: List<AcpRemoteAgentSummary>) {
        val existing = SpatialWorkspaceStore.state.value.agents.filterNot { it.id.startsWith("a2a:") }
        val remoteSessions = remoteAgents.map { ra ->
            AgentSession(
                id = "a2a:${ra.agentId}",
                name = "${ra.name} @ ${ra.peerName}",
                role = "AetherDesk A2A · ${ra.adapter}",
                status = if (ra.available) AgentSessionStatus.IDLE else AgentSessionStatus.COMPLETED,
                summary = ra.description.ifBlank { "Remote A2A agent (${ra.skills.joinToString(", ")})" },
            )
        }
        val peerNames = remoteAgents.map { it.peerName }.filter { it.isNotBlank() }.distinct().joinToString(", ")
        val logMessage = if (remoteAgents.isEmpty()) {
            "[A2A Hub] Cleared remote agents"
        } else {
            "[A2A Hub] Discovered ${remoteAgents.size} remote agents on ${peerNames.ifBlank { "remote peer" }}"
        }
        SpatialWorkspaceStore.dispatch(
            WorkspaceAction.SyncLiveAgents(
                agents = existing + remoteSessions,
                logAppend = logMessage,
            ),
        )
    }

    private fun runParallelSubagentsBlocking(tasks: List<AcpSubagentTaskSpec>): List<AcpSubagentTaskReport> {
        val currentCfg = piRuntime.currentConfig()
        val parentCtx = securityWiring.currentContext()
        val readOnlyWhitelist = setOf(
            "acp.catalog",
            "workspace.get_state",
            "workspace.list_capabilities",
            "web.search",
            "web.fetch",
            "workspace.list_files",
            "workspace.read_file",
            "a2a.discover_agents",
            "mcp.list_servers",
            "skills.list",
            "skills.load",
        )
        return runBlocking(Dispatchers.IO) {
            tasks.take(3).mapIndexed { index, spec ->
                async {
                    val childCtx = securityWiring.subagentContext(parentCtx, spec.role, index)
                    val childRuntime = PiAgentRuntime(
                        initialConfig = PiAgentConfig(
                            agentId = childCtx.callerAgentId,
                            agentName = spec.role,
                            systemPrompt = "你是星澜派发的只读调研子智能体（角色：${spec.role}）。" +
                                "请专注完成交给你的调研与核查任务，充分利用可用只读工具（联网搜索、网页读取、工作区读取、技能与远端列表查询），" +
                                "返回简洁、有依据的核心结论，不要编造未查证的信息。",
                            maxTurns = 4,
                            maxContextMessages = 16,
                            llmConfig = currentCfg.llmConfig,
                        ),
                        aiClient = HttpPiAiClient(),
                        toolProvider = { emptyList() },
                        acpExecutor = { ctx, tool, args -> securityWiring.executeAsToolOutput(ctx, tool, args) },
                        visibleToolsProvider = { ctx ->
                            securityWiring.registry.asVisiblePiAgentTools(ctx).filter { tool ->
                                tool.spec.name in readOnlyWhitelist
                            }
                        },
                    )
                    activeSubagentRuntimes.add(childRuntime)
                    if (turnAbortFlag.get()) {
                        childRuntime.abort()
                    }
                    try {
                        when (val ev = childRuntime.runTurn(spec.prompt, ctx = childCtx)) {
                            is PiAgentEvent.Completed -> AcpSubagentTaskReport(
                                role = spec.role,
                                ok = true,
                                replyText = ev.finalText.take(1200),
                                toolCount = ev.toolExecutions.size,
                            )
                            is PiAgentEvent.Error -> AcpSubagentTaskReport(
                                role = spec.role,
                                ok = false,
                                replyText = "",
                                error = ev.message,
                            )
                            else -> AcpSubagentTaskReport(
                                role = spec.role,
                                ok = false,
                                replyText = "",
                                error = "Subagent aborted",
                            )
                        }
                    } finally {
                        activeSubagentRuntimes.remove(childRuntime)
                    }
                }
            }.awaitAll()
        }
    }

    private fun friendlyToolLabel(toolName: String, isZh: Boolean): String =
        if (!isZh) {
            "Nova · ${toolName.substringAfter('.')}"
        } else {
            when {
                toolName == "web.search" -> "星澜 · 联网搜索中"
                toolName == "web.fetch" -> "星澜 · 读取网页中"
                toolName == "workspace.list_files" -> "星澜 · 查看工作区文件"
                toolName == "workspace.read_file" -> "星澜 · 读取文件中"
                toolName == "workspace.write_file" -> "星澜 · 保存文件中"
                toolName == "workspace.delete_file" -> "星澜 · 删除文件中"
                toolName == "agent.spawn_subagent" -> "星澜 · 子智能体并行调研"
                toolName.startsWith("mcp.") -> "星澜 · 调用 MCP 工具"
                toolName.startsWith("skills.") -> "星澜 · 读取技能规范"
                toolName.startsWith("layout.") -> "星澜 · 调整空间布局"
                toolName.startsWith("theme.") -> "星澜 · 切换界面风格"
                toolName.startsWith("environment.") -> "星澜 · 切换全景 / 透视"
                toolName.startsWith("input.") -> "星澜 · 调整交互方式"
                toolName.startsWith("stream.") -> "星澜 · 控制桌面串流"
                toolName.startsWith("cinema.") -> "星澜 · 调整影院模式"
                toolName.startsWith("a2a.") -> "星澜 · 联动电脑智能体"
                else -> "星澜 · 处理中"
            }
        }

    /**
     * Sub-30ms local reflex for short, single-intent spatial UI voice commands so common controls
     * feel instantaneous without waiting for a thinking LLM roundtrip. Complex/compound utterances
     * (longer than 18 chars or containing conjunctions/questions) always go to DeepSeek V4.1 Flash.
     */
    private fun tryInstantVoiceAcpReflex(
        text: String,
        isZh: Boolean,
        ctx: ExecutionContext,
    ): Pair<String, List<String>>? {
        val clean = text.trim()
        if (clean.length > 18) return null
        val lower = clean.lowercase()
        val compoundMarkers = listOf("并且", "然后", "顺便", "同时", "再", "怎么", "为什么", "帮我问", "codex", "claude", "?", "？")
        if (compoundMarkers.any { lower.contains(it) }) return null

        fun executeReflex(toolName: String, args: JsonObject = JsonObject()): AcpExecutionEnvelope =
            securityWiring.execute(ctx, toolName, args)

        val pair = when {
            lower == "撤销" || lower == "撤回" || lower == "undo" ->
                executeReflex("workspace.undo") to (if (isZh) "已撤销上一步操作。" else "Undone.")
            (lower.contains("影院") || lower.contains("巨幕")) && (lower.contains("切") || lower.contains("开") || lower.contains("进") || lower.contains("看")) ->
                executeReflex("layout.set_center_deck", jsonObject { put("module", "CINEMA_THEATER") }) to
                    (if (isZh) "已切换到巨幕影院。" else "Switched to Cinema Theater.")
            (lower.contains("串流") || lower.contains("电脑桌面")) && (lower.contains("切") || lower.contains("开")) ->
                executeReflex("layout.apply_topology", jsonObject { put("topology", "STREAM_WORKSTATION") }) to
                    (if (isZh) "已切换到串流工作站。" else "Switched to Stream Workstation.")
            (lower.contains("透视") || lower.contains("mr")) && (lower.contains("退") || lower.contains("关")) ->
                executeReflex("environment.switch", jsonObject { put("target", "shared_space") }) to
                    (if (isZh) "已回到共享空间。" else "Back in Shared Space.")
            (lower.contains("透视") || lower.contains("mr")) && (lower.contains("开") || lower.contains("切") || lower.contains("进")) ->
                executeReflex("environment.switch", jsonObject { put("target", "mr_passthrough") }) to
                    (if (isZh) "已开启实景透视。" else "MR Passthrough enabled.")
            (lower.contains("深色") || lower.contains("暗色") || lower.contains("暗夜")) && (lower.contains("主题") || lower.contains("模式") || lower.contains("换") || lower.contains("切")) ->
                executeReflex("theme.set_ui_skin", jsonObject { put("skin", "MIDNIGHT_COCKPIT") }) to
                    (if (isZh) "已切换到深色午夜主题。" else "Switched to Midnight dark theme.")
            (lower.contains("浅色") || lower.contains("亮色") || lower.contains("冰川")) && (lower.contains("主题") || lower.contains("模式") || lower.contains("换") || lower.contains("切")) ->
                executeReflex("theme.set_ui_skin", jsonObject { put("skin", "ALPINE_GLASS") }) to
                    (if (isZh) "已切换到通透浅色主题。" else "Switched to Alpine Glass light theme.")
            lower.contains("右翼") && (lower.contains("关") || lower.contains("收") || lower.contains("隐")) ->
                executeReflex("window.set_open", jsonObject { put("window", "right_wing"); put("open", false) }) to
                    (if (isZh) "已收起右翼面板。" else "Right wing hidden.")
            lower.contains("左翼") && (lower.contains("关") || lower.contains("收") || lower.contains("隐")) ->
                executeReflex("window.set_open", jsonObject { put("window", "left_wing"); put("open", false) }) to
                    (if (isZh) "已收起左翼面板。" else "Left wing hidden.")
            lower.contains("激光") && (lower.contains("切") || lower.contains("开") || lower.contains("用")) ->
                executeReflex("input.configure", jsonObject { put("controlMode", "hand_laser_precision") }) to
                    (if (isZh) "已切换到手势激光精确模式。" else "Switched to Hand-Laser precision mode.")
            lower.contains("眼动") && (lower.contains("切") || lower.contains("开") || lower.contains("用")) ->
                executeReflex("input.configure", jsonObject { put("controlMode", "eye_gaze_pinch") }) to
                    (if (isZh) "已切回眼动加捏合模式。" else "Switched to Eye-Gaze + Pinch mode.")
            else -> null
        }

        val (env, spoken) = pair ?: return null
        return if (env.ok) spoken to listOf(env.tool) else null
    }

    private fun tryOfflineQuickAcpCommand(
        text: String,
        isZh: Boolean,
        ctx: ExecutionContext,
    ): Pair<String, List<String>> {
        val lower = text.lowercase()
        fun executeQuick(toolName: String, args: JsonObject = JsonObject()): AcpExecutionEnvelope =
            securityWiring.execute(ctx, toolName, args)

        val env = when {
            lower.contains("撤销") || lower.contains("undo") ->
                executeQuick("workspace.undo")
            lower.contains("影院") || lower.contains("巨幕") || lower.contains("cinema") ->
                executeQuick("layout.set_center_deck", jsonObject { put("module", "CINEMA_THEATER") })
            lower.contains("双联") || lower.contains("分屏") || lower.contains("hybrid") ->
                executeQuick("layout.set_center_deck", jsonObject { put("module", "HYBRID_SPLIT") })
            lower.contains("串流") || lower.contains("桌面") || lower.contains("stream") ->
                executeQuick("layout.apply_topology", jsonObject { put("topology", "STREAM_WORKSTATION") })
            lower.contains("工作台") || lower.contains("ai") || lower.contains("cockpit") ->
                executeQuick("layout.set_center_deck", jsonObject { put("module", "AGENT_WORKBENCH") })
            lower.contains("透视") || lower.contains("mr") || lower.contains("passthrough") ->
                executeQuick("environment.switch", jsonObject { put("target", "mr_passthrough") })
            lower.contains("共享空间") || lower.contains("退出") || lower.contains("shared") ->
                executeQuick("environment.switch", jsonObject { put("target", "shared_space") })
            lower.contains("激光") || lower.contains("laser") ->
                executeQuick("input.configure", jsonObject { put("controlMode", "hand_laser_precision") })
            lower.contains("眼动") || lower.contains("gaze") ->
                executeQuick("input.configure", jsonObject { put("controlMode", "eye_gaze_pinch") })
            lower.contains("发现") || lower.contains("远端") || lower.contains("discover") ->
                executeQuick("a2a.discover_agents")
            lower.contains("状态") || lower.contains("status") ->
                executeQuick("workspace.get_state")
            else -> null
        }
        if (env != null) {
            if (!env.ok) {
                val reason = (env.error ?: env.status).ifBlank { "DENIED" }
                val failedReply = if (isZh) "操作未执行（$reason）。" else "Action not executed ($reason)."
                return failedReply to emptyList()
            }
            val reply = if (isZh) {
                "已完成操作。在控制中心配置好模型 API 后，即可支持多步自然语言规划。"
            } else {
                "Done. Once you configure an LLM API in Controls, I can handle multi-step requests naturally too."
            }
            return reply to listOf(env.tool)
        }
        val reply = if (isZh) {
            "我还没连上大模型 API 呢。打开右上角「控制中心 → 星澜 & A2A」填好配置就行；现在直接喊我切串流、进影院、开透视或者切激光也能立马执行。"
        } else {
            "I'm not connected to an LLM API yet. Set it up under Controls → Nova & A2A — meanwhile quick voice actions like stream, cinema, MR, laser, or undo already work."
        }
        return reply to emptyList()
    }

    private fun appendChat(entry: AgentChatEntry) {
        _state.update { st ->
            st.copy(messages = (st.messages + entry).takeLast(36))
        }
    }
}

/**
 * Pure A2A JSON-RPC reply normalizer used by [SpatialAgentCoordinator]. Kept top-level so JVM
 * unit tests can exercise the state matrix without initializing the Android main looper.
 *
 * `input-required` means the remote task is waiting for local approval; it is not success.
 * `submitted`/`working` remain accepted (async in-flight) for the ACP tool envelope, while the
 * Agent Hub state matrix tracks the exact normalized state. Unrecognized or blank states
 * normalize to [A2aTaskState.UNKNOWN] and are never reported as success.
 */
internal fun parseA2aTaskRpcReply(ok: Boolean, jsonRpcBody: String, transportError: String?): AcpA2aTaskResult {
    if (!ok) {
        return AcpA2aTaskResult(ok = false, state = "failed", error = transportError ?: "Remote A2A call failed")
    }
    val parsed = runCatching { MiniJson.parseObject(jsonRpcBody) }.getOrNull()
        ?: return AcpA2aTaskResult(ok = true, state = "completed", replyText = jsonRpcBody)
    parsed.obj("error")?.let { errObj ->
        return AcpA2aTaskResult(
            ok = false,
            state = "failed",
            error = errObj.str("message") ?: "A2A error ${errObj.int("code")}",
        )
    }
    val res = parsed.obj("result") ?: return AcpA2aTaskResult(ok = true, state = "completed", replyText = jsonRpcBody)
    val taskId = res.str("id").orEmpty()
    val status = res.obj("status")
    val rawState = status?.str("state") ?: "completed"
    val taskState = A2aTaskState.fromWire(rawState)
    val replyText = status?.obj("message")?.arr("parts")?.items.orEmpty()
        .mapNotNull { (it as? JsonObject)?.str("text") }
        .joinToString("\n")
        .ifBlank { jsonRpcBody.take(400) }
    val accepted = taskState == A2aTaskState.COMPLETED ||
        taskState == A2aTaskState.SUBMITTED ||
        taskState == A2aTaskState.WORKING
    return AcpA2aTaskResult(
        ok = accepted,
        taskId = taskId,
        state = taskState.wireId,
        replyText = replyText,
        error = when (taskState) {
            A2aTaskState.FAILED -> replyText
            A2aTaskState.INPUT_REQUIRED -> "APPROVAL_REQUIRED_ON_HOST"
            A2aTaskState.CANCELED -> "Remote A2A task canceled"
            A2aTaskState.UNKNOWN -> "Unrecognized A2A task state: $rawState"
            else -> null
        },
    )
}

private val TRACE_V7_RANDOM = java.security.SecureRandom()

/**
 * Generates an RFC 9562 UUIDv7-shaped trace id (`tr_` + 32 lowercase hex chars) using the
 * standard JDK 17/Android API 35 libraries (no UUIDv7 platform API exists on these targets).
 */
internal fun newUuidV7TraceId(nowUnixMs: Long = System.currentTimeMillis()): String {
    val randomBytes = ByteArray(10)
    TRACE_V7_RANDOM.nextBytes(randomBytes)
    val timestamp48 = nowUnixMs and 0xFFFFFFFFFFFFL
    val randA12 = ((randomBytes[0].toInt() and 0xFF) shl 4) or
        ((randomBytes[1].toInt() and 0xF0) ushr 4)
    val variantNibble = 0x8 or (randomBytes[1].toInt() and 0x03)
    val randB60 = ((randomBytes[2].toLong() and 0x0F) shl 56) or
        ((randomBytes[3].toLong() and 0xFF) shl 48) or
        ((randomBytes[4].toLong() and 0xFF) shl 40) or
        ((randomBytes[5].toLong() and 0xFF) shl 32) or
        ((randomBytes[6].toLong() and 0xFF) shl 24) or
        ((randomBytes[7].toLong() and 0xFF) shl 16) or
        ((randomBytes[8].toLong() and 0xFF) shl 8) or
        (randomBytes[9].toLong() and 0xFF)
    return "tr_" +
        String.format(Locale.ROOT, "%012x", timestamp48) +
        "7" +
        String.format(Locale.ROOT, "%03x", randA12) +
        String.format(Locale.ROOT, "%x", variantNibble) +
        String.format(Locale.ROOT, "%015x", randB60)
}

internal fun envelopeToPiToolOutput(env: AcpExecutionEnvelope): PiToolOutput = PiToolOutput(
    contentJson = SensitiveRedactor.redactJsonString(env.toJson().stringify()),
    summary = SensitiveRedactor.redactText(env.summary),
    isError = !env.ok,
)

/**
 * Fail-closed audit sink used when the on-disk sink or existing audit chain cannot be opened.
 * T0 events may fall back to the logger's in-memory buffer, while T2/T3 and approval decisions
 * fail closed with `AUDIT_WRITE_FAILED` before any host side effect executes.
 */
internal class UnavailableAuditSink(private val failure: Throwable) : AuditLogSink {
    override fun append(line: String, forceFlush: Boolean) {
        throw IOException("AUDIT_SINK_UNAVAILABLE", failure)
    }

    override fun readLines(): List<String> = emptyList()
}

/**
 * Shared process-local HITL security runtime wiring real [TamperEvidentAuditLogger],
 * [ApprovalBroker], [SpatialPolicyEngine] and [SpatialAcpRegistry] instances.
 *
 * Honest boundary: this makes the local Kotlin PEP/approval/audit chain real, but the Rust
 * Gateway backend does not enforce approvals yet (`HitlApprovalSpec.BACKEND_ENFORCED == false`)
 * and SDK 0.8.4 does not expose upstream T+2 bindings (`on_agent_rpc_v2`, verified remote peer
 * identity, A2A trace headers). Until those upstream pieces land this is not an end-to-end
 * security closed loop.
 */
internal class AgentSecurityWiring(
    host: SpatialAcpHost,
    allowRemoteControl: () -> Boolean,
    auditSink: AuditLogSink,
    clock: () -> Long = { System.currentTimeMillis() },
) {
    val auditLogger: TamperEvidentAuditLogger = TamperEvidentAuditLogger(sink = auditSink, clock = clock)
    val policyEngine: SpatialPolicyEngine = SpatialPolicyEngine(allowRemoteControl = allowRemoteControl)
    val approvalBroker: ApprovalBroker = ApprovalBroker(auditLogger = auditLogger, clock = clock)
    val registry: SpatialAcpRegistry = SpatialAcpRegistry(
        host = host,
        allowRemoteControl = allowRemoteControl,
        auditLogger = auditLogger,
        approvalBroker = approvalBroker,
        policyEngine = policyEngine,
    )

    private val currentCtx = ThreadLocal<ExecutionContext?>()

    fun currentContext(): ExecutionContext? = currentCtx.get()

    fun execute(
        ctx: ExecutionContext,
        toolName: String,
        args: JsonObject = JsonObject(),
    ): AcpExecutionEnvelope {
        val previous = currentCtx.get()
        currentCtx.set(ctx)
        return try {
            registry.execute(ctx, toolName, args)
        } finally {
            if (previous == null) currentCtx.remove() else currentCtx.set(previous)
        }
    }

    fun executeAsToolOutput(
        ctx: ExecutionContext,
        toolName: String,
        args: JsonObject = JsonObject(),
    ): PiToolOutput = envelopeToPiToolOutput(execute(ctx, toolName, args))

    fun localAgentContext(
        agentId: String = AgentRuntimeSettings.DEFAULT_AGENT_ID,
        traceId: String = newUuidV7TraceId(),
        taskId: String = ExecutionContext.newTaskId(),
        contextId: String = "ctx_${taskId.takeLast(8)}",
    ): ExecutionContext = ExecutionContext.localAgent(
        callerAgentId = agentId,
        traceId = traceId,
        taskId = taskId,
        contextId = contextId,
    )

    fun localUserUiContext(
        traceId: String = newUuidV7TraceId(),
        taskId: String = ExecutionContext.newTaskId(),
        contextId: String = "ctx_${taskId.takeLast(8)}",
    ): ExecutionContext = ExecutionContext.localUserUi(
        traceId = traceId,
        taskId = taskId,
        contextId = contextId,
    )

    fun localVoiceReflexContext(
        traceId: String = newUuidV7TraceId(),
        taskId: String = ExecutionContext.newTaskId(),
        contextId: String = "ctx_${taskId.takeLast(8)}",
    ): ExecutionContext = ExecutionContext.localVoiceReflex(
        traceId = traceId,
        taskId = taskId,
        contextId = contextId,
    )

    fun unverifiedRemoteContext(
        callerAgentId: String = "unknown-remote",
        traceId: String = newUuidV7TraceId(),
        taskId: String = ExecutionContext.newTaskId(),
        contextId: String = "ctx_${taskId.takeLast(8)}",
        hopCount: Int = 1,
    ): ExecutionContext = ExecutionContext.unverifiedRemotePeer(
        callerAgentId = callerAgentId,
        traceId = traceId,
        taskId = taskId,
        contextId = contextId,
        hopCount = hopCount,
    )

    fun subagentContext(parent: ExecutionContext?, role: String, index: Int = 0): ExecutionContext {
        val slug = role.trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "subagent" }
        val agentId = if (index <= 0) "subagent-$slug" else "subagent-$slug-${index + 1}"
        val base = parent ?: currentContext()
            ?: return ExecutionContext.subagent(callerAgentId = agentId)
        return ExecutionContext.subagent(
            callerAgentId = agentId,
            traceId = base.traceId,
            taskId = base.taskId,
            contextId = base.contextId,
            hopCount = base.hopCount + 1,
            tainted = base.tainted,
        )
    }
}
