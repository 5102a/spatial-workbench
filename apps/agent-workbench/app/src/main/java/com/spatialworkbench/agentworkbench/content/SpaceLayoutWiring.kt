package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpaceReentryUiState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.ReentryDegradeReason
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction

/**
 * Applies a restored workspace action through the reducer and mirrors the existing OS container
 * side effects for auxiliary windows (open/close). Wing, selection and playback actions only
 * touch workspace state.
 */
internal fun dispatchSpaceRestoreAction(
    action: WorkspaceAction,
    dispatch: (WorkspaceAction) -> Unit,
    openWindowContainer: (baseId: String, tag: String) -> Unit,
    closeWindowContainer: (baseId: String) -> Unit,
) {
    dispatch(action)
    when (action) {
        is WorkspaceAction.OpenAuxWindow -> {
            val baseId = action.containerId.substringBefore(":")
            val tag = action.containerId.substringAfter(":", missingDelimiterValue = baseId)
            openWindowContainer(baseId, tag)
        }

        is WorkspaceAction.CloseAuxWindow ->
            closeWindowContainer(action.containerId.substringBefore(":"))

        else -> Unit
    }
}

internal fun formatSpacePlaybackPosition(positionMs: Long, durationMs: Long): String {
    val safeDuration = durationMs.coerceAtLeast(0L)
    val safePosition = positionMs.coerceIn(0L, safeDuration)
    return "${formatSpaceClock(safePosition)} / ${formatSpaceClock(safeDuration)}"
}

private fun formatSpaceClock(totalMs: Long): String {
    val totalSeconds = totalMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "${twoDigits(minutes)}:${twoDigits(seconds)}"
}

private fun twoDigits(value: Long): String = if (value < 10L) "0$value" else value.toString()

internal fun spaceReentryNoticeText(uiState: SpaceReentryUiState, isZh: Boolean): String? {
    val failure = uiState.snapshotLoadFailure
    if (failure != null) {
        val reason = when (failure) {
            SpaceDecodeFailure.EMPTY -> if (isZh) "空快照" else "empty snapshot"
            SpaceDecodeFailure.MALFORMED -> if (isZh) "数据损坏" else "corrupt data"
            SpaceDecodeFailure.UNSUPPORTED_VERSION -> if (isZh) "版本不兼容" else "unsupported version"
            SpaceDecodeFailure.INVALID_STRUCTURE -> if (isZh) "结构不完整" else "incomplete structure"
        }
        return if (isZh) {
            "离开快照不可用（$reason）· 已使用安全默认"
        } else {
            "Saved leave snapshot unavailable ($reason) · using safe defaults"
        }
    }
    return when (uiState.status) {
        null -> null

        ReentryStatus.RESTORED -> {
            val dropped = uiState.droppedWindowCount
            when {
                isZh && dropped > 0 -> "已恢复离开前布局、侧翼与选中对象（跳过 $dropped 个不可用窗口，未自动播放）"
                isZh -> "已恢复离开前布局、侧翼与选中对象（未自动播放）"
                dropped > 0 -> "Restored layout, wings and selection ($dropped unavailable window(s) skipped; auto-play off)"
                else -> "Restored layout, wings and selection (auto-play off)"
            }
        }

        ReentryStatus.OFFLINE_RETAINED -> if (isZh) {
            "离线 · 已保留离开快照，未恢复布局或播放"
        } else {
            "Offline · leave snapshot retained; layout and playback not restored"
        }

        ReentryStatus.PENDING_DECISION_HELD -> if (isZh) {
            "待决定项已保留 · 未自动批准或重放操作"
        } else {
            "Pending decision held · not auto-approved or replayed"
        }

        ReentryStatus.DEGRADED_SAFE_DEFAULT -> {
            val reason = when (uiState.degradedReason) {
                ReentryDegradeReason.SNAPSHOT_INCOMPLETE -> if (isZh) "快照不完整" else "incomplete snapshot"
                ReentryDegradeReason.SNAPSHOT_EXPIRED -> if (isZh) "快照已过期" else "snapshot expired"
                ReentryDegradeReason.NO_VALID_LAYOUT_OBJECTS ->
                    if (isZh) "布局对象不可用" else "layout objects unavailable"

                null -> if (isZh) "未知原因" else "unknown reason"
            }
            if (isZh) "重入已降级到安全默认（$reason）" else "Re-entry degraded to safe defaults ($reason)"
        }
    }
}

@Composable
internal fun SpaceReentryNoticeCard(
    uiState: SpaceReentryUiState,
    strings: WorkbenchStrings,
    modifier: Modifier = Modifier,
) {
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val text = spaceReentryNoticeText(uiState, isZh) ?: return
    val colors = LocalSpatialV2Tokens.current.colors
    val surfaceTokens = LocalSpatialThemeTokens.current
    val accent = when {
        uiState.snapshotLoadFailure != null -> colors.warn
        uiState.status == ReentryStatus.RESTORED -> colors.success
        uiState.status == ReentryStatus.OFFLINE_RETAINED -> colors.muted
        else -> colors.warn
    }
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface.toComposeColor(alphaScale = 0.90f))
            .border(surfaceTokens.panelBorderWidthDp.dp, colors.border.toComposeColor(alphaScale = 0.90f), shape)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
                vertical = SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
    ) {
        SpatialStatusDot(color = accent.toComposeColor(), sizeDp = 8.dp)
        Text(
            text = text,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
    }
}
