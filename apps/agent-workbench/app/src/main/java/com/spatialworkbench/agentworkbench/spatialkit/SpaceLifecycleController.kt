package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.platform.SpaceSnapshotLoadResult
import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.ReentryAvailability
import com.spatialworkbench.agentworkbench.workspace.ReentryOutcome
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryResult
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction

/** Lifecycle events mapped from Android's [androidx.lifecycle.Lifecycle.Event] in HomePage. */
enum class SpaceLifecycleEvent {
    RESUME,
    PAUSE,
    STOP,
    DESTROY,
    OTHER,
}

/**
 * Injectable lifecycle controller that translates app lifecycle events into leave-snapshot
 * persistence and re-entry. HomePage keeps only thin event delegation so this mapping is
 * unit-testable on the JVM without Compose or the Android lifecycle runtime.
 *
 * Invariants:
 * - Leave snapshots are never written before preferences are restored, so an early
 *   ON_PAUSE/ON_STOP cannot overwrite a valid stored snapshot with initial workspace state.
 * - Consecutive PAUSE/STOP events with unchanged snapshot content are deduplicated; the
 *   dedupe window resets on RESUME so the next leave refreshes capture time and expiry.
 * - Re-entry runs only once preferences are restored and the page is resumed; repeated
 *   RESUME events stay idempotent through the re-entry engine session.
 * - Offline re-entry is retried only when connectivity returns while resumed.
 * - Degraded stored snapshots surface the failure and apply safe-default actions.
 */
class SpaceLifecycleController(
    private val loadSnapshot: () -> SpaceSnapshotLoadResult,
    private val saveSnapshot: (SpaceSnapshot) -> Unit,
    private val captureSnapshot: (
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        snapshotId: String,
        pendingDecision: PendingDecision?,
    ) -> SpaceSnapshot,
    private val pendingDecision: () -> PendingDecision?,
    private val hostOnline: () -> Boolean,
    private val resolveAvailability: (PendingDecision?, Boolean) -> ReentryAvailability,
    private val reenter: (SpaceSnapshot, ReentryAvailability, Long) -> SpaceReentryResult,
    private val actionsForReentry: (ReentryOutcome) -> List<WorkspaceAction>,
    private val degradedActions: () -> List<WorkspaceAction>,
    private val applyActions: (List<WorkspaceAction>) -> Unit,
    private val markDegraded: (SpaceDecodeFailure) -> Unit,
    private val nowMs: () -> Long,
    private val snapshotId: (SpaceLeaveTrigger, Long) -> String = { trigger, timestamp ->
        "leave-${trigger.name.lowercase()}-$timestamp"
    },
) {
    var prefsRestored: Boolean = false
        private set

    var resumed: Boolean = false
        private set

    var lastReentryStatus: ReentryStatus? = null
        private set

    private var lastSavedFingerprint: SpaceSnapshot? = null

    /**
     * Re-entrancy guard for the leave-save path. A `saveSnapshot` callback that re-enters
     * another leave (nested PAUSE/STOP) must not capture or write a second time; the guard is
     * always cleared in `finally`, so a throwing callback cannot wedge the next leave.
     */
    private var savingLeaveSnapshot = false

    /** Syncs the current lifecycle state when the observer attaches, then re-enters if ready. */
    fun syncResumed(isResumed: Boolean) {
        resumed = isResumed
        if (isResumed && prefsRestored) reenterNow()
    }

    fun onPrefsRestored() {
        if (prefsRestored) return
        prefsRestored = true
        if (resumed) reenterNow()
    }

    fun onLifecycleEvent(event: SpaceLifecycleEvent) {
        when (event) {
            SpaceLifecycleEvent.RESUME -> {
                resumed = true
                lastSavedFingerprint = null
                if (prefsRestored) reenterNow()
            }

            SpaceLifecycleEvent.PAUSE -> {
                resumed = false
                saveLeaveSnapshot(SpaceLeaveTrigger.FOCUS_LOST)
            }

            SpaceLifecycleEvent.STOP -> {
                resumed = false
                saveLeaveSnapshot(SpaceLeaveTrigger.BACKGROUND)
            }

            SpaceLifecycleEvent.DESTROY, SpaceLifecycleEvent.OTHER -> Unit
        }
    }

    /** Retries an offline-retained re-entry once the host is back online while resumed. */
    fun onHostConnectivityChanged() {
        if (!prefsRestored || !resumed) return
        if (lastReentryStatus != ReentryStatus.OFFLINE_RETAINED) return
        if (!hostOnline()) return
        reenterNow()
    }

    fun saveLeaveSnapshot(trigger: SpaceLeaveTrigger) {
        if (!prefsRestored) return
        if (savingLeaveSnapshot) return
        savingLeaveSnapshot = true
        try {
            val now = nowMs()
            // The state snapshot is captured and copied before the callback runs, so a callback
            // that mutates workspace state (or re-enters another leave) cannot change what is
            // written, and a nested leave is intercepted by the guard above.
            val captured = captureSnapshot(trigger, now, snapshotId(trigger, now), pendingDecision())
            val snapshot = captured.copy(
                layout = captured.layout.copy(
                    windows = captured.layout.windows.toList(),
                    wings = captured.layout.wings.toList(),
                    closedWindows = captured.layout.closedWindows.toList(),
                ),
            )
            val fingerprint = snapshot.copy(
                snapshotId = "",
                trigger = SpaceLeaveTrigger.HOME,
                capturedAtMs = 0L,
                expiresAtMs = 0L,
            )
            if (fingerprint == lastSavedFingerprint) return
            saveSnapshot(snapshot)
            lastSavedFingerprint = fingerprint
        } finally {
            savingLeaveSnapshot = false
        }
    }

    fun reenterNow() {
        when (val loaded = loadSnapshot()) {
            is SpaceSnapshotLoadResult.Absent -> lastReentryStatus = null

            is SpaceSnapshotLoadResult.Degraded -> {
                lastReentryStatus = null
                markDegraded(loaded.reason)
                applyActions(degradedActions())
            }

            is SpaceSnapshotLoadResult.Loaded -> {
                val pending = pendingDecision()
                val availability = resolveAvailability(pending, hostOnline())
                val result = reenter(loaded.snapshot, availability, nowMs())
                lastReentryStatus = result.outcome.status
                if (!result.outcome.alreadyApplied) {
                    applyActions(actionsForReentry(result.outcome))
                }
            }
        }
    }
}
