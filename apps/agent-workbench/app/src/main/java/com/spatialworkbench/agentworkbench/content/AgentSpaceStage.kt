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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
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
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEntityFactory
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutEngine
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneRuntime
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val specs = remember(state.agents, state.activeAgentId) {
        SpatialSceneLayout.arrangeWorkbenchNodes(state.agents, state.activeAgentId)
    }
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
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectSpatialTapGesture(context = context, targetedToEntity = null) { tap ->
                        val tappedName = tap.targetEntity?.getName().orEmpty()
                        val agentId = SpatialSceneLayout.agentIdFromEntityName(tappedName)
                        if (agentId != null) {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(agentId))
                        } else if (tappedName == SpatialSceneLayout.PROP_THEME_TOTEM) {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleEnvironmentPack)
                        }
                    }
                },
            initial = { content, attachments ->
                runtime.ensureBaseResources()

                // 1. L2 Data-driven 360° SkySphere + IBL lighting.
                val skyEntity = runtime.createSkySphere(effectivePack, theaterDimActive)
                content.addEntity(skyEntity)

                // 2. L2 Data-driven OpenUSD (.usdz) foreground stage props (desk / pedestal / MR badge).
                runtime.preloadForegroundProps(
                    packs = state.environmentPacks,
                    initialPlacement = layoutPoses.foregroundProp,
                    addToScene = { entity -> content.addEntity(entity) },
                )
                runtime.syncForegroundProps(effectivePack, layoutPoses.foregroundProp)

                // 3. Twin ambient App-Health Beacons flanking the panoramic arc.
                val leftBeacon = ModelEntity(
                    runtime.beaconMesh!!,
                    runtime.statusMaterial(appSummary.visualState),
                ).apply {
                    setName("backdrop_left_beacon")
                    components[TransformComponent::class.java]?.setPosition(
                        Vector3(layoutPoses.leftBeacon.x, layoutPoses.leftBeacon.y, layoutPoses.leftBeacon.z),
                    )
                }
                val rightBeacon = ModelEntity(
                    runtime.beaconMesh!!,
                    runtime.statusMaterial(appSummary.visualState),
                ).apply {
                    setName("backdrop_right_beacon")
                    components[TransformComponent::class.java]?.setPosition(
                        Vector3(layoutPoses.rightBeacon.x, layoutPoses.rightBeacon.y, layoutPoses.rightBeacon.z),
                    )
                }
                runtime.leftBeacon = leftBeacon
                runtime.rightBeacon = rightBeacon
                content.addEntity(leftBeacon)
                content.addEntity(rightBeacon)

                // 4. Interactive USDZ 3D totem prop (tap to cycle 360° environment pack).
                runCatching {
                    Entity.loadSuspend(uriString = "asset://box.usdz")
                }.getOrNull()?.apply {
                    setName(SpatialSceneLayout.PROP_THEME_TOTEM)
                    components[TransformComponent::class.java]?.apply {
                        setPosition(Vector3(layoutPoses.totem.x, layoutPoses.totem.y, layoutPoses.totem.z))
                        setEulerAngles(EulerAngles(20f, 35f, 0f))
                        scaleVector = Vector3(0.45f, 0.45f, 0.45f)
                    }
                    SpatialEntityFactory.attachInteractiveBox(this, Vector3(0.24f, 0.24f, 0.24f))
                    runtime.totemEntity = this
                    content.addEntity(this)
                }

                // 5. Overhead Status & Scene Direction Banner.
                attachments.entity(id = APP_STATUS_BANNER_ID)?.apply {
                    components[TransformComponent::class.java]?.setPosition(
                        Vector3(
                            layoutPoses.topBanner.position.x,
                            maxOf(2.64f, layoutPoses.topBanner.position.y),
                            layoutPoses.topBanner.position.z,
                        ),
                    )
                    runtime.topBannerEntity = this
                    content.addEntity(this)
                }

                // 6. L3 Dynamic Left & Right 3D Surround Wing Slots.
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

                // 7. Stateful 3D Agent Entities + floating status pills.
                specs.forEach { spec ->
                    val mat = runtime.statusMaterial(spec.visualState)
                    val entity = SpatialEntityFactory.createStatefulCubeEntity(
                        spec = spec,
                        mesh = runtime.nodeMesh!!,
                        material = mat,
                    )
                    runtime.agentEntities[spec.id] = entity
                    content.addEntity(entity)

                    attachments.entity(id = badgeId(spec.id))?.apply {
                        components[TransformComponent::class.java]?.setPosition(
                            Vector3(spec.position.x, spec.position.y + 0.16f, spec.position.z),
                        )
                        content.addEntity(this)
                    }
                }
            },
            update = { _, _ ->
                runtime.applyEnvironmentPack(effectivePack, theaterDimActive)
                runtime.syncForegroundProps(effectivePack, layoutPoses.foregroundProp)

                val appBeaconMat = runtime.statusMaterial(appSummary.visualState)
                runtime.leftBeacon?.let { beacon ->
                    beacon.components[TransformComponent::class.java]?.setPosition(
                        Vector3(layoutPoses.leftBeacon.x, layoutPoses.leftBeacon.y, layoutPoses.leftBeacon.z),
                    )
                    SpatialEntityFactory.applyMaterial(beacon, appBeaconMat, visible = true)
                }
                runtime.rightBeacon?.let { beacon ->
                    beacon.components[TransformComponent::class.java]?.setPosition(
                        Vector3(layoutPoses.rightBeacon.x, layoutPoses.rightBeacon.y, layoutPoses.rightBeacon.z),
                    )
                    SpatialEntityFactory.applyMaterial(beacon, appBeaconMat, visible = true)
                }

                runtime.topBannerEntity?.components?.get(TransformComponent::class.java)?.setPosition(
                    Vector3(
                        layoutPoses.topBanner.position.x,
                        maxOf(2.64f, layoutPoses.topBanner.position.y),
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

                runtime.totemEntity?.components?.get(TransformComponent::class.java)?.apply {
                    setPosition(Vector3(layoutPoses.totem.x, layoutPoses.totem.y, layoutPoses.totem.z))
                    val totemScale = when (appSummary.health) {
                        AppHealthState.ATTENTION_NEEDED, AppHealthState.INTERRUPTED -> 0.56f
                        AppHealthState.ACTIVE_WORK -> 0.50f
                        AppHealthState.NOMINAL -> 0.44f
                    }
                    scaleVector = Vector3(totemScale, totemScale, totemScale)
                }

                specs.forEach { spec ->
                    val entity = runtime.agentEntities[spec.id] ?: return@forEach
                    SpatialEntityFactory.applyEntityVisualState(
                        entity = entity,
                        material = runtime.statusMaterial(spec.visualState),
                        selected = spec.selected,
                    )
                }
            },
            attachments = {
                AttachmentPanel(id = APP_STATUS_BANNER_ID) {
                    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
                        AppBackdropStatusPanel(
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
                            onCycleSkin = {
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleUiTheme)
                            },
                        )
                    }
                }

                AttachmentPanel(id = STAGE_WING_LEFT_ID) {
                    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
                        DynamicSurroundWingSlot(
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
                        DynamicSurroundWingSlot(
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

                specs.forEach { spec ->
                    val agent = state.agents.firstOrNull { it.id == spec.id }
                    AttachmentPanel(id = badgeId(spec.id)) {
                        SpatialThemeProvider(themeId = state.effectiveUiTheme) {
                            SpatialStatusPill(
                                label = agent?.let(strings::agentName) ?: spec.label,
                                statusText = agent?.let { strings.agentStatusLabel(it.status) } ?: spec.statusText,
                                visualState = spec.visualState,
                                selected = spec.selected,
                                awaitingApproval = agent?.status == AgentSessionStatus.AWAITING_APPROVAL,
                                strings = strings,
                                onFocus = {
                                    SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(spec.id))
                                },
                                onApprove = {
                                    SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(spec.id))
                                    SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
                                    if (state.companionState.connected) {
                                        scope.launch {
                                            CompanionBridgeClient.approveAgent(state.companionState.endpointUrl, spec.id)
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
                }
            },
        )
    }
}

@Composable
private fun AppBackdropStatusPanel(
    summary: AppRuntimeSummary,
    activePack: EnvironmentPackSpec,
    layoutProfile: SpatialLayoutProfile,
    strings: WorkbenchStrings,
    onCycleEnvironment: () -> Unit,
    onCycleLayout: () -> Unit,
    onCycleSkin: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(tokens.windowCornerRadiusDp.dp)
    Row(
        modifier = Modifier
            .size(width = 980.dp, height = 104.dp)
            .clip(shape)
            .backgroundMaterial(true, Material.Regular)
            .background(tokens.panelFill.toComposeColor())
            .border(1.dp, tokens.borderColor.toComposeColor(), shape)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "${strings.appStatusLabel} · ${strings.healthLabel(summary.health)} · ${strings.environmentPackName(activePack)} · ${strings.layoutProfileName(layoutProfile)}",
                color = tokens.primaryText.toComposeColor(),
                style = PicoTheme.typography.titleSmall,
            )
            Text(
                text = "${strings.appStatusMetrics(summary)} · ${strings.uiThemeLabel(tokens.themeId)}",
                color = tokens.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelMedium,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onCycleEnvironment) { Text(strings.nextEnvButton) }
            Button(onClick = onCycleLayout) { Text(strings.nextLayoutButton) }
            Button(onClick = onCycleSkin) { Text(strings.nextSkinButton) }
        }
    }
}

/**
 * L3 Slot-to-Module Renderer: dynamically hosts any WingSlotModule in either left or right
 * surround wing without hardcoding business views to a fixed side.
 */
@Composable
private fun DynamicSurroundWingSlot(
    side: WingSlotSide,
    module: WingSlotModule,
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
    onApproveAgent: (String) -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(tokens.windowCornerRadiusDp.dp)
    Column(
        modifier = Modifier
            .size(width = 460.dp, height = 540.dp)
            .clip(shape)
            .backgroundMaterial(true, Material.Regular)
            .background(tokens.panelFill.toComposeColor())
            .border(1.dp, tokens.borderColor.toComposeColor(), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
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
            Button(onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleWingSlot(side)) }) {
                Text(strings.swapSlotButton)
            }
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
            AgentSessionStatus.IDLE -> Color(0xFF5B8FD1)
        }
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            accentOverride = accent,
            cornerRadiusDp = 16.dp,
            contentPaddingDp = 12.dp,
        ) {
            Text(
                text = "${strings.agentName(agent)} · ${strings.agentStatusLabel(agent.status)}",
                color = tokens.primaryText.toComposeColor(),
                style = PicoTheme.typography.titleSmall,
            )
            Text(
                text = strings.agentSummary(agent),
                color = tokens.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(agent.id)) }) {
                    Text(if (agent.id == state.activeAgentId) strings.focusedButton else strings.focusButton)
                }
                if (agent.status == AgentSessionStatus.AWAITING_APPROVAL) {
                    Button(onClick = { onApprove(agent.id) }) {
                        Text(strings.approveButton)
                    }
                }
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

    // One-tap A / B / C / D Scene Direction Switcher
    SceneDirectionPreset.entries.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            pair.forEach { dir ->
                Button(
                    onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ApplySceneDirection(dir)) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(strings.sceneDirectionLabel(dir))
                }
            }
        }
    }

    // 360° Environment Pack Quick Switcher
    state.environmentPacks.filter { it.sourceType != EnvironmentPackSourceType.PASSTHROUGH }.take(4).chunked(2).forEach { rowPacks ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rowPacks.forEach { pack ->
                Button(
                    onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectEnvironmentPack(pack.id)) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(strings.environmentPackName(pack).removeSuffix(" 360°"))
                }
            }
        }
    }

    // Spread fine-tuning controls
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = {
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.UpdateCustomLayout { it.copy(spreadDeltaMeters = it.spreadDeltaMeters + 0.14f) },
                )
            },
            modifier = Modifier.weight(1f),
        ) {
            Text(strings.widerLayoutButton)
        }
        Button(
            onClick = {
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.UpdateCustomLayout { it.copy(spreadDeltaMeters = it.spreadDeltaMeters - 0.14f) },
                )
            },
            modifier = Modifier.weight(1f),
        ) {
            Text(strings.closerLayoutButton)
        }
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
        Text(
            text = if (comp.connected) strings.livePcFeedBadge else strings.loopbackFeedBadge,
            color = tokens.primaryText.toComposeColor(),
            style = PicoTheme.typography.titleSmall,
        )
        Text(
            text = "${comp.hostSummary} · RTT ${comp.lastRttMs ?: "--"}ms · Frames ${comp.framesReceived}",
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
        Text(
            text = strings.remoteStatusLine(
                cursorText = "(${String.format("%.2f", state.surfaceState.cursor.x)}, ${String.format("%.2f", state.surfaceState.cursor.y)})",
                hitCount = state.surfaceState.hitCount,
                button = state.surfaceState.activeButton,
            ),
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
    }
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        state.surfaceState.committedLines.takeLast(4).forEach { line ->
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
            text = "${cinema.aspectRatio.label} · ${if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff} · ${if (cinema.audioDuckingEnabled) strings.duckingOn else strings.duckingOff}",
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(isPlaying = !it.isPlaying) },
                    )
                },
            ) {
                Text(if (cinema.isPlaying) strings.pauseButton else strings.playButton)
            }
            Button(
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(theaterDimming = !it.theaterDimming) },
                    )
                },
            ) {
                Text(if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff)
            }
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
            text = "Skin: ${strings.uiThemeLabel(tokens.themeId)} · 3D Prop: ${activePack.foregroundPropAsset}",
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

@Composable
private fun SpatialStatusPill(
    label: String,
    statusText: String,
    visualState: SpatialVisualState,
    selected: Boolean,
    awaitingApproval: Boolean,
    strings: WorkbenchStrings,
    onFocus: () -> Unit,
    onApprove: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val accent = when (visualState) {
        SpatialVisualState.IDLE -> Color(0xFF5B8FD1)
        SpatialVisualState.RUNNING -> Color(0xFF23D19E)
        SpatialVisualState.ATTENTION -> Color(0xFFF5A629)
        SpatialVisualState.ERROR -> Color(0xFFEB4752)
    }
    val pillShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .size(width = 300.dp, height = 112.dp)
            .clip(pillShape)
            .backgroundMaterial(true, Material.Regular)
            .background(if (selected) accent.copy(alpha = 0.24f) else tokens.panelFill.toComposeColor())
            .border(1.dp, if (selected) accent.copy(alpha = 0.72f) else tokens.borderColor.toComposeColor(), pillShape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "$label · $statusText",
            color = tokens.primaryText.toComposeColor(),
            style = PicoTheme.typography.titleSmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onFocus) {
                Text(if (selected) strings.focusedButton else strings.focusButton)
            }
            if (awaitingApproval) {
                Button(onClick = onApprove) {
                    Text(strings.approveButton)
                }
            }
        }
    }
}

private fun badgeId(agentId: String): String = "agent_badge_$agentId"
