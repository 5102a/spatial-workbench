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

    private fun rejected(
        mutation: SpaceLayoutMutation,
        reason: SpaceLayoutRejection,
        detail: SpaceLayoutRejectionDetail? = null,
    ) {
        assertTrue("expected Rejected but was $mutation", mutation is SpaceLayoutMutation.Rejected)
        val rejection = mutation as SpaceLayoutMutation.Rejected
        assertEquals(reason, rejection.reason)
        assertEquals(detail, rejection.detail)
    }

    private fun objectId(
        id: String,
        kind: SpatialObjectKind = SpatialObjectKind.DOCUMENT,
        source: String = "test",
    ): SpatialObjectId = SpatialObjectId(kind, source, id)

    private fun twoWindowLayout(): Pair<SpaceLayout, Pair<SpatialObjectId, SpatialObjectId>> {
        val primary = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        val secondary = objectId("https://media.example/cinema.mp4", SpatialObjectKind.MEDIA_ASSET, "cinema-url")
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

    // Instance identity, dual-instance layout, offline restore

    @Test
    fun windowInstanceIdentitySeparatesDeviceScreenInstanceAndGeneration() {
        val base = SpaceWindowInstanceId.parse(WorkspaceContainerId.AUX_LOG_PLANAR)!!
        assertTrue(base.isValid)
        assertEquals("", base.instanceTag)
        assertEquals(WorkspaceContainerId.AUX_LOG_PLANAR, base.containerId)

        val taggedId = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val tagged = SpaceWindowInstanceId.parse(taggedId)!!
        assertEquals("stream-2", tagged.instanceTag)
        assertEquals(taggedId, tagged.containerId)
        assertFalse(base.sameInstance(tagged))
        assertNotEquals(base.stableKey, tagged.stableKey)

        val otherDevice = SpaceWindowInstanceId.parse(taggedId, deviceId = "device:second")!!
        val otherScreen = SpaceWindowInstanceId.parse(taggedId, screenId = "screen:external")!!
        val nextGeneration = tagged.nextGeneration()
        assertFalse(tagged.sameInstance(otherDevice))
        assertFalse(tagged.sameInstance(otherScreen))
        assertFalse(tagged.sameInstance(nextGeneration))
        assertEquals(4, listOf(base, tagged, otherDevice, otherScreen).map { it.stableKey }.toSet().size)
        assertEquals(5, listOf(base, tagged, otherDevice, otherScreen, nextGeneration).map { it.stableKey }.toSet().size)

        assertNull(SpaceWindowInstanceId.parse(" "))
        assertNull(SpaceWindowInstanceId.parse("${WorkspaceContainerId.AUX_LOG_PLANAR}: bad tag"))
        assertNull(SpaceWorkspaceBridge.windowInstanceId(" "))
        assertEquals("stream-2", SpaceWorkspaceBridge.windowInstanceId(taggedId)?.instanceTag)
        assertEquals(
            SpatialObjectKind.STREAM_TARGET,
            SpaceWorkspaceBridge.instanceObjectId(
                WorkspaceState.initial(),
                taggedId,
            )?.kind,
        )
    }

    @Test
    fun dualInstanceSwapCloseAndReopenAreIdempotentWithoutDuplicateWindows() {
        val bounds = SpaceLayoutBounds(width = 1600, height = 900, minWindowWidth = 320, minWindowHeight = 240)
        val firstContainer = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        val secondContainer = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val first = objectId("stream-main#stream-1", SpatialObjectKind.STREAM_TARGET, "workspace")
        val second = objectId("stream-main#stream-2", SpatialObjectKind.STREAM_TARGET, "workspace")
        var layout = SpaceLayout.initial(first, bounds, firstContainer)
        layout = applied(
            SpaceLayoutOps.bindWindow(layout, secondContainer, second, WindowRect(600, 300, 640, 360)),
        ).layout
        layout = applied(SpaceLayoutOps.assignSecondary(layout, secondContainer)).layout
        assertEquals(2, layout.windows.size)

        val swapped = applied(SpaceLayoutOps.swapWindowRects(layout, firstContainer, secondContainer)).layout
        assertEquals(layout.window(firstContainer)!!.rect, swapped.window(secondContainer)!!.rect)
        assertEquals(layout.window(secondContainer)!!.rect, swapped.window(firstContainer)!!.rect)
        assertEquals(first, swapped.window(firstContainer)?.objectId)
        assertEquals(second, swapped.window(secondContainer)?.objectId)
        assertEquals(SpaceWindowRole.PRIMARY, swapped.roleOf(firstContainer))
        assertEquals(SpaceWindowRole.SECONDARY, swapped.roleOf(secondContainer))
        assertEquals(layout, applied(SpaceLayoutOps.swapWindowRects(swapped, firstContainer, secondContainer)).layout)
        assertTrue(swapped.isValidStructure)
        rejected(
            SpaceLayoutOps.swapWindowRects(layout, firstContainer, firstContainer),
            SpaceLayoutRejection.INVALID_CONTAINER,
            SpaceLayoutRejectionDetail.SAME_WINDOW_INSTANCE,
        )
        rejected(
            SpaceLayoutOps.swapWindowRects(layout, firstContainer, "missing"),
            SpaceLayoutRejection.UNKNOWN_WINDOW,
        )
        rejected(
            SpaceLayoutOps.swapWindowRects(layout, " ", secondContainer),
            SpaceLayoutRejection.INVALID_CONTAINER,
        )

        val closed = applied(SpaceLayoutOps.closeWindow(swapped, secondContainer)).layout
        assertNull(closed.window(secondContainer))
        assertEquals(1, closed.closedWindows.size)

        val reopened = applied(SpaceLayoutOps.reopenWindow(closed, secondContainer, second))
        assertEquals(secondContainer, reopened.restoredContainerId)
        val once = reopened.layout
        assertEquals(2, once.windows.size)
        assertEquals(second, once.window(secondContainer)?.objectId)
        assertEquals(SpaceWindowRole.SECONDARY, once.roleOf(secondContainer))
        assertTrue(once.closedWindows.isEmpty())
        assertTrue(once.isValidStructure)

        var repeated = once
        repeat(3) {
            val again = applied(SpaceLayoutOps.reopenWindow(repeated, secondContainer, second))
            assertEquals(secondContainer, again.restoredContainerId)
            repeated = again.layout
            assertEquals(2, repeated.windows.size)
            assertTrue(repeated.isValidStructure)
        }
        assertEquals(once, repeated)

        rejected(
            SpaceLayoutOps.reopenWindow(once, secondContainer, first),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
        )
        rejected(
            SpaceLayoutOps.reopenWindow(once, "third", second),
            SpaceLayoutRejection.OBJECT_ALREADY_BOUND,
        )
        rejected(
            SpaceLayoutOps.reopenWindow(once, " ", second),
            SpaceLayoutRejection.INVALID_CONTAINER,
        )
        rejected(
            SpaceLayoutOps.reopenWindow(once, secondContainer, SpatialObjectId(SpatialObjectKind.DOCUMENT, " ", "x")),
            SpaceLayoutRejection.INVALID_OBJECT,
        )
        val stale = applied(SpaceLayoutOps.closeWindow(once, secondContainer)).layout
        val unbound = objectId("stream-main#stream-3", SpatialObjectKind.STREAM_TARGET, "workspace")
        rejected(
            SpaceLayoutOps.reopenWindow(stale, secondContainer, unbound),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
        )
        rejected(
            SpaceLayoutOps.reopenWindow(stale, secondContainer, first),
            SpaceLayoutRejection.OBJECT_ALREADY_BOUND,
        )
        assertEquals(1, stale.windows.size)
    }

    @Test
    fun offlineRestoreKeepsRemotePositionsOnlyAndNeverReplaysControlOrApprovals() {
        val bounds = SpaceLayoutBounds(width = 1600, height = 900, minWindowWidth = 320, minWindowHeight = 240)
        val remoteAgent = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        val remoteStream = objectId("stream-main", SpatialObjectKind.STREAM_TARGET, "workspace")
        val localDoc = objectId("doc-1", SpatialObjectKind.DOCUMENT, "vault")
        var layout = SpaceLayout.initial(remoteAgent, bounds, WorkspaceContainerId.MAIN_PLANAR)
        layout = applied(
            SpaceLayoutOps.bindWindow(layout, WorkspaceContainerId.AUX_LOG_PLANAR, remoteStream, WindowRect(500, 200, 640, 360)),
        ).layout
        layout = applied(
            SpaceLayoutOps.bindWindow(layout, "local-doc", localDoc, WindowRect(120, 120, 480, 320)),
        ).layout
        layout = applied(
            SpaceLayoutOps.configureWing(layout, WingSlotSide.LEFT, WingSlotModule.CINEMA_NOW_PLAYING, remoteStream),
        ).layout
        val snapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-offline",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = layout,
            selectedObject = remoteAgent,
            playback = PlaybackCheckpoint(remoteStream, 1_200L, 6_000L, wasPlaying = true),
            pendingDecision = PendingDecision("req-9", "sha256-9"),
        )
        val available = setOf(remoteAgent, remoteStream, localDoc)
        val authority = SpaceControlAuthority(remoteStream, "device:local#epoch-3", 3L)

        val restored = SpaceOfflineRestore.restore(snapshot, available, listOf(authority))
        assertEquals(3, restored.layout.windows.size)
        assertTrue(restored.layout.isValidStructure)
        assertEquals(listOf(remoteAgent, remoteStream), restored.offlineObjects)
        assertEquals(listOf(localDoc), restored.localObjects)
        assertEquals(
            layout.window(WorkspaceContainerId.AUX_LOG_PLANAR)!!.rect,
            restored.layout.window(WorkspaceContainerId.AUX_LOG_PLANAR)?.rect,
        )
        assertEquals(1, restored.droppedAuthorityCount)
        assertEquals(listOf("req-9"), restored.droppedDecisionIds.map { it.requestId })
        assertNull(restored.layout.wing(WingSlotSide.LEFT).objectId)
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, restored.layout.wing(WingSlotSide.LEFT).module)

        val again = SpaceOfflineRestore.restore(snapshot, available, listOf(authority))
        assertEquals(restored.layout, again.layout)

        // A vanished remote object is dropped, never rebound to a same-source neighbour.
        val streamGone = SpaceOfflineRestore.restore(snapshot, setOf(remoteAgent, localDoc))
        assertNull(streamGone.layout.window(WorkspaceContainerId.AUX_LOG_PLANAR))
        assertEquals(2, streamGone.layout.windows.size)
        assertEquals(listOf(localDoc), streamGone.localObjects)

        assertEquals(SpaceObjectResidency.REMOTE, remoteStream.residency)
        assertEquals(SpaceObjectResidency.LOCAL, localDoc.residency)
        assertEquals(
            SpaceObjectResidency.REMOTE,
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, "https://media.example/u").residency,
        )

        val reentry = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(snapshot, ReentryAvailability.OFFLINE, available, nowMs = 2_000L),
        ).outcome
        assertEquals(ReentryStatus.OFFLINE_RETAINED, reentry.status)
        assertFalse(reentry.online)
        assertFalse(reentry.decisionAutoApproved)
        assertFalse(reentry.autoPlay)
        assertEquals(snapshot, reentry.retainedSnapshot)
        assertEquals(snapshot.pendingDecision, reentry.pendingDecision)
    }

    // Blind-review regressions (route 402)

    @Test
    fun instanceIdentityRejectsInvalidFieldsOnConstructionAndCopy() {
        val base = SpaceWindowInstanceId.parse(WorkspaceContainerId.AUX_LOG_PLANAR)!!
        for (bad in listOf("", " ", "dev id", "dev\tid", "dev\u0000id")) {
            assertThrows(IllegalArgumentException::class.java) { base.copy(deviceId = bad) }
            assertThrows(IllegalArgumentException::class.java) { base.copy(screenId = bad) }
            assertThrows(IllegalArgumentException::class.java) { base.copy(baseContainerId = bad) }
        }
        for (bad in listOf(" ", "dev id", "dev\tid", "dev\u0000id")) {
            assertThrows(IllegalArgumentException::class.java) { base.copy(instanceTag = bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { base.copy(baseContainerId = "a:b") }
        assertThrows(IllegalArgumentException::class.java) { base.copy(generation = -1L) }
        assertThrows(IllegalArgumentException::class.java) { base.copy(generation = Long.MIN_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { SpaceControlAuthority(objectId("d"), "holder id", 0L) }
        assertThrows(IllegalArgumentException::class.java) { SpaceControlAuthority(objectId("d"), "h", -1L) }
        assertNull(SpaceWindowInstanceId.parse(WorkspaceContainerId.AUX_LOG_PLANAR, deviceId = " "))
        assertNull(SpaceWindowInstanceId.parse("${WorkspaceContainerId.AUX_LOG_PLANAR}:a\nb"))
        assertEquals(Long.MAX_VALUE, base.copy(generation = Long.MAX_VALUE).nextGeneration().generation)
        assertEquals(1L, base.nextGeneration().generation)
    }

    @Test
    fun instanceObjectIdsUseLengthPrefixesAndNeverCollide() {
        val state = WorkspaceState.initial()
        fun id(baseId: String, tag: String): String? =
            SpaceWorkspaceBridge.instanceObjectId(
                state.copy(openWindowIds = emptySet()),
                SpaceWindowInstanceId("dev", "scr", baseId, tag, 0L).containerId,
            )?.id
        // Old `base#tag` encoding made `("x", "y")` and `("x#y", "")` the same id.
        val xTagY = id("x", "y")!!
        val xHashY = id("x#y", "")!!
        assertEquals("x#y", xHashY)
        assertNotEquals(xTagY, xHashY)
        assertNotEquals(id("x", "y"), id("x", "yy"))
        assertNotEquals(id("ab", "c"), id("a", "bc"))
        val cutUrl = "https://media.example/a#cut"
        val taggedCut = SpaceWorkspaceBridge.instanceObjectId(
            WorkspaceState.initial().copy(
                openWindowIds = setOf(WorkspaceContainerId.CINEMA_PLAYER_PLANAR),
                cinemaState = CinemaPlaybackState(sourceUrl = cutUrl),
            ),
            "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:t",
        )!!
        val plainCut = SpaceWorkspaceBridge.cinemaMediaObjectId(CinemaPlaybackState(sourceUrl = cutUrl))!!
        assertTrue(plainCut.id.contains("#cut"))
        assertNotEquals(plainCut.stableKey, taggedCut.stableKey)
        assertFalse(taggedCut.id.startsWith("$cutUrl#"))
        // Decoding both ids through the v1 codec keeps them distinct.
        val layout = SpaceLayout.initial(taggedCut, containerId = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:t")
        val decoded = (SpaceLayoutCodec.decode(SpaceLayoutCodec.encode(layout)) as SpaceLayoutDecodeResult.Decoded).layout
        assertEquals(taggedCut, decoded.windows.single().objectId)
    }

    @Test
    fun reopenNeverCrossBindsInstancesOrOverlapsPrimaryAndSecondary() {
        val first = objectId("a")
        val second = objectId("b")
        val third = objectId("c")
        val bounds = SpaceLayoutBounds(width = 1600, height = 900, minWindowWidth = 320, minWindowHeight = 240)
        val container = "${WorkspaceContainerId.AUX_LOG_PLANAR}:one"
        val other = "${WorkspaceContainerId.AUX_LOG_PLANAR}:two"
        var layout = SpaceLayout.initial(first, bounds)
        layout = applied(SpaceLayoutOps.bindWindow(layout, container, second, WindowRect(600, 300, 640, 360))).layout
        layout = applied(SpaceLayoutOps.assignSecondary(layout, container)).layout
        layout = applied(SpaceLayoutOps.bindWindow(layout, other, third, WindowRect(100, 100, 640, 360))).layout
        val closedB = applied(SpaceLayoutOps.closeWindow(layout, container)).layout

        // Object of closed B must not be bound to a different open container C.
        rejected(
            SpaceLayoutOps.reopenWindow(closedB, other, second),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
        )
        rejected(
            SpaceLayoutOps.reopenWindow(closedB, "cinema", second),
            SpaceLayoutRejection.OBJECT_ALREADY_BOUND,
            SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
        )
        // Object of open C must not be reused for closed B.
        rejected(SpaceLayoutOps.reopenWindow(closedB, container, third), SpaceLayoutRejection.OBJECT_ALREADY_BOUND)
        // Invalid / whitespace / unparseable container ids.
        rejected(SpaceLayoutOps.reopenWindow(closedB, "bad id", second), SpaceLayoutRejection.INVALID_CONTAINER)
        rejected(SpaceLayoutOps.reopenWindow(closedB, ":tag", second), SpaceLayoutRejection.INVALID_CONTAINER)
        rejected(SpaceLayoutOps.reopenWindow(closedB, "a:b:c ", second), SpaceLayoutRejection.INVALID_CONTAINER)
        // Structural garbage on entry is rejected before anything is applied.
        val broken = closedB.copy(primaryContainerId = null, secondaryContainerId = "nope")
        assertFalse(broken.isValidStructure)
        rejected(
            SpaceLayoutOps.reopenWindow(broken, container, second),
            SpaceLayoutRejection.INVALID_CONTAINER,
            SpaceLayoutRejectionDetail.INVALID_STRUCTURE,
        )
        rejected(
            SpaceLayoutOps.swapWindowRects(broken, other, WorkspaceContainerId.MAIN_PLANAR),
            SpaceLayoutRejection.INVALID_CONTAINER,
            SpaceLayoutRejectionDetail.INVALID_STRUCTURE,
        )

        // Reopen filling the empty primary slot never leaves primary == secondary.
        val emptyPrimary = closedB.copy(
            windows = emptyList(),
            primaryContainerId = null,
            secondaryContainerId = null,
            closedWindows = closedB.closedWindows + ClosedWindowRecord(other, third, WindowRect(100, 100, 640, 360), wasSecondary = true),
        )
        assertTrue(emptyPrimary.isValidStructure)
        val fill = applied(SpaceLayoutOps.reopenWindow(emptyPrimary, other, third))
        assertEquals(other, fill.layout.primaryContainerId)
        assertNull(fill.layout.secondaryContainerId)
        assertNotEquals(fill.layout.primaryContainerId, fill.layout.secondaryContainerId)
        assertTrue(fill.layout.isValidStructure)
        val both = applied(SpaceLayoutOps.reopenWindow(fill.layout, container, second)).layout
        assertEquals(other, both.primaryContainerId)
        assertEquals(container, both.secondaryContainerId)
        assertNotEquals(both.primaryContainerId, both.secondaryContainerId)
        val swapped = applied(SpaceLayoutOps.swapWindowRects(both, other, container)).layout
        assertEquals(fill.layout.window(other)!!.rect, swapped.window(container)!!.rect)
        assertTrue(swapped.isValidStructure)
    }

    @Test
    fun reopenMatchesTheFullFivePartInstanceIdentity() {
        val state = WorkspaceState.initial()
        val tagged = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        fun instanceObject(device: String, screen: String, generation: Long): SpatialObjectId =
            SpaceWorkspaceBridge.instanceObjectId(
                state,
                SpaceWindowInstanceId(device, screen, WorkspaceContainerId.AUX_LOG_PLANAR, "stream-1", generation),
            )!!
        val same = instanceObject(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, SpaceWindowInstanceId.DEFAULT_SCREEN_ID, 0L)
        val open = SpaceLayout.initial(objectId("p"))
        val bound = applied(SpaceLayoutOps.bindWindow(open, tagged, same)).layout
        val layout = applied(SpaceLayoutOps.assignSecondary(bound, tagged)).layout
        val closed = applied(SpaceLayoutOps.closeWindow(layout, tagged)).layout
        assertTrue(closed.closedWindows.single().wasSecondary)

        val sameInstance = SpaceWindowInstanceId.parse(tagged)!!
        val reopened = applied(SpaceLayoutOps.reopenWindow(closed, sameInstance, same))
        assertEquals(tagged, reopened.restoredContainerId)
        assertEquals(SpaceWindowRole.SECONDARY, reopened.layout.roleOf(tagged))

        val otherDevice = instanceObject("device:second", SpaceWindowInstanceId.DEFAULT_SCREEN_ID, 0L)
        val otherScreen = instanceObject(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, "screen:external", 0L)
        val nextGeneration = instanceObject(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, SpaceWindowInstanceId.DEFAULT_SCREEN_ID, 1L)
        assertNotEquals(same.stableKey, otherDevice.stableKey)
        assertNotEquals(same.stableKey, otherScreen.stableKey)
        assertNotEquals(same.stableKey, nextGeneration.stableKey)
        for (different in listOf(otherDevice, otherScreen, nextGeneration)) {
            rejected(
                SpaceLayoutOps.reopenWindow(reopened.layout, tagged, different),
                SpaceLayoutRejection.INVALID_OBJECT,
                SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
            )
            rejected(
                SpaceLayoutOps.reopenWindow(closed, tagged, different),
                SpaceLayoutRejection.INVALID_OBJECT,
                SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
            )
        }
        assertFalse(sameInstance.sameInstance(sameInstance.copy(generation = 1L)))
        assertEquals(2, reopened.layout.windows.size)
        assertEquals(1, closed.closedWindows.size)
        assertTrue(reopened.layout.isValidStructure)
    }

    @Test
    fun offlineRestoreIsRedactedKeepsLocalBindingsAndDegradesIncompleteSnapshots() {
        val remoteAgent = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        val localDoc = objectId("doc-1", SpatialObjectKind.DOCUMENT, "vault")
        val remoteStream = objectId("stream-main", SpatialObjectKind.STREAM_TARGET, "workspace")
        var layout = SpaceLayout.initial(remoteAgent)
        layout = applied(SpaceLayoutOps.bindWindow(layout, "local-doc", localDoc)).layout
        layout = applied(SpaceLayoutOps.configureWing(layout, WingSlotSide.LEFT, WingSlotModule.CINEMA_NOW_PLAYING, localDoc)).layout
        layout = applied(SpaceLayoutOps.configureWing(layout, WingSlotSide.RIGHT, WingSlotModule.ENVIRONMENT_CONTROLS, remoteStream)).layout
        val pending = PendingDecision("req-9", "sha256-9")
        val snapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-offline",
            trigger = SpaceLeaveTrigger.FOCUS_LOST,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = layout,
            pendingDecision = pending,
        )
        val restored = SpaceOfflineRestore.restore(snapshot, setOf(remoteAgent, localDoc, remoteStream), listOf(SpaceControlAuthority(remoteStream, "device:local", 3L)))
        assertEquals(localDoc, restored.layout.wing(WingSlotSide.LEFT).objectId)
        assertNull(restored.layout.wing(WingSlotSide.RIGHT).objectId)
        assertEquals(1, restored.droppedAuthorityCount)
        assertEquals(listOf("req-9"), restored.droppedDecisionIds.map { it.requestId })
        assertTrue(restored.layout.isValidStructure)

        val incomplete = snapshot.copy(sceneId = " ")
        assertFalse(incomplete.isComplete)
        val degraded = SpaceOfflineRestore.restore(incomplete, setOf(remoteAgent, localDoc, remoteStream), listOf(SpaceControlAuthority(remoteStream, "device:local", 3L)))
        assertTrue(degraded.layout.windows.isEmpty())
        assertTrue(degraded.localObjects.isEmpty())
        assertTrue(degraded.offlineObjects.isEmpty())
        assertNull(degraded.playback)
        assertEquals(1, degraded.droppedAuthorityCount)
        assertEquals(listOf("req-9"), degraded.droppedDecisionIds.map { it.requestId })

        assertThrows(IllegalArgumentException::class.java) {
            SpaceOfflineRestoreResult(SpaceLayout.safeDefault(), listOf(localDoc), listOf(localDoc), 0, emptyList())
        }
    }

    @Test
    fun localMediaUrisAreLocalAndTaggedCinemaKeepsItsCheckpointOffline() {
        assertEquals(SpaceObjectResidency.LOCAL, SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "content://media/external/video/12").residency)
        assertEquals(SpaceObjectResidency.LOCAL, SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "file:///sdcard/clip.mp4").residency)
        assertEquals(SpaceObjectResidency.REMOTE, SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "vault", "content://x").residency)
        assertEquals(SpaceObjectResidency.REMOTE, SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "https://media.example/a.mp4").residency)
        assertEquals(SpaceObjectResidency.REMOTE, SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "rtsp://cam/live").residency)
        assertEquals(SpaceObjectResidency.REMOTE, objectId("s", SpatialObjectKind.STREAM_TARGET, "workspace").residency)

        val taggedCinema = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:late-night"
        val localUrl = "content://media/external/video/12"
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, taggedCinema),
            cinemaState = CinemaPlaybackState(positionMs = 2_400L, durationMs = 6_000L, sourceUrl = localUrl),
        )
        val checkpoint = SpaceWorkspaceBridge.capturePlayback(state)!!
        val cinemaObject = SpaceWorkspaceBridge.instanceObjectId(state, taggedCinema)!!
        assertEquals(cinemaObject, checkpoint.objectId)
        assertEquals(SpaceObjectResidency.LOCAL, cinemaObject.residency)
        val snapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(state, "leave-tagged", SpaceLeaveTrigger.HOME, 1_000L)
        assertEquals(checkpoint, snapshot.playback)
        assertTrue(snapshot.isComplete)
        val restored = SpaceOfflineRestore.restore(snapshot, snapshot.layout.windows.map { it.objectId }.toSet())
        assertEquals(checkpoint, restored.playback)
        assertEquals(cinemaObject, restored.localObjects.single())
        assertEquals(
            SpaceWorkspaceBridge.agentObjectId(state.activeAgentId ?: ""),
            restored.offlineObjects.single(),
        )
    }

    @Test
    fun extremeValuesNeverOverflow() {
        val atMax = SpaceLeaveSnapshotFactory.capture("s", SpaceLeaveTrigger.HOME, "scene", Long.MAX_VALUE, Long.MAX_VALUE, SpaceLayout.safeDefault())
        assertEquals(Long.MAX_VALUE, atMax.capturedAtMs)
        assertEquals(Long.MAX_VALUE, atMax.expiresAtMs)
        assertFalse(atMax.isExpired(Long.MAX_VALUE))
        val big = SpaceLayoutBounds(width = Int.MAX_VALUE, height = Int.MAX_VALUE, minWindowWidth = 320, minWindowHeight = 240)
        val primary = objectId("architect", SpatialObjectKind.AGENT_SESSION, "workspace")
        var layout = SpaceLayout.initial(primary, big)
        assertEquals(WindowRect(48, 48, Int.MAX_VALUE - 96, Int.MAX_VALUE - 96), layout.windows.single().rect)
        layout = applied(SpaceLayoutOps.reopenWindow(layout, "cinema", objectId("c"))).layout
        val rect = layout.window("cinema")!!.rect
        val threeFifths = (Int.MAX_VALUE.toLong() * 3L / 5L).toInt()
        assertEquals(WindowRect(64, 64, threeFifths, threeFifths), rect)
        assertTrue(layout.isValidStructure)
        val tiny = SpaceLayoutBounds(width = 1, height = 1, minWindowWidth = 1, minWindowHeight = 1)
        val tinyLayout = applied(SpaceLayoutOps.reopenWindow(SpaceLayout.initial(primary, tiny), "cinema", objectId("c"))).layout
        assertEquals(WindowRect(0, 0, 1, 1), tinyLayout.window("cinema")!!.rect)
        val state = WorkspaceState.initial().copy(
            openWindowIds = setOf(WorkspaceContainerId.MAIN_PLANAR, "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"),
        )
        val captured = SpaceWorkspaceBridge.captureInstanceLayout(state, big)
        assertEquals(
            WindowRect(96, 72, (Int.MAX_VALUE.toLong() * 2L / 5L).toInt(), (Int.MAX_VALUE.toLong() * 2L / 3L).toInt()),
            captured.window("${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1")!!.rect,
        )
        assertTrue(captured.windows.all { it.rect.width > 0 })
        assertTrue(captured.isValidStructure)
    }

    @Test
    fun bridgeInstanceCaptureKeepsDualInstancesDistinctAndReentryFree() {
        val base = WorkspaceState.initial()
        val firstId = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        val secondId = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val state = base.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, firstId, secondId))
        val layout = SpaceWorkspaceBridge.captureInstanceLayout(state)
        assertEquals(3, layout.windows.size)
        assertTrue(layout.isValidStructure)
        val first = layout.window(firstId)!!.objectId
        val second = layout.window(secondId)!!.objectId
        assertEquals(SpatialObjectKind.STREAM_TARGET, first.kind)
        assertEquals("workspace", first.source)
        assertNotEquals(first.stableKey, second.stableKey)
        assertNotEquals(SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.AUX_LOG_PLANAR), first)

        val snapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(
            state = state,
            snapshotId = "leave-instances",
            trigger = SpaceLeaveTrigger.BACKGROUND,
            nowMs = 5_000L,
            sceneId = "scene:alpine",
        )
        val decoded = (SpaceSnapshotCodec.decode(SpaceSnapshotCodec.encode(snapshot)) as SpaceSnapshotDecodeResult.Decoded).snapshot
        assertEquals(snapshot, decoded)

        val result = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(
                decoded,
                ReentryAvailability.ONLINE,
                decoded.layout.windows.map { it.objectId }.toSet(),
                nowMs = 6_000L,
            ),
        )
        assertEquals(ReentryStatus.RESTORED, result.outcome.status)
        assertEquals(3, result.outcome.layout.windows.size)
        val repeated = SpaceReentryEngine.reenter(
            result.session,
            SpaceReentryRequest(
                decoded,
                ReentryAvailability.ONLINE,
                decoded.layout.windows.map { it.objectId }.toSet(),
                nowMs = 6_000L,
            ),
        )
        assertFalse(repeated.ledgerAppended)
        assertTrue(repeated.outcome.alreadyApplied)
        assertEquals(3, repeated.outcome.layout.windows.size)

        var reopened = result.outcome.layout
        repeat(2) {
            for (window in result.outcome.layout.windows) {
                reopened = applied(
                    SpaceLayoutOps.reopenWindow(reopened, window.containerId, window.objectId),
                ).layout
            }
        }
        assertEquals(3, reopened.windows.size)
        assertEquals(result.outcome.layout, reopened)
    }

    // Blind-review regressions (route 475)

    @Test
    fun publicRejectionEnumKeepsItsTenCompatibleValues() {
        assertEquals(10, SpaceLayoutRejection.entries.size)
        assertEquals(
            listOf(
                "INVALID_BOUNDS",
                "INVALID_CONTAINER",
                "INVALID_OBJECT",
                "UNKNOWN_WINDOW",
                "OBJECT_ALREADY_BOUND",
                "TARGET_IS_PRIMARY",
                "PRIMARY_NOT_CLOSABLE",
                "WINDOW_ALREADY_CLOSED",
                "NO_CLOSED_WINDOW",
                "NO_SECONDARY_WINDOW",
            ),
            SpaceLayoutRejection.entries.map { it.name },
        )
        // Refined instance/structure reasons live outside the public enum.
        assertEquals(
            listOf(
                "INVALID_STRUCTURE",
                "SAME_WINDOW_INSTANCE",
                "INSTANCE_OBJECT_MISMATCH",
                "INSTANCE_IDENTITY_MISMATCH",
            ),
            SpaceLayoutRejectionDetail.entries.map { it.name },
        )
    }

    @Test
    fun instanceParsingRejectsTrailingColonAndAmbiguousTags() {
        val base = WorkspaceContainerId.AUX_LOG_PLANAR
        assertNull(SpaceWindowInstanceId.parse("$base:"))
        assertNull(SpaceWindowInstanceId.parse("$base::a"))
        assertNull(SpaceWindowInstanceId.parse("$base:a:b"))
        assertNull(SpaceWorkspaceBridge.windowInstanceId("$base:"))
        val bare = SpaceWindowInstanceId.parse(base)!!
        val tagged = SpaceWindowInstanceId.parse("$base:a")!!
        assertNotEquals(bare.stableKey, tagged.stableKey)
        assertThrows(IllegalArgumentException::class.java) { bare.copy(instanceTag = "a:b") }

        val layout = SpaceLayout.initial(objectId("p"), containerId = base)
        for (ambiguous in listOf("$base:", "$base::a", "$base:a:b")) {
            rejected(
                SpaceLayoutOps.reopenWindow(layout, ambiguous, objectId("x")),
                SpaceLayoutRejection.INVALID_CONTAINER,
            )
        }
        assertEquals(1, layout.windows.size)
        assertTrue(layout.isValidStructure)
    }

    @Test
    fun instanceBoundIdsStayDisjointFromBareBusinessIds() {
        val state = WorkspaceState.initial()
        val bare = SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.AUX_LOG_PLANAR)!!
        val instances = listOf(
            SpaceWindowInstanceId("device:second", SpaceWindowInstanceId.DEFAULT_SCREEN_ID, WorkspaceContainerId.AUX_LOG_PLANAR, "", 0L),
            SpaceWindowInstanceId(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, "screen:external", WorkspaceContainerId.AUX_LOG_PLANAR, "", 0L),
            SpaceWindowInstanceId(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, SpaceWindowInstanceId.DEFAULT_SCREEN_ID, WorkspaceContainerId.AUX_LOG_PLANAR, "", 1L),
            SpaceWindowInstanceId(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, SpaceWindowInstanceId.DEFAULT_SCREEN_ID, WorkspaceContainerId.AUX_LOG_PLANAR, "stream-1", 0L),
        )
        val bound = instances.map { SpaceWorkspaceBridge.instanceObjectId(state, it)!! }
        assertNull(SpaceWorkspaceBridge.instanceOf(bare))
        assertEquals(bare, SpaceWorkspaceBridge.baseObjectId(bare))
        for ((index, objectId) in bound.withIndex()) {
            assertTrue(objectId.id.startsWith(SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX))
            assertNotEquals(bare.stableKey, objectId.stableKey)
            assertEquals(instances[index], SpaceWorkspaceBridge.instanceOf(objectId))
            assertEquals(bare, SpaceWorkspaceBridge.baseObjectId(objectId))
        }
        assertEquals(bound.size, bound.map { it.stableKey }.toSet().size)
        // A raw business id shaped like the old encoding never becomes an instance binding.
        val crafted = bare.copy(id = "${bare.id}|d=12:device:local|s=14:screen:primary|b=1:x|t=0:|g=0")
        assertNull(SpaceWorkspaceBridge.instanceOf(crafted))
        assertNotEquals(crafted.stableKey, bound.first().stableKey)
    }

    @Test
    fun typedReopenVerifiesTheCarriedFivePartIdentity() {
        val state = WorkspaceState.initial()
        val tagged = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        fun instanceObject(device: String, screen: String, generation: Long): SpatialObjectId =
            SpaceWorkspaceBridge.instanceObjectId(
                state,
                SpaceWindowInstanceId(device, screen, WorkspaceContainerId.AUX_LOG_PLANAR, "stream-1", generation),
            )!!
        val current = instanceObject(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, SpaceWindowInstanceId.DEFAULT_SCREEN_ID, 0L)
        val bound = applied(SpaceLayoutOps.bindWindow(SpaceLayout.initial(objectId("p")), tagged, current)).layout
        val closed = applied(SpaceLayoutOps.closeWindow(bound, tagged)).layout
        val instance = SpaceWindowInstanceId.parse(tagged)!!
        assertEquals(1, closed.closedWindows.size)
        assertEquals(1, closed.windows.size)

        // Moved device / screen / generation still carrying the old object: rejected, untouched.
        for (moved in listOf(
            instance.copy(deviceId = "device:second"),
            instance.copy(screenId = "screen:external"),
            instance.nextGeneration(),
        )) {
            val mutation = SpaceLayoutOps.reopenWindow(closed, moved, current)
            rejected(
                mutation,
                SpaceLayoutRejection.INVALID_OBJECT,
                SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
            )
            assertEquals(closed, observedLayout(mutation))
        }
        // Old identity paired with a new-generation object: rejected, untouched.
        val nextGeneration = SpaceLayoutOps.reopenWindow(
            closed,
            instance,
            instanceObject(SpaceWindowInstanceId.DEFAULT_DEVICE_ID, SpaceWindowInstanceId.DEFAULT_SCREEN_ID, 1L),
        )
        rejected(
            nextGeneration,
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )
        assertEquals(closed, observedLayout(nextGeneration))
        assertEquals(1, closed.closedWindows.size)
        assertTrue(closed.isValidStructure)

        // The matching identity reopens.
        val reopened = applied(SpaceLayoutOps.reopenWindow(closed, instance, current))
        assertEquals(tagged, reopened.restoredContainerId)
        assertEquals(current, reopened.layout.window(tagged)?.objectId)

        // A bare business id is only ever the base instance's object.
        val bare = SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.AUX_LOG_PLANAR)!!
        val baseInstance = SpaceWindowInstanceId.parse(WorkspaceContainerId.AUX_LOG_PLANAR)!!
        val auxBound = applied(
            SpaceLayoutOps.bindWindow(SpaceLayout.initial(objectId("p")), WorkspaceContainerId.AUX_LOG_PLANAR, bare),
        ).layout
        val auxClosed = applied(SpaceLayoutOps.closeWindow(auxBound, WorkspaceContainerId.AUX_LOG_PLANAR)).layout
        rejected(
            SpaceLayoutOps.reopenWindow(auxClosed, instance, bare),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )
        rejected(
            SpaceLayoutOps.reopenWindow(auxClosed, baseInstance.copy(deviceId = "device:second"), bare),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )
        assertEquals(1, auxClosed.closedWindows.size)
        val baseReopened = applied(SpaceLayoutOps.reopenWindow(auxClosed, baseInstance, bare))
        assertEquals(WorkspaceContainerId.AUX_LOG_PLANAR, baseReopened.restoredContainerId)
        assertEquals(bare, baseReopened.layout.window(WorkspaceContainerId.AUX_LOG_PLANAR)?.objectId)
    }

    @Test
    fun offlineRestoreNeverThrowsForLegacyPendingDecisionIds() {
        val (layout, ids) = twoWindowLayout()
        val available = setOf(ids.first, ids.second)
        for (requestId in listOf("req 7", "req\t7", "req\n7", "req\u00007", " req-7", "req-7 ")) {
            val captured = SpaceLeaveSnapshotFactory.capture(
                snapshotId = "leave-legacy",
                trigger = SpaceLeaveTrigger.FOCUS_LOST,
                sceneId = "scene:cave",
                nowMs = 1_000L,
                layout = layout,
                pendingDecision = PendingDecision(requestId, "sha256-legacy"),
            )
            val decoded = SpaceSnapshotCodec.decode(SpaceSnapshotCodec.encode(captured))
            assertTrue("expected Decoded but was $decoded", decoded is SpaceSnapshotDecodeResult.Decoded)
            val snapshot = (decoded as SpaceSnapshotDecodeResult.Decoded).snapshot
            assertTrue(snapshot.isComplete)

            val restored = SpaceOfflineRestore.restore(snapshot, available)
            assertEquals(
                listOf(SpaceOfflineRestore.REDACTED_DECISION_ID),
                restored.droppedDecisionIds.map { it.requestId },
            )
            assertEquals(2, restored.layout.windows.size)
            assertTrue(restored.layout.isValidStructure)

            val degraded = SpaceOfflineRestore.restore(snapshot.copy(sceneId = " "), available)
            assertEquals(
                listOf(SpaceOfflineRestore.REDACTED_DECISION_ID),
                degraded.droppedDecisionIds.map { it.requestId },
            )
            assertTrue(degraded.layout.windows.isEmpty())
        }

        // A structurally safe id is still reported verbatim.
        val safe = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-safe",
            trigger = SpaceLeaveTrigger.HOME,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = layout,
            pendingDecision = PendingDecision("req-9", "sha256-9"),
        )
        assertEquals(
            listOf("req-9"),
            SpaceOfflineRestore.restore(safe, available).droppedDecisionIds.map { it.requestId },
        )
    }

    @Test
    fun mediaResidencyMatchesTheNetworkTableAndRejectsMalformedLocalUris() {
        fun media(id: String): SpatialObjectId =
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, id)

        for (remote in listOf(
            "http://media.example/a.mp4",
            "HTTPS://media.example/a.mp4",
            "https://media.example/a.mp4",
            "rtsp://cam/live",
            "RTSPS://cam/live",
            "rtsps://cam/live",
        )) {
            assertEquals(SpaceObjectResidency.REMOTE, media(remote).residency)
            assertTrue(media(remote).isUsableMedia)
        }
        for (local in listOf("content://media/external/video/12", "file:///sdcard/clip.mp4")) {
            assertEquals(SpaceObjectResidency.LOCAL, media(local).residency)
            assertTrue(media(local).isUsableMedia)
        }
        for (malformed in listOf("content://", "content://media", "file://", "file:///", "not-a-uri", "https://", "data:text/plain,x")) {
            assertFalse(malformed, media(malformed).isUsableMedia)
            assertEquals(SpaceObjectResidency.REMOTE, media(malformed).residency)
        }

        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, WorkspaceContainerId.CINEMA_PLAYER_PLANAR),
            cinemaState = CinemaPlaybackState(positionMs = 2_400L, durationMs = 6_000L, sourceUrl = "content://"),
        )
        val snapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(state, "leave-malformed", SpaceLeaveTrigger.HOME, 1_000L)
        assertNull(snapshot.playback)
        val restored = SpaceOfflineRestore.restore(snapshot, snapshot.layout.windows.map { it.objectId }.toSet())
        assertTrue(restored.localObjects.none { it.kind == SpatialObjectKind.MEDIA_ASSET })
        assertNull(restored.playback)
    }

    @Test
    fun dualCinemaWithoutContainerEvidenceNeverGuessesTheCheckpoint() {
        val firstId = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:a"
        val secondId = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:b"
        val dual = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, firstId, secondId),
            cinemaState = CinemaPlaybackState(
                positionMs = 2_400L,
                durationMs = 6_000L,
                sourceUrl = "https://media.example/a.mp4",
            ),
        )
        assertNull(SpaceWorkspaceBridge.capturePlayback(dual))
        val dualSnapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(dual, "leave-dual", SpaceLeaveTrigger.HOME, 1_000L)
        assertNull(dualSnapshot.playback)

        // One cinema instance keeps its checkpoint, bound to the very object of its window.
        val single = dual.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, firstId))
        val checkpoint = SpaceWorkspaceBridge.capturePlayback(single)!!
        val instanceWindow = SpaceWorkspaceBridge.captureInstanceLayout(single).window(firstId)!!
        assertEquals(instanceWindow.objectId, checkpoint.objectId)

        // Both capture paths bind the same object type, so an offline restore keeps progress.
        val legacyLayout = SpaceWorkspaceBridge.captureLayout(single)
        assertEquals(instanceWindow.objectId, legacyLayout.window(firstId)?.objectId)
        val legacySnapshot = SpaceWorkspaceBridge.captureSnapshot(
            state = single,
            snapshotId = "leave-legacy-path",
            trigger = SpaceLeaveTrigger.HOME,
            nowMs = 1_000L,
        )
        assertEquals(checkpoint, legacySnapshot.playback)
        val restored = SpaceOfflineRestore.restore(legacySnapshot, legacySnapshot.layout.windows.map { it.objectId }.toSet())
        assertEquals(checkpoint, restored.playback)
    }

    // Blind-review regressions (route 542)

    @Test
    fun instanceEncodingRejectsOverflowingSignedAndNonCanonicalNumbers() {
        val prefix = SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX
        val instance = SpaceWindowInstanceId("dev", "scr", "base", "tag", 0L)
        val tail = SpaceWorkspaceBridge.encodeInstanceId(instance)
        assertEquals(instance, SpaceWorkspaceBridge.instanceOf(objectId("$prefix|b=1:x|$tail")))
        val malformed = listOf(
            "$prefix|b=2147483647:x|$tail",
            "$prefix|b=1:x|d=2147483647:a|s=3:scr|b=4:base|t=3:tag|g=0",
            "$prefix|b=+1:x|$tail",
            "$prefix|b=1:x|d=+2:dv|s=3:scr|b=4:base|t=3:tag|g=0",
            "$prefix|b=1:x|d=2:dv|s=3:scr|b=4:base|t=3:tag|g=+0",
            "$prefix|b=1:x|d=2:dv|s=3:scr|b=4:base|t=3:tag|g=-1",
            "$prefix|b=1:x|d=2:dv|s=3:scr|b=4:base|t=3:tag|g=00",
            "$prefix|b=01:x|$tail",
            "$prefix|b=99999999999999999999:x|$tail",
            "$prefix|b=1:x|d=2:dv|s=3:scr|b=4:base|t=3:tag|g=\uFF10",
            "$prefix|b=1:x|$tail|junk",
            "$prefix|b=1:x|d=2:dv|s=3:scr|b=4:base|t=3:tag",
        )
        for (id in malformed) {
            val crafted = objectId(id)
            assertNull(id, SpaceWorkspaceBridge.instanceOf(crafted))
            assertEquals(id, SpaceWorkspaceBridge.baseObjectId(crafted).id)
        }
    }

    @Test
    fun malformedInstancePrefixNeverUnwrapsIntoUsableLocalMedia() {
        val forgedId = "${SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX}|b=16:file:///clip.mp4|junk"
        val forged = SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, forgedId)
        assertNull(SpaceWorkspaceBridge.instanceOf(forged))
        assertEquals(forgedId, SpaceWorkspaceBridge.baseObjectId(forged).id)
        assertEquals(SpaceObjectResidency.REMOTE, forged.residency)
        assertFalse(forged.isUsableMedia)

        val layout = applied(
            SpaceLayoutOps.bindWindow(SpaceLayout.safeDefault(), WorkspaceContainerId.CINEMA_PLAYER_PLANAR, forged),
        ).layout
        val snapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-forged",
            trigger = SpaceLeaveTrigger.HOME,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = layout,
            playback = PlaybackCheckpoint(forged, 2_400L, 6_000L, wasPlaying = true),
        )
        val restored = SpaceOfflineRestore.restore(snapshot, setOf(forged))
        assertTrue(restored.layout.windows.isEmpty())
        assertTrue(restored.localObjects.isEmpty())
        assertNull(restored.playback)
    }

    @Test
    fun bareBusinessIdsNeverBindAcrossInstances() {
        val state = WorkspaceState.initial()
        val tagged = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-1"
        val instance = SpaceWindowInstanceId.parse(tagged)!!
        val baseInstance = SpaceWindowInstanceId.parse(WorkspaceContainerId.AUX_LOG_PLANAR)!!
        val bare = SpaceWorkspaceBridge.containerObjectId(state, WorkspaceContainerId.AUX_LOG_PLANAR)!!
        val bound = SpaceWorkspaceBridge.instanceObjectId(state, instance)!!
        val layout = applied(
            SpaceLayoutOps.bindWindow(SpaceLayout.initial(objectId("p")), tagged, bound),
        ).layout
        val closed = applied(SpaceLayoutOps.closeWindow(layout, tagged)).layout
        assertEquals(1, closed.closedWindows.size)

        // A bare business id is never the tagged instance's object.
        rejected(
            SpaceLayoutOps.reopenWindow(closed, instance, bare),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )
        assertEquals(1, closed.closedWindows.size)

        // Sanitize never keeps a window whose object belongs to another instance.
        val crossBound = SpaceLayout(
            windows = listOf(BoundWindow(tagged, bare, WindowRect(100, 100, 640, 360))),
            primaryContainerId = tagged,
        )
        assertTrue(SpaceLayoutOps.sanitizeForObjects(crossBound, setOf(bare)).windows.isEmpty())

        // An id crafted to look like an encoding is malformed, never a bare business id.
        val crafted = bare.copy(id = "${SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX}|b=11:stream-main")
        val craftedLayout = SpaceLayout(
            windows = listOf(BoundWindow(WorkspaceContainerId.AUX_LOG_PLANAR, crafted, WindowRect(100, 100, 640, 360))),
            primaryContainerId = WorkspaceContainerId.AUX_LOG_PLANAR,
        )
        assertTrue(SpaceLayoutOps.sanitizeForObjects(craftedLayout, setOf(crafted)).windows.isEmpty())
        rejected(
            SpaceLayoutOps.reopenWindow(closed, baseInstance, crafted),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )
    }

    @Test
    fun localMediaUrisRejectTraversalEmptySegmentsAndQueryOnlyPaths() {
        fun media(id: String): SpatialObjectId =
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, id)
        for (malformed in listOf(
            "content://media/?x=1",
            "content://media/#frag",
            "file:////",
            "content://media//",
            "content://media/a//b",
            "content://media/../secret",
            "content://media/..",
            "content://media/a/../b",
            "file:///../etc/passwd",
            "file:///a/../b",
            "content://media/./a",
            "content://media/a\\b",
        )) {
            assertFalse(malformed, media(malformed).isUsableMedia)
            assertEquals(malformed, SpaceObjectResidency.REMOTE, media(malformed).residency)
        }
        assertEquals(SpaceObjectResidency.LOCAL, media("content://media/external/video/12?x=1").residency)
        assertEquals(SpaceObjectResidency.LOCAL, media("file:///sdcard/clip.mp4#t=3").residency)
    }

    @Test
    fun pendingDecisionIdsAreBoundedWhitelistedAndInstanceIdsRejectFormatCharacters() {
        val (layout, ids) = twoWindowLayout()
        val available = setOf(ids.first, ids.second)
        for (requestId in listOf("a".repeat(1024), "req|1%2;token=secret", "req\u200b7", "req\u202e7", "req 7")) {
            val snapshot = SpaceLeaveSnapshotFactory.capture(
                snapshotId = "leave-unsafe-id",
                trigger = SpaceLeaveTrigger.HOME,
                sceneId = "scene:cave",
                nowMs = 1_000L,
                layout = layout,
                pendingDecision = PendingDecision(requestId, "sha256-x"),
            )
            assertEquals(
                listOf(SpaceOfflineRestore.REDACTED_DECISION_ID),
                SpaceOfflineRestore.restore(snapshot, available).droppedDecisionIds.map { it.requestId },
            )
        }
        val safe = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-safe-id",
            trigger = SpaceLeaveTrigger.HOME,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = layout,
            pendingDecision = PendingDecision("a".repeat(128), "sha256-x"),
        )
        assertEquals(
            listOf("a".repeat(128)),
            SpaceOfflineRestore.restore(safe, available).droppedDecisionIds.map { it.requestId },
        )

        val base = WorkspaceContainerId.AUX_LOG_PLANAR
        for (format in listOf("\u200b", "\ufeff", "\u202e")) {
            assertNull(SpaceWindowInstanceId.parse("$base:tag$format"))
            assertNull(SpaceWindowInstanceId.parse("$base$format"))
            assertThrows(IllegalArgumentException::class.java) {
                SpaceWindowInstanceId("dev", "scr", base, "tag$format", 0L)
            }
        }
    }

    @Test
    fun rejectedKeepsItsTwoParameterBinarySignature() {
        val type = SpaceLayoutMutation.Rejected::class.java
        assertEquals(
            SpaceLayoutMutation.Rejected::class.java,
            type.getConstructor(SpaceLayoutRejection::class.java, SpaceLayout::class.java).declaringClass,
        )
        assertEquals(
            SpaceLayoutMutation.Rejected::class.java,
            type.getMethod("copy", SpaceLayoutRejection::class.java, SpaceLayout::class.java).returnType,
        )
        assertEquals(
            SpaceLayoutMutation.Rejected::class.java,
            type.getConstructor(
                SpaceLayoutRejection::class.java,
                SpaceLayout::class.java,
                SpaceLayoutRejectionDetail::class.java,
            ).declaringClass,
        )
        val detailed = SpaceLayoutMutation.Rejected(
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayout.safeDefault(),
            SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
        )
        assertEquals(SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH, detailed.detail)
        val legacy = SpaceLayoutMutation.Rejected(SpaceLayoutRejection.INVALID_OBJECT, SpaceLayout.safeDefault())
        assertNull(legacy.detail)
        assertEquals(
            SpaceLayoutRejection.UNKNOWN_WINDOW,
            legacy.copy(SpaceLayoutRejection.UNKNOWN_WINDOW, SpaceLayout.safeDefault()).reason,
        )
    }

    // Blind-review regressions (route 683)

    @Test
    fun reservedNamespaceEscapingSeparatesOwnTaggedWindowsFromCrossStateImpostors() {
        val tagged = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:cut"
        val source = "file:///sdcard/clip.mp4"
        val ownState = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, tagged),
            cinemaState = CinemaPlaybackState(positionMs = 2_400L, durationMs = 6_000L, sourceUrl = source),
        )
        val taggedObject = SpaceWorkspaceBridge.instanceObjectId(ownState, tagged)!!
        val layout = SpaceWorkspaceBridge.captureInstanceLayout(ownState)
        assertEquals(taggedObject, layout.window(tagged)?.objectId)

        // Quadrant 1: the runtime only offers the base business object; the own tagged window stays.
        val baseOnly = setOf(SpaceWorkspaceBridge.cinemaMediaObjectId(ownState.cinemaState)!!)
        val sanitized = SpaceLayoutOps.sanitizeForObjects(layout, baseOnly)
        assertEquals(1, sanitized.windows.size)
        assertEquals(taggedObject, sanitized.window(tagged)?.objectId)

        // Quadrant 2: another runtime whose raw business id is the instance-encoded string itself.
        val mediaImpostor = SpaceWorkspaceBridge.cinemaMediaObjectId(
            CinemaPlaybackState(sourceUrl = taggedObject.id),
        )!!
        val agentImpostor = SpaceWorkspaceBridge.agentObjectId(taggedObject.id)
        for (impostor in listOf(mediaImpostor, agentImpostor)) {
            assertTrue(impostor.id.startsWith(SpaceWorkspaceBridge.RAW_OBJECT_ID_PREFIX))
            assertNotEquals(taggedObject.stableKey, impostor.stableKey)
            assertNotEquals(SpaceWorkspaceBridge.baseObjectId(taggedObject).stableKey, impostor.stableKey)
            assertEquals(taggedObject.id, SpaceWorkspaceBridge.baseObjectId(impostor).id)
            assertTrue(SpaceLayoutOps.sanitizeForObjects(layout, setOf(impostor)).windows.isEmpty())
        }
        rejected(
            SpaceLayoutOps.reopenWindow(layout, SpaceWindowInstanceId.parse(tagged)!!, mediaImpostor),
            SpaceLayoutRejection.INVALID_OBJECT,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )

        // No offline restore and no inherited progress for the impostor runtime.
        val snapshot = SpaceLeaveSnapshotFactory.capture(
            snapshotId = "leave-impostor",
            trigger = SpaceLeaveTrigger.HOME,
            sceneId = "scene:cave",
            nowMs = 1_000L,
            layout = layout,
            playback = PlaybackCheckpoint(taggedObject, 2_400L, 6_000L, wasPlaying = true),
        )
        val restored = SpaceOfflineRestore.restore(snapshot, setOf(mediaImpostor))
        assertTrue(restored.layout.windows.isEmpty())
        assertNull(restored.playback)

        // Quadrant 3: an escaped raw id on an untagged container is a plain business object.
        val untagged = SpaceLayout(
            windows = listOf(
                BoundWindow(WorkspaceContainerId.MAIN_PLANAR, agentImpostor, WindowRect(100, 100, 640, 360)),
            ),
            primaryContainerId = WorkspaceContainerId.MAIN_PLANAR,
        )
        assertEquals(1, SpaceLayoutOps.sanitizeForObjects(untagged, setOf(agentImpostor)).windows.size)

        // Quadrant 4: a legacy v1 tagged window carrying a bare unencoded object never comes back.
        val legacy = SpaceLayout(
            windows = listOf(
                BoundWindow(tagged, SpaceWorkspaceBridge.cinemaMediaObjectId(ownState.cinemaState)!!, WindowRect(100, 100, 640, 360)),
            ),
            primaryContainerId = tagged,
        )
        assertTrue(SpaceLayoutOps.sanitizeForObjects(legacy, baseOnly).windows.isEmpty())
    }

    @Test
    fun localMediaUrisRejectMalformedPercentEscapesAndInvisibleCodePoints() {
        fun media(id: String): SpatialObjectId =
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, id)
        for (malformed in listOf(
            "file:///a%",
            "file:///a%0",
            "file:///a%GG",
            "file:///a%zz",
            "file:///a%2fx",
            "file:///a%2F%2Fb",
            "file:///a%5cb",
            "file:///a/%2e%2e%2fb",
            "file:///%2e%2e/secret",
            "file:///%2e/a",
            "file:///%00a",
            "file:///%7Fa",
            "file:///%C0%80",
            "file:///%FF",
            "content://media/a%2Fb",
        )) {
            assertFalse(malformed, media(malformed).isUsableMedia)
            assertEquals(malformed, SpaceObjectResidency.REMOTE, media(malformed).residency)
        }
        for (invisible in listOf("file:///a\u200bb.mp4", "file:///a\u202eb.mp4", "file:///a\u3164b.mp4")) {
            assertFalse(invisible, media(invisible).isUsableMedia)
            assertEquals(invisible, SpaceObjectResidency.REMOTE, media(invisible).residency)
        }
        for (legal in listOf(
            "file:///a%20b.mp4",
            "content://media/external/video%3A42",
            "file:///sdcard/clip.mp4?t=3",
            "file:///sdcard/clip.mp4#frag",
        )) {
            assertTrue(legal, media(legal).isUsableMedia)
            assertEquals(legal, SpaceObjectResidency.LOCAL, media(legal).residency)
        }

        // The same rules hold for a tagged instance binding and for capture/restore.
        val tagged = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:cut"
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, tagged),
            cinemaState = CinemaPlaybackState(positionMs = 2_400L, durationMs = 6_000L, sourceUrl = "file:///a%2fb"),
        )
        val bound = SpaceWorkspaceBridge.instanceObjectId(state, tagged)!!
        assertFalse(bound.isUsableMedia)
        assertNull(SpaceWorkspaceBridge.capturePlayback(state))
        val snapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(state, "leave-bad-escape", SpaceLeaveTrigger.HOME, 1_000L)
        assertNull(snapshot.playback)
        assertNull(SpaceOfflineRestore.restore(snapshot, snapshot.layout.windows.map { it.objectId }.toSet()).playback)
    }

    @Test
    fun structuralIdentitiesRejectEveryUnsafeCodePointClassAndLegacyContainers() {
        val base = WorkspaceContainerId.AUX_LOG_PLANAR
        for (unsafe in listOf(
            "x\uD800",
            "x\u0000",
            "x\uDB40\uDC01",
            "x\uDB40\uDC61",
            "x\u2065",
            "x\uE000",
            "x\u034F",
            "x\u20DD",
            "x\u3164",
        )) {
            assertNull(unsafe, SpaceWindowInstanceId.parse("$base:$unsafe"))
            assertNull(unsafe, SpaceWindowInstanceId.parse("$base$unsafe"))
            assertThrows(IllegalArgumentException::class.java) { SpaceWindowInstanceId("dev", "scr", base, unsafe, 0L) }
            assertThrows(IllegalArgumentException::class.java) { SpaceControlAuthority(objectId("o"), unsafe, 0L) }
            assertThrows(IllegalArgumentException::class.java) { DroppedDecisionSummary(unsafe) }
        }
        // A legal surrogate pair is an ordinary character, never an unsafe identity.
        assertTrue(SpaceWindowInstanceId.parse("$base:tag\uD83D\uDE00") != null)

        // Colon-less legacy containers never survive a sanitize round-trip.
        for (legacyContainer in listOf("x\u0000", "x z", "x\u200b")) {
            val layout = SpaceLayout(
                windows = listOf(BoundWindow(legacyContainer, objectId("o"), WindowRect(100, 100, 640, 360))),
                primaryContainerId = legacyContainer,
            )
            assertTrue(
                legacyContainer,
                SpaceLayoutOps.sanitizeForObjects(layout, setOf(objectId("o"))).windows.isEmpty(),
            )
        }
    }

    @Test
    fun malformedReservedNamespacesAndBlankBasesAreRejectedAtEveryEntryPoint() {
        val prefix = SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX
        val rawPrefix = SpaceWorkspaceBridge.RAW_OBJECT_ID_PREFIX
        val tagged = "${WorkspaceContainerId.AUX_LOG_PLANAR}:cut"
        val instance = SpaceWindowInstanceId.parse(tagged)!!
        val tail = SpaceWorkspaceBridge.encodeInstanceId(instance)
        for (id in listOf(
            "$prefix|b=1: |$tail",
            "$prefix|b=0:|$tail",
            "$prefix|b=1:x|junk",
            "$rawPrefix|b=1: ",
            "$rawPrefix|b=1:x|junk",
            "$rawPrefix|junk",
        )) {
            val crafted = objectId(id)
            assertTrue(id, SpaceWorkspaceBridge.claimsInstanceNamespace(crafted))
            assertNull(id, SpaceWorkspaceBridge.instanceOf(crafted))
            assertEquals(id, SpaceWorkspaceBridge.baseObjectId(crafted).id)
            assertFalse(id, isWellFormedObjectId(crafted))
            val pristine = SpaceLayout.initial(objectId("p"))
            rejected(
                SpaceLayoutOps.reopenWindow(pristine, tagged, crafted),
                SpaceLayoutRejection.INVALID_OBJECT,
                SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
            )
            rejected(
                SpaceLayoutOps.reopenWindow(pristine, instance, crafted),
                SpaceLayoutRejection.INVALID_OBJECT,
                SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
            )
            val layout = SpaceLayout(
                windows = listOf(BoundWindow(tagged, crafted, WindowRect(100, 100, 640, 360))),
                primaryContainerId = tagged,
            )
            assertTrue(id, SpaceLayoutOps.sanitizeForObjects(layout, setOf(crafted)).windows.isEmpty())
            val winged = applied(
                SpaceLayoutOps.configureWing(pristine, WingSlotSide.LEFT, WingSlotModule.AGENT_QUEUE, crafted),
            ).layout
            assertNull(id, SpaceLayoutOps.sanitizeForObjects(winged, setOf(crafted)).wing(WingSlotSide.LEFT).objectId)
            val snapshot = SpaceLeaveSnapshotFactory.capture(
                snapshotId = "leave-malformed",
                trigger = SpaceLeaveTrigger.HOME,
                sceneId = "scene:cave",
                nowMs = 1_000L,
                layout = layout,
                playback = PlaybackCheckpoint(crafted, 1L, 2L, wasPlaying = false),
            )
            assertNull(id, SpaceOfflineRestore.restore(snapshot, setOf(crafted)).playback)
        }
    }

    @Test
    fun capturePlaybackKeepsItsSingleArgumentDescriptorAndRefusesForeignLayouts() {
        val method = SpaceWorkspaceBridge::class.java.getMethod("capturePlayback", WorkspaceState::class.java)
        assertEquals(PlaybackCheckpoint::class.java, method.returnType)

        val url = "https://media.example/a.mp4"
        val cinema = WorkspaceContainerId.CINEMA_PLAYER_PLANAR
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, cinema),
            cinemaState = CinemaPlaybackState(positionMs = 1_200L, durationMs = 6_000L, sourceUrl = url),
        )
        val layout = SpaceWorkspaceBridge.captureLayout(state)
        assertTrue(SpaceWorkspaceBridge.capturePlayback(state, layout) != null)
        assertEquals(
            SpaceWorkspaceBridge.capturePlayback(state, layout),
            SpaceWorkspaceBridge.capturePlayback(state),
        )

        // Wrong source, wrong kind, empty window set and a stale single-window layout under a
        // dual-cinema runtime all fail closed.
        val wrongSource = layout.copy(
            windows = layout.windows.map {
                if (it.containerId == cinema) {
                    it.copy(objectId = SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "file:///z"))
                } else {
                    it
                }
            },
        )
        assertNull(SpaceWorkspaceBridge.capturePlayback(state, wrongSource))
        val wrongKind = layout.copy(
            windows = layout.windows.map {
                if (it.containerId == cinema) {
                    it.copy(objectId = SpatialObjectId(SpatialObjectKind.DOCUMENT, "cinema-url", url))
                } else {
                    it
                }
            },
        )
        assertNull(SpaceWorkspaceBridge.capturePlayback(state, wrongKind))
        val empty = layout.copy(windows = emptyList(), primaryContainerId = null, secondaryContainerId = null)
        assertNull(SpaceWorkspaceBridge.capturePlayback(state, empty))
        val dual = state.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, "$cinema:a", "$cinema:b"))
        assertNull(SpaceWorkspaceBridge.capturePlayback(dual, layout))
    }

    @Test
    fun rejectedCopyPreservesDetailAndIdentityIncludesIt() {
        val layout = SpaceLayout.safeDefault()
        val first = SpaceLayoutMutation.Rejected(
            SpaceLayoutRejection.INVALID_OBJECT,
            layout,
            SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH,
        )
        val second = SpaceLayoutMutation.Rejected(
            SpaceLayoutRejection.INVALID_OBJECT,
            layout,
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
        )
        assertEquals(2, setOf(first, second).size)
        assertNotEquals(first, second)
        assertEquals(first, first.copy())
        assertEquals(SpaceLayoutRejectionDetail.INSTANCE_OBJECT_MISMATCH, first.copy().detail)
        assertEquals(
            SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH,
            first.copyWithDetail(detail = SpaceLayoutRejectionDetail.INSTANCE_IDENTITY_MISMATCH).detail,
        )
        assertTrue(first.toString().contains("INSTANCE_OBJECT_MISMATCH"))
        val (reason, observed) = first
        assertEquals(SpaceLayoutRejection.INVALID_OBJECT, reason)
        assertEquals(layout, observed)
        assertTrue(SpaceLayoutMutation.Rejected::class.java.methods.none { it.name == "setDetail" })
    }

    // Blind-review regressions (route 721)

    @Test
    fun restoreLastClosedWindowSharesTheContainerStructureAndInstanceOwnershipCheck() {
        val rect = WindowRect(100, 100, 640, 360)
        val base = objectId("o")
        val instance = SpaceWindowInstanceId.parse("${WorkspaceContainerId.AUX_LOG_PLANAR}:cut")!!
        val other = SpaceWindowInstanceId.parse("${WorkspaceContainerId.AUX_LOG_PLANAR}:other")!!
        val own = SpaceWorkspaceBridge.encodeInstanceObjectId(base, instance)
        val foreign = SpaceWorkspaceBridge.encodeInstanceObjectId(base, other)
        val instPrefix = SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX
        val rawPrefix = SpaceWorkspaceBridge.RAW_OBJECT_ID_PREFIX
        for ((containerId, id) in listOf(
            "x\u0000" to base,
            "x z" to base,
            "x\u200b" to base,
            "x\uD800" to base,
            "x\uDB40\uDC01" to base,
            instance.containerId to base,
            instance.containerId to foreign,
            WorkspaceContainerId.AUX_LOG_PLANAR to objectId(instPrefix),
            WorkspaceContainerId.AUX_LOG_PLANAR to objectId(rawPrefix),
            WorkspaceContainerId.AUX_LOG_PLANAR to objectId("$rawPrefix|b=1:\u200b"),
        )) {
            val layout = SpaceLayout(
                windows = listOf(BoundWindow("main", objectId("p"), rect)),
                primaryContainerId = "main",
                closedWindows = listOf(ClosedWindowRecord(containerId, id, rect, wasSecondary = false)),
            )
            val available = setOf(objectId("p"), base, id, own)
            val label = "$containerId/${id.id}"
            assertFalse(label, SpaceLayoutOps.restoreLastClosedWindow(layout, available) is SpaceLayoutMutation.Applied)
            rejected(
                SpaceLayoutOps.restoreLastClosedWindow(layout, available),
                SpaceLayoutRejection.NO_CLOSED_WINDOW,
            )
            assertTrue(label, SpaceLayoutOps.sanitizeForObjects(layout, available).closedWindows.isEmpty())
        }

        // The own instance binding of a legal tagged container still restores.
        val legal = SpaceLayout(
            windows = listOf(BoundWindow("main", objectId("p"), rect)),
            primaryContainerId = "main",
            closedWindows = listOf(ClosedWindowRecord(instance.containerId, own, rect, wasSecondary = false)),
        )
        val restored = applied(SpaceLayoutOps.restoreLastClosedWindow(legal, setOf(objectId("p"), base, own)))
        assertEquals(instance.containerId, restored.restoredContainerId)
    }

    @Test
    fun capturePlaybackRefusesForgedLayoutsAndUnsafeCinemaContainers() {
        val url = "file:///a"
        val cinema = WorkspaceContainerId.CINEMA_PLAYER_PLANAR
        val rect = WindowRect(100, 100, 640, 360)
        val media = SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, url)
        val state = WorkspaceState.initial().copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, cinema),
            cinemaState = CinemaPlaybackState(positionMs = 1_200L, durationMs = 6_000L, sourceUrl = url),
        )
        fun layoutOf(containerId: String, bound: SpatialObjectId): SpaceLayout = SpaceLayout(
            windows = listOf(
                BoundWindow(WorkspaceContainerId.MAIN_PLANAR, objectId("main"), rect),
                BoundWindow(containerId, bound, rect),
            ),
            primaryContainerId = WorkspaceContainerId.MAIN_PLANAR,
            secondaryContainerId = containerId,
        )
        assertTrue(SpaceWorkspaceBridge.capturePlayback(state, layoutOf(cinema, media)) != null)

        // 1. A layout whose structure does not hold.
        val broken = layoutOf(cinema, media).copy(primaryContainerId = "ghost")
        assertFalse(broken.isValidStructure)
        assertNull(SpaceWorkspaceBridge.capturePlayback(state, broken))
        // 2. An unparseable cinema container in the runtime state.
        val unsafeState = state.copy(
            openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, cinema, "$cinema:bad\u0000"),
        )
        assertNull(SpaceWorkspaceBridge.capturePlayback(unsafeState, layoutOf(cinema, media)))
        // 3. A bare object on a tagged cinema window.
        val tagged = "$cinema:cut"
        val taggedState = state.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, tagged))
        assertNull(SpaceWorkspaceBridge.capturePlayback(taggedState, layoutOf(tagged, media)))
        // 4. Another source claiming the very same business id.
        assertNull(SpaceWorkspaceBridge.capturePlayback(state, layoutOf(cinema, media.copy(source = "other-source"))))
        // 5. A non-canonical manual `sw-raw/v1` wrapper around a plain business id.
        val wrapped = media.copy(id = "${SpaceWorkspaceBridge.RAW_OBJECT_ID_PREFIX}|b=${url.length}:$url")
        assertNull(SpaceWorkspaceBridge.capturePlayback(state, layoutOf(cinema, wrapped)))
        // 6. A window bound to another instance's object.
        val crossObject = SpaceWorkspaceBridge.encodeInstanceObjectId(media, SpaceWindowInstanceId.parse("$cinema:a")!!)
        val crossState = state.copy(openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, "$cinema:b"))
        assertNull(SpaceWorkspaceBridge.capturePlayback(crossState, layoutOf("$cinema:b", crossObject)))
    }

    @Test
    fun reservedNamespaceDecodingRejectsNonCanonicalAndDangerousInnerIds() {
        val instPrefix = SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX
        val rawPrefix = SpaceWorkspaceBridge.RAW_OBJECT_ID_PREFIX
        val instance = SpaceWindowInstanceId("dev", "scr", "base", "tag", 0L)
        val tail = SpaceWorkspaceBridge.encodeInstanceId(instance)

        // 1. A manual `sw-raw/v1` wrapper around a plain business id is not a canonical escape.
        val plain = "file:///clip.mp4"
        val wrappedId = "$rawPrefix|b=${plain.length}:$plain"
        val wrapped = objectId(wrappedId)
        assertNull(wrappedId, SpaceWorkspaceBridge.instanceOf(wrapped))
        assertEquals(wrappedId, SpaceWorkspaceBridge.baseObjectId(wrapped).id)
        assertFalse(wrappedId, SpaceWorkspaceBridge.isEscapedRawBusinessId(wrapped))
        assertFalse(wrappedId, isWellFormedObjectId(wrapped))

        // 2. An escape whose inner id carries an unsafe code point never unwraps.
        for (inner in listOf("$instPrefix|\u200b", "$instPrefix|\u0000", "$instPrefix|\uD800")) {
            val id = "$rawPrefix|b=${inner.length}:$inner"
            assertNull(id, SpaceWorkspaceBridge.instanceOf(objectId(id)))
            assertEquals(id, SpaceWorkspaceBridge.baseObjectId(objectId(id)).id)
            assertFalse(id, SpaceWorkspaceBridge.isEscapedRawBusinessId(objectId(id)))
        }

        // 3. An instance encoding whose inner base id is unsafe or claims a reserved namespace
        // without being escaped never decodes.
        for (base in listOf("x\u200b", "x\u0000", "x\uD800")) {
            val id = "$instPrefix|b=${base.length}:$base|$tail"
            assertNull(id, SpaceWorkspaceBridge.instanceOf(objectId(id)))
            assertEquals(id, SpaceWorkspaceBridge.baseObjectId(objectId(id)).id)
        }
        val unescapedInner = "$instPrefix|b=1:x|$tail"
        val unescaped = "$instPrefix|b=${unescapedInner.length}:$unescapedInner|$tail"
        assertNull(unescaped, SpaceWorkspaceBridge.instanceOf(objectId(unescaped)))
        assertEquals(unescaped, SpaceWorkspaceBridge.baseObjectId(objectId(unescaped)).id)

        // A properly escaped inner id still decodes to the very same instance.
        val escapedInner = SpaceWorkspaceBridge.encodeRawBusinessId(unescapedInner)
        val legal = "$instPrefix|b=${escapedInner.length}:$escapedInner|$tail"
        assertEquals(instance, SpaceWorkspaceBridge.instanceOf(objectId(legal)))
    }

    @Test
    fun contentAuthoritiesRejectMalformedEscapesAndSmuggledCodePoints() {
        fun media(id: String): SpatialObjectId =
            SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, SpaceWorkspaceBridge.SOURCE_CINEMA_URL, id)
        val malformed = listOf(
            "content://med%ia/clip.mp4",
            "content://med%2/clip.mp4",
            "content://%2F%2Fevil/clip.mp4",
            "content://%2e%2e/clip.mp4",
            "content://%00media/clip.mp4",
            "content://%E2%80%8Bmedia/clip.mp4",
            "content://%ED%A0%80media/clip.mp4",
        )
        for (uri in malformed) {
            assertFalse(uri, media(uri).isUsableMedia)
            assertEquals(uri, SpaceObjectResidency.REMOTE, media(uri).residency)
        }
        for (legal in listOf(
            "content://media/clip.mp4",
            "content://com.android.providers.media.documents/video/42",
        )) {
            assertTrue(legal, media(legal).isUsableMedia)
            assertEquals(legal, SpaceObjectResidency.LOCAL, media(legal).residency)
        }

        // A malformed authority never yields a playback checkpoint.
        val tagged = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:cut"
        malformed.forEachIndexed { index, uri ->
            val state = WorkspaceState.initial().copy(
                openWindowIds = linkedSetOf(WorkspaceContainerId.MAIN_PLANAR, tagged),
                cinemaState = CinemaPlaybackState(positionMs = 2_400L, durationMs = 6_000L, sourceUrl = uri),
            )
            assertNull(uri, SpaceWorkspaceBridge.capturePlayback(state))
            val snapshot = SpaceWorkspaceBridge.captureInstanceSnapshot(
                state,
                "leave-authority-$index",
                SpaceLeaveTrigger.HOME,
                1_000L,
            )
            assertNull(uri, snapshot.playback)
        }
    }

    @Test
    fun reentryAndSceneSwitchDropMalformedSelectionsAndOrphanedCheckpoints() {
        val malformed = objectId("${SpaceWorkspaceBridge.INSTANCE_OBJECT_ID_PREFIX}|b=1:x|junk")
        val (snapshot, available) = sampleSnapshot()
        val crafted = snapshot.copy(selectedObject = malformed)
        val outcome = SpaceReentryEngine.reenter(
            SpaceReentrySession(),
            SpaceReentryRequest(crafted, ReentryAvailability.ONLINE, available + malformed, nowMs = 2_000L),
        ).outcome
        assertEquals(ReentryStatus.RESTORED, outcome.status)
        assertNull(outcome.selectedObject)

        val rect = WindowRect(100, 100, 640, 360)
        val media = SpatialObjectId(SpatialObjectKind.MEDIA_ASSET, "cinema-url", "https://media.example/a.mp4")
        val checkpoint = PlaybackCheckpoint(media, 1_200L, 6_000L, wasPlaying = true)
        val tagged = "${WorkspaceContainerId.CINEMA_PLAYER_PLANAR}:cut"
        val state = SpaceSceneState(activeSceneId = "scene:cave", layout = SpaceLayout.safeDefault()).copy(
            preservedScenes = mapOf(
                "tab:cinema" to PreservedSceneState(
                    sceneId = "tab:cinema",
                    layout = SpaceLayout(
                        windows = listOf(BoundWindow(tagged, media, rect)),
                        primaryContainerId = tagged,
                    ),
                    selectedObject = malformed,
                    playback = checkpoint,
                    pendingDecision = null,
                ),
            ),
        )
        // The tagged window carries a bare object, so sanitizing empties it and no checkpoint
        // survives its own window.
        val switched = SpaceSceneSwitch.switchScene(state, "tab:cinema", setOf(media, malformed))
        assertTrue(switched.layout.windows.isEmpty())
        assertNull(switched.selectedObject)
        assertNull(switched.playback)

        // The same checkpoint survives while its own window survives.
        val kept = state.copy(
            preservedScenes = mapOf(
                "tab:cinema" to PreservedSceneState(
                    sceneId = "tab:cinema",
                    layout = SpaceLayout(
                        windows = listOf(BoundWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR, media, rect)),
                        primaryContainerId = WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                    ),
                    selectedObject = media,
                    playback = checkpoint,
                    pendingDecision = null,
                ),
            ),
        )
        val keptSwitch = SpaceSceneSwitch.switchScene(kept, "tab:cinema", setOf(media))
        assertEquals(1, keptSwitch.layout.windows.size)
        assertEquals(media, keptSwitch.selectedObject)
        assertEquals(checkpoint, keptSwitch.playback)
    }
}
