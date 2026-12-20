package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text

/**
 * WP-02B read-only telemetry HUD for the remote stream surface.
 *
 * The component is Always-Dark: it consumes the frozen WP-01 always-dark telemetry background and
 * the Spatial Dark palette regardless of the surrounding global theme. It deliberately attaches
 * only layout, clip, background and border modifiers. No input or accessibility modifier is added
 * to the overlay so hit testing continues to the remote canvas underneath; see
 * [SpatialHudPassThroughRouter] for the deterministic JVM model-level contract used to verify
 * synthetic touch, scroll and key pass-through (real Compose hit testing is not verified here and
 * remains a WP-04/WP-05 host integration item).
 *
 * Semantics boundary (m2): the frozen WP-01 token contract marks
 * [SpatialHudContractV2.exposesSemanticsNode] as false, and the tests assert that token/model
 * value only. This file never attaches a Compose semantics modifier, but the actual Compose
 * semantics tree emitted by the rendered PICO Text nodes is unverified here and must be measured
 * during WP-04/WP-05 host integration.
 *
 * Host placement contract: bottom-end corner, 18dp inset, 232dp target width, 14dp radius.
 */
object SpatialTelemetryHudSpec {
    val contract: SpatialHudContractV2 = SpatialDesignTokensV2.hud
    val fields: List<SpatialTelemetryFieldV2> = contract.telemetryFields
    val labels: List<String> = fields.map { it.name }

    const val WIDTH_DP: Int = 232
    const val EDGE_INSET_DP: Int = 18
    const val PADDING_HORIZONTAL_DP: Int = 12
    const val PADDING_VERTICAL_DP: Int = 10
    const val ROW_GAP_DP: Int = 3
    const val COMPOSE_SEMANTICS_TREE_VERIFIED: Boolean = false
    val CORNER_RADIUS_DP: Int = contract.cornerRadiusDp

    val typography: SpatialTextStyleTokenV2 = SpatialDesignTokensV2.typographyAndroidPico.telemetryMono

    /**
     * Expanded static deny list for pointer-consuming gesture/input modifiers. The frozen WP-01
     * contract only names four modifiers, so this component list keeps the full family explicit;
     * tests match every entry with identifier boundaries so `clickable` cannot hide
     * `combinedClickable`.
     */
    val FORBIDDEN_POINTER_MODIFIERS: List<String> = listOf(
        "clickable",
        "combinedClickable",
        "longClickable",
        "draggable",
        "draggable2D",
        "scrollable",
        "pointerInput",
        "pointerInteropFilter",
        "toggleable",
        "triStateToggleable",
        "selectable",
        "transformable",
        "swipeable",
        "anchoredDraggable",
        "nestedScroll",
        "detectTapGestures",
        "detectDragGestures",
        "detectHorizontalDragGestures",
        "detectVerticalDragGestures",
    )

    /** Full HUD modifier deny list: all pointer-consuming modifiers plus focus and semantics. */
    val FORBIDDEN_MODIFIERS: List<String> =
        (FORBIDDEN_POINTER_MODIFIERS + listOf("focusable", "semantics")).distinct()

    /**
     * Always-Dark palette. [theme] is intentionally accepted only so callers can pass their
     * current global theme without branching; the returned tokens are identical for both themes.
     */
    fun resolvePalette(theme: SpatialDesignThemeV2): SpatialTelemetryHudPalette {
        val dark = SpatialDesignTokensV2.dark.colors
        return SpatialTelemetryHudPalette(
            background = SpatialAlwaysDarkTokensV2.TELEMETRY_BG,
            border = dark.border,
            label = dark.muted,
            value = dark.fg,
        )
    }

    internal fun textStyle(): TextStyle {
        val token = typography
        return TextStyle(
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = "tnum",
            fontSize = token.fontSizeSp.sp,
            fontWeight = token.weight.asTelemetryFontWeight(),
            lineHeight = (token.fontSizeSp * token.lineHeightMultiplier).sp,
            letterSpacing = token.letterSpacingEm.em,
        )
    }
}

data class SpatialTelemetryHudPalette(
    val background: SpatialColorTokenV2,
    val border: SpatialColorTokenV2,
    val label: SpatialColorTokenV2,
    val value: SpatialColorTokenV2,
)

/**
 * Value snapshot for the nine frozen telemetry fields. Missing metrics stay as the neutral
 * placeholder instead of inventing a numeric zero.
 */
data class SpatialTelemetrySnapshot(
    val path: String = "--",
    val delivery: String = "--",
    val codec: String = "--",
    val rtt: String = "--",
    val fps: String = "--",
    val bitrate: String = "--",
    val decode: String = "--",
    val loss: String = "--",
    val fec: String = "--",
) {
    fun valueFor(field: SpatialTelemetryFieldV2): String = when (field) {
        SpatialTelemetryFieldV2.PATH -> path
        SpatialTelemetryFieldV2.DELIVERY -> delivery
        SpatialTelemetryFieldV2.CODEC -> codec
        SpatialTelemetryFieldV2.RTT -> rtt
        SpatialTelemetryFieldV2.FPS -> fps
        SpatialTelemetryFieldV2.BITRATE -> bitrate
        SpatialTelemetryFieldV2.DECODE -> decode
        SpatialTelemetryFieldV2.LOSS -> loss
        SpatialTelemetryFieldV2.FEC -> fec
    }

    fun rows(): List<Pair<SpatialTelemetryFieldV2, String>> =
        SpatialTelemetryHudSpec.fields.map { field -> field to valueFor(field) }
}

@Composable
fun SpatialTelemetryHud(
    snapshot: SpatialTelemetrySnapshot,
    modifier: Modifier = Modifier,
    theme: SpatialDesignThemeV2 = SpatialDesignTokensV2.defaultTheme,
) {
    val palette = SpatialTelemetryHudSpec.resolvePalette(theme)
    val shape = RoundedCornerShape(SpatialTelemetryHudSpec.CORNER_RADIUS_DP.dp)
    val textStyle = SpatialTelemetryHudSpec.textStyle()
    Column(
        modifier = modifier
            .width(SpatialTelemetryHudSpec.WIDTH_DP.dp)
            .clip(shape)
            .background(palette.background.rgba.toComposeColor())
            .border(1.dp, palette.border.rgba.toComposeColor(), shape)
            .padding(
                horizontal = SpatialTelemetryHudSpec.PADDING_HORIZONTAL_DP.dp,
                vertical = SpatialTelemetryHudSpec.PADDING_VERTICAL_DP.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(SpatialTelemetryHudSpec.ROW_GAP_DP.dp),
    ) {
        SpatialTelemetryHudSpec.fields.forEach { field ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = field.name,
                    color = palette.label.rgba.toComposeColor(),
                    style = textStyle,
                    maxLines = 1,
                )
                Text(
                    text = snapshot.valueFor(field),
                    color = palette.value.rgba.toComposeColor(),
                    style = textStyle,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Convenience overlay wrapper that anchors [SpatialTelemetryHud] to the bottom-end corner with the
 * frozen 18dp inset. It still attaches no input handlers, so touches, scrolls and keys fall
 * through to the remote canvas.
 */
@Composable
fun SpatialTelemetryHudOverlay(
    snapshot: SpatialTelemetrySnapshot,
    modifier: Modifier = Modifier,
    theme: SpatialDesignThemeV2 = SpatialDesignTokensV2.defaultTheme,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomEnd,
    ) {
        SpatialTelemetryHud(
            snapshot = snapshot,
            modifier = Modifier.padding(SpatialTelemetryHudSpec.EDGE_INSET_DP.dp),
            theme = theme,
        )
    }
}

data class SpatialHudBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    init {
        require(width >= 0f && height >= 0f) { "HUD bounds must be non-negative" }
    }

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= left + width && y >= top && y <= top + height
}

sealed interface SpatialHudSyntheticEvent {
    val kind: String

    fun hits(bounds: SpatialHudBounds): Boolean

    data class Touch(
        val x: Float,
        val y: Float,
        val action: String = "tap",
    ) : SpatialHudSyntheticEvent {
        override val kind: String get() = "touch"

        override fun hits(bounds: SpatialHudBounds): Boolean = bounds.contains(x, y)
    }

    data class Scroll(
        val x: Float,
        val y: Float,
        val deltaY: Float,
    ) : SpatialHudSyntheticEvent {
        override val kind: String get() = "scroll"

        override fun hits(bounds: SpatialHudBounds): Boolean = bounds.contains(x, y)
    }

    data class Key(
        val keyName: String,
    ) : SpatialHudSyntheticEvent {
        override val kind: String get() = "key"

        override fun hits(bounds: SpatialHudBounds): Boolean = true
    }
}

data class SpatialHudLayer(
    val id: String,
    val bounds: SpatialHudBounds? = null,
    val acceptsInput: Boolean,
)

data class SpatialHudDispatchResult(
    val eventKind: String,
    val targetLayerId: String?,
    val visitedLayerIds: List<String>,
    val interceptedByHud: Boolean,
)

/**
 * Deterministic model-level contract for the HUD overlay hit-testing policy. The HUD layer is
 * inserted above the remote canvas with `acceptsInput` taken from the frozen WP-01 contract
 * (always false), so every synthetic event that lands inside the HUD bounds is visited but skipped
 * and then delivered to the underlying canvas layer.
 *
 * This is a pure JVM model contract test: it does NOT exercise real Compose hit testing. Real
 * Compose pointer hit isolation remains unverified until WP-04/WP-05 host integration.
 */
class SpatialHudPassThroughRouter(
    private val layersTopDown: List<SpatialHudLayer>,
) {
    init {
        require(layersTopDown.isNotEmpty()) { "At least one layer is required" }
    }

    fun dispatch(event: SpatialHudSyntheticEvent): SpatialHudDispatchResult {
        val visited = mutableListOf<String>()
        for (layer in layersTopDown) {
            val bounds = layer.bounds
            if (bounds != null && !event.hits(bounds)) continue
            visited += layer.id
            if (layer.acceptsInput) {
                return SpatialHudDispatchResult(
                    eventKind = event.kind,
                    targetLayerId = layer.id,
                    visitedLayerIds = visited.toList(),
                    interceptedByHud = layer.id == HUD_LAYER_ID,
                )
            }
        }
        return SpatialHudDispatchResult(
            eventKind = event.kind,
            targetLayerId = null,
            visitedLayerIds = visited.toList(),
            interceptedByHud = false,
        )
    }

    companion object {
        const val HUD_LAYER_ID: String = "spatial-telemetry-hud"
        const val UNDERLYING_LAYER_ID: String = "underlying-remote-canvas"

        fun forHudOverlay(
            canvasBounds: SpatialHudBounds,
            hudBounds: SpatialHudBounds,
        ): SpatialHudPassThroughRouter {
            val contract = SpatialTelemetryHudSpec.contract
            val hudLayer = SpatialHudLayer(
                id = HUD_LAYER_ID,
                bounds = hudBounds,
                acceptsInput = contract.capturesPointerInput,
            )
            require(!hudLayer.acceptsInput) { "HUD layer must not accept input" }
            return SpatialHudPassThroughRouter(
                layersTopDown = listOf(
                    hudLayer,
                    SpatialHudLayer(
                        id = UNDERLYING_LAYER_ID,
                        bounds = canvasBounds,
                        acceptsInput = true,
                    ),
                ),
            )
        }
    }
}

private fun SpatialFontWeightV2.asTelemetryFontWeight(): FontWeight = when (this) {
    SpatialFontWeightV2.REGULAR -> FontWeight.Normal
    SpatialFontWeightV2.MEDIUM -> FontWeight.Medium
    SpatialFontWeightV2.SEMIBOLD -> FontWeight.SemiBold
}
