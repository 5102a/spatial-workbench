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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorRgba
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEntityFactory
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialScenePalette
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVisualState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction

@Composable
fun AgentSpaceStage() {
    val context = LocalContext.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val specs = remember(state.agents, state.activeAgentId) {
        SpatialSceneLayout.arrangeWorkbenchNodes(state.agents, state.activeAgentId)
    }
    val backdropTheme = SpatialScenePalette.backdropFor(state.activeStageMode)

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
                    }
                }
            },
        initial = { content, attachments ->
            sceneHolder.ensureResources()
            val backdrop = sceneHolder.createBackdrop()
            content.addEntity(backdrop)

            specs.forEach { spec ->
                val mat = sceneHolder.materialFor(spec.visualState)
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
            val showVirtualBackdrop = backdropTheme != SpatialBackdropTheme.MR_PASSTHROUGH
            sceneHolder.backdropEntities.forEach { child ->
                child.components[ModelComponent::class.java]?.isVisible = showVirtualBackdrop
            }
            specs.forEach { spec ->
                val entity = sceneHolder.agentEntities[spec.id] ?: return@forEach
                SpatialEntityFactory.applyEntityVisualState(
                    entity = entity,
                    material = sceneHolder.materialFor(spec.visualState),
                    selected = spec.selected,
                )
            }
        },
        attachments = {
            specs.forEach { spec ->
                val agent = state.agents.firstOrNull { it.id == spec.id }
                AttachmentPanel(id = badgeId(spec.id)) {
                    SpatialStatusPill(
                        label = spec.label,
                        statusText = spec.statusText,
                        visualState = spec.visualState,
                        selected = spec.selected,
                        awaitingApproval = agent?.status == AgentSessionStatus.AWAITING_APPROVAL,
                        onFocus = {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(spec.id))
                        },
                        onApprove = {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(spec.id))
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun SpatialStatusPill(
    label: String,
    statusText: String,
    visualState: SpatialVisualState,
    selected: Boolean,
    awaitingApproval: Boolean,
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "$label · $statusText",
                color = PicoTheme.colorScheme.labelPrimary,
                style = PicoTheme.typography.titleSmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onFocus) {
                Text(if (selected) "Focused" else "Focus")
            }
            if (awaitingApproval) {
                Button(onClick = onApprove) {
                    Text("Approve")
                }
            }
        }
    }
}

private fun badgeId(agentId: String): String = "agent_badge_$agentId"

private class StageSceneResources {
    var nodeMesh: MeshResource? = null
    private var wallMesh: MeshResource? = null
    private var floorMesh: MeshResource? = null
    private var pillarMesh: MeshResource? = null

    private val materials = mutableMapOf<SpatialVisualState, UnlitMaterial>()
    private var wallMaterial: UnlitMaterial? = null
    private var floorMaterial: UnlitMaterial? = null
    private var accentMaterial: UnlitMaterial? = null

    val agentEntities = mutableMapOf<String, Entity>()
    val backdropEntities = mutableListOf<Entity>()

    fun ensureResources() {
        if (nodeMesh == null) {
            nodeMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.22f, 0.22f, 0.22f), "agent_node_cube")
                .also { it.toGlobal() }
        }
        if (wallMesh == null) {
            wallMesh = SpatialEntityFactory.createBoxMesh(Vector3(6.2f, 3.6f, 0.08f), "studio_back_wall")
                .also { it.toGlobal() }
        }
        if (floorMesh == null) {
            floorMesh = SpatialEntityFactory.createBoxMesh(Vector3(6.2f, 0.04f, 4.4f), "studio_floor_deck")
                .also { it.toGlobal() }
        }
        if (pillarMesh == null) {
            pillarMesh = SpatialEntityFactory.createBoxMesh(Vector3(0.14f, 2.8f, 0.14f), "studio_pillar")
                .also { it.toGlobal() }
        }
        SpatialVisualState.entries.forEach { visualState ->
            if (visualState !in materials) {
                materials[visualState] = SpatialEntityFactory
                    .createUnlitMaterial(SpatialScenePalette.colorFor(visualState))
                    .also { it.toGlobal() }
            }
        }
        if (wallMaterial == null) {
            wallMaterial = SpatialEntityFactory
                .createUnlitMaterial(SpatialColorRgba(0.08f, 0.11f, 0.17f, 1f))
                .also { it.toGlobal() }
        }
        if (floorMaterial == null) {
            floorMaterial = SpatialEntityFactory
                .createUnlitMaterial(SpatialColorRgba(0.06f, 0.08f, 0.13f, 1f))
                .also { it.toGlobal() }
        }
        if (accentMaterial == null) {
            accentMaterial = SpatialEntityFactory
                .createUnlitMaterial(SpatialColorRgba(0.16f, 0.24f, 0.38f, 1f))
                .also { it.toGlobal() }
        }
    }

    fun createBackdrop(): Entity {
        val root = SpatialEntityFactory.createStudioBackdrop(
            wallMesh = wallMesh!!,
            floorMesh = floorMesh!!,
            pillarMesh = pillarMesh!!,
            wallMaterial = wallMaterial!!,
            floorMaterial = floorMaterial!!,
            accentMaterial = accentMaterial!!,
        )
        backdropEntities.clear()
        listOf(
            "backdrop_back_wall",
            "backdrop_floor_deck",
            "backdrop_left_pillar",
            "backdrop_right_pillar",
        ).forEach { name ->
            root.findEntity(name)?.let { backdropEntities.add(it) }
        }
        return root
    }

    fun materialFor(visualState: SpatialVisualState): UnlitMaterial {
        return materials.getValue(visualState)
    }

    fun close() {
        agentEntities.clear()
        backdropEntities.clear()
        nodeMesh?.close()
        nodeMesh = null
        wallMesh?.close()
        wallMesh = null
        floorMesh?.close()
        floorMesh = null
        pillarMesh?.close()
        pillarMesh = null
        materials.values.forEach { it.close() }
        materials.clear()
        wallMaterial?.close()
        wallMaterial = null
        floorMaterial?.close()
        floorMaterial = null
        accentMaterial?.close()
        accentMaterial = null
    }
}
