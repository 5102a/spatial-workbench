package com.spatialworkbench.agentworkbench.media

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import com.spatialworkbench.agentworkbench.R

/**
 * Android adapter around a single process-scoped [MediaPlayer]. Source changes reuse the same
 * player instance via reset(); surface moves between owners without creating a second decoder or
 * audio output.
 */
class AndroidPlaybackBackend(
    private val context: Context,
    private val demoResourceId: Int = R.raw.demo_cinema,
) : PlaybackBackend {
    private var player: MediaPlayer? = null
    private var activeSurface: Surface? = null
    private var prepared = false
    private var volume = 0.8f
    private var lastPositionMs = 0L
    private var lastDurationMs = 0L
    private var onPrepared: ((Long) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null

    override var createdPlayerCount: Int = 0
        private set
    override var activeSurfaceOwner: String? = null
        private set

    override val isPlaying: Boolean
        get() = player?.let { runCatching { it.isPlaying }.getOrDefault(false) } ?: false

    override val currentPositionMs: Long
        get() = if (prepared) {
            runCatching { player?.currentPosition?.toLong() }.getOrNull() ?: lastPositionMs
        } else {
            lastPositionMs
        }

    override val durationMs: Long
        get() = if (prepared) {
            runCatching { player?.duration?.toLong() }.getOrNull()?.takeIf { it > 0L } ?: lastDurationMs
        } else {
            lastDurationMs
        }

    override val audioOutputCount: Int
        get() = if (isPlaying) 1 else 0

    fun setCallbacks(onPrepared: (Long) -> Unit, onError: (String) -> Unit) {
        this.onPrepared = onPrepared
        this.onError = onError
    }

    private fun ensurePlayer(): MediaPlayer {
        player?.let { return it }
        createdPlayerCount += 1
        return MediaPlayer().also { mp ->
            mp.isLooping = true
            mp.setOnPreparedListener { preparedPlayer ->
                prepared = true
                lastDurationMs = preparedPlayer.duration.toLong().coerceAtLeast(0L)
                lastPositionMs = runCatching { preparedPlayer.currentPosition.toLong() }.getOrDefault(0L)
                onPrepared?.invoke(lastDurationMs)
            }
            mp.setOnErrorListener { _, what, extra ->
                prepared = false
                lastPositionMs = 0L
                onError?.invoke("MediaPlayer error ($what/$extra)")
                true
            }
            player = mp
        }
    }

    override fun setSource(source: MediaSource) {
        when (source) {
            MediaSource.BuiltInDemo -> Unit
            is MediaSource.NetworkUrl -> require(LocalMediaValidation.isAllowedNetworkUrl(source.url)) {
                "Unsupported network media URL scheme"
            }
            is MediaSource.LocalDocument -> require(LocalMediaValidation.isContentUri(source.uri)) {
                "Invalid local document URI"
            }
        }
        val mp = ensurePlayer()
        prepared = false
        lastPositionMs = 0L
        lastDurationMs = 0L
        mp.reset()
        activeSurface?.takeIf { it.isValid }?.let { mp.setSurface(it) }
        mp.setVolume(volume, volume)
        when (source) {
            MediaSource.BuiltInDemo -> {
                val rawUri = Uri.parse("android.resource://${context.packageName}/$demoResourceId")
                mp.setDataSource(context, rawUri)
            }
            is MediaSource.NetworkUrl -> mp.setDataSource(source.url)
            is MediaSource.LocalDocument -> mp.setDataSource(context, Uri.parse(source.uri))
        }
    }

    override fun prepare() {
        val mp = player ?: return
        mp.prepareAsync()
    }

    override fun start() {
        val mp = player ?: return
        if (!prepared) return
        if (!mp.isPlaying) mp.start()
    }

    override fun pause() {
        val mp = player ?: return
        if (prepared && mp.isPlaying) mp.pause()
    }

    override fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        lastPositionMs = clamped
        val mp = player ?: return
        if (prepared) {
            mp.seekTo(clamped.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }
    }

    override fun setVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        runCatching { player?.setVolume(this.volume, this.volume) }
    }

    override fun attachSurface(ownerId: String, surface: Any?) {
        val surf = surface as? Surface
        activeSurface = surf
        activeSurfaceOwner = ownerId
        runCatching { player?.setSurface(surf) }
    }

    override fun detachSurface(ownerId: String) {
        if (activeSurfaceOwner != ownerId) return
        activeSurfaceOwner = null
        activeSurface = null
        runCatching { player?.setSurface(null) }
    }

    override fun release() {
        val mp = player
        player = null
        prepared = false
        activeSurfaceOwner = null
        activeSurface = null
        lastPositionMs = 0L
        lastDurationMs = 0L
        runCatching { mp?.stop() }
        runCatching { mp?.release() }
    }
}

/**
 * Persists the latest playback snapshot (authorized local document URI, network URL or demo
 * marker, progress, volume, dimming/ducking/aspect). Decoding is fail-closed via
 * [SavedPlaybackCodec].
 */
class SharedPreferencesPlaybackStore(context: Context) : PlaybackPositionStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): SavedPlaybackState? =
        SavedPlaybackCodec.decode(prefs.getString(KEY_CINEMA_MEDIA_SNAPSHOT, null))

    override fun save(snapshot: SavedPlaybackState) {
        val encoded = SavedPlaybackCodec.encode(snapshot) ?: return
        prefs.edit().putString(KEY_CINEMA_MEDIA_SNAPSHOT, encoded).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_CINEMA_MEDIA_SNAPSHOT).apply()
    }

    private companion object {
        const val PREFS_NAME = "spatial_workbench_prefs_v1"
        const val KEY_CINEMA_MEDIA_SNAPSHOT = "cinema_media_snapshot_v1"
    }
}
