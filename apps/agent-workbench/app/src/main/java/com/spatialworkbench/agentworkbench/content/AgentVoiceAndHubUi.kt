package com.spatialworkbench.agentworkbench.content

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.spatialworkbench.acp.ApprovalDecisionValue
import com.spatialworkbench.agentcore.ai.LlmProviderKind
import com.spatialworkbench.agentcore.json.JsonArray
import com.spatialworkbench.agentcore.json.JsonBool
import com.spatialworkbench.agentcore.json.JsonNull
import com.spatialworkbench.agentcore.json.JsonNumber
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonParseException
import com.spatialworkbench.agentcore.json.JsonString
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import com.spatialworkbench.agentworkbench.platform.WakeWordMatcher
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.platform.A2aTaskState
import com.spatialworkbench.agentworkbench.platform.AgentChatEntry
import com.spatialworkbench.agentworkbench.platform.AgentCoordinatorUiState
import com.spatialworkbench.agentworkbench.platform.AgentMessageRole
import com.spatialworkbench.agentworkbench.platform.AgentRuntimePrefsStore
import com.spatialworkbench.agentworkbench.platform.AgentRuntimeSettings
import com.spatialworkbench.agentworkbench.platform.SpatialAgentCoordinator
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantPhase
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantUiState
import com.spatialworkbench.agentworkbench.platform.VoiceEngineMode
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalCard
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalDecision
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalDecisionFlow
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalRequest
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalRisk
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalSpec
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalStatus
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalSubmissionGuard
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalSubmitResult
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokenV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorActionKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBanner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerAction
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerModel
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSeverity
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSpec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIcon
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIconSize
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingPill
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSpinner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialToggleRow
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2
import com.spatialworkbench.agentworkbench.spatialkit.spatialInteractiveHover
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Color role resolved against the active WP-01 v2 semantic palette (never a raw literal). */
enum class AgentHubColorRole {
    ACCENT,
    CYAN,
    SUCCESS,
    WARN,
    DANGER,
    MUTED,
    AI_ACCENT,
    ;

    fun token(colors: SpatialColorTokensV2): SpatialColorTokenV2 = when (this) {
        ACCENT -> colors.accent
        CYAN -> colors.accentCyan
        SUCCESS -> colors.success
        WARN -> colors.warn
        DANGER -> colors.danger
        MUTED -> colors.muted
        AI_ACCENT -> colors.aiAccent
    }

    fun accent(colors: SpatialColorTokensV2): Color = token(colors).toComposeColor()
}

/**
 * Pure state layer for HUB-02/HUB-04 local synthetic task display. It intentionally reuses the
 * WP-06 [AgentHubStateMatrix]/[AgentHubAgentStatus] matrix and never claims an upstream
 * connection: real task records, live voice ingress, tool receipts and remote artifact delivery
 * are explicitly marked `NOT_IMPLEMENTED_UPSTREAM` / `NOT_AVAILABLE_UPSTREAM`.
 */
object AgentHubUpstreamBoundary {
    const val NOT_IMPLEMENTED_UPSTREAM = "NOT_IMPLEMENTED_UPSTREAM"
    const val NOT_AVAILABLE_UPSTREAM = "NOT_AVAILABLE_UPSTREAM"

    data class Entry(
        val key: String,
        val labelZh: String,
        val labelEn: String,
        val marker: String,
    ) {
        init {
            require(key.isNotBlank()) { "upstream boundary key must not be blank" }
            require(marker == NOT_IMPLEMENTED_UPSTREAM || marker == NOT_AVAILABLE_UPSTREAM) {
                "unsupported upstream marker: $marker"
            }
        }
    }

    val entries: List<Entry> = listOf(
        Entry("target_task_records", "目标端任务记录", "Target task records", NOT_AVAILABLE_UPSTREAM),
        Entry("voice_ingress", "真实语音入口", "Live voice ingress", NOT_IMPLEMENTED_UPSTREAM),
        Entry("tool_receipts", "工具回执", "Tool receipts", NOT_IMPLEMENTED_UPSTREAM),
        Entry("remote_artifacts", "远端成果返回", "Remote artifact delivery", NOT_AVAILABLE_UPSTREAM),
        Entry("task_actions", "任务操作与重试", "Task actions & retry", NOT_IMPLEMENTED_UPSTREAM),
    )
}

/** A local synthetic artifact placeholder; always marked not connected to upstream. */
data class AgentHubLocalArtifact(
    val artifactId: String,
    val title: String,
    val placeholderSummary: String,
) {
    init {
        require(artifactId.isNotBlank()) { "artifactId must not be blank" }
        require(title.isNotBlank()) { "artifact title must not be blank" }
    }

    val marker: String
        get() = AgentHubUpstreamBoundary.NOT_AVAILABLE_UPSTREAM

    val synthetic: Boolean
        get() = true
}

/**
 * Local synthetic task view record. `synthetic` must stay true: real target records are not
 * available in this slice and are surfaced as [AgentHubUpstreamBoundary.NOT_AVAILABLE_UPSTREAM].
 * [updatedAtUnixMs] / [remoteState] may be null so missing fields can be tested as fail-closed.
 */
data class AgentHubLocalTask(
    val taskId: String,
    val title: String = "",
    val remoteState: A2aTaskState? = null,
    val updatedAtUnixMs: Long? = null,
    val expiresAtUnixMs: Long? = null,
    val offline: Boolean = false,
    val synthetic: Boolean = true,
    val artifacts: List<AgentHubLocalArtifact> = emptyList(),
) {
    init {
        require(taskId.isNotBlank()) { "taskId must not be blank" }
        require(synthetic) { "Only local synthetic tasks are representable in HUB-04" }
    }
}

/** Stable taskId-keyed binding; no title/index fallback exists. */
data class AgentHubTaskBinding(
    val taskId: String,
    val sessionId: String,
    val windowId: String,
    val owner: String,
) {
    init {
        require(taskId.isNotBlank()) { "taskId must not be blank" }
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(windowId.isNotBlank()) { "windowId must not be blank" }
        require(owner.isNotBlank()) { "owner must not be blank" }
    }
}

sealed interface AgentHubTaskBindingResolution {
    data class Mapped(val binding: AgentHubTaskBinding) : AgentHubTaskBindingResolution
    data class Unmapped(val taskId: String) : AgentHubTaskBindingResolution
}

/**
 * Stable local task -> session/window/owner book. Bindings are keyed only by taskId and the first
 * binding for a taskId wins; conflicting rebinds are rejected so reorder/reopen cannot drift.
 */
class AgentHubTaskBindingBook(bindings: List<AgentHubTaskBinding> = emptyList()) {
    private val byTaskId = LinkedHashMap<String, AgentHubTaskBinding>()

    init {
        for (binding in bindings) {
            check(bind(binding)) { "Conflicting duplicate binding for ${binding.taskId}" }
        }
    }

    fun bind(binding: AgentHubTaskBinding): Boolean {
        val existing = byTaskId[binding.taskId]
        if (existing != null) return existing == binding
        byTaskId[binding.taskId] = binding
        return true
    }

    fun resolve(taskId: String?): AgentHubTaskBindingResolution {
        val id = taskId?.trim().orEmpty()
        if (id.isEmpty()) return AgentHubTaskBindingResolution.Unmapped("")
        val binding = byTaskId[id] ?: return AgentHubTaskBindingResolution.Unmapped(id)
        return AgentHubTaskBindingResolution.Mapped(binding)
    }

    fun bindings(): List<AgentHubTaskBinding> = byTaskId.values.toList()
}

data class AgentHubLocalTaskRow(
    val task: AgentHubLocalTask,
    val status: AgentHubAgentStatus,
    val binding: AgentHubTaskBindingResolution,
)

/** Pure projection of tasks to status + stable taskId binding; order never selects a binding. */
object AgentHubLocalTaskProjection {
    fun project(
        tasks: List<AgentHubLocalTask>,
        bindings: AgentHubTaskBindingBook,
        nowUnixMs: Long,
        staleAfterMs: Long = AgentHubStateMatrix.LOCAL_TASK_STALE_AFTER_MS,
    ): List<AgentHubLocalTaskRow> = tasks.map { task ->
        AgentHubLocalTaskRow(
            task = task,
            status = AgentHubStateMatrix.resolveLocalTaskStatus(task, nowUnixMs, staleAfterMs),
            binding = bindings.resolve(task.taskId),
        )
    }
}

data class AgentHubLocalTaskSnapshot(
    val tasks: List<AgentHubLocalTask>,
    val bindings: List<AgentHubTaskBinding>,
)

/**
 * Pure-JVM JSON codec for local task snapshots (used to prove reopen/reorder stability). Malformed
 * or ambiguous input fails closed with `null`; no network, disk or Android dependency is used.
 */
object AgentHubLocalTaskCodec {
    const val SCHEMA_VERSION: Int = 1
    private val STRICT_INTEGER_LITERAL: Regex = Regex("""-?(?:0|[1-9][0-9]*)""")

    /**
     * Strict integer field parser: only canonical JSON integer literals that fit in [Long] are
     * accepted. Fractions, exponents, out-of-range values and non-finite forms fail closed.
     */
    private fun strictLong(field: JsonNumber): Long? {
        val raw = field.rawText ?: return null
        if (!STRICT_INTEGER_LITERAL.matches(raw)) return null
        return raw.toLongOrNull()
    }

    fun encode(snapshot: AgentHubLocalTaskSnapshot): String {
        val tasks = snapshot.tasks.map { task ->
            jsonObject {
                put("taskId", task.taskId)
                put("title", task.title)
                put("state", task.remoteState?.wireId)
                put("updatedAtUnixMs", task.updatedAtUnixMs?.let { JsonNumber(it) } ?: JsonNull)
                put("expiresAtUnixMs", task.expiresAtUnixMs?.let { JsonNumber(it) } ?: JsonNull)
                put("offline", task.offline)
                put("synthetic", task.synthetic)
                putArray(
                    "artifacts",
                    task.artifacts.map { artifact ->
                        jsonObject {
                            put("artifactId", artifact.artifactId)
                            put("title", artifact.title)
                            put("placeholderSummary", artifact.placeholderSummary)
                        }
                    },
                )
            }
        }
        val bindings = snapshot.bindings.map { binding ->
            jsonObject {
                put("taskId", binding.taskId)
                put("sessionId", binding.sessionId)
                put("windowId", binding.windowId)
                put("owner", binding.owner)
            }
        }
        return MiniJson.stringify(
            jsonObject {
                put("schema", SCHEMA_VERSION)
                putArray("tasks", tasks)
                putArray("bindings", bindings)
            },
        )
    }

    fun decode(raw: String): AgentHubLocalTaskSnapshot? {
        if (raw.isBlank()) return null
        val root = try {
            MiniJson.parseObject(raw)
        } catch (_: JsonParseException) {
            return null
        }
        val schema = (root["schema"] as? JsonNumber)?.let { strictLong(it) } ?: return null
        if (schema != SCHEMA_VERSION.toLong()) return null
        val taskArray = root.arr("tasks") ?: return null
        val bindingArray = root.arr("bindings") ?: return null
        val tasks = ArrayList<AgentHubLocalTask>()
        val seenTasks = HashSet<String>()
        for (item in taskArray.items) {
            val obj = item as? JsonObject ?: return null
            val taskId = obj.str("taskId")?.takeIf { it.isNotBlank() } ?: return null
            if (!seenTasks.add(taskId)) return null
            val title = when (val field = obj["title"]) {
                null, JsonNull -> ""
                is JsonString -> field.value
                else -> return null
            }
            val state = when (val field = obj["state"]) {
                null, JsonNull -> null
                is JsonString -> A2aTaskState.fromWire(field.value)
                else -> return null
            }
            val updatedAt = when (val field = obj["updatedAtUnixMs"]) {
                null, JsonNull -> null
                is JsonNumber -> strictLong(field) ?: return null
                else -> return null
            }
            val expiresAt = when (val field = obj["expiresAtUnixMs"]) {
                null, JsonNull -> null
                is JsonNumber -> strictLong(field) ?: return null
                else -> return null
            }
            val offline = when (val field = obj["offline"]) {
                null, JsonNull -> false
                is JsonBool -> field.value
                else -> return null
            }
            val synthetic = when (val field = obj["synthetic"]) {
                is JsonBool -> field.value
                else -> return null
            }
            if (!synthetic) return null
            val artifactArray = when (val field = obj["artifacts"]) {
                null, JsonNull -> JsonArray()
                is JsonArray -> field
                else -> return null
            }
            val artifacts = ArrayList<AgentHubLocalArtifact>()
            for (artifactItem in artifactArray.items) {
                val artifactObj = artifactItem as? JsonObject ?: return null
                val artifactId = artifactObj.str("artifactId")?.takeIf { it.isNotBlank() } ?: return null
                val artifactTitle = artifactObj.str("title")?.takeIf { it.isNotBlank() } ?: return null
                val summary = artifactObj.str("placeholderSummary") ?: ""
                artifacts += AgentHubLocalArtifact(artifactId, artifactTitle, summary)
            }
            tasks += AgentHubLocalTask(
                taskId = taskId,
                title = title,
                remoteState = state,
                updatedAtUnixMs = updatedAt,
                expiresAtUnixMs = expiresAt,
                offline = offline,
                synthetic = true,
                artifacts = artifacts,
            )
        }
        val bindings = ArrayList<AgentHubTaskBinding>()
        val seenBindings = HashSet<String>()
        for (item in bindingArray.items) {
            val obj = item as? JsonObject ?: return null
            val taskId = obj.str("taskId")?.takeIf { it.isNotBlank() } ?: return null
            if (!seenBindings.add(taskId)) return null
            bindings += AgentHubTaskBinding(
                taskId = taskId,
                sessionId = obj.str("sessionId")?.takeIf { it.isNotBlank() } ?: return null,
                windowId = obj.str("windowId")?.takeIf { it.isNotBlank() } ?: return null,
                owner = obj.str("owner")?.takeIf { it.isNotBlank() } ?: return null,
            )
        }
        return AgentHubLocalTaskSnapshot(tasks = tasks, bindings = bindings)
    }
}

/** Deterministic synthetic fixtures covering every HUB-02 state and incomplete-data fallback. */
object AgentHubLocalSampleData {
    fun syntheticTasks(nowUnixMs: Long): List<AgentHubLocalTask> = listOf(
        AgentHubLocalTask(
            taskId = "local-task-queued",
            title = "整理本地检查清单（合成）",
            remoteState = A2aTaskState.SUBMITTED,
            updatedAtUnixMs = nowUnixMs - 30_000L,
            expiresAtUnixMs = nowUnixMs + 600_000L,
        ),
        AgentHubLocalTask(
            taskId = "local-task-running",
            title = "生成工作台概览（合成）",
            remoteState = A2aTaskState.WORKING,
            updatedAtUnixMs = nowUnixMs - 20_000L,
            expiresAtUnixMs = nowUnixMs + 600_000L,
        ),
        AgentHubLocalTask(
            taskId = "local-task-awaiting",
            title = "等待人工确认的受控操作（合成）",
            remoteState = A2aTaskState.INPUT_REQUIRED,
            updatedAtUnixMs = nowUnixMs - 10_000L,
            expiresAtUnixMs = nowUnixMs + 300_000L,
        ),
        AgentHubLocalTask(
            taskId = "local-task-completed",
            title = "合成报告与占位成果",
            remoteState = A2aTaskState.COMPLETED,
            updatedAtUnixMs = nowUnixMs - 45_000L,
            expiresAtUnixMs = nowUnixMs + 900_000L,
            artifacts = listOf(
                AgentHubLocalArtifact(
                    artifactId = "artifact-local-report",
                    title = "本地合成报告占位",
                    placeholderSummary = "本地合成占位；未连接远端成果返回。",
                ),
                AgentHubLocalArtifact(
                    artifactId = "artifact-local-clip",
                    title = "本地合成片段占位",
                    placeholderSummary = "本地合成占位，不含真实媒体；未连接远端成果返回。",
                ),
            ),
        ),
        AgentHubLocalTask(
            taskId = "local-task-failed",
            title = "失败的本地合成任务",
            remoteState = A2aTaskState.FAILED,
            updatedAtUnixMs = nowUnixMs - 60_000L,
            expiresAtUnixMs = nowUnixMs + 600_000L,
        ),
        AgentHubLocalTask(
            taskId = "local-task-expired",
            title = "已过期/陈旧的本地合成任务",
            remoteState = A2aTaskState.INPUT_REQUIRED,
            updatedAtUnixMs = nowUnixMs - AgentHubStateMatrix.LOCAL_TASK_STALE_AFTER_MS - 1_000L,
            expiresAtUnixMs = nowUnixMs + 600_000L,
        ),
        AgentHubLocalTask(
            taskId = "local-task-offline",
            title = "离线目标上的本地合成任务",
            remoteState = A2aTaskState.WORKING,
            updatedAtUnixMs = nowUnixMs - 15_000L,
            expiresAtUnixMs = nowUnixMs + 600_000L,
            offline = true,
        ),
        AgentHubLocalTask(
            taskId = "local-task-unknown",
            title = "字段缺失的本地合成任务",
            remoteState = null,
            updatedAtUnixMs = null,
            expiresAtUnixMs = null,
        ),
    )

    fun bindings(): AgentHubTaskBindingBook = AgentHubTaskBindingBook(
        listOf(
            AgentHubTaskBinding("local-task-queued", "session-alpha-01", "window-hub-queue", "owner-pico-01"),
            AgentHubTaskBinding("local-task-running", "session-alpha-01", "window-arena-main", "owner-pico-01"),
            AgentHubTaskBinding("local-task-awaiting", "session-beta-02", "window-approval-sheet", "owner-host-pc"),
            AgentHubTaskBinding("local-task-completed", "session-beta-02", "window-results", "owner-host-pc"),
            AgentHubTaskBinding("local-task-failed", "session-gamma-03", "window-trace", "owner-pico-02"),
            AgentHubTaskBinding("local-task-expired", "session-gamma-03", "window-hub-queue", "owner-pico-02"),
            AgentHubTaskBinding("local-task-offline", "session-delta-04", "window-remote-desktop", "owner-host-offline"),
        ),
    )

    fun snapshot(nowUnixMs: Long): AgentHubLocalTaskSnapshot =
        AgentHubLocalTaskSnapshot(tasks = syntheticTasks(nowUnixMs), bindings = bindings().bindings())
}

/**
 * Single Agent Hub status matrix shared by the local Nova agent and the HUB-02 local task
 * projection. The three local task display states [QUEUED], [EXPIRED] and [OFFLINE] extend the
 * WP-06 matrix instead of creating a second one. Every state carries a label, a marker and a
 * v2 token role (triple-coded), and [UNKNOWN] is never treated as success or completion.
 */
enum class AgentHubAgentStatus(
    val wireId: String,
    val marker: String,
    val iconName: String,
    val colorRole: AgentHubColorRole,
    val terminal: Boolean,
) {
    IDLE("idle", "IDLE", "clock-counter-clockwise", AgentHubColorRole.MUTED, false),
    QUEUED("queued", "QUEUED", "list-bullets", AgentHubColorRole.CYAN, false),
    WORKING("working", "WORK", "arrows-clockwise", AgentHubColorRole.SUCCESS, false),
    LISTENING("listening", "LISTEN", "broadcast", AgentHubColorRole.CYAN, false),
    SPEAKING("speaking", "SPEAK", "speaker-high", AgentHubColorRole.ACCENT, false),
    AWAITING_APPROVAL("awaiting-approval", "APPROVAL", "shield-check", AgentHubColorRole.WARN, false),
    COMPLETED("completed", "DONE", "check-circle", AgentHubColorRole.CYAN, true),
    FAILED("failed", "FAILED", "warning-circle", AgentHubColorRole.DANGER, true),
    CANCELED("canceled", "CANCELED", "stop", AgentHubColorRole.MUTED, true),
    EXPIRED("expired", "EXPIRED", "x", AgentHubColorRole.WARN, true),
    OFFLINE("offline", "OFFLINE", "power", AgentHubColorRole.MUTED, false),
    UNKNOWN("unknown", "UNKNOWN", "info", AgentHubColorRole.MUTED, false),
    ;

    companion object {
        fun fromWire(value: String?): AgentHubAgentStatus {
            val normalized = value?.trim()?.lowercase(Locale.ROOT)
            if (normalized.isNullOrEmpty()) return UNKNOWN
            return entries.firstOrNull { it != UNKNOWN && it.wireId == normalized } ?: UNKNOWN
        }
    }
}

/**
 * Pure Agent Hub state matrix mapping coordinator/voice state and A2A task states to triple-coded
 * labels, markers and v2 semantic color roles. `input-required` is surfaced as a pending-approval
 * state (never success); unrecognized A2A states map to `UNKNOWN` and must not be shown as success.
 */
object AgentHubStateMatrix {
    /** Freshness window for local synthetic task snapshots; older records are shown as expired. */
    const val LOCAL_TASK_STALE_AFTER_MS: Long = 5 * 60 * 1000L

    fun agentLabel(status: AgentHubAgentStatus, isZh: Boolean): String = when (status) {
        AgentHubAgentStatus.IDLE -> if (isZh) "空闲" else "Idle"
        AgentHubAgentStatus.QUEUED -> if (isZh) "排队中" else "Queued"
        AgentHubAgentStatus.WORKING -> if (isZh) "工作中" else "Working"
        AgentHubAgentStatus.LISTENING -> if (isZh) "聆听中" else "Listening"
        AgentHubAgentStatus.SPEAKING -> if (isZh) "说话中" else "Speaking"
        AgentHubAgentStatus.AWAITING_APPROVAL -> if (isZh) "等待审批" else "Awaiting approval"
        AgentHubAgentStatus.COMPLETED -> if (isZh) "已完成" else "Completed"
        AgentHubAgentStatus.FAILED -> if (isZh) "失败" else "Failed"
        AgentHubAgentStatus.CANCELED -> if (isZh) "已取消" else "Canceled"
        AgentHubAgentStatus.EXPIRED -> if (isZh) "已过期" else "Expired"
        AgentHubAgentStatus.OFFLINE -> if (isZh) "离线" else "Offline"
        AgentHubAgentStatus.UNKNOWN -> if (isZh) "未知" else "Unknown"
    }

    fun agentDescription(status: AgentHubAgentStatus, isZh: Boolean): String = when (status) {
        AgentHubAgentStatus.IDLE -> if (isZh) "等待语音或任务输入" else "Waiting for voice or task input"
        AgentHubAgentStatus.QUEUED -> if (isZh) "已排队，尚未开始执行" else "Queued; not running yet"
        AgentHubAgentStatus.WORKING -> if (isZh) "正在执行本地工具或任务" else "Running a local tool or task"
        AgentHubAgentStatus.LISTENING -> if (isZh) "正在采集语音" else "Capturing voice input"
        AgentHubAgentStatus.SPEAKING -> if (isZh) "正在播报回复" else "Speaking a reply"
        AgentHubAgentStatus.AWAITING_APPROVAL ->
            if (isZh) "等待本机用户确认（仅 UI 预接线）" else "Waiting for local user confirmation (UI pre-wiring only)"
        AgentHubAgentStatus.COMPLETED -> if (isZh) "任务已成功完成" else "Task completed successfully"
        AgentHubAgentStatus.FAILED -> if (isZh) "任务失败，可重试" else "Task failed and can be retried"
        AgentHubAgentStatus.CANCELED -> if (isZh) "任务已取消，可重新发起" else "Task canceled and can be restarted"
        AgentHubAgentStatus.EXPIRED ->
            if (isZh) "已过期或时间戳陈旧，不代表仍在执行或成功" else "Expired or stale timestamp; not running and not a success"
        AgentHubAgentStatus.OFFLINE ->
            if (isZh) "目标离线，无法确认当前状态，不代表在线或进行中" else "Target offline; state unconfirmed and never online or in progress"
        AgentHubAgentStatus.UNKNOWN -> if (isZh) "状态未知，不代表成功" else "State unknown; must not be read as success"
    }

    /** Task-facing labels layered on the same [AgentHubAgentStatus] matrix (no second state enum). */
    fun taskLabel(status: AgentHubAgentStatus, isZh: Boolean): String = when (status) {
        AgentHubAgentStatus.IDLE -> agentLabel(status, isZh)
        AgentHubAgentStatus.QUEUED -> if (isZh) "排队中" else "Queued"
        AgentHubAgentStatus.WORKING -> if (isZh) "进行中" else "Running"
        AgentHubAgentStatus.LISTENING -> agentLabel(status, isZh)
        AgentHubAgentStatus.SPEAKING -> agentLabel(status, isZh)
        AgentHubAgentStatus.AWAITING_APPROVAL -> if (isZh) "等待人工" else "Awaiting human"
        AgentHubAgentStatus.COMPLETED -> if (isZh) "已完成" else "Completed"
        AgentHubAgentStatus.FAILED -> if (isZh) "失败" else "Failed"
        AgentHubAgentStatus.CANCELED -> if (isZh) "已取消" else "Canceled"
        AgentHubAgentStatus.EXPIRED -> if (isZh) "已过期" else "Expired"
        AgentHubAgentStatus.OFFLINE -> if (isZh) "离线" else "Offline"
        AgentHubAgentStatus.UNKNOWN -> if (isZh) "未知" else "Unknown"
    }

    fun taskDescription(status: AgentHubAgentStatus, isZh: Boolean): String = when (status) {
        AgentHubAgentStatus.AWAITING_APPROVAL ->
            if (isZh) {
                "等待本机人工确认；仅可经既有审批浮层物理按钮处理，本区域不自动批准"
            } else {
                "Waiting for local human confirmation; handled only by the physical-button approval sheet, never auto-approved here"
            }
        else -> agentDescription(status, isZh)
    }

    /**
     * Local task projection into the shared WP-06 status matrix. Precedence is fail-closed:
     * missing task -> UNKNOWN; offline -> OFFLINE (never online/running); missing/invalid
     * timestamps -> UNKNOWN; stale or past-expiry -> EXPIRED; only then map the A2A wire state.
     */
    fun resolveLocalTaskStatus(
        task: AgentHubLocalTask?,
        nowUnixMs: Long,
        staleAfterMs: Long = LOCAL_TASK_STALE_AFTER_MS,
    ): AgentHubAgentStatus {
        if (task == null || task.taskId.isBlank()) return AgentHubAgentStatus.UNKNOWN
        if (task.offline) return AgentHubAgentStatus.OFFLINE
        val updatedAt = task.updatedAtUnixMs ?: return AgentHubAgentStatus.UNKNOWN
        if (updatedAt <= 0L || nowUnixMs <= 0L) return AgentHubAgentStatus.UNKNOWN
        if (updatedAt > nowUnixMs) return AgentHubAgentStatus.UNKNOWN
        if (staleAfterMs < 0L) return AgentHubAgentStatus.UNKNOWN
        if (nowUnixMs - updatedAt > staleAfterMs) return AgentHubAgentStatus.EXPIRED
        val expiresAt = task.expiresAtUnixMs
        if (expiresAt != null && (expiresAt <= 0L || nowUnixMs >= expiresAt)) {
            return AgentHubAgentStatus.EXPIRED
        }
        return when (task.remoteState) {
            A2aTaskState.SUBMITTED -> AgentHubAgentStatus.QUEUED
            A2aTaskState.WORKING -> AgentHubAgentStatus.WORKING
            A2aTaskState.INPUT_REQUIRED -> AgentHubAgentStatus.AWAITING_APPROVAL
            A2aTaskState.COMPLETED -> AgentHubAgentStatus.COMPLETED
            A2aTaskState.FAILED -> AgentHubAgentStatus.FAILED
            A2aTaskState.CANCELED -> AgentHubAgentStatus.CANCELED
            A2aTaskState.UNKNOWN -> AgentHubAgentStatus.UNKNOWN
            null -> AgentHubAgentStatus.UNKNOWN
        }
    }

    fun a2aLabel(state: A2aTaskState, isZh: Boolean): String = when (state) {
        A2aTaskState.SUBMITTED -> if (isZh) "已提交" else "Submitted"
        A2aTaskState.WORKING -> if (isZh) "执行中" else "Working"
        A2aTaskState.INPUT_REQUIRED -> if (isZh) "需要人工审批/输入" else "Input required"
        A2aTaskState.COMPLETED -> if (isZh) "已完成" else "Completed"
        A2aTaskState.FAILED -> if (isZh) "失败" else "Failed"
        A2aTaskState.CANCELED -> if (isZh) "已取消" else "Canceled"
        A2aTaskState.UNKNOWN -> if (isZh) "未知" else "Unknown"
    }

    fun a2aColorRole(state: A2aTaskState): AgentHubColorRole = when (state) {
        A2aTaskState.SUBMITTED -> AgentHubColorRole.CYAN
        A2aTaskState.WORKING -> AgentHubColorRole.SUCCESS
        A2aTaskState.INPUT_REQUIRED -> AgentHubColorRole.WARN
        A2aTaskState.COMPLETED -> AgentHubColorRole.CYAN
        A2aTaskState.FAILED -> AgentHubColorRole.DANGER
        A2aTaskState.CANCELED -> AgentHubColorRole.MUTED
        A2aTaskState.UNKNOWN -> AgentHubColorRole.MUTED
    }

    fun a2aIconName(state: A2aTaskState): String = when (state) {
        A2aTaskState.SUBMITTED -> "clock-counter-clockwise"
        A2aTaskState.WORKING -> "arrows-clockwise"
        A2aTaskState.INPUT_REQUIRED -> "shield-check"
        A2aTaskState.COMPLETED -> "check-circle"
        A2aTaskState.FAILED -> "warning-circle"
        A2aTaskState.CANCELED -> "stop"
        A2aTaskState.UNKNOWN -> "info"
    }

    fun a2aRecoveryHint(state: A2aTaskState, isZh: Boolean): String? = when (state) {
        A2aTaskState.FAILED, A2aTaskState.CANCELED ->
            if (isZh) "可重新发送任务恢复（仅 UI 状态提示）。" else "Recoverable: send the task again from the hub."
        A2aTaskState.INPUT_REQUIRED ->
            if (isZh) {
                "等待本机审批；后端未强制审批，不得视为已放行。"
            } else {
                "Waiting for local approval; the backend does not enforce approvals, so never treat this as granted."
            }
        A2aTaskState.UNKNOWN ->
            if (isZh) "无法识别的任务状态，不得显示为成功。" else "Unrecognized task state; never present it as success."
        else -> null
    }

    fun resolveAgentStatus(
        agentState: AgentCoordinatorUiState,
        voiceState: VoiceAssistantUiState,
        pendingApprovalCount: Int = 0,
    ): AgentHubAgentStatus = when {
        pendingApprovalCount > 0 || agentState.remoteTaskState == A2aTaskState.INPUT_REQUIRED ->
            AgentHubAgentStatus.AWAITING_APPROVAL
        voiceState.phase == VoiceAssistantPhase.ERROR -> AgentHubAgentStatus.FAILED
        !voiceState.lastError.isNullOrBlank() && !agentState.isRunning -> AgentHubAgentStatus.FAILED
        voiceState.phase == VoiceAssistantPhase.LISTENING -> AgentHubAgentStatus.LISTENING
        voiceState.phase == VoiceAssistantPhase.SPEAKING -> AgentHubAgentStatus.SPEAKING
        agentState.isRunning || voiceState.phase == VoiceAssistantPhase.TRANSCRIBING ||
            agentState.remoteTaskRunning -> AgentHubAgentStatus.WORKING
        agentState.remoteTaskState == A2aTaskState.FAILED || agentState.remoteTaskError != null ->
            AgentHubAgentStatus.FAILED
        agentState.remoteTaskState == A2aTaskState.CANCELED -> AgentHubAgentStatus.CANCELED
        agentState.remoteTaskState == A2aTaskState.COMPLETED -> AgentHubAgentStatus.COMPLETED
        else -> AgentHubAgentStatus.IDLE
    }
}

/**
 * Host-side approval request as seen by the Agent Hub.
 *
 * Scope: the frozen contract keys approvals by `session + caller_peer + task`; [scopedRequestId]
 * composes that scope into the WP-02B card `requestId` so two peers/tasks cannot collide on the
 * same wire request_id.
 *
 * Boundary: T+1 backend enforcement is not delivered ([HitlApprovalSpec.BACKEND_ENFORCED] is
 * `false`). This model is UI pre-wiring only and must never be presented as a security closed loop.
 */
data class AgentHubApprovalRequest(
    val requestId: String,
    val payloadSha256: String,
    val risk: HitlApprovalRisk,
    val title: String,
    val commandPreview: String,
    val sessionId: String,
    val callerPeerId: String,
    val taskId: String,
    val status: HitlApprovalStatus = HitlApprovalStatus.PENDING,
    val summary: String = "",
    val sourceDevice: String = "",
    val targetDevice: String = "",
    val actionType: String = "",
    val expiresAtUnixMs: Long? = null,
) {
    init {
        require(requestId.isNotBlank()) { "request_id must not be blank" }
        require(payloadSha256.isNotBlank()) { "payload_sha256 must not be blank" }
        require(sessionId.isNotBlank()) { "session_id must not be blank" }
        require(callerPeerId.isNotBlank()) { "caller_peer_id must not be blank" }
        require(taskId.isNotBlank()) { "task_id must not be blank" }
    }

    val scopedRequestId: String
        get() = AgentHubApprovalScope.compose(sessionId, callerPeerId, taskId, requestId)

    fun toHitlApprovalRequest(): HitlApprovalRequest = HitlApprovalRequest(
        requestId = scopedRequestId,
        payloadSha256 = payloadSha256,
        risk = risk,
        title = title,
        commandPreview = commandPreview,
        status = status,
        summary = summary,
        sourceDevice = sourceDevice,
        targetDevice = targetDevice,
        actionType = actionType,
        expiresAtUnixMs = expiresAtUnixMs,
    )
}

object AgentHubApprovalScope {
    private const val SCOPE_SEPARATOR = "\u001F"

    fun compose(
        sessionId: String,
        callerPeerId: String,
        taskId: String,
        requestId: String,
    ): String = listOf(sessionId, callerPeerId, taskId, requestId).joinToString(SCOPE_SEPARATOR)
}

data class AgentHubApprovalOutcome(
    val result: HitlApprovalSubmitResult?,
    val effectiveStatus: HitlApprovalStatus,
    val awaitingSecondaryConfirmation: Boolean,
    val errorBanner: SpatialErrorBannerModel?,
    val retryable: Boolean,
)

/**
 * UI-side approval interaction controller built on the WP-02B [HitlApprovalSubmissionGuard] and
 * [HitlApprovalDecisionFlow] primitives (no duplicated guard/flow logic).
 *
 * - Duplicate `request_id` replays return [HitlApprovalSubmitResult.IdempotentReplay] without
 *   re-invoking the host callback, even after the approval TTL has elapsed.
 * - A changed `payload_sha256` or decision for a recorded `request_id` is rejected with `-32011`.
 * - Expired or terminal fresh requests are disabled before the host callback runs.
 * - T2/T3 approvals require the WP-02B secondary confirmation step.
 * - A host callback failure (exception) leaves the request pending, surfaces a
 *   [SpatialErrorBannerModel] with RETRY/CANCEL actions, and never records a submitted decision.
 */
class AgentHubApprovalController(
    private val isZh: Boolean,
    private val submitRequest: (HitlApprovalRequest, HitlApprovalDecision) -> HitlApprovalStatus,
) {
    private val guard = HitlApprovalSubmissionGuard { request, decision -> submitRequest(request, decision) }
    private val flows = LinkedHashMap<String, HitlApprovalDecisionFlow>()
    private var lastFailedRequestId: String? = null
    private var lastFailedDecision: HitlApprovalDecision? = null

    var errorBanner: SpatialErrorBannerModel? = null
        private set

    var errorItem: AgentHubApprovalRequest? = null
        private set

    fun flowFor(item: AgentHubApprovalRequest): HitlApprovalDecisionFlow {
        val mapped = item.toHitlApprovalRequest()
        val existing = flows[mapped.requestId]
        if (existing != null) {
            existing.updateRequest(mapped)
            return existing
        }
        return HitlApprovalDecisionFlow(mapped, guard).also { flows[mapped.requestId] = it }
    }

    fun effectiveStatus(item: AgentHubApprovalRequest, nowUnixMs: Long): HitlApprovalStatus =
        HitlApprovalSpec.effectiveStatus(flowFor(item).request, nowUnixMs)

    fun displayRequest(item: AgentHubApprovalRequest, nowUnixMs: Long): HitlApprovalRequest {
        val flow = flowFor(item)
        val effective = HitlApprovalSpec.effectiveStatus(flow.request, nowUnixMs)
        return if (flow.request.status == HitlApprovalStatus.PENDING && effective == HitlApprovalStatus.EXPIRED) {
            flow.request.copy(status = HitlApprovalStatus.EXPIRED)
        } else {
            flow.request
        }
    }

    fun approveOnce(item: AgentHubApprovalRequest, nowUnixMs: Long): AgentHubApprovalOutcome =
        decide(item, HitlApprovalDecision.APPROVE_ONCE, nowUnixMs)

    fun deny(item: AgentHubApprovalRequest, nowUnixMs: Long): AgentHubApprovalOutcome =
        decide(item, HitlApprovalDecision.DENY, nowUnixMs)

    fun confirmSecondary(item: AgentHubApprovalRequest, nowUnixMs: Long): AgentHubApprovalOutcome {
        val flow = flowFor(item)
        return try {
            val result = flow.confirmSecondary(nowUnixMs)
            applyResult(item, flow, result, nowUnixMs)
        } catch (e: Exception) {
            recordFailure(item, HitlApprovalDecision.APPROVE_ONCE, e, nowUnixMs)
        }
    }

    fun cancelSecondary(item: AgentHubApprovalRequest) {
        flowFor(item).cancelSecondary()
    }

    /**
     * Submission path used by [HitlApprovalCard]. The card's own flow already handles T2/T3
     * secondary confirmation before calling `onSubmit`, so this path submits directly through the
     * shared guard while keeping expiry, replay and conflict semantics identical.
     */
    fun submitAcceptedDecision(
        item: AgentHubApprovalRequest,
        decision: HitlApprovalDecision,
        nowUnixMs: Long,
    ): AgentHubApprovalOutcome {
        val flow = flowFor(item)
        return try {
            val result = guard.submit(flow.request, decision, nowUnixMs)
            applyResult(item, flow, result, nowUnixMs)
        } catch (e: Exception) {
            recordFailure(item, decision, e, nowUnixMs)
        }
    }

    fun retryAfterFailure(item: AgentHubApprovalRequest, nowUnixMs: Long): AgentHubApprovalOutcome {
        if (lastFailedRequestId != item.scopedRequestId) {
            return AgentHubApprovalOutcome(
                result = null,
                effectiveStatus = effectiveStatus(item, nowUnixMs),
                awaitingSecondaryConfirmation = flowFor(item).awaitingSecondaryConfirmation,
                errorBanner = errorBanner,
                retryable = false,
            )
        }
        val decision = lastFailedDecision ?: return AgentHubApprovalOutcome(
            result = null,
            effectiveStatus = effectiveStatus(item, nowUnixMs),
            awaitingSecondaryConfirmation = flowFor(item).awaitingSecondaryConfirmation,
            errorBanner = errorBanner,
            retryable = false,
        )
        val first = decide(item, decision, nowUnixMs)
        if (decision == HitlApprovalDecision.APPROVE_ONCE &&
            first.awaitingSecondaryConfirmation &&
            first.result == null &&
            errorBanner == null
        ) {
            return confirmSecondary(item, nowUnixMs)
        }
        return first
    }

    fun handleBannerAction(
        item: AgentHubApprovalRequest,
        kind: SpatialErrorActionKind,
        nowUnixMs: Long,
    ): AgentHubApprovalOutcome? {
        val banner = errorBanner ?: return null
        if (!SpatialErrorBannerSpec.canInvoke(banner, kind)) return null
        return when (kind) {
            SpatialErrorActionKind.RETRY -> retryAfterFailure(item, nowUnixMs)
            SpatialErrorActionKind.CANCEL,
            SpatialErrorActionKind.ROLLBACK,
            -> {
                dismissError()
                AgentHubApprovalOutcome(
                    result = null,
                    effectiveStatus = effectiveStatus(item, nowUnixMs),
                    awaitingSecondaryConfirmation = flowFor(item).awaitingSecondaryConfirmation,
                    errorBanner = null,
                    retryable = false,
                )
            }
        }
    }

    fun dismissError() {
        errorBanner = null
        errorItem = null
        lastFailedRequestId = null
        lastFailedDecision = null
    }

    private fun decide(
        item: AgentHubApprovalRequest,
        decision: HitlApprovalDecision,
        nowUnixMs: Long,
    ): AgentHubApprovalOutcome {
        val flow = flowFor(item)
        val request = flow.request
        return try {
            if (guard.statusFor(request.requestId) != null) {
                // Replay/conflict path: route recorded request_ids straight through the guard so an
                // identical replay returns IdempotentReplay even after expiry and a changed
                // payload/decision is rejected with -32011 (WP-02B n2 ordering contract).
                val result = guard.submit(request, decision, nowUnixMs)
                applyResult(item, flow, result, nowUnixMs)
            } else {
                val result = flow.onDecisionTapped(decision, nowUnixMs)
                if (result == null) {
                    errorBanner = null
                    errorItem = null
                    lastFailedRequestId = null
                    lastFailedDecision = null
                    AgentHubApprovalOutcome(
                        result = null,
                        effectiveStatus = HitlApprovalSpec.effectiveStatus(flow.request, nowUnixMs),
                        awaitingSecondaryConfirmation = flow.awaitingSecondaryConfirmation,
                        errorBanner = null,
                        retryable = false,
                    )
                } else {
                    applyResult(item, flow, result, nowUnixMs)
                }
            }
        } catch (e: Exception) {
            recordFailure(item, decision, e, nowUnixMs)
        }
    }

    private fun applyResult(
        item: AgentHubApprovalRequest,
        flow: HitlApprovalDecisionFlow,
        result: HitlApprovalSubmitResult,
        nowUnixMs: Long,
    ): AgentHubApprovalOutcome {
        when (result) {
            is HitlApprovalSubmitResult.Submitted -> {
                flow.updateRequest(flow.request.copy(status = result.status))
                errorBanner = null
                errorItem = null
                lastFailedRequestId = null
                lastFailedDecision = null
            }
            is HitlApprovalSubmitResult.IdempotentReplay -> {
                flow.updateRequest(flow.request.copy(status = result.status))
                errorBanner = null
                errorItem = null
                lastFailedRequestId = null
                lastFailedDecision = null
            }
            is HitlApprovalSubmitResult.Rejected -> {
                errorBanner = SpatialErrorBannerModel(
                    severity = SpatialErrorBannerSeverity.ERROR,
                    title = if (isZh) "审批被拒绝（${result.code}）" else "Approval rejected (${result.code})",
                    message = if (isZh) {
                        "请求 ${item.requestId} 与已记录决定不一致（${result.reason}）；未重复提交到宿主。"
                    } else {
                        "Request ${item.requestId} conflicts with the recorded decision (${result.reason}); the host was not called again."
                    },
                )
                errorItem = item
                lastFailedRequestId = null
                lastFailedDecision = null
            }
            is HitlApprovalSubmitResult.Disabled -> {
                errorBanner = SpatialErrorBannerModel(
                    severity = SpatialErrorBannerSeverity.WARNING,
                    title = if (isZh) "审批不可用" else "Approval unavailable",
                    message = if (isZh) {
                        "请求 ${item.requestId} 当前不可决策：${result.reason}。"
                    } else {
                        "Request ${item.requestId} cannot be decided now: ${result.reason}."
                    },
                )
                errorItem = item
                lastFailedRequestId = null
                lastFailedDecision = null
            }
        }
        return AgentHubApprovalOutcome(
            result = result,
            effectiveStatus = HitlApprovalSpec.effectiveStatus(flow.request, nowUnixMs),
            awaitingSecondaryConfirmation = flow.awaitingSecondaryConfirmation,
            errorBanner = errorBanner,
            retryable = false,
        )
    }

    private fun recordFailure(
        item: AgentHubApprovalRequest,
        decision: HitlApprovalDecision,
        error: Exception,
        nowUnixMs: Long,
    ): AgentHubApprovalOutcome {
        val flow = flowFor(item)
        val reason = error.message?.trim()?.takeIf { it.isNotEmpty() } ?: error.javaClass.simpleName
        errorBanner = SpatialErrorBannerModel(
            severity = SpatialErrorBannerSeverity.ERROR,
            title = if (isZh) "审批提交失败" else "Approval submission failed",
            message = if (isZh) {
                "宿主未确认请求 ${item.requestId}（$reason）。请求保持待定，可安全重试。"
            } else {
                "Host did not confirm request ${item.requestId} ($reason). The request stays pending and can be retried safely."
            },
            actions = listOf(
                SpatialErrorBannerAction(
                    kind = SpatialErrorActionKind.RETRY,
                    label = if (isZh) "重试提交" else "Retry",
                ),
                SpatialErrorBannerAction(
                    kind = SpatialErrorActionKind.CANCEL,
                    label = if (isZh) "取消" else "Cancel",
                ),
            ),
        )
        errorItem = item
        lastFailedRequestId = item.scopedRequestId
        lastFailedDecision = decision
        return AgentHubApprovalOutcome(
            result = null,
            effectiveStatus = HitlApprovalSpec.effectiveStatus(flow.request, nowUnixMs),
            awaitingSecondaryConfirmation = flow.awaitingSecondaryConfirmation,
            errorBanner = errorBanner,
            retryable = true,
        )
    }
}

/**
 * Triple-coded Agent Hub status tag: label + frozen Phosphor icon + v2 semantic color role.
 * Accessibility text is merged into one node so color is never the only carrier.
 */
@Composable
internal fun AgentHubStateTag(
    text: String,
    iconName: String,
    colorRole: AgentHubColorRole,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val accent = colorRole.accent(colors)
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardPillDp.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(colors.surface.toComposeColor(alphaScale = 0.94f))
            .border(1.1.dp, accent.copy(alpha = 0.65f), shape)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp,
                vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
            )
            .semantics(mergeDescendants = true) { contentDescription = text },
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialIcon(name = iconName, size = SpatialIconSize.SM, tint = accent)
        Text(
            text = text,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.badge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Approval card host panel wired to [AgentHubApprovalController] and the WP-02B
 * [HitlApprovalCard] / [SpatialErrorBanner] components.
 *
 * Boundary: UI pre-wiring only — T+1 backend enforcement is not delivered
 * ([HitlApprovalSpec.BACKEND_ENFORCED] is `false`), so nothing here is a security closed loop.
 */
@Composable
fun AgentHubApprovalPanel(
    requests: List<AgentHubApprovalRequest>,
    isZh: Boolean,
    nowUnixMs: Long,
    onSubmit: ((HitlApprovalRequest, HitlApprovalDecision) -> HitlApprovalStatus)?,
) {
    if (requests.isEmpty()) return
    val currentSubmit by rememberUpdatedState(onSubmit)
    val controller = remember(isZh) {
        AgentHubApprovalController(isZh) { request, decision ->
            val handler = currentSubmit
                ?: throw IllegalStateException("Approval host adapter is not wired (T+1 backend not delivered)")
            handler(request, decision)
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
    ) {
        requests.forEach { item ->
            var revision by remember(item.scopedRequestId) { mutableIntStateOf(0) }
            val cardRequest = controller.displayRequest(item, nowUnixMs)
            key(item.scopedRequestId, revision) {
                HitlApprovalCard(
                    request = cardRequest,
                    nowUnixMs = nowUnixMs,
                    onSubmit = { _, decision ->
                        val outcome = controller.submitAcceptedDecision(item, decision, nowUnixMs)
                        val resetCard = outcome.retryable ||
                            outcome.result is HitlApprovalSubmitResult.Rejected ||
                            outcome.result is HitlApprovalSubmitResult.Disabled
                        if (resetCard) revision += 1
                        when (val result = outcome.result) {
                            is HitlApprovalSubmitResult.Submitted -> result.status
                            is HitlApprovalSubmitResult.IdempotentReplay -> result.status
                            else -> outcome.effectiveStatus
                        }
                    },
                )
            }
            if (controller.errorItem?.scopedRequestId == item.scopedRequestId) {
                controller.errorBanner?.let { banner ->
                    SpatialErrorBanner(
                        model = banner,
                        onAction = { kind ->
                            val outcome = controller.handleBannerAction(item, kind, nowUnixMs)
                            if (outcome != null) revision += 1
                        },
                    )
                }
            }
        }
    }
}

enum class XinglanVisualState {
    STANDBY,
    LISTENING,
    WORKING,
    SPEAKING,
}

private fun resolveXinglanVisualState(
    agentState: AgentCoordinatorUiState,
    voiceState: VoiceAssistantUiState,
): XinglanVisualState = when {
    voiceState.phase == VoiceAssistantPhase.LISTENING -> XinglanVisualState.LISTENING
    voiceState.phase == VoiceAssistantPhase.SPEAKING -> XinglanVisualState.SPEAKING
    agentState.isRunning || voiceState.phase == VoiceAssistantPhase.TRANSCRIBING -> XinglanVisualState.WORKING
    else -> XinglanVisualState.STANDBY
}

/**
 * Silky-smooth, zero-layout-jump anthropomorphic glowing orb avatar for 星澜 (Nova).
 * Uses a strictly fixed square Canvas with fluid radial halos and subtle expressive eyes/smile
 * tailored to each state (standby, listening, working/thinking, speaking).
 */
@Composable
fun XinglanOrbAvatar(
    visualState: XinglanVisualState,
    rmsLevel: Float,
    sizeDp: Dp = 26.dp,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val transition = rememberInfiniteTransition(label = "xinglan_orb")
    val breathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathe",
    )
    val orbitDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbit",
    )
    val smoothRms by animateFloatAsState(
        targetValue = if (visualState == XinglanVisualState.LISTENING) rmsLevel.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
        label = "smooth_rms",
    )
    val coreColor by animateColorAsState(
        targetValue = when (visualState) {
            XinglanVisualState.STANDBY -> colors.accentCyan.toComposeColor()
            XinglanVisualState.LISTENING -> colors.danger.toComposeColor()
            XinglanVisualState.WORKING -> colors.accent.toComposeColor()
            XinglanVisualState.SPEAKING -> colors.success.toComposeColor()
        },
        animationSpec = tween(durationMillis = 420),
        label = "core_color",
    )
    val glowSecondary by animateColorAsState(
        targetValue = when (visualState) {
            XinglanVisualState.STANDBY -> colors.aiAccent.toComposeColor()
            XinglanVisualState.LISTENING -> colors.warn.toComposeColor()
            XinglanVisualState.WORKING -> colors.aiAccent.toComposeColor()
            XinglanVisualState.SPEAKING -> colors.accentCyan.toComposeColor()
        },
        animationSpec = tween(durationMillis = 420),
        label = "glow_secondary",
    )

    Canvas(modifier = Modifier.size(sizeDp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = size.minDimension / 2f
        val coreR = maxR * 0.60f

        // 1. Soft breathing outer luminous halo (never shifts layout bounds)
        val haloScale = when (visualState) {
            XinglanVisualState.STANDBY -> 0.84f + breathe * 0.12f
            XinglanVisualState.LISTENING -> 0.86f + breathe * 0.06f + smoothRms * 0.08f
            XinglanVisualState.WORKING -> 0.88f + breathe * 0.10f
            XinglanVisualState.SPEAKING -> 0.86f + breathe * 0.14f
        }.coerceAtMost(1.0f)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    coreColor.copy(alpha = 0.42f),
                    glowSecondary.copy(alpha = 0.16f),
                    colors.surface.toComposeColor(alphaScale = 0f),
                ),
                center = Offset(cx, cy),
                radius = maxR * haloScale,
            ),
            radius = maxR * haloScale,
            center = Offset(cx, cy),
        )

        // 2. Smooth state ring (working: rotating aurora arc; listening/speaking: gentle translucent halo ring)
        when (visualState) {
            XinglanVisualState.WORKING -> {
                val ringR = coreR * 1.24f
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            colors.surface.toComposeColor(alphaScale = 0f),
                            coreColor,
                            glowSecondary,
                            colors.surface.toComposeColor(alphaScale = 0f),
                        ),
                        center = Offset(cx, cy),
                    ),
                    startAngle = orbitDeg,
                    sweepAngle = 210f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = (size.minDimension * 0.08f).coerceAtLeast(1.8f), cap = StrokeCap.Round),
                )
            }
            XinglanVisualState.LISTENING -> {
                val ringR = coreR * (1.16f + smoothRms * 0.18f)
                drawCircle(
                    color = coreColor.copy(alpha = 0.48f),
                    radius = ringR.coerceAtMost(maxR * 0.96f),
                    center = Offset(cx, cy),
                    style = Stroke(width = (size.minDimension * 0.06f).coerceAtLeast(1.4f)),
                )
            }
            XinglanVisualState.SPEAKING -> {
                val ringR = coreR * (1.14f + breathe * 0.16f)
                drawCircle(
                    color = coreColor.copy(alpha = 0.38f + breathe * 0.2f),
                    radius = ringR.coerceAtMost(maxR * 0.96f),
                    center = Offset(cx, cy),
                    style = Stroke(width = (size.minDimension * 0.06f).coerceAtLeast(1.4f)),
                )
            }
            XinglanVisualState.STANDBY -> Unit
        }

        // 3. Soft translucent luminous pearl body
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    colors.fg.toComposeColor(alphaScale = 0.92f),
                    coreColor.copy(alpha = 0.88f),
                    glowSecondary.copy(alpha = 0.78f),
                ),
                center = Offset(cx - coreR * 0.25f, cy - coreR * 0.25f),
                radius = coreR * 1.35f,
            ),
            radius = coreR,
            center = Offset(cx, cy),
        )

        // 4. Cute minimalist anthropomorphic eyes & expression inside the orb
        val eyeColor = colors.bg.toComposeColor(alphaScale = 0.82f)
        val eyeOffsetX = coreR * 0.34f
        val eyeY = cy - coreR * 0.06f
        val eyeR = (coreR * 0.135f).coerceAtLeast(1.3f)

        when (visualState) {
            XinglanVisualState.STANDBY -> {
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx - eyeOffsetX, eyeY))
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx + eyeOffsetX, eyeY))
            }
            XinglanVisualState.LISTENING -> {
                // Bright attentive eyes slightly larger & gently lifted
                val bigEye = eyeR * 1.18f
                drawCircle(color = eyeColor, radius = bigEye, center = Offset(cx - eyeOffsetX, eyeY - coreR * 0.06f))
                drawCircle(color = eyeColor, radius = bigEye, center = Offset(cx + eyeOffsetX, eyeY - coreR * 0.06f))
                drawCircle(color = colors.fg.toComposeColor(alphaScale = 0.9f), radius = bigEye * 0.34f, center = Offset(cx - eyeOffsetX - bigEye * 0.25f, eyeY - coreR * 0.10f))
                drawCircle(color = colors.fg.toComposeColor(alphaScale = 0.9f), radius = bigEye * 0.34f, center = Offset(cx + eyeOffsetX - bigEye * 0.25f, eyeY - coreR * 0.10f))
            }
            XinglanVisualState.WORKING -> {
                // Thoughtful eyes gently shifting left/right
                val glanceX = (breathe - 0.5f) * coreR * 0.18f
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx - eyeOffsetX + glanceX, eyeY - coreR * 0.04f))
                drawCircle(color = eyeColor, radius = eyeR, center = Offset(cx + eyeOffsetX + glanceX, eyeY - coreR * 0.04f))
            }
            XinglanVisualState.SPEAKING -> {
                // Happy crescent eyes + tiny soft smile arc gently breathing while talking
                drawCircle(color = eyeColor, radius = eyeR * 0.95f, center = Offset(cx - eyeOffsetX, eyeY - coreR * 0.08f))
                drawCircle(color = eyeColor, radius = eyeR * 0.95f, center = Offset(cx + eyeOffsetX, eyeY - coreR * 0.08f))
                val smileW = coreR * 0.44f
                val smileH = coreR * (0.18f + breathe * 0.12f)
                drawArc(
                    color = eyeColor,
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(cx - smileW / 2f, cy + coreR * 0.04f),
                    size = Size(smileW, smileH),
                    style = Stroke(width = (coreR * 0.13f).coerceAtLeast(1.2f), cap = StrokeCap.Round),
                )
            }
        }
    }
}

/**
 * Calm, zero-jump spatial voice assistant capsule for the top header bar.
 * Displays ALL星澜 states (standby, listening, transcribing, working/tool, speaking, or soft error)
 * directly inside this single capsule without spawning any secondary status ribbon below the bar.
 */
@Composable
fun SpatialVoiceHeaderPill(
    agentState: AgentCoordinatorUiState,
    voiceState: VoiceAssistantUiState,
    strings: WorkbenchStrings,
    onRequestMicPermission: () -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val visualState = resolveXinglanVisualState(agentState, voiceState)
    val isSoftError = !voiceState.lastError.isNullOrBlank() && visualState == XinglanVisualState.STANDBY
    val activeColor by animateColorAsState(
        targetValue = when {
            isSoftError || voiceState.phase == VoiceAssistantPhase.ERROR -> colors.warn.toComposeColor()
            visualState == XinglanVisualState.LISTENING -> colors.danger.toComposeColor()
            visualState == XinglanVisualState.WORKING -> colors.accent.toComposeColor()
            visualState == XinglanVisualState.SPEAKING -> colors.success.toComposeColor()
            voiceState.phase == VoiceAssistantPhase.WAKE_STANDBY -> colors.accentCyan.toComposeColor()
            else -> colors.accent.toComposeColor()
        },
        animationSpec = tween(durationMillis = 360),
        label = "pill_accent",
    )
    val label = when {
        voiceState.phase == VoiceAssistantPhase.LISTENING -> if (isZh) "星澜 · 聆听中" else "Nova · Listening"
        voiceState.phase == VoiceAssistantPhase.TRANSCRIBING -> if (isZh) "星澜 · 识别中" else "Nova · Hearing"
        agentState.activeToolLabel != null -> agentState.activeToolLabel
        agentState.isRunning -> if (isZh) "星澜 · 思考中" else "Nova · Thinking"
        voiceState.phase == VoiceAssistantPhase.SPEAKING -> if (isZh) "星澜 · 说话中" else "Nova · Speaking"
        isSoftError -> if (isZh) "星澜 · 重试语音" else "Nova · Retry Voice"
        voiceState.phase == VoiceAssistantPhase.WAKE_STANDBY -> if (isZh) "星澜 · 待命" else "Nova · Ready"
        else -> if (isZh) "星澜" else "Nova"
    }
    val isActive = visualState != XinglanVisualState.STANDBY || isSoftError
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardPillDp.dp)
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .widthIn(min = 96.dp, max = 240.dp)
            .spatialInteractiveHover(
                shape = shape,
                enabled = true,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.02f,
            )
            .clip(shape)
            .background(
                if (isActive) activeColor.copy(alpha = 0.22f)
                else colors.surfaceWarm.toComposeColor(alphaScale = 0.80f),
            )
            .border(
                width = if (isActive) 1.15.dp else 0.75.dp,
                color = if (isActive) activeColor.copy(alpha = 0.82f)
                else colors.border.toComposeColor(alphaScale = 0.55f),
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    if (!voiceState.hasMicPermission) {
                        onRequestMicPermission()
                    } else if (agentState.isRunning) {
                        SpatialAgentCoordinator.abortCurrentRun()
                    } else {
                        if (isSoftError) SpatialAgentCoordinator.clearVoiceError()
                        SpatialAgentCoordinator.toggleVoiceCapture()
                    }
                },
            )
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp,
                vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XinglanOrbAvatar(
            visualState = visualState,
            rmsLevel = voiceState.rmsLevel,
            sizeDp = 22.dp,
        )
        Text(
            text = label,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.buttonCompact,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun conciseToolDisplayName(toolName: String, isZh: Boolean): String {
    if (!isZh) return toolName
    return when (toolName) {
        "acp.catalog" -> "能力目录"
        "workspace.get_state" -> "读取工作台"
        "workspace.list_capabilities" -> "空间能力"
        "workspace.undo" -> "撤销操作"
        "web.search" -> "联网搜索"
        "web.fetch" -> "读取网页"
        "workspace.list_files" -> "查看文件"
        "workspace.read_file" -> "读取文件"
        "workspace.write_file" -> "写入文件"
        "workspace.delete_file" -> "删除文件"
        "agent.spawn_subagent" -> "子智能体"
        "mcp.list_servers" -> "MCP 列表"
        "mcp.call_tool" -> "MCP 工具"
        "skills.list" -> "技能列表"
        "skills.load" -> "读取技能"
        "a2a.discover_agents" -> "发现远端 Agent"
        "a2a.send_task" -> "委派远端 Agent"
        "a2a.get_or_cancel_task" -> "远端任务控制"
        "layout.apply_topology" -> "切换布局"
        "layout.set_center_deck" -> "切换主屏"
        "layout.configure_wing" -> "调整翼屏"
        "layout.toggle_overhead_deck" -> "顶置总览"
        "layout.toggle_hybrid_overlay" -> "双联叠加"
        "window.set_open" -> "窗口控制"
        "theme.set_ui_skin" -> "切换主题"
        "environment.switch" -> "切换全景/透视"
        "app.set_language" -> "切换语言"
        "input.configure" -> "交互模式"
        "cinema.control" -> "影院模式"
        "stream.control" -> "串流控制"
        "stream.send_input" -> "键鼠控制"
        else -> toolName
    }
}

/**
 * Clean conversational feed showing ONLY user utterances and星澜's final spoken replies,
 * plus a compact summary of how many / which tools were invoked (hiding raw tool outputs
 * and intermediate LLM prose).
 */
@Composable
fun PiAgentConversationFeed(
    entries: List<AgentChatEntry>,
    isRunning: Boolean,
    activeToolLabel: String?,
    activeTurnTools: List<String>,
    isZh: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val visibleEntries = entries.filter { it.role != AgentMessageRole.TOOL }.takeLast(12)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
    ) {
        visibleEntries.forEach { entry ->
            val tagColor = when {
                entry.isError -> colors.danger.toComposeColor()
                entry.role == AgentMessageRole.USER -> colors.accent.toComposeColor()
                entry.role == AgentMessageRole.A2A_REMOTE -> colors.success.toComposeColor()
                else -> colors.accentCyan.toComposeColor()
            }
            val roleLabel = when (entry.role) {
                AgentMessageRole.USER -> if (isZh) "我" else "You"
                AgentMessageRole.ASSISTANT -> if (isZh) "星澜" else "Nova"
                AgentMessageRole.A2A_REMOTE -> "A2A"
                AgentMessageRole.SYSTEM -> if (isZh) "星澜" else "Nova"
                AgentMessageRole.TOOL -> "ACP"
            }
            val toolSummary = if (entry.toolsUsed.isNotEmpty()) {
                val names = entry.toolsUsed.joinToString(if (isZh) "、" else ", ") {
                    conciseToolDisplayName(it, isZh)
                }
                if (isZh) "调用 ${entry.toolsUsed.size} 个工具：$names"
                else "Used ${entry.toolsUsed.size} tool${if (entry.toolsUsed.size > 1) "s" else ""}: $names"
            } else {
                ""
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp))
                    .background(
                        if (entry.role == AgentMessageRole.USER) colors.accent.toComposeColor(alphaScale = 0.20f)
                        else colors.surface.toComposeColor(alphaScale = 0.74f),
                    )
                    .padding(
                        horizontal = SpatialDesignTokensV2.spacing.bentoGridGapDp.dp,
                        vertical = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = roleLabel,
                        color = tagColor,
                        style = SpatialTypography.badge,
                    )
                    val headerMeta = if (toolSummary.isNotBlank()) toolSummary else entry.meta
                    if (headerMeta.isNotBlank()) {
                        Text(
                            text = headerMeta,
                            color = colors.fg2.toComposeColor(),
                            style = SpatialTypography.badge,
                            modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = entry.text,
                    color = colors.fg.toComposeColor(alphaScale = 0.95f),
                    style = SpatialTypography.body,
                )
            }
        }
        if (isRunning) {
            val statusLine = buildString {
                append(activeToolLabel ?: if (isZh) "星澜正在思考…" else "Nova is thinking…")
                if (activeTurnTools.isNotEmpty()) {
                    val names = activeTurnTools.joinToString(if (isZh) "、" else ", ") {
                        conciseToolDisplayName(it, isZh)
                    }
                    if (isZh) append(" · 已调用 ${activeTurnTools.size} 个工具（$names）")
                    else append(" · ${activeTurnTools.size} tool(s): $names")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp))
                    .background(colors.accent.toComposeColor(alphaScale = 0.16f))
                    .padding(
                        horizontal = SpatialDesignTokensV2.spacing.bentoGridGapDp.dp,
                        vertical = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                XinglanOrbAvatar(
                    visualState = XinglanVisualState.WORKING,
                    rmsLevel = 0f,
                    sizeDp = 18.dp,
                )
                Text(
                    text = statusLine,
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.body,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LlmBaseUrlField(
    value: String,
    onValueChange: (String) -> Unit,
    colors: SpatialColorTokensV2,
    modifier: Modifier = Modifier,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text("Base URL (https://api.openai.com/v1)", color = colors.fg2.toComposeColor()) },
        singleLine = true,
        modifier = modifier,
    )
}

@Composable
private fun LlmModelField(
    value: String,
    onValueChange: (String) -> Unit,
    colors: SpatialColorTokensV2,
    modifier: Modifier = Modifier,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text("Model (gpt-4o-mini / deepseek-chat)", color = colors.fg2.toComposeColor()) },
        singleLine = true,
        modifier = modifier,
    )
}

@Composable
private fun LlmApiKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    colors: SpatialColorTokensV2,
    modifier: Modifier = Modifier,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text("API Key (sk-...)", color = colors.fg2.toComposeColor()) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        modifier = modifier,
    )
}

@Composable
private fun LlmSaveApiButton(
    isZh: Boolean,
    onClick: () -> Unit,
) {
    SpatialGlassButton(
        text = if (isZh) "保存配置" else "Save API",
        variant = GlassButtonVariant.PRIMARY,
        compact = true,
        onClick = onClick,
    )
}

@Composable
private fun LlmTestConnectionButton(
    isZh: Boolean,
    onClick: () -> Unit,
) {
    SpatialGhostIconButton(
        text = if (isZh) "测试连接" else "Test",
        compact = true,
        onClick = onClick,
    )
}

@Composable
private fun A2aHostStatusLine(
    statusText: String,
    running: Boolean,
    colors: SpatialColorTokensV2,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialStatusDot(
            color = if (running) colors.success.toComposeColor() else colors.warn.toComposeColor(),
            sizeDp = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
        )
        Text(
            text = statusText,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
            modifier = Modifier.weight(1f),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun A2aHostActionButtons(
    discovering: Boolean,
    isZh: Boolean,
    onDiscover: () -> Unit,
    onRestart: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SpatialGhostIconButton(
            text = if (discovering) {
                if (isZh) "发现中…" else "Scanning…"
            } else {
                if (isZh) "发现远端 Agent" else "Discover Peers"
            },
            compact = true,
            onClick = onDiscover,
        )
        SpatialGhostIconButton(
            text = if (isZh) "重启节点" else "Restart Node",
            compact = true,
            onClick = onRestart,
        )
    }
}

/**
 * Calm, structured Agent LLM API + Voice Engine + AetherDesk A2A Hub configuration panel
 * housed inside the Settings Drawer so the main spatial cockpit remains uncluttered.
 *
 * Includes the Agent Hub status matrix and HITL approval card pre-wiring
 * ([AgentHubApprovalPanel]). Boundary: T+1 backend enforcement is not delivered
 * ([HitlApprovalSpec.BACKEND_ENFORCED] is `false`), so approvals shown here are UI pre-wiring
 * only and must never be presented as a security closed loop.
 *
 * @param pendingApprovals host-supplied approval requests; empty until a T+1 backend exists.
 * @param onSubmitApproval host approval submit adapter; `null` disables submission (fail-closed).
 */
@Composable
fun AgentAndA2aSettingsSection(
    strings: WorkbenchStrings,
    pendingApprovals: List<AgentHubApprovalRequest> = emptyList(),
    approvalNowUnixMs: Long = System.currentTimeMillis(),
    onSubmitApproval: ((HitlApprovalRequest, HitlApprovalDecision) -> HitlApprovalStatus)? = null,
    approvalSheetState: ApprovalSheetUiState = ApprovalSheetUiState.EMPTY,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val agentState by SpatialAgentCoordinator.state.collectAsState()
    val voiceState by SpatialAgentCoordinator.voiceState.collectAsState()
    val settings = agentState.settings
    val context = LocalContext.current
    val upgradeGate = remember(context) {
        SecurityUpgradeNoticeGate(
            isPending = { AgentRuntimePrefsStore.isSecurityUpgradeNoticePending(context) },
            consume = { AgentRuntimePrefsStore.consumeSecurityUpgradeNotice(context) },
        )
    }
    var showSecurityUpgradeNotice by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(upgradeGate) {
        showSecurityUpgradeNotice = upgradeGate.resolveVisible(showSecurityUpgradeNotice)
    }
    var securityToggleUi by remember { mutableStateOf(SecurityToggleUiState()) }
    fun dispatchSecurityToggle(event: SecurityToggleEvent) {
        val (next, _) = dispatchSecurityToggleEffect(
            state = securityToggleUi,
            event = event,
            updateSettings = { transform -> SpatialAgentCoordinator.updateSettings(transform) },
        )
        securityToggleUi = next
    }

    var baseUrlDraft by remember(settings.llmConfig.baseUrl) { mutableStateOf(settings.llmConfig.baseUrl) }
    var apiKeyDraft by remember(settings.llmConfig.apiKey) { mutableStateOf(settings.llmConfig.apiKey) }
    var modelDraft by remember(settings.llmConfig.model) { mutableStateOf(settings.llmConfig.model) }
    var voiceBaseDraft by remember(settings.voiceApiBaseUrl) { mutableStateOf(settings.voiceApiBaseUrl) }
    var voiceApiKeyDraft by remember(settings.voiceApiKey) { mutableStateOf(settings.voiceApiKey) }
    var sttModelDraft by remember(settings.sttModel) { mutableStateOf(settings.sttModel) }
    var wakeWordsDraft by remember(settings.wakeWords) { mutableStateOf(settings.wakeWords) }
    var mcpServersDraft by remember(settings.mcpServersSpec) { mutableStateOf(settings.mcpServersSpec) }
    var remoteTaskPrompt by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapDp.dp),
    ) {
        if (showSecurityUpgradeNotice) {
            SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isZh) "安全升级提示（仅显示一次）" else "Security Upgrade Notice (shown once)",
                    color = colors.warn.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                )
                Text(
                    text = if (isZh) {
                        "为防误用，升级后「向 AetherDesk A2A Hub 注册本机智能体」与「允许智能体操控串流、MCP 与远端 Agent」已默认关闭（fail-closed）。如确需使用，请在下方设置中逐项显式开启并二次确认，自行承担远程访问与操控风险。"
                    } else {
                        "To prevent accidental exposure, \"Register Built-in Agent to A2A Hub\" and \"Allow Remote Stream, MCP & A2A Control\" are off by default after the upgrade (fail-closed). If needed, explicitly enable each toggle below and confirm the risk yourself."
                    },
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.body,
                )
                SpatialGhostIconButton(
                    text = if (isZh) "我知道了" else "Got it",
                    compact = true,
                    onClick = {
                        upgradeGate.acknowledge()
                        showSecurityUpgradeNotice = false
                    },
                )
            }
        }

        // 1. Built-in Pi-Core LLM API Configuration
        SpatialSectionHeader(if (isZh) "星澜（Nova）· 大模型 API 与思考强度" else "Nova · LLM API & Reasoning Effort")
        val providers = LlmProviderKind.entries
        SpatialSegmentedControl(
            options = listOf("OpenAI 兼容", "Anthropic", "Gemini"),
            selectedIndex = providers.indexOf(settings.llmConfig.provider).coerceAtLeast(0),
            compact = true,
            onSelect = { idx ->
                val p = providers[idx]
                baseUrlDraft = p.defaultBaseUrl
                modelDraft = p.defaultModel
                SpatialAgentCoordinator.updateSettings { cur ->
                    cur.copy(
                        llmConfig = cur.llmConfig.copy(
                            provider = p,
                            baseUrl = p.defaultBaseUrl,
                            model = p.defaultModel,
                        ),
                    )
                }
            },
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactLlmFields = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT
            if (compactLlmFields) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LlmBaseUrlField(
                        value = baseUrlDraft,
                        onValueChange = { baseUrlDraft = it },
                        colors = colors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LlmModelField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        colors = colors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LlmBaseUrlField(
                        value = baseUrlDraft,
                        onValueChange = { baseUrlDraft = it },
                        colors = colors,
                        modifier = Modifier.weight(1.25f),
                    )
                    LlmModelField(
                        value = modelDraft,
                        onValueChange = { modelDraft = it },
                        colors = colors,
                        modifier = Modifier.weight(0.95f),
                    )
                }
            }
        }
        val saveLlmConfig: () -> Unit = {
            SpatialAgentCoordinator.updateSettings { cur ->
                cur.copy(
                    llmConfig = cur.llmConfig.copy(
                        baseUrl = baseUrlDraft.trim(),
                        apiKey = apiKeyDraft.trim(),
                        model = modelDraft.trim(),
                    ),
                    voiceApiBaseUrl = voiceBaseDraft.trim(),
                    voiceApiKey = voiceApiKeyDraft.trim(),
                    sttModel = sttModelDraft.trim().ifBlank { "qwen3-asr-1.7b" },
                    wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS },
                    mcpServersSpec = mcpServersDraft.trim(),
                )
            }
        }
        val runLlmConnectionTest: () -> Unit = {
            saveLlmConfig()
            SpatialAgentCoordinator.testLlmConnection()
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactLlmFields = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT
            if (compactLlmFields) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LlmApiKeyField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        colors = colors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LlmSaveApiButton(isZh = isZh, onClick = saveLlmConfig)
                        LlmTestConnectionButton(isZh = isZh, onClick = runLlmConnectionTest)
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LlmApiKeyField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        colors = colors,
                        modifier = Modifier.weight(1f),
                    )
                    LlmSaveApiButton(isZh = isZh, onClick = saveLlmConfig)
                    LlmTestConnectionButton(isZh = isZh, onClick = runLlmConnectionTest)
                }
            }
        }
        val efforts = LlmReasoningEffort.entries
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactReasoningRow = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT
            val effortOptions = if (isZh) listOf("关闭", "低", "中", "高") else listOf("Off", "Low", "Medium", "High")
            val effortSelectedIndex = efforts.indexOf(settings.llmConfig.reasoningEffort).coerceAtLeast(0)
            val onSelectEffort: (Int) -> Unit = { idx ->
                val chosen = efforts[idx]
                SpatialAgentCoordinator.updateSettings { cur ->
                    cur.copy(llmConfig = cur.llmConfig.copy(reasoningEffort = chosen))
                }
            }
            if (compactReasoningRow) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (isZh) "思考强度" else "Reasoning Effort",
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    SpatialSegmentedControl(
                        options = effortOptions,
                        selectedIndex = effortSelectedIndex,
                        compact = true,
                        onSelect = onSelectEffort,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isZh) "思考强度" else "Reasoning Effort",
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    SpatialSegmentedControl(
                        options = effortOptions,
                        selectedIndex = effortSelectedIndex,
                        compact = true,
                        onSelect = onSelectEffort,
                    )
                }
            }
        }
        if (agentState.llmTunnelStatus.isNotBlank()) {
            Text(
                text = agentState.llmTunnelStatus,
                color = if (agentState.llmTunnelActive) colors.success.toComposeColor() else colors.warn.toComposeColor(),
                style = SpatialTypography.badge,
            )
        }
        agentState.lastTestStatus?.let { status ->
            Text(
                text = status,
                color = if (status.startsWith("OK")) colors.success.toComposeColor() else colors.warn.toComposeColor(),
                style = SpatialTypography.meta,
            )
        }

        // 2. Spatial Voice STT/TTS Engine & Wake-Word Standby Settings
        SpatialSectionHeader(if (isZh) "星澜语音引擎与口令唤醒" else "Nova Voice Engine & Wake-Word")
        SpatialToggleRow(
            title = if (isZh) "免触控口令唤醒（持续待命）" else "Hands-Free Wake-Word Standby",
            subtitle = if (isZh) {
                val activeLabel = when {
                    !settings.wakeWordEnabled -> "已关闭"
                    voiceState.phase == VoiceAssistantPhase.WAKE_STANDBY -> "待命聆听中"
                    else -> "已开启"
                }
                "$activeLabel · 直接说「星澜同学」或「星澜同学，切到巨幕影院」"
            } else {
                val activeLabel = if (settings.wakeWordEnabled) "Active" else "Off"
                "$activeLabel · Say '星澜同学' or 'Hey Nova, switch to cinema'"
            },
            checked = settings.wakeWordEnabled,
            onToggle = {
                SpatialAgentCoordinator.updateSettings {
                    it.copy(
                        wakeWordEnabled = !it.wakeWordEnabled,
                        wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS },
                    )
                }
            },
        )
        if (settings.wakeWordEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = wakeWordsDraft,
                    onValueChange = { wakeWordsDraft = it },
                    placeholder = {
                        Text(
                            if (isZh) "唤醒口令（逗号分隔，如：星澜同学,你好星澜,hey nova）" else "Wake phrases (comma-separated)",
                            color = colors.fg2.toComposeColor(),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SpatialGhostIconButton(
                    text = if (isZh) "应用口令" else "Apply",
                    compact = true,
                    onClick = {
                        SpatialAgentCoordinator.updateSettings {
                            it.copy(wakeWords = wakeWordsDraft.trim().ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS })
                        }
                    },
                )
            }
        }
        val voiceModes = VoiceEngineMode.entries
        SpatialSegmentedControl(
            options = if (isZh) {
                listOf("Windows 语音桥（默认）", "片上离线", "系统引擎")
            } else {
                listOf("Windows Bridge (Default)", "On-Device", "System")
            },
            selectedIndex = voiceModes.indexOf(settings.voiceEngineMode).coerceAtLeast(0),
            compact = true,
            onSelect = { idx ->
                SpatialAgentCoordinator.updateSettings { it.copy(voiceEngineMode = voiceModes[idx]) }
            },
        )
        if (settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED) {
            val speakerIds = listOf("lively", "sweet", "soft")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isZh) "星澜内置声线（离线）" else "Nova Built-In Voice",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                SpatialSegmentedControl(
                    options = if (isZh) listOf("元气少女", "清甜灵动", "温柔软萌") else listOf("Lively", "Sweet", "Soft"),
                    selectedIndex = speakerIds.indexOf(settings.ttsVoice.lowercase()).let { if (it >= 0) it else 0 },
                    compact = true,
                    onSelect = { idx ->
                        SpatialAgentCoordinator.updateSettings { it.copy(ttsVoice = speakerIds[idx]) }
                    },
                )
            }
        }
        SpatialToggleRow(
            title = if (isZh) "星澜语音播报与随时打断（半全双工）" else "Spoken TTS & Duplex Barge-In",
            subtitle = if (isZh) {
                val engineLabel = when (settings.voiceEngineMode) {
                    VoiceEngineMode.OPENAI_API -> "Windows 语音桥（Qwen3-ASR + Qwen3-TTS · 硬件 AEC）"
                    VoiceEngineMode.ON_DEVICE_EMBEDDED -> voiceState.onDeviceVoiceStatus.ifBlank { "片上离线引擎" }
                    VoiceEngineMode.SYSTEM_QUALCOMM -> "系统语音引擎"
                }
                "$engineLabel · 麦克风=${if (voiceState.hasMicPermission) "已授权" else "未授权"} · 说话中可直接插话打断"
            } else {
                "${settings.voiceEngineMode.wireId} · Mic=${voiceState.hasMicPermission} · Duplex barge-in active"
            },
            checked = settings.ttsReplyEnabled,
            onToggle = {
                SpatialAgentCoordinator.updateSettings { it.copy(ttsReplyEnabled = !it.ttsReplyEnabled) }
            },
        )
        if (settings.voiceEngineMode == VoiceEngineMode.OPENAI_API) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextField(
                    value = voiceBaseDraft,
                    onValueChange = { voiceBaseDraft = it },
                    placeholder = { Text(if (isZh) "语音 API Base URL（留空复用 OpenAI）" else "Voice API Base URL (blank = OpenAI)", color = colors.fg2.toComposeColor()) },
                    singleLine = true,
                    modifier = Modifier.weight(1.1f),
                )
                TextField(
                    value = voiceApiKeyDraft,
                    onValueChange = { voiceApiKeyDraft = it },
                    placeholder = { Text(if (isZh) "语音 API Key（留空仅复用 OpenAI Key）" else "Voice API Key", color = colors.fg2.toComposeColor()) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1.0f),
                )
                TextField(
                    value = sttModelDraft,
                    onValueChange = { sttModelDraft = it },
                    placeholder = { Text("qwen3-asr-1.7b", color = colors.fg2.toComposeColor()) },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f),
                )
                SpatialGhostIconButton(
                    text = if (isZh) "保存语音" else "Save",
                    compact = true,
                    onClick = {
                        SpatialAgentCoordinator.updateSettings {
                            it.copy(
                                voiceApiBaseUrl = voiceBaseDraft.trim(),
                                voiceApiKey = voiceApiKeyDraft.trim(),
                                sttModel = sttModelDraft.trim().ifBlank { "qwen3-asr-1.7b" },
                            )
                        }
                    },
                )
            }
        }

        // 3. AetherDesk A2A Hub Bidirectional Registration & Remote Agents
        SpatialSectionHeader(if (isZh) "AetherDesk A2A Hub · 双向注册与跨设备编排" else "AetherDesk A2A Hub · Bidirectional Mesh")
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactA2aHeader = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT
                if (compactA2aHeader) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        A2aHostStatusLine(
                            statusText = agentState.a2aHostStatus,
                            running = agentState.a2aHostRunning,
                            colors = colors,
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                        )
                        A2aHostActionButtons(
                            discovering = agentState.discoveringRemote,
                            isZh = isZh,
                            onDiscover = { SpatialAgentCoordinator.triggerRemoteDiscovery() },
                            onRestart = { SpatialAgentCoordinator.restartA2aHost() },
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        A2aHostStatusLine(
                            statusText = agentState.a2aHostStatus,
                            running = agentState.a2aHostRunning,
                            colors = colors,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                        )
                        A2aHostActionButtons(
                            discovering = agentState.discoveringRemote,
                            isZh = isZh,
                            onDiscover = { SpatialAgentCoordinator.triggerRemoteDiscovery() },
                            onRestart = { SpatialAgentCoordinator.restartA2aHost() },
                        )
                    }
                }
            }
            if (agentState.a2aEndpointId.isNotBlank()) {
                Text(
                    text = "Pico A2A ID: ${agentState.a2aEndpointId.take(14)}…${agentState.a2aEndpointId.takeLast(8)}  ·  Agent: ${settings.a2aAgentId}",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            if (agentState.a2aLocalAddrs.isNotEmpty()) {
                Text(
                    text = "QUIC: ${agentState.a2aLocalAddrs.take(2).joinToString(" · ")}",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.badge,
                )
            }
            SpatialToggleRow(
                title = if (isZh) "向 AetherDesk A2A Hub 注册本机智能体" else "Register Built-in Agent to A2A Hub",
                subtitle = if (isZh) "授权 PC 可自动发现 Pico-Spatial-Workbench:${settings.a2aAgentId} 并经 E2EE QUIC 调用" else "Allows paired PC AetherDesk Hub to discover & invoke this headset agent over QUIC",
                checked = settings.a2aHostEnabled,
                onToggle = {
                    dispatchSecurityToggle(
                        SecurityToggleEvent.ToggleRequested(
                            kind = SecurityToggleKind.A2A_HOST,
                            currentlyEnabled = settings.a2aHostEnabled,
                        ),
                    )
                },
            )
            SpatialToggleRow(
                title = if (isZh) "允许智能体操控串流、MCP 与远端 Agent" else "Allow Remote Stream, MCP & A2A Control",
                subtitle = if (isZh) {
                    "开启后允许调用 stream.send_input、mcp.call_tool 与 a2a.send_task。此开关仅为本机 UI/工具入口策略，不是服务端安全边界。"
                } else {
                    "Enables REMOTE_CONTROL tools (PC input, MCP calls, and remote A2A delegation). This is a local UI/tool ingress policy, not a server-side security boundary."
                },
                checked = settings.allowRemoteControl,
                onToggle = {
                    dispatchSecurityToggle(
                        SecurityToggleEvent.ToggleRequested(
                            kind = SecurityToggleKind.ALLOW_REMOTE_CONTROL,
                            currentlyEnabled = settings.allowRemoteControl,
                        ),
                    )
                },
            )
            securityToggleUi.pending?.let { pendingKind ->
                val enablingA2aHub = pendingKind == SecurityToggleKind.A2A_HOST
                SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (enablingA2aHub) {
                            if (isZh) "确认开启 A2A Hub 注册？（二次确认）" else "Enable A2A Hub registration? (confirm)"
                        } else {
                            if (isZh) "确认允许远程操控？（二次确认）" else "Allow remote control? (confirm)"
                        },
                        color = colors.warn.toComposeColor(),
                        style = SpatialTypography.cardTitle,
                    )
                    Text(
                        text = if (enablingA2aHub) {
                            if (isZh) {
                                "开启后，已配对主机或远端 Agent 可能自动发现并调用本机智能体，存在远程访问风险。关闭会立即生效。"
                            } else {
                                "Once enabled, paired hosts or remote agents may discover and invoke this device's agent, creating remote access risk. Turning it off takes effect immediately."
                            }
                        } else {
                            if (isZh) {
                                "开启后允许本机工具执行串流输入注入、MCP 调用与远端 A2A 委派，存在远程操控风险。关闭会立即生效。"
                            } else {
                                "Once enabled, tools may inject stream input, call MCP servers and delegate to remote A2A peers, creating remote control risk. Turning it off takes effect immediately."
                            }
                        },
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpatialGlassButton(
                            text = if (isZh) "取消" else "Cancel",
                            variant = GlassButtonVariant.SECONDARY,
                            compact = true,
                            onClick = {
                                dispatchSecurityToggle(SecurityToggleEvent.Cancel)
                            },
                        )
                        SpatialGlassButton(
                            text = if (isZh) "我已了解风险，确认开启" else "I understand the risk, enable",
                            variant = GlassButtonVariant.PRIMARY,
                            compact = true,
                            onClick = {
                                dispatchSecurityToggle(SecurityToggleEvent.ConfirmEnable)
                            },
                        )
                    }
                }
            }
            Text(
                text = if (isZh) {
                    "${HitlApprovalSpec.BOUNDARY_NOTICE_ZH}。本机 Kotlin PEP 的原始审批浮层（SpatialApprovalSheet）已接线，但 Rust Gateway 尚未强制拦截；不得宣称安全闭环，也不能视为服务端安全边界。"
                } else {
                    "${HitlApprovalSpec.BOUNDARY_NOTICE_EN}. The local Kotlin PEP now ships the native SpatialApprovalSheet, but the Rust Gateway does not enforce approvals yet; never claim a security closed loop and do not treat this as a server-side security boundary."
                },
                color = colors.warn.toComposeColor(),
                style = SpatialTypography.badge,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = mcpServersDraft,
                    onValueChange = { mcpServersDraft = it },
                    placeholder = {
                        Text(
                            if (isZh) "MCP 服务地址（如 notes=http://127.0.0.1:8931/mcp，逗号分隔）" else "MCP Servers (e.g. notes=http://127.0.0.1:8931/mcp)",
                            color = colors.fg2.toComposeColor(),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SpatialGhostIconButton(
                    text = if (isZh) "保存 MCP" else "Save MCP",
                    compact = true,
                    onClick = {
                        SpatialAgentCoordinator.updateSettings {
                            it.copy(mcpServersSpec = mcpServersDraft.trim())
                        }
                    },
                )
            }

            if (agentState.discoveringRemote) {
                SpatialLoadingPill(
                    label = if (isZh) "正在发现远端 Agent…" else "Discovering remote agents…",
                )
            }
            if (agentState.remoteDiscoveryError != null) {
                val discoveryMessage = when (agentState.remoteDiscoveryError) {
                    "NO_CONTEXT" -> if (isZh) "发现失败：应用上下文尚未就绪。" else "Discovery failed: app context is not ready."
                    "SDK_UNAVAILABLE" -> if (isZh) "发现失败：AetherDesk SDK 不可用。" else "Discovery failed: AetherDesk SDK is unavailable."
                    "NO_PAIRED_HOST" -> if (isZh) "发现失败：尚未配对 AetherDesk 主机，请先完成配对。" else "Discovery failed: no paired AetherDesk host. Pair a host first."
                    "A2A_DISCOVERY_FAILED" -> if (isZh) "发现失败：远端 Agent 目录不可用。" else "Discovery failed: remote agent catalog is unavailable."
                    else -> if (isZh) {
                        "发现失败：${agentState.remoteDiscoveryError}"
                    } else {
                        "Discovery failed: ${agentState.remoteDiscoveryError}"
                    }
                }
                Text(
                    text = discoveryMessage,
                    color = colors.danger.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            } else if (agentState.remoteDiscoveryCompleted && agentState.remoteAgents.isEmpty() && !agentState.discoveringRemote) {
                Text(
                    text = if (isZh) "未发现可用远端 Agent。" else "No remote agents were found.",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            if (agentState.remoteAgents.isNotEmpty()) {
                Text(
                    text = if (isZh) "已发现的远端 Agent（${agentState.remoteAgents.size}）" else "Discovered Remote Agents (${agentState.remoteAgents.size})",
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                agentState.remoteAgents.forEach { ra ->
                    val selected = agentState.selectedRemoteAgentId == ra.agentId &&
                        agentState.selectedRemotePeerId == ra.peerId
                    val agentDescription = ra.description.trim().takeIf { it.isNotEmpty() }
                    SpatialGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        accentOverride = if (selected) colors.accent.toComposeColor() else null,
                        onClick = { SpatialAgentCoordinator.selectRemoteAgent(ra.agentId, ra.peerId) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${ra.peerName}:${ra.agentId} (${ra.name})",
                                    color = colors.fg.toComposeColor(),
                                    style = SpatialTypography.buttonCompact,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${ra.adapter} · ${ra.skills.joinToString(", ")}",
                                    color = colors.fg2.toComposeColor(),
                                    style = SpatialTypography.badge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (agentDescription != null) {
                                    Text(
                                        text = agentDescription,
                                        color = colors.fg2.toComposeColor(),
                                        style = SpatialTypography.meta,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            SpatialStatusTag(
                                text = if (ra.available) "Ready" else "Offline",
                                accent = if (ra.available) colors.success.toComposeColor() else colors.warn.toComposeColor(),
                            )
                        }
                    }
                }
            }
            val selectedRemote = agentState.remoteAgents.firstOrNull {
                it.agentId == agentState.selectedRemoteAgentId && it.peerId == agentState.selectedRemotePeerId
            }
            if (selectedRemote != null) {
                Text(
                    text = if (isZh) {
                        "向 ${selectedRemote.peerName}:${selectedRemote.agentId} 发送任务"
                    } else {
                        "Send task to ${selectedRemote.peerName}:${selectedRemote.agentId}"
                    },
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextField(
                        value = remoteTaskPrompt,
                        onValueChange = { remoteTaskPrompt = it },
                        placeholder = {
                            Text(
                                if (isZh) "输入要交给远端 Agent 的任务…" else "Describe the task for the remote agent…",
                                color = colors.fg2.toComposeColor(),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    SpatialGlassButton(
                        text = if (isZh) "发送任务" else "Send Task",
                        variant = GlassButtonVariant.PRIMARY,
                        compact = true,
                        enabled = settings.allowRemoteControl && remoteTaskPrompt.isNotBlank() && !agentState.remoteTaskRunning,
                        loading = agentState.remoteTaskRunning,
                        tooltipText = if (!settings.allowRemoteControl) {
                            if (isZh) "本机远端控制入口策略已关闭" else "Local remote-control ingress policy is off"
                        } else {
                            null
                        },
                        onClick = {
                            val prompt = remoteTaskPrompt.trim()
                            if (prompt.isNotEmpty()) {
                                val sent = SpatialAgentCoordinator.sendRemoteTaskFromHub(
                                    agentId = selectedRemote.agentId,
                                    peerRef = selectedRemote.peerId,
                                    prompt = prompt,
                                )
                                if (sent) {
                                    remoteTaskPrompt = ""
                                }
                            }
                        },
                    )
                }
                if (!settings.allowRemoteControl) {
                    Text(
                        text = if (isZh) {
                            "远端任务已禁用：请先开启上方的“允许智能体操控串流、MCP 与远端 Agent”。该开关只是本机 UI/工具入口策略，不是服务端安全边界。"
                        } else {
                            "Remote tasks are disabled: enable 'Allow Remote Stream, MCP & A2A Control' above. This switch is only a local UI/tool ingress policy, not a server-side security boundary."
                        },
                        color = colors.warn.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                }
                if (agentState.remoteTaskRunning) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpatialSpinner(sizeDp = 14.dp)
                        Text(
                            text = if (isZh) "远端 Agent 正在执行任务…" else "Remote agent is running the task…",
                            color = colors.fg2.toComposeColor(),
                            style = SpatialTypography.meta,
                        )
                    }
                }
                agentState.remoteTaskError?.let { rawError ->
                    val errorText = when (rawError) {
                        "REMOTE_CONTROL_DISABLED" -> if (isZh) {
                            "本机远端控制入口策略已关闭，任务未发送。"
                        } else {
                            "Local remote-control ingress policy is disabled; the task was not sent."
                        }
                        "NO_CONTEXT" -> if (isZh) "任务失败：应用上下文尚未就绪。" else "Task failed: app context is not ready."
                        "SDK_UNAVAILABLE" -> if (isZh) "任务失败：AetherDesk SDK 不可用。" else "Task failed: AetherDesk SDK is unavailable."
                        else -> if (isZh) "任务失败：$rawError" else "Task failed: $rawError"
                    }
                    Text(
                        text = errorText,
                        color = colors.danger.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                }
                agentState.remoteTaskReply?.let { reply ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.cardSmDp.dp))
                            .background(colors.accent.toComposeColor(alphaScale = 0.16f))
                            .padding(
                                horizontal = SpatialDesignTokensV2.spacing.bentoGridGapDp.dp,
                                vertical = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp),
                    ) {
                        Text(
                            text = "A2A · ${agentState.remoteTaskAgentId ?: selectedRemote.agentId} · ${AgentHubStateMatrix.a2aLabel(agentState.remoteTaskState, isZh)}",
                            color = colors.success.toComposeColor(),
                            style = SpatialTypography.badge,
                        )
                        Text(
                            text = reply,
                            color = colors.fg.toComposeColor(alphaScale = 0.95f),
                            style = SpatialTypography.body,
                        )
                    }
                }
            }
        }

        // 4. Agent Hub · status matrix + HITL approval pre-wiring
        SpatialSectionHeader(
            if (isZh) {
                "Agent Hub · 状态矩阵与 HITL 审批（UI 预接线）"
            } else {
                "Agent Hub · Status Matrix & HITL Approval (UI Pre-Wiring)"
            },
        )
        val agentStatus = AgentHubStateMatrix.resolveAgentStatus(
            agentState = agentState,
            voiceState = voiceState,
            pendingApprovalCount = pendingApprovals.count { it.status == HitlApprovalStatus.PENDING },
        )
        SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AgentHubStateTag(
                    text = AgentHubStateMatrix.agentLabel(agentStatus, isZh),
                    iconName = agentStatus.iconName,
                    colorRole = agentStatus.colorRole,
                )
                Text(
                    text = AgentHubStateMatrix.agentDescription(agentStatus, isZh),
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            val taskState = agentState.remoteTaskState
            val showTaskState = agentState.remoteTaskRunning ||
                taskState != A2aTaskState.UNKNOWN ||
                agentState.remoteTaskError != null ||
                agentState.remoteTaskReply != null
            if (showTaskState) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AgentHubStateTag(
                        text = "A2A · ${AgentHubStateMatrix.a2aLabel(taskState, isZh)}",
                        iconName = AgentHubStateMatrix.a2aIconName(taskState),
                        colorRole = AgentHubStateMatrix.a2aColorRole(taskState),
                    )
                    AgentHubStateMatrix.a2aRecoveryHint(taskState, isZh)?.let { hint ->
                        Text(
                            text = hint,
                            color = colors.fg2.toComposeColor(),
                            style = SpatialTypography.meta,
                        )
                    }
                }
            }
            Text(
                text = if (isZh) {
                    "${HitlApprovalSpec.BOUNDARY_NOTICE_ZH} · 不得宣称安全闭环；仅本机 UI/工具入口预接线。"
                } else {
                    "${HitlApprovalSpec.BOUNDARY_NOTICE_EN} · Never claim a security closed loop; this is local UI/tool ingress pre-wiring only."
                },
                color = colors.warn.toComposeColor(),
                style = SpatialTypography.badge,
            )
        }
        AgentHubApprovalPanel(
            requests = pendingApprovals,
            isZh = isZh,
            nowUnixMs = approvalNowUnixMs,
            onSubmit = onSubmitApproval,
        )
        AgentHubLocalTasksSection(
            strings = strings,
            approvalSheetState = approvalSheetState,
            nowUnixMs = approvalNowUnixMs,
        )
    }
}

private const val APPROVAL_HOST_POLL_MS = 100L
private const val APPROVAL_HOST_IDLE_POLL_MS = 1_000L
private const val APPROVAL_NOTICE_DURATION_MS = 4_000L

/**
 * Drives the real [ApprovalBroker]-backed [SpatialApprovalController] off the main thread
 * ([Dispatchers.IO]) and exposes the trusted approval sheet state to the top-most HomePage
 * augment layer. Polling is event/activity driven instead of unconditional 10 Hz:
 * pending entries poll fast for the 800 ms guard and countdown, an active local turn or A2A host
 * uses a slow discovery poll, and a fully idle HUD makes zero broker calls until state changes.
 * Approval and denial callbacks are physical UI button paths only; voice utterances never reach
 * this controller.
 */
@Composable
internal fun rememberSpatialApprovalHost(language: ResolvedLanguage): SpatialApprovalHostState {
    val latestLanguage by rememberUpdatedState(language)
    var sheetState by remember { mutableStateOf(ApprovalSheetUiState.EMPTY) }
    var noticeKind by remember { mutableStateOf<ApprovalSheetNoticeKind?>(null) }
    var decisionInFlight by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val runtime = remember {
        SpatialApprovalHostRuntime(
            controllerProvider = { SpatialAgentCoordinator.approvalSheetController() },
            ioDispatcher = Dispatchers.IO,
        )
    }
    val wakeSignals = remember {
        SpatialAgentCoordinator.state.drop(1).map { Unit }
    }
    val isAgentActive: () -> Boolean = {
        val agentState = SpatialAgentCoordinator.state.value
        agentState.isRunning || agentState.a2aHostRunning
    }

    fun publishNotice(kind: ApprovalSheetNoticeKind) {
        noticeKind = kind
        if (shouldAnnounceApprovalOutcome(kind)) {
            SpatialAgentCoordinator.announceApprovalOutcome(kind, latestLanguage)
        }
    }

    LaunchedEffect(runtime) {
        runApprovalHostLoop(
            runtime = runtime,
            wakeSignals = wakeSignals,
            isAgentActive = isAgentActive,
            pollIntervalMs = APPROVAL_HOST_POLL_MS,
            idlePollIntervalMs = APPROVAL_HOST_IDLE_POLL_MS,
            onTick = { tick ->
                sheetState = tick.state
                if (tick.expired.isNotEmpty()) {
                    publishNotice(ApprovalSheetNoticeKind.EXPIRED)
                }
            },
        )
    }

    LaunchedEffect(noticeKind) {
        val kind = noticeKind ?: return@LaunchedEffect
        delay(APPROVAL_NOTICE_DURATION_MS)
        if (noticeKind == kind) {
            noticeKind = null
        }
    }

    val onApprove: () -> Unit = {
        if (!decisionInFlight) {
            decisionInFlight = true
            scope.launch {
                try {
                    val outcome = runtime.approve()
                    sheetState = outcome.tick.state
                    approvalDecisionNoticeKind(outcome.result, outcome.tick)?.let(::publishNotice)
                } finally {
                    decisionInFlight = false
                }
            }
        }
    }
    val onDeny: () -> Unit = {
        if (!decisionInFlight) {
            decisionInFlight = true
            scope.launch {
                try {
                    val outcome = runtime.deny()
                    sheetState = outcome.tick.state
                    approvalDecisionNoticeKind(outcome.result, outcome.tick)?.let(::publishNotice)
                } finally {
                    decisionInFlight = false
                }
            }
        }
    }

    return SpatialApprovalHostState(
        sheetState = sheetState,
        noticeKind = noticeKind,
        onApprove = onApprove,
        onDeny = onDeny,
    )
}

/**
 * Shows the one-time fail-closed security upgrade notice at most once per migrated install.
 * Presenting the notice only marks it visible; [consume] is deferred until [acknowledge] (user
 * confirmation), so an unconfirmed notice stays pending for the next visit. [resolveVisible]
 * preserves an already-visible notice across recomposition / configuration recreation.
 */
class SecurityUpgradeNoticeGate(
    private val isPending: () -> Boolean,
    private val consume: () -> Unit,
) {
    private var presented = false
    private var acknowledged = false

    fun shouldPresentOnLoad(): Boolean {
        if (presented || acknowledged) return false
        if (!isPending()) return false
        presented = true
        return true
    }

    fun resolveVisible(savedVisible: Boolean): Boolean {
        if (acknowledged) return false
        if (savedVisible) {
            presented = true
            return true
        }
        return shouldPresentOnLoad()
    }

    fun acknowledge(): Boolean {
        if (acknowledged) return false
        if (!presented && !isPending()) return false
        acknowledged = true
        presented = true
        consume()
        return true
    }
}

/**
 * Reduces a security-toggle event and wires decision effects into [updateSettings]. The pure
 * helper keeps the Compose wiring testable on the JVM without an Android runtime.
 */
internal fun dispatchSecurityToggleEffect(
    state: SecurityToggleUiState,
    event: SecurityToggleEvent,
    updateSettings: ((AgentRuntimeSettings) -> AgentRuntimeSettings) -> Unit,
): Pair<SecurityToggleUiState, SecurityToggleEffect?> {
    val (next, effect) = SecurityToggleSpec.reduce(state, event)
    if (effect is SecurityToggleEffect.DisableNow || effect is SecurityToggleEffect.EnableNow) {
        updateSettings { current ->
            SecurityToggleSpec.apply(current, effect)
        }
    }
    return next to effect
}

enum class SecurityToggleKind {
    A2A_HOST,
    ALLOW_REMOTE_CONTROL,
}

data class SecurityToggleUiState(
    val pending: SecurityToggleKind? = null,
)

sealed interface SecurityToggleEvent {
    data class ToggleRequested(
        val kind: SecurityToggleKind,
        val currentlyEnabled: Boolean,
    ) : SecurityToggleEvent

    object ConfirmEnable : SecurityToggleEvent

    object Cancel : SecurityToggleEvent
}

sealed interface SecurityToggleEffect {
    data class DisableNow(val kind: SecurityToggleKind) : SecurityToggleEffect
    data class EnableNow(val kind: SecurityToggleKind) : SecurityToggleEffect
    data class ShowConfirmation(val kind: SecurityToggleKind) : SecurityToggleEffect
    object DismissConfirmation : SecurityToggleEffect
}

/**
 * Pure reducer for the Settings security toggles:
 * - Default-off toggles are never enabled by a single tap; enabling emits [ShowConfirmation] and
 *   only a subsequent [SecurityToggleEvent.ConfirmEnable] emits [EnableNow].
 * - Disabling an enabled toggle takes effect immediately with no confirmation step.
 */
object SecurityToggleSpec {
    fun reduce(
        state: SecurityToggleUiState,
        event: SecurityToggleEvent,
    ): Pair<SecurityToggleUiState, SecurityToggleEffect?> = when (event) {
        is SecurityToggleEvent.ToggleRequested ->
            if (event.currentlyEnabled) {
                SecurityToggleUiState(pending = null) to SecurityToggleEffect.DisableNow(event.kind)
            } else {
                SecurityToggleUiState(pending = event.kind) to SecurityToggleEffect.ShowConfirmation(event.kind)
            }
        SecurityToggleEvent.ConfirmEnable -> {
            val kind = state.pending
            if (kind == null) {
                SecurityToggleUiState() to null
            } else {
                SecurityToggleUiState() to SecurityToggleEffect.EnableNow(kind)
            }
        }
        SecurityToggleEvent.Cancel -> SecurityToggleUiState() to SecurityToggleEffect.DismissConfirmation
    }

    fun apply(
        settings: AgentRuntimeSettings,
        effect: SecurityToggleEffect,
    ): AgentRuntimeSettings = when (effect) {
        is SecurityToggleEffect.DisableNow -> when (effect.kind) {
            SecurityToggleKind.A2A_HOST -> settings.copy(a2aHostEnabled = false)
            SecurityToggleKind.ALLOW_REMOTE_CONTROL -> settings.copy(allowRemoteControl = false)
        }
        is SecurityToggleEffect.EnableNow -> when (effect.kind) {
            SecurityToggleKind.A2A_HOST -> settings.copy(a2aHostEnabled = true)
            SecurityToggleKind.ALLOW_REMOTE_CONTROL -> settings.copy(allowRemoteControl = true)
        }
        is SecurityToggleEffect.ShowConfirmation,
        SecurityToggleEffect.DismissConfirmation -> settings
    }
}
