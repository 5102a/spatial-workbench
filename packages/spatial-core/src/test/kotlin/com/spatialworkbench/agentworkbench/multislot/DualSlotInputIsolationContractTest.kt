package com.spatialworkbench.agentworkbench.multislot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * L1 offline tests for OKR4 KR6 / MULTI-01..03: deterministic dual-slot hot-switch and
 * exclusive input isolation state machine, including a seeded 100-round mixed-fault replay.
 */
class DualSlotInputIsolationContractTest {
    private fun target(
        slotId: String,
        hostId: String,
        displayId: String,
        windowInstanceId: String = "win-$slotId",
        generation: Long = 0L,
        role: SlotDisplayRole = SlotDisplayRole.PRIMARY,
        topology: DualSlotTopology = DualSlotTopology.DUAL_HOST,
    ): SlotTarget = SlotTarget(
        slotId = slotId,
        hostId = hostId,
        displayId = displayId,
        windowInstanceId = windowInstanceId,
        generation = generation,
        role = role,
        topology = topology,
    )

    private fun dualHostState(): DualSlotIsolationState {
        val a = target("slot-a", "host-a", "display-a1")
        val b = target("slot-b", "host-b", "display-b1")
        return DualSlotIsolationState.create(
            topology = DualSlotTopology.DUAL_HOST,
            first = a,
            second = b,
            initialFocusSlotId = "slot-a",
        )
    }

    private fun singleHostDualDisplayState(): DualSlotIsolationState {
        val left = target(
            "slot-l",
            "host-single",
            "display-left",
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
        )
        val right = target(
            "slot-r",
            "host-single",
            "display-right",
            role = SlotDisplayRole.SECONDARY,
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
        )
        return DualSlotIsolationState.create(
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
            first = left,
            second = right,
            initialFocusSlotId = "slot-l",
        )
    }

    private fun input(
        target: SlotTarget,
        kind: SlotInputKind,
        code: String = "",
        modifiers: Set<SlotModifier> = emptySet(),
    ): DualSlotEvent.Input = DualSlotEvent.Input(
        SlotInputEvent(
            identity = target.identity,
            kind = kind,
            code = code,
            modifiers = modifiers,
        ),
    )

    private fun pressKeysAndPointer(state: DualSlotIsolationState): DualSlotIsolationState {
        var current = state
        val focus = current.focus!!
        current = DualSlotIsolationReducer.reduce(
            current,
            input(focus, SlotInputKind.KEY_DOWN, "CTRL", setOf(SlotModifier.CTRL)),
        ).state
        current = DualSlotIsolationReducer.reduce(
            current,
            input(focus, SlotInputKind.KEY_DOWN, "C"),
        ).state
        current = DualSlotIsolationReducer.reduce(
            current,
            input(focus, SlotInputKind.POINTER_BUTTON_DOWN, "primary"),
        ).state
        return current
    }

    // --- Init invariants (P1-1, P1-2, P2-1..P2-5) ---

    @Test
    fun createRejectsMirrorSurfacesAsIndependentTargets() {
        val real = target("slot-a", "host-a", "display-a1")
        val mirror = target("slot-m", "host-b", "display-b1", role = SlotDisplayRole.MIRROR)
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState.create(DualSlotTopology.DUAL_HOST, real, mirror)
        }
    }

    @Test
    fun createRejectsDuplicateSlotIdsAndWrongTopology() {
        val a1 = target("slot-a", "host-a", "display-a1")
        val a2 = target("slot-a", "host-b", "display-b1")
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState.create(DualSlotTopology.DUAL_HOST, a1, a2)
        }
        val sameHost = target("slot-b", "host-a", "display-b1")
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState.create(DualSlotTopology.DUAL_HOST, a1, sameHost)
        }
        val b1 = target("slot-b", "host-b", "display-b1")
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState.create(DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY, a1, b1)
        }
        // P1-1: target topology must match the requested state topology.
        val singleTopology = target(
            "slot-s",
            "host-single",
            "display-s",
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
        )
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState.create(DualSlotTopology.DUAL_HOST, a1, singleTopology)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState.create(DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY, a1, singleTopology)
        }
    }

    @Test
    fun stateInitRejectsTopologyMismatchAcrossSlotsAndMirrorTargets() {
        val state = dualHostState()
        val slotA = state.slots.getValue("slot-a")
        val wrongTopologyTarget = slotA.target.copy(
            slotId = "slot-t",
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
        )
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(slots = state.slots + ("slot-t" to SlotState(wrongTopologyTarget)))
        }
        val mirrorWrongTopology = slotA.target.copy(
            slotId = "slot-m",
            role = SlotDisplayRole.MIRROR,
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
        )
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(slots = state.slots + ("slot-m" to SlotState(mirrorWrongTopology)))
        }
        val mirrorRightTopology = mirrorWrongTopology.copy(topology = state.topology)
        val withMirror = state.copy(slots = state.slots + ("slot-m" to SlotState(mirrorRightTopology)))
        assertEquals(state.topology, withMirror.slots.getValue("slot-m").target.topology)
    }

    @Test
    fun stateInitRejectsHostDisplayWindowCollisionsPerTopology() {
        val state = dualHostState()
        val slotA = state.slots.getValue("slot-a")
        val slotB = state.slots.getValue("slot-b")
        // DUAL_HOST: two independent slots sharing the same host id are rejected.
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(
                slots = mapOf(
                    "slot-a" to slotA,
                    "slot-b" to slotB.copy(target = slotB.target.copy(hostId = "host-a")),
                ),
            )
        }
        // DUAL_HOST: sharing the full (hostId, displayId, windowInstanceId) tuple is rejected.
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(
                slots = mapOf(
                    "slot-a" to slotA,
                    "slot-b" to slotB.copy(
                        target = slotB.target.copy(
                            hostId = slotA.target.hostId,
                            displayId = slotA.target.displayId,
                            windowInstanceId = slotA.target.windowInstanceId,
                        ),
                    ),
                ),
            )
        }

        val single = singleHostDualDisplayState()
        val left = single.slots.getValue("slot-l")
        val right = single.slots.getValue("slot-r")
        // SINGLE_HOST_DUAL_DISPLAY: same displayId is rejected.
        assertThrows(IllegalArgumentException::class.java) {
            single.copy(
                slots = mapOf(
                    "slot-l" to left,
                    "slot-r" to right.copy(target = right.target.copy(displayId = left.target.displayId)),
                ),
            )
        }
        // SINGLE_HOST_DUAL_DISPLAY: different hostId is rejected.
        assertThrows(IllegalArgumentException::class.java) {
            single.copy(
                slots = mapOf(
                    "slot-l" to left,
                    "slot-r" to right.copy(target = right.target.copy(hostId = "host-other")),
                ),
            )
        }
    }

    @Test
    fun stateInitRejectsMapKeyMismatchWithTargetSlotId() {
        val state = dualHostState()
        val slotA = state.slots.getValue("slot-a")
        val slotB = state.slots.getValue("slot-b")
        // P1-2: swapped map keys must be rejected.
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotIsolationState(
                topology = state.topology,
                slots = linkedMapOf("slot-b" to slotA, "slot-a" to slotB),
                focus = state.focus,
                generationCounter = state.generationCounter,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(slots = linkedMapOf("slot-x" to slotA, "slot-b" to slotB))
        }
    }

    @Test
    fun stateInitRejectsNonFocusedSlotGenerationAboveCounter() {
        val state = dualHostState()
        val unfocused = state.slots.getValue("slot-b")
        assertThrows(IllegalArgumentException::class.java) {
            state.copy(
                slots = state.slots + (
                    "slot-b" to unfocused.copy(
                        target = unfocused.target.copy(generation = state.generationCounter + 5L),
                    )
                ),
            )
        }
    }

    @Test
    fun modelsRejectBlankIdsNegativeGenerationAndInvalidGeometry() {
        assertThrows(IllegalArgumentException::class.java) { target(" ", "host-a", "d1") }
        assertThrows(IllegalArgumentException::class.java) { target("s", "", "d1") }
        assertThrows(IllegalArgumentException::class.java) { target("s", "h", " ") }
        assertThrows(IllegalArgumentException::class.java) { target("s", "h", "d", " ", 0L) }
        assertThrows(IllegalArgumentException::class.java) { target("s", "h", "d", "w", -1L) }
        assertThrows(IllegalArgumentException::class.java) { SlotIdentity("", "h", "d", "w", 0L) }
        assertThrows(IllegalArgumentException::class.java) { SlotIdentity("s", "h", "d", "w", -2L) }
        assertThrows(IllegalArgumentException::class.java) { DualSlotGeometry(0, 100) }
        assertThrows(IllegalArgumentException::class.java) { DualSlotGeometry(100, -1) }
        assertThrows(IllegalArgumentException::class.java) { DualSlotGeometry(100, 100, Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { DualSlotGeometry(100, 100, 0f) }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, letterboxTopPx = 60, letterboxBottomPx = 40)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, letterboxLeftPx = 99, letterboxRightPx = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, aspectRatio = Float.POSITIVE_INFINITY)
        }
    }

    @Test
    fun geometryRejectsIntOverflowInLetterboxSums() {
        // P2-1: Int.MAX_VALUE + 1 would wrap negative in Int arithmetic.
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, letterboxTopPx = Int.MAX_VALUE, letterboxBottomPx = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, letterboxLeftPx = Int.MAX_VALUE, letterboxRightPx = 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, letterboxTopPx = Int.MAX_VALUE, letterboxBottomPx = Int.MAX_VALUE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DualSlotGeometry(100, 100, letterboxLeftPx = Int.MAX_VALUE, letterboxRightPx = Int.MAX_VALUE)
        }
        val valid = DualSlotGeometry(100, 100, letterboxTopPx = 40, letterboxBottomPx = 59)
        assertEquals(40, valid.letterboxTopPx)
    }

    @Test
    fun captureCleanupAndOutcomeEnforceCombinationInvariants() {
        // P2-4: pointerDown must agree with heldButtons.
        assertThrows(IllegalArgumentException::class.java) {
            SlotInputCapture(pointerDown = true, heldButtons = emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotInputCapture(pointerDown = false, heldButtons = setOf("primary"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotInputCapture(heldButtons = setOf(" "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotInputCapture(heldKeys = setOf(""))
        }
        val held = SlotInputCapture(pointerDown = true, heldButtons = setOf("primary"))
        assertEquals(setOf("primary"), held.heldButtons)

        val slotTarget = target("slot-a", "host-a", "display-a1")
        assertThrows(IllegalArgumentException::class.java) {
            CleanupIntent(
                target = slotTarget,
                reason = CleanupReason.FOCUS_TRANSFER,
                releaseButtons = emptySet(),
                releaseKeys = setOf(" "),
                releaseModifiers = emptySet(),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            CleanupIntent(
                target = slotTarget,
                reason = CleanupReason.FOCUS_TRANSFER,
                releaseButtons = setOf(""),
                releaseKeys = emptySet(),
                releaseModifiers = emptySet(),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotTransitionOutcome(
                accepted = true,
                rejected = DualSlotRejection.NON_FOCUSED_SLOT,
                generationAfter = 0L,
                focusAfter = null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotTransitionOutcome(
                accepted = false,
                rejected = null,
                generationAfter = 0L,
                focusAfter = null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotTransitionOutcome(
                accepted = true,
                generationAfter = -1L,
                focusAfter = null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SlotTransitionOutcome(
                accepted = true,
                generationAfter = 0L,
                focusAfter = slotTarget.copy(generation = 1L),
            )
        }
        val ok = SlotTransitionOutcome(
            accepted = false,
            rejected = DualSlotRejection.UNKNOWN_SLOT,
            generationAfter = 0L,
            focusAfter = null,
        )
        assertEquals(DualSlotRejection.UNKNOWN_SLOT, ok.rejected)
    }

    @Test
    fun copyBypassCannotProduceInvalidState() {
        val healthy = dualHostState()
        val focused = healthy.slots.getValue("slot-a")
        // Focused healthy slot may hold capture; every other bypass must still be rejected.
        val heldFocus = healthy.copy(
            slots = healthy.slots + ("slot-a" to focused.copy(capture = SlotInputCapture(heldKeys = setOf("C")))),
        )
        assertFalse(heldFocus.slots.getValue("slot-a").capture.isEmpty)
        val unfocused = healthy.slots.getValue("slot-b")
        assertThrows(IllegalArgumentException::class.java) {
            healthy.copy(
                slots = healthy.slots + ("slot-b" to unfocused.copy(capture = SlotInputCapture(heldKeys = setOf("C")))),
            )
        }
        val mirrorTarget = focused.target.copy(slotId = "slot-m", role = SlotDisplayRole.MIRROR)
        assertThrows(IllegalArgumentException::class.java) {
            healthy.copy(
                slots = healthy.slots + (
                    "slot-m" to focused.copy(
                        target = mirrorTarget,
                        capture = SlotInputCapture(heldKeys = setOf("C")),
                    )
                ),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            healthy.copy(focus = mirrorTarget)
        }
        assertThrows(IllegalArgumentException::class.java) {
            healthy.copy(
                slots = healthy.slots + (
                    "slot-a" to focused.copy(target = focused.target.copy(generation = healthy.generationCounter + 5L))
                ),
                focus = focused.target.copy(generation = healthy.generationCounter + 5L),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            healthy.copy(
                slots = healthy.slots + (
                    "slot-b" to unfocused.copy(
                        linkStatus = SlotLinkStatus.DISCONNECTED,
                        capture = SlotInputCapture(pointerDown = true, heldButtons = setOf("primary")),
                    )
                ),
            )
        }
    }

    @Test
    fun stateDefensivelySnapshotsMutableCollections() {
        // P2-3: mutating caller-owned collections after construction must not break invariants.
        val slots = linkedMapOf(
            "slot-a" to SlotState(target("slot-a", "host-a", "display-a1")),
            "slot-b" to SlotState(target("slot-b", "host-b", "display-b1")),
        )
        val cleanupLog = mutableListOf<CleanupIntent>()
        val state = DualSlotIsolationState(
            topology = DualSlotTopology.DUAL_HOST,
            slots = slots,
            focus = slots.getValue("slot-a").target,
            generationCounter = 0L,
            cleanupLog = cleanupLog,
        )
        slots["slot-c"] = SlotState(target("slot-c", "host-c", "display-c1"))
        slots.remove("slot-b")
        cleanupLog.add(
            CleanupIntent(
                target = target("slot-a", "host-a", "display-a1"),
                reason = CleanupReason.FOCUS_TRANSFER,
                releaseButtons = emptySet(),
                releaseKeys = emptySet(),
                releaseModifiers = emptySet(),
            ),
        )
        assertEquals(setOf("slot-a", "slot-b"), state.slots.keys)
        assertTrue(state.cleanupLog.isEmpty())
        val mutableSlots = state.slots as MutableMap<String, SlotState>
        assertThrows(UnsupportedOperationException::class.java) {
            mutableSlots["slot-c"] = SlotState(target("slot-c", "host-c", "display-c1"))
        }
        val mutableCleanup = state.cleanupLog as MutableList<CleanupIntent>
        assertThrows(UnsupportedOperationException::class.java) {
            mutableCleanup.clear()
        }

        val heldButtons = mutableSetOf("primary")
        val capture = SlotInputCapture(pointerDown = true, heldButtons = heldButtons)
        heldButtons.clear()
        assertEquals(setOf("primary"), capture.heldButtons)
        assertEquals(true, capture.pointerDown)

        val modifiers = mutableSetOf(SlotModifier.CTRL)
        val event = SlotInputEvent(
            identity = state.focus!!.identity,
            kind = SlotInputKind.KEY_DOWN,
            code = "C",
            modifiers = modifiers,
        )
        modifiers.clear()
        assertEquals(setOf(SlotModifier.CTRL), event.modifiers)

        val releaseKeys = mutableSetOf("C")
        val cleanup = CleanupIntent(
            target = state.focus,
            reason = CleanupReason.FOCUS_TRANSFER,
            releaseButtons = emptySet(),
            releaseKeys = releaseKeys,
            releaseModifiers = emptySet(),
        )
        releaseKeys.clear()
        assertEquals(setOf("C"), cleanup.releaseKeys)
    }

    @Test
    fun generationCounterOverflowReturnsStructuredRejection() {
        // P2-5: at Long.MAX_VALUE every generation-bumping transition rejects structurally.
        val base = dualHostState()
        val saturated = DualSlotIsolationState(
            topology = base.topology,
            slots = base.slots.mapValues { (_, slot) ->
                slot.copy(target = slot.target.copy(generation = Long.MAX_VALUE))
            },
            focus = null,
            generationCounter = Long.MAX_VALUE,
        )
        val events = listOf(
            DualSlotEvent.SwitchFocus("slot-b") to DualSlotRejection.GENERATION_EXHAUSTED,
            DualSlotEvent.FailSlot("slot-b", SlotLinkStatus.DISCONNECTED) to DualSlotRejection.GENERATION_EXHAUSTED,
            DualSlotEvent.ChangeGeometry("slot-b", DualSlotGeometry(800, 600)) to DualSlotRejection.GENERATION_EXHAUSTED,
        )
        for ((event, expected) in events) {
            val transition = DualSlotIsolationReducer.reduce(saturated, event)
            assertFalse("expected rejection for $event", transition.outcome.accepted)
            assertEquals(expected, transition.outcome.rejected)
            assertEquals(saturated.slots, transition.state.slots)
            assertEquals(Long.MAX_VALUE, transition.state.generationCounter)
            assertEquals(saturated.cleanupLog, transition.state.cleanupLog)
        }
        // ConnectSlot requires an unhealthy slot to reach the generation check.
        val unhealthySaturated = DualSlotIsolationState(
            topology = base.topology,
            slots = base.slots.mapValues { (_, slot) ->
                slot.copy(
                    linkStatus = SlotLinkStatus.DISCONNECTED,
                    target = slot.target.copy(generation = Long.MAX_VALUE),
                )
            },
            focus = null,
            generationCounter = Long.MAX_VALUE,
        )
        val connect = DualSlotIsolationReducer.reduce(unhealthySaturated, DualSlotEvent.ConnectSlot("slot-b", "win-v2"))
        assertFalse(connect.outcome.accepted)
        assertEquals(DualSlotRejection.GENERATION_EXHAUSTED, connect.outcome.rejected)
        assertEquals(unhealthySaturated.slots, connect.state.slots)
    }

    // --- Unique exclusive focus target ---

    @Test
    fun onlyFocusedSlotReceivesInputAndAllFiveTupleMismatchesAreRejected() {
        val state = dualHostState()
        val focus = state.focus!!
        val other = state.slots.getValue("slot-b").target

        val delivered = DualSlotIsolationReducer.reduce(state, input(focus, SlotInputKind.POINTER_MOVE))
        assertTrue(delivered.outcome.accepted)
        assertEquals(focus.identity, delivered.outcome.deliveredTo)
        assertEquals(1L, delivered.state.deliveredCount)
        assertTrue(delivered.outcome.peerUninterrupted)

        val cases = listOf(
            input(focus.copy(generation = focus.generation + 1L), SlotInputKind.KEY_DOWN, "A") to DualSlotRejection.STALE_GENERATION,
            input(focus.copy(slotId = "slot-b"), SlotInputKind.KEY_DOWN, "A") to DualSlotRejection.NON_FOCUSED_SLOT,
            input(focus.copy(hostId = "host-x"), SlotInputKind.KEY_DOWN, "A") to DualSlotRejection.CROSS_TARGET_IDENTITY,
            input(focus.copy(displayId = "display-x"), SlotInputKind.KEY_DOWN, "A") to DualSlotRejection.CROSS_TARGET_IDENTITY,
            input(focus.copy(windowInstanceId = "win-x"), SlotInputKind.KEY_DOWN, "A") to DualSlotRejection.CROSS_TARGET_IDENTITY,
            input(other, SlotInputKind.KEY_DOWN, "A") to DualSlotRejection.NON_FOCUSED_SLOT,
        )
        var current = state
        for ((event, expected) in cases) {
            val transition = DualSlotIsolationReducer.reduce(current, event)
            assertFalse("expected rejection for $event", transition.outcome.accepted)
            assertEquals(expected, transition.outcome.rejected)
            assertEquals(current, transition.state.copy(rejectedCount = current.rejectedCount))
            assertEquals(current.deliveredCount, transition.state.deliveredCount)
            assertEquals(current.cleanupLog, transition.state.cleanupLog)
            assertEquals(current.focus, transition.state.focus)
            current = transition.state
        }
        assertEquals(cases.size.toLong(), current.rejectedCount)
    }

    @Test
    fun inputWithoutFocusTargetIsRejectedWithoutSideEffects() {
        var state = dualHostState()
        val focus = state.focus!!
        state = DualSlotIsolationReducer.reduce(state, DualSlotEvent.FailSlot("slot-a", SlotLinkStatus.DISCONNECTED)).state
        assertNull(state.focus)
        // Current slot identity (generation bumped by failure) with no focus target.
        val currentIdentity = state.slots.getValue("slot-b").target
        val transition = DualSlotIsolationReducer.reduce(state, input(currentIdentity, SlotInputKind.KEY_DOWN, "A"))
        assertFalse(transition.outcome.accepted)
        assertEquals(DualSlotRejection.NO_FOCUS_TARGET, transition.outcome.rejected)
        assertEquals(0L, transition.state.deliveredCount)
        assertTrue(transition.state.slots.values.all { it.capture.isEmpty })
    }

    // --- Hot switch with atomic release ---

    @Test
    fun switchFocusReleasesOldCaptureClearsAndBumpsGenerationMonotonically() {
        var state = pressKeysAndPointer(dualHostState())
        val oldFocus = state.focus!!
        assertFalse(state.slots.getValue("slot-a").capture.isEmpty)
        val peerBefore = state.slots.getValue("slot-b")

        val switch = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus("slot-b"))
        assertTrue(switch.outcome.accepted)
        state = switch.state
        val newFocus = state.focus!!
        assertEquals("slot-b", newFocus.slotId)
        assertTrue(newFocus.generation > oldFocus.generation)
        assertEquals(state.generationCounter, newFocus.generation)
        assertTrue(state.slots.getValue("slot-a").capture.isEmpty)
        // P2-6: peerUnchanged compares geometry/link/capture of untouched slots only.
        assertTrue(switch.outcome.peerUninterrupted)
        assertEquals(peerBefore.geometry, state.slots.getValue("slot-b").geometry)
        assertEquals(peerBefore.linkStatus, state.slots.getValue("slot-b").linkStatus)

        val cleanup = switch.outcome.cleanup
        assertNotNull(cleanup)
        assertEquals(oldFocus, cleanup!!.target)
        assertEquals(CleanupReason.FOCUS_TRANSFER, cleanup.reason)
        assertTrue(cleanup.fullRelease)
        assertTrue(cleanup.releasePointerCapture)
        assertEquals(setOf("primary"), cleanup.releaseButtons)
        assertEquals(setOf("CTRL", "C"), cleanup.releaseKeys)
        assertEquals(setOf(SlotModifier.CTRL), cleanup.releaseModifiers)

        // Stale-generation event from the old target is rejected after switching.
        val stale = DualSlotIsolationReducer.reduce(state, input(oldFocus, SlotInputKind.KEY_UP, "C"))
        assertFalse(stale.outcome.accepted)
        assertEquals(DualSlotRejection.STALE_GENERATION, stale.outcome.rejected)

        // Fresh identity on new focus is accepted.
        val fresh = DualSlotIsolationReducer.reduce(state, input(newFocus, SlotInputKind.KEY_DOWN, "X"))
        assertTrue(fresh.outcome.accepted)
        assertEquals(newFocus.identity, fresh.outcome.deliveredTo)
        assertEquals(oldFocus.generation + 1L, newFocus.generation)
    }

    @Test
    fun switchFocusRejectsMirrorUnknownUnhealthyAndAlreadyFocusedTargets() {
        val state = dualHostState()
        val mirrorTarget = target("slot-m", "host-a", "display-a1", role = SlotDisplayRole.MIRROR)
        val mirrorState = state.copy(slots = state.slots + ("slot-m" to SlotState(mirrorTarget)))
        val mirrorAttempt = DualSlotIsolationReducer.reduce(mirrorState, DualSlotEvent.SwitchFocus("slot-m"))
        assertFalse(mirrorAttempt.outcome.accepted)
        assertEquals(DualSlotRejection.MIRROR_NOT_TARGETABLE, mirrorAttempt.outcome.rejected)
        assertNull(mirrorAttempt.outcome.cleanup)

        val unknown = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus("slot-z"))
        assertEquals(DualSlotRejection.UNKNOWN_SLOT, unknown.outcome.rejected)

        val alreadyFocused = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus("slot-a"))
        assertEquals(DualSlotRejection.ALREADY_FOCUSED, alreadyFocused.outcome.rejected)

        val failed = DualSlotIsolationReducer.reduce(
            state,
            DualSlotEvent.FailSlot("slot-b", SlotLinkStatus.DISPLAY_REMOVED),
        ).state
        val unavailable = DualSlotIsolationReducer.reduce(failed, DualSlotEvent.SwitchFocus("slot-b"))
        assertFalse(unavailable.outcome.accepted)
        assertEquals(DualSlotRejection.SLOT_UNAVAILABLE, unavailable.outcome.rejected)
        assertEquals(failed.focus!!.slotId, unavailable.state.focus!!.slotId)
        assertEquals(failed.generationCounter, unavailable.state.generationCounter)
    }

    // --- Single-path fault isolation ---

    @Test
    fun failingFocusedSlotReleasesCaptureAndFocusWhilePeerStaysIntact() {
        var state = pressKeysAndPointer(dualHostState())
        val peerBefore = state.slots.getValue("slot-b")
        val focusedBefore = state.slots.getValue("slot-a")

        val failure = DualSlotIsolationReducer.reduce(
            state,
            DualSlotEvent.FailSlot("slot-a", SlotLinkStatus.DISCONNECTED),
        )
        assertTrue(failure.outcome.accepted)
        state = failure.state
        assertNull(state.focus)
        assertTrue(state.slots.getValue("slot-a").capture.isEmpty)
        assertEquals(SlotLinkStatus.DISCONNECTED, state.slots.getValue("slot-a").linkStatus)
        assertTrue(state.slots.getValue("slot-a").target.generation > focusedBefore.target.generation)
        assertEquals(peerBefore, state.slots.getValue("slot-b"))
        assertTrue(failure.outcome.peerUninterrupted)
        assertEquals(CleanupReason.FAILURE_RELEASE, failure.outcome.cleanup!!.reason)
        assertEquals(setOf("C", "CTRL"), failure.outcome.cleanup!!.releaseKeys)

        // Peer input still works after explicit switch; reconnect does not steal focus.
        val reconnect = DualSlotIsolationReducer.reduce(
            state,
            DualSlotEvent.ConnectSlot("slot-a", "win-slot-a-v2"),
        )
        assertTrue(reconnect.outcome.accepted)
        assertNull(reconnect.state.focus)
        val switched = DualSlotIsolationReducer.reduce(reconnect.state, DualSlotEvent.SwitchFocus("slot-b"))
        assertTrue(switched.outcome.accepted)
        assertEquals("slot-b", switched.state.focus!!.slotId)
    }

    @Test
    fun unhealthySlotCannotTakeFocusOrReceiveInputUntilReconnected() {
        var state = dualHostState()
        state = DualSlotIsolationReducer.reduce(state, DualSlotEvent.FailSlot("slot-b", SlotLinkStatus.FOCUS_LOST)).state
        assertEquals("slot-a", state.focus!!.slotId)
        val rejected = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus("slot-b"))
        assertEquals(DualSlotRejection.SLOT_UNAVAILABLE, rejected.outcome.rejected)

        val reconnect = DualSlotIsolationReducer.reduce(
            state,
            DualSlotEvent.ConnectSlot("slot-b", "win-slot-b-v2"),
        )
        assertTrue(reconnect.outcome.accepted)
        assertEquals(SlotLinkStatus.HEALTHY, reconnect.state.slots.getValue("slot-b").linkStatus)
        assertEquals("win-slot-b-v2", reconnect.state.slots.getValue("slot-b").target.windowInstanceId)
        assertEquals("slot-a", reconnect.state.focus!!.slotId)

        val reconnectAgain = DualSlotIsolationReducer.reduce(
            reconnect.state,
            DualSlotEvent.ConnectSlot("slot-b", "win-slot-b-v3"),
        )
        assertEquals(DualSlotRejection.ALREADY_CONNECTED, reconnectAgain.outcome.rejected)
    }

    @Test
    fun connectSlotRejectsDuplicateWindowInstanceIdAcrossRegisteredSlots() {
        // P3: a reconnect must not reuse the registered windowInstanceId of another slot.
        var state = dualHostState()
        state = DualSlotIsolationReducer.reduce(state, DualSlotEvent.FailSlot("slot-b", SlotLinkStatus.DISCONNECTED)).state
        val duplicate = DualSlotIsolationReducer.reduce(
            state,
            DualSlotEvent.ConnectSlot("slot-b", state.slots.getValue("slot-a").target.windowInstanceId),
        )
        assertFalse(duplicate.outcome.accepted)
        assertEquals(DualSlotRejection.DUPLICATE_WINDOW_INSTANCE, duplicate.outcome.rejected)
        assertEquals(state.slots, duplicate.state.slots)
        assertEquals(state.generationCounter, duplicate.state.generationCounter)
    }

    @Test
    fun geometryAndLetterboxChangeClearsFocusedCaptureWithoutAffectingPeer() {
        var state = pressKeysAndPointer(dualHostState())
        val peerBefore = state.slots.getValue("slot-b")
        val newGeometry = DualSlotGeometry(
            1600,
            900,
            scale = 1.25f,
            letterboxTopPx = 40,
            letterboxBottomPx = 40,
            aspectRatio = 16f / 9f,
            letterboxLeftPx = 20,
            letterboxRightPx = 20,
        )
        val change = DualSlotIsolationReducer.reduce(state, DualSlotEvent.ChangeGeometry("slot-a", newGeometry))
        assertTrue(change.outcome.accepted)
        state = change.state
        assertNull(state.focus)
        assertTrue(state.slots.getValue("slot-a").capture.isEmpty)
        assertEquals(newGeometry, state.slots.getValue("slot-a").geometry)
        assertEquals(peerBefore, state.slots.getValue("slot-b"))
        assertTrue(change.outcome.peerUninterrupted)
        assertEquals(CleanupReason.GEOMETRY_CHANGE, change.outcome.cleanup!!.reason)
    }

    @Test
    fun overlappingReconnectSequenceNeverAutoRegainsFocus() {
        var state = dualHostState()
        state = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus("slot-b")).state
        state = DualSlotIsolationReducer.reduce(state, DualSlotEvent.FailSlot("slot-b", SlotLinkStatus.DISCONNECTED)).state
        assertNull(state.focus)
        val peerBefore = state.slots.getValue("slot-a")
        val reconnect = DualSlotIsolationReducer.reduce(state, DualSlotEvent.ConnectSlot("slot-b", "win-new"))
        assertNull(reconnect.state.focus)
        assertEquals(peerBefore, reconnect.state.slots.getValue("slot-a"))
        val switch = DualSlotIsolationReducer.reduce(reconnect.state, DualSlotEvent.SwitchFocus("slot-b"))
        assertTrue(switch.outcome.accepted)
        assertEquals("win-new", switch.state.focus!!.windowInstanceId)
        assertTrue(switch.state.focus!!.generation > reconnect.state.generationCounter - 1L)
    }

    @Test
    fun singleHostDualDisplayTopologySharesHostButRequiresDistinctDisplays() {
        val state = singleHostDualDisplayState()
        assertEquals(DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY, state.topology)
        assertEquals(2, state.slots.values.map { it.target.displayId }.toSet().size)
        val right = state.slots.getValue("slot-r").target
        val nonFocusedInput = DualSlotIsolationReducer.reduce(state, input(right, SlotInputKind.POINTER_MOVE))
        assertEquals(DualSlotRejection.NON_FOCUSED_SLOT, nonFocusedInput.outcome.rejected)
        val switched = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus("slot-r"))
        assertTrue(switched.outcome.accepted)
        assertEquals("slot-r", switched.state.focus!!.slotId)
    }

    @Test
    fun keyUpNormalizesCaseAndNeverLeavesResidualHeldKeys() {
        // P3: KEY_DOWN/KEY_UP must normalize key names consistently.
        var state = dualHostState()
        val focus = state.focus!!
        state = DualSlotIsolationReducer.reduce(state, input(focus, SlotInputKind.KEY_DOWN, "c")).state
        assertTrue(state.slots.getValue("slot-a").capture.heldKeys.contains("C"))
        state = DualSlotIsolationReducer.reduce(state, input(focus, SlotInputKind.KEY_UP, "C")).state
        assertTrue(state.slots.getValue("slot-a").capture.heldKeys.isEmpty())
        state = DualSlotIsolationReducer.reduce(state, input(focus, SlotInputKind.KEY_DOWN, "Shift", setOf(SlotModifier.SHIFT))).state
        assertTrue(state.slots.getValue("slot-a").capture.heldKeys.contains("SHIFT"))
        state = DualSlotIsolationReducer.reduce(state, input(focus, SlotInputKind.KEY_UP, "SHIFT")).state
        assertTrue(state.slots.getValue("slot-a").capture.heldKeys.isEmpty())
        assertTrue(state.slots.getValue("slot-a").capture.heldModifiers.isEmpty())
    }

    @Test
    fun peerUnchangedRequiresFullEqualityOutsideTransitionedSlots() {
        // P2-6: capture/geometry/link/target of untouched slots are all compared.
        var state = pressKeysAndPointer(dualHostState())
        val before = state.slots.getValue("slot-b")
        val failedFocus = DualSlotIsolationReducer.reduce(
            state,
            DualSlotEvent.FailSlot("slot-a", SlotLinkStatus.DISCONNECTED),
        )
        assertTrue(failedFocus.outcome.peerUninterrupted)
        assertEquals(before, failedFocus.state.slots.getValue("slot-b"))
        // Switch away from a focused slot with capture: leaving slot is part of transition.
        val switch = DualSlotIsolationReducer.reduce(
            pressKeysAndPointer(dualHostState()),
            DualSlotEvent.SwitchFocus("slot-b"),
        )
        assertTrue(switch.outcome.peerUninterrupted)
    }

    @Test
    fun rejectionEnumsAreCompleteAndStable() {
        assertEquals(
            listOf(
                "NO_FOCUS_TARGET",
                "STALE_GENERATION",
                "NON_FOCUSED_SLOT",
                "CROSS_TARGET_IDENTITY",
                "MIRROR_NOT_TARGETABLE",
                "SLOT_UNAVAILABLE",
                "UNKNOWN_SLOT",
                "ALREADY_FOCUSED",
                "ALREADY_CONNECTED",
                "INVALID_EVENT",
                "GENERATION_EXHAUSTED",
                "DUPLICATE_WINDOW_INSTANCE",
            ),
            DualSlotRejection.entries.map { it.name },
        )
    }

    // --- Seeded 100-round mixed-fault replay (P2-7) ---

    @Test
    fun seededHundredRoundMixedFaultReplayHoldsAllIsolationInvariants() {
        var totalInputs = 0
        var totalCleanups = 0
        var totalStaleEventsRejected = 0
        var totalNoFocusRejections = 0
        var totalMirrorEventsInjected = 0
        var totalCrossAsNonFocused = 0
        var crossTargetDelivered = 0
        var staleGenerationApplied = 0
        var stuckKeysResidual = 0
        var healthyPeerInterruptions = 0
        var mirrorDelivered = 0
        for (round in 0 until 100) {
            val seed = 9_000L + round
            val random = Random(seed)
            val topology = if (round % 2 == 0) {
                DualSlotTopology.DUAL_HOST
            } else {
                DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY
            }
            var state = if (topology == DualSlotTopology.DUAL_HOST) {
                dualHostState()
            } else {
                singleHostDualDisplayState()
            }
            val mirrorSlotId = "slot-mirror"
            val anyTarget = state.slots.values.first().target
            val mirrorTarget = target(
                slotId = mirrorSlotId,
                hostId = anyTarget.hostId,
                displayId = "display-mirror-${topology.name.lowercase()}",
                windowInstanceId = "win-mirror-${topology.name.lowercase()}",
                role = SlotDisplayRole.MIRROR,
                topology = topology,
            )
            state = state.copy(slots = state.slots + (mirrorSlotId to SlotState(mirrorTarget)))
            val initialSlotIds = state.slots.keys.filter { it != mirrorSlotId }
            assertEquals(2, initialSlotIds.size)
            var nextWindowSuffix = 1
            var staleEventsInjected = 0
            var noFocusInjections = 0
            var crossAsNonFocused = 0
            var mirrorEventsInjected = 0
            val staleQueue = ArrayDeque<SlotTarget>()
            val previousFocus = HashMap<String, SlotTarget>()

            repeat(80) { _ ->
                val action = random.nextInt(100)
                when {
                    action < 20 -> {
                        // Hot switch focus (including invalid/self/mirror attempts).
                        val targetId = when {
                            random.nextInt(10) == 0 -> mirrorSlotId
                            else -> initialSlotIds[random.nextInt(initialSlotIds.size)]
                        }
                        val targetBefore = state.focus
                        val transition = DualSlotIsolationReducer.reduce(state, DualSlotEvent.SwitchFocus(targetId))
                        if (transition.outcome.accepted) {
                            if (targetId == mirrorSlotId) mirrorDelivered++
                            val newFocus = transition.state.focus!!
                            assertEquals(targetId, newFocus.slotId)
                            assertTrue(transition.state.generationCounter > state.generationCounter)
                            if (targetBefore != null) {
                                assertEquals(targetBefore, transition.outcome.cleanup!!.target)
                                assertTrue(transition.state.slots.getValue(targetBefore.slotId).capture.isEmpty)
                            }
                            state = transition.state
                        } else {
                            assertEquals(state.copy(rejectedCount = state.rejectedCount + 1L), transition.state)
                            if (targetId == mirrorSlotId) {
                                assertEquals(DualSlotRejection.MIRROR_NOT_TARGETABLE, transition.outcome.rejected)
                            } else {
                                assertEquals(state.generationCounter, transition.state.generationCounter)
                                assertEquals(state.cleanupLog, transition.state.cleanupLog)
                            }
                        }
                    }

                    action < 38 -> {
                        // Single-path failure (disconnect / display removed / focus lost).
                        val targetId = initialSlotIds[random.nextInt(initialSlotIds.size)]
                        val status = listOf(
                            SlotLinkStatus.DISCONNECTED,
                            SlotLinkStatus.DISPLAY_REMOVED,
                            SlotLinkStatus.FOCUS_LOST,
                        )[random.nextInt(3)]
                        val peerId = initialSlotIds.first { it != targetId }
                        val peerBefore = state.slots.getValue(peerId)
                        val focusedBefore = state.focus
                        val transition = DualSlotIsolationReducer.reduce(state, DualSlotEvent.FailSlot(targetId, status))
                        assertTrue(transition.outcome.accepted)
                        if (!transition.outcome.peerUninterrupted) healthyPeerInterruptions++
                        assertTrue(transition.outcome.peerUninterrupted)
                        assertEquals(peerBefore, transition.state.slots.getValue(peerId))
                        if (focusedBefore?.slotId == targetId) {
                            assertNull(transition.state.focus)
                            assertTrue(transition.state.slots.getValue(targetId).capture.isEmpty)
                            assertNotNull(transition.outcome.cleanup)
                        } else {
                            assertEquals(focusedBefore, transition.state.focus)
                        }
                        state = transition.state
                    }

                    action < 53 -> {
                        // Single-path reconnect with fresh window instance; never auto-regains focus.
                        val targetId = initialSlotIds[random.nextInt(initialSlotIds.size)]
                        val focusBefore = state.focus
                        val window = "win-$targetId-v${nextWindowSuffix++}"
                        val transition = DualSlotIsolationReducer.reduce(state, DualSlotEvent.ConnectSlot(targetId, window))
                        if (state.slots.getValue(targetId).linkStatus.isHealthy) {
                            assertFalse(transition.outcome.accepted)
                            assertEquals(DualSlotRejection.ALREADY_CONNECTED, transition.outcome.rejected)
                        } else {
                            assertTrue(transition.outcome.accepted)
                            assertEquals(focusBefore, transition.state.focus)
                            assertEquals(window, transition.state.slots.getValue(targetId).target.windowInstanceId)
                            assertTrue(transition.state.slots.getValue(targetId).capture.isEmpty)
                            assertEquals(SlotLinkStatus.HEALTHY, transition.state.slots.getValue(targetId).linkStatus)
                        }
                        state = transition.state
                    }

                    action < 64 -> {
                        // Geometry / zoom / letterbox change on either slot.
                        val targetId = initialSlotIds[random.nextInt(initialSlotIds.size)]
                        val peerId = initialSlotIds.first { it != targetId }
                        val peerBefore = state.slots.getValue(peerId)
                        val geometry = DualSlotGeometry(
                            widthPx = 1280 + random.nextInt(8) * 160,
                            heightPx = 720 + random.nextInt(4) * 180,
                            scale = 0.75f + random.nextInt(4) * 0.25f,
                            letterboxTopPx = random.nextInt(40),
                            letterboxBottomPx = random.nextInt(40),
                            aspectRatio = 16f / 9f,
                            letterboxLeftPx = random.nextInt(20),
                            letterboxRightPx = random.nextInt(20),
                        )
                        val transition = DualSlotIsolationReducer.reduce(state, DualSlotEvent.ChangeGeometry(targetId, geometry))
                        assertTrue(transition.outcome.accepted)
                        if (!transition.outcome.peerUninterrupted) healthyPeerInterruptions++
                        assertTrue(transition.outcome.peerUninterrupted)
                        assertEquals(peerBefore, transition.state.slots.getValue(peerId))
                        if (state.focus?.slotId == targetId) {
                            assertNull(transition.state.focus)
                            assertTrue(transition.state.slots.getValue(targetId).capture.isEmpty)
                        }
                        state = transition.state
                    }

                    action < 82 -> {
                        // Valid input to focused slot; may hold keys/buttons/modifiers.
                        val focus = state.focus
                        if (focus != null) {
                            val kind = listOf(
                                SlotInputKind.POINTER_MOVE,
                                SlotInputKind.POINTER_BUTTON_DOWN,
                                SlotInputKind.POINTER_BUTTON_UP,
                                SlotInputKind.KEY_DOWN,
                                SlotInputKind.KEY_UP,
                                SlotInputKind.TEXT_COMMIT,
                            )[random.nextInt(6)]
                            val code = when (kind) {
                                SlotInputKind.POINTER_MOVE -> ""
                                SlotInputKind.TEXT_COMMIT -> "abc"
                                else -> listOf("C", "SHIFT", "ALT", "primary", "secondary")[random.nextInt(5)]
                            }
                            val modifiers = when {
                                kind == SlotInputKind.KEY_DOWN && code == "SHIFT" -> setOf(SlotModifier.SHIFT)
                                kind == SlotInputKind.POINTER_BUTTON_DOWN -> setOf(SlotModifier.CTRL)
                                else -> emptySet()
                            }
                            val transition = DualSlotIsolationReducer.reduce(
                                state,
                                input(focus, kind, code, modifiers),
                            )
                            assertTrue(transition.outcome.accepted)
                            if (transition.outcome.deliveredTo != focus.identity) crossTargetDelivered++
                            assertEquals(focus.identity, transition.outcome.deliveredTo)
                            assertEquals(state.deliveredCount + 1L, transition.state.deliveredCount)
                            assertEquals(state.rejectedCount, transition.state.rejectedCount)
                            for (peerId in state.slots.keys.filter { it != focus.slotId }) {
                                assertEquals(state.slots.getValue(peerId), transition.state.slots.getValue(peerId))
                            }
                            totalInputs++
                            state = transition.state
                        }
                    }

                    action < 88 -> {
                        // Stale-generation old event injection from a previously focused target;
                        // NO_FOCUS_TARGET and STALE_GENERATION are tallied separately.
                        val stale = staleQueue.removeFirstOrNull()
                        if (state.focus == null && random.nextBoolean()) {
                            val candidateId = initialSlotIds[random.nextInt(initialSlotIds.size)]
                            val candidate = state.slots.getValue(candidateId).target
                            val transition = DualSlotIsolationReducer.reduce(
                                state,
                                input(candidate, SlotInputKind.KEY_DOWN, "A"),
                            )
                            assertFalse(transition.outcome.accepted)
                            assertEquals(DualSlotRejection.NO_FOCUS_TARGET, transition.outcome.rejected)
                            if (transition.state.deliveredCount != state.deliveredCount) staleGenerationApplied++
                            assertEquals(state.slots, transition.state.slots)
                            noFocusInjections++
                            state = transition.state
                        } else if (stale != null) {
                            val kind = listOf(SlotInputKind.KEY_UP, SlotInputKind.KEY_DOWN, SlotInputKind.POINTER_BUTTON_UP)[random.nextInt(3)]
                            val transition = DualSlotIsolationReducer.reduce(state, input(stale, kind, "C"))
                            assertFalse(transition.outcome.accepted)
                            when (transition.outcome.rejected) {
                                DualSlotRejection.STALE_GENERATION -> staleEventsInjected++
                                DualSlotRejection.NO_FOCUS_TARGET -> noFocusInjections++
                                else -> throw AssertionError("unexpected stale rejection ${transition.outcome.rejected}")
                            }
                            if (transition.state.deliveredCount != state.deliveredCount) staleGenerationApplied++
                            assertEquals(state.deliveredCount, transition.state.deliveredCount)
                            assertEquals(state.cleanupLog, transition.state.cleanupLog)
                            assertEquals(state.focus, transition.state.focus)
                            assertEquals(state.slots, transition.state.slots)
                            state = transition.state
                        }
                    }

                    action < 95 -> {
                        // Cross-target event targeting the other registered healthy/non-focused slot.
                        val focus = state.focus ?: return@repeat
                        val nonFocused = initialSlotIds.first { it != focus.slotId }
                        val nonFocusedSlot = state.slots.getValue(nonFocused)
                        val forgedNonFocused = SlotIdentity(
                            slotId = nonFocused,
                            hostId = nonFocusedSlot.target.hostId,
                            displayId = nonFocusedSlot.target.displayId,
                            windowInstanceId = nonFocusedSlot.target.windowInstanceId,
                            generation = nonFocusedSlot.target.generation,
                        )
                        val transition = DualSlotIsolationReducer.reduce(
                            state,
                            DualSlotEvent.Input(SlotInputEvent(forgedNonFocused, SlotInputKind.KEY_DOWN, "Q")),
                        )
                        assertFalse(transition.outcome.accepted)
                        val expected = if (nonFocusedSlot.linkStatus.isHealthy) {
                            DualSlotRejection.NON_FOCUSED_SLOT
                        } else {
                            DualSlotRejection.SLOT_UNAVAILABLE
                        }
                        assertEquals(expected, transition.outcome.rejected)
                        if (transition.state.deliveredCount != state.deliveredCount) crossTargetDelivered++
                        assertEquals(state.deliveredCount, transition.state.deliveredCount)
                        assertEquals(state.slots, transition.state.slots)
                        crossAsNonFocused++
                        state = transition.state
                    }

                    else -> {
                        // Mirror event injection inside the mixed replay: never effective.
                        val forgedMirror = SlotIdentity(
                            slotId = mirrorSlotId,
                            hostId = mirrorTarget.hostId,
                            displayId = mirrorTarget.displayId,
                            windowInstanceId = mirrorTarget.windowInstanceId,
                            generation = mirrorTarget.generation,
                        )
                        val transition = DualSlotIsolationReducer.reduce(
                            state,
                            DualSlotEvent.Input(SlotInputEvent(forgedMirror, SlotInputKind.KEY_DOWN, "M")),
                        )
                        assertFalse(transition.outcome.accepted)
                        assertEquals(DualSlotRejection.MIRROR_NOT_TARGETABLE, transition.outcome.rejected)
                        if (transition.state.deliveredCount != state.deliveredCount) mirrorDelivered++
                        assertEquals(state.deliveredCount, transition.state.deliveredCount)
                        assertEquals(state.slots, transition.state.slots)
                        mirrorEventsInjected++
                        state = transition.state
                    }
                }

                // Cross-target identity injection: valid current focus identity with one field swapped.
                if (action < 20 && random.nextInt(4) == 0) {
                    val focus = state.focus
                    if (focus != null) {
                        val badIdentity = when (random.nextInt(4)) {
                            0 -> focus.identity.copy(hostId = "host-other")
                            1 -> focus.identity.copy(displayId = "display-other")
                            2 -> focus.identity.copy(windowInstanceId = "win-other")
                            else -> focus.identity.copy(slotId = "slot-other")
                        }
                        val transition = DualSlotIsolationReducer.reduce(
                            state,
                            DualSlotEvent.Input(SlotInputEvent(badIdentity, SlotInputKind.KEY_DOWN, "Z")),
                        )
                        assertFalse(transition.outcome.accepted)
                        assertEquals(DualSlotRejection.CROSS_TARGET_IDENTITY, transition.outcome.rejected)
                        if (transition.state.deliveredCount != state.deliveredCount) crossTargetDelivered++
                        assertEquals(state.deliveredCount, transition.state.deliveredCount)
                        assertEquals(state.slots, transition.state.slots)
                        state = transition.state
                    }
                }

                // Record previous focus identities for later stale injection.
                val currentFocus = state.focus
                if (currentFocus != null) {
                    previousFocus[currentFocus.slotId] = currentFocus
                }
                for ((slotId, oldTarget) in previousFocus.entries.toList()) {
                    val currentSlot = state.slots[slotId]
                    if (currentSlot == null || currentSlot.target.generation != oldTarget.generation) {
                        if (staleQueue.size < 16 && staleQueue.none { it == oldTarget }) {
                            staleQueue.addLast(oldTarget)
                        }
                        previousFocus.remove(slotId)
                    }
                }

                // Global invariants after every step.
                if (!state.slots.values.all { it.target.slotId == state.focus?.slotId || it.capture.isEmpty }) {
                    stuckKeysResidual++
                }
                assertTrue(state.slots.values.all { it.target.slotId == state.focus?.slotId || it.capture.isEmpty })
                assertEquals(state.cleanupLog.size, state.cleanupLog.count { it.fullRelease && it.releasePointerCapture })
                state.focus?.let { f ->
                    assertEquals(SlotLinkStatus.HEALTHY, state.slots.getValue(f.slotId).linkStatus)
                }
                state.slots.values.forEach { slot ->
                    assertTrue(slot.target.generation <= state.generationCounter)
                    assertEquals(state.topology, slot.target.topology)
                }
                assertTrue(state.generationCounter >= 0L)
                for ((key, value) in state.slots) {
                    assertEquals(key, value.target.slotId)
                }
            }

            // Final teardown: fail every slot and ensure zero stuck capture / no focus remains.
            for (slotId in initialSlotIds) {
                if (state.slots.getValue(slotId).linkStatus.isHealthy) {
                    state = DualSlotIsolationReducer.reduce(
                        state,
                        DualSlotEvent.FailSlot(slotId, SlotLinkStatus.DISCONNECTED),
                    ).state
                }
            }
            assertNull(state.focus)
            assertTrue(state.slots.values.all { it.capture.isEmpty })
            // Deep-copy edge: capture snapshot must be unmodifiable through the public map.
            totalCleanups += state.cleanupLog.size
            totalStaleEventsRejected += staleEventsInjected
            totalNoFocusRejections += noFocusInjections
            totalMirrorEventsInjected += mirrorEventsInjected
            totalCrossAsNonFocused += crossAsNonFocused
        }
        // Aggregate 100-round invariants: every failure class must be exactly zero.
        assertEquals(0, crossTargetDelivered)
        assertEquals(0, staleGenerationApplied)
        assertEquals(0, stuckKeysResidual)
        assertEquals(0, healthyPeerInterruptions)
        assertEquals(0, mirrorDelivered)
        // Coverage checks: the replay actually exercised every fault path.
        assertTrue(totalInputs > 0)
        assertTrue(totalCleanups > 0)
        assertTrue(totalStaleEventsRejected > 0)
        assertTrue(totalNoFocusRejections > 0)
        assertTrue(totalMirrorEventsInjected > 0)
        assertTrue(totalCrossAsNonFocused > 0)
    }

    @Test
    fun mirrorSurfacesAreExplicitlyRejectedAsIndependentTargetsAndInputReceivers() {
        val state = dualHostState()
        val mirror = target(
            slotId = "slot-mirror",
            hostId = "host-a",
            displayId = "display-a1",
            role = SlotDisplayRole.MIRROR,
        )
        val withMirror = state.copy(slots = state.slots + ("slot-mirror" to SlotState(mirror)))
        val switchAttempt = DualSlotIsolationReducer.reduce(withMirror, DualSlotEvent.SwitchFocus("slot-mirror"))
        assertFalse(switchAttempt.outcome.accepted)
        assertEquals(DualSlotRejection.MIRROR_NOT_TARGETABLE, switchAttempt.outcome.rejected)
        assertEquals("slot-a", switchAttempt.state.focus!!.slotId)

        val forgedMirrorIdentity = mirror.copy(
            displayId = "display-a1",
            windowInstanceId = state.focus!!.windowInstanceId,
            generation = state.focus!!.generation,
        ).identity
        val inputAttempt = DualSlotIsolationReducer.reduce(
            withMirror,
            DualSlotEvent.Input(SlotInputEvent(forgedMirrorIdentity, SlotInputKind.KEY_DOWN, "A")),
        )
        assertFalse(inputAttempt.outcome.accepted)
        assertEquals(DualSlotRejection.MIRROR_NOT_TARGETABLE, inputAttempt.outcome.rejected)
        assertEquals(0L, inputAttempt.state.deliveredCount)
    }

    @Test
    fun singleHostDualDisplayMirrorUsesMatchingTopology() {
        val state = singleHostDualDisplayState()
        val mirror = target(
            slotId = "slot-mirror",
            hostId = "host-single",
            displayId = "display-mirror",
            role = SlotDisplayRole.MIRROR,
            topology = DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY,
        )
        val withMirror = state.copy(slots = state.slots + ("slot-mirror" to SlotState(mirror)))
        val attempt = DualSlotIsolationReducer.reduce(withMirror, DualSlotEvent.SwitchFocus("slot-mirror"))
        assertFalse(attempt.outcome.accepted)
        assertEquals(DualSlotRejection.MIRROR_NOT_TARGETABLE, attempt.outcome.rejected)
    }
}
