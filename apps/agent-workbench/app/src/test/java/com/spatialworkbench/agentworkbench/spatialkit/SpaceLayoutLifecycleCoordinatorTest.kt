package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.ReentryAvailability
import com.spatialworkbench.agentworkbench.workspace.ReentryDegradeReason
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryEngine
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryRequest
import com.spatialworkbench.agentworkbench.workspace.SpaceReentrySession
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceWorkspaceBridge
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectKind
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val pending = coordinator.pendingDecisionFor(withActiveAwaiting)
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
}
