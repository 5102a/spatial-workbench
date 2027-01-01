package com.spatialworkbench.agentworkbench.review

import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage

/**
 * Pure JVM UI state and controller for the REVIEW-01..04 review panel.
 *
 * The controller is a thin projection over [ReviewWorkspace]: it owns only ephemeral UI state
 * (draft fields, pending ambiguity correction, confirmation checkbox, notices) and never
 * duplicates the workspace reducer. All review data still lives in [ReviewWorkspace.state] and
 * persists through [ReviewWorkspace.toJson] / [ReviewWorkspace.fromJson].
 *
 * Local boundary: no method here approves automatically, publishes, sends externally, deletes or
 * overwrites originals. The unavailable actions are exposed as disabled descriptors so the UI can
 * render them honestly; there is no callable path to invoke any of them from this controller.
 */
object ReviewUiBoundary {
    const val NOT_IMPLEMENTED_UPSTREAM: String = "NOT_IMPLEMENTED_UPSTREAM"
    const val NOT_AVAILABLE_UPSTREAM: String = "NOT_AVAILABLE_UPSTREAM"

    private val ACTION_IDS: List<String> = listOf(
        "publish",
        "send_external",
        "delete_original",
        "overwrite_original",
        "remote_dispatch",
        "remote_receipt",
    )

    fun unavailableActions(
        language: ResolvedLanguage = ResolvedLanguage.ZH_CN,
    ): List<ReviewUnavailableAction> {
        val copy = ReviewWorkspaceCopySpec.copyFor(language)
        return ACTION_IDS.map { id ->
            ReviewUnavailableAction(
                id = id,
                label = copy.boundaryLabels.getValue(id),
                reason = copy.boundaryReasons.getValue(id),
            )
        }
    }
}

data class ReviewUnavailableAction(
    val id: String,
    val label: String,
    val reason: String,
    val enabled: Boolean = false,
)

data class ReviewUiNotice(
    val message: String,
    val isError: Boolean,
    val isWarning: Boolean = false,
)

data class ReviewUiState(
    val works: List<WorkRecord>,
    val versions: List<VersionListEntry>,
    val selectedWorkId: String?,
    val selectedVersionId: String?,
    val selectedVersion: WorkVersion?,
    val viewedVersionIds: List<String>,
    val taskLinks: List<TaskWorkLink>,
    val issueViews: List<ReviewIssueView>,
    val decision: ReviewDecision,
    val pausedCursor: PauseCursor?,
    val draftText: String,
    val useRegion: Boolean,
    val draftRegion: SpatialTarget.Region,
    val editingIssueId: String?,
    val pendingCorrection: IssueSubmitResult.Rejected?,
    val roundId: String,
    val checkedIssueIds: List<String>,
    val changeRequests: List<ChangeRequest>,
    val comparison: VersionComparison?,
    val decisionConfirmation: Boolean,
    val decisionNote: String,
    val notice: ReviewUiNotice?,
    val unavailableActions: List<ReviewUnavailableAction>,
    val attachCandidates: List<VersionListEntry>,
    val saveAvailable: Boolean,
    val spatialBindingAvailable: Boolean = false,
    /** False when the selected versionId cannot start a new binding (padded/control characters). */
    val versionIdBindable: Boolean = true,
    /** False when the active versionId can never start a new write (padded/control characters). */
    val activeVersionValid: Boolean = true,
    /** False when the active workId can never start a new write (padded/control characters). */
    val activeWorkValid: Boolean = true,
    /** Centrally computed reason the draft cannot be submitted; null when submission is allowed. */
    val blockedReason: IssueSubmitResult.Rejected? = null,
    val remoteDispatchStatusLabel: String = ReviewUiBoundary.NOT_IMPLEMENTED_UPSTREAM,
    val remoteReceiptStatusLabel: String = ReviewUiBoundary.NOT_AVAILABLE_UPSTREAM,
) {
    val canSubmitIssue: Boolean
        get() = selectedVersionId != null && blockedReason == null

    val canSubmitChangeRequest: Boolean
        get() = selectedVersionId != null && activeVersionValid && activeWorkValid &&
            roundId.isNotBlank() && checkedIssueIds.isNotEmpty()

    val canMarkNeedsChanges: Boolean
        get() = canRecordDecision

    val canApprove: Boolean
        get() = canRecordDecision

    val canRecordDecision: Boolean
        get() {
            val version = selectedVersion ?: return false
            return activeVersionValid &&
                activeWorkValid &&
                version.origin is ReviewOrigin.LocalSynthetic &&
                version.availability == VersionAvailability.AVAILABLE &&
                decisionConfirmation
        }

    val hasPendingCorrection: Boolean get() = pendingCorrection != null
}

class ReviewWorkspaceUiController(
    private var workspace: ReviewWorkspace,
    private val clock: () -> Long = { 0L },
    private val remoteDispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
    private val sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
    private val store: ReviewStateFileStore? = null,
    language: ResolvedLanguage = ResolvedLanguage.ZH_CN,
) {
    constructor(
        clock: () -> Long = { 0L },
        remoteDispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
        sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
        store: ReviewStateFileStore? = null,
        language: ResolvedLanguage = ResolvedLanguage.ZH_CN,
    ) : this(
        workspace = ReviewWorkspace(clock = clock, remoteDispatch = remoteDispatch, sideEffects = sideEffects),
        clock = clock,
        remoteDispatch = remoteDispatch,
        sideEffects = sideEffects,
        store = store,
        language = language,
    )

    private var draftText: String = ""
    private var useRegion: Boolean = false
    private var draftRegion: SpatialTarget.Region = SpatialTarget.Region(0.25f, 0.25f, 0.75f, 0.75f)
    // (1) Original edit baseline of the issue being edited: the persisted content-relative target
    // and its time anchor. A UI mode switch never mutates it, so `Point` / `Region` kind and
    // `timeMs` survive any number of `setUseRegion` round trips.
    private var originalSpatial: SpatialTarget? = null
    private var originalTimeMs: Long? = null
    // Viewport region the edit box was pre-filled with for the current binding. Only edges whose
    // viewport value differs from that baseline count as edited; untouched edges keep their stored
    // Float bits and are never transformed twice.
    private var editBaselineRegion: SpatialTarget.Region? = null
    // (2) Explicit user clear of the time anchor; only `clearDraftTime()` sets it.
    private var draftTimeCleared: Boolean = false
    // (4) Region coordinates the user actually entered under the binding active at entry time.
    private var draftRegionEntered: Boolean = false
    // (5) A rebind voided those coordinates: submission stays blocked until they are re-entered
    // under the new binding (`updateRegion`) or the draft returns to a valid time mode.
    private var draftSpatialStale: Boolean = false
    // (3) The current UI mode is `useRegion`; it never rewrites (1) or (2).
    private var cursorPositionMs: Long = 0L
    private var cursorPaused: Boolean = false
    private var editingIssueId: String? = null
    private var pendingCorrection: IssueSubmitResult.Rejected? = null
    private var roundId: String = "round-1"
    private var checkedIssueIds: List<String> = emptyList()
    private var decisionConfirmation: Boolean = false
    private var decisionNote: String = ""
    private var comparisonRequestId: String? = null
    private var noticeRender: ((ReviewWorkspaceCopy) -> String)? = null
    private var noticeIsError: Boolean = false
    private var noticeIsWarning: Boolean = false
    private var language: ResolvedLanguage = language

    var uiState: ReviewUiState = buildState()
        private set

    private val copy: ReviewWorkspaceCopy
        get() = ReviewWorkspaceCopySpec.copyFor(language)

    /** Re-renders localized notices and unavailable actions without resetting review state. */
    fun setLanguage(language: ResolvedLanguage) {
        if (this.language != language) {
            this.language = language
            refresh()
        }
    }

    private fun setNotice(
        isError: Boolean,
        isWarning: Boolean = false,
        render: (ReviewWorkspaceCopy) -> String,
    ) {
        noticeRender = render
        noticeIsError = isError
        noticeIsWarning = isWarning
    }

    // ---- REVIEW-01: catalog / version switching ----

    fun openVersion(workId: String, versionId: String): Boolean {
        val result = workspace.openVersion(workId, versionId)
        return when (result) {
            is ReviewOpenResult.Opened -> {
                resetVersionScopedEphemeral()
                setNotice(isError = false) { copy ->
                    copy.openedNotice(result.version.disambiguatedLabel, result.wasAlreadyViewed)
                }
                refresh()
                true
            }
            is ReviewOpenResult.Rejected -> {
                setNotice(isError = true) { copy -> copy.wireError(result.error.wireId, result.detail) }
                refresh()
                false
            }
        }
    }

    // ---- REVIEW-02: issue localization, ambiguity correction and editing ----

    fun setCursor(positionMs: Long, isPaused: Boolean) {
        cursorPositionMs = positionMs.coerceAtLeast(0L)
        cursorPaused = isPaused
        // An explicit new capture supersedes an earlier clearDraftTime().
        draftTimeCleared = false
        refresh()
    }

    fun setPaused(isPaused: Boolean) {
        cursorPaused = isPaused
        refresh()
    }

    fun updateDraftText(text: String) {
        draftText = text
        refresh()
    }

    /**
     * Switches the draft between time and region mode. The edit baseline (original target, kind and
     * time anchor) is deliberately untouched: only [clearDraftTime] drops a time anchor.
     */
    fun setUseRegion(useRegion: Boolean) {
        this.useRegion = useRegion
        pendingCorrection = null
        if (!useRegion && draftSpatialStale && timeModeHasTime()) {
            draftSpatialStale = false
            draftRegionEntered = false
        }
        refresh()
    }

    /** True when the time mode would carry a non-empty time anchor right now. */
    private fun timeModeHasTime(): Boolean = when {
        draftTimeCleared -> false
        editingIssueId != null -> effectiveEditTimeMs() != null
        else -> true
    }

    fun updateRegion(left: Float, top: Float, right: Float, bottom: Float) {
        draftRegion = SpatialTarget.Region(left, top, right, bottom)
        draftRegionEntered = true
        draftSpatialStale = false
        pendingCorrection = null
        refresh()
    }

    /** Explicitly drops the time anchor of the draft / issue being edited. */
    fun clearDraftTime() {
        draftTimeCleared = true
        cursorPaused = false
        pendingCorrection = null
        refresh()
    }

    private fun clearEditTracking() {
        originalSpatial = null
        originalTimeMs = null
        editBaselineRegion = null
        draftTimeCleared = false
        draftRegionEntered = false
        draftSpatialStale = false
    }

    /** Binds the selected version's active picture rectangle through the workspace. */
    fun setContentRect(versionId: String, viewportWidth: Int, viewportHeight: Int): ContentRectResult {
        val selectedId = workspace.state.selectedVersionId
        val prevRect = selectedId?.let(workspace::contentRectFor)
        val result = workspace.setContentRect(versionId, viewportWidth, viewportHeight)
        val newRect = selectedId?.let(workspace::contentRectFor)
        if (result is ContentRectResult.Rejected) {
            setNotice(isError = true) { copy -> copy.wireError(result.error.wireId, result.detail) }
        }
        if (newRect == prevRect) {
            // The selected version's binding did not move (a rejected foreign / unknown / illegal id,
            // or a same-size rebind): no draft, edit state or pending correction may be touched.
            refresh()
            return result
        }
        // The binding really changed or was cleared: every viewport-relative value is void.
        pendingCorrection = null
        if (originalSpatial != null) {
            // Editing a stored spatial target: recompute the baseline against the new rectangle so
            // stale edges are never re-projected through the wrong aspect ratio.
            recomputeEditBaseline()
        } else if (prevRect != null && useRegion && draftRegionEntered) {
            // A new region draft, or a time-only opinion promoted to a region edit, was typed against
            // the previous viewport: it must never land under the new binding.
            draftSpatialStale = true
        }
        refresh()
        return result
    }

    fun submitIssue(): Boolean {
        val versionId = workspace.state.selectedVersionId
        if (versionId == null) {
            pendingCorrection = null
            setNotice(isError = true) { copy -> copy.issueNoVersionNotice() }
            refresh()
            return false
        }
        // Hard invariant: whatever `canSubmitIssue` refuses, `submitIssue()` refuses too, and both
        // read the same centrally computed reason.
        val blocked = blockedSubmission(versionId)
        if (blocked != null) {
            pendingCorrection = null
            setNotice(isError = true) { copy -> copy.wireError(blocked.error.wireId, blocked.detail) }
            refresh()
            return false
        }
        val cursor = PauseCursor(versionId, cursorPositionMs, isPaused = cursorPaused)
        val editing = editingIssueId
        val result = if (editing == null) {
            workspace.submitIssue(
                IssueDraft(
                    versionId = versionId,
                    timeMs = if (useRegion || draftTimeCleared) null else cursor.positionMs,
                    spatial = if (useRegion) draftRegion else null,
                    text = draftText,
                ),
                cursor,
            )
        } else {
            submitEditedIssue(editing, versionId, cursor)
        }
        return when (result) {
            is IssueSubmitResult.Accepted -> {
                setNotice(isError = false) { copy ->
                    copy.issueSavedNotice(result.issue.issueId, result.issue.versionId, result.issue.revision)
                }
                draftText = ""
                useRegion = false
                clearEditTracking()
                pendingCorrection = null
                editingIssueId = null
                refresh()
                true
            }
            is IssueSubmitResult.Rejected -> {
                pendingCorrection = if (result.suggestedTimeMs != null || result.suggestedSpatial != null) {
                    result
                } else {
                    null
                }
                setNotice(isError = true) { copy -> copy.wireError(result.error.wireId, result.detail) }
                refresh()
                false
            }
        }
    }

    /**
     * Routes an edit of an already persisted issue: untouched edges keep their stored content-relative
     * Float bits, edited edges are viewport coordinates converted once, and a text-only edit keeps
     * both the stored target and the stored time anchor. A mode switch never drops the stored target.
     */
    private fun submitEditedIssue(issueId: String, versionId: String, cursor: PauseCursor): IssueSubmitResult {
        val original = originalSpatial
        val timeMs = effectiveEditTimeMs()
        val timeChanged = timeMs != originalTimeMs
        val baseline = editBaselineRegion
        val edges = if (useRegion) {
            SpatialEdge.entries
                .filter { baseline == null || draftRegion.edgeValue(it) != baseline.edgeValue(it) }
                .associateWith { draftRegion.edgeValue(it) }
        } else {
            emptyMap()
        }
        val spatialEdited = useRegion && edges.isNotEmpty()
        // Adding a region to a time-only opinion, or rewriting a point target as a whole region,
        // is a full viewport write rather than a partial edge edit.
        if (useRegion && (original == null || (spatialEdited && original !is SpatialTarget.Region))) {
            return workspace.updateIssue(
                issueId,
                IssueDraft(versionId = versionId, timeMs = timeMs, spatial = draftRegion, text = draftText),
                cursor,
            )
        }
        if (!spatialEdited && !timeChanged) {
            return workspace.updateIssueNote(issueId, draftText)
        }
        return workspace.updateIssueEdges(issueId, draftText, timeMs, edges, cursor)
    }

    /** Time anchor an edit would persist: cleared, kept, or captured from the current cursor. */
    private fun effectiveEditTimeMs(): Long? = when {
        draftTimeCleared -> null
        originalTimeMs != null && cursorPositionMs == originalTimeMs -> originalTimeMs
        useRegion && originalTimeMs == null -> null
        else -> cursorPositionMs
    }

    /**
     * Single source of truth for the submit guard, in priority order: identifier legality, empty
     * text, empty final location, pause for a new time capture, viewport binding for a spatial
     * write. `canSubmitIssue` and `submitIssue()` both read it, so they can never disagree.
     */
    private fun blockedSubmission(versionId: String): IssueSubmitResult.Rejected? {
        ReviewValidator.identifierError(versionId, "versionId")?.let { detail ->
            return guardRejection(IssueInputError.VERSION_ID_INVALID, detail)
        }
        if (draftText.isBlank()) {
            return guardRejection(IssueInputError.EMPTY_TEXT, "意见内容不能为空")
        }
        val editing = editingIssueId != null
        val effectiveTime = when {
            draftTimeCleared -> null
            editing -> effectiveEditTimeMs()
            useRegion -> null
            else -> cursorPositionMs
        }
        // A time-mode draft whose anchor was explicitly cleared has no valid location: a stored
        // spatial target is never silently kept for the mode the user just left.
        val hasSpatial = when {
            editing && !useRegion && draftTimeCleared -> false
            editing -> originalSpatial != null || useRegion
            else -> useRegion
        }
        if (effectiveTime == null && !hasSpatial) {
            return guardRejection(IssueInputError.LOCATION_REQUIRED, "意见必须包含时间点或空间区域")
        }
        val writesNewTime = editing && effectiveTime != null && effectiveTime != originalTimeMs
        if ((writesNewTime || (!editing && !useRegion)) && !cursorPaused) {
            return guardRejection(IssueInputError.NOT_PAUSED, "绑定时间点前必须先暂停播放")
        }
        if (hasSpatial && workspace.contentRectFor(versionId) == null) {
            return guardRejection(
                IssueInputError.CONTENT_RECT_INVALID,
                "版本 $versionId 尚未绑定有效画面矩形，必须先调用 setContentRect 绑定当前版本视口",
            )
        }
        if (draftSpatialStale) {
            return guardRejection(
                IssueInputError.CONTENT_RECT_INVALID,
                "版本 $versionId 的画面矩形已变更，旧视口下输入的区域坐标已作废，必须在新视口下重新标注",
            )
        }
        return null
    }

    private fun guardRejection(error: IssueInputError, detail: String): IssueSubmitResult.Rejected =
        IssueSubmitResult.Rejected(error = error, detail = detail)

    /**
     * Recomputes the viewport edit baseline from the stored content-relative target against the
     * rectangle bound right now, discarding draft edges entered under a previous binding.
     */
    private fun recomputeEditBaseline() {
        val original = originalSpatial
        if (editingIssueId == null || original == null) {
            editBaselineRegion = null
            return
        }
        val rect = workspace.state.selectedVersionId?.let(workspace::contentRectFor)
        if (rect == null) {
            editBaselineRegion = null
            return
        }
        when (original) {
            is SpatialTarget.Region -> {
                draftRegion = (rect.fromContentRelative(original) as? SpatialTarget.Region) ?: original
                editBaselineRegion = draftRegion
            }
            is SpatialTarget.Point -> {
                val viewport = (rect.fromContentRelative(original) as? SpatialTarget.Point) ?: original
                draftRegion = pointBox(viewport)
                editBaselineRegion = draftRegion
            }
        }
    }

    private fun pointBox(point: SpatialTarget.Point): SpatialTarget.Region = SpatialTarget.Region(
        left = (point.x - 0.1f).coerceIn(0f, 1f),
        top = (point.y - 0.1f).coerceIn(0f, 1f),
        right = (point.x + 0.1f).coerceIn(0f, 1f),
        bottom = (point.y + 0.1f).coerceIn(0f, 1f),
    )

    /**
     * Applies the model's suggested correction (clamped time point or clamped region) to the draft.
     * Nothing is bound automatically: the caller must submit again after the correction.
     */
    fun applyPendingCorrection(): Boolean {
        val pending = pendingCorrection ?: return false
        var applied = false
        pending.suggestedTimeMs?.let { suggested ->
            cursorPositionMs = suggested.coerceAtLeast(0L)
            applied = true
        }
        when (val suggestedSpatial = pending.suggestedSpatial) {
            is SpatialTarget.Region -> {
                draftRegion = suggestedSpatial
                useRegion = true
                draftRegionEntered = true
                draftSpatialStale = false
                applied = true
            }
            is SpatialTarget.Point -> {
                // Point localization is not offered by this panel; keep the draft untouched.
            }
            null -> Unit
        }
        pendingCorrection = null
        if (applied) {
            setNotice(isError = false) { copy -> copy.correctionAppliedNotice() }
        } else {
            setNotice(isError = true) { copy -> copy.noPendingCorrectionNotice() }
        }
        refresh()
        return applied
    }

    fun startEditIssue(issueId: String): Boolean {
        val issue = workspace.issue(issueId)
        if (issue == null) {
            setNotice(isError = true) { copy ->
                copy.issueNotFoundNotice(IssueInputError.ISSUE_NOT_FOUND.wireId, issueId)
            }
            refresh()
            return false
        }
        val selected = workspace.state.selectedVersionId
        if (issue.versionId != selected) {
            setNotice(isError = true) { copy ->
                copy.editWrongVersionNotice(selected, issue.versionId, issueId)
            }
            refresh()
            return false
        }
        editingIssueId = issueId
        draftText = issue.text
        useRegion = issue.spatial != null
        originalSpatial = issue.spatial
        originalTimeMs = issue.timeMs
        draftTimeCleared = false
        draftRegionEntered = false
        draftSpatialStale = false
        // Edit boxes work in viewport coordinates: map the stored content-relative target back
        // through the currently bound rect so untouched edges round-trip to their stored bits.
        recomputeEditBaseline()
        // A mixed opinion keeps its time anchor: only an explicit clearDraftTime() drops it.
        issue.timeMs?.let { timeMs ->
            cursorPositionMs = timeMs
            cursorPaused = true
        }
        pendingCorrection = null
        setNotice(isError = false) { copy -> copy.editingIssueNotice(issueId) }
        refresh()
        return true
    }

    fun cancelEditIssue() {
        editingIssueId = null
        draftText = ""
        clearEditTracking()
        pendingCorrection = null
        setNotice(isError = false) { copy -> copy.editCanceledNotice() }
        refresh()
    }

    // ---- REVIEW-03: idempotent change request and before/after comparison ----

    fun updateRoundId(value: String) {
        roundId = value
        refresh()
    }

    fun toggleIssueChecked(issueId: String) {
        val issue = workspace.issue(issueId)
        val selected = workspace.state.selectedVersionId
        if (issue == null || issue.versionId != selected) {
            setNotice(isError = true) { copy -> copy.checkedWrongVersionNotice(selected) }
            refresh()
            return
        }
        checkedIssueIds = if (issueId in checkedIssueIds) {
            checkedIssueIds - issueId
        } else {
            checkedIssueIds + issueId
        }
        refresh()
    }

    fun submitChangeRequest(): Boolean {
        val result = workspace.submitChangeRequest(roundId, checkedIssueIds)
        return when (result) {
            is ChangeRequestSubmitResult.Accepted -> {
                val request = result.request
                setNotice(isError = false) { copy ->
                    copy.changeRequestNotice(
                        reused = result.reused,
                        requestId = request.requestId,
                        roundId = roundId,
                        dispatchName = request.remoteDispatchStatus.name,
                        dispatchWireId = request.remoteDispatchStatus.wireId,
                        receiptName = request.remoteReceiptStatus.name,
                        receiptWireId = request.remoteReceiptStatus.wireId,
                    )
                }
                refresh()
                true
            }
            is ChangeRequestSubmitResult.Rejected -> {
                setNotice(isError = true) { copy -> copy.wireError(result.error.wireId, result.detail) }
                refresh()
                false
            }
        }
    }

    fun attachTargetVersion(targetVersionId: String): Boolean {
        val workId = workspace.state.selectedWorkId
        val sourceVersionId = workspace.state.selectedVersionId
        val request = workspace.changeRequests().lastOrNull {
            it.workId == workId && it.sourceVersionId == sourceVersionId
        }
        if (request == null) {
            setNotice(isError = true) { copy ->
                copy.attachRequestMissingNotice(ChangeRequestError.REQUEST_NOT_FOUND.wireId)
            }
            refresh()
            return false
        }
        val result = workspace.attachTargetVersion(request.requestId, targetVersionId)
        return when (result) {
            is ChangeRequestAttachResult.Attached -> {
                comparisonRequestId = result.request.requestId
                setNotice(isError = false) { copy ->
                    copy.attachSucceededNotice(
                        result.request.targetVersionId ?: targetVersionId,
                        result.request.requestId,
                    )
                }
                refresh()
                true
            }
            is ChangeRequestAttachResult.Rejected -> {
                setNotice(isError = true) { copy -> copy.wireError(result.error.wireId, result.detail) }
                refresh()
                false
            }
        }
    }

    // ---- REVIEW-04: human-only per-version decision ----

    fun updateDecisionConfirmation(confirmed: Boolean) {
        decisionConfirmation = confirmed
        refresh()
    }

    fun updateDecisionNote(note: String) {
        decisionNote = note
        refresh()
    }

    fun confirmDecision(status: ReviewDecisionStatus): Boolean {
        val versionId = workspace.state.selectedVersionId
        if (versionId == null) {
            setNotice(isError = true) { copy -> copy.decisionNoVersionNotice() }
            refresh()
            return false
        }
        if (!decisionConfirmation) {
            setNotice(isError = true) { copy ->
                copy.decisionExplicitConfirmationNotice(ReviewDecisionError.EXPLICIT_CONFIRMATION_REQUIRED.wireId)
            }
            refresh()
            return false
        }
        val trigger = HumanDecisionTrigger(
            actor = ReviewDecisionActor.HUMAN_OPERATOR,
            explicitConfirmation = true,
            channel = "explicit_ui",
        )
        val result = workspace.setHumanDecision(versionId, status, trigger, decisionNote)
        return when (result) {
            is ReviewDecisionResult.Accepted -> {
                val decision = result.decision
                decisionConfirmation = false
                decisionNote = ""
                setNotice(isError = false) { copy ->
                    copy.decisionRecordedNotice(decision.status.name, decision.versionId, decision.revision)
                }
                refresh()
                true
            }
            is ReviewDecisionResult.Rejected -> {
                setNotice(isError = true) { copy -> copy.wireError(result.error.wireId, result.detail) }
                refresh()
                false
            }
        }
    }

    // ---- persistence: save and reopen local review state ----

    fun saveJson(): String = workspace.toJson()

    fun saveToStore(): Boolean {
        val target = store
        if (target == null) {
            setNotice(isError = true) { copy -> copy.saveUnavailableNotice(reopen = false) }
            refresh()
            return false
        }
        return runCatching {
            target.save(workspace.toJson())
            setNotice(isError = false) { copy -> copy.savedNotice() }
            refresh()
            true
        }.getOrElse { error ->
            setNotice(isError = true) { copy -> copy.saveFailedNotice(error.message ?: "unknown") }
            refresh()
            false
        }
    }

    fun reopenFromStore(): Boolean {
        val target = store
        if (target == null) {
            setNotice(isError = true) { copy -> copy.saveUnavailableNotice(reopen = true) }
            refresh()
            return false
        }
        val raw = runCatching { target.load() }.getOrElse { error ->
            setNotice(isError = true) { copy -> copy.loadFailedNotice(error.message ?: "unknown") }
            refresh()
            return false
        }
        if (raw == null) {
            setNotice(isError = false, isWarning = true) { copy -> copy.missingStateNotice() }
            refresh()
            return false
        }
        return reopenFromJson(raw)
    }

    fun reopenFromJson(raw: String?): Boolean {
        val restored = ReviewWorkspace.fromJson(
            raw = raw,
            clock = clock,
            remoteDispatch = remoteDispatch,
            sideEffects = sideEffects,
        )
        if (restored == null) {
            setNotice(isError = true) { copy -> copy.invalidStateNotice() }
            refresh()
            return false
        }
        workspace = restored
        resetVersionScopedEphemeral()
        checkedIssueIds = emptyList()
        editingIssueId = null
        draftText = ""
        clearEditTracking()
        pendingCorrection = null
        comparisonRequestId = null
        setNotice(isError = false) { copy -> copy.reopenedNotice() }
        refresh()
        return true
    }

    private fun resetVersionScopedEphemeral() {
        draftText = ""
        useRegion = false
        clearEditTracking()
        pendingCorrection = null
        editingIssueId = null
        cursorPositionMs = 0L
        cursorPaused = false
        checkedIssueIds = emptyList()
        decisionConfirmation = false
        decisionNote = ""
        comparisonRequestId = null
    }

    private fun refresh() {
        uiState = buildState()
    }

    private fun buildState(): ReviewUiState {
        val state = workspace.state
        val selectedWorkId = state.selectedWorkId
        val selectedVersionId = state.selectedVersionId
        val selectedVersion = selectedVersionId?.let(workspace::version)
        val versions = selectedWorkId?.let(workspace::listVersions) ?: emptyList()
        val cursor = selectedVersion?.let {
            PauseCursor(
                versionId = it.versionId,
                positionMs = cursorPositionMs.coerceIn(0L, it.durationMs.coerceAtLeast(0L)),
                isPaused = cursorPaused,
            )
        }
        val decision = selectedVersionId?.let(workspace::decisionFor) ?: ReviewDecision(versionId = "")
        val requests = workspace.changeRequests().filter { selectedWorkId == null || it.workId == selectedWorkId }
        val currentVersionRequests = if (selectedVersionId == null) {
            emptyList()
        } else {
            requests.filter { it.sourceVersionId == selectedVersionId }
        }
        val comparison = (comparisonRequestId?.let { id ->
            currentVersionRequests.firstOrNull { it.requestId == id }
        } ?: currentVersionRequests.lastOrNull { it.comparison != null })?.comparison
        val hasSelectedSourceRequest = selectedVersionId != null && requests.any {
            it.workId == selectedWorkId && it.sourceVersionId == selectedVersionId
        }
        // A legacy snapshot may select an id that can never start a new write: every button that
        // would mint one stays disabled instead of failing only after the click.
        val activeVersionValid = selectedVersionId != null &&
            ReviewValidator.identifierError(selectedVersionId, "versionId") == null
        val activeWorkValid = selectedWorkId != null &&
            ReviewValidator.identifierError(selectedWorkId, "workId") == null
        return ReviewUiState(
            works = workspace.listWorks(),
            versions = versions,
            selectedWorkId = selectedWorkId,
            selectedVersionId = selectedVersionId,
            selectedVersion = selectedVersion,
            viewedVersionIds = state.viewedVersionIds,
            taskLinks = state.taskLinks,
            issueViews = workspace.issueViewsForSelection(),
            decision = decision,
            pausedCursor = cursor,
            draftText = draftText,
            useRegion = useRegion,
            draftRegion = draftRegion,
            editingIssueId = editingIssueId,
            pendingCorrection = pendingCorrection,
            roundId = roundId,
            checkedIssueIds = checkedIssueIds,
            changeRequests = requests,
            comparison = comparison,
            decisionConfirmation = decisionConfirmation,
            decisionNote = decisionNote,
            notice = noticeRender?.let { render -> ReviewUiNotice(render(copy), noticeIsError, noticeIsWarning) },
            unavailableActions = ReviewUiBoundary.unavailableActions(language),
            attachCandidates = if (!hasSelectedSourceRequest || !activeVersionValid || !activeWorkValid) {
                emptyList()
            } else {
                // A legacy padded / control-carrying version id can never be attached: offering it
                // would only surface a target the workspace is bound to refuse.
                versions.filter { entry ->
                    entry.origin is ReviewOrigin.LocalSynthetic &&
                        entry.availability == VersionAvailability.AVAILABLE &&
                        entry.versionId != selectedVersionId &&
                        ReviewValidator.identifierError(entry.versionId, "versionId") == null
                }
            },
            saveAvailable = store != null,
            spatialBindingAvailable = selectedVersionId != null &&
                workspace.contentRectFor(selectedVersionId) != null,
            versionIdBindable = activeVersionValid,
            activeVersionValid = activeVersionValid,
            activeWorkValid = activeWorkValid,
            blockedReason = selectedVersionId?.let(::blockedSubmission),
        )
    }
}
