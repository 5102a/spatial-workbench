package com.spatialworkbench.agentworkbench.review

/**
 * Pure local review workspace covering KR1.8 REVIEW-01..04.
 *
 * The workspace owns catalog/task mappings, paused issue localization, idempotent change request
 * submission with local before/after comparison, and human-only per-version decisions. It never
 * publishes, sends externally, deletes, or overwrites originals. [ReviewSideEffectPort] has zero
 * production call sites in this class; [sideEffects] is exposed only so tests can inject a counting
 * stub and assert zero external side effects.
 */
class ReviewWorkspace(
    initialState: ReviewState = ReviewState(),
    private val clock: () -> Long = { 0L },
    private val remoteDispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
    val sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
) {
    var state: ReviewState = initialState
        private set

    // ---- REVIEW-01: works, versions, origins and task -> work mapping ----

    fun registerWork(work: WorkRecord): WorkRegistrationResult {
        if (state.works.any { it.workId == work.workId }) {
            return WorkRegistrationResult.Rejected(
                CatalogError.DUPLICATE_WORK_ID,
                "作品 ${work.workId} 已存在",
            )
        }
        val existingVersionIds = state.works.flatMap { it.versions }.map { it.versionId }.toSet()
        val duplicateVersion = work.versions.firstOrNull { it.versionId in existingVersionIds }
        if (duplicateVersion != null) {
            return WorkRegistrationResult.Rejected(
                CatalogError.DUPLICATE_VERSION_ID,
                "版本 ${duplicateVersion.versionId} 已存在",
            )
        }
        ReviewValidator.validateWork(work)?.let { detail ->
            return WorkRegistrationResult.Rejected(CatalogError.INVALID_WORK, detail)
        }
        state = state.copy(works = state.works + work)
        return WorkRegistrationResult.Accepted(work)
    }

    fun linkLocalTask(taskId: String, workId: String, versionId: String): TaskLinkResult {
        val normalizedTaskId = taskId.trim()
        if (normalizedTaskId.isEmpty()) {
            return TaskLinkResult.Rejected(CatalogError.TASK_ID_REQUIRED, "taskId 不能为空")
        }
        if (state.taskLinks.any { it.taskId == normalizedTaskId }) {
            return TaskLinkResult.Rejected(CatalogError.TASK_DUPLICATE, "任务 $normalizedTaskId 已映射")
        }
        val work = state.works.firstOrNull { it.workId == workId }
            ?: return TaskLinkResult.Rejected(CatalogError.WORK_NOT_FOUND, "未知作品 $workId")
        val version = work.versions.firstOrNull { it.versionId == versionId }
            ?: return TaskLinkResult.Rejected(CatalogError.VERSION_NOT_FOUND, "未知版本 $versionId")
        if (version.origin !is ReviewOrigin.LocalSynthetic) {
            return TaskLinkResult.Rejected(
                CatalogError.ORIGIN_NOT_LOCAL_SYNTHETIC,
                "版本 $versionId 不是本地合成来源，不能用本地任务映射",
            )
        }
        val link = TaskWorkLink.LocalTask(normalizedTaskId, work.workId, version.versionId)
        state = state.copy(taskLinks = state.taskLinks + link)
        return TaskLinkResult.Linked(link)
    }

    fun linkRemoteTask(taskId: String, agentId: String? = null): TaskLinkResult {
        val normalizedTaskId = taskId.trim()
        if (normalizedTaskId.isEmpty()) {
            return TaskLinkResult.Rejected(CatalogError.TASK_ID_REQUIRED, "taskId 不能为空")
        }
        if (state.taskLinks.any { it.taskId == normalizedTaskId }) {
            return TaskLinkResult.Rejected(CatalogError.TASK_DUPLICATE, "任务 $normalizedTaskId 已映射")
        }
        val link = TaskWorkLink.RemoteTaskLink(
            taskId = normalizedTaskId,
            agentId = agentId?.trim()?.takeIf { it.isNotEmpty() },
        )
        state = state.copy(taskLinks = state.taskLinks + link)
        return TaskLinkResult.Linked(link)
    }

    fun listWorks(): List<WorkRecord> = state.works

    fun listVersions(workId: String): List<VersionListEntry> {
        val work = state.works.firstOrNull { it.workId == workId } ?: return emptyList()
        return work.versions
            .sortedWith(compareBy<WorkVersion> { it.versionNumber }.thenBy { it.versionId })
            .map(::versionEntry)
    }

    fun version(versionId: String): WorkVersion? = findVersion(versionId)

    fun openFromTask(taskId: String): ReviewOpenResult {
        val link = state.taskLinks.firstOrNull { it.taskId == taskId.trim() }
            ?: return ReviewOpenResult.Rejected(
                ReviewOpenError.TASK_NOT_FOUND,
                "未找到任务 $taskId 的作品映射",
            )
        return when (link) {
            is TaskWorkLink.LocalTask -> openVersion(link.workId, link.versionId, viaTaskId = link.taskId)
            is TaskWorkLink.RemoteTaskLink -> ReviewOpenResult.Rejected(
                ReviewOpenError.REMOTE_TASK_NOT_CONNECTED,
                "远端任务 ${link.taskId} 尚未接入（待上游）",
            )
        }
    }

    fun openVersion(workId: String, versionId: String, viaTaskId: String? = null): ReviewOpenResult {
        val work = state.works.firstOrNull { it.workId == workId }
            ?: return ReviewOpenResult.Rejected(ReviewOpenError.WORK_NOT_FOUND, "未知作品 $workId")
        val version = findVersion(versionId)
            ?: return ReviewOpenResult.Rejected(ReviewOpenError.VERSION_NOT_FOUND, "未知版本 $versionId")
        if (version.workId != work.workId) {
            return ReviewOpenResult.Rejected(
                ReviewOpenError.VERSION_NOT_IN_WORK,
                "版本 $versionId 不属于作品 $workId",
            )
        }
        if (version.origin is ReviewOrigin.RemoteTask) {
            return ReviewOpenResult.Rejected(
                ReviewOpenError.REMOTE_TASK_NOT_CONNECTED,
                "版本 $versionId 来自远端任务，尚未接入（待上游）",
            )
        }
        if (version.availability != VersionAvailability.AVAILABLE) {
            return ReviewOpenResult.Rejected(
                ReviewOpenError.SOURCE_UNAVAILABLE,
                "版本 $versionId 不可访问（${version.availability.wireId}），未标记为已看过",
            )
        }
        val alreadyViewed = versionId in state.viewedVersionIds
        val viewed = if (alreadyViewed) state.viewedVersionIds else state.viewedVersionIds + versionId
        state = state.copy(
            selectedWorkId = work.workId,
            selectedVersionId = version.versionId,
            viewedVersionIds = viewed,
        )
        return ReviewOpenResult.Opened(
            workId = work.workId,
            version = version,
            viaTaskId = viaTaskId,
            wasAlreadyViewed = alreadyViewed,
        )
    }

    fun selectVersion(workId: String, versionId: String): ReviewSelectionResult {
        val work = state.works.firstOrNull { it.workId == workId }
            ?: return ReviewSelectionResult.Rejected(ReviewOpenError.WORK_NOT_FOUND, "未知作品 $workId")
        val version = findVersion(versionId)
            ?: return ReviewSelectionResult.Rejected(ReviewOpenError.VERSION_NOT_FOUND, "未知版本 $versionId")
        if (version.workId != work.workId) {
            return ReviewSelectionResult.Rejected(
                ReviewOpenError.VERSION_NOT_IN_WORK,
                "版本 $versionId 不属于作品 $workId",
            )
        }
        if (version.origin is ReviewOrigin.RemoteTask) {
            return ReviewSelectionResult.Rejected(
                ReviewOpenError.REMOTE_TASK_NOT_CONNECTED,
                "版本 $versionId 来自远端任务，尚未接入（待上游）",
            )
        }
        if (version.availability != VersionAvailability.AVAILABLE) {
            return ReviewSelectionResult.Rejected(
                ReviewOpenError.SOURCE_UNAVAILABLE,
                "版本 $versionId 不可访问（${version.availability.wireId}），不能选中",
            )
        }
        state = state.copy(selectedWorkId = work.workId, selectedVersionId = version.versionId)
        return ReviewSelectionResult.Selected(versionEntry(version))
    }

    fun isViewed(versionId: String): Boolean = versionId in state.viewedVersionIds

    fun selectedVersionId(): String? = state.selectedVersionId

    // ---- REVIEW-02: paused time point / spatial region issue localization ----

    fun submitIssue(
        draft: IssueDraft,
        cursor: PauseCursor,
        issueId: String? = null,
    ): IssueSubmitResult {
        val outcome = validateDraft(draft, cursor)
        outcome.rejection?.let { return it }
        val version = outcome.version ?: return IssueSubmitResult.Rejected(
            IssueInputError.UNKNOWN_VERSION,
            "未知版本",
        )
        val now = clock()
        var nextSeq = state.nextIssueSeq
        val resolvedId: String
        if (issueId == null) {
            while (state.issues.any { it.issueId == "issue-$nextSeq" }) nextSeq++
            resolvedId = "issue-$nextSeq"
            nextSeq += 1
        } else {
            val trimmed = issueId.trim()
            if (trimmed.isEmpty()) {
                return IssueSubmitResult.Rejected(IssueInputError.ISSUE_ID_INVALID, "issueId 不能为空")
            }
            if (state.issues.any { it.issueId == trimmed }) {
                return IssueSubmitResult.Rejected(
                    IssueInputError.DUPLICATE_ISSUE_ID,
                    "意见 $trimmed 已存在",
                )
            }
            resolvedId = trimmed
        }
        val issue = ReviewIssue(
            issueId = resolvedId,
            versionId = version.versionId,
            timeMs = draft.timeMs,
            spatial = draft.spatial,
            text = outcome.text,
            createdAtMs = now,
            updatedAtMs = now,
            revision = 1,
        )
        state = state.copy(issues = state.issues + issue, nextIssueSeq = nextSeq)
        return IssueSubmitResult.Accepted(issue)
    }

    fun updateIssue(
        issueId: String,
        draft: IssueDraft,
        cursor: PauseCursor,
    ): IssueSubmitResult {
        val index = state.issues.indexOfFirst { it.issueId == issueId }
        if (index < 0) {
            return IssueSubmitResult.Rejected(IssueInputError.ISSUE_NOT_FOUND, "未找到意见 $issueId")
        }
        val outcome = validateDraft(draft, cursor)
        outcome.rejection?.let { return it }
        val version = outcome.version ?: return IssueSubmitResult.Rejected(
            IssueInputError.UNKNOWN_VERSION,
            "未知版本",
        )
        val existing = state.issues[index]
        if (existing.versionId != version.versionId) {
            return IssueSubmitResult.Rejected(
                IssueInputError.ISSUE_VERSION_MISMATCH,
                "意见 $issueId 属于 ${existing.versionId}，不能迁移到 ${version.versionId}",
            )
        }
        val updated = existing.copy(
            versionId = existing.versionId,
            timeMs = draft.timeMs,
            spatial = draft.spatial,
            text = outcome.text,
            updatedAtMs = clock(),
            revision = existing.revision + 1,
        )
        val issues = state.issues.toMutableList()
        issues[index] = updated
        state = state.copy(issues = issues)
        return IssueSubmitResult.Accepted(updated)
    }

    fun issue(issueId: String): ReviewIssue? = state.issues.firstOrNull { it.issueId == issueId }

    fun issuesForVersion(versionId: String): List<ReviewIssue> =
        state.issues.filter { it.versionId == versionId }

    fun issuesForSelectedVersion(): List<ReviewIssue> {
        val selected = state.selectedVersionId ?: return emptyList()
        return issuesForVersion(selected)
    }

    fun issueViewsForSelection(): List<ReviewIssueView> {
        val selected = state.selectedVersionId
        return state.issues.map { issue ->
            ReviewIssueView(
                issue = issue,
                belongsToSelectedVersion = issue.versionId == selected,
                versionLabel = findVersion(issue.versionId)?.disambiguatedLabel,
            )
        }
    }

    // ---- REVIEW-03: idempotent change request and local before/after comparison ----

    fun submitChangeRequest(roundId: String, issueIds: List<String>): ChangeRequestSubmitResult {
        val workId = state.selectedWorkId
        val sourceVersionId = state.selectedVersionId
        if (workId.isNullOrBlank() || sourceVersionId.isNullOrBlank()) {
            return ChangeRequestSubmitResult.Rejected(
                ChangeRequestError.NO_SELECTED_VERSION,
                "未选择版本，无法提交修改请求",
            )
        }
        val normalizedRound = roundId.trim()
        if (normalizedRound.isEmpty()) {
            return ChangeRequestSubmitResult.Rejected(
                ChangeRequestError.ROUND_ID_REQUIRED,
                "roundId 不能为空",
            )
        }
        if (issueIds.isEmpty()) {
            return ChangeRequestSubmitResult.Rejected(
                ChangeRequestError.ISSUES_REQUIRED,
                "修改请求必须包含至少一条意见",
            )
        }
        if (issueIds.distinct().size != issueIds.size) {
            return ChangeRequestSubmitResult.Rejected(
                ChangeRequestError.DUPLICATE_ISSUE_IDS,
                "同一请求不能重复包含同一条意见",
            )
        }
        for (issueId in issueIds) {
            val issue = state.issues.firstOrNull { it.issueId == issueId }
                ?: return ChangeRequestSubmitResult.Rejected(
                    ChangeRequestError.UNKNOWN_ISSUE,
                    "未知意见 $issueId",
                )
            if (issue.versionId != sourceVersionId) {
                return ChangeRequestSubmitResult.Rejected(
                    ChangeRequestError.ISSUE_VERSION_MISMATCH,
                    "意见 $issueId 属于 ${issue.versionId}，与当前版本 $sourceVersionId 不一致",
                )
            }
        }
        val idempotencyKey = "$workId|$sourceVersionId|$normalizedRound"
        val existing = state.changeRequests.firstOrNull { it.idempotencyKey == idempotencyKey }
        if (existing != null) {
            return ChangeRequestSubmitResult.Accepted(existing, reused = true)
        }
        val base = ChangeRequest(
            requestId = ReviewIds.changeRequestId(idempotencyKey),
            workId = workId,
            sourceVersionId = sourceVersionId,
            roundId = normalizedRound,
            idempotencyKey = idempotencyKey,
            issueIds = issueIds.toList(),
            status = ChangeRequestStatus.WAITING_FOR_NEW_VERSION,
            createdAtMs = clock(),
        )
        val outcome = remoteDispatch.requestRevision(base)
        val request = base.copy(
            remoteDispatchStatus = when (outcome) {
                RemoteDispatchOutcome.NOT_IMPLEMENTED_UPSTREAM ->
                    RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM
            },
        )
        state = state.copy(changeRequests = state.changeRequests + request)
        return ChangeRequestSubmitResult.Accepted(request, reused = false)
    }

    fun attachTargetVersion(requestId: String, targetVersionId: String): ChangeRequestAttachResult {
        val index = state.changeRequests.indexOfFirst { it.requestId == requestId }
        if (index < 0) {
            return ChangeRequestAttachResult.Rejected(
                ChangeRequestError.REQUEST_NOT_FOUND,
                "未找到修改请求 $requestId",
            )
        }
        val request = state.changeRequests[index]
        val sourceVersion = findVersion(request.sourceVersionId)
            ?: return ChangeRequestAttachResult.Rejected(
                ChangeRequestError.SOURCE_VERSION_NOT_FOUND,
                "修改请求 $requestId 的源版本 ${request.sourceVersionId} 不存在",
            )
        val targetVersion = findVersion(targetVersionId)
            ?: return ChangeRequestAttachResult.Rejected(
                ChangeRequestError.TARGET_VERSION_NOT_FOUND,
                "未知目标版本 $targetVersionId",
            )
        if (targetVersion.workId != request.workId) {
            return ChangeRequestAttachResult.Rejected(
                ChangeRequestError.TARGET_VERSION_WRONG_WORK,
                "目标版本 $targetVersionId 不属于作品 ${request.workId}",
            )
        }
        if (targetVersion.versionId == request.sourceVersionId) {
            return ChangeRequestAttachResult.Rejected(
                ChangeRequestError.TARGET_VERSION_SAME_AS_SOURCE,
                "目标版本不能与源版本相同",
            )
        }
        if (targetVersion.origin is ReviewOrigin.RemoteTask ||
            targetVersion.availability != VersionAvailability.AVAILABLE
        ) {
            return ChangeRequestAttachResult.Rejected(
                ChangeRequestError.TARGET_VERSION_UNAVAILABLE,
                "目标版本 $targetVersionId 不可用",
            )
        }
        val comparison = ReviewComparisonEngine.compare(sourceVersion, targetVersion)
        val updated = request.copy(
            status = ChangeRequestStatus.READY_FOR_COMPARISON,
            targetVersionId = targetVersion.versionId,
            comparison = comparison,
        )
        val requests = state.changeRequests.toMutableList()
        requests[index] = updated
        state = state.copy(changeRequests = requests)
        return ChangeRequestAttachResult.Attached(updated)
    }

    fun changeRequests(): List<ChangeRequest> = state.changeRequests

    fun changeRequest(requestId: String): ChangeRequest? =
        state.changeRequests.firstOrNull { it.requestId == requestId }

    fun compareVersions(beforeVersionId: String, afterVersionId: String): VersionComparisonResult {
        val before = findVersion(beforeVersionId)
            ?: return VersionComparisonResult.Rejected("未知版本 $beforeVersionId")
        val after = findVersion(afterVersionId)
            ?: return VersionComparisonResult.Rejected("未知版本 $afterVersionId")
        if (before.workId != after.workId) {
            return VersionComparisonResult.Rejected("前后版本不属于同一作品")
        }
        if (before.versionId == after.versionId) {
            return VersionComparisonResult.Rejected("前后版本不能相同")
        }
        return VersionComparisonResult.Compared(ReviewComparisonEngine.compare(before, after))
    }

    // ---- REVIEW-04: human-only final decision per version ----

    fun decisionFor(versionId: String): ReviewDecision =
        state.decisions.firstOrNull { it.versionId == versionId } ?: ReviewDecision(versionId = versionId)

    fun decisions(): List<ReviewDecision> = state.decisions

    fun setHumanDecision(
        versionId: String,
        status: ReviewDecisionStatus,
        trigger: HumanDecisionTrigger,
        note: String? = null,
    ): ReviewDecisionResult {
        val version = findVersion(versionId)
            ?: return ReviewDecisionResult.Rejected(
                ReviewDecisionError.UNKNOWN_VERSION,
                "未知版本 $versionId",
            )
        if (version.origin is ReviewOrigin.RemoteTask ||
            version.availability != VersionAvailability.AVAILABLE
        ) {
            return ReviewDecisionResult.Rejected(
                ReviewDecisionError.VERSION_UNAVAILABLE,
                "版本 $versionId 不可用，不能给出人工决策",
            )
        }
        if (trigger.actor != ReviewDecisionActor.HUMAN_OPERATOR || trigger.channel.isBlank()) {
            return ReviewDecisionResult.Rejected(
                ReviewDecisionError.HUMAN_TRIGGER_REQUIRED,
                "决策必须由人工显式触发",
            )
        }
        if (!trigger.explicitConfirmation) {
            return ReviewDecisionResult.Rejected(
                ReviewDecisionError.EXPLICIT_CONFIRMATION_REQUIRED,
                "人工决策需要明确确认，不能由自动流程或重入触发",
            )
        }
        val existing = decisionFor(versionId)
        val decision = ReviewDecision(
            versionId = versionId,
            status = status,
            actor = ReviewDecisionActor.HUMAN_OPERATOR,
            decidedAtMs = clock(),
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            revision = existing.revision + 1,
        )
        val index = state.decisions.indexOfFirst { it.versionId == versionId }
        val decisions = state.decisions.toMutableList()
        if (index >= 0) {
            decisions[index] = decision
        } else {
            decisions.add(decision)
        }
        state = state.copy(decisions = decisions)
        return ReviewDecisionResult.Accepted(decision)
    }

    fun recordAutomatedQualityReport(
        versionId: String,
        reportId: String,
        summary: String,
    ): AutomatedReportResult {
        val version = findVersion(versionId)
            ?: return AutomatedReportResult.Rejected(
                ReviewDecisionError.UNKNOWN_VERSION,
                "未知版本 $versionId",
            )
        if (version.origin is ReviewOrigin.RemoteTask ||
            version.availability != VersionAvailability.AVAILABLE
        ) {
            return AutomatedReportResult.Rejected(
                ReviewDecisionError.VERSION_UNAVAILABLE,
                "版本 $versionId 不可用，不能记录质量报告",
            )
        }
        val normalizedReportId = reportId.trim()
        if (normalizedReportId.isEmpty()) {
            return AutomatedReportResult.Rejected(
                ReviewDecisionError.EMPTY_REPORT_ID,
                "reportId 不能为空",
            )
        }
        val normalizedSummary = summary.trim()
        if (normalizedSummary.isEmpty()) {
            return AutomatedReportResult.Rejected(
                ReviewDecisionError.EMPTY_REPORT_SUMMARY,
                "质量报告摘要不能为空",
            )
        }
        if (state.automatedReports.any { it.reportId == normalizedReportId }) {
            return AutomatedReportResult.Rejected(
                ReviewDecisionError.DUPLICATE_REPORT_ID,
                "质量报告 $normalizedReportId 已存在",
            )
        }
        val report = AutomatedQualityReport(
            versionId = versionId,
            reportId = normalizedReportId,
            summary = normalizedSummary,
            reportedAtMs = clock(),
        )
        state = state.copy(automatedReports = state.automatedReports + report)
        return AutomatedReportResult.Accepted(report, decisionFor(versionId))
    }

    fun automatedReportsFor(versionId: String): List<AutomatedQualityReport> =
        state.automatedReports.filter { it.versionId == versionId }

    // ---- persistence ----

    fun exportState(): ReviewState = state

    fun toJson(): String = ReviewStateCodec.encode(state)

    private fun findVersion(versionId: String): WorkVersion? {
        for (work in state.works) {
            val version = work.versions.firstOrNull { it.versionId == versionId }
            if (version != null) return version
        }
        return null
    }

    private fun versionEntry(version: WorkVersion): VersionListEntry = VersionListEntry(
        workId = version.workId,
        versionId = version.versionId,
        versionNumber = version.versionNumber,
        displayName = version.displayName,
        disambiguatedLabel = version.disambiguatedLabel,
        origin = version.origin,
        availability = version.availability,
        durationMs = version.durationMs,
        previousVersionId = version.previousVersionId,
    )

    private data class DraftOutcome(
        val version: WorkVersion? = null,
        val text: String = "",
        val rejection: IssueSubmitResult.Rejected? = null,
    )

    private fun validateDraft(draft: IssueDraft, cursor: PauseCursor): DraftOutcome {
        val selected = state.selectedVersionId
        if (selected.isNullOrBlank()) {
            return draftRejected(IssueInputError.VERSION_REQUIRED, "未选择版本，无法绑定意见")
        }
        val versionId = draft.versionId.trim()
        if (versionId.isEmpty()) {
            return draftRejected(IssueInputError.VERSION_REQUIRED, "未指定意见所属版本")
        }
        val version = findVersion(versionId)
            ?: return draftRejected(IssueInputError.UNKNOWN_VERSION, "未知版本 $versionId")
        if (version.origin is ReviewOrigin.RemoteTask) {
            return draftRejected(
                IssueInputError.REMOTE_VERSION_NOT_CONNECTED,
                "版本 $versionId 来自远端任务，尚未接入（待上游）",
            )
        }
        if (version.availability != VersionAvailability.AVAILABLE) {
            return draftRejected(
                IssueInputError.SOURCE_UNAVAILABLE,
                "版本 $versionId 不可访问（${version.availability.wireId}），不能绑定意见",
            )
        }
        if (selected != version.versionId) {
            return draftRejected(
                IssueInputError.VERSION_NOT_SELECTED,
                "当前所选版本为 $selected，不能把意见绑定到 ${version.versionId}",
            )
        }
        if (cursor.versionId != version.versionId) {
            return draftRejected(
                IssueInputError.CURSOR_VERSION_MISMATCH,
                "暂停游标属于 ${cursor.versionId}，与意见版本 ${version.versionId} 不一致",
            )
        }
        val text = draft.text.trim()
        if (text.isEmpty()) {
            return draftRejected(IssueInputError.EMPTY_TEXT, "意见内容不能为空")
        }
        if (draft.timeMs == null && draft.spatial == null) {
            return draftRejected(IssueInputError.LOCATION_REQUIRED, "意见必须包含时间点或空间区域")
        }
        if (draft.timeMs != null) {
            if (!cursor.isPaused) {
                return draftRejected(IssueInputError.NOT_PAUSED, "绑定时间点前必须先暂停播放")
            }
            if (draft.timeMs < 0L) {
                return draftRejected(
                    IssueInputError.NEGATIVE_TIME,
                    "时间点不能为负值: ${draft.timeMs}ms",
                )
            }
            if (draft.timeMs > version.durationMs) {
                return draftRejected(
                    IssueInputError.TIME_OUT_OF_RANGE,
                    "时间点 ${draft.timeMs}ms 超出时长 ${version.durationMs}ms",
                    suggestedTimeMs = version.durationMs,
                )
            }
        }
        val spatial = draft.spatial
        if (spatial != null) {
            when (spatial) {
                is SpatialTarget.Point -> {
                    if (!spatial.x.isFinite() || !spatial.y.isFinite()) {
                        return draftRejected(
                            IssueInputError.NON_FINITE_COORDINATE,
                            "点坐标必须是有限数值",
                        )
                    }
                    if (spatial.x < 0f || spatial.x > 1f || spatial.y < 0f || spatial.y > 1f) {
                        return draftRejected(
                            IssueInputError.POINT_OUT_OF_BOUNDS,
                            "点坐标必须在归一化区间 [0,1] 内",
                            suggestedSpatial = SpatialTarget.Point(
                                spatial.x.coerceIn(0f, 1f),
                                spatial.y.coerceIn(0f, 1f),
                            ),
                        )
                    }
                }
                is SpatialTarget.Region -> {
                    val coords = listOf(spatial.left, spatial.top, spatial.right, spatial.bottom)
                    if (coords.any { !it.isFinite() }) {
                        return draftRejected(
                            IssueInputError.NON_FINITE_COORDINATE,
                            "区域坐标必须是有限数值",
                        )
                    }
                    if (coords.any { it < 0f || it > 1f }) {
                        val clamped = SpatialTarget.Region(
                            left = spatial.left.coerceIn(0f, 1f),
                            top = spatial.top.coerceIn(0f, 1f),
                            right = spatial.right.coerceIn(0f, 1f),
                            bottom = spatial.bottom.coerceIn(0f, 1f),
                        )
                        val suggestion = if (clamped.left < clamped.right && clamped.top < clamped.bottom) {
                            clamped
                        } else {
                            null
                        }
                        return draftRejected(
                            IssueInputError.REGION_OUT_OF_BOUNDS,
                            "区域坐标必须在归一化区间 [0,1] 内",
                            suggestedSpatial = suggestion,
                        )
                    }
                    if (spatial.left >= spatial.right || spatial.top >= spatial.bottom) {
                        return draftRejected(
                            IssueInputError.REGION_INVALID,
                            "区域必须满足 left < right 且 top < bottom",
                        )
                    }
                }
            }
        }
        return DraftOutcome(version = version, text = text)
    }

    private fun draftRejected(
        error: IssueInputError,
        detail: String,
        suggestedTimeMs: Long? = null,
        suggestedSpatial: SpatialTarget? = null,
    ): DraftOutcome = DraftOutcome(
        rejection = IssueSubmitResult.Rejected(
            error = error,
            detail = detail,
            suggestedTimeMs = suggestedTimeMs,
            suggestedSpatial = suggestedSpatial,
        ),
    )

    companion object {
        fun fromJson(
            raw: String?,
            clock: () -> Long = { 0L },
            remoteDispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
            sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
        ): ReviewWorkspace? {
            val state = ReviewStateCodec.decode(raw) ?: return null
            return ReviewWorkspace(state, clock, remoteDispatch, sideEffects)
        }
    }
}
