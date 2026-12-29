package com.spatialworkbench.agentworkbench.platform

import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshotCodec
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshotDecodeResult

/**
 * Result of loading a persisted leave snapshot. Missing storage is [Absent]; corrupt, legacy or
 * incomplete records fail closed to [Degraded] without touching any other preference.
 */
sealed interface SpaceSnapshotLoadResult {
    data object Absent : SpaceSnapshotLoadResult
    data class Loaded(val snapshot: SpaceSnapshot) : SpaceSnapshotLoadResult
    data class Degraded(val reason: SpaceDecodeFailure) : SpaceSnapshotLoadResult
}

/**
 * Versioned wrapper around [SpaceSnapshotCodec]. The stored schema version is kept in its own
 * preference key so an older/newer snapshot can never be reinterpreted as the current format.
 *
 * Every failure mode maps to [SpaceSnapshotLoadResult.Degraded]: a missing or foreign version
 * key, a blank, truncated, oversized or malformed payload, a payload whose embedded schema line
 * disagrees with the stored version, and any exception raised by the payload parser. Decode never
 * throws, so a damaged record can only cost the leave snapshot, never the workspace.
 */
object SpaceSnapshotPrefsCodec {
    const val VERSION: Int = 1
    const val KEY_VERSION: String = "space_snapshot_schema_version"
    const val KEY_PAYLOAD: String = "space_snapshot_payload"

    /**
     * Upper bound for a stored payload, counted in UTF-8 bytes of the final v1 record. A v1
     * snapshot is a few KiB; anything past this is corruption and is rejected before the line
     * parser runs on it. Bytes, not `String.length`: a record padded with multi-byte characters
     * (`é`, `汉`, `🚲`) is exactly as oversized on disk as one padded with ASCII.
     */
    const val MAX_PAYLOAD_BYTES: Int = 1 shl 20

    /**
     * Encodes a snapshot, rejecting exactly what [decode] would refuse to read back. The size
     * bound is enforced on both sides so an oversized record can never overwrite a readable
     * snapshot and then degrade on the next load. Rejection throws before the caller stages the
     * value, so a partially staged edit is never applied.
     */
    fun encode(snapshot: SpaceSnapshot): String {
        if (!hasSafeIdentity(snapshot)) {
            throw IllegalArgumentException("space snapshot identity is not encodable")
        }
        val payload = SpaceSnapshotCodec.encode(snapshot)
        require(payload.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) {
            "space snapshot payload exceeds $MAX_PAYLOAD_BYTES UTF-8 bytes"
        }
        require(!hasOutOfBoundsRawRect(payload)) {
            "space snapshot geometry is outside the stored bounds"
        }
        return payload
    }

    fun decode(version: Int?, payload: String?): SpaceSnapshotLoadResult {
        if (version == null && payload.isNullOrEmpty()) return SpaceSnapshotLoadResult.Absent
        if (version == null) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)
        if (version != VERSION) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.UNSUPPORTED_VERSION)
        if (payload.isNullOrBlank()) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.EMPTY)
        if (payload.toByteArray(Charsets.UTF_8).size > MAX_PAYLOAD_BYTES) {
            return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)
        }
        if (hasOutOfBoundsRawRect(payload)) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)
        val decoded = runCatching { SpaceSnapshotCodec.decode(payload) }
            .getOrElse { return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED) }
        return when (decoded) {
            is SpaceSnapshotDecodeResult.Decoded -> when {
                !decoded.snapshot.isComplete ->
                    SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.INVALID_STRUCTURE)

                !hasSafeIdentity(decoded.snapshot) ->
                    SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)

                else -> SpaceSnapshotLoadResult.Loaded(decoded.snapshot)
            }

            is SpaceSnapshotDecodeResult.Degraded ->
                SpaceSnapshotLoadResult.Degraded(decoded.reason)
        }
    }

    /**
     * Identity fields must be plain, non-blank text: no NUL, no C0/C1/DEL control character
     * (including `U+0085` NEXT LINE) and no unpaired UTF-16 surrogate code unit; a pending
     * decision digest must be a strict 64-character lowercase hex SHA-256.
     */
    private fun hasSafeIdentity(snapshot: SpaceSnapshot): Boolean {
        if (!isSafeIdentityText(snapshot.snapshotId) || !isSafeIdentityText(snapshot.sceneId)) return false
        val identities = buildList {
            snapshot.pendingDecision?.let { add(it.requestId) }
            snapshot.selectedObject?.let { add(it.source); add(it.id) }
            snapshot.playback?.objectId?.let { add(it.source); add(it.id) }
            snapshot.layout.windows.forEach { add(it.containerId); add(it.objectId.source); add(it.objectId.id) }
            snapshot.layout.closedWindows.forEach { add(it.containerId); add(it.objectId.source); add(it.objectId.id) }
            snapshot.layout.wings.forEach { wing -> wing.objectId?.let { add(it.source); add(it.id) } }
        }
        if (identities.any { !isSafeIdentityText(it) }) return false
        val decision = snapshot.pendingDecision ?: return true
        return decision.requestId.isNotBlank() && isStrictSha256Hex(decision.payloadSha256)
    }

    private fun isStrictSha256Hex(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    private fun isSafeIdentityText(value: String): Boolean =
        value.isNotBlank() && !hasUnsafeChars(value)

    private fun hasUnsafeChars(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (Character.isISOControl(ch)) return true
            if (ch.isHighSurrogate()) {
                val next = value.getOrNull(index + 1)
                if (next == null || !next.isLowSurrogate()) return true
                index += 2
                continue
            }
            if (ch.isLowSurrogate()) return true
            index += 1
        }
        return false
    }

    /**
     * Raw geometry guard. [SpaceLayoutCodec] clamps every parsed rect into the stored bounds, so
     * a rect that was never inside them (`x = -1`, `x = 1921`, `Int.MAX_VALUE`) would come back
     * as a plausible clamped window. The raw record is therefore checked before decoding: any
     * window or closed-window rect must be non-negative, positive-sized and fully inside the
     * stored bounds. Unparsable numbers are left to the payload parser, which fails closed.
     */
    private fun hasOutOfBoundsRawRect(payload: String): Boolean {
        val layoutField = payload.lineSequence()
            .map { it.trimEnd('\r') }
            .firstOrNull { it.startsWith("layout|") }
            ?.substringAfter("layout|")
            ?.let(::unescapeSpaceField)
            ?: return false
        var boundsWidth = -1L
        var boundsHeight = -1L
        val rects = mutableListOf<List<String>>()
        for (line in layoutField.split('\n')) {
            val parts = line.trimEnd('\r').split("|")
            when (parts.firstOrNull()) {
                "bounds" -> if (parts.size == 5) {
                    boundsWidth = parts[1].toLongOrNull() ?: -1L
                    boundsHeight = parts[2].toLongOrNull() ?: -1L
                }

                "window" -> if (parts.size == 9) rects += parts
                "closed" -> if (parts.size == 10) rects += parts
            }
        }
        if (boundsWidth <= 0L || boundsHeight <= 0L) return false
        return rects.any { parts ->
            val x = parts[5].toLongOrNull() ?: return@any false
            val y = parts[6].toLongOrNull() ?: return@any false
            val width = parts[7].toLongOrNull() ?: return@any false
            val height = parts[8].toLongOrNull() ?: return@any false
            x < 0L || y < 0L || width <= 0L || height <= 0L ||
                x + width > boundsWidth || y + height > boundsHeight
        }
    }

    /** Mirrors the private v1 field escaping (`%25`, `%7C`, `%0A`, `%0D`); unknown escapes stay raw. */
    private fun unescapeSpaceField(value: String): String {
        if (!value.contains('%')) return value
        val builder = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch != '%' || index + 2 >= value.length) {
                builder.append(ch)
                index += 1
                continue
            }
            when (value.substring(index + 1, index + 3).uppercase()) {
                "25" -> builder.append('%')
                "7C" -> builder.append('|')
                "0A" -> builder.append('\n')
                "0D" -> builder.append('\r')
                else -> builder.append(ch).also { index -= 2 }
            }
            index += 3
        }
        return builder.toString()
    }
}
