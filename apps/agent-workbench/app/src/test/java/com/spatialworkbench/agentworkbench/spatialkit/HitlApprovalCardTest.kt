package com.spatialworkbench.agentworkbench.spatialkit

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HitlApprovalCardTest {
    @Test
    fun riskHasFourLevelsWithDistinctNonColorEncodings() {
        assertEquals(4, HitlApprovalRisk.entries.size)
        assertEquals(
            listOf("low", "medium", "high", "critical"),
            HitlApprovalRisk.entries.map { risk -> risk.wireId },
        )
        assertEquals(
            listOf("T0", "T1", "T2", "T3"),
            HitlApprovalRisk.entries.map { risk -> risk.tierCode },
        )
        assertEquals(4, HitlApprovalRisk.entries.map { risk -> risk.label }.toSet().size)
        assertEquals(4, HitlApprovalRisk.entries.map { risk -> risk.marker }.toSet().size)
        assertEquals(
            listOf(false, false, true, true),
            HitlApprovalRisk.entries.map { risk -> risk.requiresSecondaryConfirmation },
        )
        assertEquals(HitlApprovalRisk.LOW, HitlApprovalRisk.fromWireId("low"))
        assertEquals(HitlApprovalRisk.CRITICAL, HitlApprovalRisk.fromWireId("critical"))
        assertNull(HitlApprovalRisk.fromWireId("unknown"))
    }

    @Test
    fun statusesAndRiskStatusColorsConsumeWp01Tokens() {
        assertEquals(4, HitlApprovalStatus.entries.size)
        assertEquals(
            listOf("pending", "approved", "denied", "expired"),
            HitlApprovalStatus.entries.map { status -> status.wireId },
        )

        val dark = SpatialDesignTokensV2.dark.colors
        val light = SpatialDesignTokensV2.light.colors
        assertEquals(dark.muted, HitlApprovalSpec.riskColor(HitlApprovalRisk.LOW, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(dark.accentCyan, HitlApprovalSpec.riskColor(HitlApprovalRisk.MEDIUM, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(dark.warn, HitlApprovalSpec.riskColor(HitlApprovalRisk.HIGH, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(dark.danger, HitlApprovalSpec.riskColor(HitlApprovalRisk.CRITICAL, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(light.warn, HitlApprovalSpec.riskColor(HitlApprovalRisk.HIGH, SpatialDesignThemeV2.PORCELAIN_LIGHT))
        assertEquals(light.danger, HitlApprovalSpec.riskColor(HitlApprovalRisk.CRITICAL, SpatialDesignThemeV2.PORCELAIN_LIGHT))

        assertEquals(dark.warn, HitlApprovalSpec.statusColor(HitlApprovalStatus.PENDING, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(dark.success, HitlApprovalSpec.statusColor(HitlApprovalStatus.APPROVED, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(dark.danger, HitlApprovalSpec.statusColor(HitlApprovalStatus.DENIED, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(dark.muted, HitlApprovalSpec.statusColor(HitlApprovalStatus.EXPIRED, SpatialDesignThemeV2.SPATIAL_DARK))
        assertEquals(light.success, HitlApprovalSpec.statusColor(HitlApprovalStatus.APPROVED, SpatialDesignThemeV2.PORCELAIN_LIGHT))
    }

    @Test
    fun expiryAndTerminalStatusesDisableDecisions() {
        val pending = sampleRequest(expiresAtUnixMs = 1_000L)
        assertEquals(HitlApprovalStatus.PENDING, HitlApprovalSpec.effectiveStatus(pending, 999L))
        assertTrue(HitlApprovalSpec.canDecide(pending, 999L))
        assertEquals(HitlApprovalStatus.EXPIRED, HitlApprovalSpec.effectiveStatus(pending, 1_000L))
        assertFalse(HitlApprovalSpec.canDecide(pending, 1_000L))
        assertEquals(HitlApprovalStatus.EXPIRED, HitlApprovalSpec.effectiveStatus(pending, 2_500L))

        val noExpiry = sampleRequest(expiresAtUnixMs = null)
        assertEquals(HitlApprovalStatus.PENDING, HitlApprovalSpec.effectiveStatus(noExpiry, Long.MAX_VALUE))
        assertTrue(HitlApprovalSpec.canDecide(noExpiry, Long.MAX_VALUE))

        for (terminal in listOf(
            HitlApprovalStatus.APPROVED,
            HitlApprovalStatus.DENIED,
            HitlApprovalStatus.EXPIRED,
        )) {
            val request = sampleRequest(status = terminal, expiresAtUnixMs = null)
            assertEquals(terminal, HitlApprovalSpec.effectiveStatus(request, 0L))
            assertFalse(HitlApprovalSpec.canDecide(request, 0L))
        }
    }

    @Test
    fun secondaryConfirmationIsRequiredOnlyForHighAndCriticalApprovals() {
        for (risk in HitlApprovalRisk.entries) {
            val request = sampleRequest(risk = risk)
            assertEquals(
                risk.requiresSecondaryConfirmation,
                HitlApprovalSpec.requiresSecondaryConfirmation(request, HitlApprovalDecision.APPROVE_ONCE),
            )
            assertFalse(HitlApprovalSpec.requiresSecondaryConfirmation(request, HitlApprovalDecision.DENY))
        }
    }

    @Test
    fun idempotentSubmissionReplaysSameRequestAndPayloadWithoutResubmitting() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, decision ->
            calls += 1
            if (decision == HitlApprovalDecision.APPROVE_ONCE) {
                HitlApprovalStatus.APPROVED
            } else {
                HitlApprovalStatus.DENIED
            }
        }
        val request = sampleRequest(requestId = "req-1", expiresAtUnixMs = 10_000L)

        val first = guard.submit(request, HitlApprovalDecision.APPROVE_ONCE, 500L)
        assertTrue(first is HitlApprovalSubmitResult.Submitted)
        assertEquals(1, calls)
        val submitted = first as HitlApprovalSubmitResult.Submitted
        assertEquals("req-1", submitted.requestId)
        assertEquals(request.payloadSha256, submitted.payloadSha256)
        assertEquals(HitlApprovalDecision.APPROVE_ONCE, submitted.decision)
        assertEquals(HitlApprovalStatus.APPROVED, submitted.status)

        val second = guard.submit(request, HitlApprovalDecision.APPROVE_ONCE, 500L)
        assertTrue(second is HitlApprovalSubmitResult.IdempotentReplay)
        assertEquals(1, calls)
        val replay = second as HitlApprovalSubmitResult.IdempotentReplay
        assertEquals("req-1", replay.requestId)
        assertEquals(request.payloadSha256, replay.payloadSha256)
        assertEquals(HitlApprovalStatus.APPROVED, replay.status)
        assertEquals(HitlApprovalStatus.APPROVED, guard.statusFor("req-1"))
        assertNull(guard.statusFor("missing"))
    }

    @Test
    fun mismatchedPayloadOrDecisionIsRejectedWithBypassCode() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, _ ->
            calls += 1
            HitlApprovalStatus.APPROVED
        }
        val request = sampleRequest(
            requestId = "req-2",
            payloadSha256 = "payload-a",
            expiresAtUnixMs = 10_000L,
        )
        assertTrue(guard.submit(request, HitlApprovalDecision.APPROVE_ONCE, 100L) is HitlApprovalSubmitResult.Submitted)

        val payloadMismatch = guard.submit(
            request.copy(payloadSha256 = "payload-b"),
            HitlApprovalDecision.APPROVE_ONCE,
            100L,
        )
        assertTrue(payloadMismatch is HitlApprovalSubmitResult.Rejected)
        val payloadRejection = payloadMismatch as HitlApprovalSubmitResult.Rejected
        assertEquals(HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE, payloadRejection.code)
        assertEquals("payload_sha256_mismatch", payloadRejection.reason)

        val decisionConflict = guard.submit(request, HitlApprovalDecision.DENY, 100L)
        assertTrue(decisionConflict is HitlApprovalSubmitResult.Rejected)
        val decisionRejection = decisionConflict as HitlApprovalSubmitResult.Rejected
        assertEquals("-32011", decisionRejection.code)
        assertEquals("decision_conflict", decisionRejection.reason)
        assertEquals(1, calls)
    }

    @Test
    fun expiredAndTerminalRequestsAreDisabledBeforeCallback() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, _ ->
            calls += 1
            HitlApprovalStatus.APPROVED
        }
        val expired = sampleRequest(expiresAtUnixMs = 1_000L)
        val expiredResult = guard.submit(expired, HitlApprovalDecision.APPROVE_ONCE, 1_000L)
        assertTrue(expiredResult is HitlApprovalSubmitResult.Disabled)
        assertEquals("request_expired", (expiredResult as HitlApprovalSubmitResult.Disabled).reason)
        assertEquals(0, calls)

        val approved = sampleRequest(status = HitlApprovalStatus.APPROVED, expiresAtUnixMs = null)
        val terminalResult = guard.submit(approved, HitlApprovalDecision.APPROVE_ONCE, 500L)
        assertTrue(terminalResult is HitlApprovalSubmitResult.Disabled)
        assertEquals("request_approved", (terminalResult as HitlApprovalSubmitResult.Disabled).reason)
        assertEquals(0, calls)
    }

    @Test
    fun decisionFlowRequiresSecondStepForHighRiskApprove() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, _ ->
            calls += 1
            HitlApprovalStatus.APPROVED
        }
        val flow = HitlApprovalDecisionFlow(
            sampleRequest(requestId = "req-high", risk = HitlApprovalRisk.HIGH, expiresAtUnixMs = 10_000L),
            guard,
        )

        assertNull(flow.onDecisionTapped(HitlApprovalDecision.APPROVE_ONCE, 100L))
        assertTrue(flow.awaitingSecondaryConfirmation)
        assertEquals(0, calls)

        val confirmed = flow.confirmSecondary(100L)
        assertTrue(confirmed is HitlApprovalSubmitResult.Submitted)
        assertFalse(flow.awaitingSecondaryConfirmation)
        assertEquals(1, calls)
        assertEquals(HitlApprovalStatus.APPROVED, flow.request.status)

        val repeated = flow.confirmSecondary(100L)
        assertTrue(repeated is HitlApprovalSubmitResult.Disabled)
        assertEquals("no_secondary_confirmation_pending", (repeated as HitlApprovalSubmitResult.Disabled).reason)
        assertEquals(1, calls)
    }

    @Test
    fun decisionFlowLowRiskApprovesImmediatelyAndDenyIsSingleStep() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, decision ->
            calls += 1
            if (decision == HitlApprovalDecision.APPROVE_ONCE) {
                HitlApprovalStatus.APPROVED
            } else {
                HitlApprovalStatus.DENIED
            }
        }

        val lowFlow = HitlApprovalDecisionFlow(
            sampleRequest(requestId = "req-low", risk = HitlApprovalRisk.LOW, expiresAtUnixMs = 10_000L),
            guard,
        )
        val approved = lowFlow.onDecisionTapped(HitlApprovalDecision.APPROVE_ONCE, 100L)
        assertTrue(approved is HitlApprovalSubmitResult.Submitted)
        assertFalse(lowFlow.awaitingSecondaryConfirmation)
        assertEquals(1, calls)
        assertEquals(HitlApprovalStatus.APPROVED, lowFlow.request.status)

        val criticalDenyFlow = HitlApprovalDecisionFlow(
            sampleRequest(requestId = "req-critical-deny", risk = HitlApprovalRisk.CRITICAL, expiresAtUnixMs = 10_000L),
            guard,
        )
        val denied = criticalDenyFlow.onDecisionTapped(HitlApprovalDecision.DENY, 100L)
        assertTrue(denied is HitlApprovalSubmitResult.Submitted)
        assertFalse(criticalDenyFlow.awaitingSecondaryConfirmation)
        assertEquals(2, calls)
        assertEquals(HitlApprovalStatus.DENIED, criticalDenyFlow.request.status)
    }

    @Test
    fun decisionFlowExpiredIsDisabledAndSecondaryCancelDoesNotSubmit() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, _ ->
            calls += 1
            HitlApprovalStatus.APPROVED
        }
        val expiredFlow = HitlApprovalDecisionFlow(
            sampleRequest(requestId = "req-expired", expiresAtUnixMs = 100L),
            guard,
        )
        val disabled = expiredFlow.onDecisionTapped(HitlApprovalDecision.APPROVE_ONCE, 100L)
        assertTrue(disabled is HitlApprovalSubmitResult.Disabled)
        assertEquals("request_expired", (disabled as HitlApprovalSubmitResult.Disabled).reason)
        assertEquals(0, calls)

        val criticalFlow = HitlApprovalDecisionFlow(
            sampleRequest(requestId = "req-cancel", risk = HitlApprovalRisk.CRITICAL, expiresAtUnixMs = 10_000L),
            guard,
        )
        assertNull(criticalFlow.onDecisionTapped(HitlApprovalDecision.APPROVE_ONCE, 50L))
        assertTrue(criticalFlow.awaitingSecondaryConfirmation)
        criticalFlow.cancelSecondary()
        assertFalse(criticalFlow.awaitingSecondaryConfirmation)
        assertEquals(0, calls)
    }

    @Test
    fun boundaryNoticeAndFrozenConstantsStateBackendIsNotEnforced() {
        assertFalse(HitlApprovalSpec.BACKEND_ENFORCED)
        assertTrue(HitlApprovalSpec.BOUNDARY_NOTICE_ZH.contains("后端未强制"))
        assertTrue(HitlApprovalSpec.BOUNDARY_NOTICE_EN.contains("does not enforce"))
        assertEquals(120_000L, HitlApprovalSpec.T1_T2_TTL_MS)
        assertEquals(60_000L, HitlApprovalSpec.T3_TTL_MS)
        assertEquals(15_000L, HitlApprovalSpec.GRANT_TTL_MS)
        assertEquals(8, HitlApprovalSpec.MAX_PENDING_APPROVALS)
        assertEquals(1, HitlApprovalSpec.MAX_PENDING_PER_TASK)
        assertEquals("-32011", HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE)

        val request = sampleRequest(
            risk = HitlApprovalRisk.CRITICAL,
            status = HitlApprovalStatus.EXPIRED,
        )
        val summary = HitlApprovalSpec.accessibilitySummary(
            request = request,
            status = HitlApprovalStatus.EXPIRED,
            awaitingSecondaryConfirmation = true,
        )
        assertTrue(summary.contains("Critical risk"))
        assertTrue(summary.contains("T3"))
        assertTrue(summary.contains("Expired"))
        assertTrue(summary.contains("Run command"))
        assertTrue(summary.contains("Command preview: rm -rf build/tmp"))
        assertTrue(summary.contains("Secondary confirmation required"))
    }

    @Test
    fun cardSourceContainsBoundaryNoticeAndNoHardcodedColorLiterals() {
        val source = readComponentSource("HitlApprovalCard.kt")
        assertFalse("hex color literal", Regex("#[0-9A-Fa-f]{6}").containsMatchIn(source))
        assertFalse("rgba color literal", Regex("rgba\\s*\\(").containsMatchIn(source))
        assertFalse("Color(...) literal", Regex("\\bColor\\s*\\(").containsMatchIn(source))
        assertTrue(source.contains("后端未强制审批"))
        assertTrue(source.contains("BACKEND_ENFORCED"))
    }

    @Test
    fun idempotentReplayWinsOverExpiryAfterSuccessfulSubmission() {
        var calls = 0
        val guard = HitlApprovalSubmissionGuard { _, _ ->
            calls += 1
            HitlApprovalStatus.APPROVED
        }
        val request = sampleRequest(
            requestId = "req-expire-after-submit",
            expiresAtUnixMs = 1_000L,
        )
        val first = guard.submit(request, HitlApprovalDecision.APPROVE_ONCE, 500L)
        assertTrue(first is HitlApprovalSubmitResult.Submitted)
        assertEquals(1, calls)

        val replayAfterExpiry = guard.submit(request, HitlApprovalDecision.APPROVE_ONCE, 5_000L)
        assertTrue(replayAfterExpiry is HitlApprovalSubmitResult.IdempotentReplay)
        val replay = replayAfterExpiry as HitlApprovalSubmitResult.IdempotentReplay
        assertEquals(HitlApprovalStatus.APPROVED, replay.status)
        assertEquals(1, calls)

        val conflictingAfterExpiry = guard.submit(request, HitlApprovalDecision.DENY, 5_000L)
        assertTrue(conflictingAfterExpiry is HitlApprovalSubmitResult.Rejected)
        assertEquals(
            HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE,
            (conflictingAfterExpiry as HitlApprovalSubmitResult.Rejected).code,
        )
        assertEquals(1, calls)
    }

    @Test
    fun cardControllerRoutesActionsThroughFlowAndRetainsGuardHistory() {
        var calls = 0
        val controller = HitlApprovalCardController { _, decision ->
            calls += 1
            if (decision == HitlApprovalDecision.APPROVE_ONCE) {
                HitlApprovalStatus.APPROVED
            } else {
                HitlApprovalStatus.DENIED
            }
        }
        val high = sampleRequest(
            requestId = "req-card-high",
            risk = HitlApprovalRisk.HIGH,
            expiresAtUnixMs = 10_000L,
        )
        val highFlow = controller.flowFor(high)
        assertNull(highFlow.onDecisionTapped(HitlApprovalDecision.APPROVE_ONCE, 100L))
        assertTrue(highFlow.awaitingSecondaryConfirmation)
        assertEquals(0, calls)
        val confirmed = highFlow.confirmSecondary(100L)
        assertTrue(confirmed is HitlApprovalSubmitResult.Submitted)
        assertEquals(1, calls)
        assertEquals(HitlApprovalStatus.APPROVED, highFlow.request.status)
        assertSame(highFlow, controller.flowFor(high))
        assertEquals(HitlApprovalStatus.APPROVED, highFlow.request.status)

        val low = sampleRequest(
            requestId = "req-card-low",
            payloadSha256 = "payload-a",
            risk = HitlApprovalRisk.LOW,
            expiresAtUnixMs = 10_000L,
        )
        val lowFlow = controller.flowFor(low)
        val approved = lowFlow.onDecisionTapped(HitlApprovalDecision.APPROVE_ONCE, 100L)
        assertTrue(approved is HitlApprovalSubmitResult.Submitted)
        assertEquals(2, calls)
        val payloadChanged = low.copy(payloadSha256 = "payload-b")
        val sameFlowAfterPayloadChange = controller.flowFor(payloadChanged)
        assertSame(lowFlow, sameFlowAfterPayloadChange)
        val rejected = sameFlowAfterPayloadChange.onDecisionTapped(
            HitlApprovalDecision.APPROVE_ONCE,
            200L,
        )
        assertTrue(rejected is HitlApprovalSubmitResult.Rejected)
        assertEquals(
            HitlApprovalSpec.APPROVAL_BYPASS_REJECTED_CODE,
            (rejected as HitlApprovalSubmitResult.Rejected).code,
        )
        assertEquals(2, calls)
    }

    @Test
    fun cardUsesControllerAndMobileActionButtonHeight() {
        val source = readComponentSource("HitlApprovalCard.kt")
        assertTrue(source.contains("HitlApprovalCardController"))
        assertTrue(source.contains("flow.onDecisionTapped"))
        assertTrue(source.contains("flow.confirmSecondary"))
        assertFalse(source.contains("onSubmit(request"))
        assertEquals(32, HitlApprovalSpec.actionButtonHeightDp)
        assertEquals(
            SpatialControlScaleV2.SM.mobileHeightDp,
            HitlApprovalSpec.actionButtonHeightDp,
        )
        assertEquals(28, SpatialControlScaleV2.SM.heightDp)
    }

    private fun sampleRequest(
        requestId: String = "req-1",
        payloadSha256: String = "a".repeat(64),
        risk: HitlApprovalRisk = HitlApprovalRisk.HIGH,
        status: HitlApprovalStatus = HitlApprovalStatus.PENDING,
        expiresAtUnixMs: Long? = 2_000L,
    ): HitlApprovalRequest = HitlApprovalRequest(
        requestId = requestId,
        payloadSha256 = payloadSha256,
        risk = risk,
        title = "Run command",
        commandPreview = "rm -rf build/tmp",
        status = status,
        summary = "Delete temporary build output",
        sourceDevice = "Pico Space Pro",
        targetDevice = "Windows PC",
        actionType = "workspace.delete_file",
        expiresAtUnixMs = expiresAtUnixMs,
    )

    private fun readComponentSource(fileName: String): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/$fileName"
        val candidates = listOf(
            File(relative),
            File("apps/agent-workbench/app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Component source not found: $relative")
    }
}
