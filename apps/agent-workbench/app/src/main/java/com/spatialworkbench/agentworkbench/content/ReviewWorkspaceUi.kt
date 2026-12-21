package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.spatialworkbench.agentworkbench.review.ChangeRequest
import com.spatialworkbench.agentworkbench.review.ReviewDecisionStatus
import com.spatialworkbench.agentworkbench.review.ReviewOrigin
import com.spatialworkbench.agentworkbench.review.ReviewStateFileStore
import com.spatialworkbench.agentworkbench.review.ReviewUiState
import com.spatialworkbench.agentworkbench.review.ReviewWorkspace
import com.spatialworkbench.agentworkbench.review.ReviewWorkspaceUiController
import com.spatialworkbench.agentworkbench.review.SpatialTarget
import com.spatialworkbench.agentworkbench.review.TaskWorkLink
import com.spatialworkbench.agentworkbench.review.VersionComparison
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import java.io.File

/**
 * Minimal REVIEW-01..04 UI entry over [ReviewWorkspaceUiController].
 *
 * All state lives in [ReviewWorkspaceUiController] (which projects [ReviewWorkspace]); Compose only
 * renders the snapshot and forwards explicit user clicks. The panel is a local synthetic review
 * surface: it never auto-approves, publishes, sends externally, deletes or overwrites originals,
 * and renders upstream gaps with explicit `NOT_IMPLEMENTED_UPSTREAM` / `NOT_AVAILABLE_UPSTREAM`
 * labels. Colors come only from v2 design tokens.
 */
@Composable
fun ReviewWorkspacePanel(
    modifier: Modifier = Modifier,
    workspace: ReviewWorkspace? = null,
    store: ReviewStateFileStore? = null,
) {
    val context = LocalContext.current
    val defaultStore = remember(context) {
        ReviewStateFileStore(File(context.filesDir, "review/review_state.json"))
    }
    val resolvedStore = store ?: defaultStore
    val controller = remember(workspace, resolvedStore) {
        createReviewWorkspaceController(workspace = workspace, store = resolvedStore)
    }
    var ui by remember(controller) { mutableStateOf(controller.uiState) }
    val run: (ReviewWorkspaceUiController.() -> Unit) -> Unit = { action ->
        controller.action()
        ui = controller.uiState
    }
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing

    SpatialGlassCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "KR1.8 本地审阅 · 作品/版本/意见/交回/判断",
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                )
                Text(
                    text = "本地合成边界：不自动批准、不发布、不外发、不删除、不覆盖原件；" +
                        "远端下发 ${ui.remoteDispatchStatusLabel}，远端回执 ${ui.remoteReceiptStatusLabel}",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            SpatialStatusTag(
                text = if (ui.selectedVersionId != null) "已选 ${ui.selectedVersionId}" else "未选版本",
                accent = if (ui.selectedVersionId != null) {
                    colors.accent.toComposeColor()
                } else {
                    colors.muted.toComposeColor()
                },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
        ) {
            ReviewCatalogSection(ui = ui, run = run)
            ReviewIssueSection(ui = ui, run = run)
            ReviewChangeRequestSection(ui = ui, run = run)
            ReviewDecisionSection(ui = ui, run = run)
            ReviewBoundarySection(ui = ui)
            ReviewPersistenceSection(ui = ui, run = run)
            ui.notice?.let { notice ->
                Text(
                    text = notice.message,
                    color = if (notice.isError) {
                        colors.danger.toComposeColor()
                    } else {
                        colors.success.toComposeColor()
                    },
                    style = SpatialTypography.meta,
                )
            }
        }
    }
}

/**
 * Builds the panel controller and attempts startup recovery from the local state file exactly
 * once (called from [ReviewWorkspacePanel]'s first composition). Missing or corrupt state degrades
 * to the injected/default catalog with an honest notice instead of throwing or fabricating data.
 */
internal fun createReviewWorkspaceController(
    workspace: ReviewWorkspace? = null,
    store: ReviewStateFileStore? = null,
): ReviewWorkspaceUiController {
    val controller = if (workspace != null) {
        ReviewWorkspaceUiController(workspace = workspace, store = store)
    } else {
        ReviewWorkspaceUiController(store = store)
    }
    controller.reopenFromStore()
    return controller
}

@Composable
private fun ReviewCatalogSection(
    ui: ReviewUiState,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = "REVIEW-01 作品 · 版本 · 来源映射")
    if (ui.works.isEmpty()) {
        Text(
            text = "暂无本地合成作品；远端任务作品尚未接入（NOT_IMPLEMENTED_UPSTREAM）",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
    }
    ui.works.forEach { work ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
        ) {
            Text(
                text = "${work.title}（${work.workId}）",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.buttonCompact,
            )
            work.versions.forEach { version ->
                val selected = version.versionId == ui.selectedVersionId
                val isRemote = version.origin is ReviewOrigin.RemoteTask
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = version.disambiguatedLabel,
                        color = if (selected) colors.accent.toComposeColor() else colors.fg2.toComposeColor(),
                        style = SpatialTypography.meta,
                        modifier = Modifier.weight(1f),
                    )
                    SpatialStatusTag(
                        text = when {
                            isRemote -> ui.remoteDispatchStatusLabel
                            version.availability != com.spatialworkbench.agentworkbench.review.VersionAvailability.AVAILABLE ->
                                version.availability.wireId
                            selected -> "当前"
                            else -> "可切换"
                        },
                        accent = if (selected) colors.accent.toComposeColor() else colors.muted.toComposeColor(),
                    )
                    SpatialGhostIconButton(
                        text = if (selected) "已打开" else "打开",
                        compact = true,
                        active = selected,
                        enabled = !isRemote,
                        onClick = { run { openVersion(work.workId, version.versionId) } },
                    )
                }
            }
        }
    }
    ui.taskLinks.forEach { link ->
        val description = when (link) {
            is TaskWorkLink.LocalTask -> "本地任务 ${link.taskId} → ${link.workId} / ${link.versionId}"
            is TaskWorkLink.RemoteTaskLink ->
                "远端任务 ${link.taskId} 未接入（${ui.remoteDispatchStatusLabel}）"
        }
        Text(
            text = description,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
    }
}

@Composable
private fun ReviewIssueSection(
    ui: ReviewUiState,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = "REVIEW-02 定位意见（时间点 / 区域）")
    if (ui.selectedVersionId == null) {
        Text(
            text = "先打开一个本地合成版本，才能绑定意见",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        return
    }
    val cursor = ui.pausedCursor
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialSegmentedControl(
            options = listOf("时间点", "区域"),
            selectedIndex = if (ui.useRegion) 1 else 0,
            compact = true,
            onSelect = { index -> run { setUseRegion(index == 1) } },
        )
        if (!ui.useRegion) {
            SpatialGhostIconButton(
                text = if (cursor?.isPaused == true) "暂停中" else "继续播放",
                compact = true,
                active = cursor?.isPaused == true,
                onClick = { run { setPaused(cursor?.isPaused != true) } },
            )
            TextField(
                value = cursor?.positionMs?.toString() ?: "0",
                onValueChange = { value ->
                    value.toLongOrNull()?.let { parsed ->
                        run { setCursor(parsed, cursor?.isPaused == true) }
                    }
                },
                placeholder = { Text("ms", color = colors.fg2.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (ui.useRegion) {
        val region = ui.draftRegion
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
        ) {
            val fields = listOf(
                "left" to region.left,
                "top" to region.top,
                "right" to region.right,
                "bottom" to region.bottom,
            )
            fields.forEach { (label, value) ->
                TextField(
                    value = value.toString(),
                    onValueChange = { text ->
                        text.toFloatOrNull()?.let { parsed ->
                            run {
                                updateRegion(
                                    left = if (label == "left") parsed else region.left,
                                    top = if (label == "top") parsed else region.top,
                                    right = if (label == "right") parsed else region.right,
                                    bottom = if (label == "bottom") parsed else region.bottom,
                                )
                            }
                        }
                    },
                    placeholder = { Text(label, color = colors.fg2.toComposeColor()) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = ui.draftText,
            onValueChange = { text -> run { updateDraftText(text) } },
            placeholder = { Text("描述问题，将绑定到当前所选版本", color = colors.fg2.toComposeColor()) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        SpatialGlassButton(
            text = if (ui.editingIssueId == null) "保存意见" else "保存更正",
            variant = GlassButtonVariant.PRIMARY,
            compact = true,
            enabled = ui.canSubmitIssue,
            onClick = { run { submitIssue() } },
        )
        if (ui.editingIssueId != null) {
            SpatialGhostIconButton(
                text = "取消编辑",
                compact = true,
                onClick = { run { cancelEditIssue() } },
            )
        }
    }
    ui.pendingCorrection?.let { pending ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "歧义定位未静默绑定：${pending.error.wireId}；建议 " +
                    (pending.suggestedTimeMs?.let { "${it}ms" }
                        ?: pending.suggestedSpatial?.let { "更正区域" }
                        ?: "无"),
                color = colors.warn.toComposeColor(),
                style = SpatialTypography.meta,
                modifier = Modifier.weight(1f),
            )
            SpatialGhostIconButton(
                text = "应用更正建议",
                compact = true,
                enabled = ui.hasPendingCorrection,
                onClick = { run { applyPendingCorrection() } },
            )
        }
    }
    ui.issueViews.forEach { view ->
        val checked = view.issue.issueId in ui.checkedIssueIds
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = view.issue.text,
                    color = if (view.belongsToSelectedVersion) colors.fg.toComposeColor() else colors.muted.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                val location = view.issue.spatial?.let { spatial ->
                    when (spatial) {
                        is SpatialTarget.Point -> "点 (${spatial.x}, ${spatial.y})"
                        is SpatialTarget.Region ->
                            "区域 (${spatial.left}, ${spatial.top}, ${spatial.right}, ${spatial.bottom})"
                    }
                } ?: "${view.issue.timeMs}ms"
                Text(
                    text = "${view.issue.issueId} · $location · 绑定 ${view.issue.versionId}" +
                        (if (view.belongsToSelectedVersion) " · 当前版本" else " · 非当前版本"),
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.badge,
                )
            }
            SpatialGhostIconButton(
                text = if (ui.editingIssueId == view.issue.issueId) "编辑中" else "更正",
                compact = true,
                enabled = view.belongsToSelectedVersion,
                onClick = { run { startEditIssue(view.issue.issueId) } },
            )
            SpatialGhostIconButton(
                text = if (checked) "已加入交回" else "加入交回",
                compact = true,
                active = checked,
                enabled = view.belongsToSelectedVersion,
                onClick = { run { toggleIssueChecked(view.issue.issueId) } },
            )
        }
    }
}

@Composable
private fun ReviewChangeRequestSection(
    ui: ReviewUiState,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = "REVIEW-03 交回修改（幂等）与前后两版对照")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextField(
            value = ui.roundId,
            onValueChange = { value -> run { updateRoundId(value) } },
            placeholder = { Text("轮次 roundId", color = colors.fg2.toComposeColor()) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        SpatialGlassButton(
            text = "交回修改（本地）",
            variant = GlassButtonVariant.PRIMARY,
            compact = true,
            enabled = ui.canSubmitChangeRequest,
            onClick = { run { submitChangeRequest() } },
        )
    }
    ui.changeRequests.forEach { request ->
        Text(
            text = requestSummary(request),
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
    }
    if (ui.attachCandidates.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ui.attachCandidates.forEach { entry ->
                SpatialGhostIconButton(
                    text = "对照 ${entry.disambiguatedLabel}",
                    compact = true,
                    onClick = { run { attachTargetVersion(entry.versionId) } },
                )
            }
        }
    }
    ui.comparison?.let { comparison -> ComparisonSummary(comparison) }
}

private fun requestSummary(request: ChangeRequest): String =
    "${request.requestId} · ${request.roundId} · ${request.status.wireId} · 源 ${request.sourceVersionId} · " +
        "目标 ${request.targetVersionId ?: "未绑定"} · 下发 ${request.remoteDispatchStatus.name} · " +
        "回执 ${request.remoteReceiptStatus.name}"

@Composable
private fun ComparisonSummary(comparison: VersionComparison) {
    val colors = LocalSpatialV2Tokens.current.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
    ) {
        Text(
            text = "前 ${comparison.beforeVersionId} → 后 ${comparison.afterVersionId} · " +
                "时长 ${comparison.durationBeforeMs}ms → ${comparison.durationAfterMs}ms",
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Text(
            text = "对齐 ${comparison.timeAlignment.wireId} · 变化样本 ${comparison.changedSampleIndices.size}/" +
                "${comparison.sampleCount}（${comparison.changedSampleIndices.joinToString(",")}） · " +
                "尺寸变化=${comparison.widthChanged || comparison.heightChanged} · " +
                "帧数变化=${comparison.frameCountChanged} · digest ${comparison.digest.take(16)}",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
        comparison.alignmentNotice?.let { notice ->
            Text(
                text = notice,
                color = colors.warn.toComposeColor(),
                style = SpatialTypography.meta,
            )
        }
    }
}

@Composable
private fun ReviewDecisionSection(
    ui: ReviewUiState,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = "REVIEW-04 人工最终判断（绑定所选版本）")
    if (ui.selectedVersionId == null) {
        Text(
            text = "未选版本：待看/需修改/通过均不可用",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        return
    }
    val decision = ui.decision
    Text(
        text = "当前版本 ${ui.selectedVersionId} 的判断：${decision.status.name} · " +
            "来源 ${decision.actor?.name ?: "无"} · 修订 ${decision.revision}" +
            (decision.note?.let { " · 备注 $it" } ?: ""),
        color = colors.fg.toComposeColor(),
        style = SpatialTypography.meta,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialGhostIconButton(
            text = if (ui.decisionConfirmation) "已确认：人工显式判断" else "确认由人工显式判断",
            compact = true,
            active = ui.decisionConfirmation,
            onClick = { run { updateDecisionConfirmation(!ui.decisionConfirmation) } },
        )
        TextField(
            value = ui.decisionNote,
            onValueChange = { value -> run { updateDecisionNote(value) } },
            placeholder = { Text("人工备注（可选）", color = colors.fg2.toComposeColor()) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialGlassButton(
            text = "标记需修改",
            compact = true,
            enabled = ui.canMarkNeedsChanges,
            onClick = { run { confirmDecision(ReviewDecisionStatus.NEEDS_CHANGES) } },
        )
        SpatialGlassButton(
            text = "标记通过",
            variant = GlassButtonVariant.PRIMARY,
            compact = true,
            enabled = ui.canApprove,
            onClick = { run { confirmDecision(ReviewDecisionStatus.APPROVED) } },
        )
        Text(
            text = "换版不继承判断；不触发发布/外发/删除/覆盖原件",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ReviewBoundarySection(ui: ReviewUiState) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = "不可用操作（显式未接入）")
    ui.unavailableActions.forEach { action ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGlassButton(
                text = "${action.label}（不可用）",
                compact = true,
                enabled = action.enabled,
                onClick = {},
            )
            Text(
                text = action.reason,
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.badge,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ReviewPersistenceSection(
    ui: ReviewUiState,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialGlassButton(
            text = "保存本地审阅状态",
            compact = true,
            enabled = ui.saveAvailable,
            onClick = { run { saveToStore() } },
        )
        SpatialGlassButton(
            text = "重新打开本地审阅状态",
            compact = true,
            enabled = ui.saveAvailable,
            onClick = { run { reopenFromStore() } },
        )
        Text(
            text = "仅写专用审阅状态文件，不触碰原始媒体",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
            modifier = Modifier.weight(1f),
        )
    }
    if (!ui.saveAvailable) {
        Text(
            text = "本地状态文件未配置；保存/重开不可用",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
    }
}
