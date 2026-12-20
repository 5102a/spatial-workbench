package com.spatialworkbench.agentworkbench.spatialkit

import java.io.File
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
            SpatialSafetyOrbEvent.HideToEdge,
        ).state
        assertEquals(SpatialSafetyOrbDock.HALF_HIDDEN, halfRight.dock)
        assertEquals(28, HostSafetyOrbSpec.horizontalOffsetDp(halfRight))
        assertEquals(
            HostSafetyOrbSpec.HALF_HIDDEN_VISIBLE_DP,
            HostSafetyOrbSpec.sizeDp - abs(HostSafetyOrbSpec.horizontalOffsetDp(halfRight)),
        )

        val halfLeft = HostSafetyOrbSpec.reduce(
            leftDocked,
            SpatialSafetyOrbEvent.HideToEdge,
        ).state
        assertEquals(-28, HostSafetyOrbSpec.horizontalOffsetDp(halfLeft))
        assertEquals(
            HostSafetyOrbSpec.HALF_HIDDEN_VISIBLE_DP,
            HostSafetyOrbSpec.sizeDp - abs(HostSafetyOrbSpec.horizontalOffsetDp(halfLeft)),
        )

        val recalled = HostSafetyOrbSpec.reduce(
            halfRight,
            SpatialSafetyOrbEvent.Recall,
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
    fun orbSourceContainsNoHardcodedColorLiterals() {
        val source = readComponentSource("HostSafetyOrb.kt")
        assertFalse("hex color literal", Regex("#[0-9A-Fa-f]{6}").containsMatchIn(source))
        assertFalse("rgba color literal", Regex("rgba\\s*\\(").containsMatchIn(source))
        assertFalse("Color(...) literal", Regex("\\bColor\\s*\\(").containsMatchIn(source))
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
