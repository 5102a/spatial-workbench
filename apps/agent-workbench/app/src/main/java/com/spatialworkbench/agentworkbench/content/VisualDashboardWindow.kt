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
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.spatialworkbench.agentworkbench.i18n.WorkbenchLocalizer
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDensityV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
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
 * Role-domain contract for [VisualDashboardWindow].
 *
 * - Primary domain: [SpatialRoleDomainV2.APP] (the dashboard surface the user opens).
 * - Secondary domain: [SpatialRoleDomainV2.DIAGNOSTICS] (read-only metrics / agent progress
 *   projection rendered from local runtime state).
 * - Boundary: this window never writes Host defaults or per-host viewer overrides
 *   ([WRITES_HOST_DEFAULTS] is `false`); it only renders local runtime state and loads
 *   user-provided dashboard URLs into the embedded WebView.
 * - Unverified in this slice: the Compose semantics tree and a visual snapshot of this window
 *   ([COMPOSE_SEMANTICS_TREE_VERIFIED] / [VISUAL_SNAPSHOT_VERIFIED] are `false`); JVM source and
 *   pure-logic checks only, no device capture.
 */
object VisualDashboardSpec {
    val roleDomain: SpatialRoleDomainV2 = SpatialRoleDomainV2.APP
    val secondaryRoleDomain: SpatialRoleDomainV2 = SpatialRoleDomainV2.DIAGNOSTICS
    const val WRITES_HOST_DEFAULTS = false
    const val COMPOSE_SEMANTICS_TREE_VERIFIED = false
    const val VISUAL_SNAPSHOT_VERIFIED = false
    const val USES_V2_TOKENS = true
}

/**
 * Multi-instance movable/resizable Visual Application Dashboard & Spatial WebView window.
 * Supports both native live metric/DAG cards + one-click presets and an embedded WebView
 * capable of hosting Grafana, TrueNAS, local host dashboards, or offline HTML5 panels.
 *
 * Colors, radii, spacing and typography come from the WP-01 v2 token set
 * ([LocalSpatialV2Tokens] / [SpatialDesignTokensV2]); the embedded WebView canvas uses the
 * always-dark v2 surface tokens because remote/embedded pages are rendered on a dark canvas.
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
        val colors = LocalSpatialV2Tokens.current.colors
        SpatialPanelScaffold(density = SpatialDensityV2.REGULAR) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp)) {
                Text(
                    text = "${strings.dashboardTitle} #$panelIndex · ${strings.healthLabel(summary.health)}",
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.windowTitle,
                )
                Text(
                    text = strings.appStatusMetrics(summary),
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp)) {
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
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapDp.dp),
            ) {
                // Top KPI cards
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
                ) {
                    val healthColor = appHealthAccent(summary.health, colors)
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
                        accent = if (state.companionState.connected) {
                            colors.success.toComposeColor()
                        } else {
                            colors.muted.toComposeColor()
                        },
                        modifier = Modifier.weight(1f),
                    )
                    KpiCard(
                        title = "FPS / Containers",
                        value = "${state.devTools.fps} FPS · ${summary.openContainers}",
                        accent = colors.accentCyan.toComposeColor(),
                        modifier = Modifier.weight(1f),
                    )
                    KpiCard(
                        title = strings.cinemaTitle,
                        value = if (state.cinemaState.isPlaying) {
                            "${strings.playButton} (${state.cinemaState.aspectRatio.label})"
                        } else {
                            strings.pauseButton
                        },
                        accent = colors.aiAccent.toComposeColor(),
                        modifier = Modifier.weight(1f),
                    )
                }

                // Agent Live Progress Bars
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = strings.agentsHeading,
                        color = colors.fg.toComposeColor(),
                        style = SpatialTypography.cardTitle,
                    )
                    state.agents.forEach { agent ->
                        val progress = when (agent.status) {
                            AgentSessionStatus.RUNNING -> 0.78f
                            AgentSessionStatus.AWAITING_APPROVAL -> 0.52f
                            AgentSessionStatus.COMPLETED -> 1.0f
                            AgentSessionStatus.IDLE -> 0.18f
                        }
                        val barColor = agentStatusAccent(agent.status, colors)
                        Column(verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${strings.agentName(agent)} · ${strings.agentStatusLabel(agent.status)}",
                                    color = colors.fg.toComposeColor(),
                                    style = SpatialTypography.body,
                                )
                                Text(
                                    text = strings.agentSummary(agent),
                                    color = colors.fg2.toComposeColor(),
                                    style = SpatialTypography.meta,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp)
                                    .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp))
                                    .background(colors.borderSoft.toComposeColor()),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(progress)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.controlSmDp.dp))
                                        .background(barColor),
                                )
                            }
                        }
                    }
                }

                // 360° Panoramic Environment Packs + Custom Import + Custom Surround Layout
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "${strings.environmentPacksHeading} · ${strings.environmentPackName(state.activeEnvironmentPack)}",
                        color = colors.fg.toComposeColor(),
                        style = SpatialTypography.cardTitle,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = customPackName,
                            onValueChange = { customPackName = it },
                            placeholder = { Text("Pack name", color = colors.fg2.toComposeColor()) },
                            singleLine = true,
                            modifier = Modifier.weight(0.35f),
                        )
                        TextField(
                            value = customPackPath,
                            onValueChange = { customPackPath = it },
                            placeholder = { Text("/sdcard/.../sky_360.jpg", color = colors.fg2.toComposeColor()) },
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
                        color = colors.fg.toComposeColor(),
                        style = SpatialTypography.body,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
                ) {
                    Text(
                        text = strings.presetsHeading,
                        color = colors.fg.toComposeColor(),
                        style = SpatialTypography.cardTitle,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
                    .clip(RoundedCornerShape(SpatialDesignTokensV2.radii.cardMdDp.dp))
                    .background(SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG.toComposeColor()),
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
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialGlassCard(
        modifier = modifier,
        accentOverride = accent,
    ) {
        Text(
            text = title,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        Text(
            text = value,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
        )
    }
}

/**
 * Builds the offline-ready dashboard HTML using v2 token canonical values only (no raw color
 * literals in source). The embedded WebView canvas is always dark, so the dark palette is used.
 */
internal fun visualDashboardOfflineHtml(encodedCompanionUrl: String): String {
    val palette = SpatialDesignTokensV2.dark.colors
    val spacing = SpatialDesignTokensV2.spacing
    val radii = SpatialDesignTokensV2.radii
    val pagePad = spacing.scaleDp[4]
    val cardPad = spacing.scaleDp[3]
    val tinyPad = spacing.scaleDp[0]
    val gap = spacing.cardPadSmDp
    val pillRadius = radii.cardPillDp
    val cardRadius = radii.cardMdDp
    return """
        <!doctype html>
        <html>
        <head>
          <meta charset="utf-8"/>
          <style>
            body { margin: 0; padding: ${pagePad}px; background: ${palette.bg.canonical}; color: ${palette.fg2.canonical}; font-family: sans-serif; }
            .grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: ${gap}px; }
            .card { background: ${palette.surface.canonical}; border-radius: ${cardRadius}px; padding: ${cardPad}px; border: 1px solid ${palette.border.canonical}; }
            h2 { margin: 0 0 ${spacing.siblingControlsDp}px 0; color: ${palette.accentCyan.canonical}; font-size: 18px; }
            h3 { margin: ${spacing.siblingControlsDp}px 0 ${tinyPad}px 0; color: ${palette.fg.canonical}; }
            p { margin: ${tinyPad}px 0; font-size: 13px; color: ${palette.fg2.canonical}; }
            code { color: ${palette.accentCyan.canonical}; }
            .badge { display: inline-block; padding: 3px ${spacing.bentoGridGapDp}px; border-radius: ${pillRadius}px; background: ${palette.surfaceWarm.canonical}; color: ${palette.success.canonical}; font-size: 12px; }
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
              <p>Point URL bar to Grafana, TrueNAS, or Companion Host: <code>$encodedCompanionUrl</code></p>
            </div>
          </div>
        </body>
        </html>
    """.trimIndent()
}

private fun loadTargetIntoWebView(webView: WebView, url: String, companionUrl: String) {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed == "about:dashboard") {
        val html = visualDashboardOfflineHtml(TextUtils.htmlEncode(companionUrl))
        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    } else {
        webView.loadUrl(trimmed)
    }
}
