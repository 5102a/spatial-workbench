package com.spatialworkbench.agentworkbench.review

import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage

/**
 * Bilingual copy for the REVIEW-01..04 panel and its pure-JVM controller.
 *
 * Follows the existing [ApprovalSheetSpec]-style convention: one immutable copy table per
 * [ResolvedLanguage], selected with [copyFor]. The language itself still comes from
 * [com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings.language] and `isZh`, so no second
 * localization mechanism is introduced.
 */
object ReviewWorkspaceCopySpec {
    val zhCn: ReviewWorkspaceCopy = ReviewWorkspaceCopy(
        language = ResolvedLanguage.ZH_CN,
        panelTitle = "KR1.8 本地审阅 · 作品/版本/意见/交回/判断",
        noVersionSelected = "未选版本",
        sectionCatalogTitle = "REVIEW-01 作品 · 版本 · 来源映射",
        emptyCatalogNotice = "暂无本地合成作品；远端任务作品尚未接入（NOT_IMPLEMENTED_UPSTREAM）",
        statusCurrent = "当前",
        statusSwitchable = "可切换",
        statusOpened = "已打开",
        statusOpen = "打开",
        sectionIssueTitle = "REVIEW-02 定位意见（时间点 / 区域）",
        issueNoVersionHint = "先打开一个本地合成版本，才能绑定意见",
        issueOptionTime = "时间点",
        issueOptionRegion = "区域",
        issueCursorPaused = "暂停中",
        issueCursorResume = "继续播放",
        regionLeft = "左",
        regionTop = "上",
        regionRight = "右",
        regionBottom = "下",
        issueDraftPlaceholder = "描述问题，将绑定到当前所选版本",
        issueSaveButton = "保存意见",
        issueUpdateButton = "保存更正",
        issueCancelEditButton = "取消编辑",
        issueApplySuggestionButton = "应用更正建议",
        issueSuggestionRegion = "更正区域",
        issueSuggestionNone = "无",
        issueEditActive = "编辑中",
        issueEdit = "更正",
        issueChecked = "已加入交回",
        issueCheck = "加入交回",
        sectionChangeRequestTitle = "REVIEW-03 交回修改（幂等）与前后两版对照",
        changeRequestRoundPlaceholder = "轮次 roundId",
        changeRequestSubmitButton = "交回修改（本地）",
        sectionDecisionTitle = "REVIEW-04 人工最终判断（绑定所选版本）",
        decisionNoVersion = "未选版本：待看/需修改/通过均不可用",
        decisionConfirmActive = "已确认：人工显式判断",
        decisionConfirm = "确认由人工显式判断",
        decisionNotePlaceholder = "人工备注（可选）",
        decisionMarkNeedsChanges = "标记需修改",
        decisionApprove = "标记通过",
        decisionBoundaryNote = "换版不继承判断；不触发发布/外发/删除/覆盖原件",
        sectionBoundaryTitle = "不可用操作（显式未接入）",
        sectionPersistenceSave = "保存本地审阅状态",
        sectionPersistenceReopen = "重新打开本地审阅状态",
        persistenceNote = "仅写专用审阅状态文件，不触碰原始媒体",
        persistenceUnavailableHint = "本地状态文件未配置；保存/重开不可用",
        boundaryLabels = mapOf(
            "publish" to "发布作品",
            "send_external" to "外发作品",
            "delete_original" to "删除原件",
            "overwrite_original" to "覆盖原件",
            "remote_dispatch" to "远端交回执行",
            "remote_receipt" to "远端回执",
        ),
        boundaryReasons = mapOf(
            "publish" to "NOT_AVAILABLE_UPSTREAM：本地审阅切片不会发布",
            "send_external" to "NOT_AVAILABLE_UPSTREAM：本地审阅切片不会外发",
            "delete_original" to "NOT_AVAILABLE_UPSTREAM：本地审阅切片不会删除原件",
            "overwrite_original" to "NOT_AVAILABLE_UPSTREAM：本地审阅切片不会覆盖原件",
            "remote_dispatch" to "NOT_IMPLEMENTED_UPSTREAM：远端任务下发尚未接入",
            "remote_receipt" to "NOT_AVAILABLE_UPSTREAM：远端回执尚未接入",
        ),
    )

    val enUs: ReviewWorkspaceCopy = ReviewWorkspaceCopy(
        language = ResolvedLanguage.EN_US,
        panelTitle = "KR1.8 Local Review · Works / Versions / Issues / Change Requests / Decisions",
        noVersionSelected = "No version selected",
        sectionCatalogTitle = "REVIEW-01 Works · Versions · Origin Mapping",
        emptyCatalogNotice = "No local synthetic works yet; remote task works are not connected (NOT_IMPLEMENTED_UPSTREAM)",
        statusCurrent = "Current",
        statusSwitchable = "Switchable",
        statusOpened = "Opened",
        statusOpen = "Open",
        sectionIssueTitle = "REVIEW-02 Anchored Issues (Time Point / Region)",
        issueNoVersionHint = "Open a local synthetic version before binding issues",
        issueOptionTime = "Time point",
        issueOptionRegion = "Region",
        issueCursorPaused = "Paused",
        issueCursorResume = "Resume",
        regionLeft = "left",
        regionTop = "top",
        regionRight = "right",
        regionBottom = "bottom",
        issueDraftPlaceholder = "Describe the issue; it will bind to the selected version",
        issueSaveButton = "Save issue",
        issueUpdateButton = "Save correction",
        issueCancelEditButton = "Cancel edit",
        issueApplySuggestionButton = "Apply suggested correction",
        issueSuggestionRegion = "corrected region",
        issueSuggestionNone = "None",
        issueEditActive = "Editing",
        issueEdit = "Edit",
        issueChecked = "Added to change request",
        issueCheck = "Add to change request",
        sectionChangeRequestTitle = "REVIEW-03 Change Requests (Idempotent) & Version Comparison",
        changeRequestRoundPlaceholder = "Round roundId",
        changeRequestSubmitButton = "Submit Change Request (Local)",
        sectionDecisionTitle = "REVIEW-04 Human Final Decision (Bound to Selected Version)",
        decisionNoVersion = "No version selected: pending review, needs changes, and approve are all unavailable",
        decisionConfirmActive = "Confirmed: explicit human decision",
        decisionConfirm = "Confirm explicit human decision",
        decisionNotePlaceholder = "Human note (optional)",
        decisionMarkNeedsChanges = "Mark needs changes",
        decisionApprove = "Mark approved",
        decisionBoundaryNote = "Decisions do not carry across versions; no publish/send/delete/overwrite of originals",
        sectionBoundaryTitle = "Unavailable Actions (Explicitly Not Connected)",
        sectionPersistenceSave = "Save local review state",
        sectionPersistenceReopen = "Reopen local review state",
        persistenceNote = "Writes only the dedicated review state file; original media is never touched",
        persistenceUnavailableHint = "Local state file is not configured; save/reopen unavailable",
        boundaryLabels = mapOf(
            "publish" to "Publish work",
            "send_external" to "Send work externally",
            "delete_original" to "Delete original",
            "overwrite_original" to "Overwrite original",
            "remote_dispatch" to "Remote change request dispatch",
            "remote_receipt" to "Remote receipt",
        ),
        boundaryReasons = mapOf(
            "publish" to "NOT_AVAILABLE_UPSTREAM: local review slice does not publish",
            "send_external" to "NOT_AVAILABLE_UPSTREAM: local review slice does not send externally",
            "delete_original" to "NOT_AVAILABLE_UPSTREAM: local review slice does not delete originals",
            "overwrite_original" to "NOT_AVAILABLE_UPSTREAM: local review slice does not overwrite originals",
            "remote_dispatch" to "NOT_IMPLEMENTED_UPSTREAM: remote task dispatch is not connected yet",
            "remote_receipt" to "NOT_AVAILABLE_UPSTREAM: remote receipt is not connected yet",
        ),
    )

    fun copyFor(language: ResolvedLanguage): ReviewWorkspaceCopy = when (language) {
        ResolvedLanguage.ZH_CN -> zhCn
        ResolvedLanguage.EN_US -> enUs
    }
}

data class ReviewWorkspaceCopy(
    val language: ResolvedLanguage,
    val panelTitle: String,
    val noVersionSelected: String,
    val sectionCatalogTitle: String,
    val emptyCatalogNotice: String,
    val statusCurrent: String,
    val statusSwitchable: String,
    val statusOpened: String,
    val statusOpen: String,
    val sectionIssueTitle: String,
    val issueNoVersionHint: String,
    val issueOptionTime: String,
    val issueOptionRegion: String,
    val issueCursorPaused: String,
    val issueCursorResume: String,
    val regionLeft: String,
    val regionTop: String,
    val regionRight: String,
    val regionBottom: String,
    val issueDraftPlaceholder: String,
    val issueSaveButton: String,
    val issueUpdateButton: String,
    val issueCancelEditButton: String,
    val issueApplySuggestionButton: String,
    val issueSuggestionRegion: String,
    val issueSuggestionNone: String,
    val issueEditActive: String,
    val issueEdit: String,
    val issueChecked: String,
    val issueCheck: String,
    val sectionChangeRequestTitle: String,
    val changeRequestRoundPlaceholder: String,
    val changeRequestSubmitButton: String,
    val sectionDecisionTitle: String,
    val decisionNoVersion: String,
    val decisionConfirmActive: String,
    val decisionConfirm: String,
    val decisionNotePlaceholder: String,
    val decisionMarkNeedsChanges: String,
    val decisionApprove: String,
    val decisionBoundaryNote: String,
    val sectionBoundaryTitle: String,
    val sectionPersistenceSave: String,
    val sectionPersistenceReopen: String,
    val persistenceNote: String,
    val persistenceUnavailableHint: String,
    val boundaryLabels: Map<String, String>,
    val boundaryReasons: Map<String, String>,
) {
    private val isZh: Boolean get() = language == ResolvedLanguage.ZH_CN

    // ---- panel header ----

    fun boundarySummary(remoteDispatch: String, remoteReceipt: String): String = if (isZh) {
        "本地合成边界：不自动批准、不发布、不外发、不删除、不覆盖原件；" +
            "远端下发 $remoteDispatch，远端回执 $remoteReceipt"
    } else {
        "Local synthetic boundary: no auto-approval, publishing, external sending, deletion, " +
            "or overwriting originals; remote dispatch $remoteDispatch, remote receipt $remoteReceipt"
    }

    fun selectedVersionTag(versionId: String): String =
        if (isZh) "已选 $versionId" else "Selected $versionId"

    // ---- REVIEW-01 catalog ----

    fun workTitle(title: String, workId: String): String =
        if (isZh) "$title（$workId）" else "$title ($workId)"

    fun localTaskLink(taskId: String, workId: String, versionId: String): String =
        if (isZh) {
            "本地任务 $taskId → $workId / $versionId"
        } else {
            "Local task $taskId → $workId / $versionId"
        }

    fun remoteTaskLink(taskId: String, remoteStatus: String): String =
        if (isZh) {
            "远端任务 $taskId 未接入（$remoteStatus）"
        } else {
            "Remote task $taskId not connected ($remoteStatus)"
        }

    // ---- REVIEW-02 issues ----

    fun pendingCorrectionMessage(wireId: String, suggestion: String): String =
        if (isZh) {
            "歧义定位未静默绑定：$wireId；建议 $suggestion"
        } else {
            "Ambiguous location not silently bound: $wireId; suggestion $suggestion"
        }

    fun locationPoint(x: Float, y: Float): String =
        if (isZh) "点 ($x, $y)" else "Point ($x, $y)"

    fun locationRegion(left: Float, top: Float, right: Float, bottom: Float): String =
        if (isZh) {
            "区域 ($left, $top, $right, $bottom)"
        } else {
            "Region ($left, $top, $right, $bottom)"
        }

    fun issueMeta(issueId: String, location: String, versionId: String, isCurrentVersion: Boolean): String {
        val binding = if (isZh) " · 绑定 $versionId" else " · bound to $versionId"
        val versionTag = if (isZh) {
            if (isCurrentVersion) " · 当前版本" else " · 非当前版本"
        } else {
            if (isCurrentVersion) " · current version" else " · other version"
        }
        return "$issueId · $location$binding$versionTag"
    }

    // ---- REVIEW-03 change requests and comparison ----

    fun changeRequestSummary(request: ChangeRequest): String = if (isZh) {
        "${request.requestId} · ${request.roundId} · ${request.status.wireId} · 源 ${request.sourceVersionId} · " +
            "目标 ${request.targetVersionId ?: "未绑定"} · 下发 ${request.remoteDispatchStatus.name} · " +
            "回执 ${request.remoteReceiptStatus.name}"
    } else {
        "${request.requestId} · ${request.roundId} · ${request.status.wireId} · source ${request.sourceVersionId} · " +
            "target ${request.targetVersionId ?: "unbound"} · dispatch ${request.remoteDispatchStatus.name} · " +
            "receipt ${request.remoteReceiptStatus.name}"
    }

    fun compareTargetButton(label: String): String =
        if (isZh) "对照 $label" else "Compare $label"

    fun comparisonHeader(comparison: VersionComparison): String = if (isZh) {
        "前 ${comparison.beforeVersionId} → 后 ${comparison.afterVersionId} · " +
            "时长 ${comparison.durationBeforeMs}ms → ${comparison.durationAfterMs}ms"
    } else {
        "Before ${comparison.beforeVersionId} → After ${comparison.afterVersionId} · " +
            "duration ${comparison.durationBeforeMs}ms → ${comparison.durationAfterMs}ms"
    }

    fun comparisonAlignmentNotice(comparison: VersionComparison): String? =
        when (comparison.timeAlignment) {
            TimeAlignment.UNAVAILABLE_DURATION_CHANGED ->
                if (isZh) {
                    "时长由 ${comparison.durationBeforeMs}ms 变为 ${comparison.durationAfterMs}ms，时间点不能直接对齐"
                } else {
                    "Duration changed from ${comparison.durationBeforeMs}ms to " +
                        "${comparison.durationAfterMs}ms; time points cannot be aligned directly"
                }
            TimeAlignment.EXACT -> null
        }

    fun comparisonDetails(comparison: VersionComparison): String {
        val sizeChanged = comparison.widthChanged || comparison.heightChanged
        val indices = comparison.changedSampleIndices.joinToString(",")
        return if (isZh) {
            "对齐 ${comparison.timeAlignment.wireId} · 变化样本 ${comparison.changedSampleIndices.size}/" +
                "${comparison.sampleCount}（$indices） · 尺寸变化=$sizeChanged · " +
                "帧数变化=${comparison.frameCountChanged} · digest ${comparison.digest.take(16)}"
        } else {
            "alignment ${comparison.timeAlignment.wireId} · changed samples ${comparison.changedSampleIndices.size}/" +
                "${comparison.sampleCount} ($indices) · size changed=$sizeChanged · " +
                "frame count changed=${comparison.frameCountChanged} · digest ${comparison.digest.take(16)}"
        }
    }

    // ---- REVIEW-04 decision ----

    fun decisionSummary(
        versionId: String,
        statusName: String,
        actorName: String?,
        revision: Int,
        note: String?,
    ): String {
        val actor = actorName ?: if (isZh) "无" else "None"
        val heading = if (isZh) {
            "当前版本 $versionId 的判断：$statusName · 来源 $actor · 修订 $revision"
        } else {
            "Decision for current version $versionId: $statusName · source $actor · revision $revision"
        }
        val notePart = note?.let { if (isZh) " · 备注 $it" else " · note $it" } ?: ""
        return heading + notePart
    }

    // ---- unavailable boundary and persistence ----

    fun unavailableActionText(label: String): String =
        if (isZh) "$label（不可用）" else "$label (unavailable)"

    // ---- controller notices ----

    fun openedNotice(label: String, wasAlreadyViewed: Boolean): String =
        if (isZh) {
            "已打开 $label（已看：$wasAlreadyViewed）"
        } else {
            "Opened $label (was already viewed: $wasAlreadyViewed)"
        }

    fun wireError(wireId: String, detail: String): String =
        if (isZh) {
            "$wireId: $detail"
        } else {
            "$wireId: ${englishWireDetail(wireId, detail)}"
        }

    private fun englishWireDetail(wireId: String, detail: String): String {
        val trimmed = detail.trim()
        if (trimmed.isNotEmpty() && !hanPattern.containsMatchIn(trimmed)) {
            return trimmed
        }
        return englishWireDetails[wireId] ?: "operation rejected"
    }

    fun issueNoVersionNotice(): String =
        if (isZh) "未选择版本，无法提交意见" else "No version selected; cannot submit issue"

    fun issueSavedNotice(issueId: String, versionId: String, revision: Int): String =
        if (isZh) {
            "已保存意见 $issueId（绑定 $versionId，修订 $revision）"
        } else {
            "Saved issue $issueId (bound to $versionId, revision $revision)"
        }

    fun correctionAppliedNotice(): String =
        if (isZh) {
            "已应用更正建议，请重新提交以完成绑定"
        } else {
            "Applied suggested correction; submit again to complete binding"
        }

    fun noPendingCorrectionNotice(): String =
        if (isZh) "没有可应用的更正建议" else "No suggested correction to apply"

    fun issueNotFoundNotice(wireId: String, issueId: String): String =
        if (isZh) "$wireId: 未找到意见 $issueId" else "$wireId: issue $issueId not found"

    fun editWrongVersionNotice(selectedVersionId: String?, issueVersionId: String, issueId: String): String =
        if (isZh) {
            "当前所选版本为 ${selectedVersionId ?: "无"}，不能编辑属于 $issueVersionId 的意见 $issueId"
        } else {
            "Current selected version is ${selectedVersionId ?: "None"}; " +
                "cannot edit issue $issueId belonging to $issueVersionId"
        }

    fun editingIssueNotice(issueId: String): String =
        if (isZh) {
            "正在编辑意见 $issueId（仅可更正当前版本定位/文案）"
        } else {
            "Editing issue $issueId (only the current version's location/text can be corrected)"
        }

    fun editCanceledNotice(): String =
        if (isZh) "已取消编辑" else "Edit canceled"

    fun checkedWrongVersionNotice(selectedVersionId: String?): String =
        if (isZh) {
            "只能把当前版本 ${selectedVersionId ?: "无"} 的意见加入交回请求"
        } else {
            "Only issues from the current version ${selectedVersionId ?: "None"} can be added to a change request"
        }

    fun changeRequestNotice(
        reused: Boolean,
        requestId: String,
        roundId: String,
        dispatchName: String,
        dispatchWireId: String,
        receiptName: String,
        receiptWireId: String,
    ): String = if (isZh) {
        (if (reused) "同一轮修改请求已存在，幂等复用 " else "已创建本地修改请求 ") +
            "$requestId（$roundId）；远端下发 $dispatchName / $dispatchWireId；回执 $receiptName / $receiptWireId"
    } else {
        (if (reused) "Same-round change request already exists; reused idempotently " else "Created local change request ") +
            "$requestId ($roundId); remote dispatch $dispatchName / $dispatchWireId; " +
            "receipt $receiptName / $receiptWireId"
    }

    fun attachRequestMissingNotice(wireId: String): String =
        if (isZh) {
            "$wireId: 当前所选版本尚未提交修改请求，不能跨版本对照"
        } else {
            "$wireId: the selected version has no change request yet; cross-version comparison is unavailable"
        }

    fun attachSucceededNotice(targetVersionId: String, requestId: String): String =
        if (isZh) {
            "已将 $targetVersionId 绑定为 $requestId 的前后对照目标"
        } else {
            "Bound $targetVersionId as the before/after comparison target for $requestId"
        }

    fun decisionNoVersionNotice(): String =
        if (isZh) "未选择版本，不能记录人工判断" else "No version selected; cannot record a human decision"

    fun decisionExplicitConfirmationNotice(wireId: String): String =
        if (isZh) {
            "$wireId: 需要人工显式勾选确认；不能自动批准或重放判断"
        } else {
            "$wireId: explicit human confirmation is required; decisions cannot be auto-approved or replayed"
        }

    fun decisionRecordedNotice(statusName: String, versionId: String, revision: Int): String =
        if (isZh) {
            "已记录人工判断 $statusName（绑定 $versionId，修订 $revision）；未触发发布/外发/删除/覆盖"
        } else {
            "Recorded human decision $statusName (bound to $versionId, revision $revision); " +
                "no publish/send/delete/overwrite triggered"
        }

    fun saveUnavailableNotice(reopen: Boolean): String = if (isZh) {
        if (reopen) "未配置本地状态文件，重开不可用" else "未配置本地状态文件，保存不可用"
    } else {
        if (reopen) "Local state file is not configured; reopen unavailable" else "Local state file is not configured; save unavailable"
    }

    fun savedNotice(): String =
        if (isZh) {
            "已保存本地审阅状态（仅状态文件，不触碰原件）"
        } else {
            "Saved local review state (state file only; originals untouched)"
        }

    fun saveFailedNotice(reason: String): String =
        if (isZh) "保存失败：$reason" else "Save failed: $reason"

    fun loadFailedNotice(reason: String): String =
        if (isZh) {
            "读取本地审阅状态失败：$reason；保持当前状态不变"
        } else {
            "Failed to read local review state: $reason; current state kept unchanged"
        }

    fun missingStateNotice(): String =
        if (isZh) {
            "未找到本地审阅状态文件，当前显示空目录（不会伪造数据）"
        } else {
            "No local review state file found; showing an empty catalog (no fabricated data)"
        }

    fun invalidStateNotice(): String =
        if (isZh) {
            "本地状态无法解析或校验失败，保持当前状态不变"
        } else {
            "Local state could not be parsed or validated; current state kept unchanged"
        }

    fun reopenedNotice(): String =
        if (isZh) "已重新打开本地审阅状态" else "Reopened local review state"

    private companion object {
        val hanPattern: Regex = Regex("\\p{IsHan}")

        // Model-layer details are Chinese; English notices map the wire error code to a localized
        // description instead of echoing the free text. Unknown codes fall back to a safe message.
        val englishWireDetails: Map<String, String> = mapOf(
            "task_not_found" to "task has no work mapping",
            "remote_task_not_connected" to
                "version comes from a remote task that is not connected yet (upstream pending)",
            "work_not_found" to "unknown work",
            "version_not_found" to "unknown version",
            "version_not_in_work" to "version does not belong to the work",
            "source_unavailable" to "version source is unavailable",
            "invalid_work" to "work record is invalid",
            "duplicate_work_id" to "work already exists",
            "duplicate_version_id" to "version already exists",
            "task_id_required" to "taskId must not be blank",
            "task_duplicate" to "task is already mapped",
            "origin_not_local_synthetic" to
                "version is not local synthetic origin and cannot be mapped from a local task",
            "version_required" to "no version selected or draft version missing; cannot bind issue",
            "version_not_selected" to "draft version is not the selected version",
            "issue_version_mismatch" to "issue version does not match the selected version",
            "unknown_version" to "unknown version",
            "remote_version_not_connected" to
                "version comes from a remote task that is not connected yet (upstream pending)",
            "cursor_version_mismatch" to "pause cursor version does not match the issue version",
            "not_paused" to "playback must be paused before binding a time point",
            "negative_time" to "time point cannot be negative",
            "time_out_of_range" to "time point exceeds the version duration",
            "location_required" to "issue must include a time point or spatial region",
            "empty_text" to "issue text must not be blank",
            "non_finite_coordinate" to "coordinates must be finite numbers",
            "point_out_of_bounds" to "point coordinates must be within the normalized range [0,1]",
            "region_out_of_bounds" to "region coordinates must be within the normalized range [0,1]",
            "region_invalid" to "region must satisfy left < right and top < bottom",
            "issue_id_invalid" to "issueId must not be blank",
            "duplicate_issue_id" to "issue already exists",
            "issue_not_found" to "issue not found",
            "no_selected_version" to "no version selected; cannot submit a change request",
            "round_id_required" to "roundId must not be blank",
            "issues_required" to "change request must include at least one issue",
            "unknown_issue" to "unknown issue",
            "duplicate_issue_ids" to "the same issue cannot appear twice in one change request",
            "request_not_found" to "change request not found",
            "source_version_not_found" to "change request source version does not exist",
            "target_version_not_found" to "unknown target version",
            "target_version_wrong_work" to "target version does not belong to the same work",
            "target_version_same_as_source" to "target version cannot be the same as the source version",
            "target_version_unavailable" to "target version is unavailable",
            "version_unavailable" to "version is unavailable; cannot record a decision",
            "human_trigger_required" to "decision must be explicitly triggered by a human",
            "explicit_confirmation_required" to
                "explicit human confirmation is required; decisions cannot be auto-approved or replayed",
            "empty_report_id" to "reportId must not be blank",
            "empty_report_summary" to "quality report summary must not be blank",
            "duplicate_report_id" to "quality report already exists",
        )
    }
}
