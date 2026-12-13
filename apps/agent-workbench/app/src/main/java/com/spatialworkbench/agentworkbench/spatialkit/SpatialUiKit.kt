package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.Material
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings

fun SpatialColorRgba.toComposeColor(alphaScale: Float = 1f): Color =
    Color(red = r, green = g, blue = b, alpha = (a * alphaScale).coerceIn(0f, 1f))

val LocalSpatialThemeTokens = compositionLocalOf {
    SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ALPINE_GLASS)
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
    content: @Composable () -> Unit,
) {
    val tokens = remember(themeId) { SpatialDesignSystemRegistry.tokensFor(themeId) }
    CompositionLocalProvider(LocalSpatialThemeTokens provides tokens) {
        content()
    }
}

/**
 * Flagship PICO OS 6 translucent frosted-glass container shell combining hardware
 * `backgroundMaterial` blur, diagonal specular glass sheen, 32dp corner radius, and optional
 * floating bottom Augment capsule dock.
 */
@Composable
fun SpatialPanelScaffold(
    modifier: Modifier = Modifier,
    paddingDp: Dp = 22.dp,
    bottomAugmentBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(tokens.windowCornerRadiusDp.dp)
    val baseTint = tokens.panelFill.toComposeColor(alphaScale = 0.62f)
    val panelBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.14f),
            baseTint,
            tokens.panelFill.toComposeColor(alphaScale = 0.78f),
        ),
    )
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.46f),
            tokens.borderColor.toComposeColor(alphaScale = 0.65f),
            Color.White.copy(alpha = 0.12f),
        ),
    )
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(shape)
            .backgroundMaterial(true, Material.Regular)
            .background(panelBrush)
            .border(1.2.dp, borderBrush, shape)
            .padding(paddingDp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
        if (bottomAugmentBar != null) {
            bottomAugmentBar()
        }
    }
}

/**
 * Airy frosted-glass interior card with subtle top-left specular sheen and crisp hairline rim.
 */
@Composable
fun SpatialGlassCard(
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
    cornerRadiusDp: Dp = 20.dp,
    contentPaddingDp: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(cornerRadiusDp)
    val fillBrush = if (accentOverride != null) {
        Brush.linearGradient(
            colors = listOf(
                accentOverride.copy(alpha = 0.22f),
                tokens.cardFill.toComposeColor(alphaScale = 0.50f),
            ),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.12f),
                tokens.cardFill.toComposeColor(alphaScale = 0.46f),
            ),
        )
    }
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            (accentOverride ?: Color.White).copy(alpha = 0.40f),
            tokens.borderColor.toComposeColor(alphaScale = 0.45f),
            Color.White.copy(alpha = 0.08f),
        ),
    )
    Column(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .border(1.dp, rimBrush, shape)
            .padding(contentPaddingDp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/**
 * Custom translucent glass pill button replacing PICO SDK's heavy opaque black Button so
 * controls stay luminous, airy, and readable over frosted glass surfaces while publishing
 * standard Button accessibility semantics for `pico-cli interact`.
 */
@Composable
fun SpatialGlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: GlassButtonVariant = GlassButtonVariant.SECONDARY,
    compact: Boolean = false,
) {
    val tokens = LocalSpatialThemeTokens.current
    val accent = tokens.accent.toComposeColor()
    val shape = RoundedCornerShape(999.dp)

    val fillBrush = when (variant) {
        GlassButtonVariant.PRIMARY -> Brush.linearGradient(
            colors = listOf(
                accent.copy(alpha = 0.92f),
                accent.copy(alpha = 0.72f),
            ),
        )
        GlassButtonVariant.SELECTED -> Brush.linearGradient(
            colors = listOf(
                accent.copy(alpha = 0.36f),
                Color.White.copy(alpha = 0.14f),
            ),
        )
        GlassButtonVariant.SECONDARY -> Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.16f),
                Color.White.copy(alpha = 0.07f),
            ),
        )
        GlassButtonVariant.SUBTLE -> Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.09f),
                Color.White.copy(alpha = 0.04f),
            ),
        )
    }

    val borderColor = when (variant) {
        GlassButtonVariant.PRIMARY -> Color.White.copy(alpha = 0.55f)
        GlassButtonVariant.SELECTED -> accent.copy(alpha = 0.85f)
        GlassButtonVariant.SECONDARY -> Color.White.copy(alpha = 0.26f)
        GlassButtonVariant.SUBTLE -> Color.White.copy(alpha = 0.14f)
    }

    val textColor = when (variant) {
        GlassButtonVariant.PRIMARY -> Color.White
        GlassButtonVariant.SELECTED -> Color.White
        GlassButtonVariant.SECONDARY -> tokens.primaryText.toComposeColor()
        GlassButtonVariant.SUBTLE -> tokens.secondaryText.toComposeColor()
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .border(1.dp, borderColor, shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = text
            }
            .clickable(onClick = onClick)
            .padding(
                horizontal = if (compact) 12.dp else 16.dp,
                vertical = if (compact) 7.dp else 9.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = textColor,
            style = if (compact) PicoTheme.typography.labelMedium else PicoTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
fun SpatialStatusDot(
    color: Color,
    sizeDp: Dp = 10.dp,
) {
    Box(
        modifier = Modifier
            .size(sizeDp + 6.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.26f)),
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
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.20f))
            .border(1.dp, accent.copy(alpha = 0.52f), shape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialStatusDot(color = accent, sizeDp = 6.dp)
        Text(
            text = text,
            color = Color.White,
            style = PicoTheme.typography.labelSmall,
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
            .background(Color.White.copy(alpha = 0.12f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(shape)
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(accent.copy(alpha = 0.72f), accent),
                    ),
                ),
        )
    }
}

/**
 * Floating PICO OS 6 style translucent Augment capsule dock providing non-destructive one-tap
 * switching between Scene Directions (A/B/C/D), surround layouts, and UI glass skins.
 */
@Composable
fun SpatialAugmentBar(
    activeDirection: SceneDirectionPreset?,
    effectiveTheme: SpatialUiThemeId,
    activeLayout: SpatialLayoutProfile,
    strings: WorkbenchStrings,
    onApplyDirection: (SceneDirectionPreset) -> Unit,
    onCycleLayout: () -> Unit,
    onCycleSkin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    val pillShape = RoundedCornerShape(999.dp)
    val barBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.14f),
            tokens.augmentBarFill.toComposeColor(alphaScale = 0.64f),
        ),
    )
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.44f),
            tokens.augmentBarBorder.toComposeColor(alphaScale = 0.62f),
            Color.White.copy(alpha = 0.14f),
        ),
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(barBrush)
            .border(1.dp, rimBrush, pillShape)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SceneDirectionPreset.entries.forEach { dir ->
            val selected = activeDirection == dir
            SpatialGlassButton(
                text = strings.sceneDirectionLabel(dir),
                onClick = { onApplyDirection(dir) },
                variant = if (selected) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
            )
        }
        SpatialGlassButton(
            text = "${strings.nextLayoutButton} · ${strings.layoutProfileName(activeLayout)}",
            onClick = onCycleLayout,
            variant = GlassButtonVariant.SUBTLE,
            compact = true,
        )
        SpatialGlassButton(
            text = "${strings.nextSkinButton} · ${strings.uiThemeLabel(effectiveTheme)}",
            onClick = onCycleSkin,
            variant = GlassButtonVariant.SUBTLE,
            compact = true,
        )
    }
}
