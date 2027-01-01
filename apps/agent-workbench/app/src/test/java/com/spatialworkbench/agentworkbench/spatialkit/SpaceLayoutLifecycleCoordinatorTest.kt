package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.platform.SpaceSnapshotLoadResult
import com.spatialworkbench.agentworkbench.platform.SpaceSnapshotPrefsCodec
import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.ReentryAvailability
import com.spatialworkbench.agentworkbench.workspace.ReentryDegradeReason
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceOfflineRestore
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryEffect
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryEngine
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryRequest
import com.spatialworkbench.agentworkbench.workspace.SpaceReentrySession
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceWorkspaceBridge
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectId
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectKind
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceLayoutLifecycleCoordinatorTest {
    private val nowMs = 1_000_000L

    private fun workspaceWithState(): WorkspaceState {
        var state = WorkspaceState.initial().copy(
            openWindowIds = setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            ),
            leftWingModule = WingSlotModule.AGENT_QUEUE,
            rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
            leftWingVisible = true,
            rightWingVisible = false,
            cinemaState = CinemaPlaybackState(
                isPlaying = true,
                positionMs = 2_400L,
                durationMs = 9_000L,
                sourceUrl = "https://cdn.example.test/cinema.mp4",
                activeTitle = "Cinema Clip",
            ),
        )
        state = WorkspaceReducer.reduce(
            state,
            WorkspaceAction.OpenAuxWindow(
                containerId = WorkspaceContainerId.AUX_LOG_PLANAR,
                form = WorkspaceContainerForm.PLANAR,
            ),
        )
        return state
    }

    private fun reduced(state: WorkspaceState, actions: List<WorkspaceAction>): WorkspaceState =
        actions.fold(state) { acc, action -> WorkspaceReducer.reduce(acc, action) }

    private fun capture(coordinator: SpaceLayoutLifecycleCoordinator, state: WorkspaceState): SpaceSnapshot =
        coordinator.captureLeaveSnapshot(
            state = state,
            snapshotId = "leave-test-1",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            nowMs = nowMs,
        )

    @Test
    fun captureLeaveSnapshotBindsStableObjectsWingsSelectionAndPlayback() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshot = capture(coordinator, state)

        assertTrue(snapshot.isComplete)
        assertEquals(state.activeEnvironmentPackId, snapshot.sceneId)
        assertEquals(SpaceLeaveTrigger.FOCUS_LOST, snapshot.trigger)
        assertEquals(30L * 60L * 1000L, snapshot.expiresAtMs - snapshot.capturedAtMs)
        val containers = snapshot.layout.windows.map { it.containerId }.toSet()
        assertEquals(
            setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
                WorkspaceContainerId.AUX_LOG_PLANAR,
            ),
            containers,
        )
        assertEquals(
            SpaceWorkspaceBridge.agentObjectId(state.activeAgentId),
            snapshot.selectedObject,
        )
        assertNotNull(snapshot.playback)
        assertEquals(2_400L, snapshot.playback!!.positionMs)
        assertEquals(9_000L, snapshot.playback!!.durationMs)
        assertTrue(snapshot.playback!!.wasPlaying)
        assertEquals(
            SpatialObjectKind.MEDIA_ASSET,
            snapshot.playback!!.objectId.kind,
        )
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, snapshot.layout.wing(WingSlotSide.RIGHT).module)
        assertFalse(snapshot.layout.wing(WingSlotSide.RIGHT).open)
        assertEquals(WingSlotModule.AGENT_QUEUE, snapshot.layout.wing(WingSlotSide.LEFT).module)
    }

    @Test
    fun onlineReentryRestoresLayoutWingsSelectionPlaybackWithoutAutoPlay() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshot = capture(coordinator, state)
        val blank = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
            rightWingModule = WingSlotModule.ENVIRONMENT_CONTROLS,
            leftWingVisible = false,
            rightWingVisible = true,
            cinemaState = state.cinemaState,
        )
        val otherAgent = state.agents.first { it.id != state.activeAgentId }
        val target = WorkspaceReducer.reduce(blank, WorkspaceAction.SelectAgent(otherAgent.id))

        val result = coordinator.reenter(
            state = target,
            snapshot = snapshot,
            availability = ReentryAvailability.ONLINE,
            nowMs = nowMs + 1_000L,
        )
        val outcome = result.outcome
        assertEquals(ReentryStatus.RESTORED, outcome.status)
        assertTrue(outcome.online)
        assertFalse(outcome.autoPlay)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.alreadyApplied)
        assertEquals(0, outcome.droppedWindowCount)
        assertTrue(outcome.effects.any { it.name == "RESTORE_LAYOUT" })
        assertTrue(outcome.effects.any { it.name == "RESTORE_SELECTION" })
        assertTrue(outcome.effects.any { it.name == "RESTORE_PLAYBACK_POSITION" })

        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        val restored = reduced(target, actions)
        assertEquals(state.openWindowIds, restored.openWindowIds)
        assertEquals(WingSlotModule.AGENT_QUEUE, restored.leftWingModule)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, restored.rightWingModule)
        assertTrue(restored.leftWingVisible)
        assertFalse(restored.rightWingVisible)
        assertEquals(state.activeAgentId, restored.activeAgentId)
        assertEquals(2_400L, restored.cinemaState.positionMs)
        assertEquals(9_000L, restored.cinemaState.durationMs)
        assertFalse(restored.cinemaState.isPlaying)
        assertEquals("Cinema Clip", restored.cinemaState.activeTitle)
    }

    @Test
    fun repeatedReentryIsIdempotentAndProducesNoDuplicateActions() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshot = capture(coordinator, state)
        val first = coordinator.reenter(state, snapshot, ReentryAvailability.ONLINE, nowMs + 500L)
        assertFalse(first.outcome.alreadyApplied)
        assertTrue(first.ledgerAppended)

        val second = coordinator.reenter(state, snapshot, ReentryAvailability.ONLINE, nowMs + 600L)
        assertTrue(second.outcome.alreadyApplied)
        assertTrue(second.outcome.effects.isEmpty())
        assertFalse(second.ledgerAppended)
        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForReentry(state, second.outcome).isEmpty())
        assertTrue(coordinator.uiState.value.alreadyApplied)
    }

    @Test
    fun offlineReentryRetainsSnapshotAndNeverClaimsOnlineOrRestores() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshot = capture(coordinator, state)
        val pending = PendingDecision("approval:req-9", "a".repeat(64))
        val snapshotWithPending = snapshot.copy(pendingDecision = pending)
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingVisible = false,
        )
        // The live workspace still reports the same decision that the snapshot recorded.
        assertEquals(
            ReentryAvailability.OFFLINE,
            coordinator.resolveAvailability(target, pending, hostOnline = false),
        )

        val result = coordinator.reenter(
            state = target,
            snapshot = snapshotWithPending,
            availability = ReentryAvailability.OFFLINE,
            nowMs = nowMs + 1_000L,
        )
        val outcome = result.outcome
        assertEquals(ReentryStatus.OFFLINE_RETAINED, outcome.status)
        assertFalse(outcome.online)
        assertNull(outcome.selectedObject)
        assertNull(outcome.playback)
        assertFalse(outcome.autoPlay)
        assertFalse(outcome.decisionAutoApproved)
        assertEquals(pending, outcome.pendingDecision)
        assertNotNull(outcome.retainedSnapshot)
        assertTrue(outcome.effects.any { it.name == "SURFACE_OFFLINE" })
        assertTrue(outcome.effects.any { it.name == "RETAIN_SNAPSHOT" })
        assertTrue(outcome.effects.any { it.name == "HOLD_PENDING_DECISION" })

        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome).isEmpty())
        val ui = coordinator.uiState.value
        assertEquals(ReentryStatus.OFFLINE_RETAINED, ui.status)
        assertFalse(ui.online)
        assertTrue(ui.pendingDecisionHeld)
        assertTrue(ui.hasNotice)
        assertTrue(ui.degradedReason == null)
    }

    @Test
    fun pendingDecisionReentryHoldsDecisionWithoutAutoApproval() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val pending = coordinator.pendingDecisionFor(state, pendingApprovalId = "req-123")
        assertNotNull(pending)
        assertEquals("approval:req-123", pending!!.requestId)
        assertEquals(64, pending.payloadSha256.length)
        val snapshot = coordinator.captureLeaveSnapshot(
            state = state,
            snapshotId = "leave-pending",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingVisible = false,
            cinemaState = state.cinemaState,
        )
        // The live workspace re-reads the same decision the leave snapshot recorded.
        assertEquals(
            ReentryAvailability.PENDING_DECISION,
            coordinator.resolveAvailability(target, pending, hostOnline = true),
        )
        val result = coordinator.reenter(
            state = target,
            snapshot = snapshot,
            availability = ReentryAvailability.PENDING_DECISION,
            nowMs = nowMs + 1_000L,
        )
        val outcome = result.outcome
        assertEquals(ReentryStatus.PENDING_DECISION_HELD, outcome.status)
        assertTrue(outcome.online)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertEquals(pending, outcome.pendingDecision)
        assertTrue(outcome.effects.any { it.name == "HOLD_PENDING_DECISION" })
        assertFalse(outcome.effects.any { it.name.contains("APPROVE") })

        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
        val restored = reduced(target, actions)
        assertEquals(state.openWindowIds, restored.openWindowIds)
        assertEquals(state.activeAgentId, restored.activeAgentId)
        assertFalse(restored.cinemaState.isPlaying)

        val ui = coordinator.uiState.value
        assertEquals(ReentryStatus.PENDING_DECISION_HELD, ui.status)
        assertTrue(ui.pendingDecisionHeld)
        assertFalse(ui.autoPlay)
    }

    @Test
    fun invalidObjectsAreDroppedAndReportedInOnlineReentry() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshot = capture(coordinator, state)
        val retiredAgentState = state.copy(
            agents = state.agents.filter { it.id != state.activeAgentId },
            activeAgentId = state.agents.first { it.id != state.activeAgentId }.id,
            cinemaState = state.cinemaState.copy(sourceUrl = "https://cdn.example.test/other.mp4"),
        )

        val result = coordinator.reenter(
            state = retiredAgentState,
            snapshot = snapshot,
            availability = ReentryAvailability.ONLINE,
            nowMs = nowMs + 1_000L,
        )
        val outcome = result.outcome
        assertTrue(outcome.droppedWindowCount > 0)
        assertTrue(outcome.layout.windows.none { it.objectId == snapshot.selectedObject })
        assertTrue(outcome.layout.windows.none { it.objectId.kind == SpatialObjectKind.MEDIA_ASSET })
        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(retiredAgentState, outcome)
        val restored = reduced(retiredAgentState, actions)
        assertFalse(restored.openWindowIds.contains(WorkspaceContainerId.CINEMA_PLAYER_PLANAR))
        assertEquals(retiredAgentState.activeAgentId, restored.activeAgentId)
    }

    @Test
    fun degradedSnapshotFallsBackToSafeDefaults() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val expired = capture(coordinator, state)
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.AUX_LOG_PLANAR,
            ),
            leftWingVisible = true,
        )
        val result = coordinator.reenter(
            state = target,
            snapshot = expired,
            availability = ReentryAvailability.ONLINE,
            nowMs = nowMs + 31L * 60L * 1000L,
        )
        val outcome = result.outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, outcome.status)
        assertTrue(outcome.online)
        assertEquals(ReentryDegradeReason.SNAPSHOT_EXPIRED, outcome.degradedReason)
        assertNull(outcome.selectedObject)
        assertNull(outcome.playback)
        assertEquals(expired.layout.windows.size, outcome.droppedWindowCount)
        assertNotNull(outcome.retainedSnapshot)

        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        val restored = reduced(target, actions)
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), restored.openWindowIds)
        assertEquals(target.activeAgentId, restored.activeAgentId)
        assertEquals(0L, restored.cinemaState.positionMs)
        assertTrue(restored.cinemaState.isPlaying)
        val ui = coordinator.uiState.value
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, ui.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_EXPIRED, ui.degradedReason)
        assertEquals(expired.layout.windows.size, ui.droppedWindowCount)
    }

    @Test
    fun pendingDecisionRequiredForPendingAvailabilityOtherwiseDegrades() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshotWithoutPending = capture(coordinator, state)
        val result = coordinator.reenter(
            state = state,
            snapshot = snapshotWithoutPending,
            availability = ReentryAvailability.PENDING_DECISION,
            nowMs = nowMs + 1_000L,
        )
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, result.outcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, result.outcome.degradedReason)
        assertTrue(result.outcome.online)
    }

    @Test
    fun availabilityPrefersOfflineThenPendingDecisionThenOnline() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val pending = coordinator.pendingDecisionFor(state, "req-1")
        assertEquals(
            ReentryAvailability.OFFLINE,
            coordinator.resolveAvailability(state, pending, hostOnline = false),
        )
        assertEquals(
            ReentryAvailability.OFFLINE,
            coordinator.resolveAvailability(state, null, hostOnline = false),
        )
        assertEquals(
            ReentryAvailability.PENDING_DECISION,
            coordinator.resolveAvailability(state, pending, hostOnline = true),
        )
        assertEquals(
            ReentryAvailability.ONLINE,
            coordinator.resolveAvailability(state, null, hostOnline = true),
        )
    }

    @Test
    fun offlineWithPendingDecisionRetainsSnapshotWithoutClaimingOnline() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val pending = coordinator.pendingDecisionFor(state, "req-offline-pending")
        assertNotNull(pending)
        val snapshot = coordinator.captureLeaveSnapshot(
            state = state,
            snapshotId = "leave-offline-pending",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingVisible = false,
        )
        val availability = coordinator.resolveAvailability(state, pending, hostOnline = false)
        assertEquals(ReentryAvailability.OFFLINE, availability)
        val result = coordinator.reenter(
            state = target,
            snapshot = snapshot,
            availability = availability,
            nowMs = nowMs + 1_000L,
        )
        val outcome = result.outcome
        assertEquals(ReentryStatus.OFFLINE_RETAINED, outcome.status)
        assertFalse(outcome.online)
        assertNull(outcome.selectedObject)
        assertNull(outcome.playback)
        assertEquals(pending, outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertTrue(outcome.effects.any { it.name == "HOLD_PENDING_DECISION" })
        assertFalse(outcome.effects.any { it.name.contains("APPROVE") })
        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome).isEmpty())

        val ui = coordinator.uiState.value
        assertEquals(ReentryStatus.OFFLINE_RETAINED, ui.status)
        assertFalse(ui.online)
        assertTrue(ui.pendingDecisionHeld)
        assertFalse(ui.autoPlay)
    }

    @Test
    fun currentPendingNotInLeaveSnapshotDegradesToSafeDefaultsWithoutAutoApproval() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val snapshotWithoutPending = capture(coordinator, state)
        assertNull(snapshotWithoutPending.pendingDecision)
        val currentPending = coordinator.pendingDecisionFor(state, "req-new-during-pause")
        assertNotNull(currentPending)
        val availability = coordinator.resolveAvailability(state, currentPending, hostOnline = true)
        assertEquals(ReentryAvailability.PENDING_DECISION, availability)

        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.AUX_LOG_PLANAR,
            ),
            leftWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
            rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
            leftWingVisible = false,
            rightWingVisible = false,
        )
        val result = coordinator.reenter(
            state = target,
            snapshot = snapshotWithoutPending,
            availability = availability,
            nowMs = nowMs + 1_000L,
        )
        val outcome = result.outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, outcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, outcome.degradedReason)
        assertTrue(outcome.online)
        assertNull(outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)

        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
        val restored = reduced(target, actions)
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), restored.openWindowIds)
        assertEquals(WingSlotModule.AGENT_QUEUE, restored.leftWingModule)
        assertEquals(WingSlotModule.ENVIRONMENT_CONTROLS, restored.rightWingModule)
        assertTrue(restored.leftWingVisible)
        assertTrue(restored.rightWingVisible)
        assertTrue(actions.none { it is WorkspaceAction.UpdateCinemaState })
    }

    @Test
    fun degradedLoadActionsCloseAuxWindowsAndRestoreDefaultWings() {
        val state = workspaceWithState().copy(
            leftWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
            rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
            leftWingVisible = false,
            rightWingVisible = false,
        )
        val actions = SpaceLayoutLifecycleCoordinator.actionsForDegradedState(state)
        assertTrue(actions.any { it is WorkspaceAction.CloseAuxWindow })
        assertTrue(actions.any { it is WorkspaceAction.BindWingSlot })
        assertTrue(actions.any { it is WorkspaceAction.SetWingVisible })
        assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
        val restored = reduced(state, actions)
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), restored.openWindowIds)
        assertEquals(WingSlotModule.AGENT_QUEUE, restored.leftWingModule)
        assertEquals(WingSlotModule.ENVIRONMENT_CONTROLS, restored.rightWingModule)
        assertTrue(restored.leftWingVisible)
        assertTrue(restored.rightWingVisible)
        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForDegradedState(restored).isEmpty())
    }

    @Test
    fun pendingDecisionIgnoresInactiveAwaitingAgentButHonorsActiveOne() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val initial = WorkspaceState.initial()
        val inactiveAwaiting = initial.agents.any {
            it.id != initial.activeAgentId && it.status == AgentSessionStatus.AWAITING_APPROVAL
        }
        assertTrue(inactiveAwaiting)
        assertNull(coordinator.pendingDecisionFor(initial, pendingApprovalId = null))

        val activeId = initial.activeAgentId
        val withActiveAwaiting = initial.copy(
            agents = initial.agents.map {
                if (it.id == activeId) it.copy(status = AgentSessionStatus.AWAITING_APPROVAL) else it
            },
        )
        // Built-in agents are not a live approval: without a synced live agent bus nothing is derived.
        assertNull(coordinator.pendingDecisionFor(withActiveAwaiting))
        val synced = withActiveAwaiting.copy(
            companionState = withActiveAwaiting.companionState.copy(liveAgentBusSynced = true),
        )
        val pending = coordinator.pendingDecisionFor(synced)
        assertNotNull(pending)
        assertEquals("agent:$activeId", pending!!.requestId)
        assertEquals(64, pending.payloadSha256.length)
    }

    @Test
    fun availableObjectsExcludeInvalidCinemaAndIncludeLiveContainers() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val objects = coordinator.availableObjects(state)
        assertTrue(objects.contains(SpaceWorkspaceBridge.agentObjectId(state.activeAgentId)))
        assertTrue(objects.contains(SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.AUX_LOG_PLANAR)))
        assertTrue(objects.contains(SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR)))
        assertTrue(objects.any { it.kind == SpatialObjectKind.MEDIA_ASSET })

        val invalidUrlState = state.copy(
            cinemaState = state.cinemaState.copy(sourceUrl = "bad url with space"),
        )
        assertTrue(coordinator.availableObjects(invalidUrlState).none { it.kind == SpatialObjectKind.MEDIA_ASSET })
        assertNull(SpaceWorkspaceBridge.cinemaMediaObjectId(invalidUrlState.cinemaState))
    }

    @Test
    fun sceneSwitchPreservesPlaybackAndPendingDecisionWithoutAutoApproval() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val pending = PendingDecision("approval:req-scene", "b".repeat(64))
        val targetPack = state.environmentPacks.first { it.id != state.activeEnvironmentPackId }.id

        val switched = coordinator.switchScene(
            state = state,
            targetSceneId = targetPack,
            pendingDecision = pending,
        )
        assertEquals(targetPack, switched.activeSceneId)
        assertTrue(switched.preservedScenes.containsKey(state.activeEnvironmentPackId))
        val preserved = switched.preservedScenes.getValue(state.activeEnvironmentPackId)
        assertEquals(2_400L, preserved.playback!!.positionMs)
        assertEquals(pending, preserved.pendingDecision)
        assertTrue(preserved.playback!!.wasPlaying)

        val changedState = reduced(
            state,
            listOf(
                WorkspaceAction.SwitchSceneOnly(targetPack),
                WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, false),
                WorkspaceAction.UpdateCinemaState { it.copy(positionMs = 0L, isPlaying = true) },
            ),
        )
        val back = coordinator.switchScene(
            state = changedState,
            targetSceneId = state.activeEnvironmentPackId,
            pendingDecision = null,
        )
        assertEquals(state.activeEnvironmentPackId, back.activeSceneId)
        val actions = SpaceLayoutLifecycleCoordinator.actionsForScene(changedState, back)
        assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
        val restored = reduced(changedState, actions)
        assertEquals(state.openWindowIds, restored.openWindowIds)
        assertEquals(2_400L, restored.cinemaState.positionMs)
        assertFalse(restored.cinemaState.isPlaying)
        assertTrue(restored.leftWingVisible)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, restored.rightWingModule)
    }

    @Test
    fun sceneSwitchToSameSceneIsNoOp() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val same = coordinator.switchScene(state, state.activeEnvironmentPackId)
        assertEquals(state.activeEnvironmentPackId, same.activeSceneId)
        assertTrue(same.preservedScenes.isEmpty())
    }

    @Test
    fun snapshotDegradationIsSurfacedInUiState() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        coordinator.markSnapshotDegraded(SpaceDecodeFailure.MALFORMED)
        val ui = coordinator.uiState.value
        assertEquals(SpaceDecodeFailure.MALFORMED, ui.snapshotLoadFailure)
        assertFalse(ui.online)
        assertTrue(ui.hasNotice)
        coordinator.reset()
        assertNull(coordinator.uiState.value.snapshotLoadFailure)
        assertFalse(coordinator.uiState.value.hasNotice)
    }

    @Test
    fun storeWiringAppliesReentryThroughReducerAndResets() {
        try {
            SpatialWorkspaceStore.reset()
            SpatialWorkspaceStore.dispatch(
                WorkspaceAction.OpenAuxWindow(
                    containerId = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
                    form = WorkspaceContainerForm.PLANAR,
                ),
            )
            val snapshot = SpatialWorkspaceStore.captureSpaceLeaveSnapshot(
                trigger = SpaceLeaveTrigger.HOME,
                nowMs = nowMs,
                snapshotId = "leave-store-1",
                pendingDecision = SpatialWorkspaceStore.pendingSpaceDecision("req-store"),
            )
            assertNotNull(snapshot.pendingDecision)
            assertTrue(snapshot.layout.windows.any { it.containerId == WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR })
            val availability = SpatialWorkspaceStore.resolveSpaceAvailability(
                pendingDecision = snapshot.pendingDecision,
                hostOnline = true,
            )
            assertEquals(ReentryAvailability.PENDING_DECISION, availability)
            val result = SpatialWorkspaceStore.reenterSpace(
                snapshot = snapshot,
                availability = availability,
                nowMs = nowMs + 500L,
            )
            assertEquals(ReentryStatus.PENDING_DECISION_HELD, result.outcome.status)
            SpatialWorkspaceStore.dispatch(
                WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR),
            )
            val actions = SpatialWorkspaceStore.spaceReentryActions(result.outcome)
            assertTrue(actions.any { it is WorkspaceAction.OpenAuxWindow })
            assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
            actions.forEach { SpatialWorkspaceStore.dispatch(it) }
            assertTrue(
                SpatialWorkspaceStore.state.value.openWindowIds.contains(
                    WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
                ),
            )
            assertEquals(
                ReentryStatus.PENDING_DECISION_HELD,
                SpatialWorkspaceStore.spaceReentry.value.status,
            )
            assertTrue(SpatialWorkspaceStore.spaceReentry.value.pendingDecisionHeld)
            SpatialWorkspaceStore.reset()
            assertNull(SpatialWorkspaceStore.spaceReentry.value.status)
            assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), SpatialWorkspaceStore.state.value.openWindowIds)
        } finally {
            SpatialWorkspaceStore.reset()
        }
    }

    // --- SPACE-04: a stored decision is history until the live workspace confirms it. ---

    private fun targetWithoutPending(): WorkspaceState = WorkspaceState.initial().copy(
        openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
        leftWingVisible = false,
        cinemaState = workspaceWithState().cinemaState,
    )

    @Test
    fun storedPendingDecisionIsNotHeldAfterRestartWhenLiveWorkspaceNoLongerReportsIt() {
        // Process A: leaves while an approval is pending, so the stored snapshot records it.
        val pending = PendingDecision("approval:req-old", "a".repeat(64))
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = workspaceWithState(),
            snapshotId = "leave-restart",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        assertNotNull(stored.pendingDecision)
        val persisted = SpaceSnapshotPrefsCodec.decode(SpaceSnapshotPrefsCodec.VERSION, SpaceSnapshotPrefsCodec.encode(stored))
        assertTrue(persisted is SpaceSnapshotLoadResult.Loaded)

        // Process B: fresh coordinator, live workspace reports no pending decision.
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val target = targetWithoutPending()
        val availability = coordinator.resolveAvailability(target, pendingDecision = null, hostOnline = true)
        assertEquals(ReentryAvailability.ONLINE, availability)
        val outcome = coordinator.reenter(target, (persisted as SpaceSnapshotLoadResult.Loaded).snapshot, availability, nowMs + 1_000L)
            .outcome

        assertEquals(ReentryStatus.RESTORED, outcome.status)
        assertNull(outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertFalse(outcome.effects.contains(SpaceReentryEffect.HOLD_PENDING_DECISION))
        assertEquals(stored.snapshotId, outcome.retainedSnapshot!!.snapshotId)
        assertNull(outcome.retainedSnapshot!!.pendingDecision)
        assertEquals(stored.layout, outcome.retainedSnapshot!!.layout)
        val ui = coordinator.uiState.value
        assertFalse(ui.pendingDecisionHeld)
        assertEquals(ReentryStatus.RESTORED, ui.status)

        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
        assertTrue(actions.none { it is WorkspaceAction.SubmitPrompt })
        assertEquals(workspaceWithState().openWindowIds, reduced(target, actions).openWindowIds)
    }

    @Test
    fun storedPendingDecisionDifferentFromLiveOneIsClearedAndNeverHeldOrTriggered() {
        val stale = PendingDecision("approval:req-old", "a".repeat(64))
        val live = PendingDecision("approval:req-new", "b".repeat(64))
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = workspaceWithState(),
            snapshotId = "leave-replaced",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = stale,
        )
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val target = targetWithoutPending()
        val availability = coordinator.resolveAvailability(target, live, hostOnline = true)
        assertEquals(ReentryAvailability.PENDING_DECISION, availability)
        val outcome = coordinator.reenter(target, stored, availability, nowMs + 1_000L).outcome

        // The snapshot no longer carries the decision the live workspace reports, so the engine
        // falls back to safe defaults instead of holding or replaying either one.
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, outcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, outcome.degradedReason)
        assertNull(outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertFalse(outcome.effects.contains(SpaceReentryEffect.HOLD_PENDING_DECISION))
        assertNull(outcome.retainedSnapshot!!.pendingDecision)
        assertFalse(coordinator.uiState.value.pendingDecisionHeld)
        assertFalse(coordinator.uiState.value.autoPlay)

        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        assertTrue(actions.none { it is WorkspaceAction.ApproveActiveAgent })
        assertTrue(actions.none { it is WorkspaceAction.SubmitPrompt })
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), reduced(target, actions).openWindowIds)
    }

    @Test
    fun offlineReentryClearsStaleStoredDecisionAndKeepsPositionsOnly() {
        val stale = PendingDecision("approval:req-offline-stale", "c".repeat(64))
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = workspaceWithState(),
            snapshotId = "leave-offline-stale",
            trigger = SpaceLeaveTrigger.HOME,
            nowMs = nowMs,
            pendingDecision = stale,
        )
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val target = targetWithoutPending()
        val availability = coordinator.resolveAvailability(target, pendingDecision = null, hostOnline = false)
        val outcome = coordinator.reenter(target, stored, availability, nowMs + 1_000L).outcome

        assertEquals(ReentryStatus.OFFLINE_RETAINED, outcome.status)
        assertFalse(outcome.online)
        assertNull(outcome.selectedObject)
        assertNull(outcome.playback)
        assertNull(outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertTrue(outcome.effects.contains(SpaceReentryEffect.SURFACE_OFFLINE))
        assertTrue(outcome.effects.contains(SpaceReentryEffect.RETAIN_SNAPSHOT))
        assertFalse(outcome.effects.contains(SpaceReentryEffect.HOLD_PENDING_DECISION))
        // Positions are retained for a later online restore; control is not.
        assertEquals(stored.layout, outcome.retainedSnapshot!!.layout)
        assertNull(outcome.retainedSnapshot!!.pendingDecision)
        assertNull(outcome.retainedSnapshot!!.playback)
        assertNull(outcome.retainedSnapshot!!.selectedObject)

        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome).isEmpty())
        val ui = coordinator.uiState.value
        assertFalse(ui.online)
        assertFalse(ui.pendingDecisionHeld)
        assertEquals(ReentryStatus.OFFLINE_RETAINED, ui.status)
    }

    @Test
    fun resetForgetsReReadPendingDecisionSoStoredDecisionsStayStale() {
        val pending = PendingDecision("approval:req-before-reset", "d".repeat(64))
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = workspaceWithState(),
            snapshotId = "leave-reset",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val target = targetWithoutPending()
        assertEquals(
            ReentryAvailability.PENDING_DECISION,
            coordinator.resolveAvailability(target, pending, hostOnline = true),
        )
        assertEquals(pending, coordinator.reenter(target, stored, ReentryAvailability.PENDING_DECISION, nowMs + 1L).outcome.pendingDecision)

        coordinator.reset()
        assertEquals(ReentryAvailability.ONLINE, coordinator.resolveAvailability(target, null, hostOnline = true))
        val afterReset = coordinator.reenter(target, stored, ReentryAvailability.ONLINE, nowMs + 2_000L).outcome
        assertEquals(ReentryStatus.RESTORED, afterReset.status)
        assertNull(afterReset.pendingDecision)
        assertFalse(afterReset.alreadyApplied)
        assertFalse(coordinator.uiState.value.pendingDecisionHeld)
    }

    @Test
    fun repeatedRestoreAppliesNoCinemaOrWindowActionOnceTheWorkspaceAlreadyMatches() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val source = workspaceWithState()
        val stored = capture(coordinator, source)
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            cinemaState = source.cinemaState,
        )
        val first = coordinator.reenter(target, stored, ReentryAvailability.ONLINE, nowMs + 1_000L).outcome
        val firstActions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, first)
        assertEquals(1, firstActions.count { it is WorkspaceAction.UpdateCinemaState })
        val restored = reduced(target, firstActions)
        assertFalse(restored.cinemaState.isPlaying)
        assertEquals(2_400L, restored.cinemaState.positionMs)

        // A second pass over an already matching workspace must not re-issue any action.
        val secondActions = SpaceLayoutLifecycleCoordinator.actionsForReentry(restored, first)
        assertTrue(secondActions.toString(), secondActions.isEmpty())
    }

    @Test
    fun tenRoundForegroundBackgroundAndRestartReplayHasNoDuplicatesStaleApprovalsOrMisfires() {
        val cinema = CinemaPlaybackState(
            isPlaying = true,
            positionMs = 2_400L,
            durationMs = 9_000L,
            sourceUrl = "https://cdn.example.test/replay.mp4",
            activeTitle = "Replay Clip",
        )
        val baseWindows = setOf(
            WorkspaceContainerId.MAIN_PLANAR,
            WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            WorkspaceContainerId.AUX_LOG_PLANAR,
        )
        fun leaveState(round: Int): WorkspaceState {
            val fresh = WorkspaceState.initial().copy(
                openWindowIds = baseWindows + if (round % 2 == 1) {
                    setOf(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC)
                } else {
                    emptySet()
                },
                leftWingModule = if (round % 3 == 0) WingSlotModule.CINEMA_NOW_PLAYING else WingSlotModule.AGENT_QUEUE,
                rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
                leftWingVisible = round % 4 != 0,
                rightWingVisible = round % 2 == 0,
                cinemaState = cinema,
            )
            return WorkspaceReducer.reduce(fresh, WorkspaceAction.SelectAgent(if (round % 2 == 0) "coder" else "architect"))
        }
        fun pendingAtLeave(round: Int): PendingDecision? =
            if (round == 3 || round == 7) PendingDecision("approval:req-$round", "$round".repeat(64)) else null
        // Decision the next process reports as live when it restores what `round - 1` stored.
        fun liveAtRestore(round: Int): PendingDecision? = when (round) {
            4 -> pendingAtLeave(3)
            5 -> PendingDecision("approval:req-5-new", "5".repeat(64))
            else -> null
        }
        fun isRestoreAction(action: WorkspaceAction): Boolean = when (action) {
            is WorkspaceAction.OpenAuxWindow,
            is WorkspaceAction.CloseAuxWindow,
            is WorkspaceAction.BindWingSlot,
            is WorkspaceAction.SetWingVisible,
            is WorkspaceAction.SelectAgent,
            is WorkspaceAction.UpdateCinemaState,
            -> true
            else -> false
        }
        fun assertNoMisfire(actions: List<WorkspaceAction>) {
            actions.forEach { assertTrue("unexpected action $it", isRestoreAction(it)) }
            val opened = actions.filterIsInstance<WorkspaceAction.OpenAuxWindow>().map { it.containerId }
            assertEquals("duplicate window open in $opened", opened.size, opened.toSet().size)
            assertTrue(actions.count { it is WorkspaceAction.UpdateCinemaState } <= 1)
        }
        fun assertRestoredToLeaveOf(round: Int, state: WorkspaceState) {
            val left = leaveState(round)
            assertEquals(left.openWindowIds, state.openWindowIds)
            assertEquals(left.activeAgentId, state.activeAgentId)
            assertEquals(left.leftWingModule, state.leftWingModule)
            assertEquals(left.rightWingModule, state.rightWingModule)
            assertEquals(left.leftWingVisible, state.leftWingVisible)
            assertEquals(left.rightWingVisible, state.rightWingVisible)
            assertEquals(2_400L, state.cinemaState.positionMs)
            assertFalse(state.cinemaState.isPlaying)
        }

        // Device storage, shared by every "process" started below.
        var persistedVersion: Int? = null
        var persistedPayload: String? = null
        val restoredRounds = mutableListOf<Int>()

        for (round in 1..10) {
            // ---- Fresh process: new coordinator, new lifecycle controller, default workspace. ----
            if (round == 9) persistedPayload = persistedPayload!!.dropLast(40)
            val coordinator = SpaceLayoutLifecycleCoordinator()
            var state = WorkspaceState.initial().copy(
                openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
                leftWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
                rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
                leftWingVisible = false,
                rightWingVisible = true,
                cinemaState = cinema,
            )
            val applied = mutableListOf<WorkspaceAction>()
            var livePending = liveAtRestore(round)
            var hostOnline = round != 6
            var now = nowMs + round * 60_000L
            var saves = 0
            var loads = 0
            val controller = SpaceLifecycleController(
                loadSnapshot = {
                    loads += 1
                    SpaceSnapshotPrefsCodec.decode(persistedVersion, persistedPayload)
                },
                saveSnapshot = { snapshot ->
                    saves += 1
                    persistedVersion = SpaceSnapshotPrefsCodec.VERSION
                    persistedPayload = SpaceSnapshotPrefsCodec.encode(snapshot)
                },
                captureSnapshot = { trigger, timestamp, snapshotId, pending ->
                    coordinator.captureLeaveSnapshot(state, snapshotId, trigger, timestamp, pendingDecision = pending)
                },
                pendingDecision = { livePending },
                hostOnline = { hostOnline },
                resolveAvailability = { pending, online -> coordinator.resolveAvailability(state, pending, online) },
                reenter = { snapshot, availability, timestamp -> coordinator.reenter(state, snapshot, availability, timestamp) },
                actionsForReentry = { outcome -> SpaceLayoutLifecycleCoordinator.actionsForReentry(state, outcome) },
                degradedActions = { SpaceLayoutLifecycleCoordinator.actionsForDegradedState(state) },
                applyActions = { actions ->
                    applied += actions
                    actions.filterIsInstance<WorkspaceAction.OpenAuxWindow>().forEach {
                        assertFalse("re-opening an already open window ${it.containerId}", it.containerId in state.openWindowIds)
                    }
                    actions.forEach { state = WorkspaceReducer.reduce(state, it) }
                },
                markDegraded = { coordinator.markSnapshotDegraded(it) },
                nowMs = { now },
            )

            // Background then foreground before preferences are restored: no re-entry, no leave snapshot written.
            controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
            now += 1_000L
            controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
            assertEquals(0, loads)
            assertEquals(0, saves)
            assertTrue(applied.isEmpty())

            // Preferences restored: the process re-enters from whatever the previous one stored.
            controller.onPrefsRestored()
            assertEquals(1, loads)
            val ui = coordinator.uiState.value
            when (round) {
                1 -> {
                    assertEquals(SpaceSnapshotLoadResult.Absent, SpaceSnapshotPrefsCodec.decode(persistedVersion, persistedPayload))
                    assertNull(controller.lastReentryStatus)
                    assertTrue(applied.isEmpty())
                    assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), state.openWindowIds)
                }

                5 -> {
                    // Live decision that the stored leave never recorded: safe defaults, nothing held.
                    assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, controller.lastReentryStatus)
                    assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, ui.degradedReason)
                    assertFalse(ui.pendingDecisionHeld)
                    assertNoMisfire(applied)
                    assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), state.openWindowIds)
                    assertEquals(WingSlotModule.AGENT_QUEUE, state.leftWingModule)
                    assertEquals(WingSlotModule.ENVIRONMENT_CONTROLS, state.rightWingModule)
                }

                6 -> {
                    // Offline: positions retained, nothing applied or held, never shown as online.
                    assertEquals(ReentryStatus.OFFLINE_RETAINED, controller.lastReentryStatus)
                    assertFalse(ui.online)
                    assertFalse(ui.pendingDecisionHeld)
                    assertTrue(applied.isEmpty())
                    assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), state.openWindowIds)
                    hostOnline = true
                    controller.onHostConnectivityChanged()
                    assertEquals(ReentryStatus.RESTORED, controller.lastReentryStatus)
                    assertTrue(coordinator.uiState.value.online)
                    assertFalse(coordinator.uiState.value.pendingDecisionHeld)
                    assertNoMisfire(applied)
                    assertRestoredToLeaveOf(5, state)
                    restoredRounds += round
                }

                9 -> {
                    // Truncated stored payload: surfaced, safe defaults applied, workspace usable.
                    assertEquals(SpaceDecodeFailure.MALFORMED, ui.snapshotLoadFailure)
                    assertNull(controller.lastReentryStatus)
                    assertTrue(ui.hasNotice)
                    assertNoMisfire(applied)
                    assertTrue(applied.any { it is WorkspaceAction.BindWingSlot })
                    assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), state.openWindowIds)
                    assertEquals(WingSlotModule.AGENT_QUEUE, state.leftWingModule)
                    assertEquals(WingSlotModule.ENVIRONMENT_CONTROLS, state.rightWingModule)
                    assertTrue(state.leftWingVisible)
                    assertTrue(state.rightWingVisible)
                }

                else -> {
                    val expectedStatus = if (round == 4) ReentryStatus.PENDING_DECISION_HELD else ReentryStatus.RESTORED
                    assertEquals(expectedStatus, controller.lastReentryStatus)
                    assertTrue(ui.online)
                    assertNull(ui.snapshotLoadFailure)
                    assertFalse(ui.autoPlay)
                    // Round 4 re-reads the decision round 3 stored; round 8 finds it gone.
                    assertEquals(round == 4, ui.pendingDecisionHeld)
                    assertNoMisfire(applied)
                    assertRestoredToLeaveOf(round - 1, state)
                    restoredRounds += round
                }
            }
            assertTrue(applied.none { it is WorkspaceAction.ApproveActiveAgent })
            assertTrue(applied.none { it is WorkspaceAction.SubmitPrompt })

            // Back to work (media already paused), then background: PAUSE then STOP write one leave snapshot.
            state = leaveState(round).copy(cinemaState = cinema.copy(isPlaying = false))
            livePending = pendingAtLeave(round)
            now += 2_000L
            controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
            now += 3_000L
            controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
            assertEquals(1, saves)
            val stored = SpaceSnapshotPrefsCodec.decode(persistedVersion, persistedPayload)
            assertTrue("round $round stored $stored", stored is SpaceSnapshotLoadResult.Loaded)
            val storedSnapshot = (stored as SpaceSnapshotLoadResult.Loaded).snapshot
            assertEquals(leaveState(round).openWindowIds, storedSnapshot.layout.windows.map { it.containerId }.toSet())
            assertEquals(livePending, storedSnapshot.pendingDecision)
            assertEquals(SpaceLeaveTrigger.FOCUS_LOST, storedSnapshot.trigger)

            // Foreground again in the same process: the workspace already matches, nothing re-fires.
            applied.clear()
            val loadsBeforeResume = loads
            now += 4_000L
            controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
            assertEquals(loadsBeforeResume + 1, loads)
            assertEquals("round $round re-applied $applied", emptyList<WorkspaceAction>(), applied)
            assertFalse(coordinator.uiState.value.autoPlay)
            assertFalse(state.cinemaState.isPlaying)
        }
        assertEquals(listOf(2, 3, 4, 6, 7, 8, 10), restoredRounds)
        val final = SpaceSnapshotPrefsCodec.decode(persistedVersion, persistedPayload)
        assertTrue(final is SpaceSnapshotLoadResult.Loaded)
        assertNull((final as SpaceSnapshotLoadResult.Loaded).snapshot.pendingDecision)
    }

    @Test
    fun reentryEngineContractDirectlyMatchesCoordinatorOutput() {
        val state = workspaceWithState()
        val snapshot = capture(SpaceLayoutLifecycleCoordinator(), state)
        val request = SpaceReentryRequest(
            snapshot = snapshot,
            availability = ReentryAvailability.ONLINE,
            availableObjects = SpaceLayoutLifecycleCoordinator().availableObjects(state),
            nowMs = nowMs + 100L,
        )
        val direct = SpaceReentryEngine.reenter(SpaceReentrySession(), request)
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val viaCoordinator = coordinator.reenter(state, snapshot, ReentryAvailability.ONLINE, nowMs + 100L)
        assertEquals(direct.outcome.status, viaCoordinator.outcome.status)
        assertEquals(direct.outcome.effects, viaCoordinator.outcome.effects)
        assertEquals(direct.outcome.layout, viaCoordinator.outcome.layout)
    }

    // --- F1: a changed live digest must never reuse a cached outcome or a cached degrade. ---

    @Test
    fun changedLiveDigestNeverReusesCachedPendingDecisionAndMatchingRestoresAgain() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val storedPending = PendingDecision("approval:req-digest", "a".repeat(64))
        val stored = coordinator.captureLeaveSnapshot(
            state = workspaceWithState(),
            snapshotId = "leave-digest",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = storedPending,
        )
        val target = targetWithoutPending()
        for (round in 0 until 20) {
            val live = PendingDecision("approval:req-digest", "%064x".format(round))
            val availability = coordinator.resolveAvailability(target, live, hostOnline = true)
            assertEquals(ReentryAvailability.PENDING_DECISION, availability)
            val outcome = coordinator.reenter(target, stored, availability, nowMs + 1_000L).outcome
            assertNull("round $round held a stale decision", outcome.pendingDecision)
            assertNull("round $round retained a stale decision", outcome.retainedSnapshot?.pendingDecision)
            assertFalse(coordinator.uiState.value.pendingDecisionHeld)
        }
        // A later confirmed match must restore instead of sticking on an earlier degrade.
        val availability = coordinator.resolveAvailability(target, storedPending, hostOnline = true)
        val outcome = coordinator.reenter(target, stored, availability, nowMs + 2_000L).outcome
        assertEquals(ReentryStatus.PENDING_DECISION_HELD, outcome.status)
        assertEquals(storedPending, outcome.pendingDecision)
        assertTrue(coordinator.uiState.value.pendingDecisionHeld)
    }

    // --- F2: an unsynced built-in agent must never resurrect a stored decision. ---

    @Test
    fun unsyncedDefaultAgentNeverResurrectsOrWritesBackStoredPendingAcrossResumes() {
        val pending = PendingDecision("approval:req-restart", "e".repeat(64))
        val leave = WorkspaceReducer.reduce(workspaceWithState(), WorkspaceAction.SelectAgent("coder"))
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = leave,
            snapshotId = "leave-restart-f2",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        assertEquals("coder", stored.selectedObject!!.id)
        var persisted = SpaceSnapshotPrefsCodec.encode(stored)
        val coordinator = SpaceLayoutLifecycleCoordinator()
        var state = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingVisible = false,
            cinemaState = leave.cinemaState,
        )
        val controller = SpaceLifecycleController(
            loadSnapshot = { SpaceSnapshotPrefsCodec.decode(SpaceSnapshotPrefsCodec.VERSION, persisted) },
            saveSnapshot = { persisted = SpaceSnapshotPrefsCodec.encode(it) },
            captureSnapshot = { trigger, timestamp, snapshotId, decision ->
                coordinator.captureLeaveSnapshot(state, snapshotId, trigger, timestamp, pendingDecision = decision)
            },
            pendingDecision = { coordinator.pendingDecisionFor(state) },
            hostOnline = { true },
            resolveAvailability = { decision, online -> coordinator.resolveAvailability(state, decision, online) },
            reenter = { snapshot, availability, timestamp -> coordinator.reenter(state, snapshot, availability, timestamp) },
            actionsForReentry = { outcome -> SpaceLayoutLifecycleCoordinator.actionsForReentry(state, outcome) },
            degradedActions = { SpaceLayoutLifecycleCoordinator.actionsForDegradedState(state) },
            applyActions = { actions -> actions.forEach { state = WorkspaceReducer.reduce(state, it) } },
            markDegraded = { coordinator.markSnapshotDegraded(it) },
            nowMs = { nowMs + 1_000L },
        )
        controller.onPrefsRestored()
        for (round in 0 until 12) {
            controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
            assertFalse("round $round held a decision", coordinator.uiState.value.pendingDecisionHeld)
        }
        controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
        controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
        val reloaded = SpaceSnapshotPrefsCodec.decode(SpaceSnapshotPrefsCodec.VERSION, persisted)
        assertTrue(reloaded is SpaceSnapshotLoadResult.Loaded)
        assertNull((reloaded as SpaceSnapshotLoadResult.Loaded).snapshot.pendingDecision)
    }

    // --- F4: strict digests, plain-text identities and non-negative geometry. ---

    @Test
    fun nonHexDigestUnsafeIdentityAndNegativeGeometryNeverSurviveReentry() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val base = capture(coordinator, workspaceWithState())
        val target = targetWithoutPending()
        for (digest in listOf("x", "a".repeat(63), "a".repeat(65), "z".repeat(64))) {
            val pending = PendingDecision("approval:req-bad", digest)
            val availability = coordinator.resolveAvailability(target, pending, hostOnline = true)
            val outcome = coordinator.reenter(target, base.copy(pendingDecision = pending), availability, nowMs + 1_000L).outcome
            assertNull("digest $digest survived", outcome.pendingDecision)
            assertNull("digest $digest was retained", outcome.retainedSnapshot?.pendingDecision)
            assertFalse(coordinator.uiState.value.pendingDecisionHeld)
        }
        for (id in listOf("leave\u0000", "leave\u0007", "leave\u007F", "leave\uD83D", "leave\uDE00")) {
            val outcome = coordinator.reenter(target, base.copy(snapshotId = id), ReentryAvailability.ONLINE, nowMs + 1_000L).outcome
            assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, outcome.status)
            assertNull(outcome.retainedSnapshot)
            assertNull(outcome.pendingDecision)
        }
        val negative = base.copy(
            layout = base.layout.copy(
                windows = base.layout.windows.map { it.copy(rect = it.rect.copy(x = -64, y = -32)) },
            ),
        )
        val outcome = coordinator.reenter(target, negative, ReentryAvailability.ONLINE, nowMs + 1_000L).outcome
        assertTrue(outcome.layout.windows.none { it.rect.x < 0 || it.rect.y < 0 })
        outcome.retainedSnapshot?.let { retained ->
            assertTrue(retained.layout.windows.none { it.rect.x < 0 || it.rect.y < 0 })
        }
    }

    // --- F1: a degraded record invalidates the confirmed decision and the applied session. ---

    @Test
    fun markSnapshotDegradedForcesTheSameSnapshotToRestoreAgainAndThenStaysIdempotent() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val stored = capture(coordinator, workspaceWithState())
        val target = targetWithoutPending()
        val first = coordinator.reenter(target, stored, ReentryAvailability.ONLINE, nowMs + 1_000L).outcome
        val restored = reduced(target, SpaceLayoutLifecycleCoordinator.actionsForReentry(target, first))
        assertEquals(workspaceWithState().openWindowIds, restored.openWindowIds)

        // A damaged record forces safe defaults, which close every auxiliary window.
        val afterDegraded = reduced(restored, SpaceLayoutLifecycleCoordinator.actionsForDegradedState(restored))
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), afterDegraded.openWindowIds)
        coordinator.markSnapshotDegraded(SpaceDecodeFailure.MALFORMED)

        // Restoring the very same snapshot must apply in full again, not replay a cached outcome.
        val again = coordinator.reenter(afterDegraded, stored, ReentryAvailability.ONLINE, nowMs + 2_000L).outcome
        assertFalse(again.alreadyApplied)
        val againActions = SpaceLayoutLifecycleCoordinator.actionsForReentry(afterDegraded, again)
        assertTrue(againActions.any { it is WorkspaceAction.OpenAuxWindow })
        assertEquals(workspaceWithState().openWindowIds, reduced(afterDegraded, againActions).openWindowIds)

        // Only the repeat after that stays idempotent.
        val third = coordinator.reenter(afterDegraded, stored, ReentryAvailability.ONLINE, nowMs + 3_000L).outcome
        assertTrue(third.alreadyApplied)
        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForReentry(afterDegraded, third).isEmpty())
    }

    @Test
    fun markSnapshotDegradedDropsThePreviouslyConfirmedPendingDecision() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val pending = PendingDecision("approval:req-degraded", "a".repeat(64))
        val stored = coordinator.captureLeaveSnapshot(
            state = workspaceWithState(),
            snapshotId = "leave-degraded-pending",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        val target = targetWithoutPending()
        assertEquals(
            ReentryAvailability.PENDING_DECISION,
            coordinator.resolveAvailability(target, pending, hostOnline = true),
        )
        assertEquals(
            pending,
            coordinator.reenter(target, stored, ReentryAvailability.PENDING_DECISION, nowMs + 1_000L).outcome.pendingDecision,
        )

        coordinator.markSnapshotDegraded(SpaceDecodeFailure.MALFORMED)
        val outcome = coordinator.reenter(target, stored, ReentryAvailability.ONLINE, nowMs + 2_000L).outcome
        assertEquals(ReentryStatus.RESTORED, outcome.status)
        assertNull(outcome.pendingDecision)
        assertNull(outcome.retainedSnapshot?.pendingDecision)
        assertFalse(coordinator.uiState.value.pendingDecisionHeld)
    }

    // --- F4: wing identities, U+0085, uppercase digests and out-of-bounds geometry. ---

    @Test
    fun wingIdentityNextLineUppercaseDigestAndOutOfBoundsGeometryNeverReachARetainedSnapshot() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val base = capture(coordinator, workspaceWithState())
        val target = targetWithoutPending()
        val wingObject = SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "left-wing")
        for (bad in listOf("wing\u0000", "wing\u001B", "wing\u0085", "wing\uD83D", "wing\uDE00")) {
            val snapshot = base.copy(
                layout = base.layout.copy(
                    wings = base.layout.wings.map { wing ->
                        if (wing.side == WingSlotSide.LEFT) wing.copy(objectId = wingObject.copy(source = bad)) else wing
                    },
                ),
            )
            val outcome = coordinator.reenter(target, snapshot, ReentryAvailability.ONLINE, nowMs + 1_000L).outcome
            assertEquals("wing identity $bad survived", ReentryStatus.DEGRADED_SAFE_DEFAULT, outcome.status)
            assertNull(outcome.retainedSnapshot)
        }
        for (digest in listOf("A".repeat(64), "a".repeat(63), "z".repeat(64))) {
            val pending = PendingDecision("approval:req-upper", digest)
            coordinator.resolveAvailability(target, pending, hostOnline = true)
            val outcome = coordinator.reenter(
                target,
                base.copy(pendingDecision = pending),
                ReentryAvailability.PENDING_DECISION,
                nowMs + 1_000L,
            ).outcome
            assertNull("digest $digest survived", outcome.pendingDecision)
            assertNull("digest $digest was retained", outcome.retainedSnapshot?.pendingDecision)
            assertFalse(coordinator.uiState.value.pendingDecisionHeld)
        }
        val inBounds = base.layout.windows.first().rect
        for (rect in listOf(
            inBounds.copy(x = -1),
            inBounds.copy(x = 1921),
            inBounds.copy(x = Int.MAX_VALUE),
            inBounds.copy(width = Int.MAX_VALUE),
        )) {
            val snapshot = base.copy(
                layout = base.layout.copy(windows = base.layout.windows.map { it.copy(rect = rect) }),
            )
            val outcome = coordinator.reenter(target, snapshot, ReentryAvailability.ONLINE, nowMs + 1_000L).outcome
            assertEquals("rect $rect survived", ReentryStatus.DEGRADED_SAFE_DEFAULT, outcome.status)
            assertNull(outcome.retainedSnapshot)
        }
    }

    // --- F5: duplicate leave capture writes once; a failed apply restores on the next re-entry. ---

    @Test
    fun duplicateLeaveCaptureCapturesOnceAndFailedApplyRestoresOnNextReentry() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val state = workspaceWithState()
        val first = coordinator.captureLeaveSnapshot(state, "leave-dedupe", SpaceLeaveTrigger.FOCUS_LOST, nowMs)
        val second = coordinator.captureLeaveSnapshot(state, "leave-dedupe", SpaceLeaveTrigger.FOCUS_LOST, nowMs)
        assertEquals(first, second)
        assertEquals(1, coordinator.leaveCaptureCount)

        val target = targetWithoutPending()
        val stored = capture(coordinator, state)
        var applied = 0
        var attempts = 0
        val failed = runCatching {
            coordinator.reenterAndApply(target, stored, ReentryAvailability.ONLINE, nowMs + 1_000L) {
                attempts += 1
                throw IllegalStateException("apply failed")
            }
        }
        assertTrue(failed.isFailure)
        assertEquals(1, attempts)

        val retry = coordinator.reenterAndApply(target, stored, ReentryAvailability.ONLINE, nowMs + 1_000L) { actions ->
            applied += actions.size
        }
        assertFalse(retry.outcome.alreadyApplied)
        assertTrue(applied > 0)
        assertTrue(
            SpaceLayoutLifecycleCoordinator.actionsForReentry(target, retry.outcome)
                .any { it is WorkspaceAction.OpenAuxWindow },
        )
    }

    // --- Tagged `sw-inst/v1` instances: capture, availability and offline restore wiring ---

    @Test
    fun taggedInstancesCaptureAsDistinctInstanceObjectsAndAreAvailable() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val firstStream = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        val secondStream = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(
                WorkspaceContainerId.MAIN_PLANAR,
                firstStream,
                secondStream,
                WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            ),
        )
        val snapshot = capture(coordinator, state)
        val firstObject = SpaceWorkspaceBridge.instanceObjectId(state, firstStream)!!
        val secondObject = SpaceWorkspaceBridge.instanceObjectId(state, secondStream)!!
        assertTrue(firstObject.id.startsWith(SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX))
        assertNotEquals(firstObject, secondObject)
        assertEquals(firstObject, snapshot.layout.window(firstStream)?.objectId)
        assertEquals(secondObject, snapshot.layout.window(secondStream)?.objectId)
        assertNotEquals(
            SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.AUX_LOG_PLANAR),
            firstObject,
        )
        // The legacy capture path binds the very same `sw-inst/v1` object for each tagged window.
        assertEquals(
            snapshot.layout.windows.map { it.containerId to it.objectId }.toSet(),
            SpaceWorkspaceBridge.captureLayout(state).windows.map { it.containerId to it.objectId }.toSet(),
        )

        val available = coordinator.availableObjects(state)
        assertTrue(available.contains(firstObject))
        assertTrue(available.contains(secondObject))
        assertTrue(available.contains(SpaceWorkspaceBridge.agentObjectId(state.activeAgentId)))
        assertTrue(available.contains(SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR)))

        // Closed instances do not leak into availability.
        val closed = state.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, firstStream))
        val closedAvailable = coordinator.availableObjects(closed)
        assertTrue(closedAvailable.contains(firstObject))
        assertFalse(closedAvailable.contains(secondObject))
    }

    @Test
    fun onlineReentryRestoresTaggedInstancesThroughTheirOwnBindings() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val firstStream = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        val secondStream = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val taggedCinema = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:late-night"
        val cinema = CinemaPlaybackState(
            positionMs = 2_400L,
            durationMs = 6_000L,
            isPlaying = true,
            sourceUrl = "https://cdn.example.test/tagged.mp4",
        )
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(
                WorkspaceContainerId.MAIN_PLANAR,
                firstStream,
                secondStream,
                taggedCinema,
            ),
            cinemaState = cinema,
        )
        val snapshot = capture(coordinator, state)
        assertEquals(
            SpaceWorkspaceBridge.instanceObjectId(state, taggedCinema),
            snapshot.playback?.objectId,
        )
        // A fresh process only has the base containers open; the tagged windows come back from
        // the snapshot layout through their base business objects and are reopened by their own
        // tagged ids, never collapsed onto an untagged base container.
        val target = WorkspaceState.initial().copy(cinemaState = cinema.copy(isPlaying = false, positionMs = 0L))
        val outcome = coordinator.reenter(
            state = target,
            snapshot = snapshot,
            availability = ReentryAvailability.ONLINE,
            nowMs = nowMs + 1_000L,
        ).outcome
        assertEquals(ReentryStatus.RESTORED, outcome.status)
        assertEquals(
            setOf(WorkspaceContainerId.MAIN_PLANAR, firstStream, secondStream, taggedCinema),
            outcome.layout.windows.map { it.containerId }.toSet(),
        )
        val actions = SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome)
        val opened = actions.filterIsInstance<WorkspaceAction.OpenAuxWindow>().map { it.containerId }
        assertEquals(listOf(firstStream, secondStream, taggedCinema), opened)
        val restored = reduced(target, actions)
        assertEquals(state.openWindowIds, restored.openWindowIds)

        // Once the runtime reports the tagged cinema instance as open, its instance object is in
        // availableObjects and the instance-bound playback checkpoint is restored without auto-play.
        val liveTarget = target.copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, taggedCinema),
        )
        assertTrue(
            coordinator.availableObjects(liveTarget).contains(
                SpaceWorkspaceBridge.instanceObjectId(liveTarget, taggedCinema),
            ),
        )
        val liveOutcome = coordinator.reenter(
            state = liveTarget,
            snapshot = snapshot,
            availability = ReentryAvailability.ONLINE,
            nowMs = nowMs + 1_500L,
        ).outcome
        assertEquals(ReentryStatus.RESTORED, liveOutcome.status)
        assertEquals(snapshot.playback, liveOutcome.playback)
        val liveActions = SpaceLayoutLifecycleCoordinator.actionsForReentry(liveTarget, liveOutcome)
        assertTrue(liveActions.any { it is WorkspaceAction.UpdateCinemaState })
        val liveRestored = reduced(liveTarget, liveActions)
        assertEquals(2_400L, liveRestored.cinemaState.positionMs)
        assertEquals(6_000L, liveRestored.cinemaState.durationMs)
        assertFalse(liveRestored.cinemaState.isPlaying)

        // A tagged instance missing from the leave layout is opened by its own tagged id and the
        // untagged base container id is never substituted for it.
        val partialTarget = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR, firstStream),
        )
        val partial = coordinator.reenter(
            state = partialTarget,
            snapshot = snapshot,
            availability = ReentryAvailability.ONLINE,
            nowMs = nowMs + 2_000L,
        ).outcome
        val partialActions = SpaceLayoutLifecycleCoordinator.actionsForReentry(partialTarget, partial)
        assertEquals(
            listOf(secondStream),
            partialActions.filterIsInstance<WorkspaceAction.OpenAuxWindow>().map { it.containerId },
        )
        assertTrue(partialActions.none { it is WorkspaceAction.CloseAuxWindow })
    }

    @Test
    fun offlineReentryConnectsSpaceOfflineRestoreForTaggedInstances() {
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val taggedStream = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val taggedCinema = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:late-night"
        val localUrl = "content://media/external/video/12"
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, taggedStream, taggedCinema),
            cinemaState = CinemaPlaybackState(
                positionMs = 2_400L,
                durationMs = 6_000L,
                sourceUrl = localUrl,
            ),
        )
        val snapshot = capture(coordinator, state)
        val streamObject = SpaceWorkspaceBridge.instanceObjectId(state, taggedStream)!!
        val cinemaObject = SpaceWorkspaceBridge.instanceObjectId(state, taggedCinema)!!
        assertEquals(streamObject, snapshot.layout.window(taggedStream)?.objectId)
        assertEquals(cinemaObject, snapshot.layout.window(taggedCinema)?.objectId)
        assertEquals(cinemaObject, snapshot.playback?.objectId)

        val target = state.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR))
        val outcome = coordinator.reenter(
            state = target,
            snapshot = snapshot,
            availability = ReentryAvailability.OFFLINE,
            nowMs = nowMs + 1_000L,
        ).outcome
        assertEquals(ReentryStatus.OFFLINE_RETAINED, outcome.status)
        assertTrue(SpaceLayoutLifecycleCoordinator.actionsForReentry(target, outcome).isEmpty())

        val expected = SpaceOfflineRestore.restore(snapshot, coordinator.availableObjects(target))
        assertEquals(cinemaObject, expected.localObjects.single())
        assertTrue(expected.offlineObjects.contains(streamObject))
        assertEquals(cinemaObject, expected.playback?.objectId)
        assertEquals(2_400L, expected.playback?.positionMs)
        assertEquals(
            setOf(WorkspaceContainerId.MAIN_PLANAR, taggedStream, taggedCinema),
            expected.layout.windows.map { it.containerId }.toSet(),
        )
        // Availability comes from the live runtime, not the snapshot: with only MAIN open only
        // the base business objects are offered, and the offline restore still keeps each tagged
        // window bound through its own instance binding.
        val baseAvailable = coordinator.availableObjects(target)
        assertTrue(baseAvailable.contains(SpaceWorkspaceBridge.cinemaMediaObjectId(target.cinemaState)))
        assertTrue(baseAvailable.contains(SpaceWorkspaceBridge.containerObjectId(target, WorkspaceContainerId.AUX_LOG_PLANAR)))
        assertFalse(baseAvailable.contains(cinemaObject))
        assertFalse(baseAvailable.contains(streamObject))

        // Once the runtime reports the tagged instances as open, their `sw-inst/v1` objects join
        // `availableObjects` and the instance-bound bindings stay restorable unchanged.
        val liveTarget = target.copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, taggedStream, taggedCinema),
        )
        val liveAvailable = coordinator.availableObjects(liveTarget)
        assertTrue(liveAvailable.contains(cinemaObject))
        assertTrue(liveAvailable.contains(streamObject))
        assertEquals(expected, SpaceOfflineRestore.restore(snapshot, liveAvailable))

        // The store exposes the same offline classification for the latest offline round.
        try {
            SpatialWorkspaceStore.reset()
            SpatialWorkspaceStore.dispatch(WorkspaceAction.OpenAuxWindow(taggedStream, WorkspaceContainerForm.PLANAR))
            val storeObject = SpaceWorkspaceBridge.instanceObjectId(
                WorkspaceState.initial().copy(openWindowIds = setOf(taggedStream)),
                taggedStream,
            )!!
            val storeSnapshot = SpatialWorkspaceStore.captureSpaceLeaveSnapshot(
                trigger = SpaceLeaveTrigger.BACKGROUND,
                nowMs = nowMs,
                snapshotId = "leave-tagged-store",
            )
            assertEquals(storeObject, storeSnapshot.layout.window(taggedStream)?.objectId)
            SpatialWorkspaceStore.reenterSpace(storeSnapshot, ReentryAvailability.OFFLINE, nowMs + 1_000L)
            val storeOffline = SpatialWorkspaceStore.spaceOfflineRestore()
            assertNotNull(storeOffline)
            assertTrue(storeOffline!!.offlineObjects.contains(storeObject))
            assertEquals(storeObject, storeOffline.layout.window(taggedStream)?.objectId)
            assertTrue(SpatialWorkspaceStore.spaceAvailableObjects().contains(storeObject))
            SpatialWorkspaceStore.reset()
            assertNull(SpatialWorkspaceStore.spaceOfflineRestore())
        } finally {
            SpatialWorkspaceStore.reset()
        }

        val recorded = coordinator.lastOfflineRestore
        assertNotNull(recorded)
        assertEquals(expected.localObjects, recorded!!.localObjects)
        assertEquals(expected.offlineObjects, recorded.offlineObjects)
        assertEquals(expected.layout, recorded.layout)
        assertEquals(expected.playback, recorded.playback)

        // A non-offline round clears the offline classification again.
        coordinator.reenter(target, snapshot, ReentryAvailability.ONLINE, nowMs + 2_000L)
        assertNull(coordinator.lastOfflineRestore)

        // An expired snapshot is never reported as an offline-restorable layout.
        val expired = coordinator.reenter(
            state = target,
            snapshot = snapshot,
            availability = ReentryAvailability.OFFLINE,
            nowMs = nowMs + 31L * 60L * 1000L,
        ).outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, expired.status)
        assertNull(coordinator.lastOfflineRestore)

        // Objects offered by the runtime but not bound to an open container are never classified.
        val withoutInstanceUrl = target.copy(cinemaState = target.cinemaState.copy(sourceUrl = "https://cdn.example.test/other.mp4"))
        val otherRestore = SpaceOfflineRestore.restore(snapshot, coordinator.availableObjects(withoutInstanceUrl))
        assertNull(otherRestore.layout.window(taggedCinema))
        assertNull(otherRestore.playback)
    }
}
