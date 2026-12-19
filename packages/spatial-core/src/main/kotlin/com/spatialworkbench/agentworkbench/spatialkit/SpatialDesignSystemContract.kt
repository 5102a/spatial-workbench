package com.spatialworkbench.agentworkbench.spatialkit

import com.spatialworkbench.agentworkbench.workspace.StageImmersionMode

/**
 * Platform-agnostic Spatial UI skin identifiers aligned with PICO OS 6 Vibrant ergonomics
 * and interchangeable with external design systems (e.g. OpenDesign / Figma Design Tokens).
 *
 * Migration-period contract (KR1.1 WP-00/WP-01): these six identifiers are compatibility aliases
 * only and must not receive new token values. The canonical v2 design system has exactly two
 * modes, resolved by [SpatialDesignSystemRegistry.resolveV2Theme]:
 * - [ALPINE_GLASS], [MIDNIGHT_COCKPIT], [CYBER_HUD], [MR_ADAPTIVE] -> Spatial Dark
 * - [WARM_ATELIER], [ZEN_PAPER] -> Porcelain Light
 */
enum class SpatialUiThemeId {
    ALPINE_GLASS,
    MIDNIGHT_COCKPIT,
    WARM_ATELIER,
    MR_ADAPTIVE,
    CYBER_HUD,
    ZEN_PAPER,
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
    val cardCornerRadiusDp: Int = 20,
    val buttonCornerRadiusDp: Int = 999,
    val panelBorderWidthDp: Float = 1.0f,
    val cardBorderWidthDp: Float = 1.0f,
    val useAccentTopBar: Boolean = false,
    val compactDensity: Boolean = false,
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

    // Anti-halation smoked-glass palettes calibrated for Micro-OLED + Pancake optics:
    // deep low-glare glass backings (>10:1 primary / >7:1 secondary contrast), restrained hairline rims,
    // and soft pearl text (~94% luma) to eliminate white-on-glass bloom and Pancake halo.
    private val alpineGlass = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.ALPINE_GLASS,
        isDarkSurface = true,
        panelFill = SpatialColorRgba(0.07f, 0.11f, 0.17f, 0.90f),
        cardFill = SpatialColorRgba(0.10f, 0.15f, 0.23f, 0.92f),
        elevatedFill = SpatialColorRgba(0.14f, 0.20f, 0.30f, 0.94f),
        borderColor = SpatialColorRgba(0.68f, 0.80f, 0.94f, 0.26f),
        primaryText = SpatialColorRgba(0.94f, 0.96f, 0.98f, 1.0f),
        secondaryText = SpatialColorRgba(0.75f, 0.82f, 0.90f, 1.0f),
        accent = SpatialColorRgba(0.22f, 0.68f, 0.90f, 1.0f),
        accentSoft = SpatialColorRgba(0.22f, 0.68f, 0.90f, 0.24f),
        augmentBarFill = SpatialColorRgba(0.06f, 0.10f, 0.16f, 0.94f),
        augmentBarBorder = SpatialColorRgba(0.70f, 0.82f, 0.95f, 0.30f),
    )

    private val midnightCockpit = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.MIDNIGHT_COCKPIT,
        isDarkSurface = true,
        panelFill = SpatialColorRgba(0.05f, 0.07f, 0.12f, 0.93f),
        cardFill = SpatialColorRgba(0.09f, 0.12f, 0.19f, 0.94f),
        elevatedFill = SpatialColorRgba(0.13f, 0.17f, 0.26f, 0.96f),
        borderColor = SpatialColorRgba(0.54f, 0.68f, 0.86f, 0.24f),
        primaryText = SpatialColorRgba(0.93f, 0.95f, 0.98f, 1.0f),
        secondaryText = SpatialColorRgba(0.72f, 0.79f, 0.88f, 1.0f),
        accent = SpatialColorRgba(0.24f, 0.66f, 0.88f, 1.0f),
        accentSoft = SpatialColorRgba(0.24f, 0.66f, 0.88f, 0.22f),
        augmentBarFill = SpatialColorRgba(0.04f, 0.06f, 0.11f, 0.95f),
        augmentBarBorder = SpatialColorRgba(0.54f, 0.68f, 0.88f, 0.28f),
    )

    private val warmAtelier = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.WARM_ATELIER,
        isDarkSurface = true,
        cardCornerRadiusDp = 16,
        buttonCornerRadiusDp = 14,
        panelBorderWidthDp = 1.25f,
        cardBorderWidthDp = 1.1f,
        useAccentTopBar = true,
        panelFill = SpatialColorRgba(0.11f, 0.08f, 0.06f, 0.92f),
        cardFill = SpatialColorRgba(0.16f, 0.12f, 0.09f, 0.93f),
        elevatedFill = SpatialColorRgba(0.21f, 0.16f, 0.12f, 0.95f),
        borderColor = SpatialColorRgba(0.84f, 0.70f, 0.54f, 0.30f),
        primaryText = SpatialColorRgba(0.96f, 0.93f, 0.88f, 1.0f),
        secondaryText = SpatialColorRgba(0.80f, 0.73f, 0.65f, 1.0f),
        accent = SpatialColorRgba(0.86f, 0.58f, 0.22f, 1.0f),
        accentSoft = SpatialColorRgba(0.86f, 0.58f, 0.22f, 0.24f),
        augmentBarFill = SpatialColorRgba(0.09f, 0.07f, 0.05f, 0.95f),
        augmentBarBorder = SpatialColorRgba(0.84f, 0.70f, 0.54f, 0.34f),
    )

    private val mrAdaptive = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.MR_ADAPTIVE,
        isDarkSurface = true,
        cardCornerRadiusDp = 18,
        buttonCornerRadiusDp = 999,
        panelBorderWidthDp = 1.2f,
        cardBorderWidthDp = 1.1f,
        panelFill = SpatialColorRgba(0.07f, 0.09f, 0.13f, 0.93f),
        cardFill = SpatialColorRgba(0.11f, 0.14f, 0.20f, 0.94f),
        elevatedFill = SpatialColorRgba(0.15f, 0.19f, 0.27f, 0.96f),
        borderColor = SpatialColorRgba(0.76f, 0.82f, 0.90f, 0.30f),
        primaryText = SpatialColorRgba(0.94f, 0.96f, 0.98f, 1.0f),
        secondaryText = SpatialColorRgba(0.74f, 0.80f, 0.88f, 1.0f),
        accent = SpatialColorRgba(0.20f, 0.78f, 0.64f, 1.0f),
        accentSoft = SpatialColorRgba(0.20f, 0.78f, 0.64f, 0.24f),
        augmentBarFill = SpatialColorRgba(0.06f, 0.08f, 0.12f, 0.95f),
        augmentBarBorder = SpatialColorRgba(0.76f, 0.84f, 0.92f, 0.32f),
    )

    // Tactical Aerospace Cockpit HUD: sharp chamfer-like radii, luminous cyan rims, high-density deck.
    private val cyberHud = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.CYBER_HUD,
        isDarkSurface = true,
        cardCornerRadiusDp = 8,
        buttonCornerRadiusDp = 6,
        panelBorderWidthDp = 1.6f,
        cardBorderWidthDp = 1.3f,
        useAccentTopBar = true,
        compactDensity = true,
        panelFill = SpatialColorRgba(0.03f, 0.07f, 0.10f, 0.93f),
        cardFill = SpatialColorRgba(0.05f, 0.11f, 0.15f, 0.94f),
        elevatedFill = SpatialColorRgba(0.08f, 0.16f, 0.22f, 0.96f),
        borderColor = SpatialColorRgba(0.16f, 0.86f, 0.80f, 0.44f),
        primaryText = SpatialColorRgba(0.90f, 0.98f, 0.98f, 1.0f),
        secondaryText = SpatialColorRgba(0.62f, 0.84f, 0.86f, 1.0f),
        accent = SpatialColorRgba(0.08f, 0.84f, 0.76f, 1.0f),
        accentSoft = SpatialColorRgba(0.08f, 0.84f, 0.76f, 0.22f),
        augmentBarFill = SpatialColorRgba(0.03f, 0.06f, 0.09f, 0.95f),
        augmentBarBorder = SpatialColorRgba(0.16f, 0.86f, 0.80f, 0.52f),
    )

    // Anti-glare Daylight Editorial Paper: soft mist-gray frosted paper + crisp charcoal ink typography.
    private val zenPaper = SpatialSurfaceTokens(
        themeId = SpatialUiThemeId.ZEN_PAPER,
        isDarkSurface = false,
        cardCornerRadiusDp = 14,
        buttonCornerRadiusDp = 10,
        panelBorderWidthDp = 1.1f,
        cardBorderWidthDp = 1.0f,
        useAccentTopBar = false,
        panelFill = SpatialColorRgba(0.84f, 0.86f, 0.88f, 0.91f),
        cardFill = SpatialColorRgba(0.89f, 0.91f, 0.93f, 0.93f),
        elevatedFill = SpatialColorRgba(0.80f, 0.83f, 0.87f, 0.95f),
        borderColor = SpatialColorRgba(0.24f, 0.28f, 0.34f, 0.26f),
        primaryText = SpatialColorRgba(0.11f, 0.14f, 0.18f, 1.0f),
        secondaryText = SpatialColorRgba(0.30f, 0.35f, 0.42f, 1.0f),
        accent = SpatialColorRgba(0.14f, 0.44f, 0.74f, 1.0f),
        accentSoft = SpatialColorRgba(0.14f, 0.44f, 0.74f, 0.18f),
        augmentBarFill = SpatialColorRgba(0.83f, 0.85f, 0.88f, 0.94f),
        augmentBarBorder = SpatialColorRgba(0.24f, 0.28f, 0.34f, 0.30f),
    )

    fun tokensFor(themeId: SpatialUiThemeId): SpatialSurfaceTokens = when (themeId) {
        SpatialUiThemeId.ALPINE_GLASS -> alpineGlass
        SpatialUiThemeId.MIDNIGHT_COCKPIT -> midnightCockpit
        SpatialUiThemeId.WARM_ATELIER -> warmAtelier
        SpatialUiThemeId.MR_ADAPTIVE -> mrAdaptive
        SpatialUiThemeId.CYBER_HUD -> cyberHud
        SpatialUiThemeId.ZEN_PAPER -> zenPaper
    }

    /**
     * Migration-period compatibility adapter from the legacy six-theme identifier to the
     * canonical v2 dual-mode palette. Existing persisted identifiers and old token lookups stay
     * valid; new consumers should use [SpatialDesignTokensV2] directly.
     */
    fun resolveV2Theme(themeId: SpatialUiThemeId): SpatialDesignThemeV2 = when (themeId) {
        SpatialUiThemeId.ALPINE_GLASS,
        SpatialUiThemeId.MIDNIGHT_COCKPIT,
        SpatialUiThemeId.CYBER_HUD,
        SpatialUiThemeId.MR_ADAPTIVE,
        -> SpatialDesignThemeV2.SPATIAL_DARK

        SpatialUiThemeId.WARM_ATELIER,
        SpatialUiThemeId.ZEN_PAPER,
        -> SpatialDesignThemeV2.PORCELAIN_LIGHT
    }

    fun resolveV2Tokens(themeId: SpatialUiThemeId): SpatialThemeTokensV2 =
        SpatialDesignTokensV2.themeFor(resolveV2Theme(themeId))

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
