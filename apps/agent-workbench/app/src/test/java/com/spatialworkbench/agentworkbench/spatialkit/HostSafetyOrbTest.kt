package com.spatialworkbench.agentworkbench.spatialkit

import java.io.File
import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostSafetyOrbTest {
    @Test
    fun orbMatchesFrozenSizeAlwaysDarkBackgroundAndOutlineRecipe() {
        val contract = SpatialDesignTokensV2.safetyOrb
        assertEquals(46, HostSafetyOrbSpec.sizeDp)
        assertEquals(contract.sizePt, HostSafetyOrbSpec.sizeDp)
        assertEquals(1f, HostSafetyOrbSpec.PT_TO_DP_SCALE, 0f)
        assertEquals((contract.sizePt * HostSafetyOrbSpec.PT_TO_DP_SCALE).toInt(), HostSafetyOrbSpec.sizeDp)
        assertEquals(8, HostSafetyOrbSpec.edgeMarginDp)
        assertEquals(contract.edgeSnapMarginDp, HostSafetyOrbSpec.edgeMarginDp)
        assertEquals(18, HostSafetyOrbSpec.HALF_HIDDEN_VISIBLE_DP)
        assertEquals(0.45f, HostSafetyOrbSpec.REMOTE_DISABLED_ALPHA, 0f)

        val palette = HostSafetyOrbSpec.palette()
        assertEquals(SpatialAlwaysDarkTokensV2.SAFETY_ORB_BG, palette.background)
        assertEquals("rgba(12, 18, 32, 0.90)", palette.background.canonical)
        assertEquals(12, palette.background.red)
        assertEquals(18, palette.background.green)
        assertEquals(32, palette.background.blue)
        assertEquals(0.90f, palette.background.alpha, 0.0001f)
        assertEquals(SpatialDesignTokensV2.dark.colors.success, palette.outline)
        assertEquals(0.6f, palette.outlineAlpha, 0f)
        assertEquals("border-emerald-400/60", palette.outlineRecipe)
        assertEquals(contract.outlineRecipe, palette.outlineRecipe)
        assertEquals(SpatialDesignTokensV2.dark.colors.fg, palette.foreground)
    }

    @Test
    fun localPhysicalInputIsEnabledAndRemoteInputIsDisabled() {
        val local = HostSafetyOrbSpec.inputPolicyFor(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL)
        assertTrue(local.clickable)
        assertTrue(local.draggable)
        assertTrue(local.enabled)
        assertEquals("local_physical", local.reason)

        val remote = HostSafetyOrbSpec.inputPolicyFor(SpatialSafetyOrbInputOrigin.REMOTE)
        assertFalse(remote.clickable)
        assertFalse(remote.draggable)
        assertFalse(remote.enabled)
        assertEquals("remote_forbidden", remote.reason)
        assertNotEquals(local.reason, remote.reason)

        val hostSignal = HostSafetyOrbSpec.inputPolicyFor(SpatialSafetyOrbInputOrigin.HOST_SIGNAL)
        assertFalse(hostSignal.clickable)
        assertFalse(hostSignal.draggable)
        assertFalse(hostSignal.enabled)
        assertEquals("host_signal_not_input", hostSignal.reason)

        val contract = SpatialDesignTokensV2.safetyOrb
        assertTrue(contract.localFirstHitTarget)
        assertFalse(contract.remoteMayClick)
        assertFalse(contract.remoteMayDisable)
        assertTrue(contract.emergencyButtonAlwaysLocal)
        assertTrue(contract.emergencyClickDisconnectsImmediately)
        assertTrue(contract.emergencyClickReleasesAllInputAndCapture)
        assertFalse(contract.systemLevelUnescapableInputLockAllowed)
        assertTrue(contract.localCursorFreeInsideViewer)
        assertTrue(contract.localEmergencyShortcutAlwaysIntercepted)
        assertEquals(1000, contract.localEscapeHoldMs)
    }

    @Test
    fun localEmergencyTapDisconnectsAndReleasesAllInputAndCapture() {
        val initial = SpatialSafetyOrbUiState()
        val transition = HostSafetyOrbSpec.reduce(
            initial,
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        )
        val receipt = transition.release
        assertNotNull(receipt)
        receipt!!
        assertTrue(receipt.disconnected)
        assertTrue(receipt.releasedKeyboard)
        assertTrue(receipt.releasedMouse)
        assertTrue(receipt.releasedCapture)
        assertTrue(receipt.clearedInputLock)
        assertTrue(transition.state.disconnected)
        assertFalse(transition.state.dragging)
    }

    @Test
    fun remoteEmergencyTapIsIgnoredAndNeverDisconnects() {
        val initial = SpatialSafetyOrbUiState()
        val transition = HostSafetyOrbSpec.reduce(
            initial,
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.REMOTE),
        )
        assertNull(transition.release)
        assertEquals(initial, transition.state)
        assertFalse(transition.state.disconnected)
    }

    @Test
    fun dockHalfHideAndRecallUseEightDpMarginAndHalfHiddenVisibleStrip() {
        val rightDocked = SpatialSafetyOrbUiState(
            edge = SpatialSafetyOrbEdge.RIGHT,
            dock = SpatialSafetyOrbDock.DOCKED,
        )
        assertEquals(-8, HostSafetyOrbSpec.horizontalOffsetDp(rightDocked))

        val leftDocked = rightDocked.copy(edge = SpatialSafetyOrbEdge.LEFT)
        assertEquals(8, HostSafetyOrbSpec.horizontalOffsetDp(leftDocked))

        val halfRight = HostSafetyOrbSpec.reduce(
            rightDocked,
            SpatialSafetyOrbEvent.HideToEdge(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertEquals(SpatialSafetyOrbDock.HALF_HIDDEN, halfRight.dock)
        assertEquals(28, HostSafetyOrbSpec.horizontalOffsetDp(halfRight))
        assertEquals(
            HostSafetyOrbSpec.HALF_HIDDEN_VISIBLE_DP,
            HostSafetyOrbSpec.sizeDp - abs(HostSafetyOrbSpec.horizontalOffsetDp(halfRight)),
        )

        val halfLeft = HostSafetyOrbSpec.reduce(
            leftDocked,
            SpatialSafetyOrbEvent.HideToEdge(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertEquals(-28, HostSafetyOrbSpec.horizontalOffsetDp(halfLeft))
        assertEquals(
            HostSafetyOrbSpec.HALF_HIDDEN_VISIBLE_DP,
            HostSafetyOrbSpec.sizeDp - abs(HostSafetyOrbSpec.horizontalOffsetDp(halfLeft)),
        )

        val recalled = HostSafetyOrbSpec.reduce(
            halfRight,
            SpatialSafetyOrbEvent.Recall(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertEquals(SpatialSafetyOrbDock.DOCKED, recalled.dock)
        assertEquals(-8, HostSafetyOrbSpec.horizontalOffsetDp(recalled))
    }

    @Test
    fun dragFromHalfHiddenRecallsAndSnapsToNearestEdgeWithMargin() {
        val halfHidden = SpatialSafetyOrbUiState(
            edge = SpatialSafetyOrbEdge.RIGHT,
            dock = SpatialSafetyOrbDock.HALF_HIDDEN,
        )
        val dragStart = HostSafetyOrbSpec.reduce(
            halfHidden,
            SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertTrue(dragStart.dragging)
        assertEquals(SpatialSafetyOrbDock.DOCKED, dragStart.dock)
        assertEquals(0f, dragStart.dragOffsetXDp, 0f)
        assertEquals(-8, HostSafetyOrbSpec.horizontalOffsetDp(dragStart))

        val movedLeft = HostSafetyOrbSpec.reduce(
            dragStart,
            SpatialSafetyOrbEvent.DragDelta(-700f, 15f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertEquals(-708, HostSafetyOrbSpec.horizontalOffsetDp(movedLeft))
        assertEquals(15f, movedLeft.dragOffsetYDp, 0f)

        val snappedLeft = HostSafetyOrbSpec.reduce(
            movedLeft,
            SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertEquals(SpatialSafetyOrbEdge.LEFT, snappedLeft.edge)
        assertEquals(SpatialSafetyOrbDock.DOCKED, snappedLeft.dock)
        assertFalse(snappedLeft.dragging)
        assertEquals(0f, snappedLeft.dragOffsetXDp, 0f)
        assertEquals(0f, snappedLeft.dragOffsetYDp, 0f)
        assertEquals(8, HostSafetyOrbSpec.horizontalOffsetDp(snappedLeft))

        val draggedRight = HostSafetyOrbSpec.reduce(
            HostSafetyOrbSpec.reduce(
                HostSafetyOrbSpec.reduce(
                    SpatialSafetyOrbUiState(
                        edge = SpatialSafetyOrbEdge.LEFT,
                        dock = SpatialSafetyOrbDock.DOCKED,
                    ),
                    SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
                ).state,
                SpatialSafetyOrbEvent.DragDelta(900f, 0f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            ).state,
            SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertEquals(SpatialSafetyOrbEdge.RIGHT, draggedRight.edge)
        assertEquals(SpatialSafetyOrbDock.DOCKED, draggedRight.dock)
        assertEquals(-8, HostSafetyOrbSpec.horizontalOffsetDp(draggedRight))

        val cancelled = HostSafetyOrbSpec.reduce(
            movedLeft,
            SpatialSafetyOrbEvent.DragCancel(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertFalse(cancelled.dragging)
        assertEquals(SpatialSafetyOrbDock.DOCKED, cancelled.dock)
        assertEquals(0f, cancelled.dragOffsetXDp, 0f)
        assertEquals(0f, cancelled.dragOffsetYDp, 0f)
    }

    @Test
    fun remoteDragEventsAreIgnored() {
        val initial = SpatialSafetyOrbUiState(
            edge = SpatialSafetyOrbEdge.RIGHT,
            dock = SpatialSafetyOrbDock.HALF_HIDDEN,
        )
        val remoteEvents = listOf(
            SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.REMOTE),
            SpatialSafetyOrbEvent.DragDelta(20f, 20f, SpatialSafetyOrbInputOrigin.REMOTE),
            SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.REMOTE),
            SpatialSafetyOrbEvent.DragCancel(SpatialSafetyOrbInputOrigin.REMOTE),
        )
        for (event in remoteEvents) {
            val transition = HostSafetyOrbSpec.reduce(initial, event)
            assertEquals(initial, transition.state)
            assertNull(transition.release)
        }
    }

    @Test
    fun localEmergencyTapEmitsCompleteCleanupIntentAndClearsDragState() {
        val dragging = SpatialSafetyOrbUiState(
            edge = SpatialSafetyOrbEdge.LEFT,
            dock = SpatialSafetyOrbDock.DOCKED,
            dragging = true,
            dragOffsetXDp = -320f,
            dragOffsetYDp = 44f,
        )
        val first = HostSafetyOrbSpec.reduce(
            dragging,
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        )
        val receipt = first.release
        assertNotNull(receipt)
        receipt!!
        assertTrue(receipt.disconnected)
        assertTrue(receipt.releasedKeyboard)
        assertTrue(receipt.releasedMouse)
        assertTrue(receipt.releasedCapture)
        assertTrue(receipt.clearedInputLock)
        assertTrue(first.state.disconnected)
        assertFalse(first.state.dragging)
        assertEquals(0f, first.state.dragOffsetXDp, 0f)
        assertEquals(0f, first.state.dragOffsetYDp, 0f)

        // Deterministic: the same input always yields the same cleanup intent and state.
        val second = HostSafetyOrbSpec.reduce(
            dragging,
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        )
        assertEquals(first, second)
        assertEquals(
            HostSafetyOrbSpec.cleanupReceipt(disconnected = true),
            receipt,
        )
    }

    @Test
    fun repeatedLocalEmergencyTapsAreIdempotentAndKeepTheLatch() {
        var state = SpatialSafetyOrbUiState(
            edge = SpatialSafetyOrbEdge.RIGHT,
            dock = SpatialSafetyOrbDock.HALF_HIDDEN,
            dragging = true,
            dragOffsetXDp = 120f,
            dragOffsetYDp = -30f,
        )
        var lastReceipt: SpatialSafetyOrbReleaseReceipt? = null
        repeat(5) {
            val transition = HostSafetyOrbSpec.reduce(
                state,
                SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            )
            val receipt = transition.release
            assertNotNull(receipt)
            receipt!!
            assertTrue(receipt.disconnected)
            assertTrue(receipt.releasedKeyboard)
            assertTrue(receipt.releasedMouse)
            assertTrue(receipt.releasedCapture)
            assertTrue(receipt.clearedInputLock)
            lastReceipt = receipt
            state = transition.state
        }
        assertTrue(state.disconnected)
        assertFalse(state.dragging)
        assertEquals(0f, state.dragOffsetXDp, 0f)
        assertEquals(0f, state.dragOffsetYDp, 0f)
        assertEquals(HostSafetyOrbSpec.cleanupReceipt(disconnected = true), lastReceipt)
    }

    @Test
    fun everyRemoteOriginEventHasZeroEffectOnStateAndReleaseIntent() {
        val states = listOf(
            SpatialSafetyOrbUiState(),
            SpatialSafetyOrbUiState(
                edge = SpatialSafetyOrbEdge.LEFT,
                dock = SpatialSafetyOrbDock.HALF_HIDDEN,
            ),
            SpatialSafetyOrbUiState(
                edge = SpatialSafetyOrbEdge.RIGHT,
                dock = SpatialSafetyOrbDock.DOCKED,
                dragging = true,
                dragOffsetXDp = -240f,
                dragOffsetYDp = 12f,
            ),
            SpatialSafetyOrbUiState(disconnected = true),
        )
        for (state in states) {
            for (event in remoteEvents()) {
                val transition = HostSafetyOrbSpec.reduce(state, event)
                assertEquals("remote $event changed state $state", state, transition.state)
                assertNull("remote $event produced a release intent", transition.release)
            }
        }
    }

    @Test
    fun remoteInjectionCannotInterruptAnActiveLocalDrag() {
        val dragging = HostSafetyOrbSpec.reduce(
            HostSafetyOrbSpec.reduce(
                SpatialSafetyOrbUiState(
                    edge = SpatialSafetyOrbEdge.RIGHT,
                    dock = SpatialSafetyOrbDock.HALF_HIDDEN,
                ),
                SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            ).state,
            SpatialSafetyOrbEvent.DragDelta(-200f, 10f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertTrue(dragging.dragging)

        for (event in remoteEvents()) {
            val transition = HostSafetyOrbSpec.reduce(dragging, event)
            assertEquals(dragging, transition.state)
            assertNull(transition.release)
        }

        // The local drag still completes exactly like the control path that never saw injection.
        val ended = HostSafetyOrbSpec.reduce(
            dragging,
            SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertFalse(ended.dragging)
        assertEquals(SpatialSafetyOrbEdge.RIGHT, ended.edge)
        assertEquals(SpatialSafetyOrbDock.DOCKED, ended.dock)
        assertEquals(0f, ended.dragOffsetXDp, 0f)
        assertEquals(0f, ended.dragOffsetYDp, 0f)
    }

    @Test
    fun forgedEmergencyCancelNeverClearsTheLocalLatch() {
        val latched = HostSafetyOrbSpec.reduce(
            SpatialSafetyOrbUiState(),
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertTrue(latched.disconnected)

        val cancels = listOf(
            SpatialSafetyOrbEvent.EmergencyCancel(SpatialSafetyOrbInputOrigin.REMOTE),
            SpatialSafetyOrbEvent.EmergencyCancel(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            SpatialSafetyOrbEvent.EmergencyCancel(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
        )
        for (event in cancels) {
            val transition = HostSafetyOrbSpec.reduce(latched, event)
            assertEquals(latched, transition.state)
            assertNull(transition.release)
            assertTrue(transition.state.disconnected)
        }
    }

    @Test
    fun hostFocusLossAndStreamBreakReleaseEverythingAndAreIdempotent() {
        val dragging = SpatialSafetyOrbUiState(
            edge = SpatialSafetyOrbEdge.LEFT,
            dock = SpatialSafetyOrbDock.HALF_HIDDEN,
            dragging = true,
            dragOffsetXDp = 90f,
            dragOffsetYDp = 5f,
        )

        val focusLost = HostSafetyOrbSpec.reduce(
            dragging,
            SpatialSafetyOrbEvent.FocusLost(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
        )
        val focusReceipt = focusLost.release
        assertNotNull(focusReceipt)
        focusReceipt!!
        assertTrue(focusReceipt.releasedKeyboard)
        assertTrue(focusReceipt.releasedMouse)
        assertTrue(focusReceipt.releasedCapture)
        assertTrue(focusReceipt.clearedInputLock)
        assertFalse(focusLost.state.dragging)
        assertEquals(0f, focusLost.state.dragOffsetXDp, 0f)
        assertEquals(0f, focusLost.state.dragOffsetYDp, 0f)
        assertEquals(
            HostSafetyOrbSpec.reduce(
                dragging,
                SpatialSafetyOrbEvent.FocusLost(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
            ),
            focusLost,
        )

        val streamBreak = HostSafetyOrbSpec.reduce(
            dragging,
            SpatialSafetyOrbEvent.StreamDisconnected(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
        )
        val streamReceipt = streamBreak.release
        assertNotNull(streamReceipt)
        streamReceipt!!
        assertTrue(streamReceipt.disconnected)
        assertTrue(streamReceipt.releasedKeyboard)
        assertTrue(streamReceipt.releasedMouse)
        assertTrue(streamReceipt.releasedCapture)
        assertTrue(streamReceipt.clearedInputLock)
        assertTrue(streamBreak.state.disconnected)

        // Repeats stay idempotent and never re-acquire anything.
        val repeated = HostSafetyOrbSpec.reduce(
            streamBreak.state,
            SpatialSafetyOrbEvent.StreamDisconnected(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
        )
        assertEquals(streamBreak.state, repeated.state)
        assertEquals(streamReceipt, repeated.release)

        // A forged remote fault signal must stay inert.
        val forged = HostSafetyOrbSpec.reduce(
            dragging,
            SpatialSafetyOrbEvent.StreamDisconnected(SpatialSafetyOrbInputOrigin.REMOTE),
        )
        assertEquals(dragging, forged.state)
        assertNull(forged.release)
    }

    @Test
    fun orbIsFrozenAfterTheLocalEmergencyLatch() {
        val latched = HostSafetyOrbSpec.reduce(
            SpatialSafetyOrbUiState(
                edge = SpatialSafetyOrbEdge.RIGHT,
                dock = SpatialSafetyOrbDock.HALF_HIDDEN,
            ),
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        ).state
        assertTrue(latched.disconnected)

        val interactive = listOf(
            SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            SpatialSafetyOrbEvent.DragDelta(-400f, 30f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            SpatialSafetyOrbEvent.DragCancel(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            SpatialSafetyOrbEvent.HideToEdge(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            SpatialSafetyOrbEvent.Recall(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        )
        for (event in interactive) {
            val transition = HostSafetyOrbSpec.reduce(latched, event)
            assertEquals("latched orb moved on $event", latched, transition.state)
            assertNull(transition.release)
        }

        // The emergency button keeps working while latched.
        val again = HostSafetyOrbSpec.reduce(
            latched,
            SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
        )
        assertEquals(latched, again.state)
        assertNotNull(again.release)
    }

    @Test
    fun hundredRoundFaultAndRemoteInjectionSimulationLeavesZeroResidual() {
        val random = Random(20261230L)
        for (round in 1..100) {
            var state = SpatialSafetyOrbUiState(
                edge = if (random.nextBoolean()) {
                    SpatialSafetyOrbEdge.LEFT
                } else {
                    SpatialSafetyOrbEdge.RIGHT
                },
                dock = if (random.nextBoolean()) {
                    SpatialSafetyOrbDock.DOCKED
                } else {
                    SpatialSafetyOrbDock.HALF_HIDDEN
                },
            )
            val resources = HostInputResources()

            state = HostSafetyOrbSpec.reduce(
                state,
                SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            ).state
            repeat(random.nextInt(4)) {
                state = HostSafetyOrbSpec.reduce(
                    state,
                    SpatialSafetyOrbEvent.DragDelta(
                        dxDp = random.nextFloat() * 400f - 200f,
                        dyDp = random.nextFloat() * 40f - 20f,
                        origin = SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL,
                    ),
                ).state
            }

            // Remote injection burst: drag, click, dismiss, forged emergency cancel, forged faults.
            val before = state
            for (event in remoteEvents()) {
                val transition = HostSafetyOrbSpec.reduce(state, event)
                assertEquals("round $round: remote $event mutated state", before, transition.state)
                assertNull("round $round: remote $event released input", transition.release)
            }

            // Faults arrive out of order: focus loss, stream break, repeated emergency taps.
            val faults = mutableListOf(
                SpatialSafetyOrbEvent.FocusLost(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
                SpatialSafetyOrbEvent.StreamDisconnected(SpatialSafetyOrbInputOrigin.HOST_SIGNAL),
                SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
                SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            )
            faults.shuffle(random)
            for (fault in faults) {
                val transition = HostSafetyOrbSpec.reduce(state, fault)
                val receipt = transition.release
                assertNotNull("round $round: $fault produced no cleanup intent", receipt)
                receipt!!
                assertTrue(receipt.releasedKeyboard)
                assertTrue(receipt.releasedMouse)
                assertTrue(receipt.releasedCapture)
                assertTrue(receipt.clearedInputLock)
                resources.apply(receipt)
                state = transition.state
            }

            // Stray out-of-order local drag traffic after the faults must stay inert.
            for (event in listOf(
                SpatialSafetyOrbEvent.DragDelta(500f, 500f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
                SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
                SpatialSafetyOrbEvent.DragCancel(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
                SpatialSafetyOrbEvent.Recall(SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL),
            )) {
                val transition = HostSafetyOrbSpec.reduce(state, event)
                assertEquals("round $round: stray $event mutated state", state, transition.state)
                assertNull(transition.release)
            }

            assertEquals("round $round: residual stuck input", 0, resources.residual)
            assertFalse(state.dragging)
            assertEquals(0f, state.dragOffsetXDp, 0f)
            assertEquals(0f, state.dragOffsetYDp, 0f)
            assertTrue(state.disconnected)
        }
    }

    @Test
    fun orbSourceContainsNoHardcodedColorLiterals() {
        val source = readComponentSource("HostSafetyOrb.kt")
        assertFalse("hex color literal", Regex("#[0-9A-Fa-f]{6}").containsMatchIn(source))
        assertFalse("rgba color literal", Regex("rgba\\s*\\(").containsMatchIn(source))
        assertFalse("Color(...) literal", Regex("\\bColor\\s*\\(").containsMatchIn(source))
    }

    private fun remoteEvents(): List<SpatialSafetyOrbEvent> = listOf(
        SpatialSafetyOrbEvent.DragStart(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.DragDelta(120f, -40f, SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.DragEnd(1280f, SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.DragCancel(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.EmergencyTap(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.EmergencyCancel(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.HideToEdge(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.Recall(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.FocusLost(SpatialSafetyOrbInputOrigin.REMOTE),
        SpatialSafetyOrbEvent.StreamDisconnected(SpatialSafetyOrbInputOrigin.REMOTE),
    )

    /** Host-side resource model: worst case is every key held, capture active and input locked. */
    private class HostInputResources {
        private var keyboardHeld = true
        private var mouseHeld = true
        private var captureHeld = true
        private var inputLocked = true

        fun apply(receipt: SpatialSafetyOrbReleaseReceipt) {
            if (receipt.releasedKeyboard) keyboardHeld = false
            if (receipt.releasedMouse) mouseHeld = false
            if (receipt.releasedCapture) captureHeld = false
            if (receipt.clearedInputLock) inputLocked = false
        }

        val residual: Int
            get() = listOf(keyboardHeld, mouseHeld, captureHeld, inputLocked).count { it }
    }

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
