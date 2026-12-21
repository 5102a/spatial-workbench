package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SavedPlaybackCodecTest {
    @Test
    fun codecRoundTripsLocalNetworkAndDemoSources() {
        val cases = listOf(
            SavedPlaybackState(
                source = MediaSource.BuiltInDemo,
                positionMs = 0L,
                durationMs = 6000L,
                volume = 0.8f,
                isPlaying = true,
                theaterDimming = true,
                audioDuckingEnabled = true,
                aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
            ),
            SavedPlaybackState(
                source = MediaSource.NetworkUrl("https://example.com/a.mp4?x=1&y=2"),
                positionMs = 1234L,
                durationMs = 90_000L,
                volume = 0.5f,
                isPlaying = false,
                theaterDimming = false,
                audioDuckingEnabled = true,
                aspectRatio = CinemaAspectRatio.CINEMASCOPE_21_9,
            ),
            SavedPlaybackState(
                source = MediaSource.LocalDocument(
                    "content://com.android.providers.media.documents/document/video%3A42",
                    "旅行 视频.mp4",
                    "video/mp4",
                ),
                positionMs = 47_000L,
                durationMs = 120_000L,
                volume = 0.7f,
                isPlaying = true,
                theaterDimming = true,
                audioDuckingEnabled = false,
                aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
            ),
        )
        for (saved in cases) {
            val encoded = SavedPlaybackCodec.encode(saved)
            assertNotNull(encoded)
            assertEquals(saved, SavedPlaybackCodec.decode(encoded!!))
        }
    }

    @Test
    fun codecRejectsMalformedOrUnsafePayloads() {
        assertNull(SavedPlaybackCodec.decode(""))
        assertNull(SavedPlaybackCodec.decode("not-json"))
        assertNull(SavedPlaybackCodec.decode("{}"))
        assertNull(SavedPlaybackCodec.decode("""{"version":99}"""))
        val unsafeLocal = SavedPlaybackState(
            source = MediaSource.LocalDocument("https://evil.example/x.mp4", "x", "video/mp4"),
            positionMs = 0L,
            durationMs = 0L,
            volume = 1f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val encoded = SavedPlaybackCodec.encode(unsafeLocal)
        assertNull(encoded?.let { SavedPlaybackCodec.decode(it) })
    }

    @Test
    fun codecRejectsDisallowedNetworkSchemes() {
        val base = SavedPlaybackState(
            source = MediaSource.NetworkUrl("file:///sdcard/video.mp4"),
            positionMs = 0L,
            durationMs = 0L,
            volume = 1f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        assertNull(SavedPlaybackCodec.encode(base))
        assertNull(
            SavedPlaybackCodec.encode(
                base.copy(source = MediaSource.NetworkUrl("content://docs/video.mp4")),
            ),
        )
        for (scheme in listOf(
            "file:///sdcard/x.mp4",
            "content://docs/x.mp4",
            "javascript:alert(1)",
            "ftp://example.com/x.mp4",
        )) {
            val raw = """{"version":1,"sourceKind":"NETWORK_URL","sourceLocation":"$scheme","sourceDisplayName":"","sourceMimeType":"","positionMs":0,"durationMs":0,"volume":1,"isPlaying":false,"theaterDimming":true,"audioDuckingEnabled":true,"aspectRatio":"WIDESCREEN_16_9"}"""
            assertNull("case $scheme", SavedPlaybackCodec.decode(raw))
        }
        for (url in listOf(
            "http://example.com/a.mp4",
            "https://example.com/a.mp4",
            "rtsp://example.com/live",
            "rtsps://example.com/live",
        )) {
            val saved = base.copy(source = MediaSource.NetworkUrl(url))
            val encoded = SavedPlaybackCodec.encode(saved)
            assertNotNull("case $url", encoded)
            assertEquals("case $url", saved, SavedPlaybackCodec.decode(encoded!!))
        }
    }

    @Test
    fun codecClampsVolumeAndPositionAndRejectsInvalidNumbers() {
        val raw = """{"version":1,"sourceKind":"NETWORK_URL","sourceLocation":"https://example.com/a.mp4","sourceDisplayName":"","sourceMimeType":"","positionMs":-5,"durationMs":1000,"volume":2.5,"isPlaying":false,"theaterDimming":true,"audioDuckingEnabled":false,"aspectRatio":"WIDESCREEN_16_9"}"""
        val decoded = SavedPlaybackCodec.decode(raw)
        assertNotNull(decoded)
        assertEquals(0L, decoded!!.positionMs)
        assertEquals(1f, decoded.volume, 0.0001f)
        assertNull(SavedPlaybackCodec.decode(raw.replace("1000", "\"oops\"")))
    }
}
