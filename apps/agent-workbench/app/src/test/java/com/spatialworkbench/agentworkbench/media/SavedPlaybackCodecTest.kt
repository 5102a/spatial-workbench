package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun codecClampsPositionToAKnownDurationAndKeepsItWhenDurationIsUnknown() {
        val beyondDuration = SavedPlaybackState(
            source = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4"),
            positionMs = 90_000L,
            durationMs = 60_000L,
            volume = 0.4f,
            isPlaying = true,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        val encodedBeyond = SavedPlaybackCodec.encode(beyondDuration)
        assertNotNull(encodedBeyond)
        val decodedBeyond = SavedPlaybackCodec.decode(encodedBeyond!!)
        assertNotNull(decodedBeyond)
        assertEquals(60_000L, decodedBeyond!!.positionMs)
        assertEquals(60_000L, decodedBeyond.durationMs)

        val rawBeyond = """{"version":1,"sourceKind":"LOCAL_DOCUMENT","sourceLocation":"content://docs/a.mp4","sourceDisplayName":"a.mp4","sourceMimeType":"video/mp4","positionMs":90,"durationMs":60,"volume":0.4,"isPlaying":false,"theaterDimming":true,"audioDuckingEnabled":true,"aspectRatio":"WIDESCREEN_16_9"}"""
        assertEquals(60L, SavedPlaybackCodec.decode(rawBeyond)?.positionMs ?: -1L)

        val unknownDuration = beyondDuration.copy(positionMs = 45_000L, durationMs = 0L)
        val decodedUnknown = SavedPlaybackCodec.decode(SavedPlaybackCodec.encode(unknownDuration))
        assertNotNull(decodedUnknown)
        assertEquals(45_000L, decodedUnknown!!.positionMs)
        assertEquals(0L, decodedUnknown.durationMs)
    }

    @Test
    fun legacyVersionOnePayloadStillDecodesAndHandsOffOriginDurationPositionAndRegion() {
        val legacy = """{"version":1,"sourceKind":"LOCAL_DOCUMENT","sourceLocation":"content://com.android.providers.media.documents/document/video%3A42","sourceDisplayName":"trip.mp4","sourceMimeType":"video/mp4","positionMs":47000,"durationMs":120000,"volume":0.7,"isPlaying":true,"theaterDimming":true,"audioDuckingEnabled":false,"aspectRatio":"WIDESCREEN_16_9"}"""
        val decoded = SavedPlaybackCodec.decode(legacy)
        assertNotNull(decoded)
        assertEquals(47_000L, decoded!!.positionMs)
        assertEquals(120_000L, decoded.durationMs)
        assertEquals(0.7f, decoded.volume, 0.0001f)
        assertTrue(decoded.isPlaying)
        assertEquals(MediaSourceKind.LOCAL_DOCUMENT, decoded.source.kind)

        val region = MediaContentRegion.validatedOrNull(0.1f, 0.2f, 0.4f, 0.5f)
        val handoff = MediaReviewHandoff.from(decoded, versionId = "v1", contentRegion = region)
        assertEquals(MediaOriginKind.LOCAL_USER_DOCUMENT, handoff.originKind)
        assertEquals("trip.mp4", handoff.sourceLabel)
        assertFalse(handoff.sourceLabel.contains("content://"))
        assertEquals("v1", handoff.versionId)
        assertEquals(120_000L, handoff.durationMs)
        assertEquals(47_000L, handoff.positionMs)
        assertFalse(handoff.isPaused)
        assertEquals(region, handoff.contentRegion)

        val demoHandoff = MediaReviewHandoff.from(
            SavedPlaybackState(
                source = MediaSource.BuiltInDemo,
                positionMs = 0L,
                durationMs = 6000L,
                volume = 0.8f,
                isPlaying = false,
                theaterDimming = true,
                audioDuckingEnabled = true,
                aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
            ),
        )
        assertEquals(MediaOriginKind.LOCAL_SYNTHETIC, demoHandoff.originKind)
        assertTrue(MediaOriginMapping.isSyntheticDemo(MediaSource.BuiltInDemo))
    }

    @Test
    fun codecClampsVolumeAndPositionAndRejectsInvalidNumbers() {
        val raw = """{"version":1,"sourceKind":"NETWORK_URL","sourceLocation":"https://example.com/a.mp4","sourceDisplayName":"","sourceMimeType":"","positionMs":-5,"durationMs":1000,"volume":2.5,"isPlaying":false,"theaterDimming":true,"audioDuckingEnabled":false,"aspectRatio":"WIDESCREEN_16_9"}"""
        val decoded = SavedPlaybackCodec.decode(raw)
        assertNotNull(decoded)
        assertEquals(0L, decoded!!.positionMs)
        assertEquals(1f, decoded.volume, 0.0001f)
        assertNull(SavedPlaybackCodec.decode(raw.replace("1000", "\"oops\"")))
        // Overflowing JSON numbers (1e309 -> Infinity) must stay rejected, not coerced to a fallback.
        assertNull(SavedPlaybackCodec.decode(raw.replace("2.5", "1e309")))
    }

    @Test
    fun nonFiniteVolumeFallsBackToValidValueAndStillRoundTrips() {
        val base = SavedPlaybackState(
            source = MediaSource.LocalDocument("content://docs/a.mp4", "a.mp4", "video/mp4"),
            positionMs = 0L,
            durationMs = 60_000L,
            volume = 0.5f,
            isPlaying = false,
            theaterDimming = true,
            audioDuckingEnabled = true,
            aspectRatio = CinemaAspectRatio.WIDESCREEN_16_9,
        )
        assertEquals(0f, CinemaPlaybackMapping.clampVolume(Float.NaN), 0f)
        assertEquals(0f, CinemaPlaybackMapping.clampVolume(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, CinemaPlaybackMapping.clampVolume(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(0.4f, CinemaPlaybackMapping.clampVolume(Float.NaN, fallback = 0.4f), 0.0001f)
        assertEquals(1f, CinemaPlaybackMapping.clampVolume(Float.NaN, fallback = 3f), 0.0001f)
        assertEquals(0f, CinemaPlaybackMapping.clampVolume(Float.NaN, fallback = Float.NaN), 0f)
        assertEquals(0.7f, CinemaPlaybackMapping.clampVolume(0.7f), 0.0001f)

        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val saved = base.copy(volume = bad)
            val encoded = SavedPlaybackCodec.encode(saved)
            assertNotNull("encode $bad", encoded)
            assertFalse("volume must not serialize as null: $encoded", encoded!!.contains("\"volume\":null"))
            val decoded = SavedPlaybackCodec.decode(encoded)
            assertNotNull("decode $bad", decoded)
            assertEquals("round trip $bad", 0f, decoded!!.volume, 0f)
            assertEquals("round trip $bad", base.copy(volume = 0f), decoded)
        }
    }
}
