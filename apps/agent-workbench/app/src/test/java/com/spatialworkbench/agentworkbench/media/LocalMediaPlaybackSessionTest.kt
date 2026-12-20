package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        val resumed = session.resume()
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
        assertNull(retrying.selection.error)
        assertTrue(retrying.selection.inProgress)
        assertEquals(before.playback, retrying.playback)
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
    fun restoringPersistedLocalSelectionWithoutPermissionDoesNotReadAndOffersRetry() {
        val backend = FakePlaybackBackend()
        val store = InMemoryPlaybackStore().apply {
            saved = SavedPlaybackState(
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
        }
        val session = CinemaMediaSession(backend, store)
        var validated: String? = null

        val state = session.restoreSaved { uri ->
            validated = uri
            false
        }

        assertEquals("content://docs/private.mp4", validated)
        assertEquals(MediaSourceKind.BUILTIN_DEMO, state.source.kind)
        assertEquals(0L, state.playback.positionMs)
        assertEquals(LocalMediaSelectionError.URI_UNREADABLE, state.selection.error)
        assertTrue(state.selection.canRetry)
        assertTrue(state.selection.canExit)
        assertTrue(backend.setSourceCalls.isEmpty())
        assertEquals(0, backend.prepareCalls)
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
