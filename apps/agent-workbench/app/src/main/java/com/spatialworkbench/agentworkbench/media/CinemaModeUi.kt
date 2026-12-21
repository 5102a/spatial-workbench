package com.spatialworkbench.agentworkbench.media

import android.util.Log
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Applies MEDIA-03 cinema mode transitions to the shared workspace store and PICO stage
 * navigator. Layout/state math lives in the pure [CinemaModeController].
 */
object CinemaModeUi {
    private const val TAG = "SpatialCinemaMode"

    fun enter(navigator: SpatialNavigator, scope: CoroutineScope) {
        val transition = CinemaModeController.enterCinema(
            SpatialWorkspaceStore.state.value,
            CinemaModeSession.current(),
        )
        if (transition.stageAction == CinemaStageAction.NONE) return
        CinemaModeSession.set(transition.modeState)
        SpatialWorkspaceStore.restoreSnapshot(transition.state)
        scope.launch {
            val result = runCatching {
                navigator.openStage(
                    id = WorkspaceContainerId.IMMERSIVE_STAGE,
                    style = StageStyle.Full,
                    upperLimbRenderMode = UpperLimbRenderMode.Visible,
                )
            }.getOrNull()
            Log.i(TAG, "enterCinema openStage -> $result")
            if (result !is OpenStageResult.Allowed) {
                val fallback = CinemaModeController.exitCinema(
                    SpatialWorkspaceStore.state.value,
                    CinemaModeSession.current(),
                )
                CinemaModeSession.set(fallback.modeState)
                SpatialWorkspaceStore.restoreSnapshot(fallback.state)
            }
        }
    }

    fun exit(navigator: SpatialNavigator, scope: CoroutineScope) {
        val transition = CinemaModeController.exitCinema(
            SpatialWorkspaceStore.state.value,
            CinemaModeSession.current(),
        )
        if (transition.stageAction == CinemaStageAction.NONE) return
        CinemaModeSession.set(transition.modeState)
        SpatialWorkspaceStore.restoreSnapshot(transition.state)
        scope.launch {
            runCatching { navigator.closeStage() }
            val restoredStage = transition.state.activeStageMode ?: return@launch
            val style = when (restoredStage) {
                StageImmersionMode.MIXED -> StageStyle.Mixed
                StageImmersionMode.PROGRESSIVE -> StageStyle.Progressive
                StageImmersionMode.FULL -> StageStyle.Full
            }
            val stageId = if (restoredStage == StageImmersionMode.MIXED) {
                WorkspaceContainerId.MR_MIXED_STAGE
            } else {
                WorkspaceContainerId.IMMERSIVE_STAGE
            }
            runCatching {
                navigator.openStage(
                    id = stageId,
                    style = style,
                    upperLimbRenderMode = UpperLimbRenderMode.Visible,
                )
            }
        }
    }

    /** Used when the user exits the immersive stage directly; restores the work layout only. */
    fun exitWithoutStageClose() {
        val transition = CinemaModeController.exitCinema(
            SpatialWorkspaceStore.state.value,
            CinemaModeSession.current(),
        )
        if (transition.stageAction == CinemaStageAction.NONE) return
        CinemaModeSession.set(transition.modeState)
        SpatialWorkspaceStore.restoreSnapshot(transition.state)
    }
}
