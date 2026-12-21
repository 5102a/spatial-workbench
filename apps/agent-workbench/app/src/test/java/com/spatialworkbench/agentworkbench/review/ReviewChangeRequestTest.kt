package com.spatialworkbench.agentworkbench.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewChangeRequestTest {
    private fun workspaceWithIssues(
        dispatch: CountingDispatchPort,
        clock: () -> Long,
    ): ReviewWorkspace {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = clock, dispatch = dispatch)
        ReviewFixtures.openV1(workspace)
        val first = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 1_000L, null, "问题一"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(first is IssueSubmitResult.Accepted)
        val second = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 2_000L, null, "问题二"),
            PauseCursor(ReviewFixtures.VERSION_V1, 2_000L, isPaused = true),
        )
        assertTrue(second is IssueSubmitResult.Accepted)
        return workspace
    }

    @Test
    fun sameRoundCreatesSingleRequestAndNeverDuplicatesDispatch() {
        val dispatch = CountingDispatchPort()
        val workspace = workspaceWithIssues(dispatch) { 30_000L }
        val first = workspace.submitChangeRequest("round-1", listOf("issue-1", "issue-2"))
        assertTrue(first is ChangeRequestSubmitResult.Accepted)
        first as ChangeRequestSubmitResult.Accepted
        assertFalse(first.reused)
        val request = first.request
        assertEquals("work-demo|work-demo@v1|round-1", request.idempotencyKey)
        assertEquals(ReviewIds.changeRequestId(request.idempotencyKey), request.requestId)
        assertEquals(ChangeRequestStatus.WAITING_FOR_NEW_VERSION, request.status)
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, request.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, request.remoteReceiptStatus)
        assertNull(request.targetVersionId)
        assertNull(request.comparison)
        assertEquals(listOf("issue-1", "issue-2"), request.issueIds)
        assertEquals(30_000L, request.createdAtMs)
        assertEquals(1, dispatch.calls)
        assertEquals(1, workspace.changeRequests().size)

        val repeat = workspace.submitChangeRequest("round-1", listOf("issue-1", "issue-2"))
        assertTrue(repeat is ChangeRequestSubmitResult.Accepted)
        repeat as ChangeRequestSubmitResult.Accepted
        assertTrue(repeat.reused)
        assertEquals(request.requestId, repeat.request.requestId)
        assertEquals(1, dispatch.calls)
        assertEquals(1, workspace.changeRequests().size)

        val repeatDifferentIssues = workspace.submitChangeRequest("round-1", listOf("issue-2"))
        assertTrue(repeatDifferentIssues is ChangeRequestSubmitResult.Accepted)
        repeatDifferentIssues as ChangeRequestSubmitResult.Accepted
        assertTrue(repeatDifferentIssues.reused)
        assertEquals(request.requestId, repeatDifferentIssues.request.requestId)
        assertEquals(listOf("issue-1", "issue-2"), repeatDifferentIssues.request.issueIds)
        assertEquals(1, dispatch.calls)
        assertEquals(1, workspace.changeRequests().size)

        val secondRound = workspace.submitChangeRequest("round-2", listOf("issue-1"))
        assertTrue(secondRound is ChangeRequestSubmitResult.Accepted)
        secondRound as ChangeRequestSubmitResult.Accepted
        assertFalse(secondRound.reused)
        assertTrue(secondRound.request.requestId != request.requestId)
        assertEquals(2, dispatch.calls)
        assertEquals(2, workspace.changeRequests().size)

        val invalidRound = workspace.submitChangeRequest("   ", listOf("issue-1"))
        assertTrue(invalidRound is ChangeRequestSubmitResult.Rejected)
        assertEquals(
            ChangeRequestError.ROUND_ID_REQUIRED,
            (invalidRound as ChangeRequestSubmitResult.Rejected).error,
        )

        val noIssues = workspace.submitChangeRequest("round-3", emptyList())
        assertTrue(noIssues is ChangeRequestSubmitResult.Rejected)
        assertEquals(
            ChangeRequestError.ISSUES_REQUIRED,
            (noIssues as ChangeRequestSubmitResult.Rejected).error,
        )

        val duplicateIssues = workspace.submitChangeRequest("round-3", listOf("issue-1", "issue-1"))
        assertTrue(duplicateIssues is ChangeRequestSubmitResult.Rejected)
        assertEquals(
            ChangeRequestError.DUPLICATE_ISSUE_IDS,
            (duplicateIssues as ChangeRequestSubmitResult.Rejected).error,
        )

        val unknownIssue = workspace.submitChangeRequest("round-3", listOf("issue-1", "missing"))
        assertTrue(unknownIssue is ChangeRequestSubmitResult.Rejected)
        assertEquals(
            ChangeRequestError.UNKNOWN_ISSUE,
            (unknownIssue as ChangeRequestSubmitResult.Rejected).error,
        )

        val switched = workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(switched is ReviewSelectionResult.Selected)
        val v2Issue = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V2, 500L, null, "v2 问题"),
            PauseCursor(ReviewFixtures.VERSION_V2, 500L, isPaused = true),
        )
        assertTrue(v2Issue is IssueSubmitResult.Accepted)
        val v2IssueId = (v2Issue as IssueSubmitResult.Accepted).issue.issueId
        assertTrue(
            workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is
                ReviewSelectionResult.Selected,
        )
        val mismatch = workspace.submitChangeRequest("round-3", listOf(v2IssueId))
        assertTrue(mismatch is ChangeRequestSubmitResult.Rejected)
        assertEquals(
            ChangeRequestError.ISSUE_VERSION_MISMATCH,
            (mismatch as ChangeRequestSubmitResult.Rejected).error,
        )
        assertEquals(2, dispatch.calls)
        assertEquals(2, workspace.changeRequests().size)

        val isolatedDispatch = CountingDispatchPort()
        val noSelection = ReviewWorkspace(remoteDispatch = isolatedDispatch)
        val noSelected = noSelection.submitChangeRequest("round-1", listOf("issue-1"))
        assertTrue(noSelected is ChangeRequestSubmitResult.Rejected)
        assertEquals(
            ChangeRequestError.NO_SELECTED_VERSION,
            (noSelected as ChangeRequestSubmitResult.Rejected).error,
        )
        assertEquals(0, isolatedDispatch.calls)
    }

    @Test
    fun attachTargetVersionComparesVersionsAndPreservesOldVersion() {
        val dispatch = CountingDispatchPort()
        val workspace = workspaceWithIssues(dispatch) { 40_000L }
        val submitted = workspace.submitChangeRequest("round-1", listOf("issue-1"))
        assertTrue(submitted is ChangeRequestSubmitResult.Accepted)
        val request = (submitted as ChangeRequestSubmitResult.Accepted).request

        val attached = workspace.attachTargetVersion(request.requestId, ReviewFixtures.VERSION_V2)
        assertTrue(attached is ChangeRequestAttachResult.Attached)
        attached as ChangeRequestAttachResult.Attached
        assertEquals(ChangeRequestStatus.READY_FOR_COMPARISON, attached.request.status)
        assertEquals(ReviewFixtures.VERSION_V2, attached.request.targetVersionId)
        val comparison = attached.request.comparison
        assertTrue(comparison != null)
        comparison!!
        assertEquals(ReviewFixtures.VERSION_V1, comparison.beforeVersionId)
        assertEquals(ReviewFixtures.VERSION_V2, comparison.afterVersionId)
        assertEquals(4_000L, comparison.durationBeforeMs)
        assertEquals(5_000L, comparison.durationAfterMs)
        assertEquals(1_000L, comparison.durationDeltaMs)
        assertEquals(TimeAlignment.UNAVAILABLE_DURATION_CHANGED, comparison.timeAlignment)
        assertTrue(comparison.alignmentNotice?.contains("4000") == true)
        assertTrue(comparison.alignmentNotice?.contains("5000") == true)
        assertEquals(4, comparison.sampleCount)
        assertEquals(listOf(1, 3), comparison.changedSampleIndices)
        assertEquals(2, comparison.unchangedSampleCount)
        assertFalse(comparison.widthChanged)
        assertFalse(comparison.heightChanged)
        assertFalse(comparison.frameCountChanged)
        assertTrue(comparison.hasDifferences)
        assertEquals(64, comparison.digest.length)
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, attached.request.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, attached.request.remoteReceiptStatus)
        assertEquals(1, dispatch.calls)
        assertEquals(1, workspace.changeRequests().size)

        val sourceAfter = workspace.version(ReviewFixtures.VERSION_V1)
        assertEquals(4_000L, sourceAfter?.durationMs)
        assertEquals(
            "synthetic://kr18/work-demo/work-demo@v1.mp4",
            sourceAfter?.sourceRef,
        )
        val targetAfter = workspace.version(ReviewFixtures.VERSION_V2)
        assertEquals(ReviewFixtures.VERSION_V1, targetAfter?.previousVersionId)
        assertEquals(2, workspace.listVersions(ReviewFixtures.WORK_ID).size)

        val direct = workspace.compareVersions(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2)
        assertTrue(direct is VersionComparisonResult.Compared)
        assertEquals(comparison, (direct as VersionComparisonResult.Compared).comparison)
        val again = workspace.compareVersions(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2)
        assertTrue(again is VersionComparisonResult.Compared)
        assertEquals(comparison.digest, (again as VersionComparisonResult.Compared).comparison.digest)

        val same = workspace.attachTargetVersion(request.requestId, ReviewFixtures.VERSION_V1)
        assertTrue(same is ChangeRequestAttachResult.Rejected)
        assertEquals(
            ChangeRequestError.TARGET_VERSION_SAME_AS_SOURCE,
            (same as ChangeRequestAttachResult.Rejected).error,
        )
        val unknownRequest = workspace.attachTargetVersion("cr-missing", ReviewFixtures.VERSION_V2)
        assertTrue(unknownRequest is ChangeRequestAttachResult.Rejected)
        assertEquals(
            ChangeRequestError.REQUEST_NOT_FOUND,
            (unknownRequest as ChangeRequestAttachResult.Rejected).error,
        )
        val unknownTarget = workspace.attachTargetVersion(request.requestId, "work-demo@missing")
        assertTrue(unknownTarget is ChangeRequestAttachResult.Rejected)
        assertEquals(
            ChangeRequestError.TARGET_VERSION_NOT_FOUND,
            (unknownTarget as ChangeRequestAttachResult.Rejected).error,
        )

        val otherWork = WorkRecord(
            workId = "work-other",
            title = "另一作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-other",
                    versionId = "work-other@v1",
                    versionNumber = 1,
                ),
            ),
        )
        assertTrue(workspace.registerWork(otherWork) is WorkRegistrationResult.Accepted)
        val wrongWork = workspace.attachTargetVersion(request.requestId, "work-other@v1")
        assertTrue(wrongWork is ChangeRequestAttachResult.Rejected)
        assertEquals(
            ChangeRequestError.TARGET_VERSION_WRONG_WORK,
            (wrongWork as ChangeRequestAttachResult.Rejected).error,
        )

        val crossWorkCompare = workspace.compareVersions(ReviewFixtures.VERSION_V1, "work-other@v1")
        assertTrue(crossWorkCompare is VersionComparisonResult.Rejected)
        val sameCompare = workspace.compareVersions(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V1)
        assertTrue(sameCompare is VersionComparisonResult.Rejected)
        val missingCompare = workspace.compareVersions("missing", ReviewFixtures.VERSION_V1)
        assertTrue(missingCompare is VersionComparisonResult.Rejected)

        val missingWorkspace = ReviewWorkspace(clock = { 41_000L })
        val missingWork = WorkRecord(
            workId = "work-missing",
            title = "含缺失版本的作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-missing",
                    versionId = "work-missing@v1",
                    versionNumber = 1,
                ),
                ReviewFixtures.localVersion(
                    workId = "work-missing",
                    versionId = "work-missing@v2",
                    versionNumber = 2,
                    availability = VersionAvailability.MISSING,
                ),
            ),
        )
        assertTrue(missingWorkspace.registerWork(missingWork) is WorkRegistrationResult.Accepted)
        assertTrue(missingWorkspace.openVersion("work-missing", "work-missing@v1") is ReviewOpenResult.Opened)
        val missingIssue = missingWorkspace.submitIssue(
            IssueDraft("work-missing@v1", 100L, null, "源问题"),
            PauseCursor("work-missing@v1", 100L, isPaused = true),
        )
        assertTrue(missingIssue is IssueSubmitResult.Accepted)
        val missingRequest = missingWorkspace.submitChangeRequest("round-1", listOf("issue-1"))
        assertTrue(missingRequest is ChangeRequestSubmitResult.Accepted)
        val unavailableTarget = missingWorkspace.attachTargetVersion(
            (missingRequest as ChangeRequestSubmitResult.Accepted).request.requestId,
            "work-missing@v2",
        )
        assertTrue(unavailableTarget is ChangeRequestAttachResult.Rejected)
        assertEquals(
            ChangeRequestError.TARGET_VERSION_UNAVAILABLE,
            (unavailableTarget as ChangeRequestAttachResult.Rejected).error,
        )

        val json = workspace.toJson()
        val reloaded = ReviewWorkspace.fromJson(json)
        assertEquals(workspace.exportState(), reloaded?.exportState())
        val reloadedRequest = reloaded?.changeRequest(request.requestId)
        assertEquals(ChangeRequestStatus.READY_FOR_COMPARISON, reloadedRequest?.status)
        assertEquals(comparison, reloadedRequest?.comparison)
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, reloadedRequest?.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, reloadedRequest?.remoteReceiptStatus)
    }

    @Test
    fun sameDurationComparisonAlignsTimePointsAndDetectsChanges() {
        val workspace = ReviewWorkspace()
        val workId = "cmp"
        val v1 = ReviewFixtures.localVersion(
            workId = workId,
            versionId = "cmp@v1",
            versionNumber = 1,
            durationMs = 4_000L,
            frameDigests = ReviewFixtures.digests("cmp-v1"),
        )
        val identical = ReviewFixtures.localVersion(
            workId = workId,
            versionId = "cmp@v2",
            versionNumber = 2,
            durationMs = 4_000L,
            frameDigests = ReviewFixtures.digests("cmp-v1"),
        )
        val changedDigests = ReviewFixtures.digests("cmp-v1").toMutableList().also {
            it[0] = ReviewDigest.sha256Hex("changed-0")
        }
        val changed = ReviewFixtures.localVersion(
            workId = workId,
            versionId = "cmp@v3",
            versionNumber = 3,
            durationMs = 4_000L,
            width = 1_920,
            frameDigests = changedDigests,
        )
        val emptySamples = ReviewFixtures.localVersion(
            workId = workId,
            versionId = "cmp@v4",
            versionNumber = 4,
            durationMs = 4_000L,
            frameDigests = emptyList(),
        )
        val emptySamplesChanged = ReviewFixtures.localVersion(
            workId = workId,
            versionId = "cmp@v5",
            versionNumber = 5,
            durationMs = 4_000L,
            height = 1_080,
            frameDigests = emptyList(),
        )
        assertTrue(
            workspace.registerWork(
                WorkRecord(workId, "对照作品", listOf(v1, identical, changed, emptySamples, emptySamplesChanged)),
            ) is WorkRegistrationResult.Accepted,
        )

        val same = workspace.compareVersions("cmp@v1", "cmp@v2")
        assertTrue(same is VersionComparisonResult.Compared)
        val sameComparison = (same as VersionComparisonResult.Compared).comparison
        assertEquals(TimeAlignment.EXACT, sameComparison.timeAlignment)
        assertNull(sameComparison.alignmentNotice)
        assertTrue(sameComparison.changedSampleIndices.isEmpty())
        assertEquals(4, sameComparison.unchangedSampleCount)
        assertFalse(sameComparison.hasDifferences)

        val diff = workspace.compareVersions("cmp@v1", "cmp@v3")
        assertTrue(diff is VersionComparisonResult.Compared)
        val diffComparison = (diff as VersionComparisonResult.Compared).comparison
        assertEquals(TimeAlignment.EXACT, diffComparison.timeAlignment)
        assertNull(diffComparison.alignmentNotice)
        assertEquals(listOf(0), diffComparison.changedSampleIndices)
        assertEquals(3, diffComparison.unchangedSampleCount)
        assertTrue(diffComparison.widthChanged)
        assertFalse(diffComparison.heightChanged)
        assertFalse(diffComparison.frameCountChanged)
        assertTrue(diffComparison.hasDifferences)
        assertTrue(diffComparison.digest != sameComparison.digest)

        val empty = workspace.compareVersions("cmp@v4", "cmp@v5")
        assertTrue(empty is VersionComparisonResult.Compared)
        val emptyComparison = (empty as VersionComparisonResult.Compared).comparison
        assertEquals(0, emptyComparison.sampleCount)
        assertTrue(emptyComparison.changedSampleIndices.isEmpty())
        assertEquals(0, emptyComparison.unchangedSampleCount)
        assertTrue(emptyComparison.heightChanged)
        assertTrue(emptyComparison.hasDifferences)
    }

    @Test
    fun remoteDispatchAndReceiptAreAlwaysReportedUpstreamUnavailable() {
        assertEquals(listOf(RemoteDispatchOutcome.NOT_IMPLEMENTED_UPSTREAM), RemoteDispatchOutcome.entries)
        assertEquals(listOf(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM), RemoteDispatchStatus.entries)
        assertEquals(listOf(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM), RemoteReceiptStatus.entries)

        val dispatch = CountingDispatchPort()
        val workspace = workspaceWithIssues(dispatch) { 50_000L }
        val submitted = workspace.submitChangeRequest("round-1", listOf("issue-1", "issue-2"))
        assertTrue(submitted is ChangeRequestSubmitResult.Accepted)
        val request = (submitted as ChangeRequestSubmitResult.Accepted).request
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, request.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, request.remoteReceiptStatus)
        assertEquals(1, dispatch.calls)

        val attached = workspace.attachTargetVersion(request.requestId, ReviewFixtures.VERSION_V2)
        assertTrue(attached is ChangeRequestAttachResult.Attached)
        val stored = workspace.changeRequest(request.requestId)
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, stored?.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, stored?.remoteReceiptStatus)
        assertEquals(1, dispatch.calls)

        val json = workspace.toJson()
        assertTrue(json.contains("\"remoteDispatchStatus\":\"not_implemented_upstream\""))
        assertTrue(json.contains("\"remoteReceiptStatus\":\"not_available_upstream\""))
        assertFalse(json.contains("\"sent\""))
        assertFalse(json.contains("\"received\""))
        val decoded = ReviewStateCodec.decode(json)
        assertEquals(
            RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM,
            decoded?.changeRequests?.single()?.remoteDispatchStatus,
        )
        assertEquals(
            RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM,
            decoded?.changeRequests?.single()?.remoteReceiptStatus,
        )
        assertEquals(
            RemoteDispatchOutcome.NOT_IMPLEMENTED_UPSTREAM,
            UpstreamUnavailableReviewDispatchPort.requestRevision(request),
        )
    }
}
