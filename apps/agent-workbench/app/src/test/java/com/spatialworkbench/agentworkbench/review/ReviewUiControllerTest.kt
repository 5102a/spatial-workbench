package com.spatialworkbench.agentworkbench.review

import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM tests for the review UI controller (REVIEW-01..04 wiring surface).
 *
 * The Compose composable itself is not instantiated here (no Robolectric / compose-ui-test in this
 * module); [ReviewWorkspaceUiWiringTest] covers the thin Composable wiring contract via source
 * assertions, while this suite owns every state transition the UI delegates to.
 */
class ReviewUiControllerTest {
    private fun controller(
        workspace: ReviewWorkspace,
        clock: () -> Long = { 0L },
        dispatch: ReviewRemoteDispatchPort = UpstreamUnavailableReviewDispatchPort,
        sideEffects: ReviewSideEffectPort = NoOpReviewSideEffects,
        store: ReviewStateFileStore? = null,
    ): ReviewWorkspaceUiController = ReviewWorkspaceUiController(
        workspace = workspace,
        clock = clock,
        remoteDispatch = dispatch,
        sideEffects = sideEffects,
        store = store,
    )

    @Test
    fun catalogDisambiguatesSameNameVersionsAndRejectsRemoteOrUnavailableOpen() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val remoteWork = WorkRecord(
            workId = "work-remote",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote", "work-remote@v1")),
        )
        assertTrue(workspace.registerWork(remoteWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.linkRemoteTask("task-remote-1", "agent-1") is TaskLinkResult.Linked)
        val missingWork = WorkRecord(
            workId = "work-missing",
            title = "缺失版本作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-missing",
                    versionId = "work-missing@v1",
                    versionNumber = 1,
                    availability = VersionAvailability.MISSING,
                ),
            ),
        )
        assertTrue(workspace.registerWork(missingWork) is WorkRegistrationResult.Accepted)

        val ui = controller(workspace)
        assertEquals(listOf(ReviewFixtures.WORK_ID, "work-remote", "work-missing"), ui.uiState.works.map { it.workId })
        assertNull(ui.uiState.selectedVersionId)
        assertNull(ui.uiState.selectedVersion)

        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        val state = ui.uiState
        assertEquals(ReviewFixtures.WORK_ID, state.selectedWorkId)
        assertEquals(ReviewFixtures.VERSION_V1, state.selectedVersionId)
        assertEquals(ReviewFixtures.WORK_ID, state.selectedVersion?.workId)
        assertEquals(listOf(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2), state.versions.map { it.versionId })
        val labels = state.versions.map { it.disambiguatedLabel }
        assertEquals(2, labels.toSet().size)
        assertTrue(labels[0].contains(ReviewFixtures.SHARED_DISPLAY_NAME))
        assertTrue(labels[1].contains(ReviewFixtures.SHARED_DISPLAY_NAME))
        assertTrue(labels[0].contains(ReviewFixtures.VERSION_V1))
        assertTrue(labels[1].contains(ReviewFixtures.VERSION_V2))
        assertEquals(listOf(ReviewFixtures.VERSION_V1), state.viewedVersionIds)
        assertEquals(3, state.taskLinks.size)
        assertFalse(state.notice?.isError ?: true)

        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
        assertEquals(ReviewFixtures.VERSION_V2, ui.uiState.selectedVersionId)
        assertEquals(
            listOf(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2),
            ui.uiState.viewedVersionIds,
        )

        assertFalse(ui.openVersion("work-remote", "work-remote@v1"))
        assertEquals(ReviewFixtures.VERSION_V2, ui.uiState.selectedVersionId)
        assertTrue(ui.uiState.notice?.isError == true)
        assertTrue(ui.uiState.notice!!.message.contains(ReviewOpenError.REMOTE_TASK_NOT_CONNECTED.wireId))
        assertEquals(
            listOf(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2),
            ui.uiState.viewedVersionIds,
        )

        assertFalse(ui.openVersion("work-missing", "work-missing@v1"))
        assertEquals(ReviewFixtures.VERSION_V2, ui.uiState.selectedVersionId)
        assertTrue(ui.uiState.notice!!.message.contains(ReviewOpenError.SOURCE_UNAVAILABLE.wireId))

        assertFalse(ui.openVersion("work-unknown", ReviewFixtures.VERSION_V1))
        assertTrue(ui.uiState.notice!!.message.contains(ReviewOpenError.WORK_NOT_FOUND.wireId))
        assertEquals(ReviewFixtures.VERSION_V2, ui.uiState.selectedVersionId)
    }

    @Test
    fun issueLocalizationAmbiguityCorrectionAndSaveReopenRoundTrip() {
        val dir = Files.createTempDirectory("review-ui-state-")
        val stateFile = File(dir.toFile(), "review_state.json")
        val store = ReviewStateFileStore(stateFile)
        var now = 10_000L
        val sideEffects = CountingSideEffects()
        try {
            val workspace = ReviewFixtures.workspaceWithTwoVersions(
                clock = { now },
                sideEffects = sideEffects,
            )
            val ui = controller(workspace, clock = { now }, sideEffects = sideEffects, store = store)
            assertTrue(ui.uiState.saveAvailable)

            // No selection: issue draft and guards stay disabled.
            assertFalse(ui.uiState.canSubmitIssue)
            ui.updateDraftText("未选版本")
            assertFalse(ui.uiState.canSubmitIssue)
            assertFalse(ui.submitIssue())
            assertTrue(ui.uiState.issueViews.isEmpty())

            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            ui.updateDraftText("时间点问题")
            ui.setCursor(6_000L, isPaused = false)
            assertFalse("time-point draft requires paused cursor", ui.uiState.canSubmitIssue)
            ui.setPaused(true)
            assertTrue(ui.uiState.canSubmitIssue)

            // Ambiguous time point: rejected with a suggestion, never bound silently.
            assertFalse(ui.submitIssue())
            assertTrue(ui.uiState.issueViews.isEmpty())
            val rejected = ui.uiState.pendingCorrection
            assertNotNull(rejected)
            assertEquals(IssueInputError.TIME_OUT_OF_RANGE, rejected!!.error)
            assertEquals(4_000L, rejected.suggestedTimeMs)
            assertTrue(ui.uiState.notice?.isError == true)

            assertTrue(ui.applyPendingCorrection())
            assertNull(ui.uiState.pendingCorrection)
            assertEquals(4_000L, ui.uiState.pausedCursor?.positionMs)
            now = 11_000L
            assertTrue(ui.submitIssue())
            val first = ui.uiState.issueViews.single().issue
            assertEquals("issue-1", first.issueId)
            assertEquals(ReviewFixtures.VERSION_V1, first.versionId)
            assertEquals(4_000L, first.timeMs)
            assertNull(first.spatial)
            assertEquals("时间点问题", first.text)
            assertEquals(1, first.revision)
            assertEquals(11_000L, first.createdAtMs)
            assertTrue(ui.uiState.draftText.isEmpty())

            // Ambiguous region: rejected with clamped suggestion, then corrected and saved.
            // Spatial drafts require an explicit viewport binding first (full-frame landscape here).
            ui.setUseRegion(true)
            ui.updateRegion(-0.2f, 0.1f, 0.5f, 0.8f)
            ui.updateDraftText("区域问题")
            assertFalse("region draft requires binding even with text", ui.uiState.canSubmitIssue)
            assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
            assertTrue(ui.uiState.canSubmitIssue)
            assertFalse(ui.submitIssue())
            assertEquals(1, ui.uiState.issueViews.size)
            val regionRejected = ui.uiState.pendingCorrection
            assertNotNull(regionRejected)
            assertEquals(IssueInputError.REGION_OUT_OF_BOUNDS, regionRejected!!.error)
            assertEquals(
                SpatialTarget.Region(0f, 0.1f, 0.5f, 0.8f),
                regionRejected.suggestedSpatial,
            )
            assertTrue(ui.applyPendingCorrection())
            assertEquals(SpatialTarget.Region(0f, 0.1f, 0.5f, 0.8f), ui.uiState.draftRegion)
            now = 12_000L
            assertTrue(ui.submitIssue())
            val second = ui.uiState.issueViews[1].issue
            assertEquals("issue-2", second.issueId)
            assertEquals(ReviewFixtures.VERSION_V1, second.versionId)
            assertNull(second.timeMs)
            assertEquals(SpatialTarget.Region(0f, 0.1f, 0.5f, 0.8f), second.spatial)

            // Version switch isolates issues and rejects cross-version edits.
            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
            assertEquals(ReviewFixtures.VERSION_V2, ui.uiState.selectedVersionId)
            assertEquals(2, ui.uiState.issueViews.size)
            assertTrue(ui.uiState.issueViews.none { it.belongsToSelectedVersion })
            assertTrue(ui.uiState.issueViews.all { it.versionLabel != null })
            ui.setCursor(1_000L, isPaused = false)
            ui.updateDraftText("未暂停")
            assertFalse(ui.submitIssue())
            assertNull(ui.uiState.pendingCorrection)
            assertEquals(2, ui.uiState.issueViews.size)
            assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.NOT_PAUSED.wireId))
            assertFalse(ui.startEditIssue("issue-1"))
            assertNull(ui.uiState.editingIssueId)
            assertTrue(ui.uiState.notice!!.message.contains("work-demo@v1"))

            // Same-version edit updates revision and keeps binding.
            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            assertTrue(ui.startEditIssue("issue-1"))
            assertEquals("issue-1", ui.uiState.editingIssueId)
            assertEquals("时间点问题", ui.uiState.draftText)
            assertFalse(ui.uiState.useRegion)
            ui.updateDraftText("时间点问题-更正")
            ui.setCursor(4_000L, isPaused = true)
            now = 13_000L
            assertTrue(ui.submitIssue())
            val corrected = ui.uiState.issueViews.first { it.issue.issueId == "issue-1" }.issue
            assertEquals("时间点问题-更正", corrected.text)
            assertEquals(ReviewFixtures.VERSION_V1, corrected.versionId)
            assertEquals(2, corrected.revision)
            assertEquals(13_000L, corrected.updatedAtMs)
            assertNull(ui.uiState.editingIssueId)

            // Save writes only the dedicated review state file.
            assertTrue(ui.saveToStore())
            assertTrue(stateFile.isFile)
            assertEquals(setOf("review_state.json"), dir.toFile().list()!!.toSet())
            assertTrue(ui.uiState.notice?.isError == false)

            // Reopen from a fresh controller restores workspace state and clears ephemeral drafts.
            val reopened = controller(
                ReviewWorkspace(clock = { now }),
                clock = { now },
                sideEffects = sideEffects,
                store = store,
            )
            assertTrue(reopened.reopenFromStore())
            assertEquals(ReviewFixtures.WORK_ID, reopened.uiState.selectedWorkId)
            assertEquals(ReviewFixtures.VERSION_V1, reopened.uiState.selectedVersionId)
            assertEquals(2, reopened.uiState.issueViews.size)
            val restoredFirst = reopened.uiState.issueViews.first { it.issue.issueId == "issue-1" }.issue
            assertEquals("时间点问题-更正", restoredFirst.text)
            assertEquals(2, restoredFirst.revision)
            assertEquals(4_000L, restoredFirst.timeMs)
            val restoredSecond = reopened.uiState.issueViews.first { it.issue.issueId == "issue-2" }.issue
            assertEquals(SpatialTarget.Region(0f, 0.1f, 0.5f, 0.8f), restoredSecond.spatial)
            assertTrue(reopened.uiState.draftText.isEmpty())
            assertNull(reopened.uiState.editingIssueId)
            assertNull(reopened.uiState.pendingCorrection)
            assertFalse(reopened.uiState.decisionConfirmation)

            // Corrupt or missing state fails closed without replacing the live state.
            val before = reopened.uiState.selectedVersionId
            assertFalse(reopened.reopenFromJson("{not-json"))
            assertEquals(before, reopened.uiState.selectedVersionId)
            assertEquals(2, reopened.uiState.issueViews.size)
            assertTrue(reopened.uiState.notice?.isError == true)
            assertFalse(reopened.reopenFromJson(null))

            assertEquals(0, sideEffects.totalCalls)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun coldReopenKeepsRegionSubmitDisabledUntilViewportBinding() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val submitted = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Region(0.2f, 0.2f, 0.6f, 0.6f),
                text = "空间意见",
            ),
            paused,
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        val json = workspace.toJson()

        val cold = controller(ReviewWorkspace())
        assertTrue(cold.reopenFromJson(json))
        assertEquals(ReviewFixtures.VERSION_V1, cold.uiState.selectedVersionId)
        cold.setUseRegion(true)
        cold.updateDraftText("冷开后区域提交")
        assertFalse("cold reopen starts unbound", cold.uiState.spatialBindingAvailable)
        assertFalse("region draft must not claim submission before binding", cold.uiState.canSubmitIssue)
        assertFalse(cold.submitIssue())
        assertTrue(cold.uiState.notice?.message?.contains(IssueInputError.CONTENT_RECT_INVALID.wireId) == true)

        assertTrue(cold.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        assertTrue(cold.uiState.spatialBindingAvailable)
        assertTrue(cold.uiState.canSubmitIssue)
        cold.updateRegion(0.4f, 0.48f, 0.6f, 0.52f)
        assertTrue(cold.submitIssue())
        assertEquals(2, cold.uiState.issueViews.size)
    }

    @Test
    fun startEditIssueTextOnlyKeepsPersistedContentRelativeCoordinatesWithoutSecondTransform() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val ui = controller(workspace)
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        ui.setUseRegion(true)
        ui.updateRegion(0.4f, 0.48f, 0.6f, 0.52f)
        ui.updateDraftText("竖屏区域初稿")
        assertTrue(ui.submitIssue())
        val saved = ui.uiState.issueViews.single().issue
        val stored = saved.spatial as SpatialTarget.Region
        assertEquals(0.4f, stored.left, 1e-6f)
        assertEquals(0.43679008f, stored.top, 0f)
        assertEquals(0.6f, stored.right, 1e-6f)
        assertEquals(0.56320983f, stored.bottom, 0f)

        // Text-only edit: the stored region is already content-relative and must be preserved
        // verbatim rather than transformed through the 720x1280 portrait rect a second time.
        assertTrue(ui.startEditIssue(saved.issueId))
        // The edit box is pre-filled with viewport coordinates mapped back from the stored target.
        val prefill = ui.uiState.draftRegion
        assertEquals(0.4f, prefill.left, 1e-6f)
        assertEquals(0.48f, prefill.top, 1e-6f)
        assertEquals(0.6f, prefill.right, 1e-6f)
        assertEquals(0.52f, prefill.bottom, 1e-6f)
        ui.updateDraftText("竖屏区域二稿")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(2, edited.revision)
        assertEquals("竖屏区域二稿", edited.text)
        assertEquals(stored, edited.spatial)
        assertEquals(0.43679008f, (edited.spatial as SpatialTarget.Region).top, 0f)
        assertEquals(0.56320983f, (edited.spatial as SpatialTarget.Region).bottom, 0f)
    }

    @Test
    fun disabledGuardsCoverDraftConfirmationAndMissingStorage() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val ui = controller(workspace)
        assertFalse(ui.uiState.saveAvailable)
        ui.uiState.let { state ->
            assertFalse(state.canSubmitIssue)
            assertFalse(state.canSubmitChangeRequest)
            assertFalse(state.canApprove)
            assertFalse(state.canMarkNeedsChanges)
            assertTrue(state.unavailableActions.isNotEmpty())
            assertTrue(state.unavailableActions.none { it.enabled })
        }
        assertFalse(ui.saveToStore())
        assertTrue(ui.uiState.notice?.isError == true)
        assertFalse(ui.reopenFromStore())
        assertTrue(ui.uiState.notice?.isError == true)

        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertFalse(ui.uiState.canSubmitIssue)
        assertFalse(ui.uiState.canApprove)
        ui.setPaused(true)
        ui.updateDraftText("时间点意见")
        assertTrue(ui.uiState.canSubmitIssue)
        ui.updateDraftText("   ")
        assertFalse(ui.uiState.canSubmitIssue)

        ui.updateDraftText("区域意见")
        ui.setUseRegion(true)
        assertFalse("region draft requires a bound content rect", ui.uiState.canSubmitIssue)
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        assertTrue(ui.uiState.canSubmitIssue)
        ui.updateDraftText("")
        assertFalse(ui.uiState.canSubmitIssue)

        assertFalse(ui.uiState.canSubmitChangeRequest)
        ui.updateRoundId("round-9")
        assertFalse(ui.uiState.canSubmitChangeRequest)
        assertFalse(ui.submitChangeRequest())
        assertTrue(ui.uiState.notice?.message?.contains(ChangeRequestError.ISSUES_REQUIRED.wireId) == true)

        assertFalse(ui.confirmDecision(ReviewDecisionStatus.APPROVED))
        assertTrue(ui.uiState.notice?.message?.contains(ReviewDecisionError.EXPLICIT_CONFIRMATION_REQUIRED.wireId) == true)
        ui.updateDecisionConfirmation(true)
        assertTrue(ui.uiState.canApprove)
        assertTrue(ui.uiState.canMarkNeedsChanges)
        ui.updateDecisionConfirmation(false)
        assertFalse(ui.uiState.canApprove)
    }

    @Test
    fun sameRoundChangeRequestIsIdempotentAndComparisonShowsBothVersions() {
        val dispatch = CountingDispatchPort()
        val sideEffects = CountingSideEffects()
        var now = 30_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(
            clock = { now },
            dispatch = dispatch,
            sideEffects = sideEffects,
        )
        val ui = controller(workspace, clock = { now }, dispatch = dispatch, sideEffects = sideEffects)
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        ui.setCursor(1_000L, isPaused = true)
        ui.updateDraftText("问题一")
        assertTrue(ui.submitIssue())
        ui.setCursor(2_000L, isPaused = true)
        ui.updateDraftText("问题二")
        assertTrue(ui.submitIssue())
        assertEquals(listOf("issue-1", "issue-2"), ui.uiState.issueViews.map { it.issue.issueId })

        ui.toggleIssueChecked("issue-1")
        assertEquals(listOf("issue-1"), ui.uiState.checkedIssueIds)
        ui.toggleIssueChecked("issue-2")
        ui.toggleIssueChecked("issue-1")
        assertEquals(listOf("issue-2"), ui.uiState.checkedIssueIds)
        ui.toggleIssueChecked("issue-1")
        assertTrue(ui.uiState.canSubmitChangeRequest)

        ui.updateRoundId("round-1")
        now = 31_000L
        assertTrue(ui.submitChangeRequest())
        assertEquals(1, dispatch.calls)
        val requests = ui.uiState.changeRequests
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals("work-demo|work-demo@v1|round-1", request.idempotencyKey)
        assertEquals(ChangeRequestStatus.WAITING_FOR_NEW_VERSION, request.status)
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, request.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, request.remoteReceiptStatus)
        assertNull(request.targetVersionId)
        assertNull(request.comparison)
        assertEquals(listOf("issue-2", "issue-1"), request.issueIds)
        val notice = ui.uiState.notice!!.message
        assertTrue(notice.contains("NOT_IMPLEMENTED_UPSTREAM"))
        assertTrue(notice.contains("NOT_AVAILABLE_UPSTREAM"))

        // Re-submitting the same round must reuse the request without a second dispatch call.
        assertTrue(ui.submitChangeRequest())
        assertEquals(1, dispatch.calls)
        assertEquals(1, ui.uiState.changeRequests.size)
        assertEquals(request.requestId, ui.uiState.changeRequests.single().requestId)
        assertTrue(ui.uiState.notice!!.message.contains("幂等复用"))

        // Switching to V2 clears checked V1 issues and rejects cross-version selection.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
        assertTrue(ui.uiState.checkedIssueIds.isEmpty())
        assertFalse(ui.uiState.canSubmitChangeRequest)
        ui.toggleIssueChecked("issue-1")
        assertTrue(ui.uiState.checkedIssueIds.isEmpty())
        assertTrue(ui.uiState.notice?.isError == true)

        // Back on V1, attach V2 as the comparison target.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertEquals(listOf(ReviewFixtures.VERSION_V2), ui.uiState.attachCandidates.map { it.versionId })
        assertTrue(ui.attachTargetVersion(ReviewFixtures.VERSION_V2))
        val compared = ui.uiState.changeRequests.single()
        assertEquals(ChangeRequestStatus.READY_FOR_COMPARISON, compared.status)
        assertEquals(ReviewFixtures.VERSION_V2, compared.targetVersionId)
        val comparison = ui.uiState.comparison
        assertNotNull(comparison)
        comparison!!
        assertEquals(ReviewFixtures.VERSION_V1, comparison.beforeVersionId)
        assertEquals(ReviewFixtures.VERSION_V2, comparison.afterVersionId)
        assertEquals(4_000L, comparison.durationBeforeMs)
        assertEquals(5_000L, comparison.durationAfterMs)
        assertEquals(1_000L, comparison.durationDeltaMs)
        assertEquals(TimeAlignment.UNAVAILABLE_DURATION_CHANGED, comparison.timeAlignment)
        assertNotNull(comparison.alignmentNotice)
        assertEquals(listOf(1, 3), comparison.changedSampleIndices)
        assertEquals(2, comparison.unchangedSampleCount)
        assertTrue(comparison.hasDifferences)
        assertEquals(64, comparison.digest.length)
        assertEquals(1, dispatch.calls)
        assertEquals(0, sideEffects.totalCalls)
    }

    @Test
    fun attachTargetVersionRejectsCrossSourceFallbackAndHidesForeignCandidates() {
        val dispatch = CountingDispatchPort()
        val sideEffects = CountingSideEffects()
        val workspace = ReviewFixtures.workspaceWithTwoVersions(
            dispatch = dispatch,
            sideEffects = sideEffects,
        )
        val ui = controller(workspace, dispatch = dispatch, sideEffects = sideEffects)

        // No selected version/request: nothing is attachable.
        assertTrue(ui.uiState.attachCandidates.isEmpty())
        assertFalse(ui.attachTargetVersion(ReviewFixtures.VERSION_V2))
        assertTrue(ui.uiState.notice?.message?.contains(ChangeRequestError.REQUEST_NOT_FOUND.wireId) == true)

        // Create a change request sourced from V1.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        ui.setCursor(1_000L, isPaused = true)
        ui.updateDraftText("V1 问题")
        assertTrue(ui.submitIssue())
        ui.toggleIssueChecked("issue-1")
        ui.updateRoundId("round-1")
        assertTrue(ui.submitChangeRequest())
        val v1RequestId = ui.uiState.changeRequests.single().requestId
        assertEquals(listOf(ReviewFixtures.VERSION_V2), ui.uiState.attachCandidates.map { it.versionId })

        // Selecting V2 (no request for V2) must not fall back to the V1 request nor offer V1.
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
        assertTrue(ui.uiState.attachCandidates.isEmpty())
        assertFalse(ui.attachTargetVersion(ReviewFixtures.VERSION_V1))
        assertTrue(ui.uiState.notice?.message?.contains(ChangeRequestError.REQUEST_NOT_FOUND.wireId) == true)
        assertFalse(ui.attachTargetVersion(ReviewFixtures.VERSION_V2))
        val untouchedV1 = workspace.changeRequest(v1RequestId)!!
        assertEquals(ChangeRequestStatus.WAITING_FOR_NEW_VERSION, untouchedV1.status)
        assertNull(untouchedV1.targetVersionId)
        assertNull(untouchedV1.comparison)

        // Create a V2-sourced request; V2 attaches V1 to its own request only.
        ui.setCursor(2_000L, isPaused = true)
        ui.updateDraftText("V2 问题")
        assertTrue(ui.submitIssue())
        ui.toggleIssueChecked("issue-2")
        ui.updateRoundId("round-2")
        assertTrue(ui.submitChangeRequest())
        assertEquals(2, ui.uiState.changeRequests.size)
        assertEquals(listOf(ReviewFixtures.VERSION_V1), ui.uiState.attachCandidates.map { it.versionId })
        assertTrue(ui.attachTargetVersion(ReviewFixtures.VERSION_V1))
        val v2Request = ui.uiState.changeRequests.first { it.sourceVersionId == ReviewFixtures.VERSION_V2 }
        assertEquals(ChangeRequestStatus.READY_FOR_COMPARISON, v2Request.status)
        assertEquals(ReviewFixtures.VERSION_V1, v2Request.targetVersionId)
        assertEquals(ReviewFixtures.VERSION_V2, v2Request.comparison?.beforeVersionId)
        assertEquals(ReviewFixtures.VERSION_V1, v2Request.comparison?.afterVersionId)
        val stillWaitingV1 = workspace.changeRequest(v1RequestId)!!
        assertEquals(ChangeRequestStatus.WAITING_FOR_NEW_VERSION, stillWaitingV1.status)
        assertNull(stillWaitingV1.targetVersionId)
        assertEquals(2, dispatch.calls)
        assertEquals(0, sideEffects.totalCalls)
    }

    @Test
    fun decisionBindsToSelectedVersionResetsOnSwitchAndNeverAutoApproves() {
        val dir = Files.createTempDirectory("review-ui-decision-")
        val store = ReviewStateFileStore(File(dir.toFile(), "state.json"))
        val dispatch = CountingDispatchPort()
        val sideEffects = CountingSideEffects()
        var now = 50_000L
        try {
            val workspace = ReviewFixtures.workspaceWithTwoVersions(
                clock = { now },
                dispatch = dispatch,
                sideEffects = sideEffects,
            )
            val ui = controller(
                workspace = workspace,
                clock = { now },
                dispatch = dispatch,
                sideEffects = sideEffects,
                store = store,
            )

            // No selection: decisions are impossible and nothing is recorded.
            assertFalse(ui.confirmDecision(ReviewDecisionStatus.APPROVED))
            assertTrue(ui.uiState.decision.revision == 0)
            assertTrue(ui.uiState.notice?.isError == true)

            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            assertEquals(ReviewDecisionStatus.PENDING_REVIEW, ui.uiState.decision.status)
            assertEquals(0, ui.uiState.decision.revision)
            assertEquals(ReviewFixtures.VERSION_V1, ui.uiState.decision.versionId)
            assertFalse(ui.uiState.canApprove)

            // Without explicit confirmation the model rejects; no implicit auto-approval.
            assertFalse(ui.confirmDecision(ReviewDecisionStatus.APPROVED))
            assertTrue(workspace.decisions().isEmpty())
            assertTrue(ui.uiState.notice?.message?.contains(ReviewDecisionError.EXPLICIT_CONFIRMATION_REQUIRED.wireId) == true)

            ui.updateDecisionConfirmation(true)
            assertTrue(ui.uiState.canApprove)
            ui.updateDecisionNote("  v1 通过  ")
            now = 51_000L
            assertTrue(ui.confirmDecision(ReviewDecisionStatus.APPROVED))
            val v1Decision = workspace.decisionFor(ReviewFixtures.VERSION_V1)
            assertEquals(ReviewDecisionStatus.APPROVED, v1Decision.status)
            assertEquals(ReviewDecisionActor.HUMAN_OPERATOR, v1Decision.actor)
            assertEquals(51_000L, v1Decision.decidedAtMs)
            assertEquals("v1 通过", v1Decision.note)
            assertEquals(1, v1Decision.revision)
            assertEquals(ReviewFixtures.VERSION_V1, ui.uiState.decision.versionId)
            assertEquals(ReviewDecisionStatus.APPROVED, ui.uiState.decision.status)
            // Confirmation is single-use and note resets; nothing was published/sent/deleted/overwritten.
            assertFalse(ui.uiState.decisionConfirmation)
            assertTrue(ui.uiState.decisionNote.isEmpty())
            assertTrue(ui.uiState.notice!!.message.contains("未触发发布"))
            assertEquals(0, sideEffects.totalCalls)
            assertEquals(0, sideEffects.publishCount)
            assertEquals(0, sideEffects.sendExternalCount)
            assertEquals(0, sideEffects.deleteCount)
            assertEquals(0, sideEffects.overwriteCount)
            assertEquals(0, dispatch.calls)

            // Switching version does not inherit V1's decision and clears confirmation/note.
            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
            assertFalse(ui.uiState.decisionConfirmation)
            assertTrue(ui.uiState.decisionNote.isEmpty())
            assertEquals(ReviewFixtures.VERSION_V2, ui.uiState.decision.versionId)
            assertEquals(ReviewDecisionStatus.PENDING_REVIEW, ui.uiState.decision.status)
            assertEquals(0, ui.uiState.decision.revision)
            assertNull(ui.uiState.decision.actor)
            assertFalse(ui.uiState.canApprove)
            assertFalse(ui.confirmDecision(ReviewDecisionStatus.NEEDS_CHANGES))
            assertEquals(1, workspace.decisions().size)

            ui.updateDecisionConfirmation(true)
            now = 52_000L
            assertTrue(ui.confirmDecision(ReviewDecisionStatus.NEEDS_CHANGES))
            val v2Decision = workspace.decisionFor(ReviewFixtures.VERSION_V2)
            assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, v2Decision.status)
            assertEquals(1, v2Decision.revision)
            assertEquals(ReviewDecisionStatus.APPROVED, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
            assertEquals(2, workspace.decisions().size)
            assertEquals(0, sideEffects.totalCalls)

            // Decisions persist per version across save/reopen.
            assertTrue(ui.saveToStore())
            val reopened = controller(
                ReviewWorkspace(clock = { now }),
                clock = { now },
                dispatch = dispatch,
                sideEffects = sideEffects,
                store = store,
            )
            assertTrue(reopened.reopenFromStore())
            assertEquals(ReviewFixtures.VERSION_V2, reopened.uiState.selectedVersionId)
            assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, reopened.uiState.decision.status)
            assertEquals(1, reopened.uiState.decision.revision)
            assertFalse(reopened.uiState.canApprove)
            assertTrue(reopened.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            assertEquals(ReviewDecisionStatus.APPROVED, reopened.uiState.decision.status)
            assertEquals(1, reopened.uiState.decision.revision)
            assertFalse(reopened.uiState.canApprove)
            assertEquals(0, sideEffects.totalCalls)
            assertEquals(0, dispatch.calls)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun englishWireErrorNoticesLocalizeModelDetailAndPreserveErrorState() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val remoteWork = WorkRecord(
            workId = "work-remote",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote", "work-remote@v1")),
        )
        assertTrue(workspace.registerWork(remoteWork) is WorkRegistrationResult.Accepted)
        val missingWork = WorkRecord(
            workId = "work-missing",
            title = "缺失版本作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-missing",
                    versionId = "work-missing@v1",
                    versionNumber = 1,
                    availability = VersionAvailability.MISSING,
                ),
            ),
        )
        assertTrue(workspace.registerWork(missingWork) is WorkRegistrationResult.Accepted)
        val han = Regex("\\p{IsHan}")
        val enUi = ReviewWorkspaceUiController(workspace = workspace, language = ResolvedLanguage.EN_US)

        assertTrue(enUi.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertFalse(enUi.openVersion("work-remote", "work-remote@v1"))
        val remoteNotice = enUi.uiState.notice!!
        assertTrue(remoteNotice.isError)
        assertTrue(remoteNotice.message.contains(ReviewOpenError.REMOTE_TASK_NOT_CONNECTED.wireId))
        assertFalse(han.containsMatchIn(remoteNotice.message))
        assertEquals(ReviewFixtures.VERSION_V1, enUi.uiState.selectedVersionId)
        assertEquals(listOf(ReviewFixtures.VERSION_V1), enUi.uiState.viewedVersionIds)

        assertFalse(enUi.openVersion("work-missing", "work-missing@v1"))
        val missingNotice = enUi.uiState.notice!!
        assertTrue(missingNotice.isError)
        assertTrue(missingNotice.message.contains(ReviewOpenError.SOURCE_UNAVAILABLE.wireId))
        assertFalse(han.containsMatchIn(missingNotice.message))

        assertFalse(enUi.openVersion("work-unknown", ReviewFixtures.VERSION_V1))
        val unknownNotice = enUi.uiState.notice!!
        assertTrue(unknownNotice.isError)
        assertTrue(unknownNotice.message.contains(ReviewOpenError.WORK_NOT_FOUND.wireId))
        assertFalse(han.containsMatchIn(unknownNotice.message))

        enUi.setCursor(6_000L, isPaused = true)
        enUi.updateDraftText("English issue")
        assertFalse(enUi.submitIssue())
        val timeNotice = enUi.uiState.notice!!
        assertTrue(timeNotice.isError)
        assertTrue(timeNotice.message.contains(IssueInputError.TIME_OUT_OF_RANGE.wireId))
        assertFalse(han.containsMatchIn(timeNotice.message))
        val pending = enUi.uiState.pendingCorrection
        assertNotNull(pending)
        assertEquals(IssueInputError.TIME_OUT_OF_RANGE, pending!!.error)
        assertEquals(4_000L, pending.suggestedTimeMs)

        assertTrue(enUi.applyPendingCorrection())
        assertTrue(enUi.submitIssue())
        val savedNotice = enUi.uiState.notice!!
        assertFalse(savedNotice.isError)
        assertFalse(han.containsMatchIn(savedNotice.message))

        assertFalse(enUi.submitChangeRequest())
        val issuesRequired = enUi.uiState.notice!!
        assertTrue(issuesRequired.isError)
        assertTrue(issuesRequired.message.contains(ChangeRequestError.ISSUES_REQUIRED.wireId))
        assertFalse(han.containsMatchIn(issuesRequired.message))

        enUi.toggleIssueChecked("issue-1")
        enUi.updateRoundId("round-1")
        assertTrue(enUi.submitChangeRequest())
        assertFalse(enUi.attachTargetVersion(ReviewFixtures.VERSION_V1))
        val attachNotice = enUi.uiState.notice!!
        assertTrue(attachNotice.isError)
        assertTrue(attachNotice.message.contains(ChangeRequestError.TARGET_VERSION_SAME_AS_SOURCE.wireId))
        assertFalse(han.containsMatchIn(attachNotice.message))
        val request = enUi.uiState.changeRequests.single()
        assertEquals(ChangeRequestStatus.WAITING_FOR_NEW_VERSION, request.status)
        assertNull(request.targetVersionId)
        assertNull(request.comparison)

        enUi.setLanguage(ResolvedLanguage.ZH_CN)
        val zhRendered = enUi.uiState.notice!!
        assertTrue(zhRendered.isError)
        assertTrue(zhRendered.message.contains("目标版本不能与源版本相同"))

        val zhUi = ReviewWorkspaceUiController(workspace = ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(zhUi.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        zhUi.setCursor(6_000L, isPaused = true)
        zhUi.updateDraftText("中文意见")
        assertFalse(zhUi.submitIssue())
        assertEquals(
            "time_out_of_range: 时间点 6000ms 超出时长 4000ms",
            zhUi.uiState.notice!!.message,
        )
    }

    @Test
    fun unavailableActionsAreExplicitlyDisabledAndNamedWithUpstreamCodes() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        val actions = ui.uiState.unavailableActions
        assertEquals(
            listOf("publish", "send_external", "delete_original", "overwrite_original", "remote_dispatch", "remote_receipt"),
            actions.map { it.id },
        )
        assertTrue(actions.none { it.enabled })
        assertEquals("NOT_IMPLEMENTED_UPSTREAM", ui.uiState.remoteDispatchStatusLabel)
        assertEquals("NOT_AVAILABLE_UPSTREAM", ui.uiState.remoteReceiptStatusLabel)
        actions.forEach { action ->
            assertTrue(action.reason.contains("UPSTREAM"))
        }
        assertTrue(actions.first { it.id == "remote_dispatch" }.reason.contains("NOT_IMPLEMENTED_UPSTREAM"))
        listOf("publish", "send_external", "delete_original", "overwrite_original", "remote_receipt").forEach { id ->
            assertTrue(actions.first { it.id == id }.reason.contains("NOT_AVAILABLE_UPSTREAM"))
        }
    }

    @Test
    fun partialEdgeEditsKeepUntouchedEdgesBitIdentical() {
        val portrait = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(portrait.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(portrait.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        portrait.setUseRegion(true)
        portrait.updateRegion(0.4f, 0.48f, 0.6f, 0.52f)
        portrait.updateDraftText("竖屏初稿")
        assertTrue(portrait.submitIssue())
        val stored = portrait.uiState.issueViews.single().issue.spatial as SpatialTarget.Region

        // Portrait x edit: only `left` moves; top/right/bottom keep their stored Float bits.
        assertTrue(portrait.startEditIssue("issue-1"))
        val baseline = portrait.uiState.draftRegion
        portrait.updateRegion(0.41f, baseline.top, baseline.right, baseline.bottom)
        portrait.updateDraftText("竖屏改左边")
        assertTrue(portrait.submitIssue())
        val edited = portrait.uiState.issueViews.single().issue.spatial as SpatialTarget.Region
        assertEquals(stored.top, edited.top, 0f)
        assertEquals(stored.right, edited.right, 0f)
        assertEquals(stored.bottom, edited.bottom, 0f)
        assertTrue(edited.left != stored.left)

        // A second consecutive edit still drifts nothing.
        assertTrue(portrait.startEditIssue("issue-1"))
        val second = portrait.uiState.draftRegion
        portrait.updateRegion(second.left, second.top, 0.59f, second.bottom)
        assertTrue(portrait.submitIssue())
        val twice = portrait.uiState.issueViews.single().issue.spatial as SpatialTarget.Region
        assertEquals(edited.left, twice.left, 0f)
        assertEquals(edited.top, twice.top, 0f)
        assertEquals(edited.bottom, twice.bottom, 0f)
        assertTrue(twice.right != edited.right)

        // Ultrawide y edit: only `top` moves; left/right/bottom keep their stored Float bits.
        val ultrawide = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ultrawide.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ultrawide.setContentRect(ReviewFixtures.VERSION_V1, 2560, 720) is ContentRectResult.Bound)
        ultrawide.setUseRegion(true)
        ultrawide.updateRegion(0.3f, 0.2f, 0.7f, 0.8f)
        ultrawide.updateDraftText("超宽初稿")
        assertTrue(ultrawide.submitIssue())
        val wideStored = ultrawide.uiState.issueViews.single().issue.spatial as SpatialTarget.Region
        assertTrue(ultrawide.startEditIssue("issue-1"))
        val wideBaseline = ultrawide.uiState.draftRegion
        ultrawide.updateRegion(wideBaseline.left, 0.25f, wideBaseline.right, wideBaseline.bottom)
        assertTrue(ultrawide.submitIssue())
        val wideEdited = ultrawide.uiState.issueViews.single().issue.spatial as SpatialTarget.Region
        assertEquals(wideStored.left, wideEdited.left, 0f)
        assertEquals(wideStored.right, wideEdited.right, 0f)
        assertEquals(wideStored.bottom, wideEdited.bottom, 0f)
        assertTrue(wideEdited.top != wideStored.top)
    }

    @Test
    fun mixedOpinionsKeepTimeAnchorAndStoredCoordinatesOnTextOnlyEdit() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val pointIssue = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                timeMs = 777L,
                spatial = SpatialTarget.Point(0.5f, 0.5f),
                text = "混合点意见",
            ),
            paused,
        )
        assertTrue(pointIssue is IssueSubmitResult.Accepted)
        val regionIssue = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                timeMs = 777L,
                spatial = SpatialTarget.Region(0.4f, 0.48f, 0.6f, 0.52f),
                text = "混合区域意见",
            ),
            paused,
        )
        assertTrue(regionIssue is IssueSubmitResult.Accepted)
        val storedPoint = (pointIssue as IssueSubmitResult.Accepted).issue.spatial as SpatialTarget.Point
        val storedRegion = (regionIssue as IssueSubmitResult.Accepted).issue.spatial as SpatialTarget.Region

        val ui = controller(workspace)
        assertTrue(ui.startEditIssue("issue-1"))
        ui.updateDraftText("混合点意见-改文字")
        assertTrue(ui.submitIssue())
        val pointEdited = ui.uiState.issueViews.first { it.issue.issueId == "issue-1" }.issue
        assertEquals(777L, pointEdited.timeMs)
        assertEquals("混合点意见-改文字", pointEdited.text)
        assertEquals(storedPoint.x, (pointEdited.spatial as SpatialTarget.Point).x, 0f)
        assertEquals(storedPoint.y, (pointEdited.spatial as SpatialTarget.Point).y, 0f)

        assertTrue(ui.startEditIssue("issue-2"))
        ui.updateDraftText("混合区域意见-改文字")
        assertTrue(ui.submitIssue())
        val regionEdited = ui.uiState.issueViews.first { it.issue.issueId == "issue-2" }.issue
        assertEquals(777L, regionEdited.timeMs)
        assertEquals("混合区域意见-改文字", regionEdited.text)
        val editedRegion = regionEdited.spatial as SpatialTarget.Region
        assertEquals(storedRegion.left, editedRegion.left, 0f)
        assertEquals(storedRegion.top, editedRegion.top, 0f)
        assertEquals(storedRegion.right, editedRegion.right, 0f)
        assertEquals(storedRegion.bottom, editedRegion.bottom, 0f)
    }

    @Test
    fun unboundControllerPathsRefuseEverySpatialSubmit() {
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)

        fun boundController(): ReviewWorkspaceUiController {
            val workspace = ReviewFixtures.workspaceWithTwoVersions()
            ReviewFixtures.openV1(workspace)
            assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
            assertTrue(
                workspace.submitIssue(
                    IssueDraft(
                        ReviewFixtures.VERSION_V1,
                        spatial = SpatialTarget.Region(0.2f, 0.2f, 0.6f, 0.6f),
                        text = "已存区域",
                    ),
                    paused,
                ) is IssueSubmitResult.Accepted,
            )
            return controller(workspace)
        }

        val cold = boundController()
        val json = cold.saveJson()
        val reopened = controller(ReviewWorkspace.fromJson(json)!!)
        reopened.setUseRegion(true)
        reopened.updateDraftText("冷开区域")
        assertFalse(reopened.uiState.canSubmitIssue)
        assertFalse(reopened.submitIssue())

        val textOnly = controller(ReviewWorkspace.fromJson(json)!!)
        assertTrue(textOnly.startEditIssue("issue-1"))
        textOnly.updateDraftText("仅改文字")
        assertFalse(textOnly.uiState.canSubmitIssue)
        assertFalse(textOnly.submitIssue())
        assertEquals("已存区域", textOnly.uiState.issueViews.single().issue.text)

        val switched = boundController()
        assertTrue(switched.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2))
        assertTrue(switched.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        switched.setUseRegion(true)
        switched.updateDraftText("切回区域")
        assertFalse(switched.uiState.canSubmitIssue)
        assertFalse(switched.submitIssue())

        val attached = boundController()
        attached.toggleIssueChecked("issue-1")
        assertTrue(attached.submitChangeRequest())
        assertTrue(attached.attachTargetVersion(ReviewFixtures.VERSION_V2))
        attached.setUseRegion(true)
        attached.updateDraftText("对比布局区域")
        assertFalse(attached.uiState.canSubmitIssue)
        assertFalse(attached.submitIssue())
        assertEquals(1, attached.uiState.issueViews.size)
    }

    @Test
    fun rebindThenPartialEditKeepsUntouchedEdgesAndRefusesStoredValuesInBars() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        ui.setUseRegion(true)
        ui.updateRegion(0.2f, 0.2f, 0.6f, 0.6f)
        ui.updateDraftText("横屏初稿")
        assertTrue(ui.submitIssue())
        val stored = ui.uiState.issueViews.single().issue.spatial as SpatialTarget.Region

        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        assertTrue(ui.startEditIssue("issue-1"))
        val baseline = ui.uiState.draftRegion
        ui.updateRegion(baseline.left, baseline.top, 0.55f, baseline.bottom)
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue.spatial as SpatialTarget.Region
        assertEquals(stored.left, edited.left, 0f)
        assertEquals(stored.top, edited.top, 0f)
        assertEquals(stored.bottom, edited.bottom, 0f)
        assertTrue(edited.right != stored.right)

        // Re-entering the stored content-relative values verbatim lands in the letterbox bars.
        assertTrue(ui.startEditIssue("issue-1"))
        ui.updateRegion(stored.left, stored.top, stored.right, stored.bottom)
        assertFalse(ui.submitIssue())
        assertTrue(
            ui.uiState.notice!!.message.contains(IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT.wireId),
        )
    }

    private fun seededController(spatial: SpatialTarget?, timeMs: Long?): ReviewWorkspaceUiController {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        ReviewFixtures.openV1(workspace)
        assertTrue(
            workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound,
        )
        val submitted = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, timeMs, spatial, "种子意见"),
            PauseCursor(ReviewFixtures.VERSION_V1, timeMs ?: 0L, isPaused = true),
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        return controller(workspace)
    }

    private fun mixedRegionController(): ReviewWorkspaceUiController =
        seededController(SpatialTarget.Region(0.2f, 0.2f, 0.6f, 0.6f), 777L)

    private fun mixedPointController(): ReviewWorkspaceUiController =
        seededController(SpatialTarget.Point(0.5f, 0.5f), 777L)

    private fun timeOnlyController(): ReviewWorkspaceUiController = seededController(null, 777L)

    // ---- mode switching: the edit baseline is never rewritten by a UI mode change ----

    @Test
    fun modeSwitchRoundTripKeepsMixedRegionTimeAndStoredBits() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.setUseRegion(true)
        ui.updateDraftText("仅改文案")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
        assertEquals(2, edited.revision)
    }

    @Test
    fun modeSwitchRoundTripKeepsMixedPointKind() {
        val ui = mixedPointController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.setUseRegion(true)
        ui.updateDraftText("仅改文案")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
        assertTrue(edited.spatial is SpatialTarget.Point)
    }

    @Test
    fun timeModeSubmitKeepsStoredRegion() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.updateDraftText("时间模式改文案")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(stored.spatial, edited.spatial)
        assertEquals(777L, edited.timeMs)
    }

    @Test
    fun timeModeSubmitKeepsStoredPointKind() {
        val ui = mixedPointController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.updateDraftText("时间模式改文案")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(stored.spatial, edited.spatial)
        assertTrue(edited.spatial is SpatialTarget.Point)
    }

    @Test
    fun repeatedModeSwitchesNeverDropAnAnchor() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        repeat(5) {
            ui.setUseRegion(false)
            ui.setUseRegion(true)
        }
        ui.updateDraftText("反复切换")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
    }

    // ---- clearDraftTime(): only an explicit clear drops the time anchor ----

    @Test
    fun explicitClearDraftTimeDropsOnlyTheTimeAnchor() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.clearDraftTime()
        ui.updateDraftText("清空时间")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertNull(edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
    }

    @Test
    fun clearDraftTimeOnTimeOnlyOpinionBlocksSubmit() {
        val ui = timeOnlyController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.clearDraftTime()
        assertFalse(ui.uiState.canSubmitIssue)
        assertFalse(ui.submitIssue())
        assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.LOCATION_REQUIRED.wireId))
        assertEquals(1, ui.uiState.issueViews.single().issue.revision)
        assertEquals(stored, ui.uiState.issueViews.single().issue)
    }

    @Test
    fun clearDraftTimeStaysBlockedAfterSetPaused() {
        val ui = timeOnlyController()
        assertTrue(ui.startEditIssue("issue-1"))
        ui.clearDraftTime()
        ui.setPaused(true)
        assertFalse("an empty final location is never submittable", ui.uiState.canSubmitIssue)
        assertFalse(ui.submitIssue())
        assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.LOCATION_REQUIRED.wireId))
        assertEquals(777L, ui.uiState.issueViews.single().issue.timeMs)
    }

    @Test
    fun modeSwitchToTimeThenClearDraftTimeHasNoValidLocation() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.clearDraftTime()
        ui.updateDraftText("时间模式清空")
        // The stored spatial target is never silently kept for the time mode the user just left.
        assertFalse(ui.uiState.canSubmitIssue)
        assertFalse(ui.submitIssue())
        assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.LOCATION_REQUIRED.wireId))
        assertEquals(stored, ui.uiState.issueViews.single().issue)
        assertEquals(1, ui.uiState.issueViews.single().issue.revision)
    }

    @Test
    fun explicitSetCursorAfterClearDraftTimeRestoresANewCapture() {
        val ui = timeOnlyController()
        assertTrue(ui.startEditIssue("issue-1"))
        ui.clearDraftTime()
        assertFalse(ui.uiState.canSubmitIssue)
        ui.setCursor(900L, isPaused = true)
        ui.updateDraftText("清空后重新捕获")
        assertTrue(ui.uiState.canSubmitIssue)
        assertTrue(ui.submitIssue())
        assertEquals(900L, ui.uiState.issueViews.single().issue.timeMs)
    }

    @Test
    fun freshDraftClearDraftTimeBlocksSubmit() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        ui.updateDraftText("新意见")
        ui.clearDraftTime()
        ui.setPaused(true)
        assertFalse(ui.uiState.canSubmitIssue)
        assertFalse(ui.submitIssue())
        assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.LOCATION_REQUIRED.wireId))
        assertTrue(ui.uiState.issueViews.isEmpty())
    }

    @Test
    fun freshDraftClearDraftTimeThenRegionModeIsAllowed() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        ui.updateDraftText("新区域意见")
        ui.clearDraftTime()
        ui.setUseRegion(true)
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        assertTrue(ui.uiState.canSubmitIssue)
        assertTrue(ui.submitIssue())
        val saved = ui.uiState.issueViews.single().issue
        assertNull(saved.timeMs)
        assertEquals(SpatialTarget.Region(0.25f, 0.25f, 0.75f, 0.75f), saved.spatial)
    }

    @Test
    fun clearDraftTimeSurvivesModeSwitchRoundTrip() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.clearDraftTime()
        ui.setUseRegion(false)
        ui.setUseRegion(true)
        ui.updateDraftText("清空后切换")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertNull(edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
    }

    @Test
    fun modeSwitchWithoutNewTimeNeedsNoPausedCursor() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.setPaused(false)
        ui.updateDraftText("未暂停但未改时刻")
        assertTrue(ui.uiState.canSubmitIssue)
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
    }

    @Test
    fun modeSwitchOnTimeOnlyOpinionKeepsTimeAnchor() {
        val ui = timeOnlyController()
        assertTrue(ui.startEditIssue("issue-1"))
        ui.setUseRegion(true)
        ui.setUseRegion(false)
        ui.updateDraftText("时间意见改文案")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertNull(edited.spatial)
    }

    @Test
    fun cancelEditAfterModeSwitchLeavesOpinionUntouched() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.cancelEditIssue()
        assertNull(ui.uiState.editingIssueId)
        assertEquals(stored, ui.uiState.issueViews.single().issue)
        assertEquals(1, ui.uiState.issueViews.single().issue.revision)
    }

    @Test
    fun modeSwitchBeforeStartEditDoesNotAffectTheEditBaseline() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        ui.setUseRegion(false)
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.updateDraftText("先切模式再编辑")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
    }

    @Test
    fun clearDraftTimeOnMixedPointKeepsPointKind() {
        val ui = mixedPointController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.clearDraftTime()
        ui.updateDraftText("点意见清空时间")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertNull(edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
        assertTrue(edited.spatial is SpatialTarget.Point)
    }

    @Test
    fun editBaselineSurvivesCancelAndRestartAfterModeSwitch() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.cancelEditIssue()
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setUseRegion(false)
        ui.setUseRegion(true)
        ui.updateDraftText("取消后重编")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(777L, edited.timeMs)
        assertEquals(stored.spatial, edited.spatial)
    }

    // ---- new time captures, viewport rebinds and zero-area edits ----

    @Test
    fun unpausedNewTimeCaptureOnMixedOpinionIsRejected() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        ui.setCursor(1_500L, isPaused = false)
        ui.updateDraftText("改时刻")
        assertFalse(ui.uiState.canSubmitIssue)
        assertFalse(ui.submitIssue())
        assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.NOT_PAUSED.wireId))
        assertEquals(stored, ui.uiState.issueViews.single().issue)

        ui.setPaused(true)
        assertTrue(ui.uiState.canSubmitIssue)
        assertTrue(ui.submitIssue())
        assertEquals(1_500L, ui.uiState.issueViews.single().issue.timeMs)
    }

    @Test
    fun rebindDuringEditRecomputesBaselineAndRefusesBlackBarValues() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        ui.setUseRegion(true)
        ui.updateRegion(0f, 0f, 1f, 1f)
        ui.updateDraftText("全帧")
        assertTrue(ui.submitIssue())
        val stored = ui.uiState.issueViews.single().issue

        assertTrue(ui.startEditIssue(stored.issueId))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        ui.updateRegion(0.3f, 0.01f, 0.7f, 0.1f)
        assertFalse(ui.submitIssue())
        assertTrue(
            ui.uiState.notice!!.message.contains(IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT.wireId),
        )
        assertEquals(1, ui.uiState.issueViews.single().issue.revision)
        assertEquals(stored.spatial, ui.uiState.issueViews.single().issue.spatial)
    }

    @Test
    fun rebindAfterDraftEdgeEditDiscardsStaleViewportValues() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        ui.setUseRegion(true)
        ui.updateRegion(0.2f, 0.2f, 0.6f, 0.6f)
        ui.updateDraftText("横屏初稿")
        assertTrue(ui.submitIssue())
        val stored = ui.uiState.issueViews.single().issue

        assertTrue(ui.startEditIssue(stored.issueId))
        val baseline = ui.uiState.draftRegion
        ui.updateRegion(baseline.left, 0.47f, baseline.right, baseline.bottom)
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        ui.updateDraftText("重绑后仅改文案")
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        // The stale landscape edge is void: nothing was re-projected through the portrait rect.
        assertEquals(stored.spatial, edited.spatial)
        assertEquals(2, edited.revision)
    }

    @Test
    fun singleEdgeCollapseIsRejectedInBothViewports() {
        for ((viewportWidth, viewportHeight) in listOf(720 to 1280, 2100 to 900)) {
            val workspace = ReviewFixtures.workspaceWithTwoVersions()
            ReviewFixtures.openV1(workspace)
            assertTrue(
                workspace.setContentRect(ReviewFixtures.VERSION_V1, viewportWidth, viewportHeight) is
                    ContentRectResult.Bound,
            )
            val rect = workspace.contentRectFor(ReviewFixtures.VERSION_V1)!!
            val submitted = workspace.submitIssue(
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    spatial = SpatialTarget.Region(rect.left, rect.top, rect.right, rect.bottom),
                    text = "整幅画面",
                ),
                PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true),
            )
            assertTrue(submitted is IssueSubmitResult.Accepted)

            val ui = controller(workspace)
            assertTrue(ui.startEditIssue("issue-1"))
            val baseline = ui.uiState.draftRegion
            ui.updateRegion(baseline.left, baseline.bottom, baseline.right, baseline.bottom)
            assertFalse(ui.submitIssue())
            assertTrue(
                "viewport ${viewportWidth}x${viewportHeight} must reject a zero-height region",
                ui.uiState.notice!!.message.contains(IssueInputError.REGION_INVALID.wireId),
            )
            assertEquals(1, ui.uiState.issueViews.single().issue.revision)
        }
    }

    private fun legacyWorkspace(versionIds: List<String>, selectedVersionId: String): ReviewWorkspace {
        val work = WorkRecord(
            workId = "work-legacy",
            title = "旧快照作品",
            versions = versionIds.mapIndexed { index, id ->
                ReviewFixtures.localVersion(workId = "work-legacy", versionId = id, versionNumber = index + 1)
            },
        )
        val issue = ReviewIssue(
            issueId = "issue-legacy",
            versionId = selectedVersionId,
            timeMs = 100L,
            spatial = null,
            text = "旧意见",
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
            revision = 1,
        )
        val request = ChangeRequest(
            requestId = "cr-legacy",
            workId = "work-legacy",
            sourceVersionId = selectedVersionId,
            roundId = "round-1",
            idempotencyKey = "legacy-key",
            issueIds = listOf("issue-legacy"),
            status = ChangeRequestStatus.WAITING_FOR_NEW_VERSION,
            createdAtMs = 2_000L,
        )
        val workspace = ReviewWorkspace.fromJson(
            ReviewStateCodec.encode(
                ReviewState(
                    works = listOf(work),
                    selectedWorkId = "work-legacy",
                    selectedVersionId = selectedVersionId,
                    viewedVersionIds = listOf(selectedVersionId),
                    issues = listOf(issue),
                    changeRequests = listOf(request),
                    nextIssueSeq = 2,
                ),
            ),
        )
        assertNotNull("legacy snapshot must decode", workspace)
        return workspace!!
    }

    @Test
    fun legacyIllegalVersionIdsAreFilteredFromAttachCandidatesAndReportedFirst() {
        val ui = controller(legacyWorkspace(listOf("work-legacy@v1", " v2 "), "work-legacy@v1"))
        assertEquals(emptyList<String>(), ui.uiState.attachCandidates.map { it.versionId })
        assertFalse(ui.attachTargetVersion(" v2 "))
        assertTrue(ui.uiState.notice!!.message.contains(ChangeRequestError.VERSION_ID_INVALID.wireId))

        // A padded selected version reports VERSION_ID_INVALID before binding or pause.
        val paddedUi = controller(legacyWorkspace(listOf(" v ", "work-legacy@v2"), " v "))
        paddedUi.updateDraftText("旧版本意见")
        paddedUi.setUseRegion(true)
        assertFalse(paddedUi.uiState.canSubmitIssue)
        assertFalse(paddedUi.submitIssue())
        assertTrue(
            paddedUi.uiState.notice!!.message.contains(IssueInputError.VERSION_ID_INVALID.wireId),
        )
        assertEquals(1, paddedUi.uiState.issueViews.single().issue.revision)
    }

    // ---- viewport rebind: an unchanged binding keeps every draft, a real one voids stale coordinates ----

    @Test
    fun rebindVoidsNewRegionDraftsEnteredUnderThePreviousViewport() {
        for ((viewportWidth, viewportHeight) in listOf(720 to 1280, 2560 to 720)) {
            val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
            assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
            assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
            ui.setUseRegion(true)
            ui.updateRegion(0.2f, 0.2f, 0.6f, 0.6f)
            ui.updateDraftText("横屏区域草稿")
            assertTrue(ui.uiState.canSubmitIssue)

            assertTrue(
                ui.setContentRect(ReviewFixtures.VERSION_V1, viewportWidth, viewportHeight) is
                    ContentRectResult.Bound,
            )
            assertFalse("stale coordinates must not land under the new binding", ui.uiState.canSubmitIssue)
            assertFalse(ui.submitIssue())
            assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.CONTENT_RECT_INVALID.wireId))
            assertTrue(ui.uiState.issueViews.isEmpty())

            // Re-entering the region under the new binding clears the void marker.
            ui.updateRegion(0.4f, 0.48f, 0.6f, 0.52f)
            assertTrue(ui.uiState.canSubmitIssue)
            assertTrue(ui.submitIssue())
            assertEquals(1, ui.uiState.issueViews.size)
        }
    }

    @Test
    fun rebindVoidsARegionEditEnteredOnATimeOnlyOpinion() {
        val ui = timeOnlyController()
        assertTrue(ui.startEditIssue("issue-1"))
        ui.setUseRegion(true)
        ui.updateRegion(0.2f, 0.2f, 0.6f, 0.6f)
        ui.updateDraftText("时间意见加区域")
        assertTrue(ui.uiState.canSubmitIssue)

        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        assertFalse(ui.uiState.canSubmitIssue)
        assertFalse(ui.submitIssue())
        assertTrue(ui.uiState.notice!!.message.contains(IssueInputError.CONTENT_RECT_INVALID.wireId))
        val untouched = ui.uiState.issueViews.single().issue
        assertNull(untouched.spatial)
        assertEquals(777L, untouched.timeMs)
        assertEquals(1, untouched.revision)
    }

    @Test
    fun realRebindVoidsPendingCorrectionAndUnchangedBindingKeepsIt() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        ui.setUseRegion(true)
        ui.updateRegion(-0.2f, 0.1f, 0.5f, 0.8f)
        ui.updateDraftText("越界区域")
        assertFalse(ui.submitIssue())
        val pending = ui.uiState.pendingCorrection
        assertNotNull(pending)
        assertEquals(SpatialTarget.Region(0f, 0.1f, 0.5f, 0.8f), pending!!.suggestedSpatial)

        // Same-size rebind: the binding is identical, so nothing may be dropped.
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        assertEquals(pending, ui.uiState.pendingCorrection)
        assertEquals("越界区域", ui.uiState.draftText)
        assertTrue(ui.uiState.canSubmitIssue)

        // A real rebind voids the suggestion: it was computed for the previous viewport.
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        assertNull(ui.uiState.pendingCorrection)
        assertFalse(ui.applyPendingCorrection())
    }

    @Test
    fun rejectedRebindKeepsNewDraftAndPendingCorrection() {
        val ui = controller(ReviewFixtures.workspaceWithTwoVersions())
        assertTrue(ui.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1))
        assertTrue(ui.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        ui.setUseRegion(true)
        ui.updateRegion(-0.2f, 0.1f, 0.5f, 0.8f)
        ui.updateDraftText("保留草稿")
        assertFalse(ui.submitIssue())
        val pending = ui.uiState.pendingCorrection
        assertNotNull(pending)

        for (other in listOf(ReviewFixtures.VERSION_V2, "missing@v9", "${ReviewFixtures.VERSION_V1}\u200B")) {
            assertTrue(ui.setContentRect(other, 720, 1280) is ContentRectResult.Rejected)
            assertEquals("保留草稿", ui.uiState.draftText)
            assertEquals(SpatialTarget.Region(-0.2f, 0.1f, 0.5f, 0.8f), ui.uiState.draftRegion)
            assertEquals(pending, ui.uiState.pendingCorrection)
            assertTrue(ui.uiState.canSubmitIssue)
        }
        assertTrue(ui.applyPendingCorrection())
        assertTrue(ui.submitIssue())
        assertEquals(1, ui.uiState.issueViews.size)
    }

    @Test
    fun rejectedRebindDuringEditKeepsTheEditedEdge() {
        val ui = mixedRegionController()
        val stored = ui.uiState.issueViews.single().issue
        assertTrue(ui.startEditIssue(stored.issueId))
        val baseline = ui.uiState.draftRegion
        ui.updateRegion(baseline.left, baseline.top, 0.55f, baseline.bottom)
        ui.updateDraftText("编辑中")
        for (other in listOf(ReviewFixtures.VERSION_V2, "missing@v9", "${ReviewFixtures.VERSION_V1}\u200B")) {
            assertTrue(ui.setContentRect(other, 720, 1280) is ContentRectResult.Rejected)
            assertEquals(stored.issueId, ui.uiState.editingIssueId)
            assertEquals(0.55f, ui.uiState.draftRegion.right, 0f)
            assertTrue(ui.uiState.canSubmitIssue)
        }
        assertTrue(ui.submitIssue())
        val edited = ui.uiState.issueViews.single().issue
        assertEquals(2, edited.revision)
        assertTrue((edited.spatial as SpatialTarget.Region).right != (stored.spatial as SpatialTarget.Region).right)
    }

    @Test
    fun illegalActiveIdentifiersKeepEveryNewWriteButtonDisabled() {
        val paddedUi = controller(legacyWorkspace(listOf(" v ", "work-legacy@v2"), " v "))
        paddedUi.updateDecisionConfirmation(true)
        paddedUi.toggleIssueChecked("issue-legacy")
        paddedUi.updateRoundId("round-1")
        assertFalse(paddedUi.uiState.activeVersionValid)
        assertTrue(paddedUi.uiState.activeWorkValid)
        assertFalse(paddedUi.uiState.canApprove)
        assertFalse(paddedUi.uiState.canSubmitChangeRequest)
        assertTrue(paddedUi.uiState.attachCandidates.isEmpty())

        val workId = "w\u200B"
        val versionId = "work-legacy@v1"
        val work = WorkRecord(
            workId = workId,
            title = "旧快照作品",
            versions = listOf(
                ReviewFixtures.localVersion(workId = workId, versionId = versionId, versionNumber = 1),
                ReviewFixtures.localVersion(workId = workId, versionId = "work-legacy@v2", versionNumber = 2),
            ),
        )
        val issue = ReviewIssue(
            issueId = "issue-legacy",
            versionId = versionId,
            timeMs = 100L,
            spatial = null,
            text = "旧意见",
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
            revision = 1,
        )
        val workspace = ReviewWorkspace.fromJson(
            ReviewStateCodec.encode(
                ReviewState(
                    works = listOf(work),
                    selectedWorkId = workId,
                    selectedVersionId = versionId,
                    viewedVersionIds = listOf(versionId),
                    issues = listOf(issue),
                    nextIssueSeq = 2,
                ),
            ),
        )
        assertNotNull("legacy workId snapshot must decode", workspace)
        val ui = controller(workspace!!)
        ui.updateDecisionConfirmation(true)
        ui.toggleIssueChecked("issue-legacy")
        ui.updateRoundId("round-1")
        assertTrue(ui.uiState.activeVersionValid)
        assertFalse(ui.uiState.activeWorkValid)
        assertFalse(ui.uiState.canApprove)
        assertFalse(ui.uiState.canSubmitChangeRequest)
        assertTrue(ui.uiState.attachCandidates.isEmpty())
        assertFalse(ui.submitChangeRequest())
        assertTrue(ui.uiState.notice!!.message.contains(ChangeRequestError.VERSION_ID_INVALID.wireId))
        assertTrue(ui.uiState.changeRequests.isEmpty())
    }
}
