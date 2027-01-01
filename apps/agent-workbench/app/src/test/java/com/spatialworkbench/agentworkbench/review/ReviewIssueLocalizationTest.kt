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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)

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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V2, 1280, 720) is ContentRectResult.Bound)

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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V2, 1280, 720) is ContentRectResult.Bound)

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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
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
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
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

    @Test
    fun spatialAnnotationsOutsideContentRectAreRejectedExplicitly() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 50_000L })
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        val letterbox = (workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) as ContentRectResult.Bound)
            .binding.contentRect
        assertTrue(letterbox.top > 0.1f)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)

        // A point in the black bar above the active picture must be rejected, not bound.
        val inBar = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.02f),
                text = "黑边点",
                contentRect = letterbox,
            ),
            paused,
        )
        assertTrue(inBar is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
            (inBar as IssueSubmitResult.Rejected).error,
        )
        assertTrue(workspace.state.issues.isEmpty())

        // A region partially crossing the bar boundary is rejected too.
        val crossing = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Region(0.2f, 0.01f, 0.8f, 0.5f),
                text = "越界区域",
                contentRect = letterbox,
            ),
            paused,
        )
        assertTrue(crossing is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
            (crossing as IssueSubmitResult.Rejected).error,
        )

        // A point inside the active picture is accepted and keeps its version binding.
        val inside = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.5f),
                text = "有效画面内",
                contentRect = letterbox,
            ),
            paused,
        )
        assertTrue(inside is IssueSubmitResult.Accepted)
        val issue = (inside as IssueSubmitResult.Accepted).issue
        assertEquals(ReviewFixtures.VERSION_V1, issue.versionId)
        // Persisted coordinates are content-relative: the viewport centre maps to the picture centre.
        assertEquals(SpatialTarget.Point(0.5f, 0.5f), issue.spatial)

        // An invalid contentRect itself is rejected before evaluating the spatial target.
        val invalidRect = workspace.submitIssue(
            IssueDraft(
                versionId = ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.5f),
                text = "坏矩形",
                contentRect = ContentRect(0.5f, 0f, 0.4f, 1f),
            ),
            paused,
        )
        assertTrue(invalidRect is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (invalidRect as IssueSubmitResult.Rejected).error,
        )
        assertEquals(1, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
    }

    @Test
    fun playbackPositionIsTrackedPerVersionAndRejectsOutOfRangeSeeks() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 60_000L })
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        val placedV1 = workspace.updatePlayback(1_500L, isPaused = true)
        assertTrue(placedV1 is PlaybackSeekResult.Positioned)
        assertEquals(1_500L, (placedV1 as PlaybackSeekResult.Positioned).state.positionMs)
        assertEquals(ReviewFixtures.VERSION_V1, placedV1.state.versionId)
        assertNull(workspace.playbackStateFor(ReviewFixtures.VERSION_V2))

        val negative = workspace.updatePlayback(-10L, isPaused = true)
        assertTrue(negative is PlaybackSeekResult.Rejected)
        negative as PlaybackSeekResult.Rejected
        assertEquals(PlaybackError.NEGATIVE_POSITION, negative.error)
        assertEquals(0L, negative.suggestedPositionMs)

        val overV1 = workspace.updatePlayback(4_500L, isPaused = true)
        assertTrue(overV1 is PlaybackSeekResult.Rejected)
        overV1 as PlaybackSeekResult.Rejected
        assertEquals(PlaybackError.POSITION_OUT_OF_RANGE, overV1.error)
        assertEquals(4_000L, overV1.suggestedPositionMs)

        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewOpenResult.Opened)
        // V1's 1.5s playhead does not leak into V2.
        assertNull(workspace.playbackStateFor(ReviewFixtures.VERSION_V2))
        val v2OverRange = workspace.updatePlayback(4_500L, isPaused = true)
        assertTrue(v2OverRange is PlaybackSeekResult.Positioned)
        assertEquals(4_500L, (v2OverRange as PlaybackSeekResult.Positioned).state.positionMs)
        assertEquals(1_500L, workspace.playbackStateFor(ReviewFixtures.VERSION_V1)?.positionMs)
        assertEquals(4_500L, workspace.playbackStateFor(ReviewFixtures.VERSION_V2)?.positionMs)

        // Reopening V1 keeps its own position and never inherits V2's duration or position.
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        val restored = workspace.playbackStateFor(ReviewFixtures.VERSION_V1)
        assertEquals(1_500L, restored?.positionMs)
        assertEquals(4_000L, restored?.durationMs)
        assertTrue(restored?.isPaused == true)

        val fresh = ReviewWorkspace()
        assertTrue(
            fresh.updatePlayback(100L, isPaused = true) is PlaybackSeekResult.Rejected,
        )
        assertEquals(
            PlaybackError.NO_SELECTED_VERSION,
            (fresh.updatePlayback(100L, isPaused = true) as PlaybackSeekResult.Rejected).error,
        )
    }

    @Test
    fun tenRoundsOfDualVersionSwitchAndReopenStayWithinOneSecondWithoutCrossBinding() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 70_000L })
        var expectedV1Position = 0L
        var expectedV2Position = 0L
        val submittedIds = mutableMapOf(ReviewFixtures.VERSION_V1 to mutableListOf<String>(), ReviewFixtures.VERSION_V2 to mutableListOf<String>())

        for (round in 0 until 10) {
            val v1Time = 300L + round * 350L
            val v2Time = 500L + round * 400L

            assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
            assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
            val v1Playback = workspace.updatePlayback(v1Time, isPaused = true)
            assertTrue(v1Playback is PlaybackSeekResult.Positioned)
            expectedV1Position = v1Time
            val v1Issue = workspace.submitIssue(
                IssueDraft(
                    versionId = ReviewFixtures.VERSION_V1,
                    timeMs = v1Time,
                    spatial = SpatialTarget.Point(0.5f, 0.5f),
                    text = "v1 round $round",
                ),
                PauseCursor(ReviewFixtures.VERSION_V1, v1Time, isPaused = true),
            )
            assertTrue(v1Issue is IssueSubmitResult.Accepted)
            submittedIds.getValue(ReviewFixtures.VERSION_V1).add((v1Issue as IssueSubmitResult.Accepted).issue.issueId)

            assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewOpenResult.Opened)
            assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V2, 1280, 720) is ContentRectResult.Bound)
            val v2Playback = workspace.updatePlayback(v2Time, isPaused = true)
            assertTrue(v2Playback is PlaybackSeekResult.Positioned)
            expectedV2Position = v2Time
            val v2Issue = workspace.submitIssue(
                IssueDraft(
                    versionId = ReviewFixtures.VERSION_V2,
                    timeMs = v2Time,
                    spatial = SpatialTarget.Point(0.4f, 0.6f),
                    text = "v2 round $round",
                ),
                PauseCursor(ReviewFixtures.VERSION_V2, v2Time, isPaused = true),
            )
            assertTrue(v2Issue is IssueSubmitResult.Accepted)
            submittedIds.getValue(ReviewFixtures.VERSION_V2).add((v2Issue as IssueSubmitResult.Accepted).issue.issueId)

            // Reopen each version in-memory: its own playhead must be restored within 1 second.
            val reopenedV1 = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
            assertTrue(reopenedV1 is ReviewOpenResult.Opened)
            val restoredV1 = workspace.playbackStateFor(ReviewFixtures.VERSION_V1)
            assertEquals(expectedV1Position, restoredV1?.positionMs)
            assertEquals(ReviewFixtures.VERSION_V1, restoredV1?.versionId)
            assertTrue((restoredV1?.errorAgainstMs(v1Time) ?: Long.MAX_VALUE) <= 1_000L)

            val reopenedV2 = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
            assertTrue(reopenedV2 is ReviewOpenResult.Opened)
            val restoredV2 = workspace.playbackStateFor(ReviewFixtures.VERSION_V2)
            assertEquals(expectedV2Position, restoredV2?.positionMs)
            assertEquals(ReviewFixtures.VERSION_V2, restoredV2?.versionId)
            assertTrue((restoredV2?.errorAgainstMs(v2Time) ?: Long.MAX_VALUE) <= 1_000L)

            // Serialized round-trip keeps every issue bound to its own version (ephemeral playhead
            // stays in memory, so a cold reload starts with no stale cross-version position).
            val reloaded = ReviewWorkspace.fromJson(workspace.toJson())
            check(reloaded != null)
            assertNull(reloaded.playbackStateFor(ReviewFixtures.VERSION_V1))
            assertNull(reloaded.playbackStateFor(ReviewFixtures.VERSION_V2))

            val v1Issues = reloaded.issuesForVersion(ReviewFixtures.VERSION_V1)
            val v2Issues = reloaded.issuesForVersion(ReviewFixtures.VERSION_V2)
            assertEquals(round + 1, v1Issues.size)
            assertEquals(round + 1, v2Issues.size)
            assertTrue(v1Issues.all { it.timeMs != null && it.timeMs <= 4_000L })
            assertTrue(v2Issues.all { it.timeMs != null && it.timeMs <= 5_000L })
            assertTrue(v1Issues.none { it.issueId in submittedIds.getValue(ReviewFixtures.VERSION_V2) })
            assertTrue(v2Issues.none { it.issueId in submittedIds.getValue(ReviewFixtures.VERSION_V1) })
            assertTrue(v1Issues.all { it.timeMs!! <= expectedV1Position + 1_000L })
            assertTrue(v2Issues.all { it.timeMs!! <= expectedV2Position + 1_000L })
            assertEquals(round + 1, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
            assertEquals(round + 1, workspace.issuesForVersion(ReviewFixtures.VERSION_V2).size)
        }
        assertEquals(10, workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size)
        assertEquals(10, workspace.issuesForVersion(ReviewFixtures.VERSION_V2).size)
    }

    @Test
    fun samePicturePixelPersistsIdenticallyAcrossLandscapeAndLetterboxedViewports() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 80_000L })
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        fun submit(x: Float, y: Float, text: String): SpatialTarget? {
            val result = workspace.submitIssue(
                IssueDraft(
                    versionId = ReviewFixtures.VERSION_V1,
                    spatial = SpatialTarget.Point(x, y),
                    text = text,
                ),
                paused,
            )
            assertTrue(result is IssueSubmitResult.Accepted)
            return (result as IssueSubmitResult.Accepted).issue.spatial
        }

        // Landscape full frame: viewport and picture coincide.
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val landscapePoint = submit(0.25f, 0.25f, "横屏满幅")
        assertEquals(SpatialTarget.Point(0.25f, 0.25f), landscapePoint)

        // Portrait viewport: the 16:9 picture is letterboxed. The same picture pixel sits at
        // y = top + 0.25 * height inside the viewport and must persist as the same value.
        val portrait = workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) as ContentRectResult.Bound
        val rect = portrait.binding.contentRect
        assertEquals(0f, rect.left, 0f)
        assertEquals(0.341796875f, rect.top, 0f)
        assertEquals(0.658203125f, rect.bottom, 0f)
        val portraitPoint = submit(0.25f, rect.top + 0.25f * rect.height, "竖屏黑边")
        assertEquals(landscapePoint, portraitPoint)

        // Ultra-wide pillarbox viewport: x is compressed instead of y.
        val pillarbox = workspace.setContentRect(ReviewFixtures.VERSION_V1, 2100, 900) as ContentRectResult.Bound
        val pillarRect = pillarbox.binding.contentRect
        // The bar offset is not exactly representable here, so allow float rounding of the draft.
        val pillarPoint = submit(pillarRect.left + 0.25f * pillarRect.width, 0.25f, "超宽黑边") as SpatialTarget.Point
        assertEquals(0.25f, pillarPoint.x, 1e-5f)
        assertEquals(0.25f, pillarPoint.y, 0f)

        // Regions are normalized the same way, and both viewports agree after a cold reload.
        val landscapeRegion = SpatialTarget.Region(0.2f, 0.3f, 0.6f, 0.8f)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val landscapeRegionIssue = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = landscapeRegion, text = "横屏区域"),
            paused,
        ) as IssueSubmitResult.Accepted
        assertEquals(landscapeRegion, landscapeRegionIssue.issue.spatial)
        val portraitRect = (workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) as ContentRectResult.Bound)
            .binding.contentRect
        val portraitRegion = SpatialTarget.Region(
            portraitRect.left + 0.2f * portraitRect.width,
            portraitRect.top + 0.3f * portraitRect.height,
            portraitRect.left + 0.6f * portraitRect.width,
            portraitRect.top + 0.8f * portraitRect.height,
        )
        val portraitRegionIssue = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = portraitRegion, text = "竖屏区域"),
            paused,
        ) as IssueSubmitResult.Accepted
        val storedRegion = portraitRegionIssue.issue.spatial as SpatialTarget.Region
        assertEquals(0.2f, storedRegion.left, 1e-6f)
        assertEquals(0.3f, storedRegion.top, 1e-6f)
        assertEquals(0.6f, storedRegion.right, 1e-6f)
        assertEquals(0.8f, storedRegion.bottom, 1e-6f)

        // Cold reload keeps the content-relative values and still validates as in-range.
        val reloaded = ReviewWorkspace.fromJson(workspace.toJson())
        assertNotNull(reloaded)
        assertEquals(workspace.exportState(), reloaded!!.exportState())
        assertEquals(5, reloaded.issuesForVersion(ReviewFixtures.VERSION_V1).size)
    }

    @Test
    fun boundContentRectIsAuthoritativeAndNeverLeaksAcrossVersions() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 81_000L })
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val letterbox = (workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) as ContentRectResult.Bound)
            .binding.contentRect
        val inBar = SpatialTarget.Point(0.5f, 0.02f)

        // With a rect bound, omitting it from the draft no longer bypasses the bar check.
        val omitted = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = inBar, text = "省略矩形"),
            paused,
        )
        assertEquals(
            IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
            (omitted as IssueSubmitResult.Rejected).error,
        )

        // A draft rect computed for another viewport/version is rejected instead of replacing the binding.
        val swapped = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.5f),
                text = "换矩形",
                contentRect = ContentRect(0f, 0f, 1f, 1f),
            ),
            paused,
        )
        assertEquals(IssueInputError.CONTENT_RECT_INVALID, (swapped as IssueSubmitResult.Rejected).error)

        // Repeating the bound rect is fine and still normalizes to content-relative coordinates.
        val repeated = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, letterbox.top + 0.5f * letterbox.height),
                text = "同矩形",
                contentRect = letterbox,
            ),
            paused,
        ) as IssueSubmitResult.Accepted
        assertEquals(SpatialTarget.Point(0.5f, 0.5f), repeated.issue.spatial)
        assertTrue(workspace.issuesForVersion(ReviewFixtures.VERSION_V1).size == 1)

        // Switching to V2 clears the binding and keeps the geometry guard armed: V2 must bind its
        // own viewport before any spatial annotation is accepted.
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewOpenResult.Opened)
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))
        val unboundV2 = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V2, spatial = inBar, text = "v2 未重绑"),
            PauseCursor(ReviewFixtures.VERSION_V2, 0L, isPaused = true),
        )
        assertTrue(unboundV2 is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (unboundV2 as IssueSubmitResult.Rejected).error,
        )
        val staleRectV2 = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V2,
                spatial = inBar,
                text = "v2 过期矩形",
                contentRect = ContentRect(0f, 0f, 1f, 1f),
            ),
            PauseCursor(ReviewFixtures.VERSION_V2, 0L, isPaused = true),
        )
        assertTrue(staleRectV2 is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (staleRectV2 as IssueSubmitResult.Rejected).error,
        )
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V2, 1280, 720) is ContentRectResult.Bound)
        val onV2 = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V2, spatial = inBar, text = "v2 已重绑满幅"),
            PauseCursor(ReviewFixtures.VERSION_V2, 0L, isPaused = true),
        )
        assertTrue(onV2 is IssueSubmitResult.Accepted)
        assertEquals(inBar, (onV2 as IssueSubmitResult.Accepted).issue.spatial)

        // Re-selecting V1 without re-binding leaves it unbound and still guarded.
        assertTrue(workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewSelectionResult.Selected)
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))
        val unboundV1 = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = inBar, text = "v1 重选未重绑"),
            paused,
        )
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (unboundV1 as IssueSubmitResult.Rejected).error,
        )
    }

    @Test
    fun draftVersionIdWithSurroundingWhitespaceIsRejectedNotNormalized() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        ReviewFixtures.openV1(workspace)
        val padded = workspace.submitIssue(
            IssueDraft(" ${ReviewFixtures.VERSION_V1} ", 1_000L, null, "空白版本"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(padded is IssueSubmitResult.Rejected)
        assertEquals(IssueInputError.VERSION_ID_INVALID, (padded as IssueSubmitResult.Rejected).error)
        assertTrue(workspace.state.issues.isEmpty())

        // The same id unpadded still binds normally, so rejection did not poison the version.
        val exact = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 1_000L, null, "精确版本"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
        )
        assertTrue(exact is IssueSubmitResult.Accepted)
        assertEquals(ReviewFixtures.VERSION_V1, (exact as IssueSubmitResult.Accepted).issue.versionId)
    }

    @Test
    fun collapsedDraftRegionCannotOverrideViewportBindingAndKeepsPersistedStateDecodable() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 85_000L })
        ReviewFixtures.openV1(workspace)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)

        // A draft-supplied near-full rect can no longer stand in for the viewport binding.
        val nearFull = ContentRect(0f, 0f, 0.99f, 1f)
        val collapsing = SpatialTarget.Region(0.24999993f, 0.1f, 0.24999994f, 0.9f)
        val unbound = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = collapsing,
                text = "未绑自述矩形",
                contentRect = nearFull,
            ),
            paused,
        )
        assertEquals(IssueInputError.CONTENT_RECT_INVALID, (unbound as IssueSubmitResult.Rejected).error)
        assertTrue(workspace.state.issues.isEmpty())

        // 1600x882 pillarboxes the 16:9 picture to [0.01f, 0.99f]. Coordinates inside the active
        // picture stay distinct after content-relative normalization and persist decodably.
        val bound = workspace.setContentRect(ReviewFixtures.VERSION_V1, 1600, 882)
        assertTrue(bound is ContentRectResult.Bound)
        val rect = (bound as ContentRectResult.Bound).binding.contentRect
        val accepted = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = collapsing,
                text = "区域",
            ),
            paused,
        )
        assertTrue(accepted is IssueSubmitResult.Accepted)
        val stored = (accepted as IssueSubmitResult.Accepted).issue.spatial as SpatialTarget.Region
        assertTrue(stored.left < stored.right)
        assertTrue(stored.left >= 0f && stored.right <= 1f)
        assertNotNull(ReviewWorkspace.fromJson(workspace.toJson()))

        val seeded = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "时间点种子"),
            paused,
        )
        assertTrue(seeded is IssueSubmitResult.Accepted)
        // A region crossing the pillarbox bar boundary is rejected and leaves the issue untouched.
        val crossing = SpatialTarget.Region(rect.left - 0.005f, 0.1f, rect.left + 0.1f, 0.9f)
        val rejectedUpdate = workspace.updateIssue(
            "issue-2",
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = crossing,
                text = "越界更新",
            ),
            paused,
        )
        assertTrue(rejectedUpdate is IssueSubmitResult.Rejected)
        assertEquals(IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT, (rejectedUpdate as IssueSubmitResult.Rejected).error)
        assertEquals("时间点种子", workspace.issue("issue-2")?.text)
        assertEquals(1, workspace.issue("issue-2")?.revision)
        assertNotNull(ReviewWorkspace.fromJson(workspace.toJson()))
    }

    @Test
    fun failedSetContentRectArmsGuardAndColdReopenRequiresRebindingBeforeSpatialUpdate() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 86_000L })
        ReviewFixtures.openV1(workspace)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)

        val badViewport = workspace.setContentRect(ReviewFixtures.VERSION_V1, 0, 1280)
        assertEquals(IssueInputError.CONTENT_RECT_INVALID, (badViewport as ContentRectResult.Rejected).error)
        val blockedSubmit = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.5f, 0.5f), text = "未重绑"),
            paused,
        )
        assertTrue(blockedSubmit is IssueSubmitResult.Rejected)
        assertEquals(IssueInputError.CONTENT_RECT_INVALID, (blockedSubmit as IssueSubmitResult.Rejected).error)

        val portrait = workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) as ContentRectResult.Bound
        val rect = portrait.binding.contentRect
        val inside = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Region(0.2f, rect.top + 0.2f * rect.height, 0.6f, rect.top + 0.7f * rect.height),
                text = "竖屏黑边",
            ),
            paused,
        )
        assertTrue(inside is IssueSubmitResult.Accepted)

        val reopened = ReviewWorkspace.fromJson(workspace.toJson(), clock = { 87_000L })
        assertNotNull(reopened)
        reopened!!
        ReviewFixtures.openV1(reopened)
        assertNull(reopened.contentRectFor(ReviewFixtures.VERSION_V1))
        val coldSubmit = reopened.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.5f, 0.5f), text = "冷重开提交"),
            paused,
        )
        assertEquals(
            IssueInputError.CONTENT_RECT_INVALID,
            (coldSubmit as IssueSubmitResult.Rejected).error,
        )
        val coldUpdate = reopened.updateIssue(
            "issue-1",
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, 0.02f),
                text = "冷重开写黑边",
            ),
            paused,
        )
        assertTrue(coldUpdate is IssueSubmitResult.Rejected)
        assertEquals(IssueInputError.CONTENT_RECT_INVALID, (coldUpdate as IssueSubmitResult.Rejected).error)
        assertEquals("竖屏黑边", reopened.issue("issue-1")?.text)
        assertEquals(1, reopened.issue("issue-1")?.revision)

        assertTrue(reopened.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        val rebound = reopened.updateIssue(
            "issue-1",
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Point(0.5f, rect.top + 0.5f * rect.height),
                text = "冷重开重绑后",
            ),
            paused,
        )
        assertTrue(rebound is IssueSubmitResult.Accepted)
        assertEquals(SpatialTarget.Point(0.5f, 0.5f), (rebound as IssueSubmitResult.Accepted).issue.spatial)
    }

    @Test
    fun everyConstructionPathRequiresExplicitBindingBeforeSpatialWrites() {
        val seeded = ReviewFixtures.workspaceWithTwoVersions(clock = { 88_000L })
        ReviewFixtures.openV1(seeded)
        assertTrue(seeded.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val v1Paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val timeOnly = seeded.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "时间点种子"),
            v1Paused,
        )
        assertTrue(timeOnly is IssueSubmitResult.Accepted)
        val spatialSeed = seeded.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.5f, 0.5f), text = "空间种子"),
            v1Paused,
        )
        assertTrue(spatialSeed is IssueSubmitResult.Accepted)
        val json = seeded.toJson()

        val fresh = ReviewFixtures.workspaceWithTwoVersions(clock = { 88_500L })
        ReviewFixtures.openV1(fresh)
        val decoded = ReviewStateCodec.decode(json)
        assertNotNull(decoded)
        val restored = listOf(
            Triple("fresh", fresh, false),
            Triple("exportState", ReviewWorkspace(seeded.exportState()), true),
            Triple("decode", ReviewWorkspace(decoded!!), true),
            Triple("fromJson", ReviewWorkspace.fromJson(json)!!, true),
        )
        for ((label, workspace, hasIssues) in restored) {
            assertNull("$label starts unbound", workspace.contentRectFor(ReviewFixtures.VERSION_V1))
            val rejectedPoint = workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.5f, 0.5f), text = "未绑提交"),
                v1Paused,
            )
            assertEquals(
                "$label rejects unbound spatial submit",
                IssueInputError.CONTENT_RECT_INVALID,
                (rejectedPoint as IssueSubmitResult.Rejected).error,
            )
            val rejectedWithRect = workspace.submitIssue(
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    spatial = SpatialTarget.Point(0.5f, 0.5f),
                    text = "带自述矩形提交",
                    contentRect = ContentRect(0f, 0f, 1f, 1f),
                ),
                v1Paused,
            )
            assertEquals(
                "$label rejects unbound spatial submit even with declared rect",
                IssueInputError.CONTENT_RECT_INVALID,
                (rejectedWithRect as IssueSubmitResult.Rejected).error,
            )
            if (hasIssues) {
                val promoted = workspace.updateIssue(
                    "issue-1",
                    IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.5f, 0.5f), text = "时间点改空间"),
                    v1Paused,
                )
                assertEquals(
                    "$label rejects time-only issue promoted to unbound spatial",
                    IssueInputError.CONTENT_RECT_INVALID,
                    (promoted as IssueSubmitResult.Rejected).error,
                )
                val changedSpatial = workspace.updateIssue(
                    "issue-2",
                    IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.4f, 0.4f), text = "改坐标"),
                    v1Paused,
                )
                assertEquals(
                    "$label rejects changed spatial without binding",
                    IssueInputError.CONTENT_RECT_INVALID,
                    (changedSpatial as IssueSubmitResult.Rejected).error,
                )
                // An equal-valued copy is still a spatial write: no binding, no write.
                val equalCopy = workspace.updateIssue(
                    "issue-2",
                    IssueDraft(ReviewFixtures.VERSION_V1, spatial = SpatialTarget.Point(0.5f, 0.5f), text = "仅改文字"),
                    v1Paused,
                )
                assertEquals(
                    "$label rejects equal spatial copy without binding",
                    IssueInputError.CONTENT_RECT_INVALID,
                    (equalCopy as IssueSubmitResult.Rejected).error,
                )
                val equalCopyWithTime = workspace.updateIssue(
                    "issue-2",
                    IssueDraft(
                        ReviewFixtures.VERSION_V1,
                        timeMs = 250L,
                        spatial = SpatialTarget.Point(0.5f, 0.5f),
                        text = "等值副本改时间",
                    ),
                    v1Paused,
                )
                assertEquals(
                    "$label rejects equal spatial copy that also changes timeMs",
                    IssueInputError.CONTENT_RECT_INVALID,
                    (equalCopyWithTime as IssueSubmitResult.Rejected).error,
                )
                val noteOnly = workspace.updateIssueNote("issue-2", "仅改文字")
                assertEquals(
                    "$label rejects text-only spatial edit without binding",
                    IssueInputError.CONTENT_RECT_INVALID,
                    (noteOnly as IssueSubmitResult.Rejected).error,
                )
                val untouched = workspace.issue("issue-2")!!
                assertEquals(SpatialTarget.Point(0.5f, 0.5f), untouched.spatial)
                assertEquals("空间种子", untouched.text)
                assertEquals(1, untouched.revision)
            }
            assertEquals(0, workspace.issueViewsForSelection().count { it.issue.text == "未绑提交" })
        }
    }

    @Test
    fun playheadErrorSaturatesInsteadOfOverflowing() {
        val playback = PlaybackState(ReviewFixtures.VERSION_V1, 0L, isPaused = true, durationMs = 4_000L)
        assertEquals(1_500L, playback.errorAgainstMs(1_500L))
        assertEquals(1_500L, playback.copy(positionMs = 1_500L).errorAgainstMs(0L))
        assertEquals(Long.MAX_VALUE, playback.errorAgainstMs(Long.MIN_VALUE))
        assertEquals(
            Long.MAX_VALUE,
            playback.copy(positionMs = Long.MAX_VALUE).errorAgainstMs(-1L),
        )
        assertEquals(
            Long.MAX_VALUE,
            playback.copy(positionMs = Long.MIN_VALUE).errorAgainstMs(-1L),
        )
        assertEquals(Long.MAX_VALUE, playback.copy(positionMs = Long.MAX_VALUE).errorAgainstMs(Long.MIN_VALUE))
        // The largest non-overflowing distance is reported exactly.
        assertEquals(Long.MAX_VALUE, playback.errorAgainstMs(Long.MIN_VALUE + 1))
        assertEquals(
            1L,
            playback.copy(positionMs = Long.MIN_VALUE).errorAgainstMs(Long.MIN_VALUE + 1),
        )
    }

    @Test
    fun rebindAttachAndVersionSwitchRejectEqualSpatialCopiesWithoutBinding() {
        val v1Paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)

        fun seed(): Pair<ReviewWorkspace, String> {
            val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 70_000L })
            ReviewFixtures.openV1(workspace)
            assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
            val saved = workspace.submitIssue(
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    spatial = SpatialTarget.Region(0f, 0f, 1f, 1f),
                    text = "全帧区域",
                ),
                v1Paused,
            )
            assertTrue(saved is IssueSubmitResult.Accepted)
            return workspace to (saved as IssueSubmitResult.Accepted).issue.issueId
        }

        fun assertUnboundRejects(label: String, workspace: ReviewWorkspace, issueId: String) {
            assertNull("$label starts unbound", workspace.contentRectFor(ReviewFixtures.VERSION_V1))
            val equalCopy = workspace.updateIssue(
                issueId,
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    spatial = SpatialTarget.Region(0f, 0f, 1f, 1f),
                    text = "等值副本",
                ),
                v1Paused,
            )
            assertEquals(
                "$label rejects equal spatial copy",
                IssueInputError.CONTENT_RECT_INVALID,
                (equalCopy as IssueSubmitResult.Rejected).error,
            )
            val equalCopyWithTime = workspace.updateIssue(
                issueId,
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    timeMs = 200L,
                    spatial = SpatialTarget.Region(0f, 0f, 1f, 1f),
                    text = "等值副本改时间",
                ),
                v1Paused,
            )
            assertEquals(
                "$label rejects equal spatial copy that changes timeMs",
                IssueInputError.CONTENT_RECT_INVALID,
                (equalCopyWithTime as IssueSubmitResult.Rejected).error,
            )
            val noteOnly = workspace.updateIssueNote(issueId, "仅改文字")
            assertEquals(
                "$label rejects text-only edit of a spatial issue",
                IssueInputError.CONTENT_RECT_INVALID,
                (noteOnly as IssueSubmitResult.Rejected).error,
            )
            val untouched = workspace.issue(issueId)!!
            assertEquals(SpatialTarget.Region(0f, 0f, 1f, 1f), untouched.spatial)
            assertEquals("全帧区域", untouched.text)
            assertEquals(1, untouched.revision)
        }

        val (illegalRebind, illegalRebindIssue) = seed()
        assertTrue(
            illegalRebind.setContentRect(ReviewFixtures.VERSION_V1, 0, 720) is ContentRectResult.Rejected,
        )
        assertUnboundRejects("illegal rebind", illegalRebind, illegalRebindIssue)

        val (attached, attachedIssue) = seed()
        val request = attached.submitChangeRequest("round-1", listOf(attachedIssue))
        assertTrue(request is ChangeRequestSubmitResult.Accepted)
        assertTrue(
            attached.attachTargetVersion(
                (request as ChangeRequestSubmitResult.Accepted).request.requestId,
                ReviewFixtures.VERSION_V2,
            ) is ChangeRequestAttachResult.Attached,
        )
        assertUnboundRejects("attach target version", attached, attachedIssue)

        val (switched, switchedIssue) = seed()
        assertTrue(switched.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewOpenResult.Opened)
        assertTrue(switched.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        assertUnboundRejects("switch away and back", switched, switchedIssue)
    }

    @Test
    fun rebindToPortraitRejectsReenteredFullFrameRegionInLetterboxBars() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 71_000L })
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val v1Paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val saved = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Region(0f, 0f, 1f, 1f),
                text = "全帧区域",
            ),
            v1Paused,
        )
        assertTrue(saved is IssueSubmitResult.Accepted)
        val issueId = (saved as IssueSubmitResult.Accepted).issue.issueId

        // Rebinding to a portrait viewport letterboxes the picture; re-entering the same four values
        // now lands in the bars and must be refused instead of being waved through as "unchanged".
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        val rejected = workspace.updateIssue(
            issueId,
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                spatial = SpatialTarget.Region(0f, 0f, 1f, 1f),
                text = "全帧区域",
            ),
            v1Paused,
        )
        assertEquals(
            IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
            (rejected as IssueSubmitResult.Rejected).error,
        )
        val edgesRejected = workspace.updateIssueEdges(
            issueId,
            "全帧区域",
            null,
            mapOf(
                SpatialEdge.LEFT to 0f,
                SpatialEdge.TOP to 0f,
                SpatialEdge.RIGHT to 1f,
                SpatialEdge.BOTTOM to 1f,
            ),
        )
        assertEquals(
            IssueInputError.SPATIAL_OUTSIDE_CONTENT_RECT,
            (edgesRejected as IssueSubmitResult.Rejected).error,
        )
        assertEquals(1, workspace.issue(issueId)!!.revision)
    }

    @Test
    fun timeOnlyOpinionsNeverLoseTheirLastLocationAnchor() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 80_000L })
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = true)
        val ids = listOf("issue-1", "issue-2", "issue-3")
        for (id in ids) {
            val submitted = workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V1, 1_500L, null, "仅时间 $id"),
                paused,
                issueId = id,
            )
            assertTrue(submitted is IssueSubmitResult.Accepted)
        }
        val before = workspace.exportState()

        // Three time-only opinions, each handed an empty edge set together with `timeMs = null`.
        val attempts = listOf(
            workspace.updateIssueEdges(ids[0], "改文案", null, emptyMap()),
            workspace.updateIssueEdges(ids[1], "改文案", null, emptyMap(), paused),
            workspace.updateIssueEdges(ids[2], "改文案", null, emptyMap(), null),
        )
        for (attempt in attempts) {
            assertEquals(
                IssueInputError.LOCATION_REQUIRED,
                (attempt as IssueSubmitResult.Rejected).error,
            )
        }
        val wholeDraft = workspace.updateIssue(
            ids[0],
            IssueDraft(ReviewFixtures.VERSION_V1, null, null, "改文案"),
            paused,
        )
        assertEquals(
            IssueInputError.LOCATION_REQUIRED,
            (wholeDraft as IssueSubmitResult.Rejected).error,
        )

        // Zero state, revision and archive change: the snapshot still decodes.
        assertEquals(before, workspace.exportState())
        for (id in ids) {
            assertEquals(1, workspace.issue(id)!!.revision)
            assertEquals(1_500L, workspace.issue(id)!!.timeMs)
        }
        assertNotNull("the archive must stay decodable", ReviewWorkspace.fromJson(workspace.toJson()))
    }

    @Test
    fun updateIssueKeepingTheStoredMomentNeedsNoPausedCursor() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 60_000L })
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val mixed = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 1_500L, SpatialTarget.Point(0.5f, 0.5f), "混合点意见"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = true),
        )
        assertTrue(mixed is IssueSubmitResult.Accepted)
        val mixedId = (mixed as IssueSubmitResult.Accepted).issue.issueId
        val timeOnly = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 900L, null, "仅时间意见"),
            PauseCursor(ReviewFixtures.VERSION_V1, 900L, isPaused = true),
        )
        assertTrue(timeOnly is IssueSubmitResult.Accepted)
        val timeOnlyId = (timeOnly as IssueSubmitResult.Accepted).issue.issueId

        // Keeping the stored moment is not a new capture: no paused cursor is required.
        val pointToRegion = workspace.updateIssue(
            mixedId,
            IssueDraft(ReviewFixtures.VERSION_V1, 1_500L, SpatialTarget.Region(0.2f, 0.2f, 0.6f, 0.6f), "点改区域"),
            PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = false),
        )
        assertTrue(pointToRegion is IssueSubmitResult.Accepted)
        val rewritten = (pointToRegion as IssueSubmitResult.Accepted).issue
        assertEquals(1_500L, rewritten.timeMs)
        assertEquals(2, rewritten.revision)

        val promoted = workspace.updateIssue(
            timeOnlyId,
            IssueDraft(ReviewFixtures.VERSION_V1, 900L, SpatialTarget.Region(0.1f, 0.1f, 0.4f, 0.4f), "加区域"),
            PauseCursor(ReviewFixtures.VERSION_V1, 900L, isPaused = false),
        )
        assertTrue(promoted is IssueSubmitResult.Accepted)
        assertEquals(900L, (promoted as IssueSubmitResult.Accepted).issue.timeMs)

        // A NEW moment still requires a verified paused cursor.
        val changed = workspace.updateIssue(
            mixedId,
            IssueDraft(ReviewFixtures.VERSION_V1, 2_000L, SpatialTarget.Region(0.2f, 0.2f, 0.6f, 0.6f), "改时刻"),
            PauseCursor(ReviewFixtures.VERSION_V1, 2_000L, isPaused = false),
        )
        assertEquals(IssueInputError.NOT_PAUSED, (changed as IssueSubmitResult.Rejected).error)
    }

    @Test
    fun writingANewTimeAnchorThroughPartialEdgesRequiresAPausedCursor() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 90_000L })
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = true)
        val submitted = workspace.submitIssue(
            IssueDraft(
                ReviewFixtures.VERSION_V1,
                timeMs = 1_500L,
                spatial = SpatialTarget.Region(0.2f, 0.2f, 0.6f, 0.6f),
                text = "混合意见",
            ),
            paused,
        )
        assertTrue(submitted is IssueSubmitResult.Accepted)
        val issueId = (submitted as IssueSubmitResult.Accepted).issue.issueId
        val before = workspace.exportState()

        val noCursor = workspace.updateIssueEdges(issueId, "改时刻", 2_000L, emptyMap())
        assertEquals(IssueInputError.NOT_PAUSED, (noCursor as IssueSubmitResult.Rejected).error)
        val unpaused = workspace.updateIssueEdges(
            issueId,
            "改时刻",
            2_000L,
            emptyMap(),
            PauseCursor(ReviewFixtures.VERSION_V1, 2_000L, isPaused = false),
        )
        assertEquals(IssueInputError.NOT_PAUSED, (unpaused as IssueSubmitResult.Rejected).error)
        val foreignCursor = workspace.updateIssueEdges(
            issueId,
            "改时刻",
            2_000L,
            emptyMap(),
            PauseCursor(ReviewFixtures.VERSION_V2, 2_000L, isPaused = true),
        )
        assertEquals(
            IssueInputError.CURSOR_VERSION_MISMATCH,
            (foreignCursor as IssueSubmitResult.Rejected).error,
        )
        assertEquals(before, workspace.exportState())

        // Keeping the stored timeMs never needs a cursor; writing a new one does.
        val kept = workspace.updateIssueEdges(issueId, "仅改文案", 1_500L, emptyMap())
        assertTrue(kept is IssueSubmitResult.Accepted)
        val captured = workspace.updateIssueEdges(
            issueId,
            "改时刻",
            2_000L,
            emptyMap(),
            PauseCursor(ReviewFixtures.VERSION_V1, 2_000L, isPaused = true),
        )
        assertTrue(captured is IssueSubmitResult.Accepted)
        assertEquals(2_000L, workspace.issue(issueId)!!.timeMs)
    }

    @Test
    fun singleEdgeEqualToItsOppositeEdgeIsRejectedAsZeroArea() {
        for ((viewportWidth, viewportHeight) in listOf(720 to 1280, 2100 to 900)) {
            val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { 95_000L })
            ReviewFixtures.openV1(workspace)
            assertTrue(
                workspace.setContentRect(ReviewFixtures.VERSION_V1, viewportWidth, viewportHeight) is
                    ContentRectResult.Bound,
            )
            val rect = workspace.contentRectFor(ReviewFixtures.VERSION_V1)!!
            val paused = PauseCursor(ReviewFixtures.VERSION_V1, 500L, isPaused = true)
            val submitted = workspace.submitIssue(
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    timeMs = 500L,
                    spatial = SpatialTarget.Region(rect.left, rect.top, rect.right, rect.bottom),
                    text = "整幅画面",
                ),
                paused,
            )
            assertTrue(submitted is IssueSubmitResult.Accepted)
            val issueId = (submitted as IssueSubmitResult.Accepted).issue.issueId
            val before = workspace.exportState()

            val collapsedHeight = workspace.updateIssueEdges(
                issueId,
                "零面积",
                500L,
                mapOf(SpatialEdge.TOP to rect.bottom),
            )
            assertEquals(
                "viewport ${viewportWidth}x${viewportHeight} must reject top == bottom",
                IssueInputError.REGION_INVALID,
                (collapsedHeight as IssueSubmitResult.Rejected).error,
            )
            val collapsedWidth = workspace.updateIssueEdges(
                issueId,
                "零面积",
                500L,
                mapOf(SpatialEdge.RIGHT to rect.left),
            )
            assertEquals(
                "viewport ${viewportWidth}x${viewportHeight} must reject left == right",
                IssueInputError.REGION_INVALID,
                (collapsedWidth as IssueSubmitResult.Rejected).error,
            )
            assertEquals(before, workspace.exportState())
            assertNotNull(ReviewWorkspace.fromJson(workspace.toJson()))
        }
    }
}
