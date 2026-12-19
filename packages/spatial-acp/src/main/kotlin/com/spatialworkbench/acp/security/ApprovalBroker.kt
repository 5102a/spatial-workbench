package com.spatialworkbench.acp.security

import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.ApprovalChannel
import com.spatialworkbench.acp.ApprovalDecision
import com.spatialworkbench.acp.ApprovalDecisionValue
import com.spatialworkbench.acp.ApprovalRequest
import com.spatialworkbench.acp.ApprovalState
import com.spatialworkbench.acp.CallerKind
import com.spatialworkbench.acp.ExecutionContext
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.agentcore.json.JsonObject

sealed interface ApprovalCreateResult {
    data class Ready(val request: ApprovalRequest, val reused: Boolean) : ApprovalCreateResult
    data class LimitExceeded(val reasonCode: String, val message: String) : ApprovalCreateResult
    data class Rejected(val reasonCode: String, val message: String) : ApprovalCreateResult
    data class AuditFailed(val error: String) : ApprovalCreateResult
}

sealed interface ApprovalTransitionResult {
    data class Updated(val request: ApprovalRequest) : ApprovalTransitionResult
    data class Rejected(val reasonCode: String, val message: String) : ApprovalTransitionResult
}

sealed interface ApprovalConsumeResult {
    data class Consumed(val request: ApprovalRequest) : ApprovalConsumeResult
    data class Rejected(val reasonCode: String, val message: String) : ApprovalConsumeResult
}

/**
 * Server-owned HITL approval store and atomic state machine.
 *
 * Security invariants:
 * - Strictly `approve_once` (no session-level approval cache, Decision #4).
 * - Physical button/controller channel required; voice/remote approvals rejected (Decision #3).
 * - HMAC-SHA256 binding over approval identity, caller, tool, canonical args SHA-256, risk, nonce, and TTL.
 * - Atomic CAS transitions; `APPROVED -> CONSUMED` succeeds at most once even under concurrency.
 * - Terminal states (`DENIED`, `EXPIRED`, `CANCELED`, `EXECUTED_OK`, `EXECUTED_ERR`) never revert.
 * - Task cancellation atomically cancels linked `PENDING` and `APPROVED` records.
 *
 * Boundary note (M10): this pure-JVM broker validates a process-local host UI session token
 * and the physical-channel claim. It cannot independently attest that a human operated a
 * physical button/gamepad; the app/host approval UI must keep [uiSessionToken] private and
 * mint [ApprovalDecision] only from the real physical-input path.
 *
 * Cancellation boundary (L1): [cancelForTask] cancels only not-yet-consumed `PENDING`/`APPROVED`
 * grants. Once [consumeForExecution] succeeds, an in-flight handler is not interrupted; `CONSUMED`
 * remains terminal while execution completes.
 */
class ApprovalBroker(
    private val auditLogger: TamperEvidentAuditLogger = TamperEvidentAuditLogger(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val targetDeviceName: String = "Pico Space Pro",
    private val t1T2TtlMs: Long = DEFAULT_T1_T2_TTL_MS,
    private val t3TtlMs: Long = DEFAULT_T3_TTL_MS,
    private val grantTtlMs: Long = DEFAULT_GRANT_TTL_MS,
    private val maxPendingApprovals: Int = MAX_PENDING_APPROVALS,
    private val hmacKey: ByteArray = CanonicalJsonHasher.randomBytes(32),
    private val uiSessionToken: String = CanonicalJsonHasher.randomHex(32),
) {
    private data class StoredApproval(
        val request: ApprovalRequest,
        val approvedExpiresAtUnixMs: Long? = null,
    )

    private val lock = Any()
    private val approvals = LinkedHashMap<String, StoredApproval>()
    private val pendingByIdempotencyKey = HashMap<String, String>()

    /**
     * Returns the process-local token bound exclusively to the trusted host approval UI.
     * Never expose this value over ACP, A2A, MCP, or WebView channels.
     */
    fun hostUiSessionToken(): String = uiSessionToken

    fun createOrReusePending(
        ctx: ExecutionContext,
        canonicalTool: String,
        effect: AcpEffectClass,
        risk: RiskTier,
        argsSha256: String,
        previewRedacted: String,
        summary: String,
        sourceDeviceName: String = ctx.callerPeerId,
    ): ApprovalCreateResult {
        val idempKey = ctx.idempotencyKey?.takeIf { it.isNotBlank() }
            ?: CanonicalJsonHasher.sha256Hex(
                listOf(ctx.taskId, ctx.callerPeerId, ctx.callerAgentId, canonicalTool, argsSha256).joinToString("|"),
            )

        synchronized(lock) {
            val now = clock()
            if (!sweepExpiredLocked(now)) {
                return ApprovalCreateResult.AuditFailed("AUDIT_WRITE_FAILED")
            }

            val existingId = pendingByIdempotencyKey[idempKey]
            if (existingId != null) {
                val existing = approvals[existingId]
                if (existing != null &&
                    existing.request.state == ApprovalState.PENDING &&
                    existing.request.expiresAtUnixMs > now &&
                    existing.request.toolName == canonicalTool &&
                    existing.request.callerKind == ctx.callerKind &&
                    existing.request.callerPeerId == ctx.callerPeerId &&
                    existing.request.callerAgentId == ctx.callerAgentId &&
                    existing.request.taskId == ctx.taskId &&
                    existing.request.contextId == ctx.contextId &&
                    existing.request.tainted == ctx.tainted &&
                    existing.request.hopCount == ctx.hopCount &&
                    existing.request.effect == effect &&
                    existing.request.risk == risk &&
                    CanonicalJsonHasher.constantTimeEquals(existing.request.canonicalArgsSha256, argsSha256)
                ) {
                    return ApprovalCreateResult.Ready(existing.request, reused = true)
                }
                val auditRes = auditLogger.record(
                    AuditEventInput(
                        traceId = ctx.traceId,
                        taskId = ctx.taskId,
                        contextId = ctx.contextId,
                        approvalId = existingId,
                        callerKind = ctx.callerKind,
                        callerPeerId = ctx.callerPeerId,
                        callerAgentId = ctx.callerAgentId,
                        tainted = ctx.tainted,
                        toolName = canonicalTool,
                        effect = effect,
                        risk = risk,
                        decision = "APPROVAL_REQUEST_REJECTED",
                        reasonCode = "IDEMPOTENCY_KEY_CONFLICT",
                        canonicalArgsSha256 = argsSha256,
                        argsPreviewRedacted = previewRedacted,
                        outcome = "BLOCKED",
                        errorCode = "IDEMPOTENCY_KEY_CONFLICT",
                    ),
                    failClosed = true,
                )
                if (auditRes.isFailure) {
                    return ApprovalCreateResult.AuditFailed("AUDIT_WRITE_FAILED")
                }
                return ApprovalCreateResult.Rejected(
                    reasonCode = "IDEMPOTENCY_KEY_CONFLICT",
                    message = "Idempotency key is already bound to a different pending approval request",
                )
            }

            // AD HITL-01 T+0 alignment: max 1 pending approval per task and MAX_PENDING_APPROVALS per host.
            val hasPendingForTask = ctx.taskId.isNotBlank() && approvals.values.any {
                it.request.state == ApprovalState.PENDING && it.request.taskId == ctx.taskId
            }
            if (hasPendingForTask) {
                val auditRes = auditLogger.record(
                    AuditEventInput(
                        traceId = ctx.traceId,
                        taskId = ctx.taskId,
                        contextId = ctx.contextId,
                        callerKind = ctx.callerKind,
                        callerPeerId = ctx.callerPeerId,
                        callerAgentId = ctx.callerAgentId,
                        tainted = ctx.tainted,
                        toolName = canonicalTool,
                        effect = effect,
                        risk = risk,
                        decision = "APPROVAL_LIMIT_EXCEEDED",
                        reasonCode = "MAX_PENDING_PER_TASK_EXCEEDED",
                        canonicalArgsSha256 = argsSha256,
                        argsPreviewRedacted = previewRedacted,
                        outcome = "BLOCKED",
                        errorCode = "MAX_PENDING_PER_TASK_EXCEEDED",
                    ),
                    failClosed = true,
                )
                if (auditRes.isFailure) {
                    return ApprovalCreateResult.AuditFailed("AUDIT_WRITE_FAILED")
                }
                return ApprovalCreateResult.LimitExceeded(
                    reasonCode = "MAX_PENDING_PER_TASK_EXCEEDED",
                    message = "Task '${ctx.taskId}' already has a pending approval request",
                )
            }
            val pendingCount = approvals.values.count { it.request.state == ApprovalState.PENDING }
            if (pendingCount >= maxPendingApprovals) {
                val auditRes = auditLogger.record(
                    AuditEventInput(
                        traceId = ctx.traceId,
                        taskId = ctx.taskId,
                        contextId = ctx.contextId,
                        callerKind = ctx.callerKind,
                        callerPeerId = ctx.callerPeerId,
                        callerAgentId = ctx.callerAgentId,
                        tainted = ctx.tainted,
                        toolName = canonicalTool,
                        effect = effect,
                        risk = risk,
                        decision = "APPROVAL_LIMIT_EXCEEDED",
                        reasonCode = "MAX_PENDING_APPROVALS_EXCEEDED",
                        canonicalArgsSha256 = argsSha256,
                        argsPreviewRedacted = previewRedacted,
                        outcome = "BLOCKED",
                        errorCode = "MAX_PENDING_APPROVALS_EXCEEDED",
                    ),
                    failClosed = true,
                )
                if (auditRes.isFailure) {
                    return ApprovalCreateResult.AuditFailed("AUDIT_WRITE_FAILED")
                }
                return ApprovalCreateResult.LimitExceeded(
                    reasonCode = "MAX_PENDING_APPROVALS_EXCEEDED",
                    message = "Pending approval queue is full ($maxPendingApprovals)",
                )
            }

            val approvalId = "appr_${CanonicalJsonHasher.randomHex(12)}"
            val nonce = CanonicalJsonHasher.randomHex(16)
            val ttlMs = if (risk == RiskTier.T3_DESTRUCTIVE_OR_CONTROL) t3TtlMs else t1T2TtlMs
            val expiresAt = now + ttlMs
            val bindingMac = computeBindingMac(
                approvalId = approvalId,
                taskId = ctx.taskId,
                contextId = ctx.contextId,
                callerKind = ctx.callerKind,
                callerPeerId = ctx.callerPeerId,
                callerAgentId = ctx.callerAgentId,
                toolName = canonicalTool,
                effect = effect,
                canonicalArgsSha256 = argsSha256,
                risk = risk,
                tainted = ctx.tainted,
                hopCount = ctx.hopCount,
                nonce = nonce,
                expiresAtUnixMs = expiresAt,
            )
            val safeSource = SensitiveRedactor.redactText(sourceDeviceName, 64)
            val title = SensitiveRedactor.redactText("Confirm $canonicalTool (${risk.wireId})", 96)
            val safeSummary = SensitiveRedactor.redactText(summary, 256)
            val req = ApprovalRequest(
                approvalId = approvalId,
                traceId = ctx.traceId,
                taskId = ctx.taskId,
                contextId = ctx.contextId,
                callerKind = ctx.callerKind,
                callerPeerId = ctx.callerPeerId,
                callerAgentId = ctx.callerAgentId,
                sourceDeviceName = safeSource,
                targetDeviceName = targetDeviceName,
                toolName = canonicalTool,
                effect = effect,
                risk = risk,
                canonicalArgsSha256 = argsSha256,
                argsPreviewRedacted = previewRedacted,
                title = title,
                summary = safeSummary,
                tainted = ctx.tainted,
                nonce = nonce,
                idempotencyKey = idempKey,
                allowedDecisions = listOf(
                    ApprovalDecisionValue.APPROVE_ONCE.wireId,
                    ApprovalDecisionValue.DENY.wireId,
                ),
                createdAtUnixMs = now,
                expiresAtUnixMs = expiresAt,
                state = ApprovalState.PENDING,
                bindingMac = bindingMac,
                hopCount = ctx.hopCount,
            )

            val auditRes = auditLogger.record(
                AuditEventInput(
                    traceId = ctx.traceId,
                    taskId = ctx.taskId,
                    contextId = ctx.contextId,
                    approvalId = approvalId,
                    callerKind = ctx.callerKind,
                    callerPeerId = ctx.callerPeerId,
                    callerAgentId = ctx.callerAgentId,
                    tainted = ctx.tainted,
                    toolName = canonicalTool,
                    effect = effect,
                    risk = risk,
                    decision = "APPROVAL_REQUESTED",
                    reasonCode = if (ctx.tainted) "TAINTED_HITL" else "HITL_REQUIRED",
                    canonicalArgsSha256 = argsSha256,
                    argsPreviewRedacted = previewRedacted,
                    outcome = "AWAITING_APPROVAL",
                ),
                failClosed = true,
            )
            if (auditRes.isFailure) {
                return ApprovalCreateResult.AuditFailed(
                    "AUDIT_WRITE_FAILED",
                )
            }

            approvals[approvalId] = StoredApproval(req)
            pendingByIdempotencyKey[idempKey] = approvalId
            return ApprovalCreateResult.Ready(req, reused = false)
        }
    }

    fun submitDecision(
        decision: ApprovalDecision,
        ctx: ExecutionContext? = null,
    ): ApprovalTransitionResult {
        synchronized(lock) {
            val now = clock()
            val stored = approvals[decision.approvalId]
            val decisionRejected: (ApprovalTransitionResult.Rejected) -> ApprovalTransitionResult.Rejected = { rej ->
                val auditOk = recordDecisionRejectionLocked(stored?.request, decision.approvalId, rej.reasonCode, ctx)
                if (auditOk) rej else ApprovalTransitionResult.Rejected(
                    reasonCode = "AUDIT_WRITE_FAILED",
                    message = "Audit write failed; approval decision aborted (fail-closed)",
                )
            }

            // Decision #3: physical button/controller confirmation only; voice & remote forbidden.
            if (decision.channel != ApprovalChannel.PHYSICAL_INPUT) {
                val reason = if (decision.channel == ApprovalChannel.VOICE) {
                    "VOICE_APPROVAL_FORBIDDEN"
                } else {
                    "APPROVAL_CHANNEL_FORBIDDEN"
                }
                return decisionRejected(
                    ApprovalTransitionResult.Rejected(
                        reasonCode = reason,
                        message = "Only physical host UI input may approve or deny requests",
                    ),
                )
            }
            if (!CanonicalJsonHasher.constantTimeEquals(decision.approverSessionProof, uiSessionToken)) {
                return decisionRejected(
                    ApprovalTransitionResult.Rejected(
                        reasonCode = "INVALID_APPROVER_TOKEN",
                        message = "Untrusted approval session proof rejected",
                    ),
                )
            }
            if (stored == null) {
                return decisionRejected(
                    ApprovalTransitionResult.Rejected("APPROVAL_NOT_FOUND", "Unknown approval id"),
                )
            }
            val req = stored.request

            if (req.state != ApprovalState.PENDING) {
                return decisionRejected(
                    ApprovalTransitionResult.Rejected(
                        reasonCode = stateMismatchCode(req.state),
                        message = "Approval is in state '${req.state.wireId}'",
                    ),
                )
            }
            if (now >= req.expiresAtUnixMs) {
                val expired = req.copy(state = ApprovalState.EXPIRED)
                val auditRes = recordLifecycleAudit(
                    expired,
                    "APPROVAL_EXPIRED",
                    "TTL_EXCEEDED",
                    "EXPIRED",
                    failClosed = true,
                )
                if (auditRes.isFailure) {
                    return ApprovalTransitionResult.Rejected(
                        "AUDIT_WRITE_FAILED",
                        "Audit write failed; approval expiry aborted (fail-closed)",
                    )
                }
                approvals[req.approvalId] = StoredApproval(expired)
                pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                return ApprovalTransitionResult.Rejected("APPROVAL_EXPIRED", "Approval request expired")
            }
            if (!CanonicalJsonHasher.constantTimeEquals(req.nonce, decision.nonce)) {
                return decisionRejected(
                    ApprovalTransitionResult.Rejected("APPROVAL_NONCE_MISMATCH", "Approval nonce mismatch"),
                )
            }
            if (!verifyBindingMac(req)) {
                return decisionRejected(
                    ApprovalTransitionResult.Rejected("APPROVAL_BINDING_MISMATCH", "Approval MAC verification failed"),
                )
            }

            return when (decision.decision) {
                ApprovalDecisionValue.DENY -> {
                    val denied = req.copy(state = ApprovalState.DENIED)
                    val auditRes = recordLifecycleAudit(
                        denied,
                        "APPROVAL_DENIED",
                        "USER_DENIED",
                        "BLOCKED",
                        failClosed = true,
                    )
                    if (auditRes.isFailure) {
                        return ApprovalTransitionResult.Rejected(
                            "AUDIT_WRITE_FAILED",
                            "Audit write failed; approval remains pending (fail-closed)",
                        )
                    }
                    approvals[req.approvalId] = StoredApproval(denied)
                    pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                    ApprovalTransitionResult.Updated(denied)
                }
                ApprovalDecisionValue.APPROVE_ONCE -> {
                    val approved = req.copy(state = ApprovalState.APPROVED)
                    val auditRes = recordLifecycleAudit(
                        approved,
                        decision = "APPROVAL_APPROVED",
                        reasonCode = "USER_APPROVED_ONCE",
                        outcome = "APPROVED",
                        failClosed = true,
                    )
                    if (auditRes.isFailure) {
                        return ApprovalTransitionResult.Rejected(
                            reasonCode = "AUDIT_WRITE_FAILED",
                            message = "Audit write failed; approval remains pending (fail-closed)",
                        )
                    }
                    val approvedExp = minOf(req.expiresAtUnixMs, now + grantTtlMs)
                    approvals[req.approvalId] = StoredApproval(approved, approvedExpiresAtUnixMs = approvedExp)
                    pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                    ApprovalTransitionResult.Updated(approved)
                }
            }
        }
    }

    /**
     * Atomically verify and consume an `APPROVED` grant for a single tool execution.
     *
     * Verifies caller identity, task ID, tool name, canonical arguments SHA-256, HMAC, and TTL.
     * Also verifies both directions of `tainted` and the policy-relevant `hopCount`.
     * Never reverts from `CONSUMED` back to `APPROVED`, even if tool execution fails.
     */
    fun consumeForExecution(
        grantId: String,
        ctx: ExecutionContext,
        canonicalTool: String,
        actualArgs: JsonObject,
    ): ApprovalConsumeResult {
        val actualArgsHash = CanonicalJsonHasher.canonicalJsonSha256(actualArgs)
        val actualPreview = SensitiveRedactor.redactArgsPreview(canonicalTool, actualArgs)
        synchronized(lock) {
            val now = clock()
            val stored = approvals[grantId]
            if (stored == null) {
                val auditRes = recordUnboundRejectionAudit(
                    ctx = ctx,
                    approvalId = grantId,
                    canonicalTool = canonicalTool,
                    argsHash = actualArgsHash,
                    previewRedacted = actualPreview,
                    decision = "APPROVAL_CONSUME_REJECTED",
                    reasonCode = "APPROVAL_NOT_FOUND",
                )
                return if (auditRes.isFailure) {
                    ApprovalConsumeResult.Rejected("AUDIT_WRITE_FAILED", "Audit write failed (fail-closed)")
                } else {
                    ApprovalConsumeResult.Rejected("APPROVAL_NOT_FOUND", "Unknown approval grant")
                }
            }
            val req = stored.request

            val effectiveExpiry = stored.approvedExpiresAtUnixMs?.let { minOf(req.expiresAtUnixMs, it) }
                ?: req.expiresAtUnixMs
            if ((req.state == ApprovalState.PENDING || req.state == ApprovalState.APPROVED) &&
                now >= effectiveExpiry
            ) {
                val expired = req.copy(state = ApprovalState.EXPIRED)
                val auditRes = recordAttemptAudit(
                    req = expired,
                    ctx = ctx,
                    canonicalTool = canonicalTool,
                    argsHash = actualArgsHash,
                    previewRedacted = actualPreview,
                    decision = "APPROVAL_EXPIRED",
                    reasonCode = "GRANT_TTL_EXCEEDED",
                    outcome = "EXPIRED",
                )
                if (auditRes.isFailure) {
                    return ApprovalConsumeResult.Rejected("AUDIT_WRITE_FAILED", "Audit write failed (fail-closed)")
                }
                approvals[req.approvalId] = StoredApproval(expired)
                pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                return ApprovalConsumeResult.Rejected(
                    reasonCode = "APPROVAL_EXPIRED",
                    message = "Approval grant expired",
                )
            }

            if (req.state != ApprovalState.APPROVED) {
                val reason = stateMismatchCode(req.state)
                val auditRes = recordAttemptAudit(
                    req = req,
                    ctx = ctx,
                    canonicalTool = canonicalTool,
                    argsHash = actualArgsHash,
                    previewRedacted = actualPreview,
                    decision = if (reason == "APPROVAL_ALREADY_CONSUMED") "APPROVAL_REPLAY_BLOCKED" else "APPROVAL_CONSUME_REJECTED",
                    reasonCode = reason,
                )
                if (auditRes.isFailure) {
                    return ApprovalConsumeResult.Rejected("AUDIT_WRITE_FAILED", "Audit write failed (fail-closed)")
                }
                return ApprovalConsumeResult.Rejected(
                    reasonCode = reason,
                    message = "Approval grant is in state '${req.state.wireId}'",
                )
            }

            val callerMatches = req.callerKind == ctx.callerKind &&
                req.callerPeerId == ctx.callerPeerId &&
                req.callerAgentId == ctx.callerAgentId &&
                req.taskId == ctx.taskId &&
                req.contextId == ctx.contextId &&
                req.tainted == ctx.tainted &&
                req.hopCount == ctx.hopCount
            val toolMatches = req.toolName == canonicalTool
            val argsMatch = CanonicalJsonHasher.constantTimeEquals(req.canonicalArgsSha256, actualArgsHash)
            val macMatches = verifyBindingMac(req)

            if (!callerMatches || !toolMatches || !argsMatch || !macMatches) {
                val auditRes = recordAttemptAudit(
                    req = req,
                    ctx = ctx,
                    canonicalTool = canonicalTool,
                    argsHash = actualArgsHash,
                    previewRedacted = actualPreview,
                    decision = "APPROVAL_REPLAY_BLOCKED",
                    reasonCode = "APPROVAL_BINDING_MISMATCH",
                )
                if (auditRes.isFailure) {
                    return ApprovalConsumeResult.Rejected("AUDIT_WRITE_FAILED", "Audit write failed (fail-closed)")
                }
                return ApprovalConsumeResult.Rejected(
                    reasonCode = "APPROVAL_BINDING_MISMATCH",
                    message = "Approval binding mismatch (caller, taint, hop, tool, args hash, or MAC)",
                )
            }

            val consumed = req.copy(state = ApprovalState.CONSUMED)
            val auditRes = recordLifecycleAudit(
                consumed,
                decision = "APPROVAL_CONSUMED",
                reasonCode = "GRANT_CONSUMED_ONCE",
                outcome = "CONSUMED",
                failClosed = true,
            )
            if (auditRes.isFailure) {
                return ApprovalConsumeResult.Rejected(
                    reasonCode = "AUDIT_WRITE_FAILED",
                    message = "Audit write failed; approval grant not consumed (fail-closed)",
                )
            }
            approvals[req.approvalId] = StoredApproval(consumed, approvedExpiresAtUnixMs = effectiveExpiry)
            return ApprovalConsumeResult.Consumed(consumed)
        }
    }

    /**
     * Records the tool outcome for a consumed approval. The state transition and audit write
     * are fail-closed: if the audit cannot be persisted, the state is left `CONSUMED` and a
     * failure is returned so callers can surface `AUDIT_WRITE_FAILED`.
     */
    fun markExecutionOutcome(approvalId: String, ok: Boolean): Result<ApprovalRequest> =
        markExecutionOutcome(approvalId, ok, null)

    /**
     * Context-aware outcome transition. Supply the original execution context so rejected
     * outcome attempts retain the real trace/task/context/caller identity.
     */
    fun markExecutionOutcome(
        approvalId: String,
        ok: Boolean,
        ctx: ExecutionContext?,
    ): Result<ApprovalRequest> = synchronized(lock) {
        val stored = approvals[approvalId]
            ?: run {
                val auditRes = recordUnboundRejectionAudit(
                    ctx = ctx ?: ExecutionContext.localUserUi(),
                    approvalId = approvalId,
                    canonicalTool = "approval.outcome",
                    argsHash = CanonicalJsonHasher.sha256Hex("approval-outcome|$approvalId"),
                    previewRedacted = SensitiveRedactor.redactText("approvalId=$approvalId", 128),
                    decision = "APPROVAL_OUTCOME_REJECTED",
                    reasonCode = "APPROVAL_NOT_FOUND",
                )
                return@synchronized Result.failure(
                    IllegalStateException(
                        if (auditRes.isFailure) "AUDIT_WRITE_FAILED" else "APPROVAL_NOT_FOUND",
                    ),
                )
            }
        if (stored.request.state != ApprovalState.CONSUMED) {
            val req = stored.request
            val auditRes = recordAttemptAudit(
                req = req,
                ctx = ctx ?: ExecutionContext(
                    traceId = req.traceId,
                    taskId = req.taskId,
                    contextId = req.contextId,
                    callerKind = req.callerKind,
                    callerPeerId = req.callerPeerId,
                    callerAgentId = req.callerAgentId,
                    hopCount = req.hopCount,
                    tainted = req.tainted,
                ),
                canonicalTool = req.toolName,
                argsHash = req.canonicalArgsSha256,
                previewRedacted = req.argsPreviewRedacted,
                decision = "APPROVAL_OUTCOME_REJECTED",
                reasonCode = "APPROVAL_NOT_CONSUMED",
            )
            return@synchronized Result.failure(
                IllegalStateException(
                    if (auditRes.isFailure) "AUDIT_WRITE_FAILED" else "APPROVAL_NOT_CONSUMED",
                ),
            )
        }
        val nextState = if (ok) ApprovalState.EXECUTED_OK else ApprovalState.EXECUTED_ERR
        val updated = stored.request.copy(state = nextState)
        val auditRes = recordLifecycleAudit(
            updated,
            decision = if (ok) "APPROVAL_EXECUTION_SUCCEEDED" else "APPROVAL_EXECUTION_FAILED",
            reasonCode = if (ok) "TOOL_EXECUTED_OK" else "TOOL_EXECUTED_ERR",
            outcome = if (ok) "OK" else "ERROR",
            failClosed = true,
        )
        if (auditRes.isFailure) {
            return@synchronized Result.failure(
                auditRes.exceptionOrNull() ?: IllegalStateException("AUDIT_WRITE_FAILED"),
            )
        }
        approvals[approvalId] = stored.copy(request = updated)
        Result.success(updated)
    }

    /**
     * Cancels linked not-yet-consumed requests. Cancellation is audited fail-closed before
     * each state change; if the audit fails, that request remains unchanged and is not counted.
     */
    @Deprecated("Use cancelForTaskWithAudit to observe fail-closed audit failures")
    fun cancelForTask(taskId: String): Int = cancelForTaskWithAudit(taskId).getOrThrow()

    fun cancelForTaskWithAudit(taskId: String): Result<Int> = synchronized(lock) {
        var count = 0
        for (id in approvals.keys.toList()) {
            val stored = approvals[id] ?: continue
            val req = stored.request
            if (req.taskId == taskId && (req.state == ApprovalState.PENDING || req.state == ApprovalState.APPROVED)) {
                val canceled = req.copy(state = ApprovalState.CANCELED)
                val auditRes = recordLifecycleAudit(
                    canceled,
                    "APPROVAL_CANCELED",
                    "TASK_CANCELED",
                    "CANCELED",
                    failClosed = true,
                )
                if (auditRes.isFailure) {
                    return@synchronized Result.failure(
                        auditRes.exceptionOrNull() ?: IllegalStateException("AUDIT_WRITE_FAILED"),
                    )
                }
                approvals[id] = StoredApproval(canceled)
                pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                count++
            }
        }
        return@synchronized Result.success(count)
    }

    fun listPending(): List<ApprovalRequest> = synchronized(lock) {
        val now = clock()
        if (!sweepExpiredLocked(now)) {
            throw IllegalStateException("AUDIT_WRITE_FAILED: unable to persist approval expiry")
        }
        approvals.values
            .map { it.request }
            .filter { it.state == ApprovalState.PENDING }
    }

    fun get(approvalId: String): ApprovalRequest? = synchronized(lock) {
        approvals[approvalId]?.request
    }

    private fun sweepExpiredLocked(now: Long): Boolean {
        for (id in approvals.keys.toList()) {
            val stored = approvals[id] ?: continue
            val req = stored.request
            val exp = if (req.state == ApprovalState.APPROVED) {
                stored.approvedExpiresAtUnixMs?.let { minOf(req.expiresAtUnixMs, it) } ?: req.expiresAtUnixMs
            } else {
                req.expiresAtUnixMs
            }
            if ((req.state == ApprovalState.PENDING || req.state == ApprovalState.APPROVED) && now >= exp) {
                val expired = req.copy(state = ApprovalState.EXPIRED)
                val auditRes = recordLifecycleAudit(
                    expired,
                    "APPROVAL_EXPIRED",
                    "TTL_EXCEEDED",
                    "EXPIRED",
                    failClosed = true,
                )
                if (auditRes.isFailure) {
                    return false
                }
                approvals[id] = StoredApproval(expired)
                pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
            }
        }
        return true
    }

    private fun stateMismatchCode(state: ApprovalState): String = when (state) {
        ApprovalState.CONSUMED, ApprovalState.EXECUTED_OK, ApprovalState.EXECUTED_ERR -> "APPROVAL_ALREADY_CONSUMED"
        ApprovalState.DENIED -> "APPROVAL_DENIED"
        ApprovalState.EXPIRED -> "APPROVAL_EXPIRED"
        ApprovalState.CANCELED -> "APPROVAL_CANCELED"
        ApprovalState.PENDING -> "APPROVAL_NOT_APPROVED"
        ApprovalState.APPROVED -> "APPROVAL_ALREADY_APPROVED"
    }

    private fun verifyBindingMac(req: ApprovalRequest): Boolean {
        val expected = computeBindingMac(
            approvalId = req.approvalId,
            taskId = req.taskId,
            contextId = req.contextId,
            callerKind = req.callerKind,
            callerPeerId = req.callerPeerId,
            callerAgentId = req.callerAgentId,
            toolName = req.toolName,
            effect = req.effect,
            canonicalArgsSha256 = req.canonicalArgsSha256,
            risk = req.risk,
            tainted = req.tainted,
            hopCount = req.hopCount,
            nonce = req.nonce,
            expiresAtUnixMs = req.expiresAtUnixMs,
        )
        return CanonicalJsonHasher.constantTimeEquals(expected, req.bindingMac)
    }

    private fun computeBindingMac(
        approvalId: String,
        taskId: String,
        contextId: String,
        callerKind: CallerKind,
        callerPeerId: String,
        callerAgentId: String,
        toolName: String,
        effect: AcpEffectClass,
        canonicalArgsSha256: String,
        risk: RiskTier,
        tainted: Boolean,
        hopCount: Int,
        nonce: String,
        expiresAtUnixMs: Long,
    ): String {
        val payload = listOf(
            approvalId,
            taskId,
            contextId,
            callerKind.name,
            callerPeerId,
            callerAgentId,
            toolName,
            effect.wireId,
            canonicalArgsSha256,
            risk.wireId,
            tainted.toString(),
            hopCount.toString(),
            nonce,
            expiresAtUnixMs.toString(),
        ).joinToString("\n")
        return CanonicalJsonHasher.hmacSha256Hex(hmacKey, payload)
    }

    private fun recordLifecycleAudit(
        req: ApprovalRequest,
        decision: String,
        reasonCode: String,
        outcome: String,
        failClosed: Boolean,
    ): Result<AuditEvent> = auditLogger.record(
        AuditEventInput(
            traceId = req.traceId,
            taskId = req.taskId,
            contextId = req.contextId,
            approvalId = req.approvalId,
            callerKind = req.callerKind,
            callerPeerId = req.callerPeerId,
            callerAgentId = req.callerAgentId,
            tainted = req.tainted,
            toolName = req.toolName,
            effect = req.effect,
            risk = req.risk,
            decision = decision,
            reasonCode = reasonCode,
            canonicalArgsSha256 = req.canonicalArgsSha256,
            argsPreviewRedacted = req.argsPreviewRedacted,
            outcome = outcome,
        ),
        failClosed = failClosed,
    )

    private fun recordAttemptAudit(
        req: ApprovalRequest,
        ctx: ExecutionContext,
        canonicalTool: String,
        argsHash: String,
        previewRedacted: String,
        decision: String,
        reasonCode: String,
        outcome: String = "BLOCKED",
    ): Result<AuditEvent> = auditLogger.record(
        AuditEventInput(
            traceId = ctx.traceId,
            taskId = ctx.taskId,
            contextId = ctx.contextId,
            approvalId = req.approvalId,
            callerKind = ctx.callerKind,
            callerPeerId = ctx.callerPeerId,
            callerAgentId = ctx.callerAgentId,
            tainted = ctx.tainted,
            toolName = canonicalTool,
            effect = req.effect,
            risk = req.risk,
            decision = decision,
            reasonCode = reasonCode,
            canonicalArgsSha256 = argsHash,
            argsPreviewRedacted = previewRedacted,
            outcome = outcome,
            errorCode = reasonCode,
        ),
        failClosed = true,
    )

    private fun recordUnboundRejectionAudit(
        ctx: ExecutionContext,
        approvalId: String,
        canonicalTool: String,
        argsHash: String,
        previewRedacted: String,
        decision: String,
        reasonCode: String,
    ): Result<AuditEvent> = auditLogger.record(
        AuditEventInput(
            traceId = ctx.traceId,
            taskId = ctx.taskId,
            contextId = ctx.contextId,
            approvalId = approvalId,
            callerKind = ctx.callerKind,
            callerPeerId = ctx.callerPeerId,
            callerAgentId = ctx.callerAgentId,
            tainted = ctx.tainted,
            toolName = canonicalTool,
            effect = AcpEffectClass.DESTRUCTIVE,
            risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
            decision = decision,
            reasonCode = reasonCode,
            canonicalArgsSha256 = argsHash,
            argsPreviewRedacted = previewRedacted,
            outcome = "BLOCKED",
            errorCode = reasonCode,
        ),
        failClosed = true,
    )

    private fun recordDecisionRejectionLocked(
        req: ApprovalRequest?,
        approvalId: String,
        reasonCode: String,
        ctx: ExecutionContext? = null,
    ): Boolean {
        val auditRes = if (req != null) {
            recordLifecycleAudit(
                req,
                decision = if (reasonCode == "APPROVAL_NONCE_MISMATCH" || reasonCode == "APPROVAL_BINDING_MISMATCH") {
                    "APPROVAL_REPLAY_BLOCKED"
                } else {
                    "APPROVAL_DECISION_REJECTED"
                },
                reasonCode = reasonCode,
                outcome = "BLOCKED",
                failClosed = true,
            )
        } else {
            val safeApprovalId = SensitiveRedactor.redactText(approvalId, 128)
            val safeTool = "approval.decision"
            val argsHash = CanonicalJsonHasher.sha256Hex("approval-decision|$safeApprovalId")
            val preview = SensitiveRedactor.redactText("approvalId=$safeApprovalId", 128)
            auditLogger.record(
                AuditEventInput(
                    traceId = ctx?.traceId ?: "approval-ui",
                    taskId = ctx?.taskId ?: "approval-ui",
                    contextId = ctx?.contextId ?: "approval-ui",
                    approvalId = safeApprovalId,
                    callerKind = ctx?.callerKind ?: CallerKind.LOCAL_USER_UI,
                    callerPeerId = ctx?.callerPeerId ?: ExecutionContext.LOCAL_PEER_ID,
                    callerAgentId = ctx?.callerAgentId ?: "physical-approval-ui",
                    tainted = ctx?.tainted ?: false,
                    toolName = safeTool,
                    effect = AcpEffectClass.DESTRUCTIVE,
                    risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL,
                    decision = "APPROVAL_DECISION_REJECTED",
                    reasonCode = reasonCode,
                    canonicalArgsSha256 = argsHash,
                    argsPreviewRedacted = preview,
                    outcome = "BLOCKED",
                    errorCode = reasonCode,
                ),
                failClosed = true,
            )
        }
        return auditRes.isSuccess
    }

    companion object {
        const val MAX_PENDING_APPROVALS: Int = 8
        const val DEFAULT_T1_T2_TTL_MS: Long = 120_000L
        const val DEFAULT_T3_TTL_MS: Long = 60_000L
        const val DEFAULT_GRANT_TTL_MS: Long = 15_000L
    }
}
