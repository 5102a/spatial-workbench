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
import com.spatialworkbench.agentworkbench.workspace.SpaceOfflineRestore
import com.spatialworkbench.agentworkbench.workspace.SpaceOfflineRestoreResult
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryEngine
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryRequest
import com.spatialworkbench.agentworkbench.workspace.SpaceReentryResult
import com.spatialworkbench.agentworkbench.workspace.SpaceReentrySession
import com.spatialworkbench.agentworkbench.workspace.SpaceSceneState
import com.spatialworkbench.agentworkbench.workspace.SpaceSceneSwitch
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshotCodec
import com.spatialworkbench.agentworkbench.workspace.SpaceWindowInstanceId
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

    /**
     * Pending decision the live workspace reported on the latest [resolveAvailability] call.
     * It is the only source of a "still pending" truth at re-entry: a decision recorded inside a
     * stored leave snapshot is history and is dropped unless this value confirms it.
     */
    private var livePendingDecision: PendingDecision? = null

    /**
     * Fingerprint of the inputs of the latest [reenter]. The shared engine caches outcomes per
     * session, and its own key does not cover this round's live pending identity or the snapshot
     * content, so a changed fingerprint starts from a clean session instead of replaying a cached
     * outcome (or a cached degrade) computed for different inputs.
     */
    private var lastInputFingerprint: String? = null

    /** Re-entrancy guard: a leave callback that re-enters another leave must not capture twice. */
    private var inLeaveSave = false
    private var lastLeaveRequest: LeaveRequest? = null
    private var lastLeaveSnapshot: SpaceSnapshot? = null

    /** Number of leave captures actually performed; duplicate/re-entrant requests do not count. */
    var leaveCaptureCount: Int = 0
        private set

    private val mutableUiState = MutableStateFlow(SpaceReentryUiState())
    val uiState: StateFlow<SpaceReentryUiState> = mutableUiState.asStateFlow()

    /**
     * Offline classification computed on the latest offline re-entry through
     * [SpaceOfflineRestore]: which retained windows are remote-backed and which local bindings
     * stay usable. `null` on every non-offline round.
     */
    var lastOfflineRestore: SpaceOfflineRestoreResult? = null
        private set

    fun captureLeaveSnapshot(
        state: WorkspaceState,
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        ttlMs: Long = SpaceLeaveSnapshotFactory.DEFAULT_TTL_MS,
        pendingDecision: PendingDecision? = null,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    ): SpaceSnapshot {
        val request = LeaveRequest(state, snapshotId, trigger, nowMs, ttlMs, pendingDecision, bounds)
        // A nested leave callback (a save that re-enters another leave) reuses the capture that
        // is already in flight or already stored; it never starts a second capture.
        if (inLeaveSave) return lastLeaveSnapshot ?: captureLeave(request, counted = false)
        lastLeaveRequest?.let { if (it == request) return lastLeaveSnapshot ?: captureLeave(request) }
        return captureLeave(request)
    }

    private fun captureLeave(request: LeaveRequest, counted: Boolean = true): SpaceSnapshot {
        inLeaveSave = true
        try {
            val snapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(
                state = request.state,
                snapshotId = request.snapshotId,
                trigger = request.trigger,
                nowMs = request.nowMs,
                ttlMs = request.ttlMs,
                sceneId = request.state.activeEnvironmentPackId,
                bounds = request.bounds,
                pendingDecision = request.pendingDecision,
            )
            lastLeaveRequest = request
            lastLeaveSnapshot = snapshot
            if (counted) leaveCaptureCount += 1
            return snapshot
        } finally {
            inLeaveSave = false
        }
    }

    /**
     * Real pending HITL approval when the host issued one, otherwise an awaiting active agent.
     * The default workspace has a non-active `AWAITING_APPROVAL` agent, so only the active agent
     * counts unless an approval-sheet request is actually pending.
     *
     * An agent-derived decision is only real once the live agent bus has actually synced. Before
     * that the workspace still holds its built-in agents, so a restored selection (for example
     * `SelectAgent("coder")`) would otherwise re-derive the very decision the previous process
     * stored and resurrect it as pending.
     */
    fun pendingDecisionFor(state: WorkspaceState, pendingApprovalId: String? = null): PendingDecision? {
        val approvalId = pendingApprovalId?.trim()?.takeIf { it.isNotEmpty() }
        if (approvalId != null) {
            return PendingDecision(
                requestId = "approval:$approvalId",
                payloadSha256 = sha256Hex("approval|$approvalId"),
            )
        }
        if (!state.companionState.liveAgentBusSynced) return null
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
    ): ReentryAvailability {
        livePendingDecision = pendingDecision?.takeIf { it.isStrictlyValid() }
        return when {
            !hostOnline -> ReentryAvailability.OFFLINE
            livePendingDecision != null -> ReentryAvailability.PENDING_DECISION
            else -> ReentryAvailability.ONLINE
        }
    }

    /**
     * SPACE-04: the decision stored in the leave snapshot is only kept when the live workspace
     * still reports the very same decision (same request, same payload digest). A stored decision
     * that the live workspace no longer reports (or that differs from the live one) is cleared
     * before the engine runs, so an old approval survives neither a restart nor a re-entry as a
     * held or actionable item. The retained copy never carries a decision the live workspace did
     * not confirm, and an offline retained copy additionally drops selection and playback, so
     * nothing beyond window positions survives an offline re-entry.
     */
    private fun prepareSnapshot(snapshot: SpaceSnapshot): SpaceSnapshot {
        val stored = snapshot.pendingDecision
        val confirmed = stored != null && stored == livePendingDecision && stored.isStrictlyValid()
        return snapshot.copy(pendingDecision = if (confirmed) stored else null)
    }

    private fun inputFingerprint(
        snapshot: SpaceSnapshot,
        availability: ReentryAvailability,
        availableObjects: Set<SpatialObjectId>,
        nowMs: Long,
    ): String = listOf(
        availability.name,
        snapshot.isComplete.toString(),
        snapshot.isExpired(nowMs).toString(),
        SpaceSnapshotCodec.encode(snapshot),
        livePendingDecision?.requestId.orEmpty(),
        livePendingDecision?.payloadSha256.orEmpty(),
        availableObjects.map { it.stableKey }.sorted().joinToString("|"),
    ).joinToString("#")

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
        // Every live container instance, including tagged `base:tag` instances, contributes its
        // own `sw-inst/v1` object. Without this an offline restore or online re-entry would only
        // see the base business object and could never match a tagged window's own binding.
        state.openWindowIds.forEach { containerId ->
            SpaceWorkspaceBridge.instanceObjectId(state, containerId)
                ?.takeIf { it.isValid }
                ?.let { objects += it }
        }
        return objects
    }

    fun reenter(
        state: WorkspaceState,
        snapshot: SpaceSnapshot,
        availability: ReentryAvailability,
        nowMs: Long,
    ): SpaceReentryResult {
        val available = availableObjects(state)
        val prepared = prepareSnapshot(snapshot)
        val fingerprint = inputFingerprint(prepared, availability, available, nowMs)
        if (fingerprint != lastInputFingerprint) session = SpaceReentrySession()
        lastInputFingerprint = fingerprint
        if (!hasSafeIdentity(prepared) || hasOutOfBoundsGeometry(prepared.layout)) {
            return unsafeResult(snapshot, availability)
        }
        val offlineRestore = if (
            availability == ReentryAvailability.OFFLINE &&
            prepared.isComplete &&
            !prepared.isExpired(nowMs)
        ) {
            SpaceOfflineRestore.restore(prepared, available)
        } else {
            null
        }
        lastOfflineRestore = offlineRestore
        val result = SpaceReentryEngine.reenter(
            session,
            SpaceReentryRequest(
                snapshot = prepared,
                availability = availability,
                availableObjects = available,
                nowMs = nowMs,
            ),
        )
        session = result.session
        val outcome = sanitizeOutcome(result.outcome)
        publish(outcome, snapshot.snapshotId)
        return SpaceReentryResult(result.session, outcome, result.ledgerAppended)
    }

    /**
     * Re-entry that owns its own application step: the round is only remembered as applied once
     * [applyActions] returned normally. If it throws, the round is forgotten so the next re-entry
     * restores everything again (including auxiliary windows that never got opened).
     */
    fun reenterAndApply(
        state: WorkspaceState,
        snapshot: SpaceSnapshot,
        availability: ReentryAvailability,
        nowMs: Long,
        applyActions: (List<WorkspaceAction>) -> Unit,
    ): SpaceReentryResult {
        val result = reenter(state, snapshot, availability, nowMs)
        if (result.outcome.alreadyApplied) return result
        try {
            applyActions(actionsForReentry(state, result.outcome))
        } catch (error: Throwable) {
            session = SpaceReentrySession()
            lastInputFingerprint = null
            throw error
        }
        return result
    }

    private fun unsafeResult(snapshot: SpaceSnapshot, availability: ReentryAvailability): SpaceReentryResult {
        lastOfflineRestore = null
        val outcome = ReentryOutcome(
            status = ReentryStatus.DEGRADED_SAFE_DEFAULT,
            online = availability != ReentryAvailability.OFFLINE,
            layout = SpaceLayout.safeDefault(SpaceLayoutBounds.safe(snapshot.layout.bounds)),
            selectedObject = null,
            playback = null,
            pendingDecision = null,
            decisionAutoApproved = false,
            autoPlay = false,
            retainedSnapshot = null,
            degradedReason = ReentryDegradeReason.SNAPSHOT_INCOMPLETE,
            droppedWindowCount = snapshot.layout.windows.size,
            effects = emptyList(),
        )
        publish(outcome, null)
        return SpaceReentryResult(session, outcome, ledgerAppended = false)
    }

    private fun sanitizeOutcome(outcome: ReentryOutcome): ReentryOutcome {
        val retained = outcome.retainedSnapshot ?: return outcome
        val base = retained.copy(
            pendingDecision = retained.pendingDecision
                ?.takeIf { it == livePendingDecision && it.isStrictlyValid() },
        )
        val safeRetained = if (outcome.status == ReentryStatus.OFFLINE_RETAINED) {
            base.copy(selectedObject = null, playback = null)
        } else {
            base
        }
        return outcome.copy(
            retainedSnapshot = safeRetained,
            pendingDecision = outcome.pendingDecision
                ?.takeIf { it == livePendingDecision && it.isStrictlyValid() },
        )
    }

    private fun publish(outcome: ReentryOutcome, snapshotId: String?) {
        mutableUiState.value = SpaceReentryUiState(
            status = outcome.status,
            online = outcome.online,
            degradedReason = outcome.degradedReason,
            droppedWindowCount = outcome.droppedWindowCount,
            pendingDecisionHeld = outcome.pendingDecision != null && !outcome.decisionAutoApproved,
            autoPlay = outcome.autoPlay,
            alreadyApplied = outcome.alreadyApplied,
            snapshotLoadFailure = null,
            snapshotId = snapshotId,
        )
    }

    fun markSnapshotDegraded(reason: SpaceDecodeFailure) {
        // A damaged record invalidates everything the previous round confirmed or already
        // applied: the engine's applied-outcome session, the input fingerprint that would
        // otherwise replay a cached outcome, and the live pending-decision confirmation.
        session = SpaceReentrySession()
        lastInputFingerprint = null
        livePendingDecision = null
        lastOfflineRestore = null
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
        val layout = SpaceWorkspaceBridge.captureInstanceLayout(state, bounds)
        val current = SpaceSceneState(
            activeSceneId = state.activeEnvironmentPackId,
            layout = layout,
            selectedObject = SpaceWorkspaceBridge.captureSelection(state),
            playback = SpaceWorkspaceBridge.capturePlayback(state, layout),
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
        livePendingDecision = null
        lastInputFingerprint = null
        lastLeaveRequest = null
        lastLeaveSnapshot = null
        inLeaveSave = false
        leaveCaptureCount = 0
        lastOfflineRestore = null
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

        /** Base container of a parseable container id, or `null` for malformed ids. */
        private fun restorableBaseContainer(containerId: String): String? {
            val base = SpaceWindowInstanceId.parse(containerId)?.baseContainerId ?: return null
            if (base == WorkspaceContainerId.MAIN_PLANAR || base !in RESTORABLE_CONTAINER_IDS) return null
            return base
        }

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
            // Tagged instances (`base:tag`) resolve to their base container; only a parseable
            // instance id is ever restorable, so a malformed container is dropped, not guessed.
            val desiredAux = layout.windows
                .map { it.containerId }
                .filter { containerId -> restorableBaseContainer(containerId) != null }
                .toSortedSet()
            state.openWindowIds
                .filter { it != WorkspaceContainerId.MAIN_PLANAR && it !in desiredAux }
                .sorted()
                .forEach { actions += WorkspaceAction.CloseAuxWindow(it) }
            desiredAux.filter { it !in state.openWindowIds }.forEach { containerId ->
                val base = restorableBaseContainer(containerId)
                actions += WorkspaceAction.OpenAuxWindow(
                    containerId = containerId,
                    form = if (base == WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC) {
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
                val current = state.cinemaState
                val cinemaWindowDesired = desiredAux.any {
                    restorableBaseContainer(it) == WorkspaceContainerId.CINEMA_PLAYER_PLANAR
                }
                val cinemaMatches = current.positionMs == playback.positionMs &&
                    current.durationMs == playback.durationMs &&
                    !current.isPlaying
                // The checkpoint is bound to the window's own object (an `sw-inst/v1` binding
                // for tagged cinema instances); the runtime media identity is its base object.
                val checkpointBase = SpaceWorkspaceBridge.baseObjectId(playback.objectId)
                if (media != null && media.stableKey == checkpointBase.stableKey && cinemaWindowDesired && !cinemaMatches) {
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

        /**
         * Geometry that never fit the stored bounds (`x = -1`, `x = 1921`, `Int.MAX_VALUE`) is
         * rejected at this entry instead of being clamped into a plausible-looking window, so
         * such a rect can never reach a restored layout or a retained snapshot.
         */
        private fun hasOutOfBoundsGeometry(layout: SpaceLayout): Boolean {
            val bounds = layout.bounds
            if (!bounds.isValid) return true
            val rects = layout.windows.map { it.rect } + layout.closedWindows.map { it.rect }
            return rects.any { rect ->
                rect.x < 0 || rect.y < 0 || rect.width <= 0 || rect.height <= 0 ||
                    rect.x.toLong() + rect.width.toLong() > bounds.width.toLong() ||
                    rect.y.toLong() + rect.height.toLong() > bounds.height.toLong()
            }
        }

        private fun hasSafeIdentity(snapshot: SpaceSnapshot): Boolean {
            if (hasUnsafeChars(snapshot.snapshotId) || hasUnsafeChars(snapshot.sceneId)) return false
            val identities = buildList {
                snapshot.pendingDecision?.let { add(it.requestId) }
                snapshot.selectedObject?.let { add(it.source); add(it.id) }
                snapshot.playback?.objectId?.let { add(it.source); add(it.id) }
                snapshot.layout.windows.forEach { add(it.containerId); add(it.objectId.source); add(it.objectId.id) }
                snapshot.layout.closedWindows.forEach { add(it.containerId); add(it.objectId.source); add(it.objectId.id) }
                snapshot.layout.wings.forEach { wing -> wing.objectId?.let { add(it.source); add(it.id) } }
            }
            return identities.none { hasUnsafeChars(it) }
        }
    }
}

/** Identity of one leave-capture request; an identical repeat never captures a second time. */
private data class LeaveRequest(
    val state: WorkspaceState,
    val snapshotId: String,
    val trigger: SpaceLeaveTrigger,
    val nowMs: Long,
    val ttlMs: Long,
    val pendingDecision: PendingDecision?,
    val bounds: SpaceLayoutBounds,
)

/** A decision is only real when its digest is a strict 64-character hex SHA-256. */
private fun PendingDecision.isStrictlyValid(): Boolean =
    requestId.isNotBlank() &&
        !hasUnsafeChars(requestId) &&
        isStrictSha256Hex(payloadSha256)

private fun isStrictSha256Hex(value: String): Boolean =
    value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

/** NUL, C0/C1/DEL control characters and unpaired UTF-16 surrogates never belong in an identity. */
private fun hasUnsafeChars(value: String): Boolean {
    var index = 0
    while (index < value.length) {
        val ch = value[index]
        if (Character.isISOControl(ch)) return true
        if (ch.isHighSurrogate()) {
            val next = value.getOrNull(index + 1)
            if (next == null || !next.isLowSurrogate()) return true
            index += 2
            continue
        }
        if (ch.isLowSurrogate()) return true
        index += 1
    }
    return false
}
