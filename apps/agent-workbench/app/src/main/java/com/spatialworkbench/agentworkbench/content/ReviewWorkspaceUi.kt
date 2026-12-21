package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.review.ReviewDecisionStatus
import com.spatialworkbench.agentworkbench.review.ReviewOrigin
import com.spatialworkbench.agentworkbench.review.ReviewStateFileStore
import com.spatialworkbench.agentworkbench.review.ReviewUiState
import com.spatialworkbench.agentworkbench.review.ReviewWorkspace
import com.spatialworkbench.agentworkbench.review.ReviewWorkspaceCopy
import com.spatialworkbench.agentworkbench.review.ReviewWorkspaceCopySpec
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
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2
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
    strings: WorkbenchStrings,
    modifier: Modifier = Modifier,
    workspace: ReviewWorkspace? = null,
    store: ReviewStateFileStore? = null,
) {
    val context = LocalContext.current
    val defaultStore = remember(context) {
        ReviewStateFileStore(File(context.filesDir, "review/review_state.json"))
    }
    val resolvedStore = store ?: defaultStore
    val language = strings.language
    val copy = remember(language) { ReviewWorkspaceCopySpec.copyFor(language) }
    val controller = remember(workspace, resolvedStore) {
        createReviewWorkspaceController(
            workspace = workspace,
            store = resolvedStore,
            language = language,
        )
    }
    var ui by remember(controller) { mutableStateOf(controller.uiState) }
    val run: (ReviewWorkspaceUiController.() -> Unit) -> Unit = { action ->
        controller.action()
        ui = controller.uiState
    }
    LaunchedEffect(language) {
        controller.setLanguage(language)
        ui = controller.uiState
    }
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing

    SpatialGlassCard(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val compactLayout =
                SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value) == SpatialWidthClassV2.COMPACT
            val statusText = ui.selectedVersionId?.let { copy.selectedVersionTag(it) } ?: copy.noVersionSelected
            val statusAccent = if (ui.selectedVersionId != null) {
                colors.accent.toComposeColor()
            } else {
                colors.muted.toComposeColor()
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                if (compactLayout) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(spacing.inlineIconTextDp.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = copy.panelTitle,
                                color = colors.fg.toComposeColor(),
                                style = SpatialTypography.cardTitle,
                            )
                            Text(
                                text = copy.boundarySummary(
                                    remoteDispatch = ui.remoteDispatchStatusLabel,
                                    remoteReceipt = ui.remoteReceiptStatusLabel,
                                ),
                                color = colors.fg2.toComposeColor(),
                                style = SpatialTypography.meta,
                            )
                        }
                        SpatialStatusTag(text = statusText, accent = statusAccent)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = copy.panelTitle,
                                color = colors.fg.toComposeColor(),
                                style = SpatialTypography.cardTitle,
                            )
                            Text(
                                text = copy.boundarySummary(
                                    remoteDispatch = ui.remoteDispatchStatusLabel,
                                    remoteReceipt = ui.remoteReceiptStatusLabel,
                                ),
                                color = colors.fg2.toComposeColor(),
                                style = SpatialTypography.meta,
                            )
                        }
                        SpatialStatusTag(text = statusText, accent = statusAccent)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
                ) {
                    ReviewCatalogSection(ui = ui, copy = copy, run = run, compact = compactLayout)
                    ReviewIssueSection(ui = ui, copy = copy, run = run, compact = compactLayout)
                    ReviewChangeRequestSection(ui = ui, copy = copy, run = run, compact = compactLayout)
                    ReviewDecisionSection(ui = ui, copy = copy, run = run, compact = compactLayout)
                    ReviewBoundarySection(ui = ui, copy = copy, compact = compactLayout)
                    ReviewPersistenceSection(ui = ui, copy = copy, run = run, compact = compactLayout)
                    ui.notice?.let { notice ->
                        Text(
                            text = notice.message,
                            color = when {
                                notice.isError -> colors.danger.toComposeColor()
                                notice.isWarning -> colors.warn.toComposeColor()
                                else -> colors.success.toComposeColor()
                            },
                            style = SpatialTypography.meta,
                        )
                    }
                }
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
    language: ResolvedLanguage = ResolvedLanguage.ZH_CN,
): ReviewWorkspaceUiController {
    val controller = if (workspace != null) {
        ReviewWorkspaceUiController(workspace = workspace, store = store, language = language)
    } else {
        ReviewWorkspaceUiController(store = store, language = language)
    }
    controller.reopenFromStore()
    return controller
}

@Composable
private fun ReviewCatalogSection(
    ui: ReviewUiState,
    copy: ReviewWorkspaceCopy,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
    compact: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = copy.sectionCatalogTitle)
    if (ui.works.isEmpty()) {
        Text(
            text = copy.emptyCatalogNotice,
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
                text = copy.workTitle(work.title, work.workId),
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.buttonCompact,
            )
            work.versions.forEach { version ->
                val selected = version.versionId == ui.selectedVersionId
                val isRemote = version.origin is ReviewOrigin.RemoteTask
                val statusText = when {
                    isRemote -> ui.remoteDispatchStatusLabel
                    version.availability != com.spatialworkbench.agentworkbench.review.VersionAvailability.AVAILABLE ->
                        version.availability.wireId
                    selected -> copy.statusCurrent
                    else -> copy.statusSwitchable
                }
                val statusAccent = if (selected) colors.accent.toComposeColor() else colors.muted.toComposeColor()
                val versionLabelColor = if (selected) colors.accent.toComposeColor() else colors.fg2.toComposeColor()
                if (compact) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
                    ) {
                        Text(
                            text = version.disambiguatedLabel,
                            color = versionLabelColor,
                            style = SpatialTypography.meta,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f, fill = false)) {
                                SpatialStatusTag(text = statusText, accent = statusAccent)
                            }
                            SpatialGhostIconButton(
                                text = if (selected) copy.statusOpened else copy.statusOpen,
                                compact = true,
                                active = selected,
                                enabled = !isRemote,
                                onClick = { run { openVersion(work.workId, version.versionId) } },
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = version.disambiguatedLabel,
                            color = versionLabelColor,
                            style = SpatialTypography.meta,
                            modifier = Modifier.weight(1f),
                        )
                        SpatialStatusTag(text = statusText, accent = statusAccent)
                        SpatialGhostIconButton(
                            text = if (selected) copy.statusOpened else copy.statusOpen,
                            compact = true,
                            active = selected,
                            enabled = !isRemote,
                            onClick = { run { openVersion(work.workId, version.versionId) } },
                        )
                    }
                }
            }
        }
    }
    ui.taskLinks.forEach { link ->
        val description = when (link) {
            is TaskWorkLink.LocalTask -> copy.localTaskLink(link.taskId, link.workId, link.versionId)
            is TaskWorkLink.RemoteTaskLink ->
                copy.remoteTaskLink(link.taskId, ui.remoteDispatchStatusLabel)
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
    copy: ReviewWorkspaceCopy,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
    compact: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = copy.sectionIssueTitle)
    if (ui.selectedVersionId == null) {
        Text(
            text = copy.issueNoVersionHint,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        return
    }
    val cursor = ui.pausedCursor
    if (compact) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            SpatialSegmentedControl(
                options = listOf(copy.issueOptionTime, copy.issueOptionRegion),
                selectedIndex = if (ui.useRegion) 1 else 0,
                compact = true,
                onSelect = { index -> run { setUseRegion(index == 1) } },
            )
            if (!ui.useRegion) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialGhostIconButton(
                        text = if (cursor?.isPaused == true) copy.issueCursorPaused else copy.issueCursorResume,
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
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialSegmentedControl(
                options = listOf(copy.issueOptionTime, copy.issueOptionRegion),
                selectedIndex = if (ui.useRegion) 1 else 0,
                compact = true,
                onSelect = { index -> run { setUseRegion(index == 1) } },
            )
            if (!ui.useRegion) {
                SpatialGhostIconButton(
                    text = if (cursor?.isPaused == true) copy.issueCursorPaused else copy.issueCursorResume,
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
    }
    if (ui.useRegion) {
        val region = ui.draftRegion
        val fields = listOf(
            Triple("left", copy.regionLeft, region.left),
            Triple("top", copy.regionTop, region.top),
            Triple("right", copy.regionRight, region.right),
            Triple("bottom", copy.regionBottom, region.bottom),
        )
        val updateRegionField: (String, Float) -> Unit = { key, parsed ->
            run {
                updateRegion(
                    left = if (key == "left") parsed else region.left,
                    top = if (key == "top") parsed else region.top,
                    right = if (key == "right") parsed else region.right,
                    bottom = if (key == "bottom") parsed else region.bottom,
                )
            }
        }
        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
            ) {
                fields.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
                    ) {
                        pair.forEach { (key, label, value) ->
                            TextField(
                                value = value.toString(),
                                onValueChange = { text ->
                                    text.toFloatOrNull()?.let { parsed -> updateRegionField(key, parsed) }
                                },
                                placeholder = { Text(label, color = colors.fg2.toComposeColor()) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
            ) {
                fields.forEach { (key, label, value) ->
                    TextField(
                        value = value.toString(),
                        onValueChange = { text ->
                            text.toFloatOrNull()?.let { parsed -> updateRegionField(key, parsed) }
                        },
                        placeholder = { Text(label, color = colors.fg2.toComposeColor()) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
    if (compact) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            TextField(
                value = ui.draftText,
                onValueChange = { text -> run { updateDraftText(text) } },
                placeholder = { Text(copy.issueDraftPlaceholder, color = colors.fg2.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGlassButton(
                    text = if (ui.editingIssueId == null) copy.issueSaveButton else copy.issueUpdateButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    enabled = ui.canSubmitIssue,
                    onClick = { run { submitIssue() } },
                )
                if (ui.editingIssueId != null) {
                    SpatialGhostIconButton(
                        text = copy.issueCancelEditButton,
                        compact = true,
                        onClick = { run { cancelEditIssue() } },
                    )
                }
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = ui.draftText,
                onValueChange = { text -> run { updateDraftText(text) } },
                placeholder = { Text(copy.issueDraftPlaceholder, color = colors.fg2.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            SpatialGlassButton(
                text = if (ui.editingIssueId == null) copy.issueSaveButton else copy.issueUpdateButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                enabled = ui.canSubmitIssue,
                onClick = { run { submitIssue() } },
            )
            if (ui.editingIssueId != null) {
                SpatialGhostIconButton(
                    text = copy.issueCancelEditButton,
                    compact = true,
                    onClick = { run { cancelEditIssue() } },
                )
            }
        }
    }
    ui.pendingCorrection?.let { pending ->
        val suggestion = pending.suggestedTimeMs?.let { "${it}ms" }
            ?: pending.suggestedSpatial?.let { copy.issueSuggestionRegion }
            ?: copy.issueSuggestionNone
        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            ) {
                Text(
                    text = copy.pendingCorrectionMessage(pending.error.wireId, suggestion),
                    color = colors.warn.toComposeColor(),
                    style = SpatialTypography.meta,
                    modifier = Modifier.fillMaxWidth(),
                )
                SpatialGhostIconButton(
                    text = copy.issueApplySuggestionButton,
                    compact = true,
                    enabled = ui.hasPendingCorrection,
                    onClick = { run { applyPendingCorrection() } },
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = copy.pendingCorrectionMessage(pending.error.wireId, suggestion),
                    color = colors.warn.toComposeColor(),
                    style = SpatialTypography.meta,
                    modifier = Modifier.weight(1f),
                )
                SpatialGhostIconButton(
                    text = copy.issueApplySuggestionButton,
                    compact = true,
                    enabled = ui.hasPendingCorrection,
                    onClick = { run { applyPendingCorrection() } },
                )
            }
        }
    }
    ui.issueViews.forEach { view ->
        val checked = view.issue.issueId in ui.checkedIssueIds
        val location = view.issue.spatial?.let { spatial ->
            when (spatial) {
                is SpatialTarget.Point -> copy.locationPoint(spatial.x, spatial.y)
                is SpatialTarget.Region ->
                    copy.locationRegion(spatial.left, spatial.top, spatial.right, spatial.bottom)
            }
        } ?: "${view.issue.timeMs}ms"
        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = view.issue.text,
                        color = if (view.belongsToSelectedVersion) colors.fg.toComposeColor() else colors.muted.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    Text(
                        text = copy.issueMeta(
                            issueId = view.issue.issueId,
                            location = location,
                            versionId = view.issue.versionId,
                            isCurrentVersion = view.belongsToSelectedVersion,
                        ),
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.badge,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialGhostIconButton(
                        text = if (ui.editingIssueId == view.issue.issueId) copy.issueEditActive else copy.issueEdit,
                        compact = true,
                        enabled = view.belongsToSelectedVersion,
                        onClick = { run { startEditIssue(view.issue.issueId) } },
                    )
                    SpatialGhostIconButton(
                        text = if (checked) copy.issueChecked else copy.issueCheck,
                        compact = true,
                        active = checked,
                        enabled = view.belongsToSelectedVersion,
                        onClick = { run { toggleIssueChecked(view.issue.issueId) } },
                    )
                }
            }
        } else {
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
                    Text(
                        text = copy.issueMeta(
                            issueId = view.issue.issueId,
                            location = location,
                            versionId = view.issue.versionId,
                            isCurrentVersion = view.belongsToSelectedVersion,
                        ),
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.badge,
                    )
                }
                SpatialGhostIconButton(
                    text = if (ui.editingIssueId == view.issue.issueId) copy.issueEditActive else copy.issueEdit,
                    compact = true,
                    enabled = view.belongsToSelectedVersion,
                    onClick = { run { startEditIssue(view.issue.issueId) } },
                )
                SpatialGhostIconButton(
                    text = if (checked) copy.issueChecked else copy.issueCheck,
                    compact = true,
                    active = checked,
                    enabled = view.belongsToSelectedVersion,
                    onClick = { run { toggleIssueChecked(view.issue.issueId) } },
                )
            }
        }
    }
}

@Composable
private fun ReviewChangeRequestSection(
    ui: ReviewUiState,
    copy: ReviewWorkspaceCopy,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
    compact: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = copy.sectionChangeRequestTitle)
    if (compact) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            TextField(
                value = ui.roundId,
                onValueChange = { value -> run { updateRoundId(value) } },
                placeholder = { Text(copy.changeRequestRoundPlaceholder, color = colors.fg2.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SpatialGlassButton(
                text = copy.changeRequestSubmitButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                enabled = ui.canSubmitChangeRequest,
                onClick = { run { submitChangeRequest() } },
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = ui.roundId,
                onValueChange = { value -> run { updateRoundId(value) } },
                placeholder = { Text(copy.changeRequestRoundPlaceholder, color = colors.fg2.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            SpatialGlassButton(
                text = copy.changeRequestSubmitButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                enabled = ui.canSubmitChangeRequest,
                onClick = { run { submitChangeRequest() } },
            )
        }
    }
    ui.changeRequests.forEach { request ->
        Text(
            text = copy.changeRequestSummary(request),
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
    }
    if (ui.attachCandidates.isNotEmpty()) {
        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
            ) {
                ui.attachCandidates.forEach { entry ->
                    SpatialGhostIconButton(
                        text = copy.compareTargetButton(entry.disambiguatedLabel),
                        compact = true,
                        onClick = { run { attachTargetVersion(entry.versionId) } },
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ui.attachCandidates.forEach { entry ->
                    SpatialGhostIconButton(
                        text = copy.compareTargetButton(entry.disambiguatedLabel),
                        compact = true,
                        onClick = { run { attachTargetVersion(entry.versionId) } },
                    )
                }
            }
        }
    }
    ui.comparison?.let { comparison -> ComparisonSummary(comparison, copy) }
}

@Composable
private fun ComparisonSummary(comparison: VersionComparison, copy: ReviewWorkspaceCopy) {
    val colors = LocalSpatialV2Tokens.current.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
    ) {
        Text(
            text = copy.comparisonHeader(comparison),
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Text(
            text = copy.comparisonDetails(comparison),
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
        copy.comparisonAlignmentNotice(comparison)?.let { notice ->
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
    copy: ReviewWorkspaceCopy,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
    compact: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = copy.sectionDecisionTitle)
    val selectedVersionId = ui.selectedVersionId
    if (selectedVersionId == null) {
        Text(
            text = copy.decisionNoVersion,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        return
    }
    val decision = ui.decision
    Text(
        text = copy.decisionSummary(
            versionId = selectedVersionId,
            statusName = decision.status.name,
            actorName = decision.actor?.name,
            revision = decision.revision,
            note = decision.note,
        ),
        color = colors.fg.toComposeColor(),
        style = SpatialTypography.meta,
    )
    if (compact) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            SpatialGhostIconButton(
                text = if (ui.decisionConfirmation) copy.decisionConfirmActive else copy.decisionConfirm,
                compact = true,
                active = ui.decisionConfirmation,
                onClick = { run { updateDecisionConfirmation(!ui.decisionConfirmation) } },
            )
            TextField(
                value = ui.decisionNote,
                onValueChange = { value -> run { updateDecisionNote(value) } },
                placeholder = { Text(copy.decisionNotePlaceholder, color = colors.fg2.toComposeColor()) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGlassButton(
                    text = copy.decisionMarkNeedsChanges,
                    compact = true,
                    enabled = ui.canMarkNeedsChanges,
                    onClick = { run { confirmDecision(ReviewDecisionStatus.NEEDS_CHANGES) } },
                    modifier = Modifier.weight(1f),
                )
                SpatialGlassButton(
                    text = copy.decisionApprove,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    enabled = ui.canApprove,
                    onClick = { run { confirmDecision(ReviewDecisionStatus.APPROVED) } },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = copy.decisionBoundaryNote,
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.badge,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGhostIconButton(
                text = if (ui.decisionConfirmation) copy.decisionConfirmActive else copy.decisionConfirm,
                compact = true,
                active = ui.decisionConfirmation,
                onClick = { run { updateDecisionConfirmation(!ui.decisionConfirmation) } },
            )
            TextField(
                value = ui.decisionNote,
                onValueChange = { value -> run { updateDecisionNote(value) } },
                placeholder = { Text(copy.decisionNotePlaceholder, color = colors.fg2.toComposeColor()) },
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
                text = copy.decisionMarkNeedsChanges,
                compact = true,
                enabled = ui.canMarkNeedsChanges,
                onClick = { run { confirmDecision(ReviewDecisionStatus.NEEDS_CHANGES) } },
            )
            SpatialGlassButton(
                text = copy.decisionApprove,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                enabled = ui.canApprove,
                onClick = { run { confirmDecision(ReviewDecisionStatus.APPROVED) } },
            )
            Text(
                text = copy.decisionBoundaryNote,
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.badge,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ReviewBoundarySection(
    ui: ReviewUiState,
    copy: ReviewWorkspaceCopy,
    compact: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialSectionHeader(title = copy.sectionBoundaryTitle)
    ui.unavailableActions.forEach { action ->
        if (compact) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            ) {
                SpatialGlassButton(
                    text = copy.unavailableActionText(action.label),
                    compact = true,
                    enabled = action.enabled,
                    onClick = {},
                )
                Text(
                    text = action.reason,
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.badge,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGlassButton(
                    text = copy.unavailableActionText(action.label),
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
}

@Composable
private fun ReviewPersistenceSection(
    ui: ReviewUiState,
    copy: ReviewWorkspaceCopy,
    run: (ReviewWorkspaceUiController.() -> Unit) -> Unit,
    compact: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    if (compact) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGlassButton(
                    text = copy.sectionPersistenceSave,
                    compact = true,
                    enabled = ui.saveAvailable,
                    onClick = { run { saveToStore() } },
                    modifier = Modifier.weight(1f),
                )
                SpatialGlassButton(
                    text = copy.sectionPersistenceReopen,
                    compact = true,
                    enabled = ui.saveAvailable,
                    onClick = { run { reopenFromStore() } },
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = copy.persistenceNote,
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.badge,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGlassButton(
                text = copy.sectionPersistenceSave,
                compact = true,
                enabled = ui.saveAvailable,
                onClick = { run { saveToStore() } },
            )
            SpatialGlassButton(
                text = copy.sectionPersistenceReopen,
                compact = true,
                enabled = ui.saveAvailable,
                onClick = { run { reopenFromStore() } },
            )
            Text(
                text = copy.persistenceNote,
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.badge,
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (!ui.saveAvailable) {
        Text(
            text = copy.persistenceUnavailableHint,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
    }
}
