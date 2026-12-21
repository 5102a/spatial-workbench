package com.spatialworkbench.agentworkbench.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewIssueLocalizationTest {
    @Test
    fun pausedTimePointAndRegionIssuesBindToSelectedVersion() {
        var now = 5_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        ReviewFixtures.openV1(workspace)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = true)
        val region = SpatialTarget.Region(0.1f, 0.2f, 0.5f, 0.6f)
        val first = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                timeMs = 1_500L,
                spatial = region,
                text = "  字幕遮挡  ",
            ),
            paused,
        )
        assertTrue(first is IssueSubmitResult.Accepted)
        val issue1 = (first as IssueSubmitResult.Accepted).issue
        assertEquals("issue-1", issue1.issueId)
        assertEquals(ReviewFixtures.VERSION_V1, issue1.versionId)
        assertEquals(1_500L, issue1.timeMs)
        assertEquals(region, issue1.spatial)
        assertEquals("字幕遮挡", issue1.text)
        assertEquals(5_000L, issue1.createdAtMs)
        assertEquals(5_000L, issue1.updatedAtMs)
        assertEquals(1, issue1.revision)
        assertTrue(issue1.hasTimePoint)
        assertTrue(issue1.hasSpatial)

        now = 6_000L
        val playing = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = false)
        val second = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.25f, 0.75f),
                text = "人物边缘",
            ),
            playing,
        )
        assertTrue(second is IssueSubmitResult.Accepted)
        val issue2 = (second as IssueSubmitResult.Accepted).issue
        assertEquals("issue-2", issue2.issueId)
        assertNull(issue2.timeMs)
        assertFalse(issue2.hasTimePoint)
        assertEquals(SpatialTarget.Point(0.25f, 0.75f), issue2.spatial)
        assertEquals(2, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
        assertEquals(2, workspace.issuesForSelectedVersion().size)
        assertEquals(3, workspace.state.nextIssueSeq)

        val views = workspace.issueViewsForSelection()
        assertEquals(2, views.size)
        assertTrue(views.all { it.belongsToSelectedVersion })
        assertTrue(views.all { it.versionLabel?.contains(ReviewFixtures.VERSION_V1) == true })
    }

    @Test
    fun ambiguousInputsAreRejectedWithHintsAndNeverBoundSilently() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 7_000L })
        val v1Paused = PauseCursor(ReviewFixtures.VERSION_V1, 100L, isPaused = true)
        val baseDraft = IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "未选版本")

        val noSelection = workspace.submitIssue(baseDraft, v1Paused)
        assertTrue(noSelection is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.VERSION_REQUIRED,
            (noSelection as IssueSubmitResult.Rejected).error,
        )
        assertTrue(workspace.state.issues.isEmpty())

        ReviewFixtures.openV1(workspace)

        val wrongVersion = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V2, 100L, null, "错版本"),
            v1Paused,
        )
        assertTrue(wrongVersion is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.VERSION_NOT_SELECTED,
            (wrongVersion as IssueSubmitResult.Rejected).error,
        )

        val blankVersion = workspace.submitIssue(
            IssueDraft("   ", 100L, null, "空版本"),
            v1Paused,
        )
        assertTrue(blankVersion is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.VERSION_REQUIRED,
            (blankVersion as IssueSubmitResult.Rejected).error,
        )

        val unknownVersion = workspace.submitIssue(
            IssueDraft("missing@v1", 100L, null, "未知版本"),
            v1Paused,
        )
        assertTrue(unknownVersion is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.UNKNOWN_VERSION,
            (unknownVersion as IssueSubmitResult.Rejected).error,
        )

        val cursorMismatch = workspace.submitIssue(
            baseDraft,
            PauseCursor(ReviewFixtures.VERSION_V2, 100L, isPaused = true),
        )
        assertTrue(cursorMismatch is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.CURSOR_VERSION_MISMATCH,
            (cursorMismatch as IssueSubmitResult.Rejected).error,
        )

        val notPaused = workspace.submitIssue(
            baseDraft,
            PauseCursor(ReviewFixtures.VERSION_V1, 100L, isPaused = false),
        )
        assertTrue(notPaused is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.NOT_PAUSED,
            (notPaused as IssueSubmitResult.Rejected).error,
        )

        val negative = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, -1L, null, "负时间"),
            v1Paused,
        )
        assertTrue(negative is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.NEGATIVE_TIME,
            (negative as IssueSubmitResult.Rejected).error,
        )

        val outOfRange = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 4_500L, null, "越界时间"),
            PauseCursor(ReviewFixtures.VERSION_V1, 4_500L, isPaused = true),
        )
        assertTrue(outOfRange is IssueSubmitResult.Rejected)
        outOfRange as IssueSubmitResult.Rejected
        assertEquals(IssueInputError.TIME_OUT_OF_RANGE, outOfRange.error)
        assertEquals(4_000L, outOfRange.suggestedTimeMs)

        val noLocation = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, null, null, "无定位"),
            v1Paused,
        )
        assertTrue(noLocation is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.LOCATION_REQUIRED,
            (noLocation as IssueSubmitResult.Rejected).error,
        )

        val emptyText = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "   "),
            v1Paused,
        )
        assertTrue(emptyText is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.EMPTY_TEXT,
            (emptyText as IssueSubmitResult.Rejected).error,
        )

        val badPoint = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, null, SpatialTarget.Point(1.2f, -0.1f), "越界点"),
            v1Paused,
        )
        assertTrue(badPoint is IssueSubmitResult.Rejected)
        badPoint as IssueSubmitResult.Rejected
        assertEquals(IssueInputError.POINT_OUT_OF_BOUNDS, badPoint.error)
        assertEquals(SpatialTarget.Point(1f, 0f), badPoint.suggestedSpatial)

        val badRegion = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                null,
                SpatialTarget.Region(-0.1f, 0.1f, 0.5f, 0.6f),
                "越界区域",
            ),
            v1Paused,
        )
        assertTrue(badRegion is IssueSubmitResult.Rejected)
        badRegion as IssueSubmitResult.Rejected
        assertEquals(IssueInputError.REGION_OUT_OF_BOUNDS, badRegion.error)
        assertEquals(SpatialTarget.Region(0f, 0.1f, 0.5f, 0.6f), badRegion.suggestedSpatial)

        val inverted = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                null,
                SpatialTarget.Region(0.5f, 0.1f, 0.2f, 0.6f),
                "反向矩形",
            ),
            v1Paused,
        )
        assertTrue(inverted is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.REGION_INVALID,
            (inverted as IssueSubmitResult.Rejected).error,
        )

        val nanPoint = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                null,
                SpatialTarget.Point(Float.NaN, 0.5f),
                "非有限点",
            ),
            v1Paused,
        )
        assertTrue(nanPoint is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.NON_FINITE_COORDINATE,
            (nanPoint as IssueSubmitResult.Rejected).error,
        )

        val infiniteRegion = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                null,
                SpatialTarget.Region(0f, 0f, Float.POSITIVE_INFINITY, 1f),
                "非有限区域",
            ),
            v1Paused,
        )
        assertTrue(infiniteRegion is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.NON_FINITE_COORDINATE,
            (infiniteRegion as IssueSubmitResult.Rejected).error,
        )

        assertTrue(workspace.state.issues.isEmpty())
        assertEquals(ReviewFixtures.VERSION_V1, workspace.selectedVersionId())
    }

    @Test
    fun correctionUpdatesIssueAndRoundTripKeepsBinding() {
        var now = 10_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        ReviewFixtures.openV1(workspace)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = true)
        val submitted = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                1_500L,
                SpatialTarget.Region(0.1f, 0.2f, 0.5f, 0.6f),
                "初稿",
            ),
            paused,
            issueId = "issue-a",
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        val original = (submitted as IssueSubmitResult.Accepted).issue
        assertEquals("issue-a", original.issueId)
        assertEquals(1, original.revision)
        assertEquals(10_000L, original.createdAtMs)

        now = 12_000L
        val correctedRegion = SpatialTarget.Region(0.2f, 0.2f, 0.8f, 0.9f)
        val updated = workspace.updateIssue(
            "issue-a",
            IssueDraft(ReviewFixtures.VERSION_V1, 4_000L, correctedRegion, "修正稿"),
            PauseCursor(ReviewFixtures.VERSION_V1, 4_000L, isPaused = true),
        )
        assertTrue(updated is IssueSubmitResult.Accepted)
        val issue = (updated as IssueSubmitResult.Accepted).issue
        assertEquals(2, issue.revision)
        assertEquals(10_000L, issue.createdAtMs)
        assertEquals(12_000L, issue.updatedAtMs)
        assertEquals(4_000L, issue.timeMs)
        assertEquals(correctedRegion, issue.spatial)
        assertEquals("修正稿", issue.text)
        assertEquals(1, workspace.state.issues.size)

        val rejectedUpdate = workspace.updateIssue(
            "issue-a",
            IssueDraft(ReviewFixtures.VERSION_V1, 9_000L, correctedRegion, "越界"),
            PauseCursor(ReviewFixtures.VERSION_V1, 9_000L, isPaused = true),
        )
        assertTrue(rejectedUpdate is IssueSubmitResult.Rejected)
        rejectedUpdate as IssueSubmitResult.Rejected
        assertEquals(IssueInputError.TIME_OUT_OF_RANGE, rejectedUpdate.error)
        assertEquals(4_000L, rejectedUpdate.suggestedTimeMs)
        assertEquals(2, workspace.issue("issue-a")?.revision)
        assertEquals("修正稿", workspace.issue("issue-a")?.text)

        val json = workspace.toJson()
        val decoded = ReviewStateCodec.decode(json)
        assertEquals(workspace.exportState(), decoded)
        val restoredIssue = decoded?.issues?.single()
        assertEquals(ReviewFixtures.VERSION_V1, restoredIssue?.versionId)
        assertEquals(4_000L, restoredIssue?.timeMs)
        assertEquals(correctedRegion, restoredIssue?.spatial)
        assertEquals(2, restoredIssue?.revision)

        val reloaded = ReviewWorkspace.fromJson(json)
        assertEquals(workspace.exportState(), reloaded?.exportState())
        val views = reloaded?.issueViewsForSelection()
        assertEquals(1, views?.size)
        assertTrue(views?.single()?.belongsToSelectedVersion == true)
        assertTrue(views?.single()?.versionLabel?.contains(ReviewFixtures.VERSION_V1) == true)
    }

    @Test
    fun switchingVersionIsolatesIssuesAndMarksOtherVersionViews() {
        var now = 20_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        ReviewFixtures.openV1(workspace)
        val first = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 1_000L, null, "v1 问题"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(first is IssueSubmitResult.Accepted)

        val switched = workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(switched is ReviewSelectionResult.Selected)
        assertTrue(workspace.issuesForSelectedVersion().isEmpty())
        val oldViews = workspace.issueViewsForSelection()
        assertEquals(1, oldViews.size)
        assertFalse(oldViews.single().belongsToSelectedVersion)
        assertTrue(oldViews.single().versionLabel?.contains(ReviewFixtures.VERSION_V1) == true)
        assertEquals(1, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
        assertTrue(workspace.issuesForVersion(ReviewFixtures.VERSION_V2).isEmpty())

        now = 21_000L
        val second = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V2, 500L, SpatialTarget.Point(0.4f, 0.6f), "v2 问题"),
            PauseCursor(ReviewFixtures.VERSION_V2, 500L, isPaused = true),
        )
        assertTrue(second is IssueSubmitResult.Accepted)
        assertEquals(
            ReviewFixtures.VERSION_V2,
            (second as IssueSubmitResult.Accepted).issue.versionId,
        )
        assertEquals(1, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
        assertEquals(1, workspace.issuesForVersion(ReviewFixtures.VERSION_V2).size)
        assertEquals(1, workspace.issuesForSelectedVersion().size)

        val views = workspace.issueViewsForSelection()
        assertEquals(2, views.size)
        val v1View = views.first { it.issue.versionId == ReviewFixtures.VERSION_V1 }
        val v2View = views.first { it.issue.versionId == ReviewFixtures.VERSION_V2 }
        assertFalse(v1View.belongsToSelectedVersion)
        assertTrue(v1View.versionLabel?.contains(ReviewFixtures.VERSION_V1) == true)
        assertTrue(v2View.belongsToSelectedVersion)
        assertTrue(v2View.versionLabel?.contains(ReviewFixtures.VERSION_V2) == true)

        val reloaded = ReviewWorkspace.fromJson(workspace.toJson())
        assertEquals(workspace.exportState(), reloaded?.exportState())
        assertEquals(1, reloaded?.issuesForVersion(ReviewFixtures.VERSION_V1)?.size)
        assertEquals(1, reloaded?.issuesForVersion(ReviewFixtures.VERSION_V2)?.size)
    }

    @Test
    fun issueIdHandlingAndMissingUpdatesAreRejected() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        ReviewFixtures.openV1(workspace)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 100L, isPaused = true)
        val custom = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "自定义 ID"),
            paused,
            issueId = "custom-1",
        )
        assertTrue(custom is IssueSubmitResult.Accepted)
        assertEquals("custom-1", (custom as IssueSubmitResult.Accepted).issue.issueId)
        assertEquals(1, workspace.state.nextIssueSeq)

        val duplicate = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "重复 ID"),
            paused,
            issueId = "custom-1",
        )
        assertTrue(duplicate is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.DUPLICATE_ISSUE_ID,
            (duplicate as IssueSubmitResult.Rejected).error,
        )

        val blank = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "空 ID"),
            paused,
            issueId = "   ",
        )
        assertTrue(blank is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.ISSUE_ID_INVALID,
            (blank as IssueSubmitResult.Rejected).error,
        )

        val missingUpdate = workspace.updateIssue(
            "missing",
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "更新"),
            paused,
        )
        assertTrue(missingUpdate is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.ISSUE_NOT_FOUND,
            (missingUpdate as IssueSubmitResult.Rejected).error,
        )

        val next = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 200L, null, "自动 ID"),
            paused,
        )
        assertTrue(next is IssueSubmitResult.Accepted)
        assertEquals("issue-1", (next as IssueSubmitResult.Accepted).issue.issueId)
        assertEquals(2, workspace.state.nextIssueSeq)
    }

    @Test
    fun updateIssueRejectsCrossVersionMigrationAndPreservesVersionOwnership() {
        var now = 30_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        ReviewFixtures.openV1(workspace)
        val submitted = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 1_000L, null, "v1 意见"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        assertTrue(
            workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is
                ReviewSelectionResult.Selected,
        )

        now = 31_000L
        val migrated = workspace.updateIssue(
            "issue-1",
            IssueDraft(ReviewFixtures.VERSION_V2, 500L, null, "试图迁移到 v2"),
            PauseCursor(ReviewFixtures.VERSION_V2, 500L, isPaused = true),
        )
        assertTrue(migrated is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.ISSUE_VERSION_MISMATCH,
            (migrated as IssueSubmitResult.Rejected).error,
        )
        val stored = workspace.issue("issue-1")
        assertEquals(ReviewFixtures.VERSION_V1, stored?.versionId)
        assertEquals("v1 意见", stored?.text)
        assertEquals(1, stored?.revision)
        assertEquals(1, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
        assertTrue(workspace.issuesForVersion(ReviewFixtures.VERSION_V2).isEmpty())
        assertEquals(ReviewFixtures.VERSION_V2, workspace.selectedVersionId())

        val oldDraftWhileV2Selected = workspace.updateIssue(
            "issue-1",
            IssueDraft(ReviewFixtures.VERSION_V1, 1_000L, null, "v1 修正"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(oldDraftWhileV2Selected is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.VERSION_NOT_SELECTED,
            (oldDraftWhileV2Selected as IssueSubmitResult.Rejected).error,
        )
        assertEquals(1, workspace.issue("issue-1")?.revision)

        val v2Submitted = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V2, 500L, SpatialTarget.Point(0.3f, 0.4f), "v2 意见"),
            PauseCursor(ReviewFixtures.VERSION_V2, 500L, isPaused = true),
        )
        assertTrue(v2Submitted is IssueSubmitResult.Accepted)
        assertEquals(
            ReviewFixtures.VERSION_V2,
            (v2Submitted as IssueSubmitResult.Accepted).issue.versionId,
        )
        val v2Updated = workspace.updateIssue(
            "issue-2",
            IssueDraft(ReviewFixtures.VERSION_V2, 700L, null, "v2 修正"),
            PauseCursor(ReviewFixtures.VERSION_V2, 700L, isPaused = true),
        )
        assertTrue(v2Updated is IssueSubmitResult.Accepted)
        v2Updated as IssueSubmitResult.Accepted
        assertEquals(ReviewFixtures.VERSION_V2, v2Updated.issue.versionId)
        assertEquals(2, v2Updated.issue.revision)
    }

    @Test
    fun referencedIssueCrossVersionUpdateRejectedAndSameVersionCorrectionRoundTrips() {
        var now = 40_000L
        val dispatch = CountingDispatchPort()
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now }, dispatch = dispatch)
        ReviewFixtures.openV1(workspace)
        val submitted = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 1_000L, null, "待修改意见"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        val requestResult = workspace.submitChangeRequest("round-1", listOf("issue-1"))
        assertTrue(requestResult is ChangeRequestSubmitResult.Accepted)
        val requestId = (requestResult as ChangeRequestSubmitResult.Accepted).request.requestId
        assertEquals(1, dispatch.calls)

        assertTrue(
            workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is
                ReviewSelectionResult.Selected,
        )
        now = 41_000L
        val rejected = workspace.updateIssue(
            "issue-1",
            IssueDraft(ReviewFixtures.VERSION_V2, 500L, null, "跨版修正"),
            PauseCursor(ReviewFixtures.VERSION_V2, 500L, isPaused = true),
        )
        assertTrue(rejected is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.ISSUE_VERSION_MISMATCH,
            (rejected as IssueSubmitResult.Rejected).error,
        )
        assertEquals(ReviewFixtures.VERSION_V1, workspace.issue("issue-1")?.versionId)
        assertEquals(1, dispatch.calls)
        assertNotNull(ReviewStateCodec.decode(workspace.toJson()))

        assertTrue(
            workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is
                ReviewSelectionResult.Selected,
        )
        now = 42_000L
        val correctedRegion = SpatialTarget.Region(0.1f, 0.1f, 0.4f, 0.5f)
        val corrected = workspace.updateIssue(
            "issue-1",
            IssueDraft(ReviewFixtures.VERSION_V1, 2_000L, correctedRegion, "同版修正"),
            PauseCursor(ReviewFixtures.VERSION_V1, 2_000L, isPaused = true),
        )
        assertTrue(corrected is IssueSubmitResult.Accepted)
        val updated = (corrected as IssueSubmitResult.Accepted).issue
        assertEquals(ReviewFixtures.VERSION_V1, updated.versionId)
        assertEquals(2, updated.revision)
        assertEquals(42_000L, updated.updatedAtMs)

        val json = workspace.toJson()
        val decoded = ReviewStateCodec.decode(json)
        assertNotNull(decoded)
        assertEquals(workspace.exportState(), decoded)
        val restoredRequest = decoded!!.changeRequests.single()
        assertEquals(requestId, restoredRequest.requestId)
        assertEquals(listOf("issue-1"), restoredRequest.issueIds)
        assertEquals(ReviewFixtures.VERSION_V1, restoredRequest.sourceVersionId)
        val restoredIssue = decoded.issues.single()
        assertEquals(ReviewFixtures.VERSION_V1, restoredIssue.versionId)
        assertEquals(correctedRegion, restoredIssue.spatial)
        assertEquals(2, restoredIssue.revision)
        val reloaded = ReviewWorkspace.fromJson(json)
        assertEquals(workspace.exportState(), reloaded?.exportState())
    }
}
