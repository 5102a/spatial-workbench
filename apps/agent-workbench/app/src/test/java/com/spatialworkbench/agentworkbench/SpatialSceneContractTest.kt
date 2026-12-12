package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialScenePalette
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun backdropThemeAndStoreSyncAcrossContainers() {
        assertEquals(SpatialBackdropTheme.MR_PASSTHROUGH, SpatialScenePalette.backdropFor(StageImmersionMode.MIXED))
        assertEquals(SpatialBackdropTheme.STUDIO_TWILIGHT, SpatialScenePalette.backdropFor(StageImmersionMode.FULL))
        assertEquals(SpatialBackdropTheme.COMMAND_DARK, SpatialScenePalette.backdropFor(StageImmersionMode.PROGRESSIVE))

        SpatialWorkspaceStore.reset()
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent("coder"))
        assertEquals("coder", SpatialWorkspaceStore.state.value.activeAgentId)

        SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
        val coder = SpatialWorkspaceStore.state.value.agents.first { it.id == "coder" }
        assertEquals(AgentSessionStatus.RUNNING, coder.status)
        SpatialWorkspaceStore.reset()
    }
}
