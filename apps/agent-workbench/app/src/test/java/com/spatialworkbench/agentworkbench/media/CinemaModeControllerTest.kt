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

    @Test
    fun tenCinemaRoundTripsPreservePlaybackPositionVolumeMuteAndNeverDuplicateThePlayerWindow() {
        val work = workState()
        var state = work
        var modeState = CinemaModeState()

        for (round in 0 until 10) {
            val entered = CinemaModeController.enterCinema(state, modeState)
            assertEquals("round $round mode", CinemaPresentationMode.CINEMA, entered.modeState.mode)
            assertEquals(
                "round $round single player window",
                1,
                entered.state.openWindowIds.count { it == WorkspaceContainerId.CINEMA_PLAYER_PLANAR },
            )

            val playback = entered.state.cinemaState.copy(
                isPlaying = round % 2 == 0,
                volume = if (round % 4 == 0) 0f else 0.1f * round,
                positionMs = 3_000L * round + 500L,
                durationMs = 60_000L,
                theaterDimming = round % 2 == 0,
                sourceUrl = if (round % 2 == 0) "content://docs/a.mp4" else "content://docs/b.mp4",
                activeTitle = if (round % 2 == 0) "a.mp4" else "b.mp4",
            )
            val inCinema = WorkspaceReducer.reduce(
                entered.state,
                WorkspaceAction.UpdateCinemaState { playback },
            )
            assertEquals("round $round in-cinema playback", playback, inCinema.cinemaState)

            val exited = CinemaModeController.exitCinema(inCinema, entered.modeState)
            assertEquals("round $round exit mode", CinemaPresentationMode.WINDOW, exited.modeState.mode)
            assertNull("round $round saved layout", exited.modeState.savedLayout)
            assertEquals("round $round playback", playback, exited.state.cinemaState)
            assertEquals(
                "round $round position",
                playback.positionMs,
                exited.state.cinemaState.positionMs,
            )
            assertEquals("round $round volume", playback.volume, exited.state.cinemaState.volume, 0.0001f)
            assertEquals("round $round windows", work.openWindowIds, exited.state.openWindowIds)
            assertEquals("round $round deck", work.centerDeckModule, exited.state.centerDeckModule)
            assertEquals("round $round left wing", work.leftWingVisible, exited.state.leftWingVisible)
            assertEquals("round $round right wing", work.rightWingVisible, exited.state.rightWingVisible)
            assertEquals(
                "round $round single player window after exit",
                1,
                exited.state.openWindowIds.count { it == WorkspaceContainerId.CINEMA_PLAYER_PLANAR },
            )

            state = exited.state
            modeState = exited.modeState
        }

        // Cold restart of the final round: the persisted snapshot keeps origin, position, volume.
        val saved = CinemaPlaybackMapping.savedFromPlayback(state.cinemaState)
        assertNotNull(saved)
        val decoded = SavedPlaybackCodec.decode(SavedPlaybackCodec.encode(saved!!))
        assertNotNull(decoded)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, decoded!!.source.kind)
        assertEquals(state.cinemaState.positionMs, decoded.positionMs)
        assertEquals(state.cinemaState.volume, decoded.volume, 0.0001f)
        val handoff = MediaReviewHandoff.from(decoded, versionId = "v10")
        assertEquals(MediaOriginKind.LOCAL_USER_DOCUMENT, handoff.originKind)
        assertTrue(
            MediaReviewHandoff.positionWithinTolerance(
                state.cinemaState.positionMs,
                handoff.positionMs,
            ),
        )
    }

    @Test
    fun layoutSnapshotNeverCapturesPlaybackAndExitKeepsTheLatestPlayback() {
        val work = workState()
        val entered = CinemaModeController.enterCinema(work)
        val snapshot = entered.modeState.savedLayout!!

        val advanced = entered.state.cinemaState.copy(
            isPlaying = true,
            volume = 0f,
            positionMs = 48_000L,
            durationMs = 60_000L,
        )
        val inCinema = WorkspaceReducer.reduce(
            entered.state,
            WorkspaceAction.UpdateCinemaState { advanced },
        )
        val exited = CinemaModeController.exitCinema(inCinema, entered.modeState)

        assertEquals(advanced, exited.state.cinemaState)
        assertEquals(48_000L, exited.state.cinemaState.positionMs)
        assertEquals(0f, exited.state.cinemaState.volume, 0.0001f)
        assertTrue(exited.state.cinemaState.isPlaying)
        assertEquals(snapshot.openWindowIds, exited.state.openWindowIds)
        assertEquals(snapshot.centerDeckModule, exited.state.centerDeckModule)
        assertEquals(snapshot.activeWindowTopology, exited.state.activeWindowTopology)
    }
}
