package com.spatialworkbench.agentworkbench.review

import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM contract for the REVIEW-01..04 bilingual copy table and its controller/UI wiring.
 */
class ReviewWorkspaceCopyTest {
    private val zh = ReviewWorkspaceCopySpec.copyFor(ResolvedLanguage.ZH_CN)
    private val en = ReviewWorkspaceCopySpec.copyFor(ResolvedLanguage.EN_US)
    private val han = Regex("\\p{IsHan}")

    @Test
    fun everyStaticCopyFieldHasDistinctChineseAndEnglishText() {
        val fields = ReviewWorkspaceCopy::class.java.declaredFields
            .filter { it.type == String::class.java }
            .onEach { it.isAccessible = true }
        assertTrue("expected at least 45 static copy fields, got ${fields.size}", fields.size >= 45)
        fields.forEach { field ->
            val zhValue = field.get(zh) as String
            val enValue = field.get(en) as String
            assertTrue("zh ${field.name} must not be blank", zhValue.isNotBlank())
            assertTrue("en ${field.name} must not be blank", enValue.isNotBlank())
            assertTrue("zh ${field.name} must contain Chinese text", han.containsMatchIn(zhValue))
            assertFalse("en ${field.name} must not contain Chinese text: $enValue", han.containsMatchIn(enValue))
            assertFalse("zh/en ${field.name} must differ", zhValue == enValue)
        }
    }

    @Test
    fun boundaryActionTablesKeepIdsAndUpstreamCodesInBothLanguages() {
        val expectedIds = listOf(
            "publish",
            "send_external",
            "delete_original",
            "overwrite_original",
            "remote_dispatch",
            "remote_receipt",
        )
        assertEquals(expectedIds, zh.boundaryLabels.keys.toList())
        assertEquals(expectedIds, en.boundaryLabels.keys.toList())
        assertEquals(expectedIds, zh.boundaryReasons.keys.toList())
        assertEquals(expectedIds, en.boundaryReasons.keys.toList())
        expectedIds.forEach { id ->
            val zhLabel = zh.boundaryLabels.getValue(id)
            val enLabel = en.boundaryLabels.getValue(id)
            val zhReason = zh.boundaryReasons.getValue(id)
            val enReason = en.boundaryReasons.getValue(id)
            assertTrue(han.containsMatchIn(zhLabel))
            assertFalse(han.containsMatchIn(enLabel))
            assertTrue(han.containsMatchIn(zhReason))
            assertFalse(han.containsMatchIn(enReason))
            assertFalse(zhLabel == enLabel)
            assertFalse(zhReason == enReason)
            if (id == "remote_dispatch") {
                assertTrue(zhReason.contains("NOT_IMPLEMENTED_UPSTREAM"))
                assertTrue(enReason.contains("NOT_IMPLEMENTED_UPSTREAM"))
            } else {
                assertTrue(zhReason.contains("NOT_AVAILABLE_UPSTREAM"))
                assertTrue(enReason.contains("NOT_AVAILABLE_UPSTREAM"))
            }
        }
    }

    @Test
    fun panelAndSectionCopyKeepsReviewCodesAndDomainVocabulary() {
        listOf("REVIEW-01", "REVIEW-02", "REVIEW-03", "REVIEW-04").forEach { prefix ->
            assertTrue(
                "zh copy must cover $prefix",
                listOf(
                    zh.sectionCatalogTitle,
                    zh.sectionIssueTitle,
                    zh.sectionChangeRequestTitle,
                    zh.sectionDecisionTitle,
                ).any { it.startsWith(prefix) },
            )
            assertTrue(
                "en copy must cover $prefix",
                listOf(
                    en.sectionCatalogTitle,
                    en.sectionIssueTitle,
                    en.sectionChangeRequestTitle,
                    en.sectionDecisionTitle,
                ).any { it.startsWith(prefix) },
            )
        }
        assertTrue(zh.panelTitle.contains("KR1.8"))
        assertTrue(en.panelTitle.contains("KR1.8"))
        assertTrue(zh.emptyCatalogNotice.contains("NOT_IMPLEMENTED_UPSTREAM"))
        assertTrue(en.emptyCatalogNotice.contains("NOT_IMPLEMENTED_UPSTREAM"))
        assertEquals(listOf("左", "上", "右", "下"), listOf(zh.regionLeft, zh.regionTop, zh.regionRight, zh.regionBottom))
        assertEquals(
            listOf("left", "top", "right", "bottom"),
            listOf(en.regionLeft, en.regionTop, en.regionRight, en.regionBottom),
        )
    }

    @Test
    fun dynamicCopyBuildersLocalizeAllInterpolatedText() {
        assertTrue(
            zh.boundarySummary("NOT_IMPLEMENTED_UPSTREAM", "NOT_AVAILABLE_UPSTREAM")
                .contains("远端下发 NOT_IMPLEMENTED_UPSTREAM，远端回执 NOT_AVAILABLE_UPSTREAM"),
        )
        assertTrue(
            en.boundarySummary("NOT_IMPLEMENTED_UPSTREAM", "NOT_AVAILABLE_UPSTREAM")
                .contains("remote dispatch NOT_IMPLEMENTED_UPSTREAM, remote receipt NOT_AVAILABLE_UPSTREAM"),
        )
        assertEquals("已选 work@v1", zh.selectedVersionTag("work@v1"))
        assertEquals("Selected work@v1", en.selectedVersionTag("work@v1"))
        assertEquals("作品（work-1）", zh.workTitle("作品", "work-1"))
        assertEquals("Work (work-1)", en.workTitle("Work", "work-1"))
        assertTrue(zh.localTaskLink("task-1", "work-1", "work@v1").startsWith("本地任务 task-1 →"))
        assertTrue(en.localTaskLink("task-1", "work-1", "work@v1").startsWith("Local task task-1 →"))
        assertTrue(zh.remoteTaskLink("task-2", "NOT_IMPLEMENTED_UPSTREAM").contains("未接入"))
        assertTrue(en.remoteTaskLink("task-2", "NOT_IMPLEMENTED_UPSTREAM").contains("not connected"))
        assertTrue(zh.pendingCorrectionMessage("AMBIGUOUS", "4000ms").contains("歧义定位未静默绑定：AMBIGUOUS；建议 4000ms"))
        assertTrue(en.pendingCorrectionMessage("AMBIGUOUS", "4000ms").contains("Ambiguous location not silently bound: AMBIGUOUS; suggestion 4000ms"))
        assertEquals("点 (10.0, 20.0)", zh.locationPoint(10f, 20f))
        assertEquals("Point (10.0, 20.0)", en.locationPoint(10f, 20f))
        assertEquals("区域 (1.0, 2.0, 3.0, 4.0)", zh.locationRegion(1f, 2f, 3f, 4f))
        assertEquals("Region (1.0, 2.0, 3.0, 4.0)", en.locationRegion(1f, 2f, 3f, 4f))
        assertTrue(zh.issueMeta("issue-1", "点 (1.0, 2.0)", "v1", true).contains("绑定 v1 · 当前版本"))
        assertTrue(zh.issueMeta("issue-1", "点 (1.0, 2.0)", "v2", false).contains("绑定 v2 · 非当前版本"))
        assertTrue(en.issueMeta("issue-1", "Point (1.0, 2.0)", "v1", true).contains("bound to v1 · current version"))
        assertTrue(en.issueMeta("issue-1", "Point (1.0, 2.0)", "v2", false).contains("bound to v2 · other version"))
        assertEquals("对照 v2", zh.compareTargetButton("v2"))
        assertEquals("Compare v2", en.compareTargetButton("v2"))
        assertTrue(zh.decisionSummary("v1", "APPROVED", null, 2, null).contains("来源 无 · 修订 2"))
        assertTrue(en.decisionSummary("v1", "APPROVED", null, 2, null).contains("source None · revision 2"))
        assertTrue(zh.decisionSummary("v1", "APPROVED", "human", 2, "ok").endsWith(" · 备注 ok"))
        assertTrue(en.decisionSummary("v1", "APPROVED", "human", 2, "ok").endsWith(" · note ok"))
        assertEquals("发布作品（不可用）", zh.unavailableActionText("发布作品"))
        assertEquals("Publish work (unavailable)", en.unavailableActionText("Publish work"))
    }

    @Test
    fun changeRequestAndComparisonSummariesAreBilingual() {
        val unbound = ChangeRequest(
            requestId = "cr-1",
            workId = "work-demo",
            sourceVersionId = "v1",
            roundId = "round-1",
            idempotencyKey = "key",
            issueIds = listOf("issue-1"),
            status = ChangeRequestStatus.READY_FOR_COMPARISON,
            targetVersionId = null,
            createdAtMs = 0L,
        )
        val zhRequest = zh.changeRequestSummary(unbound)
        assertTrue(zhRequest.contains("源 v1"))
        assertTrue(zhRequest.contains("目标 未绑定"))
        assertTrue(zhRequest.contains("下发 NOT_IMPLEMENTED_UPSTREAM"))
        assertTrue(zhRequest.contains("回执 NOT_AVAILABLE_UPSTREAM"))
        val enRequest = en.changeRequestSummary(unbound)
        assertTrue(enRequest.contains("source v1"))
        assertTrue(enRequest.contains("target unbound"))
        assertTrue(enRequest.contains("dispatch NOT_IMPLEMENTED_UPSTREAM"))
        assertTrue(enRequest.contains("receipt NOT_AVAILABLE_UPSTREAM"))

        val comparison = VersionComparison(
            beforeVersionId = "v1",
            afterVersionId = "v2",
            durationBeforeMs = 4_000L,
            durationAfterMs = 5_000L,
            durationDeltaMs = 1_000L,
            timeAlignment = TimeAlignment.UNAVAILABLE_DURATION_CHANGED,
            alignmentNotice = "时长由 4000ms 变为 5000ms，时间点不能直接对齐",
            widthChanged = false,
            heightChanged = true,
            frameCountChanged = true,
            sampleCount = 4,
            changedSampleIndices = listOf(1, 3),
            unchangedSampleCount = 2,
            digest = "abcdef0123456789ffff",
        )
        assertEquals(
            "前 v1 → 后 v2 · 时长 4000ms → 5000ms",
            zh.comparisonHeader(comparison),
        )
        assertEquals(
            "Before v1 → After v2 · duration 4000ms → 5000ms",
            en.comparisonHeader(comparison),
        )
        assertEquals(
            "对齐 unavailable_duration_changed · 变化样本 2/4（1,3） · 尺寸变化=true · 帧数变化=true · digest abcdef0123456789",
            zh.comparisonDetails(comparison),
        )
        assertEquals(
            "alignment unavailable_duration_changed · changed samples 2/4 (1,3) · size changed=true · " +
                "frame count changed=true · digest abcdef0123456789",
            en.comparisonDetails(comparison),
        )
        assertEquals(
            "时长由 4000ms 变为 5000ms，时间点不能直接对齐",
            zh.comparisonAlignmentNotice(comparison),
        )
        assertEquals(
            "Duration changed from 4000ms to 5000ms; time points cannot be aligned directly",
            en.comparisonAlignmentNotice(comparison),
        )
        val exact = comparison.copy(
            durationAfterMs = 4_000L,
            durationDeltaMs = 0L,
            timeAlignment = TimeAlignment.EXACT,
            alignmentNotice = null,
        )
        assertNull(zh.comparisonAlignmentNotice(exact))
        assertNull(en.comparisonAlignmentNotice(exact))
    }

    @Test
    fun comparisonAlignmentNoticeNeverFallsBackToModelFreeText() {
        val exact = VersionComparison(
            beforeVersionId = "v1",
            afterVersionId = "v2",
            durationBeforeMs = 4_000L,
            durationAfterMs = 4_000L,
            durationDeltaMs = 0L,
            timeAlignment = TimeAlignment.EXACT,
            alignmentNotice = "模型自由文本：时长由 4000ms 变为 5000ms，时间点不能直接对齐",
            widthChanged = false,
            heightChanged = false,
            frameCountChanged = false,
            sampleCount = 4,
            changedSampleIndices = emptyList(),
            unchangedSampleCount = 4,
            digest = "abcdef0123456789ffff",
        )
        assertNull(zh.comparisonAlignmentNotice(exact))
        assertNull(en.comparisonAlignmentNotice(exact))

        val durationChanged = exact.copy(
            durationAfterMs = 5_000L,
            durationDeltaMs = 1_000L,
            timeAlignment = TimeAlignment.UNAVAILABLE_DURATION_CHANGED,
            alignmentNotice = "模型自由文本",
        )
        assertEquals(
            "时长由 4000ms 变为 5000ms，时间点不能直接对齐",
            zh.comparisonAlignmentNotice(durationChanged),
        )
        val enNotice = en.comparisonAlignmentNotice(durationChanged)
        assertNotNull(enNotice)
        assertFalse(han.containsMatchIn(enNotice!!))
        assertTrue(enNotice.contains("Duration changed from 4000ms to 5000ms"))
        assertFalse(enNotice.contains("模型自由文本"))
    }

    @Test
    fun persistedExactComparisonWithModelNoticeDoesNotLeakIntoUiCopy() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        assertTrue(
            workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened,
        )
        val cursor = PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true)
        val submitted = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                timeMs = 1_000L,
                spatial = null,
                text = "issue",
            ),
            cursor,
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        assertTrue(
            workspace.submitChangeRequest("round-1", listOf("issue-1")) is ChangeRequestSubmitResult.Accepted,
        )
        val request = workspace.changeRequests().single()
        assertTrue(
            workspace.attachTargetVersion(request.requestId, ReviewFixtures.VERSION_V2) is
                ChangeRequestAttachResult.Attached,
        )
        val persisted = workspace.toJson()
        assertTrue(persisted.contains("\"timeAlignment\":\"unavailable_duration_changed\""))
        val tampered = persisted
            .replace("\"timeAlignment\":\"unavailable_duration_changed\"", "\"timeAlignment\":\"exact\"")
            .replace(
                "\"alignmentNotice\":\"时长由 4000ms 变为 5000ms，时间点不能直接对齐\"",
                "\"alignmentNotice\":\"模型自由文本\"",
            )
        val decoded = ReviewWorkspace.fromJson(tampered)
        assertNotNull(decoded)
        val comparison = decoded!!.changeRequests().single().comparison
        assertNotNull(comparison)
        assertEquals(TimeAlignment.EXACT, comparison!!.timeAlignment)
        assertEquals("模型自由文本", comparison.alignmentNotice)
        assertNull(zh.comparisonAlignmentNotice(comparison))
        assertNull(en.comparisonAlignmentNotice(comparison))
    }

    @Test
    fun englishWireErrorsLocalizeChineseModelDetailWithoutDroppingCodes() {
        val wireIds = listOf(
            "task_not_found",
            "remote_task_not_connected",
            "work_not_found",
            "version_not_found",
            "version_not_in_work",
            "source_unavailable",
            "invalid_work",
            "duplicate_work_id",
            "duplicate_version_id",
            "task_id_required",
            "task_duplicate",
            "origin_not_local_synthetic",
            "version_required",
            "version_not_selected",
            "issue_version_mismatch",
            "unknown_version",
            "remote_version_not_connected",
            "cursor_version_mismatch",
            "not_paused",
            "negative_time",
            "time_out_of_range",
            "location_required",
            "empty_text",
            "non_finite_coordinate",
            "point_out_of_bounds",
            "region_out_of_bounds",
            "region_invalid",
            "issue_id_invalid",
            "duplicate_issue_id",
            "issue_not_found",
            "no_selected_version",
            "round_id_required",
            "issues_required",
            "unknown_issue",
            "duplicate_issue_ids",
            "request_not_found",
            "source_version_not_found",
            "target_version_not_found",
            "target_version_wrong_work",
            "target_version_same_as_source",
            "target_version_unavailable",
            "version_unavailable",
            "human_trigger_required",
            "explicit_confirmation_required",
            "empty_report_id",
            "empty_report_summary",
            "duplicate_report_id",
        )
        val chineseDetail = "模型层中文详情：版本 work-demo@v1 不可访问（missing）"
        wireIds.forEach { wireId ->
            assertEquals("$wireId: $chineseDetail", zh.wireError(wireId, chineseDetail))
            val enMessage = en.wireError(wireId, chineseDetail)
            assertTrue(enMessage, enMessage.startsWith("$wireId: "))
            assertFalse("expected mapped detail for $wireId", enMessage.endsWith(": operation rejected"))
            assertFalse("en wire error must not contain Chinese text: $enMessage", han.containsMatchIn(enMessage))
            assertFalse(enMessage.contains(chineseDetail))
        }
        assertEquals(
            "invalid_work: title must not be blank",
            en.wireError("invalid_work", "title must not be blank"),
        )
        val unknown = en.wireError("future_error_code", chineseDetail)
        assertTrue(unknown.startsWith("future_error_code: "))
        assertFalse(han.containsMatchIn(unknown))
        val unknownEmpty = en.wireError("future_error_code", "")
        assertTrue(unknownEmpty.startsWith("future_error_code: "))
        assertFalse(han.containsMatchIn(unknownEmpty))
    }

    @Test
    fun controllerNoticesAndBoundaryActionsLocalizeWithoutResettingState() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val controller = ReviewWorkspaceUiController(
            workspace = workspace,
            language = ResolvedLanguage.EN_US,
        )
        assertEquals("Publish work", controller.uiState.unavailableActions.first().label)
        assertTrue(controller.uiState.unavailableActions.first().reason.contains("NOT_AVAILABLE_UPSTREAM"))
        assertEquals(6, controller.uiState.unavailableActions.size)

        assertTrue(controller.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        val opened = controller.uiState.notice
        assertNotNull(opened)
        assertTrue(opened!!.message.startsWith("Opened "))
        assertTrue(opened.message.contains("was already viewed: false"))

        controller.setCursor(4_000L, isPaused = true)
        controller.updateDraftText("English issue")
        assertTrue(controller.submitIssue())
        val savedEn = controller.uiState.notice
        assertNotNull(savedEn)
        assertTrue(savedEn!!.message.startsWith("Saved issue issue-1 (bound to work-demo@v1, revision 1)"))

        controller.updateDraftText("keep me")
        controller.setLanguage(ResolvedLanguage.ZH_CN)
        val savedZh = controller.uiState.notice
        assertNotNull(savedZh)
        assertTrue(savedZh!!.message.startsWith("已保存意见 issue-1"))
        assertEquals("发布作品", controller.uiState.unavailableActions.first().label)
        assertEquals("keep me", controller.uiState.draftText)
        assertEquals(ReviewFixtures.VERSION_V1, controller.uiState.selectedVersionId)

        controller.setLanguage(ResolvedLanguage.EN_US)
        assertTrue(controller.uiState.notice!!.message.startsWith("Saved issue issue-1"))
        assertEquals("Publish work", controller.uiState.unavailableActions.first().label)

        assertFalse(controller.confirmDecision(ReviewDecisionStatus.APPROVED))
        val unconfirmed = controller.uiState.notice
        assertNotNull(unconfirmed)
        assertTrue(unconfirmed!!.message.contains("explicit_confirmation_required"))
        assertTrue(unconfirmed.message.contains("explicit human confirmation is required"))

        controller.updateDecisionConfirmation(true)
        assertTrue(controller.confirmDecision(ReviewDecisionStatus.APPROVED))
        val recorded = controller.uiState.notice
        assertNotNull(recorded)
        assertTrue(recorded!!.message.startsWith("Recorded human decision APPROVED"))
        assertTrue(recorded.message.contains("no publish/send/delete/overwrite triggered"))

        assertFalse(controller.saveToStore())
        assertEquals(
            "Local state file is not configured; save unavailable",
            controller.uiState.notice?.message,
        )
        assertFalse(controller.reopenFromStore())
        assertEquals(
            "Local state file is not configured; reopen unavailable",
            controller.uiState.notice?.message,
        )
        assertTrue(controller.uiState.notice?.isError == true)

        val zhController = ReviewWorkspaceUiController(workspace = workspace)
        assertFalse(zhController.reopenFromStore())
        assertEquals("未配置本地状态文件，重开不可用", zhController.uiState.notice?.message)
        assertEquals("发布作品", zhController.uiState.unavailableActions.first().label)
    }
}
