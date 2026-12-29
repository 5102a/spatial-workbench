package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import kotlin.math.roundToInt

/**
 * WP-02B Host Safety Orb component.
 *
 * This file delivers the component-level visual, state-machine and input-origin contract only.
 * The host overlay/window API, top-most window attachment, local physical input routing and
 * emergency shortcut interception belong to WP-05 and are intentionally not invented here.
 *
 * Frozen WP-01 invariants consumed here: 46pt size, always-dark background, emerald outline
 * recipe, 8dp edge snap margin, drag recall, local-first emergency button, and immediate
 * disconnect with full keyboard/mouse/capture release.
 *
 * Offline reduction contract only: remote-origin events and forged emergency cancels are inert,
 * every trusted release path emits the same complete cleanup intent, and no event can clear the
 * local emergency latch. Real host-window isolation evidence still belongs to WP-05.
 */
enum class SpatialSafetyOrbEdge {
    LEFT,
    RIGHT,
}

enum class SpatialSafetyOrbDock {
    DOCKED,
    HALF_HIDDEN,
}

enum class SpatialSafetyOrbInputOrigin {
    LOCAL_PHYSICAL,
    REMOTE,

    /** Local host authority signal (focus loss, stream break); never remote input. */
    HOST_SIGNAL,
}

sealed interface SpatialSafetyOrbEvent {
    val origin: SpatialSafetyOrbInputOrigin

    data class DragStart(override val origin: SpatialSafetyOrbInputOrigin) : SpatialSafetyOrbEvent
    data class DragDelta(
        val dxDp: Float,
        val dyDp: Float,
        override val origin: SpatialSafetyOrbInputOrigin,
    ) : SpatialSafetyOrbEvent
    data class DragEnd(
        val viewportWidthDp: Float,
        override val origin: SpatialSafetyOrbInputOrigin,
    ) : SpatialSafetyOrbEvent
    data class DragCancel(override val origin: SpatialSafetyOrbInputOrigin) : SpatialSafetyOrbEvent
    data class EmergencyTap(override val origin: SpatialSafetyOrbInputOrigin) : SpatialSafetyOrbEvent

    /**
     * Attempt to clear the local emergency latch. Never honoured from any origin: reconnect
     * authority belongs to the WP-05 host, not to an event any source can inject.
     */
    data class EmergencyCancel(
        override val origin: SpatialSafetyOrbInputOrigin,
    ) : SpatialSafetyOrbEvent

    data class HideToEdge(override val origin: SpatialSafetyOrbInputOrigin) : SpatialSafetyOrbEvent
    data class Recall(override val origin: SpatialSafetyOrbInputOrigin) : SpatialSafetyOrbEvent

    /** Host focus loss: every held key, the input capture and the control lock must be released. */
    data class FocusLost(override val origin: SpatialSafetyOrbInputOrigin) : SpatialSafetyOrbEvent

    /** Host stream break: release everything and latch the disconnected state. */
    data class StreamDisconnected(
        override val origin: SpatialSafetyOrbInputOrigin,
    ) : SpatialSafetyOrbEvent
}

data class SpatialSafetyOrbUiState(
    val edge: SpatialSafetyOrbEdge = SpatialSafetyOrbEdge.RIGHT,
    val dock: SpatialSafetyOrbDock = SpatialSafetyOrbDock.DOCKED,
    val dragging: Boolean = false,
    val dragOffsetXDp: Float = 0f,
    val dragOffsetYDp: Float = 0f,
    val disconnected: Boolean = false,
)

data class SpatialSafetyOrbReleaseReceipt(
    val disconnected: Boolean,
    val releasedKeyboard: Boolean,
    val releasedMouse: Boolean,
    val releasedCapture: Boolean,
    val clearedInputLock: Boolean,
)

data class SpatialSafetyOrbTransition(
    val state: SpatialSafetyOrbUiState,
    val release: SpatialSafetyOrbReleaseReceipt? = null,
)

data class SpatialSafetyOrbInputPolicy(
    val clickable: Boolean,
    val draggable: Boolean,
    val enabled: Boolean,
    val reason: String,
)

data class SpatialSafetyOrbPalette(
    val background: SpatialColorTokenV2,
    val outline: SpatialColorTokenV2,
    val outlineAlpha: Float,
    val outlineRecipe: String,
    val foreground: SpatialColorTokenV2,
)

object HostSafetyOrbSpec {
    val contract: SpatialHostSafetyOrbContractV2 = SpatialDesignTokensV2.safetyOrb

    /**
     * WP-01 freezes the Orb size as 46pt ([SpatialHostSafetyOrbContractV2.sizePt]). This Compose
     * layer maps the frozen design value 1:1 to dp (46pt -> 46.dp) at PICO reference density;
     * if WP-05 host integration exposes a different pt-to-dp factor, the host adapter must
     * convert before rendering. The component model and tests keep the frozen 46 value.
     */
    const val PT_TO_DP_SCALE: Float = 1f
    val sizeDp: Int get() = (contract.sizePt * PT_TO_DP_SCALE).toInt()
    val edgeMarginDp: Int get() = contract.edgeSnapMarginDp

    const val HALF_HIDDEN_VISIBLE_DP: Int = 18
    const val OUTLINE_ALPHA: Float = 0.6f
    const val OUTLINE_WIDTH_DP: Float = 1.5f
    const val REMOTE_DISABLED_ALPHA: Float = 0.45f
    const val GLYPH: String = "!"
    const val EMERGENCY_LABEL: String = "Emergency disconnect and release input"

    /** Emerald outline recipe uses the WP-01 dark success token at 60% alpha. */
    val outlineColor: SpatialColorTokenV2 get() = SpatialDesignTokensV2.dark.colors.success

    fun palette(): SpatialSafetyOrbPalette = SpatialSafetyOrbPalette(
        background = contract.background,
        outline = outlineColor,
        outlineAlpha = OUTLINE_ALPHA,
        outlineRecipe = contract.outlineRecipe,
        foreground = SpatialDesignTokensV2.dark.colors.fg,
    )

    fun inputPolicyFor(origin: SpatialSafetyOrbInputOrigin): SpatialSafetyOrbInputPolicy = when (origin) {
        SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL -> SpatialSafetyOrbInputPolicy(
            clickable = true,
            draggable = true,
            enabled = true,
            reason = "local_physical",
        )
        SpatialSafetyOrbInputOrigin.REMOTE -> SpatialSafetyOrbInputPolicy(
            clickable = false,
            draggable = false,
            enabled = false,
            reason = "remote_forbidden",
        )
        SpatialSafetyOrbInputOrigin.HOST_SIGNAL -> SpatialSafetyOrbInputPolicy(
            clickable = false,
            draggable = false,
            enabled = false,
            reason = "host_signal_not_input",
        )
    }

    /**
     * Single construction site of the cleanup intent, so no release path can omit a resource:
     * keyboard, mouse, input capture and the control lock are always released together.
     */
    fun cleanupReceipt(disconnected: Boolean): SpatialSafetyOrbReleaseReceipt =
        SpatialSafetyOrbReleaseReceipt(
            disconnected = disconnected,
            releasedKeyboard = true,
            releasedMouse = true,
            releasedCapture = true,
            clearedInputLock = true,
        )

    /**
     * Horizontal offset in dp relative to the anchored viewport edge. Positive values move right.
     * Docked keeps the frozen 8dp margin; half-hidden leaves exactly 18dp visible; dragging adds
     * the current drag delta on top of the docked margin.
     */
    fun horizontalOffsetDp(state: SpatialSafetyOrbUiState): Int {
        val dockedOffset = when (state.edge) {
            SpatialSafetyOrbEdge.LEFT -> edgeMarginDp
            SpatialSafetyOrbEdge.RIGHT -> -edgeMarginDp
        }
        if (state.dragging) return dockedOffset + state.dragOffsetXDp.roundToInt()
        return when (state.dock) {
            SpatialSafetyOrbDock.DOCKED -> dockedOffset
            SpatialSafetyOrbDock.HALF_HIDDEN -> {
                val hiddenOffset = sizeDp - HALF_HIDDEN_VISIBLE_DP
                when (state.edge) {
                    SpatialSafetyOrbEdge.LEFT -> -hiddenOffset
                    SpatialSafetyOrbEdge.RIGHT -> hiddenOffset
                }
            }
        }
    }

    /**
     * Single authority gate. Untrusted origins never change state and never emit a release intent:
     * remote drag, click, hide/recall, forged emergency cancel and forged fault signals are inert.
     * Once the local emergency latch is set the Orb is frozen; only release-signalling events run,
     * and they re-assert the full cleanup intent, so repeats and out-of-order traffic are idempotent.
     */
    fun reduce(
        state: SpatialSafetyOrbUiState,
        event: SpatialSafetyOrbEvent,
    ): SpatialSafetyOrbTransition {
        if (!event.isTrusted()) return SpatialSafetyOrbTransition(state)
        if (state.disconnected && !event.isReleaseSignal()) return SpatialSafetyOrbTransition(state)
        return when (event) {
            is SpatialSafetyOrbEvent.DragStart -> {
                if (!contract.supportsDragRecall) {
                    SpatialSafetyOrbTransition(state)
                } else {
                    SpatialSafetyOrbTransition(
                        state.copy(
                            dock = SpatialSafetyOrbDock.DOCKED,
                            dragging = true,
                            dragOffsetXDp = 0f,
                            dragOffsetYDp = 0f,
                        ),
                    )
                }
            }
            is SpatialSafetyOrbEvent.DragDelta -> {
                if (!state.dragging) {
                    SpatialSafetyOrbTransition(state)
                } else {
                    SpatialSafetyOrbTransition(
                        state.copy(
                            dragOffsetXDp = state.dragOffsetXDp + event.dxDp,
                            dragOffsetYDp = state.dragOffsetYDp + event.dyDp,
                        ),
                    )
                }
            }
            is SpatialSafetyOrbEvent.DragEnd -> {
                if (!state.dragging) {
                    SpatialSafetyOrbTransition(state)
                } else if (event.viewportWidthDp <= 0f) {
                    SpatialSafetyOrbTransition(
                        state.copy(
                            dock = SpatialSafetyOrbDock.DOCKED,
                            dragging = false,
                            dragOffsetXDp = 0f,
                            dragOffsetYDp = 0f,
                        ),
                    )
                } else {
                    val baseX = when (state.edge) {
                        SpatialSafetyOrbEdge.LEFT -> edgeMarginDp.toFloat()
                        SpatialSafetyOrbEdge.RIGHT -> event.viewportWidthDp - edgeMarginDp - sizeDp
                    }
                    val centerX = baseX + sizeDp / 2f + state.dragOffsetXDp
                    val edge = if (centerX < event.viewportWidthDp / 2f) {
                        SpatialSafetyOrbEdge.LEFT
                    } else {
                        SpatialSafetyOrbEdge.RIGHT
                    }
                    SpatialSafetyOrbTransition(
                        state.copy(
                            edge = edge,
                            dock = SpatialSafetyOrbDock.DOCKED,
                            dragging = false,
                            dragOffsetXDp = 0f,
                            dragOffsetYDp = 0f,
                        ),
                    )
                }
            }
            is SpatialSafetyOrbEvent.DragCancel -> {
                if (!state.dragging) {
                    SpatialSafetyOrbTransition(state)
                } else {
                    SpatialSafetyOrbTransition(
                        state.copy(
                            dock = SpatialSafetyOrbDock.DOCKED,
                            dragging = false,
                            dragOffsetXDp = 0f,
                            dragOffsetYDp = 0f,
                        ),
                    )
                }
            }
            is SpatialSafetyOrbEvent.EmergencyTap -> handleEmergencyTap(state, event.origin)
            is SpatialSafetyOrbEvent.EmergencyCancel -> SpatialSafetyOrbTransition(state)
            is SpatialSafetyOrbEvent.FocusLost -> release(state, disconnect = false)
            is SpatialSafetyOrbEvent.StreamDisconnected -> release(state, disconnect = true)
            is SpatialSafetyOrbEvent.HideToEdge -> {
                if (!contract.supportsDragRecall) {
                    SpatialSafetyOrbTransition(state)
                } else {
                    SpatialSafetyOrbTransition(
                        state.copy(
                            dock = SpatialSafetyOrbDock.HALF_HIDDEN,
                            dragging = false,
                            dragOffsetXDp = 0f,
                            dragOffsetYDp = 0f,
                        ),
                    )
                }
            }
            is SpatialSafetyOrbEvent.Recall -> SpatialSafetyOrbTransition(
                state.copy(
                    dock = SpatialSafetyOrbDock.DOCKED,
                    dragging = false,
                    dragOffsetXDp = 0f,
                    dragOffsetYDp = 0f,
                ),
            )
        }
    }

    fun handleEmergencyTap(
        state: SpatialSafetyOrbUiState,
        origin: SpatialSafetyOrbInputOrigin,
    ): SpatialSafetyOrbTransition {
        val allowed = origin == SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL &&
            contract.localFirstHitTarget &&
            contract.emergencyButtonAlwaysLocal &&
            contract.emergencyClickDisconnectsImmediately &&
            contract.emergencyClickReleasesAllInputAndCapture
        if (!allowed) return SpatialSafetyOrbTransition(state, release = null)
        return release(state, disconnect = true)
    }

    /** Drag, tap, hide and recall need local physical input; host signals need a non-remote origin. */
    private fun SpatialSafetyOrbEvent.isTrusted(): Boolean = when (this) {
        is SpatialSafetyOrbEvent.DragStart,
        is SpatialSafetyOrbEvent.DragDelta,
        is SpatialSafetyOrbEvent.DragEnd,
        is SpatialSafetyOrbEvent.DragCancel,
        is SpatialSafetyOrbEvent.EmergencyTap,
        is SpatialSafetyOrbEvent.HideToEdge,
        is SpatialSafetyOrbEvent.Recall,
        -> origin == SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL
        is SpatialSafetyOrbEvent.FocusLost,
        is SpatialSafetyOrbEvent.StreamDisconnected,
        -> origin != SpatialSafetyOrbInputOrigin.REMOTE
        is SpatialSafetyOrbEvent.EmergencyCancel -> false
    }

    private fun SpatialSafetyOrbEvent.isReleaseSignal(): Boolean = when (this) {
        is SpatialSafetyOrbEvent.EmergencyTap,
        is SpatialSafetyOrbEvent.FocusLost,
        is SpatialSafetyOrbEvent.StreamDisconnected,
        -> true
        is SpatialSafetyOrbEvent.DragStart,
        is SpatialSafetyOrbEvent.DragDelta,
        is SpatialSafetyOrbEvent.DragEnd,
        is SpatialSafetyOrbEvent.DragCancel,
        is SpatialSafetyOrbEvent.EmergencyCancel,
        is SpatialSafetyOrbEvent.HideToEdge,
        is SpatialSafetyOrbEvent.Recall,
        -> false
    }

    private fun release(
        state: SpatialSafetyOrbUiState,
        disconnect: Boolean,
    ): SpatialSafetyOrbTransition {
        val disconnected = state.disconnected || disconnect
        return SpatialSafetyOrbTransition(
            state = state.copy(
                disconnected = disconnected,
                dragging = false,
                dragOffsetXDp = 0f,
                dragOffsetYDp = 0f,
            ),
            release = cleanupReceipt(disconnected),
        )
    }

    internal fun labelStyle(): TextStyle {
        val token = SpatialDesignTokensV2.typographyAndroidPico.cardTitle
        return TextStyle(
            fontSize = token.fontSizeSp.sp,
            fontWeight = token.weight.asOrbFontWeight(),
            lineHeight = (token.fontSizeSp * token.lineHeightMultiplier).sp,
        )
    }
}

/**
 * Host-window-facing Orb composable. Remote-origin calls receive a non-interactive policy and no
 * click/drag modifier; only local physical input can trigger the emergency disconnect callback.
 * The host overlay controller (WP-05) supplies the real viewport width and state ownership.
 */
@Composable
fun HostSafetyOrb(
    state: SpatialSafetyOrbUiState,
    modifier: Modifier = Modifier,
    inputOrigin: SpatialSafetyOrbInputOrigin = SpatialSafetyOrbInputOrigin.LOCAL_PHYSICAL,
    viewportWidthDp: Float = 0f,
    onEvent: (SpatialSafetyOrbEvent) -> Unit = {},
    onRelease: (SpatialSafetyOrbReleaseReceipt) -> Unit = {},
) {
    val policy = HostSafetyOrbSpec.inputPolicyFor(inputOrigin)
    val palette = HostSafetyOrbSpec.palette()
    val shape = CircleShape

    val tapModifier = if (policy.clickable) {
        Modifier
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = HostSafetyOrbSpec.EMERGENCY_LABEL
            }
            .clickable(enabled = policy.enabled, role = Role.Button) {
                val transition = HostSafetyOrbSpec.reduce(
                    state,
                    SpatialSafetyOrbEvent.EmergencyTap(inputOrigin),
                )
                transition.release?.let(onRelease)
                onEvent(SpatialSafetyOrbEvent.EmergencyTap(inputOrigin))
            }
    } else {
        Modifier
    }

    val dragModifier = if (policy.draggable) {
        Modifier.pointerInput(inputOrigin, viewportWidthDp) {
            detectDragGestures(
                onDragStart = { onEvent(SpatialSafetyOrbEvent.DragStart(inputOrigin)) },
                onDragEnd = {
                    if (viewportWidthDp > 0f) {
                        onEvent(SpatialSafetyOrbEvent.DragEnd(viewportWidthDp, inputOrigin))
                    } else {
                        onEvent(SpatialSafetyOrbEvent.DragCancel(inputOrigin))
                    }
                },
                onDragCancel = { onEvent(SpatialSafetyOrbEvent.DragCancel(inputOrigin)) },
                onDrag = { change, dragAmount ->
                    change.consume()
                    onEvent(
                        SpatialSafetyOrbEvent.DragDelta(
                            dxDp = dragAmount.x / density,
                            dyDp = dragAmount.y / density,
                            origin = inputOrigin,
                        ),
                    )
                },
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(HostSafetyOrbSpec.sizeDp.dp)
            .offset(
                x = HostSafetyOrbSpec.horizontalOffsetDp(state).dp,
                y = state.dragOffsetYDp.dp,
            )
            .alpha(if (policy.enabled) 1f else HostSafetyOrbSpec.REMOTE_DISABLED_ALPHA)
            .clip(shape)
            .background(palette.background.rgba.toComposeColor())
            .border(
                width = HostSafetyOrbSpec.OUTLINE_WIDTH_DP.dp,
                color = palette.outline.rgba.toComposeColor(alphaScale = palette.outlineAlpha),
                shape = shape,
            )
            .then(tapModifier)
            .then(dragModifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = HostSafetyOrbSpec.GLYPH,
            color = palette.foreground.rgba.toComposeColor(),
            style = HostSafetyOrbSpec.labelStyle(),
            maxLines = 1,
        )
    }
}

private fun SpatialFontWeightV2.asOrbFontWeight(): FontWeight = when (this) {
    SpatialFontWeightV2.REGULAR -> FontWeight.Normal
    SpatialFontWeightV2.MEDIUM -> FontWeight.Medium
    SpatialFontWeightV2.SEMIBOLD -> FontWeight.SemiBold
}
