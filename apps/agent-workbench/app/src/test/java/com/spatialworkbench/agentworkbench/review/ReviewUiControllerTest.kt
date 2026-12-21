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
            ui.setUseRegion(true)
            ui.updateRegion(-0.2f, 0.1f, 0.5f, 0.8f)
            ui.updateDraftText("区域问题")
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
}
