package com.spatialworkbench.acp

import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.security.CallerKind as CoreCallerKind
import com.spatialworkbench.agentcore.security.ExecutionContext as CoreExecutionContext
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState

/**
 * Shared execution identity types re-exported under `com.spatialworkbench.acp`.
 */
typealias CallerKind = CoreCallerKind
typealias ExecutionContext = CoreExecutionContext

/**
 * Side-effect classification for every ACP command exposed by Spatial Workbench.
 */
enum class AcpEffectClass(val wireId: String) {
    READ("read"),
    UI_WRITE("ui_write"),
    REMOTE_CONTROL("remote_control"),
    DESTRUCTIVE("destructive"),
    ;

    /**
     * Wire downgrade mapping for legacy `spatial-acp/1.0` clients only.
     * Server-side policy evaluation always uses the true enum value and [RiskTier].
     */
    fun wireIdForProtocol(protocolVersion: String, toolName: String = ""): String {
        if (this == DESTRUCTIVE && protocolVersion == "spatial-acp/1.0") {
            return if (toolName.startsWith("workspace.")) UI_WRITE.wireId else REMOTE_CONTROL.wireId
        }
        return wireId
    }

    companion object {
        fun fromWireId(value: String): AcpEffectClass? =
            entries.firstOrNull { it.wireId == value }
    }
}

/**
 * Four-tier risk model aligned with AetherDesk `ToolApprovalRisk`.
 */
enum class RiskTier(val level: Int, val wireId: String) {
    T0_READ_LOCAL(0, "low"),
    T1_REVERSIBLE_UI(1, "medium"),
    T2_EXTERNAL_OR_PERSIST(2, "high"),
    T3_DESTRUCTIVE_OR_CONTROL(3, "critical"),
    ;

    companion object {
        fun fromWireId(value: String): RiskTier? =
            entries.firstOrNull { it.wireId == value }
    }
}

/**
 * Lifecycle state machine for server-issued HITL approvals.
 */
enum class ApprovalState(val wireId: String) {
    PENDING("pending"),
    APPROVED("approved"),
    DENIED("denied"),
    EXPIRED("expired"),
    CANCELED("canceled"),
    CONSUMED("consumed"),
    EXECUTED_OK("executed_ok"),
    EXECUTED_ERR("executed_err"),
    ;

    val isTerminal: Boolean
        get() = this == DENIED || this == EXPIRED || this == CANCELED ||
            this == EXECUTED_OK || this == EXECUTED_ERR
}

/**
 * Allowed human decision values in v1. Strictly `approve_once` or `deny` (no session cache).
 */
enum class ApprovalDecisionValue(val wireId: String) {
    APPROVE_ONCE("approve_once"),
    DENY("deny"),
}

/**
 * Physical channel that produced an approval decision.
 * Decision #3: v1 requires physical button/controller input; voice is never accepted for approval.
 */
enum class ApprovalChannel {
    PHYSICAL_INPUT,
    VOICE,
    REMOTE_A2A,
}

/**
 * Server-issued approval request bound to exact caller identity, tool, and canonical args hash.
 *
 * JVM-layer boundary (M10): `ApprovalBroker` and the local host UI can only validate an
 * in-process `uiSessionToken` and the caller-supplied `ApprovalChannel` declaration. They
 * cannot prove that a physical button/gamepad was actually operated. `approverSessionProof`,
 * `ApprovalChannel`, and `nonce` must be minted by the app/host P1 integration from the real
 * physical-input path; the JVM library is not an attestation authority. Never expose
 * `nonce`, `bindingMac`/`binding_mac`, `uiSessionToken`/`ui_session_token`, or
 * `approverSessionProof`/`approver_session_proof` over A2A, ACP, MCP, or WebView wire JSON.
 */
data class ApprovalRequest(
    val approvalId: String,
    val schemaVersion: String = "1.0",
    val traceId: String,
    val taskId: String,
    val contextId: String,
    val callerKind: CallerKind,
    val callerPeerId: String,
    val callerAgentId: String,
    val sourceDeviceName: String,
    val targetDeviceName: String,
    val toolName: String,
    val effect: AcpEffectClass,
    val risk: RiskTier,
    val canonicalArgsSha256: String,
    val argsPreviewRedacted: String,
    val title: String,
    val summary: String,
    val tainted: Boolean,
    val nonce: String,
    val idempotencyKey: String,
    val allowedDecisions: List<String> = listOf(
        ApprovalDecisionValue.APPROVE_ONCE.wireId,
        ApprovalDecisionValue.DENY.wireId,
    ),
    val createdAtUnixMs: Long,
    val expiresAtUnixMs: Long,
    val state: ApprovalState = ApprovalState.PENDING,
    val bindingMac: String,
    val hopCount: Int = 0,
) {
    /**
     * Safe wire projection for A2A `input-required` responses and untrusted observers.
     * Deliberately omits [nonce] and [bindingMac].
     */
    fun toRedactedWireJson(): JsonObject = jsonObject {
        put("approvalId", approvalId)
        put("schemaVersion", schemaVersion)
        put("traceId", traceId)
        put("taskId", taskId)
        put("contextId", contextId)
        put("callerKind", callerKind.name)
        put("callerPeerId", callerPeerId)
        put("callerAgentId", callerAgentId)
        put("sourceDeviceName", sourceDeviceName)
        put("targetDeviceName", targetDeviceName)
        put("tool", toolName)
        put("effect", effect.wireId)
        put("risk", risk.wireId)
        put("argsPreview", argsPreviewRedacted)
        put("title", title)
        put("summary", summary)
        put("tainted", tainted)
        put("hopCount", hopCount)
        putStringArray("allowedDecisions", allowedDecisions)
        put("createdAtUnixMs", createdAtUnixMs)
        put("expiresAtUnixMs", expiresAtUnixMs)
        put("state", state.wireId)
    }
}

/**
 * Human decision submitted exclusively by trusted host UI.
 */
data class ApprovalDecision(
    val approvalId: String,
    val nonce: String,
    val decision: ApprovalDecisionValue,
    val approverSessionProof: String,
    val channel: ApprovalChannel = ApprovalChannel.PHYSICAL_INPUT,
)

data class AcpStreamStatusSnapshot(
    val paired: Boolean = false,
    val hostId: String = "",
    val hostName: String = "",
    val directAddr: String = "",
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val fps: Float = 0f,
    val rttMs: Float = 0f,
    val qualityPreset: String = "coding_sharp",
)

data class AcpRemoteAgentSummary(
    val peerId: String,
    val peerName: String,
    val agentId: String,
    val name: String,
    val description: String,
    val adapter: String,
    val available: Boolean,
    val skills: List<String> = emptyList(),
)

data class AcpA2aTaskResult(
    val ok: Boolean,
    val taskId: String = "",
    val state: String = "completed",
    val replyText: String = "",
    val error: String? = null,
)

data class AcpActionOutcome(
    val ok: Boolean,
    val summary: String,
    val payload: JsonObject = JsonObject(),
    val error: String? = null,
    val fixHint: String? = null,
)

data class AcpWebSearchItem(
    val title: String,
    val url: String,
    val snippet: String,
    val source: String = "web",
)

data class AcpWebFetchResult(
    val ok: Boolean,
    val url: String,
    val title: String = "",
    val content: String = "",
    val error: String? = null,
)

data class AcpWorkspaceFileEntry(
    val path: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val isDirectory: Boolean = false,
)

data class AcpSubagentTaskSpec(
    val role: String,
    val prompt: String,
)

data class AcpSubagentTaskReport(
    val role: String,
    val ok: Boolean,
    val replyText: String,
    val toolCount: Int = 0,
    val error: String? = null,
)

data class AcpMcpToolInfo(
    val name: String,
    val description: String,
)

data class AcpMcpServerInfo(
    val name: String,
    val endpointUrl: String,
    val connected: Boolean,
    val tools: List<AcpMcpToolInfo> = emptyList(),
    val error: String? = null,
)

data class AcpSkillSummary(
    val id: String,
    val name: String,
    val description: String,
    val source: String = "builtin",
)

data class AcpSkillDocument(
    val id: String,
    val name: String,
    val instructions: String,
    val source: String = "builtin",
)

/**
 * Host bridge implemented by `apps/agent-workbench` (or a pure-JVM fake in tests) so
 * [SpatialAcpRegistry] can execute UI, system, streaming, and AetherDesk A2A operations
 * without depending on Android SDK classes.
 */
interface SpatialAcpHost {
    fun getState(): WorkspaceState
    fun dispatch(action: WorkspaceAction): WorkspaceState
    fun restoreState(snapshot: WorkspaceState): WorkspaceState

    fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Window manager unavailable", error = "Not bound")

    fun openPicoSystemEnvironmentPicker(): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "System environment picker unavailable", error = "Not bound")

    fun openPicoInteractionDialog(): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "System interaction dialog unavailable", error = "Not bound")

    fun getStreamStatus(): AcpStreamStatusSnapshot = AcpStreamStatusSnapshot()

    fun controlStream(command: String, qualityPreset: String? = null): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Stream bridge unavailable", error = "Not bound")

    fun sendStreamInput(
        action: String,
        x: Float? = null,
        y: Float? = null,
        button: String? = null,
        text: String? = null,
        shortcut: String? = null,
    ): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Stream input bridge unavailable", error = "Not bound")

    fun discoverRemoteAgents(skillFilter: String? = null): List<AcpRemoteAgentSummary> = emptyList()

    fun sendRemoteA2aTask(
        agentId: String,
        prompt: String,
        peerRef: String? = null,
    ): AcpA2aTaskResult = AcpA2aTaskResult(ok = false, error = "A2A Hub bridge unavailable")

    fun queryOrCancelRemoteA2aTask(
        taskId: String,
        agentId: String,
        cancel: Boolean,
        peerRef: String? = null,
    ): AcpA2aTaskResult = AcpA2aTaskResult(ok = false, error = "A2A Hub bridge unavailable")

    fun webSearch(
        query: String,
        maxResults: Int = 5,
        lang: String = "zh-CN",
    ): List<AcpWebSearchItem> = emptyList()

    fun webFetch(
        url: String,
        maxChars: Int = 5_000,
    ): AcpWebFetchResult = AcpWebFetchResult(ok = false, url = url, error = "WEB_FETCH_UNAVAILABLE")

    fun listWorkspaceFiles(subDir: String = ""): List<AcpWorkspaceFileEntry> = emptyList()

    fun readWorkspaceFile(
        relativePath: String,
        maxChars: Int = 12_000,
    ): AcpActionOutcome = AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "STORAGE_UNAVAILABLE")

    fun writeWorkspaceFile(
        relativePath: String,
        content: String,
        append: Boolean = false,
    ): AcpActionOutcome = AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "STORAGE_UNAVAILABLE")

    fun deleteWorkspaceFile(relativePath: String): AcpActionOutcome =
        AcpActionOutcome(ok = false, summary = "Workspace storage unavailable", error = "STORAGE_UNAVAILABLE")

    fun runSubagents(tasks: List<AcpSubagentTaskSpec>): List<AcpSubagentTaskReport> =
        tasks.map { AcpSubagentTaskReport(role = it.role, ok = false, replyText = "", error = "Subagent runner unavailable") }

    fun listMcpServers(): List<AcpMcpServerInfo> = emptyList()

    fun callMcpTool(
        serverName: String,
        toolName: String,
        arguments: JsonObject,
    ): AcpActionOutcome = AcpActionOutcome(ok = false, summary = "MCP bridge unavailable", error = "MCP_UNAVAILABLE")

    fun listSkills(): List<AcpSkillSummary> = emptyList()

    fun loadSkill(skillId: String): AcpSkillDocument? = null
}

data class AcpExecutionEnvelope(
    val ok: Boolean,
    val tool: String,
    val effect: AcpEffectClass,
    val summary: String,
    val result: JsonObject = JsonObject(),
    val error: String? = null,
    val fixHint: String? = null,
    val status: String = if (ok) "executed" else "denied",
    val approvalId: String? = null,
    val risk: RiskTier? = null,
    val traceId: String? = null,
    val expiresAtUnixMs: Long? = null,
    val approvalRequired: JsonObject? = null,
) {
    fun toJson(protocolVersion: String = "spatial-acp/1.1"): JsonObject = jsonObject {
        put("ok", ok)
        put("tool", tool)
        put("effect", effect.wireIdForProtocol(protocolVersion, tool))
        put("summary", summary)
        put("result", result)
        if (error != null) put("error", error)
        if (fixHint != null) put("fixHint", fixHint)
        put("status", status)
        if (approvalId != null) put("approvalId", approvalId)
        if (risk != null) put("risk", risk.wireId)
        if (traceId != null) put("traceId", traceId)
        if (expiresAtUnixMs != null) put("expiresAtUnixMs", expiresAtUnixMs)
        if (approvalRequired != null) put("approvalRequired", approvalRequired)
    }
}
