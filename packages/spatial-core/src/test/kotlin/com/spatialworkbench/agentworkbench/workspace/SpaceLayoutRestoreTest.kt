package com.spatialworkbench.agentworkbench.workspace

import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceLayoutRestoreTest {
    private fun applied(mutation: SpaceLayoutMutation): SpaceLayoutMutation.Applied {
        assertTrue("expected Applied but was $mutation", mutation is SpaceLayoutMutation.Applied)
        return mutation as SpaceLayoutMutation.Applied
    }

    private fun rejected(mutation: SpaceLayoutMutation, reason: SpaceLayoutRejection) {
        assertTrue("expected Rejected but was $mutation", mutation is SpaceLayoutMutation.Rejected)
        val rejection = mutation as SpaceLayoutMutation.Rejected
        assertEquals(reason, rejection.reason)
    }

    private fun objectId(
        id: String,
        kind: SpatialObjectKind = SpatialObjectKind.DOCUMENT,
        source: String = "test",
    ): SpatialObjectId = SpatialObjectId(kind, source, id)

    private fun twoWindowLayout(): Pair<SpaceLayout, Pair<SpatialObjectId, SpatialObjectId>> {
        val primary = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        val secondary = objectId("cinema", SpatialObjectKind.MEDIA_ASSET, "cinema-url")
        val bounds = SpaceLayoutBounds(width = 1600, height = 900, minWindowWidth = 320, minWindowHeight = 240)
        var layout = SpaceLayout.initial(primary, bounds)
        layout = applied(SpaceLayoutOps.bindWindow(layout, "cinema", secondary, WindowRect(500, 200, 640, 360))).layout
        layout = applied(SpaceLayoutOps.assignSecondary(layout, "cinema")).layout
        return layout to (primary to secondary)
    }

    private fun sampleSnapshot(
        withPendingDecision: Boolean = false,
        nowMs: Long = 1_000L,
        ttlMs: Long = 60_000L,
    ): Pair<SpaceSnapshot, Set<SpatialObjectId>> {
        val (layout, ids) = twoWindowLayout()
        val snapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-1",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            sceneId = "scene:cave",
            nowMs = nowMs,
            ttlMs = ttlMs,
            layout = layout,
            selectedObject = ids.first,
            playback = PlaybackCheckpoint(ids.second, 2_400L, 6_000L, wasPlaying = true),
            pendingDecision = if (withPendingDecision) PendingDecision("req-1", "sha256-abc") else null,
        )
        assertTrue(snapshot.isComplete)
        return snapshot to setOf(ids.first, ids.second)
    }

    private fun observedLayout(mutation: SpaceLayoutMutation): SpaceLayout =
        when (mutation) {
            is SpaceLayoutMutation.Applied -> mutation.layout
            is SpaceLayoutMutation.Rejected -> mutation.layout
        }

    // SPACE-01

    @Test
    fun objectIdentityIsStableAcrossTitlesSourcesAndListIndexes() {
        val first = SpatialObjectId(SpatialObjectKind.DOCUMENT, "vault-a", "doc-1")
        val sameTitleOtherSource = SpatialObjectId(SpatialObjectKind.DOCUMENT, "vault-b", "doc-1")
        val sameSourceOtherId = SpatialObjectId(SpatialObjectKind.DOCUMENT, "vault-a", "doc-2")
        val all = listOf(first, sameTitleOtherSource, sameSourceOtherId)
        assertEquals(3, all.map { it.stableKey }.toSet().size)

        val layout = SpaceLayout.initial(first)
        assertEquals(first, layout.window(WorkspaceContainerId.MAIN_PLANAR)?.objectId)

        // Reordering a backing collection must not change the window-to-object binding.
        var bound = applied(SpaceLayoutOps.bindWindow(layout, "second", sameTitleOtherSource)).layout
        bound = applied(SpaceLayoutOps.bindWindow(bound, "third", sameSourceOtherId)).layout
        val reordered = listOf(sameSourceOtherId, first, sameTitleOtherSource)
        val containerByObjectKey = bound.windows.associate { it.objectId.stableKey to it.containerId }
        assertEquals(
            listOf("third", WorkspaceContainerId.MAIN_PLANAR, "second"),
            reordered.map { containerByObjectKey.getValue(it.stableKey) },
        )
        assertEquals("vault-a", bound.window(WorkspaceContainerId.MAIN_PLANAR)?.objectId?.source)
        assertEquals("doc-1", bound.window(WorkspaceContainerId.MAIN_PLANAR)?.objectId?.id)

        rejected(
            SpaceLayoutOps.bindWindow(layout, "second", first),
            SpaceLayoutRejection.OBJECT_ALREADY_BOUND,
        )
        val second = applied(SpaceLayoutOps.bindWindow(layout, "second", sameTitleOtherSource)).layout
        assertEquals("vault-b", second.window("second")?.objectId?.source)
        assertEquals("vault-a", second.window(WorkspaceContainerId.MAIN_PLANAR)?.objectId?.source)
    }

    @Test
    fun moveAndResizeClampToMinSizeAndViewportBounds() {
        val primary = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        val layout = SpaceLayout.initial(
            primary,
            SpaceLayoutBounds(width = 1920, height = 1080, minWindowWidth = 320, minWindowHeight = 240),
        )
        val mainId = WorkspaceContainerId.MAIN_PLANAR
        assertEquals(WindowRect(48, 48, 1824, 984), layout.window(mainId)?.rect)

        val movedNegative = applied(SpaceLayoutOps.moveWindow(layout, mainId, -500, -700)).layout
        assertEquals(WindowRect(0, 0, 1824, 984), movedNegative.window(mainId)?.rect)

        val movedPositive = applied(SpaceLayoutOps.moveWindow(layout, mainId, 10_000, 10_000)).layout
        assertEquals(WindowRect(96, 96, 1824, 984), movedPositive.window(mainId)?.rect)

        val shrunk = applied(SpaceLayoutOps.resizeWindow(layout, mainId, 10, 5)).layout
        assertEquals(WindowRect(48, 48, 320, 240), shrunk.window(mainId)?.rect)

        val grown = applied(SpaceLayoutOps.resizeWindow(layout, mainId, 5_000, 4_000)).layout
        assertEquals(WindowRect(0, 0, 1920, 1080), grown.window(mainId)?.rect)
        val movedAtFullSize = applied(SpaceLayoutOps.moveWindow(grown, mainId, 250, 250)).layout
        assertEquals(WindowRect(0, 0, 1920, 1080), movedAtFullSize.window(mainId)?.rect)

        rejected(
            SpaceLayoutOps.moveWindow(layout, "missing", 0, 0),
            SpaceLayoutRejection.UNKNOWN_WINDOW,
        )
        rejected(
            SpaceLayoutOps.resizeWindow(layout, "missing", 400, 300),
            SpaceLayoutRejection.UNKNOWN_WINDOW,
        )
    }

    @Test
    fun primarySecondaryAssignmentAndSwapAreAtomicAndValidated() {
        val (layout, _) = twoWindowLayout()
        val mainId = WorkspaceContainerId.MAIN_PLANAR
        assertEquals(SpaceWindowRole.PRIMARY, layout.roleOf(mainId))
        assertEquals(SpaceWindowRole.SECONDARY, layout.roleOf("cinema"))

        val swapped = applied(SpaceLayoutOps.swapPrimarySecondary(layout)).layout
        assertEquals(SpaceWindowRole.SECONDARY, swapped.roleOf(mainId))
        assertEquals(SpaceWindowRole.PRIMARY, swapped.roleOf("cinema"))
        assertEquals("cinema", swapped.primaryContainerId)
        assertEquals(mainId, swapped.secondaryContainerId)

        val reassigned = applied(SpaceLayoutOps.assignPrimary(layout, mainId)).layout
        assertEquals(layout, reassigned)

        val promoted = applied(SpaceLayoutOps.assignPrimary(swapped, mainId)).layout
        assertEquals(SpaceWindowRole.PRIMARY, promoted.roleOf(mainId))
        assertEquals(SpaceWindowRole.SECONDARY, promoted.roleOf("cinema"))

        val auxLayout = applied(SpaceLayoutOps.bindWindow(layout, "aux", objectId("doc-2"))).layout
        assertEquals(SpaceWindowRole.AUXILIARY, auxLayout.roleOf("aux"))
        val auxAsPrimary = applied(SpaceLayoutOps.assignPrimary(auxLayout, "aux")).layout
        assertEquals("aux", auxAsPrimary.primaryContainerId)
        assertEquals(mainId, auxAsPrimary.secondaryContainerId)
        val cinemaDemoted = applied(SpaceLayoutOps.assignSecondary(auxAsPrimary, "cinema")).layout
        assertEquals("cinema", cinemaDemoted.secondaryContainerId)
        assertEquals(SpaceWindowRole.AUXILIARY, cinemaDemoted.roleOf(mainId))

        rejected(
            SpaceLayoutOps.assignSecondary(layout, mainId),
            SpaceLayoutRejection.TARGET_IS_PRIMARY,
        )
        rejected(
            SpaceLayoutOps.assignSecondary(layout, "missing"),
            SpaceLayoutRejection.UNKNOWN_WINDOW,
        )
        val single = SpaceLayout.initial(objectId("solo"))
        rejected(SpaceLayoutOps.swapPrimarySecondary(single), SpaceLayoutRejection.NO_SECONDARY_WINDOW)
    }

    @Test
    fun wingBindingOpenClosePreservesModuleAndObjectAssociation() {
        val (layout, ids) = twoWindowLayout()
        val media = ids.second
        var updated = applied(
            SpaceLayoutOps.configureWing(
                layout,
                WingSlotSide.LEFT,
                WingSlotModule.CINEMA_NOW_PLAYING,
                media,
            ),
        ).layout
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, updated.wing(WingSlotSide.LEFT).module)
        assertEquals(media, updated.wing(WingSlotSide.LEFT).objectId)
        assertTrue(updated.wing(WingSlotSide.LEFT).open)

        updated = applied(SpaceLayoutOps.setWingOpen(updated, WingSlotSide.LEFT, false)).layout
        assertFalse(updated.wing(WingSlotSide.LEFT).open)
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, updated.wing(WingSlotSide.LEFT).module)
        assertEquals(media, updated.wing(WingSlotSide.LEFT).objectId)

        updated = applied(SpaceLayoutOps.setWingOpen(updated, WingSlotSide.LEFT, true)).layout
        assertTrue(updated.wing(WingSlotSide.LEFT).open)
        assertEquals(media, updated.wing(WingSlotSide.LEFT).objectId)
        assertEquals(layout.window(WorkspaceContainerId.MAIN_PLANAR), updated.window(WorkspaceContainerId.MAIN_PLANAR))

        val invalid = SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, " ", "id")
        rejected(
            SpaceLayoutOps.configureWing(updated, WingSlotSide.RIGHT, WingSlotModule.TELEMETRY_SUMMARY, invalid),
            SpaceLayoutRejection.INVALID_OBJECT,
        )
        assertTrue(updated.isValidStructure)
    }

    @Test
    fun closeAndRestoreSkipDeletedObjectsAndNeverRebindByTitle() {
        val (layout, ids) = twoWindowLayout()
        val mainId = WorkspaceContainerId.MAIN_PLANAR

        rejected(SpaceLayoutOps.closeWindow(layout, mainId), SpaceLayoutRejection.PRIMARY_NOT_CLOSABLE)

        val closed = applied(SpaceLayoutOps.closeWindow(layout, "cinema")).layout
        assertNull(closed.window("cinema"))
        assertNull(closed.secondaryContainerId)
        assertEquals(1, closed.closedWindows.size)
        assertTrue(closed.closedWindows.single().wasSecondary)
        rejected(SpaceLayoutOps.closeWindow(closed, "cinema"), SpaceLayoutRejection.WINDOW_ALREADY_CLOSED)

        val restored = applied(SpaceLayoutOps.restoreLastClosedWindow(closed, setOf(ids.first, ids.second)))
        assertEquals("cinema", restored.restoredContainerId)
        val restoredLayout = restored.layout
        assertEquals(SpaceWindowRole.SECONDARY, restoredLayout.roleOf("cinema"))
        assertEquals(ids.second, restoredLayout.window("cinema")?.objectId)
        assertTrue(restoredLayout.closedWindows.isEmpty())

        // Deleted object's record is discarded; an older still-valid record is restored instead.
        val auxObject = objectId("aux-doc", SpatialObjectKind.DOCUMENT, "vault")
        var stacked = applied(SpaceLayoutOps.bindWindow(layout, "aux", auxObject)).layout
        stacked = applied(SpaceLayoutOps.closeWindow(stacked, "cinema")).layout
        stacked = applied(SpaceLayoutOps.closeWindow(stacked, "aux")).layout
        val onlySecondaryAvailable = applied(
            SpaceLayoutOps.restoreLastClosedWindow(stacked, setOf(ids.first, ids.second)),
        )
        assertEquals("cinema", onlySecondaryAvailable.restoredContainerId)
        assertEquals(ids.second, onlySecondaryAvailable.layout.window("cinema")?.objectId)
        assertNull(onlySecondaryAvailable.layout.window("aux"))
        assertTrue(onlySecondaryAvailable.layout.closedWindows.isEmpty())

        // If only a same-title/different-source replacement exists, restore refuses instead of rebinding.
        val stale = applied(SpaceLayoutOps.closeWindow(layout, "cinema")).layout
        val replacement = SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "other-source", ids.second.id)
        assertNotEquals(ids.second.stableKey, replacement.stableKey)
        val refused = SpaceLayoutOps.restoreLastClosedWindow(stale, setOf(ids.first, replacement))
        rejected(refused, SpaceLayoutRejection.NO_CLOSED_WINDOW)
        assertNull(observedLayout(refused).window("cinema"))
        assertTrue(observedLayout(refused).closedWindows.isEmpty())

        // Restoring does not displace a secondary slot reassigned after the close.
        var reassigned = applied(SpaceLayoutOps.closeWindow(layout, "cinema")).layout
        val third = objectId("third")
        reassigned = applied(SpaceLayoutOps.bindWindow(reassigned, "third", third)).layout
        reassigned = applied(SpaceLayoutOps.assignSecondary(reassigned, "third")).layout
        val restoredWithoutDisplacing = applied(
            SpaceLayoutOps.restoreLastClosedWindow(reassigned, setOf(ids.first, ids.second, third)),
        )
        assertEquals(SpaceWindowRole.AUXILIARY, restoredWithoutDisplacing.layout.roleOf("cinema"))
        assertEquals(SpaceWindowRole.SECONDARY, restoredWithoutDisplacing.layout.roleOf("third"))
    }

    @Test
    fun layoutCodecRoundTripsEscapedFieldsAndDegradesCorruptOrOldSnapshots() {
        val bounds = SpaceLayoutBounds(width = 1600, height = 900, minWindowWidth = 300, minWindowHeight = 200)
        val primaryObject = SpatialObjectId(SpatialObjectKind.DOCUMENT, "src|100%", "id\nline")
        val secondaryObject = SpatialObjectId(SpatialObjectKind.AGENT_SESSION, "workspace", "coder")
        val auxiliaryObject = SpatialObjectId(SpatialObjectKind.DASHBOARD, "web|panel", "url\n%7C")
        val mainContainer = "main|%win"
        var layout = SpaceLayout.initial(primaryObject, bounds, mainContainer)
        layout = applied(SpaceLayoutOps.bindWindow(layout, "second", secondaryObject, WindowRect(200, 100, 500, 400))).layout
        layout = applied(SpaceLayoutOps.bindWindow(layout, "aux|%", auxiliaryObject, WindowRect(100, 100, 700, 500))).layout
        layout = applied(SpaceLayoutOps.configureWing(layout, WingSlotSide.LEFT, WingSlotModule.CINEMA_NOW_PLAYING, secondaryObject)).layout
        layout = applied(SpaceLayoutOps.closeWindow(layout, "aux|%")).layout
        assertEquals(1, layout.closedWindows.size)

        val encoded = SpaceLayoutCodec.encode(layout)
        val decoded = SpaceLayoutCodec.decode(encoded)
        assertTrue("expected Decoded but was $decoded", decoded is SpaceLayoutDecodeResult.Decoded)
        assertEquals(layout, (decoded as SpaceLayoutDecodeResult.Decoded).layout)

        val empty = SpaceLayoutCodec.decode("")
        assertEquals(SpaceDecodeFailure.EMPTY, (empty as SpaceLayoutDecodeResult.Degraded).reason)
        val garbage = SpaceLayoutCodec.decode("not-a-layout")
        assertEquals(SpaceDecodeFailure.MALFORMED, (garbage as SpaceLayoutDecodeResult.Degraded).reason)
        val oldVersion = SpaceLayoutCodec.decode("space-layout/v0\nbounds|1600|900|300|200")
        assertEquals(SpaceDecodeFailure.UNSUPPORTED_VERSION, (oldVersion as SpaceLayoutDecodeResult.Degraded).reason)

        val badBounds = SpaceLayoutCodec.decode(encoded.replace("bounds|1600|900|300|200", "bounds|bad"))
        assertEquals(SpaceDecodeFailure.MALFORMED, (badBounds as SpaceLayoutDecodeResult.Degraded).reason)
        val missingWing = SpaceLayoutCodec.decode(
            encoded.split("\n").filterNot { it.startsWith("wing|RIGHT|") }.joinToString("\n"),
        )
        assertEquals(SpaceDecodeFailure.MALFORMED, (missingWing as SpaceLayoutDecodeResult.Degraded).reason)
        val duplicateWindow = SpaceLayoutCodec.decode(encoded + "\n" + encoded.split("\n").first { it.startsWith("window|") })
        assertEquals(SpaceDecodeFailure.INVALID_STRUCTURE, (duplicateWindow as SpaceLayoutDecodeResult.Degraded).reason)
        val unknownLine = SpaceLayoutCodec.decode(encoded + "\nunknown|value")
        assertEquals(SpaceDecodeFailure.MALFORMED, (unknownLine as SpaceLayoutDecodeResult.Degraded).reason)
        val missingPrimaryTarget = SpaceLayoutCodec.decode(
            encoded.split("\n").map { if (it.startsWith("primary|")) "primary|ghost" else it }.joinToString("\n"),
        )
        assertEquals(
            SpaceDecodeFailure.INVALID_STRUCTURE,
            (missingPrimaryTarget as SpaceLayoutDecodeResult.Degraded).reason,
        )
        val degraded = badBounds as SpaceLayoutDecodeResult.Degraded
        assertTrue(degraded.layout.isValidStructure)
        assertTrue(degraded.layout.windows.isEmpty())
        assertNull(degraded.layout.primaryContainerId)

        // Out-of-bounds persisted geometry is clamped on decode, not trusted verbatim.
        val outOfBoundsLayout = SpaceLayout(
            bounds = bounds,
            windows = listOf(BoundWindow(mainContainer, primaryObject, WindowRect(5_000, 5_000, 9_000, 9_000))),
            primaryContainerId = mainContainer,
        )
        val clampedDecoded = SpaceLayoutCodec.decode(SpaceLayoutCodec.encode(outOfBoundsLayout))
        val clampedLayout = (clampedDecoded as SpaceLayoutDecodeResult.Decoded).layout
        assertEquals(WindowRect(0, 0, 1600, 900), clampedLayout.window(mainContainer)?.rect)
    }

    @Test
    fun snapshotCodecRoundTripsAndDegradesCorruptOrOldSnapshots() {
        val (snapshot, _) = sampleSnapshot(withPendingDecision = true)
        val encoded = SpaceSnapshotCodec.encode(snapshot)
        val decoded = SpaceSnapshotCodec.decode(encoded)
        assertTrue("expected Decoded but was $decoded", decoded is SpaceSnapshotDecodeResult.Decoded)
        assertEquals(snapshot, (decoded as SpaceSnapshotDecodeResult.Decoded).snapshot)

        assertEquals(
            SpaceDecodeFailure.EMPTY,
            (SpaceSnapshotCodec.decode("") as SpaceSnapshotDecodeResult.Degraded).reason,
        )
        assertEquals(
            SpaceDecodeFailure.UNSUPPORTED_VERSION,
            (SpaceSnapshotCodec.decode("space-snapshot/v0\nsnapshot|x") as SpaceSnapshotDecodeResult.Degraded).reason,
        )
        assertEquals(
            SpaceDecodeFailure.MALFORMED,
            (SpaceSnapshotCodec.decode(encoded + "\nunknown|value") as SpaceSnapshotDecodeResult.Degraded).reason,
        )
        val missingPlayback = SpaceSnapshotCodec.decode(
            encoded.split("\n").filterNot { it.startsWith("playback|") }.joinToString("\n"),
        )
        assertEquals(
            SpaceDecodeFailure.MALFORMED,
            (missingPlayback as SpaceSnapshotDecodeResult.Degraded).reason,
        )
        val invalidPlayback = SpaceSnapshotCodec.decode(
            encoded.split("\n").map { line ->
                if (line.startsWith("playback|")) {
                    line.split("|").toMutableList().let { parts ->
                        parts[5] = "9000"
                        parts[6] = "6000"
                        parts.joinToString("|")
                    }
                } else {
                    line
                }
            }.joinToString("\n"),
        )
        assertEquals(
            SpaceDecodeFailure.MALFORMED,
            (invalidPlayback as SpaceSnapshotDecodeResult.Degraded).reason,
        )
        val corruptLayout = SpaceSnapshotCodec.decode(
            encoded.split("\n").map { line ->
                if (line.startsWith("layout|")) "layout|space-layout/v0%0Abounds" else line
            }.joinToString("\n"),
        )
        assertEquals(
            SpaceDecodeFailure.UNSUPPORTED_VERSION,
            (corruptLayout as SpaceSnapshotDecodeResult.Degraded).reason,
        )
    }

    // SPACE-04

    @Test
    fun leaveSnapshotCapturesStateForTriggersAndNeverFabricatesPlayback() {
        val (snapshot, ids) = sampleSnapshot()
        for (trigger in SpaceLeaveTrigger.entries) {
            val captured = SpaceLeaveSnapshotFactory.capture(
                snapshotId = "snap-${trigger.name}",
                trigger = trigger,
                sceneId = "scene:cave",
                nowMs = 1_000L,
                ttlMs = 5_000L,
                layout = snapshot.layout,
                selectedObject = snapshot.selectedObject,
                playback = snapshot.playback,
                pendingDecision = PendingDecision("req-${trigger.name}", "digest"),
            )
            assertTrue(captured.isComplete)
            assertEquals(trigger, captured.trigger)
            assertEquals(6_000L, captured.expiresAtMs)
            assertFalse(captured.isExpired(6_000L))
            assertTrue(captured.isExpired(6_001L))
            assertEquals(snapshot.layout, captured.layout)
            assertEquals(ids.first(), captured.selectedObject)
            assertEquals(snapshot.playback, captured.playback)
        }

        val media = ids.last()
        val valid = PlaybackCheckpoint.fromCinema(
            CinemaPlaybackState(positionMs = 2_500L, durationMs = 6_000L, isPlaying = false),
            media,
        )
        assertEquals(PlaybackCheckpoint(media, 2_500L, 6_000L, wasPlaying = false), valid)
        assertNull(PlaybackCheckpoint.fromCinema(CinemaPlaybackState(positionMs = 0L, durationMs = 0L), media))
        assertNull(PlaybackCheckpoint.fromCinema(CinemaPlaybackState(positionMs = 6_001L, durationMs = 6_000L), media))
        assertNull(PlaybackCheckpoint.fromCinema(CinemaPlaybackState(positionMs = -1L, durationMs = 6_000L), media))
        assertNull(PlaybackCheckpoint.fromCinema(CinemaPlaybackState(positionMs = 100L, durationMs = 6_000L), null))

        val malformedCheckpoint = PlaybackCheckpoint(media, -50L, 6_000L, wasPlaying = true)
        val sanitizedSnapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "snap-sanitized",
            trigger = SpaceLeaveTrigger.HOME,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = snapshot.layout,
            selectedObject = SpatialObjectId(SpatialObjectKind.DOCUMENT, " ", "x"),
            playback = malformedCheckpoint,
            pendingDecision = PendingDecision(" ", "digest"),
        )
        assertNull(sanitizedSnapshot.playback)
        assertNull(sanitizedSnapshot.selectedObject)
        assertNull(sanitizedSnapshot.pendingDecision)
        assertTrue(sanitizedSnapshot.isComplete)
    }

    @Test
    fun reentryOnlineRestoresSanitizedStateOnceAndIsIdempotent() {
        val (snapshot, available) = sampleSnapshot()
        val request = SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, available, nowMs = 2_000L)
        val first = SpaceReentryEngine.reenter(SpaceReentrySession(), request)
        assertTrue(first.ledgerAppended)
        assertEquals(1, first.session.ledger.size)
        val outcome = first.outcome
        assertEquals(ReentryStatus.RESTORED, outcome.status)
        assertTrue(outcome.online)
        assertTrue(outcome.alreadyApplied.not())
        assertEquals(snapshot.layout, outcome.layout)
        assertEquals(snapshot.selectedObject, outcome.selectedObject)
        assertEquals(snapshot.playback, outcome.playback)
        assertNull(outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertEquals(
            listOf(
                SpaceReentryEffect.RESTORE_LAYOUT,
                SpaceReentryEffect.RESTORE_SELECTION,
                SpaceReentryEffect.RESTORE_PLAYBACK_POSITION,
            ),
            outcome.effects,
        )
        assertEquals(0, outcome.droppedWindowCount)

        val second = SpaceReentryEngine.reenter(first.session, request)
        assertFalse(second.ledgerAppended)
        assertEquals(first.session.ledger, second.session.ledger)
        assertEquals(first.session.appliedOutcomes, second.session.appliedOutcomes)
        assertTrue(second.outcome.alreadyApplied)
        assertTrue(second.outcome.effects.isEmpty())
        assertEquals(outcome.layout, second.outcome.layout)
        assertEquals(outcome.playback, second.outcome.playback)
        assertEquals(outcome.status, second.outcome.status)
    }

    @Test
    fun reentryOfflineRetainsSnapshotWithoutPretendingOnline() {
        val (snapshot, available) = sampleSnapshot()
        val offlineRequest = SpaceReentryRequest(snapshot, ReentryAvailability.OFFLINE, available, nowMs = 2_000L)
        val offline = SpaceReentryEngine.reenter(SpaceReentrySession(), offlineRequest)
        assertTrue(offline.ledgerAppended)
        val outcome = offline.outcome
        assertEquals(ReentryStatus.OFFLINE_RETAINED, outcome.status)
        assertFalse(outcome.online)
        assertTrue(outcome.layout.windows.isEmpty())
        assertNull(outcome.layout.primaryContainerId)
        assertNull(outcome.selectedObject)
        assertNull(outcome.playback)
        assertNull(outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertEquals(snapshot, outcome.retainedSnapshot)
        assertEquals(
            listOf(SpaceReentryEffect.SURFACE_OFFLINE, SpaceReentryEffect.RETAIN_SNAPSHOT),
            outcome.effects,
        )

        val repeated = SpaceReentryEngine.reenter(offline.session, offlineRequest)
        assertFalse(repeated.ledgerAppended)
        assertTrue(repeated.outcome.alreadyApplied)
        assertTrue(repeated.outcome.effects.isEmpty())
        assertEquals(1, repeated.session.ledger.size)
        assertFalse(repeated.outcome.online)

        val online = SpaceReentryEngine.reenter(
            repeated.session,
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, available, nowMs = 2_000L),
        )
        assertTrue(online.ledgerAppended)
        assertEquals(ReentryStatus.RESTORED, online.outcome.status)
        assertTrue(online.outcome.online)
        assertEquals(snapshot.layout, online.outcome.layout)
        assertEquals(2, online.session.ledger.size)
    }

    @Test
    fun reentryPendingDecisionHoldsDecisionWithoutAutoApprovalOrReplay() {
        val (snapshot, available) = sampleSnapshot(withPendingDecision = true)
        val request = SpaceReentryRequest(
            snapshot,
            ReentryAvailability.PENDING_DECISION,
            available,
            nowMs = 2_000L,
        )
        val first = SpaceReentryEngine.reenter(SpaceReentrySession(), request)
        val outcome = first.outcome
        assertEquals(ReentryStatus.PENDING_DECISION_HELD, outcome.status)
        assertTrue(outcome.online)
        assertEquals(snapshot.pendingDecision, outcome.pendingDecision)
        assertFalse(outcome.decisionAutoApproved)
        assertFalse(outcome.autoPlay)
        assertEquals(snapshot.layout, outcome.layout)
        assertEquals(snapshot.selectedObject, outcome.selectedObject)
        assertEquals(snapshot.playback, outcome.playback)
        assertEquals(
            listOf(
                SpaceReentryEffect.RESTORE_LAYOUT,
                SpaceReentryEffect.RESTORE_SELECTION,
                SpaceReentryEffect.RESTORE_PLAYBACK_POSITION,
                SpaceReentryEffect.HOLD_PENDING_DECISION,
            ),
            outcome.effects,
        )
        assertEquals(1, first.session.ledger.size)

        val repeated = SpaceReentryEngine.reenter(first.session, request)
        assertFalse(repeated.ledgerAppended)
        assertTrue(repeated.outcome.alreadyApplied)
        assertTrue(repeated.outcome.effects.isEmpty())
        assertEquals(snapshot.pendingDecision, repeated.outcome.pendingDecision)
        assertFalse(repeated.outcome.decisionAutoApproved)
        assertEquals(1, repeated.session.ledger.size)

        // ONLINE with an attached pending decision still only holds it.
        val onlineWithPending = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, available, nowMs = 2_000L),
        ).outcome
        assertEquals(ReentryStatus.RESTORED, onlineWithPending.status)
        assertEquals(snapshot.pendingDecision, onlineWithPending.pendingDecision)
        assertFalse(onlineWithPending.decisionAutoApproved)
        assertTrue(onlineWithPending.effects.contains(SpaceReentryEffect.HOLD_PENDING_DECISION))

        // PENDING_DECISION without a real pending decision fails safely instead of inventing one.
        val (withoutPending, noPendingObjects) = sampleSnapshot(withPendingDecision = false)
        val inconsistent = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(withoutPending, ReentryAvailability.PENDING_DECISION, noPendingObjects, 2_000L),
        ).outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, inconsistent.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, inconsistent.degradedReason)
        assertFalse(inconsistent.decisionAutoApproved)
        assertNull(inconsistent.pendingDecision)
    }

    @Test
    fun reentryDegradesExpiredIncompleteAndDeletedSnapshotsSafely() {
        val (snapshot, available) = sampleSnapshot(nowMs = 1_000L, ttlMs = 1_000L)
        val boundary = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, available, nowMs = 2_000L),
        ).outcome
        assertEquals(ReentryStatus.RESTORED, boundary.status)

        val expired = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, available, nowMs = 2_001L),
        )
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, expired.outcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_EXPIRED, expired.outcome.degradedReason)
        assertTrue(expired.outcome.layout.windows.isEmpty())
        assertNull(expired.outcome.selectedObject)
        assertNull(expired.outcome.playback)
        assertNull(expired.outcome.pendingDecision)
        assertTrue(expired.outcome.effects.isEmpty())
        assertFalse(expired.outcome.decisionAutoApproved)
        val repeatedExpired = SpaceReentryEngine.reenter(
            expired.session,
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, available, nowMs = 2_001L),
        )
        assertFalse(repeatedExpired.ledgerAppended)
        assertTrue(repeatedExpired.outcome.alreadyApplied)
        assertTrue(repeatedExpired.outcome.effects.isEmpty())

        val incomplete = snapshot.copy(snapshotId = " ")
        val incompleteOutcome = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(incomplete, ReentryAvailability.ONLINE, available, nowMs = 1_500L),
        ).outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, incompleteOutcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, incompleteOutcome.degradedReason)
        assertTrue(incompleteOutcome.layout.windows.isEmpty())

        val sameTitleReplacement = SpatialObjectId(
            idsKind(snapshot),
            "other-source",
            idsId(snapshot),
        )
        val allDeleted = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, setOf(sameTitleReplacement), nowMs = 1_500L),
        ).outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, allDeleted.status)
        assertEquals(ReentryDegradeReason.NO_VALID_LAYOUT_OBJECTS, allDeleted.degradedReason)
        assertTrue(allDeleted.layout.windows.isEmpty())
        assertNull(allDeleted.selectedObject)
        assertNull(allDeleted.playback)
        assertTrue(allDeleted.effects.isEmpty())
        assertEquals(2, allDeleted.droppedWindowCount)

        // Partial deletion: deleted media window and playback are dropped, live window stays bound.
        val primaryOnly = setOf(available.first())
        val partialMediaGone = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, primaryOnly, nowMs = 1_500L),
        ).outcome
        assertEquals(ReentryStatus.RESTORED, partialMediaGone.status)
        assertEquals(1, partialMediaGone.droppedWindowCount)
        assertEquals(listOf(available.first()), partialMediaGone.layout.windows.map { it.objectId })
        assertEquals(available.first(), partialMediaGone.selectedObject)
        assertNull(partialMediaGone.playback)
        assertNull(partialMediaGone.layout.secondaryContainerId)
        assertEquals(
            listOf(SpaceReentryEffect.RESTORE_LAYOUT, SpaceReentryEffect.RESTORE_SELECTION),
            partialMediaGone.effects,
        )

        // Primary deleted: remaining window promotes safely, selection clears, media playback survives.
        val mediaOnly = setOf(available.last())
        val primaryGone = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.ONLINE, mediaOnly, nowMs = 1_500L),
        ).outcome
        assertEquals(ReentryStatus.RESTORED, primaryGone.status)
        assertEquals(1, primaryGone.droppedWindowCount)
        assertEquals("cinema", primaryGone.layout.primaryContainerId)
        assertNull(primaryGone.layout.secondaryContainerId)
        assertEquals(available.last(), primaryGone.layout.window("cinema")?.objectId)
        assertNull(primaryGone.selectedObject)
        assertEquals(snapshot.playback, primaryGone.playback)
        assertEquals(
            listOf(SpaceReentryEffect.RESTORE_LAYOUT, SpaceReentryEffect.RESTORE_PLAYBACK_POSITION),
            primaryGone.effects,
        )
    }

    private fun idsKind(snapshot: SpaceSnapshot): SpatialObjectKind =
        snapshot.layout.windows.first { it.containerId == "cinema" }.objectId.kind

    private fun idsId(snapshot: SpaceSnapshot): String =
        snapshot.layout.windows.first { it.containerId == "cinema" }.objectId.id

    // SPACE-03

    @Test
    fun sceneAndTabSwitchPreservesLayoutAndPlaybackPositionWithoutReplayingPendingDecisions() {
        val (snapshot, available) = sampleSnapshot(withPendingDecision = true)
        val original = SpaceSceneState(
            activeSceneId = "scene:cave",
            layout = snapshot.layout,
            selectedObject = snapshot.selectedObject,
            playback = snapshot.playback,
            pendingDecision = snapshot.pendingDecision,
        )

        val switchedToTab = SpaceSceneSwitch.switchScene(original, "tab:cinema", available)
        assertEquals("tab:cinema", switchedToTab.activeSceneId)
        assertEquals(snapshot.layout, switchedToTab.layout)
        assertEquals(snapshot.playback, switchedToTab.playback)
        assertEquals(snapshot.selectedObject, switchedToTab.selectedObject)
        assertNull(switchedToTab.pendingDecision)
        assertTrue(switchedToTab.preservedScenes.containsKey("scene:cave"))

        // Mutate layout and playback position in the second tab.
        val movedTabLayout = applied(
            SpaceLayoutOps.moveWindow(switchedToTab.layout, WorkspaceContainerId.MAIN_PLANAR, 200, 150),
        ).layout
        val movedPlayback = switchedToTab.playback!!.copy(positionMs = 5_400L, wasPlaying = false)
        val mutatedTab = switchedToTab.copy(
            layout = movedTabLayout,
            playback = movedPlayback,
            pendingDecision = null,
        )

        val backToScene = SpaceSceneSwitch.switchScene(mutatedTab, "scene:cave", available)
        assertEquals(snapshot.layout, backToScene.layout)
        assertEquals(snapshot.playback, backToScene.playback)
        assertEquals(snapshot.pendingDecision, backToScene.pendingDecision)
        assertFalse(backToScene.preservedScenes.getValue("scene:cave").pendingDecision == null)
        assertEquals(movedTabLayout, backToScene.preservedScenes.getValue("tab:cinema").layout)
        assertEquals(movedPlayback, backToScene.preservedScenes.getValue("tab:cinema").playback)

        val backToTab = SpaceSceneSwitch.switchScene(backToScene, "tab:cinema", available)
        assertEquals(movedTabLayout, backToTab.layout)
        assertEquals(movedPlayback, backToTab.playback)
        assertNull(backToTab.pendingDecision)

        // Switching to the already active scene is a byte-for-byte no-op.
        val sameScene = SpaceSceneSwitch.switchScene(backToTab, "tab:cinema", available)
        assertEquals(backToTab, sameScene)
        assertTrue(sameScene === backToTab)

        // A preserved scene referencing a deleted object degrades to safe defaults on return.
        val preservedStale = backToScene.copy(
            preservedScenes = backToScene.preservedScenes + (
                "scene:stale" to PreservedSceneState(
                    sceneId = "scene:stale",
                    layout = snapshot.layout,
                    selectedObject = snapshot.selectedObject,
                    playback = snapshot.playback,
                    pendingDecision = null,
                )
                ),
        )
        val staleAvailable = setOf(
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "other-source", available.last().id),
        )
        val returnedStale = SpaceSceneSwitch.switchScene(preservedStale, "scene:stale", staleAvailable)
        assertTrue(returnedStale.layout.windows.isEmpty())
        assertNull(returnedStale.selectedObject)
        assertNull(returnedStale.playback)
    }

    // Bridge and end-to-end state capture/restore

    @Test
    fun bridgeCapturesStableBindingsAndValidPlaybackOnly() {
        val base = WorkspaceState.initial()
        val mediaUrl = "https://media.example/demo.mp4"
        val cinema = CinemaPlaybackState(
            positionMs = 3_000L,
            durationMs = 6_000L,
            isPlaying = true,
            sourceUrl = mediaUrl,
            activeTitle = "Demo Reel",
        )
        val state = base.copy(
            openWindowIds = linkedSetOf(
                WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                WorkspaceContainerId.MAIN_PLANAR,
                WorkspaceContainerId.AUX_LOG_PLANAR,
            ),
            cinemaState = cinema,
            leftWingModule = WingSlotModule.TELEMETRY_SUMMARY,
            leftWingVisible = false,
            rightWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
            rightWingVisible = true,
        )
        val snapshot = SpaceWorkspaceBridge.captureSnapshot(
            state = state,
            snapshotId = "leave-bridge",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = 5_000L,
            sceneId = "scene:alpine",
        )
        assertTrue(snapshot.isComplete)
        assertEquals("scene:alpine", snapshot.sceneId)
        val layout = snapshot.layout
        assertEquals(WorkspaceContainerId.MAIN_PLANAR, layout.primaryContainerId)
        assertEquals(3, layout.windows.size)
        val mainObject = layout.window(WorkspaceContainerId.MAIN_PLANAR)?.objectId
        assertEquals(SpaceWorkspaceBridge.agentObjectId("architect"), mainObject)
        val cinemaObject = layout.window(WorkspaceContainerId.CINEMA_PLAYER_PLANAR)?.objectId
        assertEquals(SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", mediaUrl), cinemaObject)
        assertEquals(
            SpatialObjectId(SpatialObjectKind.STREAM_TARGET, "workspace", "stream-main"),
            layout.window(WorkspaceContainerId.AUX_LOG_PLANAR)?.objectId,
        )
        assertEquals(PlaybackCheckpoint(cinemaObject!!, 3_000L, 6_000L, wasPlaying = true), snapshot.playback)
        assertEquals(mainObject, snapshot.selectedObject)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, layout.wing(WingSlotSide.LEFT).module)
        assertFalse(layout.wing(WingSlotSide.LEFT).open)
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, layout.wing(WingSlotSide.RIGHT).module)
        assertTrue(layout.wing(WingSlotSide.RIGHT).open)

        // Binding remains stable when the agents list is reordered or another agent is active.
        val reordered = state.copy(agents = state.agents.reversed())
        assertEquals(layout.windows, SpaceWorkspaceBridge.captureLayout(reordered).windows)
        val coderActive = reordered.copy(activeAgentId = "coder")
        val coderLayout = SpaceWorkspaceBridge.captureLayout(coderActive)
        assertEquals(
            SpatialObjectId(SpatialObjectKind.AGENT_SESSION, "workspace", "coder"),
            coderLayout.window(WorkspaceContainerId.MAIN_PLANAR)?.objectId,
        )
        assertEquals(
            SpatialObjectId(SpatialObjectKind.AGENT_SESSION, "workspace", "coder"),
            SpaceWorkspaceBridge.captureSelection(coderActive),
        )

        // Closed cinema window or invalid telemetry means playback is unavailable, never zero-filled.
        val cinemaClosed = state.copy(openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR))
        assertNull(SpaceWorkspaceBridge.capturePlayback(cinemaClosed))
        val invalidPosition = state.copy(cinemaState = cinema.copy(positionMs = 9_000L))
        assertNull(SpaceWorkspaceBridge.capturePlayback(invalidPosition))
        val zeroDuration = state.copy(cinemaState = cinema.copy(durationMs = 0L))
        assertNull(SpaceWorkspaceBridge.capturePlayback(zeroDuration))
        val noMediaIdentity = state.copy(
            cinemaState = cinema.copy(sourceUrl = " ", activeTitle = " "),
        )
        assertNull(SpaceWorkspaceBridge.capturePlayback(noMediaIdentity))

        // Bridge snapshot roundtrips and restores through the tri-state engine.
        val encoded = SpaceSnapshotCodec.encode(snapshot)
        val decodedSnapshot = (SpaceSnapshotCodec.decode(encoded) as SpaceSnapshotDecodeResult.Decoded).snapshot
        assertEquals(snapshot, decodedSnapshot)
        val availableObjects = layout.windows.map { it.objectId }.toSet()
        val reentry = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(decodedSnapshot, ReentryAvailability.ONLINE, availableObjects, nowMs = 6_000L),
        ).outcome
        assertEquals(ReentryStatus.RESTORED, reentry.status)
        assertEquals(snapshot.layout, reentry.layout)
        assertEquals(snapshot.playback, reentry.playback)
        assertFalse(reentry.autoPlay)
        assertFalse(reentry.decisionAutoApproved)
    }

    @Test
    fun structureRejectsOpenAndClosedContainerOrObjectConflicts() {
        val (layout, _) = twoWindowLayout()
        val closed = applied(SpaceLayoutOps.closeWindow(layout, "cinema")).layout
        val closedRecord = closed.closedWindows.single()
        assertTrue(closed.isValidStructure)

        val conflictingContainer = closed.copy(
            windows = closed.windows + BoundWindow(
                containerId = closedRecord.containerId,
                objectId = objectId("other-doc"),
                rect = WindowRect(10, 10, 400, 300),
            ),
        )
        assertFalse(conflictingContainer.isValidStructure)
        assertEquals(
            SpaceDecodeFailure.INVALID_STRUCTURE,
            (SpaceLayoutCodec.decode(SpaceLayoutCodec.encode(conflictingContainer)) as SpaceLayoutDecodeResult.Degraded).reason,
        )

        val conflictingObject = closed.copy(
            windows = closed.windows + BoundWindow(
                containerId = "reopened",
                objectId = closedRecord.objectId,
                rect = WindowRect(10, 10, 400, 300),
            ),
        )
        assertFalse(conflictingObject.isValidStructure)
        assertEquals(
            SpaceDecodeFailure.INVALID_STRUCTURE,
            (SpaceLayoutCodec.decode(SpaceLayoutCodec.encode(conflictingObject)) as SpaceLayoutDecodeResult.Degraded).reason,
        )

        // A snapshot carrying a conflicting layout decodes as degraded, never Decoded.
        val snapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-conflict",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = closed,
        )
        val conflictingSnapshot = snapshot.copy(layout = conflictingObject)
        val decoded = SpaceSnapshotCodec.decode(SpaceSnapshotCodec.encode(conflictingSnapshot))
        assertEquals(SpaceDecodeFailure.INVALID_STRUCTURE, (decoded as SpaceSnapshotDecodeResult.Degraded).reason)
    }

    @Test
    fun initialRejectsInvalidPrimaryObjectAndContainer() {
        assertThrows(IllegalArgumentException::class.java) {
            SpaceLayout.initial(SpatialObjectId(SpatialObjectKind.DOCUMENT, " ", "doc-1"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpaceLayout.initial(SpatialObjectId(SpatialObjectKind.DOCUMENT, "vault", " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpaceLayout.initial(objectId("doc-1"), containerId = " ")
        }
        val layout = SpaceLayout.initial(objectId("doc-1"))
        assertEquals(WorkspaceContainerId.MAIN_PLANAR, layout.primaryContainerId)
        assertTrue(layout.isValidStructure)
    }

    @Test
    fun bindWindowRejectsInvalidBoundsContainerAndObject() {
        val primary = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        val invalidBoundsLayout = SpaceLayout(
            bounds = SpaceLayoutBounds(width = 0, height = 0),
            windows = emptyList(),
        )
        rejected(
            SpaceLayoutOps.bindWindow(invalidBoundsLayout, "second", objectId("doc")),
            SpaceLayoutRejection.INVALID_BOUNDS,
        )
        val layout = SpaceLayout.initial(primary)
        rejected(
            SpaceLayoutOps.bindWindow(layout, " ", objectId("doc")),
            SpaceLayoutRejection.INVALID_CONTAINER,
        )
        rejected(
            SpaceLayoutOps.bindWindow(layout, "second", SpatialObjectId(SpatialObjectKind.DOCUMENT, " ", "doc")),
            SpaceLayoutRejection.INVALID_OBJECT,
        )
        rejected(
            SpaceLayoutOps.bindWindow(layout, "second", SpatialObjectId(SpatialObjectKind.DOCUMENT, "vault", " ")),
            SpaceLayoutRejection.INVALID_OBJECT,
        )
        assertEquals(1, layout.windows.size)
        assertTrue(layout.isValidStructure)
    }

    @Test
    fun offlineReentryDegradesExpiredAndIncompleteSnapshotsAndHoldsPendingDecision() {
        val (snapshot, available) = sampleSnapshot(withPendingDecision = true, nowMs = 1_000L, ttlMs = 1_000L)
        val held = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.OFFLINE, available, nowMs = 2_000L),
        ).outcome
        assertEquals(ReentryStatus.OFFLINE_RETAINED, held.status)
        assertFalse(held.online)
        assertEquals(snapshot.pendingDecision, held.pendingDecision)
        assertFalse(held.decisionAutoApproved)
        assertFalse(held.autoPlay)
        assertTrue(held.layout.windows.isEmpty())
        assertEquals(
            listOf(
                SpaceReentryEffect.SURFACE_OFFLINE,
                SpaceReentryEffect.RETAIN_SNAPSHOT,
                SpaceReentryEffect.HOLD_PENDING_DECISION,
            ),
            held.effects,
        )

        val expired = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.OFFLINE, available, nowMs = 2_001L),
        ).outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, expired.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_EXPIRED, expired.degradedReason)
        assertFalse(expired.online)
        assertNull(expired.pendingDecision)
        assertTrue(expired.effects.isEmpty())
        assertEquals(snapshot, expired.retainedSnapshot)

        val incomplete = snapshot.copy(snapshotId = " ")
        val incompleteOutcome = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(incomplete, ReentryAvailability.OFFLINE, available, nowMs = 1_500L),
        ).outcome
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, incompleteOutcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_INCOMPLETE, incompleteOutcome.degradedReason)
        assertFalse(incompleteOutcome.online)
        assertNull(incompleteOutcome.pendingDecision)
        assertTrue(incompleteOutcome.effects.isEmpty())
    }

    @Test
    fun reentryCacheKeyEscapesSeparatorsAndInvalidatesOnAvailabilityOrExpiryChange() {
        val (baseSnapshot, available) = sampleSnapshot(nowMs = 1_000L, ttlMs = 1_000L)
        val pipeA = baseSnapshot.copy(snapshotId = "a|b", sceneId = "c")
        val pipeB = baseSnapshot.copy(snapshotId = "a", sceneId = "b|c")
        val firstRequest = SpaceReentryRequest(pipeA, ReentryAvailability.ONLINE, available, nowMs = 1_500L)
        val first = SpaceReentryEngine.reenter(SpaceReentrySession(), firstRequest)
        assertTrue(first.ledgerAppended)
        assertEquals(ReentryStatus.RESTORED, first.outcome.status)
        assertFalse(first.outcome.alreadyApplied)

        // Escaped key fields keep pipe-bearing ids from colliding with a different split.
        val second = SpaceReentryEngine.reenter(
            first.session,
            SpaceReentryRequest(pipeB, ReentryAvailability.ONLINE, available, nowMs = 1_500L),
        )
        assertTrue(second.ledgerAppended)
        assertFalse(second.outcome.alreadyApplied)
        assertEquals(ReentryStatus.RESTORED, second.outcome.status)
        assertEquals(2, second.session.ledger.size)
        assertEquals(listOf("a|b", "a"), second.session.ledger.map { it.snapshotId })

        val repeated = SpaceReentryEngine.reenter(second.session, firstRequest)
        assertFalse(repeated.ledgerAppended)
        assertTrue(repeated.outcome.alreadyApplied)
        assertTrue(repeated.outcome.effects.isEmpty())

        // A changed available-object set recomputes instead of reusing the cached outcome.
        val fewerObjects = SpaceReentryEngine.reenter(
            second.session,
            SpaceReentryRequest(pipeA, ReentryAvailability.ONLINE, setOf(available.first()), nowMs = 1_500L),
        )
        assertTrue(fewerObjects.ledgerAppended)
        assertFalse(fewerObjects.outcome.alreadyApplied)
        assertEquals(ReentryStatus.RESTORED, fewerObjects.outcome.status)
        assertEquals(1, fewerObjects.outcome.droppedWindowCount)
        assertNull(fewerObjects.outcome.playback)

        // Crossing the expiry boundary must not return the cached RESTORED outcome.
        val expired = SpaceReentryEngine.reenter(
            second.session,
            SpaceReentryRequest(pipeA, ReentryAvailability.ONLINE, available, nowMs = 2_001L),
        )
        assertTrue(expired.ledgerAppended)
        assertFalse(expired.outcome.alreadyApplied)
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, expired.outcome.status)
        assertEquals(ReentryDegradeReason.SNAPSHOT_EXPIRED, expired.outcome.degradedReason)

        val expiredRepeat = SpaceReentryEngine.reenter(
            expired.session,
            SpaceReentryRequest(pipeA, ReentryAvailability.ONLINE, available, nowMs = 2_001L),
        )
        assertFalse(expiredRepeat.ledgerAppended)
        assertTrue(expiredRepeat.outcome.alreadyApplied)
        assertEquals(ReentryStatus.DEGRADED_SAFE_DEFAULT, expiredRepeat.outcome.status)
        assertTrue(expiredRepeat.outcome.effects.isEmpty())
    }

    @Test
    fun bridgeMediaIdentityRequiresValidUrlAndRejectsDefaultTelemetry() {
        val base = WorkspaceState.initial()
        val cinemaOpen = base.copy(openWindowIds = setOf(WorkspaceContainerId.CINEMA_PLAYER_PLANAR))
        val firstUrl = "https://media.example/first.mp4"
        val secondUrl = "https://media.example/second.mp4"
        val first = cinemaOpen.copy(
            cinemaState = CinemaPlaybackState(
                positionMs = 1_200L,
                durationMs = 6_000L,
                sourceUrl = firstUrl,
                activeTitle = "Same Title",
            ),
        )
        val second = cinemaOpen.copy(cinemaState = first.cinemaState.copy(sourceUrl = secondUrl))
        val firstId = SpaceWorkspaceBridge.cinemaMediaObjectId(first.cinemaState)
        val secondId = SpaceWorkspaceBridge.cinemaMediaObjectId(second.cinemaState)
        assertEquals(SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", firstUrl), firstId)
        assertEquals(SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", secondUrl), secondId)
        assertNotEquals(firstId, secondId)
        assertEquals("Same Title", first.cinemaState.activeTitle)
        assertEquals("Same Title", second.cinemaState.activeTitle)

        // A title without a URL is never a media identity and never merges same-title items.
        val sameTitleNoUrl = cinemaOpen.copy(
            cinemaState = first.cinemaState.copy(sourceUrl = " ", activeTitle = "Same Title"),
        )
        assertNull(SpaceWorkspaceBridge.cinemaMediaObjectId(sameTitleNoUrl.cinemaState))
        val noUrlSnapshot = SpaceWorkspaceBridge.captureSnapshot(
            state = sameTitleNoUrl,
            snapshotId = "leave-no-url",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = 5_000L,
            sceneId = "scene:alpine",
        )
        assertTrue(noUrlSnapshot.layout.windows.isEmpty())
        assertNull(noUrlSnapshot.playback)

        // Whitespace or control characters make the URL invalid.
        val invalidUrl = cinemaOpen.copy(
            cinemaState = first.cinemaState.copy(sourceUrl = "https://media.example/a b.mp4"),
        )
        assertNull(SpaceWorkspaceBridge.cinemaMediaObjectId(invalidUrl.cinemaState))

        // Unloaded default telemetry (position 0 / default duration) is never a checkpoint.
        val defaultTelemetry = cinemaOpen.copy(
            cinemaState = CinemaPlaybackState(sourceUrl = firstUrl, activeTitle = "Same Title"),
        )
        assertEquals(
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", firstUrl),
            SpaceWorkspaceBridge.cinemaMediaObjectId(defaultTelemetry.cinemaState),
        )
        assertNull(SpaceWorkspaceBridge.capturePlayback(defaultTelemetry))
        val defaultSnapshot = SpaceWorkspaceBridge.captureSnapshot(
            state = defaultTelemetry,
            snapshotId = "leave-default-telemetry",
            trigger = SpaceLeaveTrigger.HOME,
            nowMs = 5_000L,
            sceneId = "scene:alpine",
        )
        assertNull(defaultSnapshot.playback)
        assertEquals(1, defaultSnapshot.layout.windows.size)
        assertTrue(defaultSnapshot.layout.window(WorkspaceContainerId.CINEMA_PLAYER_PLANAR) != null)

        // Real telemetry with the same title still yields a checkpoint bound to the URL object.
        assertEquals(
            PlaybackCheckpoint(firstId!!, 1_200L, 6_000L, wasPlaying = true),
            SpaceWorkspaceBridge.capturePlayback(first),
        )
    }
}
