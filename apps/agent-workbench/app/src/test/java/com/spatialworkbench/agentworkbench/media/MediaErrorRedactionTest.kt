package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaErrorRedactionTest {
    @Test
    fun classifierCoversLocalUnauthorizedUnreadableUnsupportedAndInvalid() {
        val authorized = MediaSource.LocalDocument("content://docs/private.mp4", "private.mp4", "video/mp4")
        assertEquals(
            LocalMediaSelectionError.PERMISSION_DENIED,
            MediaFailureClassifier.classify(authorized, "Permission denied: cannot open /data/user/0/app/private.mp4"),
        )
        assertEquals(
            LocalMediaSelectionError.URI_UNREADABLE,
            MediaFailureClassifier.classify(authorized, "File not found for selected document"),
        )
        assertEquals(
            LocalMediaSelectionError.UNSUPPORTED_FORMAT,
            MediaFailureClassifier.classify(authorized, "MediaPlayer error (1/-1007)"),
        )
        assertEquals(
            LocalMediaSelectionError.UNSUPPORTED_FORMAT,
            MediaFailureClassifier.classify(authorized, "No decoder available for codec"),
        )
        assertEquals(
            LocalMediaSelectionError.UNKNOWN,
            MediaFailureClassifier.classify(authorized, ""),
        )
        assertEquals(
            LocalMediaSelectionError.EMPTY_SOURCE,
            MediaFailureClassifier.classify(MediaSource.LocalDocument("", "x.mp4", "video/mp4"), "not found"),
        )
        assertEquals(
            LocalMediaSelectionError.INVALID_URI,
            MediaFailureClassifier.classify(
                MediaSource.LocalDocument("file:///sdcard/x.mp4", "x.mp4", "video/mp4"),
                "not found",
            ),
        )
    }

    @Test
    fun classifierCoversNetworkHttpTimeoutUnreachableInvalidAndFormat() {
        val url = MediaSource.NetworkUrl("https://example.com/a.mp4")
        assertEquals(
            LocalMediaSelectionError.HTTP_ERROR,
            MediaFailureClassifier.classify(url, "HTTP 404 Not Found"),
        )
        assertEquals(
            LocalMediaSelectionError.HTTP_ERROR,
            MediaFailureClassifier.classify(url, "response code: 503"),
        )
        assertEquals(
            LocalMediaSelectionError.TIMEOUT,
            MediaFailureClassifier.classify(url, "connection timed out"),
        )
        assertEquals(
            LocalMediaSelectionError.TIMEOUT,
            MediaFailureClassifier.classify(url, "MediaPlayer error (1/-110)"),
        )
        assertEquals(
            LocalMediaSelectionError.NETWORK_UNREACHABLE,
            MediaFailureClassifier.classify(url, "MediaPlayer error (1/-1004)"),
        )
        assertEquals(
            LocalMediaSelectionError.NETWORK_UNREACHABLE,
            MediaFailureClassifier.classify(url, "UnknownHostException: example.invalid"),
        )
        assertEquals(
            LocalMediaSelectionError.UNSUPPORTED_FORMAT,
            MediaFailureClassifier.classify(url, "MediaPlayer error (1/-1010)"),
        )
        assertEquals(
            LocalMediaSelectionError.UNKNOWN,
            MediaFailureClassifier.classify(url, ""),
        )
        assertEquals(
            LocalMediaSelectionError.EMPTY_SOURCE,
            MediaFailureClassifier.classify(MediaSource.NetworkUrl("   "), "connection refused"),
        )
        assertEquals(
            LocalMediaSelectionError.INVALID_URI,
            MediaFailureClassifier.classify(MediaSource.NetworkUrl("ftp://example.com/a.mp4"), "not found"),
        )
    }

    @Test
    fun classificationMessagesAreLocalizedAndSafeForEveryError() {
        for (error in LocalMediaSelectionError.entries) {
            val copy = MediaFailureMessages.forError(error)
            assertTrue("zh summary for $error", copy.summaryZh.isNotBlank())
            assertTrue("en summary for $error", copy.summaryEn.isNotBlank())
            assertTrue("zh recovery for $error", copy.recoveryZh.isNotBlank())
            assertTrue("en recovery for $error", copy.recoveryEn.isNotBlank())
            assertTrue(copy.summary(true) == copy.summaryZh)
            assertTrue(copy.summary(false) == copy.summaryEn)
            assertTrue(copy.recovery(true) == copy.recoveryZh)
            assertTrue(copy.recovery(false) == copy.recoveryEn)
            for (text in listOf(copy.summaryZh, copy.summaryEn, copy.recoveryZh, copy.recoveryEn)) {
                assertFalse("raw URL leak in $error", text.contains("://"))
                assertFalse("absolute path leak in $error", text.contains("/data/") || text.contains("C:\\"))
            }
        }
    }

    @Test
    fun redactorStripsUserinfoTokensSecretsAndPrivatePaths() {
        val urlCase = MediaDiagnosticRedactor.redactDiagnostic(
            "Request failed for https://alice:s3cr3t@example.com/private/movie.mp4?token=TOK12345&api_key=KEY999#auth=SIG777",
        )
        assertFalse(urlCase.contains("alice"))
        assertFalse(urlCase.contains("s3cr3t"))
        assertFalse(urlCase.contains("TOK12345"))
        assertFalse(urlCase.contains("KEY999"))
        assertFalse(urlCase.contains("SIG777"))
        assertFalse(urlCase.contains("token=TOK"))
        assertTrue(urlCase.isNotBlank())
        assertFalse(urlCase == MediaDiagnosticRedactor.REDACTION_FAILED)

        val localCases = listOf(
            "cannot read /data/user/0/com.app/files/secret.mp4" to listOf("/data/user", "secret.mp4"),
            "cannot open C:\\Users\\alice\\Videos\\tax.mp4" to listOf("C:\\Users", "alice", "tax.mp4"),
            "cannot open file:///sdcard/DCIM/private.mp4" to listOf("sdcard", "private.mp4", "file://"),
            "cannot open content://docs/private.mp4" to listOf("content://", "docs/private"),
            "cannot open \\\\fileserver\\share\\private.mp4" to listOf("fileserver", "share", "private.mp4"),
        )
        for ((raw, forbidden) in localCases) {
            val redacted = MediaDiagnosticRedactor.redactDiagnostic(raw)
            assertTrue("redacted should keep context for $raw", redacted.isNotBlank())
            for (needle in forbidden) {
                assertFalse("$raw leaked $needle -> $redacted", redacted.contains(needle))
            }
        }

        val fakeApiKey = "sk-" + "1234567890abcdefghijklmnop"
        val secretCase = MediaDiagnosticRedactor.redactDiagnostic(
            "Authorization: Bearer abcdefghijklmnop password=hunter2 token=hidden123 $fakeApiKey",
        )
        for (needle in listOf("abcdefghijklmnop", "hunter2", "hidden123", "sk-1234567890")) {
            assertFalse("secret leaked $needle -> $secretCase", secretCase.contains(needle))
        }
    }

    @Test
    fun redactorCoversSlashDriveColonPrefixedAndSpacedPathVariants() {
        val localCases = listOf(
            "cannot open C:/Users/alice/Videos/tax.mp4" to listOf("C:/Users", "Users", "alice", "tax.mp4"),
            "open:/data/user/0/app/secret.mp4" to listOf("/data/user", "app/secret.mp4"),
            "cannot open file:/sdcard/DCIM/private.mp4" to listOf("file:", "sdcard", "private.mp4"),
            "cannot open C:\\Program Files\\alice\\secret.mp4" to listOf("Program", "Files", "alice", "secret.mp4"),
            "cannot open \\\\fileserver\\share\\my file.mp4" to listOf("fileserver", "share", "my file", "file.mp4"),
        )
        for ((raw, forbidden) in localCases) {
            val redacted = MediaDiagnosticRedactor.redactDiagnostic(raw)
            assertTrue("redacted should keep context for $raw", redacted.isNotBlank())
            assertFalse("$raw must not fail closed -> $redacted", redacted == MediaDiagnosticRedactor.REDACTION_FAILED)
            assertTrue(
                "$raw should be replaced -> $redacted",
                redacted.contains("[LOCAL_PATH]") || redacted.contains("[LOCAL_URI]"),
            )
            for (needle in forbidden) {
                assertFalse("$raw leaked $needle -> $redacted", redacted.contains(needle))
            }
        }
        assertEquals(
            "cannot open [LOCAL_PATH]",
            MediaDiagnosticRedactor.redactDiagnostic("cannot open C:/Users/alice/Videos/tax.mp4"),
        )
        assertEquals(
            "open:[LOCAL_PATH]",
            MediaDiagnosticRedactor.redactDiagnostic("open:/data/user/0/app/secret.mp4"),
        )
        assertEquals(
            "cannot open [LOCAL_URI]",
            MediaDiagnosticRedactor.redactDiagnostic("cannot open file:/sdcard/DCIM/private.mp4"),
        )
        assertEquals(
            "cannot open [LOCAL_PATH]",
            MediaDiagnosticRedactor.redactDiagnostic("cannot open C:\\Program Files\\alice\\secret.mp4"),
        )
        assertEquals(
            "cannot open [LOCAL_PATH]",
            MediaDiagnosticRedactor.redactDiagnostic("cannot open \\\\fileserver\\share\\my file.mp4"),
        )
        for (publicText in listOf(
            "Playback failed: unsupported codec (status 500)",
            "Media source requires a local pick: permission denied (status 403)",
        )) {
            assertEquals(publicText, MediaDiagnosticRedactor.redactDiagnostic(publicText))
        }
    }

    @Test
    fun redactorFailsClosedWhenTextRedactorThrowsOrLeaksResidual() {
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("secret", 200) { _, _ ->
                throw IllegalStateException("redactor unavailable")
            },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("benign", 200) { _, _ -> "see https://u:p@host/x" },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("benign", 200) { _, _ -> "path /data/user/0/secret" },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("benign", 200) { _, _ -> "path C:/Users/alice/secret.mp4" },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("benign", 200) { _, _ -> "path file:/sdcard/secret.mp4" },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("benign", 200) { _, _ -> "token=abc123" },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("benign", 200) { _, _ -> "Bearer abcdefghijklmnop" },
        )
        assertEquals(
            MediaDiagnosticRedactor.REDACTION_FAILED,
            MediaDiagnosticRedactor.redactWith("anything", 0) { text, _ -> text },
        )
        assertEquals("", MediaDiagnosticRedactor.redactDiagnostic("   "))
    }

    @Test
    fun sessionBackendErrorUsesSafeClassifiedDetailAndRedactedDiagnostic() {
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryStore())
        session.loadNetworkUrl("https://alice:s3cr3t@example.com/movie.mp4?token=TOK12345")
        val failed = session.onBackendError(
            "HTTP 404 for https://alice:s3cr3t@example.com/movie.mp4?token=TOK12345 at /data/user/0/app/cache/movie.mp4",
        )

        assertEquals(PlaybackStatus.ERROR, failed.status)
        assertEquals(LocalMediaSelectionError.HTTP_ERROR, failed.selection.error)
        val detail = failed.selection.detail
        assertNotNull(detail)
        assertTrue(detail!!.isNotBlank())
        val diagnostic = session.diagnosticSummary()
        for (needle in listOf("alice", "s3cr3t", "TOK12345", "/data/user/0", "token=TOK")) {
            assertFalse("detail leaked $needle", detail.contains(needle))
            assertFalse("errorMessage leaked $needle", failed.errorMessage.orEmpty().contains(needle))
            assertFalse("diagnostic leaked $needle", diagnostic.contains(needle))
        }
        assertTrue(diagnostic.contains("sourceKind=NETWORK_URL"))
        assertTrue(diagnostic.contains("status=ERROR"))
        assertTrue(diagnostic.contains("error=HTTP_ERROR"))
    }

    @Test
    fun sessionPrepareFailureClassifiesAndRedactsExceptionMessage() {
        val backend = RecordingPlaybackBackend(
            prepareFailure = IllegalStateException(
                "Permission denied opening /data/user/0/app/private.mp4 token=pickme",
            ),
        )
        val session = CinemaMediaSession(backend, InMemoryStore())
        val failed = session.selectLocalMedia(
            LocalMediaPickResult.Authorized("content://docs/private.mp4", "private.mp4", "video/mp4"),
        )

        assertEquals(PlaybackStatus.ERROR, failed.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, failed.selection.error)
        val detail = failed.selection.detail.orEmpty()
        assertTrue(detail.isNotBlank())
        for (needle in listOf("/data/user/0", "private.mp4", "pickme")) {
            assertFalse("detail leaked $needle", detail.contains(needle))
            assertFalse("errorMessage leaked $needle", failed.errorMessage.orEmpty().contains(needle))
        }
    }

    @Test
    fun pickerRejectionDetailIsRedactedBeforeEnteringState() {
        val backend = RecordingPlaybackBackend()
        val session = CinemaMediaSession(backend, InMemoryStore())
        val rejected = session.selectLocalMedia(
            LocalMediaPickResult.UriUnreadable(
                "IO error on /storage/emulated/0/secret.mp4 token=abc123",
            ),
        )
        assertEquals(LocalMediaSelectionError.URI_UNREADABLE, rejected.selection.error)
        val detail = rejected.selection.detail.orEmpty()
        assertTrue(detail.isNotBlank())
        for (needle in listOf("/storage/emulated", "secret.mp4", "abc123")) {
            assertFalse("picker detail leaked $needle -> $detail", detail.contains(needle))
        }
    }

    @Test
    fun sessionPermissionDeniedFlowDetailStaysStaticAndSafe() {
        val backend = RecordingPlaybackBackend()
        val store = InMemoryStore().apply {
            saved = SavedPlaybackState(
                source = MediaSource.LocalDocument("content://docs/private.mp4", "private.mp4", "video/mp4"),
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
        val rejected = session.restoreSaved { false }
        assertEquals(PlaybackStatus.ERROR, rejected.status)
        assertEquals(LocalMediaSelectionError.PERMISSION_DENIED, rejected.selection.error)
        assertFalse(rejected.errorMessage.orEmpty().contains("://"))
        assertTrue(rejected.selection.detail.orEmpty().contains("authorized"))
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

    private class RecordingPlaybackBackend(
        private val prepareFailure: Throwable? = null,
    ) : PlaybackBackend {
        override val createdPlayerCount: Int = 0
        override var isPlaying: Boolean = false
        override val currentPositionMs: Long = 0L
        override val durationMs: Long = 0L
        override val activeSurfaceOwner: String? = null
        override val audioOutputCount: Int = 0
        val setSources = mutableListOf<MediaSource>()
        val volumes = mutableListOf<Float>()

        override fun setSource(source: MediaSource) {
            setSources += source
        }
        override fun prepare() {
            prepareFailure?.let { throw it }
        }
        override fun start() {
            isPlaying = true
        }
        override fun pause() {
            isPlaying = false
        }
        override fun seekTo(positionMs: Long) = Unit
        override fun setVolume(volume: Float) {
            volumes += volume
        }
        override fun attachSurface(ownerId: String, surface: Any?) = Unit
        override fun detachSurface(ownerId: String) = Unit
        override fun release() {
            isPlaying = false
        }
    }
}
