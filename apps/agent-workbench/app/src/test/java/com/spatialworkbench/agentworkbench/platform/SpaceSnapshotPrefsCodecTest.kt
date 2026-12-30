package com.spatialworkbench.agentworkbench.platform

import android.content.SharedPreferences
import com.spatialworkbench.agentworkbench.workspace.CinemaPlaybackState
import com.spatialworkbench.agentworkbench.workspace.PendingDecision
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceLeaveTrigger
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshotCodec
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectKind
import com.spatialworkbench.agentworkbench.workspace.SpatialObjectId
import com.spatialworkbench.agentworkbench.workspace.SpaceWorkspaceBridge
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import com.spatialworkbench.agentworkbench.spatialkit.SpaceLayoutLifecycleCoordinator
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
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

    // --- Fixed v1 fixture: the persisted format must keep decoding byte-for-byte. ---

    /**
     * Hand-written `space-snapshot/v1` record. It is never produced by the encoder under test so
     * any change to the v1 payload grammar (field order, escaping, nested layout encoding) shows
     * up as a diff here instead of silently orphaning what devices already have stored.
     */
    private fun fixedV1Fixture(): String = listOf(
        "space-snapshot/v1",
        "snapshot|leave-fixture-v1",
        "trigger|BACKGROUND",
        "scene|aurora_alpine",
        "captured|1700000000000",
        "expires|1700001800000",
        "selected|obj|AGENT_SESSION|workspace|architect",
        "playback|obj|MEDIA_ASSET|cinema-url|https://cdn.example.test/fixture.mp4|3200|8000|true",
        "pending|none",
        "layout|space-layout/v1%0A" +
            "bounds%7C1920%7C1080%7C320%7C240%0A" +
            "primary%7Cworkbench_main_planar%0A" +
            "secondary%7Cworkbench_devtools_planar%0A" +
            "window%7Cworkbench_main_planar%7CAGENT_SESSION%7Cworkspace%7Carchitect%7C48%7C48%7C1824%7C984%0A" +
            "window%7Cworkbench_devtools_planar%7CTOOL_SURFACE%7Cbuiltin%7Cdevtools-console%7C96%7C72%7C768%7C720%0A" +
            "wing%7CLEFT%7CAGENT_QUEUE%7Ctrue%7Cnone%7C-%7C-%7C-%0A" +
            "wing%7CRIGHT%7CTELEMETRY_SUMMARY%7Cfalse%7Cnone%7C-%7C-%7C-",
    ).joinToString("\n")

    private fun fixtureLines(): List<String> = fixedV1Fixture().split('\n')

    private fun prefsWithPayload(payload: String?, version: Any? = SpaceSnapshotPrefsCodec.VERSION): FakeSharedPreferences =
        FakeSharedPreferences(
            mapOf(
                "language" to "CHINESE",
                SpaceSnapshotPrefsCodec.KEY_VERSION to version,
                SpaceSnapshotPrefsCodec.KEY_PAYLOAD to payload,
            ),
        )

    private fun assertDegraded(result: SpaceSnapshotLoadResult, reason: SpaceDecodeFailure? = null) {
        assertTrue("expected Degraded but was $result", result is SpaceSnapshotLoadResult.Degraded)
        if (reason != null) {
            assertEquals(reason, (result as SpaceSnapshotLoadResult.Degraded).reason)
        }
    }

    @Test
    fun fixedV1FixtureDecodesIdenticallyAndReencodesByteForByte() {
        val fixture = fixedV1Fixture()
        assertEquals(10, fixtureLines().size)
        val result = SpaceSnapshotPrefsCodec.decode(SpaceSnapshotPrefsCodec.VERSION, fixture)
        assertTrue(result is SpaceSnapshotLoadResult.Loaded)
        val snapshot = (result as SpaceSnapshotLoadResult.Loaded).snapshot
        assertTrue(snapshot.isComplete)
        assertEquals("leave-fixture-v1", snapshot.snapshotId)
        assertEquals(SpaceLeaveTrigger.BACKGROUND, snapshot.trigger)
        assertEquals("aurora_alpine", snapshot.sceneId)
        assertEquals(1_700_000_000_000L, snapshot.capturedAtMs)
        assertEquals(1_700_001_800_000L, snapshot.expiresAtMs)
        assertEquals(SpatialObjectId(SpatialObjectKind.AGENT_SESSION, "workspace", "architect"), snapshot.selectedObject)
        assertNull(snapshot.pendingDecision)
        assertEquals(SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "https://cdn.example.test/fixture.mp4"), snapshot.playback!!.objectId)
        assertEquals(3_200L, snapshot.playback!!.positionMs)
        assertEquals(8_000L, snapshot.playback!!.durationMs)
        assertTrue(snapshot.playback!!.wasPlaying)
        assertEquals(
            listOf(WorkspaceContainerId.MAIN_PLANAR, WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR),
            snapshot.layout.windows.map { it.containerId },
        )
        assertEquals(WorkspaceContainerId.MAIN_PLANAR, snapshot.layout.primaryContainerId)
        assertEquals(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR, snapshot.layout.secondaryContainerId)
        assertEquals(WingSlotModule.AGENT_QUEUE, snapshot.layout.wing(WingSlotSide.LEFT).module)
        assertTrue(snapshot.layout.wing(WingSlotSide.LEFT).open)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, snapshot.layout.wing(WingSlotSide.RIGHT).module)
        assertFalse(snapshot.layout.wing(WingSlotSide.RIGHT).open)
        // Schema lock: what the fixture decodes to must encode back to exactly the fixture.
        assertEquals(fixture, SpaceSnapshotPrefsCodec.encode(snapshot))
        // The fixed fixture must also survive the SharedPreferences wrapper unchanged.
        val prefs = prefsWithPayload(fixture)
        val loaded = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
        assertTrue(loaded is SpaceSnapshotLoadResult.Loaded)
        assertEquals(snapshot, (loaded as SpaceSnapshotLoadResult.Loaded).snapshot)
        assertEquals(0, prefs.editCount)
    }

    @Test
    fun fixedV1FixtureWithStoredDecisionRoundTripsTheDecisionVerbatim() {
        // Same v1 grammar, with a pending decision record instead of `pending|none`.
        val lines = fixtureLines().toMutableList()
        lines[8] = "pending|obj|approval:req-fixture|0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val payload = lines.joinToString("\n")
        val result = SpaceSnapshotPrefsCodec.decode(SpaceSnapshotPrefsCodec.VERSION, payload)
        assertTrue(result is SpaceSnapshotLoadResult.Loaded)
        val snapshot = (result as SpaceSnapshotLoadResult.Loaded).snapshot
        assertEquals("approval:req-fixture", snapshot.pendingDecision!!.requestId)
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", snapshot.pendingDecision!!.payloadSha256)
        assertEquals(payload, SpaceSnapshotPrefsCodec.encode(snapshot))
    }

    @Test
    fun truncationAtAnyLineBoundaryOrMidLineDegradesWithoutThrowing() {
        val fixture = fixedV1Fixture()
        // Every prefix of the fixture that drops at least one character is a truncated record.
        for (cut in 0 until fixture.length) {
            val prefs = prefsWithPayload(fixture.substring(0, cut))
            val result = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
            assertTrue("cut=$cut yielded $result", result is SpaceSnapshotLoadResult.Degraded)
            assertEquals(0, prefs.editCount)
        }
        // Only the complete record loads.
        assertTrue(WorkspacePrefsStore.loadSpaceSnapshot(prefsWithPayload(fixture)) is SpaceSnapshotLoadResult.Loaded)
    }

    @Test
    fun missingRequiredFieldDegradesFailClosed() {
        val headerless = fixtureLines().drop(1).joinToString("\n")
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, headerless), SpaceDecodeFailure.MALFORMED)

        // Dropping any single record line (header, identity, timing, optional-marker or layout).
        for (index in fixtureLines().indices) {
            val payload = fixtureLines().filterIndexed { i, _ -> i != index }.joinToString("\n")
            assertDegraded(SpaceSnapshotPrefsCodec.decode(1, payload), SpaceDecodeFailure.MALFORMED)
        }
    }

    @Test
    fun malformedFieldValuesDegradeFailClosed() {
        val cases = listOf(
            "snapshot|" to SpaceDecodeFailure.MALFORMED,
            "snapshot|leave|extra" to SpaceDecodeFailure.MALFORMED,
            "trigger|SLEEP" to SpaceDecodeFailure.MALFORMED,
            "scene|   " to SpaceDecodeFailure.MALFORMED,
            "captured|not-a-number" to SpaceDecodeFailure.MALFORMED,
            "captured|99999999999999999999" to SpaceDecodeFailure.MALFORMED,
            "captured|-1" to SpaceDecodeFailure.INVALID_STRUCTURE,
            "expires|1699999999999" to SpaceDecodeFailure.INVALID_STRUCTURE,
            "expires|-5" to SpaceDecodeFailure.INVALID_STRUCTURE,
            "selected|obj|HOLOGRAM|workspace|architect" to SpaceDecodeFailure.MALFORMED,
            "selected|obj|AGENT_SESSION|workspace|" to SpaceDecodeFailure.MALFORMED,
            "playback|obj|MEDIA_ASSET|cinema-url|https://cdn.example.test/fixture.mp4|8001|8000|true" to SpaceDecodeFailure.MALFORMED,
            "playback|obj|MEDIA_ASSET|cinema-url|https://cdn.example.test/fixture.mp4|0|0|true" to SpaceDecodeFailure.MALFORMED,
            "playback|obj|MEDIA_ASSET|cinema-url|https://cdn.example.test/fixture.mp4|10|8000|yes" to SpaceDecodeFailure.MALFORMED,
            "pending|obj|approval:req|%ZZ" to SpaceDecodeFailure.MALFORMED,
            "pending|obj|%7C|" to SpaceDecodeFailure.MALFORMED,
            "layout|space-layout/v1%0Abounds%7C1920%7C1080%7C320%7C240" to SpaceDecodeFailure.MALFORMED,
            "layout|space-layout/v1%0Abounds%7C0%7C1080%7C320%7C240%0A" +
                "wing%7CLEFT%7CAGENT_QUEUE%7Ctrue%7Cnone%7C-%7C-%7C-%0A" +
                "wing%7CRIGHT%7CTELEMETRY_SUMMARY%7Cfalse%7Cnone%7C-%7C-%7C-" to SpaceDecodeFailure.MALFORMED,
            "layout|space-layout/v1%0Abounds%7C1920%7C1080%7C320%7C240%0A" +
                "window%7C%7CAGENT_SESSION%7Cworkspace%7Carchitect%7C48%7C48%7C1824%7C984%0A" +
                "primary%7C%7C" to SpaceDecodeFailure.MALFORMED,
        )
        for ((replacement, reason) in cases) {
            val payload = replaceFixtureLine(replacement)
            assertDegraded(SpaceSnapshotPrefsCodec.decode(1, payload), reason)
        }
    }

    @Test
    fun duplicateAndUnknownRecordsDegradeFailClosed() {
        val fixture = fixedV1Fixture()
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\nsnapshot|leave-fixture-v1"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\nselected|none"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\nplayback|none"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\npending|none"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\nsecret|token"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\nlayout|space-layout/v1"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "$fixture\n|"), SpaceDecodeFailure.MALFORMED)
    }

    @Test
    fun embeddedSchemaDisagreeingWithStoredVersionDegradesAsUnsupportedVersion() {
        val newer = replaceFixtureLine("space-snapshot/v2", index = 0)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, newer), SpaceDecodeFailure.UNSUPPORTED_VERSION)
        val older = replaceFixtureLine("space-snapshot/v0", index = 0)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, older), SpaceDecodeFailure.UNSUPPORTED_VERSION)
        val nestedNewerLayout = replaceFixtureLine(
            "layout|space-layout/v2%0Abounds%7C1920%7C1080%7C320%7C240%0A" +
                "wing%7CLEFT%7CAGENT_QUEUE%7Ctrue%7Cnone%7C-%7C-%7C-%0A" +
                "wing%7CRIGHT%7CTELEMETRY_SUMMARY%7Cfalse%7Cnone%7C-%7C-%7C-",
        )
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, nestedNewerLayout), SpaceDecodeFailure.UNSUPPORTED_VERSION)
        // A foreign document type is not a snapshot at all.
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "{\"snapshot\":\"leave-fixture-v1\"}"), SpaceDecodeFailure.MALFORMED)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "space-layout/v1\nbounds|1920|1080|320|240"), SpaceDecodeFailure.MALFORMED)
    }

    @Test
    fun legacyNegativeAndUnknownVersionsDegradeFailClosedWithoutReadingPayload() {
        val fixture = fixedV1Fixture()
        for (version in listOf(0, -1, 2, 99, Int.MIN_VALUE, Int.MAX_VALUE)) {
            val prefs = prefsWithPayload(fixture, version = version)
            assertDegraded(WorkspacePrefsStore.loadSpaceSnapshot(prefs), SpaceDecodeFailure.UNSUPPORTED_VERSION)
            assertEquals(fixture, prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null))
            assertEquals(version, prefs.getAll()[SpaceSnapshotPrefsCodec.KEY_VERSION])
            assertEquals(0, prefs.editCount)
        }
        // Unknown version wins over a damaged payload: still unsupported, never a crash.
        assertDegraded(SpaceSnapshotPrefsCodec.decode(7, "{not-valid-space-snapshot"), SpaceDecodeFailure.UNSUPPORTED_VERSION)
        assertDegraded(SpaceSnapshotPrefsCodec.decode(7, ""), SpaceDecodeFailure.UNSUPPORTED_VERSION)
    }

    @Test
    fun oversizedPayloadIsRejectedBeforeParsing() {
        val oversized = "space-snapshot/v1\n" + "x".repeat(SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES)
        val prefs = prefsWithPayload(oversized)
        assertDegraded(WorkspacePrefsStore.loadSpaceSnapshot(prefs), SpaceDecodeFailure.MALFORMED)
        assertEquals(0, prefs.editCount)
        // The boundary itself is still a payload the parser gets to reject on its own terms.
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, "x".repeat(SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES)), SpaceDecodeFailure.MALFORMED)
    }

    @Test
    fun decoderNeverThrowsOnMutatedFixtureAndOnlyLoadsCompleteSnapshots() {
        val fixture = fixedV1Fixture()
        val mutants = mutableListOf<String>()
        val injections = listOf('|', '%', '\n', '\r', ' ', '\u0000', 'ÿ', '過', '9')
        for (index in fixture.indices) {
            val char = fixture[index]
            mutants += fixture.removeRange(index, index + 1)
            mutants += fixture.substring(0, index) + injections[index % injections.size] + fixture.substring(index)
            if (char.isDigit()) {
                mutants += fixture.substring(0, index) + '7' + fixture.substring(index + 1)
            }
        }
        assertTrue(mutants.size > 300)
        for (mutant in mutants) {
            val result = SpaceSnapshotPrefsCodec.decode(1, mutant)
            when (result) {
                SpaceSnapshotLoadResult.Absent -> throw AssertionError("mutant reported absent: ${mutant.take(40)}")
                is SpaceSnapshotLoadResult.Loaded -> assertTrue(result.snapshot.isComplete)
                is SpaceSnapshotLoadResult.Degraded -> Unit
            }
        }
    }

    @Test
    fun degradedLoadKeepsWorkspaceUsableWithSafeDefaultActionsAndNeverApproves() {
        val state = WorkspaceState.initial().copy(
            openWindowIds = setOf(
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.AUX_LOG_PLANAR,
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
            ),
            leftWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
            leftWingVisible = false,
        )
        val damaged = listOf(
            SpaceDecodeFailure.EMPTY to SpaceSnapshotPrefsCodec.decode(1, "   "),
            SpaceDecodeFailure.MALFORMED to SpaceSnapshotPrefsCodec.decode(null, fixedV1Fixture()),
            SpaceDecodeFailure.MALFORMED to SpaceSnapshotPrefsCodec.decode(1, "{not-valid-space-snapshot"),
            SpaceDecodeFailure.MALFORMED to SpaceSnapshotPrefsCodec.decode(1, fixedV1Fixture().dropLast(3)),
            SpaceDecodeFailure.UNSUPPORTED_VERSION to SpaceSnapshotPrefsCodec.decode(2, fixedV1Fixture()),
            SpaceDecodeFailure.INVALID_STRUCTURE to SpaceSnapshotPrefsCodec.decode(1, replaceFixtureLine("captured|-1")),
        )
        for ((reason, result) in damaged) {
            assertDegraded(result, reason)
            val actions = SpaceLayoutLifecycleCoordinator.actionsForDegradedState(state)
            val restored = actions.fold(state) { acc, action -> WorkspaceReducer.reduce(acc, action) }
            assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), restored.openWindowIds)
            assertEquals(WingSlotModule.AGENT_QUEUE, restored.leftWingModule)
            assertTrue(restored.leftWingVisible)
            assertTrue(SpaceLayoutLifecycleCoordinator.actionsForDegradedState(restored).isEmpty())
        }
    }

    @Test
    fun tenRoundProcessRestartReplayKeepsStorageConsistentAcrossCorruption() {
        // Shared on-device storage; each round is a fresh process reading the same prefs file.
        var disk: MutableMap<String, Any?> = linkedMapOf("language" to "CHINESE", "env_pack_id" to "aurora-alpine")
        val valid = sampleSnapshot()
        // Round -> damage applied to the stored record before the process reads it.
        val damage = mapOf(
            2 to { stored: MutableMap<String, Any?> ->
                stored[SpaceSnapshotPrefsCodec.KEY_PAYLOAD] = (stored[SpaceSnapshotPrefsCodec.KEY_PAYLOAD] as String).dropLast(10)
            },
            4 to { stored: MutableMap<String, Any?> -> stored[SpaceSnapshotPrefsCodec.KEY_VERSION] = 99 },
            6 to { stored: MutableMap<String, Any?> -> stored.remove(SpaceSnapshotPrefsCodec.KEY_VERSION) },
            8 to { stored: MutableMap<String, Any?> -> stored[SpaceSnapshotPrefsCodec.KEY_PAYLOAD] = "" },
        )
        val expectedReason = mapOf(
            2 to SpaceDecodeFailure.MALFORMED,
            4 to SpaceDecodeFailure.UNSUPPORTED_VERSION,
            6 to SpaceDecodeFailure.MALFORMED,
            8 to SpaceDecodeFailure.EMPTY,
        )
        for (round in 0 until 10) {
            damage[round]?.invoke(disk)
            val prefs = FakeSharedPreferences(disk)
            val loaded = WorkspacePrefsStore.loadSpaceSnapshot(prefs)
            if (round == 0) {
                assertEquals(SpaceSnapshotLoadResult.Absent, loaded)
            } else if (round in damage) {
                assertDegraded(loaded, expectedReason.getValue(round))
            } else {
                assertTrue("round $round loaded $loaded", loaded is SpaceSnapshotLoadResult.Loaded)
                assertEquals(valid, (loaded as SpaceSnapshotLoadResult.Loaded).snapshot)
            }
            assertEquals(0, prefs.editCount)
            // A damaged record never blocks the workspace from saving a fresh leave snapshot.
            WorkspacePrefsStore.saveSpaceSnapshot(prefs, valid)
            assertTrue(WorkspacePrefsStore.loadSpaceSnapshot(prefs) is SpaceSnapshotLoadResult.Loaded)
            assertEquals("CHINESE", prefs.getString("language", null))
            assertEquals("aurora-alpine", prefs.getString("env_pack_id", null))
            assertEquals(setOf("language", "env_pack_id", SpaceSnapshotPrefsCodec.KEY_VERSION, SpaceSnapshotPrefsCodec.KEY_PAYLOAD), prefs.allKeys())
            disk = LinkedHashMap(prefs.getAll())
        }
    }

    // --- Symmetric bounds and identity validation: what decode refuses, encode refuses too. ---

    @Test
    fun oversizedSnapshotIsRejectedOnEncodeAndNeverOverwritesAReadableRecord() {
        val prefs = FakeSharedPreferences()
        assertTrue(WorkspacePrefsStore.saveSpaceSnapshot(prefs, sampleSnapshot()))
        val readable = prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null)
        val edits = prefs.editCount
        val huge = sampleSnapshot().copy(
            snapshotId = "leave-" + "x".repeat(SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES),
        )
        assertTrue(huge.isComplete)
        assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(huge) }.isFailure)
        // The store skips the rejected record instead of throwing at the lifecycle caller.
        assertFalse(WorkspacePrefsStore.saveSpaceSnapshot(prefs, huge))
        assertEquals(readable, prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null))
        assertEquals(edits, prefs.editCount)
        assertTrue(WorkspacePrefsStore.loadSpaceSnapshot(prefs) is SpaceSnapshotLoadResult.Loaded)
    }

    /** Pads `snapshotId` so the encoded record is exactly [targetBytes] UTF-8 bytes long. */
    private fun snapshotPaddedToUtf8Bytes(base: SpaceSnapshot, targetBytes: Int, pad: String): SpaceSnapshot {
        val baseBytes = SpaceSnapshotCodec.encode(base).toByteArray(Charsets.UTF_8).size
        val remaining = targetBytes - baseBytes
        assertTrue("base record already $baseBytes bytes", remaining >= 0)
        val padBytes = pad.toByteArray(Charsets.UTF_8).size
        return base.copy(
            snapshotId = base.snapshotId + pad.repeat(remaining / padBytes) + "x".repeat(remaining % padBytes),
        )
    }

    @Test
    fun utf8ByteBoundRejectsMultibyteRecordsThatAreUnderTheUtf16Limit() {
        val prefs = FakeSharedPreferences()
        assertTrue(WorkspacePrefsStore.saveSpaceSnapshot(prefs, sampleSnapshot()))
        val readable = prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null)
        val edits = prefs.editCount
        for (pad in listOf("é", "汉", "🚲")) {
            val atLimit = snapshotPaddedToUtf8Bytes(sampleSnapshot(), SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES, pad)
            val payload = SpaceSnapshotCodec.encode(atLimit)
            assertEquals(SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES, payload.toByteArray(Charsets.UTF_8).size)
            assertTrue(payload.length < SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES)
            assertTrue(SpaceSnapshotPrefsCodec.decode(1, payload) is SpaceSnapshotLoadResult.Loaded)

            val oneOver = snapshotPaddedToUtf8Bytes(sampleSnapshot(), SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES + 1, pad)
            val overPayload = SpaceSnapshotCodec.encode(oneOver)
            assertEquals(SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES + 1, overPayload.toByteArray(Charsets.UTF_8).size)
            assertTrue(overPayload.length <= SpaceSnapshotPrefsCodec.MAX_PAYLOAD_BYTES)
            assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(oneOver) }.isFailure)
            assertDegraded(SpaceSnapshotPrefsCodec.decode(1, overPayload), SpaceDecodeFailure.MALFORMED)
            // The rejected record never reaches storage: old value intact, no edit issued.
            assertFalse(WorkspacePrefsStore.saveSpaceSnapshot(prefs, oneOver))
            assertEquals(readable, prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null))
            assertEquals(edits, prefs.editCount)
            assertTrue(WorkspacePrefsStore.loadSpaceSnapshot(prefs) is SpaceSnapshotLoadResult.Loaded)
        }
    }

    @Test
    fun wingObjectIdControlCharactersNextLineUppercaseDigestAndBlankIdentityAreRejected() {
        val base = sampleSnapshot()
        val wingObject = SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "left-wing")
        for (bad in listOf("wing\u0000", "wing\u001B", "wing\u0085", "wing\uD83D", "wing\uDE00")) {
            val snapshot = base.copy(
                layout = base.layout.copy(
                    wings = base.layout.wings.map { wing ->
                        if (wing.side == WingSlotSide.LEFT) {
                            wing.copy(objectId = wingObject.copy(source = bad))
                        } else {
                            wing
                        }
                    },
                ),
            )
            assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(snapshot) }.isFailure)
            assertDegraded(
                SpaceSnapshotPrefsCodec.decode(1, SpaceSnapshotCodec.encode(snapshot)),
                SpaceDecodeFailure.MALFORMED,
            )
        }
        for (id in listOf("leave\u0085", "  ")) {
            assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(base.copy(snapshotId = id)) }.isFailure)
        }
        assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(base.copy(sceneId = " ")) }.isFailure)
        // Strict lowercase hex only: an uppercase digest is not a stored SHA-256 of anything.
        val upper = PendingDecision("approval:req", "A".repeat(64))
        assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(base.copy(pendingDecision = upper)) }.isFailure)
        assertDegraded(
            SpaceSnapshotPrefsCodec.decode(1, SpaceSnapshotCodec.encode(base.copy(pendingDecision = upper))),
            SpaceDecodeFailure.MALFORMED,
        )
        assertTrue(
            SpaceSnapshotPrefsCodec.decode(1, SpaceSnapshotCodec.encode(base.copy(pendingDecision = upper.copy(payloadSha256 = "a".repeat(64)))))
                is SpaceSnapshotLoadResult.Loaded,
        )
    }

    @Test
    fun rawOutOfBoundsGeometryDegradesInsteadOfBeingClampedIntoBounds() {
        val base = sampleSnapshot()
        val rects = listOf(
            base.layout.windows.first().rect.copy(x = -1),
            base.layout.windows.first().rect.copy(x = 1921),
            base.layout.windows.first().rect.copy(x = Int.MAX_VALUE),
            base.layout.windows.first().rect.copy(width = Int.MAX_VALUE),
        )
        for (rect in rects) {
            val snapshot = base.copy(
                layout = base.layout.copy(
                    windows = base.layout.windows.map { it.copy(rect = rect) },
                ),
            )
            val payload = SpaceSnapshotCodec.encode(snapshot)
            assertDegraded(SpaceSnapshotPrefsCodec.decode(1, payload), SpaceDecodeFailure.MALFORMED)
            assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(snapshot) }.isFailure)
        }
        // The same guard covers a closed-window record, not just open windows.
        val closed = base.copy(
            layout = base.layout.copy(
                closedWindows = listOf(
                    com.spatialworkbench.agentworkbench.workspace.ClosedWindowRecord(
                        containerId = "workbench_closed_planar",
                        objectId = SpatialObjectId(SpatialObjectKind.TOOL_SURFACE, "builtin", "closed"),
                        rect = base.layout.windows.first().rect.copy(y = Int.MAX_VALUE),
                        wasSecondary = false,
                    ),
                ),
            ),
        )
        assertDegraded(SpaceSnapshotPrefsCodec.decode(1, SpaceSnapshotCodec.encode(closed)), SpaceDecodeFailure.MALFORMED)
        // An in-bounds record still loads.
        assertTrue(SpaceSnapshotPrefsCodec.decode(1, SpaceSnapshotCodec.encode(base)) is SpaceSnapshotLoadResult.Loaded)
    }

    @Test
    fun nonHexDigestControlCharactersAndLoneSurrogatesDegradeFailClosed() {
        val lines = fixtureLines().toMutableList()
        for (digest in listOf("x", "a".repeat(63), "a".repeat(65), "z".repeat(64))) {
            lines[8] = "pending|obj|approval:req-fixture|$digest"
            assertDegraded(SpaceSnapshotPrefsCodec.decode(1, lines.joinToString("\n")), SpaceDecodeFailure.MALFORMED)
        }
        for (id in listOf("leave\u0000", "leave\u0007", "leave\u007F", "leave\uD83D", "leave\uDE00")) {
            assertDegraded(SpaceSnapshotPrefsCodec.decode(1, replaceFixtureLine("snapshot|$id")), SpaceDecodeFailure.MALFORMED)
        }
        val base = sampleSnapshot()
        for (id in listOf("leave\u0000", "leave\u0007", "leave\u007F", "leave\uD83D", "leave\uDE00")) {
            assertTrue(runCatching { SpaceSnapshotPrefsCodec.encode(base.copy(snapshotId = id)) }.isFailure)
        }
        assertTrue(
            runCatching {
                SpaceSnapshotPrefsCodec.encode(base.copy(pendingDecision = PendingDecision("approval:req", "x")))
            }.isFailure,
        )
    }

    private fun replaceFixtureLine(replacement: String, index: Int = -1): String {
        val lines = fixtureLines().toMutableList()
        val key = replacement.substringBefore('|')
        val target = if (index >= 0) index else lines.indexOfFirst { it.substringBefore('|') == key }
        assertTrue("no fixture line for key $key", target >= 0)
        lines[target] = replacement
        return lines.joinToString("\n")
    }

    private class FakeSharedPreferences(
        initial: Map<String, Any?> = emptyMap(),
    ) : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>(initial)
        var editCount: Int = 0
            private set

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        fun allKeys(): Set<String> = values.keys.toSet()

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
