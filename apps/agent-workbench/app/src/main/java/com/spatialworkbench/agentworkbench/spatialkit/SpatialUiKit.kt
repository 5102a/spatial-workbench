package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.PicoTheme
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
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings

fun SpatialColorRgba.toComposeColor(alphaScale: Float = 1f): Color =
    Color(red = r, green = g, blue = b, alpha = (a * alphaScale).coerceIn(0f, 1f))

val LocalSpatialThemeTokens = compositionLocalOf {
    SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ALPINE_GLASS)
}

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
    val accent = LocalSpatialThemeTokens.current.accent.toComposeColor()
    // 16ms linear instant-snap tween replaces PICO's slow ~250ms default fade so the eye-gaze reticle
    // tracks rapid saccades at full 90Hz compositor speed with zero sluggish trailing.
    // `clearAndSetSemantics` + single-node `drawBehind` keeps accessibility & Compose layout overhead near zero.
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
                                        durationMillis = 16,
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
                                drawCircle(color = Color(0x52000000), radius = ringR + 1.5.dp.toPx(), center = c)
                                drawCircle(
                                    color = Color(0xFF38F2FF),
                                    radius = ringR,
                                    center = c,
                                    style = Stroke(width = 2.dp.toPx()),
                                )
                                drawCircle(color = Color.White, radius = dotR, center = c)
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
    val beamColor = when {
        rightClickActive -> Color(0xFFF5A629)
        pressed -> Color(0xFF23D19E)
        else -> Color(0xFF38F2FF)
    }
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
        drawCircle(color = Color(0x66000000), radius = ringR + 2f, center = target)
        drawCircle(color = beamColor, radius = ringR, center = target, style = Stroke(width = 2.6f))
        drawCircle(color = Color.White, radius = if (pressed) 4.5f else 3.2f, center = target)
    }
}

enum class GlassButtonVariant {
    PRIMARY,
    SELECTED,
    SECONDARY,
    SUBTLE,
}

/**
 * Provides unified PICO OS 6 Spatial Surface Design Tokens across all containers
 * (Planar windows, Stage wings, status banners, and floating Augment capsule bars).
 */
@Composable
fun SpatialThemeProvider(
    themeId: SpatialUiThemeId,
    eyeGazeCursorEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val tokens = remember(themeId) { SpatialDesignSystemRegistry.tokensFor(themeId) }
    CompositionLocalProvider(
        LocalSpatialThemeTokens provides tokens,
        LocalEyeGazeCursorEnabled provides eyeGazeCursorEnabled,
    ) {
        content()
    }
}

/**
 * Optics-calibrated spatial typography scale designed for Micro-OLED + Pancake lenses at 1.4-2.0m.
 * Avoids thin small glyphs that shimmer or wash out under glare by using Medium/SemiBold weights,
 * comfortable font sizes (>=13sp), and slightly open tracking.
 */
object SpatialTypography {
    val windowTitle = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
    )
    val sectionTitle = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.15.sp,
    )
    val cardTitle = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.15.sp,
    )
    val body = TextStyle(
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    )
    val button = TextStyle(
        fontSize = 15.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.15.sp,
    )
    val buttonCompact = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.15.sp,
    )
    val meta = TextStyle(
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.15.sp,
    )
    val badge = TextStyle(
        fontSize = 13.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp,
    )
}

/**
 * Flagship PICO OS 6 anti-glare smoked-glass container shell combining hardware `Material.Thick`
 * frosted blur with a deep, even smoked tint (no milky white washout) and restrained hairline rim
 * so typography stays razor-sharp against bright 8K alpine snow or MR passthrough rooms.
 */
@Composable
fun SpatialPanelScaffold(
    modifier: Modifier = Modifier,
    paddingDp: Dp = 22.dp,
    bottomAugmentBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val effectiveCorner = if (tokens.compactDensity) 18.dp else tokens.windowCornerRadiusDp.dp
    val shape = RoundedCornerShape(effectiveCorner)
    val effectivePad = if (tokens.compactDensity) (paddingDp - 4.dp).coerceAtLeast(12.dp) else paddingDp
    val spacing = if (tokens.compactDensity) 10.dp else 14.dp
    val panelBrush = Brush.verticalGradient(
        colors = listOf(
            tokens.panelFill.toComposeColor(alphaScale = 0.94f),
            tokens.panelFill.toComposeColor(alphaScale = 0.98f),
        ),
    )
    val borderColor = tokens.borderColor.toComposeColor(alphaScale = 0.92f)
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(shape)
            .backgroundMaterial(true, Material.Thick)
            .background(panelBrush)
            .border(tokens.panelBorderWidthDp.dp, borderColor, shape)
            .padding(effectivePad),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        if (tokens.useAccentTopBar) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(tokens.accent.toComposeColor(alphaScale = 0.72f)),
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
 */
@Composable
fun SpatialGlassCard(
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
    cornerRadiusDp: Dp? = null,
    contentPaddingDp: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val resolvedCorner = cornerRadiusDp ?: tokens.cardCornerRadiusDp.dp
    val resolvedPad = if (tokens.compactDensity) (contentPaddingDp - 3.dp).coerceAtLeast(10.dp) else contentPaddingDp
    val shape = RoundedCornerShape(resolvedCorner)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val interactive = onClick != null
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }
    val focusAccent = accentOverride ?: tokens.accent.toComposeColor()

    val baseCard = tokens.cardFill.toComposeColor(alphaScale = 0.96f)
    val fillColor = when {
        isPressed -> tokens.elevatedFill.toComposeColor(alphaScale = 0.98f)
        isHovered -> tokens.elevatedFill.toComposeColor(alphaScale = 0.94f)
        else -> baseCard
    }
    val rimColor = when {
        accentOverride != null -> accentOverride.copy(alpha = if (isHovered || isPressed) 0.90f else 0.56f)
        isHovered || isPressed -> tokens.accent.toComposeColor(alphaScale = 0.80f)
        else -> tokens.borderColor.toComposeColor(alphaScale = 0.56f)
    }
    val borderWidth = if (accentOverride != null || isHovered || isPressed) {
        (tokens.cardBorderWidthDp + 0.35f).dp
    } else {
        (tokens.cardBorderWidthDp * 0.85f).coerceAtLeast(0.75f).dp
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(resolvedPad),
                verticalArrangement = Arrangement.spacedBy(if (tokens.compactDensity) 6.dp else 8.dp),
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
            verticalArrangement = Arrangement.spacedBy(if (tokens.compactDensity) 6.dp else 8.dp),
            content = content,
        )
    }
}

/**
 * High-contrast anti-glare spatial pill button combining deep smoked-glass fill, SemiBold spatial
 * typography, native PICO OS 6 eye-tracking focus (`SpatialHoverStyle.Default` + 3% gaze lift),
 * pointer hover/press feedback, and Button accessibility semantics for `pico-cli interact`.
 */
@Composable
fun SpatialSpinner(
    modifier: Modifier = Modifier,
    sizeDp: Dp = 15.dp,
    color: Color = LocalSpatialThemeTokens.current.accent.toComposeColor(),
    strokeWidthDp: Dp = 2.2.dp,
) {
    val transition = rememberInfiniteTransition(label = "spatial_spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 820, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spinner_angle",
    )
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
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(tokens.elevatedFill.toComposeColor(alphaScale = 0.96f))
            .border(1.2.dp, tokens.accent.toComposeColor(alphaScale = 0.72f), shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialSpinner(sizeDp = 14.dp, color = tokens.accent.toComposeColor())
        Text(
            text = label,
            color = tokens.primaryText.toComposeColor(),
            style = SpatialTypography.buttonCompact,
            maxLines = 1,
        )
    }
}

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
) {
    val tokens = LocalSpatialThemeTokens.current
    val accent = tokens.accent.toComposeColor()
    val elevated = tokens.elevatedFill.toComposeColor(alphaScale = 0.96f)
    val baseCard = tokens.cardFill.toComposeColor(alphaScale = 0.92f)
    val shape = RoundedCornerShape(tokens.buttonCornerRadiusDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val fillColor = when (variant) {
        GlassButtonVariant.PRIMARY -> accent.copy(alpha = if (isPressed) 0.96f else if (isHovered) 0.90f else 0.86f)
        GlassButtonVariant.SELECTED -> Color(
            red = (elevated.red * 0.64f + accent.red * 0.36f).coerceIn(0f, 1f),
            green = (elevated.green * 0.64f + accent.green * 0.36f).coerceIn(0f, 1f),
            blue = (elevated.blue * 0.64f + accent.blue * 0.36f).coerceIn(0f, 1f),
            alpha = 0.96f,
        )
        GlassButtonVariant.SECONDARY -> if (isHovered || isPressed) {
            elevated.copy(alpha = 0.98f)
        } else {
            elevated.copy(alpha = 0.88f)
        }
        GlassButtonVariant.SUBTLE -> if (isHovered || isPressed) {
            elevated.copy(alpha = 0.94f)
        } else {
            baseCard.copy(alpha = 0.84f)
        }
    }

    val borderColor = when {
        isPressed -> tokens.primaryText.toComposeColor(alphaScale = 0.72f)
        isHovered -> accent.copy(alpha = 0.84f)
        variant == GlassButtonVariant.PRIMARY -> accent.copy(alpha = 0.95f)
        variant == GlassButtonVariant.SELECTED -> accent.copy(alpha = 0.82f)
        variant == GlassButtonVariant.SECONDARY -> tokens.borderColor.toComposeColor(alphaScale = 1.25f)
        else -> tokens.borderColor.toComposeColor(alphaScale = 0.85f)
    }

    val textColor = when (variant) {
        GlassButtonVariant.PRIMARY -> if (tokens.themeId == SpatialUiThemeId.CYBER_HUD) Color(0xFF041418) else Color(0xFFF8FAFC)
        GlassButtonVariant.SELECTED -> tokens.primaryText.toComposeColor()
        GlassButtonVariant.SECONDARY -> tokens.primaryText.toComposeColor()
        GlassButtonVariant.SUBTLE -> if (isHovered) tokens.primaryText.toComposeColor() else tokens.secondaryText.toComposeColor()
    }

    val pressScale = if (isPressed) 0.97f else if (isHovered) 1.02f else 1f
    val tooltipModifier = if (!tooltipText.isNullOrBlank()) {
        Modifier.tooltip(tooltipText, "")
    } else {
        Modifier
    }

    val effectiveEnabled = enabled && !loading
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }
    val gazeRingColor = if (variant == GlassButtonVariant.PRIMARY) {
        Color.White.copy(alpha = 0.95f)
    } else {
        accent.copy(alpha = 0.98f)
    }
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (enabled) 1f else 0.45f
            }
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
            .border(if (isHovered || isPressed || loading || variant == GlassButtonVariant.SELECTED) 1.4.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource, enabled = effectiveEnabled)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = text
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
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 14.dp else 18.dp,
                vertical = if (compact) 8.dp else 10.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                SpatialSpinner(
                    sizeDp = if (compact) 13.dp else 15.dp,
                    color = textColor,
                )
            }
            Text(
                text = text,
                color = textColor,
                style = if (compact) SpatialTypography.buttonCompact else SpatialTypography.button,
                maxLines = 1,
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
) {
    if (options.isEmpty()) return
    val tokens = LocalSpatialThemeTokens.current
    val accent = tokens.accent.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val trackCorner = if (tokens.buttonCornerRadiusDp < 100) (tokens.buttonCornerRadiusDp + 4).dp else 999.dp
    val segCorner = if (tokens.buttonCornerRadiusDp < 100) tokens.buttonCornerRadiusDp.dp else 999.dp
    val trackShape = RoundedCornerShape(trackCorner)
    val segShape = RoundedCornerShape(segCorner)
    val trackBg = Color(
        red = (tokens.panelFill.r * 0.72f).coerceIn(0f, 1f),
        green = (tokens.panelFill.g * 0.72f).coerceIn(0f, 1f),
        blue = (tokens.panelFill.b * 0.72f).coerceIn(0f, 1f),
        alpha = 0.78f,
    )
    val activeFill = Color(
        red = (tokens.elevatedFill.r * 0.74f + accent.red * 0.26f).coerceIn(0f, 1f),
        green = (tokens.elevatedFill.g * 0.74f + accent.green * 0.26f).coerceIn(0f, 1f),
        blue = (tokens.elevatedFill.b * 0.74f + accent.blue * 0.26f).coerceIn(0f, 1f),
        alpha = 0.96f,
    )

    Row(
        modifier = modifier
            .clip(trackShape)
            .background(trackBg)
            .border(0.85.dp, tokens.borderColor.toComposeColor(alphaScale = 0.52f), trackShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val interactionSource = remember(idx) { MutableInteractionSource() }
            val isHovered by interactionSource.collectIsHoveredAsState()
            val hoverGroup = remember(idx) { SpatialHoverEffectGroup.obtain() }
            val segBg by animateColorAsState(
                targetValue = when {
                    selected -> activeFill
                    isHovered -> tokens.elevatedFill.toComposeColor(alphaScale = 0.52f)
                    else -> Color.Transparent
                },
                label = "seg_bg_$idx",
            )
            val segBorder by animateColorAsState(
                targetValue = if (selected) accent.copy(alpha = 0.58f) else Color.Transparent,
                label = "seg_border_$idx",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected || isHovered) {
                    tokens.primaryText.toComposeColor()
                } else {
                    tokens.secondaryText.toComposeColor(alphaScale = 0.92f)
                },
                label = "seg_text_$idx",
            )
            Box(
                modifier = (if (fillWidth) Modifier.weight(1f) else Modifier)
                    .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
                    .spatialInteractiveHover(
                        shape = segShape,
                        enabled = true,
                        hoverStyle = SpatialHoverStyle.Highlight,
                        liftOnGaze = true,
                        gazeScale = 1.04f,
                    )
                    .background(segBg, segShape)
                    .border(if (selected) 1.dp else 0.dp, segBorder, segShape)
                    .hoverable(interactionSource)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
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
                    style = if (compact) SpatialTypography.meta else SpatialTypography.buttonCompact,
                    maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = if (compact) 10.dp else 14.dp,
                        vertical = if (compact) 6.dp else 7.dp,
                    ),
                )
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
) {
    val tokens = LocalSpatialThemeTokens.current
    val accent = tokens.accent.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val shape = RoundedCornerShape(tokens.buttonCornerRadiusDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }

    val fillColor by animateColorAsState(
        targetValue = when {
            isPressed -> accent.copy(alpha = 0.28f)
            active -> accent.copy(alpha = 0.18f)
            isHovered -> Color.White.copy(alpha = 0.11f)
            else -> Color.Transparent
        },
        label = "ghost_fill",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            active -> accent.copy(alpha = 0.52f)
            isHovered -> tokens.borderColor.toComposeColor(alphaScale = 0.75f)
            else -> Color.Transparent
        },
        label = "ghost_border",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            active -> tokens.primaryText.toComposeColor()
            isHovered -> tokens.primaryText.toComposeColor()
            else -> tokens.secondaryText.toComposeColor(alphaScale = 0.96f)
        },
        label = "ghost_text",
    )
    val tooltipModifier = if (!tooltipText.isNullOrBlank()) {
        Modifier.tooltip(tooltipText, "")
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(tooltipModifier)
            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
            .spatialInteractiveHover(
                shape = shape,
                enabled = true,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.06f,
            )
            .background(fillColor, shape)
            .border(if (active || isHovered) 1.dp else 0.dp, borderColor, shape)
            .hoverable(interactionSource)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = contentDesc
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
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
                    .background(accent.copy(alpha = 0.18f), shape)
                    .border(1.8.dp, accent.copy(alpha = 0.92f), shape),
            )
        }
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 10.dp else 12.dp,
                vertical = if (compact) 6.dp else 7.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active && text.length > 2) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
            }
            Text(
                text = text,
                color = textColor,
                style = if (compact) SpatialTypography.meta else SpatialTypography.buttonCompact,
                maxLines = 1,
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
) {
    val tokens = LocalSpatialThemeTokens.current
    val accent = tokens.accent.toComposeColor()
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val rowShape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }

    val trackColor by animateColorAsState(
        targetValue = if (checked) accent.copy(alpha = 0.88f) else Color.White.copy(alpha = 0.16f),
        label = "toggle_track",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        label = "toggle_thumb",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .spatialHoverEffectGroup(hoverGroup.behavior(SpatialHoverEffectGroup.Behavior.TriggerAndResponder))
            .spatialInteractiveHover(
                shape = rowShape,
                enabled = true,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.02f,
            )
            .background(if (isHovered) Color.White.copy(alpha = 0.08f) else Color.Transparent, rowShape)
            .hoverable(interactionSource)
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                contentDescription = title
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Switch,
                onClick = onToggle,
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
                    .background(accent.copy(alpha = 0.11f), rowShape)
                    .border(1.5.dp, accent.copy(alpha = 0.78f), rowShape),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.buttonCompact,
                    maxLines = 1,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = tokens.secondaryText.toComposeColor(),
                        style = SpatialTypography.badge,
                        maxLines = 1,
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
                        color = if (checked) accent else Color.White.copy(alpha = 0.22f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    modifier = Modifier
                        .offset(x = thumbOffset)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color.White),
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
    val tokens = LocalSpatialThemeTokens.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = tokens.secondaryText.toComposeColor(alphaScale = 0.86f),
            style = SpatialTypography.badge,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(0.75.dp)
                .background(tokens.borderColor.toComposeColor(alphaScale = 0.42f)),
        )
    }
}

/**
 * Visual color-swatch theme selector tile (zero heavy box border at rest; crisp accent halo when selected).
 */
@Composable
fun SpatialThemeSwatchItem(
    themeId: SpatialUiThemeId,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    val preview = remember(themeId) { SpatialDesignSystemRegistry.tokensFor(themeId) }
    val previewAccent = preview.accent.toComposeColor()
    val previewFill = preview.panelFill.toComposeColor(alphaScale = 1f)
    val eyeCursorEnabled = LocalEyeGazeCursorEnabled.current
    val shape = RoundedCornerShape(14.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val hoverGroup = remember { SpatialHoverEffectGroup.obtain() }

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
                    isHovered -> Color.White.copy(alpha = 0.08f)
                    else -> Color.White.copy(alpha = 0.03f)
                },
                shape = shape,
            )
            .border(
                width = if (selected) 1.4.dp else 0.75.dp,
                color = if (selected) previewAccent.copy(alpha = 0.85f) else tokens.borderColor.toComposeColor(alphaScale = 0.36f),
                shape = shape,
            )
            .hoverable(interactionSource)
            .semantics(mergeDescendants = true) {
                role = Role.Button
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
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(previewFill)
                    .border(2.2.dp, previewAccent, CircleShape),
            )
            Text(
                text = label,
                color = if (selected) tokens.primaryText.toComposeColor() else tokens.secondaryText.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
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
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(tokens.panelFill.toComposeColor(alphaScale = 0.94f))
            .border(1.1.dp, accent.copy(alpha = 0.65f), shape)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialStatusDot(color = accent, sizeDp = 6.dp)
        Text(
            text = text,
            color = tokens.primaryText.toComposeColor(),
            style = SpatialTypography.badge,
            maxLines = 1,
        )
    }
}

@Composable
fun SpatialProgressBar(
    progress: Float,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0.04f, 1f)
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.14f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(shape)
                .background(accent.copy(alpha = 0.88f)),
        )
    }
}
