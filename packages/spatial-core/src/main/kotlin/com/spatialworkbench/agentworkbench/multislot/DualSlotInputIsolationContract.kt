package com.spatialworkbench.agentworkbench.multislot

import java.util.Locale

/**
 * OKR4 KR6 / MULTI-01..03 L1 offline contract: deterministic, fail-closed dual-slot hot-switch
 * and exclusive input isolation state machine.
 *
 * Scope boundary: this covers ONLY the L1 synthetic dual-slot offline state machine and 100-round
 * fault replay. Real dual-host / single-host dual-display transport, concurrent decode limits and
 * on-device fault injection belong to L2/L3 after the A2 multi-slot SDK lands. A mirror surface is
 * never treated as an independent extended target, and per-host reachability never implies a
 * concurrent decode budget.
 */
enum class DualSlotTopology {
    /** Two approved hosts, one screen each. */
    DUAL_HOST,

    /** One approved host, two extended screens. */
    SINGLE_HOST_DUAL_DISPLAY,
}

enum class SlotDisplayRole {
    PRIMARY,
    SECONDARY,
    /** Mirror copy of another display; never an independent focus/input target. */
    MIRROR,
}

data class DualSlotGeometry(
    val widthPx: Int,
    val heightPx: Int,
    val scale: Float = 1f,
    val letterboxTopPx: Int = 0,
    val letterboxBottomPx: Int = 0,
    val aspectRatio: Float = 1f,
    val letterboxLeftPx: Int = 0,
    val letterboxRightPx: Int = 0,
) {
    init {
        require(widthPx > 0 && heightPx > 0) { "geometry width/height must be positive" }
        require(scale.isFinite() && scale > 0f) { "geometry scale must be finite and positive" }
        require(
            letterboxTopPx >= 0 && letterboxBottomPx >= 0 &&
                letterboxLeftPx >= 0 && letterboxRightPx >= 0,
        ) { "letterbox insets must be non-negative" }
        require(letterboxTopPx.toLong() + letterboxBottomPx.toLong() < heightPx.toLong()) {
            "vertical letterbox insets must leave content rows"
        }
        require(letterboxLeftPx.toLong() + letterboxRightPx.toLong() < widthPx.toLong()) {
            "horizontal letterbox insets must leave content columns"
        }
        require(aspectRatio.isFinite() && aspectRatio > 0f) { "geometry aspect ratio must be finite and positive" }
    }
}

/**
 * Five-tuple exclusive target identity: [slotId], [hostId], [displayId], [windowInstanceId],
 * [generation]. Every input event must match all five fields of the unique focused target.
 */
data class SlotTarget(
    val slotId: String,
    val hostId: String,
    val displayId: String,
    val windowInstanceId: String,
    val generation: Long,
    val role: SlotDisplayRole = SlotDisplayRole.PRIMARY,
    val topology: DualSlotTopology = DualSlotTopology.DUAL_HOST,
) {
    init {
        require(slotId.isNotBlank()) { "slotId must not be blank" }
        require(hostId.isNotBlank()) { "hostId must not be blank" }
        require(displayId.isNotBlank()) { "displayId must not be blank" }
        require(windowInstanceId.isNotBlank()) { "windowInstanceId must not be blank" }
        require(generation >= 0L) { "generation must not be negative" }
    }

    val isIndependentTarget: Boolean
        get() = role != SlotDisplayRole.MIRROR

    val identity: SlotIdentity
        get() = SlotIdentity(slotId, hostId, displayId, windowInstanceId, generation)
}

data class SlotIdentity(
    val slotId: String,
    val hostId: String,
    val displayId: String,
    val windowInstanceId: String,
    val generation: Long,
) {
    init {
        require(slotId.isNotBlank()) { "slotId must not be blank" }
        require(hostId.isNotBlank()) { "hostId must not be blank" }
        require(displayId.isNotBlank()) { "displayId must not be blank" }
        require(windowInstanceId.isNotBlank()) { "windowInstanceId must not be blank" }
        require(generation >= 0L) { "generation must not be negative" }
    }
}

enum class SlotLinkStatus {
    HEALTHY,
    DISCONNECTED,
    DISPLAY_REMOVED,
    FOCUS_LOST,
    ;

    val isHealthy: Boolean get() = this == HEALTHY
}

enum class SlotModifier { CTRL, ALT, SHIFT, META }

enum class SlotInputKind {
    POINTER_MOVE,
    POINTER_BUTTON_DOWN,
    POINTER_BUTTON_UP,
    KEY_DOWN,
    KEY_UP,
    TEXT_COMMIT,
}

/** Immutable capture snapshot; constructor defensively snapshots its sets. */
class SlotInputCapture(
    pointerDown: Boolean = false,
    heldButtons: Set<String> = emptySet(),
    heldKeys: Set<String> = emptySet(),
    heldModifiers: Set<SlotModifier> = emptySet(),
) {
    val pointerDown: Boolean = pointerDown
    val heldButtons: Set<String> = heldButtons.toSet()
    val heldKeys: Set<String> = heldKeys.toSet()
    val heldModifiers: Set<SlotModifier> = heldModifiers.toSet()

    init {
        require(this.heldButtons.all { it.isNotBlank() }) { "held buttons must not be blank" }
        require(this.heldKeys.all { it.isNotBlank() }) { "held keys must not be blank" }
        require(this.pointerDown == this.heldButtons.isNotEmpty()) {
            "pointerDown must agree with heldButtons"
        }
    }

    val isEmpty: Boolean
        get() = !pointerDown && heldButtons.isEmpty() && heldKeys.isEmpty() && heldModifiers.isEmpty()

    fun copy(
        pointerDown: Boolean = this.pointerDown,
        heldButtons: Set<String> = this.heldButtons,
        heldKeys: Set<String> = this.heldKeys,
        heldModifiers: Set<SlotModifier> = this.heldModifiers,
    ): SlotInputCapture = SlotInputCapture(pointerDown, heldButtons, heldKeys, heldModifiers)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SlotInputCapture) return false
        return pointerDown == other.pointerDown &&
            heldButtons == other.heldButtons &&
            heldKeys == other.heldKeys &&
            heldModifiers == other.heldModifiers
    }

    override fun hashCode(): Int {
        var result = pointerDown.hashCode()
        result = 31 * result + heldButtons.hashCode()
        result = 31 * result + heldKeys.hashCode()
        result = 31 * result + heldModifiers.hashCode()
        return result
    }

    override fun toString(): String =
        "SlotInputCapture(pointerDown=$pointerDown, heldButtons=$heldButtons, heldKeys=$heldKeys, heldModifiers=$heldModifiers)"
}

/** An input event tagged with the full producer-side five-tuple identity. */
class SlotInputEvent(
    val identity: SlotIdentity,
    val kind: SlotInputKind,
    val code: String = "",
    modifiers: Set<SlotModifier> = emptySet(),
) {
    val modifiers: Set<SlotModifier> = modifiers.toSet()

    init {
        require(code.isNotBlank() || kind == SlotInputKind.POINTER_MOVE) {
            "input event requires a non-blank code"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SlotInputEvent) return false
        return identity == other.identity &&
            kind == other.kind &&
            code == other.code &&
            modifiers == other.modifiers
    }

    override fun hashCode(): Int {
        var result = identity.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + code.hashCode()
        result = 31 * result + modifiers.hashCode()
        return result
    }

    override fun toString(): String =
        "SlotInputEvent(identity=$identity, kind=$kind, code=$code, modifiers=$modifiers)"
}

enum class CleanupReason {
    FOCUS_TRANSFER,
    FAILURE_RELEASE,
    GEOMETRY_CHANGE,
}

/**
 * Deterministic cleanup instruction sent to the old target before any focus transfer or on
 * single-path failure. It always requests a full keyboard/mouse/capture/modifier release.
 */
class CleanupIntent(
    val target: SlotTarget,
    val reason: CleanupReason,
    fullRelease: Boolean = true,
    releasePointerCapture: Boolean = true,
    releaseButtons: Set<String>,
    releaseKeys: Set<String>,
    releaseModifiers: Set<SlotModifier>,
) {
    val fullRelease: Boolean = fullRelease
    val releasePointerCapture: Boolean = releasePointerCapture
    val releaseButtons: Set<String> = releaseButtons.toSet()
    val releaseKeys: Set<String> = releaseKeys.toSet()
    val releaseModifiers: Set<SlotModifier> = releaseModifiers.toSet()

    init {
        require(target.isIndependentTarget) { "cleanup cannot target a mirror surface" }
        require(this.fullRelease && this.releasePointerCapture) { "cleanup must release all capture" }
        require(this.releaseButtons.all { it.isNotBlank() }) { "release buttons must not be blank" }
        require(this.releaseKeys.all { it.isNotBlank() }) { "release keys must not be blank" }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CleanupIntent) return false
        return target == other.target &&
            reason == other.reason &&
            fullRelease == other.fullRelease &&
            releasePointerCapture == other.releasePointerCapture &&
            releaseButtons == other.releaseButtons &&
            releaseKeys == other.releaseKeys &&
            releaseModifiers == other.releaseModifiers
    }

    override fun hashCode(): Int {
        var result = target.hashCode()
        result = 31 * result + reason.hashCode()
        result = 31 * result + fullRelease.hashCode()
        result = 31 * result + releasePointerCapture.hashCode()
        result = 31 * result + releaseButtons.hashCode()
        result = 31 * result + releaseKeys.hashCode()
        result = 31 * result + releaseModifiers.hashCode()
        return result
    }

    override fun toString(): String =
        "CleanupIntent(target=$target, reason=$reason, fullRelease=$fullRelease, " +
            "releasePointerCapture=$releasePointerCapture, releaseButtons=$releaseButtons, " +
            "releaseKeys=$releaseKeys, releaseModifiers=$releaseModifiers)"
}

data class SlotState(
    val target: SlotTarget,
    val linkStatus: SlotLinkStatus = SlotLinkStatus.HEALTHY,
    val geometry: DualSlotGeometry = DualSlotGeometry(1920, 1080),
    val capture: SlotInputCapture = SlotInputCapture(),
) {
    init {
        if (target.role == SlotDisplayRole.MIRROR || !linkStatus.isHealthy) {
            require(capture.isEmpty) { "mirror or unhealthy slot must not retain input capture" }
        }
    }
}

enum class DualSlotRejection {
    NO_FOCUS_TARGET,
    STALE_GENERATION,
    NON_FOCUSED_SLOT,
    CROSS_TARGET_IDENTITY,
    MIRROR_NOT_TARGETABLE,
    SLOT_UNAVAILABLE,
    UNKNOWN_SLOT,
    ALREADY_FOCUSED,
    ALREADY_CONNECTED,
    INVALID_EVENT,
    GENERATION_EXHAUSTED,
    DUPLICATE_WINDOW_INSTANCE,
}

sealed interface DualSlotEvent {
    data class SwitchFocus(val toSlotId: String) : DualSlotEvent
    data class FailSlot(val slotId: String, val status: SlotLinkStatus) : DualSlotEvent
    data class ConnectSlot(val slotId: String, val newWindowInstanceId: String) : DualSlotEvent
    data class ChangeGeometry(val slotId: String, val geometry: DualSlotGeometry) : DualSlotEvent
    data class Input(val event: SlotInputEvent) : DualSlotEvent
}

data class SlotTransitionOutcome(
    val accepted: Boolean,
    val rejected: DualSlotRejection? = null,
    val cleanup: CleanupIntent? = null,
    val deliveredTo: SlotIdentity? = null,
    val generationAfter: Long,
    val focusAfter: SlotTarget?,
    /** True when every peer slot outside the transitioned target is identical before and after. */
    val peerUninterrupted: Boolean = true,
) {
    init {
        require(generationAfter >= 0L) { "generationAfter must not be negative" }
        if (accepted) {
            require(rejected == null) { "accepted outcome must not carry a rejection" }
        } else {
            require(rejected != null) { "rejected outcome must name a rejection reason" }
            require(cleanup == null) { "rejected outcome must not emit a cleanup intent" }
            require(deliveredTo == null) { "rejected outcome must not deliver input" }
        }
        val focus = focusAfter
        if (focus != null) {
            require(focus.isIndependentTarget) { "focusAfter cannot be a mirror surface" }
            require(focus.generation <= generationAfter) { "focusAfter generation cannot exceed generationAfter" }
        }
    }

    companion object {
        fun rejected(
            reason: DualSlotRejection,
            state: DualSlotIsolationState,
            generationAfter: Long = state.generationCounter,
            focusAfter: SlotTarget? = state.focus,
        ): SlotTransitionOutcome = SlotTransitionOutcome(
            accepted = false,
            rejected = reason,
            generationAfter = generationAfter,
            focusAfter = focusAfter,
        )
    }
}

/**
 * Deterministic dual-slot exclusive input isolation state machine (fail-closed).
 *
 * Invariants enforced by init:
 * - Every map key equals its slot's `target.slotId`; slot ids are unique.
 * - Every slot target (mirror included) matches [topology].
 * - DUAL_HOST: independent slots have distinct host ids and never share
 *   `(hostId, displayId, windowInstanceId)`.
 * - SINGLE_HOST_DUAL_DISPLAY: independent slots share one host id and have distinct display ids.
 * - Every slot generation (focused or not) is `<= generationCounter`.
 * - Focus binds at most one independent, healthy slot whose five-tuple matches its slot target.
 * - Non-focused slots never retain input capture (no stuck keys / residual capture).
 * - `slots` and `cleanupLog` are defensive immutable snapshots taken at construction.
 */
class DualSlotIsolationState(
    val topology: DualSlotTopology,
    slots: Map<String, SlotState>,
    val focus: SlotTarget? = null,
    val generationCounter: Long = 0L,
    cleanupLog: List<CleanupIntent> = emptyList(),
    val deliveredCount: Long = 0L,
    val rejectedCount: Long = 0L,
) {
    val slots: Map<String, SlotState> = java.util.Collections.unmodifiableMap(LinkedHashMap(slots))
    val cleanupLog: List<CleanupIntent> = java.util.Collections.unmodifiableList(ArrayList(cleanupLog))

    init {
        require(slots.isNotEmpty()) { "dual-slot state requires at least one slot" }
        require(slots.all { (key, value) -> key == value.target.slotId }) {
            "slots map keys must match their target.slotId"
        }
        require(slots.values.all { it.target.topology == topology }) {
            "every slot target topology must match the state topology"
        }
        require(slots.values.map { it.target.slotId }.toSet().size == slots.size) { "slot ids must be unique" }
        require(slots.values.filter { it.target.role == SlotDisplayRole.MIRROR }.all { it.capture.isEmpty }) {
            "mirror surfaces must not retain input capture"
        }
        require(slots.values.all { it.capture.isEmpty || it.linkStatus.isHealthy }) {
            "unhealthy slots must not retain input capture"
        }
        val independent = slots.values.map { it.target }.filter { it.isIndependentTarget }
        when (topology) {
            DualSlotTopology.DUAL_HOST -> {
                require(independent.map { it.hostId }.toSet().size == independent.size) {
                    "DUAL_HOST requires distinct host ids for independent slots"
                }
                require(
                    independent.map { Triple(it.hostId, it.displayId, it.windowInstanceId) }.toSet().size == independent.size,
                ) { "independent slots must not share (hostId, displayId, windowInstanceId)" }
            }

            DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY -> {
                require(independent.map { it.hostId }.toSet().size <= 1) {
                    "SINGLE_HOST_DUAL_DISPLAY requires all independent slots on one host"
                }
                require(independent.map { it.displayId }.toSet().size == independent.size) {
                    "SINGLE_HOST_DUAL_DISPLAY requires distinct display ids"
                }
            }
        }
        require(generationCounter >= 0L) { "generation counter must not be negative" }
        require(deliveredCount >= 0L && rejectedCount >= 0L) { "counters must not be negative" }
        require(slots.values.all { it.target.generation <= generationCounter }) {
            "every slot generation must not exceed generationCounter"
        }
        val focusTarget = focus
        if (focusTarget != null) {
            require(focusTarget.isIndependentTarget) { "focus cannot bind a mirror surface" }
            val slot = slots[focusTarget.slotId]
            require(slot != null) { "focus slot must exist in slots" }
            require(slot.target == focusTarget) { "focus must match its slot target identity" }
            require(slot.linkStatus.isHealthy) { "focus cannot bind an unhealthy slot" }
            require(slots.values.all { it.target.slotId == focusTarget.slotId || it.capture.isEmpty }) {
                "non-focused slots must not retain input capture"
            }
        } else {
            require(slots.values.all { it.capture.isEmpty }) {
                "slots must not retain input capture while no focus target exists"
            }
        }
    }

    val focusedSlot: SlotState?
        get() = focus?.let { slots[it.slotId] }

    fun copy(
        topology: DualSlotTopology = this.topology,
        slots: Map<String, SlotState> = this.slots,
        focus: SlotTarget? = this.focus,
        generationCounter: Long = this.generationCounter,
        cleanupLog: List<CleanupIntent> = this.cleanupLog,
        deliveredCount: Long = this.deliveredCount,
        rejectedCount: Long = this.rejectedCount,
    ): DualSlotIsolationState = DualSlotIsolationState(
        topology = topology,
        slots = slots,
        focus = focus,
        generationCounter = generationCounter,
        cleanupLog = cleanupLog,
        deliveredCount = deliveredCount,
        rejectedCount = rejectedCount,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DualSlotIsolationState) return false
        return topology == other.topology &&
            slots == other.slots &&
            focus == other.focus &&
            generationCounter == other.generationCounter &&
            cleanupLog == other.cleanupLog &&
            deliveredCount == other.deliveredCount &&
            rejectedCount == other.rejectedCount
    }

    override fun hashCode(): Int {
        var result = topology.hashCode()
        result = 31 * result + slots.hashCode()
        result = 31 * result + (focus?.hashCode() ?: 0)
        result = 31 * result + generationCounter.hashCode()
        result = 31 * result + cleanupLog.hashCode()
        result = 31 * result + deliveredCount.hashCode()
        result = 31 * result + rejectedCount.hashCode()
        return result
    }

    override fun toString(): String =
        "DualSlotIsolationState(topology=$topology, slots=$slots, focus=$focus, " +
            "generationCounter=$generationCounter, cleanupLog=$cleanupLog, " +
            "deliveredCount=$deliveredCount, rejectedCount=$rejectedCount)"

    companion object {
        /**
         * Creates a dual-slot topology from exactly two independent targets. Mirror targets,
         * duplicate slot ids, topology mismatches and topology/display conflicts are rejected.
         */
        fun create(
            topology: DualSlotTopology,
            first: SlotTarget,
            second: SlotTarget,
            initialFocusSlotId: String? = null,
        ): DualSlotIsolationState {
            require(first.isIndependentTarget && second.isIndependentTarget) {
                "mirror surfaces cannot be independent dual-slot targets"
            }
            require(first.slotId != second.slotId) { "slot ids must be unique" }
            require(first.topology == topology && second.topology == topology) {
                "target topology must match the requested topology"
            }
            when (topology) {
                DualSlotTopology.DUAL_HOST -> {
                    require(first.hostId != second.hostId) {
                        "DUAL_HOST requires distinct host ids"
                    }
                    require(
                        Triple(first.hostId, first.displayId, first.windowInstanceId) !=
                            Triple(second.hostId, second.displayId, second.windowInstanceId),
                    ) { "DUAL_HOST slots must not share host/display/window identity" }
                }

                DualSlotTopology.SINGLE_HOST_DUAL_DISPLAY -> {
                    require(first.hostId == second.hostId) {
                        "SINGLE_HOST_DUAL_DISPLAY requires the same host id"
                    }
                    require(first.displayId != second.displayId) {
                        "SINGLE_HOST_DUAL_DISPLAY requires distinct display ids"
                    }
                }
            }
            val initialSlots = linkedMapOf(
                first.slotId to SlotState(first),
                second.slotId to SlotState(second),
            )
            val focus = initialFocusSlotId?.let { id ->
                val slot = initialSlots[id] ?: throw IllegalArgumentException("initial focus slot must exist: $id")
                slot.target
            }
            return DualSlotIsolationState(
                topology = topology,
                slots = initialSlots,
                focus = focus,
                generationCounter = maxOf(first.generation, second.generation),
            )
        }
    }
}

data class DualSlotTransition(
    val state: DualSlotIsolationState,
    val outcome: SlotTransitionOutcome,
)

/**
 * Pure reducer for the dual-slot exclusive input isolation state machine. All transitions are
 * deterministic: they never depend on wall-clock time or platform SDK state.
 */
object DualSlotIsolationReducer {
    fun reduce(state: DualSlotIsolationState, event: DualSlotEvent): DualSlotTransition =
        when (event) {
            is DualSlotEvent.Input -> reduceInput(state, event)
            is DualSlotEvent.SwitchFocus -> reduceSwitchFocus(state, event)
            is DualSlotEvent.FailSlot -> reduceFailSlot(state, event)
            is DualSlotEvent.ConnectSlot -> reduceConnectSlot(state, event)
            is DualSlotEvent.ChangeGeometry -> reduceChangeGeometry(state, event)
        }

    private fun reject(state: DualSlotIsolationState, reason: DualSlotRejection): DualSlotTransition =
        DualSlotTransition(
            state = state.copy(rejectedCount = state.rejectedCount + 1L),
            outcome = SlotTransitionOutcome.rejected(reason, state),
        )

    private fun nextGeneration(state: DualSlotIsolationState): Long? =
        if (state.generationCounter == Long.MAX_VALUE) null else state.generationCounter + 1L

    private fun reduceInput(state: DualSlotIsolationState, event: DualSlotEvent.Input): DualSlotTransition {
        val identity = event.event.identity
        val slot = state.slots[identity.slotId] ?: return reject(state, DualSlotRejection.CROSS_TARGET_IDENTITY)
        if (slot.target.role == SlotDisplayRole.MIRROR) {
            return reject(state, DualSlotRejection.MIRROR_NOT_TARGETABLE)
        }
        if (identity.generation != slot.target.generation) return reject(state, DualSlotRejection.STALE_GENERATION)
        val focus = state.focus ?: return reject(state, DualSlotRejection.NO_FOCUS_TARGET)
        if (!slot.linkStatus.isHealthy) return reject(state, DualSlotRejection.SLOT_UNAVAILABLE)
        if (identity.slotId != focus.slotId) return reject(state, DualSlotRejection.NON_FOCUSED_SLOT)
        if (
            identity.hostId != focus.hostId ||
            identity.displayId != focus.displayId ||
            identity.windowInstanceId != focus.windowInstanceId
        ) {
            return reject(state, DualSlotRejection.CROSS_TARGET_IDENTITY)
        }

        val updatedSlot = slot.copy(capture = applyInput(slot.capture, event.event))
        val updatedSlots = LinkedHashMap(state.slots).apply { put(updatedSlot.target.slotId, updatedSlot) }
        val next = state.copy(
            slots = updatedSlots,
            deliveredCount = state.deliveredCount + 1L,
        )
        return DualSlotTransition(
            state = next,
            outcome = SlotTransitionOutcome(
                accepted = true,
                deliveredTo = identity,
                generationAfter = next.generationCounter,
                focusAfter = next.focus,
                peerUninterrupted = peerUnchanged(state, next, focus.slotId),
            ),
        )
    }

    private fun reduceSwitchFocus(state: DualSlotIsolationState, event: DualSlotEvent.SwitchFocus): DualSlotTransition {
        val nextSlot = state.slots[event.toSlotId] ?: return reject(state, DualSlotRejection.UNKNOWN_SLOT)
        if (!nextSlot.target.isIndependentTarget) return reject(state, DualSlotRejection.MIRROR_NOT_TARGETABLE)
        if (!nextSlot.linkStatus.isHealthy) return reject(state, DualSlotRejection.SLOT_UNAVAILABLE)
        val currentFocus = state.focus
        if (currentFocus != null && currentFocus.slotId == event.toSlotId) {
            return reject(state, DualSlotRejection.ALREADY_FOCUSED)
        }
        val generation = nextGeneration(state) ?: return reject(state, DualSlotRejection.GENERATION_EXHAUSTED)

        var cleanup: CleanupIntent? = null
        val slots = LinkedHashMap(state.slots)
        if (currentFocus != null) {
            val oldSlot = state.slots.getValue(currentFocus.slotId)
            cleanup = cleanupIntent(oldSlot, CleanupReason.FOCUS_TRANSFER)
            slots[oldSlot.target.slotId] = oldSlot.copy(
                capture = SlotInputCapture(),
                target = oldSlot.target.copy(generation = generation),
            )
        }
        slots[nextSlot.target.slotId] = nextSlot.copy(
            capture = SlotInputCapture(),
            target = nextSlot.target.copy(generation = generation),
        )
        val newFocus = slots.getValue(event.toSlotId).target
        val next = state.copy(
            slots = slots,
            focus = newFocus,
            generationCounter = generation,
            cleanupLog = cleanup?.let { state.cleanupLog + it } ?: state.cleanupLog,
        )
        return DualSlotTransition(
            state = next,
            outcome = SlotTransitionOutcome(
                accepted = true,
                cleanup = cleanup,
                generationAfter = generation,
                focusAfter = newFocus,
                peerUninterrupted = peerUnchanged(
                    state,
                    next,
                    event.toSlotId,
                    currentFocus?.slotId,
                ),
            ),
        )
    }

    private fun reduceFailSlot(state: DualSlotIsolationState, event: DualSlotEvent.FailSlot): DualSlotTransition {
        if (event.status.isHealthy) return reject(state, DualSlotRejection.INVALID_EVENT)
        val slot = state.slots[event.slotId] ?: return reject(state, DualSlotRejection.UNKNOWN_SLOT)
        if (!slot.target.isIndependentTarget) return reject(state, DualSlotRejection.MIRROR_NOT_TARGETABLE)
        val generation = nextGeneration(state) ?: return reject(state, DualSlotRejection.GENERATION_EXHAUSTED)

        val wasFocused = state.focus?.slotId == event.slotId
        val cleanup = if (wasFocused) cleanupIntent(slot, CleanupReason.FAILURE_RELEASE) else null
        val failedSlot = slot.copy(
            linkStatus = event.status,
            capture = SlotInputCapture(),
            target = slot.target.copy(generation = generation),
        )
        val slots = LinkedHashMap(state.slots).apply { put(event.slotId, failedSlot) }
        val next = state.copy(
            slots = slots,
            focus = if (wasFocused) null else state.focus,
            generationCounter = generation,
            cleanupLog = cleanup?.let { state.cleanupLog + it } ?: state.cleanupLog,
        )
        return DualSlotTransition(
            state = next,
            outcome = SlotTransitionOutcome(
                accepted = true,
                cleanup = cleanup,
                generationAfter = generation,
                focusAfter = next.focus,
                peerUninterrupted = peerUnchanged(state, next, event.slotId),
            ),
        )
    }

    private fun reduceConnectSlot(state: DualSlotIsolationState, event: DualSlotEvent.ConnectSlot): DualSlotTransition {
        if (event.newWindowInstanceId.isBlank()) return reject(state, DualSlotRejection.INVALID_EVENT)
        val slot = state.slots[event.slotId] ?: return reject(state, DualSlotRejection.UNKNOWN_SLOT)
        if (!slot.target.isIndependentTarget) return reject(state, DualSlotRejection.MIRROR_NOT_TARGETABLE)
        if (slot.linkStatus.isHealthy) return reject(state, DualSlotRejection.ALREADY_CONNECTED)
        if (state.slots.values.any { it.target.slotId != event.slotId && it.target.windowInstanceId == event.newWindowInstanceId }) {
            return reject(state, DualSlotRejection.DUPLICATE_WINDOW_INSTANCE)
        }
        val generation = nextGeneration(state) ?: return reject(state, DualSlotRejection.GENERATION_EXHAUSTED)

        val reconnected = slot.copy(
            linkStatus = SlotLinkStatus.HEALTHY,
            capture = SlotInputCapture(),
            target = slot.target.copy(
                windowInstanceId = event.newWindowInstanceId,
                generation = generation,
            ),
        )
        val slots = LinkedHashMap(state.slots).apply { put(event.slotId, reconnected) }
        // Never auto-regain focus on reconnect: focus is intentionally left unchanged.
        val next = state.copy(slots = slots, generationCounter = generation)
        return DualSlotTransition(
            state = next,
            outcome = SlotTransitionOutcome(
                accepted = true,
                generationAfter = generation,
                focusAfter = next.focus,
                peerUninterrupted = peerUnchanged(state, next, event.slotId),
            ),
        )
    }

    private fun reduceChangeGeometry(state: DualSlotIsolationState, event: DualSlotEvent.ChangeGeometry): DualSlotTransition {
        val slot = state.slots[event.slotId] ?: return reject(state, DualSlotRejection.UNKNOWN_SLOT)
        if (!slot.target.isIndependentTarget) return reject(state, DualSlotRejection.MIRROR_NOT_TARGETABLE)
        val generation = nextGeneration(state) ?: return reject(state, DualSlotRejection.GENERATION_EXHAUSTED)

        val wasFocused = state.focus?.slotId == event.slotId
        val cleanup = if (wasFocused) cleanupIntent(slot, CleanupReason.GEOMETRY_CHANGE) else null
        val updated = slot.copy(
            geometry = event.geometry,
            capture = SlotInputCapture(),
            target = slot.target.copy(generation = generation),
        )
        val slots = LinkedHashMap(state.slots).apply { put(event.slotId, updated) }
        val next = state.copy(
            slots = slots,
            focus = if (wasFocused) null else state.focus,
            generationCounter = generation,
            cleanupLog = cleanup?.let { state.cleanupLog + it } ?: state.cleanupLog,
        )
        return DualSlotTransition(
            state = next,
            outcome = SlotTransitionOutcome(
                accepted = true,
                cleanup = cleanup,
                generationAfter = generation,
                focusAfter = next.focus,
                peerUninterrupted = peerUnchanged(state, next, event.slotId),
            ),
        )
    }

    private fun cleanupIntent(slot: SlotState, reason: CleanupReason): CleanupIntent = CleanupIntent(
        target = slot.target,
        reason = reason,
        fullRelease = true,
        releasePointerCapture = true,
        releaseButtons = slot.capture.heldButtons,
        releaseKeys = slot.capture.heldKeys,
        releaseModifiers = slot.capture.heldModifiers,
    )

    private fun normalizeKey(code: String): String = code.trim().uppercase(Locale.US)

    private fun normalizeButton(code: String): String = code.trim().lowercase(Locale.US)

    private fun applyInput(capture: SlotInputCapture, event: SlotInputEvent): SlotInputCapture =
        when (event.kind) {
            SlotInputKind.POINTER_MOVE -> capture
            SlotInputKind.POINTER_BUTTON_DOWN -> {
                val button = normalizeButton(event.code)
                val buttons = capture.heldButtons + button
                capture.copy(
                    pointerDown = true,
                    heldButtons = buttons,
                    heldModifiers = capture.heldModifiers + event.modifiers,
                )
            }

            SlotInputKind.POINTER_BUTTON_UP -> {
                val buttons = capture.heldButtons - normalizeButton(event.code)
                capture.copy(pointerDown = buttons.isNotEmpty(), heldButtons = buttons)
            }

            SlotInputKind.KEY_DOWN -> {
                val key = normalizeKey(event.code)
                capture.copy(
                    heldKeys = capture.heldKeys + key,
                    heldModifiers = capture.heldModifiers + event.modifiers,
                )
            }

            SlotInputKind.KEY_UP -> {
                val key = normalizeKey(event.code)
                val keys = capture.heldKeys - key
                val modifier = modifierForCode(key)
                val modifiers = if (modifier != null) capture.heldModifiers - modifier else capture.heldModifiers
                capture.copy(heldKeys = keys, heldModifiers = modifiers)
            }

            SlotInputKind.TEXT_COMMIT -> capture
        }

    private fun modifierForCode(code: String): SlotModifier? = when (code.uppercase(Locale.US)) {
        "CTRL", "CONTROL" -> SlotModifier.CTRL
        "ALT" -> SlotModifier.ALT
        "SHIFT" -> SlotModifier.SHIFT
        "META", "WIN", "CMD" -> SlotModifier.META
        else -> null
    }

    /**
     * True when every slot outside [changedSlotIds] compares fully equal before and after
     * (target, link status, geometry and capture), i.e. a peer slot was not interrupted in any
     * observable field. The slot leaving focus during a switch is part of the transition itself.
     */
    private fun peerUnchanged(
        before: DualSlotIsolationState,
        after: DualSlotIsolationState,
        vararg changedSlotIds: String?,
    ): Boolean {
        val changed = changedSlotIds.filterNotNull().toSet()
        return before.slots.all { (id, old) ->
            id in changed || after.slots[id] == old
        }
    }
}
