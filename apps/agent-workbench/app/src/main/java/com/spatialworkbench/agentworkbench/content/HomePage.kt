package com.spatialworkbench.agentworkbench.content

import android.Manifest
import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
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
import com.spatialworkbench.agentworkbench.media.CinemaModeSession
import com.spatialworkbench.agentworkbench.media.CinemaModeUi
import com.spatialworkbench.agentworkbench.media.CinemaPlaybackEngine
import com.spatialworkbench.agentworkbench.media.CinemaPlaybackMapping
import com.spatialworkbench.agentworkbench.media.CinemaPresentationMode
import com.spatialworkbench.agentworkbench.media.LocalMediaPickerAndroid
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
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.GlassButtonVariant
import com.spatialworkbench.agentworkbench.spatialkit.LocalSpatialV2Tokens
import com.spatialworkbench.agentworkbench.spatialkit.SpaceLifecycleController
import com.spatialworkbench.agentworkbench.spatialkit.SpaceLifecycleEvent
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialControlSizeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDisplayScaleModeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEffectiveViewerConfigV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGhostIconButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassButton
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGlassCard
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHostViewerDefaultsV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingPill
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLoadingTask
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPanelScaffold
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPerHostViewerOverridesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialProgressBar
import com.spatialworkbench.agentworkbench.spatialkit.SpatialQualityPresetV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSectionHeader
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSegmentedControl
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusDot
import com.spatialworkbench.agentworkbench.spatialkit.SpatialStatusTag
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTabs
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeAliasesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeProvider
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeSwatchItem
import com.spatialworkbench.agentworkbench.spatialkit.SpatialToggleRow
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypography
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2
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

/**
 * WP-03 control-center role-domain model.
 *
 * The control center is grouped by the four WP-01 role domains ([SpatialRoleDomainV2]) instead of
 * the legacy feature tabs. Every functional entry keeps exactly one owning domain so regrouping
 * can never drop an entry, and each domain states its scope boundary in the model itself.
 */
enum class ControlCenterEntry(
    val roleDomain: SpatialRoleDomainV2,
    val id: String,
    val labelZh: String,
    val labelEn: String,
) {
    VIEWER_EYE_RETICLE(SpatialRoleDomainV2.VIEWER, "viewer.eyeReticle", "实时眼动光标", "Live Eye Reticle"),
    VIEWER_LONG_PINCH_RIGHT_CLICK(
        SpatialRoleDomainV2.VIEWER,
        "viewer.longPinchRightClick",
        "长按捏合右键",
        "Long-Pinch Right Click",
    ),
    VIEWER_SESSION_OVERRIDES(
        SpatialRoleDomainV2.VIEWER,
        "viewer.sessionOverrides",
        "本次会话覆盖",
        "This-session overrides",
    ),
    VIEWER_PERSISTED_OVERRIDES(
        SpatialRoleDomainV2.VIEWER,
        "viewer.persistedOverrides",
        "记住此设备",
        "Remember this device",
    ),
    HOST_DEFAULTS_READ_ONLY(
        SpatialRoleDomainV2.HOST,
        "host.defaultsReadOnly",
        "Host 默认（只读）",
        "Host defaults (read-only)",
    ),
    APP_ENVIRONMENT(SpatialRoleDomainV2.APP, "app.environment", "空间环境", "Space environment"),
    APP_THEME(SpatialRoleDomainV2.APP, "app.theme", "外观主题", "Appearance"),
    APP_COCKPIT_GEOMETRY(SpatialRoleDomainV2.APP, "app.cockpitGeometry", "驾驶舱布局", "Cockpit geometry"),
    APP_WINGS(SpatialRoleDomainV2.APP, "app.wings", "侧翼与副屏", "Wings & side screens"),
    APP_FLOATING_WINDOWS(SpatialRoleDomainV2.APP, "app.floatingWindows", "独立窗口", "Floating windows"),
    APP_AGENT_A2A(SpatialRoleDomainV2.APP, "app.agentA2a", "智能体 & A2A", "Agent & A2A"),
    APP_LANGUAGE(SpatialRoleDomainV2.APP, "app.language", "界面语言", "Language"),
    DIAGNOSTICS_CONSOLE(SpatialRoleDomainV2.DIAGNOSTICS, "diagnostics.console", "调试控制台", "Debug console"),
    DIAGNOSTICS_TELEMETRY(SpatialRoleDomainV2.DIAGNOSTICS, "diagnostics.telemetry", "运行状态", "Runtime status"),
    ;
}

data class ControlCenterDomainTab(
    val roleDomain: SpatialRoleDomainV2,
    val labelZh: String,
    val labelEn: String,
    val scopeZh: String,
    val scopeEn: String,
)

object ControlCenterRoleDomains {
    val tabs: List<ControlCenterDomainTab> = listOf(
        ControlCenterDomainTab(
            roleDomain = SpatialRoleDomainV2.VIEWER,
            labelZh = "控制端",
            labelEn = "Viewer",
            scopeZh = "只改本机控制端；绝不改写 Host 默认",
            scopeEn = "Controller-side only; never rewrites Host defaults",
        ),
        ControlCenterDomainTab(
            roleDomain = SpatialRoleDomainV2.HOST,
            labelZh = "Host",
            labelEn = "Host",
            scopeZh = "Host 默认只读；viewer 不可覆盖",
            scopeEn = "Host defaults are read-only; the viewer cannot override them",
        ),
        ControlCenterDomainTab(
            roleDomain = SpatialRoleDomainV2.APP,
            labelZh = "应用",
            labelEn = "App",
            scopeZh = "本应用的环境、主题、布局与智能体设置",
            scopeEn = "This app's environment, theme, layout and agent settings",
        ),
        ControlCenterDomainTab(
            roleDomain = SpatialRoleDomainV2.DIAGNOSTICS,
            labelZh = "诊断",
            labelEn = "Diagnostics",
            scopeZh = "只读状态与调试入口，不改变任何设置",
            scopeEn = "Read-only status and debug entry points; changes no settings",
        ),
    )

    fun tabFor(roleDomain: SpatialRoleDomainV2): ControlCenterDomainTab =
        tabs.first { it.roleDomain == roleDomain }

    fun entriesFor(roleDomain: SpatialRoleDomainV2): List<ControlCenterEntry> =
        ControlCenterEntry.entries.filter { it.roleDomain == roleDomain }
}

/** Wire fields of the controller-side per-host viewer overrides (WP-01 contract). */
enum class ViewerOverrideField(val wireName: String) {
    QUALITY_PRESET("quality_preset"),
    TARGET_FPS("target_fps"),
    DISPLAY_SCALE_MODE("display_scale_mode"),
    ENABLE_AUDIO("enable_audio"),
    ENABLE_CLIPBOARD_SYNC("enable_clipboard_sync"),
    PRIVACY_SCREEN("privacy_screen"),
    VIEW_ONLY("view_only"),
}

enum class ViewerOverrideScope { SESSION, PERSISTED }

enum class ViewerOverrideInheritance { HOST_DEFAULT, PERSISTED_OVERRIDE, SESSION_OVERRIDE }

/**
 * Controller-side viewer overrides, split into this-session and remembered-on-this-device scopes.
 *
 * The model never holds a [SpatialHostViewerDefaultsV2] instance: Host defaults only enter through
 * [resolve] as an immutable argument, so no code path here can write them back.
 */
data class ViewerOverrideState(
    val session: SpatialPerHostViewerOverridesV2 = SpatialPerHostViewerOverridesV2.EMPTY,
    val persisted: SpatialPerHostViewerOverridesV2 = SpatialPerHostViewerOverridesV2.EMPTY,
) {
    fun withSession(overrides: SpatialPerHostViewerOverridesV2): ViewerOverrideState = copy(session = overrides)

    fun withPersisted(overrides: SpatialPerHostViewerOverridesV2): ViewerOverrideState = copy(persisted = overrides)

    fun clearSession(): ViewerOverrideState = copy(session = SpatialPerHostViewerOverridesV2.EMPTY)

    fun clearPersisted(): ViewerOverrideState = copy(persisted = SpatialPerHostViewerOverridesV2.EMPTY)

    /** Session wins over persisted; fields unset in both scopes inherit the Host default. */
    fun effectiveOverrides(): SpatialPerHostViewerOverridesV2 = SpatialPerHostViewerOverridesV2(
        qualityPreset = session.qualityPreset ?: persisted.qualityPreset,
        targetFps = session.targetFps ?: persisted.targetFps,
        displayScaleMode = session.displayScaleMode ?: persisted.displayScaleMode,
        enableAudio = session.enableAudio ?: persisted.enableAudio,
        enableClipboardSync = session.enableClipboardSync ?: persisted.enableClipboardSync,
        privacyScreen = session.privacyScreen ?: persisted.privacyScreen,
        viewOnly = session.viewOnly ?: persisted.viewOnly,
    )

    fun inheritanceOf(field: ViewerOverrideField): ViewerOverrideInheritance = when {
        overrideValueLabel(session, field) != null -> ViewerOverrideInheritance.SESSION_OVERRIDE
        overrideValueLabel(persisted, field) != null -> ViewerOverrideInheritance.PERSISTED_OVERRIDE
        else -> ViewerOverrideInheritance.HOST_DEFAULT
    }

    fun resolve(hostDefaults: SpatialHostViewerDefaultsV2): SpatialEffectiveViewerConfigV2 =
        effectiveOverrides().resolveAgainst(hostDefaults)

    /** Only the remembered scope is serializable; this-session overrides never leave memory. */
    fun persistedWireJson(): String = persisted.encodeWireJson()
}

object ViewerOverrideContract {
    const val UI_PREWIRING_ONLY: Boolean = true
    const val BOUNDARY_NOTICE_ZH: String = "仅 UI 预接线：未接入 Host 协议，不写 Host 默认"
    const val BOUNDARY_NOTICE_EN: String = "UI pre-wiring only: no Host protocol wiring; Host defaults are never written"

    val FPS_OPTIONS: List<Int> = listOf(30, 60, 90, 120)
}

/** Null when the field is not overridden and therefore inherits the Host default. */
internal fun overrideValueLabel(
    overrides: SpatialPerHostViewerOverridesV2,
    field: ViewerOverrideField,
): String? = when (field) {
    ViewerOverrideField.QUALITY_PRESET -> overrides.qualityPreset?.wireName
    ViewerOverrideField.TARGET_FPS -> overrides.targetFps?.toString()
    ViewerOverrideField.DISPLAY_SCALE_MODE -> overrides.displayScaleMode?.wireName
    ViewerOverrideField.ENABLE_AUDIO -> overrides.enableAudio?.toString()
    ViewerOverrideField.ENABLE_CLIPBOARD_SYNC -> overrides.enableClipboardSync?.toString()
    ViewerOverrideField.PRIVACY_SCREEN -> overrides.privacyScreen?.toString()
    ViewerOverrideField.VIEW_ONLY -> overrides.viewOnly?.toString()
}

/**
 * Dual-mode (Spatial Dark / Porcelain Light) selector over the WP-00 decision 1 legacy aliases.
 * The six legacy identifiers stay the persisted keys; no new persistence key is introduced.
 */
object ControlCenterThemeModel {
    val dualModes: List<SpatialDesignThemeV2> = SpatialThemeAliasesV2.dualModes

    fun modeFor(themeId: SpatialUiThemeId): SpatialDesignThemeV2 =
        SpatialDesignSystemRegistry.resolveV2Theme(themeId)

    fun modeIndex(themeId: SpatialUiThemeId): Int = dualModes.indexOf(modeFor(themeId))

    /** Keeps the persisted legacy id when it already maps to [target]; otherwise picks a mode alias. */
    fun legacyThemeFor(target: SpatialDesignThemeV2, current: SpatialUiThemeId): SpatialUiThemeId =
        if (modeFor(current) == target) current else SpatialThemeAliasesV2.aliasesFor(target).first()

    fun modeLabel(mode: SpatialDesignThemeV2, isZh: Boolean): String = when (mode) {
        SpatialDesignThemeV2.SPATIAL_DARK -> if (isZh) "Spatial Dark（暗色）" else "Spatial Dark"
        SpatialDesignThemeV2.PORCELAIN_LIGHT -> if (isZh) "Porcelain Light（亮色）" else "Porcelain Light"
    }
}

/** The control center closes on Escape key-down only; other keys stay available to the search field. */
internal fun controlCenterDismissesOnKey(key: Key, type: KeyEventType): Boolean =
    type == KeyEventType.KeyDown && key == Key.Escape

/** Shared status accents for both pages; v2 tokens only, no hardcoded color literals. */
internal fun agentStatusAccent(status: AgentSessionStatus, colors: SpatialColorTokensV2): Color = when (status) {
    AgentSessionStatus.RUNNING -> colors.success.toComposeColor()
    AgentSessionStatus.AWAITING_APPROVAL -> colors.warn.toComposeColor()
    AgentSessionStatus.COMPLETED -> colors.accentCyan.toComposeColor()
    AgentSessionStatus.IDLE -> colors.muted.toComposeColor()
}

internal fun appHealthAccent(health: AppHealthState, colors: SpatialColorTokensV2): Color = when (health) {
    AppHealthState.NOMINAL -> colors.accent.toComposeColor()
    AppHealthState.ACTIVE_WORK -> colors.success.toComposeColor()
    AppHealthState.ATTENTION_NEEDED -> colors.warn.toComposeColor()
    AppHealthState.INTERRUPTED -> colors.danger.toComposeColor()
}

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
    val engine = remember(context) { CinemaPlaybackEngine.ensureInitialized(context) }
    val approvalHost = rememberSpatialApprovalHost(language = strings.language)
    val spaceReentry by SpatialWorkspaceStore.spaceReentry.collectAsState()

    var preferencesRestored by remember { mutableStateOf(false) }
    var showCustomDrawer by remember { mutableStateOf(false) }
    val latestApprovalId by rememberUpdatedState(approvalHost.sheetState.active?.snapshot?.approvalId)
    val latestHostOnline by rememberUpdatedState(state.companionState.connected || aetherHost.connected)
    val latestNavigator by rememberUpdatedState(navigator)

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
        restored.savedPlayback?.let { savedPlayback ->
            // Publish the saved source/progress before restoring so a rejected local permission
            // check cannot fall back to the default demo playback or overwrite the snapshot.
            val restoredPlayback = CinemaPlaybackMapping.playbackFromSaved(
                savedPlayback,
                isPlaying = false,
            ).copy(
                theaterDimming = restored.theaterDimming,
                audioDuckingEnabled = restored.audioDucking,
            )
            SpatialWorkspaceStore.dispatch(WorkspaceAction.UpdateCinemaState { restoredPlayback })
            engine.restoreSaved { uri ->
                LocalMediaPickerAndroid.isLocalUriAuthorized(context, uri)
            }
            SpatialWorkspaceStore.dispatch(
                WorkspaceAction.UpdateCinemaState {
                    engine.mediaState.value.playback.copy(
                        theaterDimming = restored.theaterDimming,
                        audioDuckingEnabled = restored.audioDucking,
                    )
                },
            )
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
            state.cinemaState.sourceUrl,
            state.cinemaState.activeTitle,
            state.cinemaState.volume,
            state.cinemaState.aspectRatio,
            state.cinemaState.isPlaying,
            state.mrAnchors.bindings,
        ) {
            WorkspacePrefsStore.save(context, state)
        }
    }

    LaunchedEffect(state.cinemaState, preferencesRestored) {
        if (!preferencesRestored) return@LaunchedEffect
        engine.syncFromWorkspace(state.cinemaState) { uri ->
            LocalMediaPickerAndroid.isLocalUriAuthorized(context, uri)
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

    fun applySpaceRestoreAction(action: WorkspaceAction) {
        dispatchSpaceRestoreAction(
            action = action,
            dispatch = { SpatialWorkspaceStore.dispatch(it) },
            openWindowContainer = { baseId, tag ->
                latestNavigator.openWindowContainer(baseId, tag, restoreWindowBundle(baseId, tag))
            },
            closeWindowContainer = { baseId, tag ->
                latestNavigator.closeWindowContainer(baseId, windowRestoreCloseTag(baseId, tag))
            },
        )
    }

    val spaceLifecycleController = remember {
        SpaceLifecycleController(
            loadSnapshot = { WorkspacePrefsStore.loadSpaceSnapshot(context) },
            saveSnapshot = { snapshot -> WorkspacePrefsStore.saveSpaceSnapshot(context, snapshot) },
            captureSnapshot = { trigger, nowMs, snapshotId, pending ->
                SpatialWorkspaceStore.captureSpaceLeaveSnapshot(
                    trigger = trigger,
                    nowMs = nowMs,
                    snapshotId = snapshotId,
                    pendingDecision = pending,
                )
            },
            pendingDecision = { SpatialWorkspaceStore.pendingSpaceDecision(latestApprovalId) },
            hostOnline = { latestHostOnline },
            resolveAvailability = { pending, online ->
                SpatialWorkspaceStore.resolveSpaceAvailability(pendingDecision = pending, hostOnline = online)
            },
            reenter = { snapshot, availability, nowMs ->
                SpatialWorkspaceStore.reenterSpace(
                    snapshot = snapshot,
                    availability = availability,
                    nowMs = nowMs,
                )
            },
            actionsForReentry = { outcome -> SpatialWorkspaceStore.spaceReentryActions(outcome) },
            degradedActions = { SpatialWorkspaceStore.spaceDegradedActions() },
            applyActions = { actions -> actions.forEach { applySpaceRestoreAction(it) } },
            markDegraded = { reason -> SpatialWorkspaceStore.markSpaceSnapshotDegraded(reason) },
            nowMs = { System.currentTimeMillis() },
        )
    }

    DisposableEffect(lifecycleOwner) {
        spaceLifecycleController.syncResumed(
            lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
        )
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    SpatialAgentCoordinator.refreshVoicePermissions()
                    SpatialAgentCoordinator.setForegroundActive(true)
                    spaceLifecycleController.onLifecycleEvent(SpaceLifecycleEvent.RESUME)
                }

                Lifecycle.Event.ON_PAUSE -> {
                    spaceLifecycleController.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)
                    SpatialAgentCoordinator.setForegroundActive(false)
                    engine.onHostPause()
                }

                Lifecycle.Event.ON_STOP -> {
                    spaceLifecycleController.onLifecycleEvent(SpaceLifecycleEvent.STOP)
                    SpatialAgentCoordinator.setForegroundActive(false)
                }

                Lifecycle.Event.ON_DESTROY -> {
                    SpatialAgentCoordinator.setForegroundActive(false)
                    SpatialAgentCoordinator.abortCurrentRun()
                    if (CinemaModeSession.current().mode == CinemaPresentationMode.CINEMA) {
                        CinemaModeUi.exitWithoutStageClose()
                    }
                    CinemaModeSession.reset()
                    SpatialWorkspaceStore.dispatch(WorkspaceAction.ExitStage)
                    CinemaPlaybackEngine.shutdown()
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch {
                        runCatching { navigator.closeStage() }
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            SpatialAgentCoordinator.setForegroundActive(false)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(preferencesRestored) {
        if (preferencesRestored) spaceLifecycleController.onPrefsRestored()
    }

    LaunchedEffect(
        state.companionState.connected,
        aetherHost.connected,
        spaceReentry.status,
        preferencesRestored,
    ) {
        if (!preferencesRestored) return@LaunchedEffect
        spaceLifecycleController.onHostConnectivityChanged()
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
                val sceneState = if (targetPack != null) {
                    SpatialWorkspaceStore.switchSpaceScene(
                        targetSceneId = action.packId,
                        pendingDecision = SpatialWorkspaceStore.pendingSpaceDecision(approvalHost.sheetState.active?.snapshot?.approvalId),
                    )
                } else {
                    null
                }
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
                if (sceneState != null) {
                    SpatialWorkspaceStore.spaceSceneActions(sceneState).forEach { sceneAction ->
                        applySpaceRestoreAction(sceneAction)
                    }
                }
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
                if (CinemaModeSession.current().mode == CinemaPresentationMode.CINEMA) {
                    CinemaModeUi.exitWithoutStageClose()
                }
                SpatialWorkspaceStore.dispatch(action)
                coroutineScope.launch { navigator.closeStage() }
            }

            is WorkspaceAction.OpenAuxWindow,
            is WorkspaceAction.CloseAuxWindow,
            -> applySpaceRestoreAction(action)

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
                        spaceReentry = spaceReentry,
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
                        spaceReentry = spaceReentry,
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
        SpatialPanelScaffold(bottomAugmentBar = null) {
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

            SpaceReentryNoticeCard(
                uiState = spaceReentry,
                strings = strings,
            )

            if (showCustomDrawer) {
                LowFrequencySettingsDropdown(
                    state = state,
                    activePack = effectiveScenePack,
                    summary = summary,
                    aetherHost = aetherHost,
                    loadingTask = loadingTask,
                    strings = strings,
                    approvalSheetState = approvalHost.sheetState,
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
                        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
                                color = LocalSpatialV2Tokens.current.colors.fg2.toComposeColor(),
                                style = SpatialTypography.meta,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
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
                                val colors = LocalSpatialV2Tokens.current.colors
                                SpatialGlassCard(
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(SpatialDesignTokensV2.spacing.cardPadSmDp.dp)
                                        .widthIn(max = 340.dp)
                                        .fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${strings.agentName(activeAgent)} · ${strings.agentStatusLabel(activeAgent.status)}",
                                            color = colors.fg.toComposeColor(),
                                            style = SpatialTypography.cardTitle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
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
                                        color = colors.fg2.toComposeColor(),
                                        style = SpatialTypography.meta,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapDp.dp),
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

        // 4. Trusted HITL approval sheet: topmost native card only while a server-issued
        //    ApprovalBroker approval is pending (or its transient deny/timeout notice is showing).
        if (approvalHost.sheetState.hasPending || approvalHost.noticeKind != null) {
            Augment(
                anchor = NormalizedPoint3D.Center,
                alignment = AugmentContentAlignment.Center,
                offset = DpOffset3D(x = 0.dp, y = 0.dp, z = (-48).dp),
                cornerRadius = SpatialDesignTokensV2.radii.cardLgDp.dp,
                enableMaterialBackground = false,
                focusable = true,
                windowSizeBehaviors = WindowSizeBehaviors.Adaptive,
            ) {
                SpatialThemeProvider(
                    themeId = state.effectiveUiTheme,
                    eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
                ) {
                    SpatialApprovalHost(
                        state = approvalHost,
                        language = strings.language,
                    )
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
    val colors = LocalSpatialV2Tokens.current.colors
    val healthColor = appHealthAccent(summary.health, colors)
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

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
        if (widthClass == SpatialWidthClassV2.EXPANDED) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Left: Minimal Brand Identity + Ambient Status
                Row(
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialStatusDot(color = healthColor, sizeDp = 9.dp)
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "Spatial Workbench",
                            color = colors.fg.toComposeColor(),
                            style = SpatialTypography.sectionTitle,
                        )
                        val envLabel = when (state.activeStageMode) {
                            null -> if (isZh) "PICO 系统环境" else "PICO System Env"
                            StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
                            else -> strings.environmentPackName(activePack)
                        }
                        Text(
                            text = "$envLabel · ${strings.uiThemeLabel(state.effectiveUiTheme)}",
                            color = colors.fg2.toComposeColor(),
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
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialVoiceHeaderPill(
                        agentState = agentState,
                        voiceState = voiceState,
                        strings = strings,
                        onRequestMicPermission = onRequestMicPermission,
                    )
                    ProductHeaderUtilityControls(
                        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
                        anyWingOpen = anyWingOpen,
                        showSettingsDrawer = showSettingsDrawer,
                        isZh = isZh,
                        onToggleEyeCursor = onToggleEyeCursor,
                        onToggleWings = onToggleWings,
                        onToggleSettingsDrawer = onToggleSettingsDrawer,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SpatialStatusDot(color = healthColor, sizeDp = 9.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = "Spatial Workbench",
                                color = colors.fg.toComposeColor(),
                                style = SpatialTypography.sectionTitle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val envLabel = when (state.activeStageMode) {
                                null -> if (isZh) "PICO 系统环境" else "PICO System Env"
                                StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
                                else -> strings.environmentPackName(activePack)
                            }
                            Text(
                                text = "$envLabel · ${strings.uiThemeLabel(state.effectiveUiTheme)}",
                                color = colors.fg2.toComposeColor(),
                                style = SpatialTypography.badge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (loadingTask != null) {
                            SpatialLoadingPill(
                                label = if (isZh) loadingTask.labelZh else loadingTask.labelEn,
                            )
                        }
                    }
                    ProductHeaderUtilityControls(
                        eyeGazeCursorEnabled = state.eyeGazeCursorEnabled,
                        anyWingOpen = anyWingOpen,
                        showSettingsDrawer = showSettingsDrawer,
                        isZh = isZh,
                        onToggleEyeCursor = onToggleEyeCursor,
                        onToggleWings = onToggleWings,
                        onToggleSettingsDrawer = onToggleSettingsDrawer,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SpatialSegmentedControl(
                        options = deckLabels,
                        selectedIndex = selectedDeckIdx,
                        onSelect = { idx -> onSwitchCenterDeck(deckModules[idx]) },
                        scrollable = false,
                    )
                    SpatialVoiceHeaderPill(
                        agentState = agentState,
                        voiceState = voiceState,
                        strings = strings,
                        onRequestMicPermission = onRequestMicPermission,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProductHeaderUtilityControls(
    eyeGazeCursorEnabled: Boolean,
    anyWingOpen: Boolean,
    showSettingsDrawer: Boolean,
    isZh: Boolean,
    onToggleEyeCursor: () -> Unit,
    onToggleWings: () -> Unit,
    onToggleSettingsDrawer: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialGhostIconButton(
            text = if (isZh) "眼动" else "Eye",
            active = eyeGazeCursorEnabled,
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

/**
 * Calm visionOS Spatial Control Center Sheet, grouped by the four WP-01 role domains
 * ([SpatialRoleDomainV2]) instead of the legacy feature tabs (WP-03).
 *
 * Tabs use [SpatialTabs] (`Role.Tab` + `selected` + visible indicator). The sheet closes on Escape
 * and takes focus when opened; the Compose runtime semantics tree is not asserted by the JVM tests
 * (this module has no Robolectric or compose-ui-test harness).
 */
@Composable
private fun LowFrequencySettingsDropdown(
    state: WorkspaceState,
    activePack: EnvironmentPackSpec,
    summary: AppRuntimeSummary,
    aetherHost: AetherPairedHostSummary,
    loadingTask: SpatialLoadingTask?,
    strings: WorkbenchStrings,
    approvalSheetState: ApprovalSheetUiState,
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
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    val context = LocalContext.current
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val tabs = ControlCenterRoleDomains.tabs
    var activeTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var overrideState by remember { mutableStateOf(ViewerOverrideState()) }
    val q = searchQuery.trim().lowercase()
    val isMrMode = state.activeStageMode == StageImmersionMode.MIXED
    val focusRequester = remember { FocusRequester() }
    val dialogTitle = if (isZh) "空间控制中心" else "Spatial Control Center"

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    SpatialGlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (controlCenterDismissesOnKey(event.key, event.type)) {
                    onCloseDrawer()
                    true
                } else {
                    false
                }
            }
            .semantics {
                contentDescription = dialogTitle
            },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
            if (widthClass == SpatialWidthClassV2.EXPANDED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = if (isZh) "搜索环境 / 主题 / 布局 / 调试…" else "Search environment, theme, layout, debug…",
                                color = colors.fg2.toComposeColor(),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    SpatialTabs(
                        options = tabs.map { if (isZh) it.labelZh else it.labelEn },
                        selectedIndex = if (q.isEmpty()) activeTab else -1,
                        size = SpatialControlSizeV2.SM,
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
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    text = if (isZh) "搜索环境 / 主题 / 布局 / 调试…" else "Search environment, theme, layout, debug…",
                                    color = colors.fg2.toComposeColor(),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        SpatialGhostIconButton(
                            text = "✕",
                            compact = true,
                            tooltipText = if (isZh) "关闭控制中心" else "Close Control Center",
                            contentDesc = if (isZh) "关闭控制中心" else "Close Control Center",
                            onClick = onCloseDrawer,
                        )
                    }
                    SpatialTabs(
                        options = tabs.map { if (isZh) it.labelZh else it.labelEn },
                        selectedIndex = if (q.isEmpty()) activeTab else -1,
                        size = SpatialControlSizeV2.SM,
                        scrollable = true,
                        modifier = Modifier.fillMaxWidth(),
                        onSelect = { idx ->
                            searchQuery = ""
                            activeTab = idx
                        },
                    )
                }
            }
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
                horizontalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp),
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
                            activeTab = tabs.indexOfFirst { it.roleDomain == SpatialRoleDomainV2.APP }
                        },
                    )
                }
            }
        } else {
            val domain = tabs[activeTab.coerceIn(0, tabs.lastIndex)]
            // The 16:9 panel is shorter than every role domain's content, so the domain body
            // must be its own bounded scroll region (weight fill=false keeps short domains
            // compact while tall ones scroll to the last section instead of clipping).
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
            ) {
                Text(
                    text = if (isZh) domain.scopeZh else domain.scopeEn,
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.badge,
                )
                when (domain.roleDomain) {
                    SpatialRoleDomainV2.VIEWER -> ViewerDomainContent(
                        state = state,
                        overrideState = overrideState,
                        onOverrideState = { overrideState = it },
                        isZh = isZh,
                    )

                    SpatialRoleDomainV2.HOST -> HostDomainContent(
                        aetherHost = aetherHost,
                        overrideState = overrideState,
                        isZh = isZh,
                    )

                    SpatialRoleDomainV2.APP -> AppDomainContent(
                        state = state,
                        strings = strings,
                        context = context,
                        approvalSheetState = approvalSheetState,
                        isZh = isZh,
                        isMrMode = isMrMode,
                        onSelectScene = onSelectScene,
                        onSelectTheme = onSelectTheme,
                        onSelectTopology = onSelectTopology,
                        onToggleTopDeck = onToggleTopDeck,
                        onToggleLeftWing = onToggleLeftWing,
                        onToggleRightWing = onToggleRightWing,
                        onSetCurve = onSetCurve,
                        onSetWingWidth = onSetWingWidth,
                        onBindWingStream = onBindWingStream,
                        onOpenFloatingWindow = onOpenFloatingWindow,
                        onCycleLanguage = onCycleLanguage,
                    )

                    SpatialRoleDomainV2.DIAGNOSTICS -> DiagnosticsDomainContent(
                        summary = summary,
                        activePack = activePack,
                        strings = strings,
                        isZh = isZh,
                        onOpenDebugPanel = onOpenDebugPanel,
                    )
                }
            }
        }
    }
}

@Composable
private fun ViewerDomainContent(
    state: WorkspaceState,
    overrideState: ViewerOverrideState,
    onOverrideState: (ViewerOverrideState) -> Unit,
    isZh: Boolean,
) {
    val spacing = SpatialDesignTokensV2.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp)) {
        SpatialSectionHeader(title = if (isZh) "控制端交互" else "CONTROLLER INTERACTION")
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
        ViewerOverrideGroup(
            scope = ViewerOverrideScope.SESSION,
            overrides = overrideState.session,
            onUpdate = { updated -> onOverrideState(overrideState.withSession(updated)) },
            onClear = { onOverrideState(overrideState.clearSession()) },
            isZh = isZh,
        )
        ViewerOverrideGroup(
            scope = ViewerOverrideScope.PERSISTED,
            overrides = overrideState.persisted,
            onUpdate = { updated -> onOverrideState(overrideState.withPersisted(updated)) },
            onClear = { onOverrideState(overrideState.clearPersisted()) },
            isZh = isZh,
        )
    }
}

/**
 * One override scope (this-session or remembered-on-this-device). Editing a scope only touches
 * that scope; the Host defaults are never written and the boundary is stated in the UI.
 */
@Composable
private fun ViewerOverrideGroup(
    scope: ViewerOverrideScope,
    overrides: SpatialPerHostViewerOverridesV2,
    onUpdate: (SpatialPerHostViewerOverridesV2) -> Unit,
    onClear: () -> Unit,
    isZh: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    val title = when (scope) {
        ViewerOverrideScope.SESSION -> if (isZh) "本次会话覆盖（仅本次会话）" else "SESSION OVERRIDES (THIS SESSION ONLY)"
        ViewerOverrideScope.PERSISTED -> if (isZh) "记住此设备（仅本机持久化）" else "REMEMBER THIS DEVICE (CONTROLLER-LOCAL)"
    }
    Column(verticalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp)) {
        SpatialSectionHeader(title = title)
        Text(
            text = if (isZh) ViewerOverrideContract.BOUNDARY_NOTICE_ZH else ViewerOverrideContract.BOUNDARY_NOTICE_EN,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
        Text(
            text = ViewerOverrideField.QUALITY_PRESET.wireName,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        SpatialSegmentedControl(
            options = SpatialQualityPresetV2.entries.map { it.wireName },
            selectedIndex = SpatialQualityPresetV2.entries.indexOf(overrides.qualityPreset),
            compact = true,
            onSelect = { idx -> onUpdate(overrides.copy(qualityPreset = SpatialQualityPresetV2.entries[idx])) },
        )
        Text(
            text = ViewerOverrideField.TARGET_FPS.wireName,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        SpatialSegmentedControl(
            options = ViewerOverrideContract.FPS_OPTIONS.map { "$it fps" },
            selectedIndex = ViewerOverrideContract.FPS_OPTIONS.indexOf(overrides.targetFps),
            compact = true,
            onSelect = { idx -> onUpdate(overrides.copy(targetFps = ViewerOverrideContract.FPS_OPTIONS[idx])) },
        )
        Text(
            text = ViewerOverrideField.DISPLAY_SCALE_MODE.wireName,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
        )
        SpatialSegmentedControl(
            options = SpatialDisplayScaleModeV2.entries.map { it.wireName },
            selectedIndex = SpatialDisplayScaleModeV2.entries.indexOf(overrides.displayScaleMode),
            compact = true,
            onSelect = { idx -> onUpdate(overrides.copy(displayScaleMode = SpatialDisplayScaleModeV2.entries[idx])) },
        )
        ViewerOverrideTriStateRow(
            label = ViewerOverrideField.ENABLE_AUDIO.wireName,
            value = overrides.enableAudio,
            onChange = { value -> onUpdate(overrides.copy(enableAudio = value)) },
            isZh = isZh,
        )
        ViewerOverrideTriStateRow(
            label = ViewerOverrideField.ENABLE_CLIPBOARD_SYNC.wireName,
            value = overrides.enableClipboardSync,
            onChange = { value -> onUpdate(overrides.copy(enableClipboardSync = value)) },
            isZh = isZh,
        )
        ViewerOverrideTriStateRow(
            label = ViewerOverrideField.PRIVACY_SCREEN.wireName,
            value = overrides.privacyScreen,
            onChange = { value -> onUpdate(overrides.copy(privacyScreen = value)) },
            isZh = isZh,
        )
        ViewerOverrideTriStateRow(
            label = ViewerOverrideField.VIEW_ONLY.wireName,
            value = overrides.viewOnly,
            onChange = { value -> onUpdate(overrides.copy(viewOnly = value)) },
            isZh = isZh,
        )
        SpatialGhostIconButton(
            text = if (isZh) "恢复 Host 默认" else "Inherit Host",
            compact = true,
            tooltipText = if (isZh) "清除此作用域覆盖并继承 Host 默认" else "Clear this scope and inherit Host defaults",
            onClick = onClear,
        )
    }
}

/** Tri-state control: `null` inherits the Host default instead of faking an off value. */
@Composable
private fun ViewerOverrideTriStateRow(
    label: String,
    value: Boolean?,
    onChange: (Boolean?) -> Unit,
    isZh: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
        if (widthClass == SpatialWidthClassV2.COMPACT) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp)) {
                Text(
                    text = label,
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ViewerOverrideTriStateControl(value = value, isZh = isZh, onChange = onChange)
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ViewerOverrideTriStateControl(value = value, isZh = isZh, onChange = onChange)
            }
        }
    }
}

@Composable
private fun ViewerOverrideTriStateControl(
    value: Boolean?,
    isZh: Boolean,
    onChange: (Boolean?) -> Unit,
) {
    SpatialSegmentedControl(
        options = listOf(if (isZh) "继承" else "Host", if (isZh) "开" else "On", if (isZh) "关" else "Off"),
        selectedIndex = when (value) {
            null -> 0
            true -> 1
            false -> 2
        },
        compact = true,
        onSelect = { idx ->
            onChange(
                when (idx) {
                    1 -> true
                    2 -> false
                    else -> null
                },
            )
        },
    )
}

@Composable
private fun HostDomainContent(
    aetherHost: AetherPairedHostSummary,
    overrideState: ViewerOverrideState,
    isZh: Boolean,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp)) {
        SpatialSectionHeader(title = if (isZh) "已配对 HOST" else "PAIRED HOST")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = aetherHost.hostName.ifBlank { "Windows PC" },
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.cardTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SpatialStatusDot(
                color = if (aetherHost.connected) colors.success.toComposeColor() else colors.muted.toComposeColor(),
                sizeDp = 8.dp,
            )
        }
        SpatialSectionHeader(title = if (isZh) "HOST 默认（只读）" else "HOST DEFAULTS (READ-ONLY)")
        Text(
            text = if (isZh) ViewerOverrideContract.BOUNDARY_NOTICE_ZH else ViewerOverrideContract.BOUNDARY_NOTICE_EN,
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.badge,
        )
        val effective = overrideState.effectiveOverrides()
        ViewerOverrideField.entries.forEach { field ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = field.wireName,
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val label = overrideValueLabel(effective, field)
                    ?: if (isZh) "继承 Host 默认" else "Inherits Host default"
                Text(
                    text = label,
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AppDomainContent(
    state: WorkspaceState,
    strings: WorkbenchStrings,
    context: android.content.Context,
    approvalSheetState: ApprovalSheetUiState,
    isZh: Boolean,
    isMrMode: Boolean,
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
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    val topologies = WorkspaceWindowTopology.entries
    val topoIdx = topologies.indexOf(state.activeWindowTopology).coerceAtLeast(0)
    val curves = listOf(12f, 18f, 22f, 28f, 34f)
    val curveIdx = curves.indices.minByOrNull { abs(state.effectiveWingCurveDegrees - curves[it]) } ?: 2
    val widths = listOf(300, 360, 420, 480)
    val widthIdx = widths.indices.minByOrNull { abs(state.effectiveWingWidthDp - widths[it]) } ?: 1
    val dualModes = ControlCenterThemeModel.dualModes

    Column(verticalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp)) {
        SpatialSectionHeader(title = if (isZh) "空间环境" else "SPACE ENVIRONMENT")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp),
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
        SpatialToggleRow(
            title = if (isZh) "MR 实景透视" else "MR Passthrough",
            checked = isMrMode,
            onToggle = {
                if (isMrMode) onSelectScene("pico_shared_space")
                else onSelectScene(EnvironmentPackRegistry.ID_MR_PASSTHROUGH)
            },
        )

        SpatialSectionHeader(title = if (isZh) "外观主题（双模式 + 旧 6 主题兼容）" else "APPEARANCE (DUAL MODE + 6 LEGACY ALIASES)")
        SpatialSegmentedControl(
            options = dualModes.map { ControlCenterThemeModel.modeLabel(it, isZh) },
            selectedIndex = ControlCenterThemeModel.modeIndex(state.effectiveUiTheme),
            compact = true,
            onSelect = { idx ->
                onSelectTheme(ControlCenterThemeModel.legacyThemeFor(dualModes[idx], state.effectiveUiTheme))
            },
        )
        SpatialUiThemeId.entries.chunked(3).forEach { trio ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp),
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

        SpatialSectionHeader(title = if (isZh) "驾驶舱布局" else "COCKPIT GEOMETRY")
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
            if (widthClass == SpatialWidthClassV2.COMPACT) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp)) {
                    SpatialSegmentedControl(
                        options = topologies.map { strings.windowTopologyName(it) },
                        selectedIndex = topoIdx,
                        compact = true,
                        onSelect = { idx -> onSelectTopology(topologies[idx]) },
                    )
                    CockpitGeometryQuickButtons(
                        leftWingVisible = state.leftWingVisible,
                        rightWingVisible = state.rightWingVisible,
                        expandedTopDeck = state.expandedTopDeck,
                        isZh = isZh,
                        onToggleLeftWing = onToggleLeftWing,
                        onToggleRightWing = onToggleRightWing,
                        onToggleTopDeck = onToggleTopDeck,
                    )
                }
            } else {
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
                    CockpitGeometryQuickButtons(
                        leftWingVisible = state.leftWingVisible,
                        rightWingVisible = state.rightWingVisible,
                        expandedTopDeck = state.expandedTopDeck,
                        isZh = isZh,
                        onToggleLeftWing = onToggleLeftWing,
                        onToggleRightWing = onToggleRightWing,
                        onToggleTopDeck = onToggleTopDeck,
                    )
                }
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
            if (widthClass == SpatialWidthClassV2.COMPACT) {
                Column(verticalArrangement = Arrangement.spacedBy(spacing.bentoGridGapMobileDp.dp)) {
                    CockpitGeometryOptionRow(
                        label = if (isZh) "弧度" else "Arc",
                        labelColor = colors.fg2.toComposeColor(),
                        options = curves.map { "${it.toInt()}°" },
                        selectedIndex = curveIdx,
                        onSelect = { idx -> onSetCurve(curves[idx]) },
                    )
                    CockpitGeometryOptionRow(
                        label = if (isZh) "翼宽" else "Width",
                        labelColor = colors.fg2.toComposeColor(),
                        options = widths.map { "${it}dp" },
                        selectedIndex = widthIdx,
                        onSelect = { idx -> onSetWingWidth(widths[idx]) },
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.cardPadSmDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CockpitGeometryOptionRow(
                        label = if (isZh) "弧度" else "Arc",
                        labelColor = colors.fg2.toComposeColor(),
                        options = curves.map { "${it.toInt()}°" },
                        selectedIndex = curveIdx,
                        onSelect = { idx -> onSetCurve(curves[idx]) },
                    )
                    CockpitGeometryOptionRow(
                        label = if (isZh) "翼宽" else "Width",
                        labelColor = colors.fg2.toComposeColor(),
                        options = widths.map { "${it}dp" },
                        selectedIndex = widthIdx,
                        onSelect = { idx -> onSetWingWidth(widths[idx]) },
                    )
                }
            }
        }

        SpatialSectionHeader(title = if (isZh) "侧翼副屏与独立窗口" else "WINGS & FLOATING WINDOWS")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(spacing.inlineIconTextDp.dp),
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
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isZh) "界面语言" else "Language",
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
            )
            SpatialGhostIconButton(
                text = strings.languageButtonLabel,
                compact = true,
                onClick = onCycleLanguage,
            )
        }

        SpatialSectionHeader(title = if (isZh) "智能体 & A2A" else "AGENT & A2A")
        // No nested heightIn/verticalScroll here: the control-center domain body already
        // scrolls, so the whole section (including the HITL boundary notice and approval
        // host panel) flows in that single scroll region and stays reachable at the bottom.
        AgentAndA2aSettingsSection(strings = strings, approvalSheetState = approvalSheetState)
    }
}

@Composable
private fun CockpitGeometryQuickButtons(
    leftWingVisible: Boolean,
    rightWingVisible: Boolean,
    expandedTopDeck: Boolean,
    isZh: Boolean,
    onToggleLeftWing: () -> Unit,
    onToggleRightWing: () -> Unit,
    onToggleTopDeck: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.scaleDp.first().dp)) {
        SpatialGhostIconButton(
            text = if (isZh) "左翼" else "Left",
            active = leftWingVisible,
            compact = true,
            onClick = onToggleLeftWing,
        )
        SpatialGhostIconButton(
            text = if (isZh) "右翼" else "Right",
            active = rightWingVisible,
            compact = true,
            onClick = onToggleRightWing,
        )
        SpatialGhostIconButton(
            text = if (isZh) "顶栏仪表" else "Top Deck",
            active = expandedTopDeck,
            compact = true,
            onClick = onToggleTopDeck,
        )
    }
}

@Composable
private fun CockpitGeometryOptionRow(
    label: String,
    labelColor: Color,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.cardPadSmDp.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = labelColor,
            style = SpatialTypography.meta,
        )
        SpatialSegmentedControl(
            options = options,
            selectedIndex = selectedIndex,
            compact = true,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun DiagnosticsDomainContent(
    summary: AppRuntimeSummary,
    activePack: EnvironmentPackSpec,
    strings: WorkbenchStrings,
    isZh: Boolean,
    onOpenDebugPanel: () -> Unit,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    val spacing = SpatialDesignTokensV2.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.siblingControlsDp.dp)) {
        SpatialSectionHeader(title = if (isZh) "运行状态（只读）" else "RUNTIME STATUS (READ-ONLY)")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(spacing.bentoGridGapDp.dp),
        ) {
            Text(
                text = "${summary.runningAgents} ${if (isZh) "运行" else "running"}",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.meta,
            )
            Text(
                text = "${summary.pendingApprovals} ${if (isZh) "待审批" else "pending"}",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.meta,
            )
            Text(
                text = "${summary.openContainers} ${if (isZh) "容器" else "containers"}",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.meta,
            )
            Text(
                text = strings.environmentPackName(activePack),
                color = colors.fg2.toComposeColor(),
                style = SpatialTypography.meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SpatialSectionHeader(title = if (isZh) "调试入口" else "DEBUG ENTRY")
        SpatialGlassButton(
            text = if (isZh) "调试控制台" else "Debug Console",
            variant = GlassButtonVariant.PRIMARY,
            compact = true,
            onClick = onOpenDebugPanel,
        )
    }
}

@Composable
private fun KpiAgentsCard(
    runningAgents: Int,
    totalAgents: Int,
    isZh: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialGlassCard(modifier = modifier) {
        Text(
            text = if (isZh) "智能体编排中枢" else "AI Fleet",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$runningAgents/$totalAgents ${if (isZh) "运行中" else "Active"}",
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.sectionTitle,
                maxLines = if (compact) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SpatialStatusDot(color = colors.success.toComposeColor(), sizeDp = 8.dp)
        }
        SpatialProgressBar(
            progress = (runningAgents.toFloat() / totalAgents.coerceAtLeast(1)).coerceIn(0.25f, 1f),
            accent = colors.success.toComposeColor(),
        )
    }
}

@Composable
private fun KpiApprovalsCard(
    pendingApprovals: Int,
    pendingAgent: AgentSession?,
    isZh: Boolean,
    onApprovePending: (() -> Unit)?,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialGlassCard(
        modifier = modifier,
        accentOverride = if (pendingAgent != null) colors.warn.toComposeColor() else null,
        onClick = onApprovePending,
    ) {
        Text(
            text = if (isZh) "待审批决策" else "Pending Approvals",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (pendingAgent != null) {
                    "$pendingApprovals ${if (isZh) "项待批" else "Waiting"}"
                } else {
                    if (isZh) "全部已放行" else "All Clear"
                },
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.sectionTitle,
                maxLines = if (compact) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (pendingAgent != null) {
                SpatialStatusTag(text = if (isZh) "点此批准" else "Approve", accent = colors.warn.toComposeColor())
            }
        }
        SpatialProgressBar(
            progress = if (pendingAgent != null) 0.65f else 1f,
            accent = if (pendingAgent != null) colors.warn.toComposeColor() else colors.accentCyan.toComposeColor(),
        )
    }
}

@Composable
private fun KpiStreamCard(
    hostName: String,
    connected: Boolean,
    isZh: Boolean,
    onClick: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialGlassCard(
        modifier = modifier,
        onClick = onClick,
    ) {
        Text(
            text = if (isZh) "16:9 桌面串流" else "16:9 PC Stream",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = hostName.ifBlank { "Windows PC" },
                color = colors.fg.toComposeColor(),
                style = SpatialTypography.sectionTitle,
                maxLines = if (compact) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SpatialStatusDot(
                color = if (connected) colors.success.toComposeColor() else colors.accentCyan.toComposeColor(),
                sizeDp = 8.dp,
            )
        }
        Text(
            text = if (connected) (if (isZh) "4K 实时在线 · 点此切全屏" else "4K Live · Tap Full") else (if (isZh) "点击进入 16:9 串流" else "Tap for 16:9 PC"),
            color = colors.accent.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun KpiHybridCard(
    envKpiLabel: String,
    isZh: Boolean,
    onClick: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSpatialV2Tokens.current.colors
    SpatialGlassCard(
        modifier = modifier,
        onClick = onClick,
    ) {
        Text(
            text = if (isZh) "双联与空间态势" else "Hybrid & Space",
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = envKpiLabel,
            color = colors.fg.toComposeColor(),
            style = SpatialTypography.cardTitle,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = if (isZh) "点此进入 AI + 串流双联叠加" else "Tap for AI + PC Hybrid",
            color = colors.accent.toComposeColor(),
            style = SpatialTypography.meta,
            maxLines = if (compact) 2 else 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    val colors = LocalSpatialV2Tokens.current.colors
    val isZh = strings.language == ResolvedLanguage.ZH_CN
    val pendingAgent = state.agents.firstOrNull { it.status == AgentSessionStatus.AWAITING_APPROVAL }
    val envKpiLabel = when (state.activeStageMode) {
        null -> if (isZh) "PICO 系统环境" else "PICO System Env"
        StageImmersionMode.MIXED -> if (isZh) "MR 实景透视" else "MR Passthrough"
        else -> strings.environmentPackName(activePack)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapDp.dp),
    ) {
        // 1. Top Visual Command KPI Strip
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val widthClass = SpatialResponsiveWidthV2.fromWidthDp(maxWidth.value)
            val kpiGap = SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp
            val compactKpi = widthClass == SpatialWidthClassV2.COMPACT
            if (widthClass == SpatialWidthClassV2.EXPANDED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(kpiGap),
                ) {
                    KpiAgentsCard(
                        runningAgents = summary.runningAgents,
                        totalAgents = state.agents.size,
                        isZh = isZh,
                        compact = compactKpi,
                        modifier = Modifier.weight(1f),
                    )
                    KpiApprovalsCard(
                        pendingApprovals = summary.pendingApprovals,
                        pendingAgent = pendingAgent,
                        isZh = isZh,
                        onApprovePending = if (pendingAgent != null) {
                            {
                                dispatch(WorkspaceAction.SelectAgent(pendingAgent.id))
                                dispatch(WorkspaceAction.ApproveActiveAgent)
                            }
                        } else {
                            null
                        },
                        compact = compactKpi,
                        modifier = Modifier.weight(1f),
                    )
                    KpiStreamCard(
                        hostName = aetherHost.hostName,
                        connected = aetherHost.connected,
                        isZh = isZh,
                        onClick = onEnterStreamDeck,
                        compact = compactKpi,
                        modifier = Modifier.weight(1f),
                    )
                    KpiHybridCard(
                        envKpiLabel = envKpiLabel,
                        isZh = isZh,
                        onClick = onEnterHybridDeck,
                        compact = compactKpi,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(kpiGap)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(kpiGap),
                    ) {
                        KpiAgentsCard(
                            runningAgents = summary.runningAgents,
                            totalAgents = state.agents.size,
                            isZh = isZh,
                            compact = compactKpi,
                            modifier = Modifier.weight(1f),
                        )
                        KpiApprovalsCard(
                            pendingApprovals = summary.pendingApprovals,
                            pendingAgent = pendingAgent,
                            isZh = isZh,
                            onApprovePending = if (pendingAgent != null) {
                                {
                                    dispatch(WorkspaceAction.SelectAgent(pendingAgent.id))
                                    dispatch(WorkspaceAction.ApproveActiveAgent)
                                }
                            } else {
                                null
                            },
                            compact = compactKpi,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(kpiGap),
                    ) {
                        KpiStreamCard(
                            hostName = aetherHost.hostName,
                            connected = aetherHost.connected,
                            isZh = isZh,
                            onClick = onEnterStreamDeck,
                            compact = compactKpi,
                            modifier = Modifier.weight(1f),
                        )
                        KpiHybridCard(
                            envKpiLabel = envKpiLabel,
                            isZh = isZh,
                            onClick = onEnterHybridDeck,
                            compact = compactKpi,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 2. Main Visual Dashboard Split: Orchestration Graph + Sessions (Left) & Output Stream + Prompt (Right)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.cardPadSmDp.dp),
        ) {
            // Left: Visual Orchestration Flow Graph + Session Cards
            Column(
                modifier = Modifier
                    .weight(1.18f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
            ) {
                // Visual Multi-Agent Pipeline Flow Graph
                SpatialGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (isZh) "编排流拓扑 · 实时节点状态" else "Orchestration Pipeline",
                        color = colors.fg2.toComposeColor(),
                        style = SpatialTypography.meta,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.agents.forEachIndexed { index, agent ->
                            val nodeAccent = agentStatusAccent(agent.status, colors)
                            val selected = agent.id == state.activeAgentId
                            SpatialGlassCard(
                                modifier = Modifier.weight(1f),
                                accentOverride = if (selected) nodeAccent else null,
                                onClick = { dispatch(WorkspaceAction.SelectAgent(agent.id)) },
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.inlineIconTextDp.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SpatialStatusDot(color = nodeAccent, sizeDp = 7.dp)
                                    Text(
                                        text = strings.agentName(agent),
                                        color = colors.fg.toComposeColor(),
                                        style = SpatialTypography.buttonCompact,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Text(
                                    text = strings.agentStatusLabel(agent.status),
                                    color = nodeAccent,
                                    style = SpatialTypography.badge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (index < state.agents.lastIndex) {
                                Text(
                                    text = "→",
                                    color = colors.accent.toComposeColor(),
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
                    verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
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
                    ReviewWorkspacePanel(strings = strings)
                }
            }

            // Right: Live AI Output Feed + Command Input
            Column(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
            ) {
                SpatialGlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isZh) "星澜 · 对话" else "Nova · Conversation",
                            color = colors.fg.toComposeColor(),
                            style = SpatialTypography.cardTitle,
                        )
                        SpatialStatusTag(
                            text = if (agentState.a2aHostRunning) {
                                "A2A · ${agentState.remoteAgents.size} peers"
                            } else {
                                strings.agentStatusLabel(state.activeAgent.status)
                            },
                            accent = if (agentState.a2aHostRunning) colors.success.toComposeColor() else colors.accent.toComposeColor(),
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
                        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
                        horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextField(
                            value = state.promptDraft,
                            onValueChange = { dispatch(WorkspaceAction.UpdatePromptDraft(it)) },
                            placeholder = {
                                Text(
                                    text = if (isZh) "喊「星澜同学」或输入指令（如：切到串流并关右翼 / 发现远端 Agent）" else strings.promptPlaceholder,
                                    color = colors.fg2.toComposeColor(),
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
    val colors = LocalSpatialV2Tokens.current.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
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
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.bentoGridGapMobileDp.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = state.promptDraft,
                    onValueChange = { dispatch(WorkspaceAction.UpdatePromptDraft(it)) },
                    placeholder = {
                        Text(
                            text = strings.promptPlaceholder,
                            color = colors.fg2.toComposeColor(),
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
    val colors = LocalSpatialV2Tokens.current.colors
    val accent = agentStatusAccent(agent.status, colors)
    val progress = when (agent.status) {
        AgentSessionStatus.RUNNING -> 0.78f
        AgentSessionStatus.AWAITING_APPROVAL -> 0.62f
        AgentSessionStatus.COMPLETED -> 1.0f
        AgentSessionStatus.IDLE -> 0.22f
    }

    SpatialGlassCard(
        modifier = Modifier.fillMaxWidth(),
        accentOverride = if (selected) accent else null,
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
                    color = colors.fg.toComposeColor(),
                    style = SpatialTypography.sectionTitle,
                )
                Text(
                    text = strings.agentRole(agent),
                    color = colors.fg2.toComposeColor(),
                    style = SpatialTypography.meta,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(SpatialDesignTokensV2.spacing.siblingControlsDp.dp),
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
            color = colors.fg2.toComposeColor(),
            style = SpatialTypography.body,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        SpatialProgressBar(
            progress = progress,
            accent = accent,
        )
    }
}
