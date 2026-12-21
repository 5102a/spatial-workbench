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

private class FakePlaybackBackend : PlaybackBackend {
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
        if (this.source == null) createdPlayerCount = 1
        this.source = source
        setSourceCalls += source
        prepared = false
        isPlaying = false
        currentPositionMs = 0L
        durationMs = 0L
    }

    override fun prepare() {
        prepareCalls += 1
        prepared = true
    }

    override fun start() {
        if (prepared) {
            isPlaying = true
            startCount += 1
        }
    }

    override fun pause() {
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
