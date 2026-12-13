package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode

/**
 * Platform-agnostic Spatial UI skin identifiers aligned with PICO OS 6 Vibrant ergonomics
 * and interchangeable with external design systems (e.g. OpenDesign / Figma Design Tokens).
 */
enum class SpatialUiThemeId {
    ALPINE_GLASS,
    MIDNIGHT_COCKPIT,
    WARM_ATELIER,
    MR_ADAPTIVE,
}

/**
 * High-level spatial presentation presets bundling 360°/MR environment, glass skin,
 * non-overlapping surround layout, and default wing module bindings without interrupting
 * active Agent, PC Stream, or Cinema sessions.
 */
enum class SceneDirectionPreset(
    val environmentPackId: String,
    val stageMode: StageImmersionMode,
    val layoutProfile: SpatialLayoutProfile,
    val leftWingModule: WingSlotModule,
    val rightWingModule: WingSlotModule,
    val theaterDimming: Boolean,
) {
    SCHEME_A_ALPINE_GLASS(
        environmentPackId = EnvironmentPackRegistry.ID_AURORA_ALPINE,
        stageMode = StageImmersionMode.FULL,
        layoutProfile = SpatialLayoutProfile.CURVED_SURROUND,
        leftWingModule = WingSlotModule.AGENT_QUEUE,
        rightWingModule = WingSlotModule.ENVIRONMENT_CONTROLS,
        theaterDimming = false,
    ),
    SCHEME_B_MIDNIGHT_CINEMA(
        environmentPackId = EnvironmentPackRegistry.ID_DEEP_NEBULA_CINEMA,
        stageMode = StageImmersionMode.FULL,
        layoutProfile = SpatialLayoutProfile.CINEMA_FOCUS,
        leftWingModule = WingSlotModule.PC_STREAM_PREVIEW,
        rightWingModule = WingSlotModule.TELEMETRY_SUMMARY,
        theaterDimming = true,
    ),
    SCHEME_C_WARM_ATELIER(
        environmentPackId = EnvironmentPackRegistry.ID_SUNSET_ATELIER,
        stageMode = StageImmersionMode.FULL,
        layoutProfile = SpatialLayoutProfile.WIDE_TRIPTYCH,
        leftWingModule = WingSlotModule.AGENT_QUEUE,
        rightWingModule = WingSlotModule.ENVIRONMENT_CONTROLS,
        theaterDimming = false,
    ),
    SCHEME_D_MR_HYBRID(
        environmentPackId = EnvironmentPackRegistry.ID_MR_PASSTHROUGH,
        stageMode = StageImmersionMode.MIXED,
        layoutProfile = SpatialLayoutProfile.COMPACT_DESK,
        leftWingModule = WingSlotModule.PC_STREAM_PREVIEW,
        rightWingModule = WingSlotModule.CINEMA_NOW_PLAYING,
        theaterDimming = false,
    ),
}

enum class WingSlotSide {
    LEFT,
    RIGHT,
}

/**
 * Pluggable content modules that can be dynamically bound to either surround wing slot
 * without hardcoding business views into the 3D scene renderer.
 */
enum class WingSlotModule {
    AGENT_QUEUE,
    ENVIRONMENT_CONTROLS,
    PC_STREAM_PREVIEW,
    CINEMA_NOW_PLAYING,
    TELEMETRY_SUMMARY;

    fun next(): WingSlotModule {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }
}

/**
 * Complete RGBA design token palette for rendering consistent PICO OS 6 glassmorphism
 * panels, cards, status indicators, and bottom floating Augment capsule bars.
 */
data class SpatialSurfaceTokens(
    val themeId: SpatialUiThemeId,
    val isDarkSurface: Boolean,
    val windowCornerRadiusDp: Int = 32,
    val multiWindowGapDp: Int = 56,
    val panelFill: SpatialColorRgba,
    val cardFill: SpatialColorRgba,
    val elevatedFill: SpatialColorRgba,
    val borderColor: SpatialColorRgba,
    val primaryText: SpatialColorRgba,
    val secondaryText: SpatialColorRgba,
    val accent: SpatialColorRgba,
    val accentSoft: SpatialColorRgba,
    val augmentBarFill: SpatialColorRgba,
    val augmentBarBorder: SpatialColorRgba,
)

object SpatialDesignSystemRegistry {
    const val PICO_WINDOW_CORNER_RADIUS_DP = 32
    const val PICO_MULTI_WINDOW_GAP_DP = 56

    private val alpineGlass = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.ALPINE_GLASS,
        isDarkSurface = true,
        panelFill = SpatialColorRgba(0.15f, 0.24f, 0.34f, 0.74f),
        cardFill = SpatialColorRgba(0.21f, 0.32f, 0.44f, 0.68f),
        elevatedFill = SpatialColorRgba(0.25f, 0.38f, 0.52f, 0.78f),
        borderColor = SpatialColorRgba(0.78f, 0.90f, 1.00f, 0.58f),
        primaryText = SpatialColorRgba(0.96f, 0.99f, 1.00f, 1.0f),
        secondaryText = SpatialColorRgba(0.80f, 0.89f, 0.96f, 1.0f),
        accent = SpatialColorRgba(0.22f, 0.78f, 0.98f, 1.0f),
        accentSoft = SpatialColorRgba(0.22f, 0.78f, 0.98f, 0.22f),
        augmentBarFill = SpatialColorRgba(0.13f, 0.22f, 0.32f, 0.86f),
        augmentBarBorder = SpatialColorRgba(0.80f, 0.92f, 1.00f, 0.65f),
    )

    private val midnightCockpit = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.MIDNIGHT_COCKPIT,
        isDarkSurface = true,
        panelFill = SpatialColorRgba(0.06f, 0.09f, 0.16f, 0.88f),
        cardFill = SpatialColorRgba(0.10f, 0.14f, 0.24f, 0.84f),
        elevatedFill = SpatialColorRgba(0.14f, 0.20f, 0.32f, 0.90f),
        borderColor = SpatialColorRgba(0.45f, 0.62f, 0.84f, 0.34f),
        primaryText = SpatialColorRgba(0.95f, 0.97f, 1.00f, 1.0f),
        secondaryText = SpatialColorRgba(0.64f, 0.74f, 0.86f, 1.0f),
        accent = SpatialColorRgba(0.22f, 0.74f, 0.97f, 1.0f),
        accentSoft = SpatialColorRgba(0.22f, 0.74f, 0.97f, 0.18f),
        augmentBarFill = SpatialColorRgba(0.05f, 0.08f, 0.15f, 0.94f),
        augmentBarBorder = SpatialColorRgba(0.45f, 0.65f, 0.88f, 0.42f),
    )

    private val warmAtelier = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.WARM_ATELIER,
        isDarkSurface = true,
        panelFill = SpatialColorRgba(0.18f, 0.14f, 0.11f, 0.86f),
        cardFill = SpatialColorRgba(0.25f, 0.19f, 0.15f, 0.82f),
        elevatedFill = SpatialColorRgba(0.32f, 0.24f, 0.18f, 0.90f),
        borderColor = SpatialColorRgba(0.92f, 0.78f, 0.62f, 0.36f),
        primaryText = SpatialColorRgba(0.99f, 0.96f, 0.92f, 1.0f),
        secondaryText = SpatialColorRgba(0.86f, 0.76f, 0.66f, 1.0f),
        accent = SpatialColorRgba(0.93f, 0.63f, 0.18f, 1.0f),
        accentSoft = SpatialColorRgba(0.93f, 0.63f, 0.18f, 0.20f),
        augmentBarFill = SpatialColorRgba(0.16f, 0.12f, 0.09f, 0.92f),
        augmentBarBorder = SpatialColorRgba(0.92f, 0.78f, 0.60f, 0.42f),
    )

    private val mrAdaptive = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.MR_ADAPTIVE,
        isDarkSurface = true,
        panelFill = SpatialColorRgba(0.08f, 0.11f, 0.16f, 0.84f),
        cardFill = SpatialColorRgba(0.13f, 0.17f, 0.24f, 0.82f),
        elevatedFill = SpatialColorRgba(0.18f, 0.23f, 0.31f, 0.88f),
        borderColor = SpatialColorRgba(0.84f, 0.90f, 0.98f, 0.38f),
        primaryText = SpatialColorRgba(0.97f, 0.98f, 1.00f, 1.0f),
        secondaryText = SpatialColorRgba(0.76f, 0.82f, 0.90f, 1.0f),
        accent = SpatialColorRgba(0.20f, 0.80f, 0.66f, 1.0f),
        accentSoft = SpatialColorRgba(0.20f, 0.80f, 0.66f, 0.22f),
        augmentBarFill = SpatialColorRgba(0.07f, 0.10f, 0.15f, 0.92f),
        augmentBarBorder = SpatialColorRgba(0.86f, 0.92f, 1.00f, 0.46f),
    )

    fun tokensFor(themeId: SpatialUiThemeId): SpatialSurfaceTokens = when (themeId) {
        SpatialUiThemeId.ALPINE_GLASS -> alpineGlass
        SpatialUiThemeId.MIDNIGHT_COCKPIT -> midnightCockpit
        SpatialUiThemeId.WARM_ATELIER -> warmAtelier
        SpatialUiThemeId.MR_ADAPTIVE -> mrAdaptive
    }

    fun nextTheme(current: SpatialUiThemeId): SpatialUiThemeId {
        val list = SpatialUiThemeId.entries
        return list[(current.ordinal + 1) % list.size]
    }

    fun resolveTheme(
        override: SpatialUiThemeId?,
        pack: EnvironmentPackSpec,
        stageMode: StageImmersionMode?,
        theaterDimActive: Boolean,
    ): SpatialUiThemeId {
        if (override != null) return override
        if (stageMode == StageImmersionMode.MIXED || pack.sourceType == EnvironmentPackSourceType.PASSTHROUGH) {
            return SpatialUiThemeId.MR_ADAPTIVE
        }
        if (theaterDimActive) {
            return SpatialUiThemeId.MIDNIGHT_COCKPIT
        }
        return pack.uiThemeId
    }
}
