package com.spatialworkbench.agentworkbench.workspace

import com.spatialworkbench.agentworkbench.i18n.AppLanguage
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.input.SurfaceInputReducer
import com.spatialworkbench.agentworkbench.input.SurfaceLoopbackState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import java.util.Locale

object WorkspaceContainerId {
    const val MAIN_PLANAR = "workbench_main_planar"
    const val AUX_LOG_PLANAR = "workbench_aux_log_planar"
    const val ASSET_PREVIEW_VOLUMETRIC = "workbench_asset_volumetric"
    const val IMMERSIVE_STAGE = "workbench_immersive_stage"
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
                // PICO OS 6 allows at most one active Stage while keeping WindowContainers visible.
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
                state.copy(
                    surfaceState = nextSurface,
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
