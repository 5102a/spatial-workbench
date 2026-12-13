package com.spatialworkbench.agentworkbench.content

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.NormalizedPoint
import com.spatialworkbench.agentworkbench.input.PointerAction
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.platform.CompanionBridgeClient
import com.spatialworkbench.agentworkbench.platform.WorkspacePrefsStore
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAugmentBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialProgressBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomePage() {
    val context = LocalContext.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val navigator = LocalSpatialNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var preferencesRestored by remember { mutableStateOf(false) }
    var showMoreDrawer by remember { mutableStateOf(false) }
    var rightPanelTab by remember { mutableIntStateOf(0) } // 0 = Spatial Overview, 1 = Remote Loopback

    LaunchedEffect(Unit) {
        val restored = WorkspacePrefsStore.load(context)
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetLanguage(restored.language))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetBackdropTheme(restored.theme))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.RestoreCustomEnvironmentPacks(restored.customEnvironmentPacks))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectEnvironmentPack(restored.environmentPackId))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.UpdateCustomLayout { restored.customLayout })
        SpatialWorkspaceStore.dispatch(
            WorkspaceAction.UpdateCinemaState {
                it.copy(
                    theaterDimming = restored.theaterDimming,
                    audioDuckingEnabled = restored.audioDucking,
                )
            },
        )
        SpatialWorkspaceStore.dispatch(
            WorkspaceAction.RestoreMrAnchors(restored.mrAnchors, hardwareAvailable = false),
        )
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetUiThemeOverride(restored.uiThemeOverride))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.BindWingSlot(WingSlotSide.LEFT, restored.leftWingModule))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.BindWingSlot(WingSlotSide.RIGHT, restored.rightWingModule))
        preferencesRestored = true
    }

    if (preferencesRestored) {
        LaunchedEffect(
            state.language,
            state.backdropTheme,
            state.activeEnvironmentPackId,
            state.environmentPacks,
            state.customLayout,
            state.uiThemeOverride,
            state.leftWingModule,
            state.rightWingModule,
            state.activeDirection,
            state.activePreset,
            state.cinemaState.theaterDimming,
            state.cinemaState.audioDuckingEnabled,
            state.mrAnchors.bindings,
        ) {
            WorkspacePrefsStore.save(context, state)
        }
    }

    LaunchedEffect(state.companionState.connected, state.companionState.endpointUrl) {
        if (!state.companionState.connected) return@LaunchedEffect
        while (true) {
            CompanionBridgeClient.fetchAgents(state.companionState.endpointUrl)?.let { snapshot ->
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.SyncLiveAgents(snapshot.agents, snapshot.lastLog),
                )
            }
            delay(3000)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                coroutineScope.launch(Dispatchers.Main.immediate) {
                    navigator.closeStage()
                    SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val dispatch: (WorkspaceAction) -> Unit = { action ->
        when (action) {
            is WorkspaceAction.EnterStage -> {
                val previousMode = state.activeStageMode
                SpatialWorkspaceStore.dispatch(action)
                val style = when (action.mode) {
                    StageImmersionMode.MIXED -> StageStyle.Mixed
                    StageImmersionMode.PROGRESSIVE -> StageStyle.Progressive
                    StageImmersionMode.FULL -> StageStyle.Full
                }
                coroutineScope.launch {
                    if (previousMode != null && previousMode != action.mode) {
                        navigator.closeStage()
                    }
                    val result = navigator.openStage(
                        id = WorkspaceContainerId.IMMERSIVE_STAGE,
                        style = style,
                        upperLimbRenderMode = UpperLimbRenderMode.Visible,
                    )
                    if (result !is OpenStageResult.Allowed) {
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                    }
                }
            }

            WorkspaceAction.ExitStage -> {
                SpatialWorkspaceStore.dispatch(action)
                coroutineScope.launch { navigator.closeStage() }
            }

            is WorkspaceAction.OpenAuxWindow -> {
                SpatialWorkspaceStore.dispatch(action)
                val baseId = action.containerId.substringBefore(":")
                val tag = action.containerId.substringAfter(":", missingDelimiterValue = baseId)
                navigator.openWindowContainer(
                    baseId,
                    tag,
                    Bundle().apply { putInt("STREAM_INDEX", 1) },
                )
            }

            is WorkspaceAction.CloseAuxWindow -> {
                SpatialWorkspaceStore.dispatch(action)
                val baseId = action.containerId.substringBefore(":")
                navigator.closeWindowContainer(baseId)
            }

            WorkspaceAction.ApproveActiveAgent -> {
                val targetAgentId = state.activeAgent.id
                SpatialWorkspaceStore.dispatch(action)
                if (state.companionState.connected) {
                    coroutineScope.launch {
                        CompanionBridgeClient.approveAgent(state.companionState.endpointUrl, targetAgentId)
                            ?.let { snapshot ->
                                SpatialWorkspaceStore.dispatch(
                                    WorkspaceAction.SyncLiveAgents(snapshot.agents, snapshot.lastLog),
                                )
                            }
                    }
                }
            }

            is WorkspaceAction.SubmitPrompt -> {
                val promptText = state.promptDraft.trim()
                val targetAgentId = state.activeAgent.id
                SpatialWorkspaceStore.dispatch(action)
                if (promptText.isNotEmpty() && state.companionState.connected) {
                    coroutineScope.launch {
                        CompanionBridgeClient.sendAgentCommand(
                            state.companionState.endpointUrl,
                            targetAgentId,
                            promptText,
                        )?.let { snapshot ->
                            SpatialWorkspaceStore.dispatch(
                                WorkspaceAction.SyncLiveAgents(snapshot.agents, snapshot.lastLog),
                            )
                        }
                    }
                }
            }

            is WorkspaceAction.ApplySceneDirection -> {
                val previousMode = state.activeStageMode
                SpatialWorkspaceStore.dispatch(action)
                val targetMode = action.direction.stageMode
                val style = when (targetMode) {
                    StageImmersionMode.MIXED -> StageStyle.Mixed
                    StageImmersionMode.PROGRESSIVE -> StageStyle.Progressive
                    StageImmersionMode.FULL -> StageStyle.Full
                }
                coroutineScope.launch {
                    if (previousMode != null && previousMode != targetMode) {
                        navigator.closeStage()
                    }
                    if (previousMode != targetMode) {
                        val result = navigator.openStage(
                            id = WorkspaceContainerId.IMMERSIVE_STAGE,
                            style = style,
                            upperLimbRenderMode = UpperLimbRenderMode.Visible,
                        )
                        if (result !is OpenStageResult.Allowed) {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                        }
                    }
                }
            }

            else -> SpatialWorkspaceStore.dispatch(action)
        }
    }

    val toggleCompanion: () -> Unit = {
        val current = state.companionState
        if (current.connected) {
            SpatialWorkspaceStore.dispatch(
                WorkspaceAction.UpdateCompanionState(
                    current.copy(connected = false, hostSummary = "Offline (Loopback)"),
                ),
            )
        } else {
            coroutineScope.launch {
                val health = CompanionBridgeClient.pingHealth(current.endpointUrl)
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.UpdateCompanionState(
                        current.copy(
                            connected = health.connected,
                            hostSummary = health.hostSummary,
                            lastRttMs = health.rttMs,
                            lastError = health.error,
                        ),
                    ),
                )
                if (health.connected) {
                    CompanionBridgeClient.fetchAgents(current.endpointUrl)?.let { snapshot ->
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.SyncLiveAgents(snapshot.agents, snapshot.lastLog),
                        )
                    }
                }
            }
        }
    }

    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
        SpatialPanelScaffold(
            paddingDp = 22.dp,
            bottomAugmentBar = {
                SpatialAugmentBar(
                    activeDirection = state.activeDirection,
                    effectiveTheme = state.effectiveUiTheme,
                    activeLayout = state.customLayout.profile,
                    strings = strings,
                    onApplyDirection = { dir -> dispatch(WorkspaceAction.ApplySceneDirection(dir)) },
                    onCycleLayout = { dispatch(WorkspaceAction.CycleLayoutProfile) },
                    onCycleSkin = { dispatch(WorkspaceAction.CycleUiTheme) },
                )
            },
        ) {
            FlagshipHeaderBar(
                state = state,
                summary = summary,
                strings = strings,
                showMoreDrawer = showMoreDrawer,
                onToggleMore = { showMoreDrawer = !showMoreDrawer },
                onToggleCompanion = toggleCompanion,
                dispatch = dispatch,
            )

            if (showMoreDrawer) {
                SecondaryControlDrawer(
                    state = state,
                    strings = strings,
                    onToggleCompanion = toggleCompanion,
                    dispatch = dispatch,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                FlagshipAgentDeck(
                    state = state,
                    strings = strings,
                    dispatch = dispatch,
                    modifier = Modifier
                        .weight(1.35f)
                        .fillMaxHeight(),
                )

                FlagshipRightOverviewPane(
                    state = state,
                    summary = summary,
                    strings = strings,
                    selectedTab = rightPanelTab,
                    onSelectTab = { rightPanelTab = it },
                    onToggleCompanion = toggleCompanion,
                    dispatch = dispatch,
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun FlagshipHeaderBar(
    state: WorkspaceState,
    summary: AppRuntimeSummary,
    strings: WorkbenchStrings,
    showMoreDrawer: Boolean,
    onToggleMore: () -> Unit,
    onToggleCompanion: () -> Unit,
    dispatch: (WorkspaceAction) -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val healthColor = healthColorFor(summary.health)
    val streamOpen = WorkspaceContainerId.AUX_LOG_PLANAR in state.openWindowIds
    val cinemaOpen = WorkspaceContainerId.CINEMA_PLAYER_PLANAR in state.openWindowIds
    val dashboardOpen = WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR in state.openWindowIds
    val devToolsOpen = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR in state.openWindowIds
    val isZh = strings.language == ResolvedLanguage.ZH_CN

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialStatusDot(color = healthColor, sizeDp = 10.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (isZh) "Spatial Workbench · 空间工作台" else "Spatial Workbench",
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleLarge,
                )
                Text(
                    text = "${strings.spaceModeLabel(state.activeStageMode)} · ${strings.environmentPackName(state.activeEnvironmentPack)}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGlassButton(
                text = if (streamOpen) strings.closeStreamWindow else strings.openStreamWindow,
                variant = if (streamOpen) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    if (streamOpen) {
                        dispatch(WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR))
                    } else {
                        dispatch(WorkspaceAction.OpenAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR, WorkspaceContainerForm.PLANAR))
                    }
                },
            )
            SpatialGlassButton(
                text = if (cinemaOpen) strings.closeCinemaWindow else strings.openCinemaWindow,
                variant = if (cinemaOpen) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    if (cinemaOpen) {
                        dispatch(WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR))
                    } else {
                        dispatch(WorkspaceAction.OpenAuxWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR, WorkspaceContainerForm.PLANAR))
                    }
                },
            )
            SpatialGlassButton(
                text = if (dashboardOpen) strings.closeDashboardWindow else strings.openDashboardWindow,
                variant = if (dashboardOpen) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    if (dashboardOpen) {
                        dispatch(WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR))
                    } else {
                        dispatch(WorkspaceAction.OpenAuxWindow(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR, WorkspaceContainerForm.PLANAR))
                    }
                },
            )
            SpatialGlassButton(
                text = if (devToolsOpen) strings.closeDevToolsWindow else strings.openDevToolsWindow,
                variant = if (devToolsOpen) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    if (devToolsOpen) {
                        dispatch(WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR))
                    } else {
                        dispatch(WorkspaceAction.OpenAuxWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR, WorkspaceContainerForm.PLANAR))
                    }
                },
            )
            SpatialGlassButton(
                text = if (showMoreDrawer) (if (isZh) "收起" else "Less") else (if (isZh) "更多" else "More"),
                variant = if (showMoreDrawer) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = onToggleMore,
            )
            SpatialGlassButton(
                text = strings.languageButtonLabel,
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = { dispatch(WorkspaceAction.CycleLanguage()) },
            )
        }
    }
}

@Composable
private fun SecondaryControlDrawer(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    onToggleCompanion: () -> Unit,
    dispatch: (WorkspaceAction) -> Unit,
) {
    val volumeOpen = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC in state.openWindowIds
    val inMixedStage = state.activeStageMode == StageImmersionMode.MIXED
    val inFullVrStage = state.activeStageMode == StageImmersionMode.FULL

    SpatialGlassCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadiusDp = 16.dp,
        contentPaddingDp = 10.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialGlassButton(
                text = if (state.companionState.connected) strings.disconnectHostButton else strings.connectHostButton,
                variant = if (state.companionState.connected) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = onToggleCompanion,
            )
            SpatialGlassButton(
                text = if (volumeOpen) strings.closeVolumeWindow else strings.openVolumeWindow,
                variant = if (volumeOpen) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    if (volumeOpen) {
                        dispatch(WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC))
                    } else {
                        dispatch(WorkspaceAction.OpenAuxWindow(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC, WorkspaceContainerForm.VOLUMETRIC))
                    }
                },
            )
            SpatialGlassButton(
                text = if (inMixedStage) strings.exitMrSpace else strings.enterMrSpace,
                variant = if (inMixedStage) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    if (inMixedStage) dispatch(WorkspaceAction.ExitStage)
                    else dispatch(WorkspaceAction.EnterStage(StageImmersionMode.MIXED))
                },
            )
            SpatialGlassButton(
                text = if (inFullVrStage) strings.exitVrSpace else strings.enterVrSpace,
                variant = if (inFullVrStage) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                compact = true,
                onClick = {
                    if (inFullVrStage) dispatch(WorkspaceAction.ExitStage)
                    else dispatch(WorkspaceAction.EnterStage(StageImmersionMode.FULL))
                },
            )
            SpatialGlassButton(
                text = strings.nextEnvButton,
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = { dispatch(WorkspaceAction.CycleEnvironmentPack) },
            )
            SpatialGlassButton(
                text = strings.toggleWingsButton,
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    dispatch(
                        WorkspaceAction.UpdateCustomLayout {
                            it.copy(surroundWingsVisible = !it.surroundWingsVisible)
                        },
                    )
                },
            )
        }
    }
}

@Composable
private fun FlagshipAgentDeck(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.agents.forEach { agent ->
                AgentHeroCard(
                    agent = agent,
                    selected = agent.id == state.activeAgentId,
                    strings = strings,
                    onSelect = { dispatch(WorkspaceAction.SelectAgent(agent.id)) },
                    onApprove = {
                        dispatch(WorkspaceAction.SelectAgent(agent.id))
                        dispatch(WorkspaceAction.ApproveActiveAgent)
                    },
                )
            }
        }

        // Clean bottom prompt bar
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadiusDp = 18.dp,
            contentPaddingDp = 10.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = state.promptDraft,
                    onValueChange = { dispatch(WorkspaceAction.UpdatePromptDraft(it)) },
                    placeholder = {
                        Text(
                            text = strings.promptPlaceholder,
                            color = tokens.secondaryText.toComposeColor(),
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = { dispatch(WorkspaceAction.SubmitPrompt(InputSourceModality.VIRTUAL_KEYBOARD)) },
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .onPreviewKeyEvent { keyEvent ->
                            if (keyEvent.type == KeyEventType.KeyUp && keyEvent.key == Key.Enter) {
                                dispatch(WorkspaceAction.SubmitPrompt(InputSourceModality.HARDWARE_KEYBOARD))
                                true
                            } else {
                                false
                            }
                        },
                )
                SpatialGlassButton(
                    text = strings.sendButton,
                    variant = GlassButtonVariant.PRIMARY,
                    onClick = { dispatch(WorkspaceAction.SubmitPrompt(InputSourceModality.VIRTUAL_KEYBOARD)) },
                )
            }
        }
    }
}

@Composable
private fun AgentHeroCard(
    agent: AgentSession,
    selected: Boolean,
    strings: WorkbenchStrings,
    onSelect: () -> Unit,
    onApprove: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val accent = when (agent.status) {
        AgentSessionStatus.RUNNING -> Color(0xFF23D19E)
        AgentSessionStatus.AWAITING_APPROVAL -> Color(0xFFF5A629)
        AgentSessionStatus.COMPLETED -> Color(0xFF38BDF8)
        AgentSessionStatus.IDLE -> Color(0xFF7FA6D6)
    }
    val progress = when (agent.status) {
        AgentSessionStatus.RUNNING -> 0.78f
        AgentSessionStatus.AWAITING_APPROVAL -> 0.62f
        AgentSessionStatus.COMPLETED -> 1.0f
        AgentSessionStatus.IDLE -> 0.22f
    }

    SpatialGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        accentOverride = if (selected) accent else null,
        cornerRadiusDp = 20.dp,
        contentPaddingDp = 16.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.agentName(agent),
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = strings.agentRole(agent),
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialStatusTag(
                    text = strings.agentStatusLabel(agent.status),
                    accent = accent,
                )
                if (agent.status == AgentSessionStatus.AWAITING_APPROVAL) {
                    SpatialGlassButton(
                        text = strings.approveButton,
                        variant = GlassButtonVariant.PRIMARY,
                        compact = true,
                        onClick = onApprove,
                    )
                }
            }
        }

        Text(
            text = strings.agentSummary(agent),
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.bodySmall,
            maxLines = 2,
        )

        SpatialProgressBar(
            progress = progress,
            accent = accent,
        )
    }
}

@Composable
private fun FlagshipRightOverviewPane(
    state: WorkspaceState,
    summary: AppRuntimeSummary,
    strings: WorkbenchStrings,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onToggleCompanion: () -> Unit,
    dispatch: (WorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SpatialGlassButton(
                text = if (isZh) "空间态势与活动" else "Overview & Feed",
                variant = if (selectedTab == 0) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(0) },
            )
            SpatialGlassButton(
                text = if (isZh) "远端键鼠联调" else "Input Loopback",
                variant = if (selectedTab == 1) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                compact = true,
                modifier = Modifier.weight(1f),
                onClick = { onSelectTab(1) },
            )
        }

        if (selectedTab == 0) {
            OverviewTelemetryCards(
                state = state,
                summary = summary,
                strings = strings,
                onToggleCompanion = onToggleCompanion,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        } else {
            CompactRemoteLoopbackPane(
                state = state,
                strings = strings,
                dispatch = dispatch,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            )
        }
    }
}

@Composable
private fun OverviewTelemetryCards(
    state: WorkspaceState,
    summary: AppRuntimeSummary,
    strings: WorkbenchStrings,
    onToggleCompanion: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val comp = state.companionState

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 2-column KPI snapshot
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SpatialGlassCard(
                modifier = Modifier.weight(1f),
                cornerRadiusDp = 18.dp,
                contentPaddingDp = 14.dp,
            ) {
                Text(
                    text = if (isZh) "空间状态" else "Runtime Health",
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
                Text(
                    text = strings.healthLabel(summary.health),
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = "${if (isZh) "运行" else "Run"} ${summary.runningAgents} · ${if (isZh) "待批" else "Wait"} ${summary.pendingApprovals}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
            SpatialGlassCard(
                modifier = Modifier.weight(1f),
                cornerRadiusDp = 18.dp,
                contentPaddingDp = 14.dp,
            ) {
                Text(
                    text = if (isZh) "宿主机串流" else "PC Companion",
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
                Text(
                    text = if (comp.connected) "${comp.lastRttMs ?: 0} ms" else (if (isZh) "离线待连" else "Standby"),
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                SpatialGlassButton(
                    text = if (comp.connected) strings.disconnectHostButton else strings.connectHostButton,
                    variant = if (comp.connected) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = onToggleCompanion,
                )
            }
        }

        // Clean activity & event stream
        SpatialGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            cornerRadiusDp = 20.dp,
            contentPaddingDp = 16.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isZh) "实时活动流" else "Live Activity",
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleSmall,
                )
                Text(
                    text = strings.uiThemeLabel(tokens.themeId),
                    color = tokens.accent.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.conversationLog.takeLast(6).forEach { entry ->
                    Text(
                        text = strings.localizeLogEntry(entry),
                        color = tokens.primaryText.toComposeColor(alphaScale = 0.90f),
                        style = PicoTheme.typography.bodySmall,
                    )
                }
            }

            Text(
                text = strings.localizeLastEvent(state.lastEvent),
                color = tokens.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CompactRemoteLoopbackPane(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    val surface = state.surfaceState
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val cursorText = String.format(Locale.US, "(%.2f, %.2f)", surface.cursor.x, surface.cursor.y)

    SpatialGlassCard(
        modifier = modifier,
        cornerRadiusDp = 20.dp,
        contentPaddingDp = 14.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.remoteStatusLine(cursorText, surface.hitCount, surface.activeButton),
                color = tokens.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SpatialGlassButton(
                    text = if (surface.activeButton == PointerButton.PRIMARY) strings.leftClickLabel else strings.rightClickLabel,
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        val next = if (surface.activeButton == PointerButton.PRIMARY) {
                            PointerButton.SECONDARY
                        } else {
                            PointerButton.PRIMARY
                        }
                        dispatch(WorkspaceAction.SetPointerButton(next))
                    },
                )
                SpatialGlassButton(
                    text = "Ctrl+C",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.KeyPress(
                                    keyName = "C",
                                    modifiers = setOf(KeyModifier.CTRL),
                                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                                ),
                            ),
                        )
                    },
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xB8080E1A))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp))
                .onSizeChanged { canvasSize = it }
                .pointerInput(surface.activeButton) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            if (event.type == PointerEventType.Move) {
                                val pt = NormalizedPoint.fromSurface(
                                    rawX = change.position.x,
                                    rawY = change.position.y,
                                    width = canvasSize.width.toFloat(),
                                    height = canvasSize.height.toFloat(),
                                )
                                dispatch(
                                    WorkspaceAction.DispatchSurfaceInput(
                                        RemoteInputEvent.Pointer(
                                            point = pt,
                                            action = PointerAction.MOVE,
                                            button = surface.activeButton,
                                            modality = InputSourceModality.VIRTUAL_MOUSE,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }
                .pointerInput(surface.activeButton) {
                    detectTapGestures { offset ->
                        val pt = NormalizedPoint.fromSurface(
                            rawX = offset.x,
                            rawY = offset.y,
                            width = canvasSize.width.toFloat(),
                            height = canvasSize.height.toFloat(),
                        )
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.Pointer(
                                    point = pt,
                                    action = PointerAction.CLICK,
                                    button = surface.activeButton,
                                    modality = InputSourceModality.GESTURE_PINCH,
                                ),
                            ),
                        )
                    }
                }
                .pointerInput(surface.activeButton) {
                    detectDragGestures { change, _ ->
                        val pt = NormalizedPoint.fromSurface(
                            rawX = change.position.x,
                            rawY = change.position.y,
                            width = canvasSize.width.toFloat(),
                            height = canvasSize.height.toFloat(),
                        )
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.Pointer(
                                    point = pt,
                                    action = PointerAction.MOVE,
                                    button = surface.activeButton,
                                    modality = InputSourceModality.GESTURE_PINCH,
                                ),
                            ),
                        )
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "buf> ${surface.remoteBuffer}_",
                    color = Color(0xFF7FD1AE),
                    style = PicoTheme.typography.labelMedium,
                )
                surface.committedLines.takeLast(4).forEach { line ->
                    Text(
                        text = line,
                        color = Color(0xFFD7E2F0),
                        style = PicoTheme.typography.labelSmall,
                    )
                }
            }

            if (canvasSize.width > 0 && canvasSize.height > 0) {
                val cursorX = (surface.cursor.x * canvasSize.width).roundToInt() - 6
                val cursorY = (surface.cursor.y * canvasSize.height).roundToInt() - 6
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cursorX, cursorY) }
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(tokens.accent.toComposeColor()),
                )
            }
        }
    }
}

private fun healthColorFor(health: AppHealthState): Color = when (health) {
    AppHealthState.NOMINAL -> Color(0xFF60A5FA)
    AppHealthState.ACTIVE_WORK -> Color(0xFF23D19E)
    AppHealthState.ATTENTION_NEEDED -> Color(0xFFF5A629)
    AppHealthState.INTERRUPTED -> Color(0xFFEB4752)
}
