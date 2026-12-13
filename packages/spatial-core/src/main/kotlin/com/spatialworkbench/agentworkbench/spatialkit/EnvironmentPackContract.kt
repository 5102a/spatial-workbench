package com.spatialworkbench.agentworkbench.spatialkit

import java.util.Locale

enum class EnvironmentCategory {
    NATURE,
    SCI_FI,
    STUDIO,
    CINEMA,
    MIXED_REALITY,
    CUSTOM,
}

enum class EnvironmentPackSourceType {
    ASSET_PANORAMA,
    FILE_PANORAMA,
    PASSTHROUGH,
}

data class EnvironmentPackSpec(
    val id: String,
    val nameEn: String,
    val nameZh: String,
    val category: EnvironmentCategory,
    val sourceType: EnvironmentPackSourceType,
    val panoramaPath: String,
    val iblIntensity: Float = 5.5f,
    val isCustom: Boolean = false,
    val uiThemeId: SpatialUiThemeId = SpatialUiThemeId.ALPINE_GLASS,
    val defaultLayoutProfile: SpatialLayoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
    val foregroundPropAsset: String = "props/status_pedestal.usdz",
    val foregroundPropScale: Float = 0.52f,
    val theaterDimIblIntensity: Float = 1.6f,
)

object EnvironmentPackRegistry {
    const val ID_AURORA_ALPINE = "aurora_alpine"
    const val ID_CYBER_METROPOLIS = "cyber_metropolis"
    const val ID_SUNSET_ATELIER = "sunset_atelier"
    const val ID_DEEP_NEBULA_CINEMA = "deep_nebula_cinema"
    const val ID_AUTUMN_FOREST = "autumn_forest"
    const val ID_CLOUD_SUMMIT = "cloud_summit"
    const val ID_GOLDEN_COAST = "golden_coast"
    const val ID_MR_PASSTHROUGH = "mr_passthrough"

    private val SUPPORTED_EXTENSIONS = setOf(".jpg", ".jpeg", ".png", ".exr", ".hdr")

    val builtInPacks: List<EnvironmentPackSpec> = listOf(
        EnvironmentPackSpec(
            id = ID_AURORA_ALPINE,
            nameEn = "Alpine Snow Lake 8K",
            nameZh = "极光雪山冰湖 8K",
            category = EnvironmentCategory.NATURE,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/aurora_alpine.jpg",
            iblIntensity = 5.8f,
            uiThemeId = SpatialUiThemeId.ALPINE_GLASS,
            defaultLayoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
            foregroundPropAsset = "props/status_pedestal.usdz",
            foregroundPropScale = 0.72f,
            theaterDimIblIntensity = 1.8f,
        ),
        EnvironmentPackSpec(
            id = ID_CYBER_METROPOLIS,
            nameEn = "Cyber Skyline Penthouse 8K",
            nameZh = "赛博天际露台 8K",
            category = EnvironmentCategory.SCI_FI,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/cyber_metropolis.jpg",
            iblIntensity = 5.4f,
            uiThemeId = SpatialUiThemeId.CYBER_HUD,
            defaultLayoutProfile = SpatialLayoutProfile.WIDE_TRIPTYCH,
            foregroundPropAsset = "props/status_pedestal.usdz",
            foregroundPropScale = 0.72f,
            theaterDimIblIntensity = 1.5f,
        ),
        EnvironmentPackSpec(
            id = ID_SUNSET_ATELIER,
            nameEn = "Lakeside Glass Atelier 8K",
            nameZh = "湖畔玻璃工坊 8K",
            category = EnvironmentCategory.STUDIO,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/sunset_atelier.jpg",
            iblIntensity = 6.2f,
            uiThemeId = SpatialUiThemeId.WARM_ATELIER,
            defaultLayoutProfile = SpatialLayoutProfile.WIDE_TRIPTYCH,
            foregroundPropAsset = "props/atelier_desk.usdz",
            foregroundPropScale = 0.88f,
            theaterDimIblIntensity = 1.9f,
        ),
        EnvironmentPackSpec(
            id = ID_DEEP_NEBULA_CINEMA,
            nameEn = "Starlight Observatory 8K",
            nameZh = "星空观测台 8K",
            category = EnvironmentCategory.CINEMA,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/deep_nebula_cinema.jpg",
            iblIntensity = 3.6f,
            uiThemeId = SpatialUiThemeId.MIDNIGHT_COCKPIT,
            defaultLayoutProfile = SpatialLayoutProfile.CINEMA_FOCUS,
            foregroundPropAsset = "props/status_pedestal.usdz",
            foregroundPropScale = 0.72f,
            theaterDimIblIntensity = 1.2f,
        ),
        EnvironmentPackSpec(
            id = ID_AUTUMN_FOREST,
            nameEn = "Golden Autumn Forest 8K",
            nameZh = "金秋秘境森林 8K",
            category = EnvironmentCategory.NATURE,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/autumn_forest.jpg",
            iblIntensity = 5.6f,
            uiThemeId = SpatialUiThemeId.WARM_ATELIER,
            defaultLayoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
            foregroundPropAsset = "props/atelier_desk.usdz",
            foregroundPropScale = 0.80f,
            theaterDimIblIntensity = 1.7f,
        ),
        EnvironmentPackSpec(
            id = ID_CLOUD_SUMMIT,
            nameEn = "Cloudline Sanctuary 8K",
            nameZh = "云端庭院 8K",
            category = EnvironmentCategory.NATURE,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/cloud_summit.jpg",
            iblIntensity = 6.0f,
            uiThemeId = SpatialUiThemeId.ZEN_PAPER,
            defaultLayoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
            foregroundPropAsset = "props/status_pedestal.usdz",
            foregroundPropScale = 0.72f,
            theaterDimIblIntensity = 1.8f,
        ),
        EnvironmentPackSpec(
            id = ID_GOLDEN_COAST,
            nameEn = "Golden Sunset Coast 8K",
            nameZh = "落日霞光海岸 8K",
            category = EnvironmentCategory.NATURE,
            sourceType = EnvironmentPackSourceType.ASSET_PANORAMA,
            panoramaPath = "environments/golden_coast.jpg",
            iblIntensity = 5.4f,
            uiThemeId = SpatialUiThemeId.ALPINE_GLASS,
            defaultLayoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
            foregroundPropAsset = "props/status_pedestal.usdz",
            foregroundPropScale = 0.72f,
            theaterDimIblIntensity = 1.6f,
        ),
        EnvironmentPackSpec(
            id = ID_MR_PASSTHROUGH,
            nameEn = "MR Passthrough Room",
            nameZh = "MR 实景房间",
            category = EnvironmentCategory.MIXED_REALITY,
            sourceType = EnvironmentPackSourceType.PASSTHROUGH,
            panoramaPath = "",
            iblIntensity = 0f,
            uiThemeId = SpatialUiThemeId.MR_ADAPTIVE,
            defaultLayoutProfile = SpatialLayoutProfile.COMPACT_DESK,
            foregroundPropAsset = "props/mr_desk_badge.usdz",
            foregroundPropScale = 0.80f,
            theaterDimIblIntensity = 0f,
        ),
    )

    fun defaultVirtualPack(): EnvironmentPackSpec = builtInPacks.first()

    fun findById(id: String, allPacks: List<EnvironmentPackSpec>): EnvironmentPackSpec =
        allPacks.firstOrNull { it.id == id } ?: defaultVirtualPack()

    fun nextVirtualPack(currentId: String, allPacks: List<EnvironmentPackSpec>): EnvironmentPackSpec {
        val virtualPacks = allPacks.filter { it.sourceType != EnvironmentPackSourceType.PASSTHROUGH }
        if (virtualPacks.isEmpty()) return defaultVirtualPack()
        val idx = virtualPacks.indexOfFirst { it.id == currentId }
        return virtualPacks[(idx + 1) % virtualPacks.size]
    }

    /**
     * Validates and constructs a custom 360° panoramic environment pack from an asset-relative
     * path (e.g. `environments/custom.jpg`) or an absolute device file path (`/sdcard/.../sky.jpg`).
     * Returns null when the path is blank, contains path traversal (`..`), or uses an unsupported extension.
     */
    fun createCustomPack(name: String, rawPath: String): EnvironmentPackSpec? {
        val trimmedName = name.trim()
        val cleanedPath = rawPath.trim().removePrefix("asset://").removePrefix("file://")
        if (trimmedName.isEmpty() || cleanedPath.isEmpty()) return null
        if (cleanedPath.contains("..") || cleanedPath.contains('\n') || cleanedPath.contains('|')) return null
        val lower = cleanedPath.lowercase(Locale.ROOT)
        if (SUPPORTED_EXTENSIONS.none { lower.endsWith(it) }) return null
        val sourceType = if (cleanedPath.startsWith("/")) {
            EnvironmentPackSourceType.FILE_PANORAMA
        } else {
            EnvironmentPackSourceType.ASSET_PANORAMA
        }
        val slug = trimmedName.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { "pack" }
        return EnvironmentPackSpec(
            id = "custom_${slug}_${cleanedPath.hashCode().toUInt().toString(16)}",
            nameEn = "$trimmedName 360°",
            nameZh = "$trimmedName 360°",
            category = EnvironmentCategory.CUSTOM,
            sourceType = sourceType,
            panoramaPath = cleanedPath,
            iblIntensity = 5.5f,
            isCustom = true,
        )
    }

    fun encodeCustomPacks(packs: List<EnvironmentPackSpec>): String =
        packs.filter { it.isCustom }
            .joinToString("\n") { p -> "${p.id}|${p.nameEn}|${p.sourceType.name}|${p.panoramaPath}" }

    fun decodeCustomPacks(raw: String): List<EnvironmentPackSpec> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("|")
                if (parts.size != 4) return@mapNotNull null
                val src = EnvironmentPackSourceType.entries.firstOrNull { it.name == parts[2] }
                    ?: return@mapNotNull null
                if (parts[0].isBlank() || parts[1].isBlank() || parts[3].contains("..")) return@mapNotNull null
                EnvironmentPackSpec(
                    id = parts[0],
                    nameEn = parts[1],
                    nameZh = parts[1],
                    category = EnvironmentCategory.CUSTOM,
                    sourceType = src,
                    panoramaPath = parts[3],
                    iblIntensity = 5.5f,
                    isCustom = true,
                )
            }
            .toList()
    }
}

enum class SpatialLayoutProfile(
    val baseSpreadMeters: Float,
    val baseDistanceMeters: Float,
    val baseElevationMeters: Float,
    val wingYawDegrees: Float,
    val wingGapDp: Int,
) {
    // Tight seam-hinged 125° inward concave cockpit angles: flush along HomePage's left/right border axes.
    CURVED_SURROUND(baseSpreadMeters = 0.78f, baseDistanceMeters = 1.50f, baseElevationMeters = 1.38f, wingYawDegrees = 22f, wingGapDp = 6),
    CINEMA_FOCUS(baseSpreadMeters = 1.28f, baseDistanceMeters = 1.72f, baseElevationMeters = 1.42f, wingYawDegrees = 20f, wingGapDp = 10),
    WIDE_TRIPTYCH(baseSpreadMeters = 0.90f, baseDistanceMeters = 1.56f, baseElevationMeters = 1.38f, wingYawDegrees = 18f, wingGapDp = 8),
    COMPACT_DESK(baseSpreadMeters = 0.72f, baseDistanceMeters = 1.42f, baseElevationMeters = 1.34f, wingYawDegrees = 26f, wingGapDp = 6);

    fun next(): SpatialLayoutProfile {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }
}

/**
 * Primary content rendered inside the Center Cockpit Deck so different layouts deliver
 * genuinely distinct, zero-overlap multi-surface experiences across the 125° forward arc.
 */
enum class CenterDeckModule {
    AGENT_WORKBENCH,
    PC_STREAM_FULL,
    CINEMA_THEATER,
    HYBRID_SPLIT;

    fun next(): CenterDeckModule {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }
}

/**
 * Purpose-built zero-overlap 125° cockpit layout presets specifying WHICH panels sit in
 * Center / Left Wing / Right Wing / Overhead Deck without stacking windows front-to-back,
 * and without altering the user's active 8K 360°/MR scene or UI theme.
 */
enum class WorkspaceWindowTopology(
    val layoutProfile: SpatialLayoutProfile,
    val wingsVisible: Boolean,
    val centerModule: CenterDeckModule,
    val defaultLeftWing: WingSlotModule,
    val defaultRightWing: WingSlotModule,
    val expandedTopDeck: Boolean,
) {
    SOLO_COCKPIT(
        layoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
        wingsVisible = true,
        centerModule = CenterDeckModule.AGENT_WORKBENCH,
        defaultLeftWing = WingSlotModule.AGENT_QUEUE,
        defaultRightWing = WingSlotModule.ENVIRONMENT_CONTROLS,
        expandedTopDeck = false,
    ),
    STREAM_WORKSTATION(
        layoutProfile = SpatialLayoutProfile.COMPACT_DESK,
        wingsVisible = true,
        centerModule = CenterDeckModule.PC_STREAM_FULL,
        defaultLeftWing = WingSlotModule.AGENT_QUEUE,
        defaultRightWing = WingSlotModule.ENVIRONMENT_CONTROLS,
        expandedTopDeck = false,
    ),
    CINEMA_MONITOR(
        layoutProfile = SpatialLayoutProfile.CINEMA_FOCUS,
        wingsVisible = true,
        centerModule = CenterDeckModule.CINEMA_THEATER,
        defaultLeftWing = WingSlotModule.AGENT_QUEUE,
        defaultRightWing = WingSlotModule.CINEMA_NOW_PLAYING,
        expandedTopDeck = false,
    ),
    MULTI_WINDOW_PRO(
        layoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
        wingsVisible = true,
        centerModule = CenterDeckModule.HYBRID_SPLIT,
        defaultLeftWing = WingSlotModule.AGENT_QUEUE,
        defaultRightWing = WingSlotModule.TELEMETRY_SUMMARY,
        expandedTopDeck = true,
    ),
    FOCUS_SINGLE(
        layoutProfile = SpatialLayoutProfile.COMPACT_DESK,
        wingsVisible = false,
        centerModule = CenterDeckModule.AGENT_WORKBENCH,
        defaultLeftWing = WingSlotModule.AGENT_QUEUE,
        defaultRightWing = WingSlotModule.ENVIRONMENT_CONTROLS,
        expandedTopDeck = false,
    ),
    CUSTOM_COCKPIT(
        layoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
        wingsVisible = true,
        centerModule = CenterDeckModule.AGENT_WORKBENCH,
        defaultLeftWing = WingSlotModule.AGENT_QUEUE,
        defaultRightWing = WingSlotModule.ENVIRONMENT_CONTROLS,
        expandedTopDeck = false,
    );

    fun next(): WorkspaceWindowTopology {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }
}

data class CustomLayoutConfig(
    val profile: SpatialLayoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
    val spreadDeltaMeters: Float = 0f,
    val distanceDeltaMeters: Float = 0f,
    val elevationDeltaMeters: Float = 0f,
    val surroundWingsVisible: Boolean = true,
) {
    fun clamped(): CustomLayoutConfig = copy(
        spreadDeltaMeters = spreadDeltaMeters.coerceIn(-0.35f, 0.60f),
        distanceDeltaMeters = distanceDeltaMeters.coerceIn(-0.35f, 0.65f),
        elevationDeltaMeters = elevationDeltaMeters.coerceIn(-0.25f, 0.35f),
    )

    val effectiveSpread: Float
        get() = (profile.baseSpreadMeters + spreadDeltaMeters).coerceIn(0.64f, 2.30f)

    val effectiveDistance: Float
        get() = (profile.baseDistanceMeters + distanceDeltaMeters).coerceIn(1.10f, 2.60f)

    val effectiveElevation: Float
        get() = (profile.baseElevationMeters + elevationDeltaMeters).coerceIn(1.05f, 1.95f)
}

data class SpatialPanelPose(
    val position: SpatialVec3,
    val yawDegrees: Float,
)

data class SurroundLayoutResult(
    val leftWing: SpatialPanelPose,
    val rightWing: SpatialPanelPose,
    val topBanner: SpatialPanelPose,
    val leftBeacon: SpatialVec3,
    val rightBeacon: SpatialVec3,
    val totem: SpatialVec3,
    val foregroundProp: SpatialVec3 = SpatialVec3(0f, 0.72f, -1.24f),
)

object SpatialLayoutEngine {
    fun computePlacements(config: CustomLayoutConfig): SurroundLayoutResult {
        val spread = config.effectiveSpread
        val dist = config.effectiveDistance
        val elev = config.effectiveElevation
        val yaw = config.profile.wingYawDegrees
        // Tangent-continuous arc: inner seam sits at exact -dist plane, outer wing edge curves gently forward.
        val halfWingWidthMeters = 0.18f
        val wingArcForwardZ = halfWingWidthMeters * kotlin.math.sin(Math.toRadians(yaw.toDouble())).toFloat()
        return SurroundLayoutResult(
            leftWing = SpatialPanelPose(
                position = SpatialVec3(-spread, elev, -dist + wingArcForwardZ),
                yawDegrees = yaw,
            ),
            rightWing = SpatialPanelPose(
                position = SpatialVec3(spread, elev, -dist + wingArcForwardZ),
                yawDegrees = -yaw,
            ),
            topBanner = SpatialPanelPose(
                position = SpatialVec3(0f, elev + 0.42f, -dist),
                yawDegrees = 0f,
            ),
            leftBeacon = SpatialVec3(-(spread + 0.36f), elev + 0.72f, -dist - 0.16f),
            rightBeacon = SpatialVec3(spread + 0.36f, elev + 0.72f, -dist - 0.16f),
            totem = SpatialVec3(-spread * 0.86f, elev - 0.56f, -dist + 0.28f),
            foregroundProp = SpatialVec3(0f, elev - 0.52f, -dist + 0.24f),
        )
    }
}

object CustomLayoutCodec {
    fun encode(config: CustomLayoutConfig): String {
        val c = config.clamped()
        return listOf(
            c.profile.name,
            String.format(Locale.US, "%.3f", c.spreadDeltaMeters),
            String.format(Locale.US, "%.3f", c.distanceDeltaMeters),
            String.format(Locale.US, "%.3f", c.elevationDeltaMeters),
            c.surroundWingsVisible.toString(),
        ).joinToString("|")
    }

    fun decode(raw: String): CustomLayoutConfig? {
        val parts = raw.trim().split("|")
        if (parts.size != 5) return null
        val profile = SpatialLayoutProfile.entries.firstOrNull { it.name == parts[0] } ?: return null
        val spread = parts[1].toFloatOrNull() ?: return null
        val dist = parts[2].toFloatOrNull() ?: return null
        val elev = parts[3].toFloatOrNull() ?: return null
        val wings = parts[4].toBooleanStrictOrNull() ?: return null
        return CustomLayoutConfig(
            profile = profile,
            spreadDeltaMeters = spread,
            distanceDeltaMeters = dist,
            elevationDeltaMeters = elev,
            surroundWingsVisible = wings,
        ).clamped()
    }
}
