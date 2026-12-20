package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.PlaybackCheckpoint
import com.spatialworkbench.agentworkbench.workspace.ReentryAvailability
import com.spatialworkbench.agentworkbench.workspace.ReentryDegradeReason
import com.spatialworkbench.agentworkbench.workspace.ReentryOutcome
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLayout
import com.spatialworkbench.agentworkbench.workspace.SpaceLayoutBounds
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveSnapshotFactory
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryEngine
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryRequest
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryResult
import com.spatialworkbench.agentworkbench.workspace.SpaceReentrySession
import com.spatialworkbench.agentworkbench.workspace.SpaceSceneState
import com.spatialworkbench.agentworkbench.workspace.SpaceSceneSwitch
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceWorkspaceBridge
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectId
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectKind
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Observable outcome of the latest leave/re-entry cycle. Kept UI-safe: only status, degraded
 * reason and counters, never raw approval payloads or secrets.
 */
data class SpaceReentryUiState(
    val status: ReentryStatus? = null,
    val online: Boolean = true,
    val degradedReason: ReentryDegradeReason? = null,
    val droppedWindowCount: Int = 0,
    val pendingDecisionHeld: Boolean = false,
    val autoPlay: Boolean = false,
    val alreadyApplied: Boolean = false,
    val snapshotLoadFailure: SpaceDecodeFailure? = null,
    val snapshotId: String? = null,
) {
    val hasNotice: Boolean
        get() = status != null || snapshotLoadFailure != null
}

/**
 * App-side wiring for KR1.5 SPACE-01/03/04. Translates the existing [WorkspaceState] reducer
 * state into [SpaceWorkspaceBridge] snapshots, drives [SpaceReentryEngine] and
 * [SpaceSceneSwitch], and maps outcomes back onto existing [WorkspaceAction]s only. It never
 * owns a second reducer, never auto-plays playback and never auto-approves or replays pending
 * decisions.
 */
class SpaceLayoutLifecycleCoordinator {
    private var session: SpaceReentrySession = SpaceReentrySession()
    private var sceneState: SpaceSceneState? = null
    private val mutableUiState = MutableStateFlow(SpaceReentryUiState())
    val uiState: StateFlow<SpaceReentryUiState> = mutableUiState.asStateFlow()

    fun captureLeaveSnapshot(
        state: WorkspaceState,
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        ttlMs: Long = SpaceLeaveSnapshotFactory.DEFAULT_TTL_MS,
        pendingDecision: PendingDecision? = null,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    ): SpaceSnapshot = SpaceWorkspaceBridge.captureSnapshot(
        state = state,
        snapshotId = snapshotId,
        trigger = trigger,
        nowMs = nowMs,
        ttlMs = ttlMs,
        sceneId = state.activeEnvironmentPackId,
        bounds = bounds,
        pendingDecision = pendingDecision,
    )

    /**
     * Real pending HITL approval when the host issued one, otherwise an awaiting active agent.
     * The default workspace has a non-active `AWAITING_APPROVAL` agent, so only the active agent
     * counts unless an approval-sheet request is actually pending.
     */
    fun pendingDecisionFor(state: WorkspaceState, pendingApprovalId: String? = null): PendingDecision? {
        val approvalId = pendingApprovalId?.trim()?.takeIf { it.isNotEmpty() }
        if (approvalId != null) {
            return PendingDecision(
                requestId = "approval:$approvalId",
                payloadSha256 = sha256Hex("approval|$approvalId"),
            )
        }
        val active = state.agents.firstOrNull { it.id == state.activeAgentId } ?: return null
        if (active.status != AgentSessionStatus.AWAITING_APPROVAL) return null
        return PendingDecision(
            requestId = "agent:${active.id}",
            payloadSha256 = sha256Hex("agent-approval|${active.id}|${active.status.name}|${active.summary}"),
        )
    }

    /**
     * Offline takes priority over a pending decision: a disconnected host must never be
     * reported as online, so offline + pending resolves to OFFLINE and the engine retains the
     * snapshot while still holding the pending decision (no auto-approval, no replay).
     */
    fun resolveAvailability(
        state: WorkspaceState,
        pendingDecision: PendingDecision?,
        hostOnline: Boolean,
    ): ReentryAvailability = when {
        !hostOnline -> ReentryAvailability.OFFLINE
        pendingDecision != null -> ReentryAvailability.PENDING_DECISION
        else -> ReentryAvailability.ONLINE
    }

    /**
     * Objects that actually exist in this workspace runtime. Agent identities come from the
     * current agent list (stable ids, never index/title); media identity comes only from a
     * valid cinema URL; container surfaces come from the existing bridge mapping.
     */
    fun availableObjects(state: WorkspaceState): Set<SpatialObjectId> {
        val objects = linkedSetOf<SpatialObjectId>()
        state.agents.forEach { objects += SpaceWorkspaceBridge.agentObjectId(it.id) }
        listOf(
            WorkspaceContainerId.AUX_LOG_PLANAR,
            WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
            WorkspaceContainerId.LEFT_WING_WINDOW,
            WorkspaceContainerId.RIGHT_WING_WINDOW,
        ).forEach { containerId ->
            SpaceWorkspaceBridge.containerObjectId(state, containerId)
                ?.takeIf { it.isValid }
                ?.let { objects += it }
        }
        SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR)
            ?.takeIf { it.isValid }
            ?.let { objects += it }
        SpaceWorkspaceBridge.cinemaMediaObjectId(state.cinemaState)
            ?.takeIf { it.isValid }
            ?.let { objects += it }
        return objects
    }

    fun reenter(
        state: WorkspaceState,
        snapshot: SpaceSnapshot,
        availability: ReentryAvailability,
        nowMs: Long,
    ): SpaceReentryResult {
        val request = SpaceReentryRequest(
            snapshot = snapshot,
            availability = availability,
            availableObjects = availableObjects(state),
            nowMs = nowMs,
        )
        val result = SpaceReentryEngine.reenter(session, request)
        session = result.session
        val outcome = result.outcome
        mutableUiState.value = SpaceReentryUiState(
            status = outcome.status,
            online = outcome.online,
            degradedReason = outcome.degradedReason,
            droppedWindowCount = outcome.droppedWindowCount,
            pendingDecisionHeld = outcome.pendingDecision != null && !outcome.decisionAutoApproved,
            autoPlay = outcome.autoPlay,
            alreadyApplied = outcome.alreadyApplied,
            snapshotLoadFailure = null,
            snapshotId = snapshot.snapshotId,
        )
        return result
    }

    fun markSnapshotDegraded(reason: SpaceDecodeFailure) {
        mutableUiState.value = SpaceReentryUiState(
            status = null,
            online = false,
            snapshotLoadFailure = reason,
        )
    }

    /**
     * SPACE-03 local scene preservation: stashes the live workspace scene before switching and
     * returns the target scene state (with any preserved layout/selection/playback/pending
     * decision sanitized by [SpaceSceneSwitch]). Never approves pending decisions.
     */
    fun switchScene(
        state: WorkspaceState,
        targetSceneId: String,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
        pendingDecision: PendingDecision? = null,
    ): SpaceSceneState {
        val current = SpaceSceneState(
            activeSceneId = state.activeEnvironmentPackId,
            layout = SpaceWorkspaceBridge.captureLayout(state, bounds),
            selectedObject = SpaceWorkspaceBridge.captureSelection(state),
            playback = SpaceWorkspaceBridge.capturePlayback(state),
            pendingDecision = pendingDecision,
            preservedScenes = sceneState?.preservedScenes ?: emptyMap(),
        )
        val next = SpaceSceneSwitch.switchScene(current, targetSceneId, availableObjects(state))
        sceneState = next
        return next
    }

    fun reset() {
        session = SpaceReentrySession()
        sceneState = null
        mutableUiState.value = SpaceReentryUiState()
    }

    companion object {
        private val RESTORABLE_CONTAINER_IDS = setOf(
            WorkspaceContainerId.MAIN_PLANAR,
            WorkspaceContainerId.AUX_LOG_PLANAR,
            WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
            WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR,
            WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            WorkspaceContainerId.LEFT_WING_WINDOW,
            WorkspaceContainerId.RIGHT_WING_WINDOW,
        )

        fun actionsForReentry(state: WorkspaceState, outcome: ReentryOutcome): List<WorkspaceAction> {
            if (outcome.alreadyApplied) return emptyList()
            return when (outcome.status) {
                ReentryStatus.OFFLINE_RETAINED -> emptyList()
                ReentryStatus.DEGRADED_SAFE_DEFAULT -> safeDefaultActions(state, outcome.layout)
                ReentryStatus.RESTORED,
                ReentryStatus.PENDING_DECISION_HELD,
                -> layoutActions(state, outcome.layout, outcome.selectedObject, outcome.playback)
            }
        }

        fun actionsForScene(state: WorkspaceState, sceneState: SpaceSceneState): List<WorkspaceAction> =
            layoutActions(state, sceneState.layout, sceneState.selectedObject, sceneState.playback)

        /**
         * Safe-default actions for a degraded snapshot load (corrupt/legacy/incomplete record):
         * closes auxiliary windows and restores the default wings so the "safe defaults" notice
         * matches what the workspace actually does.
         */
        fun actionsForDegradedState(state: WorkspaceState): List<WorkspaceAction> =
            safeDefaultActions(state, SpaceLayout.safeDefault(SpaceLayoutBounds()))

        private fun safeDefaultActions(state: WorkspaceState, safeLayout: SpaceLayout): List<WorkspaceAction> {
            val actions = mutableListOf<WorkspaceAction>()
            state.openWindowIds
                .filter { it != WorkspaceContainerId.MAIN_PLANAR }
                .sorted()
                .forEach { actions += WorkspaceAction.CloseAuxWindow(it) }
            appendWingActions(actions, state, safeLayout)
            return actions
        }

        private fun layoutActions(
            state: WorkspaceState,
            layout: SpaceLayout,
            selectedObject: SpatialObjectId?,
            playback: PlaybackCheckpoint?,
        ): List<WorkspaceAction> {
            val actions = mutableListOf<WorkspaceAction>()
            val desiredAux = layout.windows
                .map { it.containerId }
                .filter { it in RESTORABLE_CONTAINER_IDS && it != WorkspaceContainerId.MAIN_PLANAR }
                .toSortedSet()
            state.openWindowIds
                .filter { it != WorkspaceContainerId.MAIN_PLANAR && it !in desiredAux }
                .sorted()
                .forEach { actions += WorkspaceAction.CloseAuxWindow(it) }
            desiredAux.filter { it !in state.openWindowIds }.forEach { containerId ->
                actions += WorkspaceAction.OpenAuxWindow(
                    containerId = containerId,
                    form = if (containerId == WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC) {
                        WorkspaceContainerForm.VOLUMETRIC
                    } else {
                        WorkspaceContainerForm.PLANAR
                    },
                )
            }
            appendWingActions(actions, state, layout)
            if (selectedObject != null &&
                selectedObject.kind == SpatialObjectKind.AGENT_SESSION &&
                selectedObject.source == SpaceWorkspaceBridge.SOURCE_WORKSPACE &&
                selectedObject.id != state.activeAgentId &&
                state.agents.any { it.id == selectedObject.id }
            ) {
                actions += WorkspaceAction.SelectAgent(selectedObject.id)
            }
            if (playback != null && playback.isValid) {
                val media = SpaceWorkspaceBridge.cinemaMediaObjectId(state.cinemaState)
                val cinemaWindowDesired = WorkspaceContainerId.CINEMA_PLAYER_PLANAR in desiredAux
                if (media != null && media.stableKey == playback.objectId.stableKey && cinemaWindowDesired) {
                    actions += WorkspaceAction.UpdateCinemaState { cinema ->
                        cinema.copy(
                            positionMs = playback.positionMs,
                            durationMs = playback.durationMs,
                            isPlaying = false,
                        )
                    }
                }
            }
            return actions
        }

        private fun appendWingActions(
            actions: MutableList<WorkspaceAction>,
            state: WorkspaceState,
            layout: SpaceLayout,
        ) {
            val left = layout.wing(WingSlotSide.LEFT)
            if (left.module != state.leftWingModule) {
                actions += WorkspaceAction.BindWingSlot(WingSlotSide.LEFT, left.module)
            }
            if (left.open != state.leftWingVisible) {
                actions += WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, left.open)
            }
            val right = layout.wing(WingSlotSide.RIGHT)
            if (right.module != state.rightWingModule) {
                actions += WorkspaceAction.BindWingSlot(WingSlotSide.RIGHT, right.module)
            }
            if (right.open != state.rightWingVisible) {
                actions += WorkspaceAction.SetWingVisible(WingSlotSide.RIGHT, right.open)
            }
        }

        private fun sha256Hex(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            val hex = "0123456789abcdef"
            val builder = StringBuilder(digest.size * 2)
            digest.forEach { byte ->
                val unsigned = byte.toInt() and 0xFF
                builder.append(hex[unsigned ushr 4]).append(hex[unsigned and 0x0F])
            }
            return builder.toString()
        }
    }
}
