package com.spatialworkbench.agentworkbench.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPersistenceCodecTest {
    private fun buildFullWorkspace(): ReviewWorkspace {
        var now = 90_000L
        val workspace = ReviewFixtures.workspaceWithTwoVersions(clock = { now })
        val remoteWork = WorkRecord(
            workId = "work-remote",
            title = "远端任务作品",
            versions = listOf(ReviewFixtures.remoteVersion("work-remote", "work-remote@v1")),
        )
        assertTrue(workspace.registerWork(remoteWork) is WorkRegistrationResult.Accepted)
        assertTrue(workspace.linkRemoteTask("task-remote-1", "agent-1") is TaskLinkResult.Linked)
        ReviewFixtures.openV1(workspace)
        assertTrue(workspace.setContentRect(ReviewFixtures.VERSION_V1, 1280, 720) is ContentRectResult.Bound)

        val region = SpatialTarget.Region(0.11111111f, 0.22222222f, 0.8888889f, 0.9999999f)
        val point = SpatialTarget.Point(0.12345679f, 0.8765432f)
        assertTrue(
            workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V1, 1_500L, region, "区域问题"),
                PauseCursor(ReviewFixtures.VERSION_V1, 1_500L, isPaused = true),
            ) is IssueSubmitResult.Accepted,
        )
        assertTrue(
            workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V1, null, point, "点问题"),
                PauseCursor(ReviewFixtures.VERSION_V1, 0L, isPaused = false),
            ) is IssueSubmitResult.Accepted,
        )

        now = 91_000L
        val submitted = workspace.submitChangeRequest("round-1", listOf("issue-1", "issue-2"))
        assertTrue(submitted is ChangeRequestSubmitResult.Accepted)
        val requestId = (submitted as ChangeRequestSubmitResult.Accepted).request.requestId
        assertTrue(
            workspace.attachTargetVersion(requestId, ReviewFixtures.VERSION_V2) is
                ChangeRequestAttachResult.Attached,
        )
        now = 92_000L
        assertTrue(
            workspace.submitChangeRequest("round-2", listOf("issue-2")) is
                ChangeRequestSubmitResult.Accepted,
        )

        now = 93_000L
        assertTrue(
            workspace.openVersion(ReviewFixtures.WORK_ID, ReviewFixtures.VERSION_V2) is
                ReviewOpenResult.Opened,
        )
        assertTrue(
            workspace.submitIssue(
                IssueDraft(ReviewFixtures.VERSION_V2, 500L, null, "v2 问题"),
                PauseCursor(ReviewFixtures.VERSION_V2, 500L, isPaused = true),
            ) is IssueSubmitResult.Accepted,
        )

        now = 94_000L
        assertTrue(
            workspace.setHumanDecision(
                ReviewFixtures.VERSION_V1,
                ReviewDecisionStatus.NEEDS_CHANGES,
                ReviewFixtures.explicitHumanTrigger(),
                note = "需修改",
            ) is ReviewDecisionResult.Accepted,
        )
        now = 95_000L
        assertTrue(
            workspace.setHumanDecision(
                ReviewFixtures.VERSION_V2,
                ReviewDecisionStatus.APPROVED,
                ReviewFixtures.explicitHumanTrigger(),
            ) is ReviewDecisionResult.Accepted,
        )
        assertTrue(
            workspace.recordAutomatedQualityReport(
                ReviewFixtures.VERSION_V1,
                "auto-1",
                "自动报告摘要",
            ) is AutomatedReportResult.Accepted,
        )
        assertTrue(
            workspace.recordAutomatedQualityReport(
                ReviewFixtures.VERSION_V2,
                "auto-2",
                "第二份自动报告",
            ) is AutomatedReportResult.Accepted,
        )
        return workspace
    }

    @Test
    fun emptyAndFullStateRoundTripDeterministically() {
        val emptyJson = ReviewWorkspace().toJson()
        assertTrue(emptyJson.contains("\"version\":1"))
        assertEquals(ReviewState(), ReviewStateCodec.decode(emptyJson))
        assertEquals(ReviewState(), ReviewWorkspace.fromJson(emptyJson)?.exportState())

        val workspace = buildFullWorkspace()
        val state = workspace.exportState()
        assertEquals(2, state.works.size)
        assertEquals(3, state.taskLinks.size)
        assertEquals(listOf(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V2), state.viewedVersionIds)
        assertEquals(ReviewFixtures.VERSION_V2, state.selectedVersionId)
        assertEquals(3, state.issues.size)
        assertEquals(2, state.changeRequests.size)
        assertEquals(2, state.decisions.size)
        assertEquals(2, state.automatedReports.size)
        assertEquals(4, state.nextIssueSeq)

        val json = workspace.toJson()
        val decoded = ReviewStateCodec.decode(json)
        assertEquals(state, decoded)
        assertNotNull(decoded)
        val reencoded = ReviewStateCodec.encode(decoded!!)
        assertEquals(json, reencoded)
        assertEquals(state, ReviewWorkspace.fromJson(json)?.exportState())

        val regionIssue = decoded.issues.first { it.issueId == "issue-1" }
        assertEquals(
            SpatialTarget.Region(0.11111111f, 0.22222222f, 0.8888889f, 0.9999999f),
            regionIssue.spatial,
        )
        assertEquals(1_500L, regionIssue.timeMs)
        val pointIssue = decoded.issues.first { it.issueId == "issue-2" }
        assertEquals(SpatialTarget.Point(0.12345679f, 0.8765432f), pointIssue.spatial)
        assertNull(pointIssue.timeMs)
        val v2Issue = decoded.issues.first { it.versionId == ReviewFixtures.VERSION_V2 }
        assertEquals("issue-3", v2Issue.issueId)
        assertEquals(500L, v2Issue.timeMs)

        val ready = decoded.changeRequests.first { it.status == ChangeRequestStatus.READY_FOR_COMPARISON }
        assertEquals(ReviewFixtures.VERSION_V2, ready.targetVersionId)
        assertEquals(ReviewFixtures.VERSION_V1, ready.sourceVersionId)
        assertEquals(listOf(1, 3), ready.comparison?.changedSampleIndices)
        assertEquals(TimeAlignment.UNAVAILABLE_DURATION_CHANGED, ready.comparison?.timeAlignment)
        assertEquals(RemoteDispatchStatus.NOT_IMPLEMENTED_UPSTREAM, ready.remoteDispatchStatus)
        assertEquals(RemoteReceiptStatus.NOT_AVAILABLE_UPSTREAM, ready.remoteReceiptStatus)
        val waiting = decoded.changeRequests.first { it.status == ChangeRequestStatus.WAITING_FOR_NEW_VERSION }
        assertEquals("round-2", waiting.roundId)
        assertNull(waiting.targetVersionId)
        assertNull(waiting.comparison)

        val v1Decision = decoded.decisions.first { it.versionId == ReviewFixtures.VERSION_V1 }
        assertEquals(ReviewDecisionStatus.NEEDS_CHANGES, v1Decision.status)
        assertEquals(ReviewDecisionActor.HUMAN_OPERATOR, v1Decision.actor)
        assertEquals(94_000L, v1Decision.decidedAtMs)
        assertEquals("需修改", v1Decision.note)
        assertEquals(1, v1Decision.revision)
        val v2Decision = decoded.decisions.first { it.versionId == ReviewFixtures.VERSION_V2 }
        assertEquals(ReviewDecisionStatus.APPROVED, v2Decision.status)
        assertEquals(95_000L, v2Decision.decidedAtMs)
        assertNull(v2Decision.note)

        val remoteTaskLink = decoded.taskLinks.filterIsInstance<TaskWorkLink.RemoteTaskLink>().single()
        assertEquals("task-remote-1", remoteTaskLink.taskId)
        assertEquals("agent-1", remoteTaskLink.agentId)
        val localLinks = decoded.taskLinks.filterIsInstance<TaskWorkLink.LocalTask>()
        assertEquals(2, localLinks.size)
        assertTrue(localLinks.any { it.taskId == "task-local-1" && it.versionId == ReviewFixtures.VERSION_V1 })
        assertTrue(localLinks.any { it.taskId == "task-local-2" && it.versionId == ReviewFixtures.VERSION_V2 })
    }

    @Test
    fun decodeRejectsMalformedPayloadsAndUnknownWireIds() {
        assertNull(ReviewStateCodec.decode(null))
        assertNull(ReviewStateCodec.decode(""))
        assertNull(ReviewStateCodec.decode("   "))
        assertNull(ReviewStateCodec.decode("not-json"))
        assertNull(ReviewStateCodec.decode("[]"))
        assertNull(ReviewStateCodec.decode("{}"))
        assertNull(ReviewStateCodec.decode("null"))
        assertNull(ReviewWorkspace.fromJson("{"))

        val valid = buildFullWorkspace().toJson()
        assertTrue(valid.contains("\"nextIssueSeq\":4"))
        assertNull(ReviewStateCodec.decode(valid.dropLast(1)))
        assertNull(ReviewStateCodec.decode("$valid trailing"))
        assertNull(ReviewStateCodec.decode(valid.replace("\"version\":1", "\"version\":2")))
        assertNull(ReviewStateCodec.decode(valid.replace("\"version\":1", "\"version\":\"1\"")))
        assertNull(ReviewStateCodec.decode(valid.replace("\"nextIssueSeq\":4", "\"unusedField\":4")))

        assertNull(ReviewStateCodec.decode(valid.replace("\"status\":\"approved\"", "\"status\":\"bogus\"")))
        assertNull(
            ReviewStateCodec.decode(
                valid.replace("\"status\":\"ready_for_comparison\"", "\"status\":\"sent\""),
            ),
        )
        assertNull(
            ReviewStateCodec.decode(
                valid.replace("\"availability\":\"available\"", "\"availability\":\"maybe\""),
            ),
        )
        assertNull(
            ReviewStateCodec.decode(
                valid.replace("\"kind\":\"local_synthetic\"", "\"kind\":\"cloud\""),
            ),
        )
        assertNull(ReviewStateCodec.decode(valid.replace("\"kind\":\"region\"", "\"kind\":\"blob\"")))
        assertNull(
            ReviewStateCodec.decode(
                valid.replace(
                    "\"timeAlignment\":\"unavailable_duration_changed\"",
                    "\"timeAlignment\":\"shifted\"",
                ),
            ),
        )
        assertNull(
            ReviewStateCodec.decode(
                valid.replace(
                    "\"remoteDispatchStatus\":\"not_implemented_upstream\"",
                    "\"remoteDispatchStatus\":\"sent\"",
                ),
            ),
        )
        assertNull(
            ReviewStateCodec.decode(
                valid.replace("\"timeMs\":1500", "\"timeMs\":\"1500\""),
            ),
        )
        assertNull(
            ReviewStateCodec.decode(
                valid.replace("\"x\":0.12345679", "\"x\":\"oops\""),
            ),
        )
    }

    private fun assertRejected(state: ReviewState) {
        val encoded = ReviewStateCodec.encode(state)
        assertNull(ReviewStateCodec.decode(encoded))
        assertNull(ReviewWorkspace.fromJson(encoded))
    }

    private fun ReviewState.replaceIssue(
        issueId: String,
        transform: (ReviewIssue) -> ReviewIssue,
    ): ReviewState = copy(issues = issues.map { if (it.issueId == issueId) transform(it) else it })

    @Test
    fun legacySnapshotWithWhitespacePaddedVersionIdStillDecodesButNewRegistrationRejectsIt() {
        val paddedId = " work-demo@v1 "
        val unpaddedId = "work-demo@v2"
        val legacyWork = WorkRecord(
            workId = "work-legacy",
            title = "旧快照作品",
            versions = listOf(
                ReviewFixtures.localVersion(
                    workId = "work-legacy",
                    versionId = paddedId,
                    versionNumber = 1,
                ),
                ReviewFixtures.localVersion(
                    workId = "work-legacy",
                    versionId = unpaddedId,
                    versionNumber = 2,
                ),
            ),
        )
        val legacyIssue = ReviewIssue(
            issueId = "issue-1",
            versionId = paddedId,
            timeMs = 100L,
            spatial = null,
            text = "旧快照意见",
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
            revision = 1,
        )
        val legacyState = ReviewState(
            works = listOf(legacyWork),
            selectedWorkId = "work-legacy",
            selectedVersionId = paddedId,
            viewedVersionIds = listOf(paddedId),
            issues = listOf(legacyIssue),
            nextIssueSeq = 2,
        )
        val legacyJson = ReviewStateCodec.encode(legacyState)
        assertTrue(legacyJson.contains("\"versionId\":\"$paddedId\""))

        // Decode keeps the legacy padded id verbatim: no trimming, no merging, no null package.
        val decoded = ReviewStateCodec.decode(legacyJson)
        assertEquals(legacyState, decoded)
        val restored = ReviewWorkspace.fromJson(legacyJson, clock = { 20_000L })
        assertNotNull(restored)
        restored!!
        assertEquals(legacyState, restored.exportState())
        assertEquals(listOf(paddedId, unpaddedId), restored.listVersions("work-legacy").map { it.versionId })
        assertEquals(paddedId, restored.selectedVersionId())
        assertEquals(1, restored.issuesForVersion(paddedId).size)
        assertNull(restored.version(paddedId.trim()))
        assertEquals(paddedId, restored.version(paddedId)?.versionId)

        // New registrations of a padded versionId remain strictly rejected.
        for (badId in listOf("work-padded@v1 ", " work-padded@v1", "\twork-padded@v2")) {
            val rejected = restored.registerWork(
                WorkRecord(
                    workId = "work-padded",
                    title = "新注册空白版本",
                    versions = listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-padded",
                            versionId = badId,
                            versionNumber = 1,
                        ),
                    ),
                ),
            )
            assertTrue(rejected is WorkRegistrationResult.Rejected)
            assertEquals(CatalogError.INVALID_WORK, (rejected as WorkRegistrationResult.Rejected).error)
            assertTrue(rejected.detail.contains("whitespace"))
        }
        assertTrue(restored.listWorks().none { it.workId == "work-padded" })
        // Registering an id that collides verbatim with the legacy padded id is still rejected.
        val colliding = restored.registerWork(
            WorkRecord(
                workId = "work-padded",
                title = "新注册空白版本",
                versions = listOf(
                    ReviewFixtures.localVersion(
                        workId = "work-padded",
                        versionId = paddedId,
                        versionNumber = 1,
                    ),
                ),
            ),
        )
        assertTrue(colliding is WorkRegistrationResult.Rejected)
        assertEquals(CatalogError.DUPLICATE_VERSION_ID, (colliding as WorkRegistrationResult.Rejected).error)
    }

    @Test
    fun decodeRejectsStructurallyInconsistentStates() {
        val base = buildFullWorkspace().exportState()

        // Positive control: clearing the selection pair stays valid.
        val clearedSelection = base.copy(selectedWorkId = null, selectedVersionId = null)
        assertNotNull(ReviewStateCodec.decode(ReviewStateCodec.encode(clearedSelection)))

        assertRejected(base.copy(works = base.works + base.works.first()))
        assertRejected(
            base.copy(
                works = base.works + WorkRecord(
                    "work-dup",
                    "重复版本",
                    listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-dup",
                            versionId = ReviewFixtures.VERSION_V1,
                            versionNumber = 1,
                        ),
                    ),
                ),
            ),
        )
        assertRejected(base.copy(works = base.works + base.works.first().copy(title = " ")))
        assertRejected(
            base.copy(
                works = base.works + WorkRecord(
                    "work-blank-version",
                    "空版本",
                    listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-blank-version",
                            versionId = "work-blank-version@v1",
                            versionNumber = 1,
                            frameDigests = listOf(" "),
                        ),
                    ),
                ),
            ),
        )
        assertRejected(
            base.copy(
                works = base.works + WorkRecord(
                    "work-self-prev",
                    "自引用",
                    listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-self-prev",
                            versionId = "work-self-prev@v1",
                            versionNumber = 1,
                            previousVersionId = "work-self-prev@v1",
                        ),
                    ),
                ),
            ),
        )

        assertRejected(base.copy(selectedWorkId = null))
        assertRejected(base.copy(selectedWorkId = ReviewFixtures.WORK_ID, selectedVersionId = "work-remote@v1"))
        assertRejected(base.copy(selectedVersionId = "missing@v1"))
        assertRejected(base.copy(viewedVersionIds = base.viewedVersionIds + "missing@v1"))
        assertRejected(base.copy(viewedVersionIds = listOf(ReviewFixtures.VERSION_V1, ReviewFixtures.VERSION_V1)))
        assertRejected(base.copy(nextIssueSeq = 0))

        assertRejected(base.replaceIssue("issue-1") { it.copy(timeMs = 9_000L) })
        assertRejected(base.replaceIssue("issue-1") { it.copy(timeMs = -1L) })
        assertRejected(base.replaceIssue("issue-1") { it.copy(timeMs = null, spatial = null) })
        assertRejected(base.replaceIssue("issue-1") { it.copy(text = " ") })
        assertRejected(base.replaceIssue("issue-1") { it.copy(versionId = "missing@v1") })
        assertRejected(base.replaceIssue("issue-1") { it.copy(revision = 0) })
        assertRejected(base.replaceIssue("issue-2") { it.copy(spatial = SpatialTarget.Point(1.5f, 0.5f)) })
        assertRejected(base.replaceIssue("issue-2") { it.copy(spatial = SpatialTarget.Point(Float.NaN, 0.5f)) })
        assertRejected(
            base.replaceIssue("issue-1") {
                it.copy(spatial = SpatialTarget.Region(0.6f, 0.1f, 0.2f, 0.5f))
            },
        )
        assertRejected(base.copy(issues = base.issues + base.issues.first()))

        val ready = base.changeRequests.first { it.status == ChangeRequestStatus.READY_FOR_COMPARISON }
        val waiting = base.changeRequests.first { it.status == ChangeRequestStatus.WAITING_FOR_NEW_VERSION }
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == waiting.requestId) it.copy(targetVersionId = ReviewFixtures.VERSION_V2) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == waiting.requestId) it.copy(comparison = ready.comparison) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == ready.requestId) it.copy(comparison = null) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == ready.requestId) it.copy(targetVersionId = null) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == ready.requestId) it.copy(targetVersionId = ReviewFixtures.VERSION_V1) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == ready.requestId) {
                        it.copy(comparison = it.comparison?.copy(afterVersionId = ReviewFixtures.VERSION_V1))
                    } else {
                        it
                    }
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == ready.requestId) it.copy(issueIds = listOf("missing")) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == ready.requestId) it.copy(issueIds = listOf("issue-3")) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == waiting.requestId) it.copy(issueIds = emptyList()) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                changeRequests = base.changeRequests.map {
                    if (it.requestId == waiting.requestId) {
                        it.copy(
                            requestId = "cr-duplicate-key",
                            idempotencyKey = ready.idempotencyKey,
                        )
                    } else {
                        it
                    }
                },
            ),
        )

        assertRejected(
            base.copy(
                decisions = base.decisions.map {
                    if (it.versionId == ReviewFixtures.VERSION_V1) {
                        it.copy(
                            status = ReviewDecisionStatus.APPROVED,
                            actor = null,
                            decidedAtMs = null,
                            revision = 0,
                        )
                    } else {
                        it
                    }
                },
            ),
        )
        assertRejected(
            base.copy(
                decisions = base.decisions.map {
                    if (it.versionId == ReviewFixtures.VERSION_V1) {
                        it.copy(actor = ReviewDecisionActor.AUTOMATED_QUALITY_REPORT)
                    } else {
                        it
                    }
                },
            ),
        )
        assertRejected(
            base.copy(
                decisions = base.decisions.map {
                    if (it.versionId == ReviewFixtures.VERSION_V1) it.copy(decidedAtMs = null) else it
                },
            ),
        )
        assertRejected(
            base.copy(
                decisions = base.decisions.map {
                    if (it.versionId == ReviewFixtures.VERSION_V1) it.copy(versionId = "missing@v1") else it
                },
            ),
        )
        assertRejected(base.copy(decisions = base.decisions + base.decisions.first()))

        assertRejected(
            base.copy(
                automatedReports = base.automatedReports.map {
                    if (it.reportId == "auto-1") it.copy(versionId = "missing@v1") else it
                },
            ),
        )
        assertRejected(
            base.copy(
                automatedReports = base.automatedReports.map {
                    if (it.reportId == "auto-1") it.copy(summary = " ") else it
                },
            ),
        )
        assertRejected(
            base.copy(
                automatedReports = base.automatedReports.map {
                    if (it.reportId == "auto-1") it.copy(reportId = "auto-2") else it
                },
            ),
        )

        assertRejected(
            base.copy(
                taskLinks = base.taskLinks + TaskWorkLink.LocalTask(
                    "task-bad-work",
                    ReviewFixtures.WORK_ID,
                    "work-remote@v1",
                ),
            ),
        )
        assertRejected(
            base.copy(
                taskLinks = base.taskLinks + TaskWorkLink.LocalTask(
                    "task-bad-origin",
                    "work-remote",
                    "work-remote@v1",
                ),
            ),
        )
        assertRejected(
            base.copy(
                taskLinks = base.taskLinks + TaskWorkLink.RemoteTaskLink(
                    "task-local-1",
                    null,
                ),
            ),
        )
        assertRejected(
            base.copy(
                taskLinks = base.taskLinks + TaskWorkLink.LocalTask(
                    "task-bad-missing",
                    ReviewFixtures.WORK_ID,
                    "missing@v1",
                ),
            ),
        )
    }

    @Test
    fun legacyPaddedVersionIdStaysReadableButNeverBindsOrSubmits() {
        val paddedId = " work-demo@v1 "
        val legacyState = ReviewState(
            works = listOf(
                WorkRecord(
                    workId = "work-legacy",
                    title = "旧快照作品",
                    versions = listOf(
                        ReviewFixtures.localVersion(
                            workId = "work-legacy",
                            versionId = paddedId,
                            versionNumber = 1,
                        ),
                    ),
                ),
            ),
            selectedWorkId = "work-legacy",
            selectedVersionId = paddedId,
            viewedVersionIds = listOf(paddedId),
            issues = listOf(
                ReviewIssue(
                    issueId = "issue-1",
                    versionId = paddedId,
                    timeMs = 100L,
                    spatial = null,
                    text = "旧快照意见",
                    createdAtMs = 1_000L,
                    updatedAtMs = 1_000L,
                    revision = 1,
                ),
            ),
            nextIssueSeq = 2,
        )
        val restored = ReviewWorkspace.fromJson(ReviewStateCodec.encode(legacyState))
        assertNotNull(restored)
        restored!!

        // Read-only lookups by the original (padded) id keep working.
        assertEquals(paddedId, restored.version(paddedId)?.versionId)
        assertEquals(1, restored.issuesForVersion(paddedId).size)

        // A new binding is refused, so `Bound` and `canSubmitIssue` can never disagree with submit.
        val binding = restored.setContentRect(paddedId, 1280, 720)
        assertTrue(binding is ContentRectResult.Rejected)
        assertEquals(IssueInputError.VERSION_ID_INVALID, (binding as ContentRectResult.Rejected).error)
        assertNull(restored.contentRectFor(paddedId))

        val ui = ReviewWorkspaceUiController(workspace = restored)
        assertEquals(false, ui.uiState.versionIdBindable)
        assertEquals(false, ui.uiState.spatialBindingAvailable)
        ui.setUseRegion(true)
        ui.updateDraftText("旧快照区域意见")
        assertEquals(false, ui.uiState.canSubmitIssue)
        assertEquals(false, ui.submitIssue())
        assertTrue(ui.setContentRect(paddedId, 1280, 720) is ContentRectResult.Rejected)
        assertEquals(false, ui.uiState.canSubmitIssue)
        assertEquals(false, ui.submitIssue())
        assertEquals(1, ui.uiState.issueViews.size)
    }

    @Test
    fun legacySnapshotWithIllegalRemoteIdentifiersStillDecodesReadOnly() {
        val work = WorkRecord(
            workId = "work-remote-legacy",
            title = "旧远端作品",
            versions = listOf(
                ReviewFixtures.remoteVersion(
                    workId = "work-remote-legacy",
                    versionId = "work-remote-legacy@v1",
                    taskId = "task\u200B",
                    agentId = "agent\u200B",
                ),
            ),
        )
        val restored = ReviewWorkspace.fromJson(ReviewStateCodec.encode(ReviewState(works = listOf(work))))
        assertNotNull("legacy remote ids must stay decodable", restored)
        val origin = restored!!.version("work-remote-legacy@v1")!!.origin as ReviewOrigin.RemoteTask
        assertEquals("task\u200B", origin.taskId)
        assertEquals("agent\u200B", origin.agentId)

        // The same ids never enter the catalog as a new registration.
        assertTrue(ReviewWorkspace().registerWork(work) is WorkRegistrationResult.Rejected)
    }
}
