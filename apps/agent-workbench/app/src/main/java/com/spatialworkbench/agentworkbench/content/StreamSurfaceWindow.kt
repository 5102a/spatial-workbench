package com.spatialworkbench.agentworkbench.content

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.ImeAction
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
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.graphics.SpatialHoverStyle
import com.pico.spatial.ui.input.pointer.InteractionModality
import com.pico.spatial.ui.input.pointer.interactionKindExtra
import com.pico.spatial.ui.input.pointer.toInteractionModality
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.NormalizedPoint
import com.spatialworkbench.agentworkbench.input.PointerAction
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.platform.AetherSpatialVideoSlotCapabilities
import com.spatialworkbench.agentworkbench.platform.AetherStreamBridge
import com.spatialworkbench.agentworkbench.platform.CompanionBridgeClient
import com.spatialworkbench.agentworkbench.platform.SpatialEyeGazeMonitor
import com.spatialworkbench.agentworkbench.platform.WorkspacePrefsStore
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokenV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorActionKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBanner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerAction
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerModel
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSeverity
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEyeGazeCursorGrid
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIcon
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIconSize
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSpinner
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryHudOverlay
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryHudSpec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetrySnapshot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.spatialInteractiveHover
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectState
import com.spatialworkbench.agentworkbench.streaming.AetherTargetValidator
import com.spatialworkbench.agentworkbench.streaming.StreamTransportMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Semantic color role of a stream status badge, always resolved against the Always-Dark palette. */
internal enum class StreamSurfaceBadgeColorRole {
    SUCCESS,
    WARN,
    DANGER,
    ACCENT_CYAN,
    MUTED,
}

/**
 * WP-04 stream status badge kinds.
 *
 * Each kind pins a Phosphor icon name and a semantic color role; [StreamSurfaceBadgeModel] adds the
 * text label, so a badge state is always carried by icon + text + color (triple coding) and never
 * by color alone.
 */
internal enum class StreamSurfaceBadgeKind(
    val iconName: String,
    val colorRole: StreamSurfaceBadgeColorRole,
) {
    CONNECTED("check-circle", StreamSurfaceBadgeColorRole.SUCCESS),
    CONNECTING("arrows-clockwise", StreamSurfaceBadgeColorRole.WARN),
    RECONNECTING("arrows-clockwise", StreamSurfaceBadgeColorRole.WARN),
    ERROR("warning-circle", StreamSurfaceBadgeColorRole.DANGER),
    READY("info", StreamSurfaceBadgeColorRole.ACCENT_CYAN),
    LIVE_ERROR("warning-circle", StreamSurfaceBadgeColorRole.DANGER),
    HOST_NOTICE("info", StreamSurfaceBadgeColorRole.WARN),
    READ_ONLY("lock-simple", StreamSurfaceBadgeColorRole.MUTED),
    PRIVACY_SCREEN("eye-slash", StreamSurfaceBadgeColorRole.WARN),
}

/**
 * One triple-coded stream badge. [apiOnlyNote] is required for badges that only mirror an
 * AetherDesk SDK state whose capability has no UI wiring (see [AetherSpatialVideoSlotCapabilities]).
 */
internal data class StreamSurfaceBadgeModel(
    val kind: StreamSurfaceBadgeKind,
    val text: String,
    val apiOnlyNote: String? = null,
) {
    init {
        require(text.isNotBlank()) { "Badge text must not be blank" }
    }

    val iconName: String get() = kind.iconName
    val colorRole: StreamSurfaceBadgeColorRole get() = kind.colorRole
}

/**
 * Always-Dark resolution for the remote canvas and its overlays.
 *
 * WP-00 decision 3: the remote canvas, its HUD and its badges never follow the light theme, so
 * they read [SpatialAlwaysDarkTokensV2] and the Spatial Dark v2 palette instead of
 * [LocalSpatialV2Tokens].
 */
internal object StreamSurfaceAlwaysDark {
    val colors = SpatialDesignTokensV2.dark.colors

    val canvasBackground: SpatialColorTokenV2 = SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG
    val overlayBackground: SpatialColorTokenV2 = SpatialAlwaysDarkTokensV2.TELEMETRY_BG

    fun badgeToken(role: StreamSurfaceBadgeColorRole): SpatialColorTokenV2 = when (role) {
        StreamSurfaceBadgeColorRole.SUCCESS -> colors.success
        StreamSurfaceBadgeColorRole.WARN -> colors.warn
        StreamSurfaceBadgeColorRole.DANGER -> colors.danger
        StreamSurfaceBadgeColorRole.ACCENT_CYAN -> colors.accentCyan
        StreamSurfaceBadgeColorRole.MUTED -> colors.muted
    }
}

/** Badges that mirror SDK state for capabilities without UI wiring. */
internal object StreamSurfaceBadges {
    fun readOnly(isZh: Boolean): StreamSurfaceBadgeModel = StreamSurfaceBadgeModel(
        kind = StreamSurfaceBadgeKind.READ_ONLY,
        text = if (isZh) "只读画面" else "Read-only view",
        apiOnlyNote = if (isZh) {
            AetherSpatialVideoSlotCapabilities.API_ONLY_UI_LABEL_ZH
        } else {
            AetherSpatialVideoSlotCapabilities.API_ONLY_UI_LABEL_EN
        },
    )

    fun privacyScreen(isZh: Boolean): StreamSurfaceBadgeModel = StreamSurfaceBadgeModel(
        kind = StreamSurfaceBadgeKind.PRIVACY_SCREEN,
        text = if (isZh) "隐私屏已开" else "Privacy screen on",
        apiOnlyNote = if (isZh) {
            AetherSpatialVideoSlotCapabilities.API_ONLY_UI_LABEL_ZH
        } else {
            AetherSpatialVideoSlotCapabilities.API_ONLY_UI_LABEL_EN
        },
    )

    fun connection(
        kind: StreamSurfaceBadgeKind,
        text: String,
    ): StreamSurfaceBadgeModel = StreamSurfaceBadgeModel(kind = kind, text = text)
}

/**
 * WP-04 error/status banner models for the stream surface.
 *
 * The banner owns the recovery affordances; the existing recovery logic ([connectAether],
 * `disconnect()`) is preserved and only re-routed through the banner actions.
 */
internal object StreamSurfaceErrorModels {
    fun connectNotice(
        message: String,
        isZh: Boolean,
        isError: Boolean,
    ): SpatialErrorBannerModel = SpatialErrorBannerModel(
        severity = if (isError) SpatialErrorBannerSeverity.ERROR else SpatialErrorBannerSeverity.WARNING,
        title = when {
            isError && isZh -> "连接失败"
            isError -> "Connection failed"
            isZh -> "主机通知"
            else -> "Host notice"
        },
        message = message,
        actions = listOf(
            SpatialErrorBannerAction(
                kind = SpatialErrorActionKind.RETRY,
                label = if (isZh) "重试" else "Retry",
            ),
            SpatialErrorBannerAction(
                kind = SpatialErrorActionKind.CANCEL,
                label = if (isZh) "取消" else "Cancel",
            ),
        ),
    )

    fun detailError(message: String, isZh: Boolean): SpatialErrorBannerModel = SpatialErrorBannerModel(
        severity = SpatialErrorBannerSeverity.ERROR,
        title = if (isZh) "串流中断" else "Stream interrupted",
        message = message,
        actions = listOf(
            SpatialErrorBannerAction(
                kind = SpatialErrorActionKind.RETRY,
                label = if (isZh) "立即重连" else "Retry now",
            ),
            SpatialErrorBannerAction(
                kind = SpatialErrorActionKind.CANCEL,
                label = if (isZh) "取消重连" else "Cancel retry",
            ),
        ),
    )
}

/**
 * Builds the frozen nine-row WP-02B telemetry snapshot from the AetherDesk SDK stream state.
 *
 * Fields the SDK 0.8.4 does not report (decode latency) keep the neutral `--` placeholder: no
 * telemetry value is invented.
 */
internal fun streamTelemetrySnapshot(state: AetherStreamState): SpatialTelemetrySnapshot {
    val telemetry = state.telemetry
    return SpatialTelemetrySnapshot(
        path = telemetry?.pathMode?.takeIf { it.isNotBlank() } ?: "--",
        delivery = telemetry?.deliveryMode?.takeIf { it.isNotBlank() } ?: "--",
        codec = state.codec.uppercase(Locale.US),
        rtt = telemetry?.let { String.format(Locale.US, "%.0f ms", it.rttMs) } ?: "--",
        fps = telemetry?.let { String.format(Locale.US, "%.0f", it.fps) } ?: "--",
        bitrate = telemetry?.let { String.format(Locale.US, "%.0f kbps", it.bitrateKbps) } ?: "--",
        decode = "--",
        loss = telemetry?.let { String.format(Locale.US, "%.1f%%", it.packetLossPct) } ?: "--",
        fec = telemetry?.let { it.fecRecoveries.toString() } ?: "--",
    )
}

/**
 * Triple-coded Always-Dark status badge for the remote canvas.
 *
 * The badge attaches no input modifiers, so it never intercepts pointer, scroll or key events
 * destined for the remote desktop.
 */
@Composable
internal fun StreamSurfaceStatusBadge(model: StreamSurfaceBadgeModel) {
    val accent = StreamSurfaceAlwaysDark.badgeToken(model.colorRole)
    val shape = RoundedCornerShape(SpatialDesignTokensV2.radii.cardPillDp.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(StreamSurfaceAlwaysDark.overlayBackground.toComposeColor())
            .border(1.dp, accent.toComposeColor(alphaScale = 0.72f), shape)
            .padding(
                horizontal = SpatialDesignTokensV2.spacing.cardPadSmDp.dp,
                vertical = SpatialDesignTokensV2.spacing.inlineIconTextDp.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialIcon(
            name = model.iconName,
            size = SpatialIconSize.SM,
            tint = accent.toComposeColor(),
        )
        Text(
            text = model.text,
            color = StreamSurfaceAlwaysDark.colors.fg.toComposeColor(),
            style = SpatialTypography.badge,
            maxLines = 2,
        )
        val apiOnlyNote = model.apiOnlyNote
        if (apiOnlyNote != null) {
            Text(
                text = apiOnlyNote,
                color = StreamSurfaceAlwaysDark.colors.muted.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
            )
        }
    }
}

/**
 * Independent, movable and resizable flagship frosted-glass remote desktop stream window.
 * Supports:
 * 1) Real AetherDesk Client SDK (`AetherMultiWindowClient` + `AetherStreamSlot` + QUIC +
 *    hardware `MediaCodec` -> GPU `TextureView` + full HID/mouse/gesture/shortcut forwarding),
 * 2) Local Companion Host HTTP JPEG loopback mode.
 */
@Composable
fun StreamSurfaceWindow(bundle: Bundle? = null) {
    val context = LocalContext.current
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val surface = state.surfaceState
    val companion = state.companionState
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()

    val streamIndex = bundle?.getInt("STREAM_INDEX", 1) ?: 1
    val slotId = "stream_slot_$streamIndex"
    val streamTitle = bundle?.getString("STREAM_TITLE") ?: strings.streamTitleWithIndex(streamIndex)

    var transportMode by remember { mutableStateOf(StreamTransportMode.AETHERDESK_SDK) }
    // AetherDesk SDK client & per-window slot state
    val aetherClient = remember(context) { AetherStreamBridge.client(context) }
    val aetherSlot = remember(context, slotId) { AetherStreamBridge.slotFor(context, slotId) }
    val fallbackAetherState = remember(slotId) { AetherStreamState(slotId = slotId) }
    val aetherState by (aetherSlot?.state?.collectAsState() ?: remember { mutableStateOf(fallbackAetherState) })
    val reconnectState by (aetherSlot?.reconnectState?.collectAsState() ?: remember { mutableStateOf(AetherReconnectState()) })

    val restoredTarget = remember(context) { WorkspacePrefsStore.loadAetherTarget(context) }
    var hostInputDraft by remember { mutableStateOf(restoredTarget.hostId) }
    var directAddrDraft by remember { mutableStateOf(restoredTarget.directAddr) }
    var relayUrlDraft by remember { mutableStateOf(restoredTarget.relayUrl) }
    var showConnectBar by remember { mutableStateOf(restoredTarget.hostId.isBlank()) }
    var autoConnectTriggered by remember(slotId) { mutableStateOf(false) }
    var streamDraft by remember { mutableStateOf("") }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var liveBitmap by remember { mutableStateOf<Bitmap?>(null) }

    var aetherErrorNote by remember { mutableStateOf<String?>(null) }
    var activeSurfaceRef by remember { mutableStateOf<Surface?>(null) }
    var pointerHovered by remember { mutableStateOf(false) }
    var pointerPressed by remember { mutableStateOf(false) }
    val streamFocusRequester = remember(slotId) { FocusRequester() }
    var localCursorNorm by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var activeModality by remember { mutableStateOf(InteractionModality.Unknown) }
    val eyeTelemetry by SpatialEyeGazeMonitor.telemetry.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused

    fun releaseRemoteInputState() {
        aetherSlot?.releaseHeldInputs()
        pointerHovered = false
        pointerPressed = false
    }

    // Never leave a remote key or mouse button held while this stream window is paused,
    // backgrounded, unfocused, disconnected, or disposed.
    DisposableEffect(lifecycleOwner, aetherSlot) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                releaseRemoteInputState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            releaseRemoteInputState()
        }
    }

    LaunchedEffect(isWindowFocused, aetherSlot) {
        if (!isWindowFocused) {
            aetherSlot?.setFocusActive(false)
            releaseRemoteInputState()
        }
    }

    LaunchedEffect(transportMode) {
        releaseRemoteInputState()
    }

    // Sync live AetherDesk connection state back to global store & auto-collapse setup bar once connected.
    LaunchedEffect(aetherState.connectionState, aetherState.hostName) {
        val isConnecting = aetherState.connectionState == AetherConnectionState.CONNECTING
        val isConnected = aetherState.connectionState == AetherConnectionState.CONNECTED
        if (!isConnected) {
            releaseRemoteInputState()
        }
        SpatialWorkspaceStore.updateAetherHostSlot(slotId) {
            it.copy(
                hostId = aetherState.hostId.ifBlank { hostInputDraft },
                hostName = aetherState.hostName.ifBlank { restoredTarget.hostName.ifBlank { it.hostName } },
                directAddr = directAddrDraft.ifBlank { it.directAddr },
                connected = isConnected,
                connecting = isConnecting,
            )
        }
        if (isConnected) {
            showConnectBar = false
            aetherErrorNote = null
        } else if (aetherState.connectionState == AetherConnectionState.ERROR) {
            showConnectBar = true
        }
    }

    DisposableEffect(slotId) {
        SpatialEyeGazeMonitor.acquire()
        onDispose {
            SpatialWorkspaceStore.clearAetherHostSlot(slotId)
            SpatialEyeGazeMonitor.release()
            releaseRemoteInputState()
            aetherSlot?.disconnect()
            val owned = activeSurfaceRef
            if (owned != null) {
                aetherSlot?.detachSurface(owned)
                owned.release()
                activeSurfaceRef = null
            }
        }
    }

    // Switching away from the native SDK transport must stop its QUIC session and reconnect timers.
    DisposableEffect(transportMode) {
        if (transportMode != StreamTransportMode.AETHERDESK_SDK) {
            aetherSlot?.disconnect()
        }
        onDispose { }
    }

    // Companion HTTP polling loop when user switches to COMPANION_HTTP mode.
    LaunchedEffect(transportMode, companion.connected, companion.endpointUrl) {
        if (transportMode != StreamTransportMode.COMPANION_HTTP || !companion.connected) {
            liveBitmap = null
            return@LaunchedEffect
        }
        while (true) {
            val frame = CompanionBridgeClient.fetchLiveFrame(companion.endpointUrl)
            if (frame != null) {
                liveBitmap = frame
                val current = SpatialWorkspaceStore.state.value.companionState
                SpatialWorkspaceStore.dispatch(
                    WorkspaceAction.UpdateCompanionState(
                        current.copy(framesReceived = current.framesReceived + 1),
                    ),
                )
            }
            delay(250)
        }
    }

    val connectAether: () -> Unit = {
        val slot = aetherSlot
        if (slot == null) {
            aetherErrorNote = AetherStreamBridge.lastInitError() ?: "AetherDesk native SDK unavailable"
        } else {
            val rawHost = hostInputDraft.trim()
            val parsedInvite = if (AetherTargetValidator.isPairOrConnectUri(rawHost)) {
                AetherStreamBridge.parseInvite(context, rawHost)
            } else {
                null
            }
            val normalized = if (parsedInvite != null) {
                AetherTargetValidator.normalize(
                    rawHostOrShorthand = parsedInvite.endpointId,
                    rawDirectAddr = directAddrDraft.ifBlank { parsedInvite.directAddr },
                    rawRelayUrl = relayUrlDraft.ifBlank { parsedInvite.relayUrl },
                    rawRelayToken = parsedInvite.relayToken,
                    qualityPreset = aetherState.qualityPreset,
                    targetFps = aetherState.targetFps,
                )
            } else {
                AetherTargetValidator.normalize(
                    rawHostOrShorthand = rawHost,
                    rawDirectAddr = directAddrDraft,
                    rawRelayUrl = relayUrlDraft,
                    qualityPreset = aetherState.qualityPreset,
                    targetFps = aetherState.targetFps,
                )
            }
            if (normalized == null) {
                aetherErrorNote = if (isZh) "请输入有效的 Host ID、Host@IP:端口 或 aether://pair 链接" else "Enter valid Host ID, host@ip:port, or aether://pair URI"
            } else {
                aetherErrorNote = null
                hostInputDraft = normalized.hostId
                directAddrDraft = normalized.directAddr
                relayUrlDraft = normalized.relayUrl
                WorkspacePrefsStore.saveAetherTarget(
                    context = context,
                    hostId = normalized.hostId,
                    directAddr = normalized.directAddr,
                    relayUrl = normalized.relayUrl,
                    hostName = restoredTarget.hostName,
                    autoConnect = true,
                )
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
    }

    // Automatically connect to the paired local Windows PC as soon as StreamSurfaceWindow opens & Surface is ready.
    LaunchedEffect(slotId, transportMode, activeSurfaceRef, restoredTarget.hostId, restoredTarget.autoConnect) {
        if (autoConnectTriggered) return@LaunchedEffect
        if (transportMode != StreamTransportMode.AETHERDESK_SDK) return@LaunchedEffect
        if (!restoredTarget.autoConnect || restoredTarget.hostId.isBlank()) return@LaunchedEffect
        if (aetherState.isConnected || aetherState.connectionState == AetherConnectionState.CONNECTING) {
            autoConnectTriggered = true
            return@LaunchedEffect
        }
        if (activeSurfaceRef == null) {
            delay(220)
        }
        autoConnectTriggered = true
        connectAether()
    }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        val tokens = LocalSpatialThemeTokens.current
        val v2Colors = LocalSpatialV2Tokens.current.colors
        val v2Theme = SpatialDesignSystemRegistry.resolveV2Theme(state.effectiveUiTheme)
        SpatialPanelScaffold(paddingDp = 18.dp) {
            // 1. Sleek Top Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val connColor = when {
                        transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected -> v2Colors.success.toComposeColor()
                        transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.connectionState == AetherConnectionState.CONNECTING -> v2Colors.warn.toComposeColor()
                        transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.connectionState == AetherConnectionState.ERROR -> v2Colors.danger.toComposeColor()
                        transportMode == StreamTransportMode.COMPANION_HTTP && companion.connected -> v2Colors.success.toComposeColor()
                        else -> v2Colors.accentCyan.toComposeColor()
                    }
                    SpatialStatusDot(color = connColor, sizeDp = 9.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val hostMeta = if (transportMode == StreamTransportMode.AETHERDESK_SDK) {
                            val tel = aetherState.telemetry
                            if (aetherState.isConnected) {
                                val fpsStr = tel?.let { String.format(Locale.US, "%.0f fps · %.1fms", it.fps, it.rttMs) }
                                    ?: "${aetherState.targetFps} fps"
                                val pathStr = tel?.pathMode ?: "QUIC"
                                "${aetherState.hostName.ifBlank { aetherState.hostId.take(10) }} · $pathStr · ${aetherState.codec.uppercase(Locale.US)} · ${aetherState.displayWidth}×${aetherState.displayHeight} · $fpsStr"
                            } else {
                                val viewerId = aetherClient?.shortLocalId ?: "N/A"
                                if (isZh) "AetherDesk SDK · 本机 Viewer ID: $viewerId" else "AetherDesk SDK · Viewer ID: $viewerId"
                            }
                        } else {
                            if (companion.connected) {
                                "${strings.livePcFeedBadge} #${companion.framesReceived} (${companion.lastRttMs ?: 0}ms)"
                            } else {
                                strings.loopbackFeedBadge
                            }
                        }
                        val modalitySuffix = when (activeModality) {
                            InteractionModality.GazeHand -> if (isZh) " · 眼动捏合" else " · Gaze+Pinch"
                            InteractionModality.HeadHand -> if (isZh) " · 头控捏合" else " · Head+Pinch"
                            InteractionModality.Hand -> if (isZh) " · 手势射线" else " · Hand Ray"
                            InteractionModality.Controller -> if (isZh) " · 手柄射线" else " · Controller"
                            InteractionModality.Pointer -> if (isZh) " · 键鼠指针" else " · Pointer"
                            InteractionModality.Unknown -> if (eyeTelemetry.active) (if (isZh) " · 眼动就绪" else " · Eye Ready") else ""
                        }
                        Text(
                            text = "$streamTitle$modalitySuffix",
                            color = tokens.primaryText.toComposeColor(),
                            style = SpatialTypography.sectionTitle,
                        )
                        Text(
                            text = hostMeta,
                            color = tokens.secondaryText.toComposeColor(),
                            style = SpatialTypography.meta,
                        )
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialGlassButton(
                        text = "AetherDesk",
                        variant = if (transportMode == StreamTransportMode.AETHERDESK_SDK) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = {
                            releaseRemoteInputState()
                            transportMode = StreamTransportMode.AETHERDESK_SDK
                        },
                    )
                    SpatialGlassButton(
                        text = "HTTP",
                        variant = if (transportMode == StreamTransportMode.COMPANION_HTTP) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = {
                            releaseRemoteInputState()
                            aetherSlot?.disconnect()
                            transportMode = StreamTransportMode.COMPANION_HTTP
                        },
                    )
                    if (transportMode == StreamTransportMode.AETHERDESK_SDK) {
                        SpatialGlassButton(
                            text = if (showConnectBar) (if (isZh) "收起配置" else "Hide Setup") else (if (isZh) "连接配置" else "Setup"),
                            variant = if (showConnectBar) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                            compact = true,
                            onClick = { showConnectBar = !showConnectBar },
                        )
                        if (aetherState.isConnected) {
                            SpatialSegmentedControl(
                                options = AetherTargetValidator.QUALITY_PRESETS,
                                selectedIndex = AetherTargetValidator.QUALITY_PRESETS
                                    .indexOf(aetherState.qualityPreset)
                                    .coerceAtLeast(0),
                                compact = true,
                                scrollable = false,
                                onSelect = { idx ->
                                    aetherSlot?.updateQuality(
                                        AetherTargetValidator.QUALITY_PRESETS[idx],
                                        aetherState.targetFps,
                                    )
                                },
                            )
                            SpatialGlassButton(
                                text = if (isZh) "关键帧" else "IDR",
                                variant = GlassButtonVariant.SUBTLE,
                                compact = true,
                                onClick = { aetherSlot?.requestKeyframe() },
                            )
                            SpatialGlassButton(
                                text = if (isZh) "断开" else "Disconnect",
                                variant = GlassButtonVariant.SECONDARY,
                                compact = true,
                                onClick = {
                                    releaseRemoteInputState()
                                    aetherSlot?.disconnect()
                                },
                            )
                        }
                    }
                    SpatialGlassButton(
                        text = strings.addStreamButton,
                        variant = GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = {
                            val nextIdx = streamIndex + 1
                            val nextTag = "stream-$nextIdx"
                            val instanceId = "${WorkspaceContainerId.AUX_LOG_PLANAR}:$nextTag"
                            SpatialWorkspaceStore.dispatch(
                                WorkspaceAction.OpenAuxWindow(instanceId, WorkspaceContainerForm.PLANAR),
                            )
                            navigator.openWindowContainer(
                                WorkspaceContainerId.AUX_LOG_PLANAR,
                                nextTag,
                                Bundle().apply {
                                    putInt("STREAM_INDEX", nextIdx)
                                    putString("STREAM_TITLE", strings.streamTitleWithIndex(nextIdx))
                                },
                            )
                        },
                    )
                    SpatialGlassButton(
                        text = strings.closeButton,
                        variant = GlassButtonVariant.SUBTLE,
                        compact = true,
                        onClick = {
                            val instanceId = if (streamIndex > 1) {
                                "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-$streamIndex"
                            } else {
                                WorkspaceContainerId.AUX_LOG_PLANAR
                            }
                            releaseRemoteInputState()
                            AetherStreamBridge.releaseSlot(slotId)
                            SpatialWorkspaceStore.dispatch(
                                WorkspaceAction.CloseAuxWindow(instanceId),
                            )
                            navigator.closeWindowContainer()
                        },
                    )
                }
            }

            // 2. Collapsible AetherDesk Connection & Multi-Display Control Bar
            if (transportMode == StreamTransportMode.AETHERDESK_SDK && showConnectBar) {
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadiusDp = 16.dp,
                    contentPaddingDp = 12.dp,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = hostInputDraft,
                            onValueChange = { hostInputDraft = it },
                            placeholder = {
                                Text(
                                    text = if (isZh) "Host Endpoint ID 或 aether://pair?..." else "Host Endpoint ID or aether://pair?...",
                                    color = tokens.secondaryText.toComposeColor(),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1.35f),
                        )
                        TextField(
                            value = directAddrDraft,
                            onValueChange = { directAddrDraft = it },
                            placeholder = {
                                Text(
                                    text = if (isZh) "直连 IP:端口 (如 10.0.2.2:端口)" else "Direct IP:PORT (e.g. 10.0.2.2:port)",
                                    color = tokens.secondaryText.toComposeColor(),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        SpatialGlassButton(
                            text = if (aetherState.connectionState == AetherConnectionState.CONNECTING) {
                                if (isZh) "连接中..." else "Connecting..."
                            } else {
                                if (isZh) "连接串流" else "Connect"
                            },
                            variant = GlassButtonVariant.PRIMARY,
                            loading = aetherState.connectionState == AetherConnectionState.CONNECTING,
                            onClick = connectAether,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val fullId = aetherClient?.localEndpointId ?: (AetherStreamBridge.lastInitError() ?: "Unavailable")
                        Text(
                            text = if (isZh) "授权本机 ID: ${fullId.take(18)}…" else "Allow Viewer ID: ${fullId.take(18)}…",
                            color = tokens.secondaryText.toComposeColor(),
                            style = PicoTheme.typography.labelSmall,
                        )
                        if (aetherState.displays.size > 1) {
                            aetherState.displays.forEach { disp ->
                                SpatialGlassButton(
                                    text = disp.name.ifBlank { "Display ${disp.displayId}" },
                                    variant = if (aetherState.activeDisplayId == disp.displayId) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                                    compact = true,
                                    onClick = {
                                        releaseRemoteInputState()
                                        aetherSlot?.selectDisplay(disp.displayId)
                                    },
                                )
                            }
                        }
                    }

                    val err = aetherErrorNote ?: aetherState.lastError ?: aetherState.hostNotice
                    if (!err.isNullOrBlank()) {
                        SpatialErrorBanner(
                            model = StreamSurfaceErrorModels.connectNotice(
                                message = err,
                                isZh = isZh,
                                isError = aetherErrorNote != null || aetherState.lastError != null,
                            ),
                            theme = v2Theme,
                            onAction = { kind ->
                                when (kind) {
                                    SpatialErrorActionKind.RETRY -> connectAether()
                                    SpatialErrorActionKind.CANCEL -> {
                                        aetherErrorNote = null
                                        releaseRemoteInputState()
                                        aetherSlot?.disconnect()
                                    }
                                    SpatialErrorActionKind.ROLLBACK -> Unit
                                }
                            },
                        )
                    }
                }
            }

            // 3. Main Hardware-Decoded Video Surface (Exact 16:9 / Native Aspect-Ratio Lock, Zero Distortion)
            val surfaceShape = RoundedCornerShape(18.dp)
            val density = LocalDensity.current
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
                        width = if (pointerHovered || pointerPressed) 1.8.dp else 1.dp,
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
                val fittedWidth = if (containerAspect > streamAspect) (maxHeight.value * streamAspect).dp else maxWidth
                val fittedHeight = if (containerAspect > streamAspect) maxHeight else (maxWidth.value / streamAspect).dp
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
                                releaseRemoteInputState()
                            }
                        }
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(slotId, transportMode) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    if (event.type == PointerEventType.Press) {
                                        aetherSlot?.setFocusActive(true)
                                        runCatching { streamFocusRequester.requestFocus() }
                                    }
                                }
                            }
                        }
                        .onPreviewKeyEvent { keyEvent ->
                            if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                                val pressed = keyEvent.type == KeyEventType.KeyDown
                                val released = keyEvent.type == KeyEventType.KeyUp
                                if (pressed || released) {
                                    return@onPreviewKeyEvent aetherSlot?.sendAndroidKeyCode(keyEvent.key.nativeKeyCode, pressed) == true
                                }
                            }
                            false
                        },
                ) {
                if (transportMode == StreamTransportMode.AETHERDESK_SDK) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                isOpaque = false
                                isClickable = false
                                isFocusable = false
                                isFocusableInTouchMode = false
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                                        val surf = Surface(st)
                                        activeSurfaceRef?.release()
                                        activeSurfaceRef = surf
                                        aetherSlot?.attachSurface(surf)
                                    }

                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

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
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (aetherState.connectionState == AetherConnectionState.CONNECTING) {
                                SpatialSpinner(
                                    sizeDp = 30.dp,
                                    color = StreamSurfaceAlwaysDark.colors.accentCyan.toComposeColor(),
                                    strokeWidthDp = 3.dp,
                                )
                            } else if (reconnectState.isRetrying) {
                                SpatialSpinner(
                                    sizeDp = 26.dp,
                                    color = StreamSurfaceAlwaysDark.colors.warn.toComposeColor(),
                                    strokeWidthDp = 2.8.dp,
                                )
                            }
                            val statusText = when {
                                    reconnectState.isRetrying -> {
                                        if (isZh) {
                                            "自动重连中 · 第 ${reconnectState.attempt}/${reconnectState.maxAttempts} 次（${reconnectState.nextRetryInMs / 1000}s）"
                                        } else {
                                            "Reconnecting ${reconnectState.attempt}/${reconnectState.maxAttempts} (${reconnectState.nextRetryInMs / 1000}s)"
                                        }
                                    }
                                    aetherState.connectionState == AetherConnectionState.CONNECTING -> {
                                        val label = restoredTarget.hostName.ifBlank { "Windows PC" }
                                        if (isZh) "正在自动连接 $label (QUIC 握手)…" else "Auto-connecting $label…"
                                    }
                                    aetherState.connectionState == AetherConnectionState.ERROR -> if (isZh) "连接失败 · 点击下方重试" else "Connection Error"
                                    else -> if (isZh) "AetherDesk 就绪 · 等待连接" else "AetherDesk Ready"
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
                                            SpatialErrorActionKind.RETRY -> connectAether()
                                            SpatialErrorActionKind.CANCEL -> {
                                                releaseRemoteInputState()
                                                aetherSlot?.disconnect()
                                            }
                                            SpatialErrorActionKind.ROLLBACK -> Unit
                                        }
                                    },
                                )
                            }
                            Text(
                                text = if (isZh) {
                                    if (restoredTarget.hostId.isNotBlank()) {
                                        "已配对本机 ${restoredTarget.hostName.ifBlank { "Windows PC" }} (${restoredTarget.directAddr.ifBlank { "Auto" }})，支持眼动捏合 / 手势射线 / 手柄 / 键鼠操控 60fps 桌面"
                                    } else {
                                        "填入上方 Host ID 与直连 IP:端口（或 aether://pair 链接），支持眼动捏合 / 手势射线 / 手柄 / 蓝牙键鼠无缝操控 60fps 桌面"
                                    }
                                } else {
                                    "Supports live 60fps streaming with native Gaze+Pinch, Hand Ray, Controller & Mouse control"
                                },
                                color = tokens.secondaryText.toComposeColor(),
                                style = SpatialTypography.body,
                            )
                            if (detailError.isNullOrBlank() && reconnectState.isRetrying) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SpatialGlassButton(
                                        text = if (isZh) "立即重连" else "Retry Now",
                                        variant = GlassButtonVariant.PRIMARY,
                                        compact = true,
                                        onClick = connectAether,
                                    )
                                    SpatialGhostIconButton(
                                        text = if (isZh) "取消重连" else "Cancel",
                                        compact = true,
                                        onClick = {
                                            releaseRemoteInputState()
                                            aetherSlot?.disconnect()
                                        },
                                    )
                                }
                            } else if (detailError.isNullOrBlank() &&
                                aetherState.connectionState != AetherConnectionState.CONNECTING &&
                                restoredTarget.hostId.isNotBlank()
                            ) {
                                SpatialGlassButton(
                                    text = if (isZh) "重新连接 ${restoredTarget.hostName.ifBlank { "Windows PC" }}" else "Reconnect PC",
                                    variant = GlassButtonVariant.PRIMARY,
                                    onClick = connectAether,
                                )
                            }
                        }
                    }
                } else {
                    val bmp = liveBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = strings.livePcFeedBadge,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "HTTP Companion (${companion.endpointUrl})",
                                color = tokens.primaryText.toComposeColor(),
                                style = PicoTheme.typography.titleSmall,
                            )
                            SpatialGlassButton(
                                text = if (companion.connected) strings.disconnectHostButton else strings.connectHostButton,
                                variant = GlassButtonVariant.PRIMARY,
                                onClick = {
                                    scope.launch {
                                        val health = CompanionBridgeClient.pingHealth(companion.endpointUrl)
                                        SpatialWorkspaceStore.dispatch(
                                            WorkspaceAction.UpdateCompanionState(
                                                companion.copy(
                                                    connected = health.connected,
                                                    hostSummary = health.hostSummary,
                                                    lastRttMs = health.rttMs,
                                                    lastError = health.error,
                                                ),
                                            ),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                // Transparent top-layer multimodal spatial pointer & Gaze+Pinch interaction catcher.
                // Sits above TextureView so native AndroidView never swallows hover/gaze/pinch events.
                if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected ||
                    transportMode == StreamTransportMode.COMPANION_HTTP && liveBitmap != null
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(transportMode, surface.activeButton, aetherState.isConnected, canvasSize) {
                                awaitPointerEventScope {
                                    var buttonHeld = false
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull() ?: continue
                                            val modality = runCatching {
                                                change.interactionKindExtra.toInteractionModality()
                                            }.getOrDefault(InteractionModality.Unknown)
                                            if (modality != InteractionModality.Unknown) {
                                                activeModality = modality
                                            }

                                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                                            val btn = if (surface.activeButton == PointerButton.SECONDARY) {
                                                AetherMouseButton.RIGHT
                                            } else {
                                                AetherMouseButton.LEFT
                                            }
                                            val mapped = if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherSlot != null) {
                                                aetherSlot.mapViewportPoint(change.position.x, change.position.y, w, h)
                                            } else {
                                                val pt = NormalizedPoint.fromSurface(change.position.x, change.position.y, w, h)
                                                pt.x to pt.y
                                            }
                                            localCursorNorm = (change.position.x / w).coerceIn(0f, 1f) to
                                                (change.position.y / h).coerceIn(0f, 1f)

                                            val inputModality = when (modality) {
                                                InteractionModality.GazeHand,
                                                InteractionModality.HeadHand,
                                                InteractionModality.Hand -> InputSourceModality.GESTURE_PINCH
                                                else -> InputSourceModality.VIRTUAL_MOUSE
                                            }

                                            when (event.type) {
                                                PointerEventType.Enter,
                                                PointerEventType.Move -> {
                                                    pointerHovered = true
                                                    if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                                                        aetherSlot?.sendPointerMove(mapped.first, mapped.second)
                                                    } else if (transportMode == StreamTransportMode.COMPANION_HTTP) {
                                                        forwardStreamEvent(
                                                            scope,
                                                            RemoteInputEvent.Pointer(
                                                                point = NormalizedPoint(mapped.first, mapped.second),
                                                                action = PointerAction.MOVE,
                                                                button = surface.activeButton,
                                                                modality = inputModality,
                                                            ),
                                                            companion.connected,
                                                            companion.endpointUrl,
                                                        )
                                                    }
                                                }
                                                PointerEventType.Press -> {
                                                    aetherSlot?.setFocusActive(true)
                                                    runCatching { streamFocusRequester.requestFocus() }
                                                    pointerHovered = true
                                                    pointerPressed = true
                                                    buttonHeld = true
                                                    change.consume()
                                                    if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                                                        aetherSlot?.sendPointerMove(mapped.first, mapped.second)
                                                        aetherSlot?.sendMouseButton(mapped.first, mapped.second, btn, true)
                                                    } else if (transportMode == StreamTransportMode.COMPANION_HTTP) {
                                                        forwardStreamEvent(
                                                            scope,
                                                            RemoteInputEvent.Pointer(
                                                                point = NormalizedPoint(mapped.first, mapped.second),
                                                                action = PointerAction.CLICK,
                                                                button = surface.activeButton,
                                                                modality = inputModality,
                                                            ),
                                                            companion.connected,
                                                            companion.endpointUrl,
                                                        )
                                                    }
                                                }
                                                PointerEventType.Release -> {
                                                    pointerPressed = false
                                                    change.consume()
                                                    if (buttonHeld && transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                                                        aetherSlot?.sendMouseButton(mapped.first, mapped.second, btn, false)
                                                    }
                                                    buttonHeld = false
                                                }
                                                PointerEventType.Exit -> {
                                                    pointerHovered = false
                                                    aetherSlot?.releaseHeldInputs()
                                                    buttonHeld = false
                                                    pointerPressed = false
                                                }
                                                PointerEventType.Scroll -> {
                                                    if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                                                        val delta = change.scrollDelta
                                                        aetherSlot?.sendMouseScroll(deltaX = delta.x, deltaY = delta.y)
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        }
                                    } finally {
                                        aetherSlot?.releaseHeldInputs()
                                        buttonHeld = false
                                        pointerPressed = false
                                        pointerHovered = false
                                    }
                                }
                            },
                    )
                }

                // Real-time 16ms 90Hz PICO OS 6 compositor eye-gaze cursor grid
                if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected ||
                    transportMode == StreamTransportMode.COMPANION_HTTP && liveBitmap != null
                ) {
                    SpatialEyeGazeCursorGrid(
                        enabled = state.eyeGazeCursorEnabled,
                        columns = 28,
                        rows = 16,
                    )
                }

                // Transient press indicator ONLY while actively pressed (zero lingering click stamp after release)
                if (pointerPressed && canvasSize.width > 0 && canvasSize.height > 0) {
                    val cx = localCursorNorm?.first
                        ?: if (transportMode == StreamTransportMode.AETHERDESK_SDK) aetherState.cursorNormX else surface.cursor.x
                    val cy = localCursorNorm?.second
                        ?: if (transportMode == StreamTransportMode.AETHERDESK_SDK) aetherState.cursorNormY else surface.cursor.y
                    val reticleSizeDp = 24.dp
                    val reticlePx = with(density) { reticleSizeDp.roundToPx() }
                    val cursorX = (cx * canvasSize.width).roundToInt() - reticlePx / 2
                    val cursorY = (cy * canvasSize.height).roundToInt() - reticlePx / 2
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(cursorX, cursorY) }
                            .size(reticleSizeDp)
                            .clip(CircleShape)
                            .background(StreamSurfaceAlwaysDark.colors.success.toComposeColor(alphaScale = 0.22f))
                            .border(2.2.dp, StreamSurfaceAlwaysDark.colors.success.toComposeColor(), CircleShape),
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
                if (aetherState.isConnected && !liveNotice.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(10.dp),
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

                // WP-04 API-only labelling: these badges only mirror SDK state; no UI control wires
                // the view-only or privacy-screen capability.
                if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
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

            // 4. Bottom Linked Keyboard & Virtual Shortcut Capsule Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = streamDraft,
                    onValueChange = { streamDraft = it },
                    placeholder = {
                        Text(
                            text = strings.streamPromptPlaceholder,
                            color = tokens.secondaryText.toComposeColor(),
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                                if (streamDraft.isNotEmpty()) {
                                    if (aetherSlot?.sendText(streamDraft + "\n") == true) {
                                        streamDraft = ""
                                    }
                                }
                            } else {
                                sendStreamText(scope, streamDraft, InputSourceModality.VIRTUAL_KEYBOARD, companion.connected, companion.endpointUrl)
                                streamDraft = ""
                            }
                        },
                    ),
                    modifier = Modifier.weight(1f),
                )
                SpatialGlassButton(
                    text = strings.sendKeyButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = {
                        if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                            if (streamDraft.isNotEmpty()) {
                                if (aetherSlot?.sendText(streamDraft + "\n") == true) {
                                    streamDraft = ""
                                }
                            }
                        } else {
                            sendStreamText(scope, streamDraft, InputSourceModality.VIRTUAL_KEYBOARD, companion.connected, companion.endpointUrl)
                            streamDraft = ""
                        }
                    },
                )
                SpatialGlassButton(
                    text = if (surface.activeButton == PointerButton.PRIMARY) strings.leftClickLabel else strings.rightClickLabel,
                    variant = GlassButtonVariant.SECONDARY,
                    compact = true,
                    onClick = {
                        val next = if (surface.activeButton == PointerButton.PRIMARY) PointerButton.SECONDARY else PointerButton.PRIMARY
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.SetPointerButton(next))
                    },
                )
                SpatialGlassButton(
                    text = "Ctrl+C",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                            aetherSlot?.sendVirtualShortcut("ctrl_c")
                        } else {
                            forwardStreamEvent(
                                scope,
                                RemoteInputEvent.KeyPress("C", setOf(KeyModifier.CTRL), InputSourceModality.VIRTUAL_KEYBOARD),
                                companion.connected,
                                companion.endpointUrl,
                            )
                        }
                    },
                )
                SpatialGlassButton(
                    text = "Alt+Tab",
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        if (transportMode == StreamTransportMode.AETHERDESK_SDK && aetherState.isConnected) {
                            aetherSlot?.sendVirtualShortcut("alt_tab")
                        }
                    },
                )
            }
        }
    }
}

private fun forwardStreamEvent(
    scope: CoroutineScope,
    event: RemoteInputEvent,
    connected: Boolean,
    endpointUrl: String,
) {
    SpatialWorkspaceStore.dispatch(WorkspaceAction.DispatchSurfaceInput(event))
    if (connected) {
        scope.launch {
            val result = CompanionBridgeClient.sendInputEvent(
                baseUrl = endpointUrl,
                event = event,
                endpoint = InputTargetEndpoint.REMOTE_PC,
            )
            SpatialWorkspaceStore.dispatch(
                WorkspaceAction.RecordInputRoute(
                    event = event,
                    endpoint = InputTargetEndpoint.REMOTE_PC,
                    rttMs = result.rttMs,
                    delivered = result.delivered,
                ),
            )
        }
    }
}

private fun sendStreamText(
    scope: CoroutineScope,
    text: String,
    modality: InputSourceModality,
    connected: Boolean,
    endpointUrl: String,
) {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return
    forwardStreamEvent(scope, RemoteInputEvent.TextCommit(text = trimmed, modality = modality), connected, endpointUrl)
    forwardStreamEvent(scope, RemoteInputEvent.KeyPress(keyName = "ENTER", modality = modality), connected, endpointUrl)
}
