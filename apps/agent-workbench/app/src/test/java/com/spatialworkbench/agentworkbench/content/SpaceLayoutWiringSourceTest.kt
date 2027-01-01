package com.spatialworkbench.agentworkbench.content

import com.spatialworkbench.agentworkbench.spatialkit.SpaceReentryUiState
import com.spatialworkbench.agentworkbench.spatialkit.locateAppFile
import com.spatialworkbench.agentworkbench.workspace.ReentryDegradeReason
import com.spatialworkbench.agentworkbench.workspace.ReentryStatus
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.WorkspaceAction
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerForm
import com.spatialworkbench.agentworkbench.workspace.WorkspaceContainerId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceLayoutWiringSourceTest {
    private fun readSource(relativePath: String): String =
        locateAppFile(relativePath).readText().replace("\r\n", "\n")

    private fun localBody(source: String, startMarker: String, endMarker: String): String {
        val start = source.indexOf(startMarker)
        assertTrue("Missing marker $startMarker", start >= 0)
        val end = source.indexOf(endMarker, start + startMarker.length)
        assertTrue("Missing end marker $endMarker after $startMarker", end > start)
        return source.substring(start, end)
    }

    @Test
    fun homePageWiresPauseStopResumeLifecycleToSnapshotAndReentry() {
        val home = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt")
        assertTrue(home.contains("Lifecycle.Event.ON_PAUSE ->"))
        assertTrue(home.contains("Lifecycle.Event.ON_STOP ->"))
        assertTrue(home.contains("Lifecycle.Event.ON_RESUME ->"))
        assertTrue(home.contains("spaceLifecycleController.onLifecycleEvent(SpaceLifecycleEvent.PAUSE)"))
        assertTrue(home.contains("spaceLifecycleController.onLifecycleEvent(SpaceLifecycleEvent.STOP)"))
        assertTrue(home.contains("spaceLifecycleController.onLifecycleEvent(SpaceLifecycleEvent.RESUME)"))
        assertTrue(home.contains("spaceLifecycleController.onPrefsRestored()"))
        assertTrue(home.contains("spaceLifecycleController.onHostConnectivityChanged()"))
        assertTrue(home.contains("SpaceLifecycleController("))
        assertTrue(home.contains("WorkspacePrefsStore.saveSpaceSnapshot(context, snapshot)"))
        assertTrue(home.contains("WorkspacePrefsStore.loadSpaceSnapshot(context)"))
        assertTrue(home.contains("SpatialWorkspaceStore.captureSpaceLeaveSnapshot("))
        assertTrue(home.contains("SpatialWorkspaceStore.reenterSpace("))
        assertTrue(home.contains("SpatialWorkspaceStore.spaceReentryActions("))
        assertTrue(home.contains("SpatialWorkspaceStore.spaceDegradedActions()"))
        assertTrue(home.contains("SpaceReentryNoticeCard("))
        assertTrue(home.contains("SpatialWorkspaceStore.spaceReentry.collectAsState()"))
        assertTrue(home.contains("LaunchedEffect(preferencesRestored)"))

        val controller = readSource(
            "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/SpaceLifecycleController.kt",
        )
        assertTrue(controller.contains("SpaceLifecycleEvent.PAUSE ->"))
        assertTrue(controller.contains("SpaceLifecycleEvent.STOP ->"))
        assertTrue(controller.contains("SpaceLifecycleEvent.RESUME ->"))
        assertTrue(controller.contains("if (!prefsRestored) return"))
        assertTrue(controller.contains("SpaceLeaveTrigger.FOCUS_LOST"))
        assertTrue(controller.contains("SpaceLeaveTrigger.BACKGROUND"))
    }

    @Test
    fun reentryFlowNeverAutoApprovesReplaysOrAutoPlays() {
        val home = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt")
        val controller = readSource(
            "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/SpaceLifecycleController.kt",
        )
        val reentryBody = localBody(
            controller,
            "fun reenterNow()",
            "\n}",
        )
        assertTrue(reentryBody.contains("loadSnapshot()"))
        assertTrue(reentryBody.contains("resolveAvailability(pending, hostOnline())"))
        assertTrue(reentryBody.contains("reenter(loaded.snapshot, availability, nowMs())"))
        assertTrue(reentryBody.contains("actionsForReentry(result.outcome)"))
        assertTrue(reentryBody.contains("degradedActions()"))
        assertFalse(reentryBody.contains("ApproveActiveAgent"))
        assertFalse(reentryBody.contains("SubmitPrompt"))
        assertFalse(reentryBody.contains("CompanionBridgeClient"))
        assertFalse(reentryBody.contains("isPlaying = true"))
        assertFalse(reentryBody.contains("Approve"))

        val captureBody = localBody(
            controller,
            "fun saveLeaveSnapshot(",
            "fun reenterNow()",
        )
        assertTrue(captureBody.contains("if (!prefsRestored) return"))
        assertTrue(captureBody.contains("captureSnapshot("))
        assertTrue(captureBody.contains("saveSnapshot(snapshot)"))
        assertFalse(captureBody.contains("Approve"))

        val homeControllerBinding = localBody(
            home,
            "val spaceLifecycleController = remember {",
            "DisposableEffect(lifecycleOwner)",
        )
        assertTrue(homeControllerBinding.contains("captureSpaceLeaveSnapshot("))
        assertTrue(homeControllerBinding.contains("saveSpaceSnapshot(context, snapshot)"))
        assertTrue(homeControllerBinding.contains("spaceReentryActions(outcome)"))
        assertFalse(homeControllerBinding.contains("Approve"))

        val coordinator = readSource(
            "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/SpaceLayoutLifecycleCoordinator.kt",
        )
        assertFalse(coordinator.contains("ApproveActiveAgent"))
        assertFalse(coordinator.contains("SubmitPrompt"))
        assertFalse(coordinator.contains("CompanionBridgeClient"))
        assertTrue(coordinator.contains("isPlaying = false"))
        assertFalse(coordinator.contains("isPlaying = true"))
    }

    @Test
    fun homePageWiresSceneSwitchPreservationWithoutChangingReducerContract() {
        val home = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt")
        assertTrue(home.contains("SpatialWorkspaceStore.switchSpaceScene("))
        assertTrue(home.contains("SpatialWorkspaceStore.spaceSceneActions(sceneState)"))
        assertTrue(home.contains("dispatchSpaceRestoreAction("))
        val cockpit = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt")
        assertTrue(cockpit.contains("SpatialWorkspaceStore.switchSpaceScene("))
        assertTrue(cockpit.contains("SpatialWorkspaceStore.spaceSceneActions(sceneState)"))
    }

    @Test
    fun cockpitPanelsRenderReentryNoticeAndPlaybackPositionWithTokens() {
        val cockpit = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt")
        assertTrue(cockpit.contains("spaceReentry: SpaceReentryUiState = SpaceReentryUiState()"))
        assertTrue(cockpit.contains("SpaceReentryNoticeCard("))
        assertTrue(cockpit.contains("spaceReentry = spaceReentry"))
        assertTrue(cockpit.contains("SpacePlaybackPositionLine(state = state, isZh = isZh)"))
        assertTrue(cockpit.contains("SpaceWorkspaceBridge.capturePlayback(state)"))
        val wiring = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/SpaceLayoutWiring.kt")
        assertTrue(wiring.contains("LocalSpatialV2Tokens.current.colors"))
        assertTrue(wiring.contains("SpatialDesignTokensV2.radii.cardMdDp.dp"))
        assertFalse(wiring.contains("Color(0x"))
    }

    @Test
    fun prefsStoreExposesVersionedSnapshotPersistenceWithoutChangingExistingKeys() {
        val prefs = readSource(
            "src/main/java/com/spatialworkbench/agentworkbench/platform/WorkspacePrefsStore.kt",
        )
        assertTrue(prefs.contains("internal fun saveSpaceSnapshot(prefs: SharedPreferences, snapshot: SpaceSnapshot)"))
        assertTrue(prefs.contains("internal fun loadSpaceSnapshot(prefs: SharedPreferences)"))
        assertTrue(prefs.contains("fun saveSpaceSnapshot(context: Context, snapshot: SpaceSnapshot)"))
        assertTrue(prefs.contains("fun loadSpaceSnapshot(context: Context)"))
        assertTrue(prefs.contains("SpaceSnapshotPrefsCodec.KEY_VERSION"))
        assertTrue(prefs.contains("SpaceSnapshotPrefsCodec.KEY_PAYLOAD"))
        assertTrue(prefs.contains("PREFS_NAME = \"spatial_workbench_prefs_v1\""))
    }

    @Test
    fun noticeTextCoversOfflineDegradedPendingAndRestoredInBothLanguages() {
        val offline = SpaceReentryUiState(
            status = ReentryStatus.OFFLINE_RETAINED,
            online = false,
            pendingDecisionHeld = true,
        )
        val offlineZh = spaceReentryNoticeText(offline, isZh = true)
        val offlineEn = spaceReentryNoticeText(offline, isZh = false)
        assertNotNull(offlineZh)
        assertNotNull(offlineEn)
        assertTrue(offlineZh!!.contains("离线"))
        assertTrue(offlineEn!!.contains("Offline"))

        val pending = SpaceReentryUiState(
            status = ReentryStatus.PENDING_DECISION_HELD,
            pendingDecisionHeld = true,
        )
        assertTrue(spaceReentryNoticeText(pending, true)!!.contains("待决定"))
        assertTrue(spaceReentryNoticeText(pending, false)!!.contains("Pending decision"))

        val degraded = SpaceReentryUiState(
            status = ReentryStatus.DEGRADED_SAFE_DEFAULT,
            online = false,
            degradedReason = ReentryDegradeReason.SNAPSHOT_INCOMPLETE,
            droppedWindowCount = 2,
        )
        assertTrue(spaceReentryNoticeText(degraded, true)!!.contains("安全默认"))
        assertTrue(spaceReentryNoticeText(degraded, false)!!.contains("safe defaults"))

        val restored = SpaceReentryUiState(
            status = ReentryStatus.RESTORED,
            droppedWindowCount = 1,
        )
        assertTrue(spaceReentryNoticeText(restored, true)!!.contains("未自动播放"))
        assertTrue(spaceReentryNoticeText(restored, false)!!.contains("auto-play off"))

        val corrupt = SpaceReentryUiState(
            snapshotLoadFailure = SpaceDecodeFailure.UNSUPPORTED_VERSION,
            online = false,
        )
        assertTrue(spaceReentryNoticeText(corrupt, true)!!.contains("版本不兼容"))
        assertTrue(spaceReentryNoticeText(corrupt, false)!!.contains("unsupported version"))
        assertNull(spaceReentryNoticeText(SpaceReentryUiState(), isZh = true))
        assertNull(spaceReentryNoticeText(SpaceReentryUiState(), isZh = false))
    }

    @Test
    fun playbackPositionFormattingClampsAndPads() {
        assertEquals("00:02 / 00:09", formatSpacePlaybackPosition(2_400L, 9_000L))
        assertEquals("00:00 / 01:05", formatSpacePlaybackPosition(-50L, 65_000L))
        assertEquals("01:05 / 01:05", formatSpacePlaybackPosition(99_000L, 65_000L))
        assertEquals("00:00 / 00:00", formatSpacePlaybackPosition(10L, -1L))
    }

    @Test
    fun dispatchSpaceRestoreActionMirrorsOnlyWindowContainerSideEffects() {
        val dispatched = mutableListOf<WorkspaceAction>()
        val opened = mutableListOf<Pair<String, String>>()
        val closed = mutableListOf<Pair<String, String>>()

        dispatchSpaceRestoreAction(
            action = WorkspaceAction.OpenAuxWindow(
                containerId = WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR,
                form = WorkspaceContainerForm.PLANAR,
            ),
            dispatch = { dispatched += it },
            openWindowContainer = { base, tag -> opened += base to tag },
            closeWindowContainer = { base, tag -> closed += base to tag },
        )
        assertEquals(1, dispatched.size)
        assertEquals(listOf(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR to WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR), opened)
        assertTrue(closed.isEmpty())

        dispatchSpaceRestoreAction(
            action = WorkspaceAction.CloseAuxWindow(WorkspaceContainerId.AUX_LOG_PLANAR),
            dispatch = { dispatched += it },
            openWindowContainer = { base, tag -> opened += base to tag },
            closeWindowContainer = { base, tag -> closed += base to tag },
        )
        assertEquals(2, dispatched.size)
        assertEquals(listOf(WorkspaceContainerId.AUX_LOG_PLANAR to WorkspaceContainerId.AUX_LOG_PLANAR), closed)

        dispatchSpaceRestoreAction(
            action = WorkspaceAction.SelectAgent("agent-x"),
            dispatch = { dispatched += it },
            openWindowContainer = { base, tag -> opened += base to tag },
            closeWindowContainer = { base, tag -> closed += base to tag },
        )
        assertEquals(3, dispatched.size)
        assertEquals(1, opened.size)
        assertEquals(1, closed.size)
    }

    @Test
    fun taggedAuxiliaryWindowRestoreKeepsBaseIdAndTag() {
        val dispatched = mutableListOf<WorkspaceAction>()
        val opened = mutableListOf<Pair<String, String>>()
        val closed = mutableListOf<Pair<String, String>>()
        val secondStream = "${WorkspaceContainerId.AUX_LOG_PLANAR}:stream-2"
        val secondDashboard = "${WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR}:dash-3"

        dispatchSpaceRestoreAction(
            action = WorkspaceAction.OpenAuxWindow(secondStream, WorkspaceContainerForm.PLANAR),
            dispatch = { dispatched += it },
            openWindowContainer = { base, tag -> opened += base to tag },
            closeWindowContainer = { base, tag -> closed += base to tag },
        )
        dispatchSpaceRestoreAction(
            action = WorkspaceAction.OpenAuxWindow(secondDashboard, WorkspaceContainerForm.PLANAR),
            dispatch = { dispatched += it },
            openWindowContainer = { base, tag -> opened += base to tag },
            closeWindowContainer = { base, tag -> closed += base to tag },
        )
        assertEquals(listOf(WorkspaceAction.OpenAuxWindow(secondStream, WorkspaceContainerForm.PLANAR), WorkspaceAction.OpenAuxWindow(secondDashboard, WorkspaceContainerForm.PLANAR)), dispatched)
        assertEquals(
            listOf(
                WorkspaceContainerId.AUX_LOG_PLANAR to "stream-2",
                WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR to "dash-3",
            ),
            opened,
        )
        assertTrue(closed.isEmpty())

        dispatchSpaceRestoreAction(
            action = WorkspaceAction.CloseAuxWindow(secondStream),
            dispatch = { dispatched += it },
            openWindowContainer = { base, tag -> opened += base to tag },
            closeWindowContainer = { base, tag -> closed += base to tag },
        )
        assertEquals(listOf(WorkspaceContainerId.AUX_LOG_PLANAR to "stream-2"), closed)
        assertEquals(2, opened.size)
    }

    @Test
    fun windowRestoreExtrasDeriveSlotIndexFromInstanceTag() {
        assertEquals(
            mapOf(STREAM_INDEX_KEY to 2),
            windowRestoreExtras(WorkspaceContainerId.AUX_LOG_PLANAR, "stream-2"),
        )
        assertEquals(
            mapOf(STREAM_INDEX_KEY to 1),
            windowRestoreExtras(WorkspaceContainerId.AUX_LOG_PLANAR, WorkspaceContainerId.AUX_LOG_PLANAR),
        )
        assertEquals(
            mapOf(STREAM_INDEX_KEY to 1),
            windowRestoreExtras(WorkspaceContainerId.AUX_LOG_PLANAR, "stream-0"),
        )
        assertEquals(
            mapOf(STREAM_INDEX_KEY to 1),
            windowRestoreExtras(WorkspaceContainerId.AUX_LOG_PLANAR, "stream-abc"),
        )
        assertEquals(
            mapOf(STREAM_INDEX_KEY to 1),
            windowRestoreExtras(WorkspaceContainerId.AUX_LOG_PLANAR, "stream-"),
        )
        assertEquals(
            mapOf(PANEL_INDEX_KEY to 3),
            windowRestoreExtras(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR, "dash-3"),
        )
        assertEquals(
            mapOf(PANEL_INDEX_KEY to 1),
            windowRestoreExtras(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR, "stream-3"),
        )
        assertTrue(windowRestoreExtras(WorkspaceContainerId.CINEMA_PLAYER_PLANAR, "stream-2").isEmpty())
        assertTrue(windowRestoreExtras(WorkspaceContainerId.DEVTOOLS_CONSOLE_PLANAR, "dash-2").isEmpty())
    }

    @Test
    fun windowRestoreCloseTagOnlyCarriesTaggedInstances() {
        assertEquals("stream-2", windowRestoreCloseTag(WorkspaceContainerId.AUX_LOG_PLANAR, "stream-2"))
        assertEquals("dash-3", windowRestoreCloseTag(WorkspaceContainerId.VISUAL_DASHBOARD_PLANAR, "dash-3"))
        assertNull(windowRestoreCloseTag(WorkspaceContainerId.AUX_LOG_PLANAR, WorkspaceContainerId.AUX_LOG_PLANAR))
        assertNull(windowRestoreCloseTag(WorkspaceContainerId.AUX_LOG_PLANAR, ""))
        assertNull(windowRestoreCloseTag(WorkspaceContainerId.AUX_LOG_PLANAR, " "))
    }

    @Test
    fun restoreWiringPassesDerivedExtrasAndTagInsteadOfFixedStreamIndex() {
        val home = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/HomePage.kt")
        val cockpit = readSource("src/main/java/com/spatialworkbench/agentworkbench/content/CockpitWingPanels.kt")
        for (source in listOf(home, cockpit)) {
            assertFalse(source.contains("putInt(\"STREAM_INDEX\", 1)"))
            assertTrue(source.contains("restoreWindowBundle(baseId, tag)"))
            assertTrue(source.contains("windowRestoreCloseTag(baseId, tag)"))
        }
    }
}
