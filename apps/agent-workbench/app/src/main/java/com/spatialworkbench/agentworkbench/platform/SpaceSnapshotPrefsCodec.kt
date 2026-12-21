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
 */
object SpaceSnapshotPrefsCodec {
    const val VERSION: Int = 1
    const val KEY_VERSION: String = "space_snapshot_schema_version"
    const val KEY_PAYLOAD: String = "space_snapshot_payload"

    fun encode(snapshot: SpaceSnapshot): String = SpaceSnapshotCodec.encode(snapshot)

    fun decode(version: Int?, payload: String?): SpaceSnapshotLoadResult {
        if (version == null && payload.isNullOrEmpty()) return SpaceSnapshotLoadResult.Absent
        if (version == null) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)
        if (version != VERSION) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.UNSUPPORTED_VERSION)
        if (payload.isNullOrBlank()) return SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.EMPTY)
        return when (val decoded = SpaceSnapshotCodec.decode(payload)) {
            is SpaceSnapshotDecodeResult.Decoded ->
                if (decoded.snapshot.isComplete) {
                    SpaceSnapshotLoadResult.Loaded(decoded.snapshot)
                } else {
                    SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.INVALID_STRUCTURE)
                }

            is SpaceSnapshotDecodeResult.Degraded ->
                SpaceSnapshotLoadResult.Degraded(decoded.reason)
        }
    }
}
