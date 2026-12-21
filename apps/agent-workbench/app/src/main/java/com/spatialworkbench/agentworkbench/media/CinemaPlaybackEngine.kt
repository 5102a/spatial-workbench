package com.spatialworkbench.agentworkbench.media

import android.content.Context
import android.view.Surface
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-scoped cinema playback owner. Both the popped-out Cinema window and the embedded
 * Cinema Theater deck attach their TextureView surface to this single session; only one surface
 * is active and one MediaPlayer exists, so switching modes never stacks audio outputs.
 */
class CinemaPlaybackEngine private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val mutableMediaState = MutableStateFlow(CinemaMediaState())
    val mediaState: StateFlow<CinemaMediaState> = mutableMediaState.asStateFlow()
    private val mutableReminders = MutableStateFlow<List<CinemaReminderEvent>>(emptyList())
    val reminders: StateFlow<List<CinemaReminderEvent>> = mutableReminders.asStateFlow()

    private val backend = AndroidPlaybackBackend(appContext)
    private val session = CinemaMediaSession(
        backend = backend,
        positionStore = SharedPreferencesPlaybackStore(appContext),
        onPlaybackError = {
            reminderController.clearOnError()
            mutableReminders.value = reminderController.snapshot.reminders
        },
        onStateChanged = { state ->
            mutableMediaState.value = state
            SpatialWorkspaceStore.dispatch(WorkspaceAction.UpdateCinemaState { state.playback })
        },
    )
    private val reminderController: CinemaReminderController by lazy {
        CinemaReminderController(
            onDuckingChanged = { active -> session.setReminderDucking(active) },
        )
    }
    private val validateLocal: (String) -> Boolean = { uri ->
        LocalMediaPickerAndroid.isLocalUriAuthorized(appContext, uri)
    }
    private val playbackControls = CinemaPlaybackControls(session, validateLocal)

    init {
        backend.setCallbacks(
            onPrepared = { durationMs -> session.onBackendPrepared(durationMs) },
            onError = { message -> session.onBackendError(message) },
        )
        mutableMediaState.value = session.current()
    }

    fun ensurePrepared() {
        if (session.current().selection.error != null) return
        session.syncFromWorkspace(SpatialWorkspaceStore.state.value.cinemaState, validateLocal)
        session.ensurePrepared()
    }

    fun selectLocalMedia(result: LocalMediaPickResult) {
        session.selectLocalMedia(result)
    }

    fun dismissSelectionError() {
        session.dismissSelectionError()
    }

    fun retrySelection() {
        session.retrySelection()
    }

    fun loadNetworkUrl(url: String) {
        session.loadNetworkUrl(url)
    }

    fun togglePlayPause() {
        playbackControls.togglePlayPause()
    }

    fun pause() {
        session.pause()
    }

    fun resume() {
        playbackControls.resume()
    }

    fun seekTo(positionMs: Long) {
        session.seekTo(positionMs)
    }

    fun seekBy(deltaMs: Long) {
        session.seekBy(deltaMs)
    }

    fun setVolume(volume: Float) {
        session.setVolume(volume)
    }

    fun setTheaterDimming(enabled: Boolean) {
        session.setTheaterDimming(enabled)
    }

    fun setAspectRatio(ratio: CinemaAspectRatio) {
        session.setAspectRatio(ratio)
    }

    fun setAudioDuckingEnabled(enabled: Boolean) {
        session.setAudioDuckingEnabled(enabled)
    }

    fun setAttentionNeeded(needed: Boolean) {
        session.setAttentionNeeded(needed)
    }

    fun publishReminder(event: CinemaReminderEvent) {
        mutableReminders.value = reminderController.publish(event).reminders
    }

    fun dismissReminder(id: String) {
        mutableReminders.value = reminderController.dismiss(id).reminders
    }

    fun clearReminders() {
        mutableReminders.value = reminderController.cancelAll().reminders
    }

    fun attachSurface(ownerId: String, surface: Surface) {
        session.attachSurface(ownerId, surface)
    }

    fun detachSurface(ownerId: String) {
        session.detachSurface(ownerId)
    }

    fun samplePosition() {
        session.samplePosition()
    }

    fun syncFromWorkspace(
        cinema: CinemaPlaybackState,
        validateLocal: (String) -> Boolean,
    ) {
        session.syncFromWorkspace(cinema, validateLocal)
    }

    fun restoreSaved(validateLocal: (String) -> Boolean) {
        session.restoreSaved(validateLocal)
    }

    fun onHostPause() {
        session.pause()
        session.saveSnapshot()
    }

    private fun onHostDestroy() {
        reminderController.clearOnExit()
        mutableReminders.value = reminderController.snapshot.reminders
        session.pause()
        session.saveSnapshot()
        session.release()
    }

    companion object {
        @Volatile
        private var instance: CinemaPlaybackEngine? = null

        fun ensureInitialized(context: Context): CinemaPlaybackEngine {
            instance?.let { return it }
            return synchronized(this) {
                instance ?: CinemaPlaybackEngine(context.applicationContext).also { instance = it }
            }
        }

        fun shutdown() {
            synchronized(this) {
                instance?.onHostDestroy()
                instance = null
            }
        }
    }
}

/**
 * Production wiring between [CinemaPlaybackEngine] and [CinemaMediaSession] for the resume and
 * toggle-play entry points. Kept separate from the Android-only engine construction so pure JVM
 * tests can prove IDLE local-document starts go through the injected authorization validator.
 */
internal class CinemaPlaybackControls(
    private val session: CinemaMediaSession,
    private val validateLocal: (String) -> Boolean,
) {
    fun togglePlayPause(): CinemaMediaState = session.togglePlayPause(validateLocal)

    fun resume(): CinemaMediaState = session.resume(validateLocal)
}
