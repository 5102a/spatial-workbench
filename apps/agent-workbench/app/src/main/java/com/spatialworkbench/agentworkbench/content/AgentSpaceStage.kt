package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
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
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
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
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEntityFactory
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialScenePalette
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import kotlinx.coroutines.launch

private const val APP_STATUS_BANNER_ID = "app_status_banner"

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
    val activeTheme = appSummary.theme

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
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme)
                    }
                }
            },
        initial = { content, attachments ->
            sceneHolder.ensureResources()
            val backdrop = sceneHolder.createBackdrop(activeTheme, appSummary.visualState)
            content.addEntity(backdrop)

            // Interactive USDZ 3D model prop placed as a stateful workbench totem.
            runCatching {
                Entity.loadSuspend(uriString = "asset://box.usdz")
            }.getOrNull()?.apply {
                setName(SpatialSceneLayout.PROP_THEME_TOTEM)
                components[TransformComponent::class.java]?.apply {
                    setPosition(Vector3(-1.32f, 0.92f, -1.42f))
                    setEulerAngles(EulerAngles(20f, 35f, 0f))
                    scaleVector = Vector3(0.45f, 0.45f, 0.45f)
                }
                SpatialEntityFactory.attachInteractiveBox(this, Vector3(0.24f, 0.24f, 0.24f))
                sceneHolder.totemEntity = this
                content.addEntity(this)
            }

            // Overhead app-state telemetry & theme control panel in the background.
            attachments.entity(id = APP_STATUS_BANNER_ID)?.apply {
                components[TransformComponent::class.java]?.setPosition(
                    Vector3(0f, 2.46f, -1.68f),
                )
                content.addEntity(this)
            }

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
            val showVirtualRoom = activeTheme != SpatialBackdropTheme.MR_PASSTHROUGH
            val themeMats = sceneHolder.themeMaterials(activeTheme)
            val appBeaconMat = sceneHolder.statusMaterial(appSummary.visualState)

            sceneHolder.backWall?.let { SpatialEntityFactory.applyMaterial(it, themeMats.wall, showVirtualRoom) }
            sceneHolder.floorDeck?.let { SpatialEntityFactory.applyMaterial(it, themeMats.floor, showVirtualRoom) }
            sceneHolder.horizonTrim?.let { SpatialEntityFactory.applyMaterial(it, themeMats.trim, showVirtualRoom) }
            sceneHolder.leftPillar?.let { SpatialEntityFactory.applyMaterial(it, themeMats.pillar, showVirtualRoom) }
            sceneHolder.rightPillar?.let { SpatialEntityFactory.applyMaterial(it, themeMats.pillar, showVirtualRoom) }

            // App-state beacon caps remain visible in BOTH MR and VR so app health is always ambient.
            sceneHolder.leftBeacon?.let { SpatialEntityFactory.applyMaterial(it, appBeaconMat, visible = true) }
            sceneHolder.rightBeacon?.let { SpatialEntityFactory.applyMaterial(it, appBeaconMat, visible = true) }

            // Reactive USDZ 3D totem orientation/scale tracks live AppHealthState.
            sceneHolder.totemEntity?.components?.get(TransformComponent::class.java)?.apply {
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
                    strings = strings,
                    onCycleTheme = {
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleBackdropTheme)
                    },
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
    strings: WorkbenchStrings,
    onCycleTheme: () -> Unit,
) {
    val healthTint = when (summary.health) {
        AppHealthState.NOMINAL -> Color(0xFF5B8FD1)
        AppHealthState.ACTIVE_WORK -> Color(0xFF23D19E)
        AppHealthState.ATTENTION_NEEDED -> Color(0xFFF5A629)
        AppHealthState.INTERRUPTED -> Color(0xFFEB4752)
    }
    Row(
        modifier = Modifier
            .size(width = 760.dp, height = 96.dp)
            .clip(RoundedCornerShape(24.dp))
            .backgroundMaterial(true, Material.Regular)
            .background(healthTint.copy(alpha = 0.22f))
            .padding(horizontal = 22.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = strings.appStatusTitle(summary),
                color = PicoTheme.colorScheme.labelPrimary,
                style = PicoTheme.typography.titleSmall,
            )
            Text(
                text = strings.appStatusMetrics(summary),
                color = PicoTheme.colorScheme.labelSecondary,
                style = PicoTheme.typography.labelMedium,
            )
        }
        Button(onClick = onCycleTheme) {
            Text(strings.nextThemeButton)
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

private data class ThemeMaterialSet(
    val wall: UnlitMaterial,
    val floor: UnlitMaterial,
    val pillar: UnlitMaterial,
    val trim: UnlitMaterial,
) {
    fun close() {
        wall.close()
        floor.close()
        pillar.close()
        trim.close()
    }
}

private class StageSceneResources {
    var nodeMesh: MeshResource? = null
    private var wallMesh: MeshResource? = null
    private var floorMesh: MeshResource? = null
    private var pillarMesh: MeshResource? = null
    private var trimMesh: MeshResource? = null
    private var beaconMesh: MeshResource? = null

    private val statusMaterials = mutableMapOf<SpatialVisualState, UnlitMaterial>()
    private val themeMaterialMap = mutableMapOf<SpatialBackdropTheme, ThemeMaterialSet>()

    val agentEntities = mutableMapOf<String, Entity>()
    var totemEntity: Entity? = null
    var backWall: Entity? = null
    var floorDeck: Entity? = null
    var horizonTrim: Entity? = null
    var leftPillar: Entity? = null
    var rightPillar: Entity? = null
    var leftBeacon: Entity? = null
    var rightBeacon: Entity? = null

    fun ensureResources() {
        if (nodeMesh == null) {
            nodeMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.22f, 0.22f, 0.22f), "agent_node_cube")
                .also { it.toGlobal() }
        }
        if (wallMesh == null) {
            wallMesh = SpatialEntityFactory.createBoxMesh(Vector3(7.4f, 4.2f, 0.08f), "studio_back_wall")
                .also { it.toGlobal() }
        }
        if (floorMesh == null) {
            floorMesh = SpatialEntityFactory.createBoxMesh(Vector3(7.4f, 0.04f, 4.8f), "studio_floor_deck")
                .also { it.toGlobal() }
        }
        if (pillarMesh == null) {
            pillarMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.16f, 2.3f, 0.16f), "studio_pillar")
                .also { it.toGlobal() }
        }
        if (trimMesh == null) {
            trimMesh = SpatialEntityFactory.createBoxMesh(Vector3(6.8f, 0.09f, 0.10f), "studio_horizon_trim")
                .also { it.toGlobal() }
        }
        if (beaconMesh == null) {
            beaconMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.22f, 0.22f, 0.22f), "studio_health_beacon")
                .also { it.toGlobal() }
        }
        SpatialVisualState.entries.forEach { visualState ->
            if (visualState !in statusMaterials) {
                statusMaterials[visualState] = SpatialEntityFactory
                    .createUnlitMaterial(SpatialScenePalette.colorFor(visualState))
                    .also { it.toGlobal() }
            }
        }
        SpatialBackdropTheme.entries.forEach { theme ->
            if (theme !in themeMaterialMap) {
                val colors = SpatialScenePalette.themeColors(theme)
                themeMaterialMap[theme] = ThemeMaterialSet(
                    wall = SpatialEntityFactory.createUnlitMaterial(colors.wall).also { it.toGlobal() },
                    floor = SpatialEntityFactory.createUnlitMaterial(colors.floor).also { it.toGlobal() },
                    pillar = SpatialEntityFactory.createUnlitMaterial(colors.pillar).also { it.toGlobal() },
                    trim = SpatialEntityFactory.createUnlitMaterial(colors.trim).also { it.toGlobal() },
                )
            }
        }
    }

    fun createBackdrop(
        theme: SpatialBackdropTheme,
        appVisualState: SpatialVisualState,
    ): Entity {
        val themeMats = themeMaterials(theme)
        val root = SpatialEntityFactory.createThemedStudioBackdrop(
            wallMesh = wallMesh!!,
            floorMesh = floorMesh!!,
            pillarMesh = pillarMesh!!,
            trimMesh = trimMesh!!,
            beaconMesh = beaconMesh!!,
            wallMaterial = themeMats.wall,
            floorMaterial = themeMats.floor,
            pillarMaterial = themeMats.pillar,
            trimMaterial = themeMats.trim,
            beaconMaterial = statusMaterial(appVisualState),
        )
        backWall = root.findEntity("backdrop_back_wall")
        floorDeck = root.findEntity("backdrop_floor_deck")
        horizonTrim = root.findEntity("backdrop_horizon_trim")
        leftPillar = root.findEntity("backdrop_left_pillar")
        rightPillar = root.findEntity("backdrop_right_pillar")
        leftBeacon = root.findEntity("backdrop_left_beacon")
        rightBeacon = root.findEntity("backdrop_right_beacon")
        return root
    }

    fun statusMaterial(visualState: SpatialVisualState): UnlitMaterial {
        return statusMaterials.getValue(visualState)
    }

    fun themeMaterials(theme: SpatialBackdropTheme): ThemeMaterialSet {
        return themeMaterialMap.getValue(theme)
    }

    fun close() {
        agentEntities.clear()
        totemEntity = null
        backWall = null
        floorDeck = null
        horizonTrim = null
        leftPillar = null
        rightPillar = null
        leftBeacon = null
        rightBeacon = null
        nodeMesh?.close()
        nodeMesh = null
        wallMesh?.close()
        wallMesh = null
        floorMesh?.close()
        floorMesh = null
        pillarMesh?.close()
        pillarMesh = null
        trimMesh?.close()
        trimMesh = null
        beaconMesh?.close()
        beaconMesh = null
        statusMaterials.values.forEach { it.close() }
        statusMaterials.clear()
        themeMaterialMap.values.forEach { it.close() }
        themeMaterialMap.clear()
    }
}
