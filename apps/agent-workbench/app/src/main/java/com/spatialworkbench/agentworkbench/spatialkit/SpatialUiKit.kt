package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.LinearEasing as SpatialHoverLinearEasing
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween as spatialHoverTween
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.foundation.tooltip
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.pico.spatial.ui.platform.Material

fun SpatialColorRgba.toComposeColor(alphaScale: Float = 1f): Color =
    Color(red = r, green = g, blue = b, alpha = (a * alphaScale).coerceIn(0f, 1f))

fun SpatialColorTokenV2.toComposeColor(alphaScale: Float = 1f): Color =
    Color(
        red = red / 255f,
        green = green / 255f,
        blue = blue / 255f,
        alpha = (alpha * alphaScale).coerceIn(0f, 1f),
    )

internal fun mixColors(
    base: Color,
    accent: Color,
    accentFraction: Float,
    alpha: Float = base.alpha,
): Color {
    val fraction = accentFraction.coerceIn(0f, 1f)
    return Color(
        red = base.red * (1f - fraction) + accent.red * fraction,
        green = base.green * (1f - fraction) + accent.green * fraction,
        blue = base.blue * (1f - fraction) + accent.blue * fraction,
        alpha = alpha.coerceIn(0f, 1f),
    )
}

private fun SpatialColorTokensV2.transparent(): Color = surface.toComposeColor(alphaScale = 0f)

val LocalSpatialThemeTokens = compositionLocalOf {
    SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ALPINE_GLASS)
}

val LocalSpatialV2Tokens = compositionLocalOf { SpatialDesignTokensV2.defaultTokens }

val LocalEyeGazeCursorEnabled = compositionLocalOf { true }

/**
 * Launches PICO OS 6's native System Environment picker (`com.picoxr.systemenv`) so the user
 * can choose ultra-sharp OS-native 360° virtual environments without bloating the app APK.
 */
fun openPicoSystemEnvironmentPicker(context: android.content.Context): Boolean {
    val actions = listOf(
        android.content.Intent("pvr.intent.action.SYSTEM_ENV_SCENE"),
        context.packageManager.getLaunchIntentForPackage("com.picoxr.systemenv"),
    )
    for (intent in actions) {
        if (intent == null) continue
        val launched = runCatching {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
        if (launched) return true
    }
    return false
}

/**
 * Launches PICO OS 6's native Interaction Mode switcher dialog (`com.picovr.settings.action.INTERACTION`)
 * so the user can directly switch the OS compositor's real 3D spatial input between Eye+Pinch
 * and physical Hand-Ray Laser (or Controller).
 */
fun openPicoInteractionModeDialog(context: android.content.Context): Boolean {
    val actions = listOf(
        android.content.Intent("com.picovr.settings.action.INTERACTION"),
        android.content.Intent("pui.settings.action.CONTROLLER_SETTINGS"),
        android.content.Intent("pui.settings.action.SETTINGS"),
    )
    for (intent in actions) {
        val launched = runCatching {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
        if (launched) return true
    }
    return false
}

/**
 * V2 token facade consumed by the primitives in this file. Values come from
 * [SpatialDesignTokensV2] using the PICO optical target (12.5sp minimum readable font size).
 */
object SpatialPrimitiveTokens {
    val opticalTarget: SpatialOpticalTargetV2 = SpatialOpticalTargetV2.ANDROID_PICO

    fun control(size: SpatialControlSizeV2): SpatialControlTokensV2 =
        SpatialDesignTokensV2.controlsAndroidPico.first { it.size == size }

    fun controlFor(compact: Boolean): SpatialControlTokensV2 =
        control(if (compact) SpatialControlSizeV2.SM else SpatialControlSizeV2.MD)

    fun typography(role: SpatialTypographyRoleV2): SpatialTextStyleTokenV2 =
        SpatialDesignTokensV2.typographyFor(opticalTarget).forRole(role)

    fun textStyle(
        token: SpatialTextStyleTokenV2,
        fontFamily: FontFamily = FontFamily.Default,
    ): TextStyle {
        val weight = when (token.weight) {
            SpatialFontWeightV2.REGULAR -> FontWeight.Normal
            SpatialFontWeightV2.MEDIUM -> FontWeight.Medium
            SpatialFontWeightV2.SEMIBOLD -> FontWeight.SemiBold
        }
        return TextStyle(
            fontFamily = if (token.usesMonospace) FontFamily.Monospace else fontFamily,
            fontSize = token.fontSizeSp.sp,
            lineHeight = (token.fontSizeSp * token.lineHeightMultiplier).sp,
            fontWeight = weight,
            letterSpacing = (token.fontSizeSp * token.letterSpacingEm).sp,
            fontFeatureSettings = if (token.tabularNums) "tnum" else null,
        )
    }

    fun controlTextStyle(control: SpatialControlTokensV2): TextStyle {
        val base = typography(SpatialTypographyRoleV2.CONTROL)
        return textStyle(base.copy(fontSizeSp = control.fontSizeSp))
    }

    /**
     * v2-token panel (chrome shell) recipe. WP-02A replaced the raw `22.dp` default and the legacy
     * v1 `compactDensity` gate with this recipe: [SpatialDensityV2] is the only density input and
     * every value comes from [SpatialDesignTokensV2].
     */
    fun panelRecipe(density: SpatialDensityV2): SpatialPanelRecipeV2 {
        val spacing = SpatialDesignTokensV2.spacing
        val radii = SpatialDesignTokensV2.radii
        return when (density) {
            SpatialDensityV2.REGULAR -> SpatialPanelRecipeV2(
                paddingXDp = spacing.cardPadLgDp,
                paddingYDp = spacing.cardPadSmDp,
                contentSpacingDp = spacing.cardPadSmDp,
                cornerRadiusDp = radii.cardLgDp,
            )

            SpatialDensityV2.COMPACT -> SpatialPanelRecipeV2(
                paddingXDp = spacing.cardPadSmDp,
                paddingYDp = spacing.bentoGridGapMobileDp,
                contentSpacingDp = spacing.bentoGridGapMobileDp,
                cornerRadiusDp = radii.cardLgDp,
            )
        }
    }

    /** v2-token card (bento card) recipe; replaces the raw `16.dp` default and the v1 gate. */
    fun cardRecipe(density: SpatialDensityV2): SpatialCardRecipeV2 {
        val spacing = SpatialDesignTokensV2.spacing
        val radii = SpatialDesignTokensV2.radii
        return when (density) {
            SpatialDensityV2.REGULAR -> SpatialCardRecipeV2(
                contentPaddingDp = spacing.cardPadSmDp,
                contentSpacingDp = spacing.siblingControlsDp,
                cornerRadiusDp = radii.cardMdDp,
            )

            SpatialDensityV2.COMPACT -> SpatialCardRecipeV2(
                contentPaddingDp = spacing.cardPadSmDp,
                contentSpacingDp = spacing.inlineIconTextDp,
                cornerRadiusDp = radii.cardMdDp,
            )
        }
    }
}

/**
 * Explicit v2 density input for the panel/card recipes.
 *
 * v2 ships no density token, so WP-02A stops reading the legacy v1 `compactDensity` and
 * `useAccentTopBar` flags and takes an explicit parameter instead. Page-level density and
 * accent-bar decisions belong to WP-03.
 */
enum class SpatialDensityV2 { REGULAR, COMPACT }

/** v2-token panel recipe: chrome shell padding, content gap and corner radius. */
data class SpatialPanelRecipeV2(
    val paddingXDp: Int,
    val paddingYDp: Int,
    val contentSpacingDp: Int,
    val cornerRadiusDp: Int,
)

/** v2-token card recipe: content padding, content gap and corner radius. */
data class SpatialCardRecipeV2(
    val contentPaddingDp: Int,
    val contentSpacingDp: Int,
    val cornerRadiusDp: Int,
)

/**
 * WP-00 decision 1: the six legacy themes are migration-period compatibility aliases of the v2 dual
 * mode, not six independent palettes.
 *
 * This table is the single app-side statement of that mapping and must stay equal to
 * [SpatialDesignSystemRegistry.resolveV2Theme] (asserted by `SpatialUiKitTokenTest`). Rendering six
 * alias tiles is a temporary presentation: whether the selector keeps six tiles or becomes a
 * dual-mode control is WP-03's decision.
 */
object SpatialThemeAliasesV2 {
    val LEGACY_TO_V2: Map<SpatialUiThemeId, SpatialDesignThemeV2> = mapOf(
        SpatialUiThemeId.ALPINE_GLASS to SpatialDesignThemeV2.SPATIAL_DARK,
        SpatialUiThemeId.MIDNIGHT_COCKPIT to SpatialDesignThemeV2.SPATIAL_DARK,
        SpatialUiThemeId.CYBER_HUD to SpatialDesignThemeV2.SPATIAL_DARK,
        SpatialUiThemeId.MR_ADAPTIVE to SpatialDesignThemeV2.SPATIAL_DARK,
        SpatialUiThemeId.WARM_ATELIER to SpatialDesignThemeV2.PORCELAIN_LIGHT,
        SpatialUiThemeId.ZEN_PAPER to SpatialDesignThemeV2.PORCELAIN_LIGHT,
    )

    val dualModes: List<SpatialDesignThemeV2> = listOf(
        SpatialDesignThemeV2.SPATIAL_DARK,
        SpatialDesignThemeV2.PORCELAIN_LIGHT,
    )

    fun v2ThemeFor(themeId: SpatialUiThemeId): SpatialDesignThemeV2 = LEGACY_TO_V2.getValue(themeId)

    fun v2TokensFor(themeId: SpatialUiThemeId): SpatialThemeTokensV2 =
        SpatialDesignTokensV2.themeFor(v2ThemeFor(themeId))

    fun aliasesFor(theme: SpatialDesignThemeV2): List<SpatialUiThemeId> =
        LEGACY_TO_V2.filterValues { it == theme }.keys.toList()
}

/** Pure interaction state resolver shared by buttons, segments, tabs and toggle rows. */
data class SpatialControlState(
    val enabled: Boolean = true,
    val loading: Boolean = false,
    val selected: Boolean = false,
    val focused: Boolean = false,
    val hovered: Boolean = false,
    val pressed: Boolean = false,
) {
    val interactiveEnabled: Boolean
        get() = enabled && !loading

    val disabledAlpha: Float
        get() = if (enabled) 1f else 0.45f

    val focusRingVisible: Boolean
        get() = interactiveEnabled && focused

    val pressedScale: Float
        get() = when {
            !interactiveEnabled -> 1f
            pressed -> 0.97f
            hovered -> 1.02f
            else -> 1f
        }
}

/** Pure tab semantics resolver: Role.Tab + selected state + visible indicator + focus ring. */
data class SpatialTabState(
    val selected: Boolean,
    val enabled: Boolean = true,
    val focused: Boolean = false,
) {
    val role: Role
        get() = Role.Tab

    val semanticsSelected: Boolean
        get() = selected

    val indicatorVisible: Boolean
        get() = selected

    val focusRingVisible: Boolean
        get() = enabled && focused
}

object SpatialPrimitiveSemantics {
    fun control(
        enabled: Boolean,
        loading: Boolean,
        selected: Boolean,
        focused: Boolean,
        hovered: Boolean,
        pressed: Boolean,
    ): SpatialControlState = SpatialControlState(
        enabled = enabled,
        loading = loading,
        selected = selected,
        focused = focused,
        hovered = hovered,
        pressed = pressed,
    )

    fun tab(
        selected: Boolean,
        enabled: Boolean = true,
        focused: Boolean = false,
    ): SpatialTabState = SpatialTabState(
        selected = selected,
        enabled = enabled,
        focused = focused,
    )
}

/**
 * Real-time 90Hz PICO OS 6 out-of-process Eye-Gaze Focus Cursor overlay.
 *
 * PICO OS 6's privacy sandbox intentionally withholds raw eye-gaze `(x, y)` hover motion events
 * from app code until the user pinches, while evaluating `Modifier.spatialHoverEffect` directly
 * inside the 90Hz system compositor. This non-click-blocking transparent micro-grid renders a
 * razor-crisp glowing reticle strictly on the exact cell the user's eyes are currently focused
 * on — giving immediate live eye-focus visibility over 4K streams BEFORE pinching, while passing
 * 100% of pinches/clicks through untouched to the parent `PointerEventPass.Initial` handler.
 */
@Composable
fun SpatialEyeGazeCursorGrid(
    enabled: Boolean,
    columns: Int = 28,
    rows: Int = 16,
    modifier: Modifier = Modifier,
) {
    if (!enabled) return
    val colors = LocalSpatialV2Tokens.current.colors
    val accent = colors.accent.toComposeColor()
    val ringColor = colors.accentCyan.toComposeColor()
    val dotColor = colors.fg.toComposeColor()
    val scrimColor = colors.bg.toComposeColor(alphaScale = 0.32f)
    // PICO compositor eye-gaze exception: fixed 16ms linear snap tween replaces the slow ~250ms
    // default fade so the reticle tracks rapid saccades at 90Hz. This latency is intentionally
    // exempt from reduced-motion zeroing (see SpatialMotion.picoCompositorEyeGazeLatencyMs).
    // `clearAndSetSemantics` + single-node `drawBehind` keeps accessibility & layout overhead low.
    Column(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics { },
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                repeat(columns) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .spatialHoverEffect { ctx ->
                                animation(
                                    spatialHoverTween(
                                        durationMillis = SpatialMotion.picoCompositorEyeGazeLatencyMs,
                                        delayMillis = 0,
                                        bezier = SpatialHoverLinearEasing,
                                    ),
                                ) {
                                    alpha(if (ctx.isActive) 1f else 0f)
                                }
                            }
                            .drawBehind {
                                val c = center
                                val ringR = 9.dp.toPx()
                                val dotR = 2.6.dp.toPx()
                                drawCircle(color = scrimColor, radius = ringR + 1.5.dp.toPx(), center = c)
                                drawCircle(
                                    color = ringColor,
                                    radius = ringR,
                                    center = c,
                                    style = Stroke(width = 2.dp.toPx()),
                                )
                                drawCircle(color = dotColor, radius = dotR, center = c)
                                drawCircle(
                                    color = accent,
                                    radius = dotR + 0.6.dp.toPx(),
                                    center = c,
                                    style = Stroke(width = 0.8.dp.toPx()),
                                )
                            },
                    )
                }
            }
        }
    }
}

/**
 * Renders a crisp glowing virtual hand-laser beam + precision crosshair dot from the bottom hand
 * origin straight to the live 90Hz `(normX, normY)` hand-aim target on the 16:9 desktop canvas.
 */
@Composable
fun SpatialHandLaserOverlay(
    normX: Float,
    normY: Float,
    usingRightHand: Boolean,
    pressed: Boolean,
    rightClickActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val beamColor = when {
        rightClickActive -> colors.warn.toComposeColor()
        pressed -> colors.success.toComposeColor()
        else -> colors.accentCyan.toComposeColor()
    }
    val scrimColor = colors.bg.toComposeColor(alphaScale = 0.40f)
    val dotColor = colors.fg.toComposeColor()
    Canvas(modifier = modifier.fillMaxSize()) {
        val tx = (normX.coerceIn(0f, 1f)) * size.width
        val ty = (normY.coerceIn(0f, 1f)) * size.height
        val ox = if (usingRightHand) size.width * 0.78f else size.width * 0.22f
        val oy = size.height * 1.04f
        val origin = androidx.compose.ui.geometry.Offset(ox, oy)
        val target = androidx.compose.ui.geometry.Offset(tx, ty)

        // Outer soft laser glow + crisp inner beam
        drawLine(
            color = beamColor.copy(alpha = 0.28f),
            start = origin,
            end = target,
            strokeWidth = 7f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = beamColor.copy(alpha = 0.92f),
            start = origin,
            end = target,
            strokeWidth = 2.4f,
            cap = StrokeCap.Round,
        )
        // Precision crosshair ring + center pinpoint dot
        val ringR = if (pressed) 16f else 12f
        drawCircle(color = scrimColor, radius = ringR + 2f, center = target)
        drawCircle(color = beamColor, radius = ringR, center = target, style = Stroke(width = 2.6f))
        drawCircle(color = dotColor, radius = if (pressed) 4.5f else 3.2f, center = target)
    }
}

enum class GlassButtonVariant {
    PRIMARY,
    SELECTED,
    SECONDARY,
    SUBTLE,
}

/**
 * Provides unified v2 design tokens, legacy surface tokens for existing pages, eye-gaze cursor
 * state and reduced-motion preference across all containers.
 */
@Composable
fun SpatialThemeProvider(
    themeId: SpatialUiThemeId,
    eyeGazeCursorEnabled: Boolean = true,
    reducedMotion: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val tokens = remember(themeId) { SpatialDesignSystemRegistry.tokensFor(themeId) }
    val v2Tokens = remember(themeId) { SpatialDesignSystemRegistry.resolveV2Tokens(themeId) }
    val systemReducedMotion = rememberSystemReducedMotionPreference()
    val effectiveReducedMotion = reducedMotion ?: systemReducedMotion
    CompositionLocalProvider(
        LocalSpatialThemeTokens provides tokens,
        LocalSpatialV2Tokens provides v2Tokens,
        LocalSpatialReducedMotion provides effectiveReducedMotion,
        LocalEyeGazeCursorEnabled provides eyeGazeCursorEnabled,
    ) {
        content()
    }
}

/**
 * V2 spatial typography scale calibrated for Micro-OLED + Pancake optics. Sizes, line heights,
 * weights (only 400/500/600) and tracking come from [SpatialDesignTokensV2.typographyAndroidPico].
 * Legacy field names stay available so existing page code compiles unchanged.
 */
object SpatialTypography {
    private fun style(role: SpatialTypographyRoleV2): TextStyle =
        SpatialPrimitiveTokens.textStyle(SpatialPrimitiveTokens.typography(role))

    val windowTitle = style(SpatialTypographyRoleV2.PAGE_TITLE)
    val sectionTitle = style(SpatialTypographyRoleV2.SECTION_TITLE)
    val cardTitle = style(SpatialTypographyRoleV2.CARD_TITLE)
    val body = style(SpatialTypographyRoleV2.BODY)
    val button = SpatialPrimitiveTokens.controlTextStyle(
        SpatialPrimitiveTokens.control(SpatialControlSizeV2.MD),
    )
    val buttonCompact = SpatialPrimitiveTokens.controlTextStyle(
        SpatialPrimitiveTokens.control(SpatialControlSizeV2.SM),
    )
    val meta = style(SpatialTypographyRoleV2.CAPTION)
    val badge = SpatialPrimitiveTokens.controlTextStyle(
        SpatialPrimitiveTokens.control(SpatialControlSizeV2.XS),
    )
    val telemetryMono = style(SpatialTypographyRoleV2.TELEMETRY_MONO)
}

private val SpatialPillShape = RoundedCornerShape(percent = 50)

/**
 * Flagship PICO OS 6 anti-glare smoked-glass container shell combining hardware `Material.Thick`
 * frosted blur with a deep, even smoked tint (no milky white washout) and restrained hairline rim
 * so typography stays razor-sharp against bright 8K alpine snow or MR passthrough rooms.
 *
 * Density is an explicit v2 input: [density] selects a [SpatialPrimitiveTokens.panelRecipe] built
 * only from [SpatialDesignTokensV2]. The legacy v1 `compactDensity` / `useAccentTopBar` flags no
 * longer gate this primitive (WP-02A); [accentTopBar] is an explicit opt-in and page-level density
 * and accent-bar decisions belong to WP-03. An explicit [paddingDp] still wins, so existing callers
 * keep their values; the default padding is now token-derived (18dp horizontal / 14dp vertical).
 */
@Composable
fun SpatialPanelScaffold(
    modifier: Modifier = Modifier,
    paddingDp: Dp? = null,
    bottomAugmentBar: (@Composable () -> Unit)? = null,
    density: SpatialDensityV2 = SpatialDensityV2.REGULAR,
    accentTopBar: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val recipe = SpatialPrimitiveTokens.panelRecipe(density)
    val shape = RoundedCornerShape(recipe.cornerRadiusDp.dp)
    val paddingModifier = paddingDp?.let { Modifier.padding(it) }
        ?: Modifier.padding(horizontal = recipe.paddingXDp.dp, vertical = recipe.paddingYDp.dp)
    val spacing = recipe.contentSpacingDp.dp
    val panelBrush = Brush.verticalGradient(
        colors = listOf(
            colors.surface.toComposeColor(alphaScale = 0.94f),
            colors.surface.toComposeColor(alphaScale = 0.98f),
        ),
    )
    val borderColor = colors.border.toComposeColor(alphaScale = 0.92f)
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(shape)
            .backgroundMaterial(true, Material.Thick)
            .background(panelBrush)
            .border(1.dp, borderColor, shape)
            .then(paddingModifier),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        if (accentTopBar) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(SpatialPillShape)
                    .background(colors.accent.toComposeColor(alphaScale = 0.72f)),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content,
        )
        if (bottomAugmentBar != null) {
            bottomAugmentBar()
        }
    }
}

/**
 * Applies PICO OS 6 native 90Hz out-of-process eye-gaze & pointer hover activation feedback.
 * Uses [SpatialHoverStyle.Highlight] plus unmistakable gaze pop-scale so users immediately
 * recognize which button or card their eyes are targeting without washing out text.
 */
fun Modifier.spatialInteractiveHover(
    shape: Shape,
    enabled: Boolean = true,
    hoverStyle: SpatialHoverStyle = SpatialHoverStyle.Highlight,
    liftOnGaze: Boolean = false,
    gazeScale: Float = 1.07f,
): Modifier {
    if (!enabled) {
        return this.clip(shape)
    }
    var result = this
    if (liftOnGaze) {
        result = result.spatialHoverEffect { ctx ->
            scale(if (ctx.isActive) gazeScale else 1f)
        }
    }
    return result
        .graphicsLayer {
            this.shape = shape
            this.clip = true
        }
        .spatialHoverEffect(style = hoverStyle, enabled = true)
}

/**
 * High-legibility smoked-glass interior card with subtle accent rim and zero milky glare wash,
 * plus high-visibility PICO OS 6 eye-gaze focus ring + click interaction when [onClick] is supplied.
 *
 * Density is an explicit v2 input: [density] selects a [SpatialPrimitiveTokens.cardRecipe] built
 * only from [SpatialDesignTokensV2]. The legacy v1 `compactDensity` flag no longer gates this
 * primitive (WP-02A); an explicit [contentPaddingDp] still wins, so existing callers keep their
 * values, while the default padding is now token-derived (`cardPadSmDp`).
 */
@Composable
fun SpatialGlassCard(
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
    cornerRadiusDp: Dp? = null,
    contentPaddingDp: Dp? = null,
    onClick: (() -> Unit)? = null,
    density: SpatialDensityV2 = SpatialDensityV2.REGULAR,
    content: @Composable ColumnScope.() -> Unit,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val recipe = SpatialPrimitiveTokens.cardRecipe(density)
    val resolvedCorner = cornerRadiusDp ?: recipe.cornerRadiusDp.dp
    val resolvedPad = contentPaddingDp ?: recipe.contentPaddingDp.dp
    val contentSpacing = recipe.contentSpacingDp.dp
    val shape = RoundedCornerShape(resolvedCorner)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val interactive = onClick != null
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }
    val focusAccent = accentOverride ?: colors.accent.toComposeColor()
    val controlState = SpatialPrimitiveSemantics.control(
        enabled = true,
        loading = false,
        selected = false,
        focused = isFocused,
        hovered = isHovered,
        pressed = isPressed,
    )

    val baseCard = colors.surface.toComposeColor(alphaScale = 0.96f)
    val elevated = colors.surfaceWarm.toComposeColor(alphaScale = 0.96f)
    val fillColor = when {
        isPressed -> elevated.copy(alpha = 0.98f)
        isHovered -> elevated.copy(alpha = 0.94f)
        else -> baseCard
    }
    val rimColor = when {
        accentOverride != null -> accentOverride.copy(alpha = if (isHovered || isPressed) 0.90f else 0.56f)
        controlState.focusRingVisible -> focusAccent.copy(alpha = 0.95f)
        isHovered || isPressed -> colors.accent.toComposeColor(alphaScale = 0.80f)
        else -> colors.border.toComposeColor(alphaScale = 0.56f)
    }
    val borderWidth = when {
        controlState.focusRingVisible -> 2.dp
        accentOverride != null || isHovered || isPressed -> 1.35.dp
        else -> 0.85.dp
    }
    if (interactive) {
        Box(
            modifier = modifier
                .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
                .spatialInteractiveHover(
                    shape = shape,
                    enabled = true,
                    hoverStyle = SpatialHoverStyle.Highlight,
                    liftOnGaze = true,
                    gazeScale = 1.025f,
                )
                .background(fillColor)
                .border(borderWidth, rimColor, shape)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                }
                .hoverable(interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick!!,
                ),
        ) {
            // Instant 90Hz compositor eye-gaze highlight ring (toggled with Eye-Gaze Cursor switch)
            if (eyeCursorEnabled) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                        .spatialHoverEffect { ctx ->
                            alpha(if (ctx.isActive) 1f else 0f)
                        }
                        .background(focusAccent.copy(alpha = 0.10f), shape)
                        .border(2.2.dp, focusAccent.copy(alpha = 0.95f), shape),
                )
            }
            if (controlState.focusRingVisible) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(2.dp, focusAccent.copy(alpha = 0.95f), shape),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(resolvedPad),
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
                content = content,
            )
        }
    } else {
        Column(
            modifier = modifier
                .clip(shape)
                .background(fillColor)
                .border(borderWidth, rimColor, shape)
                .padding(resolvedPad),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
            content = content,
        )
    }
}

private const val SPINNER_PERIOD_MS = 820

@Composable
fun SpatialSpinner(
    modifier: Modifier = Modifier,
    sizeDp: Dp = 15.dp,
    color: Color = LocalSpatialV2Tokens.current.colors.accent.toComposeColor(),
    strokeWidthDp: Dp = 2.2.dp,
) {
    val reducedMotion = LocalSpatialReducedMotion.current
    val angle = if (reducedMotion) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "spatial_spinner")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = SPINNER_PERIOD_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "spinner_angle",
        )
        animated
    }
    Canvas(modifier = modifier.size(sizeDp)) {
        val stroke = Stroke(width = strokeWidthDp.toPx(), cap = StrokeCap.Round)
        drawArc(
            color = color.copy(alpha = 0.22f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            style = stroke,
        )
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 115f,
            useCenter = false,
            style = stroke,
        )
    }
}

@Composable
fun SpatialLoadingPill(
    label: String,
    modifier: Modifier = Modifier,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    Row(
        modifier = modifier
            .clip(SpatialPillShape)
            .background(colors.surfaceWarm.toComposeColor(alphaScale = 0.96f))
            .border(1.2.dp, colors.accent.toComposeColor(alphaScale = 0.72f), SpatialPillShape)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
                vertical = SpatialDesignTokensV2.spacing.inlineIconTextDp.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialSpinner(
            sizeDp = SpatialIconSize.SM.dp.dp,
            color = colors.accent.toComposeColor(),
        )
        Text(
            text = label,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.buttonCompact,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * High-contrast anti-glare spatial pill button combining smoked-glass fill, v2 control typography,
 * native PICO OS 6 eye-tracking focus, pointer hover/press/focus feedback, reduced-motion aware
 * transitions and Button accessibility semantics for `pico-cli interact`.
 */
@Composable
fun SpatialGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: GlassButtonVariant = GlassButtonVariant.SECONDARY,
    compact: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    tooltipText: String? = null,
    size: SpatialControlSizeV2? = null,
    iconName: String? = null,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val reducedMotion = LocalSpatialReducedMotion.current
    val control = size?.let { SpatialPrimitiveTokens.control(it) } ?: SpatialPrimitiveTokens.controlFor(compact)
    val shape = RoundedCornerShape(control.cornerRadiusDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val controlState = SpatialPrimitiveSemantics.control(
        enabled = enabled,
        loading = loading,
        selected = variant == GlassButtonVariant.SELECTED,
        focused = isFocused,
        hovered = isHovered,
        pressed = isPressed,
    )
    val effectiveEnabled = controlState.interactiveEnabled
    val accent = colors.accent.toComposeColor()
    val elevated = colors.surfaceWarm.toComposeColor(alphaScale = 0.96f)
    val baseCard = colors.surface.toComposeColor(alphaScale = 0.92f)

    val targetFill = when (variant) {
        GlassButtonVariant.PRIMARY -> accent.copy(alpha = if (isPressed) 0.96f else if (isHovered) 0.90f else 0.86f)
        GlassButtonVariant.SELECTED -> mixColors(elevated, accent, 0.36f, alpha = 0.96f)
        GlassButtonVariant.SECONDARY -> if (isHovered || isPressed) elevated.copy(alpha = 0.98f) else elevated.copy(alpha = 0.88f)
        GlassButtonVariant.SUBTLE -> if (isHovered || isPressed) elevated.copy(alpha = 0.94f) else baseCard.copy(alpha = 0.84f)
    }
    val targetBorder = when {
        isPressed -> colors.fg.toComposeColor(alphaScale = 0.72f)
        isHovered -> accent.copy(alpha = 0.84f)
        variant == GlassButtonVariant.PRIMARY -> accent.copy(alpha = 0.95f)
        variant == GlassButtonVariant.SELECTED -> accent.copy(alpha = 0.82f)
        variant == GlassButtonVariant.SECONDARY -> colors.border.toComposeColor(alphaScale = 1.25f)
        else -> colors.border.toComposeColor(alphaScale = 0.85f)
    }
    val textColor = when (variant) {
        GlassButtonVariant.PRIMARY -> colors.bg.toComposeColor()
        GlassButtonVariant.SELECTED -> colors.fg.toComposeColor()
        GlassButtonVariant.SECONDARY -> colors.fg.toComposeColor()
        GlassButtonVariant.SUBTLE -> if (isHovered) colors.fg.toComposeColor() else colors.fg2.toComposeColor()
    }
    val fillColor by animateColorAsState(
        targetValue = targetFill,
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "glass_button_fill",
    )
    val borderColor by animateColorAsState(
        targetValue = targetBorder,
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "glass_button_border",
    )
    val pressScale by animateFloatAsState(
        targetValue = controlState.pressedScale,
        animationSpec = SpatialMotion.springSnappy(reducedMotion),
        label = "glass_button_scale",
    )
    val tooltipModifier = if (!tooltipText.isNullOrBlank()) {
        Modifier.tooltip(tooltipText, "")
    } else {
        Modifier
    }

    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }
    val gazeRingColor = if (variant == GlassButtonVariant.PRIMARY) {
        colors.bg.toComposeColor(alphaScale = 0.95f)
    } else {
        accent.copy(alpha = 0.98f)
    }
    val borderWidth = when {
        controlState.focusRingVisible -> 2.dp
        isHovered || isPressed || loading || variant == GlassButtonVariant.SELECTED -> 1.4.dp
        else -> 1.dp
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = controlState.disabledAlpha
            }
            .heightIn(min = control.heightDp.dp)
            .then(tooltipModifier)
            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
            .spatialInteractiveHover(
                shape = shape,
                enabled = effectiveEnabled,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.07f,
            )
            .background(fillColor)
            .border(borderWidth, borderColor, shape)
            .hoverable(interactionSource = interactionSource, enabled = effectiveEnabled)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = text
                if (!effectiveEnabled) {
                    disabled()
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = effectiveEnabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (effectiveEnabled && eyeCursorEnabled) {
            // Instant 90Hz compositor eye-gaze focus ring: unmistakable border + subtle tint on gaze hover
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                    .spatialHoverEffect { ctx ->
                        alpha(if (ctx.isActive) 1f else 0f)
                    }
                    .background(accent.copy(alpha = 0.22f), shape)
                    .border(2.4.dp, gazeRingColor, shape),
            )
        }
        if (controlState.focusRingVisible) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(2.dp, accent.copy(alpha = 0.95f), shape),
            )
        }
        Row(
            modifier = Modifier.padding(
                horizontal = control.horizontalPaddingDp.dp,
                vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                SpatialSpinner(
                    sizeDp = control.iconSizePx.dp,
                    color = textColor,
                )
            } else if (iconName != null) {
                SpatialIcon(
                    name = iconName,
                    size = SpatialIconSize.forControlSize(control.size),
                    tint = textColor,
                )
            }
            Text(
                text = text,
                color = textColor,
                style = SpatialPrimitiveTokens.controlTextStyle(control),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Calm visionOS-inspired Segmented Control: collapses a group of mutually exclusive modes or
 * options into a single unified glass capsule track, eliminating boxed-button soup while keeping
 * crisp 90Hz eye-gaze feedback on every segment.
 */
@Composable
fun SpatialSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    fillWidth: Boolean = false,
    size: SpatialControlSizeV2? = null,
    scrollable: Boolean = true,
) {
    if (options.isEmpty()) return
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val reducedMotion = LocalSpatialReducedMotion.current
    val control = size?.let { SpatialPrimitiveTokens.control(it) } ?: SpatialPrimitiveTokens.controlFor(compact)
    val scrollState = rememberScrollState()
    val accent = colors.accent.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val trackCorner = if (control.cornerRadiusDp < 100) (control.cornerRadiusDp + 4).dp else control.cornerRadiusDp.dp
    val segCorner = control.cornerRadiusDp.dp
    val trackShape = RoundedCornerShape(trackCorner)
    val segShape = RoundedCornerShape(segCorner)
    val trackBg = mixColors(
        base = colors.surface.toComposeColor(),
        accent = colors.bg.toComposeColor(),
        accentFraction = 0.28f,
        alpha = 0.78f,
    )
    val activeFill = mixColors(
        base = colors.surfaceWarm.toComposeColor(),
        accent = accent,
        accentFraction = 0.26f,
        alpha = 0.96f,
    )

    Row(
        modifier = modifier
            .clip(trackShape)
            .background(trackBg)
            .border(0.85.dp, colors.border.toComposeColor(alphaScale = 0.52f), trackShape)
            .padding(3.dp)
            .then(
                if (scrollable && !fillWidth) {
                    Modifier.horizontalScroll(scrollState)
                } else {
                    Modifier
                },
            ),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val interactionSource = remember(idx) { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            val isFocused by interactionSource.collectIsFocusedAsState()
            val hoverGroup = remember(idx) { SpatialHoverEffectGroup.obtain() }
            val controlState = SpatialPrimitiveSemantics.control(
                enabled = true,
                loading = false,
                selected = selected,
                focused = isFocused,
                hovered = isHovered,
                pressed = false,
            )
            val segBg by animateColorAsState(
                targetValue = when {
                    selected -> activeFill
                    isHovered -> colors.surfaceWarm.toComposeColor(alphaScale = 0.52f)
                    else -> colors.transparent()
                },
                animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
                label = "seg_bg_$idx",
            )
            val segBorder by animateColorAsState(
                targetValue = when {
                    controlState.focusRingVisible -> accent
                    selected -> accent.copy(alpha = 0.58f)
                    else -> colors.transparent()
                },
                animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
                label = "seg_border_$idx",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected || isHovered) {
                    colors.fg.toComposeColor()
                } else {
                    colors.fg2.toComposeColor(alphaScale = 0.92f)
                },
                animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
                label = "seg_text_$idx",
            )
            Box(
                modifier = (if (fillWidth) Modifier.weight(1f) else Modifier)
                    .heightIn(min = control.heightDp.dp)
                    .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
                    .spatialInteractiveHover(
                        shape = segShape,
                        enabled = true,
                        hoverStyle = SpatialHoverStyle.Highlight,
                        liftOnGaze = true,
                        gazeScale = 1.04f,
                    )
                    .background(segBg, segShape)
                    .border(
                        width = if (controlState.focusRingVisible) 2.dp else if (selected) 1.dp else 0.dp,
                        color = segBorder,
                        shape = segShape,
                    )
                    .hoverable(interactionSource)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        this.selected = selected
                        contentDescription = label
                    }
                    .clickable(
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = { onSelect(idx) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (eyeCursorEnabled) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                            .spatialHoverEffect { ctx ->
                                alpha(if (ctx.isActive) 1f else 0f)
                            }
                            .background(accent.copy(alpha = 0.16f), segShape)
                            .border(1.8.dp, accent.copy(alpha = 0.88f), segShape),
                    )
                }
                Text(
                    text = label,
                    color = textColor,
                    style = SpatialPrimitiveTokens.controlTextStyle(control),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = control.horizontalPaddingDp.dp,
                        vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
                    ),
                )
            }
        }
    }
}

/**
 * Tab bar with accessible selection semantics: every tab is `Role.Tab` with `selected` state and
 * a visible bottom indicator on the active tab. Uses the v2 control size matrix and motion tokens.
 *
 * Focusability boundary: keyboard/D-pad focus and the 2 dp accent focus ring are provided by the
 * built-in focusable node of `Modifier.selectable` bound to the shared `interactionSource`
 * (`collectIsFocusedAsState`). Do not stack an explicit `.focusable()` on top of
 * `selectable`/`clickable`: it creates a second focus target (double traversal stop) whose first
 * stop cannot handle Enter/DPAD-center activation.
 *
 * Verification boundary: the pure resolvers ([SpatialPrimitiveSemantics.tab]) and the source
 * wiring are unit-tested, but the Compose runtime semantics tree (`Role.Tab` propagation, selected
 * state readback, focus traversal, indicator visibility at runtime) is NOT verified here — this
 * module has no `compose-ui-test` / Robolectric dependency. Runtime verification belongs to the
 * WP-08 UI harness.
 */
@Composable
fun SpatialTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    size: SpatialControlSizeV2 = SpatialControlSizeV2.MD,
    fillWidth: Boolean = false,
    scrollable: Boolean = true,
) {
    if (options.isEmpty()) return
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val reducedMotion = LocalSpatialReducedMotion.current
    val control = SpatialPrimitiveTokens.control(size)
    val accent = colors.accent.toComposeColor()
    val focusShape = RoundedCornerShape(control.cornerRadiusDp.dp)
    val scrollState = rememberScrollState()
    Row(
        modifier = modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .then(
                if (scrollable && !fillWidth) {
                    Modifier.horizontalScroll(scrollState)
                } else {
                    Modifier
                },
            )
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val interactionSource = remember(idx) { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            val isFocused by interactionSource.collectIsFocusedAsState()
            val tabState = SpatialPrimitiveSemantics.tab(
                selected = selected,
                enabled = true,
                focused = isFocused,
            )
            val contentColor by animateColorAsState(
                targetValue = when {
                    selected -> colors.fg.toComposeColor()
                    isHovered -> colors.fg2.toComposeColor()
                    else -> colors.fg2.toComposeColor(alphaScale = 0.88f)
                },
                animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
                label = "tab_text_$idx",
            )
            val indicatorColor by animateColorAsState(
                targetValue = if (tabState.indicatorVisible) accent else accent.copy(alpha = 0f),
                animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.BASE, reducedMotion),
                label = "tab_indicator_$idx",
            )
            Box(
                modifier = (if (fillWidth) Modifier.weight(1f) else Modifier)
                    .heightIn(min = control.heightDp.dp)
                    .hoverable(interactionSource)
                    .selectable(
                        selected = tabState.semanticsSelected,
                        interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        enabled = tabState.enabled,
                        role = tabState.role,
                        onClick = { onSelect(idx) },
                    )
                    .semantics(mergeDescendants = true) {
                        role = tabState.role
                        this.selected = tabState.semanticsSelected
                        contentDescription = label
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (tabState.focusRingVisible) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .border(2.dp, accent, focusShape),
                    )
                }
                Text(
                    text = label,
                    color = contentColor,
                    style = SpatialPrimitiveTokens.controlTextStyle(control),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        horizontal = control.horizontalPaddingDp.dp,
                        vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
                    ),
                )
                // Wrap the indicator in matchParentSize so it matches the tab's own measured
                // width instead of a bare fillMaxWidth() expanding to the Row's remaining max
                // width (which made the first tab swallow the whole row in wrap-content mode).
                Box(modifier = Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(indicatorColor),
                    )
                }
            }
        }
    }
}

/**
 * Chromeless visionOS Ghost Action Button: ZERO fill and ZERO border at rest (subtle accent tint
 * only when [active]), blooming smoothly with a frosted halo and 90Hz gaze lift when looked at.
 * Keeps secondary controls visually serene while preserving 1-pinch direct access.
 */
@Composable
fun SpatialGhostIconButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    compact: Boolean = false,
    tooltipText: String? = null,
    contentDesc: String = text,
    enabled: Boolean = true,
    size: SpatialControlSizeV2? = null,
    iconName: String? = null,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val reducedMotion = LocalSpatialReducedMotion.current
    val control = size?.let { SpatialPrimitiveTokens.control(it) } ?: SpatialPrimitiveTokens.controlFor(compact)
    val accent = colors.accent.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val shape = RoundedCornerShape(control.cornerRadiusDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val controlState = SpatialPrimitiveSemantics.control(
        enabled = enabled,
        loading = false,
        selected = active,
        focused = isFocused,
        hovered = isHovered,
        pressed = isPressed,
    )
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }

    val fillColor by animateColorAsState(
        targetValue = when {
            isPressed -> accent.copy(alpha = 0.28f)
            active -> accent.copy(alpha = 0.18f)
            isHovered -> colors.fg.toComposeColor(alphaScale = 0.11f)
            else -> colors.transparent()
        },
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "ghost_fill",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            controlState.focusRingVisible -> accent.copy(alpha = 0.95f)
            active -> accent.copy(alpha = 0.52f)
            isHovered -> colors.border.toComposeColor(alphaScale = 0.75f)
            else -> colors.transparent()
        },
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "ghost_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            active -> colors.fg.toComposeColor()
            isHovered -> colors.fg.toComposeColor()
            else -> colors.fg2.toComposeColor(alphaScale = 0.96f)
        },
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "ghost_text",
    )
    val tooltipModifier = if (!tooltipText.isNullOrBlank()) {
        Modifier.tooltip(tooltipText, "")
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .graphicsLayer { alpha = controlState.disabledAlpha }
            .heightIn(min = control.heightDp.dp)
            .then(tooltipModifier)
            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
            .spatialInteractiveHover(
                shape = shape,
                enabled = controlState.interactiveEnabled,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.06f,
            )
            .background(fillColor, shape)
            .border(
                width = if (controlState.focusRingVisible) 2.dp else if (active || isHovered) 1.dp else 0.dp,
                color = borderColor,
                shape = shape,
            )
            .hoverable(interactionSource, enabled = controlState.interactiveEnabled)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = contentDesc
                selected = active
                if (!controlState.interactiveEnabled) {
                    disabled()
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = controlState.interactiveEnabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (eyeCursorEnabled && controlState.interactiveEnabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                    .spatialHoverEffect { ctx ->
                        alpha(if (ctx.isActive) 1f else 0f)
                    }
                    .background(accent.copy(alpha = 0.18f), shape)
                    .border(1.8.dp, accent.copy(alpha = 0.92f), shape),
            )
        }
        if (controlState.focusRingVisible) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .border(2.dp, accent.copy(alpha = 0.95f), shape),
            )
        }
        Row(
            modifier = Modifier.padding(
                horizontal = control.horizontalPaddingDp.dp,
                vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active && text.length > 2) {
                Box(
                    modifier = Modifier
                        .size(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
            }
            if (iconName != null) {
                SpatialIcon(
                    name = iconName,
                    size = SpatialIconSize.forControlSize(control.size),
                    tint = textColor,
                )
            }
            Text(
                text = text,
                color = textColor,
                style = SpatialPrimitiveTokens.controlTextStyle(control),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Calm visionOS Settings Toggle Row: replaces clunky "Feature: ON/OFF" boxed buttons with a clean
 * chromeless horizontal row and animated pill switch on the right.
 */
@Composable
fun SpatialToggleRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val reducedMotion = LocalSpatialReducedMotion.current
    val control = SpatialPrimitiveTokens.control(SpatialControlSizeV2.MD)
    val accent = colors.accent.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val rowShape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val controlState = SpatialPrimitiveSemantics.control(
        enabled = enabled,
        loading = false,
        selected = checked,
        focused = isFocused,
        hovered = isHovered,
        pressed = false,
    )
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }

    val trackColor by animateColorAsState(
        targetValue = if (checked) {
            accent.copy(alpha = 0.88f)
        } else {
            colors.fg.toComposeColor(alphaScale = 0.16f)
        },
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "toggle_track",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "toggle_thumb",
    )
    val rowBackground by animateColorAsState(
        targetValue = if (isHovered) {
            colors.fg.toComposeColor(alphaScale = 0.08f)
        } else {
            colors.transparent()
        },
        animationSpec = SpatialMotion.tweenSpec(SpatialMotionTierV2.FAST, reducedMotion),
        label = "toggle_row_bg",
    )

    Box(
        modifier = modifier
            .graphicsLayer { alpha = controlState.disabledAlpha }
            .fillMaxWidth()
            .heightIn(min = control.heightDp.dp)
            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
            .spatialInteractiveHover(
                shape = rowShape,
                enabled = controlState.interactiveEnabled,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.02f,
            )
            .background(rowBackground, rowShape)
            .border(
                width = if (controlState.focusRingVisible) 2.dp else 0.dp,
                color = if (controlState.focusRingVisible) accent else colors.transparent(),
                shape = rowShape,
            )
            .hoverable(interactionSource, enabled = controlState.interactiveEnabled)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                contentDescription = title
                if (!controlState.interactiveEnabled) {
                    disabled()
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = controlState.interactiveEnabled,
                role = Role.Switch,
                onClick = onToggle,
            ),
    ) {
        if (eyeCursorEnabled && controlState.interactiveEnabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                    .spatialHoverEffect { ctx ->
                        alpha(if (ctx.isActive) 1f else 0f)
                    }
                    .background(accent.copy(alpha = 0.11f), rowShape)
                    .border(1.5.dp, accent.copy(alpha = 0.78f), rowShape),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp,
                    vertical = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    color = colors.fg.toComposeColor(),
                    style = SpatialPrimitiveTokens.controlTextStyle(control),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.badge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(width = 40.dp, height = 22.dp)
                    .clip(CircleShape)
                    .background(trackColor)
                    .border(
                        width = 0.8.dp,
                        color = if (checked) accent else colors.fg.toComposeColor(alphaScale = 0.22f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = thumbOffset)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.surface.toComposeColor()),
                )
            }
        }
    }
}

/**
 * Quiet section eyebrow header + hairline divider for calm vertical grouping inside wings & sheets.
 */
@Composable
fun SpatialSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = SpatialDesignTokensV2.spacing.scaleDp.first().dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.fg2.toComposeColor(alphaScale = 0.86f),
            style = SpatialTypography.badge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(0.75.dp)
                .background(colors.border.toComposeColor(alphaScale = 0.42f)),
        )
    }
}

/**
 * Visual color-swatch theme selector tile (zero heavy box border at rest; crisp accent halo when selected).
 *
 * The preview colors come from [SpatialThemeAliasesV2], i.e. the legacy id is treated as an alias of
 * a v2 dual mode (WP-00 decision 1). Aliases of the same mode therefore render identical previews by
 * design; whether the selector keeps six alias tiles or becomes a dual-mode control is WP-03's call.
 */
@Composable
fun SpatialThemeSwatchItem(
    themeId: SpatialUiThemeId,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    val preview = remember(themeId) { SpatialThemeAliasesV2.v2TokensFor(themeId) }
    val previewAccent = preview.colors.accent.toComposeColor()
    val previewFill = preview.colors.bg.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsFocusedAsState()
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }
    val controlState = SpatialPrimitiveSemantics.control(
        enabled = true,
        loading = false,
        selected = selected,
        focused = isFocused,
        hovered = isHovered,
        pressed = false,
    )

    Box(
        modifier = modifier
            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
            .spatialInteractiveHover(
                shape = shape,
                enabled = true,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.04f,
            )
            .background(
                color = when {
                    selected -> previewAccent.copy(alpha = 0.16f)
                    isHovered -> colors.fg.toComposeColor(alphaScale = 0.08f)
                    else -> colors.fg.toComposeColor(alphaScale = 0.03f)
                },
                shape = shape,
            )
            .border(
                width = if (controlState.focusRingVisible) 2.dp else if (selected) 1.4.dp else 0.75.dp,
                color = when {
                    controlState.focusRingVisible -> previewAccent
                    selected -> previewAccent.copy(alpha = 0.85f)
                    else -> colors.border.toComposeColor(alphaScale = 0.36f)
                },
                shape = shape,
            )
            .hoverable(interactionSource)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                this.selected = selected
                contentDescription = label
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        if (eyeCursorEnabled) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.Responder))
                    .spatialHoverEffect { ctx ->
                        alpha(if (ctx.isActive) 1f else 0f)
                    }
                    .background(previewAccent.copy(alpha = 0.14f), shape)
                    .border(1.8.dp, previewAccent.copy(alpha = 0.90f), shape),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp,
                    vertical = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(SpatialDesignTokensV2.spacing.scaleDp[3].dp)
                    .clip(CircleShape)
                    .background(previewFill)
                    .border(2.2.dp, previewAccent, CircleShape),
            )
            Text(
                text = label,
                color = if (selected) colors.fg.toComposeColor() else colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SpatialStatusDot(
    color: Color,
    sizeDp: Dp = 10.dp,
) {
    Box(
        modifier = Modifier
            .size(sizeDp + 5.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.22f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(sizeDp)
                .clip(CircleShape)
                .background(color),
        )
    }
}

@Composable
fun SpatialStatusTag(
    text: String,
    accent: Color,
) {
    val v2 = LocalSpatialV2Tokens.current
    val colors = v2.colors
    Row(
        modifier = Modifier
            .clip(SpatialPillShape)
            .background(colors.surface.toComposeColor(alphaScale = 0.94f))
            .border(1.1.dp, accent.copy(alpha = 0.65f), SpatialPillShape)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp,
                vertical = SpatialDesignTokensV2.spacing.scaleDp.first().dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialStatusDot(color = accent, sizeDp = SpatialDesignTokensV2.spacing.inlineIconTextDp.dp)
        Text(
            text = text,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.badge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SpatialProgressBar(
    progress: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val clamped = progress.coerceIn(0.04f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(SpatialPillShape)
            .background(colors.fg.toComposeColor(alphaScale = 0.14f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(SpatialPillShape)
                .background(accent.copy(alpha = 0.88f)),
        )
    }
}
