package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialScenePalette
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialSceneContractTest {
    @Test
    fun arrangesThreeAgentsInFlankingArcAndMapsVisualStates() {
        val state = WorkspaceState.initial()
        val nodes = SpatialSceneLayout.arrangeWorkbenchNodes(state.agents, state.activeAgentId)
        assertEquals(3, nodes.size)
        assertTrue(nodes[0].position.x < 0f)
        assertTrue(nodes[1].position.y > nodes[0].position.y)
        assertTrue(nodes[2].position.x > 0f)
        assertEquals(SpatialVisualState.RUNNING, nodes[0].visualState)
        assertEquals(SpatialVisualState.ATTENTION, nodes[1].visualState)
        assertEquals(SpatialVisualState.IDLE, nodes[2].visualState)
        assertTrue(nodes[0].selected)
        assertFalse(nodes[1].selected)
    }

    @Test
    fun entityNameRoundTripRejectsUnrelatedEntities() {
        val name = SpatialSceneLayout.entityNameFor("coder")
        assertEquals("coder", SpatialSceneLayout.agentIdFromEntityName(name))
        assertNull(SpatialSceneLayout.agentIdFromEntityName("backdrop_back_wall"))
        assertNull(SpatialSceneLayout.agentIdFromEntityName(SpatialSceneLayout.ENTITY_NAME_PREFIX))
        assertEquals(emptyList<Any>(), SpatialSceneLayout.arrangeWorkbenchNodes(emptyList(), ""))
    }

    @Test
    fun backdropThemesCycleWithDistinctPalettesAndStoreSyncs() {
        val twilight = SpatialScenePalette.themeColors(SpatialBackdropTheme.STUDIO_TWILIGHT)
        val cyber = SpatialScenePalette.themeColors(SpatialBackdropTheme.CYBER_OPS)
        val atelier = SpatialScenePalette.themeColors(SpatialBackdropTheme.WARM_ATELIER)
        val cinema = SpatialScenePalette.themeColors(SpatialBackdropTheme.CINEMA_DARK)
        assertNotEquals(twilight.wall, cyber.wall)
        assertNotEquals(cyber.wall, atelier.wall)
        assertNotEquals(atelier.wall, cinema.wall)

        assertEquals(SpatialBackdropTheme.MR_PASSTHROUGH, SpatialScenePalette.backdropFor(StageImmersionMode.MIXED))
        assertEquals(
            SpatialBackdropTheme.CYBER_OPS,
            SpatialScenePalette.backdropFor(StageImmersionMode.FULL, SpatialBackdropTheme.CYBER_OPS),
        )

        SpatialWorkspaceStore.reset()
        SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme)
        assertEquals(SpatialBackdropTheme.CYBER_OPS, SpatialWorkspaceStore.state.value.backdropTheme)
        SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme)
        assertEquals(SpatialBackdropTheme.WARM_ATELIER, SpatialWorkspaceStore.state.value.backdropTheme)
        SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme)
        assertEquals(SpatialBackdropTheme.CINEMA_DARK, SpatialWorkspaceStore.state.value.backdropTheme)
        SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme)
        assertEquals(SpatialBackdropTheme.STUDIO_TWILIGHT, SpatialWorkspaceStore.state.value.backdropTheme)

        SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent("coder"))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
        val coder = SpatialWorkspaceStore.state.value.agents.first { it.id == "coder" }
        assertEquals(AgentSessionStatus.RUNNING, coder.status)
        SpatialWorkspaceStore.reset()
    }

    @Test
    fun appRuntimeSummaryTracksAttentionActiveAndInterruptedStates() {
        val initial = WorkspaceState.initial()
        val attentionSummary = AppRuntimeSummary.from(initial)
        assertEquals(AppHealthState.ATTENTION_NEEDED, attentionSummary.health)
        assertEquals(SpatialVisualState.ATTENTION, attentionSummary.visualState)
        assertEquals(1, attentionSummary.pendingApprovals)

        val approved = WorkspaceReducer.reduce(
            WorkspaceReducer.reduce(initial, WorkspaceAction.SelectAgent("coder")),
            WorkspaceAction.ApproveActiveAgent,
        )
        val activeSummary = AppRuntimeSummary.from(approved)
        assertEquals(AppHealthState.ACTIVE_WORK, activeSummary.health)
        assertEquals(SpatialVisualState.RUNNING, activeSummary.visualState)
        assertEquals(0, activeSummary.pendingApprovals)

        val interrupted = WorkspaceReducer.reduce(
            approved,
            WorkspaceAction.DispatchSurfaceInput(
                RemoteInputEvent.KeyPress(
                    keyName = "C",
                    modifiers = setOf(KeyModifier.CTRL),
                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                ),
            ),
        )
        val errorSummary = AppRuntimeSummary.from(interrupted)
        assertEquals(AppHealthState.INTERRUPTED, errorSummary.health)
        assertEquals(SpatialVisualState.ERROR, errorSummary.visualState)
    }
}
