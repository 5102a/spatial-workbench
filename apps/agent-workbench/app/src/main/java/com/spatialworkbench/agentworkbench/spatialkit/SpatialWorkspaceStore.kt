package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.ReentryAvailability
import com.spatialworkbench.agentworkbench.workspace.ReentryOutcome
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLayoutBounds
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceOfflineRestoreResult
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryResult
import com.spatialworkbench.agentworkbench.workspace.SpaceSceneState
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SpatialLoadingTask(
    val id: String,
    val labelZh: String,
    val labelEn: String,
)

data class AetherPairedHostSummary(
    val hostId: String = "",
    val hostName: String = "",
    val directAddr: String = "",
    val autoConnect: Boolean = true,
    val connected: Boolean = false,
    val connecting: Boolean = false,
) {
    val isPaired: Boolean
        get() = hostId.isNotBlank()
}

/**
 * Process-scoped reactive store shared across Spatial containers (Planar WindowContainer,
 * Volumetric WindowContainer, and Stage) so UI panels, loading indicators, and 3D entities stay synced.
 */
object SpatialWorkspaceStore {
    private val mutableState = MutableStateFlow(WorkspaceState.initial())
    val state: StateFlow<WorkspaceState> = mutableState.asStateFlow()

    private val mutableLoading = MutableStateFlow<SpatialLoadingTask?>(null)
    val loadingTask: StateFlow<SpatialLoadingTask?> = mutableLoading.asStateFlow()

    private val mutableAetherHost = MutableStateFlow(AetherPairedHostSummary())
    val aetherHost: StateFlow<AetherPairedHostSummary> = mutableAetherHost.asStateFlow()

    private val aetherHostLock = Any()
    private var baseAetherHost = AetherPairedHostSummary()
    private val aetherHostSlots = LinkedHashMap<String, AetherPairedHostSummary>()

    private val spaceLayoutCoordinator = SpaceLayoutLifecycleCoordinator()
    val spaceReentry: StateFlow<SpaceReentryUiState> = spaceLayoutCoordinator.uiState

    fun dispatch(action: WorkspaceAction): WorkspaceState {
        var nextState = mutableState.value
        mutableState.update { current ->
            WorkspaceReducer.reduce(current, action).also { nextState = it }
        }
        return nextState
    }

    fun restoreSnapshot(snapshot: WorkspaceState): WorkspaceState {
        mutableState.value = snapshot
        return snapshot
    }

    fun beginLoading(id: String, labelZh: String, labelEn: String) {
        mutableLoading.value = SpatialLoadingTask(id = id, labelZh = labelZh, labelEn = labelEn)
    }

    fun endLoading(id: String? = null) {
        if (id == null || mutableLoading.value?.id == id) {
            mutableLoading.value = null
        }
    }

    fun updateAetherHost(transform: (AetherPairedHostSummary) -> AetherPairedHostSummary) {
        synchronized(aetherHostLock) {
            baseAetherHost = transform(baseAetherHost)
            publishAetherHostAggregate()
        }
    }

    /**
     * Registers one stream slot's connection summary. The public [aetherHost] aggregate reports
     * `connected` only while at least one slot (or the base pairing entry) is connected, so a
     * single disconnecting or connecting window never flips the whole workbench offline.
     */
    fun updateAetherHostSlot(
        slotId: String,
        transform: (AetherPairedHostSummary) -> AetherPairedHostSummary,
    ) {
        synchronized(aetherHostLock) {
            val seed = aetherHostSlots.remove(slotId) ?: baseAetherHost.copy(
                connected = false,
                connecting = false,
            )
            // Re-insert so iteration order tracks the most recently updated slot.
            aetherHostSlots[slotId] = transform(seed)
            publishAetherHostAggregate()
        }
    }

    fun clearAetherHostSlot(slotId: String) {
        synchronized(aetherHostLock) {
            if (aetherHostSlots.remove(slotId) != null) publishAetherHostAggregate()
        }
    }

    private fun publishAetherHostAggregate() {
        val slots = aetherHostSlots.values
        val anySlotConnected = slots.any { it.connected }
        val anySlotConnecting = slots.any { it.connecting }
        val connected = baseAetherHost.connected || anySlotConnected
        val connecting = !connected && (baseAetherHost.connecting || anySlotConnecting)
        val primarySlot = slots.lastOrNull { it.connected }
            ?: slots.lastOrNull { it.connecting }
            ?: slots.lastOrNull { it.hostId.isNotBlank() || it.hostName.isNotBlank() || it.directAddr.isNotBlank() }
        mutableAetherHost.value = baseAetherHost.copy(
            hostId = primarySlot?.hostId?.takeIf { it.isNotBlank() } ?: baseAetherHost.hostId,
            hostName = primarySlot?.hostName?.takeIf { it.isNotBlank() } ?: baseAetherHost.hostName,
            directAddr = primarySlot?.directAddr?.takeIf { it.isNotBlank() } ?: baseAetherHost.directAddr,
            connected = connected,
            connecting = connecting,
        )
    }

    fun pendingSpaceDecision(pendingApprovalId: String? = null): PendingDecision? =
        spaceLayoutCoordinator.pendingDecisionFor(mutableState.value, pendingApprovalId)

    fun resolveSpaceAvailability(
        pendingDecision: PendingDecision?,
        hostOnline: Boolean,
    ): ReentryAvailability = spaceLayoutCoordinator.resolveAvailability(
        state = mutableState.value,
        pendingDecision = pendingDecision,
        hostOnline = hostOnline,
    )

    fun spaceAvailableObjects(): Set<SpatialObjectId> =
        spaceLayoutCoordinator.availableObjects(mutableState.value)

    fun captureSpaceLeaveSnapshot(
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        snapshotId: String,
        pendingDecision: PendingDecision? = null,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    ): SpaceSnapshot = spaceLayoutCoordinator.captureLeaveSnapshot(
        state = mutableState.value,
        snapshotId = snapshotId,
        trigger = trigger,
        nowMs = nowMs,
        pendingDecision = pendingDecision,
        bounds = bounds,
    )

    fun reenterSpace(
        snapshot: SpaceSnapshot,
        availability: ReentryAvailability,
        nowMs: Long,
    ): SpaceReentryResult = spaceLayoutCoordinator.reenter(
        state = mutableState.value,
        snapshot = snapshot,
        availability = availability,
        nowMs = nowMs,
    )

    /** Last offline restore classification (`SpaceOfflineRestore`), or `null` after a non-offline round. */
    fun spaceOfflineRestore(): SpaceOfflineRestoreResult? = spaceLayoutCoordinator.lastOfflineRestore

    fun spaceReentryActions(outcome: ReentryOutcome): List<WorkspaceAction> =
        SpaceLayoutLifecycleCoordinator.actionsForReentry(mutableState.value, outcome)

    fun markSpaceSnapshotDegraded(reason: SpaceDecodeFailure) {
        spaceLayoutCoordinator.markSnapshotDegraded(reason)
    }

    fun spaceDegradedActions(): List<WorkspaceAction> =
        SpaceLayoutLifecycleCoordinator.actionsForDegradedState(mutableState.value)

    fun switchSpaceScene(
        targetSceneId: String,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
        pendingDecision: PendingDecision? = null,
    ): SpaceSceneState = spaceLayoutCoordinator.switchScene(
        state = mutableState.value,
        targetSceneId = targetSceneId,
        bounds = bounds,
        pendingDecision = pendingDecision,
    )

    fun spaceSceneActions(sceneState: SpaceSceneState): List<WorkspaceAction> =
        SpaceLayoutLifecycleCoordinator.actionsForScene(mutableState.value, sceneState)

    fun reset(initialState: WorkspaceState = WorkspaceState.initial()) {
        mutableState.value = initialState
        mutableLoading.value = null
        synchronized(aetherHostLock) {
            baseAetherHost = AetherPairedHostSummary()
            aetherHostSlots.clear()
            mutableAetherHost.value = AetherPairedHostSummary()
        }
        spaceLayoutCoordinator.reset()
    }
}
