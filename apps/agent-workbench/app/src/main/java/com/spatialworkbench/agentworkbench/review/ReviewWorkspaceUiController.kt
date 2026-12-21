package com.spatialworkbench.agentworkbench.review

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

    fun unavailableActions(): List<ReviewUnavailableAction> = listOf(
        ReviewUnavailableAction(
            id = "publish",
            label = "发布作品",
            reason = "$NOT_AVAILABLE_UPSTREAM：本地审阅切片不会发布",
        ),
        ReviewUnavailableAction(
            id = "send_external",
            label = "外发作品",
            reason = "$NOT_AVAILABLE_UPSTREAM：本地审阅切片不会外发",
        ),
        ReviewUnavailableAction(
            id = "delete_original",
            label = "删除原件",
            reason = "$NOT_AVAILABLE_UPSTREAM：本地审阅切片不会删除原件",
        ),
        ReviewUnavailableAction(
            id = "overwrite_original",
            label = "覆盖原件",
            reason = "$NOT_AVAILABLE_UPSTREAM：本地审阅切片不会覆盖原件",
        ),
        ReviewUnavailableAction(
            id = "remote_dispatch",
            label = "远端交回执行",
            reason = "$NOT_IMPLEMENTED_UPSTREAM：远端任务下发尚未接入",
        ),
        ReviewUnavailableAction(
            id = "remote_receipt",
            label = "远端回执",
            reason = "$NOT_AVAILABLE_UPSTREAM：远端回执尚未接入",
        ),
    )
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
) {
    constructor(
        clock: () -> Long = { 0L },
        remoteDispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
        sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
        store: ReviewStateFileStore? = null,
    ) : this(
        workspace = ReviewWorkspace(clock = clock, remoteDispatch = remoteDispatch, sideEffects = sideEffects),
        clock = clock,
        remoteDispatch = remoteDispatch,
        sideEffects = sideEffects,
        store = store,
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
    private var notice: ReviewUiNotice? = null

    var uiState: ReviewUiState = buildState()
        private set

    // ---- REVIEW-01: catalog / version switching ----

    fun openVersion(workId: String, versionId: String): Boolean {
        val result = workspace.openVersion(workId, versionId)
        return when (result) {
            is ReviewOpenResult.Opened -> {
                resetVersionScopedEphemeral()
                notice = ReviewUiNotice(
                    "已打开 ${result.version.disambiguatedLabel}（已看：${result.wasAlreadyViewed}）",
                    isError = false,
                )
                refresh()
                true
            }
            is ReviewOpenResult.Rejected -> {
                notice = ReviewUiNotice("${result.error.wireId}: ${result.detail}", isError = true)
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
            notice = ReviewUiNotice("未选择版本，无法提交意见", isError = true)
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
                notice = ReviewUiNotice(
                    "已保存意见 ${result.issue.issueId}（绑定 ${result.issue.versionId}，修订 ${result.issue.revision}）",
                    isError = false,
                )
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
                notice = ReviewUiNotice("${result.error.wireId}: ${result.detail}", isError = true)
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
        notice = if (applied) {
            ReviewUiNotice("已应用更正建议，请重新提交以完成绑定", isError = false)
        } else {
            ReviewUiNotice("没有可应用的更正建议", isError = true)
        }
        refresh()
        return applied
    }

    fun startEditIssue(issueId: String): Boolean {
        val issue = workspace.issue(issueId)
        if (issue == null) {
            notice = ReviewUiNotice("${IssueInputError.ISSUE_NOT_FOUND.wireId}: 未找到意见 $issueId", isError = true)
            refresh()
            return false
        }
        val selected = workspace.state.selectedVersionId
        if (issue.versionId != selected) {
            notice = ReviewUiNotice(
                "当前所选版本为 ${selected ?: "无"}，不能编辑属于 ${issue.versionId} 的意见 $issueId",
                isError = true,
            )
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
        notice = ReviewUiNotice("正在编辑意见 $issueId（仅可更正当前版本定位/文案）", isError = false)
        refresh()
        return true
    }

    fun cancelEditIssue() {
        editingIssueId = null
        draftText = ""
        pendingCorrection = null
        notice = ReviewUiNotice("已取消编辑", isError = false)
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
            notice = ReviewUiNotice(
                "只能把当前版本 ${selected ?: "无"} 的意见加入交回请求",
                isError = true,
            )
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
                notice = ReviewUiNotice(
                    (if (result.reused) "同一轮修改请求已存在，幂等复用 " else "已创建本地修改请求 ") +
                        "${request.requestId}（$roundId）；远端下发 " +
                        "${request.remoteDispatchStatus.name} / ${request.remoteDispatchStatus.wireId}；回执 " +
                        "${request.remoteReceiptStatus.name} / ${request.remoteReceiptStatus.wireId}",
                    isError = false,
                )
                refresh()
                true
            }
            is ChangeRequestSubmitResult.Rejected -> {
                notice = ReviewUiNotice("${result.error.wireId}: ${result.detail}", isError = true)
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
            notice = ReviewUiNotice(
                "${ChangeRequestError.REQUEST_NOT_FOUND.wireId}: 当前所选版本尚未提交修改请求，不能跨版本对照",
                isError = true,
            )
            refresh()
            return false
        }
        val result = workspace.attachTargetVersion(request.requestId, targetVersionId)
        return when (result) {
            is ChangeRequestAttachResult.Attached -> {
                comparisonRequestId = result.request.requestId
                notice = ReviewUiNotice(
                    "已将 ${result.request.targetVersionId} 绑定为 ${result.request.requestId} 的前后对照目标",
                    isError = false,
                )
                refresh()
                true
            }
            is ChangeRequestAttachResult.Rejected -> {
                notice = ReviewUiNotice("${result.error.wireId}: ${result.detail}", isError = true)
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
            notice = ReviewUiNotice("未选择版本，不能记录人工判断", isError = true)
            refresh()
            return false
        }
        if (!decisionConfirmation) {
            notice = ReviewUiNotice(
                "${ReviewDecisionError.EXPLICIT_CONFIRMATION_REQUIRED.wireId}: 需要人工显式勾选确认；不能自动批准或重放判断",
                isError = true,
            )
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
                notice = ReviewUiNotice(
                    "已记录人工判断 ${decision.status.name}（绑定 ${decision.versionId}，修订 ${decision.revision}）；未触发发布/外发/删除/覆盖",
                    isError = false,
                )
                refresh()
                true
            }
            is ReviewDecisionResult.Rejected -> {
                notice = ReviewUiNotice("${result.error.wireId}: ${result.detail}", isError = true)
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
            notice = ReviewUiNotice("未配置本地状态文件，保存不可用", isError = true)
            refresh()
            return false
        }
        return runCatching {
            target.save(workspace.toJson())
            notice = ReviewUiNotice("已保存本地审阅状态（仅状态文件，不触碰原件）", isError = false)
            refresh()
            true
        }.getOrElse { error ->
            notice = ReviewUiNotice("保存失败：${error.message ?: "unknown"}", isError = true)
            refresh()
            false
        }
    }

    fun reopenFromStore(): Boolean {
        val target = store
        if (target == null) {
            notice = ReviewUiNotice("未配置本地状态文件，重开不可用", isError = true)
            refresh()
            return false
        }
        val raw = runCatching { target.load() }.getOrElse { error ->
            notice = ReviewUiNotice(
                "读取本地审阅状态失败：${error.message ?: "unknown"}；保持当前状态不变",
                isError = true,
            )
            refresh()
            return false
        }
        if (raw == null) {
            notice = ReviewUiNotice("未找到本地审阅状态文件，当前显示空目录（不会伪造数据）", isError = false)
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
            notice = ReviewUiNotice("本地状态无法解析或校验失败，保持当前状态不变", isError = true)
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
        notice = ReviewUiNotice("已重新打开本地审阅状态", isError = false)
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
        val comparison = (comparisonRequestId?.let { id -> requests.firstOrNull { it.requestId == id } }
            ?: requests.lastOrNull { it.comparison != null })?.comparison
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
            notice = notice,
            unavailableActions = ReviewUiBoundary.unavailableActions(),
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
