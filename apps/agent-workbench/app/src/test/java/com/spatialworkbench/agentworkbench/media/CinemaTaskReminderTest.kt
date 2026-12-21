package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.platform.A2aTaskState
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaTaskReminderTest {
    @Test
    fun priorityRankingDedupesRepeatsAndKeepsStableOrderWithinTier() {
        val controller = CinemaReminderController()
        controller.publish(CinemaReminderEvent("p1", CinemaReminderKind.PROGRESS, "progress one"))
        controller.publish(CinemaReminderEvent("c1", CinemaReminderKind.COMPLETED_OR_RESULT, "done one"))
        controller.publish(CinemaReminderEvent("f1", CinemaReminderKind.FAILURE_OR_BLOCKED, "failed one"))
        controller.publish(CinemaReminderEvent("a1", CinemaReminderKind.APPROVAL_REQUIRED, "approval one"))
        controller.publish(CinemaReminderEvent("p2", CinemaReminderKind.PROGRESS, "progress two"))
        controller.publish(CinemaReminderEvent("x", CinemaReminderKind.PROGRESS, "task x progress"))
        val upgraded = controller.publish(CinemaReminderEvent("x", CinemaReminderKind.APPROVAL_REQUIRED, "task x approval"))

        assertEquals(
            listOf("a1", "x", "f1", "c1", "p1", "p2"),
            upgraded.reminders.map { it.id },
        )
        assertEquals("a1", upgraded.top?.id)
        assertTrue(upgraded.duckingActive)

        val duplicateFailure = controller.publish(
            CinemaReminderEvent("f1", CinemaReminderKind.FAILURE_OR_BLOCKED, "failed again"),
        )
        val duplicateApproval = controller.publish(
            CinemaReminderEvent("a1", CinemaReminderKind.PROGRESS, "approval downgraded"),
        )
        assertEquals(listOf("a1", "x", "f1", "c1", "p1", "p2"), duplicateFailure.reminders.map { it.id })
        assertEquals(2, duplicateApproval.ignoredDuplicates)
        assertEquals(6, duplicateApproval.reminders.size)
        assertEquals(CinemaReminderKind.APPROVAL_REQUIRED, duplicateApproval.reminders.first().kind)
    }

    @Test
    fun retentionIsBoundedByPolicy() {
        val controller = CinemaReminderController(CinemaReminderPolicy(maxRetained = 2))
        controller.publish(CinemaReminderEvent("one", CinemaReminderKind.PROGRESS, "one"))
        controller.publish(CinemaReminderEvent("two", CinemaReminderKind.PROGRESS, "two"))
        val overflow = controller.publish(CinemaReminderEvent("three", CinemaReminderKind.PROGRESS, "three"))
        assertEquals(listOf("two", "three"), overflow.reminders.map { it.id })
        assertEquals(1, overflow.droppedOverflow)

        val afterDismiss = controller.dismiss("two")
        assertEquals(listOf("three"), afterDismiss.reminders.map { it.id })
        val afterRefill = controller.publish(CinemaReminderEvent("four", CinemaReminderKind.PROGRESS, "four"))
        assertEquals(listOf("three", "four"), afterRefill.reminders.map { it.id })
        assertEquals(1, afterRefill.droppedOverflow)
    }

    @Test
    fun retentionEvictsLowestPriorityOldestBeforeNewHigherPriorityEvents() {
        val controller = CinemaReminderController(CinemaReminderPolicy(maxRetained = 3))
        controller.publish(CinemaReminderEvent("p1", CinemaReminderKind.PROGRESS, "p1"))
        controller.publish(CinemaReminderEvent("p2", CinemaReminderKind.PROGRESS, "p2"))
        controller.publish(CinemaReminderEvent("f1", CinemaReminderKind.FAILURE_OR_BLOCKED, "f1"))
        val approval = controller.publish(CinemaReminderEvent("a1", CinemaReminderKind.APPROVAL_REQUIRED, "a1"))
        assertEquals(listOf("a1", "f1", "p2"), approval.reminders.map { it.id })
        assertEquals(3, approval.reminders.size)
        assertEquals(1, approval.droppedOverflow)
        assertEquals(0, approval.ignoredDuplicates)

        val secondApproval = controller.publish(CinemaReminderEvent("a2", CinemaReminderKind.APPROVAL_REQUIRED, "a2"))
        assertEquals(listOf("a1", "a2", "f1"), secondApproval.reminders.map { it.id })
        assertEquals(2, secondApproval.droppedOverflow)

        val rejectedProgress = controller.publish(CinemaReminderEvent("p3", CinemaReminderKind.PROGRESS, "p3"))
        assertEquals(listOf("a1", "a2", "f1"), rejectedProgress.reminders.map { it.id })
        assertEquals(3, rejectedProgress.droppedOverflow)
        assertEquals(0, rejectedProgress.ignoredDuplicates)

        val upgradeWhenFull = controller.publish(CinemaReminderEvent("f1", CinemaReminderKind.APPROVAL_REQUIRED, "f1 approved"))
        assertEquals(listOf("f1", "a1", "a2"), upgradeWhenFull.reminders.map { it.id })
        assertEquals(CinemaReminderKind.APPROVAL_REQUIRED, upgradeWhenFull.reminders.first().kind)
        assertEquals(3, upgradeWhenFull.droppedOverflow)

        val duplicateWhenFull = controller.publish(CinemaReminderEvent("a1", CinemaReminderKind.APPROVAL_REQUIRED, "a1 again"))
        assertEquals(listOf("f1", "a1", "a2"), duplicateWhenFull.reminders.map { it.id })
        assertEquals(1, duplicateWhenFull.ignoredDuplicates)
        assertEquals(3, duplicateWhenFull.droppedOverflow)
    }

    @Test
    fun policyBoundsDuckingFactorAndRetention() {
        assertEquals(CinemaReminderPolicy.DEFAULT_DUCK_FACTOR, CinemaReminderPolicy().effectiveDuckFactor, 0.0001f)
        assertEquals(CinemaReminderPolicy.MIN_DUCK_FACTOR, CinemaReminderPolicy(duckFactor = 0f).effectiveDuckFactor, 0.0001f)
        assertEquals(CinemaReminderPolicy.MAX_DUCK_FACTOR, CinemaReminderPolicy(duckFactor = 5f).effectiveDuckFactor, 0.0001f)
        assertEquals(
            CinemaReminderPolicy.DEFAULT_DUCK_FACTOR,
            CinemaReminderPolicy(duckFactor = Float.NaN).effectiveDuckFactor,
            0.0001f,
        )
        assertEquals(1, CinemaReminderPolicy(maxRetained = 0).effectiveMaxRetained)
        assertEquals(CinemaReminderPolicy.MAX_RETAINED_CEILING, CinemaReminderPolicy(maxRetained = 999).effectiveMaxRetained)
    }

    @Test
    fun kindMappingCoversAgentSessionAndA2aTaskStates() {
        assertEquals(CinemaReminderKind.APPROVAL_REQUIRED, reminderKindForAgentStatus(AgentSessionStatus.AWAITING_APPROVAL))
        assertEquals(CinemaReminderKind.COMPLETED_OR_RESULT, reminderKindForAgentStatus(AgentSessionStatus.COMPLETED))
        assertEquals(CinemaReminderKind.PROGRESS, reminderKindForAgentStatus(AgentSessionStatus.RUNNING))
        assertNull(reminderKindForAgentStatus(AgentSessionStatus.IDLE))

        assertEquals(CinemaReminderKind.APPROVAL_REQUIRED, reminderKindForA2aState(A2aTaskState.INPUT_REQUIRED))
        assertEquals(CinemaReminderKind.FAILURE_OR_BLOCKED, reminderKindForA2aState(A2aTaskState.FAILED))
        assertEquals(CinemaReminderKind.FAILURE_OR_BLOCKED, reminderKindForA2aState(A2aTaskState.CANCELED))
        assertEquals(CinemaReminderKind.FAILURE_OR_BLOCKED, reminderKindForA2aState(A2aTaskState.UNKNOWN))
        assertEquals(CinemaReminderKind.COMPLETED_OR_RESULT, reminderKindForA2aState(A2aTaskState.COMPLETED))
        assertEquals(CinemaReminderKind.PROGRESS, reminderKindForA2aState(A2aTaskState.SUBMITTED))
        assertEquals(CinemaReminderKind.PROGRESS, reminderKindForA2aState(A2aTaskState.WORKING))
        assertFalse(reminderKindForA2aState(A2aTaskState.UNKNOWN) == CinemaReminderKind.COMPLETED_OR_RESULT)
    }

    @Test
    fun reminderDuckingDucksOnceRestoresExactlyAndNeverTouchesPlaybackIntent() {
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryStore())
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/movie.mp4", "movie.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.setVolume(0.8f)
        val beforeState = session.current()
        val setSourceCount = backend.setSourceCalls.size
        val prepareCount = backend.prepareCalls
        val startCount = backend.startCount
        val pauseCount = backend.pauseCount
        val releaseCount = backend.releaseCount
        val volumesBefore = backend.volumeCalls.size
        val transitions = mutableListOf<Boolean>()

        val controller = CinemaReminderController(
            onDuckingChanged = { active ->
                transitions += active
                session.setReminderDucking(active)
            },
        )

        controller.publish(CinemaReminderEvent("r1", CinemaReminderKind.PROGRESS, "turning"))
        assertEquals(listOf(true), transitions)
        assertEquals(volumesBefore + 1, backend.volumeCalls.size)
        assertEquals(0.8f * CinemaReminderPolicy.DEFAULT_DUCK_FACTOR, backend.volumeCalls.last(), 0.0001f)

        controller.publish(CinemaReminderEvent("r2", CinemaReminderKind.APPROVAL_REQUIRED, "needs approval"))
        assertEquals(listOf(true), transitions)
        assertEquals("second reminder must not stack ducking", volumesBefore + 1, backend.volumeCalls.size)
        assertEquals(0.8f * CinemaReminderPolicy.DEFAULT_DUCK_FACTOR, backend.volumeCalls.last(), 0.0001f)

        controller.dismiss("r1")
        assertEquals(listOf(true), transitions)
        assertEquals("dismissing one of two reminders must not restore", volumesBefore + 1, backend.volumeCalls.size)

        controller.dismiss("r2")
        assertEquals(listOf(true, false), transitions)
        assertEquals(volumesBefore + 2, backend.volumeCalls.size)
        assertEquals("restore must be exact base volume", 0.8f, backend.volumeCalls.last(), 0.0001f)

        controller.cancelAll()
        controller.dismiss("r2")
        assertEquals("repeated clears must not duplicate restore", volumesBefore + 2, backend.volumeCalls.size)

        val afterState = session.current()
        assertEquals(beforeState.playback, afterState.playback)
        assertEquals(beforeState.source, afterState.source)
        assertEquals(beforeState.status, afterState.status)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)
        assertEquals(startCount, backend.startCount)
        assertEquals(pauseCount, backend.pauseCount)
        assertEquals(releaseCount, backend.releaseCount)
    }

    @Test
    fun errorAndExitClearRemindersAndRestoreVolumeWithoutChangingPausedIntent() {
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryStore())
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/movie.mp4", "movie.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.setVolume(0.6f)
        session.pause()
        val paused = session.current()
        val startBefore = backend.startCount
        val prepareBefore = backend.prepareCalls
        val setSourceBefore = backend.setSourceCalls.size
        val transitions = mutableListOf<Boolean>()
        val controller = CinemaReminderController(
            onDuckingChanged = { active ->
                transitions += active
                session.setReminderDucking(active)
            },
        )

        controller.publish(CinemaReminderEvent("job", CinemaReminderKind.FAILURE_OR_BLOCKED, "job failed"))
        assertEquals(0.6f * CinemaReminderPolicy.DEFAULT_DUCK_FACTOR, backend.volumeCalls.last(), 0.0001f)
        assertFalse(session.current().playback.isPlaying)

        controller.clearOnError()
        assertEquals(listOf(true, false), transitions)
        assertEquals(0.6f, backend.volumeCalls.last(), 0.0001f)
        val volumesAfterError = backend.volumeCalls.size
        controller.clearOnError()
        assertEquals("repeated error clear must be idempotent", volumesAfterError, backend.volumeCalls.size)

        controller.publish(CinemaReminderEvent("job2", CinemaReminderKind.COMPLETED_OR_RESULT, "job done"))
        controller.clearOnExit()
        assertEquals(listOf(true, false, true, false), transitions)
        assertEquals(0.6f, backend.volumeCalls.last(), 0.0001f)
        val volumesAfterExit = backend.volumeCalls.size
        controller.clearOnExit()
        assertEquals("repeated exit clear must be idempotent", volumesAfterExit, backend.volumeCalls.size)

        val current = session.current()
        assertEquals(PlaybackStatus.PAUSED, current.status)
        assertEquals(paused.playback, current.playback)
        assertEquals(startBefore, backend.startCount)
        assertEquals(prepareBefore, backend.prepareCalls)
        assertEquals(setSourceBefore, backend.setSourceCalls.size)
    }

    @Test
    fun reminderDoesNotChangeVolumeWhenAudioDuckingIsDisabled() {
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryStore())
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/movie.mp4", "movie.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.setAudioDuckingEnabled(false)
        val before = session.current()
        val startBefore = backend.startCount
        val prepareBefore = backend.prepareCalls
        val controller = CinemaReminderController(
            onDuckingChanged = { active -> session.setReminderDucking(active) },
        )

        controller.publish(CinemaReminderEvent("p", CinemaReminderKind.PROGRESS, "progress"))
        assertEquals(0.8f, backend.volumeCalls.last(), 0.0001f)
        assertEquals(before.playback, session.current().playback)
        controller.cancelAll()
        assertEquals(0.8f, backend.volumeCalls.last(), 0.0001f)
        assertEquals(before.source, session.current().source)
        assertEquals(before.status, session.current().status)
        assertEquals(startBefore, backend.startCount)
        assertEquals(prepareBefore, backend.prepareCalls)
    }

    @Test
    fun configuredDuckingFactorIsAppliedAndBounded() {
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(
            backend = backend,
            positionStore = InMemoryStore(),
            reminderDuckFactor = 0.5f,
        )
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/movie.mp4", "movie.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.setVolume(1.0f)

        session.setReminderDucking(true)
        assertEquals(0.5f, backend.volumeCalls.last(), 0.0001f)
        session.setReminderDucking(true)
        val callsAfterIdempotent = backend.volumeCalls.size
        session.setReminderDucking(false)
        assertEquals(1.0f, backend.volumeCalls.last(), 0.0001f)
        assertEquals(callsAfterIdempotent + 1, backend.volumeCalls.size)

        val clampedBackend = RecordingPlaybackBackend()
        val clampedSession = CinemaMediaSession(
            backend = clampedBackend,
            positionStore = InMemoryStore(),
            reminderDuckFactor = 10f,
        )
        clampedSession.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/movie.mp4", "movie.mp4", "video/mp4"),
        )
        clampedSession.onBackendPrepared(60_000L)
        clampedSession.setVolume(1.0f)
        clampedSession.setReminderDucking(true)
        assertEquals(CinemaReminderPolicy.MAX_DUCK_FACTOR, clampedBackend.volumeCalls.last(), 0.0001f)
        clampedSession.setReminderDucking(false)
        assertEquals(1.0f, clampedBackend.volumeCalls.last(), 0.0001f)
    }

    @Test
    fun playbackErrorClearsRemindersAndRestoresVolume() {
        val backend = RecordingPlaybackBackend()
        lateinit var controller: CinemaReminderController
        val session = CinemaMediaSession(
            backend = backend,
            positionStore = InMemoryStore(),
            onPlaybackError = { controller.clearOnError() },
        )
        controller = CinemaReminderController(
            onDuckingChanged = { active -> session.setReminderDucking(active) },
        )
        session.loadNetworkUrl("https://example.com/movie.mp4")
        session.onBackendPrepared(60_000L)
        session.setVolume(0.9f)

        controller.publish(CinemaReminderEvent("r", CinemaReminderKind.PROGRESS, "working"))
        assertEquals(0.9f * CinemaReminderPolicy.DEFAULT_DUCK_FACTOR, backend.volumeCalls.last(), 0.0001f)

        val failed = session.onBackendError("HTTP 500 Internal Server Error")
        assertEquals(PlaybackStatus.ERROR, failed.status)
        assertEquals(LocalMediaSelectionError.HTTP_ERROR, failed.selection.error)
        assertTrue(controller.snapshot.reminders.isEmpty())
        assertFalse(controller.snapshot.duckingActive)
        assertEquals(0.9f, backend.volumeCalls.last(), 0.0001f)
        assertEquals(0.9f, failed.playback.volume, 0.0001f)
    }

    @Test
    fun reminderTextIsSanitizedAndBlankTitleFallsBack() {
        val controller = CinemaReminderController()
        val snapshot = controller.publish(
            CinemaReminderEvent(
                id = "task-1",
                kind = CinemaReminderKind.APPROVAL_REQUIRED,
                title = "Approval https://user:pass@host/x?token=SECRET123 for /data/user/0/app/private.mp4",
                detail = "Authorization: Bearer abcdefghijklmnop",
            ),
        )
        val reminder = snapshot.reminders.single()
        for (needle in listOf("user", "pass", "SECRET123", "/data/user/0", "private.mp4", "abcdefghijklmnop")) {
            assertFalse("reminder leaked $needle -> ${reminder.title} / ${reminder.detail}", reminder.title.contains(needle))
            assertFalse("reminder leaked $needle", reminder.detail.contains(needle))
        }
        assertTrue(reminder.title.isNotBlank())

        val blank = controller.publish(CinemaReminderEvent("blank", CinemaReminderKind.PROGRESS, "   "))
        assertEquals(
            MediaReminderCopy.defaultTitle(CinemaReminderKind.PROGRESS),
            blank.reminders.first { it.id == "blank" }.title,
        )
        assertEquals(CinemaReminderUpstream.AGENT_RESULT_FEED, "NOT_IMPLEMENTED_UPSTREAM")
        assertEquals(CinemaReminderUpstream.REMOTE_MEDIA_CONTENT, "NOT_AVAILABLE_UPSTREAM")
    }

    @Test
    fun reminderSurfaceHasNoApprovalEntryPointAndOnlyDisplayOrDuckingEffects() {
        // Negative-evidence boundary: the exercised controller has no approval/action callbacks to
        // spy on, so these behavioral assertions only prove that reminder calls never start,
        // prepare or release playback and that the sole side effect is idempotent ducking. The
        // proof that no approval/action entry point exists is the parameter whitelist and
        // forbidden-token source contract below.
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryStore())
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/movie.mp4", "movie.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.pause()
        val startBefore = backend.startCount
        val prepareBefore = backend.prepareCalls
        val setSourceBefore = backend.setSourceCalls.size
        val releaseBefore = backend.releaseCount
        val transitions = mutableListOf<Boolean>()

        val controller = CinemaReminderController(
            onDuckingChanged = { active ->
                transitions += active
                session.setReminderDucking(active)
            },
        )
        controller.publish(CinemaReminderEvent("danger", CinemaReminderKind.APPROVAL_REQUIRED, "Dangerous call approval"))
        controller.publish(CinemaReminderEvent("fail", CinemaReminderKind.FAILURE_OR_BLOCKED, "Task failed"))
        controller.dismiss("danger")
        controller.clearOnError()
        controller.publish(CinemaReminderEvent("done", CinemaReminderKind.COMPLETED_OR_RESULT, "Task completed"))
        controller.clearOnExit()

        assertEquals(listOf(true, false, true, false), transitions)
        assertEquals(startBefore, backend.startCount)
        assertEquals(prepareBefore, backend.prepareCalls)
        assertEquals(setSourceBefore, backend.setSourceCalls.size)
        assertEquals(releaseBefore, backend.releaseCount)
        assertFalse(session.current().playback.isPlaying)

        val models = readSource("media/CinemaReminderModels.kt").replace("\r\n", "\n")
        val controllerStart = models.indexOf("class CinemaReminderController(")
        val constructorEnd = models.indexOf(") {", controllerStart)
        assertTrue(controllerStart >= 0 && constructorEnd > controllerStart)
        val constructor = models.substring(controllerStart, constructorEnd)
        assertEquals(
            "controller constructor must stay limited to policy and ducking callback",
            listOf("policy", "onDuckingChanged"),
            parameterNames(constructor),
        )
        val eventStart = models.indexOf("data class CinemaReminderEvent(")
        val eventEnd = models.indexOf(") {", eventStart)
        assertTrue(eventStart >= 0 && eventEnd > eventStart)
        assertEquals(
            "reminder event must carry display metadata only",
            listOf("id", "kind", "title", "detail"),
            parameterNames(models.substring(eventStart, eventEnd)),
        )
        for (forbidden in listOf(
            "onApprove",
            "onPublish",
            "onSend",
            "onDelete",
            "approveReminder",
            "HitlApproval",
            "WorkspaceAction",
            "dangerousCall",
            "delete(",
            "send(",
        )) {
            assertFalse("controller constructor must not accept $forbidden", constructor.contains(forbidden))
            assertFalse("reminder models must not expose $forbidden", models.contains(forbidden))
        }
    }

    @Test
    fun reminderUiAndWidgetsAreWiredWithoutApprovalActionOrNewColorLiterals() {
        val ui = readSource("media/CinemaMediaUi.kt").replace("\r\n", "\n")
        assertTrue(ui.contains("MediaFailureMessages.forError(error)"))
        val overlayStart = ui.indexOf("fun CinemaReminderOverlay(")
        assertTrue("CinemaReminderOverlay must exist", overlayStart >= 0)
        val overlay = ui.substring(overlayStart)
        val overlaySignatureEnd = ui.indexOf(") {", overlayStart)
        assertTrue(overlaySignatureEnd > overlayStart)
        assertEquals(
            "overlay may only take display data plus dismiss and layout params",
            listOf("reminders", "isZh", "onDismiss", "modifier", "maxVisible"),
            parameterNames(ui.substring(overlayStart, overlaySignatureEnd)),
        )
        for (forbidden in listOf(
            "Color(0x",
            "rgba(",
            "onApprove",
            "approveReminder",
            "HitlApproval",
            "WorkspaceAction",
            "onSubmit",
            "delete(",
            "publish(",
            "rememberCoroutineScope",
        )) {
            assertFalse("overlay must not contain $forbidden", overlay.contains(forbidden))
        }
        assertTrue(overlay.contains("onDismiss(reminder.id)"))
        assertTrue(overlay.contains("MediaReminderCopy.manualOnlyNotice(isZh)"))
        val models = readSource("media/CinemaReminderModels.kt").replace("\r\n", "\n")
        assertTrue(models.contains("never auto-approves"))
        assertTrue(models.contains("NOT_IMPLEMENTED_UPSTREAM"))

        for (path in listOf("content/CinemaPlayerWindow.kt", "content/EmbeddedCockpitDecks.kt")) {
            val host = readSource(path).replace("\r\n", "\n")
            assertTrue("$path must collect reminders", host.contains("engine.reminders.collectAsState()"))
            assertTrue("$path must render CinemaReminderOverlay", host.contains("CinemaReminderOverlay("))
            assertTrue("$path must dismiss via engine", host.contains("engine.dismissReminder(id)"))
        }
        val window = readSource("content/CinemaPlayerWindow.kt").replace("\r\n", "\n")
        assertEquals(2, Regex("Color\\(0x").findAll(window).count())

        val engine = readSource("media/CinemaPlaybackEngine.kt").replace("\r\n", "\n")
        assertTrue(engine.contains("reminderController.clearOnError()"))
        assertTrue(engine.contains("onPlaybackError = {"))
        assertTrue(engine.contains("reminderController.clearOnExit()"))
        assertTrue(engine.contains("session.setReminderDucking(active)"))
        assertTrue(engine.contains("fun publishReminder("))
        assertTrue(engine.contains("fun dismissReminder("))
    }

    private fun parameterNames(signature: String): List<String> {
        val open = signature.indexOf('(')
        if (open < 0) return emptyList()
        val parameters = mutableListOf<String>()
        val current = StringBuilder()
        var parens = 0
        var angles = 0
        var braces = 0
        var brackets = 0
        var inString = false
        var escaped = false
        for (index in open + 1 until signature.length) {
            val ch = signature[index]
            if (inString) {
                current.append(ch)
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> {
                    inString = true
                    current.append(ch)
                }
                '(' -> {
                    parens += 1
                    current.append(ch)
                }
                ')' -> {
                    if (parens == 0) break
                    parens -= 1
                    current.append(ch)
                }
                '<' -> {
                    angles += 1
                    current.append(ch)
                }
                '>' -> {
                    if (angles > 0) angles -= 1
                    current.append(ch)
                }
                '{' -> {
                    braces += 1
                    current.append(ch)
                }
                '}' -> {
                    if (braces > 0) braces -= 1
                    current.append(ch)
                }
                '[' -> {
                    brackets += 1
                    current.append(ch)
                }
                ']' -> {
                    if (brackets > 0) brackets -= 1
                    current.append(ch)
                }
                ',' -> {
                    if (parens == 0 && angles == 0 && braces == 0 && brackets == 0) {
                        parameters += current.toString()
                        current.setLength(0)
                    } else {
                        current.append(ch)
                    }
                }
                else -> current.append(ch)
            }
        }
        parameters += current.toString()
        return parameters.mapNotNull { parameterName(it) }
    }

    private fun parameterName(parameter: String): String? {
        val declaration = parameter.substringBefore('=').trim()
        val colon = declaration.indexOf(':')
        if (colon < 0) return null
        return Regex("""([A-Za-z_]\w*)$""")
            .find(declaration.substring(0, colon).trim())
            ?.groupValues
            ?.get(1)
    }

    private fun readSource(relativePath: String): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/$relativePath"
        val candidates = listOf(
            File(relative),
            File("apps/agent-workbench/app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Source not found: $relative")
    }

    private class InMemoryStore : PlaybackPositionStore {
        var saved: SavedPlaybackState? = null
        override fun load(): SavedPlaybackState? = saved
        override fun save(snapshot: SavedPlaybackState) {
            saved = snapshot
        }
        override fun clear() {
            saved = null
        }
    }

    private class RecordingPlaybackBackend : PlaybackBackend {
        override val createdPlayerCount: Int = 1
        override var isPlaying: Boolean = false
        override val currentPositionMs: Long = 0L
        override val durationMs: Long = 60_000L
        override var activeSurfaceOwner: String? = null
        override val audioOutputCount: Int = 0
        val setSourceCalls = mutableListOf<MediaSource>()
        val volumeCalls = mutableListOf<Float>()
        var prepareCalls: Int = 0
        var startCount: Int = 0
        var pauseCount: Int = 0
        var releaseCount: Int = 0

        override fun setSource(source: MediaSource) {
            setSourceCalls += source
        }
        override fun prepare() {
            prepareCalls += 1
        }
        override fun start() {
            startCount += 1
            isPlaying = true
        }
        override fun pause() {
            pauseCount += 1
            isPlaying = false
        }
        override fun seekTo(positionMs: Long) = Unit
        override fun setVolume(volume: Float) {
            volumeCalls += volume
        }
        override fun attachSurface(ownerId: String, surface: Any?) {
            activeSurfaceOwner = ownerId
        }
        override fun detachSurface(ownerId: String) {
            if (activeSurfaceOwner == ownerId) activeSurfaceOwner = null
        }
        override fun release() {
            releaseCount += 1
            isPlaying = false
        }
    }
}
