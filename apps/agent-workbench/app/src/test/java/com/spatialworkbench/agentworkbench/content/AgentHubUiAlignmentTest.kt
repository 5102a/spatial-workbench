package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.platform.A2aTaskState
import com.spatialworkbench.agentworkbench.platform.AgentCoordinatorUiState
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantPhase
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantUiState
import com.spatialworkbench.agentworkbench.platform.parseA2aTaskRpcReply
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalDecision
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalRisk
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalSpec
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalStatus
import com.spatialworkbench.agentworkbench.spatialkit.HitlApprovalSubmitResult
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorActionKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSeverity
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSpec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.locateAppFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentHubUiAlignmentTest {
    // ---- A2A task state matrix ----

    @Test
    fun a2aTaskStateNormalizationCoversAllWireStatesAndUnknowns() {
        assertEquals(A2aTaskState.SUBMITTED, A2aTaskState.fromWire("submitted"))
        assertEquals(A2aTaskState.WORKING, A2aTaskState.fromWire("working"))
        assertEquals(A2aTaskState.INPUT_REQUIRED, A2aTaskState.fromWire("input-required"))
        assertEquals(A2aTaskState.COMPLETED, A2aTaskState.fromWire("completed"))
        assertEquals(A2aTaskState.FAILED, A2aTaskState.fromWire("failed"))
        assertEquals(A2aTaskState.CANCELED, A2aTaskState.fromWire("canceled"))
        assertEquals(A2aTaskState.CANCELED, A2aTaskState.fromWire("cancelled"))
        assertEquals(A2aTaskState.COMPLETED, A2aTaskState.fromWire("  COMPLETED  "))
        assertEquals(A2aTaskState.INPUT_REQUIRED, A2aTaskState.fromWire("Input-Required"))

        listOf(null, "", "   ", "unknown", "done", "success", "queued").forEach { raw ->
            val state = A2aTaskState.fromWire(raw)
            assertEquals("$raw must normalize to UNKNOWN", A2aTaskState.UNKNOWN, state)
            assertFalse(state.isSuccess)
            assertFalse(state.isTerminal)
            assertTrue(state.wireId == "unknown")
        }
        assertEquals(
            listOf("submitted", "working", "input-required", "completed", "failed", "canceled", "unknown"),
            A2aTaskState.entries.map { it.wireId },
        )
        assertTrue(A2aTaskState.COMPLETED.isSuccess)
        assertTrue(A2aTaskState.COMPLETED.isTerminal)
        assertTrue(A2aTaskState.FAILED.isTerminal)
        assertTrue(A2aTaskState.FAILED.isRecoverable)
        assertTrue(A2aTaskState.CANCELED.isRecoverable)
        assertTrue(A2aTaskState.INPUT_REQUIRED.needsAttention)
        assertFalse(A2aTaskState.INPUT_REQUIRED.isSuccess)
        assertFalse(A2aTaskState.INPUT_REQUIRED.isTerminal)
    }

    @Test
    fun parseA2aRpcReplyNeverReportsInputRequiredOrUnknownAsSuccess() {
        fun reply(state: String): String =
            """{"jsonrpc":"2.0","id":"1","result":{"id":"task-1","status":{"state":"$state","message":{"parts":[{"text":"hello"}]}}}}"""

        val completed = parseA2aTaskRpcReply(true, reply("completed"), null)
        assertTrue(completed.ok)
        assertEquals("completed", completed.state)
        assertEquals("task-1", completed.taskId)
        assertEquals("hello", completed.replyText)
        assertNull(completed.error)

        val inputRequired = parseA2aTaskRpcReply(true, reply("input-required"), null)
        assertFalse("input-required must not be ok=true", inputRequired.ok)
        assertEquals("input-required", inputRequired.state)
        assertEquals("hello", inputRequired.replyText)
        assertEquals("APPROVAL_REQUIRED_ON_HOST", inputRequired.error)

        val failed = parseA2aTaskRpcReply(true, reply("failed"), null)
        assertFalse(failed.ok)
        assertEquals("failed", failed.state)
        assertEquals("hello", failed.error)

        val canceled = parseA2aTaskRpcReply(true, reply("canceled"), null)
        assertFalse(canceled.ok)
        assertEquals("canceled", canceled.state)
        assertEquals("Remote A2A task canceled", canceled.error)

        val unknown = parseA2aTaskRpcReply(true, reply("mystery"), null)
        assertFalse("unrecognized states must not be ok=true", unknown.ok)
        assertEquals("unknown", unknown.state)
        assertTrue(unknown.error!!.contains("mystery"))

        val working = parseA2aTaskRpcReply(true, reply("working"), null)
        assertTrue("in-flight working state stays accepted for the ACP tool envelope", working.ok)
        assertEquals("working", working.state)

        val submitted = parseA2aTaskRpcReply(true, reply("submitted"), null)
        assertTrue(submitted.ok)
        assertEquals("submitted", submitted.state)

        val rpcError = parseA2aTaskRpcReply(
            true,
            """{"jsonrpc":"2.0","id":"1","error":{"code":-32000,"message":"boom"}}""",
            null,
        )
        assertFalse(rpcError.ok)
        assertEquals("failed", rpcError.state)
        assertEquals("boom", rpcError.error)

        val transportError = parseA2aTaskRpcReply(false, "", "timeout")
        assertFalse(transportError.ok)
        assertEquals("failed", transportError.state)
        assertEquals("timeout", transportError.error)

        val fallback = parseA2aTaskRpcReply(true, "plain text reply", null)
        assertTrue(fallback.ok)
        assertEquals("completed", fallback.state)
        assertEquals("plain text reply", fallback.replyText)
    }

    @Test
    fun coordinatorUiStateDefaultsRemoteTaskStateToUnknown() {
        assertEquals(A2aTaskState.UNKNOWN, AgentCoordinatorUiState().remoteTaskState)
    }

    // ---- Agent Hub status matrix ----

    @Test
    fun agentStatusMatrixResolvesVoiceApprovalAndRemoteStates() {
        val idleState = AgentCoordinatorUiState()
        val idleVoice = VoiceAssistantUiState()
        assertEquals(AgentHubAgentStatus.IDLE, AgentHubStateMatrix.resolveAgentStatus(idleState, idleVoice))

        assertEquals(
            AgentHubAgentStatus.WORKING,
            AgentHubStateMatrix.resolveAgentStatus(idleState.copy(isRunning = true), idleVoice),
        )
        assertEquals(
            AgentHubAgentStatus.WORKING,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState.copy(remoteTaskRunning = true),
                idleVoice,
            ),
        )
        assertEquals(
            AgentHubAgentStatus.LISTENING,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState,
                idleVoice.copy(phase = VoiceAssistantPhase.LISTENING),
            ),
        )
        assertEquals(
            AgentHubAgentStatus.SPEAKING,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState,
                idleVoice.copy(phase = VoiceAssistantPhase.SPEAKING),
            ),
        )
        assertEquals(
            AgentHubAgentStatus.AWAITING_APPROVAL,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState.copy(remoteTaskState = A2aTaskState.INPUT_REQUIRED),
                idleVoice,
            ),
        )
        assertEquals(
            AgentHubAgentStatus.AWAITING_APPROVAL,
            AgentHubStateMatrix.resolveAgentStatus(idleState, idleVoice, pendingApprovalCount = 1),
        )
        assertEquals(
            AgentHubAgentStatus.FAILED,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState,
                idleVoice.copy(phase = VoiceAssistantPhase.ERROR),
            ),
        )
        assertEquals(
            AgentHubAgentStatus.FAILED,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState.copy(remoteTaskError = "boom"),
                idleVoice,
            ),
        )
        assertEquals(
            AgentHubAgentStatus.CANCELED,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState.copy(remoteTaskState = A2aTaskState.CANCELED),
                idleVoice,
            ),
        )
        assertEquals(
            AgentHubAgentStatus.COMPLETED,
            AgentHubStateMatrix.resolveAgentStatus(
                idleState.copy(remoteTaskState = A2aTaskState.COMPLETED),
                idleVoice,
            ),
        )
    }

    @Test
    fun agentStatusMatrixLabelsAndColorRolesAreDistinctAndNonColorCoded() {
        assertEquals(12, AgentHubAgentStatus.entries.size)
        assertEquals(12, AgentHubAgentStatus.entries.map { it.marker }.toSet().size)
        assertEquals(12, AgentHubAgentStatus.entries.map { it.iconName }.toSet().size)
        assertEquals(AgentHubAgentStatus.UNKNOWN, AgentHubAgentStatus.fromWire("bogus"))
        assertEquals(AgentHubAgentStatus.UNKNOWN, AgentHubAgentStatus.fromWire(null))
        assertEquals(AgentHubAgentStatus.AWAITING_APPROVAL, AgentHubAgentStatus.fromWire("awaiting-approval"))
        assertEquals(AgentHubAgentStatus.QUEUED, AgentHubAgentStatus.fromWire("queued"))
        assertEquals(AgentHubAgentStatus.EXPIRED, AgentHubAgentStatus.fromWire("expired"))
        assertEquals(AgentHubAgentStatus.OFFLINE, AgentHubAgentStatus.fromWire("offline"))

        val unknownZh = AgentHubStateMatrix.agentDescription(AgentHubAgentStatus.UNKNOWN, isZh = true)
        val unknownEn = AgentHubStateMatrix.agentDescription(AgentHubAgentStatus.UNKNOWN, isZh = false)
        assertTrue(unknownZh.contains("不代表成功"))
        assertTrue(unknownEn.contains("must not be read as success"))
        assertTrue(AgentHubStateMatrix.agentDescription(AgentHubAgentStatus.AWAITING_APPROVAL, true).contains("UI 预接线"))
        assertTrue(AgentHubStateMatrix.agentDescription(AgentHubAgentStatus.AWAITING_APPROVAL, false).contains("UI pre-wiring"))

        assertEquals(AgentHubColorRole.WARN, AgentHubStateMatrix.a2aColorRole(A2aTaskState.INPUT_REQUIRED))
        assertEquals(AgentHubColorRole.DANGER, AgentHubStateMatrix.a2aColorRole(A2aTaskState.FAILED))
        assertEquals(AgentHubColorRole.MUTED, AgentHubStateMatrix.a2aColorRole(A2aTaskState.UNKNOWN))
        assertEquals(AgentHubColorRole.CYAN, AgentHubStateMatrix.a2aColorRole(A2aTaskState.COMPLETED))
        assertNull(AgentHubStateMatrix.a2aRecoveryHint(A2aTaskState.COMPLETED, isZh = false))
        assertNotNull(AgentHubStateMatrix.a2aRecoveryHint(A2aTaskState.FAILED, isZh = false))
        assertTrue(AgentHubStateMatrix.a2aRecoveryHint(A2aTaskState.INPUT_REQUIRED, isZh = false)!!.contains("backend does not enforce approvals"))
        assertTrue(AgentHubStateMatrix.a2aRecoveryHint(A2aTaskState.UNKNOWN, isZh = true)!!.contains("不得显示为成功"))

        assertEquals("已完成", AgentHubStateMatrix.a2aLabel(A2aTaskState.COMPLETED, isZh = true))
        assertEquals("Completed", AgentHubStateMatrix.a2aLabel(A2aTaskState.COMPLETED, isZh = false))
        assertEquals("需要人工审批/输入", AgentHubStateMatrix.a2aLabel(A2aTaskState.INPUT_REQUIRED, isZh = true))
    }

    // ---- HITL approval adapter ----

    @Test
    fun approvalScopeKeysRequestIdBySessionPeerAndTask() {
        val base = sampleApprovalRequest()
        val otherSession = base.copy(sessionId = "session-2")
        val otherPeer = base.copy(callerPeerId = "peer-2")
        val otherTask = base.copy(taskId = "task-2")
        assertEquals(4, setOf(base.scopedRequestId, otherSession.scopedRequestId, otherPeer.scopedRequestId, otherTask.scopedRequestId).size)
        assertEquals(
            AgentHubApprovalScope.compose("s", "p", "t", "r"),
            base.copy(sessionId = "s", callerPeerId = "p", taskId = "t", requestId = "r").scopedRequestId,
        )
        assertNotEquals(base.requestId, base.scopedRequestId)
        assertEquals(base.scopedRequestId, base.toHitlApprovalRequest().requestId)
    }

    @Test
    fun approvalDuplicateReplayAndConflictsFollowGuardSemantics() {
        var calls = 0
        val controller = AgentHubApprovalController(isZh = false) { _, decision ->
            calls += 1
            if (decision == HitlApprovalDecision.APPROVE_ONCE) HitlApprovalStatus.APPROVED else HitlApprovalStatus.DENIED
        }
        val request = sampleApprovalRequest(risk = HitlApprovalRisk.LOW, expiresAtUnixMs = 1_000L)

        val first = controller.approveOnce(request, 500L)
        val submitted = first.result as HitlApprovalSubmitResult.Submitted
        assertEquals(HitlApprovalStatus.APPROVED, submitted.status)
        assertEquals(HitlApprovalStatus.APPROVED, first.effectiveStatus)
        assertEquals(1, calls)
        assertNull(first.errorBanner)

        // Replay after expiry still returns IdempotentReplay and never calls the host again.
        val replay = controller.approveOnce(request, 5_000L)
        val replayed = replay.result as HitlApprovalSubmitResult.IdempotentReplay
        assertEquals(HitlApprovalStatus.APPROVED, replayed.status)
        assertEquals(1, calls)

        // Card-path submission uses the same shared guard.
        val cardReplay = controller.submitAcceptedDecision(request, HitlApprovalDecision.APPROVE_ONCE, 500L)
        assertTrue(cardReplay.result is HitlApprovalSubmitResult.IdempotentReplay)
        assertEquals(1, calls)

        val tamperedPayload = request.copy(payloadSha256 = "b".repeat(64))
        val payloadRejected = controller.approveOnce(tamperedPayload, 500L)
        val payloadResult = payloadRejected.result as HitlApprovalSubmitResult.Rejected
        assertEquals(HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE, payloadResult.code)
        assertEquals("payload_sha256_mismatch", payloadResult.reason)
        assertEquals(1, calls)
        val payloadBanner = payloadRejected.errorBanner
        assertNotNull(payloadBanner)
        assertEquals(SpatialErrorBannerSeverity.ERROR, payloadBanner!!.severity)

        val decisionConflict = controller.deny(request, 500L)
        val decisionResult = decisionConflict.result as HitlApprovalSubmitResult.Rejected
        assertEquals(HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE, decisionResult.code)
        assertEquals("decision_conflict", decisionResult.reason)
        assertEquals(1, calls)
    }

    @Test
    fun expiredAndTerminalRequestsAreDisabledBeforeHostCallback() {
        var calls = 0
        val controller = AgentHubApprovalController(isZh = true) { _, _ ->
            calls += 1
            HitlApprovalStatus.APPROVED
        }
        val expiring = sampleApprovalRequest(risk = HitlApprovalRisk.LOW, expiresAtUnixMs = 1_000L)
        val expired = controller.approveOnce(expiring, 1_000L)
        val expiredResult = expired.result as HitlApprovalSubmitResult.Disabled
        assertEquals("request_expired", expiredResult.reason)
        assertEquals(HitlApprovalStatus.EXPIRED, expired.effectiveStatus)
        assertEquals(SpatialErrorBannerSeverity.WARNING, expired.errorBanner!!.severity)
        assertEquals(0, calls)
        assertEquals(HitlApprovalStatus.EXPIRED, controller.displayRequest(expiring, 1_000L).status)

        val terminal = sampleApprovalRequest(
            requestId = "req-terminal",
            risk = HitlApprovalRisk.LOW,
            status = HitlApprovalStatus.APPROVED,
            expiresAtUnixMs = null,
        )
        val disabled = controller.deny(terminal, 0L)
        val disabledResult = disabled.result as HitlApprovalSubmitResult.Disabled
        assertEquals("request_approved", disabledResult.reason)
        assertEquals(0, calls)
    }

    @Test
    fun denyIsSingleStepAndApproveRequiresSecondaryConfirmationForHighAndCritical() {
        var calls = 0
        val controller = AgentHubApprovalController(isZh = false) { _, decision ->
            calls += 1
            if (decision == HitlApprovalDecision.APPROVE_ONCE) HitlApprovalStatus.APPROVED else HitlApprovalStatus.DENIED
        }
        val high = sampleApprovalRequest(requestId = "req-high", risk = HitlApprovalRisk.HIGH, expiresAtUnixMs = 10_000L)

        val armed = controller.approveOnce(high, 500L)
        assertNull(armed.result)
        assertTrue(armed.awaitingSecondaryConfirmation)
        assertEquals(0, calls)
        assertEquals(HitlApprovalStatus.PENDING, armed.effectiveStatus)

        val confirmed = controller.confirmSecondary(high, 600L)
        val confirmedResult = confirmed.result as HitlApprovalSubmitResult.Submitted
        assertEquals(HitlApprovalDecision.APPROVE_ONCE, confirmedResult.decision)
        assertEquals(HitlApprovalStatus.APPROVED, confirmedResult.status)
        assertEquals(1, calls)
        assertFalse(confirmed.awaitingSecondaryConfirmation)

        val critical = sampleApprovalRequest(requestId = "req-critical", risk = HitlApprovalRisk.CRITICAL, expiresAtUnixMs = 10_000L)
        val armedCritical = controller.approveOnce(critical, 500L)
        assertNull(armedCritical.result)
        assertTrue(armedCritical.awaitingSecondaryConfirmation)
        controller.cancelSecondary(critical)
        assertEquals(1, calls)
        val notPending = controller.confirmSecondary(critical, 500L)
        assertTrue(notPending.result is HitlApprovalSubmitResult.Disabled)
        assertEquals("no_secondary_confirmation_pending", (notPending.result as HitlApprovalSubmitResult.Disabled).reason)
        assertEquals(1, calls)

        val denyRequest = sampleApprovalRequest(requestId = "req-deny", risk = HitlApprovalRisk.HIGH, expiresAtUnixMs = 10_000L)
        val denied = controller.deny(denyRequest, 500L)
        val deniedResult = denied.result as HitlApprovalSubmitResult.Submitted
        assertEquals(HitlApprovalDecision.DENY, deniedResult.decision)
        assertEquals(HitlApprovalStatus.DENIED, deniedResult.status)
        assertEquals(2, calls)

        val medium = sampleApprovalRequest(requestId = "req-medium", risk = HitlApprovalRisk.MEDIUM, expiresAtUnixMs = 10_000L)
        val mediumResult = controller.approveOnce(medium, 500L).result as HitlApprovalSubmitResult.Submitted
        assertEquals(HitlApprovalStatus.APPROVED, mediumResult.status)
        assertEquals(3, calls)
    }

    @Test
    fun hostFailureSurfacesRetryBannerAndLeavesRequestPendingForRecovery() {
        var calls = 0
        var shouldFail = true
        val controller = AgentHubApprovalController(isZh = false) { _, _ ->
            calls += 1
            if (shouldFail) throw IllegalStateException("host offline")
            HitlApprovalStatus.APPROVED
        }
        val request = sampleApprovalRequest(risk = HitlApprovalRisk.LOW, expiresAtUnixMs = 10_000L)

        val failed = controller.approveOnce(request, 500L)
        assertNull(failed.result)
        assertTrue(failed.retryable)
        assertEquals(HitlApprovalStatus.PENDING, failed.effectiveStatus)
        assertEquals(1, calls)
        val banner = failed.errorBanner
        assertNotNull(banner)
        assertEquals(SpatialErrorBannerSeverity.ERROR, banner!!.severity)
        assertEquals(listOf(SpatialErrorActionKind.RETRY, SpatialErrorActionKind.CANCEL), banner.actions.map { it.kind })
        assertTrue(SpatialErrorBannerSpec.canInvoke(banner, SpatialErrorActionKind.RETRY))
        assertTrue(SpatialErrorBannerSpec.canInvoke(banner, SpatialErrorActionKind.CANCEL))
        assertFalse(SpatialErrorBannerSpec.canInvoke(banner, SpatialErrorActionKind.ROLLBACK))
        assertTrue(banner.message.contains(request.requestId))
        assertTrue(banner.message.contains("host offline"))
        assertEquals(request, controller.errorItem)

        // Unknown actions are ignored and keep the banner; the failure left no recorded decision.
        assertNull(controller.handleBannerAction(request, SpatialErrorActionKind.ROLLBACK, 600L))
        assertNotNull(controller.errorBanner)

        shouldFail = false
        val recovered = controller.handleBannerAction(request, SpatialErrorActionKind.RETRY, 600L)
        assertNotNull(recovered)
        val recoveredResult = recovered!!.result as HitlApprovalSubmitResult.Submitted
        assertEquals(HitlApprovalStatus.APPROVED, recoveredResult.status)
        assertEquals(2, calls)
        assertNull(controller.errorBanner)
        assertNull(controller.errorItem)
        assertEquals(HitlApprovalStatus.APPROVED, recovered.effectiveStatus)
    }

    @Test
    fun hostFailureRecoveryWorksForHighRiskSecondaryConfirmationAndCancelDismisses() {
        var calls = 0
        var shouldFail = true
        val controller = AgentHubApprovalController(isZh = true) { _, _ ->
            calls += 1
            if (shouldFail) throw IllegalStateException("socket closed")
            HitlApprovalStatus.APPROVED
        }
        val high = sampleApprovalRequest(requestId = "req-high", risk = HitlApprovalRisk.HIGH, expiresAtUnixMs = 10_000L)
        val armed = controller.approveOnce(high, 500L)
        assertTrue(armed.awaitingSecondaryConfirmation)
        assertEquals(0, calls)

        val failed = controller.confirmSecondary(high, 600L)
        assertNull(failed.result)
        assertTrue(failed.retryable)
        assertFalse(failed.awaitingSecondaryConfirmation)
        assertEquals(1, calls)
        assertNotNull(failed.errorBanner)

        shouldFail = false
        val recovered = controller.handleBannerAction(high, SpatialErrorActionKind.RETRY, 700L)
        val recoveredResult = recovered!!.result as HitlApprovalSubmitResult.Submitted
        assertEquals(HitlApprovalStatus.APPROVED, recoveredResult.status)
        assertEquals(2, calls)
        assertNull(controller.errorBanner)

        // Cancel dismisses the banner without submitting or clearing retry history for other items.
        var cancelCalls = 0
        val cancelController = AgentHubApprovalController(isZh = true) { _, _ ->
            cancelCalls += 1
            throw IllegalStateException("denied by host")
        }
        val low = sampleApprovalRequest(requestId = "req-low", risk = HitlApprovalRisk.LOW, expiresAtUnixMs = 10_000L)
        assertTrue(cancelController.deny(low, 500L).retryable)
        val cancelled = cancelController.handleBannerAction(low, SpatialErrorActionKind.CANCEL, 600L)
        assertNotNull(cancelled)
        assertNull(cancelController.errorBanner)
        assertNull(cancelController.errorItem)
        assertEquals(1, cancelCalls)
        assertNull(cancelController.handleBannerAction(low, SpatialErrorActionKind.RETRY, 700L))
    }

    // ---- UI wiring + token/role-domain source checks ----

    @Test
    fun agentHubUiUsesV2TokensAndWiresApprovalCardHonestly() {
        val source = locateAppFile(CONTENT_DIR + "AgentVoiceAndHubUi.kt").readText().replace("\r\n", "\n")
        assertEquals(emptyList<String>(), findHardcodedColorLiterals(source))
        assertNoRawColorLiterals("AgentVoiceAndHubUi.kt", source)

        val code = stripKotlinCommentsAndStrings(source)
        assertTrue(code.contains("LocalSpatialV2Tokens.current"))
        assertTrue(code.contains("SpatialDesignTokensV2.spacing"))
        assertTrue(code.contains("SpatialDesignTokensV2.radii"))
        assertTrue(code.contains("HitlApprovalCard("))
        assertTrue(code.contains("SpatialErrorBanner("))
        assertTrue(code.contains("AgentHubApprovalPanel("))
        assertTrue(code.contains("AgentHubApprovalController("))
        assertTrue(code.contains("HitlApprovalSubmissionGuard"))
        assertTrue(code.contains("HitlApprovalDecisionFlow"))
        assertTrue(code.contains("AgentHubStateTag("))
        assertTrue(code.contains("SpatialIcon("))
        assertTrue(source.contains("HitlApprovalSpec.BOUNDARY_NOTICE_ZH"))
        assertTrue(source.contains("HitlApprovalSpec.BOUNDARY_NOTICE_EN"))
        assertFalse("AgentVoiceAndHubUi.kt must read v2 tokens only", containsIdentifier(code, "LocalSpatialThemeTokens"))
        assertFalse("AgentVoiceAndHubUi.kt must not use legacy PicoTheme typography", code.contains("PicoTheme.typography"))
        assertFalse("AgentVoiceAndHubUi.kt must not override v2 card radius", code.contains("cornerRadiusDp ="))
        assertFalse("AgentVoiceAndHubUi.kt must not override v2 card padding", code.contains("contentPaddingDp ="))
        assertFalse("Pill shape must use v2 radii", code.contains("RoundedCornerShape(999.dp)"))
        assertFalse("No bare Color(...) calls remain", Regex("""(?<![A-Za-z0-9_])Color\s*\(""").containsMatchIn(code))
        assertFalse(HitlApprovalSpec.BACKEND_ENFORCED)
        assertTrue(source.contains("UI pre-wiring only") || source.contains("仅 UI 预接线"))
    }

    @Test
    fun visualDashboardWindowUsesV2TokensRoleDomainBoundaryAndTokenDerivedHtml() {
        val source = locateAppFile(CONTENT_DIR + "VisualDashboardWindow.kt").readText().replace("\r\n", "\n")
        assertEquals(emptyList<String>(), findHardcodedColorLiterals(source))
        assertNoRawColorLiterals("VisualDashboardWindow.kt", source)

        val kdoc = source.substringBefore("@SuppressLint")
        assertTrue(kdoc.contains("APP"))
        assertTrue(kdoc.contains("DIAGNOSTICS"))
        assertTrue(kdoc.contains("never writes Host defaults"))
        assertTrue(kdoc.contains("Unverified"))

        assertEquals(SpatialRoleDomainV2.APP, VisualDashboardSpec.roleDomain)
        assertEquals(SpatialRoleDomainV2.DIAGNOSTICS, VisualDashboardSpec.secondaryRoleDomain)
        assertFalse(VisualDashboardSpec.WRITES_HOST_DEFAULTS)
        assertFalse(VisualDashboardSpec.COMPOSE_SEMANTICS_TREE_VERIFIED)
        assertFalse(VisualDashboardSpec.VISUAL_SNAPSHOT_VERIFIED)
        assertTrue(VisualDashboardSpec.USES_V2_TOKENS)

        val code = stripKotlinCommentsAndStrings(source)
        assertTrue(code.contains("LocalSpatialV2Tokens.current"))
        assertTrue(code.contains("SpatialDesignTokensV2.spacing"))
        assertTrue(code.contains("SpatialDesignTokensV2.radii"))
        assertTrue(code.contains("SpatialPanelScaffold(density = SpatialDensityV2.REGULAR)"))
        assertTrue(code.contains("SpatialTypography.windowTitle"))
        assertTrue(code.contains("appHealthAccent(summary.health, colors)"))
        assertTrue(code.contains("agentStatusAccent(agent.status, colors)"))
        assertTrue(code.contains("SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG"))
        assertTrue(code.contains("visualDashboardOfflineHtml("))
        assertFalse("VisualDashboardWindow.kt must read v2 tokens only", containsIdentifier(code, "LocalSpatialThemeTokens"))
        assertFalse("VisualDashboardWindow.kt must not use legacy PicoTheme typography", code.contains("PicoTheme.typography"))
        assertFalse("VisualDashboardWindow.kt must not override v2 card radius", code.contains("cornerRadiusDp ="))
        assertFalse("VisualDashboardWindow.kt must not override v2 card padding", code.contains("contentPaddingDp ="))
        assertFalse("No bare Color(...) calls remain", Regex("""(?<![A-Za-z0-9_])Color\s*\(""").containsMatchIn(code))

        val palette = SpatialDesignTokensV2.dark.colors
        val html = visualDashboardOfflineHtml("https://host.local:17860")
        assertTrue(html.contains(palette.bg.canonical))
        assertTrue(html.contains(palette.surface.canonical))
        assertTrue(html.contains(palette.border.canonical))
        assertTrue(html.contains(palette.accentCyan.canonical))
        assertTrue(html.contains(palette.fg2.canonical))
        assertTrue(html.contains(palette.success.canonical))
        assertTrue(html.contains("https://host.local:17860"))
        val radii = SpatialDesignTokensV2.radii
        assertTrue(html.contains("border-radius: ${radii.cardMdDp}px"))
        assertTrue(html.contains("border-radius: ${radii.cardPillDp}px"))
    }

    @Test
    fun coordinatorSourceNormalizesTaskStateAndKeepsContractLexemes() {
        val source = locateAppFile(
            "src/main/java/com/spatialworkbench/agentworkbench/platform/SpatialAgentCoordinator.kt",
        ).readText().replace("\r\n", "\n")
        val code = stripKotlinCommentsAndStrings(source)
        assertTrue(code.contains("enum class A2aTaskState"))
        assertTrue(code.contains("remoteTaskState: A2aTaskState = A2aTaskState.UNKNOWN"))
        assertTrue(code.contains("A2aTaskState.fromWire(finalResult.state)"))
        assertTrue(source.contains("\"message/send\""))
        assertTrue(source.contains("\"tasks/get\""))
        assertTrue(source.contains("\"tasks/cancel\""))
    }

    private fun assertNoRawColorLiterals(fileName: String, source: String) {
        assertTrue(
            "$fileName must not contain Color(0x...) literals",
            !Regex("""Color\s*\(\s*0x[0-9A-Fa-f]+\s*\)""").containsMatchIn(source),
        )
        assertTrue(
            "$fileName must not contain hex color literals (scanner inspects strings too)",
            !Regex("""#[0-9A-Fa-f]{6}\b""").containsMatchIn(source),
        )
        assertTrue(
            "$fileName must not contain rgb()/rgba() literals (scanner inspects strings too)",
            !Regex("""rgba?\s*\(""").containsMatchIn(source),
        )
    }

    private fun sampleApprovalRequest(
        requestId: String = "req-1",
        payloadSha256: String = "a".repeat(64),
        risk: HitlApprovalRisk = HitlApprovalRisk.LOW,
        status: HitlApprovalStatus = HitlApprovalStatus.PENDING,
        expiresAtUnixMs: Long? = 2_000L,
    ): AgentHubApprovalRequest = AgentHubApprovalRequest(
        requestId = requestId,
        payloadSha256 = payloadSha256,
        risk = risk,
        title = "Run command",
        commandPreview = "rm -rf build/tmp",
        sessionId = "session-1",
        callerPeerId = "peer-pc",
        taskId = "task-1",
        status = status,
        summary = "Delete temporary build output",
        sourceDevice = "Pico Space Pro",
        targetDevice = "PC Host",
        actionType = "command",
        expiresAtUnixMs = expiresAtUnixMs,
    )

    private companion object {
        const val CONTENT_DIR = "src/main/java/com/spatialworkbench/agentworkbench/content/"
    }
}
