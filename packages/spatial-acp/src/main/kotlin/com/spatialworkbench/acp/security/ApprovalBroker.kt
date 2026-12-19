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
            sweepExpiredLocked(now)

            val existingId = pendingByIdempotencyKey[idempKey]
            if (existingId != null) {
                val existing = approvals[existingId]
                if (existing != null &&
                    existing.request.state == ApprovalState.PENDING &&
                    existing.request.expiresAtUnixMs >= now &&
                    existing.request.toolName == canonicalTool &&
                    existing.request.callerKind == ctx.callerKind &&
                    existing.request.callerPeerId == ctx.callerPeerId &&
                    existing.request.callerAgentId == ctx.callerAgentId &&
                    existing.request.taskId == ctx.taskId &&
                    existing.request.contextId == ctx.contextId &&
                    existing.request.tainted == ctx.tainted &&
                    CanonicalJsonHasher.constantTimeEquals(existing.request.canonicalArgsSha256, argsSha256)
                ) {
                    return ApprovalCreateResult.Ready(existing.request, reused = true)
                }
            }

            // AD HITL-01 T+0 alignment: max 1 pending approval per task and MAX_PENDING_APPROVALS per host.
            val hasPendingForTask = ctx.taskId.isNotBlank() && approvals.values.any {
                it.request.state == ApprovalState.PENDING && it.request.taskId == ctx.taskId
            }
            if (hasPendingForTask) {
                auditLogger.record(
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
                    failClosed = false,
                )
                return ApprovalCreateResult.LimitExceeded(
                    reasonCode = "MAX_PENDING_PER_TASK_EXCEEDED",
                    message = "Task '${ctx.taskId}' already has a pending approval request",
                )
            }
            val pendingCount = approvals.values.count { it.request.state == ApprovalState.PENDING }
            if (pendingCount >= maxPendingApprovals) {
                auditLogger.record(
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
                    failClosed = false,
                )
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
                    auditRes.exceptionOrNull()?.message ?: "AUDIT_WRITE_FAILED",
                )
            }

            approvals[approvalId] = StoredApproval(req)
            pendingByIdempotencyKey[idempKey] = approvalId
            return ApprovalCreateResult.Ready(req, reused = false)
        }
    }

    fun submitDecision(decision: ApprovalDecision): ApprovalTransitionResult {
        // Decision #3: physical button/controller confirmation only; voice & remote A2A forbidden.
        if (decision.channel != ApprovalChannel.PHYSICAL_INPUT) {
            return ApprovalTransitionResult.Rejected(
                reasonCode = if (decision.channel == ApprovalChannel.VOICE) {
                    "VOICE_APPROVAL_FORBIDDEN"
                } else {
                    "APPROVAL_CHANNEL_FORBIDDEN"
                },
                message = "Only physical host UI input may approve or deny requests",
            )
        }
        if (!CanonicalJsonHasher.constantTimeEquals(decision.approverSessionProof, uiSessionToken)) {
            return ApprovalTransitionResult.Rejected(
                reasonCode = "INVALID_APPROVER_TOKEN",
                message = "Untrusted approval session proof rejected",
            )
        }

        synchronized(lock) {
            val now = clock()
            val stored = approvals[decision.approvalId]
                ?: return ApprovalTransitionResult.Rejected("APPROVAL_NOT_FOUND", "Unknown approval id")
            val req = stored.request

            if (req.state != ApprovalState.PENDING) {
                return ApprovalTransitionResult.Rejected(
                    reasonCode = stateMismatchCode(req.state),
                    message = "Approval is in state '${req.state.wireId}'",
                )
            }
            if (now > req.expiresAtUnixMs) {
                val expired = req.copy(state = ApprovalState.EXPIRED)
                approvals[req.approvalId] = StoredApproval(expired)
                pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                recordLifecycleAudit(expired, "APPROVAL_EXPIRED", "TTL_EXCEEDED", "EXPIRED", failClosed = false)
                return ApprovalTransitionResult.Rejected("APPROVAL_EXPIRED", "Approval request expired")
            }
            if (!CanonicalJsonHasher.constantTimeEquals(req.nonce, decision.nonce)) {
                recordLifecycleAudit(req, "APPROVAL_REPLAY_BLOCKED", "NONCE_MISMATCH", "BLOCKED", failClosed = false)
                return ApprovalTransitionResult.Rejected("APPROVAL_NONCE_MISMATCH", "Approval nonce mismatch")
            }
            if (!verifyBindingMac(req)) {
                recordLifecycleAudit(req, "APPROVAL_REPLAY_BLOCKED", "MAC_MISMATCH", "BLOCKED", failClosed = false)
                return ApprovalTransitionResult.Rejected("APPROVAL_BINDING_MISMATCH", "Approval MAC verification failed")
            }

            return when (decision.decision) {
                ApprovalDecisionValue.DENY -> {
                    val denied = req.copy(state = ApprovalState.DENIED)
                    approvals[req.approvalId] = StoredApproval(denied)
                    pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                    recordLifecycleAudit(denied, "APPROVAL_DENIED", "USER_DENIED", "BLOCKED", failClosed = true)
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
                            message = "Failed to persist approval audit record",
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
     * Never reverts from `CONSUMED` back to `APPROVED`, even if tool execution fails.
     */
    fun consumeForExecution(
        grantId: String,
        ctx: ExecutionContext,
        canonicalTool: String,
        actualArgs: JsonObject,
    ): ApprovalConsumeResult {
        val actualArgsHash = CanonicalJsonHasher.canonicalJsonSha256(actualArgs)
        synchronized(lock) {
            val now = clock()
            val stored = approvals[grantId]
                ?: return ApprovalConsumeResult.Rejected("APPROVAL_NOT_FOUND", "Unknown approval grant")
            val req = stored.request

            if (req.state != ApprovalState.APPROVED) {
                if (req.state == ApprovalState.CONSUMED ||
                    req.state == ApprovalState.EXECUTED_OK ||
                    req.state == ApprovalState.EXECUTED_ERR
                ) {
                    recordLifecycleAudit(
                        req,
                        "APPROVAL_REPLAY_BLOCKED",
                        "APPROVAL_ALREADY_CONSUMED",
                        "BLOCKED",
                        failClosed = false,
                    )
                }
                return ApprovalConsumeResult.Rejected(
                    reasonCode = stateMismatchCode(req.state),
                    message = "Approval grant is in state '${req.state.wireId}'",
                )
            }

            val effectiveExpiry = stored.approvedExpiresAtUnixMs?.let { minOf(req.expiresAtUnixMs, it) }
                ?: req.expiresAtUnixMs
            if (now > effectiveExpiry) {
                val expired = req.copy(state = ApprovalState.EXPIRED)
                approvals[req.approvalId] = StoredApproval(expired)
                recordLifecycleAudit(expired, "APPROVAL_EXPIRED", "GRANT_TTL_EXCEEDED", "EXPIRED", failClosed = false)
                return ApprovalConsumeResult.Rejected("APPROVAL_EXPIRED", "Approval grant expired")
            }

            val callerMatches = req.callerKind == ctx.callerKind &&
                req.callerPeerId == ctx.callerPeerId &&
                req.callerAgentId == ctx.callerAgentId &&
                req.taskId == ctx.taskId &&
                req.contextId == ctx.contextId
            val toolMatches = req.toolName == canonicalTool
            val argsMatch = CanonicalJsonHasher.constantTimeEquals(req.canonicalArgsSha256, actualArgsHash)
            val macMatches = verifyBindingMac(req)

            if (!callerMatches || !toolMatches || !argsMatch || !macMatches) {
                recordLifecycleAudit(
                    req,
                    "APPROVAL_REPLAY_BLOCKED",
                    "APPROVAL_BINDING_MISMATCH",
                    "BLOCKED",
                    failClosed = false,
                )
                return ApprovalConsumeResult.Rejected(
                    reasonCode = "APPROVAL_BINDING_MISMATCH",
                    message = "Approval binding mismatch (caller, tool, args hash, or MAC)",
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
                    message = "Failed to persist approval consumption audit record",
                )
            }
            approvals[req.approvalId] = StoredApproval(consumed, approvedExpiresAtUnixMs = effectiveExpiry)
            return ApprovalConsumeResult.Consumed(consumed)
        }
    }

    fun markExecutionOutcome(approvalId: String, ok: Boolean) {
        synchronized(lock) {
            val stored = approvals[approvalId] ?: return
            if (stored.request.state != ApprovalState.CONSUMED) return
            val nextState = if (ok) ApprovalState.EXECUTED_OK else ApprovalState.EXECUTED_ERR
            approvals[approvalId] = stored.copy(request = stored.request.copy(state = nextState))
        }
    }

    fun cancelForTask(taskId: String): Int {
        synchronized(lock) {
            var count = 0
            for (id in approvals.keys.toList()) {
                val stored = approvals[id] ?: continue
                val req = stored.request
                if (req.taskId == taskId && (req.state == ApprovalState.PENDING || req.state == ApprovalState.APPROVED)) {
                    val canceled = req.copy(state = ApprovalState.CANCELED)
                    approvals[id] = StoredApproval(canceled)
                    pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                    recordLifecycleAudit(canceled, "APPROVAL_CANCELED", "TASK_CANCELED", "CANCELED", failClosed = false)
                    count++
                }
            }
            return count
        }
    }

    fun listPending(): List<ApprovalRequest> = synchronized(lock) {
        val now = clock()
        sweepExpiredLocked(now)
        approvals.values
            .map { it.request }
            .filter { it.state == ApprovalState.PENDING }
    }

    fun get(approvalId: String): ApprovalRequest? = synchronized(lock) {
        approvals[approvalId]?.request
    }

    private fun sweepExpiredLocked(now: Long) {
        for (id in approvals.keys.toList()) {
            val stored = approvals[id] ?: continue
            val req = stored.request
            val exp = if (req.state == ApprovalState.APPROVED) {
                stored.approvedExpiresAtUnixMs?.let { minOf(req.expiresAtUnixMs, it) } ?: req.expiresAtUnixMs
            } else {
                req.expiresAtUnixMs
            }
            if ((req.state == ApprovalState.PENDING || req.state == ApprovalState.APPROVED) && now > exp) {
                val expired = req.copy(state = ApprovalState.EXPIRED)
                approvals[id] = StoredApproval(expired)
                pendingByIdempotencyKey.remove(req.idempotencyKey, req.approvalId)
                recordLifecycleAudit(expired, "APPROVAL_EXPIRED", "TTL_EXCEEDED", "EXPIRED", failClosed = false)
            }
        }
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

    companion object {
        const val MAX_PENDING_APPROVALS: Int = 8
        const val DEFAULT_T1_T2_TTL_MS: Long = 120_000L
        const val DEFAULT_T3_TTL_MS: Long = 60_000L
        const val DEFAULT_GRANT_TTL_MS: Long = 15_000L
    }
}
