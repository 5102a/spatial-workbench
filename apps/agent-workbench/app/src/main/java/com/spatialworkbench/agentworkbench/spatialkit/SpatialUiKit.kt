package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings

fun SpatialColorRgba.toComposeColor(): Color = Color(red = r, green = g, blue = b, alpha = a)

val LocalSpatialThemeTokens = compositionLocalOf {
    SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ALPINE_GLASS)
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
 * Reusable PICO OS 6 frosted-glass container shell enforcing unified 32dp corner radius,
 * adaptive panel tint/border per active SpatialUiThemeId, and optional bottom Augment bar.
 */
@Composable
fun SpatialPanelScaffold(
    modifier: Modifier = Modifier,
    paddingDp: Dp = 20.dp,
    bottomAugmentBar: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(tokens.windowCornerRadiusDp.dp)
    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(shape)
            .background(tokens.panelFill.toComposeColor())
            .border(1.dp, tokens.borderColor.toComposeColor(), shape)
            .padding(paddingDp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
        if (bottomAugmentBar != null) {
            bottomAugmentBar()
        }
    }
}

@Composable
fun SpatialGlassCard(
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
    cornerRadiusDp: Dp = 18.dp,
    contentPaddingDp: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val shape = RoundedCornerShape(cornerRadiusDp)
    val bg = accentOverride?.copy(alpha = 0.18f) ?: tokens.cardFill.toComposeColor()
    val borderColor = accentOverride?.copy(alpha = 0.45f) ?: tokens.borderColor.toComposeColor()
    Column(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .padding(contentPaddingDp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/**
 * Floating PICO OS 6 style Augment capsule dock providing non-destructive one-tap switching
 * between Scene Directions (A/B/C/D), UI skins, and surround layouts without interrupting
 * active Agent, PC Stream, or Cinema sessions.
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(tokens.augmentBarFill.toComposeColor())
            .border(1.dp, tokens.augmentBarBorder.toComposeColor(), pillShape)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SceneDirectionPreset.entries.forEach { dir ->
            val selected = activeDirection == dir
            Button(onClick = { onApplyDirection(dir) }) {
                val prefix = if (selected) "● " else ""
                Text("$prefix${strings.sceneDirectionLabel(dir)}")
            }
        }
        Button(onClick = onCycleLayout) {
            Text("${strings.nextLayoutButton} · ${strings.layoutProfileName(activeLayout)}")
        }
        Button(onClick = onCycleSkin) {
            Text("${strings.nextSkinButton} · ${strings.uiThemeLabel(effectiveTheme)}")
        }
    }
}

@Composable
fun SpatialPrimaryText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    Text(
        text = text,
        color = tokens.primaryText.toComposeColor(),
        style = PicoTheme.typography.titleMedium,
        modifier = modifier,
    )
}

@Composable
fun SpatialSecondaryText(
    text: String,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    Text(
        text = text,
        color = tokens.secondaryText.toComposeColor(),
        style = PicoTheme.typography.labelMedium,
        modifier = modifier,
    )
}
