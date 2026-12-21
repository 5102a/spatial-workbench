package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text

/**
 * WP-02B HITL approval card (UI component only).
 *
 * Boundary: this is UI pre-wiring against the frozen HITL contract types. The backend has NOT
 * enforced approvals (T+1 is not delivered): the Rust gateway / ApprovalBroker side is not a
 * security gate for these UI states, and this card must never be presented as one. The card
 * displays the boundary notice from [HitlApprovalSpec].
 *
 * Wiring (m3): [HitlApprovalCard] owns a [HitlApprovalCardController], which in turn owns one
 * [HitlApprovalSubmissionGuard] and one [HitlApprovalDecisionFlow] per request_id. Every approve,
 * deny and secondary-confirmation tap goes through the flow and guard; [onSubmit] is only invoked
 * inside the guard callback after expiry/idempotency checks. The [onSubmit] result is the status
 * the host adapter reports for the accepted decision.
 */
enum class HitlApprovalRisk(
    val wireId: String,
    val label: String,
    val tierCode: String,
    val marker: String,
    val requiresSecondaryConfirmation: Boolean,
) {
    LOW("low", "Low risk", "T0", "LOW", false),
    MEDIUM("medium", "Medium risk", "T1", "MED", false),
    HIGH("high", "High risk", "T2", "HIGH", true),
    CRITICAL("critical", "Critical risk", "T3", "CRIT", true),
    ;

    companion object {
        fun fromWireId(value: String): HitlApprovalRisk? =
            entries.firstOrNull { it.wireId == value }
    }
}

enum class HitlApprovalStatus(val wireId: String, val label: String) {
    PENDING("pending", "Pending"),
    APPROVED("approved", "Approved"),
    DENIED("denied", "Denied"),
    EXPIRED("expired", "Expired"),
}

enum class HitlApprovalDecision(val wireId: String) {
    APPROVE_ONCE("approve_once"),
    DENY("deny"),
}

data class HitlApprovalRequest(
    val requestId: String,
    val payloadSha256: String,
    val risk: HitlApprovalRisk,
    val title: String,
    val commandPreview: String,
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
    }
}

sealed interface HitlApprovalSubmitResult {
    data class Submitted(
        val requestId: String,
        val payloadSha256: String,
        val decision: HitlApprovalDecision,
        val status: HitlApprovalStatus,
    ) : HitlApprovalSubmitResult

    data class IdempotentReplay(
        val requestId: String,
        val payloadSha256: String,
        val decision: HitlApprovalDecision,
        val status: HitlApprovalStatus,
    ) : HitlApprovalSubmitResult

    data class Rejected(
        val code: String,
        val reason: String,
    ) : HitlApprovalSubmitResult

    data class Disabled(
        val reason: String,
    ) : HitlApprovalSubmitResult
}

/**
 * Pure decision/validation contract for the approval card. Risk is never encoded by color alone:
 * each risk carries a distinct label, tier code and marker in addition to its token color.
 */
object HitlApprovalSpec {
    /** T+1 backend enforcement is not delivered; this component is UI pre-wiring only. */
    const val BACKEND_ENFORCED: Boolean = false
    const val BOUNDARY_NOTICE_ZH: String = "仅 UI 预接线：后端未强制审批（T+1 未交付）"
    const val BOUNDARY_NOTICE_EN: String = "UI pre-wiring only: backend does not enforce approvals (T+1 not delivered)"

    const val T1_T2_TTL_MS: Long = 120_000L
    const val T3_TTL_MS: Long = 60_000L
    const val GRANT_TTL_MS: Long = 15_000L
    const val MAX_PENDING_APPROVALS: Int = 8
    const val MAX_PENDING_PER_TASK: Int = 1
    const val APPROVAL_BYPASS_REJECTED_CODE: String = "-32011"

    const val RISK_BADGE_BG_ALPHA: Float = 0.16f
    const val RISK_BADGE_BORDER_ALPHA: Float = 0.72f
    const val STATUS_BADGE_BG_ALPHA: Float = 0.14f
    const val STATUS_BADGE_BORDER_ALPHA: Float = 0.65f
    const val ACTION_ENABLED_BG_ALPHA: Float = 0.16f
    const val ACTION_DISABLED_BG_ALPHA: Float = 0.06f
    const val ACTION_ENABLED_BORDER_ALPHA: Float = 0.72f
    const val ACTION_DISABLED_BORDER_ALPHA: Float = 0.32f

    /** Action buttons use the mobile touch-target height from [SpatialControlScaleV2.SM]. */
    val actionButtonHeightDp: Int get() = SpatialControlScaleV2.SM.mobileHeightDp

    fun effectiveStatus(request: HitlApprovalRequest, nowUnixMs: Long): HitlApprovalStatus {
        if (request.status != HitlApprovalStatus.PENDING) return request.status
        val expiresAt = request.expiresAtUnixMs ?: return HitlApprovalStatus.PENDING
        return if (nowUnixMs >= expiresAt) HitlApprovalStatus.EXPIRED else HitlApprovalStatus.PENDING
    }

    fun canDecide(request: HitlApprovalRequest, nowUnixMs: Long): Boolean =
        effectiveStatus(request, nowUnixMs) == HitlApprovalStatus.PENDING

    fun requiresSecondaryConfirmation(
        request: HitlApprovalRequest,
        decision: HitlApprovalDecision,
    ): Boolean = decision == HitlApprovalDecision.APPROVE_ONCE && request.risk.requiresSecondaryConfirmation

    fun riskColor(risk: HitlApprovalRisk, theme: SpatialDesignThemeV2): SpatialColorTokenV2 {
        val colors = SpatialDesignTokensV2.themeFor(theme).colors
        return when (risk) {
            HitlApprovalRisk.LOW -> colors.muted
            HitlApprovalRisk.MEDIUM -> colors.accentCyan
            HitlApprovalRisk.HIGH -> colors.warn
            HitlApprovalRisk.CRITICAL -> colors.danger
        }
    }

    fun statusColor(status: HitlApprovalStatus, theme: SpatialDesignThemeV2): SpatialColorTokenV2 {
        val colors = SpatialDesignTokensV2.themeFor(theme).colors
        return when (status) {
            HitlApprovalStatus.PENDING -> colors.warn
            HitlApprovalStatus.APPROVED -> colors.success
            HitlApprovalStatus.DENIED -> colors.danger
            HitlApprovalStatus.EXPIRED -> colors.muted
        }
    }

    fun accessibilitySummary(
        request: HitlApprovalRequest,
        status: HitlApprovalStatus = request.status,
        awaitingSecondaryConfirmation: Boolean = false,
    ): String = buildString {
        append(request.risk.label)
        append(" ")
        append(request.risk.tierCode)
        append(", ")
        append(status.label)
        append(": ")
        append(request.title)
        if (request.summary.isNotBlank()) {
            append(". ")
            append(request.summary)
        }
        append(". Command preview: ")
        append(request.commandPreview)
        if (awaitingSecondaryConfirmation) append(". Secondary confirmation required")
    }
}

/**
 * Idempotency guard keyed by the caller-composed request scope.
 *
 * Scope note (m4): this guard stores records by [HitlApprovalRequest.requestId] only. The frozen
 * WP-00 decision requires the effective scope to be `session+caller_peer+task`; the caller
 * (WP-06 host adapter) must compose that scope into `requestId` before creating the request.
 *
 * Ordering contract: existing-record lookup happens BEFORE expiry/status checks. Replaying the
 * same `request_id`, `payload_sha256` and decision returns `IdempotentReplay` with the existing
 * pending or terminal status even if the approval has since expired or reached a terminal state,
 * and never invokes the submit callback again. A different payload hash or decision for the same
 * `request_id` is rejected with the frozen ApprovalBypassRejected code. A fresh request that is
 * non-pending or expired is disabled before the callback runs.
 */
class HitlApprovalSubmissionGuard(
    private val submitRequest: (HitlApprovalRequest, HitlApprovalDecision) -> HitlApprovalStatus,
) {
    private data class Record(
        val payloadSha256: String,
        val decision: HitlApprovalDecision,
        val status: HitlApprovalStatus,
    )

    private val lock = Any()
    private val records = LinkedHashMap<String, Record>()

    fun submit(
        request: HitlApprovalRequest,
        decision: HitlApprovalDecision,
        nowUnixMs: Long,
    ): HitlApprovalSubmitResult = synchronized(lock) {
        val existing = records[request.requestId]
        if (existing != null) {
            if (existing.payloadSha256 != request.payloadSha256) {
                return HitlApprovalSubmitResult.Rejected(
                    code = HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE,
                    reason = "payload_sha256_mismatch",
                )
            }
            if (existing.decision != decision) {
                return HitlApprovalSubmitResult.Rejected(
                    code = HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE,
                    reason = "decision_conflict",
                )
            }
            return HitlApprovalSubmitResult.IdempotentReplay(
                requestId = request.requestId,
                payloadSha256 = request.payloadSha256,
                decision = existing.decision,
                status = existing.status,
            )
        }
        val effectiveStatus = HitlApprovalSpec.effectiveStatus(request, nowUnixMs)
        if (effectiveStatus != HitlApprovalStatus.PENDING) {
            return HitlApprovalSubmitResult.Disabled("request_${effectiveStatus.wireId}")
        }
        val status = submitRequest(request, decision)
        records[request.requestId] = Record(
            payloadSha256 = request.payloadSha256,
            decision = decision,
            status = status,
        )
        HitlApprovalSubmitResult.Submitted(
            requestId = request.requestId,
            payloadSha256 = request.payloadSha256,
            decision = decision,
            status = status,
        )
    }

    fun statusFor(requestId: String): HitlApprovalStatus? = synchronized(lock) {
        records[requestId]?.status
    }
}

/**
 * Two-step local decision flow. T2/T3 approvals require an explicit second confirmation; low and
 * medium approvals submit on the first action. Deny is always single-step. Expired or terminal
 * requests are disabled before any callback is invoked.
 */
class HitlApprovalDecisionFlow(
    initialRequest: HitlApprovalRequest,
    private val guard: HitlApprovalSubmissionGuard,
) {
    var request: HitlApprovalRequest = initialRequest
        private set

    var awaitingSecondaryConfirmation: Boolean = false
        private set

    fun onDecisionTapped(
        decision: HitlApprovalDecision,
        nowUnixMs: Long,
    ): HitlApprovalSubmitResult? {
        val status = HitlApprovalSpec.effectiveStatus(request, nowUnixMs)
        if (status != HitlApprovalStatus.PENDING) {
            awaitingSecondaryConfirmation = false
            return HitlApprovalSubmitResult.Disabled("request_${status.wireId}")
        }
        if (HitlApprovalSpec.requiresSecondaryConfirmation(request, decision)) {
            awaitingSecondaryConfirmation = true
            return null
        }
        return submitNow(decision, nowUnixMs)
    }

    fun confirmSecondary(nowUnixMs: Long): HitlApprovalSubmitResult {
        if (!awaitingSecondaryConfirmation) {
            return HitlApprovalSubmitResult.Disabled("no_secondary_confirmation_pending")
        }
        awaitingSecondaryConfirmation = false
        return submitNow(HitlApprovalDecision.APPROVE_ONCE, nowUnixMs)
    }

    fun cancelSecondary() {
        awaitingSecondaryConfirmation = false
    }

    /**
     * Sync the latest host-side request into this flow without discarding the guard history.
     * A locally accepted terminal status is preserved when the host still echoes PENDING for the
     * same request_id + payload_sha256; a payload change is applied as-is so the next decision is
     * rejected by the guard as a payload mismatch rather than silently overwriting history.
     */
    fun updateRequest(newRequest: HitlApprovalRequest) {
        if (newRequest.requestId != request.requestId) {
            request = newRequest
            awaitingSecondaryConfirmation = false
            return
        }
        val payloadChanged = newRequest.payloadSha256 != request.payloadSha256
        val localStatus = request.status
        request = if (!payloadChanged &&
            newRequest.status == HitlApprovalStatus.PENDING &&
            localStatus != HitlApprovalStatus.PENDING
        ) {
            newRequest.copy(status = localStatus)
        } else {
            newRequest
        }
        if (payloadChanged) awaitingSecondaryConfirmation = false
    }

    private fun submitNow(
        decision: HitlApprovalDecision,
        nowUnixMs: Long,
    ): HitlApprovalSubmitResult {
        val result = guard.submit(request, decision, nowUnixMs)
        when (result) {
            is HitlApprovalSubmitResult.Submitted ->
                request = request.copy(status = result.status)
            is HitlApprovalSubmitResult.IdempotentReplay ->
                request = request.copy(status = result.status)
            is HitlApprovalSubmitResult.Rejected,
            is HitlApprovalSubmitResult.Disabled,
            -> Unit
        }
        return result
    }
}

/**
 * Card-side adapter that keeps one [HitlApprovalSubmissionGuard] across request updates and one
 * [HitlApprovalDecisionFlow] per request_id. The guard therefore sees repeated submissions for
 * the same request_id even when the host updates the payload; a payload mismatch is rejected with
 * -32011 instead of being hidden by a fresh guard instance.
 */
class HitlApprovalCardController(
    submitRequest: (HitlApprovalRequest, HitlApprovalDecision) -> HitlApprovalStatus,
) {
    private val guard = HitlApprovalSubmissionGuard(submitRequest)
    private val flows = LinkedHashMap<String, HitlApprovalDecisionFlow>()

    fun flowFor(request: HitlApprovalRequest): HitlApprovalDecisionFlow {
        val existing = flows[request.requestId]
        if (existing != null) {
            existing.updateRequest(request)
            return existing
        }
        return HitlApprovalDecisionFlow(request, guard).also { flow ->
            flows[request.requestId] = flow
        }
    }
}

@Composable
fun HitlApprovalCard(
    request: HitlApprovalRequest,
    nowUnixMs: Long,
    onSubmit: (HitlApprovalRequest, HitlApprovalDecision) -> HitlApprovalStatus,
    modifier: Modifier = Modifier,
    theme: SpatialDesignThemeV2 = SpatialDesignTokensV2.defaultTheme,
) {
    val colors = SpatialDesignTokensV2.themeFor(theme).colors
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp)
    val cardPadding = SpatialDesignTokensV2.spacing.cardPadSmDp.dp
    val currentOnSubmit = rememberUpdatedState(onSubmit)
    val controller = remember {
        HitlApprovalCardController { req, decision ->
            currentOnSubmit.value(req, decision)
        }
    }
    val flow = controller.flowFor(request)
    val currentRequest = flow.request
    val status = HitlApprovalSpec.effectiveStatus(currentRequest, nowUnixMs)
    val canDecide = status == HitlApprovalStatus.PENDING
    val riskColor = HitlApprovalSpec.riskColor(currentRequest.risk, theme)
    val statusColor = HitlApprovalSpec.statusColor(status, theme)
    var awaitingConfirmation by remember(request.requestId, request.payloadSha256) {
        mutableStateOf(flow.awaitingSecondaryConfirmation)
    }
    var lastResult by remember(request.requestId, request.payloadSha256) {
        mutableStateOf<HitlApprovalSubmitResult?>(null)
    }
    val resultNotice = when (val result = lastResult) {
        is HitlApprovalSubmitResult.Submitted -> "Submitted: ${result.status.label}"
        is HitlApprovalSubmitResult.IdempotentReplay -> "Idempotent replay: ${result.status.label}"
        is HitlApprovalSubmitResult.Rejected -> "Rejected (${result.code}): ${result.reason}"
        is HitlApprovalSubmitResult.Disabled -> "Disabled: ${result.reason}"
        null -> null
    }
    val compactGap = SpatialDesignTokensV2.spacing.inlineIconTextDp.dp
    val controlGap = SpatialDesignTokensV2.spacing.siblingControlsDp.dp
    val cardGap = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp
    val microGap = SpatialDesignTokensV2.spacing.scaleDp.first().dp

    val titleStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.cardTitle.fontSizeSp.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.cardTitle.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.cardTitle.lineHeightMultiplier
            ).sp,
    )
    val bodyStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.body.fontSizeSp.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.body.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.body.lineHeightMultiplier
            ).sp,
    )
    val metaStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.caption.fontSizeSp.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.caption.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.caption.lineHeightMultiplier
            ).sp,
    )
    val monoStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontFeatureSettings = "tnum",
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.telemetryMono.fontSizeSp.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.telemetryMono.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.telemetryMono.lineHeightMultiplier
            ).sp,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface.rgba.toComposeColor())
            .border(1.dp, colors.border.rgba.toComposeColor(), shape)
            .padding(cardPadding),
        verticalArrangement = Arrangement.spacedBy(cardGap),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = HitlApprovalSpec.accessibilitySummary(
                        request = currentRequest,
                        status = status,
                        awaitingSecondaryConfirmation = awaitingConfirmation,
                    )
                },
            verticalArrangement = Arrangement.spacedBy(compactGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(controlGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp))
                        .background(
                            riskColor.rgba.toComposeColor(
                                alphaScale = HitlApprovalSpec.RISK_BADGE_BG_ALPHA,
                            ),
                        )
                        .border(
                            width = 1.dp,
                            color = riskColor.rgba.toComposeColor(
                                alphaScale = HitlApprovalSpec.RISK_BADGE_BORDER_ALPHA,
                            ),
                            shape = RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp),
                        )
                        .padding(horizontal = controlGap, vertical = microGap),
                ) {
                    Text(
                        text = "${currentRequest.risk.marker} · ${currentRequest.risk.tierCode} · ${currentRequest.risk.label}",
                        color = riskColor.rgba.toComposeColor(),
                        style = metaStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp))
                        .background(
                            statusColor.rgba.toComposeColor(
                                alphaScale = HitlApprovalSpec.STATUS_BADGE_BG_ALPHA,
                            ),
                        )
                        .border(
                            width = 1.dp,
                            color = statusColor.rgba.toComposeColor(
                                alphaScale = HitlApprovalSpec.STATUS_BADGE_BORDER_ALPHA,
                            ),
                            shape = RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp),
                        )
                        .padding(horizontal = controlGap, vertical = microGap),
                ) {
                    Text(
                        text = status.label,
                        color = statusColor.rgba.toComposeColor(),
                        style = metaStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = currentRequest.title,
                color = colors.fg.rgba.toComposeColor(),
                style = titleStyle,
            )
            if (currentRequest.summary.isNotBlank()) {
                Text(
                    text = currentRequest.summary,
                    color = colors.fg2.rgba.toComposeColor(),
                    style = bodyStyle,
                )
            }
            if (currentRequest.sourceDevice.isNotBlank() || currentRequest.targetDevice.isNotBlank()) {
                Text(
                    text = "${currentRequest.sourceDevice} → ${currentRequest.targetDevice}",
                    color = colors.muted.rgba.toComposeColor(),
                    style = metaStyle,
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.cardSmDp.dp))
                    .background(colors.bg.rgba.toComposeColor())
                    .border(
                        width = 1.dp,
                        color = colors.border.rgba.toComposeColor(),
                        shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardSmDp.dp),
                    )
                    .padding(horizontal = cardGap, vertical = controlGap),
                verticalArrangement = Arrangement.spacedBy(microGap),
            ) {
                Text(
                    text = "Command preview",
                    color = colors.muted.rgba.toComposeColor(),
                    style = metaStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = currentRequest.commandPreview,
                    color = colors.fg2.rgba.toComposeColor(),
                    style = monoStyle,
                )
            }
            Text(
                text = "${HitlApprovalSpec.BOUNDARY_NOTICE_ZH} · ${HitlApprovalSpec.BOUNDARY_NOTICE_EN}",
                color = colors.warn.rgba.toComposeColor(),
                style = metaStyle,
            )
        }

        if (awaitingConfirmation) {
            Text(
                text = "High-risk approval requires a second confirmation step.",
                color = colors.warn.rgba.toComposeColor(),
                style = metaStyle,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(controlGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ApprovalActionButton(
                    label = "Confirm approve once",
                    enabled = canDecide,
                    accent = riskColor,
                    theme = theme,
                    onClick = {
                        val result = flow.confirmSecondary(nowUnixMs)
                        lastResult = result
                        awaitingConfirmation = flow.awaitingSecondaryConfirmation
                    },
                )
                ApprovalActionButton(
                    label = "Cancel",
                    enabled = true,
                    accent = colors.muted,
                    theme = theme,
                    onClick = {
                        flow.cancelSecondary()
                        awaitingConfirmation = false
                        lastResult = null
                    },
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(controlGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ApprovalActionButton(
                    label = "Approve once",
                    enabled = canDecide,
                    accent = riskColor,
                    theme = theme,
                    onClick = {
                        val result = flow.onDecisionTapped(
                            HitlApprovalDecision.APPROVE_ONCE,
                            nowUnixMs,
                        )
                        lastResult = result
                        awaitingConfirmation = flow.awaitingSecondaryConfirmation
                    },
                )
                ApprovalActionButton(
                    label = "Deny",
                    enabled = canDecide,
                    accent = colors.muted,
                    theme = theme,
                    onClick = {
                        val result = flow.onDecisionTapped(
                            HitlApprovalDecision.DENY,
                            nowUnixMs,
                        )
                        lastResult = result
                        awaitingConfirmation = flow.awaitingSecondaryConfirmation
                    },
                )
            }
        }
        resultNotice?.let { notice ->
            val noticeColor = if (
                lastResult is HitlApprovalSubmitResult.Rejected ||
                lastResult is HitlApprovalSubmitResult.Disabled
            ) {
                colors.warn
            } else {
                colors.muted
            }
            Text(
                text = notice,
                color = noticeColor.rgba.toComposeColor(),
                style = metaStyle,
            )
        }
    }
}

@Composable
private fun ApprovalActionButton(
    label: String,
    enabled: Boolean,
    accent: SpatialColorTokenV2,
    theme: SpatialDesignThemeV2,
    onClick: () -> Unit,
) {
    val colors = SpatialDesignTokensV2.themeFor(theme).colors
    val control = SpatialControlScaleV2.SM
    val shape = RoundedCornerShape(control.cornerRadiusDp.dp)
    val textColor = if (enabled) colors.fg else colors.muted
    val borderColor = if (enabled) accent else colors.muted
    val backgroundAlpha = if (enabled) {
        HitlApprovalSpec.ACTION_ENABLED_BG_ALPHA
    } else {
        HitlApprovalSpec.ACTION_DISABLED_BG_ALPHA
    }
    val borderAlpha = if (enabled) {
        HitlApprovalSpec.ACTION_ENABLED_BORDER_ALPHA
    } else {
        HitlApprovalSpec.ACTION_DISABLED_BORDER_ALPHA
    }
    val buttonStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.control.fontSizeSp.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.control.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.control.lineHeightMultiplier
            ).sp,
    )
    Box(
        modifier = Modifier
            .heightIn(min = HitlApprovalSpec.actionButtonHeightDp.dp)
            .clip(shape)
            .background(borderColor.rgba.toComposeColor(alphaScale = backgroundAlpha))
            .border(
                width = 1.dp,
                color = borderColor.rgba.toComposeColor(alphaScale = borderAlpha),
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
            }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = control.horizontalPaddingDp.dp, vertical = 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor.rgba.toComposeColor(),
            style = buttonStyle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
