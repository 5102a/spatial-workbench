package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.platform.A2aTaskState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIconTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.locateAppFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAgentHubTaskTest {
    private fun task(
        id: String = "local-task-1",
        title: String = "本地合成任务",
        state: A2aTaskState? = A2aTaskState.WORKING,
        updatedAt: Long? = NOW - 1_000L,
        expiresAt: Long? = NOW + 600_000L,
        offline: Boolean = false,
        artifacts: List<AgentHubLocalArtifact> = emptyList(),
    ): AgentHubLocalTask = AgentHubLocalTask(
        taskId = id,
        title = title,
        remoteState = state,
        updatedAtUnixMs = updatedAt,
        expiresAtUnixMs = expiresAt,
        offline = offline,
        synthetic = true,
        artifacts = artifacts,
    )

    private fun resolve(
        task: AgentHubLocalTask?,
        now: Long = NOW,
        staleAfterMs: Long = AgentHubStateMatrix.LOCAL_TASK_STALE_AFTER_MS,
    ): AgentHubAgentStatus = AgentHubStateMatrix.resolveLocalTaskStatus(task, now, staleAfterMs)

    @Test
    fun localTaskStatusCoversRequiredStatesAndFailClosedUnknowns() {
        val states = mapOf(
            A2aTaskState.SUBMITTED to AgentHubAgentStatus.QUEUED,
            A2aTaskState.WORKING to AgentHubAgentStatus.WORKING,
            A2aTaskState.INPUT_REQUIRED to AgentHubAgentStatus.AWAITING_APPROVAL,
            A2aTaskState.COMPLETED to AgentHubAgentStatus.COMPLETED,
            A2aTaskState.FAILED to AgentHubAgentStatus.FAILED,
            A2aTaskState.CANCELED to AgentHubAgentStatus.CANCELED,
            A2aTaskState.UNKNOWN to AgentHubAgentStatus.UNKNOWN,
            null to AgentHubAgentStatus.UNKNOWN,
        )
        states.forEach { (wire, expected) ->
            assertEquals("state $wire", expected, resolve(task(state = wire)))
        }
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(null))

        val required = setOf(
            AgentHubAgentStatus.QUEUED,
            AgentHubAgentStatus.WORKING,
            AgentHubAgentStatus.AWAITING_APPROVAL,
            AgentHubAgentStatus.COMPLETED,
            AgentHubAgentStatus.FAILED,
            AgentHubAgentStatus.EXPIRED,
            AgentHubAgentStatus.OFFLINE,
            AgentHubAgentStatus.UNKNOWN,
        )
        val covered = states.values.toSet() + setOf(
            resolve(task(updatedAt = NOW - AgentHubStateMatrix.LOCAL_TASK_STALE_AFTER_MS - 1L)),
            resolve(task(offline = true)),
        )
        assertEquals(required, required.intersect(covered))

        val labelsZh = AgentHubAgentStatus.entries.map { AgentHubStateMatrix.taskLabel(it, isZh = true) }
        val labelsEn = AgentHubAgentStatus.entries.map { AgentHubStateMatrix.taskLabel(it, isZh = false) }
        assertEquals(AgentHubAgentStatus.entries.size, labelsZh.toSet().size)
        assertEquals(AgentHubAgentStatus.entries.size, labelsEn.toSet().size)
        assertTrue(labelsZh.all { it.isNotBlank() })
        assertTrue(labelsEn.all { it.isNotBlank() })

        val descriptionsZh = AgentHubAgentStatus.entries.map { AgentHubStateMatrix.taskDescription(it, isZh = true) }
        val descriptionsEn = AgentHubAgentStatus.entries.map { AgentHubStateMatrix.taskDescription(it, isZh = false) }
        assertTrue(descriptionsZh.all { it.isNotBlank() })
        assertTrue(descriptionsEn.all { it.isNotBlank() })
        AgentHubAgentStatus.entries.forEach { status ->
            assertTrue("icon ${status.iconName} must be frozen", status.iconName in SpatialIconTokensV2.ICON_NAMES)
        }
        val awaitingZh = AgentHubStateMatrix.taskDescription(AgentHubAgentStatus.AWAITING_APPROVAL, isZh = true)
        val awaitingEn = AgentHubStateMatrix.taskDescription(AgentHubAgentStatus.AWAITING_APPROVAL, isZh = false)
        assertTrue(awaitingZh.contains("物理按钮"))
        assertTrue(awaitingEn.contains("physical-button"))
        assertTrue(awaitingEn.contains("never auto-approved"))
    }

    @Test
    fun offlineNeverImpersonatesOnlineOrRunningOrCompleted() {
        listOf(
            A2aTaskState.SUBMITTED,
            A2aTaskState.WORKING,
            A2aTaskState.INPUT_REQUIRED,
            A2aTaskState.COMPLETED,
            A2aTaskState.FAILED,
            null,
        ).forEach { state ->
            val status = resolve(task(state = state, offline = true))
            assertEquals("offline must win over $state", AgentHubAgentStatus.OFFLINE, status)
            assertNotEquals(AgentHubAgentStatus.WORKING, status)
            assertNotEquals(AgentHubAgentStatus.COMPLETED, status)
            assertTrue(AgentHubStateMatrix.taskDescription(status, isZh = true).contains("离线"))
            assertTrue(AgentHubStateMatrix.taskDescription(status, isZh = true).contains("不代表在线或进行中"))
            assertTrue(AgentHubStateMatrix.taskDescription(status, isZh = false).contains("offline"))
        }
        assertEquals(
            AgentHubAgentStatus.OFFLINE,
            resolve(task(state = null, updatedAt = null, expiresAt = null, offline = true)),
        )
    }

    @Test
    fun staleAndExpiredTimestampsNeverLookRunningOrSuccessful() {
        val staleAfter = AgentHubStateMatrix.LOCAL_TASK_STALE_AFTER_MS
        val staleWorking = task(state = A2aTaskState.WORKING, updatedAt = NOW - staleAfter - 1L)
        assertEquals(AgentHubAgentStatus.EXPIRED, resolve(staleWorking))
        assertNotEquals(AgentHubAgentStatus.WORKING, resolve(staleWorking))

        assertEquals(
            AgentHubAgentStatus.WORKING,
            resolve(task(state = A2aTaskState.WORKING, updatedAt = NOW - staleAfter)),
        )
        assertEquals(
            AgentHubAgentStatus.WORKING,
            resolve(task(state = A2aTaskState.WORKING, updatedAt = NOW - staleAfter + 1L)),
        )
        assertEquals(
            AgentHubAgentStatus.EXPIRED,
            resolve(task(state = A2aTaskState.INPUT_REQUIRED, expiresAt = NOW)),
        )
        assertEquals(
            AgentHubAgentStatus.AWAITING_APPROVAL,
            resolve(task(state = A2aTaskState.INPUT_REQUIRED, expiresAt = NOW + 1L)),
        )
        assertEquals(
            AgentHubAgentStatus.EXPIRED,
            resolve(task(state = A2aTaskState.INPUT_REQUIRED, expiresAt = 0L)),
        )

        val staleCompleted = task(state = A2aTaskState.COMPLETED, updatedAt = NOW - staleAfter - 1L)
        assertEquals(AgentHubAgentStatus.EXPIRED, resolve(staleCompleted))
        assertNotEquals(AgentHubAgentStatus.COMPLETED, resolve(staleCompleted))
        assertTrue(AgentHubStateMatrix.taskDescription(AgentHubAgentStatus.EXPIRED, isZh = true).contains("不代表仍在执行或成功"))
        assertTrue(AgentHubStateMatrix.taskDescription(AgentHubAgentStatus.EXPIRED, isZh = false).contains("not a success"))

        assertEquals(
            AgentHubAgentStatus.UNKNOWN,
            resolve(task(state = A2aTaskState.WORKING, updatedAt = NOW + 1L)),
        )
        assertEquals(
            AgentHubAgentStatus.UNKNOWN,
            resolve(task(state = A2aTaskState.WORKING), now = 0L),
        )
        assertEquals(
            AgentHubAgentStatus.UNKNOWN,
            resolve(task(state = A2aTaskState.WORKING), staleAfterMs = -1L),
        )
    }

    @Test
    fun missingAndUnknownFieldsFailClosed() {
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(null))
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(task(state = null)))
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(task(state = A2aTaskState.UNKNOWN)))
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(task(updatedAt = null)))
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(task(updatedAt = 0L)))
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(task(updatedAt = -1L)))

        assertEquals(A2aTaskState.UNKNOWN, A2aTaskState.fromWire("queued"))
        assertEquals(
            AgentHubAgentStatus.UNKNOWN,
            resolve(task(state = A2aTaskState.fromWire("queued"))),
        )
        assertEquals(AgentHubAgentStatus.QUEUED, resolve(task(state = A2aTaskState.SUBMITTED)))
        assertEquals(AgentHubAgentStatus.QUEUED, AgentHubAgentStatus.fromWire("queued"))
        assertEquals(AgentHubAgentStatus.EXPIRED, AgentHubAgentStatus.fromWire("expired"))
        assertEquals(AgentHubAgentStatus.OFFLINE, AgentHubAgentStatus.fromWire("offline"))
        assertEquals(AgentHubAgentStatus.UNKNOWN, AgentHubAgentStatus.fromWire("not-a-state"))
    }

    @Test
    fun taskBindingByTaskIdIsStableAcrossReorderReopenAndTitles() {
        val tasks = listOf(
            task(id = "task-a", title = "同名任务"),
            task(id = "task-b", title = "同名任务"),
            task(id = "task-c", title = "task-a"),
        )
        val book = AgentHubTaskBindingBook(
            listOf(
                AgentHubTaskBinding("task-a", "sess-a", "win-a", "owner-a"),
                AgentHubTaskBinding("task-b", "sess-b", "win-b", "owner-b"),
            ),
        )
        val forward = AgentHubLocalTaskProjection.project(tasks, book, NOW)
        val reversed = AgentHubLocalTaskProjection.project(tasks.reversed(), book, NOW)
            .associateBy { it.task.taskId }
        forward.forEach { row ->
            assertEquals(book.resolve(row.task.taskId), row.binding)
            assertEquals(row.binding, reversed.getValue(row.task.taskId).binding)
            if (row.task.taskId == "task-a" || row.task.taskId == "task-b") {
                val mapped = row.binding as? AgentHubTaskBindingResolution.Mapped
                assertNotNull("${row.task.taskId} must map by taskId", mapped)
            }
        }
        val mappedA = forward.first { it.task.taskId == "task-a" }.binding as AgentHubTaskBindingResolution.Mapped
        val mappedB = forward.first { it.task.taskId == "task-b" }.binding as AgentHubTaskBindingResolution.Mapped
        assertEquals("sess-a", mappedA.binding.sessionId)
        assertEquals("sess-b", mappedB.binding.sessionId)
        assertNotEquals(mappedA.binding, mappedB.binding)

        val unmappedC = forward.first { it.task.taskId == "task-c" }.binding
        assertEquals(AgentHubTaskBindingResolution.Unmapped("task-c"), unmappedC)
        assertEquals(AgentHubTaskBindingResolution.Unmapped(""), book.resolve(null))
        assertEquals(AgentHubTaskBindingResolution.Unmapped(""), book.resolve("   "))
        assertEquals(AgentHubTaskBindingResolution.Unmapped("task-missing"), book.resolve("task-missing"))

        assertFalse(book.bind(AgentHubTaskBinding("task-a", "sess-other", "win-other", "owner-other")))
        assertEquals("sess-a", (book.resolve("task-a") as AgentHubTaskBindingResolution.Mapped).binding.sessionId)
        assertTrue(book.bind(AgentHubTaskBinding("task-a", "sess-a", "win-a", "owner-a")))

        val snapshot = AgentHubLocalTaskSnapshot(tasks = tasks, bindings = book.bindings())
        val encoded = AgentHubLocalTaskCodec.encode(snapshot)
        val decoded = AgentHubLocalTaskCodec.decode(encoded)
        assertNotNull(decoded)
        val reopenedBook = AgentHubTaskBindingBook(decoded!!.bindings)
        assertEquals(book.bindings(), reopenedBook.bindings())
        val reopenedRows = AgentHubLocalTaskProjection.project(decoded.tasks.reversed(), reopenedBook, NOW)
            .associateBy { it.task.taskId }
        assertEquals(
            forward.associate { it.task.taskId to it.binding },
            reopenedRows.mapValues { it.value.binding },
        )
        assertEquals(
            AgentHubTaskBindingResolution.Unmapped("task-c"),
            reopenedRows.getValue("task-c").binding,
        )
    }

    @Test
    fun codecRoundTripsAndFailsClosedOnMalformedOrAmbiguousSnapshots() {
        val snapshot = AgentHubLocalSampleData.snapshot(NOW)
        val encoded = AgentHubLocalTaskCodec.encode(snapshot)
        val decoded = AgentHubLocalTaskCodec.decode(encoded)
        assertEquals(snapshot, decoded)

        val statusesBefore = AgentHubLocalTaskProjection.project(
            snapshot.tasks,
            AgentHubTaskBindingBook(snapshot.bindings),
            NOW,
        ).map { it.task.taskId to it.status }
        val statusesAfter = AgentHubLocalTaskProjection.project(
            decoded!!.tasks,
            AgentHubTaskBindingBook(decoded.bindings),
            NOW,
        ).map { it.task.taskId to it.status }
        assertEquals(statusesBefore, statusesAfter)

        assertNull(AgentHubLocalTaskCodec.decode(""))
        assertNull(AgentHubLocalTaskCodec.decode("   "))
        assertNull(AgentHubLocalTaskCodec.decode("not-json"))
        assertNull(AgentHubLocalTaskCodec.decode("[]"))
        assertNull(AgentHubLocalTaskCodec.decode("""{"schema":2,"tasks":[],"bindings":[]}"""))
        assertNull(AgentHubLocalTaskCodec.decode("""{"schema":1,"tasks":"bad","bindings":[]}"""))
        assertNull(AgentHubLocalTaskCodec.decode("""{"schema":1,"tasks":[],"bindings":"bad"}"""))
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":false}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a"}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":null}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":"true"}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1.5,"tasks":[],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":1.5}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":1.0}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":1e3}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":1e999}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":9223372036854775808}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":"NaN"}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"expiresAtUnixMs":-1.25}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"expiresAtUnixMs":-9223372036854775809}],"bindings":[]}""",
            ),
        )
        val boundaryIntegers = AgentHubLocalTaskCodec.decode(
            """{"schema":1,"tasks":[{"taskId":"a","synthetic":true,"updatedAtUnixMs":9007199254740993,"expiresAtUnixMs":-9007199254740993}],"bindings":[]}""",
        )
        assertNotNull(boundaryIntegers)
        assertEquals(9007199254740993L, boundaryIntegers!!.tasks.single().updatedAtUnixMs)
        assertEquals(-9007199254740993L, boundaryIntegers.tasks.single().expiresAtUnixMs)
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a"},{"taskId":"a"}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"title":"missing id"}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","offline":"yes"}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[{"taskId":"a","artifacts":[{"artifactId":"x"}]}],"bindings":[]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[],"bindings":[{"taskId":"a","sessionId":"s","windowId":"w","owner":"o"},{"taskId":"a","sessionId":"s2","windowId":"w","owner":"o"}]}""",
            ),
        )
        assertNull(
            AgentHubLocalTaskCodec.decode(
                """{"schema":1,"tasks":[],"bindings":[{"taskId":"a","sessionId":"s","windowId":"w"}]}""",
            ),
        )

        val unknownWire = AgentHubLocalTaskCodec.decode(
            """{"schema":1,"tasks":[{"taskId":"a","title":"","state":"queued","updatedAtUnixMs":$NOW,"expiresAtUnixMs":null,"offline":false,"synthetic":true,"artifacts":[]}],"bindings":[]}""",
        )
        assertNotNull(unknownWire)
        assertEquals(A2aTaskState.UNKNOWN, unknownWire!!.tasks.single().remoteState)
        assertEquals(
            AgentHubAgentStatus.UNKNOWN,
            AgentHubStateMatrix.resolveLocalTaskStatus(unknownWire.tasks.single(), NOW),
        )

        val missingFields = AgentHubLocalTaskCodec.decode(
            """{"schema":1,"tasks":[{"taskId":"b","synthetic":true}],"bindings":[]}""",
        )
        assertNotNull(missingFields)
        assertEquals(AgentHubAgentStatus.UNKNOWN, resolve(missingFields!!.tasks.single()))
    }

    @Test
    fun syntheticSampleDataCoversRequiredStatesAndUpstreamMarkers() {
        val tasks = AgentHubLocalSampleData.syntheticTasks(NOW)
        val rows = AgentHubLocalTaskProjection.project(tasks, AgentHubLocalSampleData.bindings(), NOW)
        val byId = rows.associateBy { it.task.taskId }

        assertEquals(AgentHubAgentStatus.QUEUED, byId.getValue("local-task-queued").status)
        assertEquals(AgentHubAgentStatus.WORKING, byId.getValue("local-task-running").status)
        assertEquals(AgentHubAgentStatus.AWAITING_APPROVAL, byId.getValue("local-task-awaiting").status)
        assertEquals(AgentHubAgentStatus.COMPLETED, byId.getValue("local-task-completed").status)
        assertEquals(AgentHubAgentStatus.FAILED, byId.getValue("local-task-failed").status)
        assertEquals(AgentHubAgentStatus.EXPIRED, byId.getValue("local-task-expired").status)
        assertEquals(AgentHubAgentStatus.OFFLINE, byId.getValue("local-task-offline").status)
        assertEquals(AgentHubAgentStatus.UNKNOWN, byId.getValue("local-task-unknown").status)
        assertTrue(rows.all { it.task.synthetic })
        assertEquals(8, rows.map { it.task.taskId }.toSet().size)

        rows.filter { it.task.taskId != "local-task-unknown" }.forEach { row ->
            assertTrue("${row.task.taskId} must have stable mapping", row.binding is AgentHubTaskBindingResolution.Mapped)
        }
        assertEquals(
            AgentHubTaskBindingResolution.Unmapped("local-task-unknown"),
            byId.getValue("local-task-unknown").binding,
        )
        assertEquals(
            AgentHubAgentStatus.UNKNOWN,
            rows.first { it.task.taskId == "local-task-unknown" }.status,
        )
        assertNotEquals(AgentHubAgentStatus.COMPLETED, byId.getValue("local-task-unknown").status)
        assertNotEquals(AgentHubAgentStatus.WORKING, byId.getValue("local-task-unknown").status)

        val artifacts = tasks.flatMap { it.artifacts }
        assertTrue(artifacts.isNotEmpty())
        artifacts.forEach { artifact ->
            assertTrue(artifact.synthetic)
            assertEquals(AgentHubUpstreamBoundary.NOT_AVAILABLE_UPSTREAM, artifact.marker)
            assertTrue(artifact.placeholderSummary.isNotBlank())
        }
        assertTrue(
            tasks.filter { it.remoteState == A2aTaskState.COMPLETED }.all { it.artifacts.isNotEmpty() },
        )

        val entries = AgentHubUpstreamBoundary.entries
        assertTrue(entries.map { it.key }.toSet().size == entries.size)
        entries.forEach { entry ->
            assertTrue(entry.labelZh.isNotBlank())
            assertTrue(entry.labelEn.isNotBlank())
            assertTrue(
                entry.marker == AgentHubUpstreamBoundary.NOT_IMPLEMENTED_UPSTREAM ||
                    entry.marker == AgentHubUpstreamBoundary.NOT_AVAILABLE_UPSTREAM,
            )
        }
        assertEquals(
            AgentHubUpstreamBoundary.NOT_AVAILABLE_UPSTREAM,
            entries.first { it.key == "target_task_records" }.marker,
        )
        assertEquals(
            AgentHubUpstreamBoundary.NOT_IMPLEMENTED_UPSTREAM,
            entries.first { it.key == "voice_ingress" }.marker,
        )
        assertEquals(
            AgentHubUpstreamBoundary.NOT_IMPLEMENTED_UPSTREAM,
            entries.first { it.key == "tool_receipts" }.marker,
        )
        assertEquals(
            AgentHubUpstreamBoundary.NOT_AVAILABLE_UPSTREAM,
            entries.first { it.key == "remote_artifacts" }.marker,
        )
        assertEquals(
            AgentHubUpstreamBoundary.NOT_IMPLEMENTED_UPSTREAM,
            entries.first { it.key == "task_actions" }.marker,
        )
    }

    @Test
    fun localTaskSurfaceReusesApprovalSheetBoundaryAndNeverAutoApprovesOrMutates() {
        val uiSource = locateAppFile(
            "src/main/java/com/spatialworkbench/agentworkbench/content/LocalAgentHubTasksUi.kt",
        ).readText()
        val uiCode = stripKotlinCommentsAndStrings(uiSource)
        assertEquals(emptyList<String>(), findHardcodedColorLiterals(uiSource))
        assertTrue(containsIdentifier(uiCode, "LocalSpatialV2Tokens"))
        assertTrue(containsIdentifier(uiCode, "SpatialDesignTokensV2"))
        assertTrue(containsIdentifier(uiCode, "AgentHubStateTag"))
        assertTrue(containsIdentifier(uiCode, "SpatialGlassCard"))
        assertTrue(containsIdentifier(uiCode, "SpatialSectionHeader"))
        assertTrue(containsIdentifier(uiCode, "AgentHubLocalTaskProjection"))
        assertTrue(containsIdentifier(uiCode, "AgentHubUpstreamBoundary"))
        assertTrue(uiSource.contains("\${entry.marker}"))
        assertTrue(uiSource.contains("\${artifact.marker}"))
        assertTrue(uiCode.contains("approvalSheetState.items.size"))
        assertFalse(containsIdentifier(uiCode, "SpatialApprovalHost"))
        assertFalse(containsIdentifier(uiCode, "SpatialApprovalSheet"))
        listOf(
            "approvalSheetController",
            "ApprovalBroker",
            "ApprovalInputSource",
            "AgentHubApprovalController",
            "approve(",
            "deny(",
            "onApprove",
            "onDeny",
            "SpatialAgentCoordinator",
            "HttpURLConnection",
            "Socket",
            "startActivity",
            "sendBroadcast",
            "delete",
            "clickable(",
            "onClick",
        ).forEach { forbidden ->
            assertFalse("Local task UI must not auto-approve or mutate via $forbidden", uiCode.contains(forbidden))
        }

        val hubSource = locateAppFile(
            "src/main/java/com/spatialworkbench/agentworkbench/content/AgentVoiceAndHubUi.kt",
        ).readText()
        val hubCode = stripKotlinCommentsAndStrings(hubSource)
        assertEquals(1, Regex("""enum class AgentHubAgentStatus\b""").findAll(hubSource).count())
        assertTrue(hubCode.contains("resolveLocalTaskStatus("))
        assertTrue(hubCode.contains("fun taskLabel("))
        assertTrue(hubCode.contains("AgentHubLocalTasksSection("))
        assertTrue(hubCode.contains("approvalSheetState: ApprovalSheetUiState"))

        val homeSource = locateAppFile(
            "src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
        ).readText()
        val homeCode = stripKotlinCommentsAndStrings(homeSource)
        assertTrue(homeCode.contains("approvalSheetState = approvalHost.sheetState"))
        assertTrue(homeCode.contains("SpatialApprovalHost("))
        assertTrue(homeCode.contains("AgentAndA2aSettingsSection(strings = strings, approvalSheetState = approvalSheetState)"))

        val sheetSource = locateAppFile(
            "src/main/java/com/spatialworkbench/agentworkbench/content/SpatialApprovalSheet.kt",
        ).readText()
        assertTrue(sheetSource.contains("VOICE_APPROVAL_FORBIDDEN"))
    }

    private fun introducesApprovalEntry(code: String): Boolean =
        listOf(
            "SpatialApprovalHost",
            "SpatialApprovalSheet",
            "rememberSpatialApprovalHost",
            "SpatialApprovalController",
            "approvalSheetController",
            "ApprovalHost",
        ).any { containsIdentifier(code, it) }

    @Test
    fun localTaskSurfaceReusesExistingApprovalOverlayWithoutNewEntryPoints() {
        val uiSource = locateAppFile(
            "src/main/java/com/spatialworkbench/agentworkbench/content/LocalAgentHubTasksUi.kt",
        ).readText()
        val uiCode = stripKotlinCommentsAndStrings(uiSource)
        assertTrue(uiCode.contains("approvalSheetState: ApprovalSheetUiState"))
        assertTrue(uiCode.contains("approvalSheetState.items.size"))
        assertFalse(introducesApprovalEntry(uiCode))
        assertFalse(uiCode.contains("ApprovalSheetUiState("))
        // KDoc mentions of the shared overlay are not code: the task surface only consumes the
        // passed-in sheet state and never hosts or instantiates the overlay itself.
        assertFalse(containsIdentifier(uiCode, "SpatialApprovalHost"))
        assertFalse(containsIdentifier(uiCode, "SpatialApprovalSheet"))
        assertFalse(
            "Comment-only overlay mentions must not trip the code-only detector",
            introducesApprovalEntry(
                stripKotlinCommentsAndStrings("$uiSource\n// SpatialApprovalHost SpatialApprovalSheet"),
            ),
        )
        assertFalse(
            "Block-comment overlay mentions must not trip the code-only detector",
            introducesApprovalEntry(
                stripKotlinCommentsAndStrings("$uiSource\n/* SpatialApprovalHost(state) */"),
            ),
        )
        assertFalse(
            "Detector must match whole identifiers, not longer names",
            containsIdentifier("SpatialApprovalHostExtra", "SpatialApprovalHost"),
        )
        // Non-vacuous negative detector: adding any approval entry flips it to true.
        assertTrue(
            introducesApprovalEntry(
                uiCode + "\n@Composable fun FakeEntry(state: Any) { SpatialApprovalHost(state) }",
            ),
        )
        assertTrue(
            introducesApprovalEntry(
                uiCode + "\n@Composable fun FakeSheet(state: Any) { SpatialApprovalSheet(state) }",
            ),
        )

        val homeCode = stripKotlinCommentsAndStrings(
            locateAppFile(
                "src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt",
            ).readText(),
        )
        assertEquals(1, Regex("""\brememberSpatialApprovalHost\s*\(""").findAll(homeCode).count())
        assertEquals(1, Regex("""\bSpatialApprovalHost\s*\(""").findAll(homeCode).count())
        assertTrue(homeCode.contains("approvalSheetState = approvalHost.sheetState"))
        assertTrue(homeCode.contains("AgentAndA2aSettingsSection(strings = strings, approvalSheetState = approvalSheetState)"))

        val hubCode = stripKotlinCommentsAndStrings(
            locateAppFile(
                "src/main/java/com/spatialworkbench/agentworkbench/content/AgentVoiceAndHubUi.kt",
            ).readText(),
        )
        assertTrue(
            Regex(
                """AgentHubLocalTasksSection\(\s*strings = strings,\s*approvalSheetState = approvalSheetState,\s*nowUnixMs = approvalNowUnixMs,\s*\)""",
            ).containsMatchIn(hubCode),
        )
    }

    private companion object {
        const val NOW: Long = 1_800_000_000_000L
    }
}
