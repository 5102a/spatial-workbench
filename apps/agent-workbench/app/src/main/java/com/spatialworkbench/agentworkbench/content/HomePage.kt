package com.spatialworkbench.agentworkbench.content

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.foundation.geometry.DpOffset3D
import com.pico.spatial.ui.foundation.geometry.NormalizedPoint3D
import com.pico.spatial.ui.foundation.geometry.Rotation3D
import com.pico.spatial.ui.foundation.geometry.RotationAxis3D
import com.pico.spatial.ui.foundation.window.Augment
import com.pico.spatial.ui.foundation.window.AugmentContentAlignment
import com.pico.spatial.ui.foundation.window.WindowSizeBehaviors
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.acp.AcpActionOutcome
import com.spatialworkbench.agentworkbench.platform.AetherStreamBridge
import com.spatialworkbench.agentworkbench.platform.AgentCoordinatorUiState
import com.spatialworkbench.agentworkbench.platform.CompanionBridgeClient
import com.spatialworkbench.agentworkbench.platform.SpatialAgentCoordinator
import com.spatialworkbench.agentworkbench.platform.SpatialUiBridge
import com.spatialworkbench.agentworkbench.platform.VoiceAssistantUiState
import com.spatialworkbench.agentworkbench.platform.WorkspacePrefsStore
import com.spatialworkbench.agentworkbench.spatialkit.AetherPairedHostSummary
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingPill
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingTask
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialProgressBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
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
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomePage() {
    val context = LocalContext.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val loadingTask by SpatialWorkspaceStore.loadingTask.collectAsState()
    val aetherHost by SpatialWorkspaceStore.aetherHost.collectAsState()
    val agentState by SpatialAgentCoordinator.state.collectAsState()
    val voiceState by SpatialAgentCoordinator.voiceState.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val navigator = LocalSpatialNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var preferencesRestored by remember { mutableStateOf(false) }
    var showCustomDrawer by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        AetherStreamBridge.client(context)
        SpatialAgentCoordinator.ensureInitialized(context)
        val pairedAether = WorkspacePrefsStore.loadAetherTarget(context)
        if (pairedAether.hostId.isNotBlank()) {
            SpatialWorkspaceStore.updateAetherHost {
                it.copy(
                    hostId = pairedAether.hostId,
                    hostName = pairedAether.hostName.ifBlank { "Windows PC" },
                    directAddr = pairedAether.directAddr,
                    autoConnect = pairedAether.autoConnect,
                )
            }
        }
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
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingCurveDegrees(restored.wingCurveDegreesOverride))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingWidthDp(restored.wingWidthDpOverride))
        if (restored.streamMouseModeEnabled != SpatialWorkspaceStore.state.value.streamMouseModeEnabled) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleStreamMouseMode)
        }
        if (restored.eyeGazeCursorEnabled != SpatialWorkspaceStore.state.value.eyeGazeCursorEnabled) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleEyeGazeCursor)
        }
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetStreamControlMode(restored.streamControlMode))
        if (restored.longPinchRightClickEnabled != SpatialWorkspaceStore.state.value.longPinchRightClickEnabled) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleLongPinchRightClick)
        }
        if (restored.hybridOverlayMode != SpatialWorkspaceStore.state.value.hybridOverlayMode) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleHybridOverlayMode)
        }
        if (restored.companionUrl.isNotBlank() && restored.companionUrl != SpatialWorkspaceStore.state.value.companionState.endpointUrl) {
            SpatialWorkspaceStore.dispatch(
                WorkspaceAction.UpdateCompanionState(
                    SpatialWorkspaceStore.state.value.companionState.copy(endpointUrl = restored.companionUrl),
                ),
            )
        }
        if (restored.windowTopology != WorkspaceWindowTopology.SOLO_COCKPIT) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.ApplyLayoutTopology(restored.windowTopology))
        }
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, restored.leftWingVisible))
        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.RIGHT, restored.rightWingVisible))
        if (restored.centerDeckModule != SpatialWorkspaceStore.state.value.centerDeckModule) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.SetCenterDeckModule(restored.centerDeckModule))
        }
        if (restored.expandedTopDeck != SpatialWorkspaceStore.state.value.expandedTopDeck) {
            SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleExpandedTopDeck)
        }
        preferencesRestored = true
    }

    if (preferencesRestored) {
        LaunchedEffect(
            state.language,
            state.backdropTheme,
            state.activeEnvironmentPackId,
            state.environmentPacks,
            state.customLayout,
            state.activeWindowTopology,
            state.centerDeckModule,
            state.expandedTopDeck,
            state.wingCurveDegreesOverride,
            state.wingWidthDpOverride,
            state.streamMouseModeEnabled,
            state.eyeGazeCursorEnabled,
            state.streamControlMode,
            state.longPinchRightClickEnabled,
            state.hybridOverlayMode,
            state.companionState.endpointUrl,
            state.uiThemeOverride,
            state.leftWingModule,
            state.rightWingModule,
            state.leftWingVisible,
            state.rightWingVisible,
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
            if (event == Lifecycle.Event.ON_RESUME) {
                SpatialAgentCoordinator.refreshVoicePermissions()
                SpatialAgentCoordinator.setForegroundActive(true)
            }
            if (event == Lifecycle.Event.ON_PAUSE) {
                SpatialAgentCoordinator.setForegroundActive(false)
            }
            if (event == Lifecycle.Event.ON_DESTROY) {
                SpatialAgentCoordinator.setForegroundActive(false)
                SpatialAgentCoordinator.abortCurrentRun()
                SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch {
                    runCatching { navigator.closeStage() }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            SpatialAgentCoordinator.setForegroundActive(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val dispatch: (WorkspaceAction) -> Unit = { action ->
        val latestState = SpatialWorkspaceStore.state.value
        when (action) {
            is WorkspaceAction.EnterStage -> {
                val previousMode = latestState.activeStageMode
                val taskId = "stage:${action.mode.name}"
                SpatialWorkspaceStore.beginLoading(
                    id = taskId,
                    labelZh = if (action.mode == StageImmersionMode.MIXED) "正在开启 MR 实景透视…" else "正在进入沉浸全景舞台…",
                    labelEn = if (action.mode == StageImmersionMode.MIXED) "Entering MR Passthrough…" else "Entering Immersive Stage…",
                )
                SpatialWorkspaceStore.dispatch(action)
                val style = when (action.mode) {
                    StageImmersionMode.MIXED -> StageStyle.Mixed
                    StageImmersionMode.PROGRESSIVE -> StageStyle.Progressive
                    StageImmersionMode.FULL -> StageStyle.Full
                }
                val stageId = if (action.mode == StageImmersionMode.MIXED) {
                    WorkspaceContainerId.MR_MIXED_STAGE
                } else {
                    WorkspaceContainerId.IMMERSIVE_STAGE
                }
                coroutineScope.launch {
                    delay(48)
                    if (previousMode != null && previousMode != action.mode) {
                        navigator.closeStage()
                        delay(220)
                    }
                    val result = navigator.openStage(
                        id = stageId,
                        style = style,
                        upperLimbRenderMode = UpperLimbRenderMode.Visible,
                    )
                    Log.i("SpatialStage", "EnterStage(id=$stageId, style=$style) -> $result")
                    if (result !is OpenStageResult.Allowed) {
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                    }
                    SpatialWorkspaceStore.endLoading(taskId)
                }
            }

            is WorkspaceAction.SwitchSceneOnly -> {
                val previousMode = latestState.activeStageMode
                val targetPack = latestState.environmentPacks.firstOrNull { it.id == action.packId }
                if (targetPack != null) {
                val targetMode = if (targetPack.sourceType == EnvironmentPackSourceType.PASSTHROUGH) {
                    StageImmersionMode.MIXED
                } else {
                    StageImmersionMode.FULL
                }
                val taskId = "scene:${action.packId}"
                SpatialWorkspaceStore.beginLoading(
                    id = taskId,
                    labelZh = if (targetMode == StageImmersionMode.MIXED) {
                        "正在切换 MR 实景透视…"
                    } else {
                        "正在加载全景场景 · ${targetPack.nameZh}…"
                    },
                    labelEn = if (targetMode == StageImmersionMode.MIXED) {
                        "Switching to MR Passthrough…"
                    } else {
                        "Loading Scene · ${targetPack.nameEn}…"
                    },
                )
                SpatialWorkspaceStore.dispatch(action)
                val style = if (targetMode == StageImmersionMode.MIXED) StageStyle.Mixed else StageStyle.Full
                val stageId = if (targetMode == StageImmersionMode.MIXED) {
                    WorkspaceContainerId.MR_MIXED_STAGE
                } else {
                    WorkspaceContainerId.IMMERSIVE_STAGE
                }
                coroutineScope.launch {
                    try {
                        delay(56)
                        if (previousMode != null && previousMode != targetMode) {
                            navigator.closeStage()
                            delay(220)
                        }
                        if (previousMode != targetMode) {
                            val result = navigator.openStage(
                                id = stageId,
                                style = style,
                                upperLimbRenderMode = UpperLimbRenderMode.Visible,
                            )
                            Log.i("SpatialStage", "SwitchSceneOnly(pack=${action.packId}, id=$stageId, style=$style) -> $result")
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
                }
            }

            is WorkspaceAction.ApplyLayoutTopology -> {
                // Zero-overlap 125° cockpit layout switching: reconfigure Center/Left/Right/Top decks
                // in-place without stacking overlapping floating windows on top of HomePage.
                if (action.topology == WorkspaceWindowTopology.CUSTOM_COCKPIT) {
                    showCustomDrawer = true
                }
                val taskId = "layout:${action.topology.name}"
                SpatialWorkspaceStore.beginLoading(
                    id = taskId,
                    labelZh = "正在切换布局 · ${strings.windowTopologyName(action.topology)}…",
                    labelEn = "Applying layout · ${strings.windowTopologyName(action.topology)}…",
                )
                SpatialWorkspaceStore.dispatch(action)
                coroutineScope.launch {
                    delay(140)
                    SpatialWorkspaceStore.endLoading(taskId)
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

            else -> SpatialWorkspaceStore.dispatch(action)
        }
    }

    val effectiveScenePack = remember(state.activeStageMode, state.activeEnvironmentPackId, state.environmentPacks) {
        if (state.activeStageMode == StageImmersionMode.MIXED) {
            EnvironmentPackRegistry.findById(EnvironmentPackRegistry.ID_MR_PASSTHROUGH, state.environmentPacks)
        } else {
            state.activeEnvironmentPack
        }
    }

    // True 125° inward concave cockpit hinge geometry (verified on real Pico Space Pro):
    // Left Wing pivots on its exact INNER-RIGHT border (`NormalizedPoint3D.Right`) by `+wingCurveDeg`
    // and Right Wing pivots on its exact INNER-LEFT border (`NormalizedPoint3D.Left`) by `-wingCurveDeg`,
    // both at `z = 0.dp` flush against HomePage's Left/Right border axes, swinging their outer edges
    // INWARD (+Z) toward the user's eye center with zero front/back step and 1:1 height alignment.
    val wingCurveDeg = state.effectiveWingCurveDegrees
    val wingGapDp = (state.customLayout.profile.wingGapDp + (state.customLayout.spreadDeltaMeters * 140f).roundToInt())
        .coerceIn(4, 80)
        .dp

    val openFloatingWindow: (String) -> Unit = { containerId ->
        val form = if (containerId == WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC) {
            WorkspaceContainerForm.VOLUMETRIC
        } else {
            WorkspaceContainerForm.PLANAR
        }
        dispatch(WorkspaceAction.OpenAuxWindow(containerId, form))
    }

    val detachWingToWindow: (WingSlotSide) -> Unit = { side ->
        dispatch(WorkspaceAction.SetWingVisible(side, visible = false))
        val targetId = if (side == WingSlotSide.LEFT) {
            WorkspaceContainerId.LEFT_WING_WINDOW
        } else {
            WorkspaceContainerId.RIGHT_WING_WINDOW
        }
        openFloatingWindow(targetId)
    }

    val openSystemEnvPicker: () -> Unit = {
        dispatch(WorkspaceAction.ExitStage)
        openPicoSystemEnvironmentPicker(context)
    }

    val handleSceneAction: (String) -> Unit = { packId ->
        if (packId == "pico_system_env_picker") {
            openSystemEnvPicker()
        } else if (packId == "pico_shared_space") {
            dispatch(WorkspaceAction.ExitStage)
        } else {
            dispatch(WorkspaceAction.SwitchSceneOnly(packId))
        }
    }

    val requestMicPermission: () -> Unit = {
        val alreadyGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (alreadyGranted) {
            SpatialAgentCoordinator.refreshVoicePermissions()
        } else {
            var c: android.content.Context? = context
            var act: Activity? = null
            while (c is ContextWrapper) {
                if (c is Activity) {
                    act = c
                    break
                }
                c = c.baseContext
            }
            act?.let {
                ActivityCompat.requestPermissions(it, arrayOf(Manifest.permission.RECORD_AUDIO), 2061)
            }
            SpatialAgentCoordinator.refreshVoicePermissions()
        }
    }

    val latestDispatch by rememberUpdatedState(dispatch)
    val latestOpenFloatingWindow by rememberUpdatedState(openFloatingWindow)

    DisposableEffect(navigator) {
        val bridge = object : SpatialUiBridge {
            override fun dispatchAction(action: WorkspaceAction) {
                latestDispatch(action)
            }

            override fun openOrCloseWindow(windowKey: String, open: Boolean): AcpActionOutcome {
                return when (windowKey) {
                    "left_wing" -> {
                        latestDispatch(WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, open))
                        AcpActionOutcome(ok = true, summary = "Left wing visible=$open")
                    }
                    "right_wing" -> {
                        latestDispatch(WorkspaceAction.SetWingVisible(WingSlotSide.RIGHT, open))
                        AcpActionOutcome(ok = true, summary = "Right wing visible=$open")
                    }
                    else -> {
                        val cid = when (windowKey) {
                            "stream" -> WorkspaceContainerId.AUX_LOG_PLANAR
                            "cinema" -> WorkspaceContainerId.CINEMA_PLAYER_PLANAR
                            "dashboard" -> WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR
                            "volume" -> WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC
                            "devtools" -> WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR
                            else -> return AcpActionOutcome(
                                ok = false,
                                summary = "Unknown window '$windowKey'",
                                error = "UNKNOWN_WINDOW",
                            )
                        }
                        if (open) {
                            latestOpenFloatingWindow(cid)
                            AcpActionOutcome(ok = true, summary = "Opened window $windowKey")
                        } else {
                            latestDispatch(WorkspaceAction.CloseAuxWindow(cid))
                            AcpActionOutcome(ok = true, summary = "Requested close window $windowKey")
                        }
                    }
                }
            }
        }
        SpatialAgentCoordinator.bindUiBridge(bridge)
        onDispose { SpatialAgentCoordinator.unbindUiBridge(bridge) }
    }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        // 1. Top Overhead Deck (hinged cleanly at Bottom edge right above HomePage at z = 0.dp, zero overlap).
        Augment(
            anchor = NormalizedPoint3D.Top,
            alignment = AugmentContentAlignment.BottomCenter,
            offset = DpOffset3D(x = 0.dp, y = (-8).dp, z = 0.dp),
            rotation3D = if (state.expandedTopDeck) {
                Rotation3D(degree = -14f, axis = RotationAxis3D.X, pivot = NormalizedPoint3D.Bottom)
            } else {
                null
            },
            cornerRadius = if (state.expandedTopDeck) 24.dp else 999.dp,
            enableMaterialBackground = false,
            focusable = true,
            windowSizeBehaviors = WindowSizeBehaviors.Adaptive,
        ) {
            SpatialThemeProvider(
                themeId = state.effectiveUiTheme,
                eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
            ) {
                if (state.expandedTopDeck) {
                    OverheadCockpitDashboardDeck(
                        summary = summary,
                        activePack = effectiveScenePack,
                        aetherHost = aetherHost,
                        state = state,
                        loadingTask = loadingTask,
                        strings = strings,
                        onSwitchCenterDeck = { mod -> dispatch(WorkspaceAction.SetCenterDeckModule(mod)) },
                        onQuickCycleScene = openSystemEnvPicker,
                        onQuickCycleTheme = { dispatch(WorkspaceAction.CycleUiTheme) },
                    )
                } else {
                    FlagshipTopStatusPill(
                        summary = summary,
                        activePack = effectiveScenePack,
                        activeStageMode = state.activeStageMode,
                        effectiveTheme = state.effectiveUiTheme,
                        loadingTask = loadingTask,
                        strings = strings,
                        onOpenControlCenter = { showCustomDrawer = !showCustomDrawer },
                    )
                }
            }
        }

        // 2a. Left Inward-Hinged Concave Cockpit Wing (closable & detachable into a native OS window).
        if (state.leftWingVisible) {
            Augment(
                anchor = NormalizedPoint3D.TopLeft,
                alignment = AugmentContentAlignment.TopRight,
                offset = DpOffset3D(x = -wingGapDp, y = 0.dp, z = 0.dp),
                rotation3D = Rotation3D(
                    degree = wingCurveDeg,
                    axis = RotationAxis3D.Y,
                    pivot = NormalizedPoint3D.Right,
                ),
                cornerRadius = 32.dp,
                enableMaterialBackground = false,
                focusable = true,
                windowSizeBehaviors = WindowSizeBehaviors.MatchContainerHeight,
            ) {
                SpatialThemeProvider(
                    themeId = state.effectiveUiTheme,
                    eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
                ) {
                    FlagshipWingSlotPanel(
                        side = WingSlotSide.LEFT,
                        module = state.leftWingModule,
                        state = state,
                        activePack = effectiveScenePack,
                        aetherHost = aetherHost,
                        loadingTask = loadingTask,
                        strings = strings,
                        onSelectScene = handleSceneAction,
                        onSelectTheme = { themeId -> dispatch(WorkspaceAction.SetUiThemeOverride(themeId)) },
                        onSelectTopology = { topo -> dispatch(WorkspaceAction.ApplyLayoutTopology(topo)) },
                        onSelectCurveProfile = { profile -> dispatch(WorkspaceAction.SelectLayoutProfile(profile)) },
                        onOpenAuxWindow = { cid ->
                            if (cid == WorkspaceContainerId.AUX_LOG_PLANAR) {
                                dispatch(WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.STREAM_WORKSTATION))
                            } else {
                                openFloatingWindow(cid)
                            }
                        },
                        onApproveAgent = { id ->
                            dispatch(WorkspaceAction.SelectAgent(id))
                            dispatch(WorkspaceAction.ApproveActiveAgent)
                        },
                        onDetachWindow = { detachWingToWindow(WingSlotSide.LEFT) },
                        onCloseWing = { dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, visible = false)) },
                    )
                }
            }
        }

        // 2b. Right Inward-Hinged Concave Cockpit Wing (closable & detachable into a native OS window).
        if (state.rightWingVisible) {
            Augment(
                anchor = NormalizedPoint3D.TopRight,
                alignment = AugmentContentAlignment.TopLeft,
                offset = DpOffset3D(x = wingGapDp, y = 0.dp, z = 0.dp),
                rotation3D = Rotation3D(
                    degree = -wingCurveDeg,
                    axis = RotationAxis3D.Y,
                    pivot = NormalizedPoint3D.Left,
                ),
                cornerRadius = 32.dp,
                enableMaterialBackground = false,
                focusable = true,
                windowSizeBehaviors = WindowSizeBehaviors.MatchContainerHeight,
            ) {
                SpatialThemeProvider(
                    themeId = state.effectiveUiTheme,
                    eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
                ) {
                    FlagshipWingSlotPanel(
                        side = WingSlotSide.RIGHT,
                        module = state.rightWingModule,
                        state = state,
                        activePack = effectiveScenePack,
                        aetherHost = aetherHost,
                        loadingTask = loadingTask,
                        strings = strings,
                        onSelectScene = handleSceneAction,
                        onSelectTheme = { themeId -> dispatch(WorkspaceAction.SetUiThemeOverride(themeId)) },
                        onSelectTopology = { topo -> dispatch(WorkspaceAction.ApplyLayoutTopology(topo)) },
                        onSelectCurveProfile = { profile -> dispatch(WorkspaceAction.SelectLayoutProfile(profile)) },
                        onOpenAuxWindow = { cid ->
                            if (cid == WorkspaceContainerId.AUX_LOG_PLANAR) {
                                dispatch(WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.STREAM_WORKSTATION))
                            } else {
                                openFloatingWindow(cid)
                            }
                        },
                        onApproveAgent = { id ->
                            dispatch(WorkspaceAction.SelectAgent(id))
                            dispatch(WorkspaceAction.ApproveActiveAgent)
                        },
                        onDetachWindow = { detachWingToWindow(WingSlotSide.RIGHT) },
                        onCloseWing = { dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.RIGHT, visible = false)) },
                    )
                }
            }
        }

        // 3. Center 16:9 Main Visual Command Deck (high-frequency actions upfront; low-frequency settings
        //    tucked neatly inside the searchable "空间设置" dropdown so the 16:9 canvas stays spacious & crisp).
        SpatialPanelScaffold(
            paddingDp = 16.dp,
            bottomAugmentBar = null,
        ) {
            ProductHeaderBar(
                state = state,
                activePack = effectiveScenePack,
                summary = summary,
                loadingTask = loadingTask,
                agentState = agentState,
                voiceState = voiceState,
                strings = strings,
                showSettingsDrawer = showCustomDrawer,
                onToggleSettingsDrawer = { showCustomDrawer = !showCustomDrawer },
                onSwitchCenterDeck = { mod -> dispatch(WorkspaceAction.SetCenterDeckModule(mod)) },
                onToggleWings = {
                    val anyOpen = state.leftWingVisible || state.rightWingVisible
                    dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, visible = !anyOpen))
                    dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.RIGHT, visible = !anyOpen))
                },
                onToggleEyeCursor = { dispatch(WorkspaceAction.ToggleEyeGazeCursor) },
                onRequestMicPermission = requestMicPermission,
            )

            if (showCustomDrawer) {
                LowFrequencySettingsDropdown(
                    state = state,
                    activePack = effectiveScenePack,
                    loadingTask = loadingTask,
                    strings = strings,
                    onSelectScene = handleSceneAction,
                    onSelectTheme = { themeId -> dispatch(WorkspaceAction.SetUiThemeOverride(themeId)) },
                    onSelectTopology = { topo -> dispatch(WorkspaceAction.ApplyLayoutTopology(topo)) },
                    onToggleTopDeck = { dispatch(WorkspaceAction.ToggleExpandedTopDeck) },
                    onToggleLeftWing = { dispatch(WorkspaceAction.ToggleWingVisible(WingSlotSide.LEFT)) },
                    onToggleRightWing = { dispatch(WorkspaceAction.ToggleWingVisible(WingSlotSide.RIGHT)) },
                    onSetCurve = { deg -> dispatch(WorkspaceAction.SetWingCurveDegrees(deg)) },
                    onSetWingWidth = { widthDp -> dispatch(WorkspaceAction.SetWingWidthDp(widthDp)) },
                    onBindWingStream = { side ->
                        dispatch(WorkspaceAction.BindWingSlot(side, WingSlotModule.PC_STREAM_PREVIEW))
                        dispatch(WorkspaceAction.SetWingVisible(side, visible = true))
                    },
                    onOpenFloatingWindow = openFloatingWindow,
                    onCycleLanguage = { dispatch(WorkspaceAction.CycleLanguage()) },
                    onOpenDebugPanel = { openFloatingWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR) },
                    onCloseDrawer = { showCustomDrawer = false },
                )
            }

            when (state.centerDeckModule) {
                CenterDeckModule.AGENT_WORKBENCH -> {
                    VisualCommandDashboardDeck(
                        state = state,
                        summary = summary,
                        aetherHost = aetherHost,
                        agentState = agentState,
                        voiceState = voiceState,
                        activePack = effectiveScenePack,
                        strings = strings,
                        dispatch = dispatch,
                        onEnterStreamDeck = { dispatch(WorkspaceAction.SetCenterDeckModule(CenterDeckModule.PC_STREAM_FULL)) },
                        onEnterHybridDeck = { dispatch(WorkspaceAction.SetCenterDeckModule(CenterDeckModule.HYBRID_SPLIT)) },
                        onRequestMicPermission = requestMicPermission,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }

                CenterDeckModule.PC_STREAM_FULL -> {
                    EmbeddedAetherDesktopDeck(
                        slotId = "cockpit_pc_main",
                        compact = false,
                        strings = strings,
                        onPopOutWindow = { openFloatingWindow(WorkspaceContainerId.AUX_LOG_PLANAR) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }

                CenterDeckModule.CINEMA_THEATER -> {
                    EmbeddedCinemaTheaterDeck(
                        state = state,
                        strings = strings,
                        onPopOutWindow = { openFloatingWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }

                CenterDeckModule.HYBRID_SPLIT -> {
                    val isZh = strings.language == ResolvedLanguage.ZH_CN
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (state.hybridOverlayMode) {
                                    if (isZh) "16:9 串流 + 智能体预览叠加" else "16:9 Stream + AI Overlay"
                                } else {
                                    if (isZh) "智能体流 + 16:9 串流并排双联" else "AI Stream + 16:9 PC Side-by-Side"
                                },
                                color = LocalSpatialThemeTokens.current.secondaryText.toComposeColor(),
                                style = SpatialTypography.meta,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SpatialSegmentedControl(
                                    options = if (isZh) listOf("并排双联", "预览叠加") else listOf("Split", "Overlay"),
                                    selectedIndex = if (state.hybridOverlayMode) 1 else 0,
                                    compact = true,
                                    onSelect = { idx ->
                                        if ((idx == 1) != state.hybridOverlayMode) {
                                            dispatch(WorkspaceAction.ToggleHybridOverlayMode)
                                        }
                                    },
                                )
                                SpatialGhostIconButton(
                                    text = if (isZh) "右翼副屏" else "Right PC",
                                    compact = true,
                                    onClick = {
                                        dispatch(WorkspaceAction.BindWingSlot(WingSlotSide.RIGHT, WingSlotModule.PC_STREAM_PREVIEW))
                                        dispatch(WorkspaceAction.SetWingVisible(WingSlotSide.RIGHT, visible = true))
                                    },
                                )
                            }
                        }

                        if (state.hybridOverlayMode) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                EmbeddedAetherDesktopDeck(
                                    slotId = "cockpit_pc_main",
                                    compact = false,
                                    strings = strings,
                                    onPopOutWindow = { openFloatingWindow(WorkspaceContainerId.AUX_LOG_PLANAR) },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                // Floating interactive AI Agent overlay HUD card anchored cleanly at bottom-left
                                val activeAgent = state.activeAgent
                                val tokens = LocalSpatialThemeTokens.current
                                SpatialGlassCard(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(14.dp)
                                        .width(340.dp),
                                    contentPaddingDp = 12.dp,
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${strings.agentName(activeAgent)} · ${strings.agentStatusLabel(activeAgent.status)}",
                                            color = tokens.primaryText.toComposeColor(),
                                            style = SpatialTypography.cardTitle,
                                            maxLines = 1,
                                        )
                                        if (activeAgent.status == AgentSessionStatus.AWAITING_APPROVAL) {
                                            SpatialGlassButton(
                                                text = strings.approveButton,
                                                variant = GlassButtonVariant.PRIMARY,
                                                compact = true,
                                                onClick = { dispatch(WorkspaceAction.ApproveActiveAgent) },
                                            )
                                        }
                                    }
                                    Text(
                                        text = strings.localizeLogEntry(state.conversationLog.lastOrNull().orEmpty()),
                                        color = tokens.secondaryText.toComposeColor(),
                                        style = SpatialTypography.meta,
                                        maxLines = 2,
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                FlagshipAgentDeck(
                                    state = state,
                                    strings = strings,
                                    dispatch = dispatch,
                                    modifier = Modifier
                                        .weight(0.82f)
                                        .fillMaxHeight(),
                                )
                                EmbeddedAetherDesktopDeck(
                                    slotId = "cockpit_pc_main",
                                    compact = true,
                                    strings = strings,
                                    onPopOutWindow = { openFloatingWindow(WorkspaceContainerId.AUX_LOG_PLANAR) },
                                    modifier = Modifier
                                        .weight(1.32f)
                                        .fillMaxHeight(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductHeaderBar(
    state: WorkspaceState,
    activePack: com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec,
    summary: AppRuntimeSummary,
    loadingTask: SpatialLoadingTask?,
    agentState: AgentCoordinatorUiState,
    voiceState: VoiceAssistantUiState,
    strings: WorkbenchStrings,
    showSettingsDrawer: Boolean,
    onToggleSettingsDrawer: () -> Unit,
    onSwitchCenterDeck: (CenterDeckModule) -> Unit,
    onToggleWings: () -> Unit,
    onToggleEyeCursor: () -> Unit,
    onRequestMicPermission: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val healthColor = healthColorFor(summary.health)
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val deckModules = CenterDeckModule.entries
    val deckLabels = remember(isZh) {
        deckModules.map { mod ->
            when (mod) {
                CenterDeckModule.AGENT_WORKBENCH -> if (isZh) "AI 工作台" else "AI Deck"
                CenterDeckModule.PC_STREAM_FULL -> if (isZh) "4K 桌面" else "4K PC"
                CenterDeckModule.CINEMA_THEATER -> if (isZh) "巨幕" else "Cinema"
                CenterDeckModule.HYBRID_SPLIT -> if (isZh) "双联" else "Hybrid"
            }
        }
    }
    val selectedDeckIdx = deckModules.indexOf(state.centerDeckModule).coerceAtLeast(0)
    val anyWingOpen = state.leftWingVisible || state.rightWingVisible

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: Minimal Brand Identity + Ambient Status
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialStatusDot(color = healthColor, sizeDp = 9.dp)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "Spatial Workbench",
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.sectionTitle,
                )
                val envLabel = when (state.activeStageMode) {
                    null -> if (isZh) "PICO 系统环境" else "PICO System Env"
                    StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
                    else -> strings.environmentPackName(activePack)
                }
                Text(
                    text = "$envLabel · ${strings.uiThemeLabel(state.effectiveUiTheme)}",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.badge,
                )
            }
            if (loadingTask != null) {
                SpatialLoadingPill(
                    label = if (isZh) loadingTask.labelZh else loadingTask.labelEn,
                )
            }
        }

        // Center: Single unified visionOS Segmented Mode Switcher (replaces 4 separate boxed buttons)
        SpatialSegmentedControl(
            options = deckLabels,
            selectedIndex = selectedDeckIdx,
            onSelect = { idx -> onSwitchCenterDeck(deckModules[idx]) },
        )

        // Right: Serene Voice AI Pill + 3 Chromeless Ghost Utility Controls
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpatialVoiceHeaderPill(
                agentState = agentState,
                voiceState = voiceState,
                strings = strings,
                onRequestMicPermission = onRequestMicPermission,
            )
            SpatialGhostIconButton(
                text = if (isZh) "眼动" else "Eye",
                active = state.eyeGazeCursorEnabled,
                tooltipText = if (isZh) "开关实时眼动聚焦光标" else "Toggle Eye-Gaze Reticle",
                onClick = onToggleEyeCursor,
            )
            SpatialGhostIconButton(
                text = if (isZh) "侧翼" else "Wings",
                active = anyWingOpen,
                tooltipText = if (isZh) "展开或收起左右弧形侧翼" else "Toggle Curved Side Wings",
                onClick = onToggleWings,
            )
            SpatialGhostIconButton(
                text = if (showSettingsDrawer) (if (isZh) "收起" else "Done") else (if (isZh) "控制中心" else "Controls"),
                active = showSettingsDrawer,
                tooltipText = if (isZh) "打开空间控制中心" else "Open Spatial Control Center",
                onClick = onToggleSettingsDrawer,
            )
        }
    }
}

/**
 * Calm visionOS Spatial Control Center Sheet:
 * Consolidates System Environment, Interaction toggles, Visual Theme Swatches, Cockpit Geometry,
 * Multi-Screen Wings, Language, and Debug Console using segmented tracks & toggle rows.
 */
@Composable
private fun LowFrequencySettingsDropdown(
    state: WorkspaceState,
    activePack: com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec,
    loadingTask: SpatialLoadingTask?,
    strings: WorkbenchStrings,
    onSelectScene: (String) -> Unit,
    onSelectTheme: (SpatialUiThemeId) -> Unit,
    onSelectTopology: (WorkspaceWindowTopology) -> Unit,
    onToggleTopDeck: () -> Unit,
    onToggleLeftWing: () -> Unit,
    onToggleRightWing: () -> Unit,
    onSetCurve: (Float) -> Unit,
    onSetWingWidth: (Int) -> Unit,
    onBindWingStream: (WingSlotSide) -> Unit,
    onOpenFloatingWindow: (String) -> Unit,
    onCycleLanguage: () -> Unit,
    onOpenDebugPanel: () -> Unit,
    onCloseDrawer: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val context = LocalContext.current
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    var activeTab by remember { mutableIntStateOf(0) } // 0=Env & Input, 1=Theme, 2=Cockpit, 3=Agent & A2A, 4=More
    var searchQuery by remember { mutableStateOf("") }
    val q = searchQuery.trim().lowercase()
    val isMrMode = state.activeStageMode == StageImmersionMode.MIXED

    SpatialGlassCard(
        modifier = Modifier.fillMaxWidth(),
        contentPaddingDp = 14.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = if (isZh) "搜索环境 / 主题 / 布局 / 调试…" else "Search environment, theme, layout, debug…",
                        color = tokens.secondaryText.toComposeColor(),
                    )
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            SpatialSegmentedControl(
                options = if (isZh) {
                    listOf("环境交互", "外观主题", "驾驶舱", "智能体 & A2A", "扩展")
                } else {
                    listOf("Space", "Themes", "Cockpit", "Agent & A2A", "More")
                },
                selectedIndex = if (q.isEmpty()) activeTab else -1,
                compact = true,
                onSelect = { idx ->
                    searchQuery = ""
                    activeTab = idx
                },
            )
            SpatialGhostIconButton(
                text = "✕",
                compact = true,
                tooltipText = if (isZh) "关闭控制中心" else "Close Control Center",
                contentDesc = if (isZh) "关闭控制中心" else "Close Control Center",
                onClick = onCloseDrawer,
            )
        }

        val scenes = listOf(
            "pico_system_env_picker" to (if (isZh) "打开 PICO 系统壁纸 ↗" else "PICO System Env ↗"),
            "pico_shared_space" to (if (isZh) "PICO 共享空间" else "Shared Space"),
            EnvironmentPackRegistry.ID_MR_PASSTHROUGH to (if (isZh) "MR 实景透视" else "MR Passthrough"),
        )

        if (q.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                scenes.filter { it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }.forEach { (packId, label) ->
                    SpatialGhostIconButton(
                        text = label,
                        active = activePack.id == packId,
                        compact = true,
                        onClick = { onSelectScene(packId) },
                    )
                }
                SpatialUiThemeId.entries.filter {
                    strings.uiThemeLabel(it).lowercase().contains(q) || it.name.lowercase().contains(q)
                }.forEach { themeId ->
                    SpatialThemeSwatchItem(
                        themeId = themeId,
                        label = strings.uiThemeLabel(themeId),
                        selected = state.effectiveUiTheme == themeId,
                        modifier = Modifier.width(150.dp),
                        onClick = { onSelectTheme(themeId) },
                    )
                }
                WorkspaceWindowTopology.entries.filter {
                    strings.windowTopologyName(it).lowercase().contains(q) || it.name.lowercase().contains(q)
                }.forEach { topo ->
                    SpatialGhostIconButton(
                        text = strings.windowTopologyName(topo),
                        active = state.activeWindowTopology == topo,
                        compact = true,
                        onClick = { onSelectTopology(topo) },
                    )
                }
                if ("调试".contains(q) || "debug".contains(q)) {
                    SpatialGlassButton(
                        text = if (isZh) "调试控制台" else "Debug Console",
                        variant = GlassButtonVariant.PRIMARY,
                        compact = true,
                        onClick = onOpenDebugPanel,
                    )
                }
                if ("语言".contains(q) || "lang".contains(q) || "en".contains(q)) {
                    SpatialGhostIconButton(
                        text = strings.languageButtonLabel,
                        compact = true,
                        onClick = onCycleLanguage,
                    )
                }
                if ("智能体".contains(q) || "语音".contains(q) || "星澜".contains(q) || "唤醒".contains(q) || "思考".contains(q) || "nova".contains(q) || "wake".contains(q) || "reasoning".contains(q) || "agent".contains(q) || "voice".contains(q) || "a2a".contains(q) || "llm".contains(q) || "api".contains(q) || "pi".contains(q)) {
                    SpatialGlassButton(
                        text = if (isZh) "星澜 & A2A 配置" else "Nova & A2A Settings",
                        variant = GlassButtonVariant.PRIMARY,
                        compact = true,
                        onClick = {
                            searchQuery = ""
                            activeTab = 3
                        },
                    )
                }
            }
        } else {
            when (activeTab) {
                0 -> {
                    // Calm 2-column Space & Interaction panel: Actions left, Toggle rows right
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpatialSectionHeader(title = if (isZh) "PICO 原生系统能力" else "NATIVE PICO OS 6")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SpatialGlassButton(
                                    text = if (isZh) "PICO 系统壁纸 ↗" else "System Env ↗",
                                    variant = if (!isMrMode) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onSelectScene("pico_system_env_picker") },
                                )
                                SpatialGlassButton(
                                    text = if (isZh) "原生 3D 射线 ↗" else "OS 3D Ray ↗",
                                    variant = GlassButtonVariant.SECONDARY,
                                    compact = true,
                                    modifier = Modifier.weight(1f),
                                    onClick = { openPicoInteractionModeDialog(context) },
                                )
                            }
                            Text(
                                text = if (isZh) {
                                    "直接调用 PICO 系统原生 360° 虚拟环境与 3D 空间射线，零应用体积膨胀"
                                } else {
                                    "Uses native PICO OS 6 360° environments and system 3D spatial rays"
                                },
                                color = tokens.secondaryText.toComposeColor(),
                                style = SpatialTypography.badge,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1.1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            SpatialToggleRow(
                                title = if (isZh) "MR 实景透视" else "MR Passthrough",
                                checked = isMrMode,
                                onToggle = {
                                    if (isMrMode) onSelectScene("pico_shared_space")
                                    else onSelectScene(EnvironmentPackRegistry.ID_MR_PASSTHROUGH)
                                },
                            )
                            SpatialToggleRow(
                                title = if (isZh) "实时眼动光标" else "Live Eye Reticle",
                                checked = state.eyeGazeCursorEnabled,
                                onToggle = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleEyeGazeCursor) },
                            )
                            SpatialToggleRow(
                                title = if (isZh) "长按捏合右键" else "Long-Pinch Right Click",
                                checked = state.longPinchRightClickEnabled,
                                onToggle = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleLongPinchRightClick) },
                            )
                        }
                    }
                }

                1 -> {
                    // Clean 3-column visual color-swatch theme gallery
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SpatialUiThemeId.entries.chunked(3).forEach { trio ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                trio.forEach { themeId ->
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
                }

                2 -> {
                    // Cockpit Layout Presets + Arc & Wing Width Segmented Controls + Wing Toggles
                    val topologies = WorkspaceWindowTopology.entries
                    val topoIdx = topologies.indexOf(state.activeWindowTopology).coerceAtLeast(0)
                    val curves = listOf(12f, 18f, 22f, 28f, 34f)
                    val curveIdx = curves.indices.minByOrNull { abs(state.effectiveWingCurveDegrees - curves[it]) } ?: 2
                    val widths = listOf(300, 360, 420, 480)
                    val widthIdx = widths.indices.minByOrNull { abs(state.effectiveWingWidthDp - widths[it]) } ?: 1

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SpatialSegmentedControl(
                                options = topologies.map { strings.windowTopologyName(it) },
                                selectedIndex = topoIdx,
                                compact = true,
                                onSelect = { idx -> onSelectTopology(topologies[idx]) },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                SpatialGhostIconButton(
                                    text = if (isZh) "左翼" else "Left",
                                    active = state.leftWingVisible,
                                    compact = true,
                                    onClick = onToggleLeftWing,
                                )
                                SpatialGhostIconButton(
                                    text = if (isZh) "右翼" else "Right",
                                    active = state.rightWingVisible,
                                    compact = true,
                                    onClick = onToggleRightWing,
                                )
                                SpatialGhostIconButton(
                                    text = if (isZh) "顶栏仪表" else "Top Deck",
                                    active = state.expandedTopDeck,
                                    compact = true,
                                    onClick = onToggleTopDeck,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isZh) "弧度" else "Arc",
                                color = tokens.secondaryText.toComposeColor(),
                                style = SpatialTypography.meta,
                            )
                            SpatialSegmentedControl(
                                options = curves.map { "${it.toInt()}°" },
                                selectedIndex = curveIdx,
                                compact = true,
                                onSelect = { idx -> onSetCurve(curves[idx]) },
                            )
                            Text(
                                text = if (isZh) "翼宽" else "Width",
                                color = tokens.secondaryText.toComposeColor(),
                                style = SpatialTypography.meta,
                            )
                            SpatialSegmentedControl(
                                options = widths.map { "${it}dp" },
                                selectedIndex = widthIdx,
                                compact = true,
                                onSelect = { idx -> onSetWingWidth(widths[idx]) },
                            )
                        }
                    }
                }

                3 -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        AgentAndA2aSettingsSection(strings = strings)
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpatialGhostIconButton(
                            text = if (isZh) "左翼副屏串流" else "Left Wing PC",
                            compact = true,
                            onClick = { onBindWingStream(WingSlotSide.LEFT) },
                        )
                        SpatialGhostIconButton(
                            text = if (isZh) "右翼副屏串流" else "Right Wing PC",
                            compact = true,
                            onClick = { onBindWingStream(WingSlotSide.RIGHT) },
                        )
                        SpatialGhostIconButton(
                            text = if (isZh) "+ 独立串流窗" else "+ Stream Win",
                            compact = true,
                            onClick = { onOpenFloatingWindow(WorkspaceContainerId.AUX_LOG_PLANAR) },
                        )
                        SpatialGhostIconButton(
                            text = if (isZh) "+ 独立影院窗" else "+ Cinema Win",
                            compact = true,
                            onClick = { onOpenFloatingWindow(WorkspaceContainerId.CINEMA_PLAYER_PLANAR) },
                        )
                        SpatialGhostIconButton(
                            text = if (isZh) "+ 3D 体积窗" else "+ 3D Volume",
                            compact = true,
                            onClick = { onOpenFloatingWindow(WorkspaceContainerId.ASSET_PREVIEW_VOLUMETRIC) },
                        )
                        SpatialGhostIconButton(
                            text = strings.languageButtonLabel,
                            compact = true,
                            onClick = onCycleLanguage,
                        )
                        SpatialGhostIconButton(
                            text = if (isZh) "调试控制台" else "Debug Console",
                            compact = true,
                            onClick = onOpenDebugPanel,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Flagship 16:9 AI Visual Command Dashboard:
 * Combines a top 4-KPI telemetry bar, visual multi-agent orchestration pipeline graph,
 * interactive session cards, and live collaboration output + prompt command input.
 */
@Composable
private fun VisualCommandDashboardDeck(
    state: WorkspaceState,
    summary: AppRuntimeSummary,
    aetherHost: AetherPairedHostSummary,
    agentState: AgentCoordinatorUiState,
    voiceState: VoiceAssistantUiState,
    activePack: com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec,
    strings: WorkbenchStrings,
    dispatch: (WorkspaceAction) -> Unit,
    onEnterStreamDeck: () -> Unit,
    onEnterHybridDeck: () -> Unit,
    onRequestMicPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val pendingAgent = state.agents.firstOrNull { it.status == AgentSessionStatus.AWAITING_APPROVAL }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Top Visual Command KPI Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SpatialGlassCard(
                modifier = Modifier.weight(1f),
                contentPaddingDp = 12.dp,
            ) {
                Text(
                    text = if (isZh) "智能体编排中枢" else "AI Fleet",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${summary.runningAgents}/${state.agents.size} ${if (isZh) "运行中" else "Active"}",
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.sectionTitle,
                    )
                    SpatialStatusDot(color = Color(0xFF23D19E), sizeDp = 8.dp)
                }
                SpatialProgressBar(
                    progress = (summary.runningAgents.toFloat() / state.agents.size.coerceAtLeast(1)).coerceIn(0.25f, 1f),
                    accent = Color(0xFF23D19E),
                )
            }

            SpatialGlassCard(
                modifier = Modifier.weight(1f),
                accentOverride = if (pendingAgent != null) Color(0xFFF5A629) else null,
                contentPaddingDp = 12.dp,
                onClick = if (pendingAgent != null) {
                    {
                        dispatch(WorkspaceAction.SelectAgent(pendingAgent.id))
                        dispatch(WorkspaceAction.ApproveActiveAgent)
                    }
                } else {
                    null
                },
            ) {
                Text(
                    text = if (isZh) "待审批决策" else "Pending Approvals",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (pendingAgent != null) {
                            "${summary.pendingApprovals} ${if (isZh) "项待批" else "Waiting"}"
                        } else {
                            if (isZh) "全部已放行" else "All Clear"
                        },
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.sectionTitle,
                    )
                    if (pendingAgent != null) {
                        SpatialStatusTag(text = if (isZh) "点此批准" else "Approve", accent = Color(0xFFF5A629))
                    }
                }
                SpatialProgressBar(
                    progress = if (pendingAgent != null) 0.65f else 1f,
                    accent = if (pendingAgent != null) Color(0xFFF5A629) else Color(0xFF38BDF8),
                )
            }

            SpatialGlassCard(
                modifier = Modifier.weight(1f),
                contentPaddingDp = 12.dp,
                onClick = onEnterStreamDeck,
            ) {
                Text(
                    text = if (isZh) "16:9 桌面串流" else "16:9 PC Stream",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = aetherHost.hostName.ifBlank { "Windows PC" },
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.sectionTitle,
                        maxLines = 1,
                    )
                    SpatialStatusDot(
                        color = if (aetherHost.connected) Color(0xFF23D19E) else Color(0xFF38BDF8),
                        sizeDp = 8.dp,
                    )
                }
                Text(
                    text = if (aetherHost.connected) (if (isZh) "4K 实时在线 · 点此切全屏" else "4K Live · Tap Full") else (if (isZh) "点击进入 16:9 串流" else "Tap for 16:9 PC"),
                    color = tokens.accent.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                )
            }

            SpatialGlassCard(
                modifier = Modifier.weight(1f),
                contentPaddingDp = 12.dp,
                onClick = onEnterHybridDeck,
            ) {
                Text(
                    text = if (isZh) "双联与空间态势" else "Hybrid & Space",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
                val envKpiLabel = when (state.activeStageMode) {
                    null -> if (isZh) "PICO 系统环境" else "PICO System Env"
                    StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
                    else -> strings.environmentPackName(activePack)
                }
                Text(
                    text = envKpiLabel,
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                    maxLines = 1,
                )
                Text(
                    text = if (isZh) "点此进入 AI + 串流双联叠加" else "Tap for AI + PC Hybrid",
                    color = tokens.accent.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                )
            }
        }

        // 2. Main Visual Dashboard Split: Orchestration Graph + Sessions (Left) & Output Stream + Prompt (Right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Left: Visual Orchestration Flow Graph + Session Cards
            Column(
                modifier = Modifier
                    .weight(1.18f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Visual Multi-Agent Pipeline Flow Graph
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPaddingDp = 12.dp,
                ) {
                    Text(
                        text = if (isZh) "编排流拓扑 · 实时节点状态" else "Orchestration Pipeline",
                        color = tokens.secondaryText.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.agents.forEachIndexed { index, agent ->
                            val nodeAccent = when (agent.status) {
                                AgentSessionStatus.RUNNING -> Color(0xFF23D19E)
                                AgentSessionStatus.AWAITING_APPROVAL -> Color(0xFFF5A629)
                                AgentSessionStatus.COMPLETED -> Color(0xFF38BDF8)
                                AgentSessionStatus.IDLE -> Color(0xFF7FA6D6)
                            }
                            val selected = agent.id == state.activeAgentId
                            SpatialGlassCard(
                                modifier = Modifier.weight(1f),
                                accentOverride = if (selected) nodeAccent else null,
                                cornerRadiusDp = 12.dp,
                                contentPaddingDp = 8.dp,
                                onClick = { dispatch(WorkspaceAction.SelectAgent(agent.id)) },
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SpatialStatusDot(color = nodeAccent, sizeDp = 7.dp)
                                    Text(
                                        text = strings.agentName(agent),
                                        color = tokens.primaryText.toComposeColor(),
                                        style = SpatialTypography.buttonCompact,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    text = strings.agentStatusLabel(agent.status),
                                    color = nodeAccent,
                                    style = SpatialTypography.badge,
                                    maxLines = 1,
                                )
                            }
                            if (index < state.agents.lastIndex) {
                                Text(
                                    text = "→",
                                    color = tokens.accent.toComposeColor(),
                                    style = SpatialTypography.sectionTitle,
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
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
            }

            // Right: Live AI Output Feed + Command Input
            Column(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SpatialGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPaddingDp = 14.dp,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isZh) "星澜 · 对话" else "Nova · Conversation",
                            color = tokens.primaryText.toComposeColor(),
                            style = SpatialTypography.cardTitle,
                        )
                        SpatialStatusTag(
                            text = if (agentState.a2aHostRunning) {
                                "A2A · ${agentState.remoteAgents.size} peers"
                            } else {
                                strings.agentStatusLabel(state.activeAgent.status)
                            },
                            accent = if (agentState.a2aHostRunning) Color(0xFF23D19E) else tokens.accent.toComposeColor(),
                        )
                    }
                    val feedScrollState = rememberScrollState()
                    LaunchedEffect(
                        agentState.messages.size,
                        agentState.isRunning,
                        agentState.activeToolLabel,
                        agentState.activeTurnTools.size,
                    ) {
                        feedScrollState.animateScrollTo(feedScrollState.maxValue)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(feedScrollState),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PiAgentConversationFeed(
                            entries = agentState.messages,
                            isRunning = agentState.isRunning,
                            activeToolLabel = agentState.activeToolLabel,
                            activeTurnTools = agentState.activeTurnTools,
                            isZh = isZh,
                        )
                    }
                }

                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPaddingDp = 10.dp,
                ) {
                    val submitToPiAgent: (InputSourceModality) -> Unit = { _ ->
                        val draft = state.promptDraft.trim()
                        if (draft.isNotEmpty()) {
                            dispatch(WorkspaceAction.UpdatePromptDraft(""))
                            SpatialAgentCoordinator.submitPrompt(draft, fromVoice = false)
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
                            placeholder = {
                                Text(
                                    text = if (isZh) "喊「星澜同学」或输入指令（如：切到串流并关右翼 / 发现远端 Agent）" else strings.promptPlaceholder,
                                    color = tokens.secondaryText.toComposeColor(),
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = { submitToPiAgent(InputSourceModality.VIRTUAL_KEYBOARD) },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .onPreviewKeyEvent { keyEvent ->
                                    if (keyEvent.type == KeyEventType.KeyUp && keyEvent.key == Key.Enter) {
                                        submitToPiAgent(InputSourceModality.HARDWARE_KEYBOARD)
                                        true
                                    } else {
                                        false
                                    }
                                },
                        )
                        SpatialGhostIconButton(
                            text = if (voiceState.phase == com.spatialworkbench.agentworkbench.platform.VoiceAssistantPhase.LISTENING) "⏹" else "🎙",
                            active = voiceState.phase == com.spatialworkbench.agentworkbench.platform.VoiceAssistantPhase.LISTENING,
                            tooltipText = if (isZh) "语音输入" else "Voice Input",
                            onClick = {
                                if (!voiceState.hasMicPermission) onRequestMicPermission()
                                else SpatialAgentCoordinator.toggleVoiceCapture()
                            },
                        )
                        SpatialGlassButton(
                            text = strings.sendButton,
                            variant = GlassButtonVariant.PRIMARY,
                            onClick = { submitToPiAgent(InputSourceModality.VIRTUAL_KEYBOARD) },
                        )
                    }
                }
            }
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
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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

        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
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
        modifier = Modifier.fillMaxWidth(),
        accentOverride = if (selected) accent else null,
        contentPaddingDp = 14.dp,
        onClick = onSelect,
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
                    style = SpatialTypography.sectionTitle,
                )
                Text(
                    text = strings.agentRole(agent),
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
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
            style = SpatialTypography.body,
            maxLines = 2,
        )

        SpatialProgressBar(
            progress = progress,
            accent = accent,
        )
    }
}

private fun healthColorFor(health: AppHealthState): Color = when (health) {
    AppHealthState.NOMINAL -> Color(0xFF60A5FA)
    AppHealthState.ACTIVE_WORK -> Color(0xFF23D19E)
    AppHealthState.ATTENTION_NEEDED -> Color(0xFFF5A629)
    AppHealthState.INTERRUPTED -> Color(0xFFEB4752)
}
