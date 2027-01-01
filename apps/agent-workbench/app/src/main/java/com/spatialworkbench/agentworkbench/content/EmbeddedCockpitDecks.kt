package com.spatialworkbench.agentworkbench.content

import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.core.app.ActivityCompat
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton
import com.aetherdesk.sdk.AetherStreamState
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.pico.spatial.ui.platform.Material
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchStrings
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.media.CinemaModeSession
import com.spatialworkbench.agentworkbench.media.CinemaModeUi
import com.spatialworkbench.agentworkbench.media.CinemaPlaybackEngine
import com.spatialworkbench.agentworkbench.media.CinemaPresentationMode
import com.spatialworkbench.agentworkbench.media.CinemaReminderOverlay
import com.spatialworkbench.agentworkbench.media.CinemaReminderPolicy
import com.spatialworkbench.agentworkbench.media.CinemaVideoSurface
import com.spatialworkbench.agentworkbench.media.LocalMediaSelectionControls
import com.spatialworkbench.agentworkbench.media.rememberLocalMediaPicker
import com.spatialworkbench.agentworkbench.platform.AetherStreamBridge
import com.spatialworkbench.agentworkbench.platform.SpatialHandLaserController
import com.spatialworkbench.agentworkbench.platform.WorkspacePrefsStore
import com.spatialworkbench.agentworkbench.spatialkit.AetherPairedHostSummary
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorActionKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBanner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEyeGazeCursorGrid
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHandLaserOverlay
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingTask
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSpinner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryHudOverlay
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryHudSpec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.openPicoInteractionModeDialog
import com.spatialworkbench.agentworkbench.spatialkit.spatialInteractiveHover
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.streaming.AetherTargetValidator
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectState
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.StreamControlMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val LONG_PRESS_RIGHT_CLICK_DELAY_MS = 420L
internal const val LONG_PRESS_RIGHT_CLICK_HOLD_MS = 30L

/**
 * Fires a paired right-click after [holdDelayMs] and guarantees [onRelease] runs once if
 * [onPressDown] ran, even when cancelled during [clickHoldMs].
 */
internal suspend fun runLongPressRightClick(
    isStillValid: () -> Boolean,
    onRightFired: () -> Unit,
    onPressDown: () -> Unit,
    onRelease: () -> Unit,
    holdDelayMs: Long = LONG_PRESS_RIGHT_CLICK_DELAY_MS,
    clickHoldMs: Long = LONG_PRESS_RIGHT_CLICK_HOLD_MS,
    delayFn: suspend (Long) -> Unit = { delay(it) },
) {
    delayFn(holdDelayMs)
    if (!coroutineContext.isActive || !isStillValid()) return
    onRightFired()
    var downSent = false
    try {
        onPressDown()
        downSent = true
        delayFn(clickHoldMs)
    } finally {
        if (downSent) {
            onRelease()
        }
    }
}

/**
 * Zero-overlap embedded 4K AetherDesk PC Desktop surface rendered directly inside the Center
 * Cockpit Deck (used by `PC_STREAM_COCKPIT` and `ALL_IN_ONE_DASHBOARD`) so users view and control
 * their paired Windows PC without stacking overlapping popup windows in front of the workbench.
 */
@Composable
fun EmbeddedAetherDesktopDeck(
    slotId: String,
    compact: Boolean,
    strings: WorkbenchStrings,
    onPopOutWindow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val tokens = LocalSpatialThemeTokens.current
    val v2Colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val state by SpatialWorkspaceStore.state.collectAsState()

    val aetherSlot = remember(context, slotId) { AetherStreamBridge.slotFor(context, slotId) }
    val fallbackState = remember(slotId) { AetherStreamState(slotId = slotId) }
    val aetherState by (aetherSlot?.state?.collectAsState() ?: remember { mutableStateOf(fallbackState) })
    val reconnectState by (aetherSlot?.reconnectState?.collectAsState() ?: remember { mutableStateOf(AetherReconnectState()) })
    val restoredTarget = remember(context) { WorkspacePrefsStore.loadAetherTarget(context) }

    var activeSurfaceRef by remember { mutableStateOf<Surface?>(null) }
    var autoConnectTriggered by remember(slotId) { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var pointerHovered by remember { mutableStateOf(false) }
    var pointerPressed by remember { mutableStateOf(false) }
    var rightClickFlash by remember { mutableStateOf(false) }
    var showOverflowControls by remember(slotId) { mutableStateOf(false) }
    val streamFocusRequester = remember(slotId) { FocusRequester() }
    var localCursorNorm by remember { mutableStateOf(0.5f to 0.5f) }
    val density = LocalDensity.current
    val gestureScope = rememberCoroutineScope()
    val mouseModeOn = state.streamMouseModeEnabled
    val eyeCursorOn = state.eyeGazeCursorEnabled
    val controlMode = state.streamControlMode
    val isLaserMode = controlMode == StreamControlMode.HAND_LASER_PRECISION
    val longPinchRightOn = state.longPinchRightClickEnabled
    val handLaser by SpatialHandLaserController.state.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused

    // Never leave a remote mouse button or key held while the cockpit is backgrounded or paused.
    DisposableEffect(lifecycleOwner, aetherSlot) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                aetherSlot?.releaseHeldInputs()
                pointerPressed = false
                pointerHovered = false
                rightClickFlash = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            aetherSlot?.releaseHeldInputs()
            pointerPressed = false
            pointerHovered = false
            rightClickFlash = false
        }
    }

    // Release held remote inputs immediately when the spatial window loses focus.
    LaunchedEffect(isWindowFocused, aetherSlot) {
        if (!isWindowFocused) {
            aetherSlot?.releaseHeldInputs()
            pointerPressed = false
            pointerHovered = false
            rightClickFlash = false
        }
    }

    var handPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                "com.picovr.permission.HAND_TRACKING",
            ) == PackageManager.PERMISSION_GRANTED,
        )
    }

    LaunchedEffect(isLaserMode) {
        if (!isLaserMode) return@LaunchedEffect
        var granted = ContextCompat.checkSelfPermission(
            context,
            "com.picovr.permission.HAND_TRACKING",
        ) == PackageManager.PERMISSION_GRANTED
        handPermissionGranted = granted
        if (!granted) {
            var ctx = context
            while (ctx is ContextWrapper && ctx !is Activity) {
                ctx = ctx.baseContext
            }
            if (ctx is Activity) {
                ActivityCompat.requestPermissions(
                    ctx,
                    arrayOf("com.picovr.permission.HAND_TRACKING"),
                    1042,
                )
            }
            // Wait for user to approve PICO OS 6 runtime permission dialog, then immediately start tracking
            for (attempt in 0 until 60) {
                delay(500)
                granted = ContextCompat.checkSelfPermission(
                    context,
                    "com.picovr.permission.HAND_TRACKING",
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    handPermissionGranted = true
                    break
                }
            }
        }
    }

    DisposableEffect(isLaserMode, handPermissionGranted) {
        val started = isLaserMode && handPermissionGranted
        if (started) {
            SpatialHandLaserController.acquire()
        }
        onDispose {
            if (started) {
                SpatialHandLaserController.release()
            }
        }
    }

    // 90Hz Hand-Laser live desktop cursor movement + short-pinch left / long-pinch right / drag.
    // Single persistent collector avoids 90Hz coroutine restarts and guarantees release of any held
    // remote mouse button when the hand leaves FOV, disconnects, or leaves laser mode.
    val latestLongPinchRight = androidx.compose.runtime.rememberUpdatedState(longPinchRightOn)

    LaunchedEffect(isLaserMode, mouseModeOn, aetherState.isConnected, aetherSlot) {
        if (!isLaserMode || !mouseModeOn || !aetherState.isConnected || aetherSlot == null) return@LaunchedEffect
        var prevPinched = false
        var leftDownSent = false
        var rightFired = false
        var pressOrigin = 0.5f to 0.5f
        var lastNorm = 0.5f to 0.5f
        var holdJob: Job? = null
        var holdToken = 0L
        try {
            SpatialHandLaserController.state.collect { hl ->
                if (!hl.handVisible) {
                    holdToken += 1L
                    holdJob?.cancel()
                    holdJob = null
                    if (prevPinched && leftDownSent) {
                        aetherSlot.sendMouseButton(lastNorm.first, lastNorm.second, AetherMouseButton.LEFT, false)
                    }
                    aetherSlot.releaseHeldInputs()
                    prevPinched = false
                    leftDownSent = false
                    rightFired = false
                    rightClickFlash = false
                    return@collect
                }
                val nx = hl.normX
                val ny = hl.normY
                lastNorm = nx to ny
                aetherSlot.sendPointerMove(nx, ny)
                val nowPinched = hl.isPinched
                if (nowPinched && !prevPinched) {
                    prevPinched = true
                    pressOrigin = nx to ny
                    leftDownSent = false
                    rightFired = false
                    rightClickFlash = false
                    holdToken += 1L
                    val token = holdToken
                    holdJob?.cancel()
                    if (latestLongPinchRight.value) {
                        val origin = pressOrigin
                        holdJob = launch {
                            runLongPressRightClick(
                                isStillValid = { holdToken == token && prevPinched && !leftDownSent },
                                onRightFired = {
                                    rightFired = true
                                    rightClickFlash = true
                                },
                                onPressDown = {
                                    aetherSlot.sendMouseButton(origin.first, origin.second, AetherMouseButton.RIGHT, true)
                                },
                                onRelease = {
                                    if (holdToken == token) {
                                        aetherSlot.releaseMouseButtonIfHeld(origin.first, origin.second, AetherMouseButton.RIGHT)
                                    }
                                },
                            )
                        }
                    } else {
                        leftDownSent = true
                        aetherSlot.sendMouseButton(nx, ny, AetherMouseButton.LEFT, true)
                    }
                } else if (nowPinched && prevPinched) {
                    if (!leftDownSent && !rightFired) {
                        val moved = hypot(nx - pressOrigin.first, ny - pressOrigin.second)
                        if (moved > 0.014f) {
                            holdToken += 1L
                            holdJob?.cancel()
                            holdJob = null
                            leftDownSent = true
                            aetherSlot.sendMouseButton(pressOrigin.first, pressOrigin.second, AetherMouseButton.LEFT, true)
                        }
                    }
                } else if (!nowPinched && prevPinched) {
                    prevPinched = false
                    holdToken += 1L
                    holdJob?.cancel()
                    holdJob = null
                    if (leftDownSent) {
                        aetherSlot.sendMouseButton(nx, ny, AetherMouseButton.LEFT, false)
                    } else if (rightFired) {
                        aetherSlot.releaseMouseButtonIfHeld(pressOrigin.first, pressOrigin.second, AetherMouseButton.RIGHT)
                    } else {
                        aetherSlot.sendMouseButton(nx, ny, AetherMouseButton.LEFT, true)
                        aetherSlot.sendMouseButton(nx, ny, AetherMouseButton.LEFT, false)
                    }
                    leftDownSent = false
                    rightFired = false
                    rightClickFlash = false
                }
            }
        } finally {
            holdToken += 1L
            holdJob?.cancel()
            // Covers LEFT drag, RIGHT long-press and any key held when leaving laser mode or disconnecting.
            aetherSlot.releaseHeldInputs()
            rightClickFlash = false
        }
    }

    val connectNow: () -> Unit = {
        val slot = aetherSlot
        val normalized = AetherTargetValidator.normalize(
            rawHostOrShorthand = restoredTarget.hostId,
            rawDirectAddr = restoredTarget.directAddr,
            rawRelayUrl = restoredTarget.relayUrl,
            qualityPreset = aetherState.qualityPreset,
            targetFps = aetherState.targetFps,
        )
        if (slot != null && normalized != null) {
            activeSurfaceRef?.takeIf { it.isValid }?.let { slot.attachSurface(it) }
            slot.connect(
                AetherConnectTarget(
                    hostId = normalized.hostId,
                    directAddr = normalized.directAddr,
                    relayUrl = normalized.relayUrl,
                    relayToken = normalized.relayToken,
                    qualityPreset = normalized.qualityPreset,
                    targetFps = normalized.targetFps,
                ),
            )
        }
    }

    LaunchedEffect(aetherState.connectionState, aetherState.hostName) {
        if (!aetherState.isConnected) {
            aetherSlot?.releaseHeldInputs()
            pointerPressed = false
            pointerHovered = false
            rightClickFlash = false
        }
        SpatialWorkspaceStore.updateAetherHostSlot(slotId) {
            it.copy(
                hostId = aetherState.hostId.ifBlank { restoredTarget.hostId },
                hostName = aetherState.hostName.ifBlank { restoredTarget.hostName.ifBlank { it.hostName } },
                directAddr = restoredTarget.directAddr.ifBlank { it.directAddr },
                connected = aetherState.connectionState == AetherConnectionState.CONNECTED,
                connecting = aetherState.connectionState == AetherConnectionState.CONNECTING,
            )
        }
    }

    LaunchedEffect(slotId, activeSurfaceRef, restoredTarget.hostId, restoredTarget.autoConnect) {
        if (autoConnectTriggered) return@LaunchedEffect
        if (!restoredTarget.autoConnect || restoredTarget.hostId.isBlank()) return@LaunchedEffect
        if (aetherState.isConnected || aetherState.connectionState == AetherConnectionState.CONNECTING) {
            autoConnectTriggered = true
            return@LaunchedEffect
        }
        if (activeSurfaceRef == null) delay(180)
        autoConnectTriggered = true
        connectNow()
    }

    DisposableEffect(slotId) {
        onDispose {
            SpatialWorkspaceStore.clearAetherHostSlot(slotId)
            aetherSlot?.releaseHeldInputs()
            aetherSlot?.disconnect()
            val ownedSurface = activeSurfaceRef
            if (ownedSurface != null) {
                aetherSlot?.detachSurface(ownedSurface)
                ownedSurface.release()
                activeSurfaceRef = null
            }
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Compact status & action strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val dotColor = when (aetherState.connectionState) {
                    AetherConnectionState.CONNECTED -> v2Colors.success.toComposeColor()
                    AetherConnectionState.CONNECTING -> v2Colors.warn.toComposeColor()
                    AetherConnectionState.ERROR -> v2Colors.danger.toComposeColor()
                    else -> v2Colors.accentCyan.toComposeColor()
                }
                SpatialStatusDot(color = dotColor, sizeDp = 8.dp)
                val hostLabel = aetherState.hostName.ifBlank { restoredTarget.hostName.ifBlank { "Windows PC" } }
                val tel = aetherState.telemetry
                val subtitle = if (aetherState.isConnected) {
                    val fpsStr = tel?.let { String.format(Locale.US, "%.0f fps · %.1fms", it.fps, it.rttMs) } ?: "60 fps"
                    "$hostLabel · ${aetherState.codec.uppercase(Locale.US)} ${aetherState.displayWidth}×${aetherState.displayHeight} · $fpsStr"
                } else {
                    "$hostLabel · ${if (isZh) "零重叠直嵌桌面" else "Cockpit Direct Stream"}"
                }
                Text(
                    text = subtitle,
                    color = tokens.primaryText.toComposeColor(),
                    style = if (compact) SpatialTypography.meta else SpatialTypography.cardTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Single unified segmented toggle for Eye+Pinch vs Hand-Laser (replaces multi-button clutter)
                SpatialSegmentedControl(
                    options = if (isZh) listOf("眼动", "激光") else listOf("Eye", "Laser"),
                    selectedIndex = if (isLaserMode) 1 else 0,
                    compact = true,
                    onSelect = { idx ->
                        val target = if (idx == 1) StreamControlMode.HAND_LASER_PRECISION else StreamControlMode.EYE_GAZE_PINCH
                        if (target != controlMode) {
                            aetherSlot?.releaseHeldInputs()
                            pointerPressed = false
                            rightClickFlash = false
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.SetStreamControlMode(target))
                        }
                    },
                )
                if (isLaserMode && !compact) {
                    SpatialGhostIconButton(
                        text = if (isZh) "系统射线" else "OS Ray",
                        compact = true,
                        onClick = { openPicoInteractionModeDialog(context) },
                    )
                }
                if (!aetherState.isConnected && compact && restoredTarget.hostId.isNotBlank()) {
                    SpatialGlassButton(
                        text = if (isZh) "连接" else "Connect",
                        variant = GlassButtonVariant.PRIMARY,
                        compact = true,
                        loading = aetherState.connectionState == AetherConnectionState.CONNECTING,
                        onClick = connectNow,
                    )
                }
                SpatialGhostIconButton(
                    text = "•••",
                    active = showOverflowControls,
                    compact = true,
                    tooltipText = if (isZh) "串流控制与更多选项" else "Stream Controls",
                    contentDesc = if (isZh) "更多串流控制" else "More Stream Controls",
                    onClick = { showOverflowControls = !showOverflowControls },
                )
            }
        }

        // Progressive-disclosure overflow bar: keeps 16:9 canvas serene until user taps •••
        if (showOverflowControls) {
            val barShape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(barShape)
                    .background(tokens.cardFill.toComposeColor(alphaScale = 0.88f))
                    .border(0.8.dp, tokens.borderColor.toComposeColor(alphaScale = 0.52f), barShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGhostIconButton(
                    text = if (isZh) "长按右键" else "Hold=Right",
                    active = longPinchRightOn,
                    compact = true,
                    onClick = { SpatialWorkspaceStore.dispatch(WorkspaceAction.ToggleLongPinchRightClick) },
                )
                if (isLaserMode) {
                    SpatialGhostIconButton(
                        text = if (isZh) "归中" else "Center",
                        compact = true,
                        onClick = { SpatialHandLaserController.recenter() },
                    )
                }
                SpatialGhostIconButton(
                    text = if (isZh) "系统 3D 射线" else "OS 3D Ray",
                    compact = true,
                    onClick = { openPicoInteractionModeDialog(context) },
                )
                if (aetherState.isConnected) {
                    SpatialSegmentedControl(
                        options = AetherTargetValidator.QUALITY_PRESETS,
                        selectedIndex = AetherTargetValidator.QUALITY_PRESETS
                            .indexOf(aetherState.qualityPreset)
                            .coerceAtLeast(0),
                        compact = true,
                        onSelect = { idx ->
                            aetherSlot?.updateQuality(
                                AetherTargetValidator.QUALITY_PRESETS[idx],
                                aetherState.targetFps,
                            )
                        },
                    )
                    SpatialGhostIconButton(
                        text = if (isZh) "关键帧" else "IDR",
                        compact = true,
                        onClick = { aetherSlot?.requestKeyframe() },
                    )
                    SpatialGhostIconButton(
                        text = if (isZh) "断开" else "Disconnect",
                        compact = true,
                        onClick = {
                            aetherSlot?.releaseHeldInputs()
                            pointerPressed = false
                            pointerHovered = false
                            rightClickFlash = false
                            aetherSlot?.disconnect()
                            showOverflowControls = false
                        },
                    )
                }
                SpatialGhostIconButton(
                    text = if (isZh) "独立窗 ↗" else "Pop Out ↗",
                    compact = true,
                    onClick = {
                        showOverflowControls = false
                        onPopOutWindow()
                    },
                )
            }
        }

        // Exact Aspect-Ratio Preserved 4K Video Stage (zero stretching/squashing on any window resize)
        // + High-Visibility Eye-Gaze / Pointer Spatial Mouse Reticle
        val surfaceShape = RoundedCornerShape(tokens.cardCornerRadiusDp.dp)
        val streamAspect = remember(aetherState.displayWidth, aetherState.displayHeight) {
            if (aetherState.displayWidth > 0 && aetherState.displayHeight > 0) {
                (aetherState.displayWidth.toFloat() / aetherState.displayHeight.toFloat()).coerceIn(1.1f, 3.6f)
            } else {
                16f / 9f
            }
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(surfaceShape)
                .background(StreamSurfaceAlwaysDark.canvasBackground.toComposeColor())
                .border(
                    width = if (pointerHovered || pointerPressed) 1.8.dp else tokens.cardBorderWidthDp.dp,
                    color = if (pointerHovered || pointerPressed) {
                        StreamSurfaceAlwaysDark.colors.accent.toComposeColor()
                    } else {
                        StreamSurfaceAlwaysDark.colors.border.toComposeColor()
                    },
                    shape = surfaceShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else streamAspect
            val fittedWidth = if (containerAspect > streamAspect) {
                (maxHeight.value * streamAspect).dp
            } else {
                maxWidth
            }
            val fittedHeight = if (containerAspect > streamAspect) {
                maxHeight
            } else {
                (maxWidth.value / streamAspect).dp
            }

            Box(
                modifier = Modifier
                    .width(fittedWidth)
                    .height(fittedHeight)
                    .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.cardSmDp.dp))
                    .background(StreamSurfaceAlwaysDark.canvasBackground.toComposeColor())
                    .focusRequester(streamFocusRequester)
                    .focusable()
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            aetherSlot?.setFocusActive(true)
                        } else {
                            aetherSlot?.setFocusActive(false)
                            aetherSlot?.releaseHeldInputs()
                            pointerPressed = false
                            pointerHovered = false
                            rightClickFlash = false
                        }
                    }
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(state.surfaceState.activeButton, aetherState.isConnected, canvasSize, mouseModeOn, longPinchRightOn) {
                        if (!aetherState.isConnected) return@pointerInput
                        var held = false
                        var leftDownSent = false
                        var rightClickFired = false
                        var pressStartPx = 0f to 0f
                        var pressStartNorm = 0.5f to 0.5f
                        var last = 0.5f to 0.5f
                        var holdJob: Job? = null
                        var holdToken = 0L
                        val defaultBtn = if (state.surfaceState.activeButton == PointerButton.SECONDARY) {
                            AetherMouseButton.RIGHT
                        } else {
                            AetherMouseButton.LEFT
                        }
                        try {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull() ?: continue
                                    val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                    val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                    val normX = (change.position.x / w).coerceIn(0f, 1f)
                                    val normY = (change.position.y / h).coerceIn(0f, 1f)
                                    last = normX to normY
                                    localCursorNorm = last
                                    if (!mouseModeOn) continue
                                    when (event.type) {
                                        PointerEventType.Enter, PointerEventType.Move -> {
                                            pointerHovered = true
                                            aetherSlot?.sendPointerMove(normX, normY)
                                            if (held && !leftDownSent && !rightClickFired) {
                                                val distPx = hypot(
                                                    change.position.x - pressStartPx.first,
                                                    change.position.y - pressStartPx.second,
                                                )
                                                if (distPx > 14f) {
                                                    // User is dragging -> cancel long-press right-click and start left drag
                                                    holdToken += 1L
                                                    holdJob?.cancel()
                                                    holdJob = null
                                                    leftDownSent = true
                                                    aetherSlot?.sendMouseButton(
                                                        pressStartNorm.first,
                                                        pressStartNorm.second,
                                                        AetherMouseButton.LEFT,
                                                        true,
                                                    )
                                                }
                                            }
                                        }
                                        PointerEventType.Press -> {
                                            aetherSlot?.setFocusActive(true)
                                            runCatching { streamFocusRequester.requestFocus() }
                                            pointerHovered = true
                                            pointerPressed = true
                                            rightClickFlash = false
                                            held = true
                                            leftDownSent = false
                                            rightClickFired = false
                                            pressStartPx = change.position.x to change.position.y
                                            pressStartNorm = normX to normY
                                            change.consume()
                                            aetherSlot?.sendPointerMove(normX, normY)
                                            holdToken += 1L
                                            val token = holdToken
                                            holdJob?.cancel()
                                            if (longPinchRightOn && defaultBtn == AetherMouseButton.LEFT) {
                                                holdJob = gestureScope.launch {
                                                    val origin = pressStartNorm
                                                    runLongPressRightClick(
                                                        isStillValid = {
                                                            holdToken == token && held && !leftDownSent
                                                        },
                                                        onRightFired = {
                                                            rightClickFired = true
                                                            rightClickFlash = true
                                                        },
                                                        onPressDown = {
                                                            aetherSlot?.sendMouseButton(
                                                                origin.first,
                                                                origin.second,
                                                                AetherMouseButton.RIGHT,
                                                                true,
                                                            )
                                                        },
                                                        onRelease = {
                                                            if (holdToken == token) {
                                                                aetherSlot?.releaseMouseButtonIfHeld(
                                                                    origin.first,
                                                                    origin.second,
                                                                    AetherMouseButton.RIGHT,
                                                                )
                                                            }
                                                        },
                                                    )
                                                }
                                            } else {
                                                leftDownSent = true
                                                aetherSlot?.sendMouseButton(normX, normY, defaultBtn, true)
                                            }
                                        }
                                        PointerEventType.Release -> {
                                            holdToken += 1L
                                            holdJob?.cancel()
                                            holdJob = null
                                            pointerPressed = false
                                            rightClickFlash = false
                                            change.consume()
                                            if (held) {
                                                if (leftDownSent) {
                                                    aetherSlot?.sendMouseButton(normX, normY, defaultBtn, false)
                                                } else if (rightClickFired) {
                                                    aetherSlot?.releaseMouseButtonIfHeld(
                                                        pressStartNorm.first,
                                                        pressStartNorm.second,
                                                        AetherMouseButton.RIGHT,
                                                    )
                                                } else {
                                                    // Quick pinch (< 420ms) -> instant Left Click
                                                    aetherSlot?.sendMouseButton(normX, normY, AetherMouseButton.LEFT, true)
                                                    aetherSlot?.sendMouseButton(normX, normY, AetherMouseButton.LEFT, false)
                                                }
                                            }
                                            held = false
                                            leftDownSent = false
                                            rightClickFired = false
                                        }
                                        PointerEventType.Exit -> {
                                            holdToken += 1L
                                            holdJob?.cancel()
                                            holdJob = null
                                            pointerHovered = false
                                            aetherSlot?.releaseHeldInputs()
                                            held = false
                                            leftDownSent = false
                                            rightClickFired = false
                                            pointerPressed = false
                                            rightClickFlash = false
                                        }
                                        PointerEventType.Scroll -> {
                                            aetherSlot?.sendMouseScroll(change.scrollDelta.x, change.scrollDelta.y)
                                        }
                                        else -> Unit
                                    }
                                }
                            }
                        } finally {
                            holdToken += 1L
                            holdJob?.cancel()
                            // Covers cancelled gestures, mode switches, disconnects and RIGHT long-press cleanup.
                            aetherSlot?.releaseHeldInputs()
                            pointerPressed = false
                            pointerHovered = false
                            rightClickFlash = false
                        }
                    }
                    .onPreviewKeyEvent { keyEvent ->
                        if (aetherState.isConnected) {
                            val pressed = keyEvent.type == KeyEventType.KeyDown
                            val released = keyEvent.type == KeyEventType.KeyUp
                            if (pressed || released) {
                                return@onPreviewKeyEvent aetherSlot?.sendAndroidKeyCode(keyEvent.key.nativeKeyCode, pressed) == true
                            }
                        }
                        false
                    },
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            isOpaque = false
                            isClickable = false
                            isFocusable = false
                            isFocusableInTouchMode = false
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    val surf = Surface(st)
                                    activeSurfaceRef?.release()
                                    activeSurfaceRef = surf
                                    aetherSlot?.attachSurface(surf)
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    val owned = activeSurfaceRef
                                    if (owned != null) {
                                        aetherSlot?.detachSurface(owned)
                                        owned.release()
                                        activeSurfaceRef = null
                                    }
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                            }
                        }
                    },
                )

                if (!aetherState.isConnected) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (aetherState.connectionState == AetherConnectionState.CONNECTING) {
                            SpatialSpinner(
                                sizeDp = 28.dp,
                                color = StreamSurfaceAlwaysDark.colors.accentCyan.toComposeColor(),
                                strokeWidthDp = 2.8.dp,
                            )
                        } else if (reconnectState.isRetrying) {
                            SpatialSpinner(
                                sizeDp = 24.dp,
                                color = StreamSurfaceAlwaysDark.colors.warn.toComposeColor(),
                                strokeWidthDp = 2.6.dp,
                            )
                        }
                        val statusText = when {
                            reconnectState.isRetrying -> if (isZh) {
                                "自动重连 ${reconnectState.attempt}/${reconnectState.maxAttempts} · ${reconnectState.nextRetryInMs / 1000}s"
                            } else {
                                "Reconnecting ${reconnectState.attempt}/${reconnectState.maxAttempts} · ${reconnectState.nextRetryInMs / 1000}s"
                            }
                            aetherState.connectionState == AetherConnectionState.CONNECTING ->
                                if (isZh) "正在连接 ${restoredTarget.hostName.ifBlank { "Windows PC" }}…" else "Connecting PC…"
                            aetherState.connectionState == AetherConnectionState.ERROR ->
                                if (isZh) "连接中断 · 点击重连" else "Connection Error"
                            else -> if (isZh) "16:9 4K 电脑串流就绪" else "16:9 4K Stream Ready"
                        }
                        StreamSurfaceStatusBadge(
                            model = StreamSurfaceBadges.connection(
                                kind = when {
                                    reconnectState.isRetrying -> StreamSurfaceBadgeKind.RECONNECTING
                                    aetherState.connectionState == AetherConnectionState.CONNECTING -> StreamSurfaceBadgeKind.CONNECTING
                                    aetherState.connectionState == AetherConnectionState.ERROR -> StreamSurfaceBadgeKind.ERROR
                                    else -> StreamSurfaceBadgeKind.READY
                                },
                                text = statusText,
                            ),
                        )
                        val detailError = reconnectState.lastError ?: aetherState.lastError
                        if (!detailError.isNullOrBlank()) {
                            SpatialErrorBanner(
                                model = StreamSurfaceErrorModels.detailError(detailError, isZh),
                                theme = SpatialDesignThemeV2.SPATIAL_DARK,
                                onAction = { kind ->
                                    when (kind) {
                                        SpatialErrorActionKind.RETRY -> connectNow()
                                        SpatialErrorActionKind.CANCEL -> aetherSlot?.disconnect()
                                        SpatialErrorActionKind.ROLLBACK -> Unit
                                    }
                                },
                            )
                        }
                        if (detailError.isNullOrBlank() && reconnectState.isRetrying) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SpatialGlassButton(
                                    text = if (isZh) "立即重连" else "Retry Now",
                                    variant = GlassButtonVariant.PRIMARY,
                                    compact = true,
                                    onClick = connectNow,
                                )
                                SpatialGhostIconButton(
                                    text = if (isZh) "取消重连" else "Cancel",
                                    compact = true,
                                    onClick = { aetherSlot?.disconnect() },
                                )
                            }
                        } else if (detailError.isNullOrBlank() &&
                            aetherState.connectionState != AetherConnectionState.CONNECTING &&
                            restoredTarget.hostId.isNotBlank()
                        ) {
                            SpatialGlassButton(
                                text = if (isZh) "连接 ${restoredTarget.hostName.ifBlank { "Windows PC" }}" else "Connect PC",
                                variant = GlassButtonVariant.PRIMARY,
                                compact = true,
                                onClick = connectNow,
                            )
                        }
                    }
                } else {
                    if (isLaserMode) {
                        // Precision Hand-Laser Mode: live 90Hz virtual laser beam + pinpoint dot (no eye-gaze grid)
                        if (handLaser.handVisible) {
                            SpatialHandLaserOverlay(
                                normX = handLaser.normX,
                                normY = handLaser.normY,
                                usingRightHand = handLaser.usingRightHand,
                                pressed = handLaser.isPinched,
                                rightClickActive = rightClickFlash,
                            )
                        } else {
                            StreamSurfaceStatusBadge(
                                model = StreamSurfaceBadges.connection(
                                    kind = StreamSurfaceBadgeKind.READY,
                                    text = when {
                                        !handPermissionGranted -> if (isZh) "请先允许手势追踪权限，或点「系统射线」切换 PICO 原生 3D 手势射线" else "Grant Hand Tracking or tap OS Ray"
                                        !handLaser.supported -> if (isZh) "共享空间由系统接管 3D 射线 · 点「系统射线」开启 PICO 原生手势激光" else "Tap OS Ray for native PICO 3D Hand Laser"
                                        else -> if (isZh) "手势激光就绪 · 抬手对准画面（或点「系统射线」切原生 3D 射线）" else "Hand Laser Ready · Raise hand or tap OS Ray"
                                    },
                                ),
                            )
                        }
                    } else {
                        // Eye+Pinch Mode: 16ms instant-snap 90Hz compositor Eye-Gaze Focus Reticle Grid
                        SpatialEyeGazeCursorGrid(
                            enabled = eyeCursorOn,
                            columns = if (compact) 16 else 28,
                            rows = if (compact) 9 else 16,
                        )
                    }

                    // Transient press pulse ONLY while fingers are actively pinched — ZERO lingering click stamp after release!
                    if (mouseModeOn && pointerPressed && canvasSize.width > 0 && canvasSize.height > 0) {
                        val (nx, ny) = localCursorNorm
                        val reticleSizeDp = if (rightClickFlash) 30.dp else 22.dp
                        val reticlePx = with(density) { reticleSizeDp.roundToPx() }
                        val px = (nx * canvasSize.width).roundToInt() - reticlePx / 2
                        val py = (ny * canvasSize.height).roundToInt() - reticlePx / 2
                        val pulseColor = if (rightClickFlash) {
                            StreamSurfaceAlwaysDark.colors.warn.toComposeColor()
                        } else {
                            StreamSurfaceAlwaysDark.colors.success.toComposeColor()
                        }
                        Box(
                            modifier = Modifier
                                .offset { IntOffset(px, py) }
                                .size(reticleSizeDp)
                                .clip(CircleShape)
                                .background(pulseColor.copy(alpha = 0.22f))
                                .border(2.2.dp, pulseColor, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(StreamSurfaceAlwaysDark.colors.fg.toComposeColor()),
                            )
                        }
                    }

                    // Keep decoder/transport failures visible on top of a connected (possibly black) video surface.
                    val liveIssue = aetherState.lastError
                    val liveNotice = liveIssue ?: aetherState.hostNotice
                    if (!liveNotice.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(8.dp),
                        ) {
                            StreamSurfaceStatusBadge(
                                model = StreamSurfaceBadges.connection(
                                    kind = if (liveIssue != null) {
                                        StreamSurfaceBadgeKind.LIVE_ERROR
                                    } else {
                                        StreamSurfaceBadgeKind.HOST_NOTICE
                                    },
                                    text = liveNotice,
                                ),
                            )
                        }
                    }

                    // WP-04 API-only labelling: these badges only mirror SDK state; no UI control
                    // wires the view-only or privacy-screen capability.
                    val apiOnlyBadges = buildList {
                        if (aetherState.viewOnly) add(StreamSurfaceBadges.readOnly(isZh))
                        if (aetherState.privacyActive) add(StreamSurfaceBadges.privacyScreen(isZh))
                    }
                    if (apiOnlyBadges.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(SpatialTelemetryHudSpec.EDGE_INSET_DP.dp),
                            verticalArrangement = Arrangement.spacedBy(
                                SpatialDesignTokensV2.spacing.siblingControlsDp.dp,
                            ),
                        ) {
                            apiOnlyBadges.forEach { badge -> StreamSurfaceStatusBadge(badge) }
                        }
                    }
                    // WP-02B telemetry HUD: neither this call site nor the overlay attaches
                    // pointer/clickable/focusable/semantics modifiers, so remote input is not
                    // intercepted at source level. Compose runtime hit-testing and accessibility
                    // tree semantics are unverified in JVM tests (see SpatialTelemetryHudSpec).
                    SpatialTelemetryHudOverlay(snapshot = streamTelemetrySnapshot(aetherState))
                }
            }
        }
    }
}

/**
 * Zero-overlap embedded Spatial Cinema Theater deck rendered directly in the Center Cockpit Deck.
 */
@Composable
fun EmbeddedCinemaTheaterDeck(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    onPopOutWindow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val tokens = LocalSpatialThemeTokens.current
    val v2Colors = LocalSpatialV2Tokens.current.colors
    val cinema = state.cinemaState
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val engine = remember(context) { CinemaPlaybackEngine.ensureInitialized(context) }
    val mediaState by engine.mediaState.collectAsState()
    val reminders by engine.reminders.collectAsState()
    val cinemaMode by CinemaModeSession.state.collectAsState()
    val pickLocalMedia = rememberLocalMediaPicker(engine, ownerId = "cinema_embedded")
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val attentionNeeded = summary.health == AppHealthState.ATTENTION_NEEDED ||
        summary.health == AppHealthState.INTERRUPTED
    val effectiveVolume = if (reminders.isNotEmpty() && cinema.audioDuckingEnabled) {
        (cinema.volume.coerceIn(0f, 1f) * CinemaReminderPolicy.DEFAULT_DUCK_FACTOR).coerceIn(0f, 1f)
    } else {
        cinema.effectiveVolume(attentionNeeded)
    }
    val playbackError = mediaState.errorMessage

    LaunchedEffect(attentionNeeded) {
        engine.setAttentionNeeded(attentionNeeded)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = cinema.activeTitle,
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.sectionTitle,
                )
                Text(
                    text = "${cinema.aspectRatio.label} · ${if (cinema.theaterDimming) strings.theaterDimOn else strings.theaterDimOff} · Vol ${(effectiveVolume * 100f).roundToInt()}%",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialGlassButton(
                    text = if (cinema.isPlaying) strings.pauseButton else strings.playButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = { engine.togglePlayPause() },
                )
                SpatialSegmentedControl(
                    options = listOf("16:9", "21:9"),
                    selectedIndex = if (cinema.aspectRatio == CinemaAspectRatio.WIDESCREEN_16_9) 0 else 1,
                    compact = true,
                    onSelect = { idx ->
                        val next = if (idx == 0) CinemaAspectRatio.WIDESCREEN_16_9 else CinemaAspectRatio.CINEMASCOPE_21_9
                        engine.setAspectRatio(next)
                    },
                )
                SpatialGhostIconButton(
                    text = if (isZh) "调光" else "Dim",
                    active = cinema.theaterDimming,
                    compact = true,
                    onClick = { engine.setTheaterDimming(!cinema.theaterDimming) },
                )
                SpatialGhostIconButton(
                    text = "Vol-",
                    compact = true,
                    onClick = { engine.setVolume(cinema.volume - 0.2f) },
                )
                SpatialGhostIconButton(
                    text = "Vol+",
                    compact = true,
                    onClick = { engine.setVolume(cinema.volume + 0.2f) },
                )
                val inCinema = cinemaMode.mode == CinemaPresentationMode.CINEMA
                SpatialGhostIconButton(
                    text = if (inCinema) {
                        if (isZh) "返回工作" else "Work"
                    } else {
                        if (isZh) "影院" else "Cinema"
                    },
                    active = inCinema,
                    compact = true,
                    onClick = {
                        if (inCinema) {
                            CinemaModeUi.exit(navigator, coroutineScope)
                        } else {
                            CinemaModeUi.enter(navigator, coroutineScope)
                        }
                    },
                )
                SpatialGhostIconButton(
                    text = "↗",
                    compact = true,
                    tooltipText = if (isZh) "独立窗" else "Pop Out",
                    contentDesc = if (isZh) "弹出独立影院窗" else "Pop Out Cinema",
                    onClick = onPopOutWindow,
                )
            }
        }

        LocalMediaSelectionControls(
            mediaState = mediaState,
            isZh = isZh,
            onPick = pickLocalMedia,
            onRetry = {
                engine.retrySelection()
                pickLocalMedia()
            },
            onDismissError = { engine.dismissSelectionError() },
        )

        CinemaReminderOverlay(
            reminders = reminders,
            isZh = isZh,
            onDismiss = { id -> engine.dismissReminder(id) },
        )

        val shape = RoundedCornerShape(tokens.cardCornerRadiusDp.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(shape)
                .background(StreamSurfaceAlwaysDark.canvasBackground.toComposeColor())
                .border(tokens.cardBorderWidthDp.dp, tokens.borderColor.toComposeColor(), shape),
            contentAlignment = Alignment.Center,
        ) {
            CinemaVideoSurface(
                ownerId = "cinema_embedded",
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(cinema.aspectRatio.ratio, matchHeightConstraintsFirst = true),
            )
            if (playbackError != null) {
                Text(
                    text = playbackError,
                    color = v2Colors.danger.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
        }
    }
}

/**
 * Wide Aircraft-Style Overhead Cockpit Dashboard mounted above HomePage (zero overlap)
 * when `expandedTopDeck` is enabled (default in `ALL_IN_ONE_DASHBOARD`, toggleable in Custom Layout).
 */
@Composable
fun OverheadCockpitDashboardDeck(
    summary: AppRuntimeSummary,
    activePack: EnvironmentPackSpec,
    aetherHost: AetherPairedHostSummary,
    state: WorkspaceState,
    loadingTask: SpatialLoadingTask?,
    strings: WorkbenchStrings,
    onSwitchCenterDeck: (CenterDeckModule) -> Unit,
    onQuickCycleScene: () -> Unit,
    onQuickCycleTheme: () -> Unit,
) {
    val tokens = LocalSpatialThemeTokens.current
    val v2Colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val shape = RoundedCornerShape(tokens.cardCornerRadiusDp.dp)
    val healthColor = when (summary.health) {
        AppHealthState.NOMINAL -> v2Colors.accent.toComposeColor()
        AppHealthState.ACTIVE_WORK -> v2Colors.success.toComposeColor()
        AppHealthState.ATTENTION_NEEDED -> v2Colors.warn.toComposeColor()
        AppHealthState.INTERRUPTED -> v2Colors.danger.toComposeColor()
    }

    Row(
        modifier = Modifier
            .widthIn(max = 1120.dp)
            .fillMaxWidth()
            .heightIn(min = 104.dp)
            .clip(shape)
            .backgroundMaterial(true, Material.Thick)
            .background(tokens.panelFill.toComposeColor(alphaScale = 0.96f))
            .border(tokens.panelBorderWidthDp.dp, tokens.borderColor.toComposeColor(alphaScale = 0.92f), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Instrument 1: AI Fleet Status
        SpatialGlassCard(
            modifier = Modifier.weight(1.1f).fillMaxHeight(),
            contentPaddingDp = 10.dp,
            onClick = { onSwitchCenterDeck(CenterDeckModule.AGENT_WORKBENCH) },
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialStatusDot(color = healthColor, sizeDp = 8.dp)
                Text(
                    text = if (isZh) "智能体中枢 · ${strings.healthLabel(summary.health)}" else "AI Fleet · ${strings.healthLabel(summary.health)}",
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "${if (isZh) "运行" else "Running"} ${summary.runningAgents} · ${if (isZh) "待批" else "Pending"} ${summary.pendingApprovals}",
                color = tokens.secondaryText.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Instrument 2: AetherDesk 4K PC Link
        SpatialGlassCard(
            modifier = Modifier.weight(1.1f).fillMaxHeight(),
            contentPaddingDp = 10.dp,
            onClick = { onSwitchCenterDeck(CenterDeckModule.PC_STREAM_FULL) },
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpatialStatusDot(
                    color = if (aetherHost.connected) {
                        v2Colors.success.toComposeColor()
                    } else {
                        v2Colors.accentCyan.toComposeColor()
                    },
                    sizeDp = 8.dp,
                )
                Text(
                    text = aetherHost.hostName.ifBlank { "Windows PC" },
                    color = tokens.primaryText.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = if (aetherHost.connected) {
                    if (isZh) "4K P2P 实时串流中" else "4K P2P Live"
                } else {
                    if (isZh) "点击切至主屏串流" else "Tap for 4K Stream"
                },
                color = tokens.secondaryText.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Instrument 3: Cinema / Media
        SpatialGlassCard(
            modifier = Modifier.weight(1.0f).fillMaxHeight(),
            contentPaddingDp = 10.dp,
            onClick = { onSwitchCenterDeck(CenterDeckModule.CINEMA_THEATER) },
        ) {
            Text(
                text = if (isZh) "空间巨幕影院" else "Spatial Cinema",
                color = tokens.primaryText.toComposeColor(),
                style = SpatialTypography.cardTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${state.cinemaState.aspectRatio.label} · ${if (state.cinemaState.isPlaying) (if (isZh) "播放中" else "Playing") else (if (isZh) "已暂停" else "Paused")}",
                color = tokens.secondaryText.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // Instrument 4: Scene / Theme Quick Dial or Loading Status
        SpatialGlassCard(
            modifier = Modifier.weight(1.3f).fillMaxHeight(),
            contentPaddingDp = 10.dp,
        ) {
            if (loadingTask != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialSpinner(sizeDp = 15.dp, color = tokens.accent.toComposeColor())
                    Text(
                        text = if (isZh) loadingTask.labelZh else loadingTask.labelEn,
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.meta,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val overheadEnvLabel = when (state.activeStageMode) {
                        null -> if (isZh) "PICO 系统环境" else "PICO System Env"
                        com.spatialworkbench.agentworkbench.workspace.StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
                        else -> strings.environmentPackName(activePack)
                    }
                    Text(
                        text = overheadEnvLabel,
                        color = tokens.primaryText.toComposeColor(),
                        style = SpatialTypography.meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        SpatialGhostIconButton(
                            text = if (isZh) "壁纸" else "Env",
                            compact = true,
                            onClick = onQuickCycleScene,
                        )
                        SpatialGhostIconButton(
                            text = if (isZh) "主题" else "Theme",
                            compact = true,
                            onClick = onQuickCycleTheme,
                        )
                    }
                }
                Text(
                    text = "${strings.uiThemeLabel(state.effectiveUiTheme)} · ${state.effectiveWingCurveDegrees.toInt()}°",
                    color = tokens.secondaryText.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
