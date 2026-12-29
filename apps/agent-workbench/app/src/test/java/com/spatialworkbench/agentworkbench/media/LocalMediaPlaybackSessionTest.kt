package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KR1.7 MEDIA-01 / MEDIA-03 pure JVM contract tests.
 *
 * Honest limits: no Android MediaPlayer, ContentResolver, SAF picker UI or PICO hardware decode
 * is exercised here. The fake backend records every call so tests can prove denied/cancelled
 * selections never read content and mode switches reuse one player/surface.
 */
class LocalMediaPlaybackSessionTest {
    @Test
    fun authorizedLocalPickPreparesPlaysPausesResumesSeeksAndRestores() {
        val backend = FakePlaybackBackend()
        val store = InMemoryPlaybackStore()
        val session = CinemaMediaSession(backend, store)
        session.attachSurface("cinema_window", "surface-window")

        val selected = session.selectLocalMedia(
            LocalMediaPickResult.Authorized(
                uri = "content://com.android.providers.media.documents/document/video%3A42",
                displayName = "trip.mp4",
                mimeType = "video/mp4",
            ),
        )
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, selected.source.kind)
        assertTrue(selected.source.isLocalDocument)
        assertEquals(PlaybackStatus.PREPARING, selected.status)
        assertNull(selected.selection.error)
        assertEquals(1, backend.createdPlayerCount)
        assertEquals(1, backend.prepareCalls)
        assertEquals(
            "content://com.android.providers.media.documents/document/video%3A42",
            selected.playback.sourceUrl,
        )
        assertEquals("trip.mp4", selected.playback.activeTitle)

        val prepared = session.onBackendPrepared(120_000L)
        assertEquals(PlaybackStatus.PLAYING, prepared.status)
        assertTrue(prepared.playback.isPlaying)
        assertEquals(120_000L, prepared.playback.durationMs)
        assertTrue(backend.isPlaying)
        assertEquals(1, backend.startCount)
        assertEquals(1, backend.audioOutputCount)

        val paused = session.pause()
        assertEquals(PlaybackStatus.PAUSED, paused.status)
        assertFalse(paused.playback.isPlaying)
        assertFalse(backend.isPlaying)
        assertEquals(0, backend.audioOutputCount)

        val seeked = session.seekTo(45_000L)
        assertEquals(45_000L, seeked.playback.positionMs)
        assertEquals(45_000L, backend.currentPositionMs)
        assertEquals(listOf(45_000L), backend.seekCalls)

        val resumed = session.resume { true }
        assertEquals(PlaybackStatus.PLAYING, resumed.status)
        assertTrue(resumed.playback.isPlaying)
        assertTrue(backend.isPlaying)

        backend.simulatePosition(47_500L)
        val snapshot = session.saveSnapshot()
        assertEquals(47_500L, snapshot.positionMs)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, snapshot.source.kind)
        assertEquals(0.8f, snapshot.volume, 0.0001f)

        val restoredBackend = FakePlaybackBackend()
        val restored = CinemaMediaSession(restoredBackend, store)
        val restoredState = restored.restoreSaved(validateLocal = { true })
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, restoredState.source.kind)
        assertEquals(47_500L, restoredState.playback.positionMs)
        assertEquals(PlaybackStatus.READY, restoredState.status)
        assertFalse(restoredState.playback.isPlaying)
        assertFalse(restoredBackend.isPlaying)
        assertEquals(1, restoredBackend.prepareCalls)
        val restoredPrepared = restored.onBackendPrepared(120_000L)
        assertEquals(47_500L, restoredPrepared.playback.positionMs)
        assertEquals(47_500L, restoredBackend.currentPositionMs)
        assertEquals(listOf(47_500L), restoredBackend.seekCalls)
    }

    @Test
    fun cancelledPickIsNoOpAndDoesNotTouchBackendOrPlayback() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.seekTo(12_000L)
        val before = session.current()
        val sourceCount = backend.setSourceCalls.size
        val prepareCount = backend.prepareCalls
        val seekCount = backend.seekCalls.size

        val after = session.selectLocalMedia(LocalMediaPickResult.Cancelled)

        assertEquals(before, after)
        assertEquals(sourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)
        assertEquals(seekCount, backend.seekCalls.size)
        assertNull(after.selection.error)
    }

    @Test
    fun permissionDeniedAndUnreadableEnterRetryableExitErrorWithoutChangingPlayback() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.seekTo(9_000L)
        val before = session.current()
        val backendCalls = backend.setSourceCalls.size to backend.prepareCalls

        val denied = session.selectLocalMedia(
            LocalMediaPickResult.PermissionDenied("read permission denied"),
        )
        assertEquals(before.source, denied.source)
        assertEquals(before.playback, denied.playback)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, denied.selection.error)
        assertTrue(denied.selection.canRetry)
        assertTrue(denied.selection.canExit)
        assertEquals(backendCalls, backend.setSourceCalls.size to backend.prepareCalls)
        assertTrue("existing playback must continue", backend.isPlaying)

        val dismissed = session.dismissSelectionError()
        assertNull(dismissed.selection.error)
        assertEquals(before.playback, dismissed.playback)

        val unreadable = session.selectLocalMedia(
            LocalMediaPickResult.UriUnreadable("cannot open uri"),
        )
        assertEquals(LocalMediaSelectionError.URI_UNREADABLE, unreadable.selection.error)
        assertEquals(before.playback, unreadable.playback)
        assertEquals(backendCalls, backend.setSourceCalls.size to backend.prepareCalls)

        val retrying = session.retrySelection()
        assertEquals(LocalMediaSelectionError.URI_UNREADABLE, retrying.selection.error)
        assertTrue(retrying.selection.inProgress)
        assertEquals(before.playback, retrying.playback)
        val retryCancelled = session.selectLocalMedia(LocalMediaPickResult.Cancelled)
        assertEquals(LocalMediaSelectionError.URI_UNREADABLE, retryCancelled.selection.error)
        assertFalse(retryCancelled.selection.inProgress)
        assertEquals(before.playback, retryCancelled.playback)
        assertEquals(backendCalls, backend.setSourceCalls.size to backend.prepareCalls)
    }

    @Test
    fun unsupportedFormatsAndInvalidOrNonLocalUrisFailClosed() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        val initial = session.current()
        val cases = listOf(
            LocalMediaPickResult.UnsupportedFormat("image/png", "photo.png") to
                LocalMediaSelectionError.UNSUPPORTED_FORMAT,
            LocalMediaPickResult.InvalidUri("missing-scheme") to
                LocalMediaSelectionError.INVALID_URI,
            LocalMediaPickResult.Authorized(
                "https://example.com/video.mp4",
                "video.mp4",
                "video/mp4",
            ) to LocalMediaSelectionError.INVALID_URI,
            LocalMediaPickResult.Authorized(
                "file:///sdcard/video.mp4",
                "video.mp4",
                "video/mp4",
            ) to LocalMediaSelectionError.INVALID_URI,
            LocalMediaPickResult.Authorized(
                "content://docs/notes.txt",
                "notes.txt",
                "text/plain",
            ) to LocalMediaSelectionError.UNSUPPORTED_FORMAT,
            LocalMediaPickResult.Authorized("", "empty", "video/mp4") to
                LocalMediaSelectionError.INVALID_URI,
        )
        for ((pick, expectedError) in cases) {
            val next = session.selectLocalMedia(pick)
            assertEquals("case $pick", expectedError, next.selection.error)
            assertTrue("case $pick canRetry", next.selection.canRetry)
            assertTrue("case $pick canExit", next.selection.canExit)
            assertEquals("case $pick source", initial.source, next.source)
            assertEquals("case $pick playback", initial.playback, next.playback)
        }
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)
    }

    @Test
    fun builtInDemoAndNetworkUrlAreNeverLocalAuthorizedSelections() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")

        val network = session.loadNetworkUrl("https://example.com/demo.mp4")
        assertEquals(MediaSourceKind.NETWORK_URL, network.source.kind)
        assertFalse(network.source.isLocalDocument)
        assertEquals("https://example.com/demo.mp4", network.playback.sourceUrl)
        session.onBackendPrepared(30_000L)

        val demo = session.loadNetworkUrl("   ")
        assertEquals(MediaSourceKind.BUILTIN_DEMO, demo.source.kind)
        assertFalse(demo.source.isLocalDocument)
        assertEquals("", demo.playback.sourceUrl)
        assertTrue(demo.playback.activeTitle.contains("Spatial Cinema Demo"))
    }

    @Test
    fun switchingBetweenEmbeddedAndWindowReusesSinglePlayerAndSingleSurface() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_embedded", "surface-embedded")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(90_000L)
        assertEquals(1, backend.createdPlayerCount)
        assertEquals("cinema_embedded", backend.activeSurfaceOwner)
        assertEquals(1, backend.audioOutputCount)
        assertEquals(1, backend.startCount)

        val toWindow = session.attachSurface("cinema_window", "surface-window")
        assertEquals("cinema_window", toWindow.activeSurfaceOwner)
        assertEquals("cinema_window", backend.activeSurfaceOwner)
        assertEquals(1, backend.createdPlayerCount)
        assertEquals(1, backend.audioOutputCount)
        assertEquals(0, backend.releaseCount)
        assertEquals(1, backend.prepareCalls)
        assertTrue(backend.isPlaying)

        val backToEmbedded = session.detachSurface("cinema_window")
        assertEquals("cinema_embedded", backToEmbedded.activeSurfaceOwner)
        assertEquals("cinema_embedded", backend.activeSurfaceOwner)
        assertEquals(1, backend.createdPlayerCount)
        assertEquals(1, backend.audioOutputCount)
        assertEquals(0, backend.releaseCount)
        assertTrue(backend.isPlaying)

        val detachedAll = session.detachSurface("cinema_embedded")
        assertNull(detachedAll.activeSurfaceOwner)
        assertNull(backend.activeSurfaceOwner)
        assertEquals(0, backend.audioOutputCount)
        assertFalse(backend.isPlaying)
        assertEquals(1, backend.createdPlayerCount)
        assertEquals(0, backend.releaseCount)
    }

    @Test
    fun restoringPersistedLocalSelectionWithoutPermissionStaysFailedClosedAfterEnsurePreparedAndOffersRetry() {
        val backend = FakePlaybackBackend()
        val saved = SavedPlaybackState(
            source = MediaSource.LocalDocument(
                "content://docs/private.mp4",
                "private.mp4",
                "video/mp4",
            ),
            positionMs = 15_000L,
            durationMs = 60_000L,
            volume = 0.6f,
            isPlaying = true,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val store = InMemoryPlaybackStore().apply { this.saved = saved }
        val session = CinemaMediaSession(backend, store)
        var validated: String? = null

        val state = session.restoreSaved { uri ->
            validated = uri
            false
        }

        assertEquals("content://docs/private.mp4", validated)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, state.source.kind)
        assertEquals("content://docs/private.mp4", state.playback.sourceUrl)
        assertEquals(15_000L, state.playback.positionMs)
        assertEquals(60_000L, state.playback.durationMs)
        assertEquals(0.6f, state.playback.volume, 0.0001f)
        assertFalse(state.playback.isPlaying)
        assertEquals(PlaybackStatus.ERROR, state.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, state.selection.error)
        assertTrue(state.selection.canRetry)
        assertTrue(state.selection.canExit)
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)

        // Real wiring: HomePage restores the saved playback into the workspace, then the
        // surface attaches and calls ensurePrepared. None of these may clear the rejection.
        val restoredPlayback = CinemaPlaybackMapping.playbackFromSaved(saved, isPlaying = false).copy(
            theaterDimming = true,
            audioDuckingEnabled = true,
        )
        val synced = session.syncFromWorkspace(restoredPlayback) { false }
        assertEquals(PlaybackStatus.ERROR, synced.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, synced.selection.error)
        session.ensurePrepared()
        session.attachSurface("cinema_window", "surface")
        session.ensurePrepared()
        val after = session.current()
        assertEquals(PlaybackStatus.ERROR, after.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, after.selection.error)
        assertTrue(after.selection.canRetry)
        assertTrue(after.selection.canExit)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, after.source.kind)
        assertEquals(saved.positionMs, after.playback.positionMs)
        assertFalse(after.playback.isPlaying)
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)
        assertFalse(backend.isPlaying)
        assertEquals(saved, store.saved)

        val persisted = SavedPlaybackCodec.encode(
            CinemaPlaybackMapping.savedFromPlayback(restoredPlayback)!!,
        )
        val decoded = SavedPlaybackCodec.decode(persisted)
        assertNotNull(decoded)
        val savedLocal = saved.source as MediaSource.LocalDocument
        val decodedLocal = decoded!!.source as MediaSource.LocalDocument
        assertEquals(savedLocal.uri, decodedLocal.uri)
        assertEquals(savedLocal.displayName, decodedLocal.displayName)
        assertEquals(saved.positionMs, decoded.positionMs)
        assertEquals(saved.durationMs, decoded.durationMs)
    }

    @Test
    fun samplingPositionRefreshesPlayingStateAndNotifiesOnlyOnChange() {
        val backend = FakePlaybackBackend()
        var notifications = 0
        var latest: CinemaMediaState? = null
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore()) { state ->
            notifications += 1
            latest = state
        }
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        val beforeSample = notifications
        backend.simulatePosition(1_500L)

        val sampled = session.samplePosition()

        assertEquals(1_500L, sampled.playback.positionMs)
        assertEquals(60_000L, sampled.playback.durationMs)
        assertEquals(PlaybackStatus.PLAYING, sampled.status)
        assertTrue(notifications > beforeSample)
        assertEquals(sampled, latest)
        val afterFirstSample = notifications
        val same = session.samplePosition()
        assertEquals(sampled, same)
        assertEquals(afterFirstSample, notifications)
    }

    @Test
    fun workspaceExternalPauseSamplesBackendPositionBeforeSavingSnapshot() {
        val backend = FakePlaybackBackend()
        val store = InMemoryPlaybackStore()
        val announcements = mutableListOf<CinemaMediaState>()
        val session = CinemaMediaSession(backend, store) { announcements += it }
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        backend.simulatePosition(33_250L)

        val pausedRequest = session.current().playback.copy(
            isPlaying = false,
            volume = 0.4f,
            theaterDimming = true,
        )
        val synced = session.syncFromWorkspace(pausedRequest) { true }

        assertEquals(33_250L, synced.playback.positionMs)
        assertEquals(60_000L, synced.playback.durationMs)
        assertFalse(synced.playback.isPlaying)
        assertEquals(PlaybackStatus.PAUSED, synced.status)
        assertFalse(backend.isPlaying)
        assertEquals(33_250L, store.saved?.positionMs)
        assertFalse(store.saved?.isPlaying ?: true)
        assertTrue(announcements.isNotEmpty())
        assertEquals(synced, announcements.last())
    }

    @Test
    fun workspaceSyncRejectsDisallowedNetworkSchemesWithoutTouchingBackend() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        val before = session.current()

        val rejected = session.syncFromWorkspace(
            before.playback.copy(
                sourceUrl = "file:///sdcard/secret.mp4",
                activeTitle = "secret.mp4",
                isPlaying = true,
            ),
        ) { true }

        assertEquals(LocalMediaSelectionError.INVALID_URI, rejected.selection.error)
        assertTrue(rejected.selection.canRetry)
        assertTrue(rejected.selection.canExit)
        assertEquals(before.source, rejected.source)
        assertEquals(before.playback, rejected.playback)
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)
    }

    @Test
    fun loadNetworkUrlRejectsDisallowedSchemesAndAcceptsRtsp() {
        for (bad in listOf(
            "file:///sdcard/video.mp4",
            "content://docs/video.mp4",
            "ftp://example.com/video.mp4",
            "javascript:alert(1)",
        )) {
            val backend = FakePlaybackBackend()
            val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
            val before = session.current()

            val rejected = session.loadNetworkUrl(bad)

            assertEquals("case $bad", LocalMediaSelectionError.INVALID_URI, rejected.selection.error)
            assertTrue("case $bad canRetry", rejected.selection.canRetry)
            assertTrue("case $bad canExit", rejected.selection.canExit)
            assertEquals("case $bad source", before.source, rejected.source)
            assertEquals("case $bad playback", before.playback, rejected.playback)
            assertTrue("case $bad backend", backend.setSourceCalls.isEmpty())
            assertEquals(0, backend.prepareCalls)
            assertEquals(0, backend.createdPlayerCount)
        }

        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        val rtsp = session.loadNetworkUrl("rtsp://example.com/live")
        assertEquals(MediaSourceKind.NETWORK_URL, rtsp.source.kind)
        assertEquals("rtsp://example.com/live", rtsp.playback.sourceUrl)
        assertEquals(1, backend.setSourceCalls.size)
    }

    @Test
    fun workspaceSyncUpdatesVolumeAndPlaybackWithoutRecreatingPlayer() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_embedded", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)

        val synced = session.syncFromWorkspace(
            CinemaPlaybackState(
                isPlaying = false,
                volume = 0.35f,
                aspectRatio = CinemaAspectRatio.CINEMASCOPE_21_9,
                theaterDimming = false,
                audioDuckingEnabled = false,
                positionMs = 60_000L,
                durationMs = 60_000L,
                sourceUrl = "content://docs/a.mp4",
                activeTitle = "a.mp4",
            ),
        ) { true }

        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, synced.source.kind)
        assertFalse(synced.playback.isPlaying)
        assertEquals(0.35f, synced.playback.volume, 0.0001f)
        assertEquals(CinemaAspectRatio.CINEMASCOPE_21_9, synced.playback.aspectRatio)
        assertFalse(backend.isPlaying)
        assertEquals(1, backend.createdPlayerCount)
        assertEquals(1, backend.prepareCalls)
        assertEquals(0.35f, backend.volumeCalls.last(), 0.0001f)
    }

    @Test
    fun rejectedRestoreIgnoresExternalPlayAndDismissReturnsToRecoverableIdle() {
        val backend = FakePlaybackBackend()
        val saved = SavedPlaybackState(
            source = MediaSource.LocalDocument(
                "content://docs/private.mp4",
                "private.mp4",
                "video/mp4",
            ),
            positionMs = 15_000L,
            durationMs = 60_000L,
            volume = 0.6f,
            isPlaying = true,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val store = InMemoryPlaybackStore().apply { this.saved = saved }
        val announcements = mutableListOf<CinemaMediaState>()
        val session = CinemaMediaSession(backend, store) { announcements += it }
        session.attachSurface("cinema_window", "surface")

        val rejected = session.restoreSaved { false }
        assertEquals(PlaybackStatus.ERROR, rejected.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, rejected.selection.error)
        assertFalse(rejected.playback.isPlaying)
        val setSourceCount = backend.setSourceCalls.size
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.startCount)
        assertTrue(backend.volumeCalls.isEmpty())

        // ACP cinema.control playing=true / wing panel play dispatches workspace isPlaying=true
        // while sourceUrl is unchanged; the rejected state must ignore it.
        val synced = session.syncFromWorkspace(rejected.playback.copy(isPlaying = true)) { false }
        assertEquals(PlaybackStatus.ERROR, synced.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, synced.selection.error)
        assertFalse(synced.playback.isPlaying)
        assertFalse(backend.isPlaying)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.startCount)
        assertTrue(backend.volumeCalls.isEmpty())
        assertEquals(synced, announcements.last())

        // Direct session play toggle must not enter PREPARING either.
        val toggled = session.togglePlayPause { true }
        assertEquals(PlaybackStatus.ERROR, toggled.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, toggled.selection.error)
        assertFalse(toggled.playback.isPlaying)
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.startCount)

        val dismissed = session.dismissSelectionError()
        assertEquals(PlaybackStatus.IDLE, dismissed.status)
        assertNull(dismissed.selection.error)
        assertFalse(dismissed.playback.isPlaying)
        assertEquals(MediaSourceKind.BUILTIN_DEMO, dismissed.source.kind)
        assertEquals("", dismissed.playback.sourceUrl)
        assertFalse(backend.isPlaying)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.startCount)
        assertEquals(saved, store.saved)

        // After dismiss the picker path works again and prepares the newly authorized file.
        val retried = session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/new.mp4", "new.mp4", "video/mp4"),
        )
        assertEquals(PlaybackStatus.PREPARING, retried.status)
        assertNull(retried.selection.error)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, retried.source.kind)
        assertEquals("content://docs/new.mp4", retried.playback.sourceUrl)
        assertEquals(1, backend.setSourceCalls.size)
        assertEquals(1, backend.prepareCalls)
        assertEquals(1, backend.createdPlayerCount)
    }

    @Test
    fun dismissThenPlayEntryPointsPrepareDemoInsteadOfStallingInUnbackedPreparing() {
        val entries = listOf<Pair<String, (CinemaMediaSession) -> CinemaMediaState>>(
            "resume" to { session -> session.resume { true } },
            "togglePlayPause" to { session -> session.togglePlayPause { true } },
        )
        for ((label, play) in entries) {
            val backend = FakePlaybackBackend()
            val saved = SavedPlaybackState(
                source = MediaSource.LocalDocument(
                    "content://docs/private.mp4",
                    "private.mp4",
                    "video/mp4",
                ),
                positionMs = 15_000L,
                durationMs = 60_000L,
                volume = 0.6f,
                isPlaying = true,
                theaterDimming = true,
                audioDuckingEnabled = true,
                aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
            )
            val store = InMemoryPlaybackStore().apply { this.saved = saved }
            val session = CinemaMediaSession(backend, store)
            session.attachSurface("cinema_window", "surface")

            val rejected = session.restoreSaved { false }
            assertEquals("$label rejected", PlaybackStatus.ERROR, rejected.status)

            val dismissed = session.dismissSelectionError()
            assertEquals("$label dismissed status", PlaybackStatus.IDLE, dismissed.status)
            assertEquals(
                "$label dismissed source",
                MediaSourceKind.BUILTIN_DEMO,
                dismissed.source.kind,
            )
            assertNull("$label dismissed error", dismissed.selection.error)
            assertFalse("$label dismissed playing", dismissed.playback.isPlaying)
            assertFalse("$label dismissed backend", backend.isPlaying)
            val setSourceBefore = backend.setSourceCalls.size
            val prepareBefore = backend.prepareCalls
            val startBefore = backend.startCount
            assertEquals("$label dismiss auto-prepares", 0, prepareBefore)
            assertEquals("$label dismiss starts backend", 0, startBefore)

            val started = play(session)
            assertEquals(
                "$label setSource delta",
                setSourceBefore + 1,
                backend.setSourceCalls.size,
            )
            assertEquals("$label prepare delta", prepareBefore + 1, backend.prepareCalls)
            assertEquals("$label started status", PlaybackStatus.PREPARING, started.status)
            assertTrue("$label started play flag", started.playback.isPlaying)
            assertNull("$label started error", started.selection.error)
            assertEquals(
                "$label started source",
                MediaSource.BuiltInDemo,
                backend.setSourceCalls.last(),
            )
            assertFalse("$label awaits onBackendPrepared", backend.isPlaying)

            val prepared = session.onBackendPrepared(6000L)
            assertEquals("$label prepared status", PlaybackStatus.PLAYING, prepared.status)
            assertTrue("$label prepared play flag", prepared.playback.isPlaying)
            assertTrue("$label backend playing", backend.isPlaying)
            assertEquals("$label start count", 1, backend.startCount)
        }
    }

    @Test
    fun idleLocalDocumentPlayStartRejectsUnauthorizedBeforeReadingOrPlaying() {
        val entries = listOf<
            Pair<String, (CinemaMediaSession, (String) -> Boolean) -> CinemaMediaState>,
        >(
            "resume" to { session, validate -> session.resume(validate) },
            "togglePlayPause" to { session, validate -> session.togglePlayPause(validate) },
        )
        for ((label, play) in entries) {
            val backend = FakePlaybackBackend()
            val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
            session.attachSurface("cinema_window", "surface")
            session.selectLocalMedia(
                LocalMediaPickResult.Authorized(
                    "content://docs/private.mp4",
                    "private.mp4",
                    "video/mp4",
                ),
            )
            session.onBackendPrepared(60_000L)
            session.pause()
            session.release()
            val released = session.current()
            assertEquals("$label released status", PlaybackStatus.IDLE, released.status)
            assertEquals(
                "$label released source",
                MediaSourceKind.LOCAL_DOCUMENT,
                released.source.kind,
            )
            assertFalse("$label released play flag", released.playback.isPlaying)
            assertFalse("$label released backend", backend.isPlaying)
            val setSourceBefore = backend.setSourceCalls.size
            val prepareBefore = backend.prepareCalls
            val startBefore = backend.startCount
            var validatedUri: String? = null

            val rejected = play(session) { uri ->
                validatedUri = uri
                false
            }

            assertEquals("$label validated uri", "content://docs/private.mp4", validatedUri)
            assertEquals("$label rejected status", PlaybackStatus.IDLE, rejected.status)
            assertEquals(
                "$label rejected error",
                LocalMediaSelectionError.PERMISSION_DENIED,
                rejected.selection.error,
            )
            assertFalse("$label rejected play flag", rejected.playback.isPlaying)
            assertEquals("$label rejected setSource", setSourceBefore, backend.setSourceCalls.size)
            assertEquals("$label rejected prepare", prepareBefore, backend.prepareCalls)
            assertEquals("$label rejected start", startBefore, backend.startCount)
            assertFalse("$label rejected backend", backend.isPlaying)
            assertEquals("$label rejected created players", 1, backend.createdPlayerCount)
        }
    }

    @Test
    fun productionPlaybackControlsValidateIdleLocalDocumentBeforePreparingOrPlaying() {
        val entries = listOf<Pair<String, (CinemaPlaybackControls) -> CinemaMediaState>>(
            "resume" to { controls -> controls.resume() },
            "togglePlayPause" to { controls -> controls.togglePlayPause() },
        )
        for ((label, play) in entries) {
            val deniedBackend = FakePlaybackBackend()
            val deniedSession = CinemaMediaSession(deniedBackend, InMemoryPlaybackStore())
            deniedSession.attachSurface("cinema_window", "surface")
            deniedSession.selectLocalMedia(
                LocalMediaPickResult.Authorized(
                    "content://docs/private.mp4",
                    "private.mp4",
                    "video/mp4",
                ),
            )
            deniedSession.onBackendPrepared(60_000L)
            deniedSession.pause()
            deniedSession.release()
            val deniedReleased = deniedSession.current()
            assertEquals("$label denied released status", PlaybackStatus.IDLE, deniedReleased.status)
            assertEquals(
                "$label denied released source",
                MediaSourceKind.LOCAL_DOCUMENT,
                deniedReleased.source.kind,
            )
            val deniedSetSourceBefore = deniedBackend.setSourceCalls.size
            val deniedPrepareBefore = deniedBackend.prepareCalls
            val deniedStartBefore = deniedBackend.startCount
            var deniedUri: String? = null
            val deniedControls = CinemaPlaybackControls(deniedSession) { uri ->
                deniedUri = uri
                false
            }

            val denied = play(deniedControls)

            assertEquals("$label denied validated uri", "content://docs/private.mp4", deniedUri)
            assertEquals("$label denied status", PlaybackStatus.IDLE, denied.status)
            assertEquals(
                "$label denied error",
                LocalMediaSelectionError.PERMISSION_DENIED,
                denied.selection.error,
            )
            assertFalse("$label denied play flag", denied.playback.isPlaying)
            assertEquals(
                "$label denied setSource",
                deniedSetSourceBefore,
                deniedBackend.setSourceCalls.size,
            )
            assertEquals("$label denied prepare", deniedPrepareBefore, deniedBackend.prepareCalls)
            assertEquals("$label denied start", deniedStartBefore, deniedBackend.startCount)
            assertFalse("$label denied backend", deniedBackend.isPlaying)
            assertEquals("$label denied created players", 1, deniedBackend.createdPlayerCount)

            val allowedBackend = FakePlaybackBackend()
            val allowedSession = CinemaMediaSession(allowedBackend, InMemoryPlaybackStore())
            allowedSession.attachSurface("cinema_window", "surface")
            allowedSession.selectLocalMedia(
                LocalMediaPickResult.Authorized(
                    "content://docs/private.mp4",
                    "private.mp4",
                    "video/mp4",
                ),
            )
            allowedSession.onBackendPrepared(60_000L)
            allowedSession.pause()
            allowedSession.release()
            val allowedReleased = allowedSession.current()
            assertEquals("$label allowed released status", PlaybackStatus.IDLE, allowedReleased.status)
            allowedSession.attachSurface("cinema_window", "surface")
            val allowedSetSourceBefore = allowedBackend.setSourceCalls.size
            val allowedPrepareBefore = allowedBackend.prepareCalls
            var allowedUri: String? = null
            val allowedControls = CinemaPlaybackControls(allowedSession) { uri ->
                allowedUri = uri
                true
            }

            val started = play(allowedControls)

            assertEquals("$label allowed validated uri", "content://docs/private.mp4", allowedUri)
            assertEquals("$label allowed status", PlaybackStatus.PREPARING, started.status)
            assertNull("$label allowed error", started.selection.error)
            assertTrue("$label allowed play flag", started.playback.isPlaying)
            assertEquals(
                "$label allowed setSource",
                allowedSetSourceBefore + 1,
                allowedBackend.setSourceCalls.size,
            )
            assertEquals(
                "$label allowed source",
                MediaSource.LocalDocument("content://docs/private.mp4", "private.mp4", "video/mp4"),
                allowedBackend.setSourceCalls.last(),
            )
            assertEquals(
                "$label allowed prepare",
                allowedPrepareBefore + 1,
                allowedBackend.prepareCalls,
            )
            assertFalse("$label allowed awaits prepared", allowedBackend.isPlaying)
            val prepared = allowedSession.onBackendPrepared(60_000L)
            assertEquals("$label allowed prepared status", PlaybackStatus.PLAYING, prepared.status)
            assertTrue("$label allowed prepared backend", allowedBackend.isPlaying)
        }
    }

    @Test
    fun idleSelectionErrorIgnoresExternalPlayWithoutPreparing() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        session.pause()
        session.release()
        val rejected = session.loadNetworkUrl("file://host/share/x.mp4")
        assertEquals(PlaybackStatus.IDLE, rejected.status)
        assertEquals(LocalMediaSelectionError.INVALID_URI, rejected.selection.error)
        assertFalse(rejected.playback.isPlaying)
        val setSourceCount = backend.setSourceCalls.size
        val prepareCount = backend.prepareCalls

        val synced = session.syncFromWorkspace(rejected.playback.copy(isPlaying = true)) { true }

        assertEquals(PlaybackStatus.IDLE, synced.status)
        assertEquals(LocalMediaSelectionError.INVALID_URI, synced.selection.error)
        assertFalse(synced.playback.isPlaying)
        assertFalse(backend.isPlaying)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)
    }

    @Test
    fun idleSelectionErrorBlocksEnsurePreparedAndPrepareCurrentSource() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        val rejected = session.selectLocalMedia(LocalMediaPickResult.PermissionDenied("denied"))
        assertEquals(PlaybackStatus.IDLE, rejected.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, rejected.selection.error)
        val before = session.current()

        session.ensurePrepared()
        val afterEnsure = session.current()
        assertEquals(before, afterEnsure)
        assertEquals(PlaybackStatus.IDLE, afterEnsure.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, afterEnsure.selection.error)
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)

        session.prepareCurrentSource()
        val afterPrepare = session.current()
        assertEquals(before, afterPrepare)
        assertEquals(PlaybackStatus.IDLE, afterPrepare.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, afterPrepare.selection.error)
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
        assertEquals(0, backend.createdPlayerCount)
        assertFalse(backend.isPlaying)
    }

    @Test
    fun networkUrlValidationPinsSchemeWhitelistAuthorityAndWhitespaceControls() {
        val allowed = listOf(
            "http://example.com/a.mp4",
            "https://example.com/a.mp4",
            "rtsp://example.com/live",
            "rtsps://example.com/live",
            "https://example.com/a.mp4?x=1#y",
            "  https://example.com/a.mp4  ",
        )
        for (url in allowed) {
            assertTrue("allowed $url", LocalMediaValidation.isAllowedNetworkUrl(url))
        }

        val rejected = listOf(
            "file://host/share/x.mp4",
            "file:///sdcard/x.mp4",
            "content://docs/x.mp4",
            "ftp://example.com/x.mp4",
            "javascript:alert(1)",
            "http:///x",
            "rtsp:///x",
            "https://",
            "https:///path",
            "https://?x=1",
            "https://#frag",
            "http://",
            "http:/example.com/x.mp4",
            "https://example.com/a b.mp4",
            "https://example.com/a\tb.mp4",
            "https://example.com/a\nb.mp4",
            "https://example.com/a\u0001b.mp4",
            "https://example.com/a\u0000b.mp4",
            "",
            "   ",
        )
        for (url in rejected) {
            assertFalse("rejected $url", LocalMediaValidation.isAllowedNetworkUrl(url))
        }
        for (url in listOf(
            "file://host/share/x.mp4",
            "file:///sdcard/x.mp4",
            "http:///x",
            "rtsp:///x",
            "https://",
            "https:///path",
            "https://?x=1",
            "https://example.com/a b.mp4",
            "https://example.com/a\u0001b.mp4",
            "ftp://example.com/x.mp4",
            "javascript:alert(1)",
        )) {
            assertNull("mapping $url", CinemaPlaybackMapping.sourceFromUrl(url, "x.mp4"))
        }

        for (url in listOf("file://host/share/x.mp4", "http:///x", "rtsp:///x")) {
            val backend = FakePlaybackBackend()
            val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
            val before = session.current()
            val rejectedState = session.loadNetworkUrl(url)
            assertEquals("load case $url", LocalMediaSelectionError.INVALID_URI, rejectedState.selection.error)
            assertEquals("load case $url source", before.source, rejectedState.source)
            assertEquals("load case $url playback", before.playback, rejectedState.playback)
            assertTrue("load case $url backend", backend.setSourceCalls.isEmpty())
            assertEquals(0, backend.prepareCalls)
            assertEquals(0, backend.createdPlayerCount)

            val syncBackend = FakePlaybackBackend()
            val syncSession = CinemaMediaSession(syncBackend, InMemoryPlaybackStore())
            val syncBefore = syncSession.current()
            val synced = syncSession.syncFromWorkspace(
                syncBefore.playback.copy(sourceUrl = url, activeTitle = "x.mp4", isPlaying = true),
            ) { true }
            assertEquals("sync case $url", LocalMediaSelectionError.INVALID_URI, synced.selection.error)
            assertEquals("sync case $url source", syncBefore.source, synced.source)
            assertEquals("sync case $url playback", syncBefore.playback, synced.playback)
            assertTrue("sync case $url backend", syncBackend.setSourceCalls.isEmpty())
            assertEquals(0, syncBackend.prepareCalls)
            assertEquals(0, syncBackend.createdPlayerCount)
        }
    }

    @Test
    fun revokedLocalAccessStopsPlaybackClearsPendingStateAndNeverReadsAgain() {
        val backend = FakePlaybackBackend()
        val store = InMemoryPlaybackStore()
        val session = CinemaMediaSession(backend, store)
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.seekTo(20_000L)
        assertTrue(backend.isPlaying)

        var validated: String? = null
        val revoked = session.revalidateLocalAccess { uri ->
            validated = uri
            false
        }

        assertEquals("content://docs/a.mp4", validated)
        assertEquals(PlaybackStatus.ERROR, revoked.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, revoked.selection.error)
        assertTrue(revoked.selection.canRetry)
        assertTrue(revoked.selection.canExit)
        assertFalse(revoked.playback.isPlaying)
        assertFalse(backend.isPlaying)
        assertEquals(0, backend.audioOutputCount)
        assertFalse(revoked.errorMessage.orEmpty().contains("://"))
        assertTrue(revoked.selection.detail.orEmpty().contains("authorized"))
        val setSourceCount = backend.setSourceCalls.size
        val prepareCount = backend.prepareCalls
        val seekCount = backend.seekCalls.size
        val startCount = backend.startCount

        // Failed-closed session: no seek, no resume, no re-prepare and no late prepared callback
        // may touch the backend again.
        assertEquals(revoked, session.seekTo(30_000L))
        assertEquals(revoked, session.seekBy(1_000L))
        assertEquals(revoked, session.resume { true })
        assertEquals(revoked, session.togglePlayPause { true })
        session.ensurePrepared()
        session.prepareCurrentSource()
        assertEquals(revoked, session.current())
        assertEquals(revoked, session.onBackendPrepared(60_000L))
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)
        assertEquals(seekCount, backend.seekCalls.size)
        assertEquals(startCount, backend.startCount)
        assertFalse(backend.isPlaying)

        // Re-checking an authorized URI never clears the rejection on its own.
        assertEquals(revoked, session.revalidateLocalAccess { true })

        // Only an explicit new authorized selection leaves the failed-closed state.
        val reselected = session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/b.mp4", "b.mp4", "video/mp4"),
        )
        assertEquals(PlaybackStatus.PREPARING, reselected.status)
        assertNull(reselected.selection.error)
        assertEquals(setSourceCount + 1, backend.setSourceCalls.size)
    }

    @Test
    fun revokedLocalAccessDuringAnInFlightPrepareDropsThePendingSeek() {
        val backend = FakePlaybackBackend()
        val saved = SavedPlaybackState(
            source = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4"),
            positionMs = 20_000L,
            durationMs = 60_000L,
            volume = 0.5f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore().apply { this.saved = saved })
        session.attachSurface("cinema_window", "surface")
        session.restoreSaved { true }
        assertEquals(1, backend.prepareCalls)

        val revoked = session.revalidateLocalAccess { false }
        assertEquals(PlaybackStatus.ERROR, revoked.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, revoked.selection.error)

        val late = session.onBackendPrepared(60_000L)
        assertEquals(revoked, late)
        assertTrue(backend.seekCalls.isEmpty())
        assertEquals(0, backend.startCount)
        assertFalse(backend.isPlaying)
    }

    @Test
    fun staleBackendCallbacksForAPreviousSourceNeverTouchTheNewSource() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        session.onBackendPrepared(60_000L, sourceA)
        session.seekTo(20_000L)
        session.pause()

        val sourceB = MediaSource.LocalDocument("content://docs/b.mp4", "b.mp4", "video/mp4")
        val switching = session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceB.uri, sourceB.displayName, sourceB.mimeType),
        )
        assertEquals(PlaybackStatus.PREPARING, switching.status)
        assertEquals(sourceB, switching.source)
        assertEquals(0L, switching.playback.positionMs)
        val seekCount = backend.seekCalls.size
        val startCount = backend.startCount

        val stalePrepared = session.onBackendPrepared(60_000L, sourceA)
        assertEquals(switching, stalePrepared)
        assertFalse(backend.isPlaying)
        assertEquals(seekCount, backend.seekCalls.size)
        assertEquals(startCount, backend.startCount)

        val staleError = session.onBackendError("boom", sourceA)
        assertEquals(switching, staleError)
        assertNull(staleError.selection.error)

        val preparedB = session.onBackendPrepared(90_000L, sourceB)
        assertEquals(PlaybackStatus.PLAYING, preparedB.status)
        assertEquals(90_000L, preparedB.playback.durationMs)
        assertEquals(0L, preparedB.playback.positionMs)
        assertEquals(seekCount, backend.seekCalls.size)
        assertEquals(sourceB, backend.setSourceCalls.last())
    }

    @Test
    fun cancellingDuringAnInFlightPrepareKeepsSourcePendingSeekAndBackendCalls() {
        val backend = FakePlaybackBackend()
        val saved = SavedPlaybackState(
            source = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4"),
            positionMs = 20_000L,
            durationMs = 60_000L,
            volume = 0.5f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore().apply { this.saved = saved })
        session.attachSurface("cinema_window", "surface")
        val restoring = session.restoreSaved { true }
        val setSourceCount = backend.setSourceCalls.size
        val prepareCount = backend.prepareCalls

        val cancelled = session.selectLocalMedia(LocalMediaPickResult.Cancelled)

        assertEquals(restoring.source, cancelled.source)
        assertEquals(restoring.playback, cancelled.playback)
        assertNull(cancelled.selection.error)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)
        assertTrue(backend.seekCalls.isEmpty())

        val prepared = session.onBackendPrepared(60_000L, restoring.source)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, prepared.source.kind)
        assertEquals(20_000L, prepared.playback.positionMs)
        assertEquals(listOf(20_000L), backend.seekCalls)
        assertEquals(restoring.source, backend.setSourceCalls.last())
    }

    @Test
    fun cancellingASecondPickNeverOverwritesTheAuthorizedSourceOrItsPosition() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)
        session.seekTo(15_000L)
        session.pause()
        val before = session.current()

        val retrying = session.retrySelection()
        assertTrue(retrying.selection.inProgress)

        val cancelled = session.selectLocalMedia(LocalMediaPickResult.Cancelled)

        assertFalse(cancelled.selection.inProgress)
        assertEquals(before.source, cancelled.source)
        assertEquals(before.playback, cancelled.playback)
        assertEquals(15_000L, cancelled.playback.positionMs)
        assertEquals(1, backend.setSourceCalls.size)
        assertEquals(1, backend.prepareCalls)
        assertEquals(listOf(15_000L), backend.seekCalls)
    }

    @Test
    fun tenRoundsOfSourceSwitchSurfaceSwapAndColdRestartKeepPositionVolumeMuteAndSinglePlayback() {
        val picks = listOf(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
            LocalMediaPickResult.Authorized("content://docs/b.mp4", "b.mp4", "video/mp4"),
        )
        val store = InMemoryPlaybackStore()
        var backend = FakePlaybackBackend()
        var session = CinemaMediaSession(backend, store)
        session.attachSurface("cinema_window", "surface-window")

        for (round in 0 until 10) {
            val duration = 60_000L + round * 1_000L
            val expectedPosition = 5_000L + round * 3_000L
            val volume = if (round % 3 == 0) 0f else 0.25f + round * 0.05f

            val selected = session.selectLocalMedia(picks[round % 2])
            assertEquals("round $round status", PlaybackStatus.PREPARING, selected.status)
            assertFalse("round $round must not double-play", backend.isPlaying)
            assertEquals("round $round single player", 1, backend.createdPlayerCount)
            assertTrue("round $round single audio output", backend.audioOutputCount <= 1)

            val prepared = session.onBackendPrepared(duration, selected.source)
            assertEquals("round $round prepared", PlaybackStatus.PLAYING, prepared.status)
            assertEquals("round $round prepared audio", 1, backend.audioOutputCount)
            session.seekTo(expectedPosition)
            session.setVolume(volume)

            // Cinema <-> window surface swap must move the surface, never the player or position.
            val beforeSwap = session.current()
            session.attachSurface("cinema_embedded", "surface-embedded")
            val afterEnter = session.detachSurface("cinema_window")
            assertEquals("round $round swap owner", "cinema_embedded", afterEnter.activeSurfaceOwner)
            assertEquals("round $round swap position", beforeSwap.playback.positionMs, afterEnter.playback.positionMs)
            assertEquals("round $round swap volume", volume, afterEnter.playback.volume, 0.0001f)
            assertEquals("round $round swap player", 1, backend.createdPlayerCount)
            assertTrue("round $round swap audio", backend.audioOutputCount <= 1)

            backend.simulatePosition(expectedPosition + 500L)
            val snapshot = session.saveSnapshot()
            assertEquals("round $round snapshot kind", MediaSourceKind.LOCAL_DOCUMENT, snapshot.source.kind)
            assertEquals("round $round snapshot volume", volume, snapshot.volume, 0.0001f)

            // Cold restart: a brand new session and backend restore only the persisted snapshot.
            val coldBackend = FakePlaybackBackend()
            val coldSession = CinemaMediaSession(coldBackend, store)
            coldSession.attachSurface("cinema_window", "surface-window")
            val restored = coldSession.restoreSaved { true }
            assertEquals("round $round restored kind", MediaSourceKind.LOCAL_DOCUMENT, restored.source.kind)
            assertEquals("round $round restored position", expectedPosition + 500L, restored.playback.positionMs)
            assertEquals("round $round restored volume", volume, restored.playback.volume, 0.0001f)
            assertEquals("round $round restored duration", duration, restored.playback.durationMs)
            assertFalse("round $round restored playback", restored.playback.isPlaying)

            val coldPrepared = coldSession.onBackendPrepared(duration, restored.source)
            assertEquals("round $round cold position", expectedPosition + 500L, coldPrepared.playback.positionMs)
            assertTrue(
                "round $round tolerance",
                MediaReviewHandoff.positionWithinTolerance(
                    expectedPosition + 500L,
                    coldPrepared.playback.positionMs,
                ),
            )
            assertEquals("round $round cold player", 1, coldBackend.createdPlayerCount)
            assertEquals("round $round cold start", 0, coldBackend.startCount)
            assertFalse("round $round cold backend", coldBackend.isPlaying)
            assertEquals("round $round cold volume", volume, coldBackend.volumeCalls.last(), 0.0001f)
            assertTrue("round $round cold audio", coldBackend.audioOutputCount <= 1)

            backend = coldBackend
            session = coldSession
        }
    }

    @Test
    fun positionsAreClampedToDurationOnCaptureSeekAndRestore() {
        val backend = FakePlaybackBackend()
        val store = InMemoryPlaybackStore()
        val session = CinemaMediaSession(backend, store)
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)

        assertEquals(60_000L, session.seekTo(90_000L).playback.positionMs)
        assertEquals(0L, session.seekTo(-5_000L).playback.positionMs)
        assertEquals(listOf(60_000L, 0L), backend.seekCalls)

        backend.simulatePosition(120_000L)
        assertEquals(60_000L, session.samplePosition().playback.positionMs)
        assertEquals(60_000L, session.saveSnapshot().positionMs)

        val restoredBackend = FakePlaybackBackend()
        val restored = CinemaMediaSession(restoredBackend, store)
        restored.attachSurface("cinema_window", "surface")
        val restoredState = restored.restoreSaved { true }
        assertEquals(60_000L, restoredState.playback.positionMs)
        assertEquals(60_000L, restoredState.playback.durationMs)
        val restoredPrepared = restored.onBackendPrepared(60_000L, restoredState.source)
        assertEquals(60_000L, restoredPrepared.playback.positionMs)
        assertEquals(listOf(60_000L), restoredBackend.seekCalls)
    }

    @Test
    fun reviewHandoffSeparatesSyntheticDemoFromUserSelectedLocalDocuments() {
        val local = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        val localHandoff = MediaReviewHandoff.from(
            source = local,
            playback = CinemaPlaybackState(
                isPlaying = true,
                positionMs = 20_000L,
                durationMs = 60_000L,
                volume = 0.4f,
                sourceUrl = local.uri,
                activeTitle = local.displayName,
            ),
            versionId = "v2",
        )
        assertEquals(MediaOriginKind.LOCAL_USER_DOCUMENT, localHandoff.originKind)
        assertTrue(MediaOriginMapping.isUserSelectedLocal(local))
        assertFalse(MediaOriginMapping.isSyntheticDemo(local))
        assertEquals("v2", localHandoff.versionId)
        assertEquals(20_000L, localHandoff.positionMs)
        assertEquals(60_000L, localHandoff.durationMs)
        assertFalse(localHandoff.isPaused)
        assertNull(localHandoff.contentRegion)
        assertEquals("a.mp4", localHandoff.sourceLabel)
        assertFalse(localHandoff.sourceLabel.contains("content://"))

        val demoHandoff = MediaReviewHandoff.from(MediaSource.BuiltInDemo, CinemaPlaybackState())
        assertEquals(MediaOriginKind.LOCAL_SYNTHETIC, demoHandoff.originKind)
        assertTrue(MediaOriginMapping.isSyntheticDemo(MediaSource.BuiltInDemo))
        assertFalse(MediaOriginMapping.isUserSelectedLocal(MediaSource.BuiltInDemo))
        assertNull(demoHandoff.versionId)

        val networkHandoff = MediaReviewHandoff.from(
            MediaSource.NetworkUrl("https://example.com/a.mp4"),
            CinemaPlaybackState(),
        )
        assertEquals(MediaOriginKind.NETWORK_URL, networkHandoff.originKind)

        val region = MediaContentRegion.validatedOrNull(0.1f, 0.2f, 0.5f, 0.6f)
        assertNotNull(region)
        val clamped = MediaReviewHandoff.from(
            source = local,
            playback = CinemaPlaybackState(positionMs = 90_000L, durationMs = 60_000L),
            contentRegion = region,
        )
        assertEquals(60_000L, clamped.positionMs)
        assertEquals(region, clamped.contentRegion)
        assertFalse(clamped.isPaused)

        assertNull(MediaContentRegion.validatedOrNull(0.5f, 0.2f, 0.1f, 0.6f))
        assertNull(MediaContentRegion.validatedOrNull(-0.1f, 0f, 0.5f, 0.5f))
        assertNull(MediaContentRegion.validatedOrNull(0f, 0f, 1.5f, 0.5f))
        assertNull(MediaContentRegion.validatedOrNull(0f, 0f, Float.NaN, 0.5f))
        assertNull(
            MediaReviewHandoff.from(
                source = local,
                playback = CinemaPlaybackState(),
                contentRegion = MediaContentRegion(0.9f, 0.9f, 0.1f, 0.1f),
            ).contentRegion,
        )
    }

    @Test
    fun rejectedOrCancelledSecondPickDuringAnInFlightPrepareNeverDropsTheOriginalPreparedCallback() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        val selecting = session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        assertEquals(PlaybackStatus.PREPARING, selecting.status)
        val setSourceCount = backend.setSourceCalls.size
        val prepareCount = backend.prepareCalls

        // A second pick that fails must not disturb the in-flight prepare of the authorized A.
        val denied = session.selectLocalMedia(LocalMediaPickResult.PermissionDenied("read permission denied"))
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, denied.selection.error)
        assertEquals(sourceA, denied.source)
        assertEquals(PlaybackStatus.PREPARING, denied.status)

        val unsupported = session.selectLocalMedia(
            LocalMediaPickResult.UnsupportedFormat("image/png", "photo.png"),
        )
        assertEquals(LocalMediaSelectionError.UNSUPPORTED_FORMAT, unsupported.selection.error)
        assertEquals(sourceA, unsupported.source)

        val cancelled = session.selectLocalMedia(LocalMediaPickResult.Cancelled)
        assertEquals(sourceA, cancelled.source)
        assertEquals(PlaybackStatus.PREPARING, cancelled.status)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)
        assertEquals(0, backend.startCount)
        assertFalse(backend.isPlaying)

        // Production wiring calls onBackendPrepared without a source token: A's callback must
        // still be accepted instead of leaving the session stuck in PREPARING forever.
        val prepared = session.onBackendPrepared(60_000L)
        assertEquals(PlaybackStatus.PLAYING, prepared.status)
        assertEquals(60_000L, prepared.playback.durationMs)
        assertEquals(sourceA, prepared.source)
        assertTrue(backend.isPlaying)
        assertEquals(1, backend.startCount)
        assertEquals(setSourceCount, backend.setSourceCalls.size)
        assertEquals(prepareCount, backend.prepareCalls)

        // A candidate that was rejected never became the session source: its late callback is stale.
        val staleB = MediaSource.LocalDocument("content://docs/b.mp4", "b.mp4", "video/mp4")
        val stale = session.onBackendPrepared(30_000L, staleB)
        assertEquals(prepared, stale)
        assertEquals(60_000L, stale.playback.durationMs)
        assertEquals(sourceA, backend.setSourceCalls.last())

        // A rejected candidate must not freeze the controls of the still-authorized A.
        val seeked = session.seekTo(20_000L)
        assertEquals(20_000L, seeked.playback.positionMs)
        assertEquals(listOf(20_000L), backend.seekCalls)
    }

    @Test
    fun rejectedSecondPickWhileTheOriginalSourceIsPlayingKeepsItsPreparedStateAndControls() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        session.onBackendPrepared(60_000L, sourceA)
        session.seekTo(10_000L)

        val denied = session.selectLocalMedia(LocalMediaPickResult.UriUnreadable("cannot open uri"))
        assertEquals(LocalMediaSelectionError.URI_UNREADABLE, denied.selection.error)
        assertEquals(sourceA, denied.source)

        val seeked = session.seekTo(25_000L)
        assertEquals(25_000L, seeked.playback.positionMs)
        assertEquals(listOf(10_000L, 25_000L), backend.seekCalls)

        // A source that was never selected can still not hijack the running session.
        val stale = session.onBackendPrepared(30_000L, MediaSource.NetworkUrl("https://example.com/b.mp4"))
        assertEquals(60_000L, stale.playback.durationMs)
        assertEquals(sourceA, stale.source)
    }

    @Test
    fun failedClosedSessionsStillDropLatePreparedCallbacksAfterACandidateRejection() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
        )
        session.onBackendPrepared(60_000L)

        val revoked = session.revalidateLocalAccess { false }
        assertEquals(PlaybackStatus.ERROR, revoked.status)

        val rejectedPick = session.selectLocalMedia(LocalMediaPickResult.PermissionDenied("denied"))
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, rejectedPick.selection.error)

        // Revocation of the active source keeps failing closed: no revive from a late callback.
        assertEquals(rejectedPick, session.onBackendPrepared(60_000L))
        assertEquals(rejectedPick, session.seekTo(20_000L))
        assertEquals(rejectedPick, session.current())
        assertEquals(1, backend.startCount)
        assertFalse(backend.isPlaying)
    }

    @Test
    fun revokedLocalAccessDuringPreparingAndReadyBlocksResumeAndTogglePlayPause() {
        val entries = listOf<
            Pair<String, (CinemaMediaSession, (String) -> Boolean) -> CinemaMediaState>,
        >(
            "resume" to { session, validate -> session.resume(validate) },
            "togglePlayPause" to { session, validate -> session.togglePlayPause(validate) },
        )
        for ((label, play) in entries) {
            // PREPARING -> pause() -> backendPrepared is false; a revoked resume must fail closed.
            val preparingBackend = FakePlaybackBackend()
            val preparingSession = CinemaMediaSession(preparingBackend, InMemoryPlaybackStore())
            preparingSession.attachSurface("cinema_window", "surface")
            preparingSession.selectLocalMedia(
                LocalMediaPickResult.Authorized("content://docs/a.mp4", "a.mp4", "video/mp4"),
            )
            preparingSession.pause()
            val preparingState = preparingSession.current()
            assertEquals("$label preparing status", PlaybackStatus.PAUSED, preparingState.status)
            val preparingStartBefore = preparingBackend.startCount
            val preparingPrepared = play(preparingSession) { false }
            assertEquals("$label preparing revoked", PlaybackStatus.ERROR, preparingPrepared.status)
            assertEquals(
                "$label preparing error",
                LocalMediaSelectionError.PERMISSION_DENIED,
                preparingPrepared.selection.error,
            )
            assertFalse("$label preparing play flag", preparingPrepared.playback.isPlaying)
            assertEquals("$label preparing start", preparingStartBefore, preparingBackend.startCount)
            assertFalse("$label preparing backend", preparingBackend.isPlaying)

            // READY after restore with backendPrepared still false; revoked play must fail closed.
            val readyBackend = FakePlaybackBackend()
            val saved = SavedPlaybackState(
                source = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4"),
                positionMs = 15_000L,
                durationMs = 60_000L,
                volume = 0.5f,
                isPlaying = false,
                theaterDimming = true,
                audioDuckingEnabled = true,
                aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
            )
            val readySession = CinemaMediaSession(
                readyBackend,
                InMemoryPlaybackStore().apply { this.saved = saved },
            )
            readySession.attachSurface("cinema_window", "surface")
            val restored = readySession.restoreSaved { true }
            assertEquals("$label ready status", PlaybackStatus.READY, restored.status)
            val readySetSourceBefore = readyBackend.setSourceCalls.size
            val readyPrepareBefore = readyBackend.prepareCalls
            val readyStartBefore = readyBackend.startCount
            var validatedUri: String? = null

            val rejected = play(readySession) { uri ->
                validatedUri = uri
                false
            }

            assertEquals("$label ready validated uri", "content://docs/a.mp4", validatedUri)
            assertEquals("$label ready revoked", PlaybackStatus.ERROR, rejected.status)
            assertEquals(
                "$label ready error",
                LocalMediaSelectionError.PERMISSION_DENIED,
                rejected.selection.error,
            )
            assertFalse("$label ready play flag", rejected.playback.isPlaying)
            assertEquals("$label ready setSource", readySetSourceBefore, readyBackend.setSourceCalls.size)
            assertEquals("$label ready prepare", readyPrepareBefore, readyBackend.prepareCalls)
            assertEquals("$label ready start", readyStartBefore, readyBackend.startCount)
            assertFalse("$label ready backend", readyBackend.isPlaying)
        }
    }

    @Test
    fun invalidSavedNetworkUrlNeverInterruptsAnActiveSourceButFailsClosedWhenIdle() {
        val invalidSaved = SavedPlaybackState(
            source = MediaSource.NetworkUrl("file:///sdcard/secret.mp4"),
            positionMs = 10_000L,
            durationMs = 60_000L,
            volume = 0.5f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )

        // Active playing local source: rejected restore must keep playback untouched.
        val activeBackend = FakePlaybackBackend()
        val activeSession = CinemaMediaSession(activeBackend, InMemoryPlaybackStore())
        activeSession.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        activeSession.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        activeSession.onBackendPrepared(60_000L, sourceA)
        activeSession.seekTo(12_000L)
        val before = activeSession.current()
        val setSourceBefore = activeBackend.setSourceCalls.size
        val prepareBefore = activeBackend.prepareCalls

        val rejected = activeSession.restoreFromSaved(invalidSaved)

        assertEquals(sourceA, rejected.source)
        assertEquals(before.playback, rejected.playback)
        assertEquals(PlaybackStatus.PLAYING, rejected.status)
        assertEquals(LocalMediaSelectionError.INVALID_URI, rejected.selection.error)
        assertNull(rejected.errorMessage)
        assertTrue(activeBackend.isPlaying)
        assertEquals(setSourceBefore, activeBackend.setSourceCalls.size)
        assertEquals(prepareBefore, activeBackend.prepareCalls)

        // Idle session with no active source: fails closed into ERROR without touching backend.
        val idleBackend = FakePlaybackBackend()
        val idleSession = CinemaMediaSession(idleBackend, InMemoryPlaybackStore())
        val idleRejected = idleSession.restoreFromSaved(invalidSaved)
        assertEquals(PlaybackStatus.ERROR, idleRejected.status)
        assertEquals(LocalMediaSelectionError.INVALID_URI, idleRejected.selection.error)
        assertNotNull(idleRejected.errorMessage)
        assertTrue(idleBackend.setSourceCalls.isEmpty())
        assertEquals(0, idleBackend.prepareCalls)
        assertEquals(idleRejected, idleSession.onBackendPrepared(60_000L))
        assertFalse(idleBackend.isPlaying)
    }

    @Test
    fun restorePrepareFailureStaysErrorInsteadOfBeingOverwrittenToReady() {
        val backend = FakePlaybackBackend(prepareFailure = IllegalStateException("decode failed"))
        val saved = SavedPlaybackState(
            source = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4"),
            positionMs = 15_000L,
            durationMs = 60_000L,
            volume = 0.5f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore().apply { this.saved = saved })

        val failed = session.restoreSaved { true }

        assertEquals(PlaybackStatus.ERROR, failed.status)
        assertNotNull(failed.selection.error)
        assertEquals(failed, session.onBackendPrepared(60_000L))
    }

    @Test
    fun secondPickRejectedDuringPrepareThenDismissedStillAcceptsThePreparedCallback() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        val denied = session.selectLocalMedia(LocalMediaPickResult.PermissionDenied("denied"))
        assertEquals(PlaybackStatus.PREPARING, denied.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, denied.selection.error)

        val dismissed = session.dismissSelectionError()
        assertNull(dismissed.selection.error)
        assertEquals(PlaybackStatus.PREPARING, dismissed.status)
        assertEquals(sourceA, dismissed.source)

        val prepared = session.onBackendPrepared(60_000L)
        assertEquals(PlaybackStatus.PLAYING, prepared.status)
        assertTrue(prepared.playback.isPlaying)
        assertNull(prepared.selection.error)
        assertEquals(sourceA, prepared.source)
        assertTrue(backend.isPlaying)
        assertEquals(1, backend.startCount)
    }

    @Test
    fun switchingSourceWhilePlayingPausesBackendBeforeSettingTheNewSource() {
        val backend = FakePlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryPlaybackStore())
        session.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        val sourceB = MediaSource.LocalDocument("content://docs/b.mp4", "b.mp4", "video/mp4")
        session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        session.onBackendPrepared(60_000L, sourceA)
        assertTrue(backend.isPlaying)
        backend.events.clear()

        val switching = session.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceB.uri, sourceB.displayName, sourceB.mimeType),
        )

        assertEquals(sourceB, switching.source)
        assertEquals(PlaybackStatus.PREPARING, switching.status)
        assertFalse(backend.isPlaying)
        val pauseIndex = backend.events.indexOf("pause")
        val setSourceIndex = backend.events.indexOf("setSource")
        assertTrue("pause must be called while switching: ${backend.events}", pauseIndex >= 0)
        assertTrue("setSource must be called while switching: ${backend.events}", setSourceIndex >= 0)
        assertTrue("pause must precede setSource: ${backend.events}", pauseIndex < setSourceIndex)
    }

    @Test
    fun revokedLocalAccessBlocksExternalPlaySyncFromPausedAndReadyStates() {
        // PAUSED with backendPrepared=true: same source, isPlaying=false -> true must fail closed.
        val pausedBackend = FakePlaybackBackend()
        val pausedSession = CinemaMediaSession(pausedBackend, InMemoryPlaybackStore())
        pausedSession.attachSurface("cinema_window", "surface")
        val sourceA = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4")
        pausedSession.selectLocalMedia(
            LocalMediaPickResult.Authorized(sourceA.uri, sourceA.displayName, sourceA.mimeType),
        )
        pausedSession.onBackendPrepared(60_000L, sourceA)
        pausedSession.pause()
        val pausedBefore = pausedSession.current()
        assertEquals(PlaybackStatus.PAUSED, pausedBefore.status)
        assertFalse(pausedBefore.playback.isPlaying)
        val pausedStartBefore = pausedBackend.startCount

        val pausedRevoked = pausedSession.syncFromWorkspace(
            pausedBefore.playback.copy(isPlaying = true),
        ) { false }

        assertEquals(PlaybackStatus.ERROR, pausedRevoked.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, pausedRevoked.selection.error)
        assertFalse(pausedRevoked.playback.isPlaying)
        assertEquals(pausedStartBefore, pausedBackend.startCount)
        assertFalse(pausedBackend.isPlaying)
        val pausedLate = pausedSession.onBackendPrepared(60_000L, sourceA)
        assertEquals(pausedRevoked, pausedLate)
        assertEquals(pausedStartBefore, pausedBackend.startCount)
        assertFalse(pausedBackend.isPlaying)

        // READY with backendPrepared=false (restored snapshot): same source must also fail closed.
        val readyBackend = FakePlaybackBackend()
        val saved = SavedPlaybackState(
            source = sourceA,
            positionMs = 15_000L,
            durationMs = 60_000L,
            volume = 0.5f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val readySession = CinemaMediaSession(
            readyBackend,
            InMemoryPlaybackStore().apply { this.saved = saved },
        )
        readySession.attachSurface("cinema_window", "surface")
        val readyBefore = readySession.restoreSaved { true }
        assertEquals(PlaybackStatus.READY, readyBefore.status)
        val readyStartBefore = readyBackend.startCount

        val readyRevoked = readySession.syncFromWorkspace(
            readyBefore.playback.copy(isPlaying = true),
        ) { false }

        assertEquals(PlaybackStatus.ERROR, readyRevoked.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, readyRevoked.selection.error)
        assertFalse(readyRevoked.playback.isPlaying)
        assertEquals(readyStartBefore, readyBackend.startCount)
        assertFalse(readyBackend.isPlaying)
        val readyLate = readySession.onBackendPrepared(60_000L, sourceA)
        assertEquals(readyRevoked, readyLate)
        assertEquals(readyStartBefore, readyBackend.startCount)
        assertFalse(readyBackend.isPlaying)
    }
}

private class InMemoryPlaybackStore : PlaybackPositionStore {
    var saved: SavedPlaybackState? = null

    override fun load(): SavedPlaybackState? = saved

    override fun save(snapshot: SavedPlaybackState) {
        saved = snapshot
    }

    override fun clear() {
        saved = null
    }
}

private class FakePlaybackBackend(
    private val prepareFailure: Throwable? = null,
) : PlaybackBackend {
    override var createdPlayerCount: Int = 0
        private set
    override var isPlaying: Boolean = false
        private set
    override var currentPositionMs: Long = 0L
    override var durationMs: Long = 0L
    override var activeSurfaceOwner: String? = null
        private set
    override val audioOutputCount: Int
        get() = if (isPlaying) 1 else 0

    val events = mutableListOf<String>()
    val setSourceCalls = mutableListOf<MediaSource>()
    val seekCalls = mutableListOf<Long>()
    val volumeCalls = mutableListOf<Float>()
    var prepareCalls = 0
        private set
    var startCount = 0
        private set
    var pauseCount = 0
        private set
    var releaseCount = 0
        private set
    private var prepared = false
    private var source: MediaSource? = null

    override fun setSource(source: MediaSource) {
        events += "setSource"
        if (this.source == null) createdPlayerCount = 1
        this.source = source
        setSourceCalls += source
        prepared = false
        isPlaying = false
        currentPositionMs = 0L
        durationMs = 0L
    }

    override fun prepare() {
        events += "prepare"
        if (prepareFailure != null) throw prepareFailure
        prepareCalls += 1
        prepared = true
    }

    override fun start() {
        events += "start"
        if (prepared) {
            isPlaying = true
            startCount += 1
        }
    }

    override fun pause() {
        events += "pause"
        if (isPlaying) pauseCount += 1
        isPlaying = false
    }

    override fun seekTo(positionMs: Long) {
        seekCalls += positionMs
        currentPositionMs = positionMs
    }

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
        activeSurfaceOwner = null
    }

    fun simulatePosition(positionMs: Long) {
        currentPositionMs = positionMs
    }
}
