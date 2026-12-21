package com.spatialworkbench.agentworkbench.media

import com.spatialworkbench.agentcore.json.JsonNumber
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import java.util.Locale

enum class MediaSourceKind {
    BUILTIN_DEMO,
    NETWORK_URL,
    LOCAL_DOCUMENT,
}

/**
 * Strictly typed media source. Built-in demo and network URLs are never reported as local
 * document selections; only an authorized `content://` document is [MediaSource.LocalDocument].
 */
sealed interface MediaSource {
    val kind: MediaSourceKind
    val location: String
    val displayName: String
    val isLocalDocument: Boolean
        get() = kind == MediaSourceKind.LOCAL_DOCUMENT

    data object BuiltInDemo : MediaSource {
        override val kind: MediaSourceKind = MediaSourceKind.BUILTIN_DEMO
        override val location: String = ""
        override val displayName: String = DEFAULT_DEMO_TITLE
    }

    data class NetworkUrl(val url: String) : MediaSource {
        override val kind: MediaSourceKind = MediaSourceKind.NETWORK_URL
        override val location: String get() = url
        override val displayName: String get() = url.takeLast(28)
    }

    data class LocalDocument(
        val uri: String,
        override val displayName: String,
        val mimeType: String? = null,
    ) : MediaSource {
        override val kind: MediaSourceKind = MediaSourceKind.LOCAL_DOCUMENT
        override val location: String get() = uri
    }

    companion object {
        const val DEFAULT_DEMO_TITLE: String = "Spatial Cinema Demo (H.264)"
    }
}

/**
 * Outcome of a system document-picker interaction. Cancellation and permission failure are
 * distinct from unsupported format so callers can fail closed without reading content.
 */
sealed interface LocalMediaPickResult {
    data class Authorized(
        val uri: String,
        val displayName: String,
        val mimeType: String? = null,
    ) : LocalMediaPickResult

    data object Cancelled : LocalMediaPickResult

    data class PermissionDenied(val detail: String) : LocalMediaPickResult

    data class UriUnreadable(val detail: String) : LocalMediaPickResult

    data class UnsupportedFormat(
        val mimeType: String?,
        val displayName: String?,
    ) : LocalMediaPickResult

    data class InvalidUri(val detail: String) : LocalMediaPickResult

    data class PickerUnavailable(val detail: String) : LocalMediaPickResult
}

enum class LocalMediaSelectionError {
    PERMISSION_DENIED,
    URI_UNREADABLE,
    UNSUPPORTED_FORMAT,
    INVALID_URI,
    PICKER_UNAVAILABLE,
    NETWORK_UNREACHABLE,
    HTTP_ERROR,
    TIMEOUT,
    EMPTY_SOURCE,
    UNKNOWN,
}

data class LocalMediaSelectionState(
    val inProgress: Boolean = false,
    val error: LocalMediaSelectionError? = null,
    val detail: String? = null,
) {
    val canRetry: Boolean get() = error != null
    val canExit: Boolean get() = error != null
}

enum class PlaybackStatus {
    IDLE,
    PREPARING,
    READY,
    PLAYING,
    PAUSED,
    ERROR,
}

data class CinemaMediaState(
    val playback: CinemaPlaybackState = CinemaPlaybackState(),
    val source: MediaSource = MediaSource.BuiltInDemo,
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val selection: LocalMediaSelectionState = LocalMediaSelectionState(),
    val errorMessage: String? = null,
    val activeSurfaceOwner: String? = null,
)

data class SavedPlaybackState(
    val source: MediaSource,
    val positionMs: Long,
    val durationMs: Long,
    val volume: Float,
    val isPlaying: Boolean,
    val theaterDimming: Boolean,
    val audioDuckingEnabled: Boolean,
    val aspectRatio: CinemaAspectRatio,
)

interface PlaybackBackend {
    val createdPlayerCount: Int
    val isPlaying: Boolean
    val currentPositionMs: Long
    val durationMs: Long
    val activeSurfaceOwner: String?
    val audioOutputCount: Int

    fun setSource(source: MediaSource)
    fun prepare()
    fun start()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setVolume(volume: Float)
    fun attachSurface(ownerId: String, surface: Any?)
    fun detachSurface(ownerId: String)
    fun release()
}

interface PlaybackPositionStore {
    fun load(): SavedPlaybackState?
    fun save(snapshot: SavedPlaybackState)
    fun clear()
}

object LocalMediaValidation {
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "3gp", "3g2", "avi", "ts", "m2ts",
        "mts", "flv", "wmv", "mpg", "mpeg", "ogv",
    )
    private val ALLOWED_NETWORK_SCHEMES = setOf("http", "https", "rtsp", "rtsps")

    fun isContentUri(uri: String?): Boolean {
        val trimmed = uri?.trim().orEmpty()
        return trimmed.startsWith("content://") && trimmed.length > "content://".length
    }

    /**
     * Only explicit network streaming schemes may reach MediaPlayer.setDataSource(String).
     * Local files, content URIs, script/data schemes and whitespace/control characters fail closed.
     */
    fun isAllowedNetworkUrl(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
        val separator = trimmed.indexOf("://")
        if (separator <= 0) return false
        val scheme = trimmed.substring(0, separator).lowercase(Locale.ROOT)
        if (scheme !in ALLOWED_NETWORK_SCHEMES) return false
        val remainder = trimmed.substring(separator + 3)
        val authority = remainder.substringBefore('/').substringBefore('?').substringBefore('#')
        return authority.isNotBlank()
    }

    fun isSupportedVideo(mimeType: String?, displayName: String?, uri: String?): Boolean {
        val normalizedMime = mimeType?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normalizedMime.startsWith("video/")) return true
        val genericMime = normalizedMime.isEmpty() ||
            normalizedMime == "application/octet-stream" ||
            normalizedMime == "application/mp4" ||
            normalizedMime == "application/x-matroska"
        if (!genericMime) return false
        val candidateName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: uri?.trim()?.substringAfterLast('/')?.substringAfterLast(':')
            ?: return false
        val extension = candidateName.substringAfterLast('.', missingDelimiterValue = "")
            .lowercase(Locale.ROOT)
        return extension in VIDEO_EXTENSIONS
    }

    fun validatePick(result: LocalMediaPickResult): LocalMediaValidationOutcome = when (result) {
        LocalMediaPickResult.Cancelled -> LocalMediaValidationOutcome.Cancelled
        is LocalMediaPickResult.PermissionDenied -> LocalMediaValidationOutcome.Rejected(
            LocalMediaSelectionError.PERMISSION_DENIED,
            result.detail.ifBlank { "Local media read permission denied" },
        )
        is LocalMediaPickResult.UriUnreadable -> LocalMediaValidationOutcome.Rejected(
            LocalMediaSelectionError.URI_UNREADABLE,
            result.detail.ifBlank { "Selected local document is unreadable" },
        )
        is LocalMediaPickResult.UnsupportedFormat -> LocalMediaValidationOutcome.Rejected(
            LocalMediaSelectionError.UNSUPPORTED_FORMAT,
            "Unsupported media format (${result.mimeType ?: "unknown"}, ${result.displayName ?: "unknown"})",
        )
        is LocalMediaPickResult.InvalidUri -> LocalMediaValidationOutcome.Rejected(
            LocalMediaSelectionError.INVALID_URI,
            result.detail.ifBlank { "Invalid local document URI" },
        )
        is LocalMediaPickResult.PickerUnavailable -> LocalMediaValidationOutcome.Rejected(
            LocalMediaSelectionError.PICKER_UNAVAILABLE,
            result.detail.ifBlank { "Local media picker unavailable" },
        )
        is LocalMediaPickResult.Authorized -> {
            val uri = result.uri.trim()
            val displayName = result.displayName.trim().ifBlank { "Local Video" }
            when {
                !isContentUri(uri) -> LocalMediaValidationOutcome.Rejected(
                    LocalMediaSelectionError.INVALID_URI,
                    "Local selection requires an authorized content:// document URI",
                )
                !isSupportedVideo(result.mimeType, displayName, uri) ->
                    LocalMediaValidationOutcome.Rejected(
                        LocalMediaSelectionError.UNSUPPORTED_FORMAT,
                        "Unsupported media format (${result.mimeType ?: "unknown"}, $displayName)",
                    )
                else -> LocalMediaValidationOutcome.Accepted(
                    MediaSource.LocalDocument(uri, displayName, result.mimeType),
                )
            }
        }
    }
}

sealed interface LocalMediaValidationOutcome {
    data class Accepted(val source: MediaSource.LocalDocument) : LocalMediaValidationOutcome
    data object Cancelled : LocalMediaValidationOutcome
    data class Rejected(
        val error: LocalMediaSelectionError,
        val detail: String,
    ) : LocalMediaValidationOutcome
}

object CinemaPlaybackMapping {
    fun sourceFromUrl(sourceUrl: String, activeTitle: String): MediaSource? {
        val trimmed = sourceUrl.trim()
        return when {
            trimmed.isEmpty() -> MediaSource.BuiltInDemo
            LocalMediaValidation.isContentUri(trimmed) -> MediaSource.LocalDocument(
                uri = trimmed,
                displayName = activeTitle.trim().ifBlank { "Local Video" },
            )
            LocalMediaValidation.isAllowedNetworkUrl(trimmed) -> MediaSource.NetworkUrl(trimmed)
            else -> null
        }
    }

    fun activeTitleFor(source: MediaSource): String = when (source) {
        MediaSource.BuiltInDemo -> MediaSource.DEFAULT_DEMO_TITLE
        is MediaSource.NetworkUrl -> source.url.takeLast(28)
        is MediaSource.LocalDocument -> source.displayName.ifBlank { "Local Video" }
    }

    fun savedFromPlayback(
        playback: CinemaPlaybackState,
        source: MediaSource,
    ): SavedPlaybackState = SavedPlaybackState(
        source = source,
        positionMs = playback.positionMs.coerceAtLeast(0L),
        durationMs = playback.durationMs.coerceAtLeast(0L),
        volume = playback.volume.coerceIn(0f, 1f),
        isPlaying = playback.isPlaying,
        theaterDimming = playback.theaterDimming,
        audioDuckingEnabled = playback.audioDuckingEnabled,
        aspectRatio = playback.aspectRatio,
    )

    fun savedFromPlayback(playback: CinemaPlaybackState): SavedPlaybackState? {
        val source = sourceFromUrl(playback.sourceUrl, playback.activeTitle) ?: return null
        return savedFromPlayback(playback, source)
    }

    fun playbackFromSaved(
        saved: SavedPlaybackState,
        isPlaying: Boolean = false,
    ): CinemaPlaybackState = CinemaPlaybackState(
        isPlaying = isPlaying,
        volume = saved.volume.coerceIn(0f, 1f),
        aspectRatio = saved.aspectRatio,
        theaterDimming = saved.theaterDimming,
        audioDuckingEnabled = saved.audioDuckingEnabled,
        positionMs = saved.positionMs.coerceAtLeast(0L),
        durationMs = saved.durationMs.coerceAtLeast(0L),
        sourceUrl = saved.source.location,
        activeTitle = activeTitleFor(saved.source),
    )
}

/**
 * Versioned JSON codec for the persisted playback snapshot. Uses the pure [MiniJson] AST so it
 * runs in JVM unit tests without Android's org.json stubs.
 */
object SavedPlaybackCodec {
    private const val VERSION = 1

    fun encode(saved: SavedPlaybackState): String? {
        val source = saved.source
        if (source is MediaSource.LocalDocument && !LocalMediaValidation.isContentUri(source.uri)) {
            return null
        }
        if (source is MediaSource.NetworkUrl && !LocalMediaValidation.isAllowedNetworkUrl(source.url)) {
            return null
        }
        val payload = jsonObject {
            put("version", VERSION)
            put("sourceKind", source.kind.name)
            put("sourceLocation", source.location)
            put("sourceDisplayName", source.displayName)
            put("sourceMimeType", (source as? MediaSource.LocalDocument)?.mimeType.orEmpty())
            put("positionMs", saved.positionMs.coerceAtLeast(0L))
            put("durationMs", saved.durationMs.coerceAtLeast(0L))
            put("volume", saved.volume.coerceIn(0f, 1f).toDouble())
            put("isPlaying", saved.isPlaying)
            put("theaterDimming", saved.theaterDimming)
            put("audioDuckingEnabled", saved.audioDuckingEnabled)
            put("aspectRatio", saved.aspectRatio.name)
        }
        return MiniJson.stringify(payload)
    }

    fun decode(raw: String?): SavedPlaybackState? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val obj = runCatching { MiniJson.parseObject(text) }.getOrNull() ?: return null
        if (obj.int("version") != VERSION) return null
        val sourceKind = obj.str("sourceKind") ?: return null
        val location = obj.str("sourceLocation") ?: return null
        val displayName = obj.str("sourceDisplayName").orEmpty()
        val mimeType = obj.str("sourceMimeType")?.takeIf { it.isNotBlank() }
        val source = when (sourceKind) {
            MediaSourceKind.BUILTIN_DEMO.name -> MediaSource.BuiltInDemo
            MediaSourceKind.NETWORK_URL.name -> {
                val trimmed = location.trim()
                if (!LocalMediaValidation.isAllowedNetworkUrl(trimmed)) return null
                MediaSource.NetworkUrl(trimmed)
            }
            MediaSourceKind.LOCAL_DOCUMENT.name -> {
                if (!LocalMediaValidation.isContentUri(location)) return null
                MediaSource.LocalDocument(location.trim(), displayName.ifBlank { "Local Video" }, mimeType)
            }
            else -> return null
        }
        val position = number(obj, "positionMs") ?: return null
        val duration = number(obj, "durationMs") ?: return null
        val volume = number(obj, "volume") ?: return null
        val isPlaying = obj.bool("isPlaying") ?: return null
        val theaterDimming = obj.bool("theaterDimming") ?: return null
        val audioDucking = obj.bool("audioDuckingEnabled") ?: return null
        val aspectName = obj.str("aspectRatio") ?: return null
        val aspectRatio = CinemaAspectRatio.entries.firstOrNull { it.name == aspectName } ?: return null
        if (!position.isFinite() || !duration.isFinite() || !volume.isFinite()) return null
        return SavedPlaybackState(
            source = source,
            positionMs = position.toLong().coerceAtLeast(0L),
            durationMs = duration.toLong().coerceAtLeast(0L),
            volume = volume.toFloat().coerceIn(0f, 1f),
            isPlaying = isPlaying,
            theaterDimming = theaterDimming,
            audioDuckingEnabled = audioDucking,
            aspectRatio = aspectRatio,
        )
    }

    private fun number(obj: JsonObject, key: String): Double? =
        (obj[key] as? JsonNumber)?.value
}
