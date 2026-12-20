package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KR1.7 MEDIA-03 layout contract tests: entering cinema preserves playback and open windows,
 * exiting restores the PC/Agent work layout with playback/volume/progress/brightness unchanged.
 */
class CinemaModeControllerTest {
    private fun workState(): WorkspaceState = WorkspaceState.initial().copy(
        activeStageMode = null,
        centerDeckModule = CenterDeckModule.AGENT_WORKBENCH,
        activeWindowTopology = WorkspaceWindowTopology.MULTI_WINDOW_PRO,
        openWindowIds = setOf(
            WorkspaceContainerId.MAIN_PLANAR,
            WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            WorkspaceContainerId.AUX_LOG_PLANAR,
        ),
        leftWingVisible = true,
        rightWingVisible = true,
        expandedTopDeck = true,
        leftWingModule = WingSlotModule.AGENT_QUEUE,
        rightWingModule = WingSlotModule.ENVIRONMENT_CONTROLS,
        activeEnvironmentPackId = "aurora_alpine",
        backdropTheme = SpatialBackdropTheme.STUDIO_TWILIGHT,
        activeDirection = SceneDirectionPreset.SCHEME_A_ALPINE_GLASS,
        uiThemeOverride = SpatialUiThemeId.ALPINE_GLASS,
        cinemaState = CinemaPlaybackState(
            isPlaying = false,
            volume = 0.4f,
            positionMs = 4200L,
            durationMs = 60_000L,
            theaterDimming = false,
            sourceUrl = "content://docs/movie.mp4",
            activeTitle = "movie.mp4",
        ),
    )

    @Test
    fun enteringCinemaPreservesPlaybackAndOriginalWindows() {
        val work = workState()
        val transition = CinemaModeController.enterCinema(work)

        assertEquals(CinemaPresentationMode.CINEMA, transition.modeState.mode)
        assertEquals(StageImmersionMode.FULL, transition.state.activeStageMode)
        assertEquals(CenterDeckModule.CINEMA_THEATER, transition.state.centerDeckModule)
        assertEquals(CinemaStageAction.OPEN_FULL, transition.stageAction)
        assertTrue(transition.state.openWindowIds.containsAll(work.openWindowIds))
        assertTrue(transition.state.openWindowIds.contains(WorkspaceContainerId.CINEMA_PLAYER_PLANAR))
        assertEquals(work.cinemaState, transition.state.cinemaState)
        assertNotNull(transition.modeState.savedLayout)
        assertEquals(work.centerDeckModule, transition.modeState.savedLayout!!.centerDeckModule)
        assertEquals(work.activeWindowTopology, transition.modeState.savedLayout!!.activeWindowTopology)
        assertEquals(work.openWindowIds, transition.modeState.savedLayout!!.openWindowIds)
    }

    @Test
    fun exitingCinemaRestoresWorkLayoutAndKeepsPlaybackVolumeProgressAndBrightness() {
        val work = workState()
        val entered = CinemaModeController.enterCinema(work)
        val changedPlayback = entered.state.cinemaState.copy(
            isPlaying = false,
            volume = 0.7f,
            positionMs = 33_000L,
            theaterDimming = true,
        )
        val inCinema = WorkspaceReducer.reduce(
            entered.state,
            WorkspaceAction.UpdateCinemaState { changedPlayback },
        )

        val exited = CinemaModeController.exitCinema(inCinema, entered.modeState)

        assertEquals(CinemaPresentationMode.WINDOW, exited.modeState.mode)
        assertEquals(CinemaStageAction.CLOSE, exited.stageAction)
        assertNull(exited.modeState.savedLayout)
        assertEquals(work.activeStageMode, exited.state.activeStageMode)
        assertEquals(work.centerDeckModule, exited.state.centerDeckModule)
        assertEquals(work.activeWindowTopology, exited.state.activeWindowTopology)
        assertEquals(work.openWindowIds, exited.state.openWindowIds)
        assertEquals(work.leftWingModule, exited.state.leftWingModule)
        assertEquals(work.rightWingModule, exited.state.rightWingModule)
        assertEquals(work.leftWingVisible, exited.state.leftWingVisible)
        assertEquals(work.rightWingVisible, exited.state.rightWingVisible)
        assertEquals(work.expandedTopDeck, exited.state.expandedTopDeck)
        assertEquals(work.activeEnvironmentPackId, exited.state.activeEnvironmentPackId)
        assertEquals(work.backdropTheme, exited.state.backdropTheme)
        assertEquals(work.activeDirection, exited.state.activeDirection)
        assertEquals(work.uiThemeOverride, exited.state.uiThemeOverride)
        assertEquals(changedPlayback, exited.state.cinemaState)
        assertTrue(exited.state.openWindowIds.contains(WorkspaceContainerId.MAIN_PLANAR))
        assertEquals(work.agents, exited.state.agents)
    }

    @Test
    fun enterAndExitAreIdempotentAndExitWithoutEnterIsNoOp() {
        val work = workState()

        val exitFirst = CinemaModeController.exitCinema(work, CinemaModeState())
        assertEquals(work, exitFirst.state)
        assertEquals(CinemaStageAction.NONE, exitFirst.stageAction)

        val entered = CinemaModeController.enterCinema(work)
        val enteredAgain = CinemaModeController.enterCinema(entered.state, entered.modeState)
        assertEquals(entered.state, enteredAgain.state)
        assertEquals(entered.modeState, enteredAgain.modeState)
        assertEquals(CinemaStageAction.NONE, enteredAgain.stageAction)

        val exited = CinemaModeController.exitCinema(entered.state, entered.modeState)
        val exitedAgain = CinemaModeController.exitCinema(exited.state, exited.modeState)
        assertEquals(exited.state, exitedAgain.state)
        assertEquals(CinemaStageAction.NONE, exitedAgain.stageAction)
    }

    @Test
    fun resettingModeSessionClearsCinemaStateAndSavedLayout() {
        val entered = CinemaModeController.enterCinema(workState())
        CinemaModeSession.set(entered.modeState)
        try {
            assertEquals(CinemaPresentationMode.CINEMA, CinemaModeSession.current().mode)
            assertNotNull(CinemaModeSession.current().savedLayout)
        } finally {
            CinemaModeSession.reset()
        }
        assertEquals(CinemaPresentationMode.WINDOW, CinemaModeSession.current().mode)
        assertNull(CinemaModeSession.current().savedLayout)
    }

    @Test
    fun exitingCinemaRestoresPreviouslyActiveStageMode() {
        val work = WorkspaceReducer.reduce(
            workState(),
            WorkspaceAction.EnterStage(StageImmersionMode.MIXED),
        )
        val entered = CinemaModeController.enterCinema(work)
        assertEquals(StageImmersionMode.FULL, entered.state.activeStageMode)

        val exited = CinemaModeController.exitCinema(entered.state, entered.modeState)

        assertEquals(StageImmersionMode.MIXED, exited.state.activeStageMode)
        assertEquals(CinemaStageAction.RESTORE, exited.stageAction)
        assertEquals(work.openWindowIds, exited.state.openWindowIds)
        assertEquals(work.centerDeckModule, exited.state.centerDeckModule)
    }
}
