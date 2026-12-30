package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.platform.SpaceSnapshotLoadResult
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.ReentryAvailability
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceLifecycleControllerTest {
    private val nowMs = 5_000_000L

    private fun workspaceWithState(): WorkspaceState {
        var state = WorkspaceState.initial().copy(
            openWindowIds = setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            ),
            leftWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
            rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
            leftWingVisible = false,
            rightWingVisible = false,
            cinemaState = CinemaPlaybackState(
                isPlaying = true,
                positionMs = 1_800L,
                durationMs = 6_000L,
                sourceUrl = "https://cdn.example.test/controller.mp4",
                activeTitle = "Controller Clip",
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

    private class FakePersistence(
        var result: SpaceSnapshotLoadResult = SpaceSnapshotLoadResult.Absent,
    ) {
        val saved = mutableListOf<SpaceSnapshot>()
        var loadCount = 0

        fun load(): SpaceSnapshotLoadResult {
            loadCount += 1
            return result
        }

        fun save(snapshot: SpaceSnapshot) {
            saved += snapshot
        }
    }

    private class Harness(
        var state: WorkspaceState,
        persisted: SpaceSnapshotLoadResult = SpaceSnapshotLoadResult.Absent,
        var hostOnline: Boolean = true,
        var pending: PendingDecision? = null,
    ) {
        val persistence = FakePersistence(persisted)
        val coordinator = SpaceLayoutLifecycleCoordinator()
        val applied = mutableListOf<WorkspaceAction>()
        val degradedReasons = mutableListOf<SpaceDecodeFailure>()
        var captureCount = 0
        var now: Long = 5_000_000L

        val controller = SpaceLifecycleController(
            loadSnapshot = { persistence.load() },
            saveSnapshot = { snapshot -> persistence.save(snapshot) },
            captureSnapshot = { trigger, nowMs, snapshotId, pendingDecision ->
                captureCount += 1
                coordinator.captureLeaveSnapshot(
                    state = state,
                    snapshotId = snapshotId,
                    trigger = trigger,
                    nowMs = nowMs,
                    pendingDecision = pendingDecision,
                )
            },
            pendingDecision = { pending },
            hostOnline = { hostOnline },
            resolveAvailability = { pendingDecision, online ->
                coordinator.resolveAvailability(state, pendingDecision, online)
            },
            reenter = { snapshot, availability, nowMs ->
                coordinator.reenter(state, snapshot, availability, nowMs)
            },
            actionsForReentry = { outcome ->
                SpaceLayoutLifecycleCoordinator.actionsForReentry(state, outcome)
            },
            degradedActions = { SpaceLayoutLifecycleCoordinator.actionsForDegradedState(state) },
            applyActions = { actions -> applied += actions },
            markDegraded = { reason ->
                degradedReasons += reason
                coordinator.markSnapshotDegraded(reason)
            },
            nowMs = { now },
        )
    }

    private fun reduced(state: WorkspaceState, actions: List<WorkspaceAction>): WorkspaceState =
        actions.fold(state) { acc, action -> WorkspaceReducer.reduce(acc, action) }

    @Test
    fun earlyPauseAndStopBeforePrefsRestoredNeverWriteOrOverwriteStoredSnapshot() {
        val source = workspaceWithState()
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = source,
            snapshotId = "stored-valid",
            trigger = SpaceLeaveTrigger.HOME,
            nowMs = nowMs,
        )
        val harness = Harness(
            state = source,
            persisted = SpaceSnapshotLoadResult.Loaded(stored),
        )

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
        assertEquals(0, harness.captureCount)
        assertTrue(harness.persistence.saved.isEmpty())
        assertEquals(0, harness.persistence.loadCount)

        harness.controller.onPrefsRestored()
        assertTrue(harness.persistence.saved.isEmpty())
        assertEquals(0, harness.persistence.loadCount)

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        assertEquals(1, harness.persistence.loadCount)
        assertTrue(harness.persistence.saved.isEmpty())
    }

    @Test
    fun resumeBeforePrefsRestoredDefersReentryUntilPrefsRestoreOnce() {
        val source = workspaceWithState()
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = source,
            snapshotId = "leave-deferred",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            nowMs = nowMs,
        )
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingVisible = false,
            cinemaState = source.cinemaState,
        )
        val harness = Harness(
            state = target,
            persisted = SpaceSnapshotLoadResult.Loaded(stored),
        )

        harness.controller.syncResumed(true)
        assertEquals(0, harness.persistence.loadCount)
        assertTrue(harness.applied.isEmpty())

        harness.controller.onPrefsRestored()
        assertEquals(1, harness.persistence.loadCount)
        assertEquals(ReentryStatus.RESTORED, harness.controller.lastReentryStatus)
        assertTrue(harness.coordinator.uiState.value.online)
        val appliedCount = harness.applied.size
        assertTrue(appliedCount > 0)
        val restored = reduced(target, harness.applied)
        assertEquals(source.openWindowIds, restored.openWindowIds)
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, restored.leftWingModule)
        assertEquals(1_800L, restored.cinemaState.positionMs)
        assertFalse(restored.cinemaState.isPlaying)

        harness.controller.onPrefsRestored()
        assertEquals(1, harness.persistence.loadCount)
        assertEquals(appliedCount, harness.applied.size)
    }

    @Test
    fun pauseAndStopDeduplicateUnchangedSnapshotUntilStateChangesOrResume() {
        val harness = Harness(state = workspaceWithState())
        harness.controller.onPrefsRestored()
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        assertEquals(1, harness.persistence.loadCount)

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
        assertEquals(1, harness.persistence.saved.size)
        val first = harness.persistence.saved.single()
        assertEquals(SpaceLeaveTrigger.FOCUS_LOST, first.trigger)
        assertEquals("leave-focus_lost-$nowMs", first.snapshotId)

        harness.now = nowMs + 100L
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
        assertEquals(1, harness.persistence.saved.size)

        harness.state = WorkspaceReducer.reduce(
            harness.state,
            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR),
        )
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
        assertEquals(2, harness.persistence.saved.size)
        val second = harness.persistence.saved.last()
        assertEquals(SpaceLeaveTrigger.BACKGROUND, second.trigger)
        assertEquals("leave-background-${nowMs + 100L}", second.snapshotId)
        assertTrue(second.layout.windows.none { it.containerId == WorkspaceContainerId.AUX_LOG_PLANAR })

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        harness.now = nowMs + 500L
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
        assertEquals(3, harness.persistence.saved.size)
        assertEquals("leave-focus_lost-${nowMs + 500L}", harness.persistence.saved.last().snapshotId)
    }

    @Test
    fun resumeReentersIdempotentlyAndOfflineReentryRetriesWhenHostComesOnline() {
        val source = workspaceWithState()
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = source,
            snapshotId = "leave-controller-1",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            nowMs = nowMs,
        )
        val otherAgent = source.agents.first { it.id != source.activeAgentId }
        val blank = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingModule = WingSlotModule.TELEMETRY_SUMMARY,
            rightWingModule = WingSlotModule.ENVIRONMENT_CONTROLS,
            leftWingVisible = false,
            rightWingVisible = true,
            cinemaState = source.cinemaState,
        )
        val target = WorkspaceReducer.reduce(blank, WorkspaceAction.SelectAgent(otherAgent.id))
        val harness = Harness(
            state = target,
            persisted = SpaceSnapshotLoadResult.Loaded(stored),
            hostOnline = false,
        )

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        assertEquals(0, harness.persistence.loadCount)
        harness.controller.onPrefsRestored()
        assertEquals(1, harness.persistence.loadCount)
        assertEquals(ReentryStatus.OFFLINE_RETAINED, harness.controller.lastReentryStatus)
        assertEquals(ReentryStatus.OFFLINE_RETAINED, harness.coordinator.uiState.value.status)
        assertFalse(harness.coordinator.uiState.value.online)
        assertTrue(harness.applied.isEmpty())

        harness.controller.onHostConnectivityChanged()
        assertEquals(1, harness.persistence.loadCount)
        assertTrue(harness.applied.isEmpty())

        harness.hostOnline = true
        harness.controller.onHostConnectivityChanged()
        assertEquals(2, harness.persistence.loadCount)
        assertEquals(ReentryStatus.RESTORED, harness.controller.lastReentryStatus)
        assertTrue(harness.coordinator.uiState.value.online)
        val appliedAfterRestore = harness.applied.size
        assertTrue(harness.applied.any { it is WorkspaceAction.OpenAuxWindow })
        assertTrue(harness.applied.any { it is WorkspaceAction.BindWingSlot })
        assertTrue(harness.applied.any { it is WorkspaceAction.SetWingVisible })
        assertTrue(harness.applied.any { it is WorkspaceAction.SelectAgent })
        assertTrue(harness.applied.any { it is WorkspaceAction.UpdateCinemaState })
        assertTrue(harness.applied.none { it is WorkspaceAction.ApproveActiveAgent })
        val restored = reduced(target, harness.applied)
        assertEquals(source.openWindowIds, restored.openWindowIds)
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, restored.leftWingModule)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, restored.rightWingModule)
        assertFalse(restored.leftWingVisible)
        assertFalse(restored.rightWingVisible)
        assertEquals(source.activeAgentId, restored.activeAgentId)
        assertEquals(1_800L, restored.cinemaState.positionMs)
        assertFalse(restored.cinemaState.isPlaying)

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        assertEquals(appliedAfterRestore, harness.applied.size)
        assertTrue(harness.coordinator.uiState.value.alreadyApplied)
        assertFalse(harness.coordinator.uiState.value.autoPlay)
    }

    @Test
    fun offlinePendingDecisionRetainsAndOnlineResumeHoldsWithoutAutoApproval() {
        val source = workspaceWithState()
        val pending = PendingDecision("approval:req-controller", "c".repeat(64))
        val stored = SpaceLayoutLifecycleCoordinator().captureLeaveSnapshot(
            state = source,
            snapshotId = "leave-pending-controller",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
            pendingDecision = pending,
        )
        val target = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR),
            leftWingVisible = false,
            cinemaState = source.cinemaState,
        )
        val harness = Harness(
            state = target,
            persisted = SpaceSnapshotLoadResult.Loaded(stored),
            hostOnline = false,
            pending = pending,
        )

        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        harness.controller.onPrefsRestored()
        assertEquals(ReentryStatus.OFFLINE_RETAINED, harness.controller.lastReentryStatus)
        assertFalse(harness.coordinator.uiState.value.online)
        assertTrue(harness.coordinator.uiState.value.pendingDecisionHeld)
        assertTrue(harness.applied.isEmpty())

        harness.hostOnline = true
        harness.controller.onHostConnectivityChanged()
        assertEquals(ReentryStatus.PENDING_DECISION_HELD, harness.controller.lastReentryStatus)
        assertTrue(harness.coordinator.uiState.value.online)
        assertTrue(harness.coordinator.uiState.value.pendingDecisionHeld)
        assertFalse(harness.coordinator.uiState.value.autoPlay)
        assertTrue(harness.applied.none { it is WorkspaceAction.ApproveActiveAgent })
        assertTrue(harness.applied.none { it is WorkspaceAction.SubmitPrompt })
        val restored = reduced(target, harness.applied)
        assertEquals(source.openWindowIds, restored.openWindowIds)
        assertFalse(restored.cinemaState.isPlaying)
    }

    @Test
    fun degradedSnapshotLoadMarksDegradedAndAppliesSafeDefaultActions() {
        val source = workspaceWithState()
        val harness = Harness(
            state = source,
            persisted = SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED),
        )

        harness.controller.onPrefsRestored()
        assertTrue(harness.persistence.saved.isEmpty())
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        assertEquals(1, harness.persistence.loadCount)
        assertEquals(listOf(SpaceDecodeFailure.MALFORMED), harness.degradedReasons)
        assertEquals(SpaceDecodeFailure.MALFORMED, harness.coordinator.uiState.value.snapshotLoadFailure)
        assertFalse(harness.coordinator.uiState.value.online)
        assertTrue(harness.applied.any { it is WorkspaceAction.CloseAuxWindow })
        assertTrue(harness.applied.any { it is WorkspaceAction.BindWingSlot })
        assertTrue(harness.applied.any { it is WorkspaceAction.SetWingVisible })
        assertTrue(harness.applied.none { it is WorkspaceAction.ApproveActiveAgent })

        val restored = reduced(source, harness.applied)
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), restored.openWindowIds)
        assertEquals(WingSlotModule.AGENT_QUEUE, restored.leftWingModule)
        assertEquals(WingSlotModule.ENVIRONMENT_CONTROLS, restored.rightWingModule)
        assertTrue(restored.leftWingVisible)
        assertTrue(restored.rightWingVisible)
    }

    @Test
    fun nestedLeaveCallbacksInsideTheSaveCallbackCaptureAndWriteExactlyOnce() {
        val state = workspaceWithState()
        val coordinator = SpaceLayoutLifecycleCoordinator()
        var captures = 0
        var writes = 0
        lateinit var controller: SpaceLifecycleController
        controller = SpaceLifecycleController(
            loadSnapshot = { SpaceSnapshotLoadResult.Absent },
            saveSnapshot = { _ ->
                writes += 1
                // The preference write re-enters the same leave path twice while it is still
                // writing: neither nested call may capture or write again.
                controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
                controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
            },
            captureSnapshot = { trigger, timestamp, snapshotId, pendingDecision ->
                captures += 1
                coordinator.captureLeaveSnapshot(
                    state = state,
                    snapshotId = snapshotId,
                    trigger = trigger,
                    nowMs = timestamp,
                    pendingDecision = pendingDecision,
                )
            },
            pendingDecision = { null },
            hostOnline = { true },
            resolveAvailability = { _, online ->
                if (online) ReentryAvailability.ONLINE else ReentryAvailability.OFFLINE
            },
            reenter = { snapshot, availability, timestamp -> coordinator.reenter(state, snapshot, availability, timestamp) },
            actionsForReentry = { emptyList() },
            degradedActions = { emptyList() },
            applyActions = { },
            markDegraded = { },
            nowMs = { nowMs },
        )

        controller.onPrefsRestored()
        controller.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
        assertEquals(1, captures)
        assertEquals(1, writes)
        assertEquals(1, coordinator.leaveCaptureCount)

        // The guard is reset in `finally`: a later leave captures and writes normally again.
        controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        controller.onLifecycleEvent(SpaceLifecycleEvent.STOP)
        assertEquals(2, captures)
        assertEquals(2, writes)
    }

    @Test
    fun absentSnapshotLoadIsNoOp() {
        val harness = Harness(
            state = workspaceWithState(),
            persisted = SpaceSnapshotLoadResult.Absent,
        )
        harness.controller.onPrefsRestored()
        harness.controller.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
        assertEquals(1, harness.persistence.loadCount)
        assertTrue(harness.applied.isEmpty())
        assertTrue(harness.degradedReasons.isEmpty())
        assertNull(harness.controller.lastReentryStatus)
        assertNull(harness.coordinator.uiState.value.status)
    }
}
