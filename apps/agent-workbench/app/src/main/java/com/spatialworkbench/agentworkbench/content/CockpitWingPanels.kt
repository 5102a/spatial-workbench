package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.spatialkit.AetherPairedHostSummary
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpaceReentryUiState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingTask
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialProgressBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSpinner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeSwatchItem
import com.spatialworkbench.agentworkbench.spatialkit.SpatialToggleRow
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.spatialkit.openPicoInteractionModeDialog
import com.spatialworkbench.agentworkbench.spatialkit.openPicoSystemEnvironmentPicker
import com.spatialworkbench.agentworkbench.spatialkit.spatialInteractiveHover
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceWorkspaceBridge
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Serene overhead ambient ornament pill anchored above HomePage via PICO OS 6 Augment.
 * Zero extra button boxes — shows live space & agent health at a glance; pinch to open Control Center.
 */
@Composable
fun FlagshipTopStatusPill(
    summary: AppRuntimeSummary,
    activePack: EnvironmentPackSpec,
    activeStageMode: StageImmersionMode?,
    effectiveTheme: SpatialUiThemeId,
    loadingTask: SpatialLoadingTask?,
    strings: WorkbenchStrings,
    onOpenControlCenter: () -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val healthColor = appHealthAccent(summary.health, colors)
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardPillDp.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val controlCenterDesc = if (isZh) "打开空间控制中心" else "Open Spatial Control Center"
    Row(
        modifier = Modifier
            .spatialInteractiveHover(
                shape = shape,
                enabled = true,
                hoverStyle = SpatialHoverStyle.Highlight,
                liftOnGaze = true,
                gazeScale = 1.03f,
            )
            .backgroundMaterial(true, Material.Thick)
            .background(colors.surface.toComposeColor(alphaScale = 0.90f))
            .border(
                width = if (loadingTask != null) 1.2.dp else 0.85.dp,
                color = if (loadingTask != null) {
                    colors.accent.toComposeColor(alphaScale = 0.82f)
                } else {
                    colors.border.toComposeColor(alphaScale = 0.62f)
                },
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = controlCenterDesc
            }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onOpenControlCenter,
            )
            .padding(horizontal = spacing.scaleDp[3].dp, vertical = spacing.siblingControlsDp.dp),
        horizontalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loadingTask != null) {
            SpatialSpinner(sizeDp = 14.dp, color = colors.accent.toComposeColor())
            Text(
                text = if (isZh) loadingTask.labelZh else loadingTask.labelEn,
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.buttonCompact,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            SpatialStatusDot(color = healthColor, sizeDp = 7.dp)
            val envTitle = when (activeStageMode) {
                null -> if (isZh) "PICO 系统环境" else "PICO System Env"
                StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
                else -> strings.environmentPackName(activePack)
            }
            Text(
                text = "$envTitle · ${strings.uiThemeLabel(effectiveTheme)}",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.buttonCompact,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "· ${if (isZh) "运行" else "Active"} ${summary.runningAgents} · ${if (isZh) "待批" else "Pending"} ${summary.pendingApprovals}",
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Co-depth curved side-wing panel hinged directly on HomePage's Left/Right border axis
 * with full window controls: swap module, detach into a free-floating PICO OS WindowContainer,
 * or close this individual wing independently.
 */
@Composable
fun FlagshipWingSlotPanel(
    side: WingSlotSide,
    module: WingSlotModule,
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    aetherHost: AetherPairedHostSummary,
    loadingTask: SpatialLoadingTask?,
    strings: WorkbenchStrings,
    spaceReentry: SpaceReentryUiState = SpaceReentryUiState(),
    onSelectScene: (String) -> Unit,
    onSelectTheme: (SpatialUiThemeId) -> Unit,
    onSelectTopology: (WorkspaceWindowTopology) -> Unit,
    onSelectCurveProfile: (SpatialLayoutProfile) -> Unit,
    onOpenAuxWindow: (String) -> Unit,
    onApproveAgent: (String) -> Unit,
    onDetachWindow: () -> Unit,
    onCloseWing: () -> Unit,
    wingWidthDp: Int = state.effectiveWingWidthDp,
    fillContainerWidth: Boolean = false,
    docked: Boolean = true,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    // PICO outer-window corner radius and border width stay on the platform surface tokens.
    val surfaceTokens = LocalSpatialThemeTokens.current
    val effectiveCorner = if (surfaceTokens.compactDensity) {
        SpatialDesignTokensV2.radii.cardLgDp.dp
    } else {
        surfaceTokens.windowCornerRadiusDp.dp
    }
    val shape = RoundedCornerShape(effectiveCorner)
    val isZh = strings.language == ResolvedLanguage.ZH_CN

    val containerModifier = if (fillContainerWidth) {
        Modifier.fillMaxSize()
    } else {
        Modifier
            .width(wingWidthDp.coerceIn(280, 520).dp)
            .fillMaxHeight()
    }

    Column(
        modifier = containerModifier
            .clip(shape)
            .backgroundMaterial(true, Material.Thick)
            .background(colors.surface.toComposeColor(alphaScale = 0.96f))
            .border(surfaceTokens.panelBorderWidthDp.dp, colors.border.toComposeColor(alphaScale = 0.92f), shape)
            .padding(spacing.scaleDp[3].dp),
        verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (module == WingSlotModule.ENVIRONMENT_CONTROLS) {
                    if (isZh) "空间配置" else "Space Config"
                } else {
                    strings.wingModuleLabel(module)
                },
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.sectionTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.scaleDp.first().dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGhostIconButton(
                    text = "⇄",
                    compact = true,
                    tooltipText = strings.swapSlotButton,
                    contentDesc = strings.swapSlotButton,
                    onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.CycleWingSlot(side)) },
                )
                SpatialGhostIconButton(
                    text = if (docked) "↗" else "↙",
                    compact = true,
                    tooltipText = if (docked) {
                        if (isZh) "弹出独立窗" else "Detach Window"
                    } else {
                        if (isZh) "吸附回舱" else "Re-dock Wing"
                    },
                    contentDesc = if (docked) {
                        if (isZh) "弹出独立窗" else "Detach Window"
                    } else {
                        if (isZh) "吸附回舱" else "Re-dock Wing"
                    },
                    onClick = onDetachWindow,
                )
                SpatialGhostIconButton(
                    text = "✕",
                    compact = true,
                    tooltipText = if (isZh) {
                        if (side == WingSlotSide.LEFT) "关闭左窗" else "关闭右窗"
                    } else {
                        if (side == WingSlotSide.LEFT) "Close Left" else "Close Right"
                    },
                    contentDesc = if (isZh) {
                        if (side == WingSlotSide.LEFT) "关闭左窗" else "关闭右窗"
                    } else {
                        if (side == WingSlotSide.LEFT) "Close Left" else "Close Right"
                    },
                    onClick = onCloseWing,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
        ) {
            SpaceReentryNoticeCard(
                uiState = spaceReentry,
                strings = strings,
            )
            when (module) {
                WingSlotModule.AGENT_QUEUE -> AgentQueueWingContent(state, strings, onApproveAgent)
                WingSlotModule.ENVIRONMENT_CONTROLS -> ThreeAxisConfigWingContent(
                    state = state,
                    activePack = activePack,
                    loadingTask = loadingTask,
                    strings = strings,
                    onSelectScene = onSelectScene,
                    onSelectTheme = onSelectTheme,
                    onSelectTopology = onSelectTopology,
                    onSelectCurveProfile = onSelectCurveProfile,
                )
                WingSlotModule.PC_STREAM_PREVIEW -> PcStreamPreviewWingContent(
                    side = side,
                    state = state,
                    aetherHost = aetherHost,
                    strings = strings,
                    onOpenAuxWindow = onOpenAuxWindow,
                )
                WingSlotModule.CINEMA_NOW_PLAYING -> CinemaNowPlayingWingContent(state, strings, onOpenAuxWindow)
                WingSlotModule.TELEMETRY_SUMMARY -> TelemetrySummaryWingContent(state, activePack, strings, onOpenAuxWindow)
            }
        }
    }
}

@Composable
private fun AgentQueueWingContent(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    onApprove: (String) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    state.agents.forEach { agent ->
        val accent = agentStatusAccent(agent.status, colors)
        val progress = when (agent.status) {
            AgentSessionStatus.RUNNING -> 0.78f
            AgentSessionStatus.AWAITING_APPROVAL -> 0.62f
            AgentSessionStatus.COMPLETED -> 1.0f
            AgentSessionStatus.IDLE -> 0.22f
        }
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            accentOverride = if (agent.id == state.activeAgentId) accent else null,
            onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(agent.id)) },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.agentName(agent),
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                )
                SpatialStatusTag(
                    text = strings.agentStatusLabel(agent.status),
                    accent = accent,
                )
            }
            Text(
                text = strings.agentSummary(agent),
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            SpatialProgressBar(progress = progress, accent = accent)
            if (agent.status == AgentSessionStatus.AWAITING_APPROVAL) {
                SpatialGlassButton(
                    text = strings.approveButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = { onApprove(agent.id) },
                )
            }
        }
    }
}

/**
 * Calm visionOS Quick Controls Wing:
 * Replaces the old 20-button box soup with serene toggle rows, unified segmented controls,
 * and visual theme swatches while preserving 100% of environment, interaction, arc, and theme controls.
 */
@Composable
private fun ThreeAxisConfigWingContent(
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    loadingTask: SpatialLoadingTask?,
    strings: WorkbenchStrings,
    onSelectScene: (String) -> Unit,
    onSelectTheme: (SpatialUiThemeId) -> Unit,
    onSelectTopology: (WorkspaceWindowTopology) -> Unit,
    onSelectCurveProfile: (SpatialLayoutProfile) -> Unit,
) {
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val context = LocalContext.current
    val isMrMode = state.activeStageMode == StageImmersionMode.MIXED

    // 1. Space & Native System Environment
    SpatialSectionHeader(title = if (isZh) "空间与环境" else "SPACE & ENVIRONMENT")
    SpatialToggleRow(
        title = if (isZh) "MR 实景透视" else "MR Passthrough",
        subtitle = if (isZh) "现实与虚拟工作台融合" else "Blend with real room",
        checked = isMrMode,
        onToggle = {
            if (isMrMode) {
                onSelectScene("pico_shared_space")
            } else {
                onSelectScene(EnvironmentPackRegistry.ID_MR_PASSTHROUGH)
            }
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
    ) {
        SpatialGhostIconButton(
            text = if (isZh) "PICO 系统壁纸 ↗" else "System Env ↗",
            active = !isMrMode,
            compact = true,
            modifier = Modifier.weight(1f),
            onClick = { onSelectScene("pico_system_env_picker") },
        )
        SpatialGhostIconButton(
            text = if (isZh) "原生 3D 射线 ↗" else "OS 3D Ray ↗",
            compact = true,
            modifier = Modifier.weight(1f),
            onClick = { openPicoInteractionModeDialog(context) },
        )
    }

    // 2. Interaction Preferences
    SpatialSectionHeader(title = if (isZh) "交互体验" else "INTERACTION")
    SpatialToggleRow(
        title = if (isZh) "实时眼动光标" else "Live Eye Reticle",
        subtitle = if (isZh) "90Hz 注视聚焦指示" else "90Hz gaze focus ring",
        checked = state.eyeGazeCursorEnabled,
        onToggle = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleEyeGazeCursor) },
    )
    SpatialToggleRow(
        title = if (isZh) "长按捏合右键" else "Long-Pinch Right Click",
        subtitle = if (isZh) "短捏左键 · 0.42s 右键" else "Tap left · Hold right",
        checked = state.longPinchRightClickEnabled,
        onToggle = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleLongPinchRightClick) },
    )
    SpatialToggleRow(
        title = if (isZh) "顶部宽幅仪表" else "Overhead Dashboard",
        checked = state.expandedTopDeck,
        onToggle = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleExpandedTopDeck) },
    )

    // 3. Curved Cockpit Ergonomics (Arc & Wing Width via Segmented Controls)
    SpatialSectionHeader(title = if (isZh) "包围弧度与宽度" else "COCKPIT GEOMETRY")
    val arcValues = listOf(16f, 22f, 28f)
    val arcIdx = arcValues.indices.minByOrNull { kotlin.math.abs(state.effectiveWingCurveDegrees - arcValues[it]) } ?: 1
    SpatialSegmentedControl(
        options = listOf("16°", "22°", "28°"),
        selectedIndex = arcIdx,
        compact = true,
        fillWidth = true,
        modifier = Modifier.fillMaxWidth(),
        onSelect = { idx ->
            SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingCurveDegrees(arcValues[idx]))
        },
    )
    val widthValues = listOf(300, 360, 440)
    val widthIdx = widthValues.indices.minByOrNull { kotlin.math.abs(state.effectiveWingWidthDp - widthValues[it]) } ?: 1
    SpatialSegmentedControl(
        options = if (isZh) listOf("紧凑", "标准", "宽翼") else listOf("Slim", "Std", "Wide"),
        selectedIndex = widthIdx,
        compact = true,
        fillWidth = true,
        modifier = Modifier.fillMaxWidth(),
        onSelect = { idx ->
            SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingWidthDp(widthValues[idx]))
        },
    )

    // 4. Visual Component Theme Swatches
    SpatialSectionHeader(title = if (isZh) "空间主题" else "VISUAL THEME")
    SpatialUiThemeId.entries.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            pair.forEach { themeId ->
                SpatialThemeSwatchItem(
                    themeId = themeId,
                    label = strings.uiThemeLabel(themeId),
                    selected = state.effectiveUiTheme == themeId,
                    modifier = Modifier.weight(1f),
                    onClick = { onSelectTheme(themeId) },
                )
            }
        }
    }
}

@Composable
private fun PcStreamPreviewWingContent(
    side: WingSlotSide,
    state: WorkspaceState,
    aetherHost: AetherPairedHostSummary,
    strings: WorkbenchStrings,
    onOpenAuxWindow: (String) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    // Multi-window side-wing live 16:9 stream surface (can run alongside the main center stream or AI deck!)
    EmbeddedAetherDesktopDeck(
        slotId = if (side == WingSlotSide.LEFT) "cockpit_pc_left_wing" else "cockpit_pc_right_wing",
        compact = true,
        strings = strings,
        onPopOutWindow = { onOpenAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 200.dp, max = 250.dp),
    )
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isZh) "副屏串流控制" else "Side Stream Control",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.cardTitle,
            )
            SpatialStatusDot(
                color = if (aetherHost.connected) colors.success.toComposeColor() else colors.accentCyan.toComposeColor(),
                sizeDp = 8.dp,
            )
        }
        Text(
            text = if (isZh) {
                "支持与主屏并排多窗口串流；点下方可切为主屏 16:9 全屏串流或弹出独立窗"
            } else {
                "Runs side-by-side in this curved wing or switch to full 16:9 center deck"
            },
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            SpatialGlassButton(
                text = if (isZh) "送至主屏" else "Send Main",
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.SetCenterDeckModule(com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule.PC_STREAM_FULL)) },
            )
            SpatialGlassButton(
                text = if (isZh) "再开独立窗" else "+ Window",
                variant = GlassButtonVariant.SECONDARY,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { onOpenAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR) },
            )
        }
    }
}

@Composable
private fun CinemaNowPlayingWingContent(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    onOpenAuxWindow: (String) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val cinema = state.cinemaState
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = cinema.activeTitle,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
        )
        Text(
            text = "${cinema.aspectRatio.label} · ${if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff}",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        SpacePlaybackPositionLine(state = state, isZh = isZh)
        Row(horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp)) {
            SpatialGlassButton(
                text = if (cinema.isPlaying) strings.pauseButton else strings.playButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(isPlaying = !it.isPlaying) },
                    )
                },
            )
            SpatialGlassButton(
                text = strings.openCinemaWindow,
                variant = GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = { onOpenAuxWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR) },
            )
        }
    }
}

@Composable
private fun SpacePlaybackPositionLine(
    state: WorkspaceState,
    isZh: Boolean,
) {
    val checkpoint = SpaceWorkspaceBridge.capturePlayback(state) ?: return
    val colors = LocalSpatialV2Tokens.current.colors
    Text(
        text = "${if (isZh) "播放位置" else "Playback"} ${formatSpacePlaybackPosition(checkpoint.positionMs, checkpoint.durationMs)}",
        color = colors.fg2.toComposeColor(),
        style = SpatialTypography.meta,
    )
}

@Composable
private fun TelemetrySummaryWingContent(
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
    onOpenAuxWindow: (String) -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (isZh) "空间状态与侧翼调节" else "Space & Wing Tuning",
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
        )
        Text(
            text = "${strings.environmentPackName(activePack)} · ${strings.uiThemeLabel(state.effectiveUiTheme)}",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Text(
            text = "${if (isZh) "弧度" else "Arc"} ${state.effectiveWingCurveDegrees.toInt()}° · ${if (isZh) "侧翼宽" else "Wing"} ${state.effectiveWingWidthDp}dp",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        val arcValues = listOf(16f, 22f, 28f)
        val arcIdx = arcValues.indices.minByOrNull { kotlin.math.abs(state.effectiveWingCurveDegrees - arcValues[it]) } ?: 1
        SpatialSegmentedControl(
            options = listOf("16°", "22°", "28°"),
            selectedIndex = arcIdx,
            compact = true,
            fillWidth = true,
            modifier = Modifier.fillMaxWidth(),
            onSelect = { idx ->
                SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingCurveDegrees(arcValues[idx]))
            },
        )
        val widthValues = listOf(300, 360, 440)
        val widthIdx = widthValues.indices.minByOrNull { kotlin.math.abs(state.effectiveWingWidthDp - widthValues[it]) } ?: 1
        SpatialSegmentedControl(
            options = if (isZh) listOf("紧凑", "标准", "宽翼") else listOf("Slim", "Std", "Wide"),
            selectedIndex = widthIdx,
            compact = true,
            fillWidth = true,
            modifier = Modifier.fillMaxWidth(),
            onSelect = { idx ->
                SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingWidthDp(widthValues[idx]))
            },
        )
    }

    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (isZh) "沉浸观影控制" else "Cinema Quick Control",
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
        )
        Text(
            text = "${state.cinemaState.activeTitle} · ${state.cinemaState.aspectRatio.label}",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        SpacePlaybackPositionLine(state = state, isZh = isZh)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            SpatialGlassButton(
                text = if (state.cinemaState.isPlaying) strings.pauseButton else strings.playButton,
                variant = GlassButtonVariant.PRIMARY,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateCinemaState { it.copy(isPlaying = !it.isPlaying) },
                    )
                },
            )
            SpatialGlassButton(
                text = if (isZh) "切至巨幕" else "Theater",
                variant = GlassButtonVariant.SECONDARY,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.CINEMA_MONITOR),
                    )
                },
            )
        }
    }

    SpatialGlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (isZh) "扩展自由窗口" else "Floating Windows",
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
        )
        Text(
            text = if (isZh) "需要额外自由摆放时可按需弹出独立窗" else "Pop out extra windows freely in 3D space",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
        ) {
            SpatialGlassButton(
                text = strings.openDashboardWindow,
                variant = GlassButtonVariant.SECONDARY,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { onOpenAuxWindow(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR) },
            )
            SpatialGlassButton(
                text = strings.openCinemaWindow,
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { onOpenAuxWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR) },
            )
        }
    }
}

/**
 * Independent native PICO OS 6 WindowContainer host for a detached Left or Right Wing panel.
 * Supports free 3D repositioning, resizing, native OS close, and 1-click re-docking back onto
 * the curved cockpit hinge.
 */
@Composable
fun DetachedWingWindow(side: WingSlotSide) {
    val context = LocalContext.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val loadingTask by SpatialWorkspaceStore.loadingTask.collectAsState()
    val aetherHost by SpatialWorkspaceStore.aetherHost.collectAsState()
    val spaceReentry by SpatialWorkspaceStore.spaceReentry.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val navigator = LocalSpatialNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val module = if (side == WingSlotSide.LEFT) state.leftWingModule else state.rightWingModule
    val activePack = remember(state.activeStageMode, state.activeEnvironmentPackId, state.environmentPacks) {
        if (state.activeStageMode == StageImmersionMode.MIXED) {
            EnvironmentPackRegistry.findById(EnvironmentPackRegistry.ID_MR_PASSTHROUGH, state.environmentPacks)
        } else {
            state.activeEnvironmentPack
        }
    }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        FlagshipWingSlotPanel(
            side = side,
            module = module,
            state = state,
            activePack = activePack,
            aetherHost = aetherHost,
            loadingTask = loadingTask,
            strings = strings,
            spaceReentry = spaceReentry,
            fillContainerWidth = true,
            docked = false,
            onSelectScene = { packId ->
                if (packId == "pico_system_env_picker" || packId == "pico_shared_space") {
                    SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                    coroutineScope.launch { navigator.closeStage() }
                    if (packId == "pico_system_env_picker") {
                        openPicoSystemEnvironmentPicker(context)
                    }
                    return@FlagshipWingSlotPanel
                }
                val previousMode = state.activeStageMode
                val targetPack = state.environmentPacks.firstOrNull { it.id == packId } ?: return@FlagshipWingSlotPanel
                val targetMode = if (targetPack.sourceType == EnvironmentPackSourceType.PASSTHROUGH) {
                    StageImmersionMode.MIXED
                } else {
                    StageImmersionMode.FULL
                }
                val taskId = "scene:$packId"
                SpatialWorkspaceStore.beginLoading(
                    id = taskId,
                    labelZh = if (targetMode == StageImmersionMode.MIXED) "正在切换 MR 实景透视…" else "正在加载全景场景 · ${targetPack.nameZh}…",
                    labelEn = if (targetMode == StageImmersionMode.MIXED) "Switching to MR Passthrough…" else "Loading Scene · ${targetPack.nameEn}…",
                )
                val sceneState = SpatialWorkspaceStore.switchSpaceScene(
                    targetSceneId = packId,
                    pendingDecision = SpatialWorkspaceStore.pendingSpaceDecision(),
                )
                SpatialWorkspaceStore.dispatch(WorkspaceAction.SwitchSceneOnly(packId))
                SpatialWorkspaceStore.spaceSceneActions(sceneState).forEach { sceneAction ->
                    dispatchSpaceRestoreAction(
                        action = sceneAction,
                        dispatch = { SpatialWorkspaceStore.dispatch(it) },
                        openWindowContainer = { baseId, tag ->
                            navigator.openWindowContainer(baseId, tag, restoreWindowBundle(baseId, tag))
                        },
                        closeWindowContainer = { baseId, tag ->
                            navigator.closeWindowContainer(baseId, windowRestoreCloseTag(baseId, tag))
                        },
                    )
                }
                val style = if (targetMode == StageImmersionMode.MIXED) StageStyle.Mixed else StageStyle.Full
                val stageId = if (targetMode == StageImmersionMode.MIXED) WorkspaceContainerId.MR_MIXED_STAGE else WorkspaceContainerId.IMMERSIVE_STAGE
                coroutineScope.launch {
                    try {
                        delay(56)
                        if (previousMode != null && previousMode != targetMode) {
                            navigator.closeStage()
                            delay(220)
                        }
                        if (previousMode != targetMode) {
                            val result = navigator.openStage(stageId, style, upperLimbRenderMode = UpperLimbRenderMode.Visible)
                            if (result !is OpenStageResult.Allowed) {
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                            }
                        }
                    } finally {
                        if (targetMode == StageImmersionMode.MIXED || SpatialWorkspaceStore.state.value.activeStageMode != StageImmersionMode.FULL) {
                            SpatialWorkspaceStore.endLoading(taskId)
                        }
                    }
                }
            },
            onSelectTheme = { themeId -> SpatialWorkspaceStore.dispatch(WorkspaceAction.SetUiThemeOverride(themeId)) },
            onSelectTopology = { topo -> SpatialWorkspaceStore.dispatch(WorkspaceAction.ApplyLayoutTopology(topo)) },
            onSelectCurveProfile = { profile -> SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectLayoutProfile(profile)) },
            onOpenAuxWindow = { cid ->
                if (cid == WorkspaceContainerId.AUX_LOG_PLANAR) {
                    SpatialWorkspaceStore.dispatch(WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.STREAM_WORKSTATION))
                } else {
                    SpatialWorkspaceStore.dispatch(WorkspaceAction.OpenAuxWindow(cid, WorkspaceContainerForm.PLANAR))
                    navigator.openWindowContainer(cid, cid)
                }
            },
            onApproveAgent = { id ->
                SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectAgent(id))
                SpatialWorkspaceStore.dispatch(WorkspaceAction.ApproveActiveAgent)
            },
            onDetachWindow = {
                // Re-dock back onto the curved cockpit hinge and close this floating OS window.
                SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingVisible(side, visible = true))
                navigator.closeWindowContainer()
            },
            onCloseWing = {
                navigator.closeWindowContainer()
            },
        )
    }
}
