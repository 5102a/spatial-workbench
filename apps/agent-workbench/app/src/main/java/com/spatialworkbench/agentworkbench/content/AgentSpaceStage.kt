package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.platform.CompanionBridgeClient
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutEngine
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialProgressBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneRuntime
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlinx.coroutines.launch

private const val APP_STATUS_BANNER_ID = "app_status_banner"
private const val STAGE_WING_LEFT_ID = "stage_wing_left_slot"
private const val STAGE_WING_RIGHT_ID = "stage_wing_right_slot"

@Composable
fun AgentSpaceStage() {
    val scope = rememberCoroutineScope()
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val appSummary = remember(state) { AppRuntimeSummary.from(state) }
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
    DisposableEffect(Unit) {
        onDispose { runtime.close() }
    }

    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
        SpatialView(
            modifier = Modifier.fillMaxSize(),
            initial = { content, attachments ->
                runtime.ensureBaseResources()

                // 1. L2 Data-driven 4K CC0 360° SkySphere + real IBL lighting.
                val skyEntity = runtime.createSkySphere(effectivePack, theaterDimActive)
                content.addEntity(skyEntity)

                // 2. L2 Data-driven sculpted OpenUSD (.usdz) foreground stage props
                //    (titanium status pedestal / walnut console rail / MR desk puck).
                runtime.preloadForegroundProps(
                    packs = state.environmentPacks,
                    initialPlacement = layoutPoses.foregroundProp,
                    addToScene = { entity -> content.addEntity(entity) },
                )
                runtime.syncForegroundProps(effectivePack, layoutPoses.foregroundProp)

                // 3. Slim floating frosted-glass Overhead Status Pill.
                attachments.entity(id = APP_STATUS_BANNER_ID)?.apply {
                    components[TransformComponent::class.java]?.setPosition(
                        Vector3(
                            layoutPoses.topBanner.position.x,
                            maxOf(2.42f, layoutPoses.topBanner.position.y),
                            layoutPoses.topBanner.position.z,
                        ),
                    )
                    runtime.topBannerEntity = this
                    content.addEntity(this)
                }

                // 4. L3 Dynamic Left & Right Curved Surround Wing Slots (angled cleanly toward user).
                attachments.entity(id = STAGE_WING_LEFT_ID)?.apply {
                    components[TransformComponent::class.java]?.apply {
                        setPosition(Vector3(layoutPoses.leftWing.position.x, layoutPoses.leftWing.position.y, layoutPoses.leftWing.position.z))
                        setEulerAngles(EulerAngles(0f, layoutPoses.leftWing.yawDegrees, 0f))
                    }
                    runtime.leftWingEntity = this
                    content.addEntity(this)
                }
                attachments.entity(id = STAGE_WING_RIGHT_ID)?.apply {
                    components[TransformComponent::class.java]?.apply {
                        setPosition(Vector3(layoutPoses.rightWing.position.x, layoutPoses.rightWing.position.y, layoutPoses.rightWing.position.z))
                        setEulerAngles(EulerAngles(0f, layoutPoses.rightWing.yawDegrees, 0f))
                    }
                    runtime.rightWingEntity = this
                    content.addEntity(this)
                }
            },
            update = { _, _ ->
                runtime.applyEnvironmentPack(effectivePack, theaterDimActive)
                runtime.syncForegroundProps(effectivePack, layoutPoses.foregroundProp)

                runtime.topBannerEntity?.components?.get(TransformComponent::class.java)?.setPosition(
                    Vector3(
                        layoutPoses.topBanner.position.x,
                        maxOf(2.42f, layoutPoses.topBanner.position.y),
                        layoutPoses.topBanner.position.z,
                    ),
                )

                val showWings = state.customLayout.surroundWingsVisible
                val wingScale = if (showWings) Vector3(1f, 1f, 1f) else Vector3(0.001f, 0.001f, 0.001f)
                runtime.leftWingEntity?.components?.get(TransformComponent::class.java)?.apply {
                    setPosition(Vector3(layoutPoses.leftWing.position.x, layoutPoses.leftWing.position.y, layoutPoses.leftWing.position.z))
                    setEulerAngles(EulerAngles(0f, layoutPoses.leftWing.yawDegrees, 0f))
                    scaleVector = wingScale
                }
                runtime.rightWingEntity?.components?.get(TransformComponent::class.java)?.apply {
                    setPosition(Vector3(layoutPoses.rightWing.position.x, layoutPoses.rightWing.position.y, layoutPoses.rightWing.position.z))
                    setEulerAngles(EulerAngles(0f, layoutPoses.rightWing.yawDegrees, 0f))
                    scaleVector = wingScale
                }
            },
            attachments = {
                AttachmentPanel(id = APP_STATUS_BANNER_ID) {
                    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
                        FlagshipStatusPillBanner(
                            summary = appSummary,
                            activePack = effectivePack,
                            layoutProfile = state.customLayout.profile,
                            strings = strings,
                            onCycleEnvironment = {
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleEnvironmentPack)
                            },
                            onCycleLayout = {
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleLayoutProfile)
                            },
                        )
                    }
                }

                AttachmentPanel(id = STAGE_WING_LEFT_ID) {
                    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
                        FlagshipWingSlotPanel(
                            side = WingSlotSide.LEFT,
                            module = state.leftWingModule,
                            state = state,
                            activePack = effectivePack,
                            strings = strings,
                            onApproveAgent = { id ->
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(id))
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
                                if (state.companionState.connected) {
                                    scope.launch {
                                        CompanionBridgeClient.approveAgent(state.companionState.endpointUrl, id)
                                            ?.let { snapshot ->
                                                SpatialWorkspaceStore.dispatch(
                                                    WorkspaceAction.SyncLiveAgents(snapshot.agents, snapshot.lastLog),
                                                )
                                            }
                                    }
                                }
                            },
                        )
                    }
                }

                AttachmentPanel(id = STAGE_WING_RIGHT_ID) {
                    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
                        FlagshipWingSlotPanel(
                            side = WingSlotSide.RIGHT,
                            module = state.rightWingModule,
                            state = state,
                            activePack = effectivePack,
                            strings = strings,
                            onApproveAgent = { id ->
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(id))
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun FlagshipStatusPillBanner(
    summary: AppRuntimeSummary,
    activePack: EnvironmentPackSpec,
    layoutProfile: SpatialLayoutProfile,
    strings: WorkbenchStrings,
    onCycleEnvironment: () -> Unit,
    onCycleLayout: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val healthColor = when (summary.health) {
        AppHealthState.NOMINAL -> Color(0xFF60A5FA)
        AppHealthState.ACTIVE_WORK -> Color(0xFF23D19E)
        AppHealthState.ATTENTION_NEEDED -> Color(0xFFF5A629)
        AppHealthState.INTERRUPTED -> Color(0xFFEB4752)
    }
    val shape = RoundedCornerShape(999.dp)
    val fillBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.14f),
            tokens.panelFill.toComposeColor(alphaScale = 0.64f),
        ),
    )
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.44f),
            tokens.borderColor.toComposeColor(alphaScale = 0.55f),
            Color.White.copy(alpha = 0.14f),
        ),
    )
    Row(
        modifier = Modifier
            .size(width = 780.dp, height = 74.dp)
            .clip(shape)
            .backgroundMaterial(true, Material.Regular)
            .background(fillBrush)
            .border(1.dp, borderBrush, shape)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialStatusDot(color = healthColor, sizeDp = 9.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${strings.environmentPackName(activePack)} · ${strings.layoutProfileName(layoutProfile)}",
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleSmall,
                )
                Text(
                    text = "${strings.healthLabel(summary.health)} · ${strings.appStatusMetrics(summary)}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpatialGlassButton(text = strings.nextEnvButton, compact = true, onClick = onCycleEnvironment)
            SpatialGlassButton(text = strings.nextLayoutButton, compact = true, onClick = onCycleLayout)
        }
    }
}

@Composable
private fun FlagshipWingSlotPanel(
    side: WingSlotSide,
    module: WingSlotModule,
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
    onApproveAgent: (String) -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(tokens.windowCornerRadiusDp.dp)
    val panelBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.14f),
            tokens.panelFill.toComposeColor(alphaScale = 0.60f),
            tokens.panelFill.toComposeColor(alphaScale = 0.74f),
        ),
    )
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.44f),
            tokens.borderColor.toComposeColor(alphaScale = 0.58f),
            Color.White.copy(alpha = 0.12f),
        ),
    )
    Column(
        modifier = Modifier
            .size(width = 430.dp, height = 510.dp)
            .clip(shape)
            .backgroundMaterial(true, Material.Regular)
            .background(panelBrush)
            .border(1.2.dp, borderBrush, shape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.wingModuleLabel(module),
                color = tokens.primaryText.toComposeColor(),
                style = PicoTheme.typography.titleMedium,
            )
            SpatialGlassButton(
                text = strings.swapSlotButton,
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleWingSlot(side)) },
            )
        }

        when (module) {
            WingSlotModule.AGENT_QUEUE -> AgentQueueWingContent(state, strings, onApproveAgent)
            WingSlotModule.ENVIRONMENT_CONTROLS -> EnvironmentControlsWingContent(state, activePack, strings)
            WingSlotModule.PC_STREAM_PREVIEW -> PcStreamPreviewWingContent(state, strings)
            WingSlotModule.CINEMA_NOW_PLAYING -> CinemaNowPlayingWingContent(state, strings)
            WingSlotModule.TELEMETRY_SUMMARY -> TelemetrySummaryWingContent(state, activePack, strings)
        }
    }
}

@Composable
private fun AgentQueueWingContent(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    onApprove: (String) -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    state.agents.forEach { agent ->
        val accent = when (agent.status) {
            AgentSessionStatus.RUNNING -> Color(0xFF23D19E)
            AgentSessionStatus.AWAITING_APPROVAL -> Color(0xFFF5A629)
            AgentSessionStatus.COMPLETED -> Color(0xFF38BDF8)
            AgentSessionStatus.IDLE -> Color(0xFF7FA6D6)
        }
        val progress = when (agent.status) {
            AgentSessionStatus.RUNNING -> 0.78f
            AgentSessionStatus.AWAITING_APPROVAL -> 0.62f
            AgentSessionStatus.COMPLETED -> 1.0f
            AgentSessionStatus.IDLE -> 0.22f
        }
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            accentOverride = if (agent.id == state.activeAgentId) accent else null,
            cornerRadiusDp = 16.dp,
            contentPaddingDp = 12.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.agentName(agent),
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleSmall,
                )
                SpatialStatusTag(
                    text = strings.agentStatusLabel(agent.status),
                    accent = accent,
                )
            }
            Text(
                text = strings.agentSummary(agent),
                color = tokens.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
                maxLines = 2,
            )
            SpatialProgressBar(progress = progress, accent = accent)
            if (agent.status == AgentSessionStatus.AWAITING_APPROVAL) {
                SpatialGlassButton(
                    text = strings.approveButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = { onApprove(agent.id) },
                )
            }
        }
    }
}

@Composable
private fun EnvironmentControlsWingContent(
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
) {
    val tokens = LocalSpatialThemeTokens.current
    Text(
        text = "${strings.environmentPackName(activePack)} · ${strings.layoutProfileName(state.customLayout.profile)}",
        color = tokens.secondaryText.toComposeColor(),
        style = PicoTheme.typography.labelSmall,
    )

    SceneDirectionPreset.entries.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            pair.forEach { dir ->
                SpatialGlassButton(
                    text = strings.sceneDirectionLabel(dir),
                    variant = if (state.activeDirection == dir) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ApplySceneDirection(dir)) },
                )
            }
        }
    }

    state.environmentPacks.filter { it.sourceType != EnvironmentPackSourceType.PASSTHROUGH }.take(4).chunked(2).forEach { rowPacks ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rowPacks.forEach { pack ->
                SpatialGlassButton(
                    text = strings.environmentPackName(pack).removeSuffix(" 360°"),
                    variant = if (state.activeEnvironmentPackId == pack.id) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                    compact = true,
                    modifier = Modifier.weight(1f),
                    onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectEnvironmentPack(pack.id)) },
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SpatialGlassButton(
            text = strings.widerLayoutButton,
            variant = GlassButtonVariant.SUBTLE,
            compact = true,
            modifier = Modifier.weight(1f),
            onClick = {
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.UpdateCustomLayout { it.copy(spreadDeltaMeters = it.spreadDeltaMeters + 0.14f) },
                )
            },
        )
        SpatialGlassButton(
            text = strings.closerLayoutButton,
            variant = GlassButtonVariant.SUBTLE,
            compact = true,
            modifier = Modifier.weight(1f),
            onClick = {
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.UpdateCustomLayout { it.copy(spreadDeltaMeters = it.spreadDeltaMeters - 0.14f) },
                )
            },
        )
    }
}

@Composable
private fun PcStreamPreviewWingContent(
    state: WorkspaceState,
    strings: WorkbenchStrings,
) {
    val tokens = LocalSpatialThemeTokens.current
    val comp = state.companionState
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (comp.connected) strings.livePcFeedBadge else strings.loopbackFeedBadge,
                color = tokens.primaryText.toComposeColor(),
                style = PicoTheme.typography.titleSmall,
            )
            SpatialStatusDot(
                color = if (comp.connected) Color(0xFF23D19E) else Color(0xFF7FA6D6),
                sizeDp = 8.dp,
            )
        }
        Text(
            text = "${comp.hostSummary} · RTT ${comp.lastRttMs ?: "--"}ms · Frames ${comp.framesReceived}",
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
    }
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        state.surfaceState.committedLines.takeLast(5).forEach { line ->
            Text(
                text = line,
                color = tokens.primaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun CinemaNowPlayingWingContent(
    state: WorkspaceState,
    strings: WorkbenchStrings,
) {
    val tokens = LocalSpatialThemeTokens.current
    val cinema = state.cinemaState
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = cinema.activeTitle,
            color = tokens.primaryText.toComposeColor(),
            style = PicoTheme.typography.titleSmall,
        )
        Text(
            text = "${cinema.aspectRatio.label} · ${if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff}",
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SpatialGlassButton(
                text = if (cinema.isPlaying) strings.pauseButton else strings.playButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(isPlaying = !it.isPlaying) },
                    )
                },
            )
            SpatialGlassButton(
                text = if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff,
                variant = GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(theaterDimming = !it.theaterDimming) },
                    )
                },
            )
        }
    }
}

@Composable
private fun TelemetrySummaryWingContent(
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
) {
    val tokens = LocalSpatialThemeTokens.current
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "FPS ${state.devTools.fps} · Heap ${state.devTools.heapUsedMb}/${state.devTools.heapMaxMb} MB",
            color = tokens.primaryText.toComposeColor(),
            style = PicoTheme.typography.titleSmall,
        )
        Text(
            text = "${strings.uiThemeLabel(tokens.themeId)} · ${activePack.foregroundPropAsset.substringAfterLast('/')}",
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
        Text(
            text = "${strings.mrAnchorsHeading}: ${state.mrAnchors.bindings.size} · ${strings.endpointLabel(state.focusRouter.activeEndpoint)}",
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
    }
}
