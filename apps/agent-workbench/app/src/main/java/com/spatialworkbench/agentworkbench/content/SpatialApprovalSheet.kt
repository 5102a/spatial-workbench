package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.ApprovalChannel
import com.spatialworkbench.acp.ApprovalDecision
import com.spatialworkbench.acp.ApprovalDecisionValue
import com.spatialworkbench.acp.ApprovalRequest
import com.spatialworkbench.acp.ApprovalState
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.acp.security.ApprovalBroker
import com.spatialworkbench.acp.security.ApprovalTransitionResult
import com.spatialworkbench.agentcore.security.CallerKind
import com.spatialworkbench.agentcore.security.SensitiveRedactor
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokenV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * HITL P1-C trusted native approval sheet for the Pico spatial host.
 *
 * Security boundaries:
 * - The UI layer only ever receives [ApprovalSheetSnapshot] (immutable, redacted projection of a
 *   server-issued [ApprovalRequest]). Binding material (`nonce`, `canonicalArgsSha256`,
 *   `bindingMac`, `idempotencyKey`) and the process-local `uiSessionToken` never enter the
 *   snapshot, queue state, rendered copy, logs or `toString()` output.
 * - Decisions can only be minted by [SpatialApprovalController] from an explicit physical UI
 *   button path. Voice input has no approve/deny path and is rejected before any broker call.
 * - The 800 ms anti-mis-touch guard applies to "Approve once"; "Deny" is available immediately
 *   and the guard resets whenever the active queue entry switches.
 */
object ApprovalSheetSpec {
    const val APPROVE_GUARD_MS: Long = 800L
    const val MAX_PREVIEW_CHARS: Int = 512
    const val MAX_TITLE_CHARS: Int = 128
    const val MAX_SUMMARY_CHARS: Int = 256
    const val MAX_SHORT_FIELD_CHARS: Int = 64
    const val MAX_TOOL_NAME_CHARS: Int = 96

    val MAX_PENDING_APPROVALS: Int
        get() = ApprovalBroker.MAX_PENDING_APPROVALS

    private val ZH_COPY = ApprovalSheetCopy(
        sheetTitle = "安全确认",
        riskPrefix = "风险等级",
        remainingLabel = "剩余时间",
        sourceLabel = "来源",
        toolLabel = "工具",
        argsPreviewLabel = "参数预览（已脱敏）",
        taintedWarning = "此操作携带不可信外部输入（污点标记），请核对参数后再确认。",
        approveOnce = "批准一次",
        approveCooldownPattern = "防误触保护中 (%ds)",
        deny = "拒绝",
        hint = "仅本次操作生效；语音不会批准或拒绝高危操作。",
        approvedNotice = "已批准本次操作一次，未扩大授权范围。",
        deniedNotice = "已拒绝该操作，未产生任何变更。",
        expiredNotice = "审批已超时，已取消该操作，未产生任何变更。",
        guardActiveNotice = "防误触保护尚未结束，请稍候片刻再批准本次操作。",
        noPendingNotice = "当前没有待审批的操作，可能已处理或已失效。",
        rejectedNotice = "未提交本次审批操作：该审批可能已失效、校验失败或审批服务暂不可用，请重试。",
        riskLabels = mapOf(
            RiskTier.T0_READ_LOCAL to "低风险",
            RiskTier.T1_REVERSIBLE_UI to "中风险",
            RiskTier.T2_EXTERNAL_OR_PERSIST to "高风险",
            RiskTier.T3_DESTRUCTIVE_OR_CONTROL to "严重风险",
        ),
    )

    private val EN_COPY = ApprovalSheetCopy(
        sheetTitle = "Security confirmation",
        riskPrefix = "Risk",
        remainingLabel = "Time left",
        sourceLabel = "Source",
        toolLabel = "Tool",
        argsPreviewLabel = "Argument preview (redacted)",
        taintedWarning = "This request carries untrusted external input (tainted). Verify the arguments before confirming.",
        approveOnce = "Approve once",
        approveCooldownPattern = "Hold to confirm (%ds)",
        deny = "Deny",
        hint = "Valid for this single action only; voice never approves or denies high-risk actions.",
        approvedNotice = "Approved once for this action; no broader authorization was granted.",
        deniedNotice = "Action denied. No changes were made.",
        expiredNotice = "Approval timed out; the action was canceled. No changes were made.",
        guardActiveNotice = "The anti-mis-touch guard is still active; please wait a moment before approving.",
        noPendingNotice = "There is no pending approval to act on; it may already be handled or expired.",
        rejectedNotice = "Decision not submitted: the approval may be invalid, failed verification, or the approval service is unavailable. Please try again.",
        riskLabels = mapOf(
            RiskTier.T0_READ_LOCAL to "Low",
            RiskTier.T1_REVERSIBLE_UI to "Medium",
            RiskTier.T2_EXTERNAL_OR_PERSIST to "High",
            RiskTier.T3_DESTRUCTIVE_OR_CONTROL to "Critical",
        ),
    )

    fun copyFor(language: ResolvedLanguage): ApprovalSheetCopy = when (language) {
        ResolvedLanguage.ZH_CN -> ZH_COPY
        ResolvedLanguage.EN_US -> EN_COPY
    }

    fun riskLabel(risk: RiskTier, language: ResolvedLanguage): String =
        copyFor(language).riskLabels.getValue(risk)

    fun noticeText(kind: ApprovalSheetNoticeKind, language: ResolvedLanguage): String {
        val copy = copyFor(language)
        return when (kind) {
            ApprovalSheetNoticeKind.DENIED -> copy.deniedNotice
            ApprovalSheetNoticeKind.EXPIRED -> copy.expiredNotice
            ApprovalSheetNoticeKind.APPROVED -> copy.approvedNotice
            ApprovalSheetNoticeKind.GUARD_ACTIVE -> copy.guardActiveNotice
            ApprovalSheetNoticeKind.NO_PENDING -> copy.noPendingNotice
            ApprovalSheetNoticeKind.REJECTED -> copy.rejectedNotice
        }
    }

    /**
     * Maps risk tiers onto existing v2 color tokens only. No raw hex/rgb literals are introduced.
     */
    fun riskColorToken(risk: RiskTier, colors: SpatialColorTokensV2): SpatialColorTokenV2 = when (risk) {
        RiskTier.T0_READ_LOCAL -> colors.success
        RiskTier.T1_REVERSIBLE_UI -> colors.accentCyan
        RiskTier.T2_EXTERNAL_OR_PERSIST -> colors.warn
        RiskTier.T3_DESTRUCTIVE_OR_CONTROL -> colors.danger
    }

    fun remainingSeconds(remainingMs: Long): Long {
        val safe = remainingMs.coerceAtLeast(0L)
        return safe / 1000L + if (safe % 1000L > 0L) 1L else 0L
    }

    fun approveButtonLabel(item: ApprovalSheetQueueItem, language: ResolvedLanguage): String {
        val copy = copyFor(language)
        return if (item.approveEnabled) {
            copy.approveOnce
        } else {
            copy.approveCooldownPattern.replace(
                "%d",
                remainingSeconds(item.approveGuardRemainingMs).toString(),
            )
        }
    }
}

data class ApprovalSheetCopy(
    val sheetTitle: String,
    val riskPrefix: String,
    val remainingLabel: String,
    val sourceLabel: String,
    val toolLabel: String,
    val argsPreviewLabel: String,
    val taintedWarning: String,
    val approveOnce: String,
    val approveCooldownPattern: String,
    val deny: String,
    val hint: String,
    val approvedNotice: String,
    val deniedNotice: String,
    val expiredNotice: String,
    val guardActiveNotice: String,
    val noPendingNotice: String,
    val rejectedNotice: String,
    val riskLabels: Map<RiskTier, String>,
)

enum class ApprovalSheetNoticeKind {
    DENIED,
    EXPIRED,
    APPROVED,
    GUARD_ACTIVE,
    NO_PENDING,
    REJECTED,
}

/**
 * Immutable, redacted snapshot displayed to the user. Deliberately excludes nonce,
 * canonical args hash, binding MAC, idempotency key and any session-binding material.
 */
data class ApprovalSheetSnapshot(
    val approvalId: String,
    val canonicalToolName: String,
    val sourceDeviceName: String,
    val sourceAgentId: String,
    val targetDeviceName: String,
    val callerKind: CallerKind,
    val risk: RiskTier,
    val effect: AcpEffectClass,
    val redactedArgsPreview: String,
    val title: String,
    val summary: String,
    val tainted: Boolean,
    val createdAtUnixMs: Long,
    val expiresAtUnixMs: Long,
) {
    init {
        require(expiresAtUnixMs >= createdAtUnixMs) { "expiresAtUnixMs must not precede createdAtUnixMs" }
    }

    override fun toString(): String =
        "ApprovalSheetSnapshot(approvalId=$approvalId, canonicalToolName=$canonicalToolName, " +
            "risk=${risk.name}, tainted=$tainted, expiresAtUnixMs=$expiresAtUnixMs)"
}

object ApprovalSheetSnapshotFactory {
    fun fromRequest(request: ApprovalRequest): ApprovalSheetSnapshot = ApprovalSheetSnapshot(
        approvalId = request.approvalId,
        canonicalToolName = SensitiveRedactor.redactText(request.toolName, ApprovalSheetSpec.MAX_TOOL_NAME_CHARS),
        sourceDeviceName = SensitiveRedactor.redactText(request.sourceDeviceName, ApprovalSheetSpec.MAX_SHORT_FIELD_CHARS),
        sourceAgentId = SensitiveRedactor.redactText(request.callerAgentId, ApprovalSheetSpec.MAX_SHORT_FIELD_CHARS),
        targetDeviceName = SensitiveRedactor.redactText(request.targetDeviceName, ApprovalSheetSpec.MAX_SHORT_FIELD_CHARS),
        callerKind = request.callerKind,
        risk = request.risk,
        effect = request.effect,
        redactedArgsPreview = SensitiveRedactor.redactText(request.argsPreviewRedacted, ApprovalSheetSpec.MAX_PREVIEW_CHARS),
        title = SensitiveRedactor.redactText(request.title, ApprovalSheetSpec.MAX_TITLE_CHARS),
        summary = SensitiveRedactor.redactText(request.summary, ApprovalSheetSpec.MAX_SUMMARY_CHARS),
        tainted = request.tainted,
        createdAtUnixMs = request.createdAtUnixMs,
        expiresAtUnixMs = request.expiresAtUnixMs,
    )
}

data class ApprovalSheetQueueItem(
    val ordinal: Int,
    val position: Int,
    val queueSize: Int,
    val snapshot: ApprovalSheetSnapshot,
    val approveEnabled: Boolean,
    val approveGuardRemainingMs: Long,
    val expiryRemainingMs: Long,
)

data class ApprovalSheetUiState(
    val items: List<ApprovalSheetQueueItem>,
    val active: ApprovalSheetQueueItem?,
) {
    val hasPending: Boolean
        get() = items.isNotEmpty()

    companion object {
        val EMPTY = ApprovalSheetUiState(items = emptyList(), active = null)
    }
}

/**
 * FIFO pending-approval queue with explicit ordinals, 800 ms approve guard and countdown state.
 * Pure JVM logic with injectable timestamps for deterministic unit tests.
 */
class SpatialApprovalQueue(
    private val approveGuardMs: Long = ApprovalSheetSpec.APPROVE_GUARD_MS,
) {
    private data class Entry(
        val ordinal: Int,
        val snapshot: ApprovalSheetSnapshot,
        var activeSinceMs: Long?,
    )

    private val entries = ArrayList<Entry>()
    private var nextOrdinal: Int = 1

    val size: Int
        get() = entries.size

    fun enqueue(snapshot: ApprovalSheetSnapshot, nowMs: Long): Boolean {
        if (entries.any { it.snapshot.approvalId == snapshot.approvalId }) return false
        val activating = entries.isEmpty()
        entries.add(
            Entry(
                ordinal = nextOrdinal++,
                snapshot = snapshot,
                activeSinceMs = if (activating) nowMs else null,
            ),
        )
        return true
    }

    fun activeSnapshot(): ApprovalSheetSnapshot? = entries.firstOrNull()?.snapshot

    fun snapshots(): List<ApprovalSheetSnapshot> = entries.map { it.snapshot }

    fun expireDue(nowMs: Long): List<ApprovalSheetSnapshot> {
        val expired = entries.filter { nowMs >= it.snapshot.expiresAtUnixMs }
        if (expired.isEmpty()) return emptyList()
        val headExpired = entries.firstOrNull()?.let { nowMs >= it.snapshot.expiresAtUnixMs } == true
        entries.removeAll { nowMs >= it.snapshot.expiresAtUnixMs }
        if (headExpired) entries.firstOrNull()?.activeSinceMs = nowMs
        return expired.map { it.snapshot }
    }

    fun retainOnly(pendingIds: Set<String>, nowMs: Long) {
        if (entries.isEmpty()) return
        val headId = entries.first().snapshot.approvalId
        val hadEntries = entries.isNotEmpty()
        entries.removeAll { it.snapshot.approvalId !in pendingIds }
        if (hadEntries && headId !in pendingIds) {
            entries.firstOrNull()?.activeSinceMs = nowMs
        }
    }

    fun completeActive(nowMs: Long): ApprovalSheetSnapshot? {
        if (entries.isEmpty()) return null
        val removed = entries.removeAt(0).snapshot
        entries.firstOrNull()?.activeSinceMs = nowMs
        return removed
    }

    fun removeById(approvalId: String, nowMs: Long) {
        if (entries.isEmpty()) return
        val wasHead = entries.first().snapshot.approvalId == approvalId
        entries.removeAll { it.snapshot.approvalId == approvalId }
        if (wasHead) entries.firstOrNull()?.activeSinceMs = nowMs
    }

    fun canApproveNow(nowMs: Long): Boolean {
        val head = entries.firstOrNull() ?: return false
        val since = head.activeSinceMs ?: return false
        return nowMs < head.snapshot.expiresAtUnixMs && nowMs - since >= approveGuardMs
    }

    fun uiState(nowMs: Long): ApprovalSheetUiState {
        if (entries.isEmpty()) return ApprovalSheetUiState.EMPTY
        val activeSince = entries.first().activeSinceMs ?: nowMs
        val elapsed = (nowMs - activeSince).coerceAtLeast(0L)
        val guardRemaining = (approveGuardMs - elapsed).coerceIn(0L, approveGuardMs)
        val items = entries.mapIndexed { index, entry ->
            val isActive = index == 0
            val guardRemainingForItem = if (isActive) guardRemaining else 0L
            ApprovalSheetQueueItem(
                ordinal = entry.ordinal,
                position = index + 1,
                queueSize = entries.size,
                snapshot = entry.snapshot,
                approveEnabled = isActive &&
                    nowMs < entry.snapshot.expiresAtUnixMs &&
                    guardRemainingForItem == 0L,
                approveGuardRemainingMs = guardRemainingForItem,
                expiryRemainingMs = (entry.snapshot.expiresAtUnixMs - nowMs).coerceAtLeast(0L),
            )
        }
        return ApprovalSheetUiState(items = items, active = items.first())
    }
}

enum class ApprovalInputSource {
    PHYSICAL_UI_BUTTON,
    VOICE,
}

sealed interface ApprovalSheetDecisionResult {
    data class Submitted(
        val decision: ApprovalDecisionValue,
        val approvalId: String,
    ) : ApprovalSheetDecisionResult

    data class Rejected(val reasonCode: String) : ApprovalSheetDecisionResult

    data class Expired(val approvalId: String) : ApprovalSheetDecisionResult
}

data class ApprovalSheetTick(
    val state: ApprovalSheetUiState,
    val expired: List<ApprovalSheetSnapshot>,
)

internal interface ApprovalBrokerPort {
    fun hostUiSessionToken(): String
    fun listPending(): List<ApprovalRequest>
    fun get(approvalId: String): ApprovalRequest?
    fun submitDecision(decision: ApprovalDecision): ApprovalTransitionResult
}

private class ApprovalBrokerAdapter(
    private val broker: ApprovalBroker,
) : ApprovalBrokerPort {
    override fun hostUiSessionToken(): String = broker.hostUiSessionToken()
    override fun listPending(): List<ApprovalRequest> = broker.listPending()
    override fun get(approvalId: String): ApprovalRequest? = broker.get(approvalId)
    override fun submitDecision(decision: ApprovalDecision): ApprovalTransitionResult =
        broker.submitDecision(decision)
}

/**
 * Trusted host-side controller that feeds the native approval queue from the real
 * [ApprovalBroker] and submits physical-button decisions. Voice input is rejected before any
 * broker call, so T2/T3 actions cannot be approved by voice or short verbal affirmations.
 */
class SpatialApprovalController internal constructor(
    private val brokerPort: ApprovalBrokerPort,
    private val clock: () -> Long,
) {
    constructor(
        broker: ApprovalBroker,
        clock: () -> Long = { System.currentTimeMillis() },
    ) : this(ApprovalBrokerAdapter(broker), clock)

    private val uiSessionToken: String = brokerPort.hostUiSessionToken()
    private val queue = SpatialApprovalQueue()

    fun uiState(nowMs: Long = clock()): ApprovalSheetUiState = queue.uiState(nowMs)

    fun tick(nowMs: Long = clock()): ApprovalSheetTick {
        val expired = expireAndReconcile(nowMs)
        return ApprovalSheetTick(state = queue.uiState(nowMs), expired = expired)
    }

    fun approve(
        source: ApprovalInputSource = ApprovalInputSource.PHYSICAL_UI_BUTTON,
        nowMs: Long = clock(),
    ): ApprovalSheetDecisionResult {
        if (source != ApprovalInputSource.PHYSICAL_UI_BUTTON) {
            return ApprovalSheetDecisionResult.Rejected("VOICE_APPROVAL_FORBIDDEN")
        }
        return when (val target = resolveDecisionTarget(nowMs)) {
            DecisionTarget.NoPending ->
                ApprovalSheetDecisionResult.Rejected("NO_PENDING_APPROVAL")
            is DecisionTarget.ExpiredTarget ->
                ApprovalSheetDecisionResult.Expired(target.approvalId)
            is DecisionTarget.Ready -> {
                if (!queue.canApproveNow(nowMs)) {
                    ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE")
                } else {
                    submit(target.snapshot, ApprovalDecisionValue.APPROVE_ONCE, nowMs)
                }
            }
        }
    }

    fun deny(
        source: ApprovalInputSource = ApprovalInputSource.PHYSICAL_UI_BUTTON,
        nowMs: Long = clock(),
    ): ApprovalSheetDecisionResult {
        if (source != ApprovalInputSource.PHYSICAL_UI_BUTTON) {
            return ApprovalSheetDecisionResult.Rejected("VOICE_APPROVAL_FORBIDDEN")
        }
        return when (val target = resolveDecisionTarget(nowMs)) {
            DecisionTarget.NoPending ->
                ApprovalSheetDecisionResult.Rejected("NO_PENDING_APPROVAL")
            is DecisionTarget.ExpiredTarget ->
                ApprovalSheetDecisionResult.Expired(target.approvalId)
            is DecisionTarget.Ready ->
                submit(target.snapshot, ApprovalDecisionValue.DENY, nowMs)
        }
    }

    private sealed interface DecisionTarget {
        data class Ready(val snapshot: ApprovalSheetSnapshot) : DecisionTarget
        data class ExpiredTarget(val approvalId: String) : DecisionTarget
        data object NoPending : DecisionTarget
    }

    /**
     * Reconciles expired/externally removed entries first, then judges validity strictly for the
     * entry that was presented as the active target. Expiry of other queued entries must not block
     * approving or denying the still-valid active entry.
     */
    private fun resolveDecisionTarget(nowMs: Long): DecisionTarget {
        val previousHead = queue.activeSnapshot()
        val expired = expireAndReconcile(nowMs)
        if (previousHead != null) {
            val targetId = previousHead.approvalId
            if (expired.any { it.approvalId == targetId }) {
                return DecisionTarget.ExpiredTarget(targetId)
            }
            if (queue.activeSnapshot()?.approvalId != targetId) {
                return DecisionTarget.ExpiredTarget(targetId)
            }
            return DecisionTarget.Ready(previousHead)
        }
        val active = queue.activeSnapshot() ?: return DecisionTarget.NoPending
        if (expired.any { it.approvalId == active.approvalId }) {
            return DecisionTarget.ExpiredTarget(active.approvalId)
        }
        return DecisionTarget.Ready(active)
    }

    private fun expireAndReconcile(nowMs: Long): List<ApprovalSheetSnapshot> {
        val expired = ArrayList<ApprovalSheetSnapshot>()
        expired += queue.expireDue(nowMs)
        val pending = runCatching { brokerPort.listPending() }.getOrNull()
        if (pending != null) {
            val snapshots = pending.map { ApprovalSheetSnapshotFactory.fromRequest(it) }
            val pendingIds = snapshots.map { it.approvalId }.toSet()
            val missing = queue.snapshots().filter { it.approvalId !in pendingIds }
            missing.forEach { snapshot ->
                val state = runCatching { brokerPort.get(snapshot.approvalId)?.state }.getOrNull()
                if (state == ApprovalState.EXPIRED &&
                    expired.none { it.approvalId == snapshot.approvalId }
                ) {
                    expired += snapshot
                }
            }
            queue.retainOnly(pendingIds, nowMs)
            snapshots.forEach { snapshot -> queue.enqueue(snapshot, nowMs) }
        }
        return expired
    }

    private fun submit(
        active: ApprovalSheetSnapshot,
        decisionValue: ApprovalDecisionValue,
        nowMs: Long,
    ): ApprovalSheetDecisionResult {
        val request = runCatching { brokerPort.get(active.approvalId) }.getOrNull()
            ?: run {
                queue.removeById(active.approvalId, nowMs)
                return ApprovalSheetDecisionResult.Rejected("APPROVAL_NOT_FOUND")
            }
        val decision = ApprovalDecision(
            approvalId = request.approvalId,
            nonce = request.nonce,
            decision = decisionValue,
            approverSessionProof = uiSessionToken,
            channel = ApprovalChannel.PHYSICAL_INPUT,
        )
        return when (val result = runCatching { brokerPort.submitDecision(decision) }.getOrNull()) {
            is ApprovalTransitionResult.Updated -> {
                queue.completeActive(nowMs)
                ApprovalSheetDecisionResult.Submitted(
                    decision = decisionValue,
                    approvalId = request.approvalId,
                )
            }
            is ApprovalTransitionResult.Rejected -> {
                if (result.reasonCode == "APPROVAL_EXPIRED") {
                    queue.removeById(active.approvalId, nowMs)
                    ApprovalSheetDecisionResult.Expired(request.approvalId)
                } else {
                    ApprovalSheetDecisionResult.Rejected(result.reasonCode)
                }
            }
            null -> ApprovalSheetDecisionResult.Rejected("APPROVAL_BROKER_UNAVAILABLE")
        }
    }
}

/**
 * Maps a decision outcome to the transient notice shown above/below the sheet. Rejected
 * submissions are split by reason code so guard-active and no-pending races show accurate,
 * non-misleading copy; only genuine submission failures fall back to the generic notice.
 *
 * Accepted residual: if another queued entry expires during the same reconcile as an approve/deny,
 * the first reconcile's expired list is not surfaced by [SpatialApprovalHostRuntime]; the follow-up
 * tick usually no longer reports it. The fast pending poll normally announces that expiry first,
 * and the decision itself is unaffected.
 */
internal fun approvalDecisionNoticeKind(
    result: ApprovalSheetDecisionResult,
    tick: ApprovalSheetTick,
): ApprovalSheetNoticeKind? = when {
    result is ApprovalSheetDecisionResult.Rejected -> when (result.reasonCode) {
        "APPROVAL_GUARD_ACTIVE" -> ApprovalSheetNoticeKind.GUARD_ACTIVE
        "NO_PENDING_APPROVAL" -> ApprovalSheetNoticeKind.NO_PENDING
        "APPROVAL_EXPIRED" -> ApprovalSheetNoticeKind.EXPIRED
        else -> ApprovalSheetNoticeKind.REJECTED
    }
    result is ApprovalSheetDecisionResult.Expired -> ApprovalSheetNoticeKind.EXPIRED
    tick.expired.isNotEmpty() -> ApprovalSheetNoticeKind.EXPIRED
    result is ApprovalSheetDecisionResult.Submitted &&
        result.decision == ApprovalDecisionValue.DENY -> ApprovalSheetNoticeKind.DENIED
    else -> null
}

/**
 * Only denied or timed-out approvals are announced through the chat feed / optional TTS path.
 * Transient local notices (guard active, no pending, generic rejection) stay on the sheet.
 * [ApprovalSheetNoticeKind.APPROVED] keeps its historical announce value but is unreachable from
 * [approvalDecisionNoticeKind].
 */
internal fun shouldAnnounceApprovalOutcome(kind: ApprovalSheetNoticeKind): Boolean = when (kind) {
    ApprovalSheetNoticeKind.DENIED,
    ApprovalSheetNoticeKind.EXPIRED,
    ApprovalSheetNoticeKind.APPROVED -> true
    ApprovalSheetNoticeKind.GUARD_ACTIVE,
    ApprovalSheetNoticeKind.NO_PENDING,
    ApprovalSheetNoticeKind.REJECTED -> false
}

internal data class ApprovalHostDecisionOutcome(
    val result: ApprovalSheetDecisionResult,
    val tick: ApprovalSheetTick,
)

/**
 * Serializes every [SpatialApprovalController] access and executes broker/audit/submission work
 * on the injected IO dispatcher. Callers resume on their own dispatcher (Compose main) to update
 * UI state without blocking the main thread.
 */
internal class SpatialApprovalHostRuntime(
    private val controllerProvider: () -> SpatialApprovalController,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val mutex = Mutex()

    private suspend fun <T> onIo(block: (SpatialApprovalController) -> T): T =
        mutex.withLock {
            withContext(ioDispatcher) {
                block(controllerProvider())
            }
        }

    suspend fun tick(): ApprovalSheetTick = onIo { controller -> controller.tick() }

    suspend fun approve(): ApprovalHostDecisionOutcome = onIo { controller ->
        val result = controller.approve(source = ApprovalInputSource.PHYSICAL_UI_BUTTON)
        val tick = controller.tick()
        ApprovalHostDecisionOutcome(result = result, tick = tick)
    }

    suspend fun deny(): ApprovalHostDecisionOutcome = onIo { controller ->
        val result = controller.deny(source = ApprovalInputSource.PHYSICAL_UI_BUTTON)
        val tick = controller.tick()
        ApprovalHostDecisionOutcome(result = result, tick = tick)
    }
}

/**
 * Drives the host approval sheet loop without unconditional 10 Hz polling:
 * - one immediate tick on composition entry;
 * - fast [pollIntervalMs] polling only while an approval is pending (guard/countdown/expiry);
 * - slow [idlePollIntervalMs] discovery polling only while the local agent or A2A host is active;
 * - completely idle (zero broker calls) otherwise, waiting for a state-change [wakeSignals] event.
 */
internal suspend fun runApprovalHostLoop(
    runtime: SpatialApprovalHostRuntime,
    wakeSignals: Flow<Unit>,
    isAgentActive: () -> Boolean,
    pollIntervalMs: Long,
    idlePollIntervalMs: Long,
    onTick: (ApprovalSheetTick) -> Unit,
) {
    coroutineScope {
        val wake = Channel<Unit>(Channel.CONFLATED)
        val collector = launch {
            wakeSignals.collect { wake.trySend(Unit) }
        }
        try {
            var tick = runtime.tick()
            onTick(tick)
            while (currentCoroutineContext().isActive) {
                when {
                    tick.state.hasPending -> {
                        delay(pollIntervalMs)
                        wake.tryReceive()
                        tick = runtime.tick()
                        onTick(tick)
                    }
                    isAgentActive() -> {
                        withTimeoutOrNull(idlePollIntervalMs) { wake.receive() }
                        tick = runtime.tick()
                        onTick(tick)
                    }
                    else -> {
                        wake.receive()
                        tick = runtime.tick()
                        onTick(tick)
                    }
                }
            }
        } finally {
            collector.cancel()
        }
    }
}

/**
 * Composable state holder returned by `rememberSpatialApprovalHost` in AgentVoiceAndHubUi.kt.
 */
class SpatialApprovalHostState internal constructor(
    val sheetState: ApprovalSheetUiState,
    val noticeKind: ApprovalSheetNoticeKind?,
    internal val onApprove: () -> Unit,
    internal val onDeny: () -> Unit,
)

@Composable
fun SpatialApprovalHost(
    state: SpatialApprovalHostState,
    language: ResolvedLanguage,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val gap = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(gap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        state.sheetState.active?.let { item ->
            SpatialApprovalSheet(
                item = item,
                language = language,
                onApprove = state.onApprove,
                onDeny = state.onDeny,
            )
        }
        state.noticeKind?.let { kind ->
            val noticeColor = when (kind) {
                ApprovalSheetNoticeKind.DENIED -> colors.danger
                ApprovalSheetNoticeKind.EXPIRED -> colors.warn
                ApprovalSheetNoticeKind.APPROVED -> colors.success
                ApprovalSheetNoticeKind.GUARD_ACTIVE -> colors.warn
                ApprovalSheetNoticeKind.NO_PENDING -> colors.warn
                ApprovalSheetNoticeKind.REJECTED -> colors.danger
            }
            val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp)
            Column(
                modifier = Modifier
                    .clip(shape)
                    .background(colors.surface.toComposeColor(alphaScale = 0.95f))
                    .border(1.dp, noticeColor.toComposeColor(), shape)
                    .padding(SpatialDesignTokensV2.spacing.cardPadSmDp.dp),
            ) {
                Text(
                    text = ApprovalSheetSpec.noticeText(kind, language),
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun SpatialApprovalSheet(
    item: ApprovalSheetQueueItem,
    language: ResolvedLanguage,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val copy = ApprovalSheetSpec.copyFor(language)
    val snapshot = item.snapshot
    val riskLabel = ApprovalSheetSpec.riskLabel(snapshot.risk, language)
    val riskColor = ApprovalSheetSpec.riskColorToken(snapshot.risk, colors).toComposeColor()
    val cardShape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardLgDp.dp)
    val innerShape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardSmDp.dp)
    val gap = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp
    val surfaceColor = colors.surface.toComposeColor(alphaScale = 0.97f)
    val innerBg = colors.bg.toComposeColor(alphaScale = 0.74f)

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
        val stackedHeader = widthClass != SpatialWidthClassV2.EXPANDED
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(surfaceColor)
                .border(2.dp, riskColor, cardShape)
                .padding(SpatialDesignTokensV2.spacing.cardPadLgDp.dp),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (stackedHeader) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ApprovalSheetHeaderTitle(copy, riskLabel, snapshot.risk, riskColor, colors)
                    ApprovalSheetHeaderQueue(item, copy, colors, Alignment.Start)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ApprovalSheetHeaderTitle(copy, riskLabel, snapshot.risk, riskColor, colors)
                    }
                    ApprovalSheetHeaderQueue(item, copy, colors, Alignment.End)
                }
            }
            Text(
                text = "${copy.sourceLabel}: ${snapshot.sourceDeviceName} · ${snapshot.sourceAgentId} (${snapshot.callerKind.name})",
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(innerShape)
                    .background(innerBg)
                    .padding(SpatialDesignTokensV2.spacing.cardPadSmDp.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${copy.toolLabel}: ${snapshot.canonicalToolName}",
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.telemetryMono,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${copy.argsPreviewLabel}: ${snapshot.redactedArgsPreview.ifBlank { "{}" }}",
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.telemetryMono,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (snapshot.tainted) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(innerShape)
                        .background(colors.warn.toComposeColor(alphaScale = 0.16f))
                        .border(1.dp, colors.warn.toComposeColor(alphaScale = 0.8f), innerShape)
                        .padding(SpatialDesignTokensV2.spacing.cardPadSmDp.dp),
                ) {
                    Text(
                        text = copy.taintedWarning,
                        color = colors.fg.toComposeColor(),
                        style = SpatialTypography.meta,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ApprovalSheetButton(
                    text = ApprovalSheetSpec.approveButtonLabel(item, language),
                    accent = if (item.approveEnabled) riskColor else colors.muted.toComposeColor(alphaScale = 0.7f),
                    enabled = item.approveEnabled,
                    onClick = onApprove,
                    modifier = Modifier.weight(1f),
                )
                ApprovalSheetButton(
                    text = copy.deny,
                    accent = colors.danger.toComposeColor(),
                    enabled = true,
                    onClick = onDeny,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = copy.hint,
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.badge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ApprovalSheetHeaderTitle(
    copy: ApprovalSheetCopy,
    riskLabel: String,
    risk: RiskTier,
    riskColor: Color,
    colors: SpatialColorTokensV2,
) {
    Text(
        text = copy.sheetTitle,
        color = colors.fg.toComposeColor(),
        style = SpatialTypography.cardTitle,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Text(
        text = "${copy.riskPrefix}: $riskLabel · ${risk.wireId}",
        color = riskColor,
        style = SpatialTypography.badge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ApprovalSheetHeaderQueue(
    item: ApprovalSheetQueueItem,
    copy: ApprovalSheetCopy,
    colors: SpatialColorTokensV2,
    horizontalAlignment: Alignment.Horizontal,
) {
    Column(
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "#${item.ordinal} · ${item.position}/${item.queueSize}",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${copy.remainingLabel}: ${ApprovalSheetSpec.remainingSeconds(item.expiryRemainingMs)}s",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ApprovalSheetButton(
    text: String,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardPillDp.dp)
    val fill = accent.copy(alpha = if (enabled) 0.22f else 0.08f)
    val borderColor = accent.copy(alpha = if (enabled) 0.9f else 0.35f)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill)
            .border(1.dp, borderColor, shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = text
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                vertical = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) colors.fg.toComposeColor() else colors.muted.toComposeColor(),
            style = SpatialTypography.buttonCompact,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
