package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class SpatialVisualState {
    IDLE,
    RUNNING,
    ATTENTION,
    ERROR,
}

enum class AppHealthState {
    NOMINAL,
    ACTIVE_WORK,
    ATTENTION_NEEDED,
    INTERRUPTED,
}

enum class SpatialBackdropTheme(val displayName: String) {
    MR_PASSTHROUGH("MR Room"),
    STUDIO_TWILIGHT("Twilight Studio"),
    CYBER_OPS("Cyber Ops"),
    WARM_ATELIER("Warm Atelier");

    fun nextVirtualTheme(): SpatialBackdropTheme = when (this) {
        MR_PASSTHROUGH, WARM_ATELIER -> STUDIO_TWILIGHT
        STUDIO_TWILIGHT -> CYBER_OPS
        CYBER_OPS -> WARM_ATELIER
    }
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

data class SpatialThemeColors(
    val wall: SpatialColorRgba,
    val floor: SpatialColorRgba,
    val pillar: SpatialColorRgba,
    val trim: SpatialColorRgba,
)

data class AppRuntimeSummary(
    val health: AppHealthState,
    val visualState: SpatialVisualState,
    val runningAgents: Int,
    val pendingApprovals: Int,
    val openContainers: Int,
    val remoteHits: Int,
    val theme: SpatialBackdropTheme,
) {
    companion object {
        fun from(state: WorkspaceState): AppRuntimeSummary {
            val running = state.agents.count { it.status == AgentSessionStatus.RUNNING }
            val pending = state.agents.count { it.status == AgentSessionStatus.AWAITING_APPROVAL }
            val interrupted = state.surfaceState.committedLines.lastOrNull()?.startsWith("^C") == true
            val health = when {
                interrupted -> AppHealthState.INTERRUPTED
                pending > 0 -> AppHealthState.ATTENTION_NEEDED
                running > 0 -> AppHealthState.ACTIVE_WORK
                else -> AppHealthState.NOMINAL
            }
            val visual = when (health) {
                AppHealthState.NOMINAL -> SpatialVisualState.IDLE
                AppHealthState.ACTIVE_WORK -> SpatialVisualState.RUNNING
                AppHealthState.ATTENTION_NEEDED -> SpatialVisualState.ATTENTION
                AppHealthState.INTERRUPTED -> SpatialVisualState.ERROR
            }
            val effectiveTheme = if (state.activeStageMode == StageImmersionMode.MIXED || state.activeStageMode == null) {
                SpatialBackdropTheme.MR_PASSTHROUGH
            } else {
                state.backdropTheme
            }
            return AppRuntimeSummary(
                health = health,
                visualState = visual,
                runningAgents = running,
                pendingApprovals = pending,
                openContainers = state.openWindowIds.size + if (state.isInImmersiveSpace) 1 else 0,
                remoteHits = state.surfaceState.hitCount,
                theme = effectiveTheme,
            )
        }
    }
}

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

    fun themeColors(theme: SpatialBackdropTheme): SpatialThemeColors = when (theme) {
        SpatialBackdropTheme.STUDIO_TWILIGHT, SpatialBackdropTheme.MR_PASSTHROUGH -> SpatialThemeColors(
            wall = SpatialColorRgba(0.08f, 0.11f, 0.17f, 1f),
            floor = SpatialColorRgba(0.05f, 0.08f, 0.13f, 1f),
            pillar = SpatialColorRgba(0.16f, 0.24f, 0.38f, 1f),
            trim = SpatialColorRgba(0.24f, 0.36f, 0.54f, 1f),
        )

        SpatialBackdropTheme.CYBER_OPS -> SpatialThemeColors(
            wall = SpatialColorRgba(0.04f, 0.05f, 0.12f, 1f),
            floor = SpatialColorRgba(0.03f, 0.04f, 0.09f, 1f),
            pillar = SpatialColorRgba(0.22f, 0.12f, 0.42f, 1f),
            trim = SpatialColorRgba(0.12f, 0.72f, 0.88f, 1f),
        )

        SpatialBackdropTheme.WARM_ATELIER -> SpatialThemeColors(
            wall = SpatialColorRgba(0.20f, 0.16f, 0.13f, 1f),
            floor = SpatialColorRgba(0.14f, 0.10f, 0.08f, 1f),
            pillar = SpatialColorRgba(0.36f, 0.27f, 0.20f, 1f),
            trim = SpatialColorRgba(0.76f, 0.56f, 0.32f, 1f),
        )
    }

    fun backdropFor(
        stageMode: StageImmersionMode?,
        preferredTheme: SpatialBackdropTheme = SpatialBackdropTheme.STUDIO_TWILIGHT,
    ): SpatialBackdropTheme = when (stageMode) {
        StageImmersionMode.FULL, StageImmersionMode.PROGRESSIVE ->
            if (preferredTheme == SpatialBackdropTheme.MR_PASSTHROUGH) {
                SpatialBackdropTheme.STUDIO_TWILIGHT
            } else {
                preferredTheme
            }
        StageImmersionMode.MIXED, null -> SpatialBackdropTheme.MR_PASSTHROUGH
    }
}

object SpatialSceneLayout {
    const val ENTITY_NAME_PREFIX = "agent_node_"
    const val PROP_THEME_TOTEM = "prop_theme_totem"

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
                    1 -> SpatialVec3(0.0f, 2.02f, -1.48f)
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
