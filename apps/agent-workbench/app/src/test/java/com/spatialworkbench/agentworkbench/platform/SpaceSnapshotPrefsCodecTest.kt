package com.spatialworkbench.agentworkbench.platform

import android.content.SharedPreferences
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshotCodec
import com.spatialworkbench.agentworkbench.workspace.SpaceWorkspaceBridge
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceSnapshotPrefsCodecTest {
    private val nowMs = 2_000_000L

    private fun sampleSnapshot(): SpaceSnapshot {
        var state = WorkspaceState.initial().copy(
            openWindowIds = setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            ),
            rightWingModule = com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule.TELEMETRY_SUMMARY,
            cinemaState = CinemaPlaybackState(
                isPlaying = true,
                positionMs = 3_200L,
                durationMs = 8_000L,
                sourceUrl = "https://cdn.example.test/persist.mp4",
            ),
        )
        state = WorkspaceReducer.reduce(
            state,
            WorkspaceAction.OpenAuxWindow(
                containerId = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
                form = com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm.PLANAR,
            ),
        )
        return SpaceWorkspaceBridge.captureSnapshot(
            state = state,
            snapshotId = "leave-prefs-1",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = nowMs,
        )
    }

    @Test
    fun roundTripPreservesLayoutWingsSelectionAndPlayback() {
        val snapshot = sampleSnapshot()
        val prefs = FakeSharedPreferences()
        WorkspacePrefsStore.saveSpaceSnapshot(prefs, snapshot)
        val loaded = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(loaded is SpaceSnapshotLoadResult.Loaded)
        val restored = (loaded as SpaceSnapshotLoadResult.Loaded).snapshot
        assertEquals(snapshot, restored)
        assertEquals(3_200L, restored.playback!!.positionMs)
        assertTrue(restored.playback!!.wasPlaying)
        assertEquals(
            WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
            restored.layout.windows.first { it.containerId == WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR }.containerId,
        )
        assertEquals(
            com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule.TELEMETRY_SUMMARY,
            restored.layout.wing(com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide.RIGHT).module,
        )
    }

    @Test
    fun corruptPayloadDegradesWithoutThrowingOrMutatingOtherPreferences() {
        val prefs = FakeSharedPreferences(
            mapOf(
                "language" to "ENGLISH",
                SpaceSnapshotPrefsCodec.KEY_VERSION to SpaceSnapshotPrefsCodec.VERSION,
                SpaceSnapshotPrefsCodec.KEY_PAYLOAD to "{not-valid-space-snapshot",
            ),
        )
        val result = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(result is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.MALFORMED, (result as SpaceSnapshotLoadResult.Degraded).reason)
        assertEquals("ENGLISH", prefs.getString("language", null))
        assertEquals("{not-valid-space-snapshot", prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null))
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun unsupportedVersionIsRejectedFailClosed() {
        val prefs = FakeSharedPreferences(
            mapOf(
                SpaceSnapshotPrefsCodec.KEY_VERSION to SpaceSnapshotPrefsCodec.VERSION + 1,
                SpaceSnapshotPrefsCodec.KEY_PAYLOAD to SpaceSnapshotCodec.encode(sampleSnapshot()),
            ),
        )
        val result = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(result is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.UNSUPPORTED_VERSION, (result as SpaceSnapshotLoadResult.Degraded).reason)
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun missingPayloadOrMissingVersionDegradesWithoutTouchingPrefs() {
        val missingPayload = FakeSharedPreferences(
            mapOf(SpaceSnapshotPrefsCodec.KEY_VERSION to SpaceSnapshotPrefsCodec.VERSION),
        )
        val payloadResult = WorkspacePrefsStore.loadSpaceSnapshot(missingPayload)
        assertTrue(payloadResult is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.EMPTY, (payloadResult as SpaceSnapshotLoadResult.Degraded).reason)

        val missingVersion = FakeSharedPreferences(
            mapOf(SpaceSnapshotPrefsCodec.KEY_PAYLOAD to SpaceSnapshotCodec.encode(sampleSnapshot())),
        )
        val versionResult = WorkspacePrefsStore.loadSpaceSnapshot(missingVersion)
        assertTrue(versionResult is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.MALFORMED, (versionResult as SpaceSnapshotLoadResult.Degraded).reason)
    }

    @Test
    fun absentKeysReturnAbsent() {
        val prefs = FakeSharedPreferences(mapOf("language" to "CHINESE"))
        assertEquals(SpaceSnapshotLoadResult.Absent, WorkspacePrefsStore.loadSpaceSnapshot(prefs))
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun incompleteSnapshotIsNeverPersistedOverExistingSnapshot() {
        val valid = sampleSnapshot()
        val prefs = FakeSharedPreferences()
        WorkspacePrefsStore.saveSpaceSnapshot(prefs, valid)
        val payloadAfterValid = prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null)
        val editsAfterValid = prefs.editCount

        WorkspacePrefsStore.saveSpaceSnapshot(prefs, valid.copy(snapshotId = "   "))
        assertEquals(payloadAfterValid, prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null))
        assertEquals(editsAfterValid, prefs.editCount)
        val loaded = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(loaded is SpaceSnapshotLoadResult.Loaded)
    }

    @Test
    fun incompletePayloadDegradesToInvalidStructure() {
        val payload = SpaceSnapshotCodec.encode(sampleSnapshot().copy(expiresAtMs = nowMs - 1L))
        val prefs = FakeSharedPreferences(
            mapOf(
                SpaceSnapshotPrefsCodec.KEY_VERSION to SpaceSnapshotPrefsCodec.VERSION,
                SpaceSnapshotPrefsCodec.KEY_PAYLOAD to payload,
            ),
        )
        val result = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(result is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.INVALID_STRUCTURE, (result as SpaceSnapshotLoadResult.Degraded).reason)
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun saveDoesNotTouchOtherPreferenceKeys() {
        val prefs = FakeSharedPreferences(
            mapOf(
                "language" to "CHINESE",
                "env_pack_id" to "aurora-alpine",
                "left_wing_module" to "AGENT_QUEUE",
            ),
        )
        WorkspacePrefsStore.saveSpaceSnapshot(prefs, sampleSnapshot())
        assertEquals("CHINESE", prefs.getString("language", null))
        assertEquals("aurora-alpine", prefs.getString("env_pack_id", null))
        assertEquals("AGENT_QUEUE", prefs.getString("left_wing_module", null))
        assertEquals(SpaceSnapshotPrefsCodec.VERSION, prefs.getInt(SpaceSnapshotPrefsCodec.KEY_VERSION, -1))
        assertFalse(prefs.getAll().isEmpty())
        assertNotNull(prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null))
    }

    @Test
    fun wrongTypeStoredVersionDegradesInsteadOfCrashing() {
        val prefs = FakeSharedPreferences(
            mapOf(
                SpaceSnapshotPrefsCodec.KEY_VERSION to "not-an-int",
                SpaceSnapshotPrefsCodec.KEY_PAYLOAD to SpaceSnapshotCodec.encode(sampleSnapshot()),
            ),
        )
        val result = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(result is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.MALFORMED, (result as SpaceSnapshotLoadResult.Degraded).reason)
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun wrongTypeStoredPayloadDegradesInsteadOfCrashing() {
        val prefs = FakeSharedPreferences(
            mapOf(
                "language" to "CHINESE",
                SpaceSnapshotPrefsCodec.KEY_VERSION to SpaceSnapshotPrefsCodec.VERSION,
                SpaceSnapshotPrefsCodec.KEY_PAYLOAD to 42,
            ),
        )
        val result = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(result is SpaceSnapshotLoadResult.Degraded)
        assertEquals(SpaceDecodeFailure.MALFORMED, (result as SpaceSnapshotLoadResult.Degraded).reason)
        assertEquals("CHINESE", prefs.getString("language", null))
        assertEquals(42, prefs.getAll()[SpaceSnapshotPrefsCodec.KEY_PAYLOAD])
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun prefsWrapperSavesAndLoadsThroughFakeSharedPreferences() {
        val prefs = FakeSharedPreferences()
        WorkspacePrefsStore.saveSpaceSnapshot(prefs, sampleSnapshot())
        val decoded = SpaceSnapshotPrefsCodec.decode(
            prefs.getInt(SpaceSnapshotPrefsCodec.KEY_VERSION, -1),
            prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null),
        )
        assertTrue(decoded is SpaceSnapshotLoadResult.Loaded)
        assertEquals("leave-prefs-1", (decoded as SpaceSnapshotLoadResult.Loaded).snapshot.snapshotId)
        assertNull(SpaceSnapshotPrefsCodec.decode(null, null).let { it as? SpaceSnapshotLoadResult.Loaded })
    }

    private class FakeSharedPreferences(
        initial: Map<String, Any?> = emptyMap(),
    ) : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>(initial)
        var editCount: Int = 0
            private set

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        override fun getString(key: String, defValue: String?): String? {
            val value = values[key] ?: return defValue
            return value as? String ?: throw ClassCastException("$key is ${value.javaClass.name}")
        }

        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? {
            val value = values[key]
            return if (value is Set<*>) value.filterIsInstance<String>().toMutableSet() else defValues
        }

        override fun getInt(key: String, defValue: Int): Int =
            if (values.containsKey(key)) values[key] as Int else defValue

        override fun getLong(key: String, defValue: Long): Long =
            if (values.containsKey(key)) values[key] as Long else defValue

        override fun getFloat(key: String, defValue: Float): Float =
            if (values.containsKey(key)) values[key] as Float else defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            if (values.containsKey(key)) values[key] as Boolean else defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = FakeEditor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class FakeEditor : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private var clearRequested = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { staged[key] = value }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { staged[key] = values }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }

            override fun remove(key: String): SharedPreferences.Editor = apply { staged[key] = REMOVED }

            override fun clear(): SharedPreferences.Editor = apply { clearRequested = true }

            override fun commit(): Boolean {
                applyChanges()
                return true
            }

            override fun apply() {
                applyChanges()
            }

            private fun applyChanges() {
                editCount += 1
                if (clearRequested) values.clear()
                staged.forEach { (key, value) ->
                    if (value === REMOVED) values.remove(key) else values[key] = value
                }
            }
        }

        private companion object {
            val REMOVED = Any()
        }
    }
}
