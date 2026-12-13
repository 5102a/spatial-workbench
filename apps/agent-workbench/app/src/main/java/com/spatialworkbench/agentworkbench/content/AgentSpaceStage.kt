package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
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
import com.pico.spatial.core.ecs.ImageBasedLightSource
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.StageEnvironmentLightingComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.ImageBasedLightingGenerationOption
import com.pico.spatial.core.ecs.resource.ImageBasedLightingSampleQuality
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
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
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEntityFactory
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutEngine
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialScenePalette
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlinx.coroutines.launch

private const val APP_STATUS_BANNER_ID = "app_status_banner"
private const val STAGE_WING_LEFT_ID = "stage_wing_agents"
private const val STAGE_WING_RIGHT_ID = "stage_wing_env_layout"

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

    val effectivePack = remember(
        state.activeStageMode,
        state.activeEnvironmentPackId,
        state.environmentPacks,
        state.cinemaState.theaterDimming,
        state.cinemaState.isPlaying,
    ) {
        when {
            state.activeStageMode == StageImmersionMode.MIXED || state.activeStageMode == null ->
                EnvironmentPackRegistry.findById(EnvironmentPackRegistry.ID_MR_PASSTHROUGH, state.environmentPacks)
            state.cinemaState.theaterDimming && state.cinemaState.isPlaying &&
                state.activeEnvironmentPackId == EnvironmentPackRegistry.ID_AURORA_ALPINE ->
                EnvironmentPackRegistry.findById(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA, state.environmentPacks)
            else -> state.activeEnvironmentPack
        }
    }

    val sceneHolder = remember { StageSceneResources() }
    DisposableEffect(Unit) {
        onDispose { sceneHolder.close() }
    }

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
            sceneHolder.ensureResources()

            // 1. 360-degree equirectangular panoramic SkySphere + StageEnvironmentLighting (IBL).
            val skyEntity = sceneHolder.createSkySphere(effectivePack)
            content.addEntity(skyEntity)

            // 2. Twin ambient App-Health Beacons flanking the panoramic arc (visible in both VR & MR).
            val leftBeacon = ModelEntity(
                sceneHolder.beaconMesh!!,
                sceneHolder.statusMaterial(appSummary.visualState),
            ).apply {
                setName("backdrop_left_beacon")
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(layoutPoses.leftBeacon.x, layoutPoses.leftBeacon.y, layoutPoses.leftBeacon.z),
                )
            }
            val rightBeacon = ModelEntity(
                sceneHolder.beaconMesh!!,
                sceneHolder.statusMaterial(appSummary.visualState),
            ).apply {
                setName("backdrop_right_beacon")
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(layoutPoses.rightBeacon.x, layoutPoses.rightBeacon.y, layoutPoses.rightBeacon.z),
                )
            }
            sceneHolder.leftBeacon = leftBeacon
            sceneHolder.rightBeacon = rightBeacon
            content.addEntity(leftBeacon)
            content.addEntity(rightBeacon)

            // 3. Interactive USDZ 3D totem prop (tap to cycle 360-degree environment pack).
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
                sceneHolder.totemEntity = this
                content.addEntity(this)
            }

            // 4. Overhead App-Status & 360° Environment Banner.
            attachments.entity(id = APP_STATUS_BANNER_ID)?.apply {
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(layoutPoses.topBanner.position.x, layoutPoses.topBanner.position.y, layoutPoses.topBanner.position.z),
                )
                sceneHolder.topBannerEntity = this
                content.addEntity(this)
            }

            // 5. Non-overlapping Left & Right 3D Surround Wing Panels (angled inward toward user).
            attachments.entity(id = STAGE_WING_LEFT_ID)?.apply {
                components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(layoutPoses.leftWing.position.x, layoutPoses.leftWing.position.y, layoutPoses.leftWing.position.z))
                    setEulerAngles(EulerAngles(0f, layoutPoses.leftWing.yawDegrees, 0f))
                }
                sceneHolder.leftWingEntity = this
                content.addEntity(this)
            }
            attachments.entity(id = STAGE_WING_RIGHT_ID)?.apply {
                components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(layoutPoses.rightWing.position.x, layoutPoses.rightWing.position.y, layoutPoses.rightWing.position.z))
                    setEulerAngles(EulerAngles(0f, layoutPoses.rightWing.yawDegrees, 0f))
                }
                sceneHolder.rightWingEntity = this
                content.addEntity(this)
            }

            // 6. Stateful 3D Agent Entities + floating status pills.
            specs.forEach { spec ->
                val mat = sceneHolder.statusMaterial(spec.visualState)
                val entity = SpatialEntityFactory.createStatefulCubeEntity(
                    spec = spec,
                    mesh = sceneHolder.nodeMesh!!,
                    material = mat,
                )
                sceneHolder.agentEntities[spec.id] = entity
                content.addEntity(entity)

                attachments.entity(id = badgeId(spec.id))?.apply {
                    components[TransformComponent::class.java]?.setPosition(
                        Vector3(spec.position.x, spec.position.y + 0.24f, spec.position.z),
                    )
                    content.addEntity(this)
                }
            }
        },
        update = { _, _ ->
            // Apply active 360-degree panorama texture + IBL lighting dynamically.
            sceneHolder.applyEnvironmentPack(effectivePack)

            // Dynamically reposition beacons, totem, and left/right surround wings per custom layout.
            val appBeaconMat = sceneHolder.statusMaterial(appSummary.visualState)
            sceneHolder.leftBeacon?.let { beacon ->
                beacon.components[TransformComponent::class.java]?.setPosition(
                    Vector3(layoutPoses.leftBeacon.x, layoutPoses.leftBeacon.y, layoutPoses.leftBeacon.z),
                )
                SpatialEntityFactory.applyMaterial(beacon, appBeaconMat, visible = true)
            }
            sceneHolder.rightBeacon?.let { beacon ->
                beacon.components[TransformComponent::class.java]?.setPosition(
                    Vector3(layoutPoses.rightBeacon.x, layoutPoses.rightBeacon.y, layoutPoses.rightBeacon.z),
                )
                SpatialEntityFactory.applyMaterial(beacon, appBeaconMat, visible = true)
            }

            sceneHolder.topBannerEntity?.components?.get(TransformComponent::class.java)?.setPosition(
                Vector3(
                    layoutPoses.topBanner.position.x,
                    maxOf(2.44f, layoutPoses.topBanner.position.y),
                    layoutPoses.topBanner.position.z,
                ),
            )

            val showWings = state.customLayout.surroundWingsVisible
            val wingScale = if (showWings) Vector3(1f, 1f, 1f) else Vector3(0.001f, 0.001f, 0.001f)
            sceneHolder.leftWingEntity?.components?.get(TransformComponent::class.java)?.apply {
                setPosition(Vector3(layoutPoses.leftWing.position.x, layoutPoses.leftWing.position.y, layoutPoses.leftWing.position.z))
                setEulerAngles(EulerAngles(0f, layoutPoses.leftWing.yawDegrees, 0f))
                scaleVector = wingScale
            }
            sceneHolder.rightWingEntity?.components?.get(TransformComponent::class.java)?.apply {
                setPosition(Vector3(layoutPoses.rightWing.position.x, layoutPoses.rightWing.position.y, layoutPoses.rightWing.position.z))
                setEulerAngles(EulerAngles(0f, layoutPoses.rightWing.yawDegrees, 0f))
                scaleVector = wingScale
            }

            sceneHolder.totemEntity?.components?.get(TransformComponent::class.java)?.apply {
                setPosition(Vector3(layoutPoses.totem.x, layoutPoses.totem.y, layoutPoses.totem.z))
                val totemScale = when (appSummary.health) {
                    AppHealthState.ATTENTION_NEEDED, AppHealthState.INTERRUPTED -> 0.56f
                    AppHealthState.ACTIVE_WORK -> 0.50f
                    AppHealthState.NOMINAL -> 0.44f
                }
                scaleVector = Vector3(totemScale, totemScale, totemScale)
            }

            specs.forEach { spec ->
                val entity = sceneHolder.agentEntities[spec.id] ?: return@forEach
                SpatialEntityFactory.applyEntityVisualState(
                    entity = entity,
                    material = sceneHolder.statusMaterial(spec.visualState),
                    selected = spec.selected,
                )
            }
        },
        attachments = {
            AttachmentPanel(id = APP_STATUS_BANNER_ID) {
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
                )
            }

            AttachmentPanel(id = STAGE_WING_LEFT_ID) {
                LeftSurroundAgentWing(
                    state = state,
                    strings = strings,
                    onSelect = { id -> SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(id)) },
                    onApprove = { id ->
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

            AttachmentPanel(id = STAGE_WING_RIGHT_ID) {
                RightSurroundEnvironmentWing(
                    state = state,
                    activePack = effectivePack,
                    strings = strings,
                )
            }

            specs.forEach { spec ->
                val agent = state.agents.firstOrNull { it.id == spec.id }
                AttachmentPanel(id = badgeId(spec.id)) {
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
        },
    )
}

@Composable
private fun AppBackdropStatusPanel(
    summary: AppRuntimeSummary,
    activePack: EnvironmentPackSpec,
    layoutProfile: SpatialLayoutProfile,
    strings: WorkbenchStrings,
    onCycleEnvironment: () -> Unit,
    onCycleLayout: () -> Unit,
) {
    val healthTint = when (summary.health) {
        AppHealthState.NOMINAL -> Color(0xFF5B8FD1)
        AppHealthState.ACTIVE_WORK -> Color(0xFF23D19E)
        AppHealthState.ATTENTION_NEEDED -> Color(0xFFF5A629)
        AppHealthState.INTERRUPTED -> Color(0xFFEB4752)
    }
    Row(
        modifier = Modifier
            .size(width = 920.dp, height = 100.dp)
            .clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(true, Material.Regular)
            .background(healthTint.copy(alpha = 0.22f))
            .padding(horizontal = 22.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "${strings.appStatusLabel} · ${strings.healthLabel(summary.health)} · ${strings.environmentPackName(activePack)} · ${strings.layoutProfileName(layoutProfile)}",
                color = PicoTheme.colorScheme.labelPrimary,
                style = PicoTheme.typography.titleSmall,
            )
            Text(
                text = strings.appStatusMetrics(summary),
                color = PicoTheme.colorScheme.labelSecondary,
                style = PicoTheme.typography.labelMedium,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onCycleEnvironment) {
                Text(strings.nextEnvButton)
            }
            Button(onClick = onCycleLayout) {
                Text(strings.nextLayoutButton)
            }
        }
    }
}

@Composable
private fun LeftSurroundAgentWing(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    onSelect: (String) -> Unit,
    onApprove: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .size(width = 440.dp, height = 520.dp)
            .clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(true, Material.Regular)
            .background(Color(0xAA0F172A))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = strings.leftWingTitle,
            color = PicoTheme.colorScheme.labelPrimary,
            style = PicoTheme.typography.titleMedium,
        )
        state.agents.forEach { agent ->
            val accent = when (agent.status) {
                AgentSessionStatus.RUNNING -> Color(0xFF23D19E)
                AgentSessionStatus.AWAITING_APPROVAL -> Color(0xFFF5A629)
                AgentSessionStatus.COMPLETED -> Color(0xFF38BDF8)
                AgentSessionStatus.IDLE -> Color(0xFF5B8FD1)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${strings.agentName(agent)} · ${strings.agentStatusLabel(agent.status)}",
                    color = PicoTheme.colorScheme.labelPrimary,
                    style = PicoTheme.typography.titleSmall,
                )
                Text(
                    text = strings.agentSummary(agent),
                    color = PicoTheme.colorScheme.labelSecondary,
                    style = PicoTheme.typography.labelSmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSelect(agent.id) }) {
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
}

@Composable
private fun RightSurroundEnvironmentWing(
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
) {
    Column(
        modifier = Modifier
            .size(width = 460.dp, height = 520.dp)
            .clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(true, Material.Regular)
            .background(Color(0xAA0F172A))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = strings.rightWingTitle,
            color = PicoTheme.colorScheme.labelPrimary,
            style = PicoTheme.typography.titleMedium,
        )
        Text(
            text = "${strings.environmentPackName(activePack)} · ${strings.layoutProfileName(state.customLayout.profile)}",
            color = PicoTheme.colorScheme.labelSecondary,
            style = PicoTheme.typography.labelSmall,
        )

        // 360° Environment Pack Quick Switcher (compact labels fit cleanly in 2 columns)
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

        // Spatial Layout Profiles
        Text(
            text = strings.customLayoutHeading,
            color = PicoTheme.colorScheme.labelPrimary,
            style = PicoTheme.typography.labelLarge,
        )
        SpatialLayoutProfile.entries.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { profile ->
                    Button(
                        onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectLayoutProfile(profile)) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(strings.layoutProfileName(profile))
                    }
                }
            }
        }

        // Fine-tuning spread controls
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
    val accent = when (visualState) {
        SpatialVisualState.IDLE -> Color(0xFF5B8FD1)
        SpatialVisualState.RUNNING -> Color(0xFF23D19E)
        SpatialVisualState.ATTENTION -> Color(0xFFF5A629)
        SpatialVisualState.ERROR -> Color(0xFFEB4752)
    }
    Column(
        modifier = Modifier
            .size(width = 300.dp, height = 112.dp)
            .clip(RoundedCornerShape(20.dp))
            .backgroundMaterial(true, Material.Regular)
            .background(if (selected) accent.copy(alpha = 0.24f) else Color(0x99121722))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "$label · $statusText",
            color = PicoTheme.colorScheme.labelPrimary,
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

private data class PanoramaBundle(
    val skyTexture: TextureResource,
    val skyMaterial: UnlitMaterial,
    val iblTexture: TextureResource?,
) {
    fun close() {
        skyMaterial.close()
        skyTexture.close()
        iblTexture?.close()
    }
}

private class StageSceneResources {
    var nodeMesh: MeshResource? = null
    var beaconMesh: MeshResource? = null
    private var skySphereMesh: MeshResource? = null

    private val statusMaterials = mutableMapOf<SpatialVisualState, UnlitMaterial>()
    private val panoramaCache = mutableMapOf<String, PanoramaBundle>()
    private var appliedPackId: String? = null

    val agentEntities = mutableMapOf<String, Entity>()
    var skySphereEntity: Entity? = null
    var totemEntity: Entity? = null
    var leftBeacon: Entity? = null
    var rightBeacon: Entity? = null
    var topBannerEntity: Entity? = null
    var leftWingEntity: Entity? = null
    var rightWingEntity: Entity? = null

    fun ensureResources() {
        if (nodeMesh == null) {
            nodeMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.22f, 0.22f, 0.22f), "agent_node_cube")
                .also { it.toGlobal() }
        }
        if (beaconMesh == null) {
            beaconMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.22f, 0.22f, 0.22f), "studio_health_beacon")
                .also { it.toGlobal() }
        }
        if (skySphereMesh == null) {
            skySphereMesh = MeshResource.createSphere(18.0f).also { it.toGlobal() }
        }
        SpatialVisualState.entries.forEach { visualState ->
            if (visualState !in statusMaterials) {
                statusMaterials[visualState] = SpatialEntityFactory
                    .createUnlitMaterial(SpatialScenePalette.colorFor(visualState))
                    .also { it.toGlobal() }
            }
        }
    }

    fun createSkySphere(initialPack: EnvironmentPackSpec): Entity {
        val fallbackMat = statusMaterial(SpatialVisualState.IDLE)
        val sphere = ModelEntity(skySphereMesh!!, fallbackMat).apply {
            setName("panorama_360_skysphere")
            components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, 1.4f, 0f))
                // MeshResource.createSphere places its south pole along +Z; pitch +90 deg around X
                // puts the north sky pole at +Y (up) and keeps the 360° horizon completely level.
                setEulerAngles(EulerAngles(90f, 0f, 0f))
            }
        }
        skySphereEntity = sphere
        applyEnvironmentPack(initialPack)
        return sphere
    }

    fun applyEnvironmentPack(pack: EnvironmentPackSpec) {
        val sphere = skySphereEntity ?: return
        if (appliedPackId == pack.id) return
        appliedPackId = pack.id

        if (pack.sourceType == EnvironmentPackSourceType.PASSTHROUGH || pack.panoramaPath.isBlank()) {
            sphere.components[ModelComponent::class.java]?.isVisible = false
            sphere.components[StageEnvironmentLightingComponent::class.java] =
                StageEnvironmentLightingComponent(ImageBasedLightSource.None, 0f)
            return
        }

        val bundle = loadOrGetPanorama(pack)
            ?: loadOrGetPanorama(EnvironmentPackRegistry.defaultVirtualPack())
            ?: return

        SpatialEntityFactory.applyMaterial(sphere, bundle.skyMaterial, visible = true)
        val iblSource = bundle.iblTexture?.let { ImageBasedLightSource.Single(it) }
            ?: ImageBasedLightSource.None
        sphere.components[StageEnvironmentLightingComponent::class.java] =
            StageEnvironmentLightingComponent(iblSource, pack.iblIntensity)
    }

    private fun loadOrGetPanorama(pack: EnvironmentPackSpec): PanoramaBundle? {
        panoramaCache[pack.id]?.let { return it }
        val loadType = when (pack.sourceType) {
            EnvironmentPackSourceType.FILE_PANORAMA -> LoadType.FROM_STORAGE
            EnvironmentPackSourceType.ASSET_PANORAMA -> LoadType.FROM_ASSETS
            EnvironmentPackSourceType.PASSTHROUGH -> return null
        }
        return runCatching {
            val skyTex = TextureResource.load(path = pack.panoramaPath, loadType = loadType)
                .also { it.toGlobal() }
            val skyMat = UnlitMaterial.create().apply {
                setBaseColorTexture(skyTex)
                setCullingMode(MaterialCullingMode.FRONT)
                setApplyToneMapping(false)
            }.also { it.toGlobal() }
            val iblTex = runCatching {
                val iblOpt = ImageBasedLightingGenerationOption().apply {
                    sampleQuality = ImageBasedLightingSampleQuality.FAST
                    desiredCubemapFaceSize = 64L
                }
                TextureResource.load(path = pack.panoramaPath, loadType = loadType, option = iblOpt)
                    .also { it.toGlobal() }
            }.getOrNull()
            PanoramaBundle(skyTex, skyMat, iblTex).also { panoramaCache[pack.id] = it }
        }.getOrNull()
    }

    fun statusMaterial(visualState: SpatialVisualState): UnlitMaterial = statusMaterials.getValue(visualState)

    fun close() {
        agentEntities.clear()
        skySphereEntity = null
        totemEntity = null
        leftBeacon = null
        rightBeacon = null
        topBannerEntity = null
        leftWingEntity = null
        rightWingEntity = null
        appliedPackId = null
        panoramaCache.values.forEach { it.close() }
        panoramaCache.clear()
        nodeMesh?.close()
        nodeMesh = null
        beaconMesh?.close()
        beaconMesh = null
        skySphereMesh?.close()
        skySphereMesh = null
        statusMaterials.values.forEach { it.close() }
        statusMaterials.clear()
    }
}
