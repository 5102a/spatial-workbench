package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.acp.AcpEffectClass
import com.spatialworkbench.acp.ApprovalDecision
import com.spatialworkbench.acp.ApprovalDecisionValue
import com.spatialworkbench.acp.ApprovalRequest
import com.spatialworkbench.acp.ApprovalState
import com.spatialworkbench.acp.RiskTier
import com.spatialworkbench.acp.security.ApprovalBroker
import com.spatialworkbench.acp.security.ApprovalCreateResult
import com.spatialworkbench.acp.security.ApprovalTransitionResult
import com.spatialworkbench.acp.security.CanonicalJsonHasher
import com.spatialworkbench.acp.security.InMemoryAuditSink
import com.spatialworkbench.acp.security.TamperEvidentAuditLogger
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentcore.security.ExecutionContext
import com.spatialworkbench.agentcore.security.SensitiveRedactor
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    private class FakeClock(initialMs: Long = 1_700_000_000_000L) {
        @Volatile
        var nowMs: Long = initialMs

        fun advance(deltaMs: Long) {
            nowMs += deltaMs
        }
    }

    private class RealBrokerPort(private val broker: ApprovalBroker) : ApprovalBrokerPort {
        override fun hostUiSessionToken(): String = broker.hostUiSessionToken()

        override fun listPending(): List<ApprovalRequest> = broker.listPending()

        override fun get(approvalId: String): ApprovalRequest? = broker.get(approvalId)

        override fun submitDecision(decision: ApprovalDecision): ApprovalTransitionResult =
            broker.submitDecision(decision)
    }

    private class RecordingBrokerPort(
        private val delegate: ApprovalBrokerPort,
        private val onCall: (String) -> Unit = {},
    ) : ApprovalBrokerPort {
        @Volatile
        var listPendingCalls = 0

        @Volatile
        var getCalls = 0

        @Volatile
        var submitDecisionCalls = 0

        override fun hostUiSessionToken(): String = delegate.hostUiSessionToken()

        override fun listPending(): List<ApprovalRequest> {
            listPendingCalls++
            onCall("listPending")
            return delegate.listPending()
        }

        override fun get(approvalId: String): ApprovalRequest? {
            getCalls++
            onCall("get")
            return delegate.get(approvalId)
        }

        override fun submitDecision(decision: ApprovalDecision): ApprovalTransitionResult {
            submitDecisionCalls++
            onCall("submitDecision")
            return delegate.submitDecision(decision)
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
            val port = RecordingBrokerPort(RealBrokerPort(broker))
            val controller = SpatialApprovalController(port, { clock.nowMs })
            controller.tick()
            clock.advance(800)

            val listBefore = port.listPendingCalls
            val getBefore = port.getCalls
            val submitBefore = port.submitDecisionCalls

            val voiceApprove = controller.approve(source = ApprovalInputSource.VOICE)
            assertEquals(ApprovalSheetDecisionResult.Rejected("VOICE_APPROVAL_FORBIDDEN"), voiceApprove)
            assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)
            assertEquals("VOICE approve must not list broker pending", listBefore, port.listPendingCalls)
            assertEquals("VOICE approve must not read broker request", getBefore, port.getCalls)
            assertEquals("VOICE approve must never call broker submitDecision", submitBefore, port.submitDecisionCalls)
            assertTrue(controller.tick().state.hasPending)

            val listBeforeDeny = port.listPendingCalls
            val getBeforeDeny = port.getCalls
            val submitBeforeDeny = port.submitDecisionCalls
            val voiceDeny = controller.deny(source = ApprovalInputSource.VOICE)
            assertEquals(ApprovalSheetDecisionResult.Rejected("VOICE_APPROVAL_FORBIDDEN"), voiceDeny)
            assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)
            assertEquals("VOICE deny must not list broker pending", listBeforeDeny, port.listPendingCalls)
            assertEquals("VOICE deny must not read broker request", getBeforeDeny, port.getCalls)
            assertEquals("VOICE deny must never call broker submitDecision", submitBeforeDeny, port.submitDecisionCalls)

            // Only the explicit physical UI button path can decide.
            assertEquals(
                ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, request.approvalId),
                controller.approve(source = ApprovalInputSource.PHYSICAL_UI_BUTTON),
            )
            assertEquals(ApprovalState.APPROVED, broker.get(request.approvalId)?.state)
            assertEquals(submitBeforeDeny + 1, port.submitDecisionCalls)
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

    @Test
    fun retainOnlyExternalHeadRemovalResetsGuardForNextEntry() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val head = createRequest(broker, 1)
        val next = createRequest(broker, 2)
        val controller = SpatialApprovalController(broker) { clock.nowMs }

        val initial = controller.tick().state
        assertEquals(listOf(head.approvalId, next.approvalId), initial.items.map { it.snapshot.approvalId })
        clock.advance(800L)
        assertTrue(controller.uiState().active!!.approveEnabled)

        // Remove the head externally in the broker without local expiry, forcing retainOnly reconcile.
        val canceled = broker.cancelForTaskWithAudit("task-1")
        assertTrue(canceled.isSuccess)
        assertEquals(1, canceled.getOrThrow())
        assertEquals(ApprovalState.CANCELED, broker.get(head.approvalId)?.state)

        val tick = controller.tick()
        assertEquals(next.approvalId, tick.state.active?.snapshot?.approvalId)
        assertFalse("Next head must restart the 800 ms guard after retainOnly", tick.state.active!!.approveEnabled)
        assertEquals(800L, tick.state.active!!.approveGuardRemainingMs)
        assertEquals(
            ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"),
            controller.approve(),
        )
        clock.advance(799L)
        assertEquals(
            ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"),
            controller.approve(),
        )
        clock.advance(1L)
        assertTrue(controller.tick().state.active!!.approveEnabled)
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, next.approvalId),
            controller.approve(),
        )
        assertEquals(ApprovalState.APPROVED, broker.get(next.approvalId)?.state)
    }

    @Test
    fun otherExpiredEntryDoesNotBlockValidActiveApproveOrDeny() {
        // Approve path: head T2 lives 120 s; queued T3 expires at 60 s.
        val clock = FakeClock()
        val broker = newBroker(clock)
        val head = createRequest(broker, 1, risk = RiskTier.T2_EXTERNAL_OR_PERSIST)
        val other = createRequest(broker, 2, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val controller = SpatialApprovalController(broker) { clock.nowMs }
        assertEquals(listOf(head.approvalId, other.approvalId), controller.tick().state.items.map { it.snapshot.approvalId })

        clock.advance(60_800L)
        val approveResult = controller.approve()
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, head.approvalId),
            approveResult,
        )
        assertEquals(ApprovalState.APPROVED, broker.get(head.approvalId)?.state)
        assertEquals(ApprovalState.EXPIRED, broker.get(other.approvalId)?.state)

        // Deny path: same queue shape; non-head expiry must not block immediate denial of valid head.
        val denyClock = FakeClock()
        val denyBroker = newBroker(denyClock)
        val denyHead = createRequest(denyBroker, 1, risk = RiskTier.T2_EXTERNAL_OR_PERSIST)
        val denyOther = createRequest(denyBroker, 2, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val denyController = SpatialApprovalController(denyBroker) { denyClock.nowMs }
        assertEquals(
            listOf(denyHead.approvalId, denyOther.approvalId),
            denyController.tick().state.items.map { it.snapshot.approvalId },
        )
        denyClock.advance(60_000L)
        val denyResult = denyController.deny()
        assertEquals(
            ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.DENY, denyHead.approvalId),
            denyResult,
        )
        assertEquals(ApprovalState.DENIED, denyBroker.get(denyHead.approvalId)?.state)
        assertEquals(ApprovalState.EXPIRED, denyBroker.get(denyOther.approvalId)?.state)
    }

    @Test
    fun expiredActiveTargetReturnsExpiredAndAdvancesToNextValidEntry() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val head = createRequest(broker, 1, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val next = createRequest(broker, 2, risk = RiskTier.T2_EXTERNAL_OR_PERSIST)
        val controller = SpatialApprovalController(broker) { clock.nowMs }
        controller.tick()
        clock.advance(60_000L)

        val approveResult = controller.approve()
        assertEquals(ApprovalSheetDecisionResult.Expired(head.approvalId), approveResult)
        assertEquals(ApprovalState.EXPIRED, broker.get(head.approvalId)?.state)
        assertEquals(ApprovalState.PENDING, broker.get(next.approvalId)?.state)
        val after = controller.uiState()
        assertEquals(next.approvalId, after.active?.snapshot?.approvalId)
        assertFalse(after.active!!.approveEnabled)
        assertEquals(800L, after.active!!.approveGuardRemainingMs)

        val denyClock = FakeClock()
        val denyBroker = newBroker(denyClock)
        val denyHead = createRequest(denyBroker, 1, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val denyNext = createRequest(denyBroker, 2, risk = RiskTier.T2_EXTERNAL_OR_PERSIST)
        val denyController = SpatialApprovalController(denyBroker) { denyClock.nowMs }
        denyController.tick()
        denyClock.advance(60_000L)
        val denyResult = denyController.deny()
        assertEquals(ApprovalSheetDecisionResult.Expired(denyHead.approvalId), denyResult)
        assertEquals(ApprovalState.EXPIRED, denyBroker.get(denyHead.approvalId)?.state)
        assertEquals(ApprovalState.PENDING, denyBroker.get(denyNext.approvalId)?.state)
        assertEquals(denyNext.approvalId, denyController.uiState().active?.snapshot?.approvalId)
    }

    @Test
    fun rejectedDecisionKeepsValidSheetOpenWithLocalizedFailureNotice() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1)
        val rejectingPort = object : ApprovalBrokerPort {
            override fun hostUiSessionToken(): String = broker.hostUiSessionToken()

            override fun listPending(): List<ApprovalRequest> = broker.listPending()

            override fun get(approvalId: String): ApprovalRequest? = broker.get(approvalId)

            override fun submitDecision(decision: ApprovalDecision): ApprovalTransitionResult =
                ApprovalTransitionResult.Rejected("APPROVAL_BINDING_MISMATCH", "Approval MAC verification failed")
        }
        val controller = SpatialApprovalController(rejectingPort, { clock.nowMs })
        assertEquals(1, controller.tick().state.items.size)
        clock.advance(800L)

        val approveResult = controller.approve()
        assertEquals(ApprovalSheetDecisionResult.Rejected("APPROVAL_BINDING_MISMATCH"), approveResult)
        assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)
        val tick = controller.tick()
        assertTrue("Valid sheet must stay open after a rejected submission", tick.state.hasPending)
        assertEquals(request.approvalId, tick.state.active?.snapshot?.approvalId)
        assertEquals(ApprovalSheetNoticeKind.REJECTED, approvalDecisionNoticeKind(approveResult, tick))
        assertEquals(
            ApprovalSheetNoticeKind.REJECTED,
            approvalDecisionNoticeKind(ApprovalSheetDecisionResult.Rejected("APPROVAL_NOT_FOUND"), tick),
        )
        assertEquals(
            ApprovalSheetNoticeKind.REJECTED,
            approvalDecisionNoticeKind(ApprovalSheetDecisionResult.Rejected("APPROVAL_BROKER_UNAVAILABLE"), tick),
        )

        val denyResult = controller.deny()
        assertEquals(ApprovalSheetDecisionResult.Rejected("APPROVAL_BINDING_MISMATCH"), denyResult)
        assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)
        assertTrue(controller.uiState().hasPending)

        val zh = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.REJECTED, ResolvedLanguage.ZH_CN)
        val en = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.REJECTED, ResolvedLanguage.EN_US)
        assertNotEquals(zh, en)
        assertTrue(zh.contains("未提交"))
        assertTrue(zh.contains("请重试"))
        assertTrue(en.contains("not submitted"))
        assertTrue(en.contains("try again", ignoreCase = true))
    }

    @Test
    fun decisionNoticeKindDistinguishesGuardNoPendingExpiredAndGenericRejection() {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1)
        val controller = SpatialApprovalController(broker) { clock.nowMs }
        val pendingTick = controller.tick()
        assertTrue(pendingTick.state.hasPending)

        // Guard-active race: approve attempted inside the 800 ms anti-mis-touch guard.
        clock.advance(799L)
        val guardResult = controller.approve()
        assertEquals(ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"), guardResult)
        assertEquals(
            ApprovalSheetNoticeKind.GUARD_ACTIVE,
            approvalDecisionNoticeKind(guardResult, pendingTick),
        )
        assertEquals(ApprovalState.PENDING, broker.get(request.approvalId)?.state)

        // Generic submission failures keep the localized retry notice.
        for (reason in listOf(
            "APPROVAL_BINDING_MISMATCH",
            "APPROVAL_NOT_FOUND",
            "APPROVAL_BROKER_UNAVAILABLE",
            "VOICE_APPROVAL_FORBIDDEN",
            "UNKNOWN_FAILURE",
        )) {
            assertEquals(
                ApprovalSheetNoticeKind.REJECTED,
                approvalDecisionNoticeKind(ApprovalSheetDecisionResult.Rejected(reason), pendingTick),
            )
        }
        assertEquals(
            ApprovalSheetNoticeKind.EXPIRED,
            approvalDecisionNoticeKind(
                ApprovalSheetDecisionResult.Rejected("APPROVAL_EXPIRED"),
                pendingTick,
            ),
        )
        assertEquals(
            ApprovalSheetNoticeKind.EXPIRED,
            approvalDecisionNoticeKind(
                ApprovalSheetDecisionResult.Expired(request.approvalId),
                pendingTick,
            ),
        )
        assertEquals(
            ApprovalSheetNoticeKind.DENIED,
            approvalDecisionNoticeKind(
                ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.DENY, request.approvalId),
                pendingTick,
            ),
        )
        assertTrue(
            approvalDecisionNoticeKind(
                ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, request.approvalId),
                pendingTick,
            ) == null,
        )

        // No-pending race: the target expires before the click, leaving an empty queue.
        clock.advance(120_000L)
        val expiredTick = controller.tick()
        assertEquals(listOf(request.approvalId), expiredTick.expired.map { it.approvalId })
        assertFalse(expiredTick.state.hasPending)
        val noPendingResult = controller.approve()
        assertEquals(ApprovalSheetDecisionResult.Rejected("NO_PENDING_APPROVAL"), noPendingResult)
        assertEquals(
            ApprovalSheetNoticeKind.NO_PENDING,
            approvalDecisionNoticeKind(noPendingResult, expiredTick),
        )

        // Bilingual copy is accurate and distinct for guard-active / no-pending / generic rejection.
        val zhGuard = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.GUARD_ACTIVE, ResolvedLanguage.ZH_CN)
        val enGuard = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.GUARD_ACTIVE, ResolvedLanguage.EN_US)
        val zhNoPending = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.NO_PENDING, ResolvedLanguage.ZH_CN)
        val enNoPending = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.NO_PENDING, ResolvedLanguage.EN_US)
        val zhRejected = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.REJECTED, ResolvedLanguage.ZH_CN)
        val enRejected = ApprovalSheetSpec.noticeText(ApprovalSheetNoticeKind.REJECTED, ResolvedLanguage.EN_US)
        assertNotEquals(zhGuard, enGuard)
        assertNotEquals(zhNoPending, enNoPending)
        assertTrue(zhGuard.contains("防误触"))
        assertTrue(enGuard.contains("guard", ignoreCase = true))
        assertTrue(zhNoPending.contains("没有待审批"))
        assertTrue(enNoPending.contains("no pending", ignoreCase = true))
        assertEquals(3, setOf(zhGuard, zhNoPending, zhRejected).size)
        assertEquals(3, setOf(enGuard, enNoPending, enRejected).size)
        assertFalse(zhNoPending.contains("校验失败"))
        assertFalse(enNoPending.contains("verification"))
    }

    @Test
    fun shouldAnnounceApprovalOutcomeExcludesRejectedAndTransientNotices() {
        assertTrue(shouldAnnounceApprovalOutcome(ApprovalSheetNoticeKind.DENIED))
        assertTrue(shouldAnnounceApprovalOutcome(ApprovalSheetNoticeKind.EXPIRED))
        assertFalse(shouldAnnounceApprovalOutcome(ApprovalSheetNoticeKind.REJECTED))
        assertFalse(shouldAnnounceApprovalOutcome(ApprovalSheetNoticeKind.GUARD_ACTIVE))
        assertFalse(shouldAnnounceApprovalOutcome(ApprovalSheetNoticeKind.NO_PENDING))

        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1)
        val controller = SpatialApprovalController(broker) { clock.nowMs }
        val tick = controller.tick()

        val rejectedKind = approvalDecisionNoticeKind(
            ApprovalSheetDecisionResult.Rejected("APPROVAL_BINDING_MISMATCH"),
            tick,
        )
        assertEquals(ApprovalSheetNoticeKind.REJECTED, rejectedKind)
        assertFalse(
            "Rejected submissions must stay local and never trigger chat/TTS",
            shouldAnnounceApprovalOutcome(rejectedKind!!),
        )

        clock.advance(799L)
        val guardKind = approvalDecisionNoticeKind(
            ApprovalSheetDecisionResult.Rejected("APPROVAL_GUARD_ACTIVE"),
            tick,
        )
        assertEquals(ApprovalSheetNoticeKind.GUARD_ACTIVE, guardKind)
        assertFalse("Guard-active notice must stay local", shouldAnnounceApprovalOutcome(guardKind!!))

        val submittedDeny = ApprovalSheetDecisionResult.Submitted(
            ApprovalDecisionValue.DENY,
            request.approvalId,
        )
        val deniedKind = approvalDecisionNoticeKind(submittedDeny, tick)
        assertEquals(ApprovalSheetNoticeKind.DENIED, deniedKind)
        assertTrue(shouldAnnounceApprovalOutcome(deniedKind!!))
    }

    @Test
    fun approvalHostLoopSlowPollsWhileAgentActiveWithoutWake() = runBlocking {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val port = RecordingBrokerPort(RealBrokerPort(broker))
        val controller = SpatialApprovalController(port, { clock.nowMs })
        val runtime = SpatialApprovalHostRuntime({ controller }, Dispatchers.Default)
        val threeTicks = CompletableDeferred<Unit>()
        var callbacks = 0
        var callsAtThirdTick = -1
        val job = launch(Dispatchers.Default) {
            runApprovalHostLoop(
                runtime = runtime,
                wakeSignals = emptyFlow(),
                isAgentActive = { true },
                pollIntervalMs = 5L,
                idlePollIntervalMs = 20L,
                onTick = {
                    callbacks++
                    if (callbacks == 3) {
                        callsAtThirdTick = port.listPendingCalls
                        threeTicks.complete(Unit)
                    }
                },
            )
        }
        try {
            withTimeout(2_000L) { threeTicks.await() }
            assertTrue(
                "Active agent must slow-poll the broker without wake signals",
                port.listPendingCalls >= 3,
            )
            assertEquals(
                "Each slow discovery tick must reconcile the broker exactly once",
                3,
                callsAtThirdTick,
            )
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun approvalHostLoopActiveSlowPollWakesBeforeInterval() = runBlocking {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val port = RecordingBrokerPort(RealBrokerPort(broker))
        val controller = SpatialApprovalController(port, { clock.nowMs })
        val runtime = SpatialApprovalHostRuntime({ controller }, Dispatchers.Default)
        val wakeChannel = Channel<Unit>(Channel.CONFLATED)
        val wakeSignals = flow {
            for (unit in wakeChannel) emit(unit)
        }
        val firstTick = CompletableDeferred<Unit>()
        val secondTick = CompletableDeferred<Unit>()
        var callbacks = 0
        val job = launch(Dispatchers.Default) {
            runApprovalHostLoop(
                runtime = runtime,
                wakeSignals = wakeSignals,
                isAgentActive = { true },
                pollIntervalMs = 5L,
                idlePollIntervalMs = 10_000L,
                onTick = {
                    callbacks++
                    if (callbacks == 1) firstTick.complete(Unit)
                    if (callbacks == 2) secondTick.complete(Unit)
                },
            )
        }
        try {
            withTimeout(2_000L) { firstTick.await() }
            wakeChannel.trySend(Unit)
            withTimeout(2_000L) { secondTick.await() }
            assertEquals(2, port.listPendingCalls)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun approvalHostLoopDoesNotPollBrokerWhileIdle() = runBlocking {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val port = RecordingBrokerPort(RealBrokerPort(broker))
        val controller = SpatialApprovalController(port, { clock.nowMs })
        val runtime = SpatialApprovalHostRuntime({ controller }, Dispatchers.Default)
        val wakeChannel = Channel<Unit>(Channel.CONFLATED)
        val wakeSignals = flow {
            for (unit in wakeChannel) emit(unit)
        }
        val firstTick = CompletableDeferred<Unit>()
        val secondTick = CompletableDeferred<Unit>()
        var callbacks = 0
        val job = launch(Dispatchers.Default) {
            runApprovalHostLoop(
                runtime = runtime,
                wakeSignals = wakeSignals,
                isAgentActive = { false },
                pollIntervalMs = 5L,
                idlePollIntervalMs = 5L,
                onTick = {
                    callbacks++
                    if (callbacks == 1) firstTick.complete(Unit)
                    if (callbacks == 2) secondTick.complete(Unit)
                },
            )
        }
        try {
            withTimeout(2_000L) { firstTick.await() }
            assertEquals(1, port.listPendingCalls)
            delay(150L)
            assertEquals("Fully idle host must not poll the broker", 1, port.listPendingCalls)
            assertEquals(1, callbacks)

            wakeChannel.trySend(Unit)
            withTimeout(2_000L) { secondTick.await() }
            assertEquals(2, port.listPendingCalls)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun approvalHostLoopPollsWhilePendingAndReportsTimeout() = runBlocking {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1, risk = RiskTier.T3_DESTRUCTIVE_OR_CONTROL)
        val port = RecordingBrokerPort(RealBrokerPort(broker))
        val controller = SpatialApprovalController(port, { clock.nowMs })
        val runtime = SpatialApprovalHostRuntime({ controller }, Dispatchers.Default)
        val polled = CompletableDeferred<Unit>()
        val expiredTick = CompletableDeferred<ApprovalSheetTick>()
        var callbacks = 0
        val job = launch(Dispatchers.Default) {
            runApprovalHostLoop(
                runtime = runtime,
                wakeSignals = emptyFlow(),
                isAgentActive = { false },
                pollIntervalMs = 10L,
                idlePollIntervalMs = 10L,
                onTick = { tick ->
                    callbacks++
                    if (callbacks >= 2) polled.complete(Unit)
                    if (tick.expired.isNotEmpty() && !expiredTick.isCompleted) {
                        expiredTick.complete(tick)
                    }
                },
            )
        }
        try {
            withTimeout(2_000L) { polled.await() }
            assertTrue("Pending sheet must keep polling the broker", port.listPendingCalls >= 2)
            clock.advance(60_000L)
            val expired = withTimeout(2_000L) { expiredTick.await() }
            assertEquals(listOf(request.approvalId), expired.expired.map { it.approvalId })
            assertFalse(expired.state.hasPending)
            assertEquals(ApprovalState.EXPIRED, broker.get(request.approvalId)?.state)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun approvalSubmissionRunsOnInjectedIoDispatcherNotCallerThread() = runBlocking {
        val clock = FakeClock()
        val broker = newBroker(clock)
        val request = createRequest(broker, 1)
        val ioThreadName = "approval-test-io"
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, ioThreadName).apply { isDaemon = true }
        }
        val dispatcher = executor.asCoroutineDispatcher()
        val callThreads = CopyOnWriteArrayList<Pair<String, String>>()
        val port = RecordingBrokerPort(RealBrokerPort(broker)) { call ->
            callThreads.add(call to Thread.currentThread().name)
        }
        val controller = SpatialApprovalController(port, { clock.nowMs })
        val runtime = SpatialApprovalHostRuntime({ controller }, dispatcher)
        try {
            val initial = runtime.tick()
            assertEquals(1, initial.state.items.size)
            clock.advance(800L)
            val outcome = runtime.approve()
            assertEquals(
                ApprovalSheetDecisionResult.Submitted(ApprovalDecisionValue.APPROVE_ONCE, request.approvalId),
                outcome.result,
            )
            assertFalse(outcome.tick.state.hasPending)
            assertTrue("Broker work must execute through the IO dispatcher", callThreads.isNotEmpty())
            assertTrue(
                "All broker calls must run on $ioThreadName but got $callThreads",
                callThreads.all { it.second.startsWith(ioThreadName) },
            )
            assertTrue(callThreads.any { it.first == "listPending" })
            assertTrue(callThreads.any { it.first == "submitDecision" })
            assertFalse(
                "Caller thread must never execute broker calls",
                callThreads.any { it.second == Thread.currentThread().name },
            )
        } finally {
            dispatcher.close()
            executor.shutdownNow()
        }
    }
}
