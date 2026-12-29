package com.spatialworkbench.agentworkbench.platform

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.spatialworkbench.agentworkbench.i18n.AppLanguage
import com.spatialworkbench.agentworkbench.media.SavedPlaybackCodec
import com.spatialworkbench.agentworkbench.media.SavedPlaybackState
import com.spatialworkbench.agentworkbench.spatialkit.CenterDeckModule
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutCodec
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutConfig
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.MrAnchorCodec
import com.spatialworkbench.agentworkbench.spatialkit.SceneDirectionPreset
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.WingSlotModule
import com.spatialworkbench.agentworkbench.spatialkit.WorkspaceWindowTopology
import com.spatialworkbench.agentworkbench.workspace.SpaceDecodeFailure
import com.spatialworkbench.agentworkbench.workspace.SpaceSnapshot
import com.spatialworkbench.agentworkbench.workspace.StreamControlMode
import com.spatialworkbench.agentworkbench.workspace.WorkspacePreset
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState
import java.io.File
import org.json.JSONObject

/**
 * Lightweight SharedPreferences persistence for user language, 360° environment pack,
 * custom environment packs, custom surround layout, presets, companion endpoint, and MR anchors.
 */
object WorkspacePrefsStore {
    private const val PREFS_NAME = "spatial_workbench_prefs_v1"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_THEME = "theme"
    private const val KEY_ENV_PACK_ID = "env_pack_id"
    private const val KEY_CUSTOM_ENV_PACKS = "custom_env_packs"
    private const val KEY_CUSTOM_LAYOUT = "custom_layout"
    private const val KEY_PRESET = "preset"
    private const val KEY_COMPANION_URL = "companion_url"
    private const val KEY_THEATER_DIMMING = "theater_dimming"
    private const val KEY_AUDIO_DUCKING = "audio_ducking"
    private const val KEY_MR_ANCHORS = "mr_anchors"
    private const val KEY_UI_THEME_OVERRIDE = "ui_theme_override"
    private const val KEY_LEFT_WING_MODULE = "left_wing_module"
    private const val KEY_RIGHT_WING_MODULE = "right_wing_module"
    private const val KEY_LEFT_WING_VISIBLE = "left_wing_visible"
    private const val KEY_RIGHT_WING_VISIBLE = "right_wing_visible"
    private const val KEY_ACTIVE_DIRECTION = "active_direction"
    private const val KEY_WINDOW_TOPOLOGY = "window_topology"
    private const val KEY_CENTER_DECK_MODULE = "center_deck_module"
    private const val KEY_EXPANDED_TOP_DECK = "expanded_top_deck"
    private const val KEY_WING_CURVE_DEG = "wing_curve_deg"
    private const val KEY_WING_WIDTH_DP = "wing_width_dp"
    private const val KEY_STREAM_MOUSE_MODE = "stream_mouse_mode"
    private const val KEY_EYE_GAZE_CURSOR = "eye_gaze_cursor"
    private const val KEY_STREAM_CONTROL_MODE = "stream_control_mode"
    private const val KEY_LONG_PINCH_RIGHT_CLICK = "long_pinch_right_click"
    private const val KEY_HYBRID_OVERLAY_MODE = "hybrid_overlay_mode"
    private const val KEY_AETHER_HOST_ID = "aether_host_id"
    private const val KEY_AETHER_HOST_NAME = "aether_host_name"
    private const val KEY_AETHER_DIRECT_ADDR = "aether_direct_addr"
    private const val KEY_AETHER_RELAY_URL = "aether_relay_url"
    private const val KEY_AETHER_AUTO_CONNECT = "aether_auto_connect"
    private const val KEY_AETHER_AUTOPAIR_MTIME = "aether_autopair_mtime"
    private const val KEY_CINEMA_MEDIA_SNAPSHOT = "cinema_media_snapshot_v1"
    private const val AUTOPAIR_FILENAME = "aether_autopair.json"

    data class RestoredAetherTarget(
        val hostId: String = "",
        val hostName: String = "",
        val directAddr: String = "",
        val relayUrl: String = "",
        val autoConnect: Boolean = true,
    )

    data class RestoredPrefs(
        val language: AppLanguage,
        val theme: SpatialBackdropTheme,
        val environmentPackId: String,
        val customEnvironmentPacks: List<EnvironmentPackSpec>,
        val customLayout: CustomLayoutConfig,
        val preset: WorkspacePreset?,
        val companionUrl: String,
        val theaterDimming: Boolean,
        val audioDucking: Boolean,
        val mrAnchors: List<SpatialAnchorBinding>,
        val uiThemeOverride: SpatialUiThemeId?,
        val leftWingModule: WingSlotModule,
        val rightWingModule: WingSlotModule,
        val leftWingVisible: Boolean,
        val rightWingVisible: Boolean,
        val activeDirection: SceneDirectionPreset?,
        val windowTopology: WorkspaceWindowTopology,
        val centerDeckModule: CenterDeckModule,
        val expandedTopDeck: Boolean,
        val wingCurveDegreesOverride: Float?,
        val wingWidthDpOverride: Int?,
        val streamMouseModeEnabled: Boolean,
        val eyeGazeCursorEnabled: Boolean,
        val streamControlMode: StreamControlMode,
        val longPinchRightClickEnabled: Boolean,
        val hybridOverlayMode: Boolean,
        val savedPlayback: SavedPlaybackState? = null,
    )

    fun load(context: Context): RestoredPrefs {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lang = prefs.getString(KEY_LANGUAGE, null)
            ?.let { name -> AppLanguage.entries.firstOrNull { it.name == name } }
            ?: AppLanguage.SYSTEM
        val theme = prefs.getString(KEY_THEME, null)
            ?.let { name -> SpatialBackdropTheme.entries.firstOrNull { it.name == name } }
            ?: SpatialBackdropTheme.STUDIO_TWILIGHT
        val envPackId = prefs.getString(KEY_ENV_PACK_ID, null)
            ?.takeIf { it.isNotBlank() }
            ?: EnvironmentPackRegistry.ID_AURORA_ALPINE
        val customPacks = EnvironmentPackRegistry.decodeCustomPacks(
            prefs.getString(KEY_CUSTOM_ENV_PACKS, "").orEmpty(),
        )
        val customLayout = CustomLayoutCodec.decode(
            prefs.getString(KEY_CUSTOM_LAYOUT, "").orEmpty(),
        ) ?: CustomLayoutConfig()
        val preset = prefs.getString(KEY_PRESET, null)
            ?.let { name -> WorkspacePreset.entries.firstOrNull { it.name == name } }
        val companionUrl = prefs.getString(KEY_COMPANION_URL, null)
            ?.takeIf { it.isNotBlank() }
            ?: "http://10.0.2.2:8765"
        val anchorsRaw = prefs.getString(KEY_MR_ANCHORS, "").orEmpty()
        val decodedAnchors = MrAnchorCodec.decode(anchorsRaw).ifEmpty { MrAnchorCodec.defaultRoomBindings() }
        val uiThemeOverride = prefs.getString(KEY_UI_THEME_OVERRIDE, null)
            ?.let { name -> SpatialUiThemeId.entries.firstOrNull { it.name == name } }
        val leftWing = prefs.getString(KEY_LEFT_WING_MODULE, null)
            ?.let { name -> WingSlotModule.entries.firstOrNull { it.name == name } }
            ?: WingSlotModule.AGENT_QUEUE
        val rightWing = prefs.getString(KEY_RIGHT_WING_MODULE, null)
            ?.let { name -> WingSlotModule.entries.firstOrNull { it.name == name } }
            ?: WingSlotModule.ENVIRONMENT_CONTROLS
        val activeDirection = prefs.getString(KEY_ACTIVE_DIRECTION, null)
            ?.let { name -> SceneDirectionPreset.entries.firstOrNull { it.name == name } }
        val windowTopology = prefs.getString(KEY_WINDOW_TOPOLOGY, null)
            ?.let { name -> WorkspaceWindowTopology.entries.firstOrNull { it.name == name } }
            ?: WorkspaceWindowTopology.SOLO_COCKPIT
        val centerDeck = prefs.getString(KEY_CENTER_DECK_MODULE, null)
            ?.let { name -> CenterDeckModule.entries.firstOrNull { it.name == name } }
            ?: windowTopology.centerModule
        val expandedTop = prefs.getBoolean(KEY_EXPANDED_TOP_DECK, windowTopology.expandedTopDeck)
        val curveOverride = if (prefs.contains(KEY_WING_CURVE_DEG)) prefs.getFloat(KEY_WING_CURVE_DEG, 22f) else null
        val widthOverride = if (prefs.contains(KEY_WING_WIDTH_DP)) prefs.getInt(KEY_WING_WIDTH_DP, 360) else null
        val mouseMode = prefs.getBoolean(KEY_STREAM_MOUSE_MODE, true)
        val eyeCursor = prefs.getBoolean(KEY_EYE_GAZE_CURSOR, true)
        val controlMode = prefs.getString(KEY_STREAM_CONTROL_MODE, null)
            ?.let { name -> StreamControlMode.entries.firstOrNull { it.name == name } }
            ?: StreamControlMode.EYE_GAZE_PINCH
        val longPinchRight = prefs.getBoolean(KEY_LONG_PINCH_RIGHT_CLICK, true)
        val hybridOverlay = prefs.getBoolean(KEY_HYBRID_OVERLAY_MODE, false)
        val savedPlayback = SavedPlaybackCodec.decode(prefs.getString(KEY_CINEMA_MEDIA_SNAPSHOT, null))
        return RestoredPrefs(
            language = lang,
            theme = theme,
            environmentPackId = envPackId,
            customEnvironmentPacks = customPacks,
            customLayout = customLayout,
            preset = preset,
            companionUrl = companionUrl,
            theaterDimming = prefs.getBoolean(KEY_THEATER_DIMMING, true),
            audioDucking = prefs.getBoolean(KEY_AUDIO_DUCKING, true),
            mrAnchors = decodedAnchors,
            uiThemeOverride = uiThemeOverride,
            leftWingModule = leftWing,
            rightWingModule = rightWing,
            leftWingVisible = prefs.getBoolean(KEY_LEFT_WING_VISIBLE, customLayout.surroundWingsVisible),
            rightWingVisible = prefs.getBoolean(KEY_RIGHT_WING_VISIBLE, customLayout.surroundWingsVisible),
            activeDirection = activeDirection,
            windowTopology = windowTopology,
            centerDeckModule = centerDeck,
            expandedTopDeck = expandedTop,
            wingCurveDegreesOverride = curveOverride,
            wingWidthDpOverride = widthOverride,
            streamMouseModeEnabled = mouseMode,
            eyeGazeCursorEnabled = eyeCursor,
            streamControlMode = controlMode,
            longPinchRightClickEnabled = longPinchRight,
            hybridOverlayMode = hybridOverlay,
            savedPlayback = savedPlayback,
        )
    }

    fun save(context: Context, state: WorkspaceState) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_LANGUAGE, state.language.name)
            .putString(KEY_THEME, state.backdropTheme.name)
            .putString(KEY_ENV_PACK_ID, state.activeEnvironmentPackId)
            .putString(KEY_CUSTOM_ENV_PACKS, EnvironmentPackRegistry.encodeCustomPacks(state.environmentPacks))
            .putString(KEY_CUSTOM_LAYOUT, CustomLayoutCodec.encode(state.customLayout))
            .putString(KEY_PRESET, state.activePreset?.name)
            .putString(KEY_COMPANION_URL, state.companionState.endpointUrl)
            .putBoolean(KEY_THEATER_DIMMING, state.cinemaState.theaterDimming)
            .putBoolean(KEY_AUDIO_DUCKING, state.cinemaState.audioDuckingEnabled)
            .putString(KEY_MR_ANCHORS, MrAnchorCodec.encode(state.mrAnchors.bindings))
            .putString(KEY_UI_THEME_OVERRIDE, state.uiThemeOverride?.name)
            .putString(KEY_LEFT_WING_MODULE, state.leftWingModule.name)
            .putString(KEY_RIGHT_WING_MODULE, state.rightWingModule.name)
            .putBoolean(KEY_LEFT_WING_VISIBLE, state.leftWingVisible)
            .putBoolean(KEY_RIGHT_WING_VISIBLE, state.rightWingVisible)
            .putString(KEY_ACTIVE_DIRECTION, state.activeDirection?.name)
            .putString(KEY_WINDOW_TOPOLOGY, state.activeWindowTopology.name)
            .putString(KEY_CENTER_DECK_MODULE, state.centerDeckModule.name)
            .putBoolean(KEY_EXPANDED_TOP_DECK, state.expandedTopDeck)
            .putBoolean(KEY_STREAM_MOUSE_MODE, state.streamMouseModeEnabled)
            .putBoolean(KEY_EYE_GAZE_CURSOR, state.eyeGazeCursorEnabled)
            .putString(KEY_STREAM_CONTROL_MODE, state.streamControlMode.name)
            .putBoolean(KEY_LONG_PINCH_RIGHT_CLICK, state.longPinchRightClickEnabled)
            .putBoolean(KEY_HYBRID_OVERLAY_MODE, state.hybridOverlayMode)
            .apply {
                val encodedPlayback = com.spatialworkbench.agentworkbench.media.CinemaPlaybackMapping
                    .savedFromPlayback(state.cinemaState)
                    ?.let(SavedPlaybackCodec::encode)
                if (encodedPlayback != null) {
                    putString(KEY_CINEMA_MEDIA_SNAPSHOT, encodedPlayback)
                } else {
                    remove(KEY_CINEMA_MEDIA_SNAPSHOT)
                }
                if (state.wingCurveDegreesOverride != null) {
                    putFloat(KEY_WING_CURVE_DEG, state.wingCurveDegreesOverride!!)
                } else {
                    remove(KEY_WING_CURVE_DEG)
                }
                if (state.wingWidthDpOverride != null) {
                    putInt(KEY_WING_WIDTH_DP, state.wingWidthDpOverride!!)
                } else {
                    remove(KEY_WING_WIDTH_DP)
                }
            }
            .apply()
    }

    /**
     * Loads the saved AetherDesk target, transparently importing a local device-provisioned
     * `aether_autopair.json` from app-scoped external storage (`getExternalFilesDir(null)`) when
     * present so a paired local Windows PC auto-connects without hardcoding secrets in code.
     */
    fun loadAetherTarget(context: Context): RestoredAetherTarget {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedHostId = prefs.getString(KEY_AETHER_HOST_ID, "").orEmpty()
        val lastImportedMtime = prefs.getLong(KEY_AETHER_AUTOPAIR_MTIME, -1L)
        val autoPairResult = readLocalAutoPairFile(context)
        if (autoPairResult != null) {
            val (autoPair, fileMtime) = autoPairResult
            if (autoPair.hostId.isNotBlank() && (savedHostId.isBlank() || fileMtime != lastImportedMtime)) {
                saveAetherTarget(
                    context = context,
                    hostId = autoPair.hostId,
                    directAddr = autoPair.directAddr,
                    relayUrl = autoPair.relayUrl,
                    hostName = autoPair.hostName,
                    autoConnect = autoPair.autoConnect,
                )
                prefs.edit().putLong(KEY_AETHER_AUTOPAIR_MTIME, fileMtime).apply()
                return autoPair
            }
        }
        return RestoredAetherTarget(
            hostId = savedHostId,
            hostName = prefs.getString(KEY_AETHER_HOST_NAME, "").orEmpty(),
            directAddr = prefs.getString(KEY_AETHER_DIRECT_ADDR, "").orEmpty(),
            relayUrl = prefs.getString(KEY_AETHER_RELAY_URL, "").orEmpty(),
            autoConnect = prefs.getBoolean(KEY_AETHER_AUTO_CONNECT, true),
        )
    }

    private fun readLocalAutoPairFile(context: Context): Pair<RestoredAetherTarget, Long>? {
        val candidates = listOfNotNull(
            context.getExternalFilesDir(null)?.let { File(it, AUTOPAIR_FILENAME) },
            File(context.filesDir, AUTOPAIR_FILENAME),
        )
        for (file in candidates) {
            if (!file.exists() || !file.isFile) continue
            val parsed = runCatching {
                val json = JSONObject(file.readText(Charsets.UTF_8))
                val hostId = json.optString("hostId", "").trim()
                val directAddr = json.optString("directAddr", "").trim()
                val relayUrl = json.optString("relayUrl", "").trim()
                val hostName = json.optString("hostName", "").trim()
                val autoConnect = json.optBoolean("autoConnect", true)
                if (hostId.isNotEmpty()) {
                    Log.i("WorkspacePrefsStore", "Loaded local AetherDesk auto-pair profile for host=${hostName.ifBlank { hostId.take(10) }}")
                    RestoredAetherTarget(
                        hostId = hostId,
                        hostName = hostName,
                        directAddr = directAddr,
                        relayUrl = relayUrl,
                        autoConnect = autoConnect,
                    ) to file.lastModified()
                } else {
                    null
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    /**
     * Persists a leave snapshot under versioned keys without touching any other preference.
     * Incomplete snapshots are rejected fail-closed so a corrupt capture never replaces a
     * previously valid leave snapshot.
     *
     * A snapshot the encoder refuses (oversized in UTF-8 bytes, unsafe identity, non-hex digest)
     * is skipped safely: nothing is staged, no preference edit is issued, the previously
     * readable record stays intact and no exception escapes to the lifecycle caller.
     *
     * @return `true` only when a new record was actually written.
     */
    internal fun saveSpaceSnapshot(prefs: SharedPreferences, snapshot: SpaceSnapshot): Boolean {
        if (!snapshot.isComplete) return false
        val payload = try {
            SpaceSnapshotPrefsCodec.encode(snapshot)
        } catch (_: IllegalArgumentException) {
            return false
        }
        prefs.edit()
            .putInt(SpaceSnapshotPrefsCodec.KEY_VERSION, SpaceSnapshotPrefsCodec.VERSION)
            .putString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, payload)
            .apply()
        return true
    }

    /**
     * Reads the versioned leave snapshot. Missing storage is [SpaceSnapshotLoadResult.Absent];
     * corrupt, legacy-version or incomplete records degrade without throwing and without
     * modifying stored preferences.
     */
    internal fun loadSpaceSnapshot(prefs: SharedPreferences): SpaceSnapshotLoadResult = runCatching {
        val version = if (prefs.contains(SpaceSnapshotPrefsCodec.KEY_VERSION)) {
            prefs.getInt(SpaceSnapshotPrefsCodec.KEY_VERSION, -1)
        } else {
            null
        }
        val payload = if (prefs.contains(SpaceSnapshotPrefsCodec.KEY_PAYLOAD)) {
            prefs.getString(SpaceSnapshotPrefsCodec.KEY_PAYLOAD, null)
        } else {
            null
        }
        SpaceSnapshotPrefsCodec.decode(version, payload)
    }.getOrElse {
        SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)
    }

    fun saveSpaceSnapshot(context: Context, snapshot: SpaceSnapshot): Boolean = saveSpaceSnapshot(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        snapshot,
    )

    fun loadSpaceSnapshot(context: Context): SpaceSnapshotLoadResult = runCatching {
        loadSpaceSnapshot(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }.getOrElse {
        SpaceSnapshotLoadResult.Degraded(SpaceDecodeFailure.MALFORMED)
    }

    /** Persists non-secret AetherDesk target coordinates (tokens are intentionally never stored). */
    fun saveAetherTarget(
        context: Context,
        hostId: String,
        directAddr: String,
        relayUrl: String,
        hostName: String = "",
        autoConnect: Boolean = true,
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_AETHER_HOST_ID, hostId.trim())
            .putString(KEY_AETHER_HOST_NAME, hostName.trim())
            .putString(KEY_AETHER_DIRECT_ADDR, directAddr.trim())
            .putString(KEY_AETHER_RELAY_URL, relayUrl.trim())
            .putBoolean(KEY_AETHER_AUTO_CONNECT, autoConnect)
            .apply()
        SpatialAgentCoordinator.syncPairedPeer(
            hostId = hostId.trim(),
            relayUrl = relayUrl.trim(),
        )
    }
}
