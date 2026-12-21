package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text

/**
 * WP-02B unified error/status banner with three severities, long-text wrapping and recoverable
 * actions. Severity is encoded by a text label and ASCII marker in addition to the WP-01 status
 * color token, so color is never the only carrier. The header is merged into one accessibility
 * node that includes the full message and action labels; long messages are never truncated.
 *
 * Pinned-actions layout (m6): the header/message viewport is capped at
 * [SpatialErrorBannerSpec.MESSAGE_VIEWPORT_MAX_HEIGHT_DP] and scrolls vertically when needed,
 * while the action row is laid out below it in the non-scrolling root column, so actions remain
 * pinned and reachable for long messages without truncating the message text. The composable
 * routes action clicks through [SpatialErrorBannerActionHandler].
 */
enum class SpatialErrorBannerSeverity(
    val wireId: String,
    val label: String,
    val marker: String,
    val colorRole: String,
) {
    SUCCESS("success", "Success", "OK", "success"),
    WARNING("warning", "Warning", "!", "warn"),
    ERROR("error", "Error", "X", "danger"),
}

enum class SpatialErrorActionKind(val wireId: String) {
    RETRY("retry"),
    CANCEL("cancel"),
    ROLLBACK("rollback"),
}

data class SpatialErrorBannerAction(
    val kind: SpatialErrorActionKind,
    val label: String,
    val enabled: Boolean = true,
) {
    init {
        require(label.isNotBlank()) { "Action label must not be blank" }
    }
}

data class SpatialErrorBannerModel(
    val severity: SpatialErrorBannerSeverity,
    val title: String,
    val message: String,
    val actions: List<SpatialErrorBannerAction> = emptyList(),
) {
    init {
        require(title.isNotBlank()) { "Banner title must not be blank" }
    }
}

data class SpatialErrorBannerLayoutPolicy(
    val messageMaxLines: Int,
    val actionsPinned: Boolean,
    val messageViewportMaxHeightDp: Int,
)

object SpatialErrorBannerSpec {
    const val MESSAGE_MAX_LINES: Int = Int.MAX_VALUE
    const val ACTIONS_PINNED: Boolean = true
    const val MESSAGE_VIEWPORT_MAX_HEIGHT_DP: Int = 200
    const val LONG_MESSAGE_THRESHOLD_CHARS: Int = 160
    const val BADGE_VERTICAL_PAD_DP: Int = 3

    const val BORDER_ALPHA: Float = 0.72f
    const val BADGE_BG_ALPHA: Float = 0.18f
    const val ACTION_ENABLED_BG_ALPHA: Float = 0.14f
    const val ACTION_DISABLED_BG_ALPHA: Float = 0.06f
    const val ACTION_ENABLED_BORDER_ALPHA: Float = 0.72f
    const val ACTION_DISABLED_BORDER_ALPHA: Float = 0.30f

    /** Action buttons use the mobile touch-target height from [SpatialControlScaleV2.SM]. */
    val actionButtonHeightDp: Int get() = SpatialControlScaleV2.SM.mobileHeightDp

    fun severityColor(
        severity: SpatialErrorBannerSeverity,
        theme: SpatialDesignThemeV2,
    ): SpatialColorTokenV2 {
        val colors = SpatialDesignTokensV2.themeFor(theme).colors
        return when (severity) {
            SpatialErrorBannerSeverity.SUCCESS -> colors.success
            SpatialErrorBannerSeverity.WARNING -> colors.warn
            SpatialErrorBannerSeverity.ERROR -> colors.danger
        }
    }

    fun layoutPolicy(): SpatialErrorBannerLayoutPolicy = SpatialErrorBannerLayoutPolicy(
        messageMaxLines = MESSAGE_MAX_LINES,
        actionsPinned = ACTIONS_PINNED,
        messageViewportMaxHeightDp = MESSAGE_VIEWPORT_MAX_HEIGHT_DP,
    )

    fun isLongMessage(model: SpatialErrorBannerModel): Boolean =
        model.message.length > LONG_MESSAGE_THRESHOLD_CHARS

    fun canInvoke(model: SpatialErrorBannerModel, kind: SpatialErrorActionKind): Boolean =
        model.actions.any { action -> action.kind == kind && action.enabled }

    fun accessibilityDescription(model: SpatialErrorBannerModel): String = buildString {
        append(model.severity.label)
        append(": ")
        append(model.title)
        if (model.message.isNotBlank()) {
            append(". ")
            append(model.message)
        }
        if (model.actions.isNotEmpty()) {
            append(". Actions: ")
            append(
                model.actions.joinToString(", ") { action ->
                    if (action.enabled) action.label else "${action.label} (disabled)"
                },
            )
        }
    }
}

/**
 * Invokes an enabled action once through the host callback. Disabled or unknown actions are
 * ignored so a stale UI cannot fire an action after it has been disabled. [SpatialErrorBanner]
 * routes every action button click through this handler.
 */
class SpatialErrorBannerActionHandler(
    private val model: SpatialErrorBannerModel,
    private val onAction: (SpatialErrorActionKind) -> Unit,
) {
    fun invoke(kind: SpatialErrorActionKind): Boolean {
        if (!SpatialErrorBannerSpec.canInvoke(model, kind)) return false
        onAction(kind)
        return true
    }
}

@Composable
fun SpatialErrorBanner(
    model: SpatialErrorBannerModel,
    modifier: Modifier = Modifier,
    theme: SpatialDesignThemeV2 = SpatialDesignTokensV2.defaultTheme,
    onAction: (SpatialErrorActionKind) -> Unit = {},
) {
    val colors = SpatialDesignTokensV2.themeFor(theme).colors
    val accent = SpatialErrorBannerSpec.severityColor(model.severity, theme)
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp)
    val policy = SpatialErrorBannerSpec.layoutPolicy()
    val description = SpatialErrorBannerSpec.accessibilityDescription(model)
    val actionHandler = SpatialErrorBannerActionHandler(model, onAction)
    val siblingGap = SpatialDesignTokensV2.spacing.siblingControlsDp.dp
    val inlineGap = SpatialDesignTokensV2.spacing.inlineIconTextDp.dp

    val titleStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.cardTitle.fontSizeSp.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.cardTitle.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.cardTitle.lineHeightMultiplier
            ).sp,
    )
    val bodyStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.body.fontSizeSp.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.body.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.body.lineHeightMultiplier
            ).sp,
    )
    val metaStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.caption.fontSizeSp.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.caption.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.caption.lineHeightMultiplier
            ).sp,
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface.rgba.toComposeColor())
            .border(
                width = 1.dp,
                color = accent.rgba.toComposeColor(alphaScale = SpatialErrorBannerSpec.BORDER_ALPHA),
                shape = shape,
            )
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
                vertical = siblingGap,
            ),
        verticalArrangement = Arrangement.spacedBy(siblingGap),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = policy.messageViewportMaxHeightDp.dp)
                .verticalScroll(rememberScrollState())
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                },
            verticalArrangement = Arrangement.spacedBy(inlineGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(inlineGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp))
                        .background(
                            accent.rgba.toComposeColor(
                                alphaScale = SpatialErrorBannerSpec.BADGE_BG_ALPHA,
                            ),
                        )
                        .border(
                            width = 1.dp,
                            color = accent.rgba.toComposeColor(
                                alphaScale = SpatialErrorBannerSpec.BORDER_ALPHA,
                            ),
                            shape = RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp),
                        )
                        .padding(
                            horizontal = inlineGap,
                            vertical = SpatialErrorBannerSpec.BADGE_VERTICAL_PAD_DP.dp,
                        ),
                ) {
                    Text(
                        text = "${model.severity.marker} · ${model.severity.label}",
                        color = accent.rgba.toComposeColor(),
                        style = metaStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    modifier = Modifier.weight(1f),
                    text = model.title,
                    color = colors.fg.rgba.toComposeColor(),
                    style = titleStyle,
                )
            }
            if (model.message.isNotBlank()) {
                Text(
                    text = model.message,
                    color = colors.fg2.rgba.toComposeColor(),
                    style = bodyStyle,
                    maxLines = policy.messageMaxLines,
                )
            }
        }

        if (model.actions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(siblingGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                model.actions.forEach { action ->
                    ErrorBannerActionButton(
                        action = action,
                        accent = accent,
                        theme = theme,
                        onClick = { actionHandler.invoke(action.kind) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorBannerActionButton(
    action: SpatialErrorBannerAction,
    accent: SpatialColorTokenV2,
    theme: SpatialDesignThemeV2,
    onClick: () -> Unit,
) {
    val colors = SpatialDesignTokensV2.themeFor(theme).colors
    val control = SpatialControlScaleV2.SM
    val shape = RoundedCornerShape(control.cornerRadiusDp.dp)
    val textColor = if (action.enabled) colors.fg else colors.muted
    val borderColor = if (action.enabled) accent else colors.muted
    val backgroundAlpha = if (action.enabled) {
        SpatialErrorBannerSpec.ACTION_ENABLED_BG_ALPHA
    } else {
        SpatialErrorBannerSpec.ACTION_DISABLED_BG_ALPHA
    }
    val borderAlpha = if (action.enabled) {
        SpatialErrorBannerSpec.ACTION_ENABLED_BORDER_ALPHA
    } else {
        SpatialErrorBannerSpec.ACTION_DISABLED_BORDER_ALPHA
    }
    val buttonStyle = TextStyle(
        fontSize = SpatialDesignTokensV2.typographyAndroidPico.control.fontSizeSp.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = (
            SpatialDesignTokensV2.typographyAndroidPico.control.fontSizeSp *
                SpatialDesignTokensV2.typographyAndroidPico.control.lineHeightMultiplier
            ).sp,
    )
    Box(
        modifier = Modifier
            .heightIn(min = SpatialErrorBannerSpec.actionButtonHeightDp.dp)
            .clip(shape)
            .background(borderColor.rgba.toComposeColor(alphaScale = backgroundAlpha))
            .border(
                width = 1.dp,
                color = borderColor.rgba.toComposeColor(alphaScale = borderAlpha),
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = action.label
            }
            .clickable(enabled = action.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = control.horizontalPaddingDp.dp, vertical = 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = action.label,
            color = textColor.rgba.toComposeColor(),
            style = buttonStyle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
