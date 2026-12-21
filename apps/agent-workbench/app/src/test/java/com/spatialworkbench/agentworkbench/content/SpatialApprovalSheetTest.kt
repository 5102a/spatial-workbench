package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.ApprovalDecisionValue
import com.spatialworkbench.acp.ApprovalRequest
import com.spatialworkbench.acp.ApprovalState
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.acp.security.ApprovalBroker
import com.spatialworkbench.acp.security.ApprovalCreateResult
import com.spatialworkbench.acp.security.CanonicalJsonHasher
import com.spatialworkbench.acp.security.InMemoryAuditSink
import com.spatialworkbench.acp.security.TamperEvidentAuditLogger
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.security.ExecutionContext
import com.spatialworkbench.agentcore.security.SensitiveRedactor
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for HITL P1-C native approval sheet logic. Deterministic fake clock; no Android
 * runtime or Compose instrumentation is required.
 */
class SpatialApprovalSheetTest {
    private class FakeClock(var nowMs: Long = 1_700_000_000_000L) {
        fun advance(deltaMs: Long) {
            nowMs += deltaMs
        }
    }

    private fun newBroker(
        clock: FakeClock,
        sink: InMemoryAuditSink = InMemoryAuditSink(),
        token: String = "test-ui-session-token-0123456789abcdef",
    ): ApprovalBroker {
        val logger = TamperEvidentAuditLogger(sink = sink, clock = { clock.nowMs })
        return ApprovalBroker(
            auditLogger = logger,
            clock = { clock.nowMs },
            uiSessionToken = token,
        )
    }

    private fun createRequest(
        broker: ApprovalBroker,
        index: Int,
        risk: RiskTier = RiskTier.T2_EXTERNAL_OR_PERSIST,
        tainted: Boolean = false,
        preview: String = """{"path":"notes-$index.md"}""",
    ): ApprovalRequest {
        val ctx = ExecutionContext.localAgent(
            callerAgentId = "agent-$index",
            traceId = "trace-$index",
            taskId = "task-$index",
            contextId = "ctx-$index",
            tainted = tainted,
        )
        val result = broker.createOrReusePending(
            ctx = ctx,
            canonicalTool = "workspace.write_file",
            effect = AcpEffectClass.UI_WRITE,
            risk = risk,
            argsSha256 = CanonicalJsonHasher.sha256Hex("args-$index"),
            previewRedacted = preview,
            summary = "Approval required for test $index",
            sourceDeviceName = "Pico Test",
        )
        assertTrue("Expected ApprovalCreateResult.Ready but got $result", result is ApprovalCreateResult.Ready)
        return (result as ApprovalCreateResult.Ready).request
    }

    @Test
    fun fifoQueuePreservesArrivalOrderWithExplicitOrdinals() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val a = createRequest(broker, 1)
        val b = createRequest(broker, 2)
        val c = createRequest(broker, 3)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        val tick = controller.tick()
        assertTrue(tick.expired.isEmpty())
        val state = tick.state
        assertEquals(3, state.items.size)
        assertEquals(listOf(1, 2, 3), state.items.map { it.ordinal })
        assertEquals(listOf(1, 2, 3), state.items.map { it.position })
        assertEquals(listOf(3, 3, 3), state.items.map { it.queueSize })
        assertEquals(listOf(a.approvalId, b.approvalId, c.approvalId), state.items.map { it.snapshot.approvalId })
        assertEquals(a.approvalId, state.active?.snapshot?.approvalId)
        assertEquals("workspace.write_file", state.active?.snapshot?.canonicalToolName)
        assertEquals(RiskTier.T2_EXTERNAL_OR_PERSIST, state.active?.snapshot?.risk)
        assertEquals(false, state.active?.approveEnabled)

        // Re-polling the same pending set must not renumber, duplicate or reorder entries.
        val second = controller.tick()
        assertEquals(listOf(a.approvalId, b.approvalId, c.approvalId), second.state.items.map { it.snapshot.approvalId })
        assertEquals(listOf(1, 2, 3), second.state.items.map { it.ordinal })
    }

    @Test
    fun queueHoldsUpToEightEntriesWithoutDroppingOrMerging() {
        assertEquals(8, ApprovalSheetSpec.MAX_PENDING_APPROVALS)
        assertEquals(ApprovalBroker.MAX_PENDING_APPROVALS, ApprovalSheetSpec.MAX_PENDING_APPROVALS)

        val clock = FakeClock()
        val broker = newBroker(clock)
        val created = (1..8).map { createRequest(broker, it) }
        val ninthCtx = ExecutionContext.localAgent(
            callerAgentId = "agent-9",
            traceId = "trace-9",
            taskId = "task-9",
            contextId = "ctx-9",
        )
        val ninth = broker.createOrReusePending(
            ctx = ninthCtx,
            canonicalTool = "workspace.write_file",
            effect = AcpEffectClass.UI_WRITE,
            risk = RiskTier.T2_EXTERNAL_OR_PERSIST,
            argsSha256 = CanonicalJsonHasher.sha256Hex("args-9"),
            previewRedacted = """{"path":"notes-9.md"}""",
            summary = "Ninth request",
            sourceDeviceName = "Pico Test",
        )
        assertTrue("Ninth pending request must be rejected by broker", ninth is ApprovalCreateResult.LimitExceeded)
        assertEquals("MAX_PENDING_APPROVALS_EXCEEDED", (ninth as ApprovalCreateResult.LimitExceeded).reasonCode)

        val controller = SpatialApprovalController(broker) { clock.nowMs }
        val state = controller.tick().state
        assertEquals(8, state.items.size)
        assertEquals((1..8).toList(), state.items.map { it.ordinal })
        assertEquals(created.map { it.approvalId }, state.items.map { it.snapshot.approvalId })
        assertEquals(8, state.items.map { it.snapshot.approvalId }.toSet().size)
        assertTrue(state.items.all { it.queueSize == 8 })
    }

    @Test
    fun approveBlockedWithinGuardWhileDenyIsImmediate() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        val initial = controller.tick().state
        val active = initial.active!!
        assertFalse("Approve must be disabled immediately after appearing", active.approveEnabled)
        assertEquals(ApprovalSheetSpec.APPROVE_GUARD_MS, active.approveGuardRemainingMs)

        clock.advance(799)
        val withinGuard = controller.tick().state.active!!
        assertFalse(withinGuard.approveEnabled)
        assertEquals(1L, withinGuard.approveGuardRemainingMs)
        val approveAttempt = controller.approve()
        assertEquals(ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"), approveAttempt)
        assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)

        // Deny is not gated by the 800 ms guard and takes effect immediately.
        clock.advance(1)
        val denyResult = controller.deny()
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.DENY, request.approvalId),
            denyResult,
        )
        assertEquals(ApprovalState.DENIED, broker.get(request.approvalId)?.state)
        val afterDeny = controller.tick().state
        assertFalse(afterDeny.hasPending)
    }

    @Test
    fun approveEnabledAfterEightHundredMilliseconds() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        val initial = controller.tick().state
        assertFalse(initial.active!!.approveEnabled)
        clock.advance(800)
        val ready = controller.tick().state
        assertTrue(ready.active!!.approveEnabled)
        assertEquals(0L, ready.active!!.approveGuardRemainingMs)
        assertEquals("批准一次", ApprovalSheetSpec.approveButtonLabel(ready.active!!, ResolvedLanguage.ZH_CN))

        val approveResult = controller.approve()
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, request.approvalId),
            approveResult,
        )
        assertEquals(ApprovalState.APPROVED, broker.get(request.approvalId)?.state)
        assertFalse(controller.tick().state.hasPending)
    }

    @Test
    fun switchingToNextEntryResetsGuard() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val a = createRequest(broker, 1)
        val b = createRequest(broker, 2)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        controller.tick()
        clock.advance(800)
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, a.approvalId),
            controller.approve(),
        )
        // B becomes active at the moment A is completed; its 800 ms guard starts now.
        val switched = controller.tick().state
        assertEquals(b.approvalId, switched.active?.snapshot?.approvalId)
        assertEquals(2, switched.active?.ordinal)
        assertFalse("Next entry must reset the 800 ms guard", switched.active!!.approveEnabled)
        assertEquals(800L, switched.active!!.approveGuardRemainingMs)

        clock.advance(799)
        assertEquals(
            ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"),
            controller.approve(),
        )
        assertEquals(ApprovalState.PENDING, broker.get(b.approvalId)?.state)

        clock.advance(1)
        val ready = controller.tick().state
        assertTrue(ready.active!!.approveEnabled)
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, b.approvalId),
            controller.approve(),
        )
        assertEquals(ApprovalState.APPROVED, broker.get(b.approvalId)?.state)
    }

    @Test
    fun activeExpirySwitchesToNextEntryAndResetsGuard() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        // T3 TTL is 60 s, T2 TTL is 120 s in ApprovalBroker defaults.
        val shortLived = createRequest(broker, 1, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val longerLived = createRequest(broker, 2, risk = RiskTier.T2_EXTERNAL_OR_PERSIST)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        controller.tick()
        clock.advance(60_000L)
        val tick = controller.tick()
        assertEquals(listOf(shortLived.approvalId), tick.expired.map { it.approvalId })
        assertEquals(ApprovalState.EXPIRED, broker.get(shortLived.approvalId)?.state)
        assertEquals(longerLived.approvalId, tick.state.active?.snapshot?.approvalId)
        assertFalse(tick.state.active!!.approveEnabled)
        assertEquals(800L, tick.state.active!!.approveGuardRemainingMs)

        clock.advance(799)
        assertEquals(
            ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"),
            controller.approve(),
        )
        clock.advance(1)
        assertTrue(controller.tick().state.active!!.approveEnabled)
    }

    @Test
    fun timeoutExpiresAutomaticallyWithoutSubmittingApproval() {
        val clock = FakeClock()
        val sink = InMemoryAuditSink()
        val broker = newBroker(clock, sink)
        val request = createRequest(broker, 1, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        controller.tick()
        clock.advance(60_000L)
        val tick = controller.tick()
        assertEquals(1, tick.expired.size)
        assertEquals(request.approvalId, tick.expired.first().approvalId)
        assertFalse("Expired approval must close the sheet", tick.state.hasPending)
        assertEquals(ApprovalState.EXPIRED, broker.get(request.approvalId)?.state)

        // An explicit approve at/after expiry must not transition the broker to APPROVED.
        assertEquals(
            ApprovalSheetDecisionResult.Rejected("NO_PENDING_APPROVAL"),
            controller.approve(),
        )
        assertEquals(ApprovalState.EXPIRED, broker.get(request.approvalId)?.state)
        val decisions = sink.readLines().mapNotNull { line ->
            runCatching { MiniJson.parseObject(line).str("decision") }.getOrNull()
        }
        assertFalse("Expired request must never be approved", decisions.contains("APPROVAL_APPROVED"))
    }

    @Test
    fun uiSessionTokenNeverLeaksIntoSnapshotStateOrAudit() {
        val clock = FakeClock()
        val sink = InMemoryAuditSink()
        val secretToken = "ui-session-secret-token-DO-NOT-LEAK-0123456789"
        val broker = newBroker(clock, sink, token = secretToken)
        val request = createRequest(broker, 1)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        val state = controller.tick().state
        val snapshot = state.active!!.snapshot
        val snapshotText = snapshot.toString()
        val stateText = state.toString()
        assertFalse(snapshotText.contains(secretToken))
        assertFalse(stateText.contains(secretToken))
        assertFalse(controller.toString().contains(secretToken))

        assertFalse("Snapshot must not expose nonce", snapshotText.contains(request.nonce))
        assertFalse("Snapshot must not expose canonical args hash", snapshotText.contains(request.canonicalArgsSha256))
        assertFalse("Snapshot must not expose binding MAC", snapshotText.contains(request.bindingMac))
        assertFalse("Snapshot must not expose idempotency key", snapshotText.contains(request.idempotencyKey))

        clock.advance(800)
        assertTrue(controller.approve() is ApprovalSheetDecisionResult.Submitted)
        val auditText = sink.readLines().joinToString("\n")
        assertFalse("uiSessionToken must never be written to audit logs", auditText.contains(secretToken))
        for (language in ResolvedLanguage.entries) {
            for (kind in ApprovalSheetNoticeKind.entries) {
                assertFalse(ApprovalSheetSpec.noticeText(kind, language).contains(secretToken))
            }
        }
    }

    @Test
    fun voiceApprovalRejectedForT3AndT2() {
        for (risk in listOf(RiskTier.T3_DESTRUCTIVE_OR_CONTROL, RiskTier.T2_EXTERNAL_OR_PERSIST)) {
            val clock = FakeClock()
            val broker = newBroker(clock)
            val request = createRequest(broker, risk.ordinal + 1, risk = risk)
            val controller = SpatialApprovalController(broker) { clock.nowMs }
            controller.tick()
            clock.advance(800)

            val voiceApprove = controller.approve(source = ApprovalInputSource.VOICE)
            assertEquals(ApprovalSheetDecisionResult.Rejected("VOICE_APPROVAL_FORBIDDEN"), voiceApprove)
            assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)
            assertTrue(controller.tick().state.hasPending)

            val voiceDeny = controller.deny(source = ApprovalInputSource.VOICE)
            assertEquals(ApprovalSheetDecisionResult.Rejected("VOICE_APPROVAL_FORBIDDEN"), voiceDeny)
            assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)

            // Only the explicit physical UI button path can decide.
            assertEquals(
                ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, request.approvalId),
                controller.approve(source = ApprovalInputSource.PHYSICAL_UI_BUTTON),
            )
            assertEquals(ApprovalState.APPROVED, broker.get(request.approvalId)?.state)
        }
    }

    @Test
    fun bilingualCopyAndRiskLabelMapping() {
        val zh = ApprovalSheetSpec.copyFor(ResolvedLanguage.ZH_CN)
        val en = ApprovalSheetSpec.copyFor(ResolvedLanguage.EN_US)
        assertNotEquals(zh.sheetTitle, en.sheetTitle)
        assertNotEquals(zh.deny, en.deny)
        assertNotEquals(zh.approveOnce, en.approveOnce)
        assertTrue(zh.deniedNotice.contains("未产生任何变更"))
        assertTrue(en.deniedNotice.contains("No changes"))
        assertTrue(zh.expiredNotice.contains("未产生任何变更"))
        assertTrue(en.expiredNotice.contains("No changes"))

        assertEquals("低风险", ApprovalSheetSpec.riskLabel(RiskTier.T0_READ_LOCAL, ResolvedLanguage.ZH_CN))
        assertEquals("中风险", ApprovalSheetSpec.riskLabel(RiskTier.T1_REVERSIBLE_UI, ResolvedLanguage.ZH_CN))
        assertEquals("高风险", ApprovalSheetSpec.riskLabel(RiskTier.T2_EXTERNAL_OR_PERSIST, ResolvedLanguage.ZH_CN))
        assertEquals("严重风险", ApprovalSheetSpec.riskLabel(RiskTier.T3_DESTRUCTIVE_OR_CONTROL, ResolvedLanguage.ZH_CN))
        assertEquals("Low", ApprovalSheetSpec.riskLabel(RiskTier.T0_READ_LOCAL, ResolvedLanguage.EN_US))
        assertEquals("Medium", ApprovalSheetSpec.riskLabel(RiskTier.T1_REVERSIBLE_UI, ResolvedLanguage.EN_US))
        assertEquals("High", ApprovalSheetSpec.riskLabel(RiskTier.T2_EXTERNAL_OR_PERSIST, ResolvedLanguage.EN_US))
        assertEquals("Critical", ApprovalSheetSpec.riskLabel(RiskTier.T3_DESTRUCTIVE_OR_CONTROL, ResolvedLanguage.EN_US))

        val colors = SpatialDesignTokensV2.defaultTokens.colors
        assertEquals(colors.success, ApprovalSheetSpec.riskColorToken(RiskTier.T0_READ_LOCAL, colors))
        assertEquals(colors.accentCyan, ApprovalSheetSpec.riskColorToken(RiskTier.T1_REVERSIBLE_UI, colors))
        assertEquals(colors.warn, ApprovalSheetSpec.riskColorToken(RiskTier.T2_EXTERNAL_OR_PERSIST, colors))
        assertEquals(colors.danger, ApprovalSheetSpec.riskColorToken(RiskTier.T3_DESTRUCTIVE_OR_CONTROL, colors))

        val clock = FakeClock()
        val broker = newBroker(clock)
        createRequest(broker, 1)
        val controller = SpatialApprovalController(broker) { clock.nowMs }
        val item = controller.tick().state.active!!
        assertEquals("防误触保护中 (1s)", ApprovalSheetSpec.approveButtonLabel(item, ResolvedLanguage.ZH_CN))
        assertEquals("Hold to confirm (1s)", ApprovalSheetSpec.approveButtonLabel(item, ResolvedLanguage.EN_US))
        assertEquals(1L, ApprovalSheetSpec.remainingSeconds(1L))
        assertEquals(1L, ApprovalSheetSpec.remainingSeconds(800L))
        assertEquals(1L, ApprovalSheetSpec.remainingSeconds(801L))
        assertEquals(2L, ApprovalSheetSpec.remainingSeconds(1001L))
        assertEquals(0L, ApprovalSheetSpec.remainingSeconds(-10L))
        assertEquals("已拒绝该操作，未产生任何变更。", ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.DENIED, ResolvedLanguage.ZH_CN))
        assertEquals(
            "Approval timed out; the action was canceled. No changes were made.",
            ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.EXPIRED, ResolvedLanguage.EN_US),
        )
    }

    @Test
    fun snapshotRedactsPreviewAndFiltersBindingMaterial() {
        val secret = "sk-test-secret-abcdef1234567890"
        val redactedByPolicy = SensitiveRedactor.redactArgsPreview(
            "workspace.write_file",
            jsonObject {
                put("apiKey", secret)
                put("path", "notes.md")
            },
        )
        assertFalse(redactedByPolicy.contains(secret))
        assertTrue(redactedByPolicy.contains("[REDACTED]"))

        val clock = FakeClock()
        val broker = newBroker(clock)
        // Simulate a broker/request carrying a raw unredacted preview: the UI snapshot factory
        // must still scrub secrets before display.
        val rawLeakyPreview = """{"api_key":"$secret","path":"notes.md"}"""
        val request = createRequest(broker, 1, preview = rawLeakyPreview, tainted = true)
        val snapshot = ApprovalSheetSnapshotFactory.fromRequest(request)

        assertFalse("Snapshot preview must not leak secrets", snapshot.redactedArgsPreview.contains(secret))
        assertTrue(snapshot.redactedArgsPreview.contains("[REDACTED]"))
        assertTrue(snapshot.tainted)
        assertEquals(request.approvalId, snapshot.approvalId)
        assertEquals("workspace.write_file", snapshot.canonicalToolName)
        assertEquals("Pico Test", snapshot.sourceDeviceName)
        assertFalse(snapshot.toString().contains(request.nonce))
        assertFalse(snapshot.toString().contains(request.canonicalArgsSha256))
        assertFalse(snapshot.toString().contains(request.bindingMac))
        assertEquals(ApprovalSheetSnapshotFactory.fromRequest(request), snapshot)

        val controller = SpatialApprovalController(broker) { clock.nowMs }
        val active = controller.tick().state.active!!
        assertTrue(active.snapshot.tainted)
        assertFalse(active.snapshot.redactedArgsPreview.contains(secret))
    }
}
