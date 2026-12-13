package com.spatialworkbench.agentworkbench.platform

import android.content.Context
import com.spatialworkbench.agentworkbench.i18n.AppLanguage
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutCodec
import com.spatialworkbench.agentworkbench.spatialkit.CustomLayoutConfig
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackRegistry
import com.spatialworkbench.agentworkbench.spatialkit.EnvironmentPackSpec
import com.spatialworkbench.agentworkbench.spatialkit.MrAnchorCodec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAnchorBinding
import com.spatialworkbench.agentworkbench.spatialkit.SpatialBackdropTheme
import com.spatialworkbench.agentworkbench.workspace.WorkspacePreset
import com.spatialworkbench.agentworkbench.workspace.WorkspaceState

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
            .apply()
    }
}
