package com.spatialworkbench.agentworkbench.content

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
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
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAugmentBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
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
    val navigator = LocalSpatialNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var preferencesRestored by remember { mutableStateOf(false) }
    // Restore persisted preferences, 360° environment packs, custom layout, & MR anchors on launch.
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

    // Persist preferences whenever user updates language, 360° env pack, custom layout, skin, slots, or MR anchors.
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

    // Live Agent Bus sync loop when connected to Companion Host (P3).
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
                coroutineScope.launch {
                    navigator.closeStage()
                }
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

            else -> {
                SpatialWorkspaceStore.dispatch(action)
            }
        }
    }

    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
        SpatialPanelScaffold(
            paddingDp = 20.dp,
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
            HeaderBar(
                state = state,
                strings = strings,
                dispatch = dispatch,
                onToggleCompanion = {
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
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AgentSidebar(
                    state = state,
                    strings = strings,
                    dispatch = dispatch,
                    modifier = Modifier
                        .width(240.dp)
                        .fillMaxHeight(),
                )

                AgentCommandPanel(
                    state = state,
                    strings = strings,
                    dispatch = dispatch,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )

                RemoteSurfacePanel(
                    state = state,
                    strings = strings,
                    dispatch = dispatch,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun HeaderActions(content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Bound each action before the scrolling row gives its children unbounded width.
        val buttonModifier = Modifier.widthIn(max = maxWidth)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content(buttonModifier)
        }
    }
}

@Composable
private fun HeaderBar(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    onToggleCompanion: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = strings.appTitle,
                color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
                style = PicoTheme.typography.titleLarge,
            )
            Text(
                text = "${strings.spaceModeLabel(state.activeStageMode)} · ${strings.localizeLastEvent(state.lastEvent)}",
                color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelMedium,
            )
        }

        // Row 1: Pluggable Spatial Modules (Cinema, Stream, Visual Dashboard, 3D Volume, DevTools)
        HeaderActions { buttonModifier ->
            val hasCinema = WorkspaceContainerId.CINEMA_PLAYER_PLANAR in state.openWindowIds
            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (hasCinema) {
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR)
                        } else {
                            WorkspaceAction.OpenAuxWindow(
                                containerId = WorkspaceContainerId.CINEMA_PLAYER_PLANAR,
                                form = WorkspaceContainerForm.PLANAR,
                            )
                        },
                    )
                },
            ) {
                Text(if (hasCinema) strings.closeCinemaWindow else strings.openCinemaWindow)
            }

            val hasAuxLog = WorkspaceContainerId.AUX_LOG_PLANAR in state.openWindowIds
            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (hasAuxLog) {
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR)
                        } else {
                            WorkspaceAction.OpenAuxWindow(
                                containerId = WorkspaceContainerId.AUX_LOG_PLANAR,
                                form = WorkspaceContainerForm.PLANAR,
                            )
                        },
                    )
                },
            ) {
                Text(if (hasAuxLog) strings.closeStreamWindow else strings.openStreamWindow)
            }

            val hasDashboard = WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR in state.openWindowIds
            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (hasDashboard) {
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR)
                        } else {
                            WorkspaceAction.OpenAuxWindow(
                                containerId = WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR,
                                form = WorkspaceContainerForm.PLANAR,
                            )
                        },
                    )
                },
            ) {
                Text(if (hasDashboard) strings.closeDashboardWindow else strings.openDashboardWindow)
            }

            val hasVolume = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC in state.openWindowIds
            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (hasVolume) {
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC)
                        } else {
                            WorkspaceAction.OpenAuxWindow(
                                containerId = WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC,
                                form = WorkspaceContainerForm.VOLUMETRIC,
                            )
                        },
                    )
                },
            ) {
                Text(if (hasVolume) strings.closeVolumeWindow else strings.openVolumeWindow)
            }

            val hasDevTools = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR in state.openWindowIds
            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (hasDevTools) {
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR)
                        } else {
                            WorkspaceAction.OpenAuxWindow(
                                containerId = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
                                form = WorkspaceContainerForm.PLANAR,
                            )
                        },
                    )
                },
            ) {
                Text(if (hasDevTools) strings.closeDevToolsWindow else strings.openDevToolsWindow)
            }

            Button(modifier = buttonModifier, onClick = onToggleCompanion) {
                Text(if (state.companionState.connected) strings.disconnectHostButton else strings.connectHostButton)
            }
        }

        // Row 2: Spatial Stage, Theme, Virtual Keybar, and Bilingual Switcher
        HeaderActions { buttonModifier ->
            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (state.activeStageMode == StageImmersionMode.MIXED) {
                            WorkspaceAction.ExitStage
                        } else {
                            WorkspaceAction.EnterStage(StageImmersionMode.MIXED)
                        },
                    )
                },
            ) {
                Text(if (state.activeStageMode == StageImmersionMode.MIXED) strings.exitMrSpace else strings.enterMrSpace)
            }

            Button(
                modifier = buttonModifier,
                onClick = {
                    dispatch(
                        if (state.activeStageMode == StageImmersionMode.FULL) {
                            WorkspaceAction.ExitStage
                        } else {
                            WorkspaceAction.EnterStage(StageImmersionMode.FULL)
                        },
                    )
                },
            ) {
                Text(if (state.activeStageMode == StageImmersionMode.FULL) strings.exitVrSpace else strings.enterVrSpace)
            }

            Button(modifier = buttonModifier, onClick = { dispatch(WorkspaceAction.CycleEnvironmentPack) }) {
                Text(strings.environmentPackName(state.activeEnvironmentPack))
            }

            Button(modifier = buttonModifier, onClick = { dispatch(WorkspaceAction.CycleLayoutProfile) }) {
                Text(strings.layoutProfileName(state.customLayout.profile))
            }

            Button(modifier = buttonModifier, onClick = { dispatch(WorkspaceAction.ToggleVirtualKeybar) }) {
                Text(if (state.virtualKeybarVisible) strings.hideKeys else strings.showKeys)
            }

            Button(modifier = buttonModifier, onClick = { dispatch(WorkspaceAction.CycleLanguage()) }) {
                Text(strings.languageButtonLabel)
            }
        }
    }
}

@Composable
private fun AgentSidebar(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(LocalSpatialThemeTokens.current.cardFill.toComposeColor())
            .padding(14.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = strings.agentsHeading,
            color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
            style = PicoTheme.typography.titleMedium,
        )

        state.agents.forEach { agent ->
            val selected = agent.id == state.activeAgent.id
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) LocalSpatialThemeTokens.current.accentSoft.toComposeColor()
                        else LocalSpatialThemeTokens.current.elevatedFill.toComposeColor(),
                    )
                    .clickable { dispatch(WorkspaceAction.SelectAgent(agent.id)) }
                    .padding(12.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = strings.agentName(agent),
                        color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
                        style = PicoTheme.typography.titleSmall,
                    )
                    Text(
                        text = strings.agentStatusLabel(agent.status),
                        color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                        style = PicoTheme.typography.labelSmall,
                    )
                    Text(
                        text = strings.agentRole(agent),
                        color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                        style = PicoTheme.typography.labelSmall,
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(LocalSpatialThemeTokens.current.elevatedFill.toComposeColor())
                .padding(10.dp),
        ) {
            Text(
                text = "${strings.containersHeading}\n${state.openWindowIds.sorted().joinToString("\n") { strings.containerLabel(it) }}",
                color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun AgentCommandPanel(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = state.activeAgent
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(LocalSpatialThemeTokens.current.cardFill.toComposeColor())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${strings.agentName(active)} · ${strings.agentStatusLabel(active.status)}",
                    color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = strings.agentSummary(active),
                    color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelMedium,
                )
            }
            if (active.status == AgentSessionStatus.AWAITING_APPROVAL) {
                Button(onClick = { dispatch(WorkspaceAction.ApproveActiveAgent) }) {
                    Text(strings.approveButton)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(LocalSpatialThemeTokens.current.elevatedFill.toComposeColor())
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.conversationLog.forEach { line ->
                Text(
                    text = strings.localizeLogEntry(line),
                    color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
                    style = PicoTheme.typography.labelMedium,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = state.promptDraft,
                onValueChange = { dispatch(WorkspaceAction.UpdatePromptDraft(it)) },
                placeholder = { Text(strings.promptPlaceholder) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        dispatch(WorkspaceAction.SubmitPrompt(InputSourceModality.VIRTUAL_KEYBOARD))
                    },
                ),
                modifier = Modifier
                    .weight(1f)
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Enter) {
                            dispatch(WorkspaceAction.SubmitPrompt(InputSourceModality.HARDWARE_KEYBOARD))
                            true
                        } else if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                            dispatch(WorkspaceAction.UpdatePromptDraft(""))
                            true
                        } else {
                            false
                        }
                    },
            )
            Button(
                onClick = {
                    dispatch(WorkspaceAction.SubmitPrompt(InputSourceModality.VIRTUAL_KEYBOARD))
                },
            ) {
                Text(strings.sendButton)
            }
        }

        if (state.virtualKeybarVisible) {
            VirtualKeybar(state = state, strings = strings, dispatch = dispatch)
        }
    }
}

@Composable
private fun VirtualKeybar(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
) {
    val ctrlActive = KeyModifier.CTRL in state.surfaceState.stickyModifiers
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = strings.virtualKeybarCaption,
            color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = { dispatch(WorkspaceAction.ToggleVirtualModifier(KeyModifier.CTRL)) }) {
                Text(if (ctrlActive) "Ctrl*" else "Ctrl")
            }
            Button(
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
            ) {
                Text("Ctrl+C")
            }
            Button(
                onClick = {
                    dispatch(
                        WorkspaceAction.DispatchSurfaceInput(
                            RemoteInputEvent.KeyPress(
                                keyName = "TAB",
                                modality = InputSourceModality.VIRTUAL_KEYBOARD,
                            ),
                        ),
                    )
                },
            ) {
                Text("Tab")
            }
            Button(
                onClick = {
                    dispatch(
                        WorkspaceAction.DispatchSurfaceInput(
                            RemoteInputEvent.KeyPress(
                                keyName = "ESC",
                                modality = InputSourceModality.VIRTUAL_KEYBOARD,
                            ),
                        ),
                    )
                },
            ) {
                Text("Esc")
            }
            Button(
                onClick = {
                    dispatch(
                        WorkspaceAction.DispatchSurfaceInput(
                            RemoteInputEvent.KeyPress(
                                keyName = "ENTER",
                                modality = InputSourceModality.VIRTUAL_KEYBOARD,
                            ),
                        ),
                    )
                },
            ) {
                Text("Enter")
            }
        }
    }
}

@Composable
private fun RemoteSurfacePanel(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val surface = state.surfaceState
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val cursorText = String.format(Locale.US, "(%.2f, %.2f)", surface.cursor.x, surface.cursor.y)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(LocalSpatialThemeTokens.current.cardFill.toComposeColor())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.remoteSurfaceTitle,
                    color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = strings.remoteStatusLine(cursorText, surface.hitCount, surface.activeButton),
                    color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val next = if (surface.activeButton == PointerButton.PRIMARY) {
                            PointerButton.SECONDARY
                        } else {
                            PointerButton.PRIMARY
                        }
                        dispatch(WorkspaceAction.SetPointerButton(next))
                    },
                ) {
                    Text(if (surface.activeButton == PointerButton.PRIMARY) strings.leftClickLabel else strings.rightClickLabel)
                }
                Button(
                    onClick = {
                        val textToSend = state.promptDraft.ifBlank { "status" }
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.TextCommit(
                                    text = textToSend,
                                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                                ),
                            ),
                        )
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.KeyPress(
                                    keyName = "ENTER",
                                    modality = InputSourceModality.VIRTUAL_KEYBOARD,
                                ),
                            ),
                        )
                    },
                ) {
                    Text(strings.typeToRemoteLabel)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF141821))
                .onSizeChanged { canvasSize = it }
                .pointerInput(surface.activeButton, canvasSize) {
                    detectTapGestures { offset ->
                        val point = NormalizedPoint.fromSurface(
                            rawX = offset.x,
                            rawY = offset.y,
                            width = canvasSize.width.toFloat(),
                            height = canvasSize.height.toFloat(),
                        )
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.Pointer(
                                    point = point,
                                    action = PointerAction.CLICK,
                                    button = surface.activeButton,
                                    modality = InputSourceModality.GESTURE_PINCH,
                                ),
                            ),
                        )
                    }
                }
                .pointerInput(canvasSize) {
                    detectDragGestures { change, _ ->
                        val point = NormalizedPoint.fromSurface(
                            rawX = change.position.x,
                            rawY = change.position.y,
                            width = canvasSize.width.toFloat(),
                            height = canvasSize.height.toFloat(),
                        )
                        dispatch(
                            WorkspaceAction.DispatchSurfaceInput(
                                RemoteInputEvent.Pointer(
                                    point = point,
                                    action = PointerAction.MOVE,
                                    modality = InputSourceModality.VIRTUAL_MOUSE,
                                ),
                            ),
                        )
                    }
                }
                .pointerInput(canvasSize) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            if (event.type == PointerEventType.Move || event.type == PointerEventType.Scroll) {
                                val point = NormalizedPoint.fromSurface(
                                    rawX = change.position.x,
                                    rawY = change.position.y,
                                    width = canvasSize.width.toFloat(),
                                    height = canvasSize.height.toFloat(),
                                )
                                val action = if (event.type == PointerEventType.Scroll) {
                                    PointerAction.SCROLL
                                } else {
                                    PointerAction.MOVE
                                }
                                val scrollY = if (action == PointerAction.SCROLL) {
                                    change.scrollDelta.y
                                } else {
                                    0f
                                }
                                dispatch(
                                    WorkspaceAction.DispatchSurfaceInput(
                                        RemoteInputEvent.Pointer(
                                            point = point,
                                            action = action,
                                            scrollDeltaY = scrollY,
                                            modality = InputSourceModality.HARDWARE_MOUSE,
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    surface.targets.take(2).forEach { target ->
                        val focused = surface.focusedTargetId == target.id
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (focused) Color(0xFF2B6CB0) else Color(0xFF253042)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = strings.remoteTargetLabel(target.id, target.label),
                                color = Color.White,
                                style = PicoTheme.typography.labelLarge,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (surface.focusedTargetId == "remote_terminal") Color(0xFF1F2A3A)
                            else Color(0xFF1A212E),
                        )
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "buf> ${surface.remoteBuffer}_",
                        color = Color(0xFF7FD1AE),
                        style = PicoTheme.typography.labelMedium,
                    )
                    surface.committedLines.takeLast(3).forEach { line ->
                        Text(
                            text = line,
                            color = Color(0xFFD7E2F0),
                            style = PicoTheme.typography.labelSmall,
                        )
                    }
                }
            }

            if (canvasSize.width > 0 && canvasSize.height > 0) {
                val cursorX = (surface.cursor.x * canvasSize.width).roundToInt() - 7
                val cursorY = (surface.cursor.y * canvasSize.height).roundToInt() - 7
                Box(
                    modifier = Modifier
                        .offset { IntOffset(cursorX, cursorY) }
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF38BDF8)),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(LocalSpatialThemeTokens.current.elevatedFill.toComposeColor())
                .padding(10.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = strings.wireEventsHeading,
                color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                style = PicoTheme.typography.labelSmall,
            )
            surface.eventLog.takeLast(5).forEach { entry ->
                Text(
                    text = entry,
                    color = LocalSpatialThemeTokens.current.primaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
        }
    }
}
