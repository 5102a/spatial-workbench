package com.spatialworkbench.agentworkbench.platform

import android.view.Surface
import com.aetherdesk.ffi.MobileDisplayInfo
import com.aetherdesk.ffi.MobileViewerCallback
import com.aetherdesk.ffi.MobileViewerConnectInfo
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AetherSpatialVideoSlotReconnectTest {
    private data class ConnectCall(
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
        val calls = mutableListOf<ConnectCall>()
        var failNextWith: Exception? = null
        var onBeforeReturn: ((ConnectCall) -> Unit)? = null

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
            val call = ConnectCall(hostId, qualityPreset, targetFps, viewOnly, callback, session)
            calls += call
            onBeforeReturn?.invoke(call)
            return session
        }
    }

    private class NoOpVideoSink : SpatialVideoSink {
        override fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String? = null
        override fun detachSurface() = Unit
        override fun resetCodec() = Unit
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
            assertEquals(listOf("balanced" to 30.toUShort()), call.session.qualityUpdates)

            call.callback.onConnected(h.sampleConnectInfo())
            assertEquals(2u, h.slot.state.value.activeDisplayId)
            assertTrue(h.slot.state.value.viewOnly)
            assertEquals("balanced", h.slot.state.value.qualityPreset)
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

            // Fail attempts 1..4 to verify delays [1s, 2s, 4s, 8s, 16s], then exhaust on 5th retry.
            repeat(AetherReconnectPolicy.MAX_ATTEMPTS - 1) {
                h.core.failNextWith = IllegalStateException("offline")
                h.completeNextDelay()
            }
            assertEquals(AetherReconnectPolicy.RETRY_DELAYS_MS, h.delays.map { it.first })

            // Final retry fails and must NOT schedule a 6th retry.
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
}
