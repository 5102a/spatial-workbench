package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceReducerTest {
    @Test
    fun initialStateStartsInSharedSpacePlanar() {
        val state = WorkspaceState.initial()
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), state.openWindowIds)
        assertNull(state.activeStageMode)
        assertFalse(state.isInImmersiveSpace)
        assertEquals("Shared Space · Planar", state.spaceModeLabel)
    }

    @Test
    fun auxiliaryPlanarAndVolumetricWindowsCoexistWithPrimaryWindow() {
        val start = WorkspaceState.initial()
        val withAux = WorkspaceReducer.reduce(
            start,
            WorkspaceAction.OpenAuxWindow(
                containerId = WorkspaceContainerId.AUX_LOG_PLANAR,
                form = WorkspaceContainerForm.PLANAR,
            ),
        )
        val withVolume = WorkspaceReducer.reduce(
            withAux,
            WorkspaceAction.OpenAuxWindow(
                containerId = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
                form = WorkspaceContainerForm.VOLUMETRIC,
            ),
        )
        assertEquals(
            setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.AUX_LOG_PLANAR,
                WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
            ),
            withVolume.openWindowIds,
        )
    }

    @Test
    fun openingStageRejectsAuxWindowActionAndEnforcesSingleActiveStage() {
        val start = WorkspaceState.initial()
        val invalidAux = WorkspaceReducer.reduce(
            start,
            WorkspaceAction.OpenAuxWindow(
                containerId = WorkspaceContainerId.IMMERSIVE_STAGE,
                form = WorkspaceContainerForm.STAGE,
            ),
        )
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), invalidAux.openWindowIds)

        val mixed = WorkspaceReducer.reduce(
            start,
            WorkspaceAction.EnterStage(StageImmersionMode.MIXED),
        )
        assertTrue(mixed.isInImmersiveSpace)
        assertEquals(StageImmersionMode.MIXED, mixed.activeStageMode)
        assertTrue(WorkspaceContainerId.MAIN_PLANAR in mixed.openWindowIds)

        val full = WorkspaceReducer.reduce(
            mixed,
            WorkspaceAction.EnterStage(StageImmersionMode.FULL),
        )
        assertEquals(StageImmersionMode.FULL, full.activeStageMode)

        val exited = WorkspaceReducer.reduce(full, WorkspaceAction.ExitStage)
        assertNull(exited.activeStageMode)
        assertFalse(exited.isInImmersiveSpace)
        assertTrue(WorkspaceContainerId.MAIN_PLANAR in exited.openWindowIds)
    }

    @Test
    fun primaryPlanarWindowCannotBeClosedAsAuxiliary() {
        val start = WorkspaceState.initial()
        val after = WorkspaceReducer.reduce(
            start,
            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.MAIN_PLANAR),
        )
        assertTrue(WorkspaceContainerId.MAIN_PLANAR in after.openWindowIds)
    }

    @Test
    fun selectingAndApprovingAgentUpdatesOnlyWaitingAgent() {
        val start = WorkspaceState.initial()
        val focusedCoder = WorkspaceReducer.reduce(start, WorkspaceAction.SelectAgent("coder"))
        assertEquals("coder", focusedCoder.activeAgent.id)
        assertEquals(AgentSessionStatus.AWAITING_APPROVAL, focusedCoder.activeAgent.status)

        val approved = WorkspaceReducer.reduce(focusedCoder, WorkspaceAction.ApproveActiveAgent)
        assertEquals(AgentSessionStatus.RUNNING, approved.activeAgent.status)

        val unknown = WorkspaceReducer.reduce(approved, WorkspaceAction.SelectAgent("missing"))
        assertEquals("coder", unknown.activeAgent.id)
    }
}
