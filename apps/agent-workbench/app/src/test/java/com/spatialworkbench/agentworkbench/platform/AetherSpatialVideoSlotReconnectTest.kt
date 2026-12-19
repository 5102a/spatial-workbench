package com.spatialworkbench.agentworkbench.platform

import android.view.Surface
import com.aetherdesk.ffi.MobileDisplayInfo
import com.aetherdesk.ffi.MobileEncodedFrame
import com.aetherdesk.ffi.MobileTelemetry
import com.aetherdesk.ffi.MobileViewerCallback
import com.aetherdesk.ffi.MobileViewerConnectInfo
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectPolicy
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherSpatialVideoSlotReconnectTest {
    @Test
    fun normalDisconnectUsesFinite1000_2000_4000BackoffAndManualConnectResetsBudget() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val decoder = FakeVideoSink()
        val slot = newSlot(core, decoder, delays)
        try {
            slot.connect(target("host-a"))
            assertEquals(1, core.calls.size)
            core.calls[0].deliverConnected()
            assertEquals(AetherConnectionState.CONNECTED, slot.state.value.connectionState)

            core.failure = IOException("network down")
            core.calls[0].callback.onDisconnected("network down")
            assertEquals(listOf(1000L), delays.pendingDelays())
            assertEquals(1, slot.reconnectState.value.attempt)
            assertTrue(slot.reconnectState.value.isRetrying)
            assertTrue(slot.state.value.lastError!!.contains("network down"))

            delays.completeNext()
            assertEquals(2, core.calls.size)
            assertEquals(listOf(2000L), delays.pendingDelays())
            assertEquals(2, slot.reconnectState.value.attempt)

            delays.completeNext()
            assertEquals(3, core.calls.size)
            assertEquals(listOf(4000L), delays.pendingDelays())
            assertEquals(3, slot.reconnectState.value.attempt)

            delays.completeNext()
            assertEquals(4, core.calls.size)
            assertTrue(delays.pendingDelays().isEmpty())
            assertEquals(4, core.calls.size)
            assertEquals(AetherConnectionState.ERROR, slot.state.value.connectionState)
            assertTrue(slot.reconnectState.value.hasExhaustedRetries)
            assertFalse(slot.reconnectState.value.isRetrying)

            core.failure = null
            slot.connect(target("host-a"))
            assertEquals(5, core.calls.size)
            core.calls[4].deliverConnected()
            core.calls[4].callback.onDisconnected("after manual reset")
            assertEquals(listOf(1000L), delays.pendingDelays())
            assertEquals(1, slot.reconnectState.value.attempt)
        } finally {
            slot.release()
        }
    }

    @Test
    fun hevcFallbackSuccessThenDisconnectStillUsesBoundedRetryBudget() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val decoder = FakeVideoSink()
        val slot = newSlot(core, decoder, delays)
        try {
            decoder.outcome = DecodeOutcome(
                hevcFallbackRequested = true,
                error = "hevc decoder init failed",
            )
            slot.connect(target("host-hevc"))
            core.calls[0].deliverConnected()
            core.calls[0].callback.onVideoFrame(hevcFrame())
            assertEquals(listOf(0L), delays.pendingDelays())
            assertEquals(AetherConnectionState.DISCONNECTED, slot.state.value.connectionState)

            delays.completeNext()
            assertEquals(2, core.calls.size)
            assertEquals("host-hevc", core.calls[1].hostId)
            core.calls[1].deliverConnected()
            assertEquals(AetherConnectionState.CONNECTED, slot.state.value.connectionState)
            assertFalse(slot.reconnectState.value.isRetrying)
            assertTrue(decoder.avcOnlyRequested)

            core.failure = IOException("wifi blip")
            core.calls[1].callback.onDisconnected("wifi blip")
            assertEquals(listOf(1000L), delays.pendingDelays())
            delays.completeNext()
            assertEquals(3, core.calls.size)
            assertEquals(listOf(2000L), delays.pendingDelays())
            delays.completeNext()
            assertEquals(4, core.calls.size)
            assertEquals(listOf(4000L), delays.pendingDelays())
            delays.completeNext()
            assertEquals(5, core.calls.size)
            assertTrue(delays.pendingDelays().isEmpty())
            assertEquals(5, core.calls.size)
            assertEquals(AetherConnectionState.ERROR, slot.state.value.connectionState)
            assertTrue(slot.reconnectState.value.hasExhaustedRetries)
            assertTrue(slot.state.value.lastError!!.contains("wifi blip"))
            assertTrue(delays.pendingDelays().isEmpty())
        } finally {
            slot.release()
        }
    }

    @Test
    fun transportFailureDuringFallbackKeepsOriginalErrorAndUsesOrdinaryRetry() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val decoder = FakeVideoSink()
        val slot = newSlot(core, decoder, delays)
        try {
            decoder.outcome = DecodeOutcome(hevcFallbackRequested = true)
            slot.connect(target("host-a"))
            core.calls[0].deliverConnected()
            core.calls[0].callback.onVideoFrame(hevcFrame())
            assertEquals(listOf(0L), delays.pendingDelays())

            core.failure = IOException("QUIC handshake timed out")
            delays.completeNext()
            assertEquals(2, core.calls.size)
            assertEquals(listOf(1000L), delays.pendingDelays())
            assertEquals("QUIC handshake timed out", slot.state.value.lastError)
            assertTrue(slot.reconnectState.value.isRetrying)
            assertEquals(1, slot.reconnectState.value.attempt)
            assertEquals("QUIC handshake timed out", slot.reconnectState.value.lastError)
            assertFalse(slot.reconnectState.value.hasExhaustedRetries)
            assertFalse(slot.state.value.lastError!!.contains("HEVC decoder fallback failed"))

            delays.completeNext()
            assertEquals(3, core.calls.size)
            assertEquals(listOf(2000L), delays.pendingDelays())
            assertEquals(2, slot.reconnectState.value.attempt)

            delays.completeNext()
            assertEquals(4, core.calls.size)
            assertEquals(listOf(4000L), delays.pendingDelays())
            assertEquals(3, slot.reconnectState.value.attempt)

            delays.completeNext()
            assertEquals(5, core.calls.size)
            assertTrue(delays.pendingDelays().isEmpty())
            assertEquals(AetherConnectionState.ERROR, slot.state.value.connectionState)
            assertTrue(slot.reconnectState.value.hasExhaustedRetries)
            assertEquals("QUIC handshake timed out", slot.state.value.lastError)
        } finally {
            slot.release()
        }
    }

    @Test
    fun secondHevcFailureTearsDownSessionAndRejectsFurtherFramesAndInput() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val decoder = FakeVideoSink()
        val slot = newSlot(core, decoder, delays)
        try {
            decoder.outcome = DecodeOutcome(hevcFallbackRequested = true, error = "initial HEVC failure")
            slot.connect(target("host-hevc"))
            core.calls[0].deliverConnected()
            core.calls[0].callback.onVideoFrame(hevcFrame())
            delays.completeNext()
            assertEquals(2, core.calls.size)
            core.calls[1].deliverConnected()
            assertTrue(slot.sendHidKey(0x04u, true))
            assertTrue(slot.sendMouseButton(0.25f, 0.75f, AetherMouseButton.LEFT, pressed = true))

            val secondSession = core.calls[1].session
            decoder.outcome = DecodeOutcome(hevcFallbackRequested = true, error = "fallback HEVC failed")
            core.calls[1].callback.onVideoFrame(hevcFrame())

            assertTrue(core.calls[0].session.disconnected)
            assertTrue(core.calls[0].session.closed)
            assertTrue(secondSession.disconnected)
            assertTrue(secondSession.closed)
            assertTrue(decoder.resetCount >= 2)
            assertEquals(AetherConnectionState.ERROR, slot.state.value.connectionState)
            assertTrue(slot.reconnectState.value.hasExhaustedRetries)
            assertTrue(slot.state.value.lastError!!.contains("HEVC decoder fallback failed"))

            assertFalse(slot.sendPointerMove(0.1f, 0.1f))
            assertFalse(slot.sendMouseButton(0.1f, 0.1f, AetherMouseButton.LEFT, pressed = true))
            assertFalse(slot.sendHidKey(0x04u, pressed = true))

            val callsBeforeStaleCallbacks = core.calls.size
            val errorBeforeStaleCallbacks = slot.state.value.lastError
            core.calls[0].callback.onDisconnected("stale disconnect")
            core.calls[0].callback.onVideoFrame(hevcFrame())
            core.calls[1].callback.onDisconnected("stale disconnect 2")
            core.calls[1].callback.onVideoFrame(hevcFrame())
            assertEquals(callsBeforeStaleCallbacks, core.calls.size)
            assertTrue(delays.pendingDelays().isEmpty())
            assertEquals(AetherConnectionState.ERROR, slot.state.value.connectionState)
            assertEquals(errorBeforeStaleCallbacks, slot.state.value.lastError)
        } finally {
            slot.release()
        }
    }

    @Test
    fun staleFallbackCoroutineCannotOverrideNewManualConnect() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val decoder = FakeVideoSink()
        val slot = newSlot(core, decoder, delays)
        try {
            decoder.outcome = DecodeOutcome(hevcFallbackRequested = true)
            slot.connect(target("host-old"))
            core.calls[0].deliverConnected()
            core.calls[0].callback.onVideoFrame(hevcFrame())
            assertEquals(listOf(0L), delays.pendingDelays())

            slot.connect(target("host-new"))
            assertEquals(2, core.calls.size)
            assertEquals("host-new", core.calls[1].hostId)
            assertEquals(AetherConnectionState.CONNECTING, slot.state.value.connectionState)

            delays.completeNext()
            assertEquals(2, core.calls.size)
            assertEquals("host-new", core.calls.last().hostId)
            assertEquals("host-new", slot.state.value.hostId)
        } finally {
            slot.release()
        }
    }

    @Test
    fun focusLossReleasesHeldInputsWithoutBlockingPointerOrRemainingViewOnly() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val slot = newSlot(core, FakeVideoSink(), delays)
        try {
            slot.connect(target("host-a"))
            core.calls[0].deliverConnected()
            val session = core.calls[0].session
            assertTrue(slot.sendMouseButton(0.2f, 0.3f, AetherMouseButton.LEFT, pressed = true))
            assertTrue(slot.sendHidKey(0x04u, pressed = true))
            session.events.clear()

            slot.setFocusActive(false)

            assertFalse(slot.state.value.viewOnly)
            assertTrue(session.events.any { it == "mouse:left:false" })
            assertTrue(session.events.any { it == "key:4:false" })
            session.events.clear()
            slot.releaseHeldInputs()
            assertTrue(session.events.isEmpty())
            assertTrue(slot.sendPointerMove(0.4f, 0.5f))
        } finally {
            slot.release()
        }
    }

    @Test
    fun selectDisplayDetachDisconnectReleaseAndRemoteDisconnectReleaseHeldInputs() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val slot = newSlot(core, FakeVideoSink(), delays)
        try {
            slot.connect(target("host-a"))
            core.calls[0].deliverConnected()
            val session = core.calls[0].session
            assertTrue(slot.sendMouseButton(0.2f, 0.3f, AetherMouseButton.LEFT, pressed = true))
            assertTrue(slot.sendHidKey(0x04u, pressed = true))
            session.events.clear()
            slot.selectDisplay(1u)
            assertReleased(session)
            assertNoResidualHeldInputs(slot, session)

            assertTrue(slot.sendMouseButton(0.2f, 0.3f, AetherMouseButton.LEFT, pressed = true))
            assertTrue(slot.sendHidKey(0x04u, pressed = true))
            session.events.clear()
            slot.detachSurface(null)
            assertReleased(session)
            assertNoResidualHeldInputs(slot, session)

            assertTrue(slot.sendMouseButton(0.2f, 0.3f, AetherMouseButton.LEFT, pressed = true))
            assertTrue(slot.sendHidKey(0x04u, pressed = true))
            session.events.clear()
            slot.disconnect()
            assertReleased(session)
            assertNoResidualHeldInputs(slot, session)

            slot.connect(target("host-b"))
            core.calls[1].deliverConnected()
            val session2 = core.calls[1].session
            assertTrue(slot.sendMouseButton(0.2f, 0.3f, AetherMouseButton.LEFT, pressed = true))
            assertTrue(slot.sendHidKey(0x04u, pressed = true))
            session2.events.clear()
            core.calls[1].callback.onDisconnected("remote closed")
            assertReleased(session2)
            assertNoResidualHeldInputs(slot, session2)

            slot.connect(target("host-c"))
            core.calls[2].deliverConnected()
            val session3 = core.calls[2].session
            assertTrue(slot.sendMouseButton(0.2f, 0.3f, AetherMouseButton.LEFT, pressed = true))
            assertTrue(slot.sendHidKey(0x04u, pressed = true))
            session3.events.clear()
            slot.release()
            assertReleased(session3)
            assertTrue(slot.sendPointerMove(0.1f, 0.1f).not())
        } finally {
            slot.release()
        }
    }

    @Test
    fun sendTextInterruptionReleasesShiftAndCharacterKeys() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val slot = newSlot(core, FakeVideoSink(), delays)
        try {
            slot.connect(target("host-a"))
            core.calls[0].deliverConnected()
            val session = core.calls[0].session

            session.failOnPressedHid = 0x04u
            session.events.clear()
            assertTrue(runCatching { slot.sendText("a") }.isFailure)
            assertTrue(session.events.contains("key:4:false"))
            session.events.clear()
            session.failOnPressedHid = null
            slot.releaseHeldInputs()
            assertTrue(session.events.isEmpty())

            session.failOnPressedHid = 0xE1u
            session.events.clear()
            assertTrue(runCatching { slot.sendText("A") }.isFailure)
            assertTrue(session.events.contains("key:225:false"))
            session.events.clear()
            session.failOnPressedHid = null
            slot.releaseHeldInputs()
            assertTrue(session.events.isEmpty())
        } finally {
            slot.release()
        }
    }

    @Test
    fun decodeOutcomeDefaultsAreInert() {
        val outcome = DecodeOutcome()
        assertFalse(outcome.requestKeyframe)
        assertFalse(outcome.hevcFallbackRequested)
        assertNull(outcome.error)
        assertEquals(outcome, DecodeOutcome(false, false, null))
    }

    @Test
    fun connectNormalizesLegacyQualityAndClampsFps() {
        val delays = DelayController()
        val core = FakeViewerCore()
        val slot = newSlot(core, FakeVideoSink(), delays)
        try {
            slot.connect(
                AetherConnectTarget(
                    hostId = "host-a",
                    qualityPreset = "coding_sharp",
                    targetFps = 90,
                ),
            )
            assertEquals("sharp", core.calls[0].qualityPreset)
            assertEquals(60u.toUShort(), core.calls[0].targetFps)
            assertEquals("sharp", slot.state.value.qualityPreset)
            assertEquals(60, slot.state.value.targetFps)
        } finally {
            slot.release()
        }
    }

    @Test
    fun settingChangesDuringBackoffKeepRetryAliveAndUseLatestTarget() {
        val h = TestHarness()
        try {
            h.slot.connect(
                AetherConnectTarget(
                    hostId = "host-1",
                    qualityPreset = "smooth",
                    targetFps = 60,
                    viewOnly = false,
                    initialDisplayId = 1u,
                    privacyScreenOverride = false,
                ),
            )
            assertEquals(1, h.core.calls.size)
            val first = h.core.calls[0]
            first.callback.onConnected(h.sampleConnectInfo())
            assertEquals(AetherConnectionState.CONNECTED, h.slot.state.value.connectionState)

            first.callback.onDisconnected("network drop")
            assertEquals(1, h.delays.size)
            assertEquals(1_000L, h.delays[0].first)

            // Mutate every setting backed by lastTarget.copy(...) while waiting in backoff.
            h.slot.setViewOnly(true)
            h.slot.setPrivacyScreen(true)
            h.slot.selectDisplay(2u)
            h.slot.updateQuality("sharp", 45)

            // Firing the backoff timer must still reconnect with the updated values.
            h.completeNextDelay()
            assertEquals(2, h.core.calls.size)
            val retry = h.core.calls[1]
            assertEquals("sharp", retry.qualityPreset)
            assertEquals(45.toUShort(), retry.targetFps)
            assertTrue(retry.viewOnly)

            retry.callback.onConnected(h.sampleConnectInfo())
            assertEquals(AetherConnectionState.CONNECTED, h.slot.state.value.connectionState)
            assertEquals(2u, h.slot.state.value.activeDisplayId)
            assertTrue(h.slot.state.value.viewOnly)
            assertEquals("sharp", h.slot.state.value.qualityPreset)
            assertEquals(45, h.slot.state.value.targetFps)
            assertEquals(listOf(2u), retry.session.selectedDisplays)
            assertEquals(listOf(true), retry.session.privacySettings)
        } finally {
            h.slot.release()
        }
    }

    @Test
    fun settingChangesDuringConnectingAreNotOverwrittenByOldTarget() {
        val h = TestHarness()
        try {
            h.core.onBeforeReturn = {
                // Simulate UI changing settings while connectViewer() is still in flight.
                h.slot.setViewOnly(true)
                h.slot.setPrivacyScreen(true)
                h.slot.selectDisplay(2u)
                h.slot.updateQuality("balanced", 30)
            }
            h.slot.connect(
                AetherConnectTarget(
                    hostId = "host-1",
                    qualityPreset = "smooth",
                    targetFps = 60,
                    viewOnly = false,
                    initialDisplayId = 1u,
                    privacyScreenOverride = false,
                ),
            )
            val call = h.core.calls.single()
            assertEquals(listOf(true), call.session.viewOnlySettings)
            assertEquals(listOf("smooth" to 30.toUShort()), call.session.qualityUpdates)

            call.callback.onConnected(h.sampleConnectInfo())
            assertEquals(2u, h.slot.state.value.activeDisplayId)
            assertTrue(h.slot.state.value.viewOnly)
            assertEquals("smooth", h.slot.state.value.qualityPreset)
            assertEquals(30, h.slot.state.value.targetFps)
            assertEquals(listOf(2u), call.session.selectedDisplays)
            assertEquals(listOf(true), call.session.privacySettings)
        } finally {
            h.slot.release()
        }
    }

    @Test
    fun reconnectFollowsBoundedPolicyResetsOnSuccessAndStopsOnManualDisconnect() {
        val h = TestHarness()
        try {
            h.core.failNextWith = IllegalStateException("offline")
            h.slot.connect(AetherConnectTarget(hostId = "host-1"))
            assertEquals(1, h.delays.size)
            assertEquals(1_000L, h.delays[0].first)

            // Fail attempts 1..2 to verify delays [1s, 2s, 4s], then exhaust on 4th attempt.
            repeat(AetherReconnectPolicy.MAX_ATTEMPTS - 1) {
                h.core.failNextWith = IllegalStateException("offline")
                h.completeNextDelay()
            }
            assertEquals(AetherReconnectPolicy.RETRY_DELAYS_MS, h.delays.map { it.first })

            // Final retry fails and must NOT schedule a 5th retry.
            h.core.failNextWith = IllegalStateException("still offline")
            h.completeNextDelay()
            assertEquals(AetherReconnectPolicy.MAX_ATTEMPTS, h.delays.size)
            assertEquals(AetherConnectionState.ERROR, h.slot.state.value.connectionState)

            // Fresh connect resets counter; succeeding resets counter again after earlier failures.
            h.core.failNextWith = IllegalStateException("blip 1")
            h.slot.connect(AetherConnectTarget(hostId = "host-1"))
            assertEquals(1_000L, h.delays.last().first)
            h.core.failNextWith = IllegalStateException("blip 2")
            h.completeNextDelay()
            assertEquals(2_000L, h.delays.last().first)

            h.completeNextDelay()
            val connectedCall = h.core.calls.last()
            connectedCall.callback.onConnected(h.sampleConnectInfo())
            assertEquals(AetherConnectionState.CONNECTED, h.slot.state.value.connectionState)

            connectedCall.callback.onDisconnected("drop after success")
            assertEquals(1_000L, h.delays.last().first)

            // Manual disconnect during backoff cancels the pending retry.
            val countBeforeDisconnect = h.core.calls.size
            h.slot.disconnect()
            assertEquals(AetherConnectionState.DISCONNECTED, h.slot.state.value.connectionState)
            h.completeNextDelay()
            assertEquals(countBeforeDisconnect, h.core.calls.size)
            assertFalse(h.slot.state.value.isConnected)
        } finally {
            h.slot.release()
        }
    }

    @Test
    fun releaseMouseButtonIfHeldAndReleaseHeldInputsAreIdempotent() {
        val h = TestHarness()
        try {
            h.slot.connect(AetherConnectTarget(hostId = "host-1"))
            val call = h.core.calls.single()
            call.callback.onConnected(h.sampleConnectInfo())

            h.slot.sendMouseButton(0.4f, 0.6f, AetherMouseButton.RIGHT, true)
            h.slot.sendHidKey(0xE0u, true)

            // Releasing an unheld button must not emit anything.
            h.slot.releaseMouseButtonIfHeld(0.4f, 0.6f, AetherMouseButton.LEFT)
            assertEquals(1, call.session.mouseEvents.size)

            // First release emits false; second call is a no-op.
            h.slot.releaseMouseButtonIfHeld(0.4f, 0.6f, AetherMouseButton.RIGHT)
            h.slot.releaseMouseButtonIfHeld(0.4f, 0.6f, AetherMouseButton.RIGHT)
            assertEquals(
                listOf("right" to true, "right" to false),
                call.session.mouseEvents.map { it.first to it.second },
            )

            // Remaining held key is released on releaseHeldInputs().
            h.slot.releaseHeldInputs()
            assertEquals(
                listOf(0xE0u.toUShort() to true, 0xE0u.toUShort() to false),
                call.session.keyEvents,
            )
        } finally {
            h.slot.release()
        }
    }

    private fun newSlot(
        core: FakeViewerCore,
        decoder: FakeVideoSink,
        delays: DelayController,
    ): AetherSpatialVideoSlot = AetherSpatialVideoSlot(
        slotId = "test-slot",
        viewerCore = core,
        decoder = decoder,
        ioDispatcher = Dispatchers.Unconfined,
        delayFn = { ms -> delays.delay(ms) },
    )

    private fun target(hostId: String): AetherConnectTarget = AetherConnectTarget(
        hostId = hostId,
        directAddr = "192.168.1.10:5000",
        qualityPreset = "smooth",
        targetFps = 60,
    )

    private fun hevcFrame(): MobileEncodedFrame = MobileEncodedFrame(
        frameId = 7u,
        displayId = 0u,
        codec = "hevc",
        isKeyframe = true,
        timestampUs = 1_000_000uL,
        payload = byteArrayOf(1, 2, 3),
    )

    private fun assertReleased(session: FakeViewerSession) {
        assertTrue("Expected mouse release, got ${session.events}", session.events.contains("mouse:left:false"))
        assertTrue("Expected key release, got ${session.events}", session.events.contains("key:4:false"))
    }

    private fun assertNoResidualHeldInputs(slot: AetherSpatialVideoSlot, session: FakeViewerSession) {
        session.events.clear()
        slot.releaseHeldInputs()
        assertTrue("Held inputs should have been cleared, got ${session.events}", session.events.isEmpty())
    }

    private class DelayController {
        data class PendingDelay(
            val ms: Long,
            val gate: CompletableDeferred<Unit>,
        )

        private val pending = mutableListOf<PendingDelay>()

        suspend fun delay(ms: Long) {
            val gate = CompletableDeferred<Unit>()
            pending += PendingDelay(ms, gate)
            gate.await()
        }

        fun pendingDelays(): List<Long> = pending.map { it.ms }

        fun completeNext() {
            assertTrue("No pending delay to complete", pending.isNotEmpty())
            val next = pending.removeAt(0)
            next.gate.complete(Unit)
        }
    }

    private data class HeadConnectCall(
        val hostId: String,
        val qualityPreset: String,
        val targetFps: UShort,
        val viewOnly: Boolean,
        val callback: MobileViewerCallback,
        val session: FakeViewerSession,
    ) {
        fun deliverConnected() {
            callback.onConnected(fakeConnectInfo())
        }
    }

    private class FakeViewerCore : SpatialViewerCore {
        val calls = mutableListOf<HeadConnectCall>()
        var failure: Throwable? = null

        override fun connectViewer(
            hostId: String,
            directAddr: String,
            relayUrl: String,
            relayToken: String,
            qualityPreset: String,
            targetFps: UShort,
            viewOnly: Boolean,
            callback: MobileViewerCallback,
        ): SpatialViewerSession {
            val call = HeadConnectCall(
                hostId = hostId,
                qualityPreset = qualityPreset,
                targetFps = targetFps,
                viewOnly = viewOnly,
                callback = callback,
                session = FakeViewerSession(),
            )
            calls += call
            failure?.let {
                throw it
            }
            return call.session
        }
    }

    private class FakeViewerSession : SpatialViewerSession {
        val events = mutableListOf<String>()
        var disconnected = false
        var closed = false
        var failOnPressedHid: UShort? = null

        override fun disconnect() {
            disconnected = true
        }

        override fun close() {
            closed = true
        }

        override fun sendPointerMove(displayId: UInt, x: Float, y: Float, dx: Short, dy: Short) {
            events += "move:$displayId:$x:$y"
        }

        override fun sendMouseButton(
            displayId: UInt,
            x: Float,
            y: Float,
            button: String,
            pressed: Boolean,
        ) {
            events += "mouse:$button:$pressed"
        }

        override fun sendMouseWheel(displayId: UInt, x: Float, y: Float, deltaX: Float, deltaY: Float) {
            events += "wheel:$deltaX:$deltaY"
        }

        override fun sendKey(hidUsage: UShort, pressed: Boolean) {
            events += "key:${hidUsage.toInt()}:$pressed"
            if (pressed && failOnPressedHid == hidUsage) {
                throw IOException("session link closed")
            }
        }

        override fun sendShortcutSequence(hidUsages: List<UShort>) {
            events += "shortcut:$hidUsages"
        }

        override fun sendSystemShortcut(name: String) {
            events += "system:$name"
        }

        override fun sendClipboardText(text: String) {
            events += "clipboard:$text"
        }

        override fun selectDisplay(displayId: UInt) {
            events += "display:$displayId"
        }

        override fun updateQuality(qualityPreset: String, targetFps: UShort) {
            events += "quality:$qualityPreset:$targetFps"
        }

        override fun setViewOnly(viewOnly: Boolean) {
            events += "viewOnly:$viewOnly"
        }

        override fun setPrivacyScreen(enabled: Boolean) {
            events += "privacy:$enabled"
        }

        override fun requestKeyframe(displayId: UInt) {
            events += "keyframe:$displayId"
        }

        override fun sendPowerAction(action: String) {
            events += "power:$action"
        }
    }

    private class FakeVideoSink : SpatialVideoSink {
        var outcome: DecodeOutcome = DecodeOutcome()
        var resetCount = 0
        var avcOnlyRequested = false
        var released = false
        val codecNames = mutableListOf<String>()

        override fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String? {
            codecNames += codecName
            return null
        }

        override fun detachSurface() = Unit

        override fun resetCodec() {
            resetCount += 1
        }

        override fun setPreferAvcOnly(prefer: Boolean) {
            avcOnlyRequested = prefer
        }

        override fun submitFrame(
            codecName: String,
            isKeyframe: Boolean,
            timestampUs: Long,
            annexB: ByteArray,
        ): DecodeOutcome = outcome

        override fun release() {
            released = true
        }
    }

    private data class MainConnectCall(
        val hostId: String,
        val qualityPreset: String,
        val targetFps: UShort,
        val viewOnly: Boolean,
        val callback: MobileViewerCallback,
        val session: FakeSpatialViewerSession,
    )

    private class FakeSpatialViewerSession : SpatialViewerSession {
        var disconnected = false
        var closed = false
        val mouseEvents = mutableListOf<Triple<String, Boolean, Pair<Float, Float>>>()
        val keyEvents = mutableListOf<Pair<UShort, Boolean>>()
        val selectedDisplays = mutableListOf<UInt>()
        val privacySettings = mutableListOf<Boolean>()
        val viewOnlySettings = mutableListOf<Boolean>()
        val qualityUpdates = mutableListOf<Pair<String, UShort>>()
        val keyframeRequests = mutableListOf<UInt>()

        override fun disconnect() {
            disconnected = true
        }

        override fun close() {
            closed = true
        }

        override fun sendPointerMove(displayId: UInt, x: Float, y: Float, dx: Short, dy: Short) = Unit

        override fun sendMouseButton(displayId: UInt, x: Float, y: Float, button: String, pressed: Boolean) {
            mouseEvents += Triple(button, pressed, x to y)
        }

        override fun sendMouseWheel(displayId: UInt, x: Float, y: Float, deltaX: Float, deltaY: Float) = Unit

        override fun sendKey(hidUsage: UShort, pressed: Boolean) {
            keyEvents += hidUsage to pressed
        }

        override fun sendShortcutSequence(hidUsages: List<UShort>) = Unit
        override fun sendSystemShortcut(name: String) = Unit
        override fun sendClipboardText(text: String) = Unit

        override fun selectDisplay(displayId: UInt) {
            selectedDisplays += displayId
        }

        override fun updateQuality(qualityPreset: String, targetFps: UShort) {
            qualityUpdates += qualityPreset to targetFps
        }

        override fun setViewOnly(viewOnly: Boolean) {
            viewOnlySettings += viewOnly
        }

        override fun setPrivacyScreen(enabled: Boolean) {
            privacySettings += enabled
        }

        override fun requestKeyframe(displayId: UInt) {
            keyframeRequests += displayId
        }

        override fun sendPowerAction(action: String) = Unit
    }

    private class FakeSpatialViewerCore : SpatialViewerCore {
        val calls = mutableListOf<MainConnectCall>()
        var failNextWith: Exception? = null
        var onBeforeReturn: ((MainConnectCall) -> Unit)? = null

        override fun connectViewer(
            hostId: String,
            directAddr: String,
            relayUrl: String,
            relayToken: String,
            qualityPreset: String,
            targetFps: UShort,
            viewOnly: Boolean,
            callback: MobileViewerCallback,
        ): SpatialViewerSession {
            failNextWith?.let { err ->
                failNextWith = null
                throw err
            }
            val session = FakeSpatialViewerSession()
            val call = MainConnectCall(hostId, qualityPreset, targetFps, viewOnly, callback, session)
            calls += call
            onBeforeReturn?.invoke(call)
            return session
        }
    }

    private class NoOpVideoSink : SpatialVideoSink {
        override fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String? = null
        override fun detachSurface() = Unit
        override fun resetCodec() = Unit
        override fun setPreferAvcOnly(prefer: Boolean) = Unit
        override fun submitFrame(codecName: String, isKeyframe: Boolean, timestampUs: Long, annexB: ByteArray): DecodeOutcome =
            DecodeOutcome()
        override fun release() = Unit
    }

    private class TestHarness {
        val core = FakeSpatialViewerCore()
        val delays = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
        val slot = AetherSpatialVideoSlot(
            slotId = "slot_test",
            viewerCore = core,
            decoder = NoOpVideoSink(),
            ioDispatcher = Dispatchers.Unconfined,
            delayFn = { ms ->
                val gate = CompletableDeferred<Unit>()
                delays += ms to gate
                gate.await()
            },
        )

        fun completeNextDelay() {
            val (_, gate) = delays.last()
            gate.complete(Unit)
        }

        fun sampleConnectInfo(hostId: String = "host-1"): MobileViewerConnectInfo = MobileViewerConnectInfo(
            hostName = "PC",
            hostId = hostId,
            hostOs = "Windows",
            codec = "h264",
            bitDepth = 8u,
            displayWidth = 1920u,
            displayHeight = 1080u,
            displays = listOf(
                MobileDisplayInfo(1u, "Primary", 1920u, 1080u, 60u, isPrimary = true, isVirtual = false),
                MobileDisplayInfo(2u, "Secondary", 2560u, 1440u, 60u, isPrimary = false, isVirtual = false),
            ),
        )
    }
}

private fun fakeConnectInfo(): MobileViewerConnectInfo = MobileViewerConnectInfo(
    hostName = "Test PC",
    hostId = "host-a",
    hostOs = "windows",
    codec = "hevc",
    bitDepth = 8u.toUByte(),
    displayWidth = 1920u,
    displayHeight = 1080u,
    displays = listOf(
        MobileDisplayInfo(
            displayId = 0u,
            name = "Primary",
            width = 1920u,
            height = 1080u,
            refreshHz = 60u.toUShort(),
            isPrimary = true,
            isVirtual = false,
        ),
        MobileDisplayInfo(
            displayId = 1u,
            name = "Secondary",
            width = 2560u,
            height = 1440u,
            refreshHz = 60u.toUShort(),
            isPrimary = false,
            isVirtual = false,
        ),
    ),
)
