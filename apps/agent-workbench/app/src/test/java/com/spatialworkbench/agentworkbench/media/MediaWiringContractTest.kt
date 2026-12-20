package com.spatialworkbench.agentworkbench.media

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM source-level wiring contracts for the Compose/Android edges that pure session tests cannot
 * execute. Honest limit: these assertions do not render Compose or run an Android Activity; they
 * pin the production call sites that connect sampling, restore, retry, lifecycle and picker
 * fallbacks to the tested media state machine.
 */
class MediaWiringContractTest {
    @Test
    fun cinemaSurfaceWiresPlayingPositionSamplingAndHomePageRestoresSavedPlaybackFirst() {
        val ui = readSource("media/CinemaMediaUi.kt").replace("\r\n", "\n")
        val surfaceStart = ui.indexOf("fun CinemaVideoSurface(")
        val surfaceEnd = ui.indexOf("fun rememberLocalMediaPicker(", surfaceStart)
        assertTrue("CinemaVideoSurface must exist", surfaceStart >= 0 && surfaceEnd > surfaceStart)
        val surface = ui.substring(surfaceStart, surfaceEnd)
        assertTrue(surface.contains("engine.samplePosition()"))
        assertTrue(surface.contains("PlaybackStatus.PLAYING"))

        val home = readSource("content/HomePage.kt").replace("\r\n", "\n")
        val restoreIndex = home.indexOf("engine.restoreSaved")
        val restoredDispatchIndex = home.indexOf("CinemaPlaybackMapping.playbackFromSaved(")
        assertTrue("HomePage must call engine.restoreSaved", restoreIndex >= 0)
        assertTrue(
            "HomePage must dispatch the saved playback instead of the engine default",
            restoredDispatchIndex >= 0,
        )
        assertTrue(
            "saved playback must be dispatched before engine.restoreSaved",
            restoredDispatchIndex < restoreIndex,
        )
        assertFalse(home.contains("restoredMedia.playback"))
        assertTrue(home.contains("WorkspaceAction.UpdateCinemaState { restoredPlayback }"))
    }

    @Test
    fun homePageOnDestroyExitsCinemaModeAndResetsModeSession() {
        val home = readSource("content/HomePage.kt").replace("\r\n", "\n")
        val start = home.indexOf("Lifecycle.Event.ON_DESTROY")
        val end = home.indexOf("lifecycleOwner.lifecycle.addObserver", start)
        assertTrue("ON_DESTROY block must exist", start >= 0 && end > start)
        val destroyBlock = home.substring(start, end)

        assertTrue(destroyBlock.contains("CinemaModeUi.exitWithoutStageClose()"))
        assertTrue(destroyBlock.contains("CinemaModeSession.reset()"))
        assertTrue(destroyBlock.contains("CinemaPlaybackEngine.shutdown()"))
    }

    @Test
    fun cinemaHostsWireRetryAndUiDismissLabelAndPickerFallback() {
        for (path in listOf("content/CinemaPlayerWindow.kt", "content/EmbeddedCockpitDecks.kt")) {
            val source = readSource(path)
            assertTrue("$path must wire retrySelection", source.contains("engine.retrySelection()"))
            assertTrue("$path must open the picker after retrySelection", source.contains("pickLocalMedia()"))
        }
        val ui = readSource("media/CinemaMediaUi.kt")
        assertTrue(ui.contains("if (isZh) \"关闭提示\" else \"Dismiss\""))
        assertTrue(ui.contains("LocalMediaPickResult.PickerUnavailable("))
    }

    @Test
    fun playbackEngineDoesNotExposeUnusedSaveSnapshotApi() {
        val engine = readSource("media/CinemaPlaybackEngine.kt").replace("\r\n", "\n")
        assertFalse(engine.contains("fun saveSnapshot()"))
    }

    @Test
    fun playbackEngineWiresRealLocalUriAuthorizationIntoResumeAndTogglePlayPause() {
        val engine = readSource("media/CinemaPlaybackEngine.kt").replace("\r\n", "\n")
        assertTrue(
            "engine must validate local URIs via LocalMediaPickerAndroid",
            engine.contains("LocalMediaPickerAndroid.isLocalUriAuthorized(appContext, uri)"),
        )
        assertTrue(
            "engine must bind the real validator to the playback controls",
            engine.contains("CinemaPlaybackControls(session, validateLocal)"),
        )
        val toggleStart = engine.indexOf("fun togglePlayPause()")
        val toggleEnd = engine.indexOf("}", toggleStart)
        assertTrue("engine togglePlayPause must exist", toggleStart >= 0 && toggleEnd > toggleStart)
        assertTrue(
            "engine togglePlayPause must delegate with the local validator",
            engine.substring(toggleStart, toggleEnd).contains("playbackControls.togglePlayPause()"),
        )
        val resumeStart = engine.indexOf("fun resume()")
        val resumeEnd = engine.indexOf("}", resumeStart)
        assertTrue("engine resume must exist", resumeStart >= 0 && resumeEnd > resumeStart)
        assertTrue(
            "engine resume must delegate with the local validator",
            engine.substring(resumeStart, resumeEnd).contains("playbackControls.resume()"),
        )

        val session = readSource("media/CinemaMediaSession.kt").replace("\r\n", "\n")
        assertTrue(
            "session togglePlayPause must require an explicit validator",
            session.contains("fun togglePlayPause(validateLocal: (String) -> Boolean): CinemaMediaState"),
        )
        assertTrue(
            "session resume must require an explicit validator",
            session.contains("fun resume(validateLocal: (String) -> Boolean): CinemaMediaState"),
        )
        assertFalse(
            "session togglePlayPause must not default to allow-all",
            session.contains("fun togglePlayPause(validateLocal: (String) -> Boolean ="),
        )
        assertFalse(
            "session resume must not default to allow-all",
            session.contains("fun resume(validateLocal: (String) -> Boolean ="),
        )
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
}
