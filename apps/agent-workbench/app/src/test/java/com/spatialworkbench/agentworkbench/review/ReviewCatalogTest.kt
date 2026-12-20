package com.spatialworkbench.agentworkbench.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
