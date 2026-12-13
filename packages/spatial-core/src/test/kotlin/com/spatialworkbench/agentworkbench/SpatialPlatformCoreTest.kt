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
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutCodec
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutConfig
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSourceType
import com.spatialworkbench.agentworkbench.spatialkit.MrAnchorCodec
import com.spatialworkbench.agentworkbench.spatialkit.MrSurfaceKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutEngine
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutProfile
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSceneLayout
import com.spatialworkbench.agentworkbench.spatialkit.SpatialVec3
import com.spatialworkbench.agentworkbench.workspace.AgentSession
import com.spatialworkbench.agentworkbench.workspace.AgentSessionStatus
import com.spatialworkbench.agentworkbench.workspace.CinemaAspectRatio
import com.spatialworkbench.agentworkbench.workspace.CompanionConnectionState
import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode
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
    fun cinemaPresetActivatesTheaterDimmingAndAudioDuckingWhenAttentionNeeded() {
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
    fun environmentPackRegistryImportsValidPacksRejectsTraversalAndCycles() {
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
    fun customSurroundLayoutEngineComputesNonOverlappingWingsAndRoundTripsCodec() {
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
}
