package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutConfig
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspacePreset
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CinemaPresentationMode {
    WINDOW,
    CINEMA,
}

enum class CinemaStageAction {
    NONE,
    OPEN_FULL,
    RESTORE,
    CLOSE,
}

/**
 * Layout fields captured before entering Cinema Mode. Playback state is intentionally not part
 * of this snapshot so exiting never resets pause/progress/volume/brightness changes.
 */
data class CinemaLayoutSnapshot(
    val activeStageMode: StageImmersionMode?,
    val activeWindowTopology: WorkspaceWindowTopology,
    val centerDeckModule: CenterDeckModule,
    val openWindowIds: Set<String>,
    val expandedTopDeck: Boolean,
    val wingCurveDegreesOverride: Float?,
    val wingWidthDpOverride: Int?,
    val uiThemeOverride: SpatialUiThemeId?,
    val leftWingModule: WingSlotModule,
    val rightWingModule: WingSlotModule,
    val leftWingVisible: Boolean,
    val rightWingVisible: Boolean,
    val activeDirection: SceneDirectionPreset?,
    val activePreset: WorkspacePreset?,
    val backdropTheme: SpatialBackdropTheme,
    val activeEnvironmentPackId: String,
    val customLayout: CustomLayoutConfig,
)

data class CinemaModeState(
    val mode: CinemaPresentationMode = CinemaPresentationMode.WINDOW,
    val savedLayout: CinemaLayoutSnapshot? = null,
)

data class CinemaModeTransition(
    val state: WorkspaceState,
    val modeState: CinemaModeState,
    val stageAction: CinemaStageAction,
)

/**
 * Pure layout/mode state machine for MEDIA-03. Entering cinema switches to the immersive stage
 * and embedded theater deck while preserving all original open windows; exiting restores the
 * exact work layout (PC/Agent wings, topology, center deck, environment/theme) and keeps the
 * latest playback state untouched.
 */
object CinemaModeController {
    fun snapshotLayout(state: WorkspaceState): CinemaLayoutSnapshot = CinemaLayoutSnapshot(
        activeStageMode = state.activeStageMode,
        activeWindowTopology = state.activeWindowTopology,
        centerDeckModule = state.centerDeckModule,
        openWindowIds = state.openWindowIds,
        expandedTopDeck = state.expandedTopDeck,
        wingCurveDegreesOverride = state.wingCurveDegreesOverride,
        wingWidthDpOverride = state.wingWidthDpOverride,
        uiThemeOverride = state.uiThemeOverride,
        leftWingModule = state.leftWingModule,
        rightWingModule = state.rightWingModule,
        leftWingVisible = state.leftWingVisible,
        rightWingVisible = state.rightWingVisible,
        activeDirection = state.activeDirection,
        activePreset = state.activePreset,
        backdropTheme = state.backdropTheme,
        activeEnvironmentPackId = state.activeEnvironmentPackId,
        customLayout = state.customLayout,
    )

    fun enterCinema(
        state: WorkspaceState,
        modeState: CinemaModeState = CinemaModeState(),
    ): CinemaModeTransition {
        if (modeState.mode == CinemaPresentationMode.CINEMA) {
            return CinemaModeTransition(state, modeState, CinemaStageAction.NONE)
        }
        val snapshot = snapshotLayout(state)
        val nextState = state.copy(
            activeStageMode = StageImmersionMode.FULL,
            centerDeckModule = CenterDeckModule.CINEMA_THEATER,
            openWindowIds = state.openWindowIds + WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            leftWingVisible = false,
            rightWingVisible = false,
            expandedTopDeck = false,
            lastEvent = "Entered Cinema Mode · ${state.cinemaState.activeTitle}",
        )
        return CinemaModeTransition(
            state = nextState,
            modeState = CinemaModeState(
                mode = CinemaPresentationMode.CINEMA,
                savedLayout = snapshot,
            ),
            stageAction = CinemaStageAction.OPEN_FULL,
        )
    }

    fun exitCinema(
        state: WorkspaceState,
        modeState: CinemaModeState,
    ): CinemaModeTransition {
        val snapshot = modeState.savedLayout
        if (modeState.mode != CinemaPresentationMode.CINEMA || snapshot == null) {
            return CinemaModeTransition(state, modeState, CinemaStageAction.NONE)
        }
        val nextState = state.copy(
            activeStageMode = snapshot.activeStageMode,
            activeWindowTopology = snapshot.activeWindowTopology,
            centerDeckModule = snapshot.centerDeckModule,
            openWindowIds = snapshot.openWindowIds,
            expandedTopDeck = snapshot.expandedTopDeck,
            wingCurveDegreesOverride = snapshot.wingCurveDegreesOverride,
            wingWidthDpOverride = snapshot.wingWidthDpOverride,
            uiThemeOverride = snapshot.uiThemeOverride,
            leftWingModule = snapshot.leftWingModule,
            rightWingModule = snapshot.rightWingModule,
            leftWingVisible = snapshot.leftWingVisible,
            rightWingVisible = snapshot.rightWingVisible,
            activeDirection = snapshot.activeDirection,
            activePreset = snapshot.activePreset,
            backdropTheme = snapshot.backdropTheme,
            activeEnvironmentPackId = snapshot.activeEnvironmentPackId,
            customLayout = snapshot.customLayout,
            lastEvent = "Exited Cinema Mode · restored work layout",
        )
        val stageAction = if (snapshot.activeStageMode == null) {
            CinemaStageAction.CLOSE
        } else {
            CinemaStageAction.RESTORE
        }
        return CinemaModeTransition(
            state = nextState,
            modeState = CinemaModeState(mode = CinemaPresentationMode.WINDOW, savedLayout = null),
            stageAction = stageAction,
        )
    }
}

object CinemaModeSession {
    private val mutableState = MutableStateFlow(CinemaModeState())
    val state: StateFlow<CinemaModeState> = mutableState.asStateFlow()

    fun current(): CinemaModeState = mutableState.value

    fun set(modeState: CinemaModeState) {
        mutableState.value = modeState
    }

    fun reset() {
        mutableState.value = CinemaModeState()
    }
}
