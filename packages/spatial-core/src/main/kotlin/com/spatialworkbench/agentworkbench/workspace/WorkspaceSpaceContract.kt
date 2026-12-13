package com.spatialworkbench.agentworkbench.workspace

import com.spatialworkbench.agentworkbench.i18n.AppLanguage
import com.spatialworkbench.agentworkbench.input.InputFocusRouterState
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.input.SurfaceInputReducer
import com.spatialworkbench.agentworkbench.input.SurfaceLoopbackState
import com.spatialworkbench.agentworkbench.spatialkit.MrAnchorCodec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import java.util.Locale

object WorkspaceContainerId {
    const val MAIN_PLANAR = "workbench_main_planar"
    const val AUX_LOG_PLANAR = "workbench_aux_log_planar"
    const val ASSET_PREVIEW_VOLUMETRIC = "workbench_asset_volumetric"
    const val IMMERSIVE_STAGE = "workbench_immersive_stage"
    const val CINEMA_PLAYER_PLANAR = "workbench_cinema_planar"
    const val VISUAL_DASHBOARD_PLANAR = "workbench_dashboard_planar"
    const val DEVTOOLS_CONSOLE_PLANAR = "workbench_devtools_planar"
}

enum class WorkspaceContainerForm {
    PLANAR,
    VOLUMETRIC,
    STAGE,
}

enum class StageImmersionMode {
    MIXED,
    PROGRESSIVE,
    FULL,
}

enum class AgentSessionStatus {
    IDLE,
    RUNNING,
    AWAITING_APPROVAL,
    COMPLETED,
}

/**
 * Pluggable spatial module registry kinds so work, streaming, entertainment, and debugging
 * surfaces share one uniform lifecycle and multi-instance contract.
 */
enum class SurfaceModuleKind(
    val containerId: String,
    val form: WorkspaceContainerForm,
    val supportsMultiInstance: Boolean,
) {
    AI_AGENT(WorkspaceContainerId.MAIN_PLANAR, WorkspaceContainerForm.PLANAR, false),
    STREAM_SURFACE(WorkspaceContainerId.AUX_LOG_PLANAR, WorkspaceContainerForm.PLANAR, true),
    VISUAL_DASHBOARD(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR, WorkspaceContainerForm.PLANAR, true),
    CINEMA_PLAYER(WorkspaceContainerId.CINEMA_PLAYER_PLANAR, WorkspaceContainerForm.PLANAR, false),
    SPATIAL_VOLUME(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC, WorkspaceContainerForm.VOLUMETRIC, false),
    DEVTOOLS_CONSOLE(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR, WorkspaceContainerForm.PLANAR, false),
}

enum class WorkspacePreset(
    val modulesToOpen: List<SurfaceModuleKind>,
    val stageMode: StageImmersionMode?,
    val preferredTheme: SpatialBackdropTheme,
) {
    CINEMA_AND_WATCH(
        modulesToOpen = listOf(SurfaceModuleKind.CINEMA_PLAYER, SurfaceModuleKind.VISUAL_DASHBOARD),
        stageMode = StageImmersionMode.FULL,
        preferredTheme = SpatialBackdropTheme.CINEMA_DARK,
    ),
    MULTI_SCREEN_DEV(
        modulesToOpen = listOf(
            SurfaceModuleKind.STREAM_SURFACE,
            SurfaceModuleKind.VISUAL_DASHBOARD,
            SurfaceModuleKind.DEVTOOLS_CONSOLE,
        ),
        stageMode = StageImmersionMode.FULL,
        preferredTheme = SpatialBackdropTheme.CYBER_OPS,
    ),
    MR_DESK_COMPANION(
        modulesToOpen = listOf(SurfaceModuleKind.SPATIAL_VOLUME, SurfaceModuleKind.VISUAL_DASHBOARD),
        stageMode = StageImmersionMode.MIXED,
        preferredTheme = SpatialBackdropTheme.MR_PASSTHROUGH,
    ),
    ALL_IN_ONE(
        modulesToOpen = listOf(
            SurfaceModuleKind.CINEMA_PLAYER,
            SurfaceModuleKind.STREAM_SURFACE,
            SurfaceModuleKind.VISUAL_DASHBOARD,
            SurfaceModuleKind.SPATIAL_VOLUME,
        ),
        stageMode = StageImmersionMode.FULL,
        preferredTheme = SpatialBackdropTheme.STUDIO_TWILIGHT,
    ),
}

enum class CinemaAspectRatio(val label: String, val ratio: Float) {
    WIDESCREEN_16_9("16:9", 16f / 9f),
    CINEMASCOPE_21_9("21:9", 21f / 9f),
}

data class CinemaPlaybackState(
    val isPlaying: Boolean = true,
    val volume: Float = 0.8f,
    val aspectRatio: CinemaAspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
    val theaterDimming: Boolean = true,
    val audioDuckingEnabled: Boolean = true,
    val positionMs: Long = 0L,
    val durationMs: Long = 6000L,
    val sourceUrl: String = "",
    val activeTitle: String = "Spatial Cinema Demo (H.264)",
) {
    fun effectiveVolume(attentionNeeded: Boolean): Float {
        val base = volume.coerceIn(0f, 1f)
        return if (audioDuckingEnabled && attentionNeeded) (base * 0.35f) else base
    }
}

data class CompanionConnectionState(
    val endpointUrl: String = "http://10.0.2.2:8765",
    val connected: Boolean = false,
    val hostSummary: String = "Offline (Loopback)",
    val lastRttMs: Long? = null,
    val framesReceived: Int = 0,
    val liveAgentBusSynced: Boolean = false,
    val remoteInputEnabled: Boolean = true,
    val lastError: String? = null,
)

data class DevToolsTelemetry(
    val fps: Int = 60,
    val heapUsedMb: Int = 0,
    val heapMaxMb: Int = 0,
    val injectedEvents: Int = 0,
)

data class MrAnchorState(
    val bindings: List<SpatialAnchorBinding> = MrAnchorCodec.defaultRoomBindings(),
    val hardwareTrackingAvailable: Boolean = false,
    val lastAnchorEvent: String = "Default desk/wall anchors loaded",
)

data class AgentSession(
    val id: String,
    val name: String,
    val role: String,
    val status: AgentSessionStatus,
    val summary: String,
)

data class WorkspaceState(
    val activeAgentId: String,
    val agents: List<AgentSession>,
    val openWindowIds: Set<String> = setOf(WorkspaceContainerId.MAIN_PLANAR),
    val activeStageMode: StageImmersionMode? = null,
    val backdropTheme: SpatialBackdropTheme = SpatialBackdropTheme.STUDIO_TWILIGHT,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val activePreset: WorkspacePreset? = null,
    val cinemaState: CinemaPlaybackState = CinemaPlaybackState(),
    val companionState: CompanionConnectionState = CompanionConnectionState(),
    val focusRouter: InputFocusRouterState = InputFocusRouterState(),
    val devTools: DevToolsTelemetry = DevToolsTelemetry(),
    val mrAnchors: MrAnchorState = MrAnchorState(),
    val dashboardWebUrl: String = "about:dashboard",
    val promptDraft: String = "",
    val conversationLog: List<String> = listOf(
        "[System] Planar workbench ready. Supports hand gesture, mouse, and virtual/hardware keyboard.",
    ),
    val virtualKeybarVisible: Boolean = true,
    val surfaceState: SurfaceLoopbackState = SurfaceLoopbackState.initial(),
    val lastEvent: String = "Shared Space (Planar) ready",
) {
    val isInImmersiveSpace: Boolean
        get() = activeStageMode != null

    val spaceModeLabel: String
        get() = when (activeStageMode) {
            null -> "Shared Space · Planar"
            StageImmersionMode.MIXED -> "Full Space · Stage (Mixed)"
            StageImmersionMode.PROGRESSIVE -> "Full Space · Stage (Progressive)"
            StageImmersionMode.FULL -> "Full Space · Stage (Full VR)"
        }

    val activeAgent: AgentSession
        get() = agents.firstOrNull { it.id == activeAgentId } ?: agents.first()

    companion object {
        fun initial(): WorkspaceState {
            val defaultAgents = listOf(
                AgentSession(
                    id = "architect",
                    name = "Architect",
                    role = "Spatial Architecture & Governance",
                    status = AgentSessionStatus.RUNNING,
                    summary = "Tracking Planar-first container topology and future Volumetric/Stage slots.",
                ),
                AgentSession(
                    id = "coder",
                    name = "Coder",
                    role = "PICO Spatial SDK Implementation",
                    status = AgentSessionStatus.AWAITING_APPROVAL,
                    summary = "Ready to run Gradle unit tests and assemble the debug APK.",
                ),
                AgentSession(
                    id = "asset-qa",
                    name = "Asset QA",
                    role = "VR/MR Asset & Spatial Preview",
                    status = AgentSessionStatus.IDLE,
                    summary = "Waiting for the first 3D / Spatial Editor asset bundle.",
                ),
            )
            return WorkspaceState(
                activeAgentId = defaultAgents.first().id,
                agents = defaultAgents,
            )
        }
    }
}

sealed interface WorkspaceAction {
    data class SelectAgent(val agentId: String) : WorkspaceAction
    data object ApproveActiveAgent : WorkspaceAction
    data class OpenAuxWindow(
        val containerId: String,
        val form: WorkspaceContainerForm,
    ) : WorkspaceAction
    data class CloseAuxWindow(val containerId: String) : WorkspaceAction
    data class EnterStage(val mode: StageImmersionMode) : WorkspaceAction
    data object ExitStage : WorkspaceAction
    data class SetBackdropTheme(val theme: SpatialBackdropTheme) : WorkspaceAction
    data object CycleBackdropTheme : WorkspaceAction
    data class SetLanguage(val language: AppLanguage) : WorkspaceAction
    data class CycleLanguage(val systemLanguage: String = Locale.getDefault().language) : WorkspaceAction
    data class ApplyPreset(val preset: WorkspacePreset) : WorkspaceAction
    data class UpdateCinemaState(val transform: (CinemaPlaybackState) -> CinemaPlaybackState) : WorkspaceAction
    data class SetInputFocusEndpoint(val endpoint: InputTargetEndpoint) : WorkspaceAction
    data class RecordInputRoute(
        val event: RemoteInputEvent,
        val endpoint: InputTargetEndpoint,
        val rttMs: Long? = null,
        val delivered: Boolean = true,
        val injected: Boolean = false,
    ) : WorkspaceAction
    data class UpdateCompanionState(val state: CompanionConnectionState) : WorkspaceAction
    data class SyncLiveAgents(val agents: List<AgentSession>, val logAppend: String? = null) : WorkspaceAction
    data class UpdateDevToolsTelemetry(val fps: Int, val heapUsedMb: Int, val heapMaxMb: Int) : WorkspaceAction
    data class UpdateDashboardWebUrl(val url: String) : WorkspaceAction
    data class UpsertMrAnchor(val binding: SpatialAnchorBinding) : WorkspaceAction
    data class RestoreMrAnchors(val bindings: List<SpatialAnchorBinding>, val hardwareAvailable: Boolean) : WorkspaceAction
    data class UpdatePromptDraft(val text: String) : WorkspaceAction
    data class SubmitPrompt(
        val modality: InputSourceModality = InputSourceModality.VIRTUAL_KEYBOARD,
    ) : WorkspaceAction
    data object ToggleVirtualKeybar : WorkspaceAction
    data class ToggleVirtualModifier(val modifier: KeyModifier) : WorkspaceAction
    data class SetPointerButton(val button: PointerButton) : WorkspaceAction
    data class DispatchSurfaceInput(val event: RemoteInputEvent) : WorkspaceAction
}

object WorkspaceReducer {
    private const val MAX_CONVERSATION_ITEMS = 16

    fun reduce(state: WorkspaceState, action: WorkspaceAction): WorkspaceState {
        return when (action) {
            is WorkspaceAction.SelectAgent -> {
                val target = state.agents.firstOrNull { it.id == action.agentId }
                    ?: return state.copy(lastEvent = "Ignored unknown agent: ${action.agentId}")
                state.copy(
                    activeAgentId = target.id,
                    lastEvent = "Focused agent: ${target.name}",
                )
            }

            WorkspaceAction.ApproveActiveAgent -> {
                val current = state.activeAgent
                if (current.status != AgentSessionStatus.AWAITING_APPROVAL) {
                    return state.copy(lastEvent = "${current.name} is not awaiting approval")
                }
                val updated = state.agents.map { agent ->
                    if (agent.id == current.id) {
                        agent.copy(
                            status = AgentSessionStatus.RUNNING,
                            summary = "Approved and running requested verification.",
                        )
                    } else {
                        agent
                    }
                }
                state.copy(
                    agents = updated,
                    conversationLog = appendLog(
                        state.conversationLog,
                        "[Approve] ${current.name} authorized to run.",
                    ),
                    lastEvent = "Approved action for ${current.name}",
                )
            }

            is WorkspaceAction.OpenAuxWindow -> {
                if (action.form == WorkspaceContainerForm.STAGE) {
                    return state.copy(lastEvent = "Stage requires EnterStage instead of OpenAuxWindow")
                }
                state.copy(
                    openWindowIds = state.openWindowIds + action.containerId,
                    lastEvent = "Opened ${action.form.name.lowercase()} container: ${action.containerId}",
                )
            }

            is WorkspaceAction.CloseAuxWindow -> {
                if (action.containerId == WorkspaceContainerId.MAIN_PLANAR) {
                    return state.copy(lastEvent = "Primary planar workbench window cannot be closed as auxiliary")
                }
                if (action.containerId !in state.openWindowIds) {
                    return state.copy(lastEvent = "Container already closed: ${action.containerId}")
                }
                state.copy(
                    openWindowIds = state.openWindowIds - action.containerId,
                    lastEvent = "Closed container: ${action.containerId}",
                )
            }

            is WorkspaceAction.EnterStage -> {
                state.copy(
                    activeStageMode = action.mode,
                    lastEvent = "Entered ${WorkspaceContainerId.IMMERSIVE_STAGE} (${action.mode.name})",
                )
            }

            WorkspaceAction.ExitStage -> {
                if (state.activeStageMode == null) {
                    return state.copy(lastEvent = "Already in Shared Space")
                }
                state.copy(
                    activeStageMode = null,
                    lastEvent = "Exited Stage; returned to Shared Space",
                )
            }

            is WorkspaceAction.SetBackdropTheme -> {
                state.copy(
                    backdropTheme = action.theme,
                    lastEvent = "Backdrop theme: ${action.theme.displayName}",
                )
            }

            WorkspaceAction.CycleBackdropTheme -> {
                val next = state.backdropTheme.nextVirtualTheme()
                state.copy(
                    backdropTheme = next,
                    lastEvent = "Backdrop theme: ${next.displayName}",
                )
            }

            is WorkspaceAction.SetLanguage -> {
                val resolved = action.language.resolve()
                state.copy(
                    language = action.language,
                    lastEvent = "Language: ${resolved.bcp47Tag}",
                )
            }

            is WorkspaceAction.CycleLanguage -> {
                val next = state.language.toggle(action.systemLanguage)
                val resolved = next.resolve(action.systemLanguage)
                state.copy(
                    language = next,
                    lastEvent = "Language: ${resolved.bcp47Tag}",
                )
            }

            is WorkspaceAction.ApplyPreset -> {
                val openIds = setOf(WorkspaceContainerId.MAIN_PLANAR) +
                    action.preset.modulesToOpen.map { it.containerId }
                state.copy(
                    activePreset = action.preset,
                    openWindowIds = openIds,
                    activeStageMode = action.preset.stageMode,
                    backdropTheme = action.preset.preferredTheme,
                    lastEvent = "Preset applied: ${action.preset.name}",
                )
            }

            is WorkspaceAction.UpdateCinemaState -> {
                val nextCinema = action.transform(state.cinemaState)
                state.copy(
                    cinemaState = nextCinema,
                    lastEvent = if (nextCinema.isPlaying) {
                        "Cinema playing (${nextCinema.aspectRatio.label})"
                    } else {
                        "Cinema paused"
                    },
                )
            }

            is WorkspaceAction.SetInputFocusEndpoint -> {
                state.copy(
                    focusRouter = state.focusRouter.copy(activeEndpoint = action.endpoint),
                    lastEvent = "Input focus: ${action.endpoint.name}",
                )
            }

            is WorkspaceAction.RecordInputRoute -> {
                val nextRouter = state.focusRouter.record(
                    event = action.event,
                    endpoint = action.endpoint,
                    rttMs = action.rttMs,
                    delivered = action.delivered,
                )
                val nextDevTools = if (action.injected) {
                    state.devTools.copy(injectedEvents = state.devTools.injectedEvents + 1)
                } else {
                    state.devTools
                }
                state.copy(
                    focusRouter = nextRouter,
                    devTools = nextDevTools,
                )
            }

            is WorkspaceAction.UpdateCompanionState -> {
                state.copy(
                    companionState = action.state,
                    focusRouter = if (action.state.connected && state.focusRouter.activeEndpoint == InputTargetEndpoint.LOOPBACK) {
                        state.focusRouter.copy(activeEndpoint = InputTargetEndpoint.REMOTE_PC)
                    } else if (!action.state.connected && state.focusRouter.activeEndpoint == InputTargetEndpoint.REMOTE_PC) {
                        state.focusRouter.copy(activeEndpoint = InputTargetEndpoint.LOOPBACK)
                    } else {
                        state.focusRouter
                    },
                    lastEvent = if (action.state.connected) {
                        "Companion connected (${action.state.hostSummary})"
                    } else {
                        "Companion offline"
                    },
                )
            }

            is WorkspaceAction.SyncLiveAgents -> {
                if (action.agents.isEmpty()) return state
                val activeStillPresent = action.agents.any { it.id == state.activeAgentId }
                val nextLog = if (!action.logAppend.isNullOrBlank()) {
                    appendLog(state.conversationLog, action.logAppend)
                } else {
                    state.conversationLog
                }
                state.copy(
                    agents = action.agents,
                    activeAgentId = if (activeStillPresent) state.activeAgentId else action.agents.first().id,
                    companionState = state.companionState.copy(liveAgentBusSynced = true),
                    conversationLog = nextLog,
                    lastEvent = "Live Agent Bus synced (${action.agents.size})",
                )
            }

            is WorkspaceAction.UpdateDevToolsTelemetry -> {
                state.copy(
                    devTools = state.devTools.copy(
                        fps = action.fps.coerceAtLeast(0),
                        heapUsedMb = action.heapUsedMb.coerceAtLeast(0),
                        heapMaxMb = action.heapMaxMb.coerceAtLeast(0),
                    ),
                )
            }

            is WorkspaceAction.UpdateDashboardWebUrl -> {
                val trimmed = action.url.trim()
                if (trimmed.isEmpty()) return state
                state.copy(
                    dashboardWebUrl = trimmed,
                    lastEvent = "Web panel: $trimmed",
                )
            }

            is WorkspaceAction.UpsertMrAnchor -> {
                val updated = state.mrAnchors.bindings.filterNot { it.objectId == action.binding.objectId } + action.binding
                state.copy(
                    mrAnchors = state.mrAnchors.copy(
                        bindings = updated,
                        lastAnchorEvent = "Anchored ${action.binding.objectId} -> ${action.binding.surfaceKind.name}",
                    ),
                    lastEvent = "MR anchor saved: ${action.binding.objectId}",
                )
            }

            is WorkspaceAction.RestoreMrAnchors -> {
                state.copy(
                    mrAnchors = state.mrAnchors.copy(
                        bindings = if (action.bindings.isNotEmpty()) action.bindings else state.mrAnchors.bindings,
                        hardwareTrackingAvailable = action.hardwareAvailable,
                        lastAnchorEvent = "Restored ${action.bindings.size} anchors",
                    ),
                )
            }

            is WorkspaceAction.UpdatePromptDraft -> {
                state.copy(promptDraft = action.text)
            }

            is WorkspaceAction.SubmitPrompt -> {
                val prompt = state.promptDraft.trim()
                if (prompt.isEmpty()) {
                    return state.copy(lastEvent = "Ignored empty prompt")
                }
                val current = state.activeAgent
                val updatedAgents = state.agents.map { agent ->
                    if (agent.id == current.id) {
                        agent.copy(
                            status = AgentSessionStatus.RUNNING,
                            summary = "Last command: $prompt",
                        )
                    } else {
                        agent
                    }
                }
                val entry = "[You -> ${current.name} | ${action.modality.name}] $prompt"
                state.copy(
                    agents = updatedAgents,
                    promptDraft = "",
                    conversationLog = appendLog(state.conversationLog, entry),
                    lastEvent = "Sent prompt to ${current.name}",
                )
            }

            WorkspaceAction.ToggleVirtualKeybar -> {
                val visible = !state.virtualKeybarVisible
                state.copy(
                    virtualKeybarVisible = visible,
                    lastEvent = if (visible) "Virtual keybar shown" else "Virtual keybar hidden",
                )
            }

            is WorkspaceAction.ToggleVirtualModifier -> {
                val currentMods = state.surfaceState.stickyModifiers
                val nextMods = if (action.modifier in currentMods) {
                    currentMods - action.modifier
                } else {
                    currentMods + action.modifier
                }
                state.copy(
                    surfaceState = state.surfaceState.copy(stickyModifiers = nextMods),
                    lastEvent = "Sticky modifiers: ${if (nextMods.isEmpty()) "none" else nextMods.joinToString("+")}",
                )
            }

            is WorkspaceAction.SetPointerButton -> {
                state.copy(
                    surfaceState = state.surfaceState.copy(activeButton = action.button),
                    lastEvent = "Pointer click mode: ${action.button.name}",
                )
            }

            is WorkspaceAction.DispatchSurfaceInput -> {
                val nextSurface = SurfaceInputReducer.reduce(state.surfaceState, action.event)
                val nextRouter = state.focusRouter.record(action.event, state.focusRouter.activeEndpoint)
                state.copy(
                    surfaceState = nextSurface,
                    focusRouter = nextRouter,
                    lastEvent = nextSurface.eventLog.lastOrNull() ?: state.lastEvent,
                )
            }
        }
    }

    private fun appendLog(log: List<String>, entry: String): List<String> {
        val next = log + entry
        return if (next.size > MAX_CONVERSATION_ITEMS) next.takeLast(MAX_CONVERSATION_ITEMS) else next
    }
}
