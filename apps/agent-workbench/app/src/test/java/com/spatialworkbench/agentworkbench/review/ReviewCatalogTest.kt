package com.spatialworkbench.agentworkbench.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewCatalogTest {
    @Test
    fun sameNameVersionsRemainDistinctAcrossListSwitchAndReopen() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val versions = workspace.listVersions(ReviewFixtures.WORK_ID)
        assertEquals(2, versions.size)
        assertEquals(listOf(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2), versions.map { it.versionId })
        assertEquals(ReviewFixtures.SHARED_DISPLAY_NAME, versions[0].displayName)
        assertEquals(versions[0].displayName, versions[1].displayName)
        assertEquals(2, versions.map { it.versionId }.toSet().size)
        assertEquals(2, versions.map { it.disambiguatedLabel }.toSet().size)
        assertTrue(versions[0].disambiguatedLabel.contains(ReviewFixtures.VERSION_V1))
        assertTrue(versions[1].disambiguatedLabel.contains(ReviewFixtures.VERSION_V2))
        assertTrue(versions[1].disambiguatedLabel.contains("local_synthetic"))
        assertEquals(4_000L, versions[0].durationMs)
        assertEquals(5_000L, versions[1].durationMs)
        assertEquals(ReviewFixtures.VERSION_V1, versions[1].previousVersionId)

        val opened1 = workspace.openFromTask("task-local-1")
        assertTrue(opened1 is ReviewOpenResult.Opened)
        opened1 as ReviewOpenResult.Opened
        assertEquals(ReviewFixtures.VERSION_V1, opened1.version.versionId)
        assertEquals("synthetic://kr18/work-demo/work-demo@v1.mp4", opened1.version.sourceRef)
        assertEquals(ReviewOrigin.LocalSynthetic(ReviewFixtures.VERSION_V1), opened1.version.origin)
        assertEquals("task-local-1", opened1.viaTaskId)
        assertFalse(opened1.wasAlreadyViewed)
        assertEquals(ReviewFixtures.VERSION_V1, workspace.selectedVersionId())
        assertTrue(workspace.isViewed(ReviewFixtures.VERSION_V1))
        assertFalse(workspace.isViewed(ReviewFixtures.VERSION_V2))

        val opened2 = workspace.openFromTask("task-local-2")
        assertTrue(opened2 is ReviewOpenResult.Opened)
        opened2 as ReviewOpenResult.Opened
        assertEquals(ReviewFixtures.VERSION_V2, opened2.version.versionId)
        assertEquals("synthetic://kr18/work-demo/work-demo@v2.mp4", opened2.version.sourceRef)
        assertEquals(ReviewFixtures.SHARED_DISPLAY_NAME, opened2.version.displayName)
        assertFalse(opened2.wasAlreadyViewed)
        assertEquals(ReviewFixtures.VERSION_V2, workspace.selectedVersionId())
        assertTrue(workspace.isViewed(ReviewFixtures.VERSION_V1))
        assertTrue(workspace.isViewed(ReviewFixtures.VERSION_V2))

        val reopened = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
        assertTrue(reopened is ReviewOpenResult.Opened)
        reopened as ReviewOpenResult.Opened
        assertEquals(ReviewFixtures.VERSION_V1, reopened.version.versionId)
        assertTrue(reopened.wasAlreadyViewed)
        assertEquals(ReviewFixtures.VERSION_V1, workspace.selectedVersionId())

        val selected = workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(selected is ReviewSelectionResult.Selected)
        selected as ReviewSelectionResult.Selected
        assertEquals(ReviewFixtures.VERSION_V2, selected.entry.versionId)
        assertEquals(ReviewFixtures.SHARED_DISPLAY_NAME, selected.entry.displayName)
        assertEquals(5_000L, selected.entry.durationMs)
        assertEquals(ReviewFixtures.VERSION_V2, workspace.selectedVersionId())

        val other = WorkRecord(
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
        assertTrue(workspace.registerWork(other) is WorkRegistrationResult.Accepted)
        val wrongWork = workspace.openVersion(ReviewFixtures.WORK_ID, "work-other@v1")
        assertTrue(wrongWork is ReviewOpenResult.Rejected)
        assertEquals(ReviewOpenError.VERSION_NOT_IN_WORK, (wrongWork as ReviewOpenResult.Rejected).error)
        val wrongSelection = workspace.selectVersion(ReviewFixtures.WORK_ID, "work-other@v1")
        assertTrue(wrongSelection is ReviewSelectionResult.Rejected)
        assertEquals(ReviewOpenError.VERSION_NOT_IN_WORK, (wrongSelection as ReviewSelectionResult.Rejected).error)
        val missingVersion = workspace.openVersion(ReviewFixtures.WORK_ID, "work-demo@missing")
        assertTrue(missingVersion is ReviewOpenResult.Rejected)
        assertEquals(ReviewOpenError.VERSION_NOT_FOUND, (missingVersion as ReviewOpenResult.Rejected).error)
        val missingWork = workspace.selectVersion("work-missing", ReviewFixtures.VERSION_V1)
        assertTrue(missingWork is ReviewSelectionResult.Rejected)
        assertEquals(ReviewOpenError.WORK_NOT_FOUND, (missingWork as ReviewSelectionResult.Rejected).error)
        assertTrue(workspace.listVersions("work-missing").isEmpty())

        val json = workspace.toJson()
        val restored = ReviewStateCodec.decode(json)
        assertEquals(workspace.exportState(), restored)
        val reloaded = ReviewWorkspace.fromJson(json)
        assertEquals(workspace.exportState(), reloaded?.exportState())
        assertEquals(
            workspace.listVersions(ReviewFixtures.WORK_ID),
            reloaded?.listVersions(ReviewFixtures.WORK_ID),
        )
        assertEquals(ReviewFixtures.VERSION_V2, reloaded?.selectedVersionId())
        val reopenedAfterReload = reloaded?.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
        assertTrue(reopenedAfterReload is ReviewOpenResult.Opened)
        assertEquals(
            ReviewFixtures.VERSION_V1,
            (reopenedAfterReload as ReviewOpenResult.Opened).version.versionId,
        )
    }

    @Test
    fun selectVersionAndDraftValidationRejectRemoteAndUnavailableVersions() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val remoteWork = WorkRecord(
            workId = "work-remote",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote", "work-remote@v1")),
        )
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
        val expiredWork = WorkRecord(
            workId = "work-expired",
            title = "过期版本作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-expired",
                    versionId = "work-expired@v1",
                    versionNumber = 1,
                    availability = VersionAvailability.EXPIRED,
                ),
            ),
        )
        assertTrue(workspace.registerWork(remoteWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.registerWork(missingWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.registerWork(expiredWork) is WorkRegistrationResult.Accepted)

        val selectedLocal = workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(selectedLocal is ReviewSelectionResult.Selected)
        assertEquals(ReviewFixtures.VERSION_V2, workspace.selectedVersionId())

        val remoteSelection = workspace.selectVersion("work-remote", "work-remote@v1")
        assertTrue(remoteSelection is ReviewSelectionResult.Rejected)
        assertEquals(
            ReviewOpenError.REMOTE_TASK_NOT_CONNECTED,
            (remoteSelection as ReviewSelectionResult.Rejected).error,
        )
        val missingSelection = workspace.selectVersion("work-missing", "work-missing@v1")
        assertTrue(missingSelection is ReviewSelectionResult.Rejected)
        assertEquals(
            ReviewOpenError.SOURCE_UNAVAILABLE,
            (missingSelection as ReviewSelectionResult.Rejected).error,
        )
        val expiredSelection = workspace.selectVersion("work-expired", "work-expired@v1")
        assertTrue(expiredSelection is ReviewSelectionResult.Rejected)
        assertEquals(
            ReviewOpenError.SOURCE_UNAVAILABLE,
            (expiredSelection as ReviewSelectionResult.Rejected).error,
        )
        assertEquals(ReviewFixtures.VERSION_V2, workspace.selectedVersionId())
        assertFalse(workspace.isViewed("work-remote@v1"))
        assertFalse(workspace.isViewed("work-missing@v1"))
        assertFalse(workspace.isViewed("work-expired@v1"))

        val remoteSubmit = workspace.submitIssue(
            IssueDraft("work-remote@v1", 100L, null, "远端意见"),
            PauseCursor("work-remote@v1", 100L, isPaused = true),
        )
        assertTrue(remoteSubmit is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.REMOTE_VERSION_NOT_CONNECTED,
            (remoteSubmit as IssueSubmitResult.Rejected).error,
        )
        val missingSubmit = workspace.submitIssue(
            IssueDraft("work-missing@v1", 100L, null, "缺失意见"),
            PauseCursor("work-missing@v1", 100L, isPaused = true),
        )
        assertTrue(missingSubmit is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.SOURCE_UNAVAILABLE,
            (missingSubmit as IssueSubmitResult.Rejected).error,
        )
        val expiredSubmit = workspace.submitIssue(
            IssueDraft("work-expired@v1", 100L, null, "过期意见"),
            PauseCursor("work-expired@v1", 100L, isPaused = true),
        )
        assertTrue(expiredSubmit is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.SOURCE_UNAVAILABLE,
            (expiredSubmit as IssueSubmitResult.Rejected).error,
        )
        assertTrue(workspace.state.issues.isEmpty())

        val craftedRemoteState = workspace.exportState().copy(
            selectedWorkId = "work-remote",
            selectedVersionId = "work-remote@v1",
        )
        val remoteSelectedWorkspace = ReviewWorkspace(craftedRemoteState)
        val craftedRemoteSubmit = remoteSelectedWorkspace.submitIssue(
            IssueDraft("work-remote@v1", 100L, null, "远端选中态意见"),
            PauseCursor("work-remote@v1", 100L, isPaused = true),
        )
        assertTrue(craftedRemoteSubmit is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.REMOTE_VERSION_NOT_CONNECTED,
            (craftedRemoteSubmit as IssueSubmitResult.Rejected).error,
        )
        val craftedMissingState = workspace.exportState().copy(
            selectedWorkId = "work-missing",
            selectedVersionId = "work-missing@v1",
        )
        val missingSelectedWorkspace = ReviewWorkspace(craftedMissingState)
        val craftedMissingSubmit = missingSelectedWorkspace.submitIssue(
            IssueDraft("work-missing@v1", 100L, null, "缺失选中态意见"),
            PauseCursor("work-missing@v1", 100L, isPaused = true),
        )
        assertTrue(craftedMissingSubmit is IssueSubmitResult.Rejected)
        assertEquals(
            IssueInputError.SOURCE_UNAVAILABLE,
            (craftedMissingSubmit as IssueSubmitResult.Rejected).error,
        )
    }

    @Test
    fun remoteTaskAndRemoteVersionNeverOpenOrMarkViewed() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val remoteWork = WorkRecord(
            workId = "work-remote",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote", "work-remote@v1")),
        )
        assertTrue(workspace.registerWork(remoteWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.linkRemoteTask("task-remote-1", "agent-1") is TaskLinkResult.Linked)

        val remoteOpened = workspace.openFromTask("task-remote-1")
        assertTrue(remoteOpened is ReviewOpenResult.Rejected)
        assertEquals(
            ReviewOpenError.REMOTE_TASK_NOT_CONNECTED,
            (remoteOpened as ReviewOpenResult.Rejected).error,
        )
        assertFalse(workspace.isViewed("work-remote@v1"))
        assertNull(workspace.selectedVersionId())

        val remoteVersions = workspace.listVersions("work-remote")
        assertEquals(1, remoteVersions.size)
        assertEquals(ReviewOriginKind.REMOTE_TASK, remoteVersions[0].origin.kind)
        val origin = remoteVersions[0].origin
        assertTrue(origin is ReviewOrigin.RemoteTask)
        assertFalse((origin as ReviewOrigin.RemoteTask).connected)

        val direct = workspace.openVersion("work-remote", "work-remote@v1")
        assertTrue(direct is ReviewOpenResult.Rejected)
        assertEquals(
            ReviewOpenError.REMOTE_TASK_NOT_CONNECTED,
            (direct as ReviewOpenResult.Rejected).error,
        )
        assertFalse(workspace.isViewed("work-remote@v1"))
        assertNull(workspace.selectedVersionId())

        val decision = workspace.setHumanDecision(
            "work-remote@v1",
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(decision is ReviewDecisionResult.Rejected)
        assertEquals(
            ReviewDecisionError.VERSION_UNAVAILABLE,
            (decision as ReviewDecisionResult.Rejected).error,
        )
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, workspace.decisionFor("work-remote@v1").status)

        val unknownTask = workspace.openFromTask("task-unknown")
        assertTrue(unknownTask is ReviewOpenResult.Rejected)
        assertEquals(ReviewOpenError.TASK_NOT_FOUND, (unknownTask as ReviewOpenResult.Rejected).error)

        val remoteTaskLink = workspace.state.taskLinks.firstOrNull { it.taskId == "task-remote-1" }
        assertTrue(remoteTaskLink is TaskWorkLink.RemoteTaskLink)
        assertEquals("agent-1", (remoteTaskLink as TaskWorkLink.RemoteTaskLink).agentId)
    }

    @Test
    fun unavailableVersionsCannotBeOpenedOrApproved() {
        val workspace = ReviewWorkspace()
        val availabilityList = listOf(
            VersionAvailability.MISSING,
            VersionAvailability.EXPIRED,
            VersionAvailability.UNREADABLE,
        )
        val versions = availabilityList.mapIndexed { index, availability ->
            ReviewFixtures.localVersion(
                workId = "work-unavailable",
                versionId = "work-unavailable@v${index + 1}",
                versionNumber = index + 1,
                availability = availability,
            )
        }
        val work = WorkRecord("work-unavailable", "不可用版本", versions)
        assertTrue(workspace.registerWork(work) is WorkRegistrationResult.Accepted)

        for (version in versions) {
            val opened = workspace.openVersion(work.workId, version.versionId)
            assertTrue(opened is ReviewOpenResult.Rejected)
            assertEquals(
                ReviewOpenError.SOURCE_UNAVAILABLE,
                (opened as ReviewOpenResult.Rejected).error,
            )
            assertFalse(workspace.isViewed(version.versionId))
            assertNull(workspace.selectedVersionId())

            val decision = workspace.setHumanDecision(
                version.versionId,
                ReviewDecisionStatus.APPROVED,
                ReviewFixtures.explicitHumanTrigger(),
            )
            assertTrue(decision is ReviewDecisionResult.Rejected)
            assertEquals(
                ReviewDecisionError.VERSION_UNAVAILABLE,
                (decision as ReviewDecisionResult.Rejected).error,
            )
            assertEquals(ReviewDecisionStatus.PENDING_REVIEW, workspace.decisionFor(version.versionId).status)
        }
        assertTrue(workspace.state.viewedVersionIds.isEmpty())
    }

    @Test
    fun catalogRejectsDuplicateIdsInvalidWorkAndBadTaskLinks() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()

        val duplicateWork = workspace.registerWork(ReviewFixtures.twoVersionWork())
        assertTrue(duplicateWork is WorkRegistrationResult.Rejected)
        assertEquals(CatalogError.DUPLICATE_WORK_ID, (duplicateWork as WorkRegistrationResult.Rejected).error)

        val duplicateVersion = workspace.registerWork(
            WorkRecord(
                workId = "work-other",
                title = "重复版本",
                versions = listOf(
                    ReviewFixtures.localVersion(
                        workId = "work-other",
                        versionId = ReviewFixtures.VERSION_V1,
                        versionNumber = 1,
                    ),
                ),
            ),
        )
        assertTrue(duplicateVersion is WorkRegistrationResult.Rejected)
        assertEquals(
            CatalogError.DUPLICATE_VERSION_ID,
            (duplicateVersion as WorkRegistrationResult.Rejected).error,
        )

        val blankTitle = workspace.registerWork(
            WorkRecord(
                workId = "work-invalid",
                title = " ",
                versions = listOf(
                    ReviewFixtures.localVersion(
                        workId = "work-invalid",
                        versionId = "work-invalid@v1",
                        versionNumber = 1,
                    ),
                ),
            ),
        )
        assertTrue(blankTitle is WorkRegistrationResult.Rejected)
        assertEquals(CatalogError.INVALID_WORK, (blankTitle as WorkRegistrationResult.Rejected).error)

        val blankDisplayName = workspace.registerWork(
            WorkRecord(
                workId = "work-invalid-2",
                title = "标题",
                versions = listOf(
                    ReviewFixtures.localVersion(
                        workId = "work-invalid-2",
                        versionId = "work-invalid-2@v1",
                        versionNumber = 1,
                        displayName = " ",
                    ),
                ),
            ),
        )
        assertTrue(blankDisplayName is WorkRegistrationResult.Rejected)
        assertEquals(CatalogError.INVALID_WORK, (blankDisplayName as WorkRegistrationResult.Rejected).error)

        val mismatchedWork = workspace.registerWork(
            WorkRecord(
                workId = "work-mismatch",
                title = "错配",
                versions = listOf(
                    ReviewFixtures.localVersion(
                        workId = "other-work",
                        versionId = "work-mismatch@v1",
                        versionNumber = 1,
                    ),
                ),
            ),
        )
        assertTrue(mismatchedWork is WorkRegistrationResult.Rejected)
        assertEquals(CatalogError.INVALID_WORK, (mismatchedWork as WorkRegistrationResult.Rejected).error)

        val duplicateTask = workspace.linkLocalTask("task-local-1", ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(duplicateTask is TaskLinkResult.Rejected)
        assertEquals(CatalogError.TASK_DUPLICATE, (duplicateTask as TaskLinkResult.Rejected).error)

        val blankTask = workspace.linkLocalTask("  ", ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
        assertTrue(blankTask is TaskLinkResult.Rejected)
        assertEquals(CatalogError.TASK_ID_REQUIRED, (blankTask as TaskLinkResult.Rejected).error)

        val missingWorkTask = workspace.linkLocalTask("task-x", "work-missing", ReviewFixtures.VERSION_V1)
        assertTrue(missingWorkTask is TaskLinkResult.Rejected)
        assertEquals(CatalogError.WORK_NOT_FOUND, (missingWorkTask as TaskLinkResult.Rejected).error)

        val missingVersionTask = workspace.linkLocalTask("task-x", ReviewFixtures.WORK_ID, "work-demo@missing")
        assertTrue(missingVersionTask is TaskLinkResult.Rejected)
        assertEquals(CatalogError.VERSION_NOT_FOUND, (missingVersionTask as TaskLinkResult.Rejected).error)

        val remoteWork = WorkRecord(
            workId = "work-remote",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote", "work-remote@v1")),
        )
        assertTrue(workspace.registerWork(remoteWork) is WorkRegistrationResult.Accepted)
        val remoteLocalLink = workspace.linkLocalTask("task-remote-local", "work-remote", "work-remote@v1")
        assertTrue(remoteLocalLink is TaskLinkResult.Rejected)
        assertEquals(
            CatalogError.ORIGIN_NOT_LOCAL_SYNTHETIC,
            (remoteLocalLink as TaskLinkResult.Rejected).error,
        )
        assertTrue(workspace.state.taskLinks.none { it.taskId == "task-remote-local" })
    }

    @Test
    fun versionSwitchEmitsExplicitDurationNoticeWithoutCrossVersionBinding() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val firstOpen = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
        assertTrue(firstOpen is ReviewOpenResult.Opened)
        assertNull((firstOpen as ReviewOpenResult.Opened).switchNotice)

        val openV2 = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(openV2 is ReviewOpenResult.Opened)
        val notice = (openV2 as ReviewOpenResult.Opened).switchNotice
        assertNotNull(notice)
        notice!!
        assertEquals(ReviewFixtures.VERSION_V1, notice.fromVersionId)
        assertEquals(ReviewFixtures.VERSION_V2, notice.toVersionId)
        assertEquals(4_000L, notice.durationBeforeMs)
        assertEquals(5_000L, notice.durationAfterMs)
        assertEquals(1_000L, notice.durationDeltaMs)
        assertEquals(TimeAlignment.UNAVAILABLE_DURATION_CHANGED, notice.timeAlignment)
        assertTrue(notice.requiresAttention)
        assertTrue(notice.message.contains("4000"))
        assertTrue(notice.message.contains("5000"))

        val reopenedSame = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(reopenedSame is ReviewOpenResult.Opened)
        assertNull((reopenedSame as ReviewOpenResult.Opened).switchNotice)

        val selectedV1 = workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
        assertTrue(selectedV1 is ReviewSelectionResult.Selected)
        selectedV1 as ReviewSelectionResult.Selected
        assertNotNull(selectedV1.switchNotice)
        assertEquals(ReviewFixtures.VERSION_V2, selectedV1.switchNotice?.fromVersionId)
        assertEquals(ReviewFixtures.VERSION_V1, selectedV1.switchNotice?.toVersionId)
        assertEquals(-1_000L, selectedV1.switchNotice?.durationDeltaMs)
        assertTrue(selectedV1.switchNotice?.requiresAttention == true)

        val sameDurationWorkspace = ReviewWorkspace()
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
            sameDurationWorkspace.registerWork(WorkRecord("work-equal", "等长两版", listOf(v1, v2))) is
                WorkRegistrationResult.Accepted,
        )
        assertTrue(sameDurationWorkspace.openVersion("work-equal", "work-equal@v1") is ReviewOpenResult.Opened)
        val equalSwitch = sameDurationWorkspace.openVersion("work-equal", "work-equal@v2")
        assertTrue(equalSwitch is ReviewOpenResult.Opened)
        val equalNotice = (equalSwitch as ReviewOpenResult.Opened).switchNotice
        assertNotNull(equalNotice)
        assertEquals(0L, equalNotice?.durationDeltaMs)
        assertEquals(TimeAlignment.EXACT, equalNotice?.timeAlignment)
        assertFalse(equalNotice?.requiresAttention == true)

        // Different works sharing a display name never cross-bind on switch.
        val otherWork = WorkRecord(
            workId = "work-twin",
            title = "同名其他作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-twin",
                    versionId = "work-twin@v1",
                    versionNumber = 1,
                    displayName = ReviewFixtures.SHARED_DISPLAY_NAME,
                ),
            ),
        )
        assertTrue(workspace.registerWork(otherWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.openVersion("work-twin", "work-twin@v1") is ReviewOpenResult.Opened)
        val twinNotice = (workspace.openVersion("work-twin", "work-twin@v1") as ReviewOpenResult.Opened).switchNotice
        assertNull(twinNotice)
        val backToDemo = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
        assertTrue(backToDemo is ReviewOpenResult.Opened)
        assertEquals(
            "work-twin@v1",
            (backToDemo as ReviewOpenResult.Opened).switchNotice?.fromVersionId,
        )
        assertEquals(ReviewFixtures.VERSION_V1, backToDemo.switchNotice?.toVersionId)
        assertEquals(ReviewFixtures.VERSION_V1, workspace.selectedVersionId())
    }

    @Test
    fun contentRectFitsLetterboxPillarboxAndExactViewports() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        fun bind(versionId: String, width: Int, height: Int): ContentRect {
            val result = workspace.setContentRect(versionId, width, height)
            assertTrue(result is ContentRectResult.Bound)
            return (result as ContentRectResult.Bound).binding.contentRect
        }

        val exact = bind(ReviewFixtures.VERSION_V1, 1280, 720)
        assertEquals(ContentRect(0f, 0f, 1f, 1f), exact)
        assertTrue(exact.containsPoint(0f, 0f))
        assertTrue(exact.containsPoint(1f, 1f))

        // 16:9 media in a 9:16 portrait viewport -> letterbox bars top and bottom.
        val letterboxed = bind(ReviewFixtures.VERSION_V1, 720, 1280)
        assertEquals(0f, letterboxed.left)
        assertEquals(1f, letterboxed.right)
        assertTrue(letterboxed.top > 0f)
        assertTrue(letterboxed.bottom < 1f)
        assertEquals(1f - letterboxed.top, letterboxed.bottom, 0.0001f)
        assertFalse(letterboxed.containsPoint(0.5f, 0.01f))
        assertTrue(letterboxed.containsPoint(0.5f, 0.5f))

        // 16:9 media in an ultra-wide 21:9 viewport -> pillarbox bars left and right.
        val pillarboxed = bind(ReviewFixtures.VERSION_V1, 2100, 900)
        assertEquals(0f, pillarboxed.top)
        assertEquals(1f, pillarboxed.bottom)
        assertTrue(pillarboxed.left > 0f)
        assertTrue(pillarboxed.right < 1f)
        assertFalse(pillarboxed.containsPoint(0.01f, 0.5f))
        assertTrue(pillarboxed.containsPoint(0.5f, 0.5f))

        // Version-specific media drives its own contentRect (never the other version's).
        assertTrue(workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewSelectionResult.Selected)
        assertEquals(letterboxed, bind(ReviewFixtures.VERSION_V2, 720, 1280))
        assertNull(ReviewViewportGeometry.fitRect(0, 720, 1280, 720))
        assertNull(ReviewViewportGeometry.fitRect(1280, 0, 1280, 720))
        assertNull(ReviewViewportGeometry.fitRect(1280, 720, 1280, -1))
    }

    @Test
    fun fitRectUsesDoubleArithmeticAndRejectsDegenerateResults() {
        // Integer division would collapse both aspects to 1 and report a full-frame rect.
        val nearSquare = ReviewViewportGeometry.fitRect(7, 5, 3, 2)
        assertNotNull(nearSquare)
        nearSquare!!
        assertTrue(nearSquare.left > 0f)
        assertEquals(1f - nearSquare.left, nearSquare.right, 0f)

        // Extremes stay finite and well ordered instead of degrading through Int arithmetic.
        val huge = ReviewViewportGeometry.fitRect(Int.MAX_VALUE, Int.MAX_VALUE - 1, 100, 100)
        assertNotNull(huge)
        huge!!
        assertTrue(huge.top > 0f && huge.top < 1e-6f)
        assertEquals(0f, huge.left, 0f)
        assertEquals(1f, huge.right, 0f)
        assertEquals(1f - huge.top, huge.bottom, 0f)

        // A picture whose active area rounds to zero extent is not a usable rectangle.
        assertNull(ReviewViewportGeometry.fitRect(Int.MAX_VALUE, 1, 1, 1))
        assertNull(ReviewViewportGeometry.fitRect(1, Int.MAX_VALUE, 1, 1))
    }

    @Test
    fun contentRectBindingIsVersionBoundAndRejectsMalformedViewports() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)

        // Nothing is bound until the caller supplies a viewport; no implicit full-frame fallback.
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        val landscape = workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720)
        assertEquals(
            ContentRectResult.Bound(VersionContentRect(ReviewFixtures.VERSION_V1, ContentRect(0f, 0f, 1f, 1f))),
            landscape,
        )
        assertEquals(ContentRect(0f, 0f, 1f, 1f), workspace.contentRectFor(ReviewFixtures.VERSION_V1))
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V2))

        val portrait = workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) as ContentRectResult.Bound
        assertTrue(portrait.binding.contentRect.top > 0.1f)
        assertEquals(portrait.binding.contentRect, workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        // Malformed viewports are explicit rejections and fail closed: every rebind attempt for the
        // selected version invalidates the previous rectangle before the new geometry is validated.
        val v1Paused = PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = true)
        val badViewports = listOf(
            0 to 720,
            1280 to 0,
            -1 to 720,
            1280 to -1,
            Int.MIN_VALUE to 720,
            1280 to Int.MIN_VALUE,
            Int.MAX_VALUE to 1,
        )
        for ((width, height) in badViewports) {
            assertEquals(
                ContentRect(0f, 0f, 1f, 1f),
                (workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) as ContentRectResult.Bound)
                    .binding.contentRect,
            )
            val rejectedViewport = workspace.setContentRect(ReviewFixtures.VERSION_V1, width, height)
            val rejectedError = (rejectedViewport as ContentRectResult.Rejected).error
            assertEquals(IssueInputError.CONTENT_RECT_INVALID, rejectedError)
            assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))
            // After a failed rebind clears the old rectangle, spatial writes are all rejected.
            val blockedSubmit = workspace.submitIssue(
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    spatial = SpatialTarget.Point(0.5f, 0.5f),
                    text = "非法重绑后提交",
                ),
                v1Paused,
            )
            assertEquals(
                IssueInputError.CONTENT_RECT_INVALID,
                (blockedSubmit as IssueSubmitResult.Rejected).error,
            )
        }
        // An unknown version is rejected without disturbing the selected version's binding.
        assertEquals(
            ContentRect(0f, 0f, 1f, 1f),
            (workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) as ContentRectResult.Bound)
                .binding.contentRect,
        )
        val unknown = workspace.setContentRect("missing@v1", 1280, 720)
        assertEquals(IssueInputError.UNKNOWN_VERSION, (unknown as ContentRectResult.Rejected).error)
        assertEquals(ContentRect(0f, 0f, 1f, 1f), workspace.contentRectFor(ReviewFixtures.VERSION_V1))
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 720, 1280) is ContentRectResult.Bound)
        assertEquals(portrait.binding.contentRect, workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        // Another version's rectangle cannot be bound while V1 is selected and never pollutes it.
        val otherVersion = workspace.setContentRect(ReviewFixtures.VERSION_V2, 720, 1280)
        assertEquals(IssueInputError.VERSION_NOT_SELECTED, (otherVersion as ContentRectResult.Rejected).error)
        assertEquals(portrait.binding.contentRect, workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        // Switching versions invalidates the binding; V2 then binds its own rectangle.
        assertTrue(workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewSelectionResult.Selected)
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))
        val v2Bound = workspace.setContentRect(ReviewFixtures.VERSION_V2, 2100, 900)
        assertTrue(v2Bound is ContentRectResult.Bound)
        assertEquals(ReviewFixtures.VERSION_V2, (v2Bound as ContentRectResult.Bound).binding.versionId)
        assertTrue(workspace.contentRectFor(ReviewFixtures.VERSION_V2)!!.left > 0f)

        // Re-selecting the version already selected keeps its binding; reopening V1 drops V2's.
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewOpenResult.Opened)
        assertNotNull(workspace.contentRectFor(ReviewFixtures.VERSION_V2))
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V2))
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))

        // Binding survives a rejected open that leaves the selection untouched.
        val rebound = workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720)
        assertTrue(rebound is ContentRectResult.Bound)
        assertTrue(workspace.openVersion("work-demo", "missing@v1") is ReviewOpenResult.Rejected)
        assertNotNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))
    }

    @Test
    fun versionIdsWithLeadingOrTrailingWhitespaceAreRejectedEverywhere() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)

        // " v " is not an alias of "v": it cannot be registered next to it.
        val padded = WorkRecord(
            workId = "work-padded",
            title = "带空白版本",
            versions = listOf(
                ReviewFixtures.localVersion(workId = "work-padded", versionId = "work-padded@v1", versionNumber = 1),
                ReviewFixtures.localVersion(workId = "work-padded", versionId = " work-padded@v1 ", versionNumber = 2),
            ),
        )
        val rejected = workspace.registerWork(padded)
        assertTrue(rejected is WorkRegistrationResult.Rejected)
        assertEquals(CatalogError.INVALID_WORK, (rejected as WorkRegistrationResult.Rejected).error)
        assertTrue(rejected.detail.contains("whitespace"))
        assertTrue(workspace.listWorks().none { it.workId == "work-padded" })

        for (badId in listOf(" work-padded@v1", "work-padded@v1\t", "\nwork-padded@v1")) {
            val single = WorkRecord(
                workId = "work-padded",
                title = "带空白版本",
                versions = listOf(
                    ReviewFixtures.localVersion(workId = "work-padded", versionId = badId, versionNumber = 1),
                ),
            )
            assertTrue(workspace.registerWork(single) is WorkRegistrationResult.Rejected)
        }
        assertTrue(workspace.listWorks().none { it.workId == "work-padded" })

        // Lookups by a padded id never resolve to the unpadded version.
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, " ${ReviewFixtures.VERSION_V1} ") is ReviewOpenResult.Rejected)
        assertEquals(ReviewFixtures.VERSION_V1, workspace.selectedVersionId())
        assertTrue(
            workspace.selectVersion(ReviewFixtures.WORK_ID, " ${ReviewFixtures.VERSION_V1} ") is
                ReviewSelectionResult.Rejected,
        )
        assertNull(workspace.version(" ${ReviewFixtures.VERSION_V1} "))
        val paddedDecision = workspace.setHumanDecision(
            " ${ReviewFixtures.VERSION_V1} ",
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        // A decision is a new write: the padded id is refused as illegal, not resolved as unknown.
        assertEquals(
            ReviewDecisionError.VERSION_ID_INVALID,
            (paddedDecision as ReviewDecisionResult.Rejected).error,
        )
        assertTrue(workspace.decisions().isEmpty())
    }

    @Test
    fun controlAndInvisibleCodePointsAreRejectedForNewRegistrationsAndNewBindings() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)
        val invisible = listOf(
            "\u0000", "\u0009", "\u000A", "\u000D", "\u001F", "\u007F", "\u0085", "\u009F",
            "\u00AD", "\u200B", "\u200E", "\u202E", "\u2060", "\u2066", "\u2069", "\uFEFF",
            "\u3164", "\u2800", "\uE0001", "\uD800",
        )
        for (codePoint in invisible) {
            val versionId = "work-invisible$codePoint@v1"
            val rejected = workspace.registerWork(
                WorkRecord(
                    workId = "work-invisible",
                    title = "控制符作品",
                    versions = listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-invisible",
                            versionId = versionId,
                            versionNumber = 1,
                        ),
                    ),
                ),
            )
            assertTrue("registerWork must reject versionId $codePoint", rejected is WorkRegistrationResult.Rejected)
            assertEquals(CatalogError.INVALID_WORK, (rejected as WorkRegistrationResult.Rejected).error)

            val workRejected = workspace.registerWork(
                WorkRecord(
                    workId = "work-invisible$codePoint",
                    title = "控制符作品",
                    versions = listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-invisible$codePoint",
                            versionId = "work-invisible@v1",
                            versionNumber = 1,
                        ),
                    ),
                ),
            )
            assertTrue("registerWork must reject workId $codePoint", workRejected is WorkRegistrationResult.Rejected)

            val linkRejected = workspace.linkLocalTask(
                "task-invisible",
                ReviewFixtures.WORK_ID,
                "${ReviewFixtures.VERSION_V1}$codePoint",
            )
            assertTrue("linkLocalTask must reject $codePoint", linkRejected is TaskLinkResult.Rejected)
            assertEquals(CatalogError.INVALID_WORK, (linkRejected as TaskLinkResult.Rejected).error)

            val rectRejected = workspace.setContentRect("${ReviewFixtures.VERSION_V1}$codePoint", 1280, 720)
            assertTrue("setContentRect must reject $codePoint", rectRejected is ContentRectResult.Rejected)
            assertEquals(
                IssueInputError.VERSION_ID_INVALID,
                (rectRejected as ContentRectResult.Rejected).error,
            )

            val draftRejected = workspace.submitIssue(
                IssueDraft(
                    versionId = "${ReviewFixtures.VERSION_V1}$codePoint",
                    timeMs = 10L,
                    spatial = null,
                    text = "控制符草稿",
                ),
                PauseCursor("${ReviewFixtures.VERSION_V1}$codePoint", 0L, isPaused = true),
            )
            assertTrue("submitIssue must reject $codePoint", draftRejected is IssueSubmitResult.Rejected)
            assertEquals(
                IssueInputError.VERSION_ID_INVALID,
                (draftRejected as IssueSubmitResult.Rejected).error,
            )
        }
        assertTrue(workspace.listWorks().none { it.workId.startsWith("work-invisible") })
        assertEquals(2, workspace.state.taskLinks.size)
        assertNull(workspace.contentRectFor(ReviewFixtures.VERSION_V1))
    }

    /** Legacy v1 snapshot whose selected version carries a padded id; decode must stay compatible. */
    private fun legacyPaddedWorkspace(): ReviewWorkspace {
        val paddedVersionId = " v "
        val work = WorkRecord(
            workId = "work-legacy",
            title = "旧快照作品",
            versions = listOf(
                ReviewFixtures.localVersion(workId = "work-legacy", versionId = paddedVersionId, versionNumber = 1),
                ReviewFixtures.localVersion(workId = "work-legacy", versionId = "work-legacy@v2", versionNumber = 2),
            ),
        )
        val issue = ReviewIssue(
            issueId = "issue-legacy",
            versionId = paddedVersionId,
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
            sourceVersionId = paddedVersionId,
            roundId = "round-legacy",
            idempotencyKey = "work-legacy|$paddedVersionId|round-legacy",
            issueIds = listOf("issue-legacy"),
            status = ChangeRequestStatus.WAITING_FOR_NEW_VERSION,
            createdAtMs = 2_000L,
        )
        val raw = ReviewStateCodec.encode(
            ReviewState(
                works = listOf(work),
                selectedWorkId = "work-legacy",
                selectedVersionId = paddedVersionId,
                viewedVersionIds = listOf(paddedVersionId),
                issues = listOf(issue),
                changeRequests = listOf(request),
                nextIssueSeq = 2,
            ),
        )
        val workspace = ReviewWorkspace.fromJson(raw, clock = { 5_000L })
        assertNotNull("legacy padded snapshot must still decode", workspace)
        return workspace!!
    }

    @Test
    fun legacyIllegalVersionIdsAreRefusedByEveryNewWriteEntry() {
        val workspace = legacyPaddedWorkspace()
        val padded = " v "
        // Read-only lookups by the original id keep working.
        assertEquals(padded, workspace.selectedVersionId())
        assertNotNull(workspace.version(padded))
        assertEquals("旧意见", workspace.issue("issue-legacy")?.text)
        assertEquals(0, workspace.decisionFor(padded).revision)
        assertNotNull(ReviewWorkspace.fromJson(workspace.toJson()))
        val before = workspace.exportState()

        val note = workspace.updateIssueNote("issue-legacy", "改文字")
        assertEquals(IssueInputError.VERSION_ID_INVALID, (note as IssueSubmitResult.Rejected).error)
        val edges = workspace.updateIssueEdges("issue-legacy", "改文字", 100L, emptyMap())
        assertEquals(IssueInputError.VERSION_ID_INVALID, (edges as IssueSubmitResult.Rejected).error)
        val request = workspace.submitChangeRequest("round-legacy", listOf("issue-legacy"))
        assertEquals(
            ChangeRequestError.VERSION_ID_INVALID,
            (request as ChangeRequestSubmitResult.Rejected).error,
        )
        val attachSource = workspace.attachTargetVersion("cr-legacy", "work-legacy@v2")
        assertEquals(
            ChangeRequestError.VERSION_ID_INVALID,
            (attachSource as ChangeRequestAttachResult.Rejected).error,
        )
        val attachTarget = workspace.attachTargetVersion("cr-legacy", " v2 ")
        assertEquals(
            ChangeRequestError.VERSION_ID_INVALID,
            (attachTarget as ChangeRequestAttachResult.Rejected).error,
        )
        val decision = workspace.setHumanDecision(
            padded,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertEquals(ReviewDecisionError.VERSION_ID_INVALID, (decision as ReviewDecisionResult.Rejected).error)
        val report = workspace.recordAutomatedQualityReport(padded, "auto-1", "摘要")
        assertEquals(ReviewDecisionError.VERSION_ID_INVALID, (report as AutomatedReportResult.Rejected).error)

        // Every refusal leaves state, revision and the on-disk snapshot untouched.
        assertEquals(before, workspace.exportState())
        assertNotNull(ReviewWorkspace.fromJson(workspace.toJson()))
    }

    @Test
    fun invisibleFillersAndIsolatedSurrogatesAreRefusedForEveryNewWriteIdentifier() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        ReviewFixtures.openV1(workspace)
        val paused = PauseCursor(ReviewFixtures.VERSION_V1, 100L, isPaused = true)
        for (bad in listOf("\uD800", "\uDC00", "\u115F", "\u1160", "\uFFA0")) {
            val task = workspace.linkLocalTask("task$bad", ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1)
            assertEquals(CatalogError.TASK_ID_INVALID, (task as TaskLinkResult.Rejected).error)
            val remote = workspace.linkRemoteTask("task$bad")
            assertEquals(CatalogError.TASK_ID_INVALID, (remote as TaskLinkResult.Rejected).error)
            val issue = workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "非法 ID"),
                paused,
                issueId = "x$bad",
            )
            assertEquals(IssueInputError.ISSUE_ID_INVALID, (issue as IssueSubmitResult.Rejected).error)
            val round = workspace.submitChangeRequest("round$bad", listOf("issue-1"))
            assertEquals(
                ChangeRequestError.ROUND_ID_INVALID,
                (round as ChangeRequestSubmitResult.Rejected).error,
            )
            val report = workspace.recordAutomatedQualityReport(ReviewFixtures.VERSION_V1, "auto$bad", "摘要")
            assertEquals(ReviewDecisionError.REPORT_ID_INVALID, (report as AutomatedReportResult.Rejected).error)
        }
        assertEquals(2, workspace.state.taskLinks.size)
        assertTrue(workspace.state.issues.isEmpty())
        assertTrue(workspace.changeRequests().isEmpty())
        assertTrue(workspace.automatedReportsFor(ReviewFixtures.VERSION_V1).isEmpty())

        // "x?" and an isolated-surrogate id collapse into the same bytes once persisted as UTF-8;
        // the surrogate never enters the state, so the archive stays distinct and decodable.
        val plain = workspace.submitIssue(
            IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "问号 ID"),
            paused,
            issueId = "x?",
        )
        assertTrue(plain is IssueSubmitResult.Accepted)
        for (surrogate in listOf("x\uD800", "x\uDC00")) {
            val rejected = workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V1, 100L, null, "孤立代理"),
                paused,
                issueId = surrogate,
            )
            assertEquals(IssueInputError.ISSUE_ID_INVALID, (rejected as IssueSubmitResult.Rejected).error)
        }
        val reloaded = ReviewWorkspace.fromJson(workspace.toJson())
        assertNotNull("the archive must stay decodable", reloaded)
        assertEquals(
            listOf("x?"),
            reloaded!!.issuesForVersion(ReviewFixtures.VERSION_V1).map { it.issueId },
        )
    }

    @Test
    fun embeddedRemoteTaskAndAgentIdentifiersAreValidatedCodePointWise() {
        val workspace = ReviewFixtures.workspaceWithTwoVersions()
        val bad = listOf("\uD800", "\uDC00", "\u200B", "\u115F", "\u1160", "\u2800", "\u3164", "\uFFA0", " x ")
        for ((index, codePoint) in bad.withIndex()) {
            val taskWork = WorkRecord(
                workId = "work-remote-task-$index",
                title = "远端任务作品",
                versions = listOf(
                    ReviewFixtures.remoteVersion(
                        workId = "work-remote-task-$index",
                        versionId = "work-remote-task-$index@v1",
                        taskId = "task$codePoint",
                    ),
                ),
            )
            val taskRejected = workspace.registerWork(taskWork)
            assertTrue("registerWork must reject remote taskId $codePoint", taskRejected is WorkRegistrationResult.Rejected)
            assertEquals(CatalogError.INVALID_WORK, (taskRejected as WorkRegistrationResult.Rejected).error)

            val agentWork = WorkRecord(
                workId = "work-remote-agent-$index",
                title = "远端任务作品",
                versions = listOf(
                    ReviewFixtures.remoteVersion(
                        workId = "work-remote-agent-$index",
                        versionId = "work-remote-agent-$index@v1",
                        agentId = "agent$codePoint",
                    ),
                ),
            )
            assertTrue(
                "registerWork must reject remote agentId $codePoint",
                workspace.registerWork(agentWork) is WorkRegistrationResult.Rejected,
            )

            val link = workspace.linkRemoteTask("task-agent-$index", "agent$codePoint")
            assertTrue(link is TaskLinkResult.Rejected)
            assertEquals(CatalogError.TASK_ID_INVALID, (link as TaskLinkResult.Rejected).error)
        }
        assertTrue(workspace.listWorks().none { it.workId.startsWith("work-remote") })
        assertEquals(2, workspace.state.taskLinks.size)

        val legalWork = WorkRecord(
            workId = "work-remote-legal",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote-legal", "work-remote-legal@v1")),
        )
        assertTrue(workspace.registerWork(legalWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.linkRemoteTask("task-remote-legal", "agent-legal") is TaskLinkResult.Linked)
    }
}
