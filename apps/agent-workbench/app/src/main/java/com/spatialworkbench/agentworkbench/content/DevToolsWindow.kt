package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.NormalizedPoint
import com.spatialworkbench.agentworkbench.input.PointerAction
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.platform.CompanionBridgeClient
import com.spatialworkbench.agentworkbench.platform.SpatialEyeGazeMonitor
import com.spatialworkbench.agentworkbench.platform.WorkspacePrefsStore
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.MrSurfaceKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokenV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDensityV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPrimitiveTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTextStyleTokenV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVec3
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import kotlinx.coroutines.launch

/**
 * Built-in low-level Spatial DevTools console in the [SpatialRoleDomainV2.DIAGNOSTICS] role domain.
 *
 * Read-only boundary: telemetry (FPS, JVM heap, container count and eye-tracking status) and route
 * history are only displayed and never write Host defaults. The existing input-router and MR
 * anchor controls remain explicit local debug/persistence actions outside that telemetry contract.
 *
 * Theme boundary: diagnostics panels follow the active Spatial Dark / Porcelain Light v2 tokens
 * and use the Always-Dark telemetry surface only for the routed-event log, without introducing a
 * new light canvas.
 *
 * Platform layout note: the 125-degree cockpit geometry stays in the PICO host layout and is not
 * replaced by the flat v2 reference layout.
 *
 * Verification boundary: the Compose runtime semantics tree and a visual screenshot are
 * unverified in this JVM-only slice.
 */
object DevToolsDiagnosticsSpec {
    val roleDomain: SpatialRoleDomainV2 = SpatialRoleDomainV2.DIAGNOSTICS
    const val MUTATES_HOST_DEFAULTS: Boolean = false
    const val COMPOSE_SEMANTICS_TREE_VERIFIED: Boolean = false
    const val VISUAL_SNAPSHOT_VERIFIED: Boolean = false
    const val TELEMETRY_FONT_FEATURE_SETTINGS: String = "tnum"
    const val TELEMETRY_SOFT_WRAP: Boolean = true
    const val TELEMETRY_MAX_LINES: Int = Int.MAX_VALUE

    val telemetryTypography: SpatialTextStyleTokenV2 =
        SpatialDesignTokensV2.typographyAndroidPico.telemetryMono

    fun telemetryStyle() = SpatialTypography.telemetryMono

    fun telemetryLine(
        fps: Int,
        heapUsedMb: Int,
        heapMaxMb: Int,
        containers: Int,
        eyeTrackingStatus: String,
    ): String =
        "FPS $fps · Heap $heapUsedMb/$heapMaxMb MB · Containers $containers · EyeTracking: $eyeTrackingStatus"

    fun inputRouterSummary(
        heading: String,
        endpointLabel: String,
        rttMs: Long?,
        totalDispatched: Int,
    ): String {
        val rtt = rttMs?.let { "${it}ms" } ?: "--"
        return "$heading · Active: $endpointLabel · RTT: $rtt · Total: $totalDispatched"
    }

    fun routeHistoryLine(endpointName: String, rttMs: Long?, wireLine: String): String {
        val rtt = rttMs?.let { " (${it}ms)" } ?: ""
        return "[$endpointName]$rtt $wireLine"
    }

    /**
     * Always-Dark routed-event log palette. It mirrors SpatialTelemetryHudSpec's frozen always-dark
     * boundary: [SpatialAlwaysDarkTokensV2.TELEMETRY_BG] plus the dark semantic status tokens are
     * returned for both global themes so the log stays readable without a light canvas.
     */
    fun routeLogPalette(theme: SpatialDesignThemeV2): RouteLogPalette {
        val dark = SpatialDesignTokensV2.dark.colors
        return RouteLogPalette(
            background = SpatialAlwaysDarkTokensV2.TELEMETRY_BG,
            border = dark.border,
            muted = dark.muted,
            delivered = dark.success,
            failed = dark.danger,
        )
    }
}

data class RouteLogPalette(
    val background: SpatialColorTokenV2,
    val border: SpatialColorTokenV2,
    val muted: SpatialColorTokenV2,
    val delivered: SpatialColorTokenV2,
    val failed: SpatialColorTokenV2,
)

@Composable
fun DevToolsWindow() {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val state by SpatialWorkspaceStore.state.collectAsState()
    val eyeTelemetry by SpatialEyeGazeMonitor.telemetry.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }

    DisposableEffect(Unit) {
        SpatialEyeGazeMonitor.acquire()
        onDispose { SpatialEyeGazeMonitor.release() }
    }

    // Live FPS + JVM heap telemetry sampler while DevTools window is open.
    LaunchedEffect(Unit) {
        var frames = 0
        var windowStart = System.nanoTime()
        while (true) {
            withFrameNanos { now ->
                frames++
                val elapsed = now - windowStart
                if (elapsed >= 1_000_000_000L) {
                    val fps = ((frames * 1_000_000_000L) / elapsed).toInt()
                    val rt = Runtime.getRuntime()
                    val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt()
                    val maxMb = (rt.maxMemory() / (1024L * 1024L)).toInt()
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.UpdateDevToolsTelemetry(fps, usedMb, maxMb),
                    )
                    frames = 0
                    windowStart = now
                }
            }
        }
    }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        val v2 = LocalSpatialV2Tokens.current
        val colors = v2.colors
        val spacing = SpatialDesignTokensV2.spacing
        val radii = SpatialDesignTokensV2.radii
        val cardRecipe = SpatialPrimitiveTokens.cardRecipe(SpatialDensityV2.REGULAR)
        val telemetryStyle = DevToolsDiagnosticsSpec.telemetryStyle()
        val routePalette = DevToolsDiagnosticsSpec.routeLogPalette(v2.theme)
        val containers = state.openWindowIds.size + if (state.isInImmersiveSpace) 1 else 0
        val telemetryLine = DevToolsDiagnosticsSpec.telemetryLine(
            fps = state.devTools.fps,
            heapUsedMb = state.devTools.heapUsedMb,
            heapMaxMb = state.devTools.heapMaxMb,
            containers = containers,
            eyeTrackingStatus = eyeTelemetry.statusText,
        )
        SpatialPanelScaffold(density = SpatialDensityV2.REGULAR) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapDp.dp),
            ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.scaleDp.first().dp)) {
                Text(
                    text = strings.devToolsTitle,
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.sectionTitle,
                )
                Text(
                    text = telemetryLine,
                    color = colors.muted.toComposeColor(),
                    style = telemetryStyle,
                    softWrap = DevToolsDiagnosticsSpec.TELEMETRY_SOFT_WRAP,
                    maxLines = DevToolsDiagnosticsSpec.TELEMETRY_MAX_LINES,
                )
            }
            SpatialGlassButton(
                text = strings.closeButton,
                variant = GlassButtonVariant.SUBTLE,
                compact = true,
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR),
                    )
                    navigator.closeWindowContainer()
                },
            )
        }

        // Multi-Endpoint Input Router & Injection Tools
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadiusDp = cardRecipe.cornerRadiusDp.dp,
            contentPaddingDp = cardRecipe.contentPaddingDp.dp,
        ) {
            Text(
                text = DevToolsDiagnosticsSpec.inputRouterSummary(
                    heading = strings.inputRouterHeading,
                    endpointLabel = strings.endpointLabel(state.focusRouter.activeEndpoint),
                    rttMs = state.focusRouter.lastRttMs,
                    totalDispatched = state.focusRouter.totalDispatched,
                ),
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.cardTitle,
                softWrap = DevToolsDiagnosticsSpec.TELEMETRY_SOFT_WRAP,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.inlineIconTextDp.dp)) {
                InputTargetEndpoint.entries.forEach { ep ->
                    SpatialGlassButton(
                        text = strings.endpointLabel(ep),
                        variant = if (ep == state.focusRouter.activeEndpoint) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                        compact = true,
                        onClick = {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.SetInputFocusEndpoint(ep))
                        },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp)) {
                SpatialGlassButton(
                    text = strings.injectClickButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = {
                        val event = RemoteInputEvent.Pointer(
                            point = NormalizedPoint(0.18f, 0.22f),
                            action = PointerAction.CLICK,
                            button = PointerButton.PRIMARY,
                            modality = InputSourceModality.GESTURE_PINCH,
                        )
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.DispatchSurfaceInput(event))
                        scope.launch {
                            val rtt = if (state.companionState.connected) {
                                CompanionBridgeClient.sendInputEvent(
                                    state.companionState.endpointUrl,
                                    event,
                                    state.focusRouter.activeEndpoint,
                                ).rttMs
                            } else {
                                1L
                            }
                            SpatialWorkspaceStore.dispatch(
                                WorkspaceAction.RecordInputRoute(
                                    event = event,
                                    endpoint = state.focusRouter.activeEndpoint,
                                    rttMs = rtt,
                                    injected = true,
                                ),
                            )
                        }
                    },
                )

                SpatialGlassButton(
                    text = strings.injectInterruptButton,
                    variant = GlassButtonVariant.SECONDARY,
                    compact = true,
                    onClick = {
                        val event = RemoteInputEvent.KeyPress(
                            keyName = "C",
                            modifiers = setOf(KeyModifier.CTRL),
                            modality = InputSourceModality.VIRTUAL_KEYBOARD,
                        )
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.DispatchSurfaceInput(event))
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.RecordInputRoute(
                                event = event,
                                endpoint = state.focusRouter.activeEndpoint,
                                rttMs = 1L,
                                injected = true,
                            ),
                        )
                    },
                )

                SpatialGlassButton(
                    text = strings.pingHostButton,
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        scope.launch {
                            val health = CompanionBridgeClient.pingHealth(state.companionState.endpointUrl)
                            SpatialWorkspaceStore.dispatch(
                                WorkspaceAction.UpdateCompanionState(
                                    state.companionState.copy(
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

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(radii.controlMdDp.dp))
                    .background(routePalette.background.toComposeColor())
                    .border(1.dp, routePalette.border.toComposeColor(), RoundedCornerShape(radii.controlMdDp.dp))
                    .padding(spacing.bentoGridGapMobileDp.dp),
                verticalArrangement = Arrangement.spacedBy(spacing.scaleDp.first().dp),
            ) {
                val recent = state.focusRouter.recentRoutes.takeLast(6)
                if (recent.isEmpty()) {
                    Text(
                        text = "No routed input events yet.",
                        color = routePalette.muted.toComposeColor(),
                        style = telemetryStyle,
                        softWrap = DevToolsDiagnosticsSpec.TELEMETRY_SOFT_WRAP,
                        maxLines = DevToolsDiagnosticsSpec.TELEMETRY_MAX_LINES,
                    )
                } else {
                    recent.forEach { rec ->
                        Text(
                            text = DevToolsDiagnosticsSpec.routeHistoryLine(
                                endpointName = rec.endpoint.name,
                                rttMs = rec.rttMs,
                                wireLine = rec.wireLine,
                            ),
                            color = if (rec.delivered) {
                                routePalette.delivered.toComposeColor()
                            } else {
                                routePalette.failed.toComposeColor()
                            },
                            style = telemetryStyle,
                            softWrap = DevToolsDiagnosticsSpec.TELEMETRY_SOFT_WRAP,
                            maxLines = DevToolsDiagnosticsSpec.TELEMETRY_MAX_LINES,
                        )
                    }
                }
            }
        }

        // P4 MR Spatial Anchor Registry & Persistence
        SpatialGlassCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadiusDp = cardRecipe.cornerRadiusDp.dp,
            contentPaddingDp = cardRecipe.contentPaddingDp.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${strings.mrAnchorsHeading} (${state.mrAnchors.bindings.size}) · HW PlaneTracking: ${if (state.mrAnchors.hardwareTrackingAvailable) "ON" else "Simulated/Emulator"}",
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.cardTitle,
                )
                SpatialGlassButton(
                    text = strings.saveMrAnchorButton,
                    variant = GlassButtonVariant.SECONDARY,
                    compact = true,
                    onClick = {
                        val updatedAnchor = SpatialAnchorBinding(
                            objectId = SpatialSceneLayout.PROP_THEME_TOTEM,
                            anchorId = "desk_anchor_pinned_${state.mrAnchors.bindings.size + 1}",
                            surfaceKind = MrSurfaceKind.DESK_HORIZONTAL,
                            position = SpatialVec3(-0.85f, 0.90f, -1.15f),
                        )
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.UpsertMrAnchor(updatedAnchor))
                        WorkspacePrefsStore.save(context, SpatialWorkspaceStore.state.value)
                    },
                )
            }

            state.mrAnchors.bindings.forEach { anchor ->
                Text(
                    text = "• ${anchor.objectId} -> ${strings.surfaceKindLabel(anchor.surfaceKind)} [${anchor.anchorId}] (${anchor.position.x}, ${anchor.position.y}, ${anchor.position.z})",
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.body,
                    softWrap = true,
                )
            }
        }
        }
        }
    }
}
