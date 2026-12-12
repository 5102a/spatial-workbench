package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class SpatialVisualState {
    IDLE,
    RUNNING,
    ATTENTION,
    ERROR,
}

enum class SpatialBackdropTheme {
    MR_PASSTHROUGH,
    STUDIO_TWILIGHT,
    COMMAND_DARK,
}

enum class MrSurfaceKind {
    DESK_HORIZONTAL,
    WALL_VERTICAL,
    WORLD_FREE,
}

data class SpatialColorRgba(
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float = 1f,
)

data class SpatialVec3(
    val x: Float,
    val y: Float,
    val z: Float,
)

data class SpatialAnchorBinding(
    val objectId: String,
    val anchorId: String,
    val surfaceKind: MrSurfaceKind,
)

data class SpatialObjectSpec(
    val id: String,
    val entityName: String,
    val label: String,
    val statusText: String,
    val visualState: SpatialVisualState,
    val position: SpatialVec3,
    val sizeMeters: SpatialVec3,
    val selected: Boolean,
)

object SpatialScenePalette {
    val IDLE_COLOR = SpatialColorRgba(0.36f, 0.56f, 0.82f, 1f)
    val RUNNING_COLOR = SpatialColorRgba(0.14f, 0.82f, 0.62f, 1f)
    val ATTENTION_COLOR = SpatialColorRgba(0.96f, 0.65f, 0.16f, 1f)
    val ERROR_COLOR = SpatialColorRgba(0.92f, 0.28f, 0.32f, 1f)

    fun colorFor(state: SpatialVisualState): SpatialColorRgba = when (state) {
        SpatialVisualState.IDLE -> IDLE_COLOR
        SpatialVisualState.RUNNING -> RUNNING_COLOR
        SpatialVisualState.ATTENTION -> ATTENTION_COLOR
        SpatialVisualState.ERROR -> ERROR_COLOR
    }

    fun scaleFor(selected: Boolean): Float = if (selected) 1.18f else 1.0f

    fun backdropFor(stageMode: StageImmersionMode?): SpatialBackdropTheme = when (stageMode) {
        StageImmersionMode.FULL -> SpatialBackdropTheme.STUDIO_TWILIGHT
        StageImmersionMode.PROGRESSIVE -> SpatialBackdropTheme.COMMAND_DARK
        StageImmersionMode.MIXED, null -> SpatialBackdropTheme.MR_PASSTHROUGH
    }
}

object SpatialSceneLayout {
    const val ENTITY_NAME_PREFIX = "agent_node_"

    fun entityNameFor(agentId: String): String = "$ENTITY_NAME_PREFIX$agentId"

    fun agentIdFromEntityName(entityName: String): String? {
        if (!entityName.startsWith(ENTITY_NAME_PREFIX)) {
            return null
        }
        val suffix = entityName.removePrefix(ENTITY_NAME_PREFIX)
        return suffix.ifEmpty { null }
    }

    fun visualStateFor(status: AgentSessionStatus): SpatialVisualState = when (status) {
        AgentSessionStatus.IDLE -> SpatialVisualState.IDLE
        AgentSessionStatus.RUNNING -> SpatialVisualState.RUNNING
        AgentSessionStatus.AWAITING_APPROVAL -> SpatialVisualState.ATTENTION
        AgentSessionStatus.COMPLETED -> SpatialVisualState.IDLE
    }

    /**
     * Arranges N stateful 3D objects around the primary planar workspace so they frame
     * the user's workspace cleanly (left flank, upper beacon, right flank for 3 items).
     */
    fun arrangeWorkbenchNodes(
        agents: List<AgentSession>,
        activeAgentId: String,
        radiusMeters: Float = 1.55f,
        baseYMeters: Float = 1.48f,
        arcSpanDegrees: Float = 76f,
    ): List<SpatialObjectSpec> {
        if (agents.isEmpty()) {
            return emptyList()
        }
        val count = agents.size
        val defaultSize = SpatialVec3(0.22f, 0.22f, 0.22f)
        return agents.mapIndexed { index, agent ->
            val position = if (count == 3) {
                when (index) {
                    0 -> SpatialVec3(-1.02f, 1.46f, -1.38f)
                    1 -> SpatialVec3(0.0f, 2.08f, -1.48f)
                    else -> SpatialVec3(1.02f, 1.46f, -1.38f)
                }
            } else {
                val fraction = if (count == 1) 0.5f else index.toFloat() / (count - 1).toFloat()
                val angleDeg = -arcSpanDegrees / 2f + fraction * arcSpanDegrees
                val rad = angleDeg * PI / 180.0
                val x = (sin(rad) * radiusMeters).toFloat()
                val z = -(cos(rad) * radiusMeters).toFloat()
                SpatialVec3(x, baseYMeters, z)
            }
            SpatialObjectSpec(
                id = agent.id,
                entityName = entityNameFor(agent.id),
                label = agent.name,
                statusText = agent.status.name,
                visualState = visualStateFor(agent.status),
                position = position,
                sizeMeters = defaultSize,
                selected = agent.id == activeAgentId,
            )
        }
    }
}
