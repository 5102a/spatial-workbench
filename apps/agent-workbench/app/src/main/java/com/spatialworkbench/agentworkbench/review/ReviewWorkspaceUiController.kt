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
    val remoteDispatchStatusLabel: String = ReviewUiBoundary.NOT_IMPLEMENTED_UPSTREAM,
    val remoteReceiptStatusLabel: String = ReviewUiBoundary.NOT_AVAILABLE_UPSTREAM,
) {
    val canSubmitIssue: Boolean
        get() = selectedVersionId != null &&
            draftText.isNotBlank() &&
            (useRegion || pausedCursor?.isPaused == true)

    val canSubmitChangeRequest: Boolean
        get() = selectedVersionId != null && roundId.isNotBlank() && checkedIssueIds.isNotEmpty()

    val canMarkNeedsChanges: Boolean
        get() = canRecordDecision

    val canApprove: Boolean
        get() = canRecordDecision

    val canRecordDecision: Boolean
        get() {
            val version = selectedVersion ?: return false
            return version.origin is ReviewOrigin.LocalSynthetic &&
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

    fun setUseRegion(useRegion: Boolean) {
        this.useRegion = useRegion
        pendingCorrection = null
        refresh()
    }

    fun updateRegion(left: Float, top: Float, right: Float, bottom: Float) {
        draftRegion = SpatialTarget.Region(left, top, right, bottom)
        pendingCorrection = null
        refresh()
    }

    fun submitIssue(): Boolean {
        val versionId = workspace.state.selectedVersionId
        if (versionId == null) {
            pendingCorrection = null
            setNotice(isError = true) { copy -> copy.issueNoVersionNotice() }
            refresh()
            return false
        }
        val cursor = PauseCursor(versionId, cursorPositionMs, isPaused = cursorPaused)
        val draft = IssueDraft(
            versionId = versionId,
            timeMs = if (useRegion) null else cursor.positionMs,
            spatial = if (useRegion) draftRegion else null,
            text = draftText,
        )
        val editing = editingIssueId
        val result = if (editing == null) {
            workspace.submitIssue(draft, cursor)
        } else {
            workspace.updateIssue(editing, draft, cursor)
        }
        return when (result) {
            is IssueSubmitResult.Accepted -> {
                setNotice(isError = false) { copy ->
                    copy.issueSavedNotice(result.issue.issueId, result.issue.versionId, result.issue.revision)
                }
                draftText = ""
                useRegion = false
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
        when (val spatial = issue.spatial) {
            is SpatialTarget.Region -> draftRegion = spatial
            is SpatialTarget.Point -> draftRegion = SpatialTarget.Region(
                left = (spatial.x - 0.1f).coerceIn(0f, 1f),
                top = (spatial.y - 0.1f).coerceIn(0f, 1f),
                right = (spatial.x + 0.1f).coerceIn(0f, 1f),
                bottom = (spatial.y + 0.1f).coerceIn(0f, 1f),
            )
            null -> Unit
        }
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
        pendingCorrection = null
        comparisonRequestId = null
        setNotice(isError = false) { copy -> copy.reopenedNotice() }
        refresh()
        return true
    }

    private fun resetVersionScopedEphemeral() {
        draftText = ""
        useRegion = false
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
            attachCandidates = if (!hasSelectedSourceRequest) {
                emptyList()
            } else {
                versions.filter { entry ->
                    entry.origin is ReviewOrigin.LocalSynthetic &&
                        entry.availability == VersionAvailability.AVAILABLE &&
                        entry.versionId != selectedVersionId
                }
            },
            saveAvailable = store != null,
        )
    }
}
