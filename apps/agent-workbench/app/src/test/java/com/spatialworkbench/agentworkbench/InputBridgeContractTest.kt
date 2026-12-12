package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.NormalizedPoint
import com.spatialworkbench.agentworkbench.input.PointerAction
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.input.RemoteInputProtocol
import com.spatialworkbench.agentworkbench.input.SurfaceInputReducer
import com.spatialworkbench.agentworkbench.input.SurfaceLoopbackState
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputBridgeContractTest {
    @Test
    fun normalizedPointClampsOutOfRangeAndHandlesZeroSurface() {
        assertEquals(NormalizedPoint(0f, 0f), NormalizedPoint.fromSurface(50f, 50f, 0f, 100f))
        assertEquals(NormalizedPoint(0f, 1f), NormalizedPoint.fromSurface(-10f, 250f, 100f, 200f))
        assertEquals(NormalizedPoint(0.25f, 0.5f), NormalizedPoint.fromSurface(25f, 50f, 100f, 100f))
    }

    @Test
    fun pointerClickHitTestsRemoteTargetAndMissesOutside() {
        val initial = SurfaceLoopbackState.initial()
        val hit = SurfaceInputReducer.reduce(
            initial,
            RemoteInputEvent.Pointer(
                point = NormalizedPoint(0.15f, 0.20f),
                action = PointerAction.CLICK,
                button = PointerButton.PRIMARY,
                modality = InputSourceModality.GESTURE_PINCH,
            ),
        )
        assertEquals("btn_run_tests", hit.focusedTargetId)
        assertEquals(1, hit.hitCount)
        assertTrue(hit.eventLog.last().contains("hit:btn_run_tests"))

        val miss = SurfaceInputReducer.reduce(
            hit,
            RemoteInputEvent.Pointer(
                point = NormalizedPoint(0.99f, 0.01f),
                action = PointerAction.CLICK,
                button = PointerButton.SECONDARY,
                modality = InputSourceModality.VIRTUAL_MOUSE,
            ),
        )
        assertEquals(1, miss.hitCount)
        assertTrue(miss.eventLog.last().contains("SECONDARY"))
    }

    @Test
    fun virtualKeyboardAndStickyCtrlModifierUpdateRemoteBuffer() {
        val start = WorkspaceState.initial()
        val typed = WorkspaceReducer.reduce(
            start,
            WorkspaceAction.DispatchSurfaceInput(
                RemoteInputEvent.TextCommit(
                    text = "ls -la",
                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                ),
            ),
        )
        assertEquals("ls -la", typed.surfaceState.remoteBuffer)

        val backspaced = WorkspaceReducer.reduce(
            typed,
            WorkspaceAction.DispatchSurfaceInput(
                RemoteInputEvent.KeyPress(
                    keyName = "BACKSPACE",
                    modality = InputSourceModality.HARDWARE_KEYBOARD,
                ),
            ),
        )
        assertEquals("ls -l", backspaced.surfaceState.remoteBuffer)

        val submitted = WorkspaceReducer.reduce(
            backspaced,
            WorkspaceAction.DispatchSurfaceInput(
                RemoteInputEvent.KeyPress(
                    keyName = "ENTER",
                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                ),
            ),
        )
        assertEquals("", submitted.surfaceState.remoteBuffer)
        assertEquals("$ ls -l", submitted.surfaceState.committedLines.last())

        val withCtrl = WorkspaceReducer.reduce(
            submitted,
            WorkspaceAction.ToggleVirtualModifier(KeyModifier.CTRL),
        )
        assertTrue(KeyModifier.CTRL in withCtrl.surfaceState.stickyModifiers)

        val interrupted = WorkspaceReducer.reduce(
            withCtrl,
            WorkspaceAction.DispatchSurfaceInput(
                RemoteInputEvent.KeyPress(
                    keyName = "C",
                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                ),
            ),
        )
        assertFalse(KeyModifier.CTRL in interrupted.surfaceState.stickyModifiers)
        assertEquals("^C (interrupt)", interrupted.surfaceState.committedLines.last())
    }

    @Test
    fun promptSubmissionRejectsBlankAndRecordsTrimmedCommand() {
        val start = WorkspaceState.initial()
        val ignored = WorkspaceReducer.reduce(
            WorkspaceReducer.reduce(start, WorkspaceAction.UpdatePromptDraft("   ")),
            WorkspaceAction.SubmitPrompt(InputSourceModality.VIRTUAL_KEYBOARD),
        )
        assertEquals(start.conversationLog.size, ignored.conversationLog.size)

        val sent = WorkspaceReducer.reduce(
            WorkspaceReducer.reduce(start, WorkspaceAction.UpdatePromptDraft("  build apk  ")),
            WorkspaceAction.SubmitPrompt(InputSourceModality.HARDWARE_KEYBOARD),
        )
        assertEquals("", sent.promptDraft)
        assertTrue(sent.conversationLog.last().contains("build apk"))
        assertTrue(sent.conversationLog.last().contains("HARDWARE_KEYBOARD"))
    }

    @Test
    fun wireProtocolFormatsScrollAndModifierKeysDeterministically() {
        val scrollWire = RemoteInputProtocol.formatWireLine(
            RemoteInputEvent.Pointer(
                point = NormalizedPoint(0.5f, 0.5f),
                action = PointerAction.SCROLL,
                scrollDeltaY = -3f,
                modality = InputSourceModality.HARDWARE_MOUSE,
            ),
        )
        assertEquals("PTR SCROLL PRIMARY (0.500,0.500) dy=-3 [HARDWARE_MOUSE]", scrollWire)

        val keyWire = RemoteInputProtocol.formatWireLine(
            RemoteInputEvent.KeyPress(
                keyName = "C",
                modifiers = setOf(KeyModifier.CTRL, KeyModifier.SHIFT),
                modality = InputSourceModality.VIRTUAL_KEYBOARD,
            ),
        )
        assertEquals("KEY CTRL+SHIFT+C [VIRTUAL_KEYBOARD]", keyWire)
    }
}
