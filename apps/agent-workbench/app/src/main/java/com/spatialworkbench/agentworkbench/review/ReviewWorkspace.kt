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

    // Ephemeral per-version playhead. Never serialized; keeps each version's cursor isolated so
    // switching or reopening a version restores only that version's position.
    private val playbackByVersion = LinkedHashMap<String, PlaybackState>()

    // Ephemeral active picture rectangle of the selected version. Cleared whenever the selection
    // moves to another version, when a rebind is attempted for the selected version, or when a
    // change request transitions to comparison layout. Never serialized: a freshly constructed or
    // decoded workspace starts unbound and must rebind before accepting spatial annotations.
    private var boundContentRect: VersionContentRect? = null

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
        ReviewValidator.identifierError(normalizedTaskId, "taskId")?.let { detail ->
            return TaskLinkResult.Rejected(CatalogError.TASK_ID_INVALID, detail)
        }
        if (state.taskLinks.any { it.taskId == normalizedTaskId }) {
            return TaskLinkResult.Rejected(CatalogError.TASK_DUPLICATE, "任务 $normalizedTaskId 已映射")
        }
        // New link bindings must never accept padded, control or invisible identifiers, even when a
        // legacy snapshot happens to carry one.
        ReviewValidator.identifierError(workId, "workId")?.let { detail ->
            return TaskLinkResult.Rejected(CatalogError.INVALID_WORK, detail)
        }
        ReviewValidator.identifierError(versionId, "versionId")?.let { detail ->
            return TaskLinkResult.Rejected(CatalogError.INVALID_WORK, detail)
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
        ReviewValidator.identifierError(normalizedTaskId, "taskId")?.let { detail ->
            return TaskLinkResult.Rejected(CatalogError.TASK_ID_INVALID, detail)
        }
        if (state.taskLinks.any { it.taskId == normalizedTaskId }) {
            return TaskLinkResult.Rejected(CatalogError.TASK_DUPLICATE, "任务 $normalizedTaskId 已映射")
        }
        if (agentId != null && agentId.isNotEmpty()) {
            // The optional agent id is a new write as well: no surrogate, control, invisible filler
            // or padding survives into a freshly minted link.
            ReviewValidator.identifierError(agentId, "agentId")?.let { detail ->
                return TaskLinkResult.Rejected(CatalogError.TASK_ID_INVALID, detail)
            }
        }
        val normalizedAgentId = agentId?.trim()?.takeIf { it.isNotEmpty() }
        val link = TaskWorkLink.RemoteTaskLink(
            taskId = normalizedTaskId,
            agentId = normalizedAgentId,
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
        val previousVersionId = state.selectedVersionId
        val notice = switchNoticeFor(previousVersionId, version)
        clearContentRectIfLeaving(version.versionId)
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
            switchNotice = notice,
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
        val notice = switchNoticeFor(state.selectedVersionId, version)
        clearContentRectIfLeaving(version.versionId)
        state = state.copy(selectedWorkId = work.workId, selectedVersionId = version.versionId)
        return ReviewSelectionResult.Selected(versionEntry(version), switchNotice = notice)
    }

    /**
     * Binds the active picture rectangle of the selected [versionId] for a viewport of
     * [viewportWidth] x [viewportHeight]. The binding drives every later issue draft for that
     * version until the selection moves on. Malformed viewports (zero or negative extent), unknown
     * versions and versions other than the selected one are rejected explicitly; they never
     * degrade into an unbounded full-frame assumption.
     */
    fun setContentRect(versionId: String, viewportWidth: Int, viewportHeight: Int): ContentRectResult {
        // A new viewport binding is a new binding entry: legacy padded or control-carrying ids are
        // rejected here so `Bound` and `canSubmitIssue` can never disagree with `submitIssue`.
        ReviewValidator.identifierError(versionId, "versionId")?.let { detail ->
            return ContentRectResult.Rejected(IssueInputError.VERSION_ID_INVALID, detail)
        }
        val version = findVersion(versionId)
            ?: return ContentRectResult.Rejected(IssueInputError.UNKNOWN_VERSION, "未知版本 $versionId")
        if (version.versionId != state.selectedVersionId) {
            return ContentRectResult.Rejected(
                IssueInputError.VERSION_NOT_SELECTED,
                "当前所选版本为 ${state.selectedVersionId}，不能绑定 ${version.versionId} 的有效画面矩形",
            )
        }
        // Fail closed: any rebind attempt for the selected version invalidates the previous
        // binding first. A rejected geometry never leaves the old rectangle active.
        boundContentRect = null
        if (viewportWidth <= 0 || viewportHeight <= 0) {
            return ContentRectResult.Rejected(
                IssueInputError.CONTENT_RECT_INVALID,
                "视口尺寸 ${viewportWidth}x${viewportHeight} 无效，宽高必须大于 0",
            )
        }
        val rect = ReviewViewportGeometry.contentRect(version.media, viewportWidth, viewportHeight)
            ?: return ContentRectResult.Rejected(
                IssueInputError.CONTENT_RECT_INVALID,
                "版本 $versionId 在视口 ${viewportWidth}x${viewportHeight} 下没有有效画面矩形",
            )
        ReviewValidator.contentRectError(rect)?.let { detail ->
            return ContentRectResult.Rejected(
                IssueInputError.CONTENT_RECT_INVALID,
                "版本 $versionId 在视口 ${viewportWidth}x${viewportHeight} 下的画面矩形无效: $detail",
            )
        }
        val binding = VersionContentRect(version.versionId, rect)
        boundContentRect = binding
        return ContentRectResult.Bound(binding)
    }

    /** The rectangle bound to [versionId] by [setContentRect], or null when nothing is bound. */
    fun contentRectFor(versionId: String): ContentRect? =
        boundContentRect?.takeIf { it.versionId == versionId }?.contentRect

    private fun clearContentRectIfLeaving(nextVersionId: String) {
        if (boundContentRect?.versionId != nextVersionId) boundContentRect = null
    }

    /**
     * Explicitly maps a time point from the selected source version onto [targetVersionId].
     * Different durations never silently remap: they reject with a warning instead.
     */
    fun projectTimePoint(timeMs: Long, targetVersionId: String): TimeProjectionResult {
        val sourceId = state.selectedVersionId
            ?: return TimeProjectionResult.Rejected("未选择源版本，无法映射时间点")
        val source = findVersion(sourceId)
            ?: return TimeProjectionResult.Rejected("未知源版本 $sourceId")
        val target = findVersion(targetVersionId)
            ?: return TimeProjectionResult.Rejected("未知目标版本 $targetVersionId")
        if (source.workId != target.workId) {
            return TimeProjectionResult.Rejected("源版本与目标版本不属于同一作品，不能映射时间点")
        }
        if (timeMs < 0L) return TimeProjectionResult.Rejected("时间点不能为负值: ${timeMs}ms")
        if (timeMs > source.durationMs) {
            return TimeProjectionResult.Rejected("时间点 ${timeMs}ms 超出源版本时长 ${source.durationMs}ms")
        }
        if (source.durationMs != target.durationMs) {
            return TimeProjectionResult.Rejected(
                "时长由 ${source.durationMs}ms 变为 ${target.durationMs}ms，时间点不能直接对齐",
            )
        }
        if (timeMs > target.durationMs) {
            return TimeProjectionResult.Rejected("时间点 ${timeMs}ms 超出目标版本时长 ${target.durationMs}ms")
        }
        return TimeProjectionResult.Projected(timeMs, exact = true)
    }

    private fun switchNoticeFor(previousVersionId: String?, next: WorkVersion): VersionSwitchNotice? {
        if (previousVersionId == null || previousVersionId == next.versionId) return null
        val previous = findVersion(previousVersionId) ?: return null
        val delta = next.durationMs - previous.durationMs
        val changed = delta != 0L
        val alignment = if (changed) {
            TimeAlignment.UNAVAILABLE_DURATION_CHANGED
        } else {
            TimeAlignment.EXACT
        }
        val message = if (changed) {
            "切换版本 ${previous.versionId} → ${next.versionId}：时长由 ${previous.durationMs}ms 变为 " +
                "${next.durationMs}ms，旧版时间点不能直接映射到新版"
        } else {
            "切换版本 ${previous.versionId} → ${next.versionId}：时长一致（${next.durationMs}ms）"
        }
        return VersionSwitchNotice(
            fromVersionId = previous.versionId,
            toVersionId = next.versionId,
            durationBeforeMs = previous.durationMs,
            durationAfterMs = next.durationMs,
            durationDeltaMs = delta,
            timeAlignment = alignment,
            requiresAttention = changed,
            message = message,
        )
    }

    /**
     * Records the paused/playing position for the currently selected version. Rejects negative or
     * out-of-range positions with a suggested clamp instead of silently wrapping across versions.
     */
    fun updatePlayback(positionMs: Long, isPaused: Boolean): PlaybackSeekResult {
        val selectedId = state.selectedVersionId
            ?: return PlaybackSeekResult.Rejected(PlaybackError.NO_SELECTED_VERSION, "未选择版本，无法定位播放位置")
        val version = findVersion(selectedId)
            ?: return PlaybackSeekResult.Rejected(PlaybackError.NO_SELECTED_VERSION, "未知版本 $selectedId")
        if (positionMs < 0L) {
            return PlaybackSeekResult.Rejected(
                PlaybackError.NEGATIVE_POSITION,
                "播放位置不能为负值: ${positionMs}ms",
                suggestedPositionMs = 0L,
            )
        }
        if (positionMs > version.durationMs) {
            return PlaybackSeekResult.Rejected(
                PlaybackError.POSITION_OUT_OF_RANGE,
                "播放位置 ${positionMs}ms 超出时长 ${version.durationMs}ms",
                suggestedPositionMs = version.durationMs,
            )
        }
        val playback = PlaybackState(
            versionId = version.versionId,
            positionMs = positionMs,
            isPaused = isPaused,
            durationMs = version.durationMs,
        )
        playbackByVersion[version.versionId] = playback
        return PlaybackSeekResult.Positioned(playback)
    }

    /** Returns the last recorded playhead for [versionId] clamped to that version's duration. */
    fun playbackStateFor(versionId: String): PlaybackState? {
        val version = findVersion(versionId) ?: return null
        val stored = playbackByVersion[versionId] ?: return null
        return stored.copy(positionMs = stored.positionMs.coerceIn(0L, version.durationMs))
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
        val spatial = outcome.persistedSpatial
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
            // A new issue id is a new write: isolated surrogates or invisible fillers would collide
            // with other ids once persisted as UTF-8, so they never enter the state.
            ReviewValidator.identifierError(trimmed, "issueId")?.let { detail ->
                return IssueSubmitResult.Rejected(IssueInputError.ISSUE_ID_INVALID, detail)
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
            spatial = spatial,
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
        ReviewValidator.identifierError(issueId, "issueId")?.let { detail ->
            return IssueSubmitResult.Rejected(IssueInputError.ISSUE_ID_INVALID, detail)
        }
        val index = state.issues.indexOfFirst { it.issueId == issueId }
        if (index < 0) {
            return IssueSubmitResult.Rejected(IssueInputError.ISSUE_NOT_FOUND, "未找到意见 $issueId")
        }
        val existing = state.issues[index]
        // Keeping the stored moment is not a new capture: only a timeMs that differs from the
        // stored one must come from a verified paused cursor, exactly like `updateIssueEdges`.
        val keepsStoredTime = draft.timeMs != null && draft.timeMs == existing.timeMs
        val outcome = validateDraft(draft, cursor, requirePausedForTime = !keepsStoredTime)
        outcome.rejection?.let { return it }
        val version = outcome.version ?: return IssueSubmitResult.Rejected(
            IssueInputError.UNKNOWN_VERSION,
            "未知版本",
        )
        if (existing.versionId != version.versionId) {
            return IssueSubmitResult.Rejected(
                IssueInputError.ISSUE_VERSION_MISMATCH,
                "意见 $issueId 属于 ${existing.versionId}，不能迁移到 ${version.versionId}",
            )
        }
        val updated = existing.copy(
            versionId = existing.versionId,
            timeMs = draft.timeMs,
            spatial = outcome.persistedSpatial,
            text = outcome.text,
            updatedAtMs = clock(),
            revision = existing.revision + 1,
        )
        val issues = state.issues.toMutableList()
        issues[index] = updated
        state = state.copy(issues = issues)
        return IssueSubmitResult.Accepted(updated)
    }

    /**
     * Text-only update of an existing issue. The stored content-relative [ReviewIssue.spatial] and
     * [ReviewIssue.timeMs] stay bit-identical: nothing is re-projected through the viewport
     * transform. A spatial issue still requires a live viewport binding, so an unbound workspace can
     * never mutate it.
     */
    fun updateIssueNote(issueId: String, text: String): IssueSubmitResult {
        val existing = state.issues.firstOrNull { it.issueId == issueId }
            ?: return IssueSubmitResult.Rejected(IssueInputError.ISSUE_NOT_FOUND, "未找到意见 $issueId")
        return updateStoredIssue(issueId, existing, text, existing.timeMs, emptyMap(), null)
    }

    /**
     * Partial spatial edit: only the edges present in [edges] carry viewport coordinates and are
     * converted to content-relative; every untouched edge keeps its stored Float bit pattern, so a
     * single-edge edit can never drift the other edges.
     *
     * [cursor] is the caller's current playhead. It is only required when the call writes a time
     * anchor that differs from [ReviewIssue.timeMs]: a new moment must be captured while paused.
     */
    fun updateIssueEdges(
        issueId: String,
        text: String,
        timeMs: Long?,
        edges: Map<SpatialEdge, Float>,
        cursor: PauseCursor? = null,
    ): IssueSubmitResult {
        val existing = state.issues.firstOrNull { it.issueId == issueId }
            ?: return IssueSubmitResult.Rejected(IssueInputError.ISSUE_NOT_FOUND, "未找到意见 $issueId")
        return updateStoredIssue(issueId, existing, text, timeMs, edges, cursor)
    }

    private fun updateStoredIssue(
        issueId: String,
        existing: ReviewIssue,
        text: String,
        timeMs: Long?,
        edges: Map<SpatialEdge, Float>,
        cursor: PauseCursor?,
    ): IssueSubmitResult {
        val selected = state.selectedVersionId
        if (selected.isNullOrBlank()) {
            return IssueSubmitResult.Rejected(IssueInputError.VERSION_REQUIRED, "未选择版本，无法更新意见")
        }
        // Every mutation is a new write: legacy padded / control-carrying identifiers are refused
        // here instead of being silently propagated into a state that can no longer round-trip.
        ReviewValidator.identifierError(issueId, "issueId")?.let { detail ->
            return IssueSubmitResult.Rejected(IssueInputError.ISSUE_ID_INVALID, detail)
        }
        ReviewValidator.identifierError(existing.versionId, "versionId")?.let { detail ->
            return IssueSubmitResult.Rejected(IssueInputError.VERSION_ID_INVALID, detail)
        }
        if (existing.versionId != selected) {
            return IssueSubmitResult.Rejected(
                IssueInputError.VERSION_NOT_SELECTED,
                "当前所选版本为 $selected，不能编辑 ${existing.versionId} 的意见",
            )
        }
        val version = findVersion(existing.versionId)
            ?: return IssueSubmitResult.Rejected(
                IssueInputError.UNKNOWN_VERSION,
                "未知版本 ${existing.versionId}",
            )
        if (version.origin is ReviewOrigin.RemoteTask) {
            return IssueSubmitResult.Rejected(
                IssueInputError.REMOTE_VERSION_NOT_CONNECTED,
                "版本 ${existing.versionId} 来自远端任务，尚未接入（待上游）",
            )
        }
        if (version.availability != VersionAvailability.AVAILABLE) {
            return IssueSubmitResult.Rejected(
                IssueInputError.SOURCE_UNAVAILABLE,
                "版本 ${existing.versionId} 不可访问，不能更新意见",
            )
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return IssueSubmitResult.Rejected(IssueInputError.EMPTY_TEXT, "意见内容不能为空")
        }
        if (timeMs != null) {
            if (timeMs < 0L) {
                return IssueSubmitResult.Rejected(IssueInputError.NEGATIVE_TIME, "时间点不能为负值: ${timeMs}ms")
            }
            if (timeMs > version.durationMs) {
                return IssueSubmitResult.Rejected(
                    IssueInputError.TIME_OUT_OF_RANGE,
                    "时间点 ${timeMs}ms 超出时长 ${version.durationMs}ms",
                    suggestedTimeMs = version.durationMs,
                )
            }
        }
        // A NEW time anchor is a capture: it must come from a verified paused cursor of this
        // version, exactly like `updateIssue`. Keeping the stored timeMs needs no cursor.
        if (timeMs != null && timeMs != existing.timeMs) {
            if (cursor == null) {
                return IssueSubmitResult.Rejected(
                    IssueInputError.NOT_PAUSED,
                    "写入新的时间点前必须先暂停播放",
                )
            }
            if (cursor.versionId != version.versionId) {
                return IssueSubmitResult.Rejected(
                    IssueInputError.CURSOR_VERSION_MISMATCH,
                    "暂停游标属于 ${cursor.versionId}，与意见版本 ${version.versionId} 不一致",
                )
            }
            if (!cursor.isPaused) {
                return IssueSubmitResult.Rejected(
                    IssueInputError.NOT_PAUSED,
                    "绑定时间点前必须先暂停播放",
                )
            }
        }
        val stored = existing.spatial
        if (stored == null && edges.isNotEmpty()) {
            return IssueSubmitResult.Rejected(
                IssueInputError.LOCATION_REQUIRED,
                "意见没有已存空间目标，不能做局部改边",
            )
        }
        val bound = if (stored == null) null else contentRectFor(version.versionId)
        if (stored != null && bound == null) {
            return IssueSubmitResult.Rejected(
                IssueInputError.CONTENT_RECT_INVALID,
                "版本 ${version.versionId} 尚未绑定有效画面矩形，必须先调用 setContentRect 绑定当前版本视口",
            )
        }
        var merged = stored
        if (stored != null && bound != null) {
            val region = stored as? SpatialTarget.Region
            if (region == null && edges.isNotEmpty()) {
                return IssueSubmitResult.Rejected(
                    IssueInputError.REGION_INVALID,
                    "点目标不支持局部改边，请整体重设坐标",
                )
            }
            if (region != null && edges.isNotEmpty()) {
                val rejection = partialEdgeRejection(region, edges, bound)
                if (rejection != null) return rejection
            }
            if (region != null) {
                var left = region.left
                var top = region.top
                var right = region.right
                var bottom = region.bottom
                for ((edge, value) in edges) {
                    when (edge) {
                        SpatialEdge.LEFT -> left = bound.toRelativeX(value)
                        SpatialEdge.TOP -> top = bound.toRelativeY(value)
                        SpatialEdge.RIGHT -> right = bound.toRelativeX(value)
                        SpatialEdge.BOTTOM -> bottom = bound.toRelativeY(value)
                    }
                }
                merged = SpatialTarget.Region(left, top, right, bottom)
                transformedSpatialRejection(merged)?.rejection?.let { return it }
                val projected = bound.fromContentRelative(merged) as SpatialTarget.Region
                if (!(projected.left < projected.right && projected.top < projected.bottom)) {
                    return IssueSubmitResult.Rejected(
                        IssueInputError.REGION_INVALID,
                        "归一化后的区域回映到当前视口后不再满足 left < right 且 top < bottom",
                    )
                }
            }
        }
        // The persisted issue must never lose both anchors: an empty location would make the whole
        // snapshot fail `validateState` and turn `fromJson(toJson())` into null.
        if (timeMs == null && merged == null) {
            return IssueSubmitResult.Rejected(
                IssueInputError.LOCATION_REQUIRED,
                "意见必须包含时间点或空间区域",
            )
        }
        val index = state.issues.indexOfFirst { it.issueId == issueId }
        val updated = existing.copy(
            timeMs = timeMs,
            spatial = merged,
            text = trimmed,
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
        // A change request is a new write: the source version must be a legal new-write identifier
        // before any geometry, pause or membership rule is evaluated.
        ReviewValidator.identifierError(sourceVersionId, "versionId")?.let { detail ->
            return ChangeRequestSubmitResult.Rejected(ChangeRequestError.VERSION_ID_INVALID, detail)
        }
        // A legacy snapshot may carry a padded / control-carrying workId; a new request never
        // propagates it into a freshly minted change request.
        ReviewValidator.identifierError(workId, "workId")?.let { detail ->
            return ChangeRequestSubmitResult.Rejected(ChangeRequestError.VERSION_ID_INVALID, detail)
        }
        val normalizedRound = roundId.trim()
        if (normalizedRound.isEmpty()) {
            return ChangeRequestSubmitResult.Rejected(
                ChangeRequestError.ROUND_ID_REQUIRED,
                "roundId 不能为空",
            )
        }
        ReviewValidator.identifierError(normalizedRound, "roundId")?.let { detail ->
            return ChangeRequestSubmitResult.Rejected(ChangeRequestError.ROUND_ID_INVALID, detail)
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
            ReviewValidator.identifierError(issueId, "issueId")?.let { detail ->
                return ChangeRequestSubmitResult.Rejected(ChangeRequestError.ISSUE_ID_INVALID, detail)
            }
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
        val existing = state.changeRequests.firstOrNull {
            it.workId == workId &&
                it.sourceVersionId == sourceVersionId &&
                it.roundId == normalizedRound
        }
        if (existing != null) {
            return ChangeRequestSubmitResult.Accepted(existing, reused = true)
        }
        val baseKey = ReviewIds.changeRequestKey(workId, sourceVersionId, normalizedRound)
        var idempotencyKey = baseKey
        if (state.changeRequests.any { it.idempotencyKey == idempotencyKey }) {
            var attempt = 0
            while (state.changeRequests.any { it.idempotencyKey == idempotencyKey }) {
                idempotencyKey = ReviewIds.changeRequestKeyV2(baseKey, attempt)
                attempt++
            }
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
        // Advancing a request into comparison is a new write on both version ids.
        ReviewValidator.identifierError(request.sourceVersionId, "versionId")?.let { detail ->
            return ChangeRequestAttachResult.Rejected(ChangeRequestError.VERSION_ID_INVALID, detail)
        }
        ReviewValidator.identifierError(targetVersionId, "versionId")?.let { detail ->
            return ChangeRequestAttachResult.Rejected(ChangeRequestError.VERSION_ID_INVALID, detail)
        }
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
        // Entering the comparison layout invalidates the source viewport binding; the comparison
        // surface must bind its own viewport before accepting spatial annotations.
        boundContentRect = null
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
        ReviewValidator.identifierError(versionId, "versionId")?.let { detail ->
            return ReviewDecisionResult.Rejected(ReviewDecisionError.VERSION_ID_INVALID, detail)
        }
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
        val normalizedNote = note?.trim()?.takeIf { it.isNotEmpty() }
        val existing = decisionFor(versionId)
        // Only an exact replay (same status, same normalized note) is idempotent. A changed note is
        // a new human revision and must be persisted, never dropped in favour of the earlier one.
        if (existing.revision > 0 && existing.status == status && existing.note == normalizedNote) {
            return ReviewDecisionResult.Accepted(existing, reused = true)
        }
        val decision = ReviewDecision(
            versionId = versionId,
            status = status,
            actor = ReviewDecisionActor.HUMAN_OPERATOR,
            decidedAtMs = clock(),
            note = normalizedNote,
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
        ReviewValidator.identifierError(versionId, "versionId")?.let { detail ->
            return AutomatedReportResult.Rejected(ReviewDecisionError.VERSION_ID_INVALID, detail)
        }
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
        ReviewValidator.identifierError(normalizedReportId, "reportId")?.let { detail ->
            return AutomatedReportResult.Rejected(ReviewDecisionError.REPORT_ID_INVALID, detail)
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
        /** Rect the viewport coordinates were checked against; null means full-frame viewport. */
        val contentRect: ContentRect? = null,
        /** Spatial target already normalized to content-relative coordinates and re-validated. */
        val persistedSpatial: SpatialTarget? = null,
    )

    private fun validateDraft(
        draft: IssueDraft,
        cursor: PauseCursor,
        requirePausedForTime: Boolean = true,
    ): DraftOutcome {
        val selected = state.selectedVersionId
        if (selected.isNullOrBlank()) {
            return draftRejected(IssueInputError.VERSION_REQUIRED, "未选择版本，无法绑定意见")
        }
        if (draft.versionId.isBlank()) {
            return draftRejected(IssueInputError.VERSION_REQUIRED, "未指定意见所属版本")
        }
        ReviewValidator.identifierError(draft.versionId, "versionId")?.let { detail ->
            return draftRejected(IssueInputError.VERSION_ID_INVALID, detail)
        }
        val versionId = draft.versionId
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
            if (requirePausedForTime && !cursor.isPaused) {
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
        val declaredRect = draft.contentRect
        if (declaredRect != null) {
            ReviewValidator.contentRectError(declaredRect)?.let { detail ->
                return draftRejected(IssueInputError.CONTENT_RECT_INVALID, detail)
            }
        }
        // The viewport binding is the only authoritative rect. A draft rect may repeat it but can
        // never substitute for a missing binding, nor swap in a rectangle for another viewport.
        val boundRect = contentRectFor(version.versionId)
        if (boundRect != null && declaredRect != null && declaredRect != boundRect) {
            return draftRejected(
                IssueInputError.CONTENT_RECT_INVALID,
                "传入的有效画面矩形与版本 ${version.versionId} 绑定的矩形不一致，拒绝跨版矩形",
            )
        }
        val spatial = draft.spatial
        // Every spatial write is a viewport-coordinate write: no binding, no write. Equality with
        // the stored (content-relative) target is never a reason to skip the guard, the black-bar
        // check or the transform.
        if (spatial != null && boundRect == null) {
            return draftRejected(
                IssueInputError.CONTENT_RECT_INVALID,
                "版本 ${version.versionId} 尚未绑定有效画面矩形，必须先调用 setContentRect 绑定当前版本视口",
            )
        }
        val contentRect = boundRect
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
            if (contentRect != null && !ReviewValidator.insideContentRect(contentRect, spatial)) {
                return draftRejected(
                    IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
                    "空间坐标落在有效画面矩形外（黑边/信箱区），拒绝标注",
                )
            }
        }
        val persisted = when {
            spatial == null -> null
            contentRect != null -> contentRect.toContentRelative(spatial)
            else -> spatial
        }
        if (persisted != null) {
            transformedSpatialRejection(persisted)?.let { return it }
        }
        return DraftOutcome(version = version, text = text, contentRect = contentRect, persistedSpatial = persisted)
    }

    /**
     * Validates a partial edge edit in the CURRENT viewport before any conversion happens: the
     * untouched edges are projected back from the stored content-relative target, the edited edges
     * come from the caller, and the composed four-tuple must stay finite, inside the bound
     * rectangle and strictly ordered. A per-edge check alone cannot see a single edited edge that
     * equals its opposite edge, which would degrade the region to zero area.
     */
    private fun partialEdgeRejection(
        region: SpatialTarget.Region,
        edges: Map<SpatialEdge, Float>,
        bound: ContentRect,
    ): IssueSubmitResult.Rejected? {
        val current = bound.fromContentRelative(region) as SpatialTarget.Region
        var left = current.left
        var top = current.top
        var right = current.right
        var bottom = current.bottom
        for ((edge, value) in edges) {
            when (edge) {
                SpatialEdge.LEFT -> left = value
                SpatialEdge.TOP -> top = value
                SpatialEdge.RIGHT -> right = value
                SpatialEdge.BOTTOM -> bottom = value
            }
        }
        if (listOf(left, top, right, bottom).any { !it.isFinite() }) {
            return IssueSubmitResult.Rejected(
                IssueInputError.NON_FINITE_COORDINATE,
                "区域坐标必须是有限数值",
            )
        }
        if (!bound.containsViewportX(left) ||
            !bound.containsViewportX(right) ||
            !bound.containsViewportY(top) ||
            !bound.containsViewportY(bottom)
        ) {
            return IssueSubmitResult.Rejected(
                IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
                "空间坐标落在有效画面矩形外（黑边/信箱区），拒绝标注",
            )
        }
        if (!(left < right && top < bottom)) {
            return IssueSubmitResult.Rejected(
                IssueInputError.REGION_INVALID,
                "当前视口下的区域必须满足 left < right 且 top < bottom",
            )
        }
        return null
    }

    /**
     * Float rounding after content-rect normalization can collapse a valid region to zero extent
     * (`left == right`). Such a value would poison persistence, so it is rejected before state
     * mutation instead of being stored.
     */
    private fun transformedSpatialRejection(persisted: SpatialTarget): DraftOutcome? = when (persisted) {
        is SpatialTarget.Point -> when {
            !persisted.x.isFinite() || !persisted.y.isFinite() -> draftRejected(
                IssueInputError.NON_FINITE_COORDINATE,
                "归一化后的点坐标必须是有限数值",
            )
            persisted.x < 0f || persisted.x > 1f || persisted.y < 0f || persisted.y > 1f -> draftRejected(
                IssueInputError.POINT_OUT_OF_BOUNDS,
                "归一化后的点坐标必须在 [0,1] 内",
            )
            else -> null
        }
        is SpatialTarget.Region -> {
            val coords = listOf(persisted.left, persisted.top, persisted.right, persisted.bottom)
            if (coords.any { !it.isFinite() } ||
                coords.any { it < 0f || it > 1f } ||
                persisted.left >= persisted.right ||
                persisted.top >= persisted.bottom
            ) {
                draftRejected(
                    IssueInputError.REGION_INVALID,
                    "归一化后的区域发生坍缩或越界，必须保持 left < right 且 top < bottom",
                )
            } else {
                null
            }
        }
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
