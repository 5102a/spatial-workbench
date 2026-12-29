package com.spatialworkbench.agentworkbench.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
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
    fun legacyIllegalWorkIdCannotMintANewChangeRequest() {
        val workId = "w\u200B"
        val versionId = "work-legacy@v1"
        val work = WorkRecord(
            workId = workId,
            title = "旧快照作品",
            versions = listOf(ReviewFixtures.localVersion(workId = workId, versionId = versionId, versionNumber = 1)),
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
        val before = workspace!!.exportState()
        val rejected = workspace.submitChangeRequest("round-1", listOf("issue-legacy"))
        assertTrue(rejected is ChangeRequestSubmitResult.Rejected)
        assertEquals(ChangeRequestError.VERSION_ID_INVALID, (rejected as ChangeRequestSubmitResult.Rejected).error)
        assertEquals(before, workspace.exportState())
        assertTrue(workspace.changeRequests().isEmpty())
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

    @Test
    fun changingTargetDurationNeverSilentlyRemapsTimePoints() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 55_000L })
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)

        val projected = workspace.projectTimePoint(1_500L, ReviewFixtures.VERSION_V2)
        assertTrue(projected is TimeProjectionResult.Rejected)
        val warning = (projected as TimeProjectionResult.Rejected).detail
        assertTrue(warning.contains("4000"))
        assertTrue(warning.contains("5000"))
        assertTrue(warning.contains("不能直接对齐"))

        val negative = workspace.projectTimePoint(-1L, ReviewFixtures.VERSION_V2)
        assertTrue(negative is TimeProjectionResult.Rejected)
        val outOfSource = workspace.projectTimePoint(4_500L, ReviewFixtures.VERSION_V2)
        assertTrue(outOfSource is TimeProjectionResult.Rejected)
        val unknownTarget = workspace.projectTimePoint(1_000L, "missing@v1")
        assertTrue(unknownTarget is TimeProjectionResult.Rejected)

        val equalDurationWorkspace = ReviewWorkspace()
        val v1 = ReviewFixtures.localVersion(
            workId = "work-equal",
            versionId = "work-equal@v1",
            versionNumber = 1,
            durationMs = 4_000L,
        )
        val v2 = ReviewFixtures.localVersion(
            workId = "work-equal",
            versionId = "work-equal@v2",
            versionNumber = 2,
            durationMs = 4_000L,
            previousVersionId = "work-equal@v1",
        )
        assertTrue(
            equalDurationWorkspace.registerWork(WorkRecord("work-equal", "等长两版", listOf(v1, v2))) is
                WorkRegistrationResult.Accepted,
        )
        val noSelection = equalDurationWorkspace.projectTimePoint(1_000L, "work-equal@v2")
        assertTrue(noSelection is TimeProjectionResult.Rejected)
        assertTrue(equalDurationWorkspace.openVersion("work-equal", "work-equal@v1") is ReviewOpenResult.Opened)
        val exact = equalDurationWorkspace.projectTimePoint(1_500L, "work-equal@v2")
        assertTrue(exact is TimeProjectionResult.Projected)
        exact as TimeProjectionResult.Projected
        assertEquals(1_500L, exact.timeMs)
        assertTrue(exact.exact)
        val beyondEqual = equalDurationWorkspace.projectTimePoint(4_001L, "work-equal@v2")
        assertTrue(beyondEqual is TimeProjectionResult.Rejected)

        // Cross-work projection is rejected even when durations match.
        val otherWork = WorkRecord(
            workId = "work-other",
            title = "其他作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-other",
                    versionId = "work-other@v1",
                    versionNumber = 1,
                    durationMs = 4_000L,
                ),
            ),
        )
        assertTrue(equalDurationWorkspace.registerWork(otherWork) is WorkRegistrationResult.Accepted)
        val crossWork = equalDurationWorkspace.projectTimePoint(1_000L, "work-other@v1")
        assertTrue(crossWork is TimeProjectionResult.Rejected)
    }

    @Test
    fun attachingSameTargetTwiceIsIdempotentAndDoesNotRedispatch() {
        val dispatch = CountingDispatchPort()
        val workspace = workspaceWithIssues(dispatch) { 56_000L }
        val submitted = workspace.submitChangeRequest("round-1", listOf("issue-1"))
        assertTrue(submitted is ChangeRequestSubmitResult.Accepted)
        val request = (submitted as ChangeRequestSubmitResult.Accepted).request

        val first = workspace.attachTargetVersion(request.requestId, ReviewFixtures.VERSION_V2)
        assertTrue(first is ChangeRequestAttachResult.Attached)
        val firstRequest = (first as ChangeRequestAttachResult.Attached).request
        val second = workspace.attachTargetVersion(request.requestId, ReviewFixtures.VERSION_V2)
        assertTrue(second is ChangeRequestAttachResult.Attached)
        val secondRequest = (second as ChangeRequestAttachResult.Attached).request
        assertEquals(firstRequest.requestId, secondRequest.requestId)
        assertEquals(firstRequest.targetVersionId, secondRequest.targetVersionId)
        assertEquals(firstRequest.comparison?.digest, secondRequest.comparison?.digest)
        assertEquals(1, dispatch.calls)
        assertEquals(1, workspace.changeRequests().size)
    }

    @Test
    fun changeRequestKeysCannotCollideAcrossSeparatorCharacters() {
        val dispatch = CountingDispatchPort()
        val workspace = ReviewWorkspace(clock = { 57_000L }, remoteDispatch = dispatch)
        val v1 = ReviewFixtures.localVersion(workId = "work-pipe", versionId = "v", versionNumber = 1)
        val v2 = ReviewFixtures.localVersion(workId = "work-pipe", versionId = "v|r", versionNumber = 2)
        assertTrue(
            workspace.registerWork(WorkRecord("work-pipe", "分隔符碰撞", listOf(v1, v2))) is
                WorkRegistrationResult.Accepted,
        )
        val cursor = PauseCursor("v", 0L, isPaused = true)

        // ("v", "r|x") and ("v|r", "x") both joined to "work-pipe|v|r|x" under the raw separator.
        assertTrue(workspace.openVersion("work-pipe", "v") is ReviewOpenResult.Opened)
        val firstIssue = workspace.submitIssue(IssueDraft("v", 0L, null, "一"), cursor)
        assertTrue(firstIssue is IssueSubmitResult.Accepted)
        val first = workspace.submitChangeRequest("r|x", listOf("issue-1"))
        assertTrue(first is ChangeRequestSubmitResult.Accepted && !first.reused)
        val firstRequest = (first as ChangeRequestSubmitResult.Accepted).request
        assertEquals("9:work-pipe|1:v|3:r|x", firstRequest.idempotencyKey)
        assertEquals(ReviewIds.changeRequestId(firstRequest.idempotencyKey), firstRequest.requestId)

        // Replaying the same triple is still idempotent.
        val replay = workspace.submitChangeRequest(" r|x ", listOf("issue-1"))
        assertTrue(replay is ChangeRequestSubmitResult.Accepted && replay.reused)
        assertEquals(firstRequest, (replay as ChangeRequestSubmitResult.Accepted).request)

        assertTrue(workspace.openVersion("work-pipe", "v|r") is ReviewOpenResult.Opened)
        val secondIssue = workspace.submitIssue(
            IssueDraft("v|r", 0L, null, "二"),
            PauseCursor("v|r", 0L, isPaused = true),
        )
        assertTrue(secondIssue is IssueSubmitResult.Accepted)
        val second = workspace.submitChangeRequest("x", listOf("issue-2"))
        assertTrue(second is ChangeRequestSubmitResult.Accepted && !second.reused)
        val secondRequest = (second as ChangeRequestSubmitResult.Accepted).request
        assertNotEquals(firstRequest.idempotencyKey, secondRequest.idempotencyKey)
        assertNotEquals(firstRequest.requestId, secondRequest.requestId)
        assertEquals(2, dispatch.calls)
        assertEquals(2, workspace.changeRequests().size)

        // The persisted pair stays valid and distinct after a cold reload.
        val reloaded = ReviewWorkspace.fromJson(workspace.toJson(), remoteDispatch = dispatch)
        assertNotNull(reloaded)
        assertEquals(2, reloaded!!.changeRequests().map { it.requestId }.toSet().size)
        assertEquals(workspace.exportState(), reloaded.exportState())
    }

    @Test
    fun attachTargetVersionClearsViewportBindingAndRequiresRebinding() {
        val dispatch = CountingDispatchPort()
        val workspace = workspaceWithIssues(dispatch) { 43_000L }
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        assertNotNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        // Pure read-only comparison never touches the viewport binding.
        val compared = workspace.compareVersions(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2)
        assertTrue(compared is VersionComparisonResult.Compared)
        assertNotNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        val submitted = workspace.submitChangeRequest("round-1", listOf("issue-1"))
        assertTrue(submitted is ChangeRequestSubmitResult.Accepted)
        val requestId = (submitted as ChangeRequestSubmitResult.Accepted).request.requestId
        val attached = workspace.attachTargetVersion(requestId, ReviewFixtures.VERSION_V2)
        assertTrue(attached is ChangeRequestAttachResult.Attached)
        assertEquals(ChangeRequestStatus.READY_FOR_COMPARISON, (attached as ChangeRequestAttachResult.Attached).request.status)
        assertNull(
            "entering comparison layout must drop the source viewport binding",
            workspace.contentRectFor(ReviewFixtures.VERSION_V1),
        )

        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val blockedSubmit = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.5f),
                text = "对比态未重绑提交",
            ),
            paused,
        )
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (blockedSubmit as IssueSubmitResult.Rejected).error,
        )
        val blockedUpdate = workspace.updateIssue(
            "issue-1",
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                timeMs = 1_000L,
                spatial = SpatialTarget.Region(0.1f, 0.1f, 0.4f, 0.4f),
                text = "对比态未重绑更新",
            ),
            paused,
        )
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (blockedUpdate as IssueSubmitResult.Rejected).error,
        )

        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val accepted = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.5f),
                text = "对比态重绑后提交",
            ),
            paused,
        )
        assertTrue(accepted is IssueSubmitResult.Accepted)
        assertEquals(SpatialTarget.Point(0.5f, 0.5f), (accepted as IssueSubmitResult.Accepted).issue.spatial)
    }

    @Test
    fun changeRequestKeyStaysInjectiveForEverySeparatorPlacement() {
        val triples = buildList {
            for (work in listOf("w", "w|", "1:w")) {
                for (version in listOf("v", "v|r", "")) {
                    for (round in listOf("r", "s|t", "|")) {
                        add(Triple(work, version, round))
                    }
                }
            }
        }
        val keys = triples.map { (work, version, round) -> ReviewIds.changeRequestKey(work, version, round) }
        assertEquals(triples.size, keys.toSet().size)
        // Triples free of separators keep the v1 persisted shape.
        assertEquals("work-demo|work-demo@v1|round-1", ReviewIds.changeRequestKey("work-demo", "work-demo@v1", "round-1"))
    }

    @Test
    fun legacyV1KeyCollisionDoesNotReuseCrossWorkRequestAndGetsVersionedKey() {
        val legacyWorkId = "1:A"
        val legacyVersionId = "1:B"
        val legacyRoundId = "3:C|D"
        val legacyKey = "1:A|1:B|3:C|D"
        // Zero-tamper legacy v1 state as main 9b2567eb persisted it (ReviewStateCodec unchanged).
        val legacyIssue = ReviewIssue(
            issueId = "issue-1",
            versionId = legacyVersionId,
            timeMs = 100L,
            spatial = null,
            text = "旧作品意见",
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
            revision = 1,
        )
        val legacyRequest = ChangeRequest(
            requestId = ReviewIds.changeRequestId(legacyKey),
            workId = legacyWorkId,
            sourceVersionId = legacyVersionId,
            roundId = legacyRoundId,
            idempotencyKey = legacyKey,
            issueIds = listOf("issue-1"),
            status = ChangeRequestStatus.WAITING_FOR_NEW_VERSION,
            createdAtMs = 2_000L,
        )
        val legacyWorks = listOf(
            WorkRecord(
                workId = legacyWorkId,
                title = "旧作品",
                versions = listOf(
                    ReviewFixtures.localVersion(
                        workId = legacyWorkId,
                        versionId = legacyVersionId,
                        versionNumber = 1,
                    ),
                ),
            ),
            WorkRecord(
                workId = "A",
                title = "无关新作品",
                versions = listOf(
                    ReviewFixtures.localVersion(workId = "A", versionId = "B", versionNumber = 1),
                ),
            ),
        )
        val legacyJson = ReviewStateCodec.encode(
            ReviewState(
                works = legacyWorks,
                selectedWorkId = legacyWorkId,
                selectedVersionId = legacyVersionId,
                viewedVersionIds = listOf(legacyVersionId),
                issues = listOf(legacyIssue),
                changeRequests = listOf(legacyRequest),
                nextIssueSeq = 2,
            ),
        )
        assertTrue(legacyJson.contains("\"idempotencyKey\":\"$legacyKey\""))
        val reloaded = ReviewWorkspace.fromJson(legacyJson, clock = { 60_000L })
        assertNotNull(reloaded)
        reloaded!!
        assertEquals(1, reloaded.changeRequests().size)

        // Unrelated work "A" / version "B" / round "C|D" computes the same base key as the legacy
        // request's triple ("1:A", "1:B", "3:C|D") and must never be treated as a replay.
        assertTrue(reloaded.openVersion("A", "B") is ReviewOpenResult.Opened)
        val submittedIssue = reloaded.submitIssue(
            IssueDraft("B", 200L, null, "新作品意见"),
            PauseCursor("B", 200L, isPaused = true),
        )
        assertTrue(submittedIssue is IssueSubmitResult.Accepted)
        val newIssueId = (submittedIssue as IssueSubmitResult.Accepted).issue.issueId
        // The new work's length-prefixed key "1:A|1:B|3:C|D" equals the legacy raw separator key.
        assertEquals(legacyKey, ReviewIds.changeRequestKey("A", "B", "C|D"))

        val fresh = reloaded.submitChangeRequest("C|D", listOf(newIssueId))
        assertTrue(fresh is ChangeRequestSubmitResult.Accepted)
        fresh as ChangeRequestSubmitResult.Accepted
        assertFalse(fresh.reused)
        assertEquals("A", fresh.request.workId)
        assertEquals("B", fresh.request.sourceVersionId)
        assertEquals("C|D", fresh.request.roundId)
        assertNotEquals(legacyKey, fresh.request.idempotencyKey)
        assertTrue(fresh.request.idempotencyKey.startsWith("v2:"))
        assertNotEquals(legacyRequest.requestId, fresh.request.requestId)
        assertEquals(2, reloaded.changeRequests().size)

        val replay = reloaded.submitChangeRequest(" C|D ", listOf(newIssueId))
        assertTrue(replay is ChangeRequestSubmitResult.Accepted && replay.reused)
        assertEquals(fresh.request, (replay as ChangeRequestSubmitResult.Accepted).request)
        assertEquals(2, reloaded.changeRequests().size)

        // The legacy request stays intact and the collision-free pair survives a cold reload.
        assertEquals(legacyRequest, reloaded.changeRequest(legacyRequest.requestId))
        val roundTrip = ReviewWorkspace.fromJson(reloaded.toJson())
        assertEquals(reloaded.exportState(), roundTrip?.exportState())
        assertEquals(2, roundTrip?.changeRequests()?.size)
    }
}
