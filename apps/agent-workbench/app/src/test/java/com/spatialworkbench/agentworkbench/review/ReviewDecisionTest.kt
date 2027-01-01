package com.spatialworkbench.agentworkbench.review

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewDecisionTest {
    @Test
    fun humanDecisionBindsToVersionAndDoesNotInheritOnSwitch() {
        var now = 60_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        ReviewFixtures.openV1(workspace)
        val initial = workspace.decisionFor(ReviewFixtures.VERSION_V1)
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, initial.status)
        assertEquals(0, initial.revision)
        assertNull(initial.actor)
        assertNull(initial.decidedAtMs)

        val needsChanges = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.NEEDS_CHANGES,
            ReviewFixtures.explicitHumanTrigger(),
            note = " 需重剪 ",
        )
        assertTrue(needsChanges is ReviewDecisionResult.Accepted)
        needsChanges as ReviewDecisionResult.Accepted
        assertEquals(ReviewFixtures.VERSION_V1, needsChanges.decision.versionId)
        assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, needsChanges.decision.status)
        assertEquals(ReviewDecisionActor.HUMAN_OPERATOR, needsChanges.decision.actor)
        assertEquals(60_000L, needsChanges.decision.decidedAtMs)
        assertEquals("需重剪", needsChanges.decision.note)
        assertEquals(1, needsChanges.decision.revision)

        now = 61_000L
        val approved = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(approved is ReviewDecisionResult.Accepted)
        approved as ReviewDecisionResult.Accepted
        assertEquals(ReviewDecisionStatus.APPROVED, approved.decision.status)
        assertEquals(2, approved.decision.revision)
        assertEquals(61_000L, approved.decision.decidedAtMs)
        assertNull(approved.decision.note)
        assertEquals(1, workspace.decisions().size)

        val switched = workspace.selectVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(switched is ReviewSelectionResult.Selected)
        val v2Initial = workspace.decisionFor(ReviewFixtures.VERSION_V2)
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, v2Initial.status)
        assertEquals(0, v2Initial.revision)
        assertNull(v2Initial.actor)
        assertEquals(ReviewDecisionStatus.APPROVED, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertEquals(2, workspace.decisionFor(ReviewFixtures.VERSION_V1).revision)

        val openedV2 = workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2)
        assertTrue(openedV2 is ReviewOpenResult.Opened)
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, workspace.decisionFor(ReviewFixtures.VERSION_V2).status)
        assertEquals(ReviewDecisionStatus.APPROVED, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)

        now = 62_000L
        val v2NeedsChanges = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V2,
            ReviewDecisionStatus.NEEDS_CHANGES,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(v2NeedsChanges is ReviewDecisionResult.Accepted)
        v2NeedsChanges as ReviewDecisionResult.Accepted
        assertEquals(1, v2NeedsChanges.decision.revision)
        assertEquals(ReviewDecisionStatus.APPROVED, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, workspace.decisionFor(ReviewFixtures.VERSION_V2).status)
        assertEquals(2, workspace.decisions().size)
    }

    @Test
    fun decisionRequiresExplicitHumanTriggerAndAutomatedReportsStaySeparate() {
        var now = 70_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        ReviewFixtures.openV1(workspace)

        val automated = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            HumanDecisionTrigger(
                actor = ReviewDecisionActor.AUTOMATED_QUALITY_REPORT,
                explicitConfirmation = true,
                channel = "automated",
            ),
        )
        assertTrue(automated is ReviewDecisionResult.Rejected)
        assertEquals(
            ReviewDecisionError.HUMAN_TRIGGER_REQUIRED,
            (automated as ReviewDecisionResult.Rejected).error,
        )

        val notConfirmed = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            HumanDecisionTrigger(
                actor = ReviewDecisionActor.HUMAN_OPERATOR,
                explicitConfirmation = false,
                channel = "explicit_ui",
            ),
        )
        assertTrue(notConfirmed is ReviewDecisionResult.Rejected)
        assertEquals(
            ReviewDecisionError.EXPLICIT_CONFIRMATION_REQUIRED,
            (notConfirmed as ReviewDecisionResult.Rejected).error,
        )

        val blankChannel = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            HumanDecisionTrigger(
                actor = ReviewDecisionActor.HUMAN_OPERATOR,
                explicitConfirmation = true,
                channel = "   ",
            ),
        )
        assertTrue(blankChannel is ReviewDecisionResult.Rejected)
        assertEquals(
            ReviewDecisionError.HUMAN_TRIGGER_REQUIRED,
            (blankChannel as ReviewDecisionResult.Rejected).error,
        )

        val unknown = workspace.setHumanDecision(
            "missing@v1",
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(unknown is ReviewDecisionResult.Rejected)
        assertEquals(
            ReviewDecisionError.UNKNOWN_VERSION,
            (unknown as ReviewDecisionResult.Rejected).error,
        )

        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertEquals(0, workspace.decisionFor(ReviewFixtures.VERSION_V1).revision)
        assertTrue(workspace.decisions().isEmpty())

        val report1 = workspace.recordAutomatedQualityReport(
            ReviewFixtures.VERSION_V1,
            "auto-1",
            "自动质量报告：画面偏暗",
        )
        assertTrue(report1 is AutomatedReportResult.Accepted)
        report1 as AutomatedReportResult.Accepted
        assertEquals("auto-1", report1.report.reportId)
        assertEquals(ReviewFixtures.VERSION_V1, report1.report.versionId)
        assertEquals(70_000L, report1.report.reportedAtMs)
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, report1.humanDecision.status)
        assertEquals(0, report1.humanDecision.revision)
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertTrue(workspace.decisions().isEmpty())
        assertEquals(1, workspace.automatedReportsFor(ReviewFixtures.VERSION_V1).size)

        now = 71_000L
        val human = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.NEEDS_CHANGES,
            ReviewFixtures.explicitHumanTrigger(),
            note = "人工判定",
        )
        assertTrue(human is ReviewDecisionResult.Accepted)
        val report2 = workspace.recordAutomatedQualityReport(
            ReviewFixtures.VERSION_V1,
            "auto-2",
            "自动质量报告：字幕越界",
        )
        assertTrue(report2 is AutomatedReportResult.Accepted)
        report2 as AutomatedReportResult.Accepted
        assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, report2.humanDecision.status)
        assertEquals(1, report2.humanDecision.revision)
        assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertEquals(2, workspace.automatedReportsFor(ReviewFixtures.VERSION_V1).size)

        val blankId = workspace.recordAutomatedQualityReport(ReviewFixtures.VERSION_V1, "   ", "摘要")
        assertTrue(blankId is AutomatedReportResult.Rejected)
        assertEquals(
            ReviewDecisionError.EMPTY_REPORT_ID,
            (blankId as AutomatedReportResult.Rejected).error,
        )
        val blankSummary = workspace.recordAutomatedQualityReport(ReviewFixtures.VERSION_V1, "auto-3", "   ")
        assertTrue(blankSummary is AutomatedReportResult.Rejected)
        assertEquals(
            ReviewDecisionError.EMPTY_REPORT_SUMMARY,
            (blankSummary as AutomatedReportResult.Rejected).error,
        )
        val duplicateReport = workspace.recordAutomatedQualityReport(ReviewFixtures.VERSION_V1, "auto-1", "重复")
        assertTrue(duplicateReport is AutomatedReportResult.Rejected)
        assertEquals(
            ReviewDecisionError.DUPLICATE_REPORT_ID,
            (duplicateReport as AutomatedReportResult.Rejected).error,
        )
        val unknownReport = workspace.recordAutomatedQualityReport("missing@v1", "auto-9", "未知")
        assertTrue(unknownReport is AutomatedReportResult.Rejected)
        assertEquals(
            ReviewDecisionError.UNKNOWN_VERSION,
            (unknownReport as AutomatedReportResult.Rejected).error,
        )
        assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertTrue(workspace.decisions().none { it.status == ReviewDecisionStatus.APPROVED })
    }

    @Test
    fun decisionsPersistAcrossFileStoreWithoutTouchingOriginalsOrTriggeringSideEffects() {
        val tempDir = Files.createTempDirectory("kr18-review-state-test").toFile()
        try {
            val original = File(tempDir, "original.mp4")
            val originalBytes = "synthetic-original-media-v1".toByteArray(Charsets.UTF_8)
            original.writeBytes(originalBytes)
            assertTrue(original.setLastModified(1_700_000_000_000L))
            val originalModified = original.lastModified()

            var now = 80_000L
            val dispatch = CountingDispatchPort()
            val sideEffects = CountingSideEffects()
            val workspace = ReviewFixtures.workspaceWithTwoVersions(
                clock = { now },
                dispatch = dispatch,
                sideEffects = sideEffects,
            )
            ReviewFixtures.openV1(workspace)
            assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)
            val issue = workspace.submitIssue(
                IssueDraft(
                    ReviewFixtures.VERSION_V1,
                    1_000L,
                    SpatialTarget.Region(0.1f, 0.1f, 0.4f, 0.4f),
                    "问题",
                ),
                PauseCursor(ReviewFixtures.VERSION_V1, 1_000L, isPaused = true),
            )
            assertTrue(issue is IssueSubmitResult.Accepted)
            now = 81_000L
            val submitted = workspace.submitChangeRequest("round-1", listOf("issue-1"))
            assertTrue(submitted is ChangeRequestSubmitResult.Accepted)
            val requestId = (submitted as ChangeRequestSubmitResult.Accepted).request.requestId
            assertTrue(
                workspace.attachTargetVersion(requestId, ReviewFixtures.VERSION_V2) is
                    ChangeRequestAttachResult.Attached,
            )
            now = 82_000L
            assertTrue(
                workspace.setHumanDecision(
                    ReviewFixtures.VERSION_V1,
                    ReviewDecisionStatus.APPROVED,
                    ReviewFixtures.explicitHumanTrigger(),
                    note = "人工确认通过",
                ) is ReviewDecisionResult.Accepted,
            )
            assertTrue(
                workspace.setHumanDecision(
                    ReviewFixtures.VERSION_V2,
                    ReviewDecisionStatus.NEEDS_CHANGES,
                    ReviewFixtures.explicitHumanTrigger(),
                ) is ReviewDecisionResult.Accepted,
            )
            assertTrue(
                workspace.recordAutomatedQualityReport(
                    ReviewFixtures.VERSION_V1,
                    "auto-1",
                    "自动报告",
                ) is AutomatedReportResult.Accepted,
            )
            assertEquals(0, sideEffects.totalCalls)

            val stateFile = File(tempDir, "review-state.json")
            val store = ReviewStateFileStore(stateFile)
            store.save(workspace.toJson())
            assertEquals(0, sideEffects.totalCalls)
            assertTrue(original.readBytes().contentEquals(originalBytes))
            assertEquals(originalModified, original.lastModified())
            assertEquals(
                setOf("original.mp4", "review-state.json"),
                tempDir.listFiles()?.map { it.name }?.toSet(),
            )

            val loaded = store.load()
            assertTrue(loaded != null)
            val restored = ReviewWorkspace.fromJson(
                loaded,
                clock = { now },
                remoteDispatch = dispatch,
                sideEffects = sideEffects,
            )
            assertTrue(restored != null)
            restored!!
            assertEquals(workspace.exportState(), restored.exportState())
            assertEquals(ReviewDecisionStatus.APPROVED, restored.decisionFor(ReviewFixtures.VERSION_V1).status)
            assertEquals(1, restored.decisionFor(ReviewFixtures.VERSION_V1).revision)
            assertEquals("人工确认通过", restored.decisionFor(ReviewFixtures.VERSION_V1).note)
            assertEquals(82_000L, restored.decisionFor(ReviewFixtures.VERSION_V1).decidedAtMs)
            assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, restored.decisionFor(ReviewFixtures.VERSION_V2).status)
            assertEquals(1, restored.decisionFor(ReviewFixtures.VERSION_V2).revision)
            assertEquals(ReviewFixtures.VERSION_V1, restored.selectedVersionId())
            assertEquals(1, restored.issuesForVersion(ReviewFixtures.VERSION_V1).size)
            assertEquals(
                ChangeRequestStatus.READY_FOR_COMPARISON,
                restored.changeRequest(requestId)?.status,
            )
            assertEquals(1, restored.automatedReportsFor(ReviewFixtures.VERSION_V1).size)

            val reloadedAgain = ReviewWorkspace.fromJson(
                store.load(),
                clock = { now },
                remoteDispatch = dispatch,
                sideEffects = sideEffects,
            )
            assertEquals(workspace.exportState(), reloadedAgain?.exportState())
            assertEquals(1, reloadedAgain?.decisionFor(ReviewFixtures.VERSION_V1)?.revision)
            assertEquals(1, reloadedAgain?.decisionFor(ReviewFixtures.VERSION_V2)?.revision)
            assertEquals(0, sideEffects.totalCalls)
            assertEquals(1, dispatch.calls)
            assertTrue(original.readBytes().contentEquals(originalBytes))
            assertEquals(originalModified, original.lastModified())
            assertEquals(
                setOf("original.mp4", "review-state.json"),
                tempDir.listFiles()?.map { it.name }?.toSet(),
            )

            val newWorkspace = ReviewWorkspace(clock = { now }, sideEffects = sideEffects)
            assertTrue(newWorkspace.registerWork(ReviewFixtures.twoVersionWork()) is WorkRegistrationResult.Accepted)
            assertTrue(
                newWorkspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is
                    ReviewOpenResult.Opened,
            )
            store.save(newWorkspace.toJson())
            val restoredSecond = ReviewWorkspace.fromJson(
                store.load(),
                clock = { now },
                sideEffects = sideEffects,
            )
            assertEquals(newWorkspace.exportState(), restoredSecond?.exportState())
            assertEquals(
                ReviewDecisionStatus.PENDING_REVIEW,
                restoredSecond?.decisionFor(ReviewFixtures.VERSION_V2)?.status,
            )
            assertEquals(0, restoredSecond?.decisionFor(ReviewFixtures.VERSION_V2)?.revision)
            assertTrue(original.readBytes().contentEquals(originalBytes))
            assertEquals(0, sideEffects.totalCalls)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun repeatedDecisionAndReopenStayIdempotentAndNeverInheritAcrossVersions() {
        var now = 90_000L
        val dispatch = CountingDispatchPort()
        val sideEffects = CountingSideEffects()
        val workspace = ReviewFixtures.workspaceWithTwoVersions(
            clock = { now },
            dispatch = dispatch,
            sideEffects = sideEffects,
        )
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V1) is ReviewOpenResult.Opened)

        val first = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
            note = "首次通过",
        )
        assertTrue(first is ReviewDecisionResult.Accepted)
        first as ReviewDecisionResult.Accepted
        assertFalse(first.reused)
        assertEquals(1, first.decision.revision)
        assertEquals(90_000L, first.decision.decidedAtMs)
        assertEquals("首次通过", first.decision.note)

        now = 91_000L
        // An exact replay (same status, note equal after trimming) is idempotent.
        val repeat = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
            note = " 首次通过 ",
        )
        assertTrue(repeat is ReviewDecisionResult.Accepted)
        repeat as ReviewDecisionResult.Accepted
        assertTrue(repeat.reused)
        assertEquals(first.decision, repeat.decision)
        assertEquals(1, repeat.decision.revision)
        assertEquals(90_000L, repeat.decision.decidedAtMs)
        assertEquals("首次通过", repeat.decision.note)
        assertEquals(1, workspace.decisions().size)

        // A changed note under the same status is a new human revision, never a dropped edit.
        val amended = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
            note = "补充：音量偏小",
        )
        assertTrue(amended is ReviewDecisionResult.Accepted)
        amended as ReviewDecisionResult.Accepted
        assertFalse(amended.reused)
        assertEquals(2, amended.decision.revision)
        assertEquals(91_000L, amended.decision.decidedAtMs)
        assertEquals("补充：音量偏小", amended.decision.note)
        assertEquals(amended.decision, workspace.decisionFor(ReviewFixtures.VERSION_V1))
        assertEquals(1, workspace.decisions().size)

        // Clearing the note again is a revision too; replaying the cleared state is idempotent.
        now = 92_000L
        val cleared = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
            note = "   ",
        )
        assertTrue(cleared is ReviewDecisionResult.Accepted && !cleared.reused)
        assertEquals(3, (cleared as ReviewDecisionResult.Accepted).decision.revision)
        assertNull(cleared.decision.note)
        val clearedReplay = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(clearedReplay is ReviewDecisionResult.Accepted && clearedReplay.reused)
        assertEquals(cleared.decision, (clearedReplay as ReviewDecisionResult.Accepted).decision)
        assertEquals(3, workspace.decisionFor(ReviewFixtures.VERSION_V1).revision)

        // Same-round packaging of repeated approvals also stays single-request.
        assertTrue(workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is ReviewOpenResult.Opened)
        val v2Initial = workspace.decisionFor(ReviewFixtures.VERSION_V2)
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, v2Initial.status)
        assertEquals(0, v2Initial.revision)
        assertNull(v2Initial.actor)
        assertEquals(ReviewDecisionStatus.APPROVED, workspace.decisionFor(ReviewFixtures.VERSION_V1).status)

        val v2Approve = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V2,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(v2Approve is ReviewDecisionResult.Accepted)
        val v2Repeat = workspace.setHumanDecision(
            ReviewFixtures.VERSION_V2,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(v2Repeat is ReviewDecisionResult.Accepted)
        assertTrue((v2Repeat as ReviewDecisionResult.Accepted).reused)
        assertEquals(1, v2Repeat.decision.revision)
        assertEquals(2, workspace.decisions().size)

        // Automated reports never flip or inherit a decision when versions switch.
        val report = workspace.recordAutomatedQualityReport(
            ReviewFixtures.VERSION_V1,
            "auto-v1",
            "自动报告不能代替人工",
        )
        assertTrue(report is AutomatedReportResult.Accepted)
        assertEquals(
            ReviewDecisionStatus.APPROVED,
            (report as AutomatedReportResult.Accepted).humanDecision.status,
        )
        assertEquals(0, dispatch.calls)
        assertEquals(0, sideEffects.totalCalls)
        assertEquals(0, sideEffects.publishCount)

        // Cold reload: both versions keep their own decision and neither inherits the other's.
        val reloaded = ReviewWorkspace.fromJson(
            workspace.toJson(),
            clock = { now },
            remoteDispatch = dispatch,
            sideEffects = sideEffects,
        )
        assertNotNull(reloaded)
        reloaded!!
        assertEquals(ReviewDecisionStatus.APPROVED, reloaded.decisionFor(ReviewFixtures.VERSION_V1).status)
        assertEquals(ReviewDecisionStatus.APPROVED, reloaded.decisionFor(ReviewFixtures.VERSION_V2).status)
        // The amended revision, not the first one, survives the reload.
        assertEquals(3, reloaded.decisionFor(ReviewFixtures.VERSION_V1).revision)
        assertNull(reloaded.decisionFor(ReviewFixtures.VERSION_V1).note)
        assertEquals(92_000L, reloaded.decisionFor(ReviewFixtures.VERSION_V1).decidedAtMs)
        assertEquals(1, reloaded.decisionFor(ReviewFixtures.VERSION_V2).revision)
        val reloadedReplay = reloaded.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
        )
        assertTrue(reloadedReplay is ReviewDecisionResult.Accepted && reloadedReplay.reused)
        now = 99_000L
        val reloadedAmend = reloaded.setHumanDecision(
            ReviewFixtures.VERSION_V1,
            ReviewDecisionStatus.APPROVED,
            ReviewFixtures.explicitHumanTrigger(),
            note = "重开后补充",
        )
        assertTrue(reloadedAmend is ReviewDecisionResult.Accepted && !reloadedAmend.reused)
        assertEquals(4, (reloadedAmend as ReviewDecisionResult.Accepted).decision.revision)
        assertEquals("重开后补充", reloadedAmend.decision.note)

        // A fresh third version added after approval never inherits an approved state.
        val v3 = ReviewFixtures.localVersion(
            workId = ReviewFixtures.WORK_ID,
            versionId = "work-demo@v3",
            versionNumber = 3,
            previousVersionId = ReviewFixtures.VERSION_V2,
            durationMs = 5_000L,
        )
        val reloadedState = reloaded.exportState()
        val work = reloadedState.works.single()
        val expanded = reloadedState.copy(works = listOf(work.copy(versions = work.versions + v3)))
        val withV3 = ReviewWorkspace(expanded, clock = { now }, remoteDispatch = dispatch, sideEffects = sideEffects)
        val v3Decision = withV3.decisionFor("work-demo@v3")
        assertEquals(ReviewDecisionStatus.PENDING_REVIEW, v3Decision.status)
        assertEquals(0, v3Decision.revision)
        assertNull(v3Decision.actor)
        assertEquals(
            ReviewDecisionStatus.APPROVED,
            withV3.decisionFor(ReviewFixtures.VERSION_V1).status,
        )
        assertEquals(0, sideEffects.totalCalls)
        assertEquals(0, dispatch.calls)
    }
}
