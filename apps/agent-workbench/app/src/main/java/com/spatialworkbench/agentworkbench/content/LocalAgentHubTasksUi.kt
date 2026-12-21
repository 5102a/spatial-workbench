package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor

/**
 * HUB-02/HUB-04 local non-upstream task list, status details and synthetic artifact placeholders.
 * This section is read-only: it never dispatches tasks, never retries, never opens dialogs and
 * never approves or denies anything. Approvals stay on the top-level [SpatialApprovalHost] /
 * [SpatialApprovalSheet] physical-button path; the sheet state is only shown as a count.
 */
@Composable
fun AgentHubLocalTasksSection(
    strings: WorkbenchStrings,
    approvalSheetState: ApprovalSheetUiState = ApprovalSheetUiState.EMPTY,
    nowUnixMs: Long = System.currentTimeMillis(),
    tasks: List<AgentHubLocalTask>? = null,
    bindings: AgentHubTaskBindingBook? = null,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val effectiveTasks = tasks ?: remember(nowUnixMs) { AgentHubLocalSampleData.syntheticTasks(nowUnixMs) }
    val effectiveBindings = bindings ?: remember { AgentHubLocalSampleData.bindings() }
    val rows = remember(effectiveTasks, effectiveBindings, nowUnixMs) {
        AgentHubLocalTaskProjection.project(effectiveTasks, effectiveBindings, nowUnixMs)
    }
    val pendingCount = approvalSheetState.items.size

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.sectionGapDp.dp),
    ) {
        SpatialSectionHeader(
            if (isZh) {
                "Agent Hub · 本地任务与成果（非上游切片）"
            } else {
                "Agent Hub · Local Tasks & Artifacts (Non-Upstream Slice)"
            },
        )
        SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (isZh) {
                    "本地合成数据；真实目标端记录、语音、工具回执与远端成果返回未接，不伪造回执或成果。"
                } else {
                    "Local synthetic data only; target task records, live voice, tool receipts and remote artifacts are not connected, and no receipts or results are fabricated."
                },
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
            )
            Spacer(modifier = Modifier.height(SpatialDesignTokensV2.spacing.siblingControlsDp.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AgentHubStateTag(
                    text = if (isZh) "本地只读" else "Local read-only",
                    iconName = "lock-simple",
                    colorRole = AgentHubColorRole.MUTED,
                )
                Text(
                    text = if (isZh) {
                        "审批仅经既有审批浮层物理按钮处理；当前待审批 $pendingCount 项，本区不自动批准。"
                    } else {
                        "Approvals stay on the existing physical-button approval sheet; $pendingCount pending now, never auto-approved here."
                    },
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            Spacer(modifier = Modifier.height(SpatialDesignTokensV2.spacing.cardPadSmDp.dp))
            rows.forEach { row ->
                AgentHubLocalTaskRowView(row = row, isZh = isZh)
            }
            Spacer(modifier = Modifier.height(SpatialDesignTokensV2.spacing.cardPadSmDp.dp))
            Text(
                text = if (isZh) "未连接上游（显式标注）" else "Not connected upstream (explicit markers)",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.body,
            )
            AgentHubUpstreamBoundary.entries.forEach { entry ->
                Text(
                    text = "${if (isZh) entry.labelZh else entry.labelEn} · ${entry.marker}",
                    color = colors.warn.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            Text(
                text = if (isZh) {
                    "语音入口沿用既有权限与边界；语音不能批准审批。"
                } else {
                    "Voice ingress keeps its existing permission boundary; voice never approves an approval."
                },
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
            )
        }
    }
}

@Composable
private fun AgentHubLocalTaskRowView(
    row: AgentHubLocalTaskRow,
    isZh: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val task = row.task
    val status = row.status
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardSmDp.dp)
    val displayTitle = task.title.ifBlank {
        if (isZh) "未命名任务（${task.taskId}）" else "Untitled task (${task.taskId})"
    }
    val bindingText = when (val binding = row.binding) {
        is AgentHubTaskBindingResolution.Mapped -> {
            val mapped = binding.binding
            if (isZh) {
                "映射 · 会话 ${mapped.sessionId} · 窗口 ${mapped.windowId} · 归属 ${mapped.owner}"
            } else {
                "Mapping · session ${mapped.sessionId} · window ${mapped.windowId} · owner ${mapped.owner}"
            }
        }
        is AgentHubTaskBindingResolution.Unmapped -> {
            if (isZh) {
                "未映射（安全降级）：不会按标题或索引绑定会话/窗口"
            } else {
                "Unmapped (safe fallback): never bound by title or list index"
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceWarm.toComposeColor(alphaScale = 0.55f))
            .border(1.dp, colors.borderSoft.toComposeColor(alphaScale = 0.9f), shape)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
                vertical = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = displayTitle,
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.cardTitle,
                modifier = Modifier.weight(1f),
            )
            AgentHubStateTag(
                text = AgentHubStateMatrix.taskLabel(status, isZh),
                iconName = status.iconName,
                colorRole = status.colorRole,
            )
        }
        Text(
            text = "${task.taskId} · ${AgentHubStateMatrix.taskDescription(status, isZh)}",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Text(
            text = bindingText,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        if (status == AgentHubAgentStatus.OFFLINE) {
            Text(
                text = if (isZh) "离线快照：不代表在线或进行中。" else "Offline snapshot: never online or running.",
                color = colors.warn.toComposeColor(),
                style = SpatialTypography.badge,
            )
        }
        if (status == AgentHubAgentStatus.EXPIRED) {
            Text(
                text = if (isZh) "时间戳陈旧或已过期：不代表仍在执行或成功。" else "Stale or expired timestamp: not running and not a success.",
                color = colors.warn.toComposeColor(),
                style = SpatialTypography.badge,
            )
        }
        if (task.artifacts.isNotEmpty()) {
            Text(
                text = if (isZh) "成果占位（本地合成，未连接）" else "Artifact placeholders (local synthetic, not connected)",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.body,
            )
            task.artifacts.forEach { artifact ->
                Text(
                    text = "${artifact.title} · ${artifact.marker} · ${artifact.placeholderSummary}",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
        }
    }
}
