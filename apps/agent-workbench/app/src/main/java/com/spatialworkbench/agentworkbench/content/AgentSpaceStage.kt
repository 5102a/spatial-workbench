package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import com.spatialworkbench.agentworkbench.platform.CockpitHmdAnchor
import com.spatialworkbench.agentworkbench.platform.SpatialHmdAnchorMonitor
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutEngine
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneRuntime
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVec3
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import kotlinx.coroutines.delay

/**
 * Pure 3D Spatial World Stage (Full VR 360° 8K SkyDome + 512px IBL + OpenUSD foreground desk prop,
 * OR transparent Full-Color VST MR Passthrough).
 *
 * All 2D curved cockpit wings & overhead status pill are mounted directly on `HomePage` via PICO OS 6
 * native `Augment` so every flat/curved UI panel shares the exact same Z depth and moves together.
 */
@Composable
fun AgentSpaceStage() {
    val state by SpatialWorkspaceStore.state.collectAsState()
    val layoutPoses = remember(state.customLayout) {
        SpatialLayoutEngine.computePlacements(state.customLayout)
    }

    val theaterDimActive = state.cinemaState.theaterDimming &&
        state.cinemaState.isPlaying &&
        state.activeStageMode == StageImmersionMode.FULL

    val effectivePack = remember(
        state.activeStageMode,
        state.activeEnvironmentPackId,
        state.environmentPacks,
        theaterDimActive,
    ) {
        when {
            state.activeStageMode == StageImmersionMode.MIXED || state.activeStageMode == null ->
                EnvironmentPackRegistry.findById(EnvironmentPackRegistry.ID_MR_PASSTHROUGH, state.environmentPacks)
            theaterDimActive && state.activeEnvironmentPackId == EnvironmentPackRegistry.ID_AURORA_ALPINE ->
                EnvironmentPackRegistry.findById(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA, state.environmentPacks)
            else -> state.activeEnvironmentPack
        }
    }

    val runtime = remember { SpatialSceneRuntime() }
    val liveHmdPose by SpatialHmdAnchorMonitor.latestPose.collectAsState()
    var lockedAnchor by remember { mutableStateOf<CockpitHmdAnchor?>(null) }
    var stageInitialized by remember { mutableStateOf(false) }

    LaunchedEffect(liveHmdPose) {
        if (lockedAnchor == null && liveHmdPose != null) {
            lockedAnchor = liveHmdPose
        }
    }

    // Smooth non-jarring 8K panorama transition: show loading pill & yield 2 frames so Compose paints
    // the spinner before TextureResource.load decodes an uncached 8K equirectangular asset.
    LaunchedEffect(stageInitialized, effectivePack.id, theaterDimActive) {
        if (!stageInitialized) return@LaunchedEffect
        val taskId = "scene:${effectivePack.id}"
        val needsDecode = effectivePack.sourceType != EnvironmentPackSourceType.PASSTHROUGH &&
            !runtime.isPanoramaCached(effectivePack.id)
        try {
            if (needsDecode) {
                SpatialWorkspaceStore.beginLoading(
                    id = taskId,
                    labelZh = "正在加载全景场景 · ${effectivePack.nameZh}…",
                    labelEn = "Loading Scene · ${effectivePack.nameEn}…",
                )
                delay(80)
            }
            runtime.applyEnvironmentPack(effectivePack, theaterDimActive)
        } finally {
            SpatialWorkspaceStore.endLoading(taskId)
        }
    }

    val effectiveAnchor = lockedAnchor ?: CockpitHmdAnchor(
        x = 0f,
        y = layoutPoses.leftWing.position.y,
        z = 0f,
        yawDegrees = 0f,
        isLiveTracked = false,
    )

    DisposableEffect(Unit) {
        SpatialHmdAnchorMonitor.acquire()
        onDispose {
            SpatialHmdAnchorMonitor.release()
            runtime.close()
        }
    }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        SpatialView(
            modifier = Modifier.fillMaxSize(),
            initial = { content, _ ->
                runtime.ensureBaseResources()

                // Pure unobstructed 60m 72x36 8K 360° SkyDome + fast 512px IBL lighting
                // (foreground pedestal props intentionally omitted for a clean horizon & cockpit).
                val skyEntity = runtime.createSkySphere(effectivePack, theaterDimActive)
                skyEntity.components[TransformComponent::class.java]?.setPosition(
                    Vector3(effectiveAnchor.x, effectiveAnchor.y, effectiveAnchor.z),
                )
                content.addEntity(skyEntity)
                stageInitialized = true
                SpatialWorkspaceStore.endLoading("scene:${effectivePack.id}")
            },
            update = { _, _ ->
                runtime.skySphereEntity?.components?.get(TransformComponent::class.java)?.setPosition(
                    Vector3(effectiveAnchor.x, effectiveAnchor.y, effectiveAnchor.z),
                )
            },
        )
    }
}
