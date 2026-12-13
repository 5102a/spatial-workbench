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
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutConfig
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.MrAnchorCodec
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import java.util.Locale

object WorkspaceContainerId {
    const val MAIN_PLANAR = "workbench_main_planar"
    const val AUX_LOG_PLANAR = "workbench_aux_log_planar"
    const val ASSET_PREVIEW_VOLUMETRIC = "workbench_asset_volumetric"
    const val IMMERSIVE_STAGE = "workbench_immersive_stage"
    const val MR_MIXED_STAGE = "workbench_mr_mixed_stage"
    const val CINEMA_PLAYER_PLANAR = "workbench_cinema_planar"
    const val VISUAL_DASHBOARD_PLANAR = "workbench_dashboard_planar"
    const val DEVTOOLS_CONSOLE_PLANAR = "workbench_devtools_planar"
    const val LEFT_WING_WINDOW = "workbench_left_wing_planar"
    const val RIGHT_WING_WINDOW = "workbench_right_wing_planar"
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

enum class StreamControlMode {
    EYE_GAZE_PINCH,
    HAND_LASER_PRECISION;

    fun toggle(): StreamControlMode = when (this) {
        EYE_GAZE_PINCH -> HAND_LASER_PRECISION
        HAND_LASER_PRECISION -> EYE_GAZE_PINCH
    }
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
    val environmentPackId: String,
    val layoutProfile: SpatialLayoutProfile,
) {
    CINEMA_AND_WATCH(
        modulesToOpen = listOf(SurfaceModuleKind.CINEMA_PLAYER, SurfaceModuleKind.VISUAL_DASHBOARD),
        stageMode = StageImmersionMode.FULL,
        preferredTheme = SpatialBackdropTheme.CINEMA_DARK,
        environmentPackId = EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA,
        layoutProfile = SpatialLayoutProfile.CINEMA_FOCUS,
    ),
    MULTI_SCREEN_DEV(
        modulesToOpen = listOf(
            SurfaceModuleKind.STREAM_SURFACE,
            SurfaceModuleKind.VISUAL_DASHBOARD,
            SurfaceModuleKind.DEVTOOLS_CONSOLE,
        ),
        stageMode = StageImmersionMode.FULL,
        preferredTheme = SpatialBackdropTheme.CYBER_OPS,
        environmentPackId = EnvironmentPackRegistry.ID_CYBER_METROPOLIS,
        layoutProfile = SpatialLayoutProfile.WIDE_TRIPTYCH,
    ),
    MR_DESK_COMPANION(
        modulesToOpen = listOf(SurfaceModuleKind.SPATIAL_VOLUME, SurfaceModuleKind.VISUAL_DASHBOARD),
        stageMode = StageImmersionMode.MIXED,
        preferredTheme = SpatialBackdropTheme.MR_PASSTHROUGH,
        environmentPackId = EnvironmentPackRegistry.ID_MR_PASSTHROUGH,
        layoutProfile = SpatialLayoutProfile.COMPACT_DESK,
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
        environmentPackId = EnvironmentPackRegistry.ID_AURORA_ALPINE,
        layoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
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
    val environmentPacks: List<EnvironmentPackSpec> = EnvironmentPackRegistry.builtInPacks,
    val activeEnvironmentPackId: String = EnvironmentPackRegistry.ID_AURORA_ALPINE,
    val customLayout: CustomLayoutConfig = CustomLayoutConfig(),
    val activeWindowTopology: WorkspaceWindowTopology = WorkspaceWindowTopology.SOLO_COCKPIT,
    val centerDeckModule: CenterDeckModule = CenterDeckModule.AGENT_WORKBENCH,
    val expandedTopDeck: Boolean = false,
    val wingCurveDegreesOverride: Float? = null,
    val wingWidthDpOverride: Int? = null,
    val streamMouseModeEnabled: Boolean = true,
    val eyeGazeCursorEnabled: Boolean = true,
    val streamControlMode: StreamControlMode = StreamControlMode.EYE_GAZE_PINCH,
    val longPinchRightClickEnabled: Boolean = true,
    val hybridOverlayMode: Boolean = false,
    val uiThemeOverride: SpatialUiThemeId? = null,
    val leftWingModule: WingSlotModule = WingSlotModule.AGENT_QUEUE,
    val rightWingModule: WingSlotModule = WingSlotModule.ENVIRONMENT_CONTROLS,
    val leftWingVisible: Boolean = true,
    val rightWingVisible: Boolean = true,
    val activeDirection: SceneDirectionPreset? = SceneDirectionPreset.SCHEME_A_ALPINE_GLASS,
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

    val activeEnvironmentPack: EnvironmentPackSpec
        get() = EnvironmentPackRegistry.findById(activeEnvironmentPackId, environmentPacks)

    val effectiveWingCurveDegrees: Float
        get() = (wingCurveDegreesOverride ?: customLayout.profile.wingYawDegrees).coerceIn(10f, 38f)

    val effectiveWingWidthDp: Int
        get() = (wingWidthDpOverride ?: 360).coerceIn(280, 520)

    val effectiveUiTheme: SpatialUiThemeId
        get() = SpatialDesignSystemRegistry.resolveTheme(
            override = uiThemeOverride,
            pack = activeEnvironmentPack,
            stageMode = activeStageMode,
            theaterDimActive = cinemaState.theaterDimming && cinemaState.isPlaying && activeStageMode == StageImmersionMode.FULL,
        )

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
    data class SelectEnvironmentPack(val packId: String) : WorkspaceAction
    data class SwitchSceneOnly(val packId: String) : WorkspaceAction
    data object CycleEnvironmentPack : WorkspaceAction
    data class ImportCustomEnvironmentPack(val name: String, val path: String) : WorkspaceAction
    data class RestoreCustomEnvironmentPacks(val packs: List<EnvironmentPackSpec>) : WorkspaceAction
    data class SelectLayoutProfile(val profile: SpatialLayoutProfile) : WorkspaceAction
    data class ApplyLayoutTopology(val topology: WorkspaceWindowTopology) : WorkspaceAction
    data class SetCenterDeckModule(val module: CenterDeckModule) : WorkspaceAction
    data object ToggleExpandedTopDeck : WorkspaceAction
    data class SetWingCurveDegrees(val degrees: Float?) : WorkspaceAction
    data class SetWingWidthDp(val widthDp: Int?) : WorkspaceAction
    data object ToggleStreamMouseMode : WorkspaceAction
    data object ToggleEyeGazeCursor : WorkspaceAction
    data class SetStreamControlMode(val mode: StreamControlMode) : WorkspaceAction
    data object ToggleLongPinchRightClick : WorkspaceAction
    data object ToggleHybridOverlayMode : WorkspaceAction
    data object CycleLayoutProfile : WorkspaceAction
    data class UpdateCustomLayout(val transform: (CustomLayoutConfig) -> CustomLayoutConfig) : WorkspaceAction
    data class SetUiThemeOverride(val themeId: SpatialUiThemeId?) : WorkspaceAction
    data object CycleUiTheme : WorkspaceAction
    data class BindWingSlot(val side: WingSlotSide, val module: WingSlotModule) : WorkspaceAction
    data class CycleWingSlot(val side: WingSlotSide) : WorkspaceAction
    data class SetWingVisible(val side: WingSlotSide, val visible: Boolean) : WorkspaceAction
    data class ToggleWingVisible(val side: WingSlotSide) : WorkspaceAction
    data class ApplySceneDirection(val direction: SceneDirectionPreset) : WorkspaceAction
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
                val mappedPackId = when (action.theme) {
                    SpatialBackdropTheme.STUDIO_TWILIGHT -> EnvironmentPackRegistry.ID_AURORA_ALPINE
                    SpatialBackdropTheme.CYBER_OPS -> EnvironmentPackRegistry.ID_CYBER_METROPOLIS
                    SpatialBackdropTheme.WARM_ATELIER -> EnvironmentPackRegistry.ID_SUNSET_ATELIER
                    SpatialBackdropTheme.CINEMA_DARK -> EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA
                    SpatialBackdropTheme.MR_PASSTHROUGH -> EnvironmentPackRegistry.ID_MR_PASSTHROUGH
                }
                state.copy(
                    backdropTheme = action.theme,
                    activeEnvironmentPackId = mappedPackId,
                    lastEvent = "Backdrop theme: ${action.theme.displayName}",
                )
            }

            WorkspaceAction.CycleBackdropTheme -> {
                val next = state.backdropTheme.nextVirtualTheme()
                val mappedPackId = when (next) {
                    SpatialBackdropTheme.STUDIO_TWILIGHT -> EnvironmentPackRegistry.ID_AURORA_ALPINE
                    SpatialBackdropTheme.CYBER_OPS -> EnvironmentPackRegistry.ID_CYBER_METROPOLIS
                    SpatialBackdropTheme.WARM_ATELIER -> EnvironmentPackRegistry.ID_SUNSET_ATELIER
                    SpatialBackdropTheme.CINEMA_DARK -> EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA
                    SpatialBackdropTheme.MR_PASSTHROUGH -> EnvironmentPackRegistry.ID_MR_PASSTHROUGH
                }
                state.copy(
                    backdropTheme = next,
                    activeEnvironmentPackId = mappedPackId,
                    lastEvent = "Backdrop theme: ${next.displayName}",
                )
            }

            is WorkspaceAction.SelectEnvironmentPack -> {
                val target = state.environmentPacks.firstOrNull { it.id == action.packId }
                    ?: return state.copy(lastEvent = "Unknown environment pack: ${action.packId}")
                state.copy(
                    activeEnvironmentPackId = target.id,
                    lastEvent = "360° Environment: ${target.nameEn}",
                )
            }

            is WorkspaceAction.SwitchSceneOnly -> {
                val target = state.environmentPacks.firstOrNull { it.id == action.packId }
                    ?: return state.copy(lastEvent = "Unknown environment pack: ${action.packId}")
                val targetStageMode = if (target.sourceType == com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType.PASSTHROUGH) {
                    StageImmersionMode.MIXED
                } else {
                    StageImmersionMode.FULL
                }
                val mappedBackdrop = when (target.id) {
                    EnvironmentPackRegistry.ID_MR_PASSTHROUGH -> SpatialBackdropTheme.MR_PASSTHROUGH
                    EnvironmentPackRegistry.ID_CYBER_METROPOLIS -> SpatialBackdropTheme.CYBER_OPS
                    EnvironmentPackRegistry.ID_SUNSET_ATELIER -> SpatialBackdropTheme.WARM_ATELIER
                    EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA -> SpatialBackdropTheme.CINEMA_DARK
                    else -> SpatialBackdropTheme.STUDIO_TWILIGHT
                }
                // Preserve user's active UI theme & layout strictly when switching only the outer 360°/MR scene.
                val preservedTheme = state.uiThemeOverride ?: state.effectiveUiTheme
                state.copy(
                    activeEnvironmentPackId = target.id,
                    activeStageMode = targetStageMode,
                    backdropTheme = mappedBackdrop,
                    uiThemeOverride = preservedTheme,
                    lastEvent = "360° Environment: ${target.nameEn}",
                )
            }

            WorkspaceAction.CycleEnvironmentPack -> {
                val next = EnvironmentPackRegistry.nextVirtualPack(state.activeEnvironmentPackId, state.environmentPacks)
                state.copy(
                    activeEnvironmentPackId = next.id,
                    lastEvent = "360° Environment: ${next.nameEn}",
                )
            }

            is WorkspaceAction.ImportCustomEnvironmentPack -> {
                val pack = EnvironmentPackRegistry.createCustomPack(action.name, action.path)
                    ?: return state.copy(lastEvent = "Invalid custom environment path")
                val updated = state.environmentPacks.filterNot { it.id == pack.id } + pack
                state.copy(
                    environmentPacks = updated,
                    activeEnvironmentPackId = pack.id,
                    lastEvent = "Imported 360° pack: ${pack.nameEn}",
                )
            }

            is WorkspaceAction.RestoreCustomEnvironmentPacks -> {
                if (action.packs.isEmpty()) return state
                val merged = EnvironmentPackRegistry.builtInPacks + action.packs.filter { it.isCustom }
                state.copy(environmentPacks = merged)
            }

            is WorkspaceAction.SelectLayoutProfile -> {
                state.copy(
                    customLayout = state.customLayout.copy(
                        profile = action.profile,
                        spreadDeltaMeters = 0f,
                        distanceDeltaMeters = 0f,
                        elevationDeltaMeters = 0f,
                    ),
                    lastEvent = "Layout profile: ${action.profile.name}",
                )
            }

            is WorkspaceAction.ApplyLayoutTopology -> {
                val openIds = when (action.topology) {
                    WorkspaceWindowTopology.SOLO_COCKPIT,
                    WorkspaceWindowTopology.FOCUS_SINGLE,
                    WorkspaceWindowTopology.CUSTOM_COCKPIT -> setOf(WorkspaceContainerId.MAIN_PLANAR)
                    WorkspaceWindowTopology.STREAM_WORKSTATION -> setOf(
                        WorkspaceContainerId.MAIN_PLANAR,
                        WorkspaceContainerId.AUX_LOG_PLANAR,
                    )
                    WorkspaceWindowTopology.CINEMA_MONITOR -> setOf(
                        WorkspaceContainerId.MAIN_PLANAR,
                        WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                        WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR,
                    )
                    WorkspaceWindowTopology.MULTI_WINDOW_PRO -> setOf(
                        WorkspaceContainerId.MAIN_PLANAR,
                        WorkspaceContainerId.AUX_LOG_PLANAR,
                        WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                        WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR,
                    )
                }
                if (action.topology == WorkspaceWindowTopology.CUSTOM_COCKPIT) {
                    state.copy(
                        activeWindowTopology = action.topology,
                        lastEvent = "Layout topology: ${action.topology.name}",
                    )
                } else {
                    state.copy(
                        activeWindowTopology = action.topology,
                        centerDeckModule = action.topology.centerModule,
                        leftWingModule = action.topology.defaultLeftWing,
                        rightWingModule = action.topology.defaultRightWing,
                        leftWingVisible = action.topology.wingsVisible,
                        rightWingVisible = action.topology.wingsVisible,
                        expandedTopDeck = action.topology.expandedTopDeck,
                        wingCurveDegreesOverride = null,
                        openWindowIds = openIds,
                        customLayout = state.customLayout.copy(
                            profile = action.topology.layoutProfile,
                            spreadDeltaMeters = 0f,
                            distanceDeltaMeters = 0f,
                            elevationDeltaMeters = 0f,
                            surroundWingsVisible = action.topology.wingsVisible,
                        ),
                        lastEvent = "Layout topology: ${action.topology.name}",
                    )
                }
            }

            is WorkspaceAction.SetCenterDeckModule -> {
                state.copy(
                    activeWindowTopology = WorkspaceWindowTopology.CUSTOM_COCKPIT,
                    centerDeckModule = action.module,
                    lastEvent = "Center deck: ${action.module.name}",
                )
            }

            WorkspaceAction.ToggleExpandedTopDeck -> {
                val next = !state.expandedTopDeck
                state.copy(
                    activeWindowTopology = WorkspaceWindowTopology.CUSTOM_COCKPIT,
                    expandedTopDeck = next,
                    lastEvent = if (next) "Overhead dashboard expanded" else "Overhead status compact",
                )
            }

            is WorkspaceAction.SetWingCurveDegrees -> {
                val clamped = action.degrees?.coerceIn(10f, 38f)
                state.copy(
                    wingCurveDegreesOverride = clamped,
                    lastEvent = "Cockpit curve: ${clamped?.toInt() ?: state.customLayout.profile.wingYawDegrees.toInt()}°",
                )
            }

            is WorkspaceAction.SetWingWidthDp -> {
                val clamped = action.widthDp?.coerceIn(280, 520)
                state.copy(
                    wingWidthDpOverride = clamped,
                    lastEvent = "Wing width: ${clamped ?: 360}dp",
                )
            }

            WorkspaceAction.ToggleStreamMouseMode -> {
                val next = !state.streamMouseModeEnabled
                state.copy(
                    streamMouseModeEnabled = next,
                    lastEvent = if (next) "Stream mouse mode ON" else "Stream mouse mode OFF",
                )
            }

            WorkspaceAction.ToggleEyeGazeCursor -> {
                val next = !state.eyeGazeCursorEnabled
                state.copy(
                    eyeGazeCursorEnabled = next,
                    lastEvent = if (next) "Live eye-gaze cursor ON" else "Live eye-gaze cursor OFF",
                )
            }

            is WorkspaceAction.SetStreamControlMode -> {
                state.copy(
                    streamControlMode = action.mode,
                    lastEvent = "Stream control mode: ${action.mode.name}",
                )
            }

            WorkspaceAction.ToggleLongPinchRightClick -> {
                val next = !state.longPinchRightClickEnabled
                state.copy(
                    longPinchRightClickEnabled = next,
                    lastEvent = if (next) "Long-pinch right click ON" else "Long-pinch right click OFF",
                )
            }

            WorkspaceAction.ToggleHybridOverlayMode -> {
                val next = !state.hybridOverlayMode
                state.copy(
                    hybridOverlayMode = next,
                    lastEvent = if (next) "Hybrid overlay preview ON" else "Hybrid side-by-side split",
                )
            }

            WorkspaceAction.CycleLayoutProfile -> {
                val next = state.customLayout.profile.next()
                state.copy(
                    customLayout = state.customLayout.copy(
                        profile = next,
                        spreadDeltaMeters = 0f,
                        distanceDeltaMeters = 0f,
                        elevationDeltaMeters = 0f,
                    ),
                    lastEvent = "Layout profile: ${next.name}",
                )
            }

            is WorkspaceAction.UpdateCustomLayout -> {
                val nextLayout = action.transform(state.customLayout).clamped()
                val wingsChanged = nextLayout.surroundWingsVisible != state.customLayout.surroundWingsVisible
                state.copy(
                    customLayout = nextLayout,
                    leftWingVisible = if (wingsChanged) nextLayout.surroundWingsVisible else state.leftWingVisible,
                    rightWingVisible = if (wingsChanged) nextLayout.surroundWingsVisible else state.rightWingVisible,
                    lastEvent = "Custom layout updated",
                )
            }

            is WorkspaceAction.SetUiThemeOverride -> {
                state.copy(
                    uiThemeOverride = action.themeId,
                    lastEvent = if (action.themeId == null) {
                        "UI skin: Auto (follow environment)"
                    } else {
                        "UI skin: ${action.themeId.name}"
                    },
                )
            }

            WorkspaceAction.CycleUiTheme -> {
                val next = SpatialDesignSystemRegistry.nextTheme(state.effectiveUiTheme)
                state.copy(
                    uiThemeOverride = next,
                    lastEvent = "UI skin: ${next.name}",
                )
            }

            is WorkspaceAction.BindWingSlot -> {
                when (action.side) {
                    WingSlotSide.LEFT -> state.copy(
                        leftWingModule = action.module,
                        lastEvent = "Wing slot LEFT -> ${action.module.name}",
                    )

                    WingSlotSide.RIGHT -> state.copy(
                        rightWingModule = action.module,
                        lastEvent = "Wing slot RIGHT -> ${action.module.name}",
                    )
                }
            }

            is WorkspaceAction.CycleWingSlot -> {
                when (action.side) {
                    WingSlotSide.LEFT -> {
                        val next = state.leftWingModule.next()
                        state.copy(
                            leftWingModule = next,
                            lastEvent = "Wing slot LEFT -> ${next.name}",
                        )
                    }

                    WingSlotSide.RIGHT -> {
                        val next = state.rightWingModule.next()
                        state.copy(
                            rightWingModule = next,
                            lastEvent = "Wing slot RIGHT -> ${next.name}",
                        )
                    }
                }
            }

            is WorkspaceAction.SetWingVisible -> {
                val nextLeft = if (action.side == WingSlotSide.LEFT) action.visible else state.leftWingVisible
                val nextRight = if (action.side == WingSlotSide.RIGHT) action.visible else state.rightWingVisible
                state.copy(
                    leftWingVisible = nextLeft,
                    rightWingVisible = nextRight,
                    customLayout = state.customLayout.copy(surroundWingsVisible = nextLeft || nextRight),
                    lastEvent = "Wing ${action.side.name} -> ${if (action.visible) "open" else "closed"}",
                )
            }

            is WorkspaceAction.ToggleWingVisible -> {
                val nextLeft = if (action.side == WingSlotSide.LEFT) !state.leftWingVisible else state.leftWingVisible
                val nextRight = if (action.side == WingSlotSide.RIGHT) !state.rightWingVisible else state.rightWingVisible
                state.copy(
                    leftWingVisible = nextLeft,
                    rightWingVisible = nextRight,
                    customLayout = state.customLayout.copy(surroundWingsVisible = nextLeft || nextRight),
                    lastEvent = "Wing ${action.side.name} toggled",
                )
            }

            is WorkspaceAction.ApplySceneDirection -> {
                val dir = action.direction
                val mappedBackdrop = when (dir) {
                    SceneDirectionPreset.SCHEME_A_ALPINE_GLASS -> SpatialBackdropTheme.STUDIO_TWILIGHT
                    SceneDirectionPreset.SCHEME_B_MIDNIGHT_CINEMA -> SpatialBackdropTheme.CINEMA_DARK
                    SceneDirectionPreset.SCHEME_C_WARM_ATELIER -> SpatialBackdropTheme.WARM_ATELIER
                    SceneDirectionPreset.SCHEME_D_MR_HYBRID -> SpatialBackdropTheme.MR_PASSTHROUGH
                }
                state.copy(
                    activeDirection = dir,
                    activeStageMode = dir.stageMode,
                    backdropTheme = mappedBackdrop,
                    activeEnvironmentPackId = dir.environmentPackId,
                    uiThemeOverride = null,
                    leftWingModule = dir.leftWingModule,
                    rightWingModule = dir.rightWingModule,
                    customLayout = state.customLayout.copy(
                        profile = dir.layoutProfile,
                        spreadDeltaMeters = 0f,
                        distanceDeltaMeters = 0f,
                        elevationDeltaMeters = 0f,
                        surroundWingsVisible = true,
                    ),
                    cinemaState = state.cinemaState.copy(theaterDimming = dir.theaterDimming),
                    lastEvent = "Scene direction: ${dir.name}",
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
                    activeEnvironmentPackId = action.preset.environmentPackId,
                    customLayout = state.customLayout.copy(
                        profile = action.preset.layoutProfile,
                        spreadDeltaMeters = 0f,
                        distanceDeltaMeters = 0f,
                        elevationDeltaMeters = 0f,
                        surroundWingsVisible = true,
                    ),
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
