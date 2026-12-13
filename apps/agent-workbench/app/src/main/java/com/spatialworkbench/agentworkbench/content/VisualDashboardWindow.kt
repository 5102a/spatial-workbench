package com.spatialworkbench.agentworkbench.content

import android.annotation.SuppressLint
import android.os.Bundle
import android.text.TextUtils
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.spatialkit.AppHealthState
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialThemeTokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWorkspaceStore
import com.spatialworkbench.agentworkbench.spatialkit.openPicoSystemEnvironmentPicker
import com.spatialworkbench.agentworkbench.spatialkit.toComposeColor
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspacePreset
import kotlinx.coroutines.launch

/**
 * Multi-instance movable/resizable Visual Application Dashboard & Spatial WebView window.
 * Supports both native live metric/DAG cards + one-click presets and an embedded WebView
 * capable of hosting Grafana, TrueNAS, local host dashboards, or offline HTML5 panels.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun VisualDashboardWindow(bundle: Bundle? = null) {
    val state by SpatialWorkspaceStore.state.collectAsState()
    val strings = remember(state.language) { WorkbenchLocalizer.stringsFor(state.language) }
    val summary = remember(state) { AppRuntimeSummary.from(state) }
    val navigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    val panelIndex = bundle?.getInt("PANEL_INDEX", 1) ?: 1
    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Native Metrics, 1 = Spatial WebView
    var urlDraft by remember(state.dashboardWebUrl) { mutableStateOf(state.dashboardWebUrl) }
    var customPackName by remember { mutableStateOf("") }
    var customPackPath by remember { mutableStateOf("/sdcard/Download/sky_360.jpg") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    SpatialThemeProvider(
        themeId = state.effectiveUiTheme,
        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
    ) {
        val tokens = LocalSpatialThemeTokens.current
        SpatialPanelScaffold(paddingDp = 18.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${strings.dashboardTitle} #$panelIndex · ${strings.healthLabel(summary.health)}",
                    color = tokens.primaryText.toComposeColor(),
                    style = PicoTheme.typography.titleMedium,
                )
                Text(
                    text = strings.appStatusMetrics(summary),
                    color = tokens.secondaryText.toComposeColor(),
                    style = PicoTheme.typography.labelSmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SpatialGlassButton(
                    text = strings.metricsTab,
                    variant = if (selectedTab == 0) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = { selectedTab = 0 },
                )
                SpatialGlassButton(
                    text = strings.webAppTab,
                    variant = if (selectedTab == 1) GlassButtonVariant.SELECTED else GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        selectedTab = 1
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.SetInputFocusEndpoint(InputTargetEndpoint.WEB_PANEL),
                        )
                    },
                )
                SpatialGlassButton(
                    text = strings.addPanelButton,
                    variant = GlassButtonVariant.SECONDARY,
                    compact = true,
                    onClick = {
                        val nextIdx = state.openWindowIds.size + 1
                        val tag = "dash-$nextIdx"
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.OpenAuxWindow(
                                containerId = "${WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR}:$tag",
                                form = WorkspaceContainerForm.PLANAR,
                            ),
                        )
                        navigator.openWindowContainer(
                            WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR,
                            tag,
                            Bundle().apply { putInt("PANEL_INDEX", nextIdx) },
                        )
                    },
                )
                SpatialGlassButton(
                    text = strings.closeButton,
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = {
                        SpatialWorkspaceStore.dispatch(
                            WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR),
                        )
                        navigator.closeWindowContainer()
                    },
                )
            }
        }

        if (selectedTab == 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Top KPI cards
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val healthColor = when (summary.health) {
                        AppHealthState.NOMINAL -> Color(0xFF3B82F6)
                        AppHealthState.ACTIVE_WORK -> Color(0xFF10B981)
                        AppHealthState.ATTENTION_NEEDED -> Color(0xFFF59E0B)
                        AppHealthState.INTERRUPTED -> Color(0xFFEF4444)
                    }
                    KpiCard(
                        title = strings.appStatusLabel,
                        value = strings.healthLabel(summary.health),
                        accent = healthColor,
                        modifier = Modifier.weight(1f),
                    )
                    KpiCard(
                        title = "Companion PC",
                        value = if (state.companionState.connected) {
                            "ON · ${state.companionState.lastRttMs ?: 0}ms"
                        } else {
                            "Loopback"
                        },
                        accent = if (state.companionState.connected) Color(0xFF10B981) else Color(0xFF64748B),
                        modifier = Modifier.weight(1f),
                    )
                    KpiCard(
                        title = "FPS / Containers",
                        value = "${state.devTools.fps} FPS · ${summary.openContainers}",
                        accent = Color(0xFF38BDF8),
                        modifier = Modifier.weight(1f),
                    )
                    KpiCard(
                        title = strings.cinemaTitle,
                        value = if (state.cinemaState.isPlaying) {
                            "${strings.playButton} (${state.cinemaState.aspectRatio.label})"
                        } else {
                            strings.pauseButton
                        },
                        accent = Color(0xFFA855F7),
                        modifier = Modifier.weight(1f),
                    )
                }

                // Agent Live Progress Bars
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadiusDp = 16.dp,
                    contentPaddingDp = 14.dp,
                ) {
                    Text(
                        text = strings.agentsHeading,
                        color = tokens.primaryText.toComposeColor(),
                        style = PicoTheme.typography.titleSmall,
                    )
                    state.agents.forEach { agent ->
                        val progress = when (agent.status) {
                            AgentSessionStatus.RUNNING -> 0.78f
                            AgentSessionStatus.AWAITING_APPROVAL -> 0.52f
                            AgentSessionStatus.COMPLETED -> 1.0f
                            AgentSessionStatus.IDLE -> 0.18f
                        }
                        val barColor = when (agent.status) {
                            AgentSessionStatus.RUNNING -> Color(0xFF23D19E)
                            AgentSessionStatus.AWAITING_APPROVAL -> Color(0xFFF5A629)
                            AgentSessionStatus.COMPLETED -> Color(0xFF38BDF8)
                            AgentSessionStatus.IDLE -> Color(0xFF5B8FD1)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${strings.agentName(agent)} · ${strings.agentStatusLabel(agent.status)}",
                                    color = tokens.primaryText.toComposeColor(),
                                    style = PicoTheme.typography.labelMedium,
                                )
                                Text(
                                    text = strings.agentSummary(agent),
                                    color = tokens.secondaryText.toComposeColor(),
                                    style = PicoTheme.typography.labelSmall,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFF1F2937)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(progress)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(barColor),
                                )
                            }
                        }
                    }
                }

                // 360° Panoramic Environment Packs + Custom Import + Custom Surround Layout
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadiusDp = 16.dp,
                    contentPaddingDp = 14.dp,
                ) {
                    Text(
                        text = "${strings.environmentPacksHeading} · ${strings.environmentPackName(state.activeEnvironmentPack)}",
                        color = tokens.primaryText.toComposeColor(),
                        style = PicoTheme.typography.titleSmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SpatialGlassButton(
                            text = if (strings.language == com.spatialworkbench.agentworkbench.i18n.ResolvedLanguage.ZH_CN) "PICO 系统壁纸 ↗" else "PICO System Env ↗",
                            variant = if (state.activeStageMode == null) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                            compact = true,
                            onClick = {
                                SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                                scope.launch { navigator.closeStage() }
                                openPicoSystemEnvironmentPicker(context)
                            },
                        )
                        state.environmentPacks
                            .filter { it.sourceType == EnvironmentPackSourceType.PASSTHROUGH || it.sourceType == EnvironmentPackSourceType.FILE_PANORAMA }
                            .take(4)
                            .forEach { pack ->
                                SpatialGlassButton(
                                    text = strings.environmentPackName(pack),
                                    variant = if (pack.id == state.activeEnvironmentPackId) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                                    compact = true,
                                    onClick = {
                                        SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectEnvironmentPack(pack.id))
                                    },
                                )
                            }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = customPackName,
                            onValueChange = { customPackName = it },
                            placeholder = { Text("Pack name", color = tokens.secondaryText.toComposeColor()) },
                            singleLine = true,
                            modifier = Modifier.weight(0.35f),
                        )
                        TextField(
                            value = customPackPath,
                            onValueChange = { customPackPath = it },
                            placeholder = { Text("/sdcard/.../sky_360.jpg", color = tokens.secondaryText.toComposeColor()) },
                            singleLine = true,
                            modifier = Modifier.weight(0.65f),
                        )
                        SpatialGlassButton(
                            text = strings.importPackButton,
                            variant = GlassButtonVariant.PRIMARY,
                            compact = true,
                            onClick = {
                                SpatialWorkspaceStore.dispatch(
                                    WorkspaceAction.ImportCustomEnvironmentPack(
                                        name = customPackName.ifBlank { "Custom Sky" },
                                        path = customPackPath,
                                    ),
                                )
                                customPackName = ""
                            },
                        )
                    }
                    Text(
                        text = "${strings.customLayoutHeading} · ${strings.layoutProfileName(state.customLayout.profile)} (Spread ${String.format("%.2fm", state.customLayout.effectiveSpread)})",
                        color = tokens.primaryText.toComposeColor(),
                        style = PicoTheme.typography.labelLarge,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SpatialLayoutProfile.entries.forEach { profile ->
                            SpatialGlassButton(
                                text = strings.layoutProfileName(profile),
                                variant = if (profile == state.customLayout.profile) GlassButtonVariant.SELECTED else GlassButtonVariant.SECONDARY,
                                compact = true,
                                onClick = {
                                    SpatialWorkspaceStore.dispatch(WorkspaceAction.SelectLayoutProfile(profile))
                                },
                            )
                        }
                        SpatialGlassButton(
                            text = strings.toggleWingsButton,
                            variant = GlassButtonVariant.SUBTLE,
                            compact = true,
                            onClick = {
                                SpatialWorkspaceStore.dispatch(
                                    WorkspaceAction.UpdateCustomLayout { it.copy(surroundWingsVisible = !it.surroundWingsVisible) },
                                )
                            },
                        )
                    }
                }

                // Workspace Presets bar
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadiusDp = 16.dp,
                    contentPaddingDp = 14.dp,
                ) {
                    Text(
                        text = strings.presetsHeading,
                        color = tokens.primaryText.toComposeColor(),
                        style = PicoTheme.typography.titleSmall,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WorkspacePreset.entries.forEach { preset ->
                            SpatialGlassButton(
                                text = strings.presetName(preset),
                                variant = GlassButtonVariant.SECONDARY,
                                compact = true,
                                onClick = {
                                    SpatialWorkspaceStore.dispatch(WorkspaceAction.ApplyPreset(preset))
                                    preset.modulesToOpen.forEach { module ->
                                        navigator.openWindowContainer(module.containerId, module.containerId, Bundle())
                                    }
                                    val stageMode = preset.stageMode
                                    if (stageMode != null) {
                                        val style = when (stageMode) {
                                            StageImmersionMode.MIXED -> StageStyle.Mixed
                                            StageImmersionMode.PROGRESSIVE -> StageStyle.Progressive
                                            StageImmersionMode.FULL -> StageStyle.Full
                                        }
                                        val stageId = if (stageMode == StageImmersionMode.MIXED) {
                                            WorkspaceContainerId.MR_MIXED_STAGE
                                        } else {
                                            WorkspaceContainerId.IMMERSIVE_STAGE
                                        }
                                        scope.launch {
                                            navigator.closeStage()
                                            kotlinx.coroutines.delay(220)
                                            navigator.openStage(
                                                id = stageId,
                                                style = style,
                                                upperLimbRenderMode = UpperLimbRenderMode.Visible,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        } else {
            // Spatial WebView panel
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                SpatialGlassButton(
                    text = strings.loadUrlButton,
                    variant = GlassButtonVariant.PRIMARY,
                    compact = true,
                    onClick = {
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.UpdateDashboardWebUrl(urlDraft))
                        webViewRef?.let { loadTargetIntoWebView(it, urlDraft, state.companionState.endpointUrl) }
                    },
                )
                SpatialGlassButton(
                    text = "Host UI",
                    variant = GlassButtonVariant.SECONDARY,
                    compact = true,
                    onClick = {
                        val hostUrl = state.companionState.endpointUrl
                        urlDraft = hostUrl
                        SpatialWorkspaceStore.dispatch(WorkspaceAction.UpdateDashboardWebUrl(hostUrl))
                        webViewRef?.loadUrl(hostUrl)
                    },
                )
                SpatialGlassButton(
                    text = strings.reloadButton,
                    variant = GlassButtonVariant.SUBTLE,
                    compact = true,
                    onClick = { webViewRef?.reload() },
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0F172A)),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            loadTargetIntoWebView(this, urlDraft, state.companionState.endpointUrl)
                            webViewRef = this
                        }
                    },
                )
            }
        }
        }
    }
}

@Composable
private fun KpiCard(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSpatialThemeTokens.current
    SpatialGlassCard(
        modifier = modifier,
        accentOverride = accent,
        cornerRadiusDp = 14.dp,
        contentPaddingDp = 12.dp,
    ) {
        Text(
            text = title,
            color = tokens.secondaryText.toComposeColor(),
            style = PicoTheme.typography.labelSmall,
        )
        Text(
            text = value,
            color = tokens.primaryText.toComposeColor(),
            style = PicoTheme.typography.titleSmall,
        )
    }
}

private fun loadTargetIntoWebView(webView: WebView, url: String, companionUrl: String) {
    val trimmed = url.trim()
    val safeCompanionUrl = TextUtils.htmlEncode(companionUrl)
    if (trimmed.isEmpty() || trimmed == "about:dashboard") {
        val html = """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8"/>
              <style>
                body { margin: 0; padding: 20px; background: #0b1120; color: #e2e8f0; font-family: sans-serif; }
                .grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 14px; }
                .card { background: #1e293b; border-radius: 12px; padding: 16px; border: 1px solid #334155; }
                h2 { margin: 0 0 8px 0; color: #38bdf8; font-size: 18px; }
                p { margin: 4px 0; font-size: 13px; color: #cbd5e1; }
                .badge { display: inline-block; padding: 3px 10px; border-radius: 999px; background: #065f46; color: #6ee7b7; font-size: 12px; }
              </style>
            </head>
            <body>
              <h2>Spatial Web App Container (Offline Ready)</h2>
              <div class="grid">
                <div class="card">
                  <span class="badge">ACTIVE</span>
                  <h3>Unified Input Bridge</h3>
                  <p>Supports gesture pinch, mouse pointer, scroll, and virtual/hardware keyboard inside Spatial WebView.</p>
                </div>
                <div class="card">
                  <span class="badge">LAN READY</span>
                  <h3>Host Web Dashboards</h3>
                  <p>Point URL bar to Grafana, TrueNAS, or Companion Host: <code>$safeCompanionUrl</code></p>
                </div>
              </div>
            </body>
            </html>
        """.trimIndent()
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    } else {
        webView.loadUrl(trimmed)
    }
}
