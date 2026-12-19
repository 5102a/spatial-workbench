package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.input.InputSourceModality
import com.spatialworkbench.agentworkbench.input.InputTargetEndpoint
import com.spatialworkbench.agentworkbench.input.KeyModifier
import com.spatialworkbench.agentworkbench.input.NormalizedPoint
import com.spatialworkbench.agentworkbench.input.PointerAction
import com.spatialworkbench.agentworkbench.input.PointerButton
import com.spatialworkbench.agentworkbench.input.RemoteInputEvent
import com.spatialworkbench.agentworkbench.input.RemoteInputProtocol
import com.spatialworkbench.agentworkbench.spatialkit.AppRuntimeSummary
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutCodec
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutConfig
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.MrAnchorCodec
import com.spatialworkbench.agentworkbench.spatialkit.MrSurfaceKind
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutEngine
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVec3
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotSide
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.streaming.AetherTargetValidator
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectPolicy
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CompanionConnectionState
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
import com.spatialworkbench.agentworkbench.workspace.StreamControlMode
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import com.spatialworkbench.agentworkbench.workspace.WorkspacePreset
import com.spatialworkbench.agentworkbench.workspace.WorkspaceReducer
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialPlatformCoreTest {

    @Test
    fun cinemaDimsAndDucksAudioWhenAttentionIsNeeded() {
        val initial = WorkspaceState.initial()
        val withPreset = WorkspaceReducer.reduce(
            initial,
            WorkspaceAction.ApplyPreset(WorkspacePreset.CINEMA_AND_WATCH),
        )
        assertEquals(StageImmersionMode.FULL, withPreset.activeStageMode)
        assertTrue(WorkspaceContainerId.CINEMA_PLAYER_PLANAR in withPreset.openWindowIds)
        assertTrue(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR in withPreset.openWindowIds)

        val summary = AppRuntimeSummary.from(withPreset)
        assertEquals(SpatialBackdropTheme.CINEMA_DARK, summary.theme)

        val ducked = withPreset.cinemaState.effectiveVolume(attentionNeeded = true)
        val normal = withPreset.cinemaState.effectiveVolume(attentionNeeded = false)
        assertTrue(ducked < normal)

        val widescreen = WorkspaceReducer.reduce(
            withPreset,
            WorkspaceAction.UpdateCinemaState { it.copy(aspectRatio = CinemaAspectRatio.CINEMASCOPE_21_9) },
        )
        assertEquals(CinemaAspectRatio.CINEMASCOPE_21_9, widescreen.cinemaState.aspectRatio)
    }

    @Test
    fun inputProtocolJsonAndFocusRouterTrackMultiEndpointLatency() {
        val ptr = RemoteInputEvent.Pointer(
            point = NormalizedPoint(0.25f, 0.75f),
            action = PointerAction.CLICK,
            button = PointerButton.PRIMARY,
            modality = InputSourceModality.GESTURE_PINCH,
        )
        val json = RemoteInputProtocol.toJson(ptr, InputTargetEndpoint.REMOTE_PC)
        assertTrue(json.contains("\"type\":\"pointer\""))
        assertTrue(json.contains("\"endpoint\":\"REMOTE_PC\""))
        assertTrue(json.contains("\"x\":0.2500"))

        val keyJson = RemoteInputProtocol.toJson(
            RemoteInputEvent.KeyPress("C", setOf(KeyModifier.CTRL)),
            InputTargetEndpoint.AGENT_TERMINAL,
        )
        assertTrue(keyJson.contains("\"modifiers\":[\"CTRL\"]"))

        val connected = WorkspaceReducer.reduce(
            WorkspaceState.initial(),
            WorkspaceAction.UpdateCompanionState(
                CompanionConnectionState(connected = true, hostSummary = "Win11 Host", lastRttMs = 14L),
            ),
        )
        assertEquals(InputTargetEndpoint.REMOTE_PC, connected.focusRouter.activeEndpoint)

        val routed = WorkspaceReducer.reduce(
            connected,
            WorkspaceAction.RecordInputRoute(
                event = ptr,
                endpoint = InputTargetEndpoint.REMOTE_PC,
                rttMs = 12L,
                injected = true,
            ),
        )
        assertEquals(1, routed.focusRouter.totalDispatched)
        assertEquals(12L, routed.focusRouter.lastRttMs)
        assertEquals(1, routed.devTools.injectedEvents)
    }

    @Test
    fun liveAgentBusSyncReplacesSessionsAndAppendsLog() {
        val synced = WorkspaceReducer.reduce(
            WorkspaceState.initial(),
            WorkspaceAction.SyncLiveAgents(
                agents = listOf(
                    AgentSession("host-builder", "Host Builder", "CI Runner", AgentSessionStatus.RUNNING, "Building APK"),
                ),
                logAppend = "[AgentBus] Host Builder reported OK",
            ),
        )
        assertTrue(synced.companionState.liveAgentBusSynced)
        assertEquals("host-builder", synced.activeAgentId)
        assertTrue(synced.conversationLog.last().contains("Host Builder"))
    }

    @Test
    fun mrAnchorCodecRoundTripsAndIgnoresCorruptLinesSafely() {
        val sample = listOf(
            SpatialAnchorBinding("cinema_screen", "wall_main", MrSurfaceKind.WALL_VERTICAL, SpatialVec3(0f, 1.6f, -2.4f)),
            SpatialAnchorBinding(SpatialSceneLayout.PROP_THEME_TOTEM, "desk_1", MrSurfaceKind.DESK_HORIZONTAL, SpatialVec3(-0.8f, 0.9f, -1.1f)),
        )
        val encoded = MrAnchorCodec.encode(sample)
        val decoded = MrAnchorCodec.decode(encoded + "\ncorrupt_line\nbad|anchor|UNKNOWN|1,2,3\n")
        assertEquals(2, decoded.size)
        assertEquals("wall_main", decoded[0].anchorId)
        assertEquals(MrSurfaceKind.DESK_HORIZONTAL, decoded[1].surfaceKind)

        // Verify recovery after invalid input
        assertTrue(MrAnchorCodec.decode("invalid").isEmpty())
        assertFalse(MrAnchorCodec.decode(encoded).isEmpty())
    }

    @Test
    fun environmentPacksImportRejectTraversalAndCycle() {
        val state = WorkspaceState.initial()
        assertEquals(EnvironmentPackRegistry.ID_AURORA_ALPINE, state.activeEnvironmentPackId)

        val cycled = WorkspaceReducer.reduce(state, WorkspaceAction.CycleEnvironmentPack)
        assertEquals(EnvironmentPackRegistry.ID_CYBER_METROPOLIS, cycled.activeEnvironmentPackId)

        val imported = WorkspaceReducer.reduce(
            cycled,
            WorkspaceAction.ImportCustomEnvironmentPack("Mars Base", "/sdcard/Download/mars_360.jpg"),
        )
        assertEquals(EnvironmentPackSourceType.FILE_PANORAMA, imported.activeEnvironmentPack.sourceType)
        assertTrue(imported.activeEnvironmentPack.isCustom)

        val encoded = EnvironmentPackRegistry.encodeCustomPacks(imported.environmentPacks)
        val decoded = EnvironmentPackRegistry.decodeCustomPacks(encoded)
        assertEquals(1, decoded.size)
        assertEquals("/sdcard/Download/mars_360.jpg", decoded.first().panoramaPath)

        // Invalid path traversal or unsupported extension is rejected without corrupting state
        val rejected = WorkspaceReducer.reduce(
            imported,
            WorkspaceAction.ImportCustomEnvironmentPack("Bad", "../secret.txt"),
        )
        assertEquals(imported.activeEnvironmentPackId, rejected.activeEnvironmentPackId)
        assertEquals("Invalid custom environment path", rejected.lastEvent)
    }

    @Test
    fun surroundWingsDoNotOverlapAndLayoutRoundTrips() {
        val wide = CustomLayoutConfig(
            profile = SpatialLayoutProfile.CINEMA_FOCUS,
            spreadDeltaMeters = 0.25f,
            distanceDeltaMeters = 0.10f,
            elevationDeltaMeters = 0.05f,
            surroundWingsVisible = true,
        )
        val poses = SpatialLayoutEngine.computePlacements(wide)
        assertTrue(poses.leftWing.position.x < -1.5f)
        assertTrue(poses.rightWing.position.x > 1.5f)
        assertTrue(poses.leftWing.yawDegrees > 0f)
        assertTrue(poses.rightWing.yawDegrees < 0f)
        assertTrue(poses.topBanner.position.y > poses.leftWing.position.y)

        val encoded = CustomLayoutCodec.encode(wide)
        val decoded = CustomLayoutCodec.decode(encoded)
        assertEquals(wide.clamped(), decoded)
        assertEquals(null, CustomLayoutCodec.decode("corrupt"))
    }

    @Test
    fun sceneDirectionSwitchingDecouplesPresentationFromActiveBusinessSessions() {
        val connected = WorkspaceReducer.reduce(
            WorkspaceState.initial(),
            WorkspaceAction.UpdateCompanionState(
                CompanionConnectionState(connected = true, hostSummary = "Win11 Host", framesReceived = 42),
            ),
        )
        val withPrompt = WorkspaceReducer.reduce(
            WorkspaceReducer.reduce(connected, WorkspaceAction.UpdatePromptDraft("deploy")),
            WorkspaceAction.SubmitPrompt(),
        )

        val schemeB = WorkspaceReducer.reduce(
            withPrompt,
            WorkspaceAction.ApplySceneDirection(SceneDirectionPreset.SCHEME_B_MIDNIGHT_CINEMA),
        )
        assertEquals(SceneDirectionPreset.SCHEME_B_MIDNIGHT_CINEMA, schemeB.activeDirection)
        assertEquals(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA, schemeB.activeEnvironmentPackId)
        assertEquals(StageImmersionMode.FULL, schemeB.activeStageMode)
        assertEquals(SpatialLayoutProfile.CINEMA_FOCUS, schemeB.customLayout.profile)
        assertEquals(SpatialUiThemeId.MIDNIGHT_COCKPIT, schemeB.effectiveUiTheme)
        assertEquals(WingSlotModule.PC_STREAM_PREVIEW, schemeB.leftWingModule)
        assertEquals(WingSlotModule.TELEMETRY_SUMMARY, schemeB.rightWingModule)
        // Business session state remains intact across scene/layout/skin switches
        assertTrue(schemeB.companionState.connected)
        assertEquals(42, schemeB.companionState.framesReceived)
        assertTrue(schemeB.conversationLog.last().contains("deploy"))

        val schemeC = WorkspaceReducer.reduce(
            schemeB,
            WorkspaceAction.ApplySceneDirection(SceneDirectionPreset.SCHEME_C_WARM_ATELIER),
        )
        assertEquals(SpatialUiThemeId.WARM_ATELIER, schemeC.effectiveUiTheme)
        assertEquals("props/atelier_desk.usdz", schemeC.activeEnvironmentPack.foregroundPropAsset)

        val schemeD = WorkspaceReducer.reduce(
            schemeC,
            WorkspaceAction.ApplySceneDirection(SceneDirectionPreset.SCHEME_D_MR_HYBRID),
        )
        assertEquals(StageImmersionMode.MIXED, schemeD.activeStageMode)
        assertEquals(SpatialUiThemeId.MR_ADAPTIVE, schemeD.effectiveUiTheme)
        assertEquals("props/mr_desk_badge.usdz", schemeD.activeEnvironmentPack.foregroundPropAsset)
    }

    @Test
    fun uiThemeOverrideAndWingSlotRebindingWorkIndependentlyOfEnvironmentPack() {
        val initial = WorkspaceState.initial()
        val lockedWarm = WorkspaceReducer.reduce(
            initial,
            WorkspaceAction.SetUiThemeOverride(SpatialUiThemeId.WARM_ATELIER),
        )
        assertEquals(SpatialUiThemeId.WARM_ATELIER, lockedWarm.effectiveUiTheme)

        val cycledSkin = WorkspaceReducer.reduce(lockedWarm, WorkspaceAction.CycleUiTheme)
        assertEquals(SpatialUiThemeId.MR_ADAPTIVE, cycledSkin.effectiveUiTheme)

        val autoFollow = WorkspaceReducer.reduce(cycledSkin, WorkspaceAction.SetUiThemeOverride(null))
        assertEquals(SpatialUiThemeId.ALPINE_GLASS, autoFollow.effectiveUiTheme)

        val boundLeft = WorkspaceReducer.reduce(
            autoFollow,
            WorkspaceAction.BindWingSlot(WingSlotSide.LEFT, WingSlotModule.CINEMA_NOW_PLAYING),
        )
        assertEquals(WingSlotModule.CINEMA_NOW_PLAYING, boundLeft.leftWingModule)

        val cycledRight = WorkspaceReducer.reduce(boundLeft, WorkspaceAction.CycleWingSlot(WingSlotSide.RIGHT))
        assertEquals(WingSlotModule.PC_STREAM_PREVIEW, cycledRight.rightWingModule)

        // Verify all 4 design token sets adhere to PICO OS 6 32dp corner radius and 56dp multi-window gap
        SpatialUiThemeId.entries.forEach { themeId ->
            val tokens = SpatialDesignSystemRegistry.tokensFor(themeId)
            assertEquals(32, tokens.windowCornerRadiusDp)
            assertEquals(56, tokens.multiWindowGapDp)
            assertTrue(tokens.panelFill.a in 0.70f..0.95f)
        }
    }

    @Test
    fun aetherTargetValidatorParsesShorthandAndRejectsInvalidInputs() {
        val shorthand = AetherTargetValidator.normalize("abc123endpoint@10.0.2.2:55123", qualityPreset = "SHARP", targetFps = 90)
        assertTrue(shorthand != null)
        assertEquals("abc123endpoint", shorthand!!.hostId)
        assertEquals("10.0.2.2:55123", shorthand.directAddr)
        assertEquals("sharp", shorthand.qualityPreset)
        assertEquals(60, shorthand.targetFps)

        val clamped = AetherTargetValidator.normalize("host_id_1", "192.168.1.5:4000", qualityPreset = "unknown", targetFps = 999)
        assertEquals("smooth", clamped!!.qualityPreset)
        assertEquals(60, clamped.targetFps)

        assertTrue(AetherTargetValidator.isPairOrConnectUri("aether://pair?id=abc"))
        assertFalse(AetherTargetValidator.isPairOrConnectUri("http://example.com"))
        assertEquals(null, AetherTargetValidator.normalize("   "))
        assertEquals(null, AetherTargetValidator.normalize("bad host id", "10.0.2.2:1234"))
    }

    @Test
    fun aetherReconnectPolicyUsesBoundedExponentialBackoff() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L), AetherReconnectPolicy.RETRY_DELAYS_MS)
        assertEquals(3, AetherReconnectPolicy.MAX_ATTEMPTS)
        assertEquals(1_000L, AetherReconnectPolicy.delayForAttempt(0))
        assertEquals(4_000L, AetherReconnectPolicy.delayForAttempt(2))
        assertEquals(null, AetherReconnectPolicy.delayForAttempt(-1))
        assertEquals(null, AetherReconnectPolicy.delayForAttempt(3))
        assertEquals(0, AetherReconnectPolicy.attemptAfterResult(2, connected = true))
        assertEquals(1, AetherReconnectPolicy.attemptAfterResult(0, connected = false))
        assertEquals(3, AetherReconnectPolicy.attemptAfterResult(2, connected = false))
        assertTrue(AetherReconnectPolicy.canRetry(2))
        assertTrue(!AetherReconnectPolicy.canRetry(3))
        assertTrue(AetherReconnectPolicy.shouldRetry(0))
        assertTrue(AetherReconnectPolicy.shouldRetry(2))
        assertFalse(AetherReconnectPolicy.shouldRetry(3))
        assertFalse(AetherReconnectPolicy.shouldRetry(0, manualDisconnect = true))
        assertEquals(1, AetherReconnectPolicy.nextAttempt(0))
        assertEquals(3, AetherReconnectPolicy.nextAttempt(2))
        assertEquals(null, AetherReconnectPolicy.nextAttempt(3))
        assertEquals(1_000L, AetherReconnectPolicy.delayMsForAttempt(0))
        assertEquals(2_000L, AetherReconnectPolicy.delayMsForAttempt(1))
        assertEquals(4_000L, AetherReconnectPolicy.delayMsForAttempt(2))
        assertEquals(4_000L, AetherReconnectPolicy.delayMsForAttempt(99))

        val retrying = AetherReconnectPolicy.retryingState(2, "transport closed")
        assertTrue(retrying.isRetrying)
        assertEquals(2, retrying.attempt)
        assertEquals(2_000L, retrying.nextRetryInMs)
        assertFalse(retrying.hasExhaustedRetries)

        val exhausted = AetherReconnectPolicy.exhaustedState("codec unavailable")
        assertFalse(exhausted.isRetrying)
        assertEquals(3, exhausted.attempt)
        assertTrue(exhausted.hasExhaustedRetries)
        assertFalse(AetherReconnectPolicy.idleState().hasExhaustedRetries)
    }

    @Test
    fun aetherQualityAliasesNormalizeToSupportedSdkPresets() {
        assertEquals("sharp", AetherTargetValidator.normalizeQualityPreset("coding_sharp"))
        assertEquals("bandwidth_saver", AetherTargetValidator.normalizeQualityPreset("bandwidth_saver"))
        assertEquals("smooth", AetherTargetValidator.normalizeQualityPreset(" Medium "))
        assertEquals("smooth", AetherTargetValidator.normalizeQualityPreset("balanced"))
        assertEquals("bandwidth_saver", AetherTargetValidator.normalizeQualityPreset("saver"))
        assertEquals("bandwidth_saver", AetherTargetValidator.normalizeQualityPreset("low_bandwidth"))
        assertEquals("bandwidth_saver", AetherTargetValidator.normalizeQualityPreset("low"))
        assertEquals("smooth", AetherTargetValidator.normalizeQualityPreset("auto"))
        assertEquals("sharp", AetherTargetValidator.normalizeQualityPreset("clear"))
        assertEquals("sharp", AetherTargetValidator.normalizeQualityPreset("HIGH"))
        assertEquals("smooth", AetherTargetValidator.normalizeQualityPreset("not-a-preset"))
        assertEquals(listOf("smooth", "sharp", "bandwidth_saver"), AetherTargetValidator.QUALITY_PRESETS)

        val legacy = AetherTargetValidator.normalize(
            "host_id_1",
            "192.168.1.5:4000",
            qualityPreset = "coding_sharp",
        )
        assertEquals("sharp", legacy!!.qualityPreset)
    }

    @Test
    fun threeAxisSceneThemeAndLayoutConfigurationsOperateIndependently() {
        val initial = WorkspaceState.initial()
        // 1. Choose UI Theme explicitly
        val themed = WorkspaceReducer.reduce(
            initial,
            WorkspaceAction.SetUiThemeOverride(SpatialUiThemeId.WARM_ATELIER),
        )
        // 2. Switch outer 360°/MR Scene ONLY -> must keep WARM_ATELIER theme and layout intact!
        val switchedToMr = WorkspaceReducer.reduce(
            themed,
            WorkspaceAction.SwitchSceneOnly(EnvironmentPackRegistry.ID_MR_PASSTHROUGH),
        )
        assertEquals(EnvironmentPackRegistry.ID_MR_PASSTHROUGH, switchedToMr.activeEnvironmentPackId)
        assertEquals(StageImmersionMode.MIXED, switchedToMr.activeStageMode)
        assertEquals(SpatialUiThemeId.WARM_ATELIER, switchedToMr.effectiveUiTheme)
        assertEquals(SpatialLayoutProfile.CURVED_SURROUND, switchedToMr.customLayout.profile)

        val switchedToCinemaSky = WorkspaceReducer.reduce(
            switchedToMr,
            WorkspaceAction.SwitchSceneOnly(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA),
        )
        assertEquals(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA, switchedToCinemaSky.activeEnvironmentPackId)
        assertEquals(StageImmersionMode.FULL, switchedToCinemaSky.activeStageMode)
        assertEquals(SpatialUiThemeId.WARM_ATELIER, switchedToCinemaSky.effectiveUiTheme)

        // 3. Switch Layout Topology ONLY -> updates open windows & wing visibility without changing Scene or Theme!
        val streamLayout = WorkspaceReducer.reduce(
            switchedToCinemaSky,
            WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.STREAM_WORKSTATION),
        )
        assertEquals(WorkspaceWindowTopology.STREAM_WORKSTATION, streamLayout.activeWindowTopology)
        assertTrue(WorkspaceContainerId.AUX_LOG_PLANAR in streamLayout.openWindowIds)
        assertTrue(streamLayout.customLayout.surroundWingsVisible)
        assertEquals(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA, streamLayout.activeEnvironmentPackId)
        assertEquals(SpatialUiThemeId.WARM_ATELIER, streamLayout.effectiveUiTheme)

        val focusSingle = WorkspaceReducer.reduce(
            streamLayout,
            WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.FOCUS_SINGLE),
        )
        assertFalse(focusSingle.customLayout.surroundWingsVisible)
        assertEquals(setOf(WorkspaceContainerId.MAIN_PLANAR), focusSingle.openWindowIds)
        assertEquals(EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA, focusSingle.activeEnvironmentPackId)
        assertEquals(SpatialUiThemeId.WARM_ATELIER, focusSingle.effectiveUiTheme)
    }

    @Test
    fun sixteenKScenesSixComponentThemesAndZeroOverlapCockpitLayoutsWorkCleanly() {
        // 1. Verify all 8 built-in environments (7x 16K VR + MR Passthrough)
        assertEquals(8, EnvironmentPackRegistry.builtInPacks.size)
        assertTrue(EnvironmentPackRegistry.builtInPacks.any { it.id == EnvironmentPackRegistry.ID_AUTUMN_FOREST })
        assertTrue(EnvironmentPackRegistry.builtInPacks.any { it.id == EnvironmentPackRegistry.ID_CLOUD_SUMMIT })
        assertTrue(EnvironmentPackRegistry.builtInPacks.any { it.id == EnvironmentPackRegistry.ID_GOLDEN_COAST })

        // 2. Verify 6 structurally distinct Spatial Component Themes
        assertEquals(6, SpatialUiThemeId.entries.size)
        val hud = SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.CYBER_HUD)
        val paper = SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ZEN_PAPER)
        assertTrue(hud.cardCornerRadiusDp < 12)
        assertTrue(hud.buttonCornerRadiusDp < 12)
        assertTrue(hud.useAccentTopBar)
        assertFalse(paper.isDarkSurface)

        // 3. Verify distinct zero-overlap 125° cockpit layouts
        val pcDeck = WorkspaceReducer.reduce(
            WorkspaceState.initial(),
            WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.STREAM_WORKSTATION),
        )
        assertEquals(CenterDeckModule.PC_STREAM_FULL, pcDeck.centerDeckModule)
        assertTrue(pcDeck.effectiveWingCurveDegrees >= 22f)

        val fullCockpit = WorkspaceReducer.reduce(
            pcDeck,
            WorkspaceAction.ApplyLayoutTopology(WorkspaceWindowTopology.MULTI_WINDOW_PRO),
        )
        assertEquals(CenterDeckModule.HYBRID_SPLIT, fullCockpit.centerDeckModule)
        assertTrue(fullCockpit.expandedTopDeck)

        val customCurve = WorkspaceReducer.reduce(
            fullCockpit,
            WorkspaceAction.SetWingCurveDegrees(34f),
        )
        assertEquals(34f, customCurve.effectiveWingCurveDegrees)
    }

    @Test
    fun leftAndRightWingsCloseAndReopenIndependently() {
        val initial = WorkspaceState.initial()
        assertTrue(initial.leftWingVisible)
        assertTrue(initial.rightWingVisible)

        val closedLeft = WorkspaceReducer.reduce(
            initial,
            WorkspaceAction.SetWingVisible(WingSlotSide.LEFT, visible = false),
        )
        assertFalse(closedLeft.leftWingVisible)
        assertTrue(closedLeft.rightWingVisible)
        assertTrue(closedLeft.customLayout.surroundWingsVisible)

        val closedBoth = WorkspaceReducer.reduce(
            closedLeft,
            WorkspaceAction.ToggleWingVisible(WingSlotSide.RIGHT),
        )
        assertFalse(closedBoth.leftWingVisible)
        assertFalse(closedBoth.rightWingVisible)
        assertFalse(closedBoth.customLayout.surroundWingsVisible)

        val reopenedLeft = WorkspaceReducer.reduce(
            closedBoth,
            WorkspaceAction.ToggleWingVisible(WingSlotSide.LEFT),
        )
        assertTrue(reopenedLeft.leftWingVisible)
        assertFalse(reopenedLeft.rightWingVisible)
        assertTrue(reopenedLeft.customLayout.surroundWingsVisible)

        // Verify adjustable wing width, stream mouse mode, and hybrid overlay toggle
        val wideWing = WorkspaceReducer.reduce(reopenedLeft, WorkspaceAction.SetWingWidthDp(440))
        assertEquals(440, wideWing.effectiveWingWidthDp)
        val clampedWing = WorkspaceReducer.reduce(wideWing, WorkspaceAction.SetWingWidthDp(999))
        assertEquals(520, clampedWing.effectiveWingWidthDp)
        assertTrue(clampedWing.streamMouseModeEnabled)
        assertTrue(clampedWing.eyeGazeCursorEnabled)
        assertEquals(StreamControlMode.EYE_GAZE_PINCH, clampedWing.streamControlMode)
        assertTrue(clampedWing.longPinchRightClickEnabled)
        val laserMode = WorkspaceReducer.reduce(
            clampedWing,
            WorkspaceAction.SetStreamControlMode(StreamControlMode.HAND_LASER_PRECISION),
        )
        assertEquals(StreamControlMode.HAND_LASER_PRECISION, laserMode.streamControlMode)
        val longRightOff = WorkspaceReducer.reduce(laserMode, WorkspaceAction.ToggleLongPinchRightClick)
        assertFalse(longRightOff.longPinchRightClickEnabled)
        val eyeOff = WorkspaceReducer.reduce(longRightOff, WorkspaceAction.ToggleEyeGazeCursor)
        assertFalse(eyeOff.eyeGazeCursorEnabled)
        val mouseOff = WorkspaceReducer.reduce(eyeOff, WorkspaceAction.ToggleStreamMouseMode)
        assertFalse(mouseOff.streamMouseModeEnabled)
        val overlayOn = WorkspaceReducer.reduce(mouseOff, WorkspaceAction.ToggleHybridOverlayMode)
        assertTrue(overlayOn.hybridOverlayMode)

        // Verify lower clamps, null resets, center deck switching, top deck toggle, and mode toggle
        val minWing = WorkspaceReducer.reduce(overlayOn, WorkspaceAction.SetWingWidthDp(100))
        assertEquals(280, minWing.effectiveWingWidthDp)
        val resetWing = WorkspaceReducer.reduce(minWing, WorkspaceAction.SetWingWidthDp(null))
        assertEquals(360, resetWing.effectiveWingWidthDp)

        val minCurve = WorkspaceReducer.reduce(resetWing, WorkspaceAction.SetWingCurveDegrees(2f))
        assertEquals(10f, minCurve.effectiveWingCurveDegrees)
        val maxCurve = WorkspaceReducer.reduce(minCurve, WorkspaceAction.SetWingCurveDegrees(90f))
        assertEquals(38f, maxCurve.effectiveWingCurveDegrees)
        val resetCurve = WorkspaceReducer.reduce(maxCurve, WorkspaceAction.SetWingCurveDegrees(null))
        assertEquals(resetCurve.customLayout.profile.wingYawDegrees, resetCurve.effectiveWingCurveDegrees)

        val switchedDeck = WorkspaceReducer.reduce(resetCurve, WorkspaceAction.SetCenterDeckModule(CenterDeckModule.CINEMA_THEATER))
        assertEquals(CenterDeckModule.CINEMA_THEATER, switchedDeck.centerDeckModule)
        assertEquals(WorkspaceWindowTopology.CUSTOM_COCKPIT, switchedDeck.activeWindowTopology)

        val toggledTop = WorkspaceReducer.reduce(switchedDeck, WorkspaceAction.ToggleExpandedTopDeck)
        assertTrue(toggledTop.expandedTopDeck)
        assertEquals(WorkspaceWindowTopology.CUSTOM_COCKPIT, toggledTop.activeWindowTopology)

        assertEquals(StreamControlMode.HAND_LASER_PRECISION, StreamControlMode.EYE_GAZE_PINCH.toggle())
        assertEquals(StreamControlMode.EYE_GAZE_PINCH, StreamControlMode.HAND_LASER_PRECISION.toggle())
    }
}
