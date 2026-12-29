package com.spatialworkbench.agentworkbench.workspace

import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import java.util.Locale

const val SPACE_LAYOUT_SCHEMA = "space-layout/v1"
const val SPACE_SNAPSHOT_SCHEMA = "space-snapshot/v1"

/**
 * KR1.5 SPACE-01/03/04 pure state contract: window/business-object binding, clamped layout
 * geometry, primary/secondary assignment, wing association, close/restore history, persistence
 * codecs, leave snapshots, tri-state re-entry, and scene/tab state preservation.
 *
 * This file is platform-agnostic and deterministic so it can be exercised by JVM unit tests
 * without PICO Spatial SDK containers. Compose/OS wiring consumes these models; it does not
 * replace them.
 */
enum class SpatialObjectKind {
    AGENT_SESSION,
    MEDIA_ASSET,
    DASHBOARD,
    DOCUMENT,
    STREAM_TARGET,
    TOOL_SURFACE,
}

/**
 * Stable business-object identity. Identity intentionally excludes display titles and list
 * positions: the same title under two sources or ids is never conflated, and reordering a
 * backing list cannot remap a window to a different object.
 */
data class SpatialObjectId(
    val kind: SpatialObjectKind,
    val source: String,
    val id: String,
) {
    val isValid: Boolean
        get() = source.isNotBlank() && id.isNotBlank()

    val stableKey: String
        get() = "${kind.name}|${encodeSpaceField(source)}|${encodeSpaceField(id)}"

    /**
     * Where the object's live content comes from. Remote-backed objects need a live connection
     * for content and control; offline they may only keep their saved position. Local objects
     * stay usable while offline.
     */
    val residency: SpaceObjectResidency
        get() = when (kind) {
            SpatialObjectKind.STREAM_TARGET,
            SpatialObjectKind.DASHBOARD,
            SpatialObjectKind.AGENT_SESSION,
            -> SpaceObjectResidency.REMOTE

            // Media is remote only for a real network URL and local only for a complete local
            // URI. A malformed id (`content://`, `file://`, `not-a-uri`) fails closed: it is
            // never reported as usable local media. An instance-bound id is classified by the
            // business id it carries.
            SpatialObjectKind.MEDIA_ASSET -> when {
                isNetworkMediaUrl(mediaId) -> SpaceObjectResidency.REMOTE
                isUsableLocalMediaUri(mediaId) -> SpaceObjectResidency.LOCAL
                else -> SpaceObjectResidency.REMOTE
            }

            SpatialObjectKind.DOCUMENT,
            SpatialObjectKind.TOOL_SURFACE,
            -> SpaceObjectResidency.LOCAL
        }

    /** Business id of this object: the embedded base id for an instance-bound object id. */
    private val mediaId: String
        get() = SpaceWorkspaceBridge.baseObjectId(this).id

    /** `false` for a media identity that is neither a real network URL nor a valid local URI. */
    val isUsableMedia: Boolean
        get() = kind != SpatialObjectKind.MEDIA_ASSET ||
            isNetworkMediaUrl(mediaId) ||
            isUsableLocalMediaUri(mediaId)
}

/** Network media schemes, aligned with the app's `CinemaPlaybackMapping.sourceFromUrl`. */
private val NETWORK_MEDIA_SCHEMES = setOf("http", "https", "rtsp", "rtsps")

/** `true` only for a real network media URL: allowed scheme, clean characters, real authority. */
internal fun isNetworkMediaUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
    val separator = trimmed.indexOf("://")
    if (separator <= 0) return false
    val scheme = trimmed.substring(0, separator).lowercase(Locale.US)
    if (scheme !in NETWORK_MEDIA_SCHEMES) return false
    val authority = trimmed.substring(separator + 3)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
    return authority.isNotBlank()
}

/**
 * `true` only for a complete `content://<authority>/<path>` or `file:///<path>` media URI whose
 * path is absolute, non-empty and traversal-free. Query and fragment are stripped first; a
 * backslash, an empty segment (`//`, trailing `/`) and a `.`/`..` segment all fail closed, so a
 * traversal URI is never reported as usable local media.
 */
internal fun isUsableLocalMediaUri(uri: String): Boolean {
    val trimmed = uri.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
    return when {
        trimmed.startsWith("content://", ignoreCase = true) -> {
            val remainder = trimmed.substring("content://".length)
            if (!remainder.contains('/')) return false
            val authority = remainder.substringBefore('/')
            if (!isSafeLocalMediaAuthority(authority)) return false
            isSafeLocalMediaPath(remainder.substringAfter('/'))
        }

        trimmed.startsWith("file:///", ignoreCase = true) ->
            isSafeLocalMediaPath(trimmed.substring("file:///".length))

        else -> false
    }
}

/**
 * `content://` authority: non-blank, free of raw separators, every `%` escape well formed, and
 * the decoded form free of a smuggled `/`, `\`, `..` or of any unsafe code point. A normal
 * authority (`media`, `com.android.providers.media.documents`) stays usable; a malformed or
 * smuggled one fails closed to REMOTE.
 */
private fun isSafeLocalMediaAuthority(authority: String): Boolean {
    if (authority.isBlank()) return false
    if (authority.any { it == '\\' || it == '?' || it == '#' }) return false
    if (hasUnsafeCodePoint(authority, structural = false)) return false
    val decoded = decodePercentUtf8(authority) ?: return false
    if (decoded.isBlank()) return false
    if (decoded.contains('/') || decoded.contains('\\') || decoded.contains("..")) return false
    return !hasUnsafeCodePoint(decoded, structural = false)
}

/**
 * Path part (query/fragment stripped) with no backslash, no empty segment and no `.`/`..`, both
 * in the raw form and after a strict percent-decode of every segment.
 */
private fun isSafeLocalMediaPath(rawPath: String): Boolean {
    val path = rawPath.substringBefore('?').substringBefore('#')
    if (path.isEmpty() || path.contains('\\')) return false
    val segments = path.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
    return segments.all { isSafeLocalMediaSegment(it) }
}

/**
 * One path segment. Every `%` must be followed by exactly two ASCII hex digits, the decoded byte
 * sequence must be valid UTF-8, and neither the raw nor the decoded form may contain an unsafe
 * code point. A segment that decodes to `/` or `\` smuggled a separator, so it fails closed.
 */
private fun isSafeLocalMediaSegment(segment: String): Boolean {
    if (hasUnsafeCodePoint(segment, structural = false)) return false
    val decoded = decodePercentUtf8(segment) ?: return false
    if (decoded.isEmpty() || decoded == "." || decoded == "..") return false
    if (decoded.contains('/') || decoded.contains('\\')) return false
    return !hasUnsafeCodePoint(decoded, structural = false)
}

/** Strict `%XX` + UTF-8 decode; `null` for a truncated escape, a non-hex escape or invalid UTF-8. */
private fun decodePercentUtf8(segment: String): String? {
    if (!segment.contains('%')) return segment
    val bytes = java.io.ByteArrayOutputStream(segment.length)
    var index = 0
    while (index < segment.length) {
        val ch = segment[index]
        if (ch != '%') {
            val encoded = ch.toString().toByteArray(Charsets.UTF_8)
            bytes.write(encoded, 0, encoded.size)
            index += 1
            continue
        }
        if (index + 2 >= segment.length) return null
        val high = hexDigitValue(segment[index + 1]) ?: return null
        val low = hexDigitValue(segment[index + 2]) ?: return null
        bytes.write((high shl 4) or low)
        index += 3
    }
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
    return try {
        decoder.decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString()
    } catch (error: java.nio.charset.CharacterCodingException) {
        null
    }
}

private fun hexDigitValue(ch: Char): Int? = when (ch) {
    in '0'..'9' -> ch - '0'
    in 'a'..'f' -> ch - 'a' + 10
    in 'A'..'F' -> ch - 'A' + 10
    else -> null
}

/** Reachability class used by the offline restore contract. */
enum class SpaceObjectResidency {
    LOCAL,
    REMOTE,
}

data class SpaceLayoutBounds(
    val width: Int = 1920,
    val height: Int = 1080,
    val minWindowWidth: Int = 320,
    val minWindowHeight: Int = 240,
) {
    val isValid: Boolean
        get() = width > 0 && height > 0 &&
            minWindowWidth > 0 && minWindowHeight > 0 &&
            minWindowWidth <= width && minWindowHeight <= height

    companion object {
        fun safe(bounds: SpaceLayoutBounds?): SpaceLayoutBounds =
            if (bounds != null && bounds.isValid) bounds else SpaceLayoutBounds()
    }
}

data class WindowRect(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    fun clamped(bounds: SpaceLayoutBounds): WindowRect {
        val safe = SpaceLayoutBounds.safe(bounds)
        val minWidth = safe.minWindowWidth.coerceAtMost(safe.width)
        val minHeight = safe.minWindowHeight.coerceAtMost(safe.height)
        val clampedWidth = width.coerceIn(minWidth, safe.width)
        val clampedHeight = height.coerceIn(minHeight, safe.height)
        val maxX = (safe.width - clampedWidth).coerceAtLeast(0)
        val maxY = (safe.height - clampedHeight).coerceAtLeast(0)
        return WindowRect(
            x = x.coerceIn(0, maxX),
            y = y.coerceIn(0, maxY),
            width = clampedWidth,
            height = clampedHeight,
        )
    }
}

data class BoundWindow(
    val containerId: String,
    val objectId: SpatialObjectId,
    val rect: WindowRect,
) {
    val isValid: Boolean
        get() = containerId.isNotBlank() && objectId.isValid
}

data class WingPanelState(
    val side: WingSlotSide,
    val module: WingSlotModule,
    val objectId: SpatialObjectId? = null,
    val open: Boolean = true,
) {
    val isValid: Boolean
        get() = objectId == null || objectId.isValid
}

data class ClosedWindowRecord(
    val containerId: String,
    val objectId: SpatialObjectId,
    val rect: WindowRect,
    val wasSecondary: Boolean,
) {
    val isValid: Boolean
        get() = containerId.isNotBlank() && objectId.isValid
}

enum class SpaceWindowRole {
    PRIMARY,
    SECONDARY,
    AUXILIARY,
}

enum class SpaceLayoutRejection {
    INVALID_BOUNDS,
    INVALID_CONTAINER,
    INVALID_OBJECT,
    UNKNOWN_WINDOW,
    OBJECT_ALREADY_BOUND,
    TARGET_IS_PRIMARY,
    PRIMARY_NOT_CLOSABLE,
    WINDOW_ALREADY_CLOSED,
    NO_CLOSED_WINDOW,
    NO_SECONDARY_WINDOW,
}

/**
 * Refined instance/structure rejection detail. It never widens [SpaceLayoutRejection], whose
 * public value set stays source- and binary-compatible; it only explains the compatible code.
 */
enum class SpaceLayoutRejectionDetail {
    INVALID_STRUCTURE,
    SAME_WINDOW_INSTANCE,
    INSTANCE_OBJECT_MISMATCH,
    INSTANCE_IDENTITY_MISMATCH,
}

sealed interface SpaceLayoutMutation {
    val layout: SpaceLayout

    data class Applied(
        override val layout: SpaceLayout,
        val restoredContainerId: String? = null,
    ) : SpaceLayoutMutation

    /**
     * Rejection stays source- and binary-compatible with the v1 baseline: the two-argument
     * constructor and `copy` keep exactly `(SpaceLayoutRejection, SpaceLayout)` and the refined
     * [detail] rides on a read-only property plus a three-argument constructor, so both source
     * callers and precompiled v1 bytecode keep working. `equals`/`hashCode`/`toString` take
     * [detail] into account, so two rejections that differ only by detail never collapse into one.
     */
    class Rejected(
        val reason: SpaceLayoutRejection,
        override val layout: SpaceLayout,
        val detail: SpaceLayoutRejectionDetail?,
    ) : SpaceLayoutMutation {
        constructor(reason: SpaceLayoutRejection, layout: SpaceLayout) : this(reason, layout, null)

        operator fun component1(): SpaceLayoutRejection = reason

        operator fun component2(): SpaceLayout = layout

        /** Baseline two-argument copy; the refined [detail] is preserved. */
        fun copy(
            reason: SpaceLayoutRejection = this.reason,
            layout: SpaceLayout = this.layout,
        ): Rejected = Rejected(reason, layout, this.detail)

        fun copyWithDetail(
            reason: SpaceLayoutRejection = this.reason,
            layout: SpaceLayout = this.layout,
            detail: SpaceLayoutRejectionDetail? = this.detail,
        ): Rejected = Rejected(reason, layout, detail)

        override fun equals(other: Any?): Boolean =
            this === other ||
                (other is Rejected && reason == other.reason && layout == other.layout && detail == other.detail)

        override fun hashCode(): Int =
            (reason.hashCode() * 31 + layout.hashCode()) * 31 + (detail?.hashCode() ?: 0)

        override fun toString(): String = "Rejected(reason=$reason, layout=$layout, detail=$detail)"
    }
}

data class SpaceLayout(
    val bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    val windows: List<BoundWindow> = emptyList(),
    val primaryContainerId: String? = null,
    val secondaryContainerId: String? = null,
    val wings: List<WingPanelState> = defaultWings(),
    val closedWindows: List<ClosedWindowRecord> = emptyList(),
) {
    fun window(containerId: String): BoundWindow? = windows.firstOrNull { it.containerId == containerId }

    fun wing(side: WingSlotSide): WingPanelState =
        wings.firstOrNull { it.side == side } ?: defaultWing(side)

    fun roleOf(containerId: String): SpaceWindowRole? = when {
        containerId == primaryContainerId -> SpaceWindowRole.PRIMARY
        containerId == secondaryContainerId -> SpaceWindowRole.SECONDARY
        windows.any { it.containerId == containerId } -> SpaceWindowRole.AUXILIARY
        else -> null
    }

    val isValidStructure: Boolean
        get() {
            if (!bounds.isValid) return false
            if (windows.any { !it.isValid }) return false
            if (windows.map { it.containerId }.toSet().size != windows.size) return false
            if (windows.map { it.objectId.stableKey }.toSet().size != windows.size) return false
            if (wings.size != WingSlotSide.entries.size) return false
            if (wings.map { it.side }.toSet() != WingSlotSide.entries.toSet()) return false
            if (wings.any { !it.isValid }) return false
            if (closedWindows.any { !it.isValid }) return false
            if (closedWindows.map { it.containerId }.toSet().size != closedWindows.size) return false
            val openIds = windows.map { it.containerId }.toSet()
            val openObjectKeys = windows.map { it.objectId.stableKey }.toSet()
            if (closedWindows.any { it.containerId in openIds }) return false
            if (closedWindows.any { it.objectId.stableKey in openObjectKeys }) return false
            if (windows.isEmpty()) {
                if (primaryContainerId != null || secondaryContainerId != null) return false
            } else {
                if (primaryContainerId == null || primaryContainerId !in openIds) return false
            }
            if (secondaryContainerId != null && secondaryContainerId !in openIds) return false
            if (primaryContainerId != null && primaryContainerId == secondaryContainerId) return false
            return true
        }

    companion object {
        fun safeDefault(bounds: SpaceLayoutBounds = SpaceLayoutBounds()): SpaceLayout =
            SpaceLayout(bounds = SpaceLayoutBounds.safe(bounds))

        fun initial(
            primaryObjectId: SpatialObjectId,
            bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
            containerId: String = WorkspaceContainerId.MAIN_PLANAR,
        ): SpaceLayout {
            require(primaryObjectId.isValid) { "primaryObjectId must have non-blank source and id" }
            require(containerId.isNotBlank()) { "containerId must not be blank" }
            val safeBounds = SpaceLayoutBounds.safe(bounds)
            val rect = WindowRect(48, 48, safeBounds.width - 96, safeBounds.height - 96).clamped(safeBounds)
            return SpaceLayout(
                bounds = safeBounds,
                windows = listOf(BoundWindow(containerId, primaryObjectId, rect)),
                primaryContainerId = containerId,
                secondaryContainerId = null,
                wings = defaultWings(),
                closedWindows = emptyList(),
            )
        }
    }
}

private fun defaultWing(side: WingSlotSide): WingPanelState = when (side) {
    WingSlotSide.LEFT -> WingPanelState(WingSlotSide.LEFT, WingSlotModule.AGENT_QUEUE, null, open = true)
    WingSlotSide.RIGHT -> WingPanelState(WingSlotSide.RIGHT, WingSlotModule.ENVIRONMENT_CONTROLS, null, open = true)
}

private fun defaultWings(): List<WingPanelState> =
    WingSlotSide.entries.map { defaultWing(it) }

private fun defaultWindowRect(bounds: SpaceLayoutBounds): WindowRect =
    WindowRect(64, 64, scaled(bounds.width, 3, 5), scaled(bounds.height, 3, 5)).clamped(bounds)

/** Overflow-safe integer proportion (`dividend * num / den`) for extreme bounds. */
private fun scaled(dividend: Int, num: Int, den: Int): Int =
    ((dividend.toLong() * num.toLong()) / den.toLong()).coerceIn(0L, dividend.toLong()).toInt()

/** Saturating addition for timestamps and generations: never wraps below zero. */
private fun saturatingAdd(value: Long, other: Long): Long =
    if (value > Long.MAX_VALUE - other) Long.MAX_VALUE else value + other

/** Invisible fillers that are neither whitespace, control nor format characters. */
private val INVISIBLE_FILLER_CODE_POINTS = intArrayOf(0x3164, 0x2800, 0x115F, 0x1160, 0xFFA0)

/**
 * Code-point class that may never appear in a media path segment or a structural identity: a lone
 * surrogate, a control/format/unassigned/private-use character, a combining or enclosing mark, or
 * an invisible filler. Whitespace is *not* included here because a percent-encoded space
 * (`a%20b.mp4`) is a legal path character.
 */
private fun isUnsafeCodePoint(codePoint: Int): Boolean {
    if (codePoint in 0xD800..0xDFFF) return true
    if (codePoint <= 0x1F || codePoint == 0x7F || codePoint == 0x85) return true
    if (codePoint in INVISIBLE_FILLER_CODE_POINTS) return true
    return when (Character.getType(codePoint)) {
        Character.CONTROL.toInt(),
        Character.FORMAT.toInt(),
        Character.UNASSIGNED.toInt(),
        Character.PRIVATE_USE.toInt(),
        Character.NON_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
        -> true

        else -> false
    }
}

/** Structural identity additionally rejects every whitespace character. */
private fun isUnsafeStructuralCodePoint(codePoint: Int): Boolean =
    isUnsafeCodePoint(codePoint) || Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)

private fun hasUnsafeCodePoint(value: String, structural: Boolean): Boolean {
    var index = 0
    while (index < value.length) {
        val codePoint = value.codePointAt(index)
        val unsafe = if (structural) isUnsafeStructuralCodePoint(codePoint) else isUnsafeCodePoint(codePoint)
        if (unsafe) return true
        index += Character.charCount(codePoint)
    }
    return false
}

/**
 * Structural container/instance id: non-blank and free of every unsafe code point (whitespace,
 * control, format, mark, unassigned, private-use, invisible filler, lone surrogate). Such a
 * character is invisible or confusable in a log or a UI, so it can never be part of an identity
 * that must stay comparable.
 */
private fun isValidStructuralId(value: String): Boolean =
    value.isNotEmpty() && !hasUnsafeCodePoint(value, structural = true)

/**
 * Canonical non-negative decimal: ASCII digits only, no sign, no non-ASCII digit and no leading
 * zero. Anything else — `+11`, `-1`, `０`, `007` — is rejected instead of silently accepted.
 */
private fun parseCanonicalDecimal(value: String): Long? {
    if (value.isEmpty() || value.any { it < '0' || it > '9' }) return null
    if (value.length > 1 && value[0] == '0') return null
    return value.toLongOrNull()
}

/**
 * A window may only keep an object that belongs to its own instance: an instance-bound id must
 * carry exactly this container's instance, a bare business id is only ever the legacy binding of
 * an untagged base container, and an id that claims the reserved instance namespace without
 * decoding is malformed. Anything else is a cross-instance binding and must not be kept.
 */
private fun objectBindingMatchesContainer(containerId: String, objectId: SpatialObjectId): Boolean {
    val carried = SpaceWorkspaceBridge.instanceOf(objectId)
    return when {
        carried != null -> carried.containerId == containerId
        // A canonical `sw-raw/v1` escape is a plain business id in disguise: it belongs to an
        // untagged base container exactly like a bare id.
        SpaceWorkspaceBridge.isEscapedRawBusinessId(objectId) ->
            !containerId.contains(SpaceWorkspaceBridge.INSTANCE_TAG_SEPARATOR)
        SpaceWorkspaceBridge.claimsInstanceNamespace(objectId) -> false
        else -> !containerId.contains(SpaceWorkspaceBridge.INSTANCE_TAG_SEPARATOR)
    }
}

/**
 * `false` for an object id that claims a reserved namespace without decoding to a complete,
 * canonical encoding with a non-blank base. Every entry point (typed/string reopen, sanitize
 * windows/wings/closed records, scene switch and offline checkpoints) rejects such an id.
 */
internal fun isWellFormedObjectId(objectId: SpatialObjectId): Boolean =
    !SpaceWorkspaceBridge.claimsInstanceNamespace(objectId) ||
        SpaceWorkspaceBridge.instanceOf(objectId) != null ||
        SpaceWorkspaceBridge.isEscapedRawBusinessId(objectId)

/**
 * `true` for an id that starts with a reserved prefix but carries no field separator
 * (`sw-inst/v1`, `sw-raw/v1x`): a truncated namespace claim that is neither a complete encoding
 * nor an ordinary business id, so it can never be bound to a container.
 */
private fun claimsTruncatedReservedNamespace(objectId: SpatialObjectId): Boolean {
    val id = objectId.id
    return (id.startsWith(SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX) ||
        id.startsWith(SpaceWorkspaceBridge.RAW_OBJECT_ID_PREFIX)) &&
        !SpaceWorkspaceBridge.claimsReservedNamespaceString(id)
}

/**
 * Container structure plus instance ownership, shared by every path that keeps or restores a
 * window binding ([SpaceLayoutOps.sanitizeForObjects] and [SpaceLayoutOps.restoreLastClosedWindow]).
 * The container must be a legal structural id that parses into an instance, the object must be a
 * well-formed id without a truncated reserved-namespace claim, and the object must belong to this
 * very container's instance: a colon-less unsafe legacy container, a bare object on a tagged
 * container and a cross-instance binding all fail closed.
 */
private fun isOwnInstanceBinding(containerId: String, objectId: SpatialObjectId): Boolean =
    isValidStructuralId(containerId) &&
        SpaceWindowInstanceId.parse(containerId) != null &&
        isWellFormedObjectId(objectId) &&
        !claimsTruncatedReservedNamespace(objectId) &&
        objectBindingMatchesContainer(containerId, objectId)

object SpaceLayoutOps {
    fun moveWindow(layout: SpaceLayout, containerId: String, x: Int, y: Int): SpaceLayoutMutation {
        val existing = layout.window(containerId)
            ?: return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        val clamped = existing.rect.copy(x = x, y = y).clamped(layout.bounds)
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = layout.windows.map {
                    if (it.containerId == containerId) it.copy(rect = clamped) else it
                },
            ),
        )
    }

    fun resizeWindow(layout: SpaceLayout, containerId: String, width: Int, height: Int): SpaceLayoutMutation {
        val existing = layout.window(containerId)
            ?: return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        val clamped = existing.rect.copy(width = width, height = height).clamped(layout.bounds)
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = layout.windows.map {
                    if (it.containerId == containerId) it.copy(rect = clamped) else it
                },
            ),
        )
    }

    fun bindWindow(
        layout: SpaceLayout,
        containerId: String,
        objectId: SpatialObjectId,
        rect: WindowRect? = null,
    ): SpaceLayoutMutation {
        if (!layout.bounds.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_BOUNDS, layout)
        }
        if (containerId.isBlank()) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_CONTAINER, layout)
        }
        if (!objectId.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, layout)
        }
        val existing = layout.window(containerId)
        val objectBoundElsewhere = layout.windows.any {
            it.containerId != containerId && it.objectId.stableKey == objectId.stableKey
        }
        if (objectBoundElsewhere) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.OBJECT_ALREADY_BOUND, layout)
        }
        val clampedRect = (rect ?: existing?.rect ?: defaultWindowRect(layout.bounds)).clamped(layout.bounds)
        val updatedWindow = BoundWindow(containerId, objectId, clampedRect)
        val updatedWindows = if (existing == null) {
            layout.windows + updatedWindow
        } else {
            layout.windows.map { if (it.containerId == containerId) updatedWindow else it }
        }
        val primary = layout.primaryContainerId ?: containerId
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = updatedWindows,
                primaryContainerId = primary,
                closedWindows = layout.closedWindows.filterNot { it.containerId == containerId },
            ),
        )
    }

    /**
     * Exchanges the geometry of two distinct open window instances (dual-instance swap /
     * rearrange). Object bindings and primary/secondary roles are untouched: content follows
     * the original object, never the position it was swapped into.
     */
    fun swapWindowRects(
        layout: SpaceLayout,
        firstContainerId: String,
        secondContainerId: String,
    ): SpaceLayoutMutation {
        if (!layout.isValidStructure) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_CONTAINER,
                layout,
                SpaceLayoutRejectionDetail.INVALID_STRUCTURE,
            )
        }
        if (!isValidStructuralId(firstContainerId) || !isValidStructuralId(secondContainerId)) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_CONTAINER, layout)
        }
        if (firstContainerId == secondContainerId) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_CONTAINER,
                layout,
                SpaceLayoutRejectionDetail.SAME_WINDOW_INSTANCE,
            )
        }
        val first = layout.window(firstContainerId)
            ?: return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        val second = layout.window(secondContainerId)
            ?: return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        val firstRect = first.rect.clamped(layout.bounds)
        val secondRect = second.rect.clamped(layout.bounds)
        val updated = layout.copy(
            windows = layout.windows.map { window ->
                when (window.containerId) {
                    firstContainerId -> window.copy(rect = secondRect)
                    secondContainerId -> window.copy(rect = firstRect)
                    else -> window
                }
            },
        )
        return appliedIfValid(updated, layout)
    }

    private fun appliedIfValid(updated: SpaceLayout, previous: SpaceLayout): SpaceLayoutMutation =
        if (updated.isValidStructure) {
            SpaceLayoutMutation.Applied(updated)
        } else {
            SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_CONTAINER,
                previous,
                SpaceLayoutRejectionDetail.INVALID_STRUCTURE,
            )
        }

    /**
     * Instance-aware reopen: the five-part instance identity (device, screen, base container,
     * tag, generation) carried by [objectId] (see [SpaceWorkspaceBridge.instanceObjectId]) must
     * match [instance] exactly. An instance that moved to another device/screen or advanced a
     * generation while still carrying the old object, and an old-generation identity paired
     * with a new-generation object, are rejected before anything is applied: the closed history
     * and every open window stay untouched.
     */
    fun reopenWindow(
        layout: SpaceLayout,
        instance: SpaceWindowInstanceId,
        objectId: SpatialObjectId,
        rect: WindowRect? = null,
    ): SpaceLayoutMutation {
        if (!instance.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_CONTAINER, layout)
        }
        if (!objectId.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, layout)
        }
        val carried = SpaceWorkspaceBridge.instanceOf(objectId)
        // A bare business id carries no instance identity at all: it belongs to the base
        // instance on the default device/screen in generation 0 and to nothing else. An id that
        // claims the reserved instance namespace without decoding is malformed, never bare.
        val identityMatches = when {
            carried != null -> carried.sameInstance(instance)
            SpaceWorkspaceBridge.isEscapedRawBusinessId(objectId) -> SpaceWorkspaceBridge.isBaseInstance(instance)
            SpaceWorkspaceBridge.claimsInstanceNamespace(objectId) -> false
            else -> SpaceWorkspaceBridge.isBaseInstance(instance)
        }
        if (!identityMatches) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_OBJECT,
                layout,
                SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
            )
        }
        return reopenWindow(layout, instance.containerId, objectId, rect)
    }

    /**
     * Idempotent reopen of one window instance. Reopening an already open instance with the same
     * business object never adds a second window; a different object for the same instance, an
     * object already bound to another instance, or an object still held by the closed record of
     * another instance is rejected instead of being cross-bound. A reopened window never
     * becomes both primary and secondary.
     */
    fun reopenWindow(
        layout: SpaceLayout,
        containerId: String,
        objectId: SpatialObjectId,
        rect: WindowRect? = null,
    ): SpaceLayoutMutation {
        if (!layout.isValidStructure) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_CONTAINER,
                layout,
                SpaceLayoutRejectionDetail.INVALID_STRUCTURE,
            )
        }
        if (!isValidStructuralId(containerId) || SpaceWindowInstanceId.parse(containerId) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_CONTAINER, layout)
        }
        if (!objectId.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, layout)
        }
        // A reserved-namespace id must decode to this very container's instance (or be a canonical
        // raw escape of an untagged base container). A malformed encoding or an id belonging to
        // another instance is never rebound here.
        if (!isWellFormedObjectId(objectId) ||
            (SpaceWorkspaceBridge.claimsInstanceNamespace(objectId) &&
                !objectBindingMatchesContainer(containerId, objectId))
        ) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_OBJECT,
                layout,
                SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
            )
        }
        val existing = layout.window(containerId)
        if (existing != null) {
            if (existing.objectId.stableKey != objectId.stableKey) {
                return SpaceLayoutMutation.Rejected(
                    SpaceLayoutRejection.INVALID_OBJECT,
                    layout,
                    SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
                )
            }
            val clamped = (rect ?: existing.rect).clamped(layout.bounds)
            return SpaceLayoutMutation.Applied(
                layout.copy(
                    windows = layout.windows.map {
                        if (it.containerId == containerId) it.copy(rect = clamped) else it
                    },
                ),
                restoredContainerId = containerId,
            )
        }
        if (layout.windows.any { it.objectId.stableKey == objectId.stableKey }) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.OBJECT_ALREADY_BOUND, layout)
        }
        if (layout.closedWindows.any { it.containerId != containerId && it.objectId.stableKey == objectId.stableKey }) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.OBJECT_ALREADY_BOUND,
                layout,
                SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
            )
        }
        val record = layout.closedWindows.firstOrNull { it.containerId == containerId }
        if (record != null && record.objectId.stableKey != objectId.stableKey) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_OBJECT,
                layout,
                SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
            )
        }
        val reopened = BoundWindow(
            containerId = containerId,
            objectId = objectId,
            rect = (rect ?: record?.rect ?: defaultWindowRect(layout.bounds)).clamped(layout.bounds),
        )
        val primary = layout.primaryContainerId ?: containerId
        val secondary = if (record?.wasSecondary == true && layout.secondaryContainerId == null && containerId != primary) {
            containerId
        } else {
            layout.secondaryContainerId
        }
        val updated = layout.copy(
            windows = layout.windows + reopened,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            closedWindows = layout.closedWindows.filterNot { it.containerId == containerId },
        )
        return if (updated.isValidStructure) {
            SpaceLayoutMutation.Applied(updated, restoredContainerId = containerId)
        } else {
            SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.INVALID_CONTAINER,
                layout,
                SpaceLayoutRejectionDetail.INVALID_STRUCTURE,
            )
        }
    }

    fun assignPrimary(layout: SpaceLayout, containerId: String): SpaceLayoutMutation {
        if (layout.window(containerId) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
        if (layout.primaryContainerId == containerId) {
            return SpaceLayoutMutation.Applied(layout)
        }
        val previousPrimary = layout.primaryContainerId
        val nextSecondary = when {
            previousPrimary != null && previousPrimary != containerId -> previousPrimary
            layout.secondaryContainerId != containerId -> layout.secondaryContainerId
            else -> null
        }
        return SpaceLayoutMutation.Applied(
            layout.copy(
                primaryContainerId = containerId,
                secondaryContainerId = nextSecondary,
            ),
        )
    }

    fun assignSecondary(layout: SpaceLayout, containerId: String): SpaceLayoutMutation {
        if (layout.window(containerId) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
        if (layout.primaryContainerId == containerId) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.TARGET_IS_PRIMARY, layout)
        }
        if (layout.secondaryContainerId == containerId) {
            return SpaceLayoutMutation.Applied(layout)
        }
        return SpaceLayoutMutation.Applied(layout.copy(secondaryContainerId = containerId))
    }

    fun swapPrimarySecondary(layout: SpaceLayout): SpaceLayoutMutation {
        val primary = layout.primaryContainerId
        val secondary = layout.secondaryContainerId
        if (primary == null || secondary == null || primary == secondary) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.NO_SECONDARY_WINDOW, layout)
        }
        if (layout.window(primary) == null || layout.window(secondary) == null) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
        return SpaceLayoutMutation.Applied(
            layout.copy(
                primaryContainerId = secondary,
                secondaryContainerId = primary,
            ),
        )
    }

    fun configureWing(
        layout: SpaceLayout,
        side: WingSlotSide,
        module: WingSlotModule,
        objectId: SpatialObjectId? = null,
    ): SpaceLayoutMutation {
        if (objectId != null && !objectId.isValid) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, layout)
        }
        val existing = layout.wing(side)
        val updated = existing.copy(module = module, objectId = objectId)
        val nextWings = WingSlotSide.entries.map { currentSide ->
            if (currentSide == side) updated else layout.wing(currentSide)
        }
        return SpaceLayoutMutation.Applied(layout.copy(wings = nextWings))
    }

    fun setWingOpen(layout: SpaceLayout, side: WingSlotSide, open: Boolean): SpaceLayoutMutation {
        val existing = layout.wing(side)
        val nextWings = WingSlotSide.entries.map { currentSide ->
            if (currentSide == side) existing.copy(open = open) else layout.wing(currentSide)
        }
        return SpaceLayoutMutation.Applied(layout.copy(wings = nextWings))
    }

    fun closeWindow(layout: SpaceLayout, containerId: String): SpaceLayoutMutation {
        val existing = layout.window(containerId)
            ?: return if (layout.closedWindows.any { it.containerId == containerId }) {
                SpaceLayoutMutation.Rejected(SpaceLayoutRejection.WINDOW_ALREADY_CLOSED, layout)
            } else {
                SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
            }
        if (containerId == layout.primaryContainerId) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.PRIMARY_NOT_CLOSABLE, layout)
        }
        val wasSecondary = layout.secondaryContainerId == containerId
        val record = ClosedWindowRecord(containerId, existing.objectId, existing.rect, wasSecondary)
        return SpaceLayoutMutation.Applied(
            layout.copy(
                windows = layout.windows.filterNot { it.containerId == containerId },
                secondaryContainerId = if (wasSecondary) null else layout.secondaryContainerId,
                closedWindows = layout.closedWindows.filterNot { it.containerId == containerId } + record,
            ),
        )
    }

    /**
     * Restores the most recent closed window whose business object is still available and not
     * already bound to another open window. Stale records (deleted object, container/object
     * already open) are discarded instead of being rebound to a same-title neighbour.
     */
    fun restoreLastClosedWindow(
        layout: SpaceLayout,
        availableObjects: Set<SpatialObjectId>,
    ): SpaceLayoutMutation {
        if (layout.closedWindows.isEmpty()) {
            return SpaceLayoutMutation.Rejected(SpaceLayoutRejection.NO_CLOSED_WINDOW, layout)
        }
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val openContainerIds = layout.windows.map { it.containerId }.toSet()
        val openObjectKeys = layout.windows.map { it.objectId.stableKey }.toSet()
        val candidates = layout.closedWindows.filter { record ->
            record.isValid &&
                isOwnInstanceBinding(record.containerId, record.objectId) &&
                (record.objectId.stableKey in availableKeys ||
                    SpaceWorkspaceBridge.baseObjectId(record.objectId).stableKey in availableKeys) &&
                record.containerId !in openContainerIds &&
                record.objectId.stableKey !in openObjectKeys
        }
        val chosen = candidates.lastOrNull()
        if (chosen == null) {
            return SpaceLayoutMutation.Rejected(
                SpaceLayoutRejection.NO_CLOSED_WINDOW,
                layout.copy(closedWindows = emptyList()),
            )
        }
        val remaining = candidates.dropLast(1)
        val restoredWindow = BoundWindow(
            containerId = chosen.containerId,
            objectId = chosen.objectId,
            rect = chosen.rect.clamped(layout.bounds),
        )
        val primary = layout.primaryContainerId ?: chosen.containerId
        val secondary = if (chosen.wasSecondary && layout.secondaryContainerId == null) {
            chosen.containerId
        } else {
            layout.secondaryContainerId
        }
        val updated = layout.copy(
            windows = layout.windows + restoredWindow,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            closedWindows = remaining,
        )
        return if (updated.isValidStructure) {
            SpaceLayoutMutation.Applied(updated, restoredContainerId = chosen.containerId)
        } else {
            SpaceLayoutMutation.Rejected(SpaceLayoutRejection.UNKNOWN_WINDOW, layout)
        }
    }

    /**
     * Drops windows/wing references whose business object is no longer available. Remaining
     * geometry is clamped to the stored bounds; no window is rebound by title or index.
     *
     * Legacy v1 boundary (fail-closed): a tagged container (`workbench_cinema_planar:cut`) whose
     * stored object is a *bare, unencoded* business id carries no five-part instance identity, so
     * it can never be proven to belong to that instance. Such a window is never restored by
     * skipping the identity check — it degrades to the safe default and must be re-signed with a
     * `sw-inst/v1` instance binding to come back. A malformed reserved-namespace id, a blank
     * decoded base and an unparseable or unsafe container id are dropped for the same reason.
     */
    fun sanitizeForObjects(
        layout: SpaceLayout,
        availableObjects: Set<SpatialObjectId>,
    ): SpaceLayout {
        val bounds = SpaceLayoutBounds.safe(layout.bounds)
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val seenContainers = mutableSetOf<String>()
        val seenObjectKeys = mutableSetOf<String>()
        val keptWindows = mutableListOf<BoundWindow>()
        for (window in layout.windows) {
            if (!window.isValid) continue
            if (!isOwnInstanceBinding(window.containerId, window.objectId)) continue
            val objectKey = window.objectId.stableKey
            // An instance-bound window stays usable when the runtime only offers the base business
            // object: the binding itself still carries this container's own instance identity.
            val baseKey = SpaceWorkspaceBridge.baseObjectId(window.objectId).stableKey
            if (objectKey !in availableKeys && baseKey !in availableKeys) continue
            if (!seenContainers.add(window.containerId)) continue
            if (!seenObjectKeys.add(objectKey)) continue
            keptWindows += window.copy(rect = window.rect.clamped(bounds))
        }
        val openIds = keptWindows.map { it.containerId }.toSet()
        val primary = layout.primaryContainerId?.takeIf { it in openIds }
            ?: keptWindows.firstOrNull()?.containerId
        val secondary = layout.secondaryContainerId?.takeIf { it in openIds && it != primary }
        val wings = WingSlotSide.entries.map { side ->
            val existing = layout.wings.firstOrNull { it.side == side } ?: defaultWing(side)
            val objectId = existing.objectId?.takeIf {
                it.isValid && isWellFormedObjectId(it) && it.stableKey in availableKeys
            }
            WingPanelState(
                side = side,
                module = existing.module,
                objectId = objectId,
                open = existing.open,
            )
        }
        val keptClosed = layout.closedWindows.filter { record ->
            record.isValid &&
                isOwnInstanceBinding(record.containerId, record.objectId) &&
                (record.objectId.stableKey in availableKeys ||
                    SpaceWorkspaceBridge.baseObjectId(record.objectId).stableKey in availableKeys) &&
                record.containerId !in openIds &&
                record.objectId.stableKey !in seenObjectKeys
        }.distinctBy { it.containerId }.map { it.copy(rect = it.rect.clamped(bounds)) }
        return SpaceLayout(
            bounds = bounds,
            windows = keptWindows,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = wings,
            closedWindows = keptClosed,
        )
    }
}

enum class SpaceDecodeFailure {
    EMPTY,
    MALFORMED,
    UNSUPPORTED_VERSION,
    INVALID_STRUCTURE,
}

sealed interface SpaceLayoutDecodeResult {
    val layout: SpaceLayout

    data class Decoded(override val layout: SpaceLayout) : SpaceLayoutDecodeResult

    data class Degraded(
        override val layout: SpaceLayout,
        val reason: SpaceDecodeFailure,
    ) : SpaceLayoutDecodeResult
}

object SpaceLayoutCodec {
    fun encode(layout: SpaceLayout): String {
        val safe = if (layout.bounds.isValid) layout.bounds else SpaceLayoutBounds()
        val lines = mutableListOf(SPACE_LAYOUT_SCHEMA)
        lines += "bounds|${safe.width}|${safe.height}|${safe.minWindowWidth}|${safe.minWindowHeight}"
        layout.primaryContainerId?.let { lines += "primary|${encodeSpaceField(it)}" }
        layout.secondaryContainerId?.let { lines += "secondary|${encodeSpaceField(it)}" }
        layout.windows.forEach { window ->
            lines += listOf(
                "window",
                encodeSpaceField(window.containerId),
                window.objectId.kind.name,
                encodeSpaceField(window.objectId.source),
                encodeSpaceField(window.objectId.id),
                window.rect.x.toString(),
                window.rect.y.toString(),
                window.rect.width.toString(),
                window.rect.height.toString(),
            ).joinToString("|")
        }
        WingSlotSide.entries.forEach { side ->
            val wing = layout.wing(side)
            val objectFields = wing.objectId?.let {
                listOf("obj", it.kind.name, encodeSpaceField(it.source), encodeSpaceField(it.id))
            } ?: listOf("none", "-", "-", "-")
            lines += (listOf(
                "wing",
                wing.side.name,
                wing.module.name,
                wing.open.toString(),
            ) + objectFields).joinToString("|")
        }
        layout.closedWindows.forEach { record ->
            lines += listOf(
                "closed",
                encodeSpaceField(record.containerId),
                record.objectId.kind.name,
                encodeSpaceField(record.objectId.source),
                encodeSpaceField(record.objectId.id),
                record.rect.x.toString(),
                record.rect.y.toString(),
                record.rect.width.toString(),
                record.rect.height.toString(),
                record.wasSecondary.toString(),
            ).joinToString("|")
        }
        return lines.joinToString("\n")
    }

    fun decode(raw: String): SpaceLayoutDecodeResult {
        val safeDefault = SpaceLayout.safeDefault()
        fun degradedMalformed(): SpaceLayoutDecodeResult.Degraded =
            SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.MALFORMED)
        if (raw.isBlank()) {
            return SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.EMPTY)
        }
        val lines = raw.trim('\r', '\n').split('\n').map { it.trimEnd('\r') }
        val header = lines.firstOrNull().orEmpty()
        if (header != SPACE_LAYOUT_SCHEMA) {
            val reason = if (header.startsWith("space-layout/")) {
                SpaceDecodeFailure.UNSUPPORTED_VERSION
            } else {
                SpaceDecodeFailure.MALFORMED
            }
            return SpaceLayoutDecodeResult.Degraded(safeDefault, reason)
        }
        var bounds: SpaceLayoutBounds? = null
        var primary: String? = null
        var secondary: String? = null
        var primarySeen = false
        var secondarySeen = false
        val windows = mutableListOf<BoundWindow>()
        val wings = mutableMapOf<WingSlotSide, WingPanelState>()
        val closed = mutableListOf<ClosedWindowRecord>()
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val parts = line.split("|")
            when (parts[0]) {
                "bounds" -> {
                    if (bounds != null || parts.size != 5) {
                        return SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.MALFORMED)
                    }
                    val parsed = SpaceLayoutBounds(
                        width = parts[1].toIntOrNull() ?: return degradedMalformed(),
                        height = parts[2].toIntOrNull() ?: return degradedMalformed(),
                        minWindowWidth = parts[3].toIntOrNull() ?: return degradedMalformed(),
                        minWindowHeight = parts[4].toIntOrNull() ?: return degradedMalformed(),
                    )
                    if (!parsed.isValid) return degradedMalformed()
                    bounds = parsed
                }

                "primary", "secondary" -> {
                    if (parts.size != 2) return degradedMalformed()
                    val value = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    if (value.isBlank()) return degradedMalformed()
                    if (parts[0] == "primary") {
                        if (primarySeen) return degradedMalformed()
                        primarySeen = true
                        primary = value
                    } else {
                        if (secondarySeen) return degradedMalformed()
                        secondarySeen = true
                        secondary = value
                    }
                }

                "window" -> {
                    if (parts.size != 9) return degradedMalformed()
                    val containerId = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    val objectId = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                    val x = parts[5].toIntOrNull() ?: return degradedMalformed()
                    val y = parts[6].toIntOrNull() ?: return degradedMalformed()
                    val width = parts[7].toIntOrNull() ?: return degradedMalformed()
                    val height = parts[8].toIntOrNull() ?: return degradedMalformed()
                    if (containerId.isBlank()) return degradedMalformed()
                    windows += BoundWindow(containerId, objectId, WindowRect(x, y, width, height))
                }

                "wing" -> {
                    if (parts.size != 8) return degradedMalformed()
                    val side = WingSlotSide.entries.firstOrNull { it.name == parts[1] } ?: return degradedMalformed()
                    val module = WingSlotModule.entries.firstOrNull { it.name == parts[2] } ?: return degradedMalformed()
                    val open = parts[3].toBooleanStrictOrNull() ?: return degradedMalformed()
                    val objectId = when (parts[4]) {
                        "none" -> {
                            if (parts[5] != "-" || parts[6] != "-" || parts[7] != "-") return degradedMalformed()
                            null
                        }

                        "obj" -> decodeObjectId(parts[5], parts[6], parts[7]) ?: return degradedMalformed()
                        else -> return degradedMalformed()
                    }
                    if (wings.containsKey(side)) return degradedMalformed()
                    wings[side] = WingPanelState(side, module, objectId, open)
                }

                "closed" -> {
                    if (parts.size != 10) return degradedMalformed()
                    val containerId = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    val objectId = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                    val x = parts[5].toIntOrNull() ?: return degradedMalformed()
                    val y = parts[6].toIntOrNull() ?: return degradedMalformed()
                    val width = parts[7].toIntOrNull() ?: return degradedMalformed()
                    val height = parts[8].toIntOrNull() ?: return degradedMalformed()
                    val wasSecondary = parts[9].toBooleanStrictOrNull() ?: return degradedMalformed()
                    if (containerId.isBlank()) return degradedMalformed()
                    closed += ClosedWindowRecord(containerId, objectId, WindowRect(x, y, width, height), wasSecondary)
                }

                else -> return degradedMalformed()
            }
        }
        val parsedBounds = bounds ?: return degradedMalformed()
        if (wings.keys != WingSlotSide.entries.toSet()) return degradedMalformed()
        val layout = SpaceLayout(
            bounds = parsedBounds,
            windows = windows.map { it.copy(rect = it.rect.clamped(parsedBounds)) },
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = WingSlotSide.entries.map { wings.getValue(it) },
            closedWindows = closed.map { it.copy(rect = it.rect.clamped(parsedBounds)) },
        )
        if (!layout.isValidStructure) {
            return SpaceLayoutDecodeResult.Degraded(safeDefault, SpaceDecodeFailure.INVALID_STRUCTURE)
        }
        return SpaceLayoutDecodeResult.Decoded(layout)
    }
}

data class PlaybackCheckpoint(
    val objectId: SpatialObjectId,
    val positionMs: Long,
    val durationMs: Long,
    val wasPlaying: Boolean,
) {
    val isValid: Boolean
        get() = objectId.isValid && durationMs > 0L && positionMs in 0L..durationMs

    companion object {
        /**
         * Builds a checkpoint only from real, range-valid playback telemetry. Missing media
         * identity, unloaded default telemetry (position 0 / default duration), zero/invalid
         * duration, or an out-of-range position yields `null` (unavailable) instead of
         * fabricating a zero position.
         */
        fun fromCinema(cinema: CinemaPlaybackState, mediaObjectId: SpatialObjectId?): PlaybackCheckpoint? {
            if (mediaObjectId == null || !mediaObjectId.isValid) return null
            if (isDefaultCinemaTelemetry(cinema)) return null
            if (cinema.durationMs <= 0L) return null
            if (cinema.positionMs < 0L || cinema.positionMs > cinema.durationMs) return null
            return PlaybackCheckpoint(
                objectId = mediaObjectId,
                positionMs = cinema.positionMs,
                durationMs = cinema.durationMs,
                wasPlaying = cinema.isPlaying,
            )
        }
    }
}

data class PendingDecision(
    val requestId: String,
    val payloadSha256: String,
) {
    val isValid: Boolean
        get() = requestId.isNotBlank() && payloadSha256.isNotBlank()
}

enum class SpaceLeaveTrigger {
    FOCUS_LOST,
    HOME,
    BACKGROUND,
    SCENE_SWITCH,
}

data class SpaceSnapshot(
    val snapshotId: String,
    val trigger: SpaceLeaveTrigger,
    val sceneId: String,
    val capturedAtMs: Long,
    val expiresAtMs: Long,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId? = null,
    val playback: PlaybackCheckpoint? = null,
    val pendingDecision: PendingDecision? = null,
) {
    val isComplete: Boolean
        get() = snapshotId.isNotBlank() &&
            sceneId.isNotBlank() &&
            capturedAtMs >= 0L &&
            expiresAtMs >= capturedAtMs &&
            layout.isValidStructure &&
            (selectedObject == null || selectedObject.isValid) &&
            (playback == null || playback.isValid) &&
            (pendingDecision == null || pendingDecision.isValid)

    fun isExpired(nowMs: Long): Boolean = nowMs > expiresAtMs
}

object SpaceLeaveSnapshotFactory {
    const val DEFAULT_TTL_MS: Long = 30L * 60L * 1000L

    fun capture(
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        sceneId: String,
        nowMs: Long,
        ttlMs: Long = DEFAULT_TTL_MS,
        layout: SpaceLayout,
        selectedObject: SpatialObjectId? = null,
        playback: PlaybackCheckpoint? = null,
        pendingDecision: PendingDecision? = null,
    ): SpaceSnapshot {
        val safeLayout = if (layout.isValidStructure) layout else SpaceLayout.safeDefault()
        val safeNow = nowMs.coerceAtLeast(0L)
        val safeTtl = ttlMs.coerceAtLeast(0L)
        return SpaceSnapshot(
            snapshotId = snapshotId.trim(),
            trigger = trigger,
            sceneId = sceneId.trim(),
            capturedAtMs = safeNow,
            expiresAtMs = saturatingAdd(safeNow, safeTtl),
            layout = safeLayout,
            selectedObject = selectedObject?.takeIf { it.isValid },
            playback = playback?.takeIf { it.isValid },
            pendingDecision = pendingDecision?.takeIf { it.isValid },
        )
    }
}

sealed interface SpaceSnapshotDecodeResult {
    data class Decoded(val snapshot: SpaceSnapshot) : SpaceSnapshotDecodeResult

    data class Degraded(val reason: SpaceDecodeFailure) : SpaceSnapshotDecodeResult
}

object SpaceSnapshotCodec {
    fun encode(snapshot: SpaceSnapshot): String {
        val lines = mutableListOf(
            SPACE_SNAPSHOT_SCHEMA,
            "snapshot|${encodeSpaceField(snapshot.snapshotId)}",
            "trigger|${snapshot.trigger.name}",
            "scene|${encodeSpaceField(snapshot.sceneId)}",
            "captured|${snapshot.capturedAtMs}",
            "expires|${snapshot.expiresAtMs}",
            "selected|${encodeObjectRecord(snapshot.selectedObject)}",
            "playback|${encodePlaybackRecord(snapshot.playback)}",
            "pending|${encodePendingRecord(snapshot.pendingDecision)}",
            "layout|${encodeSpaceField(SpaceLayoutCodec.encode(snapshot.layout))}",
        )
        return lines.joinToString("\n")
    }

    fun decode(raw: String): SpaceSnapshotDecodeResult {
        fun degradedMalformed(): SpaceSnapshotDecodeResult.Degraded =
            SpaceSnapshotDecodeResult.Degraded(SpaceDecodeFailure.MALFORMED)
        if (raw.isBlank()) return SpaceSnapshotDecodeResult.Degraded(SpaceDecodeFailure.EMPTY)
        val lines = raw.trim('\r', '\n').split('\n').map { it.trimEnd('\r') }
        val header = lines.firstOrNull().orEmpty()
        if (header != SPACE_SNAPSHOT_SCHEMA) {
            val reason = if (header.startsWith("space-snapshot/")) {
                SpaceDecodeFailure.UNSUPPORTED_VERSION
            } else {
                SpaceDecodeFailure.MALFORMED
            }
            return SpaceSnapshotDecodeResult.Degraded(reason)
        }
        var snapshotId: String? = null
        var trigger: SpaceLeaveTrigger? = null
        var sceneId: String? = null
        var capturedAtMs: Long? = null
        var expiresAtMs: Long? = null
        var selected: SpatialObjectId? = null
        var selectedSeen = false
        var playback: PlaybackCheckpoint? = null
        var playbackSeen = false
        var pending: PendingDecision? = null
        var pendingSeen = false
        var layout: SpaceLayout? = null
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val parts = line.split("|")
            when (parts[0]) {
                "snapshot" -> {
                    if (snapshotId != null || parts.size != 2) return degradedMalformed()
                    val value = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    if (value.isBlank()) return degradedMalformed()
                    snapshotId = value
                }

                "trigger" -> {
                    if (trigger != null || parts.size != 2) return degradedMalformed()
                    trigger = SpaceLeaveTrigger.entries.firstOrNull { it.name == parts[1] } ?: return degradedMalformed()
                }

                "scene" -> {
                    if (sceneId != null || parts.size != 2) return degradedMalformed()
                    val value = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    if (value.isBlank()) return degradedMalformed()
                    sceneId = value
                }

                "captured" -> {
                    if (capturedAtMs != null || parts.size != 2) return degradedMalformed()
                    capturedAtMs = parts[1].toLongOrNull() ?: return degradedMalformed()
                }

                "expires" -> {
                    if (expiresAtMs != null || parts.size != 2) return degradedMalformed()
                    expiresAtMs = parts[1].toLongOrNull() ?: return degradedMalformed()
                }

                "selected" -> {
                    if (selectedSeen) return degradedMalformed()
                    selectedSeen = true
                    if (parts.size == 2 && parts[1] == "none") {
                        selected = null
                    } else if (parts.size == 5 && parts[1] == "obj") {
                        selected = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                    } else {
                        return degradedMalformed()
                    }
                }

                "playback" -> {
                    if (playbackSeen) return degradedMalformed()
                    playbackSeen = true
                    if (parts.size == 2 && parts[1] == "none") {
                        playback = null
                    } else if (parts.size == 8 && parts[1] == "obj") {
                        val objectId = decodeObjectId(parts[2], parts[3], parts[4]) ?: return degradedMalformed()
                        val position = parts[5].toLongOrNull() ?: return degradedMalformed()
                        val duration = parts[6].toLongOrNull() ?: return degradedMalformed()
                        val wasPlaying = parts[7].toBooleanStrictOrNull() ?: return degradedMalformed()
                        val checkpoint = PlaybackCheckpoint(objectId, position, duration, wasPlaying)
                        if (!checkpoint.isValid) return degradedMalformed()
                        playback = checkpoint
                    } else {
                        return degradedMalformed()
                    }
                }

                "pending" -> {
                    if (pendingSeen) return degradedMalformed()
                    pendingSeen = true
                    if (parts.size == 2 && parts[1] == "none") {
                        pending = null
                    } else if (parts.size == 4 && parts[1] == "obj") {
                        val requestId = decodeSpaceField(parts[2]) ?: return degradedMalformed()
                        val payload = decodeSpaceField(parts[3]) ?: return degradedMalformed()
                        val decision = PendingDecision(requestId, payload)
                        if (!decision.isValid) return degradedMalformed()
                        pending = decision
                    } else {
                        return degradedMalformed()
                    }
                }

                "layout" -> {
                    if (layout != null || parts.size != 2) return degradedMalformed()
                    val encodedLayout = decodeSpaceField(parts[1]) ?: return degradedMalformed()
                    when (val decoded = SpaceLayoutCodec.decode(encodedLayout)) {
                        is SpaceLayoutDecodeResult.Decoded -> layout = decoded.layout
                        is SpaceLayoutDecodeResult.Degraded ->
                            return SpaceSnapshotDecodeResult.Degraded(decoded.reason)
                    }
                }

                else -> return degradedMalformed()
            }
        }
        if (!selectedSeen || !playbackSeen || !pendingSeen) return degradedMalformed()
        val snapshot = SpaceSnapshot(
            snapshotId = snapshotId ?: return degradedMalformed(),
            trigger = trigger ?: return degradedMalformed(),
            sceneId = sceneId ?: return degradedMalformed(),
            capturedAtMs = capturedAtMs ?: return degradedMalformed(),
            expiresAtMs = expiresAtMs ?: return degradedMalformed(),
            layout = layout ?: return degradedMalformed(),
            selectedObject = selected,
            playback = playback,
            pendingDecision = pending,
        )
        if (!snapshot.isComplete) {
            return SpaceSnapshotDecodeResult.Degraded(SpaceDecodeFailure.INVALID_STRUCTURE)
        }
        return SpaceSnapshotDecodeResult.Decoded(snapshot)
    }

    private fun encodeObjectRecord(objectId: SpatialObjectId?): String =
        if (objectId == null) {
            "none"
        } else {
            listOf(
                "obj",
                objectId.kind.name,
                encodeSpaceField(objectId.source),
                encodeSpaceField(objectId.id),
            ).joinToString("|")
        }

    private fun encodePlaybackRecord(checkpoint: PlaybackCheckpoint?): String =
        if (checkpoint == null) {
            "none"
        } else {
            listOf(
                "obj",
                checkpoint.objectId.kind.name,
                encodeSpaceField(checkpoint.objectId.source),
                encodeSpaceField(checkpoint.objectId.id),
                checkpoint.positionMs.toString(),
                checkpoint.durationMs.toString(),
                checkpoint.wasPlaying.toString(),
            ).joinToString("|")
        }

    private fun encodePendingRecord(decision: PendingDecision?): String =
        if (decision == null) {
            "none"
        } else {
            listOf(
                "obj",
                encodeSpaceField(decision.requestId),
                encodeSpaceField(decision.payloadSha256),
            ).joinToString("|")
        }
}

enum class ReentryAvailability {
    ONLINE,
    OFFLINE,
    PENDING_DECISION,
}

enum class ReentryStatus {
    RESTORED,
    OFFLINE_RETAINED,
    PENDING_DECISION_HELD,
    DEGRADED_SAFE_DEFAULT,
}

enum class ReentryDegradeReason {
    SNAPSHOT_INCOMPLETE,
    SNAPSHOT_EXPIRED,
    NO_VALID_LAYOUT_OBJECTS,
}

enum class SpaceReentryEffect {
    RESTORE_LAYOUT,
    RESTORE_SELECTION,
    RESTORE_PLAYBACK_POSITION,
    SURFACE_OFFLINE,
    RETAIN_SNAPSHOT,
    HOLD_PENDING_DECISION,
}

data class ReentryOutcome(
    val status: ReentryStatus,
    val online: Boolean,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId?,
    val playback: PlaybackCheckpoint?,
    val pendingDecision: PendingDecision?,
    val decisionAutoApproved: Boolean,
    val autoPlay: Boolean,
    val retainedSnapshot: SpaceSnapshot?,
    val degradedReason: ReentryDegradeReason? = null,
    val droppedWindowCount: Int = 0,
    val effects: List<SpaceReentryEffect> = emptyList(),
    val alreadyApplied: Boolean = false,
)

data class SpaceReentryRequest(
    val snapshot: SpaceSnapshot,
    val availability: ReentryAvailability,
    val availableObjects: Set<SpatialObjectId>,
    val nowMs: Long,
)

data class SpaceReentryLedgerEntry(
    val snapshotId: String,
    val availability: ReentryAvailability,
    val status: ReentryStatus,
    val effects: List<SpaceReentryEffect>,
)

data class SpaceReentrySession(
    val appliedOutcomes: Map<String, ReentryOutcome> = emptyMap(),
    val ledger: List<SpaceReentryLedgerEntry> = emptyList(),
)

data class SpaceReentryResult(
    val session: SpaceReentrySession,
    val outcome: ReentryOutcome,
    val ledgerAppended: Boolean,
)

/**
 * Tri-state re-entry engine.
 *
 * - ONLINE restores the sanitized snapshot (layout, selection, playback checkpoint) with
 *   auto-play disabled.
 * - OFFLINE surfaces offline state and retains the snapshot without restoring or pretending
 *   the workspace is online.
 * - PENDING_DECISION restores presentation state, keeps the pending decision held, never
 *   auto-approves it and never replays old operations/writes/commands.
 * - Repeated re-entry for the same snapshot + availability is idempotent: no duplicate
 *   effects or ledger entries. The idempotency key is structurally encoded from the
 *   availability, escaped snapshot identity fields, validity/expiry state, and the
 *   available-object fingerprint, so a changed object set or crossing the expiry boundary
 *   recomputes instead of reusing a stale outcome.
 */
object SpaceReentryEngine {
    fun reenter(session: SpaceReentrySession, request: SpaceReentryRequest): SpaceReentryResult {
        val key = sessionKey(request)
        val cached = session.appliedOutcomes[key]
        if (cached != null) {
            val repeated = cached.copy(effects = emptyList(), alreadyApplied = true)
            return SpaceReentryResult(session = session, outcome = repeated, ledgerAppended = false)
        }
        val outcome = computeOutcome(request)
        val nextSession = SpaceReentrySession(
            appliedOutcomes = session.appliedOutcomes + (key to outcome),
            ledger = session.ledger + SpaceReentryLedgerEntry(
                snapshotId = request.snapshot.snapshotId,
                availability = request.availability,
                status = outcome.status,
                effects = outcome.effects,
            ),
        )
        return SpaceReentryResult(session = nextSession, outcome = outcome, ledgerAppended = true)
    }

    private fun sessionKey(request: SpaceReentryRequest): String {
        val snapshot = request.snapshot
        val availableFingerprint = request.availableObjects
            .map { encodeSpaceField(it.stableKey) }
            .sorted()
            .joinToString("|")
        return listOf(
            request.availability.name,
            encodeSpaceField(snapshot.snapshotId),
            encodeSpaceField(snapshot.sceneId),
            snapshot.capturedAtMs.toString(),
            snapshot.expiresAtMs.toString(),
            snapshot.isComplete.toString(),
            snapshot.isExpired(request.nowMs).toString(),
            availableFingerprint,
        ).joinToString("|")
    }

    private fun computeOutcome(request: SpaceReentryRequest): ReentryOutcome {
        val snapshot = request.snapshot
        val safeBounds = SpaceLayoutBounds.safe(snapshot.layout.bounds)
        val offline = request.availability == ReentryAvailability.OFFLINE
        if (!snapshot.isComplete) {
            return degradedOutcome(snapshot, safeBounds, ReentryDegradeReason.SNAPSHOT_INCOMPLETE, online = !offline)
        }
        if (snapshot.isExpired(request.nowMs)) {
            return degradedOutcome(snapshot, safeBounds, ReentryDegradeReason.SNAPSHOT_EXPIRED, online = !offline)
        }
        if (offline) {
            val pending = snapshot.pendingDecision?.takeIf { it.isValid }
            val effects = buildList {
                add(SpaceReentryEffect.SURFACE_OFFLINE)
                add(SpaceReentryEffect.RETAIN_SNAPSHOT)
                if (pending != null) add(SpaceReentryEffect.HOLD_PENDING_DECISION)
            }
            return ReentryOutcome(
                status = ReentryStatus.OFFLINE_RETAINED,
                online = false,
                layout = SpaceLayout.safeDefault(safeBounds),
                selectedObject = null,
                playback = null,
                pendingDecision = pending,
                decisionAutoApproved = false,
                autoPlay = false,
                retainedSnapshot = snapshot,
                effects = effects,
            )
        }
        val sanitized = SpaceLayoutOps.sanitizeForObjects(snapshot.layout, request.availableObjects)
        val droppedWindows = snapshot.layout.windows.size - sanitized.windows.size
        if (snapshot.layout.windows.isNotEmpty() && sanitized.windows.isEmpty()) {
            return degradedOutcome(snapshot, sanitized.bounds, ReentryDegradeReason.NO_VALID_LAYOUT_OBJECTS)
        }
        val availableKeys = request.availableObjects.map { it.stableKey }.toSet()
        val selected = snapshot.selectedObject?.takeIf {
            it.isValid && isWellFormedObjectId(it) && it.stableKey in availableKeys
        }
        val playback = snapshot.playback?.takeIf {
            it.isValid &&
                isWellFormedObjectId(it.objectId) &&
                it.objectId.stableKey in availableKeys &&
                it.objectId.isUsableMedia
        }
        val pending = snapshot.pendingDecision?.takeIf { it.isValid }
        if (request.availability == ReentryAvailability.PENDING_DECISION && pending == null) {
            return degradedOutcome(snapshot, sanitized.bounds, ReentryDegradeReason.SNAPSHOT_INCOMPLETE)
        }
        val effects = buildList {
            add(SpaceReentryEffect.RESTORE_LAYOUT)
            if (selected != null) add(SpaceReentryEffect.RESTORE_SELECTION)
            if (playback != null) add(SpaceReentryEffect.RESTORE_PLAYBACK_POSITION)
            if (pending != null) add(SpaceReentryEffect.HOLD_PENDING_DECISION)
        }
        return ReentryOutcome(
            status = if (request.availability == ReentryAvailability.PENDING_DECISION) {
                ReentryStatus.PENDING_DECISION_HELD
            } else {
                ReentryStatus.RESTORED
            },
            online = true,
            layout = sanitized,
            selectedObject = selected,
            playback = playback,
            pendingDecision = pending,
            decisionAutoApproved = false,
            autoPlay = false,
            retainedSnapshot = snapshot,
            degradedReason = null,
            droppedWindowCount = droppedWindows,
            effects = effects,
        )
    }

    private fun degradedOutcome(
        snapshot: SpaceSnapshot,
        bounds: SpaceLayoutBounds,
        reason: ReentryDegradeReason,
        online: Boolean = true,
    ): ReentryOutcome = ReentryOutcome(
        status = ReentryStatus.DEGRADED_SAFE_DEFAULT,
        online = online,
        layout = SpaceLayout.safeDefault(bounds),
        selectedObject = null,
        playback = null,
        pendingDecision = null,
        decisionAutoApproved = false,
        autoPlay = false,
        retainedSnapshot = snapshot,
        degradedReason = reason,
        droppedWindowCount = snapshot.layout.windows.size,
        effects = emptyList(),
    )
}

data class PreservedSceneState(
    val sceneId: String,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId?,
    val playback: PlaybackCheckpoint?,
    val pendingDecision: PendingDecision?,
)

data class SpaceSceneState(
    val activeSceneId: String,
    val layout: SpaceLayout,
    val selectedObject: SpatialObjectId? = null,
    val playback: PlaybackCheckpoint? = null,
    val pendingDecision: PendingDecision? = null,
    val preservedScenes: Map<String, PreservedSceneState> = emptyMap(),
)

/**
 * SPACE-03 local preservation: switching outer scenes or workbench tabs (scene ids such as
 * "scene:cave" or "tab:cinema") stashes the active layout/selection/playback checkpoint and
 * restores the target's preserved state without dropping playback position or auto-approving
 * pending decisions.
 */
object SpaceSceneSwitch {
    fun switchScene(
        state: SpaceSceneState,
        targetSceneId: String,
        availableObjects: Set<SpatialObjectId>,
    ): SpaceSceneState {
        val targetId = targetSceneId.trim()
        if (targetId.isEmpty() || targetId == state.activeSceneId) return state
        val current = PreservedSceneState(
            sceneId = state.activeSceneId,
            layout = state.layout,
            selectedObject = state.selectedObject,
            playback = state.playback,
            pendingDecision = state.pendingDecision,
        )
        val preserved = state.preservedScenes + (state.activeSceneId to current)
        val target = preserved[targetId]
            ?: return state.copy(
                activeSceneId = targetId,
                pendingDecision = null,
                preservedScenes = preserved,
            )
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val sanitized = SpaceLayoutOps.sanitizeForObjects(target.layout, availableObjects)
        val layout = if (target.layout.windows.isNotEmpty() && sanitized.windows.isEmpty()) {
            SpaceLayout.safeDefault(sanitized.bounds)
        } else {
            sanitized
        }
        return SpaceSceneState(
            activeSceneId = targetId,
            layout = layout,
            selectedObject = target.selectedObject?.takeIf {
                it.isValid && isWellFormedObjectId(it) && it.stableKey in availableKeys
            },
            // A checkpoint survives only while its own window survives sanitizing: a window
            // dropped by the identity check leaves no playback behind.
            playback = target.playback?.takeIf {
                it.isValid &&
                    isWellFormedObjectId(it.objectId) &&
                    it.objectId.stableKey in availableKeys &&
                    it.objectId.isUsableMedia &&
                    sanitized.windows.any { window -> window.objectId.stableKey == it.objectId.stableKey }
            },
            pendingDecision = target.pendingDecision?.takeIf { it.isValid },
            preservedScenes = preserved,
        )
    }
}

/**
 * State-layer bridge from the existing [WorkspaceState] reducer into the SPACE layout/restore
 * models. It maps currently open OS containers to stable business-object identities and reads
 * playback only when the cinema window is open and its telemetry is valid.
 */
object SpaceWorkspaceBridge {
    const val SOURCE_WORKSPACE = "workspace"
    const val SOURCE_CINEMA_URL = "cinema-url"

    /** Versioned prefix that separates an instance-bound object id from any bare business id. */
    const val INSTANCE_OBJECT_ID_PREFIX = "sw-inst/v1"

    /** Versioned prefix that escapes a bare business id which itself claims a reserved namespace. */
    const val RAW_OBJECT_ID_PREFIX = "sw-raw/v1"

    /** `true` when a raw id string claims either reserved namespace, valid encoding or not. */
    fun claimsReservedNamespaceString(raw: String): Boolean =
        raw.startsWith("$INSTANCE_OBJECT_ID_PREFIX|") || raw.startsWith("$RAW_OBJECT_ID_PREFIX|")

    /**
     * Escapes a raw business id that would otherwise claim a reserved namespace, so a factory
     * product can never be read back as an instance binding of another window. A plain business
     * id (`agent-1`, `file:///clip.mp4`) is returned unchanged, which keeps every existing v1
     * snapshot and test byte-identical.
     */
    fun encodeRawBusinessId(raw: String): String =
        if (claimsReservedNamespaceString(raw)) "$RAW_OBJECT_ID_PREFIX|b=${raw.length}:$raw" else raw

    /** `true` when [objectId] carries a complete, canonical `sw-raw/v1` escape. */
    fun isEscapedRawBusinessId(objectId: SpatialObjectId): Boolean =
        decodeRawObjectId(objectId.id) != null

    private val INSTANCE_FIELD_MARKERS = listOf("d=", "s=", "b=", "t=")

    /** Instance tag separator shared with the OS container id format `baseId:tag`. */
    const val INSTANCE_TAG_SEPARATOR = ":"

    /**
     * Identity of one window instance. Two instances of the same base container on the same
     * device/screen stay distinct, and the same instance on another device/screen or in another
     * generation is never conflated with it.
     */
    fun windowInstanceId(
        containerId: String,
        deviceId: String = SpaceWindowInstanceId.DEFAULT_DEVICE_ID,
        screenId: String = SpaceWindowInstanceId.DEFAULT_SCREEN_ID,
        generation: Long = 0L,
    ): SpaceWindowInstanceId? = SpaceWindowInstanceId.parse(containerId, deviceId, screenId, generation)

    /**
     * Business-object identity for one container *instance*. A tagged instance
     * (`baseId:tag`) keeps the base container's kind/source but carries the instance tag in
     * its id, so two instances of the same surface never collapse into one object and a
     * same-source instance is never rebound to the base window's object.
     */
    fun instanceObjectId(state: WorkspaceState, containerId: String): SpatialObjectId? {
        val instance = SpaceWindowInstanceId.parse(containerId) ?: return null
        return instanceObjectId(state, instance)
    }

    /**
     * Length-prefixed, collision-free instance encoding of the five-part identity. Pairs such
     * as `{"x:y", "x#y"}` or urls containing `#cut` never encode to the same id, because every
     * variable part is preceded by its own length.
     */
    fun encodeInstanceId(instance: SpaceWindowInstanceId): String = listOf(
        "d=${instance.deviceId.length}:${instance.deviceId}",
        "s=${instance.screenId.length}:${instance.screenId}",
        "b=${instance.baseContainerId.length}:${instance.baseContainerId}",
        "t=${instance.instanceTag.length}:${instance.instanceTag}",
        "g=${instance.generation}",
    ).joinToString("|")

    /** The base instance on the default device/screen in generation 0 is the bare base object. */
    fun isBaseInstance(instance: SpaceWindowInstanceId): Boolean =
        instance.instanceTag.isEmpty() &&
            instance.deviceId == SpaceWindowInstanceId.DEFAULT_DEVICE_ID &&
            instance.screenId == SpaceWindowInstanceId.DEFAULT_SCREEN_ID &&
            instance.generation == 0L

    fun instanceObjectId(state: WorkspaceState, instance: SpaceWindowInstanceId): SpatialObjectId? {
        if (!instance.isValid) return null
        val base = rawContainerObjectId(state, instance.baseContainerId) ?: return null
        if (!base.isValid) return null
        // The legacy bare id is only emitted for the base instance, and only escaped: a business
        // id shaped like a reserved encoding would otherwise be read back as an instance binding
        // of another instance.
        if (isBaseInstance(instance)) return base.copy(id = encodeRawBusinessId(base.id)).takeIf { it.isValid }
        return encodeInstanceObjectId(base, instance).takeIf { it.isValid }
    }

    /** `true` when an id claims a reserved namespace (`sw-inst/v1` / `sw-raw/v1`), valid or not. */
    fun claimsInstanceNamespace(objectId: SpatialObjectId): Boolean =
        claimsReservedNamespaceString(objectId.id)

    /**
     * Versioned, length-prefixed instance binding. The explicit `sw-inst/v1` prefix plus the
     * length-prefixed base id keeps every instance-bound id strictly disjoint from a bare
     * business id, even for an untagged instance on another device/screen/generation.
     */
    fun encodeInstanceObjectId(base: SpatialObjectId, instance: SpaceWindowInstanceId): SpatialObjectId {
        val escaped = encodeRawBusinessId(base.id)
        return base.copy(
            id = "$INSTANCE_OBJECT_ID_PREFIX|b=${escaped.length}:$escaped|${encodeInstanceId(instance)}",
        )
    }

    /**
     * The bare business object behind an instance-bound object id, or the object itself when the
     * id carries no instance binding. An id is unwrapped only when the *whole* string passes the
     * strict v1 decode, so a malformed or trailing-garbage encoding (`sw-inst/v1|b=16:…|junk`)
     * is returned unchanged and stays unusable instead of being read as a business id.
     */
    fun baseObjectId(objectId: SpatialObjectId): SpatialObjectId =
        decodeInstanceObjectId(objectId.id)?.let { objectId.copy(id = it.first) }
            ?: decodeRawObjectId(objectId.id)?.let { objectId.copy(id = it) }
            ?: objectId

    /**
     * Strict `sw-raw/v1` decode: the escaped raw business id, or `null` when the string is not a
     * complete, canonical escape. The length must be a canonical ASCII decimal, the whole string
     * must be consumed and the unwrapped id must not be blank. An escape is only legitimate for an
     * id that would otherwise claim a reserved namespace, so a manually wrapped plain id is
     * non-canonical; an inner control/format/unassigned/private-use/invisible/lone-surrogate code
     * point is never unwrapped either.
     */
    private fun decodeRawObjectId(id: String): String? {
        val prefix = "$RAW_OBJECT_ID_PREFIX|b="
        if (!id.startsWith(prefix)) return null
        val lengthEnd = id.indexOf(':', prefix.length)
        if (lengthEnd < prefix.length) return null
        val length = parseCanonicalDecimal(id.substring(prefix.length, lengthEnd)) ?: return null
        val start = lengthEnd + 1
        if (length > (id.length - start).toLong()) return null
        val end = start + length.toInt()
        if (end != id.length) return null
        val inner = id.substring(start, end)
        if (inner.isBlank()) return null
        if (!claimsReservedNamespaceString(inner)) return null
        if (hasUnsafeCodePoint(inner, structural = false)) return null
        return inner
    }

    /**
     * Five-part instance identity carried by an instance-bound object id, or `null` for a bare
     * business id. Never guesses: an unparseable or ambiguous encoding yields `null`.
     */
    fun instanceOf(objectId: SpatialObjectId): SpaceWindowInstanceId? =
        decodeInstanceObjectId(objectId.id)?.second

    /**
     * Strict `sw-inst/v1` decode: `(base id, instance)`, or `null` when the string is not a
     * complete, canonical encoding.
     *
     * Every numeric field must be a canonical ASCII decimal bounded by the remaining string
     * (`Long` comparison, so an overflowing length can never index out of range), every marker
     * must start at its exact offset, all four fields plus the generation must be present and the
     * whole string must be consumed: no trailing garbage, no `+`/`-`, no padding, no non-ASCII
     * digit.
     */
    private fun decodeInstanceObjectId(id: String): Pair<String, SpaceWindowInstanceId>? {
        val prefix = "$INSTANCE_OBJECT_ID_PREFIX|b="
        if (!id.startsWith(prefix)) return null
        var index = prefix.length
        val baseLengthEnd = id.indexOf(':', index)
        if (baseLengthEnd < index) return null
        val baseLength = parseCanonicalDecimal(id.substring(index, baseLengthEnd)) ?: return null
        val baseStart = baseLengthEnd + 1
        if (baseLength > (id.length - baseStart).toLong()) return null
        val baseEnd = baseStart + baseLength.toInt()
        if (baseEnd >= id.length || id[baseEnd] != '|') return null
        val baseId = id.substring(baseStart, baseEnd)
        if (baseId.isBlank()) return null
        // The inner base id must be a safe business id: no control/format/unassigned/private-use/
        // invisible/lone-surrogate code point, and a base that itself claims a reserved namespace
        // is only legal once it is escaped as a canonical `sw-raw/v1` id.
        if (hasUnsafeCodePoint(baseId, structural = false)) return null
        if (claimsReservedNamespaceString(baseId) && decodeRawObjectId(baseId) == null) return null
        index = baseEnd + 1
        val fields = arrayOfNulls<String>(4)
        for (field in INSTANCE_FIELD_MARKERS.indices) {
            val marker = INSTANCE_FIELD_MARKERS[field]
            if (!id.startsWith(marker, index)) return null
            index += marker.length
            val lengthEnd = id.indexOf(':', index)
            if (lengthEnd < index) return null
            val length = parseCanonicalDecimal(id.substring(index, lengthEnd)) ?: return null
            val start = lengthEnd + 1
            if (length > (id.length - start).toLong()) return null
            val end = start + length.toInt()
            fields[field] = id.substring(start, end)
            index = end
            // Every encoded field, generation included, is separated by `|`.
            if (!id.startsWith("|", index)) return null
            index += 1
        }
        if (!id.startsWith("g=", index)) return null
        val generation = parseCanonicalDecimal(id.substring(index + 2)) ?: return null
        val deviceId = fields[0] ?: return null
        val screenId = fields[1] ?: return null
        val baseContainerId = fields[2] ?: return null
        val instanceTag = fields[3] ?: return null
        val instance = runCatching {
            SpaceWindowInstanceId(deviceId, screenId, baseContainerId, instanceTag, generation)
        }.getOrNull() ?: return null
        return baseId to instance
    }

    fun agentObjectId(agentId: String): SpatialObjectId =
        rawAgentObjectId(agentId).let { it.copy(id = encodeRawBusinessId(it.id)) }

    fun cinemaMediaObjectId(cinema: CinemaPlaybackState): SpatialObjectId? =
        rawCinemaMediaObjectId(cinema)?.let { it.copy(id = encodeRawBusinessId(it.id)) }

    private fun rawAgentObjectId(agentId: String): SpatialObjectId =
        SpatialObjectId(SpatialObjectKind.AGENT_SESSION, SOURCE_WORKSPACE, agentId)

    private fun rawCinemaMediaObjectId(cinema: CinemaPlaybackState): SpatialObjectId? {
        val sourceUrl = cinema.sourceUrl.trim()
        if (sourceUrl.isEmpty()) return null
        if (sourceUrl.any { it.isWhitespace() || it.isISOControl() }) return null
        return SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", sourceUrl)
    }

    /** Public, escaped business object of a container: never equal to any instance-bound id. */
    fun containerObjectId(state: WorkspaceState, containerId: String): SpatialObjectId? =
        rawContainerObjectId(state, containerId)?.let { it.copy(id = encodeRawBusinessId(it.id)) }

    /** Unescaped business object of a container; only [instanceObjectId] may consume it. */
    private fun rawContainerObjectId(state: WorkspaceState, containerId: String): SpatialObjectId? = when (containerId) {
        WorkspaceContainerId.MAIN_PLANAR ->
            state.agents.firstOrNull { it.id == state.activeAgentId }?.let { rawAgentObjectId(it.id) }

        WorkspaceContainerId.AUX_LOG_PLANAR ->
            SpatialObjectId(SpatialObjectKind.STREAM_TARGET, SOURCE_WORKSPACE, "stream-main")

        WorkspaceContainerId.CINEMA_PLAYER_PLANAR -> rawCinemaMediaObjectId(state.cinemaState)

        WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR -> {
            val url = state.dashboardWebUrl.trim()
            if (url.isEmpty()) null else SpatialObjectId(SpatialObjectKind.DASHBOARD, "web-panel", url)
        }

        WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR ->
            SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "devtools-console")

        WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC ->
            SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "asset-preview")

        else -> SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, SOURCE_WORKSPACE, containerId)
    }

    fun captureLayout(
        state: WorkspaceState,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    ): SpaceLayout {
        val safeBounds = SpaceLayoutBounds.safe(bounds)
        val sortedContainerIds = state.openWindowIds.filter { it.isNotBlank() }.sorted()
        val windows = mutableListOf<BoundWindow>()
        val usedObjectKeys = mutableSetOf<String>()
        for (containerId in sortedContainerIds) {
            // Same instance-aware binding as [captureInstanceLayout]: both capture paths must
            // produce the same object type for a window, so a checkpoint never loses its window.
            val objectId = instanceObjectId(state, containerId) ?: continue
            if (!objectId.isValid) continue
            if (!usedObjectKeys.add(objectId.stableKey)) continue
            val rect = if (containerId == WorkspaceContainerId.MAIN_PLANAR) {
                WindowRect(48, 48, safeBounds.width - 96, safeBounds.height - 96)
            } else {
                val cascade = (windows.size % 6) * 32
                WindowRect(
                    96 + cascade,
                    72 + cascade,
                    scaled(safeBounds.width, 2, 5),
                    scaled(safeBounds.height, 2, 3),
                )
            }.clamped(safeBounds)
            windows += BoundWindow(containerId, objectId, rect)
        }
        val primary = windows.firstOrNull { it.containerId == WorkspaceContainerId.MAIN_PLANAR }?.containerId
            ?: windows.firstOrNull()?.containerId
        val secondary = windows.firstOrNull { it.containerId != primary }?.containerId
        val wings = listOf(
            WingPanelState(WingSlotSide.LEFT, state.leftWingModule, null, state.leftWingVisible),
            WingPanelState(WingSlotSide.RIGHT, state.rightWingModule, null, state.rightWingVisible),
        )
        return SpaceLayout(
            bounds = safeBounds,
            windows = windows,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = wings,
            closedWindows = emptyList(),
        )
    }

    /**
     * Instance-isolated layout capture: every open container instance keeps its own business
     * object, so two instances of the same surface (or the same instance on another
     * device/screen/generation) are never merged into one window.
     */
    fun captureInstanceLayout(
        state: WorkspaceState,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
    ): SpaceLayout {
        val safeBounds = SpaceLayoutBounds.safe(bounds)
        val windows = mutableListOf<BoundWindow>()
        val seenContainers = mutableSetOf<String>()
        val seenObjectKeys = mutableSetOf<String>()
        for (containerId in state.openWindowIds.filter { it.isNotBlank() }.sorted()) {
            val instance = SpaceWindowInstanceId.parse(containerId) ?: continue
            val objectId = instanceObjectId(state, containerId) ?: continue
            if (!objectId.isValid) continue
            if (!seenContainers.add(containerId)) continue
            if (!seenObjectKeys.add(objectId.stableKey)) continue
            val cascade = (windows.size % 6) * 32
            val rect = if (instance.baseContainerId == WorkspaceContainerId.MAIN_PLANAR) {
                WindowRect(48, 48, safeBounds.width - 96, safeBounds.height - 96)
            } else {
                WindowRect(
                    96 + cascade,
                    72 + cascade,
                    scaled(safeBounds.width, 2, 5),
                    scaled(safeBounds.height, 2, 3),
                )
            }.clamped(safeBounds)
            windows += BoundWindow(containerId, objectId, rect)
        }
        val primary = windows.firstOrNull { it.containerId == WorkspaceContainerId.MAIN_PLANAR }?.containerId
            ?: windows.firstOrNull()?.containerId
        val secondary = windows.firstOrNull { it.containerId != primary }?.containerId
        return SpaceLayout(
            bounds = safeBounds,
            windows = windows,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = listOf(
                WingPanelState(WingSlotSide.LEFT, state.leftWingModule, null, state.leftWingVisible),
                WingPanelState(WingSlotSide.RIGHT, state.rightWingModule, null, state.rightWingVisible),
            ),
            closedWindows = emptyList(),
        )
    }

    fun captureInstanceSnapshot(
        state: WorkspaceState,
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        ttlMs: Long = SpaceLeaveSnapshotFactory.DEFAULT_TTL_MS,
        sceneId: String = state.activeEnvironmentPackId,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
        pendingDecision: PendingDecision? = null,
    ): SpaceSnapshot {
        val layout = captureInstanceLayout(state, bounds)
        return SpaceLeaveSnapshotFactory.capture(
            snapshotId = snapshotId,
            trigger = trigger,
            sceneId = sceneId,
            nowMs = nowMs,
            ttlMs = ttlMs,
            layout = layout,
            selectedObject = captureSelection(state),
            playback = capturePlayback(state, layout),
            pendingDecision = pendingDecision,
        )
    }

    fun captureSelection(state: WorkspaceState): SpatialObjectId? =
        state.agents.firstOrNull { it.id == state.activeAgentId }?.let { agentObjectId(it.id) }

    /**
     * Playback checkpoint for the single cinema window of [layout]. The checkpoint object is the
     * very object bound to that window, so an offline restore can match it again. Two cinema
     * instances share one telemetry source and carry no container evidence: the checkpoint is
     * dropped instead of guessed onto the lexicographically first instance.
     */
    /**
     * Playback checkpoint for the single cinema window of the runtime layout. Explicit
     * single-argument overload: the JVM descriptor `capturePlayback(WorkspaceState)` is part of
     * the v1 baseline ABI and must never be replaced by a defaulted two-argument method.
     */
    fun capturePlayback(state: WorkspaceState): PlaybackCheckpoint? =
        capturePlayback(state, captureLayout(state))

    /**
     * Playback checkpoint for the single cinema window of [layout], which must describe the very
     * runtime [state]: exactly one cinema window open, the matching window present in that layout,
     * bound to a usable media object whose business id is exactly the runtime media source. A
     * stale, wrong-source, empty or dual-cinema layout yields `null` instead of a checkpoint that
     * would hand another window another object's progress.
     */
    fun capturePlayback(state: WorkspaceState, layout: SpaceLayout): PlaybackCheckpoint? {
        val media = cinemaMediaObjectId(state.cinemaState) ?: return null
        // A forged layout is never a source of truth for playback progress.
        if (!layout.isValidStructure) return null
        // Every open container must be a legal, parseable instance id: an unparseable cinema
        // container (unsafe code point, empty tag, ambiguous tag) could hide a second cinema
        // window, so it fails closed instead of being silently ignored.
        for (containerId in state.openWindowIds) {
            if (!isValidStructuralId(containerId) || SpaceWindowInstanceId.parse(containerId) == null) return null
        }
        val openIds = state.openWindowIds.filter { it.isNotBlank() }
        if (openIds.isEmpty()) return null
        val openCinema = openIds.filter {
            SpaceWindowInstanceId.parse(it)?.baseContainerId == WorkspaceContainerId.CINEMA_PLAYER_PLANAR
        }
        if (openCinema.size != 1) return null
        val window = layout.windows.singleOrNull {
            SpaceWindowInstanceId.parse(it.containerId)?.baseContainerId == WorkspaceContainerId.CINEMA_PLAYER_PLANAR
        } ?: return null
        if (window.containerId !in openIds) return null
        if (window.objectId.kind != SpatialObjectKind.MEDIA_ASSET) return null
        // The window's object must be a well-formed, canonical encoding bound to this very
        // container's instance: no malformed namespace, no non-canonical wrapper, no bare object
        // on a tagged window and no cross-instance binding.
        if (!isWellFormedObjectId(window.objectId)) return null
        if (!objectBindingMatchesContainer(window.containerId, window.objectId)) return null
        if (!window.objectId.isUsableMedia) return null
        if (window.objectId.source != media.source) return null
        if (baseObjectId(window.objectId).id != media.id) return null
        return PlaybackCheckpoint.fromCinema(state.cinemaState, window.objectId)
    }

    fun captureSnapshot(
        state: WorkspaceState,
        snapshotId: String,
        trigger: SpaceLeaveTrigger,
        nowMs: Long,
        ttlMs: Long = SpaceLeaveSnapshotFactory.DEFAULT_TTL_MS,
        sceneId: String = state.activeEnvironmentPackId,
        bounds: SpaceLayoutBounds = SpaceLayoutBounds(),
        pendingDecision: PendingDecision? = null,
    ): SpaceSnapshot {
        val layout = captureLayout(state, bounds)
        return SpaceLeaveSnapshotFactory.capture(
            snapshotId = snapshotId,
            trigger = trigger,
            sceneId = sceneId,
            nowMs = nowMs,
            ttlMs = ttlMs,
            layout = layout,
            selectedObject = captureSelection(state),
            playback = capturePlayback(state, layout),
            pendingDecision = pendingDecision,
        )
    }
}

/**
 * Identity of a single window instance: device, screen, base container, instance tag and
 * generation. Container ids follow the OS format `baseId:tag`; an untagged id is the base
 * instance. Identity is structural (never a display title or list index), so a window on
 * another device/screen or from another generation cannot be matched to this one.
 */
data class SpaceWindowInstanceId(
    val deviceId: String,
    val screenId: String,
    val baseContainerId: String,
    val instanceTag: String,
    val generation: Long,
) {
    init {
        require(isValidStructuralId(deviceId)) { "deviceId must be non-blank without whitespace or control characters" }
        require(isValidStructuralId(screenId)) { "screenId must be non-blank without whitespace or control characters" }
        require(isValidStructuralId(baseContainerId) && !baseContainerId.contains(SEPARATOR)) {
            "baseContainerId must be non-blank, without whitespace, control characters or ':'"
        }
        require(!hasUnsafeCodePoint(instanceTag, structural = true)) {
            "instanceTag must not contain whitespace, control, format, mark or invisible characters"
        }
        require(!instanceTag.contains(SEPARATOR)) { "instanceTag must not contain ':'" }
        require(generation >= 0L) { "generation must not be negative" }
    }

    val isValid: Boolean
        get() = true

    /** Next generation of the same device/screen/base/tag; saturates instead of overflowing. */
    fun nextGeneration(): SpaceWindowInstanceId = copy(generation = saturatingAdd(generation, 1L))

    private val SEPARATOR get() = SpaceWorkspaceBridge.INSTANCE_TAG_SEPARATOR

    /** Container id in the OS format; the base instance keeps its bare base id. */
    val containerId: String
        get() = if (instanceTag.isEmpty()) {
            baseContainerId
        } else {
            "$baseContainerId${SpaceWorkspaceBridge.INSTANCE_TAG_SEPARATOR}$instanceTag"
        }

    val stableKey: String
        get() = listOf(
            encodeSpaceField(deviceId),
            encodeSpaceField(screenId),
            encodeSpaceField(baseContainerId),
            encodeSpaceField(instanceTag),
            generation.toString(),
        ).joinToString("|")

    /** Another generation of the same device/screen/base/tag is a different window instance. */
    fun sameInstance(other: SpaceWindowInstanceId): Boolean =
        isValid && other.isValid &&
            deviceId == other.deviceId &&
            screenId == other.screenId &&
            baseContainerId == other.baseContainerId &&
            instanceTag == other.instanceTag &&
            generation == other.generation

    companion object {
        const val DEFAULT_DEVICE_ID = "device:local"
        const val DEFAULT_SCREEN_ID = "screen:primary"

        fun parse(
            containerId: String,
            deviceId: String = DEFAULT_DEVICE_ID,
            screenId: String = DEFAULT_SCREEN_ID,
            generation: Long = 0L,
        ): SpaceWindowInstanceId? {
            if (containerId.isBlank()) return null
            val separator = SpaceWorkspaceBridge.INSTANCE_TAG_SEPARATOR
            val separatorIndex = containerId.indexOf(separator)
            val base: String
            val tag: String
            if (separatorIndex < 0) {
                base = containerId
                tag = ""
            } else {
                base = containerId.substring(0, separatorIndex)
                tag = containerId.substring(separatorIndex + separator.length)
                // `base:` is never the bare base instance and a second separator makes the
                // instance ambiguous: both fail closed instead of collapsing onto another id.
                if (tag.isEmpty() || tag.contains(separator)) return null
            }
            if (base.isBlank()) return null
            return runCatching { SpaceWindowInstanceId(deviceId, screenId, base, tag, generation) }.getOrNull()
        }
    }
}

/**
 * Control authority captured before leaving: which holder drove which remote object in which
 * epoch. It is never part of a persisted snapshot and never restored.
 */
data class SpaceControlAuthority(
    val objectId: SpatialObjectId,
    val holderId: String,
    val epoch: Long,
) {
    init {
        require(isValidStructuralId(holderId)) { "holderId must be non-blank without whitespace or control characters" }
        require(epoch >= 0L) { "epoch must not be negative" }
    }

    val isValid: Boolean
        get() = objectId.isValid
}

/** Redacted summary of a dropped approval: the request id only, never the payload. */
data class DroppedDecisionSummary(val requestId: String) {
    init {
        require(isValidStructuralId(requestId)) { "requestId must be non-blank without whitespace or control characters" }
    }
}

/**
 * Offline restore result. Dropped control authority and approvals are reported as counts and
 * pure id summaries only: no live [SpaceControlAuthority] or [PendingDecision] reference is
 * handed back, so nothing can be replayed. An object is never listed as both offline and local.
 */
data class SpaceOfflineRestoreResult(
    val layout: SpaceLayout,
    val offlineObjects: List<SpatialObjectId>,
    val localObjects: List<SpatialObjectId>,
    val droppedAuthorityCount: Int,
    val droppedDecisionIds: List<DroppedDecisionSummary>,
    val playback: PlaybackCheckpoint? = null,
) {
    init {
        val offlineKeys = offlineObjects.map { it.stableKey }.toSet()
        require(localObjects.none { it.stableKey in offlineKeys }) { "offline and local object sets must not overlap" }
    }
}

/**
 * Offline restore contract (SPACE-04).
 *
 * - Remote-backed objects keep only their saved offline position; their content is never
 *   reported as live.
 * - Old control authority and old approval state are dropped, never retained and never
 *   replayed.
 * - Local objects stay bound and usable while offline.
 */
object SpaceOfflineRestore {
    /** Placeholder for a legacy request id that is not a safe structural id: never the original. */
    const val REDACTED_DECISION_ID = "redacted-decision"

    /** Bounded, separator-free whitelist for a legacy decision request id reported back. */
    private val SAFE_DECISION_ID = Regex("[A-Za-z0-9._:-]{1,128}")

    fun restore(
        snapshot: SpaceSnapshot,
        availableObjects: Set<SpatialObjectId>,
        priorAuthorities: List<SpaceControlAuthority> = emptyList(),
        bounds: SpaceLayoutBounds = snapshot.layout.bounds,
    ): SpaceOfflineRestoreResult {
        val safeBounds = SpaceLayoutBounds.safe(bounds)
        if (!snapshot.isComplete) {
            // Incomplete snapshots never restore a window: degrade to the safe default layout.
            return SpaceOfflineRestoreResult(
                layout = SpaceLayout.safeDefault(safeBounds),
                offlineObjects = emptyList(),
                localObjects = emptyList(),
                droppedAuthorityCount = priorAuthorities.count { it.isValid },
                droppedDecisionIds = decisionSummaries(snapshot),
            )
        }
        val availableKeys = availableObjects.map { it.stableKey }.toSet()
        val sanitized = SpaceLayoutOps.sanitizeForObjects(snapshot.layout, availableObjects)
        val windows = mutableListOf<BoundWindow>()
        val seenContainers = mutableSetOf<String>()
        val seenObjects = mutableSetOf<String>()
        val offline = mutableListOf<SpatialObjectId>()
        val local = mutableListOf<SpatialObjectId>()
        for (window in sanitized.windows) {
            if (!seenContainers.add(window.containerId)) continue
            if (!seenObjects.add(window.objectId.stableKey)) continue
            windows += window.copy(rect = window.rect.clamped(safeBounds))
            if (window.objectId.residency == SpaceObjectResidency.REMOTE) {
                offline += window.objectId
            } else {
                local += window.objectId
            }
        }
        val openIds = windows.map { it.containerId }.toSet()
        val primary = sanitized.primaryContainerId?.takeIf { it in openIds }
            ?: windows.firstOrNull()?.containerId
        val secondary = sanitized.secondaryContainerId?.takeIf { it in openIds && it != primary }
        val layout = SpaceLayout(
            bounds = safeBounds,
            windows = windows,
            primaryContainerId = primary,
            secondaryContainerId = secondary,
            wings = WingSlotSide.entries.map { side ->
                val wing = sanitized.wing(side)
                // Only remote/unreachable bindings are cleared; local objects stay bound.
                WingPanelState(
                    side,
                    wing.module,
                    wing.objectId?.takeIf { it.residency == SpaceObjectResidency.LOCAL },
                    wing.open,
                )
            },
            closedWindows = emptyList(),
        )
        val openObjectKeys = windows.map { it.objectId.stableKey }.toSet()
        val playback = snapshot.playback?.takeIf {
            it.isValid &&
                isWellFormedObjectId(it.objectId) &&
                it.objectId.stableKey in openObjectKeys &&
                it.objectId.isUsableMedia
        }
        return SpaceOfflineRestoreResult(
            layout = layout,
            offlineObjects = offline,
            localObjects = local,
            droppedAuthorityCount = priorAuthorities.count { it.isValid },
            droppedDecisionIds = decisionSummaries(snapshot),
            playback = playback,
        )
    }

    /**
     * Redacted decision summaries for both the complete and the degraded path. A legacy v1
     * request id is reported verbatim only when it is a short, safe token: 1..128 characters
     * from `[A-Za-z0-9._:-]`. Anything else — whitespace, control or format characters, separators
     * such as `|` / `%` / `;` / `=`, or an overlong id — is replaced by a placeholder: restore
     * never throws, never leaks the original value and never lets a legacy id smuggle structure
     * into a log or a downstream consumer.
     */
    private fun decisionSummaries(snapshot: SpaceSnapshot): List<DroppedDecisionSummary> {
        val decision = snapshot.pendingDecision?.takeIf { it.isValid } ?: return emptyList()
        val requestId = decision.requestId.takeIf { SAFE_DECISION_ID.matches(it) } ?: REDACTED_DECISION_ID
        return listOf(DroppedDecisionSummary(requestId))
    }
}

private fun isDefaultCinemaTelemetry(cinema: CinemaPlaybackState): Boolean {
    val defaults = CinemaPlaybackState()
    return cinema.positionMs == defaults.positionMs && cinema.durationMs == defaults.durationMs
}

private fun encodeSpaceField(value: String): String {
    if (value.none { it == '%' || it == '|' || it == '\n' || it == '\r' }) return value
    val builder = StringBuilder(value.length + 8)
    for (ch in value) {
        when (ch) {
            '%' -> builder.append("%25")
            '|' -> builder.append("%7C")
            '\n' -> builder.append("%0A")
            '\r' -> builder.append("%0D")
            else -> builder.append(ch)
        }
    }
    return builder.toString()
}

private fun decodeSpaceField(value: String): String? {
    if (!value.contains('%')) return value
    val builder = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val ch = value[index]
        if (ch != '%') {
            builder.append(ch)
            index += 1
            continue
        }
        if (index + 2 >= value.length) return null
        val hex = value.substring(index + 1, index + 3).uppercase(Locale.US)
        when (hex) {
            "25" -> builder.append('%')
            "7C" -> builder.append('|')
            "0A" -> builder.append('\n')
            "0D" -> builder.append('\r')
            else -> return null
        }
        index += 3
    }
    return builder.toString()
}

private fun decodeObjectId(kindRaw: String, sourceRaw: String, idRaw: String): SpatialObjectId? {
    val kind = SpatialObjectKind.entries.firstOrNull { it.name == kindRaw } ?: return null
    val source = decodeSpaceField(sourceRaw) ?: return null
    val id = decodeSpaceField(idRaw) ?: return null
    val objectId = SpatialObjectId(kind, source, id)
    return objectId.takeIf { it.isValid }
}
