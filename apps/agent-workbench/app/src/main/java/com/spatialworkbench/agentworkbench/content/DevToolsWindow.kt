package com.spatialworkbench.agentworkbench.content

import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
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
import com.spatialworkbench.agentworkbench.platform.WorkspacePrefsStore
import com.spatialworkbench.agentworkbench.spatialkit.MrSurfaceKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVec3
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import kotlinx.coroutines.launch

/**
 * Built-in low-level Spatial DevTools console for inspecting live FPS, JVM memory,
 * multi-endpoint input bridge focus & RTT, one-click event injection, and MR spatial anchor bindings.
 */
@Composable
fun DevToolsWindow() {
    val context = LocalContext.current
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }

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

    SpatialThemeProvider(themeId = state.effectiveUiTheme) {
        SpatialPanelScaffold(paddingDp = 18.dp) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.devToolsTitle,
                    color = PicoTheme.colorScheme.labelPrimary,
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = "FPS ${state.devTools.fps} · Heap ${state.devTools.heapUsedMb}/${state.devTools.heapMaxMb} MB · Containers ${state.openWindowIds.size + if (state.isInImmersiveSpace) 1 else 0} · Injected ${state.devTools.injectedEvents}",
                    color = PicoTheme.colorScheme.labelSecondary,
                    style = PicoTheme.typography.labelSmall,
                )
            }
            Button(
                onClick = {
                    SpatialWorkspaceStore.dispatch(
                        WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR),
                    )
                    navigator.closeWindowContainer()
                },
            ) {
                Text(strings.closeButton)
            }
        }

        // Multi-Endpoint Input Router & Injection Tools
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PicoTheme.colorScheme.fillSecondary)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${strings.inputRouterHeading} · Active: ${strings.endpointLabel(state.focusRouter.activeEndpoint)} · RTT: ${state.focusRouter.lastRttMs?.let { "${it}ms" } ?: "--"} · Total: ${state.focusRouter.totalDispatched}",
                color = PicoTheme.colorScheme.labelPrimary,
                style = PicoTheme.typography.titleSmall,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                InputTargetEndpoint.entries.forEach { ep ->
                    Button(
                        onClick = {
                            SpatialWorkspaceStore.dispatch(WorkspaceAction.SetInputFocusEndpoint(ep))
                        },
                    ) {
                        Text(strings.endpointLabel(ep))
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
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
                ) {
                    Text(strings.injectClickButton)
                }

                Button(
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
                ) {
                    Text(strings.injectInterruptButton)
                }

                Button(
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
                ) {
                    Text(strings.pingHostButton)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF101520))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val recent = state.focusRouter.recentRoutes.takeLast(6)
                if (recent.isEmpty()) {
                    Text(
                        text = "No routed input events yet.",
                        color = Color(0xFF94A3B8),
                        style = PicoTheme.typography.labelSmall,
                    )
                } else {
                    recent.forEach { rec ->
                        val rtt = rec.rttMs?.let { " (${it}ms)" } ?: ""
                        Text(
                            text = "[${rec.endpoint.name}]$rtt ${rec.wireLine}",
                            color = if (rec.delivered) Color(0xFF7FD1AE) else Color(0xFFFCA5A5),
                            style = PicoTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        // P4 MR Spatial Anchor Registry & Persistence
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(PicoTheme.colorScheme.fillSecondary)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${strings.mrAnchorsHeading} (${state.mrAnchors.bindings.size}) · HW PlaneTracking: ${if (state.mrAnchors.hardwareTrackingAvailable) "ON" else "Simulated/Emulator"}",
                    color = PicoTheme.colorScheme.labelPrimary,
                    style = PicoTheme.typography.titleSmall,
                )
                Button(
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
                ) {
                    Text(strings.saveMrAnchorButton)
                }
            }

            state.mrAnchors.bindings.forEach { anchor ->
                Text(
                    text = "• ${anchor.objectId} -> ${strings.surfaceKindLabel(anchor.surfaceKind)} [${anchor.anchorId}] (${anchor.position.x}, ${anchor.position.y}, ${anchor.position.z})",
                    color = PicoTheme.colorScheme.labelSecondary,
                    style = PicoTheme.typography.labelSmall,
                )
            }
        }
        }
        }
    }
}
