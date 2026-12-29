package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState

/**
 * Pure JVM playback/session controller shared by the popped-out Cinema window and the embedded
 * Cinema Theater deck. Exactly one [PlaybackBackend] (and therefore one MediaPlayer) is owned by
 * the session; mode switches only move the active surface between owners.
 */
class CinemaMediaSession(
    private val backend: PlaybackBackend,
    private val positionStore: PlaybackPositionStore? = null,
    reminderDuckFactor: Float = CinemaReminderPolicy.DEFAULT_DUCK_FACTOR,
    private val onPlaybackError: () -> Unit = {},
    private val onStateChanged: (CinemaMediaState) -> Unit = {},
) {
    private var state = CinemaMediaState()
    private val surfaces = LinkedHashMap<String, Any?>()
    private var backendPrepared = false
    private var pendingSeekMs: Long? = null
    private var attentionNeeded = false
    private var reminderAttentionNeeded = false

    /**
     * True only when the *active* source itself became unauthorized or errored: revoked grant,
     * unauthorized restore/resume, backend failure or prepare failure. A rejected or cancelled
     * candidate pick never sets this, so it can never drop the in-flight prepare callback of the
     * still-authorized source or freeze that source's controls.
     */
    private var sourceInvalidated = false
    private val duckingFactor = CinemaReminderPolicy(duckFactor = reminderDuckFactor).effectiveDuckFactor

    fun current(): CinemaMediaState = state

    fun ensurePrepared() {
        if (state.selection.error != null || state.status == PlaybackStatus.ERROR) return
        if (state.status == PlaybackStatus.IDLE) prepareCurrentSource()
    }

    fun prepareCurrentSource() {
        if (state.selection.error != null) return
        state = state.copy(
            status = PlaybackStatus.PREPARING,
            selection = LocalMediaSelectionState(),
            errorMessage = null,
        )
        prepareSourceInternal(state.source, pendingSeek = null)
        notifyState()
    }

    fun selectLocalMedia(result: LocalMediaPickResult): CinemaMediaState {
        return when (val outcome = LocalMediaValidation.validatePick(result)) {
            LocalMediaValidationOutcome.Cancelled -> {
                if (state.selection.inProgress) {
                    state = state.copy(selection = state.selection.copy(inProgress = false))
                    notifyState()
                }
                state
            }
            is LocalMediaValidationOutcome.Rejected -> {
                state = state.copy(
                    selection = LocalMediaSelectionState(
                        error = outcome.error,
                        detail = MediaDiagnosticRedactor.redactDiagnostic(outcome.detail)
                            .ifBlank { MediaFailureMessages.forError(outcome.error).summaryEn },
                    ),
                )
                notifyState()
                state
            }
            is LocalMediaValidationOutcome.Accepted -> {
                val source = outcome.source
                state = state.copy(
                    source = source,
                    playback = state.playback.copy(
                        sourceUrl = source.uri,
                        activeTitle = source.displayName,
                        isPlaying = true,
                        positionMs = 0L,
                        durationMs = 0L,
                    ),
                    status = PlaybackStatus.PREPARING,
                    selection = LocalMediaSelectionState(inProgress = true),
                    errorMessage = null,
                )
                prepareSourceInternal(source, pendingSeek = null)
                notifyState()
                state
            }
        }
    }

    fun dismissSelectionError(): CinemaMediaState {
        val failedClosed = state.status == PlaybackStatus.ERROR ||
            (state.status == PlaybackStatus.IDLE && state.selection.error != null)
        if (failedClosed) {
            sourceInvalidated = false
            state = state.copy(
                source = MediaSource.BuiltInDemo,
                playback = state.playback.copy(
                    sourceUrl = "",
                    activeTitle = MediaSource.DEFAULT_DEMO_TITLE,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 6000L,
                ),
                status = PlaybackStatus.IDLE,
                selection = LocalMediaSelectionState(),
                errorMessage = null,
            )
        } else {
            state = state.copy(
                selection = LocalMediaSelectionState(),
                errorMessage = null,
            )
        }
        notifyState()
        return state
    }

    fun retrySelection(): CinemaMediaState {
        state = state.copy(selection = state.selection.copy(inProgress = true))
        notifyState()
        return state
    }

    fun loadNetworkUrl(url: String): CinemaMediaState {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            state = state.copy(
                source = MediaSource.BuiltInDemo,
                playback = state.playback.copy(
                    sourceUrl = "",
                    activeTitle = MediaSource.DEFAULT_DEMO_TITLE,
                    isPlaying = true,
                    positionMs = 0L,
                    durationMs = 6000L,
                ),
                status = PlaybackStatus.PREPARING,
                selection = LocalMediaSelectionState(),
                errorMessage = null,
            )
            prepareSourceInternal(MediaSource.BuiltInDemo, pendingSeek = null)
            notifyState()
            return state
        }
        if (!LocalMediaValidation.isAllowedNetworkUrl(trimmed)) {
            state = state.copy(
                selection = LocalMediaSelectionState(
                    error = LocalMediaSelectionError.INVALID_URI,
                    detail = "Only http, https and rtsp network URLs are supported; no media was loaded.",
                ),
            )
            notifyState()
            return state
        }
        val source = MediaSource.NetworkUrl(trimmed)
        state = state.copy(
            source = source,
            playback = state.playback.copy(
                sourceUrl = trimmed,
                activeTitle = trimmed.takeLast(28),
                isPlaying = true,
                positionMs = 0L,
                durationMs = 0L,
            ),
            status = PlaybackStatus.PREPARING,
            selection = LocalMediaSelectionState(),
            errorMessage = null,
        )
        prepareSourceInternal(source, pendingSeek = null)
        notifyState()
        return state
    }

    fun togglePlayPause(validateLocal: (String) -> Boolean): CinemaMediaState =
        if (state.playback.isPlaying) pause() else resume(validateLocal)

    fun pause(): CinemaMediaState {
        if (!state.playback.isPlaying) {
            val alreadyStopped = state.status == PlaybackStatus.PAUSED ||
                state.status == PlaybackStatus.ERROR ||
                state.selection.error != null
            if (alreadyStopped) return state
        }
        runCatching { backend.pause() }
        state = state.copy(
            playback = state.playback.copy(isPlaying = false),
            status = if (state.status == PlaybackStatus.ERROR) PlaybackStatus.ERROR else PlaybackStatus.PAUSED,
        )
        saveSnapshot()
        notifyState()
        return state
    }

    fun resume(validateLocal: (String) -> Boolean): CinemaMediaState {
        if (state.selection.error != null || state.status == PlaybackStatus.ERROR) return state
        // A local document may be revoked while PREPARING, READY or paused with the backend no
        // longer flagged prepared; every non-IDLE resume revalidates before touching playback.
        if (state.status != PlaybackStatus.IDLE) {
            val revalidated = revalidateLocalAccess(validateLocal)
            if (revalidated.selection.error != null) return revalidated
        }
        if (state.playback.isPlaying && backendPrepared) return state
        state = state.copy(playback = state.playback.copy(isPlaying = true))
        when {
            backendPrepared && state.activeSurfaceOwner != null -> {
                runCatching { backend.start() }
                state = state.copy(status = PlaybackStatus.PLAYING)
            }
            backendPrepared -> state = state.copy(status = PlaybackStatus.READY)
            state.status == PlaybackStatus.IDLE -> startFromIdle(validateLocal)
            else -> state = state.copy(status = PlaybackStatus.PREPARING)
        }
        notifyState()
        return state
    }

    fun seekTo(positionMs: Long): CinemaMediaState {
        // A failed-closed session must never re-arm a pending seek or touch the backend: an
        // unauthorized or errored active source may only be replaced by an explicit new selection.
        // A rejected candidate pick must never freeze the controls of the active source.
        if (sourceInvalidated || state.status == PlaybackStatus.ERROR) return state
        val clamped = CinemaPlaybackMapping.clampPosition(positionMs, state.playback.durationMs)
        state = state.copy(playback = state.playback.copy(positionMs = clamped))
        if (backendPrepared) {
            runCatching { backend.seekTo(clamped) }
        } else {
            pendingSeekMs = clamped
        }
        saveSnapshot()
        notifyState()
        return state
    }

    /**
     * Re-checks authorization for the active local document. A SAF grant can be revoked at any
     * time, so revocation stops the single backend, drops any pending seek and marks the session
     * failed closed without reading any content. Only an explicit new selection can leave this
     * state.
     */
    fun revalidateLocalAccess(validateLocal: (String) -> Boolean): CinemaMediaState {
        val source = state.source
        if (source !is MediaSource.LocalDocument) return state
        if (validateLocal(source.uri)) return state
        if (backend.isPlaying) runCatching { backend.pause() }
        backendPrepared = false
        pendingSeekMs = null
        sourceInvalidated = true
        val detail = "Local video access is no longer authorized; no content was read."
        state = state.copy(
            playback = state.playback.copy(isPlaying = false),
            status = PlaybackStatus.ERROR,
            selection = LocalMediaSelectionState(
                error = LocalMediaSelectionError.PERMISSION_DENIED,
                detail = detail,
            ),
            errorMessage = detail,
        )
        notifyState()
        return state
    }

    fun seekBy(deltaMs: Long): CinemaMediaState = seekTo(state.playback.positionMs + deltaMs)

    fun setVolume(volume: Float): CinemaMediaState {
        val clamped = CinemaPlaybackMapping.clampVolume(volume)
        state = state.copy(playback = state.playback.copy(volume = clamped))
        applyVolume()
        saveSnapshot()
        notifyState()
        return state
    }

    fun setTheaterDimming(enabled: Boolean): CinemaMediaState {
        state = state.copy(playback = state.playback.copy(theaterDimming = enabled))
        saveSnapshot()
        notifyState()
        return state
    }

    fun setAspectRatio(ratio: CinemaAspectRatio): CinemaMediaState {
        state = state.copy(playback = state.playback.copy(aspectRatio = ratio))
        saveSnapshot()
        notifyState()
        return state
    }

    fun setAudioDuckingEnabled(enabled: Boolean): CinemaMediaState {
        state = state.copy(playback = state.playback.copy(audioDuckingEnabled = enabled))
        applyVolume()
        saveSnapshot()
        notifyState()
        return state
    }

    fun setAttentionNeeded(needed: Boolean) {
        if (attentionNeeded == needed) return
        attentionNeeded = needed
        applyVolume()
        notifyState()
    }

    /**
     * Reminder-driven ducking flag. Idempotent and independent from the health-driven
     * [attentionNeeded] flag; it only adjusts backend volume and never changes playback intent
     * or the selected media source.
     */
    fun setReminderDucking(active: Boolean) {
        if (reminderAttentionNeeded == active) return
        reminderAttentionNeeded = active
        applyVolume()
        notifyState()
    }

    fun attachSurface(ownerId: String, surface: Any?): CinemaMediaState {
        surfaces.remove(ownerId)
        surfaces[ownerId] = surface
        state = state.copy(activeSurfaceOwner = ownerId)
        runCatching { backend.attachSurface(ownerId, surface) }
        if (backendPrepared && state.playback.isPlaying && !backend.isPlaying) {
            runCatching { backend.start() }
            state = state.copy(status = PlaybackStatus.PLAYING)
        }
        notifyState()
        return state
    }

    fun detachSurface(ownerId: String): CinemaMediaState {
        surfaces.remove(ownerId)
        if (state.activeSurfaceOwner != ownerId) return state
        runCatching { backend.detachSurface(ownerId) }
        val nextOwner = surfaces.entries.lastOrNull()
        if (nextOwner != null) {
            state = state.copy(activeSurfaceOwner = nextOwner.key)
            runCatching { backend.attachSurface(nextOwner.key, nextOwner.value) }
            if (backendPrepared && state.playback.isPlaying && !backend.isPlaying) {
                runCatching { backend.start() }
                state = state.copy(status = PlaybackStatus.PLAYING)
            }
        } else {
            if (backend.isPlaying) runCatching { backend.pause() }
            state = state.copy(
                activeSurfaceOwner = null,
                status = if (state.playback.isPlaying) PlaybackStatus.READY else PlaybackStatus.PAUSED,
            )
        }
        notifyState()
        return state
    }

    /**
     * [preparedSource] is optional and lets the caller reject a late callback that belongs to a
     * source the session has already switched away from. A stale callback must never start the
     * backend, consume the current pending seek, or move the position of the new source.
     */
    fun onBackendPrepared(durationMs: Long, preparedSource: MediaSource? = null): CinemaMediaState {
        if (preparedSource != null && preparedSource != state.source) return state
        // A late prepare callback must never revive a session whose active source failed closed:
        // no backend start, no seek and no pending-seek consumption until an explicit new
        // selection. A rejected candidate pick must never drop the callback of the active source.
        if (sourceInvalidated || state.status == PlaybackStatus.ERROR) return state
        backendPrepared = true
        val duration = durationMs.coerceAtLeast(0L)
        var next = state.copy(
            playback = state.playback.copy(
                durationMs = if (duration > 0L) duration else state.playback.durationMs,
            ),
            selection = if (state.selection.error == null) {
                LocalMediaSelectionState()
            } else {
                state.selection.copy(inProgress = false)
            },
            errorMessage = if (state.selection.error == null) null else state.errorMessage,
        )
        val pending = pendingSeekMs
        pendingSeekMs = null
        if (pending != null && pending > 0L) {
            val max = next.playback.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
            val clamped = pending.coerceIn(0L, max)
            runCatching { backend.seekTo(clamped) }
            next = next.copy(playback = next.playback.copy(positionMs = clamped))
        }
        if (next.playback.isPlaying && next.activeSurfaceOwner != null) {
            runCatching { backend.start() }
            next = next.copy(status = PlaybackStatus.PLAYING)
        } else {
            next = next.copy(
                status = if (next.playback.isPlaying) PlaybackStatus.READY else PlaybackStatus.PAUSED,
            )
        }
        state = next
        notifyState()
        return state
    }

    /**
     * [failedSource] is optional and lets the caller reject a late failure that belongs to a
     * source the session has already switched away from, so one source's error can never
     * poison the currently selected source.
     */
    fun onBackendError(message: String, failedSource: MediaSource? = null): CinemaMediaState {
        if (failedSource != null && failedSource != state.source) return state
        backendPrepared = false
        sourceInvalidated = true
        val failure = MediaFailureClassifier.describe(state.source, message)
        state = state.copy(
            status = PlaybackStatus.ERROR,
            errorMessage = failure.safeDetail,
            selection = state.selection.copy(
                error = failure.error,
                detail = failure.safeDetail,
            ),
        )
        onPlaybackError()
        notifyState()
        return state
    }

    /**
     * Redacted diagnostic snapshot for logs/export. Never includes raw source locations or
     * unredacted backend exception messages.
     */
    fun diagnosticSummary(): String {
        val current = state
        val safeDetail = MediaDiagnosticRedactor.redactDiagnostic(
            current.errorMessage ?: current.selection.detail,
        )
        val parts = mutableListOf(
            "sourceKind=${current.source.kind.name}",
            "status=${current.status.name}",
            "error=${current.selection.error?.name ?: "NONE"}",
        )
        if (safeDetail.isNotBlank()) parts += "detail=$safeDetail"
        return parts.joinToString(" ")
    }

    fun samplePosition(): CinemaMediaState {
        val before = state.playback
        captureBackendPosition()
        if (state.playback == before) return state
        notifyState()
        return state
    }

    fun saveSnapshot(): SavedPlaybackState {
        captureBackendPosition()
        val snapshot = CinemaPlaybackMapping.savedFromPlayback(state.playback, state.source)
        positionStore?.save(snapshot)
        return snapshot
    }

    fun restoreSaved(validateLocal: (String) -> Boolean = { true }): CinemaMediaState {
        val saved = positionStore?.load() ?: return state
        return restoreFromSaved(saved, validateLocal)
    }

    fun restoreFromSaved(
        saved: SavedPlaybackState,
        validateLocal: (String) -> Boolean = { true },
    ): CinemaMediaState {
        val source = saved.source
        if (source is MediaSource.NetworkUrl && !LocalMediaValidation.isAllowedNetworkUrl(source.url)) {
            val detail = "Saved network URL uses an unsupported scheme; choose a media source."
            val rejectedSelection = LocalMediaSelectionState(
                error = LocalMediaSelectionError.INVALID_URI,
                detail = detail,
            )
            val replacingActiveSource = state.status == PlaybackStatus.IDLE && !backendPrepared
            if (replacingActiveSource) sourceInvalidated = true
            state = if (replacingActiveSource) {
                pendingSeekMs = null
                state.copy(
                    status = PlaybackStatus.ERROR,
                    selection = rejectedSelection,
                    errorMessage = detail,
                )
            } else {
                state.copy(
                    selection = rejectedSelection,
                    errorMessage = null,
                )
            }
            notifyState()
            return state
        }
        if (source is MediaSource.LocalDocument && !validateLocal(source.uri)) {
            val detail = "Saved local video access is no longer authorized; reselect the file."
            val rejectedSelection = LocalMediaSelectionState(
                error = LocalMediaSelectionError.PERMISSION_DENIED,
                detail = detail,
            )
            val playback = CinemaPlaybackMapping.playbackFromSaved(saved, isPlaying = false)
            val replacingActiveSource = state.status == PlaybackStatus.IDLE && !backendPrepared
            if (replacingActiveSource) sourceInvalidated = true
            state = if (replacingActiveSource) {
                pendingSeekMs = null
                state.copy(
                    source = source,
                    playback = playback,
                    status = PlaybackStatus.ERROR,
                    selection = rejectedSelection,
                    errorMessage = detail,
                )
            } else {
                state.copy(
                    selection = rejectedSelection,
                    errorMessage = null,
                )
            }
            notifyState()
            return state
        }
        val playback = CinemaPlaybackMapping.playbackFromSaved(saved, isPlaying = false)
        state = state.copy(
            source = source,
            playback = playback,
            status = PlaybackStatus.READY,
            selection = LocalMediaSelectionState(),
            errorMessage = null,
        )
        prepareSourceInternal(source, pendingSeek = saved.positionMs)
        if (state.status != PlaybackStatus.ERROR) {
            state = state.copy(status = PlaybackStatus.READY)
        }
        notifyState()
        return state
    }

    /**
     * Reconcile external workspace updates (ACP `cinema.control`, prefs restore, undo) into the
     * single backend. Position samples are owned by this session to avoid feedback loops.
     */
    fun syncFromWorkspace(
        cinema: CinemaPlaybackState,
        validateLocal: (String) -> Boolean = { true },
    ): CinemaMediaState {
        val rejected = state.selection.error != null || state.status == PlaybackStatus.ERROR
        val playChanged = cinema.isPlaying != state.playback.isPlaying
        if (playChanged && !cinema.isPlaying) {
            captureBackendPosition()
        }
        val current = state.playback
        var sourceChanged = false
        if (!rejected && cinema.sourceUrl != current.sourceUrl) {
            val targetSource = CinemaPlaybackMapping.sourceFromUrl(cinema.sourceUrl, cinema.activeTitle)
            if (targetSource == null) {
                state = state.copy(
                    selection = LocalMediaSelectionState(
                        error = LocalMediaSelectionError.INVALID_URI,
                        detail = "Unsupported media URL; only http, https and rtsp are allowed.",
                    ),
                )
                notifyState()
                return state
            }
            if (targetSource is MediaSource.LocalDocument && !validateLocal(targetSource.uri)) {
                state = state.copy(
                    selection = LocalMediaSelectionState(
                        error = LocalMediaSelectionError.PERMISSION_DENIED,
                        detail = "Local video access is not authorized; no content was read.",
                    ),
                )
                notifyState()
                return state
            }
            state = state.copy(
                source = targetSource,
                playback = state.playback.copy(
                    sourceUrl = targetSource.location,
                    activeTitle = CinemaPlaybackMapping.activeTitleFor(targetSource),
                ),
                selection = LocalMediaSelectionState(),
                errorMessage = null,
            )
            sourceChanged = true
        }
        val safeVolume = CinemaPlaybackMapping.clampVolume(cinema.volume)
        val volumeChanged = safeVolume != current.volume ||
            cinema.audioDuckingEnabled != current.audioDuckingEnabled
        // A rejected/error session must never be nudged into PREPARING or playback by an
        // external isPlaying=true (ACP cinema.control or wing panel play); it may only stop.
        val nextIsPlaying = if (rejected) state.playback.isPlaying && cinema.isPlaying else cinema.isPlaying
        val nextPlayback = state.playback.copy(
            volume = safeVolume,
            aspectRatio = cinema.aspectRatio,
            theaterDimming = cinema.theaterDimming,
            audioDuckingEnabled = cinema.audioDuckingEnabled,
            isPlaying = nextIsPlaying,
            durationMs = if (sourceChanged) 0L else state.playback.durationMs,
            positionMs = if (sourceChanged) 0L else state.playback.positionMs,
        )
        if (sourceChanged) {
            state = state.copy(playback = nextPlayback, status = PlaybackStatus.PREPARING)
            prepareSourceInternal(state.source, pendingSeek = null)
            notifyState()
            return state
        }
        val stateChanged = nextPlayback != state.playback
        if (!stateChanged && !volumeChanged && !playChanged) return state
        state = state.copy(playback = nextPlayback)
        if (volumeChanged) applyVolume()
        val playbackToggled = nextPlayback.isPlaying != current.isPlaying
        if (playbackToggled) {
            if (state.playback.isPlaying) {
                // Same contract as resume(): a non-IDLE local document is revalidated before any
                // external isPlaying=true may restart playback, so a revoked grant fails closed.
                if (state.status != PlaybackStatus.IDLE &&
                    revalidateLocalAccess(validateLocal).selection.error != null
                ) {
                    return state
                }
                when {
                    backendPrepared && state.activeSurfaceOwner != null -> {
                        runCatching { backend.start() }
                        state = state.copy(status = PlaybackStatus.PLAYING)
                    }
                    backendPrepared -> state = state.copy(status = PlaybackStatus.READY)
                    state.status == PlaybackStatus.IDLE -> startFromIdle(validateLocal)
                    else -> state = state.copy(status = PlaybackStatus.PREPARING)
                }
            } else {
                runCatching { backend.pause() }
                state = state.copy(
                    status = if (state.status == PlaybackStatus.ERROR) {
                        PlaybackStatus.ERROR
                    } else {
                        PlaybackStatus.PAUSED
                    },
                )
                saveSnapshot()
            }
        }
        notifyState()
        return state
    }

    fun release() {
        surfaces.clear()
        backendPrepared = false
        reminderAttentionNeeded = false
        runCatching { backend.release() }
        state = state.copy(
            status = PlaybackStatus.IDLE,
            activeSurfaceOwner = null,
        )
        notifyState()
    }

    private fun startFromIdle(validateLocal: (String) -> Boolean) {
        val source = state.source
        if (source is MediaSource.LocalDocument && !validateLocal(source.uri)) {
            sourceInvalidated = true
            state = state.copy(
                playback = state.playback.copy(isPlaying = false),
                selection = LocalMediaSelectionState(
                    error = LocalMediaSelectionError.PERMISSION_DENIED,
                    detail = "Local video access is not authorized; no content was read.",
                ),
            )
            return
        }
        state = state.copy(
            status = PlaybackStatus.PREPARING,
            selection = LocalMediaSelectionState(),
            errorMessage = null,
        )
        prepareSourceInternal(source, pendingSeek = null)
    }

    private fun prepareSourceInternal(source: MediaSource, pendingSeek: Long?) {
        // Zero double-play: the previously selected source must be silent before the single
        // backend is pointed at a new one.
        if (backend.isPlaying) runCatching { backend.pause() }
        backendPrepared = false
        sourceInvalidated = false
        pendingSeekMs = pendingSeek
        state = state.copy(
            source = source,
            status = PlaybackStatus.PREPARING,
            errorMessage = null,
        )
        runCatching {
            backend.setSource(source)
            applyVolume()
            backend.prepare()
        }.onFailure { exc ->
            sourceInvalidated = true
            val failure = MediaFailureClassifier.describe(
                source,
                exc.message ?: "Failed to prepare media source",
            )
            state = state.copy(
                status = PlaybackStatus.ERROR,
                errorMessage = failure.safeDetail,
                selection = state.selection.copy(
                    error = failure.error,
                    detail = failure.safeDetail,
                ),
            )
            onPlaybackError()
        }
    }

    private fun captureBackendPosition() {
        if (!backendPrepared) return
        val position = runCatching { backend.currentPositionMs }.getOrNull()
        val duration = runCatching { backend.durationMs }.getOrNull()
        var playback = state.playback
        if (duration != null && duration > 0L) {
            playback = playback.copy(durationMs = duration)
        }
        if (position != null) {
            playback = playback.copy(
                positionMs = CinemaPlaybackMapping.clampPosition(position, playback.durationMs),
            )
        }
        if (playback != state.playback) {
            state = state.copy(playback = playback)
        }
    }

    private fun applyVolume() {
        val base = CinemaPlaybackMapping.clampVolume(state.playback.volume)
        val ducked = state.playback.audioDuckingEnabled && (attentionNeeded || reminderAttentionNeeded)
        val target = if (ducked) CinemaPlaybackMapping.clampVolume(base * duckingFactor) else base
        runCatching { backend.setVolume(target) }
    }

    private fun notifyState() {
        onStateChanged(state)
    }
}
