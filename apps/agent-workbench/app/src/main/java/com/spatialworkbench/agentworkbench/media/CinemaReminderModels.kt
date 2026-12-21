package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.platform.A2aTaskState
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus

/**
 * Reminder priority: dangerous approvals / human decisions first, then failures or blocked work,
 * completed results, and finally ordinary progress. Lower priority value sorts first.
 */
enum class CinemaReminderKind(val priority: Int, val marker: String) {
    APPROVAL_REQUIRED(0, "APPROVAL"),
    FAILURE_OR_BLOCKED(1, "FAILED"),
    COMPLETED_OR_RESULT(2, "DONE"),
    PROGRESS(3, "PROGRESS"),
}

fun reminderKindForAgentStatus(status: AgentSessionStatus): CinemaReminderKind? = when (status) {
    AgentSessionStatus.AWAITING_APPROVAL -> CinemaReminderKind.APPROVAL_REQUIRED
    AgentSessionStatus.COMPLETED -> CinemaReminderKind.COMPLETED_OR_RESULT
    AgentSessionStatus.RUNNING -> CinemaReminderKind.PROGRESS
    AgentSessionStatus.IDLE -> null
}

fun reminderKindForA2aState(state: A2aTaskState): CinemaReminderKind? = when (state) {
    A2aTaskState.INPUT_REQUIRED -> CinemaReminderKind.APPROVAL_REQUIRED
    A2aTaskState.FAILED, A2aTaskState.CANCELED, A2aTaskState.UNKNOWN -> CinemaReminderKind.FAILURE_OR_BLOCKED
    A2aTaskState.COMPLETED -> CinemaReminderKind.COMPLETED_OR_RESULT
    A2aTaskState.SUBMITTED, A2aTaskState.WORKING -> CinemaReminderKind.PROGRESS
}

/**
 * Display-only reminder metadata. It deliberately carries no approval, publish, send, delete or
 * dangerous-call callback; rendering a reminder can never execute an action.
 */
data class CinemaReminderEvent(
    val id: String,
    val kind: CinemaReminderKind,
    val title: String,
    val detail: String = "",
) {
    init {
        require(id.isNotBlank()) { "Reminder id must not be blank" }
    }
}

/**
 * Bounded ducking configuration. [effectiveDuckFactor] stays within [MIN_DUCK_FACTOR]..
 * [MAX_DUCK_FACTOR]; non-finite values fall back to [DEFAULT_DUCK_FACTOR].
 */
data class CinemaReminderPolicy(
    val duckFactor: Float = DEFAULT_DUCK_FACTOR,
    val maxRetained: Int = DEFAULT_MAX_RETAINED,
) {
    val effectiveDuckFactor: Float
        get() = duckFactor.takeIf { it.isFinite() }
            ?.coerceIn(MIN_DUCK_FACTOR, MAX_DUCK_FACTOR)
            ?: DEFAULT_DUCK_FACTOR

    val effectiveMaxRetained: Int
        get() = maxRetained.coerceIn(1, MAX_RETAINED_CEILING)

    companion object {
        const val DEFAULT_DUCK_FACTOR: Float = 0.35f
        const val MIN_DUCK_FACTOR: Float = 0.1f
        const val MAX_DUCK_FACTOR: Float = 0.8f
        const val DEFAULT_MAX_RETAINED: Int = 12
        const val MAX_RETAINED_CEILING: Int = 32
    }
}

/**
 * [ignoredDuplicates] counts duplicate publishes whose priority did not improve the retained
 * event. [droppedOverflow] counts events discarded by the retention cap: incoming events rejected
 * only when the retained set is full and every retained entry has strictly higher priority than
 * the incoming reminder, plus retained entries evicted to admit an incoming reminder of equal or
 * higher priority. Eviction removes the lowest-priority retained entry, breaking ties by evicting
 * the oldest arrival, so an equal-priority arrival evicts the oldest entry in its tier instead of
 * being rejected.
 */
data class CinemaReminderSnapshot(
    val reminders: List<CinemaReminderEvent> = emptyList(),
    val duckingActive: Boolean = false,
    val ignoredDuplicates: Int = 0,
    val droppedOverflow: Int = 0,
) {
    val top: CinemaReminderEvent? get() = reminders.firstOrNull()
}

/**
 * Pure JVM reminder coordinator: priority ranking with stable arrival order, deduplication by
 * stable event id (higher priority may upgrade an existing event; lower/equal duplicates are
 * ignored), bounded retention that never rejects an incoming higher-priority reminder in favor of
 * a lower-priority one (at capacity, the lowest-priority/oldest-arrival entry is evicted for an
 * incoming event of equal or higher priority; otherwise the incoming event is dropped), and one
 * boolean ducking transition on empty <-> non-empty. It has no approval or execution surface.
 * Playback intent and media source are never touched here.
 */
class CinemaReminderController(
    private val policy: CinemaReminderPolicy = CinemaReminderPolicy(),
    private val onDuckingChanged: (Boolean) -> Unit = {},
) {
    private val events = LinkedHashMap<String, CinemaReminderEvent>()
    private val arrivalOrder = HashMap<String, Long>()
    private var nextArrival: Long = 0L
    private var duckingActive: Boolean = false
    private var ignoredDuplicates: Int = 0
    private var droppedOverflow: Int = 0

    var snapshot: CinemaReminderSnapshot = CinemaReminderSnapshot()
        private set

    fun publish(event: CinemaReminderEvent): CinemaReminderSnapshot {
        val safe = sanitize(event)
        val existing = events[safe.id]
        when {
            existing != null -> {
                if (safe.kind.priority < existing.kind.priority) {
                    events[safe.id] = safe
                } else {
                    ignoredDuplicates += 1
                    snapshot = snapshot.copy(ignoredDuplicates = ignoredDuplicates)
                    return snapshot
                }
            }
            events.size >= policy.effectiveMaxRetained -> {
                val evictId = evictionCandidateId()
                if (evictId == null || safe.kind.priority > events.getValue(evictId).kind.priority) {
                    droppedOverflow += 1
                    snapshot = snapshot.copy(droppedOverflow = droppedOverflow)
                    return snapshot
                }
                events.remove(evictId)
                arrivalOrder.remove(evictId)
                events[safe.id] = safe
                arrivalOrder[safe.id] = nextArrival++
                droppedOverflow += 1
            }
            else -> {
                events[safe.id] = safe
                arrivalOrder[safe.id] = nextArrival++
            }
        }
        recompute()
        return snapshot
    }

    /** Lowest-priority retained entry; ties resolve to the oldest arrival. */
    private fun evictionCandidateId(): String? =
        events.values.minWithOrNull(
            compareByDescending<CinemaReminderEvent> { it.kind.priority }
                .thenBy { arrivalOrder[it.id] ?: Long.MAX_VALUE },
        )?.id

    fun dismiss(id: String): CinemaReminderSnapshot {
        if (events.remove(id) == null) return snapshot
        arrivalOrder.remove(id)
        recompute()
        return snapshot
    }

    fun cancelAll(): CinemaReminderSnapshot {
        if (events.isEmpty()) return snapshot
        events.clear()
        arrivalOrder.clear()
        recompute()
        return snapshot
    }

    fun clearOnError(): CinemaReminderSnapshot = cancelAll()

    fun clearOnExit(): CinemaReminderSnapshot = cancelAll()

    private fun sanitize(event: CinemaReminderEvent): CinemaReminderEvent {
        val safeTitle = MediaDiagnosticRedactor.redactDiagnostic(event.title, maxChars = 120)
            .ifBlank { MediaReminderCopy.defaultTitle(event.kind) }
        val safeDetail = MediaDiagnosticRedactor.redactDiagnostic(event.detail, maxChars = 200)
        return event.copy(title = safeTitle, detail = safeDetail)
    }

    private fun recompute() {
        val ranked = events.values.sortedWith(
            compareBy<CinemaReminderEvent>(
                { it.kind.priority },
                { arrivalOrder[it.id] ?: Long.MAX_VALUE },
                { it.id },
            ),
        )
        val nextActive = ranked.isNotEmpty()
        snapshot = CinemaReminderSnapshot(
            reminders = ranked,
            duckingActive = nextActive,
            ignoredDuplicates = ignoredDuplicates,
            droppedOverflow = droppedOverflow,
        )
        if (nextActive != duckingActive) {
            duckingActive = nextActive
            onDuckingChanged(nextActive)
        }
    }
}

object MediaReminderCopy {
    fun defaultTitle(kind: CinemaReminderKind): String = when (kind) {
        CinemaReminderKind.APPROVAL_REQUIRED -> "Approval required"
        CinemaReminderKind.FAILURE_OR_BLOCKED -> "Task failed or blocked"
        CinemaReminderKind.COMPLETED_OR_RESULT -> "Task completed"
        CinemaReminderKind.PROGRESS -> "Task progress"
    }

    fun kindLabel(kind: CinemaReminderKind, isZh: Boolean): String = when (kind) {
        CinemaReminderKind.APPROVAL_REQUIRED -> if (isZh) "需人工审批" else "Approval required"
        CinemaReminderKind.FAILURE_OR_BLOCKED -> if (isZh) "失败/阻塞" else "Failed / blocked"
        CinemaReminderKind.COMPLETED_OR_RESULT -> if (isZh) "完成/成果" else "Completed"
        CinemaReminderKind.PROGRESS -> if (isZh) "进度" else "Progress"
    }

    fun manualOnlyNotice(isZh: Boolean): String = if (isZh) {
        "需在本机人工确认；提醒不会自动批准或执行任何操作。"
    } else {
        "Requires explicit local confirmation; this reminder never auto-approves or executes actions."
    }
}

object CinemaReminderUpstream {
    const val AGENT_RESULT_FEED: String = "NOT_IMPLEMENTED_UPSTREAM"
    const val REMOTE_MEDIA_CONTENT: String = "NOT_AVAILABLE_UPSTREAM"
}
