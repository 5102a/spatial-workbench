package com.spatialworkbench.agentworkbench.spatialkit

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Canonical v2 themes. Legacy six-theme identifiers are migration-only aliases resolved by
 * [SpatialDesignSystemRegistry.resolveV2Theme] and never define additional v2 token palettes.
 */
enum class SpatialDesignThemeV2(
    val displayName: String,
    val isDark: Boolean,
) {
    SPATIAL_DARK("Spatial Dark", true),
    PORCELAIN_LIGHT("Porcelain Light", false),
    ;

    companion object {
        val DEFAULT: SpatialDesignThemeV2 = SPATIAL_DARK
    }
}

/**
 * Exact upstream color token. [canonical] preserves the authoritative hex/rgba spelling while
 * [red], [green], [blue], [alpha], [argb] and [rgba] provide typed renderer-ready values.
 */
data class SpatialColorTokenV2(
    val canonical: String,
    val red: Int,
    val green: Int,
    val blue: Int,
    val alpha: Float,
    val hex: String?,
) {
    init {
        require(canonical.isNotBlank()) { "Color canonical value must not be blank" }
        require(red in 0..255 && green in 0..255 && blue in 0..255) {
            "RGB channels must be within 0..255"
        }
        require(alpha.isFinite() && alpha in 0f..1f) { "Alpha must be finite and within 0..1" }
    }

    val alphaChannel: Int
        get() = (alpha * 255f).roundToInt()

    val argb: Int
        get() = (alphaChannel shl 24) or (red shl 16) or (green shl 8) or blue

    val rgba: SpatialColorRgba
        get() = SpatialColorRgba(
            r = red / 255f,
            g = green / 255f,
            b = blue / 255f,
            a = alpha,
        )

    companion object {
        private val HEX_PATTERN = Regex("^#([0-9A-Fa-f]{6})$")
        private val RGBA_PATTERN = Regex(
            "^rgba\\(([0-9]{1,3}),\\s*([0-9]{1,3}),\\s*([0-9]{1,3}),\\s*" +
                "([0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)\\)$",
        )

        fun parse(canonical: String): SpatialColorTokenV2 {
            HEX_PATTERN.matchEntire(canonical)?.let { match ->
                val rgb = match.groupValues[1]
                val red = rgb.substring(0, 2).toInt(16)
                val green = rgb.substring(2, 4).toInt(16)
                val blue = rgb.substring(4, 6).toInt(16)
                return SpatialColorTokenV2(
                    canonical = canonical,
                    red = red,
                    green = green,
                    blue = blue,
                    alpha = 1f,
                    hex = "#${rgb.uppercase()}",
                )
            }
            RGBA_PATTERN.matchEntire(canonical)?.let { match ->
                val red = match.groupValues[1].toInt()
                val green = match.groupValues[2].toInt()
                val blue = match.groupValues[3].toInt()
                val alpha = match.groupValues[4].toFloat()
                require(red in 0..255 && green in 0..255 && blue in 0..255) {
                    "Invalid RGB channel in $canonical"
                }
                require(alpha.isFinite() && alpha in 0f..1f) {
                    "Invalid alpha in $canonical"
                }
                return SpatialColorTokenV2(
                    canonical = canonical,
                    red = red,
                    green = green,
                    blue = blue,
                    alpha = alpha,
                    hex = null,
                )
            }
            throw IllegalArgumentException("Unsupported color token: $canonical")
        }
    }
}

private fun colorToken(canonical: String): SpatialColorTokenV2 =
    SpatialColorTokenV2.parse(canonical)

/**
 * Semantic palette keys mirror the authoritative `meta.colors.dark` / `meta.colors.light` objects.
 */
data class SpatialColorTokensV2(
    val bg: SpatialColorTokenV2,
    val surface: SpatialColorTokenV2,
    val surfaceWarm: SpatialColorTokenV2,
    val fg: SpatialColorTokenV2,
    val fg2: SpatialColorTokenV2,
    val muted: SpatialColorTokenV2,
    val meta: SpatialColorTokenV2,
    val border: SpatialColorTokenV2,
    val borderSoft: SpatialColorTokenV2,
    val accent: SpatialColorTokenV2,
    val accentCyan: SpatialColorTokenV2,
    val aiAccent: SpatialColorTokenV2,
    val success: SpatialColorTokenV2,
    val warn: SpatialColorTokenV2,
    val danger: SpatialColorTokenV2,
)

data class SpatialAlwaysDarkSurfacesV2(
    val remoteCanvasBg: SpatialColorTokenV2,
    val telemetryBg: SpatialColorTokenV2,
    val safetyOrbBg: SpatialColorTokenV2,
    val safetyOrbSizePt: Int,
    val colorScheme: String,
)

object SpatialAlwaysDarkTokensV2 {
    const val CSS_COLOR_SCHEME = "only dark"
    const val SAFETY_ORB_SIZE_PT = 46

    val REMOTE_CANVAS_BG: SpatialColorTokenV2 = colorToken("#08101E")
    val TELEMETRY_BG: SpatialColorTokenV2 = colorToken("rgba(10, 14, 22, 0.64)")
    val SAFETY_ORB_BG: SpatialColorTokenV2 = colorToken("rgba(12, 18, 32, 0.90)")

    val SURFACES: SpatialAlwaysDarkSurfacesV2 = SpatialAlwaysDarkSurfacesV2(
        remoteCanvasBg = REMOTE_CANVAS_BG,
        telemetryBg = TELEMETRY_BG,
        safetyOrbBg = SAFETY_ORB_BG,
        safetyOrbSizePt = SAFETY_ORB_SIZE_PT,
        colorScheme = CSS_COLOR_SCHEME,
    )
}

data class SpatialThemeTokensV2(
    val theme: SpatialDesignThemeV2,
    val colors: SpatialColorTokensV2,
)

enum class SpatialFontWeightV2(val weight: Int) {
    REGULAR(400),
    MEDIUM(500),
    SEMIBOLD(600),
    ;

    companion object {
        fun fromWeight(weight: Int): SpatialFontWeightV2 =
            entries.firstOrNull { it.weight == weight }
                ?: throw IllegalArgumentException(
                    "Unsupported font weight $weight; v2 permits only 400, 500 and 600",
                )
    }
}

object SpatialWeightsV2 {
    const val REGULAR = 400
    const val MEDIUM = 500
    const val SEMIBOLD = 600

    val ALLOWED: List<Int> = listOf(REGULAR, MEDIUM, SEMIBOLD)

    fun requireValid(weight: Int): Int {
        require(weight in ALLOWED) {
            "Unsupported font weight $weight; v2 permits only 400, 500 and 600"
        }
        return weight
    }
}

data class SpatialFontFamiliesV2(
    val sans: List<String>,
    val display: List<String>,
    val mono: List<String>,
    val tabularNumsMono: Boolean,
) {
    init {
        require(sans.isNotEmpty() && display.isNotEmpty() && mono.isNotEmpty()) {
            "Font stacks must not be empty"
        }
        require(tabularNumsMono) { "v2 requires tabular-nums for monospace telemetry" }
    }

    companion object {
        val REFERENCE = SpatialFontFamiliesV2(
            sans = listOf(
                "Inter",
                "SF Pro Text",
                "Segoe UI Variable",
                "MiSans",
                "PingFang SC",
                "Noto Sans SC",
                "Microsoft YaHei UI",
                "sans-serif",
            ),
            display = listOf(
                "Inter",
                "SF Pro Display",
                "Segoe UI Variable",
                "MiSans",
                "PingFang SC",
                "Noto Sans SC",
                "Microsoft YaHei UI",
                "sans-serif",
            ),
            mono = listOf(
                "JetBrains Mono",
                "SF Mono",
                "Cascadia Mono",
                "Consolas",
                "monospace",
            ),
            tabularNumsMono = true,
        )
    }
}

enum class SpatialTypographyRoleV2 {
    PAGE_TITLE,
    SECTION_TITLE,
    CARD_TITLE,
    BODY,
    CONTROL,
    CAPTION,
    TELEMETRY_MONO,
}

data class SpatialTextStyleTokenV2(
    val fontSizeSp: Float,
    val weight: SpatialFontWeightV2,
    val lineHeightMultiplier: Float,
    val letterSpacingEm: Float,
    val usesMonospace: Boolean = false,
    val tabularNums: Boolean = false,
) {
    init {
        require(fontSizeSp.isFinite() && fontSizeSp > 0f) {
            "Font size must be finite and positive"
        }
        require(lineHeightMultiplier.isFinite() && lineHeightMultiplier > 0f) {
            "Line height must be finite and positive"
        }
        require(letterSpacingEm.isFinite()) { "Letter spacing must be finite" }
    }
}

enum class SpatialOpticalTargetV2 {
    REFERENCE,
    ANDROID_PICO,
}

object SpatialOpticalOverridesV2 {
    const val PICO_MIN_READABLE_FONT_SP = 12.5f

    fun androidPicoFontSizeSp(referenceFontSizeSp: Float): Float {
        require(referenceFontSizeSp.isFinite() && referenceFontSizeSp > 0f) {
            "Font size must be finite and positive"
        }
        return maxOf(referenceFontSizeSp, PICO_MIN_READABLE_FONT_SP)
    }

    fun fontSizeSpFor(
        referenceFontSizeSp: Float,
        target: SpatialOpticalTargetV2,
    ): Float = when (target) {
        SpatialOpticalTargetV2.REFERENCE -> {
            require(referenceFontSizeSp.isFinite() && referenceFontSizeSp > 0f) {
                "Font size must be finite and positive"
            }
            referenceFontSizeSp
        }

        SpatialOpticalTargetV2.ANDROID_PICO -> androidPicoFontSizeSp(referenceFontSizeSp)
    }
}

data class SpatialTypographyScaleV2(
    val pageTitle: SpatialTextStyleTokenV2,
    val sectionTitle: SpatialTextStyleTokenV2,
    val cardTitle: SpatialTextStyleTokenV2,
    val body: SpatialTextStyleTokenV2,
    val control: SpatialTextStyleTokenV2,
    val caption: SpatialTextStyleTokenV2,
    val telemetryMono: SpatialTextStyleTokenV2,
) {
    init {
        require(telemetryMono.usesMonospace) { "telemetryMono must use the mono font stack" }
        require(telemetryMono.tabularNums) { "telemetryMono must enable tabular-nums" }
    }

    fun forRole(role: SpatialTypographyRoleV2): SpatialTextStyleTokenV2 = when (role) {
        SpatialTypographyRoleV2.PAGE_TITLE -> pageTitle
        SpatialTypographyRoleV2.SECTION_TITLE -> sectionTitle
        SpatialTypographyRoleV2.CARD_TITLE -> cardTitle
        SpatialTypographyRoleV2.BODY -> body
        SpatialTypographyRoleV2.CONTROL -> control
        SpatialTypographyRoleV2.CAPTION -> caption
        SpatialTypographyRoleV2.TELEMETRY_MONO -> telemetryMono
    }

    /**
     * Platform optical override: raises sizes below [minFontSizeSp] without mutating upstream
     * reference tokens, weights, line height, letter spacing, or mono/tabular markers.
     */
    fun withMinimumFontSizeSp(minFontSizeSp: Float): SpatialTypographyScaleV2 {
        require(minFontSizeSp.isFinite() && minFontSizeSp > 0f) {
            "Minimum font size must be finite and positive"
        }
        fun raise(style: SpatialTextStyleTokenV2): SpatialTextStyleTokenV2 =
            if (style.fontSizeSp < minFontSizeSp) style.copy(fontSizeSp = minFontSizeSp) else style

        return SpatialTypographyScaleV2(
            pageTitle = raise(pageTitle),
            sectionTitle = raise(sectionTitle),
            cardTitle = raise(cardTitle),
            body = raise(body),
            control = raise(control),
            caption = raise(caption),
            telemetryMono = raise(telemetryMono),
        )
    }

    companion object {
        val REFERENCE: SpatialTypographyScaleV2 = SpatialTypographyScaleV2(
            pageTitle = SpatialTextStyleTokenV2(
                fontSizeSp = 20f,
                weight = SpatialFontWeightV2.SEMIBOLD,
                lineHeightMultiplier = 1.25f,
                letterSpacingEm = -0.02f,
            ),
            sectionTitle = SpatialTextStyleTokenV2(
                fontSizeSp = 16f,
                weight = SpatialFontWeightV2.SEMIBOLD,
                lineHeightMultiplier = 1.30f,
                letterSpacingEm = -0.015f,
            ),
            cardTitle = SpatialTextStyleTokenV2(
                fontSizeSp = 14f,
                weight = SpatialFontWeightV2.SEMIBOLD,
                lineHeightMultiplier = 1.35f,
                letterSpacingEm = -0.01f,
            ),
            body = SpatialTextStyleTokenV2(
                fontSizeSp = 13f,
                weight = SpatialFontWeightV2.REGULAR,
                lineHeightMultiplier = 1.48f,
                letterSpacingEm = 0f,
            ),
            control = SpatialTextStyleTokenV2(
                fontSizeSp = 13f,
                weight = SpatialFontWeightV2.MEDIUM,
                lineHeightMultiplier = 1.35f,
                letterSpacingEm = 0f,
            ),
            caption = SpatialTextStyleTokenV2(
                fontSizeSp = 11.5f,
                weight = SpatialFontWeightV2.REGULAR,
                lineHeightMultiplier = 1.42f,
                letterSpacingEm = 0f,
            ),
            telemetryMono = SpatialTextStyleTokenV2(
                fontSizeSp = 11f,
                weight = SpatialFontWeightV2.MEDIUM,
                lineHeightMultiplier = 1.42f,
                letterSpacingEm = -0.01f,
                usesMonospace = true,
                tabularNums = true,
            ),
        )

        val ANDROID_PICO: SpatialTypographyScaleV2 =
            REFERENCE.withMinimumFontSizeSp(SpatialOpticalOverridesV2.PICO_MIN_READABLE_FONT_SP)
    }
}

data class SpatialSpacingTokensV2(
    val inlineIconTextDp: Int,
    val siblingControlsDp: Int,
    val bentoGridGapDp: Int,
    val bentoGridGapMobileDp: Int,
    val cardPadSmDp: Int,
    val cardPadLgDp: Int,
    val sectionGapDp: Int,
    val scaleDp: List<Int>,
) {
    init {
        require(
            listOf(
                inlineIconTextDp,
                siblingControlsDp,
                bentoGridGapDp,
                bentoGridGapMobileDp,
                cardPadSmDp,
                cardPadLgDp,
                sectionGapDp,
            ).all { it >= 0 },
        ) { "Spacing tokens must not be negative" }
        require(scaleDp.isNotEmpty() && scaleDp.all { it > 0 }) {
            "Spacing scale must contain positive values"
        }
    }

    companion object {
        val REFERENCE = SpatialSpacingTokensV2(
            inlineIconTextDp = 6,
            siblingControlsDp = 8,
            bentoGridGapDp = 12,
            bentoGridGapMobileDp = 10,
            cardPadSmDp = 14,
            cardPadLgDp = 18,
            sectionGapDp = 18,
            scaleDp = listOf(4, 8, 12, 16, 20, 24, 32, 48),
        )
    }
}

data class SpatialRadiusTokensV2(
    val cardSmDp: Int,
    val cardMdDp: Int,
    val cardLgDp: Int,
    val cardPillDp: Int,
    val controlXsDp: Int,
    val controlSmDp: Int,
    val controlMdDp: Int,
    val controlLgDp: Int,
    val hudOverlayDp: Int,
) {
    init {
        require(
            listOf(
                cardSmDp,
                cardMdDp,
                cardLgDp,
                cardPillDp,
                controlXsDp,
                controlSmDp,
                controlMdDp,
                controlLgDp,
                hudOverlayDp,
            ).all { it >= 0 },
        ) { "Radius tokens must not be negative" }
    }

    companion object {
        val REFERENCE = SpatialRadiusTokensV2(
            cardSmDp = 8,
            cardMdDp = 14,
            cardLgDp = 18,
            cardPillDp = 9999,
            controlXsDp = 999,
            controlSmDp = 7,
            controlMdDp = 9,
            controlLgDp = 11,
            hudOverlayDp = 14,
        )
    }
}

enum class SpatialControlSizeV2(val key: String) {
    XS("xs"),
    SM("sm"),
    MD("md"),
    LG("lg"),
}

data class SpatialControlTokensV2(
    val size: SpatialControlSizeV2,
    val heightDp: Int,
    val mobileHeightDp: Int,
    val fontSizeSp: Float,
    val iconSizePx: Int,
    val horizontalPaddingDp: Int,
    val cornerRadiusDp: Int,
) {
    init {
        require(heightDp > 0 && mobileHeightDp > 0) { "Control heights must be positive" }
        require(fontSizeSp.isFinite() && fontSizeSp > 0f) { "Control font size must be positive" }
        require(horizontalPaddingDp >= 0 && cornerRadiusDp >= 0) {
            "Control padding and radius must not be negative"
        }
        SpatialIconTokensV2.requireDisplaySizePx(iconSizePx)
    }

    val androidPicoFontSizeSp: Float
        get() = SpatialOpticalOverridesV2.androidPicoFontSizeSp(fontSizeSp)
}

object SpatialControlScaleV2 {
    val XS = SpatialControlTokensV2(
        size = SpatialControlSizeV2.XS,
        heightDp = 22,
        mobileHeightDp = 22,
        fontSizeSp = 11f,
        iconSizePx = 12,
        horizontalPaddingDp = 8,
        cornerRadiusDp = 999,
    )
    val SM = SpatialControlTokensV2(
        size = SpatialControlSizeV2.SM,
        heightDp = 28,
        mobileHeightDp = 32,
        fontSizeSp = 12f,
        iconSizePx = 14,
        horizontalPaddingDp = 10,
        cornerRadiusDp = 7,
    )
    val MD = SpatialControlTokensV2(
        size = SpatialControlSizeV2.MD,
        heightDp = 34,
        mobileHeightDp = 38,
        fontSizeSp = 13f,
        iconSizePx = 16,
        horizontalPaddingDp = 14,
        cornerRadiusDp = 9,
    )
    val LG = SpatialControlTokensV2(
        size = SpatialControlSizeV2.LG,
        heightDp = 40,
        mobileHeightDp = 48,
        fontSizeSp = 14f,
        iconSizePx = 17,
        horizontalPaddingDp = 16,
        cornerRadiusDp = 11,
    )

    val ALL: List<SpatialControlTokensV2> = listOf(XS, SM, MD, LG)

    val ANDROID_PICO_ALL: List<SpatialControlTokensV2> = ALL.map { control ->
        control.copy(fontSizeSp = control.androidPicoFontSizeSp)
    }

    fun forSize(size: SpatialControlSizeV2): SpatialControlTokensV2 =
        ALL.first { it.size == size }
}

data class SpatialLayoutTokensV2(
    val titlebarHeightPx: Int,
    val pcSidebarWidthPx: Int,
    val pcInspectorWidthPx: Int,
    val pcWorkbenchColumns: Int,
    val previewAspectRatio: String,
    val safetyOrbSizePt: Int,
    val mobileSettingRowMinHeightPx: Int,
    val mobilePrimaryCtaHeightPx: Int,
    val mobileFloatingTabHeightPx: Int,
) {
    init {
        require(
            listOf(
                titlebarHeightPx,
                pcSidebarWidthPx,
                pcInspectorWidthPx,
                pcWorkbenchColumns,
                safetyOrbSizePt,
                mobileSettingRowMinHeightPx,
                mobilePrimaryCtaHeightPx,
                mobileFloatingTabHeightPx,
            ).all { it > 0 },
        ) { "Layout dimensions must be positive" }
        require(previewAspectRatio.isNotBlank()) { "Preview aspect ratio must not be blank" }
    }

    companion object {
        val REFERENCE = SpatialLayoutTokensV2(
            titlebarHeightPx = 36,
            pcSidebarWidthPx = 190,
            pcInspectorWidthPx = 252,
            pcWorkbenchColumns = 2,
            previewAspectRatio = "16 / 9.5",
            safetyOrbSizePt = 46,
            mobileSettingRowMinHeightPx = 50,
            mobilePrimaryCtaHeightPx = 48,
            mobileFloatingTabHeightPx = 56,
        )
    }
}

data class SpatialCubicBezierV2(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
) {
    init {
        require(listOf(x1, y1, x2, y2).all { it.isFinite() }) {
            "Cubic-bezier coordinates must be finite"
        }
        require(x1 in 0f..1f && x2 in 0f..1f) {
            "Cubic-bezier x coordinates must be within 0..1"
        }
    }

    val coordinates: List<Float>
        get() = listOf(x1, y1, x2, y2)

    companion object {
        val STANDARD = SpatialCubicBezierV2(x1 = 0.2f, y1 = 0f, x2 = 0f, y2 = 1f)
    }
}

data class SpatialSpringTokensV2(
    val damping: Float,
    val stiffness: Float,
    val mass: Float,
) {
    init {
        require(listOf(damping, stiffness, mass).all { it.isFinite() && it > 0f }) {
            "Spring parameters must be finite and positive"
        }
    }
}

enum class SpatialMotionPreferenceV2 {
    STANDARD,
    REDUCED,
}

enum class SpatialMotionTierV2 {
    FAST,
    BASE,
}

data class SpatialResolvedMotionV2(
    val fastMs: Int,
    val baseMs: Int,
    val springsDisabled: Boolean,
    val reducedMotion: Boolean,
    val picoCompositorEyeGazeLatencyMs: Int,
) {
    fun durationMs(tier: SpatialMotionTierV2): Int = when (tier) {
        SpatialMotionTierV2.FAST -> fastMs
        SpatialMotionTierV2.BASE -> baseMs
    }
}

data class SpatialMotionTokensV2(
    val fastMs: Int,
    val baseMs: Int,
    val easing: SpatialCubicBezierV2,
    val springSnappy: SpatialSpringTokensV2,
    val springGentle: SpatialSpringTokensV2,
    val picoCompositorEyeGazeLatencyMs: Int,
) {
    init {
        require(fastMs > 0 && baseMs > 0) { "Motion durations must be positive" }
        require(picoCompositorEyeGazeLatencyMs >= 0) { "Eye-gaze latency must not be negative" }
    }

    fun resolve(preference: SpatialMotionPreferenceV2): SpatialResolvedMotionV2 =
        when (preference) {
            SpatialMotionPreferenceV2.STANDARD -> SpatialResolvedMotionV2(
                fastMs = fastMs,
                baseMs = baseMs,
                springsDisabled = false,
                reducedMotion = false,
                picoCompositorEyeGazeLatencyMs = picoCompositorEyeGazeLatencyMs,
            )

            SpatialMotionPreferenceV2.REDUCED -> SpatialResolvedMotionV2(
                fastMs = 0,
                baseMs = 0,
                springsDisabled = true,
                reducedMotion = true,
                picoCompositorEyeGazeLatencyMs = picoCompositorEyeGazeLatencyMs,
            )
        }

    fun effectiveDurationMs(
        tier: SpatialMotionTierV2,
        reducedMotion: Boolean,
    ): Int = resolve(
        if (reducedMotion) SpatialMotionPreferenceV2.REDUCED else SpatialMotionPreferenceV2.STANDARD,
    ).durationMs(tier)

    companion object {
        val REFERENCE = SpatialMotionTokensV2(
            fastMs = 150,
            baseMs = 220,
            easing = SpatialCubicBezierV2.STANDARD,
            springSnappy = SpatialSpringTokensV2(damping = 26f, stiffness = 320f, mass = 0.9f),
            springGentle = SpatialSpringTokensV2(damping = 24f, stiffness = 220f, mass = 1.0f),
            picoCompositorEyeGazeLatencyMs = 16,
        )
    }
}

sealed interface SpatialIconResolutionV2 {
    val requestedName: String

    data class Available(
        override val requestedName: String,
    ) : SpatialIconResolutionV2

    data class Missing(
        override val requestedName: String,
        val fallbackIconName: String,
        val warningCode: String,
        val emitWarning: Boolean,
    ) : SpatialIconResolutionV2
}

/**
 * Phosphor Regular v2.1.1 contract only. Resource generation and fetching are intentionally
 * out of scope for WP-01; WP-02A consumes this frozen version, names and fallback policy offline.
 */
object SpatialIconTokensV2 {
    const val LIBRARY_NAME = "Phosphor Icons Regular"
    const val VERSION = "2.1.1"
    const val WEIGHT = "regular"
    const val VIEW_BOX = "0 0 256 256"
    const val PACKAGE_URL = "https://registry.npmjs.org/@phosphor-icons/web/-/web-2.1.1.tgz"
    const val LICENSE_ID = "MIT"
    const val LICENSE_COPYRIGHT = "Copyright (c) 2020-2021 Phosphor Icons"
    const val UPSTREAM_SOURCE_COMMIT = "6627c9e80a33c16e87f80db86dc187a289414219"

    /**
     * Verified SHA-256 of the upstream embedded `Phosphor.ttf` reference asset. This is not a
     * verified npm tarball digest; no such digest was published by the verified upstream snapshot.
     */
    const val REFERENCE_FONT_SHA256 =
        "06B91E022B7EE899A63EFCED879392A74F0BACBDA54E4467E9F663220D173A10"

    val VERIFIED_PACKAGE_TARBALL_SHA256: String? = null

    val JSON_DECLARED_DISPLAY_SIZES_PX: List<Int> = listOf(12, 14, 16, 18, 19)

    /**
     * Union of JSON `iconLibrary.sizesPx` and the control/token scale (LG icon 17px).
     */
    val ALLOWED_DISPLAY_SIZES_PX: List<Int> = listOf(12, 14, 16, 17, 18, 19)

    val FORBIDDEN_USAGES: List<String> = listOf(
        "emoji",
        "lucide",
        "raw-unicode-symbols",
        "mixed-stroke-weights",
    )

    /**
     * Explicit allowlist for icon source usage. A source must be one of these normalized values;
     * the forbidden list above is retained only for upstream parity/documentation.
     */
    val ALLOWED_SOURCE_USAGES: List<String> = listOf("phosphor-regular-svg")

    val ICON_NAMES: List<String> = listOf(
        "squares-four",
        "broadcast",
        "terminal-window",
        "gear-six",
        "monitor",
        "desktop",
        "laptop",
        "shield-check",
        "sliders-horizontal",
        "speaker-high",
        "speaker-slash",
        "eye-slash",
        "plugs-connected",
        "arrows-left-right",
        "folder-simple",
        "plus",
        "plus-circle",
        "sun",
        "moon",
        "arrows-out",
        "minus",
        "square",
        "corners-in",
        "x",
        "sparkle",
        "magnifying-glass",
        "arrows-clockwise",
        "copy",
        "power",
        "arrow-left",
        "trash",
        "pencil-simple",
        "play",
        "stop",
        "wifi-high",
        "clock-counter-clockwise",
        "dots-three",
        "check-circle",
        "warning-circle",
        "info",
        "caret-right",
        "link",
        "globe",
        "lock-simple",
        "plug",
        "list-bullets",
        "arrow-square-out",
        "arrows-in-simple",
        "arrow-right",
        "file",
        "upload-simple",
        "download-simple",
        "house",
        "folder-plus",
        "qr-code",
        "scan",
        "share-network",
        "clipboard-text",
        "device-mobile",
    )

    const val MISSING_ICON_FALLBACK = "warning-circle"
    const val MISSING_ICON_WARNING_CODE = "SPATIAL_ICON_MISSING_FALLBACK"

    private val ICON_NAME_SET: Set<String> = ICON_NAMES.toSet()

    fun resolve(requestedName: String): SpatialIconResolutionV2 =
        if (requestedName in ICON_NAME_SET) {
            SpatialIconResolutionV2.Available(requestedName)
        } else {
            SpatialIconResolutionV2.Missing(
                requestedName = requestedName,
                fallbackIconName = MISSING_ICON_FALLBACK,
                warningCode = MISSING_ICON_WARNING_CODE,
                emitWarning = true,
            )
        }

    fun requireDisplaySizePx(sizePx: Int): Int {
        require(sizePx in ALLOWED_DISPLAY_SIZES_PX) {
            "Unsupported icon display size ${sizePx}px; allowed: $ALLOWED_DISPLAY_SIZES_PX"
        }
        return sizePx
    }

    fun requireAllowedSourceUsage(source: String): String {
        val normalized = source.trim().lowercase(Locale.ROOT)
        require(normalized.isNotEmpty()) { "Icon source usage must not be blank" }
        require(normalized in ALLOWED_SOURCE_USAGES) {
            "Unsupported icon source usage: $normalized; allowed: $ALLOWED_SOURCE_USAGES"
        }
        return normalized
    }
}

enum class SpatialRoleDomainV2(val wireName: String) {
    VIEWER("viewer"),
    HOST("host"),
    APP("app"),
    DIAGNOSTICS("diagnostics"),
}

enum class SpatialQualityPresetV2(val wireName: String) {
    SMOOTH("Smooth"),
    CODING_SHARP("CodingSharp"),
    BANDWIDTH_SAVER("BandwidthSaver"),
    ;

    companion object {
        fun fromWire(wireName: String): SpatialQualityPresetV2 =
            entries.firstOrNull { it.wireName == wireName }
                ?: throw IllegalArgumentException("Unsupported quality_preset: $wireName")
    }
}

enum class SpatialDisplayScaleModeV2(val wireName: String) {
    FIT("fit"),
    ACTUAL("actual"),
    STRETCH("stretch"),
    ;

    companion object {
        fun fromWire(wireName: String): SpatialDisplayScaleModeV2 =
            entries.firstOrNull { it.wireName == wireName }
                ?: throw IllegalArgumentException("Unsupported display_scale_mode: $wireName")
    }
}

/**
 * Host-owned defaults used only as the inheritance baseline for Viewer override resolution.
 * Implementing this contract does not grant the Controller any permission to mutate the Host.
 */
data class SpatialHostViewerDefaultsV2(
    val qualityPreset: SpatialQualityPresetV2,
    val targetFps: Int,
    val displayScaleMode: SpatialDisplayScaleModeV2,
    val enableAudio: Boolean,
    val enableClipboardSync: Boolean,
    val privacyScreen: Boolean,
    val viewOnly: Boolean,
) {
    init {
        require(targetFps in SpatialPerHostViewerOverridesV2.MIN_TARGET_FPS..SpatialPerHostViewerOverridesV2.MAX_TARGET_FPS) {
            "Host default target_fps must be within 15..240"
        }
    }
}

/**
 * Resolved Viewer-side session settings. This is a newly allocated value object; resolving it
 * never writes back into a Host defaults object or any remote Host configuration store.
 */
data class SpatialEffectiveViewerConfigV2(
    val qualityPreset: SpatialQualityPresetV2,
    val targetFps: Int,
    val displayScaleMode: SpatialDisplayScaleModeV2,
    val enableAudio: Boolean,
    val enableClipboardSync: Boolean,
    val privacyScreen: Boolean,
    val viewOnly: Boolean,
)

/**
 * Controller-side per-host Viewer overrides. Mirrors the upstream seven-field contract, where
 * every field is nullable and `null` inherits the Host's own default (the first connection
 * therefore honors Host defaults). Non-null values override only this Controller/Viewer session
 * for this host; the contract never mutates the remote Host's default configuration.
 *
 * The record is serialized with camelCase names by default. Use [toWireMap] / [fromWireMap] or
 * [encodeWireJson] / [decodeWireJson] where the upstream snake_case wire names or stable JSON
 * payload are required.
 */
data class SpatialPerHostViewerOverridesV2(
    val qualityPreset: SpatialQualityPresetV2? = null,
    val targetFps: Int? = null,
    val displayScaleMode: SpatialDisplayScaleModeV2? = null,
    val enableAudio: Boolean? = null,
    val enableClipboardSync: Boolean? = null,
    val privacyScreen: Boolean? = null,
    val viewOnly: Boolean? = null,
) {
    init {
        require(targetFps == null || targetFps in MIN_TARGET_FPS..MAX_TARGET_FPS) {
            "target_fps must be an integer within 15..240 when overridden"
        }
    }

    fun hasAnyOverride(): Boolean =
        qualityPreset != null ||
            targetFps != null ||
            displayScaleMode != null ||
            enableAudio != null ||
            enableClipboardSync != null ||
            privacyScreen != null ||
            viewOnly != null

    /**
     * Resolve the effective Viewer settings for this Controller/host pair. `null` fields inherit
     * [hostDefaults]; non-null fields override only this session. [hostDefaults] is read-only and
     * the returned object is a distinct value, so callers cannot mutate the Host defaults.
     */
    fun resolveAgainst(hostDefaults: SpatialHostViewerDefaultsV2): SpatialEffectiveViewerConfigV2 =
        SpatialEffectiveViewerConfigV2(
            qualityPreset = qualityPreset ?: hostDefaults.qualityPreset,
            targetFps = targetFps ?: hostDefaults.targetFps,
            displayScaleMode = displayScaleMode ?: hostDefaults.displayScaleMode,
            enableAudio = enableAudio ?: hostDefaults.enableAudio,
            enableClipboardSync = enableClipboardSync ?: hostDefaults.enableClipboardSync,
            privacyScreen = privacyScreen ?: hostDefaults.privacyScreen,
            viewOnly = viewOnly ?: hostDefaults.viewOnly,
        )

    /**
     * Returns a cleaned override record. Explicit `null` values are canonically omitted from JSON
     * payloads, preserving the upstream nullable/optional object semantics.
     */
    fun normalized(): SpatialPerHostViewerOverridesV2 = copy()

    fun toWireMap(): Map<String, Any> = buildMap {
        qualityPreset?.let { put("quality_preset", it.wireName) }
        targetFps?.let { put("target_fps", it) }
        displayScaleMode?.let { put("display_scale_mode", it.wireName) }
        enableAudio?.let { put("enable_audio", it) }
        enableClipboardSync?.let { put("enable_clipboard_sync", it) }
        privacyScreen?.let { put("privacy_screen", it) }
        viewOnly?.let { put("view_only", it) }
    }

    fun encodeWireJson(): String {
        val fields = toWireMap().map { (key, value) ->
            when (value) {
                is String -> "\"${escapeJsonString(key)}\":\"${escapeJsonString(value)}\""
                is Int -> "\"${escapeJsonString(key)}\":$value"
                is Boolean -> "\"${escapeJsonString(key)}\":$value"
                else -> throw IllegalStateException("Unsupported override value type: ${value::class}")
            }
        }
        return fields.joinToString(prefix = "{", postfix = "}", separator = ",")
    }

    companion object {
        const val CONTROLLER_SIDE_ONLY = true
        const val MUTATES_REMOTE_HOST_DEFAULTS = false
        const val PERSISTS_ON_CONTROLLER_LOCAL_DEVICE = true
        const val WRITES_SESSION_LOG = false
        const val WRITES_CREDENTIALS = false
        const val MIN_TARGET_FPS = 15
        const val MAX_TARGET_FPS = 240

        val ROLE_DOMAIN: SpatialRoleDomainV2 = SpatialRoleDomainV2.VIEWER

        val FIELD_NAMES: List<String> = listOf(
            "quality_preset",
            "target_fps",
            "display_scale_mode",
            "enable_audio",
            "enable_clipboard_sync",
            "privacy_screen",
            "view_only",
        )

        val EMPTY: SpatialPerHostViewerOverridesV2 = SpatialPerHostViewerOverridesV2()

        /**
         * Parse the stable snake_case wire object. Unknown keys are rejected to prevent silent
         * forward-compatibility or privilege-escalation surprises in persisted Controller state.
         * `null` values are accepted and mean inherit-from-Host; `target_fps` must be an integer
         * in 15..240 and enums must use exact wire spellings.
         */
        fun fromWireMap(raw: Map<String, Any?>): SpatialPerHostViewerOverridesV2 {
            val unknown = raw.keys - FIELD_NAMES.toSet()
            require(unknown.isEmpty()) { "Unsupported PerHostViewerOverrides fields: $unknown" }
            fun string(key: String): String? {
                val value = raw[key] ?: return null
                require(value is String) { "$key must be a string or null" }
                return value
            }
            fun bool(key: String): Boolean? {
                val value = raw[key] ?: return null
                require(value is Boolean) { "$key must be a boolean or null" }
                return value
            }
            fun int(key: String): Int? {
                val value = raw[key] ?: return null
                val intValue = when (value) {
                    is Int -> value
                    is Long -> {
                        require(value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
                            "$key is outside Int range"
                        }
                        value.toInt()
                    }
                    else -> throw IllegalArgumentException("$key must be an integer or null")
                }
                require(intValue in MIN_TARGET_FPS..MAX_TARGET_FPS) {
                    "target_fps must be within 15..240"
                }
                return intValue
            }
            return SpatialPerHostViewerOverridesV2(
                qualityPreset = string("quality_preset")?.let { SpatialQualityPresetV2.fromWire(it) },
                targetFps = int("target_fps"),
                displayScaleMode = string("display_scale_mode")?.let { SpatialDisplayScaleModeV2.fromWire(it) },
                enableAudio = bool("enable_audio"),
                enableClipboardSync = bool("enable_clipboard_sync"),
                privacyScreen = bool("privacy_screen"),
                viewOnly = bool("view_only"),
            )
        }

        /**
         * Decode the stable JSON object emitted by [encodeWireJson] by reusing
         * [SpatialMiniJsonParser]. Rejects non-objects, duplicate keys, trailing data, invalid
         * numbers, unknown fields, and non-flat/unsupported field types.
         */
        fun decodeWireJson(json: String): SpatialPerHostViewerOverridesV2 {
            val parsed = SpatialMiniJsonParser(json).parse()
            require(parsed is Map<*, *>) { "PerHostViewerOverrides JSON must be an object" }
            val raw = linkedMapOf<String, Any?>()
            parsed.forEach { (key, value) ->
                require(key is String) { "PerHostViewerOverrides JSON keys must be strings" }
                raw[key] = value
            }
            return fromWireMap(raw)
        }

        private fun escapeJsonString(value: String): String = buildString {
            value.forEach { ch ->
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> {
                        require(ch.code >= 0x20) { "Control characters must be escaped in JSON" }
                        append(ch)
                    }
                }
            }
        }
    }
}

/**
 * Compatibility/spec name for the controller-side per-host Viewer override contract.
 */
typealias PerHostViewerOverrides = SpatialPerHostViewerOverridesV2

enum class SpatialTelemetryFieldV2 {
    PATH,
    DELIVERY,
    CODEC,
    RTT,
    FPS,
    BITRATE,
    DECODE,
    LOSS,
    FEC,
}

enum class SpatialHudCompositionModeV2 {
    NATIVE_COMPOSE_OVERLAY,
}

enum class SpatialHudInputPolicyV2 {
    PASS_THROUGH_TO_UNDERLYING_LAYER,
}

data class SpatialHudContractV2(
    val compositionMode: SpatialHudCompositionModeV2 = SpatialHudCompositionModeV2.NATIVE_COMPOSE_OVERLAY,
    val inputPolicy: SpatialHudInputPolicyV2 = SpatialHudInputPolicyV2.PASS_THROUGH_TO_UNDERLYING_LAYER,
    val pointerEventsNoneEquivalent: Boolean = true,
    val capturesPointerInput: Boolean = false,
    val focusable: Boolean = false,
    val exposesSemanticsNode: Boolean = false,
    val forbiddenModifierNames: Set<String> = setOf(
        "pointerInput",
        "clickable",
        "focusable",
        "semantics",
    ),
    val webViewAllowedByDefault: Boolean = false,
    val webViewRequiresAdAndChiefApproval: Boolean = true,
    val webViewMustRemainNonInteractive: Boolean = true,
    val cornerRadiusDp: Int = 14,
    val telemetryFields: List<SpatialTelemetryFieldV2> = listOf(
        SpatialTelemetryFieldV2.PATH,
        SpatialTelemetryFieldV2.DELIVERY,
        SpatialTelemetryFieldV2.CODEC,
        SpatialTelemetryFieldV2.RTT,
        SpatialTelemetryFieldV2.FPS,
        SpatialTelemetryFieldV2.BITRATE,
        SpatialTelemetryFieldV2.DECODE,
        SpatialTelemetryFieldV2.LOSS,
        SpatialTelemetryFieldV2.FEC,
    ),
    val background: SpatialColorTokenV2 = SpatialAlwaysDarkTokensV2.TELEMETRY_BG,
    val monospace: Boolean = true,
    val tabularNums: Boolean = true,
    val selectableText: Boolean = false,
    val passThroughEventKinds: Set<String> = setOf("touch", "scroll", "key"),
) {
    init {
        require(compositionMode == SpatialHudCompositionModeV2.NATIVE_COMPOSE_OVERLAY) {
            "HUD must use a native Compose overlay"
        }
        require(inputPolicy == SpatialHudInputPolicyV2.PASS_THROUGH_TO_UNDERLYING_LAYER) {
            "HUD input must pass through to the underlying layer"
        }
        require(pointerEventsNoneEquivalent) { "HUD must declare pointer-events:none equivalent" }
        require(!capturesPointerInput && !focusable && !exposesSemanticsNode) {
            "HUD must not capture pointer input, take focus, or expose a semantics node"
        }
        require(
            forbiddenModifierNames == setOf(
                "pointerInput",
                "clickable",
                "focusable",
                "semantics",
            ),
        ) { "HUD forbidden modifier contract is immutable" }
        require(
            !webViewAllowedByDefault &&
                webViewRequiresAdAndChiefApproval &&
                webViewMustRemainNonInteractive,
        ) { "HUD WebView requires AD + chief approval and must remain non-interactive" }
        require(cornerRadiusDp == 14) { "HUD overlay radius must be 14dp" }
        require(telemetryFields == SpatialTelemetryFieldV2.entries.toList()) {
            "HUD telemetry fields must contain the nine frozen fields"
        }
        require(background == SpatialAlwaysDarkTokensV2.TELEMETRY_BG) {
            "HUD background must remain always-dark telemetry background"
        }
        require(monospace && tabularNums && !selectableText) {
            "HUD telemetry must be monospace, tabular, and non-selectable"
        }
        require(passThroughEventKinds == setOf("touch", "scroll", "key")) {
            "HUD pass-through verification must cover touch, scroll, and key input"
        }
    }

    fun canEmbedWebView(adApproved: Boolean, chiefApproved: Boolean): Boolean =
        webViewRequiresAdAndChiefApproval && adApproved && chiefApproved
}

enum class SpatialSafetyOrbLayerV2 {
    HOST_WINDOW_NATIVE_TOP_MOST,
}

enum class SpatialSafetyOrbInputPolicyV2 {
    LOCAL_PHYSICAL_EXCEPT_EMERGENCY_BUTTON_ONLY,
}

enum class SpatialInputLockPolicyV2 {
    FORWARD_REMOTE_INPUT_ONLY,
}

/**
 * WP-00 safety/input contract frozen for later WP-02B/WP-05 implementation. This file defines
 * constants and invariants only; it does not implement Compose UI controls or host hooks.
 */
data class SpatialHostSafetyOrbContractV2(
    val sizePt: Int = SpatialAlwaysDarkTokensV2.SAFETY_ORB_SIZE_PT,
    val alwaysDark: Boolean = true,
    val background: SpatialColorTokenV2 = SpatialAlwaysDarkTokensV2.SAFETY_ORB_BG,
    val outlineRecipe: String = "border-emerald-400/60",
    val layer: SpatialSafetyOrbLayerV2 = SpatialSafetyOrbLayerV2.HOST_WINDOW_NATIVE_TOP_MOST,
    val inputPolicy: SpatialSafetyOrbInputPolicyV2 =
        SpatialSafetyOrbInputPolicyV2.LOCAL_PHYSICAL_EXCEPT_EMERGENCY_BUTTON_ONLY,
    val localFirstHitTarget: Boolean = true,
    val remoteMayDisable: Boolean = false,
    val remoteMayClick: Boolean = false,
    val emergencyButtonAlwaysLocal: Boolean = true,
    val emergencyAccessibleWhileInputLocked: Boolean = true,
    val emergencyClickDisconnectsImmediately: Boolean = true,
    val emergencyClickReleasesAllInputAndCapture: Boolean = true,
    val edgeSnapMarginDp: Int = 8,
    val supportsDragRecall: Boolean = true,
    val inputLockPolicy: SpatialInputLockPolicyV2 =
        SpatialInputLockPolicyV2.FORWARD_REMOTE_INPUT_ONLY,
    val systemLevelUnescapableInputLockAllowed: Boolean = false,
    val localCursorFreeInsideViewer: Boolean = true,
    val localEmergencyShortcutAlwaysIntercepted: Boolean = true,
    val localEscapeHoldMs: Int = 1000,
    val picoControllerEmergencyChordAlwaysLocal: Boolean = true,
) {
    init {
        require(sizePt == 46) { "Host Safety Orb must be 46pt" }
        require(alwaysDark && background == SpatialAlwaysDarkTokensV2.SAFETY_ORB_BG) {
            "Host Safety Orb must remain always-dark"
        }
        require(outlineRecipe == "border-emerald-400/60") {
            "Host Safety Orb outline recipe must remain emerald-400/60"
        }
        require(layer == SpatialSafetyOrbLayerV2.HOST_WINDOW_NATIVE_TOP_MOST) {
            "Host Safety Orb must be a native top-most host-window layer"
        }
        require(
            inputPolicy ==
                SpatialSafetyOrbInputPolicyV2.LOCAL_PHYSICAL_EXCEPT_EMERGENCY_BUTTON_ONLY,
        ) { "Host Safety Orb must isolate all input except its local emergency button" }
        require(localFirstHitTarget && !remoteMayDisable && !remoteMayClick) {
            "Host Safety Orb must be local-first and non-disableable/non-clickable remotely"
        }
        require(
            emergencyButtonAlwaysLocal &&
                emergencyAccessibleWhileInputLocked &&
                emergencyClickDisconnectsImmediately &&
                emergencyClickReleasesAllInputAndCapture,
        ) {
            "Emergency disconnect must be locally reachable and release all input/capture"
        }
        require(edgeSnapMarginDp == 8 && supportsDragRecall) {
            "Host Safety Orb requires an 8dp edge snap margin and drag recall"
        }
        require(
            inputLockPolicy == SpatialInputLockPolicyV2.FORWARD_REMOTE_INPUT_ONLY &&
                !systemLevelUnescapableInputLockAllowed,
        ) { "Input lock may forward remote input only and must never create an inescapable OS lock" }
        require(
            localCursorFreeInsideViewer &&
                localEmergencyShortcutAlwaysIntercepted &&
                localEscapeHoldMs == 1000 &&
                picoControllerEmergencyChordAlwaysLocal,
        ) {
            "Local cursor freedom, Escape-1s and PICO controller emergency shortcut must stay local"
        }
    }
}

/**
 * Pure dp/px conversion helpers for the 4dp logical grid and device-pixel borders.
 */
object SpatialGridV2 {
    const val LOGICAL_GRID_DP = 4f
    const val MIN_STROKE_WIDTH_PX = 1f

    private fun decimal(value: Float): BigDecimal = BigDecimal(value.toString())

    fun roundHalfUpToDevicePx(valuePx: Float): Int {
        require(valuePx.isFinite() && valuePx >= 0f) {
            "Pixel value must be finite and non-negative"
        }
        return decimal(valuePx).setScale(0, RoundingMode.HALF_UP).toInt()
    }

    fun dpToDevicePx(dp: Float, density: Float): Int {
        require(dp.isFinite() && dp >= 0f) { "dp must be finite and non-negative" }
        require(density.isFinite() && density > 0f) { "density must be finite and positive" }
        return (decimal(dp) * decimal(density)).setScale(0, RoundingMode.HALF_UP).toInt()
    }

    /**
     * Equivalent to round-half-up(4 * density), computed with decimal-aware multiplication.
     */
    fun gridStepDevicePx(density: Float): Int {
        require(density.isFinite() && density > 0f) { "density must be finite and positive" }
        return (decimal(LOGICAL_GRID_DP) * decimal(density))
            .setScale(0, RoundingMode.HALF_UP)
            .toInt()
    }

    fun strokeWidthPx(logicalStrokeDp: Float, density: Float): Int {
        require(logicalStrokeDp.isFinite() && logicalStrokeDp > 0f) {
            "Logical stroke width must be finite and positive"
        }
        return maxOf(1, dpToDevicePx(logicalStrokeDp, density))
    }
}

private fun darkColorTokens(): SpatialColorTokensV2 = SpatialColorTokensV2(
    bg = colorToken("#0A0E17"),
    surface = colorToken("rgba(22, 29, 44, 0.74)"),
    surfaceWarm = colorToken("rgba(34, 44, 66, 0.68)"),
    fg = colorToken("#F4F7FC"),
    fg2 = colorToken("#C7D2E3"),
    muted = colorToken("#8494AD"),
    meta = colorToken("#5D6D86"),
    border = colorToken("rgba(255, 255, 255, 0.11)"),
    borderSoft = colorToken("rgba(255, 255, 255, 0.06)"),
    accent = colorToken("#3B82F6"),
    accentCyan = colorToken("#38BDF8"),
    aiAccent = colorToken("#818CF8"),
    success = colorToken("#34D399"),
    warn = colorToken("#FBBF24"),
    danger = colorToken("#FB7185"),
)

private fun lightColorTokens(): SpatialColorTokensV2 = SpatialColorTokensV2(
    bg = colorToken("#F3F6FB"),
    surface = colorToken("rgba(255, 255, 255, 0.88)"),
    surfaceWarm = colorToken("rgba(235, 241, 250, 0.85)"),
    fg = colorToken("#0F172A"),
    fg2 = colorToken("#334155"),
    muted = colorToken("#64748B"),
    meta = colorToken("#94A3B8"),
    border = colorToken("rgba(15, 23, 42, 0.09)"),
    borderSoft = colorToken("rgba(15, 23, 42, 0.05)"),
    accent = colorToken("#2563EB"),
    accentCyan = colorToken("#0EA5E9"),
    aiAccent = colorToken("#6366F1"),
    success = colorToken("#16A34A"),
    warn = colorToken("#D97706"),
    danger = colorToken("#DC2626"),
)

/**
 * Single source of truth for AetherDesk Unified Design System v2.0 tokens in spatial-core.
 */
object SpatialDesignTokensV2 {
    const val SCHEMA_VERSION = "2.0.0"
    const val UPSTREAM_SOURCE_COMMIT = "6627c9e80a33c16e87f80db86dc187a289414219"
    const val UPSTREAM_TOKENS_JSON_SHA256 =
        "E064AC5FD228626EAA00893B815EAF2F2666779B67F9A30517B9753D88F0027E"
    const val UPSTREAM_TOKENS_CSS_SHA256 =
        "72B585609036506750D84D2BD88D608B23A236F1C73E452E1F0F31404DFFCE7F"
    const val UPSTREAM_ICONS_RS_SHA256 =
        "699D07F2E3FD3ACB834B605ABFE360B0875940EAFFA32AA2AAA6BCA3AA600AAF"
    const val UPSTREAM_TOKENS_INDEX_TS_SHA256 =
        "B5F23D35C09353D65836B07197FABD9C0E90462A04E6723A0BD1EE1248B36BE8"
    const val UPSTREAM_CONTRACTS_CONFIG_TS_SHA256 =
        "7280A13FB525A9EA22A4051619A5B3F2BB93D1A5100A5BFD6E15E15F46547B76"

    val defaultTheme: SpatialDesignThemeV2 = SpatialDesignThemeV2.DEFAULT

    val dark: SpatialThemeTokensV2 = SpatialThemeTokensV2(
        theme = SpatialDesignThemeV2.SPATIAL_DARK,
        colors = darkColorTokens(),
    )
    val light: SpatialThemeTokensV2 = SpatialThemeTokensV2(
        theme = SpatialDesignThemeV2.PORCELAIN_LIGHT,
        colors = lightColorTokens(),
    )
    val themes: List<SpatialThemeTokensV2> = listOf(dark, light)
    val defaultTokens: SpatialThemeTokensV2 = dark

    val alwaysDark: SpatialAlwaysDarkSurfacesV2 = SpatialAlwaysDarkTokensV2.SURFACES
    val typography: SpatialTypographyScaleV2 = SpatialTypographyScaleV2.REFERENCE
    val typographyAndroidPico: SpatialTypographyScaleV2 = SpatialTypographyScaleV2.ANDROID_PICO
    val fontFamilies: SpatialFontFamiliesV2 = SpatialFontFamiliesV2.REFERENCE
    val weights: List<Int> = SpatialWeightsV2.ALLOWED
    val spacing: SpatialSpacingTokensV2 = SpatialSpacingTokensV2.REFERENCE
    val radii: SpatialRadiusTokensV2 = SpatialRadiusTokensV2.REFERENCE
    val controls: List<SpatialControlTokensV2> = SpatialControlScaleV2.ALL
    val controlsAndroidPico: List<SpatialControlTokensV2> = SpatialControlScaleV2.ANDROID_PICO_ALL
    val layout: SpatialLayoutTokensV2 = SpatialLayoutTokensV2.REFERENCE
    val motion: SpatialMotionTokensV2 = SpatialMotionTokensV2.REFERENCE
    val roleDomains: List<SpatialRoleDomainV2> = SpatialRoleDomainV2.entries
    val roleDomainNames: List<String> = roleDomains.map { it.wireName }
    val viewerRoleDomain: SpatialRoleDomainV2 = SpatialRoleDomainV2.VIEWER
    val perHostViewerOverridesContract: SpatialPerHostViewerOverridesV2 =
        SpatialPerHostViewerOverridesV2.EMPTY
    val perHostViewerOverrideFields: List<String> =
        SpatialPerHostViewerOverridesV2.FIELD_NAMES
    val hud: SpatialHudContractV2 = SpatialHudContractV2()
    val safetyOrb: SpatialHostSafetyOrbContractV2 = SpatialHostSafetyOrbContractV2()

    /**
     * Typed projection consumed by the parity validator and regression tests. It intentionally
     * contains no mutable state and captures the same values exposed by this object.
     */
    val paritySnapshot: SpatialDesignTokenSnapshotV2 = SpatialDesignTokenSnapshotV2(
        schemaVersion = SCHEMA_VERSION,
        darkColors = dark.colors,
        lightColors = light.colors,
        alwaysDark = alwaysDark,
        typography = typography,
        fontFamilies = fontFamilies,
        weights = weights,
        controls = controls,
        spacing = spacing,
        radii = radii,
        layout = layout,
        motion = motion,
        roleDomainNames = roleDomainNames,
        iconLibrary = SpatialIconLibrarySnapshotV2(
            name = SpatialIconTokensV2.LIBRARY_NAME,
            version = SpatialIconTokensV2.VERSION,
            weight = SpatialIconTokensV2.WEIGHT,
            viewBox = SpatialIconTokensV2.VIEW_BOX,
            jsonDeclaredDisplaySizesPx = SpatialIconTokensV2.JSON_DECLARED_DISPLAY_SIZES_PX,
            allowedDisplaySizesPx = SpatialIconTokensV2.ALLOWED_DISPLAY_SIZES_PX,
            forbiddenUsages = SpatialIconTokensV2.FORBIDDEN_USAGES,
            allowedSourceUsages = SpatialIconTokensV2.ALLOWED_SOURCE_USAGES,
            iconNames = SpatialIconTokensV2.ICON_NAMES,
            fallbackIconName = SpatialIconTokensV2.MISSING_ICON_FALLBACK,
            warningCode = SpatialIconTokensV2.MISSING_ICON_WARNING_CODE,
        ),
    )

    fun themeFor(theme: SpatialDesignThemeV2): SpatialThemeTokensV2 = when (theme) {
        SpatialDesignThemeV2.SPATIAL_DARK -> dark
        SpatialDesignThemeV2.PORCELAIN_LIGHT -> light
    }

    fun typographyFor(target: SpatialOpticalTargetV2): SpatialTypographyScaleV2 = when (target) {
        SpatialOpticalTargetV2.REFERENCE -> typography
        SpatialOpticalTargetV2.ANDROID_PICO -> typographyAndroidPico
    }
}

data class SpatialIconLibrarySnapshotV2(
    val name: String,
    val version: String,
    val weight: String,
    val viewBox: String,
    val jsonDeclaredDisplaySizesPx: List<Int>,
    val allowedDisplaySizesPx: List<Int>,
    val forbiddenUsages: List<String>,
    val allowedSourceUsages: List<String>,
    val iconNames: List<String>,
    val fallbackIconName: String,
    val warningCode: String,
)

data class SpatialDesignTokenSnapshotV2(
    val schemaVersion: String,
    val darkColors: SpatialColorTokensV2,
    val lightColors: SpatialColorTokensV2,
    val alwaysDark: SpatialAlwaysDarkSurfacesV2,
    val typography: SpatialTypographyScaleV2,
    val fontFamilies: SpatialFontFamiliesV2,
    val weights: List<Int>,
    val controls: List<SpatialControlTokensV2>,
    val spacing: SpatialSpacingTokensV2,
    val radii: SpatialRadiusTokensV2,
    val layout: SpatialLayoutTokensV2,
    val motion: SpatialMotionTokensV2,
    val roleDomainNames: List<String>,
    val iconLibrary: SpatialIconLibrarySnapshotV2,
)

data class SpatialParityIssueV2(
    val path: String,
    val expected: String,
    val actual: String,
)

/**
 * Pure upstream parity checkers. WP-01 keeps the immutable upstream snapshot under
 * `src/test/resources/design-system-upstream`; these functions compare the typed kernel against
 * the real snapshot bytes without network access or any UI/resource generation.
 */
object SpatialUpstreamTokenParityV2 {
    private val colorKeys = linkedMapOf<String, (SpatialColorTokensV2) -> SpatialColorTokenV2>(
        "bg" to SpatialColorTokensV2::bg,
        "surface" to SpatialColorTokensV2::surface,
        "surfaceWarm" to SpatialColorTokensV2::surfaceWarm,
        "fg" to SpatialColorTokensV2::fg,
        "fg2" to SpatialColorTokensV2::fg2,
        "muted" to SpatialColorTokensV2::muted,
        "meta" to SpatialColorTokensV2::meta,
        "border" to SpatialColorTokensV2::border,
        "borderSoft" to SpatialColorTokensV2::borderSoft,
        "accent" to SpatialColorTokensV2::accent,
        "accentCyan" to SpatialColorTokensV2::accentCyan,
        "aiAccent" to SpatialColorTokensV2::aiAccent,
        "success" to SpatialColorTokensV2::success,
        "warn" to SpatialColorTokensV2::warn,
        "danger" to SpatialColorTokensV2::danger,
    )

    private val typographyKeys = linkedMapOf<String, (SpatialTypographyScaleV2) -> SpatialTextStyleTokenV2>(
        "pageTitle" to SpatialTypographyScaleV2::pageTitle,
        "sectionTitle" to SpatialTypographyScaleV2::sectionTitle,
        "cardTitle" to SpatialTypographyScaleV2::cardTitle,
        "body" to SpatialTypographyScaleV2::body,
        "control" to SpatialTypographyScaleV2::control,
        "caption" to SpatialTypographyScaleV2::caption,
        "telemetryMono" to SpatialTypographyScaleV2::telemetryMono,
    )

    fun compareDesignTokensJson(
        json: String,
        snapshot: SpatialDesignTokenSnapshotV2,
    ): List<SpatialParityIssueV2> {
        val root = runCatching { SpatialMiniJsonParser(json).parse() }
            .getOrElse { return listOf(SpatialParityIssueV2("json", "valid JSON", it.message ?: "invalid")) }
        if (root !is Map<*, *>) {
            return listOf(SpatialParityIssueV2("json", "object", root?.javaClass?.simpleName ?: "null"))
        }
        val issues = mutableListOf<SpatialParityIssueV2>()
        issues.compareValue("schemaVersion", snapshot.schemaVersion, root["schemaVersion"])
        val meta = root.mapValue("meta", issues) ?: return issues

        val colors = meta.mapValue("colors", issues)
        if (colors != null) {
            val dark = colors.mapValue("dark", issues)
            if (dark != null) compareColors("meta.colors.dark", snapshot.darkColors, dark, issues)
            val light = colors.mapValue("light", issues)
            if (light != null) compareColors("meta.colors.light", snapshot.lightColors, light, issues)
            val always = colors.mapValue("alwaysDarkSurfaces", issues)
            if (always != null) {
                compareColor(
                    "meta.colors.alwaysDarkSurfaces.remoteCanvasBg",
                    snapshot.alwaysDark.remoteCanvasBg,
                    always["remoteCanvasBg"],
                    issues,
                )
                compareColor(
                    "meta.colors.alwaysDarkSurfaces.telemetryBg",
                    snapshot.alwaysDark.telemetryBg,
                    always["telemetryBg"],
                    issues,
                )
                compareColor(
                    "meta.colors.alwaysDarkSurfaces.safetyOrbBg",
                    snapshot.alwaysDark.safetyOrbBg,
                    always["safetyOrbBg"],
                    issues,
                )
                issues.compareValue(
                    "meta.colors.alwaysDarkSurfaces.safetyOrbSizePt",
                    snapshot.alwaysDark.safetyOrbSizePt,
                    always["safetyOrbSizePt"],
                )
            }
        }

        val typography = meta.mapValue("typography", issues)
        if (typography != null) {
            compareFontStack(
                "meta.typography.fontSans",
                snapshot.fontFamilies.sans,
                typography["fontSans"],
                issues,
            )
            compareFontStack(
                "meta.typography.fontDisplay",
                snapshot.fontFamilies.display,
                typography["fontDisplay"],
                issues,
            )
            compareFontStack(
                "meta.typography.fontMono",
                snapshot.fontFamilies.mono,
                typography["fontMono"],
                issues,
            )
            issues.compareValue(
                "meta.typography.tabularNumsMono",
                snapshot.fontFamilies.tabularNumsMono,
                typography["tabularNumsMono"],
            )
            val scale = typography.mapValue("scale", issues)
            if (scale != null) {
                typographyKeys.forEach { (key, getter) ->
                    val raw = scale.mapValue(key, issues) ?: return@forEach
                    val token = getter(snapshot.typography)
                    val base = "meta.typography.scale.$key"
                    issues.compareNumber("$base.size", token.fontSizeSp.toDouble(), raw["size"])
                    issues.compareValue("$base.weight", token.weight.weight, raw["weight"])
                    issues.compareNumber(
                        "$base.lineHeight",
                        token.lineHeightMultiplier.toDouble(),
                        raw["lineHeight"],
                    )
                    compareLetterSpacing("$base.letterSpacing", token.letterSpacingEm, raw["letterSpacing"], issues)
                }
            }
        }

        val weights = meta.mapValue("weights", issues)
        if (weights != null) {
            compareWeightsMap("meta.weights", snapshot.weights, weights, issues)
        }

        val controls = meta.mapValue("controlScale", issues)
        if (controls != null) compareControls("meta.controlScale", snapshot.controls, controls, issues)

        val spacing = meta.mapValue("spacing", issues)
        if (spacing != null) {
            val s = snapshot.spacing
            linkedMapOf(
                "inlineIconText" to s.inlineIconTextDp,
                "siblingControls" to s.siblingControlsDp,
                "bentoGridGap" to s.bentoGridGapDp,
                "bentoGridGapMobile" to s.bentoGridGapMobileDp,
                "cardPadSm" to s.cardPadSmDp,
                "cardPadLg" to s.cardPadLgDp,
                "sectionGap" to s.sectionGapDp,
            ).forEach { (key, value) ->
                issues.compareValue("meta.spacing.$key", value, spacing[key])
            }
        }

        val radii = meta.mapValue("radii", issues)
        if (radii != null) {
            val r = snapshot.radii
            issues.compareValue("meta.radii.sm", r.cardSmDp, radii["sm"])
            issues.compareValue("meta.radii.md", r.cardMdDp, radii["md"])
            issues.compareValue("meta.radii.lg", r.cardLgDp, radii["lg"])
            issues.compareValue("meta.radii.pill", r.cardPillDp, radii["pill"])
        }

        val motion = meta.mapValue("motion", issues)
        if (motion != null) compareMotion("meta.motion", snapshot.motion, motion, issues)

        val iconLibrary = meta.mapValue("iconLibrary", issues)
        if (iconLibrary != null) {
            val i = snapshot.iconLibrary
            issues.compareValue("meta.iconLibrary.name", i.name, iconLibrary["name"])
            issues.compareValue("meta.iconLibrary.version", i.version, iconLibrary["version"])
            issues.compareValue("meta.iconLibrary.weight", i.weight, iconLibrary["weight"])
            issues.compareValue("meta.iconLibrary.viewBox", i.viewBox, iconLibrary["viewBox"])
            compareIntList(
                "meta.iconLibrary.sizesPx",
                i.jsonDeclaredDisplaySizesPx,
                iconLibrary["sizesPx"],
                issues,
            )
            compareStringList(
                "meta.iconLibrary.forbidden",
                i.forbiddenUsages,
                iconLibrary["forbidden"],
                issues,
            )
            val declaredSizes = (iconLibrary["sizesPx"] as? List<*>)
                ?.mapNotNull { value ->
                    val n = value as? Number ?: return@mapNotNull null
                    if (n is Int || (n is Long && n in Int.MIN_VALUE..Int.MAX_VALUE)) n.toInt() else null
                }
                .orEmpty()
            val lgControlIcon = ((controls?.get("lg") as? Map<*, *>)?.get("icon") as? Number)?.let { n ->
                if (n is Int || (n is Long && n in Int.MIN_VALUE..Int.MAX_VALUE)) n.toInt() else null
            }
            val derivedAllowedSizes = (declaredSizes + listOfNotNull(lgControlIcon)).distinct().sorted()
            compareIntList(
                "meta.iconLibrary.allowedDisplaySizesPx",
                i.allowedDisplaySizesPx,
                derivedAllowedSizes,
                issues,
            )
        }

        compareStringList(
            "meta.roleDomains",
            snapshot.roleDomainNames,
            meta["roleDomains"],
            issues,
        )
        return issues
    }

    fun compareTokensCss(
        css: String,
        snapshot: SpatialDesignTokenSnapshotV2,
    ): List<SpatialParityIssueV2> {
        val stripped = stripCssComments(css)
        val issues = mutableListOf<SpatialParityIssueV2>()
        val root = extractCssBlock(stripped, ":root")
            ?: return listOf(SpatialParityIssueV2("css.:root", "present", "missing"))
        val rootVars = parseCssVariables(root)
        compareCssColors("css.:root", snapshot.darkColors, rootVars, issues)
        compareCssColorVar(
            "css.--ad-remote-canvas-bg",
            snapshot.alwaysDark.remoteCanvasBg,
            rootVars["--ad-remote-canvas-bg"],
            issues,
        )
        compareCssColorVar(
            "css.--ad-telemetry-bg",
            snapshot.alwaysDark.telemetryBg,
            rootVars["--ad-telemetry-bg"],
            issues,
        )
        compareCssColorVar(
            "css.--ad-safety-orb-bg",
            snapshot.alwaysDark.safetyOrbBg,
            rootVars["--ad-safety-orb-bg"],
            issues,
        )
        compareFontStack("css.--font-display", snapshot.fontFamilies.display, rootVars["--font-display"], issues)
        compareFontStack("css.--font-body", snapshot.fontFamilies.sans, rootVars["--font-body"], issues)
        compareFontStack("css.--font-mono", snapshot.fontFamilies.mono, rootVars["--font-mono"], issues)
        issues.compareValue("css.--weight-regular", SpatialWeightsV2.REGULAR.toString(), rootVars["--weight-regular"])
        issues.compareValue("css.--weight-medium", SpatialWeightsV2.MEDIUM.toString(), rootVars["--weight-medium"])
        issues.compareValue("css.--weight-semibold", SpatialWeightsV2.SEMIBOLD.toString(), rootVars["--weight-semibold"])
        issues.compareValue("css.--motion-fast", "${snapshot.motion.fastMs}ms", rootVars["--motion-fast"])
        issues.compareValue("css.--motion-base", "${snapshot.motion.baseMs}ms", rootVars["--motion-base"])
        compareCubicBezier(
            "css.--ease-standard",
            snapshot.motion.easing.coordinates,
            rootVars["--ease-standard"],
            issues,
        )
        val scale = snapshot.spacing.scaleDp
        val scaleNames = listOf("--space-1", "--space-2", "--space-3", "--space-4", "--space-5", "--space-6", "--space-8", "--space-12")
        scale.forEachIndexed { index, value ->
            val name = scaleNames.getOrNull(index)
            if (name != null) issues.compareValue("css.$name", "${value}px", rootVars[name])
        }
        val s = snapshot.spacing
        issues.compareValue("css.--gap-inline", "${s.inlineIconTextDp}px", rootVars["--gap-inline"])
        issues.compareValue("css.--gap-control", "${s.siblingControlsDp}px", rootVars["--gap-control"])
        issues.compareValue("css.--gap-grid", "${s.bentoGridGapDp}px", rootVars["--gap-grid"])
        issues.compareValue("css.--gap-grid-mobile", "${s.bentoGridGapMobileDp}px", rootVars["--gap-grid-mobile"])
        issues.compareValue("css.--pad-card-sm", "${s.cardPadSmDp}px", rootVars["--pad-card-sm"])
        issues.compareValue("css.--pad-card-lg", "${s.cardPadLgDp}px", rootVars["--pad-card-lg"])
        issues.compareValue("css.--gap-section", "${s.sectionGapDp}px", rootVars["--gap-section"])
        val controlsBySize = snapshot.controls.associateBy { it.size }
        controlsBySize[SpatialControlSizeV2.XS]?.let {
            issues.compareValue("css.--ctrl-h-xs", "${it.heightDp}px", rootVars["--ctrl-h-xs"])
        }
        controlsBySize[SpatialControlSizeV2.SM]?.let {
            issues.compareValue("css.--ctrl-h-sm", "${it.heightDp}px", rootVars["--ctrl-h-sm"])
        }
        controlsBySize[SpatialControlSizeV2.MD]?.let {
            issues.compareValue("css.--ctrl-h-md", "${it.heightDp}px", rootVars["--ctrl-h-md"])
        }
        controlsBySize[SpatialControlSizeV2.LG]?.let {
            issues.compareValue("css.--ctrl-h-lg", "${it.heightDp}px", rootVars["--ctrl-h-lg"])
            issues.compareValue("css.--ctrl-h-lg-mobile", "${it.mobileHeightDp}px", rootVars["--ctrl-h-lg-mobile"])
        }
        issues.compareValue("css.--radius-sm", "${snapshot.radii.cardSmDp}px", rootVars["--radius-sm"])
        issues.compareValue("css.--radius-md", "${snapshot.radii.cardMdDp}px", rootVars["--radius-md"])
        issues.compareValue("css.--radius-lg", "${snapshot.radii.cardLgDp}px", rootVars["--radius-lg"])
        issues.compareValue("css.--radius-pill", "${snapshot.radii.cardPillDp}px", rootVars["--radius-pill"])
        // Upstream JSON/WP plan freeze control XS at 999dp while the CSS reference uses 9999px.
        // The snapshot records that declared upstream divergence without silently accepting drift.
        issues.compareValue("css.--radius-ctrl-xs", "9999px", rootVars["--radius-ctrl-xs"])
        issues.compareValue("css.--radius-ctrl-sm", "${snapshot.radii.controlSmDp}px", rootVars["--radius-ctrl-sm"])
        issues.compareValue("css.--radius-ctrl-md", "${snapshot.radii.controlMdDp}px", rootVars["--radius-ctrl-md"])
        issues.compareValue("css.--radius-ctrl-lg", "${snapshot.radii.controlLgDp}px", rootVars["--radius-ctrl-lg"])

        val light = extractCssBlock(stripped, "[data-theme=\"light\"]")
        if (light == null) {
            issues += SpatialParityIssueV2("css.[data-theme=light]", "present", "missing")
        } else {
            compareCssColors("css.[data-theme=light]", snapshot.lightColors, parseCssVariables(light), issues)
        }
        val alwaysDark = extractCssBlock(stripped, ".surface-always-dark")
        if (alwaysDark == null) {
            issues += SpatialParityIssueV2("css..surface-always-dark", "present", "missing")
        } else {
            val declarations = parseCssDeclarations(alwaysDark)
            issues.compareValue("css..surface-always-dark.color-scheme", "only dark", declarations["color-scheme"])
        }
        val reduced = extractCssBlock(stripped, "@media (prefers-reduced-motion: reduce)")
        if (reduced == null) {
            issues += SpatialParityIssueV2("css.prefers-reduced-motion", "present", "missing")
        } else {
            val vars = parseCssVariables(reduced)
            issues.compareValue("css.reduced.--motion-fast", "0ms", vars["--motion-fast"])
            issues.compareValue("css.reduced.--motion-base", "0ms", vars["--motion-base"])
        }
        return issues
    }

    fun compareTokensIndexTs(
        source: String,
        snapshot: SpatialDesignTokenSnapshotV2,
    ): List<SpatialParityIssueV2> {
        val normalized = stripJsComments(source).replace(Regex("\\bas\\s+const\\b"), "")
        val issues = mutableListOf<SpatialParityIssueV2>()
        fun parseConst(name: String): Any? {
            var failed = false
            val value = runCatching { parseTsConst(normalized, name) }
                .onFailure {
                    failed = true
                    issues += SpatialParityIssueV2("tokens-index.$name", "valid literal", it.message ?: "invalid")
                }
                .getOrNull()
            if (value == null && !failed) {
                issues += SpatialParityIssueV2("tokens-index.$name", "present", "missing")
            }
            return value
        }

        fun parseConstObject(name: String): Map<*, *>? {
            val value = parseConst(name) ?: return null
            if (value !is Map<*, *>) {
                issues += SpatialParityIssueV2(
                    "tokens-index.$name",
                    "object",
                    value::class.simpleName ?: value.toString(),
                )
                return null
            }
            return value
        }

        val meta = parseConstObject("DESIGN_SYSTEM_META")
        if (meta != null) {
            val iconLibrary = meta["iconLibrary"] as? Map<*, *>
            if (iconLibrary != null) {
                val i = snapshot.iconLibrary
                issues.compareValue("tokens-index.iconLibrary.name", i.name, iconLibrary["name"])
                issues.compareValue("tokens-index.iconLibrary.version", i.version, iconLibrary["version"])
                issues.compareValue("tokens-index.iconLibrary.weight", i.weight, iconLibrary["weight"])
                issues.compareValue("tokens-index.iconLibrary.viewBox", i.viewBox, iconLibrary["viewBox"])
                compareIntList(
                    "tokens-index.iconLibrary.sizesPx",
                    i.jsonDeclaredDisplaySizesPx,
                    iconLibrary["sizesPx"],
                    issues,
                )
            } else {
                issues += SpatialParityIssueV2("tokens-index.iconLibrary", "object", "missing")
            }
        }

        parseConstObject("TYPOGRAPHY_WEIGHTS")?.let {
            compareWeightsMap("tokens-index.TYPOGRAPHY_WEIGHTS", snapshot.weights, it, issues)
        }

        parseConstObject("ICON_SIZES")?.let { iconSizes ->
            compareIntList(
                "tokens-index.ICON_SIZES",
                snapshot.iconLibrary.allowedDisplaySizesPx,
                iconSizes.values.toList(),
                issues,
            )
        }
        parseConstObject("CONTROL_SCALE")?.let {
            compareControls("tokens-index.CONTROL_SCALE", snapshot.controls, it, issues)
        }
        parseConstObject("SPACING")?.let {
            val s = snapshot.spacing
            issues.compareValue("tokens-index.SPACING.inlineIconText", s.inlineIconTextDp, it["inlineIconText"])
            issues.compareValue("tokens-index.SPACING.siblingControls", s.siblingControlsDp, it["siblingControls"])
            issues.compareValue("tokens-index.SPACING.bentoGridGap", s.bentoGridGapDp, it["bentoGridGap"])
            issues.compareValue(
                "tokens-index.SPACING.bentoGridGapMobile",
                s.bentoGridGapMobileDp,
                it["bentoGridGapMobile"],
            )
            issues.compareValue("tokens-index.SPACING.cardPadSm", s.cardPadSmDp, it["cardPadSm"])
            issues.compareValue("tokens-index.SPACING.cardPadLg", s.cardPadLgDp, it["cardPadLg"])
            issues.compareValue("tokens-index.SPACING.sectionGap", s.sectionGapDp, it["sectionGap"])
        }
        parseConstObject("LAYOUT_TOKENS")?.let {
            val l = snapshot.layout
            issues.compareValue("tokens-index.LAYOUT.titlebarHeightPx", l.titlebarHeightPx, it["titlebarHeightPx"])
            issues.compareValue("tokens-index.LAYOUT.pcSidebarWidthPx", l.pcSidebarWidthPx, it["pcSidebarWidthPx"])
            issues.compareValue(
                "tokens-index.LAYOUT.pcInspectorWidthPx",
                l.pcInspectorWidthPx,
                it["pcInspectorWidthPx"],
            )
            issues.compareValue(
                "tokens-index.LAYOUT.pcWorkbenchColumns",
                l.pcWorkbenchColumns,
                it["pcWorkbenchColumns"],
            )
            issues.compareValue(
                "tokens-index.LAYOUT.previewAspectRatio",
                l.previewAspectRatio,
                it["previewAspectRatio"],
            )
            issues.compareValue("tokens-index.LAYOUT.safetyOrbSizePt", l.safetyOrbSizePt, it["safetyOrbSizePt"])
            issues.compareValue(
                "tokens-index.LAYOUT.mobileSettingRowMinHeightPx",
                l.mobileSettingRowMinHeightPx,
                it["mobileSettingRowMinHeightPx"],
            )
            issues.compareValue(
                "tokens-index.LAYOUT.mobilePrimaryCtaHeightPx",
                l.mobilePrimaryCtaHeightPx,
                it["mobilePrimaryCtaHeightPx"],
            )
            issues.compareValue(
                "tokens-index.LAYOUT.mobileFloatingTabHeightPx",
                l.mobileFloatingTabHeightPx,
                it["mobileFloatingTabHeightPx"],
            )
        }
        parseConstObject("MOTION_TOKENS")?.let {
            compareMotion("tokens-index.MOTION_TOKENS", snapshot.motion, it, issues)
        }
        parseConstObject("SPATIAL_DARK_PALETTE")?.let {
            comparePaletteMap("tokens-index.SPATIAL_DARK_PALETTE", snapshot.darkColors, snapshot.alwaysDark, it, issues)
        }
        parseConstObject("PORCELAIN_LIGHT_PALETTE")?.let {
            comparePaletteMap(
                "tokens-index.PORCELAIN_LIGHT_PALETTE",
                snapshot.lightColors,
                snapshot.alwaysDark,
                it,
                issues,
            )
        }
        compareStringList(
            "tokens-index.ROLE_DOMAINS",
            snapshot.roleDomainNames,
            parseConst("ROLE_DOMAINS"),
            issues,
        )
        return issues
    }

    fun extractIconNamesFromIconsRs(source: String): List<String> =
        Regex("""Icon::[A-Za-z0-9_]+\s*=>.*?//\s*([a-z0-9]+(?:-[a-z0-9]+)*)\s*$""", RegexOption.MULTILINE)
            .findAll(source)
            .map { it.groupValues[1] }
            .toList()

    fun compareIconsRs(
        source: String,
        snapshot: SpatialIconLibrarySnapshotV2,
    ): List<SpatialParityIssueV2> {
        val issues = mutableListOf<SpatialParityIssueV2>()
        val names = extractIconNamesFromIconsRs(source)
        compareStringList("icons.rs.Icon::glyph", snapshot.iconNames, names, issues)
        if (snapshot.fallbackIconName !in snapshot.iconNames) {
            issues += SpatialParityIssueV2(
                "icons.fallback",
                "member of icon names",
                snapshot.fallbackIconName,
            )
        }
        return issues
    }

    /**
     * Verify the controller-side PerHostViewerOverrides contract against the frozen upstream
     * TypeScript snapshot: seven fields, exact enum wire values, FPS bounds 15..240, nullable
     * optional inheritance semantics, and the never-mutate-Host-defaults boundary sentence.
     */
    fun compareContractsConfigTs(source: String): List<SpatialParityIssueV2> {
        val issues = mutableListOf<SpatialParityIssueV2>()
        val schemaBlock = extractMarkerBlock(
            source,
            "export const PerHostViewerOverridesSchema = z.object({",
            '{',
            '}',
        ) ?: return listOf(SpatialParityIssueV2("contracts.PerHostViewerOverridesSchema", "present", "missing"))
        val fields = Regex("""(?m)^\s*([a-z_]+)\s*:""").findAll(schemaBlock).map { it.groupValues[1] }.toList()
        compareStringList(
            "contracts.PerHostViewerOverridesSchema.fields",
            SpatialPerHostViewerOverridesV2.FIELD_NAMES,
            fields,
            issues,
        )
        val fieldLines = schemaBlock.lines().mapNotNull { line ->
            val field = Regex("""^\s*([a-z_]+)\s*:""").find(line)?.groupValues?.get(1)
            field?.let { it to line }
        }.toMap()
        SpatialPerHostViewerOverridesV2.FIELD_NAMES.forEach { field ->
            val line = fieldLines[field] ?: ""
            if (line.isEmpty()) {
                issues += SpatialParityIssueV2("contracts.$field", "present", "missing")
            } else if (!line.contains(".nullable().optional()")) {
                issues += SpatialParityIssueV2("contracts.$field", "nullable optional", line.trim())
            }
        }
        val targetLine = fieldLines["target_fps"] ?: ""
        if (!targetLine.contains("z.number().int().min(15).max(240)")) {
            issues += SpatialParityIssueV2(
                "contracts.target_fps.bounds",
                "z.number().int().min(15).max(240)",
                targetLine.trim(),
            )
        }
        compareEnumSchema(source, "QualityPresetSchema", SpatialQualityPresetV2.entries.map { it.wireName }, issues)
        compareEnumSchema(source, "DisplayScaleModeSchema", SpatialDisplayScaleModeV2.entries.map { it.wireName }, issues)
        if (!source.contains("Never mutates the remote Host's own default configuration.")) {
            issues += SpatialParityIssueV2(
                "contracts.host-default-boundary",
                "never mutates remote Host defaults",
                "missing",
            )
        }
        if (!source.contains("viewer_overrides: PerHostViewerOverridesSchema.default")) {
            issues += SpatialParityIssueV2(
                "contracts.SavedHost.viewer_overrides",
                "controller-local default override field",
                "missing",
            )
        }
        return issues
    }

    private fun compareEnumSchema(
        source: String,
        name: String,
        expected: List<String>,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        val regex = Regex("""export const $name = z\.enum\(\[([^\]]+)\]\)""")
        val raw = regex.find(source)?.groupValues?.get(1)
        if (raw == null) {
            issues += SpatialParityIssueV2("contracts.$name", expected.toString(), "missing")
            return
        }
        val actual = Regex("\"([^\"]+)\"").findAll(raw).map { it.groupValues[1] }.toList()
        compareStringList("contracts.$name", expected, actual, issues)
    }

    private fun compareWeightsMap(
        base: String,
        expectedValues: List<Int>,
        raw: Map<*, *>,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        val expectedWeights = listOf("regular" to 400, "medium" to 500, "semibold" to 600)
        expectedWeights.forEach { (name, value) ->
            issues.compareValue("$base.$name", value, raw[name])
        }
        val expectedKeys = expectedWeights.map { it.first }.toSet()
        val extraWeightKeys = raw.keys.filter { it !in expectedKeys }
        if (extraWeightKeys.isNotEmpty()) {
            issues += SpatialParityIssueV2(
                "$base.keys",
                expectedWeights.map { it.first }.toString(),
                raw.keys.toString(),
            )
        }
        compareIntList(base, expectedValues, expectedWeights.map { it.second }, issues)
    }

    private fun compareColors(
        base: String,
        expected: SpatialColorTokensV2,
        raw: Map<*, *>,
        issues: MutableList<SpatialParityIssueV2>,
        allowedExtraKeys: Set<String> = emptySet(),
    ) {
        colorKeys.forEach { (key, getter) ->
            compareColor("$base.$key", getter(expected), raw[key], issues)
        }
        val allowedKeys = colorKeys.keys + allowedExtraKeys
        val extraColorKeys = raw.keys.filter { it !in allowedKeys }
        if (extraColorKeys.isNotEmpty()) {
            issues += SpatialParityIssueV2(
                "$base.keys",
                allowedKeys.toString(),
                raw.keys.toString(),
            )
        }
    }

    private fun compareColor(
        path: String,
        expected: SpatialColorTokenV2,
        raw: Any?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        if (raw !is String) {
            issues += SpatialParityIssueV2(path, expected.canonical, raw?.toString() ?: "null")
            return
        }
        val actual = runCatching { SpatialColorTokenV2.parse(raw) }.getOrNull()
        if (actual == null) {
            issues += SpatialParityIssueV2(path, expected.canonical, raw)
            return
        }
        if (actual.canonical != expected.canonical) {
            issues += SpatialParityIssueV2("$path.canonical", expected.canonical, actual.canonical)
        }
        if (actual.red != expected.red) issues += SpatialParityIssueV2("$path.red", expected.red.toString(), actual.red.toString())
        if (actual.green != expected.green) issues += SpatialParityIssueV2("$path.green", expected.green.toString(), actual.green.toString())
        if (actual.blue != expected.blue) issues += SpatialParityIssueV2("$path.blue", expected.blue.toString(), actual.blue.toString())
        if (kotlin.math.abs(actual.alpha - expected.alpha) > 0.000001f) {
            issues += SpatialParityIssueV2("$path.alpha", expected.alpha.toString(), actual.alpha.toString())
        }
    }

    private fun comparePaletteMap(
        base: String,
        expected: SpatialColorTokensV2,
        alwaysDark: SpatialAlwaysDarkSurfacesV2,
        raw: Map<*, *>,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        compareColors(
            base,
            expected,
            raw,
            issues,
            allowedExtraKeys = setOf("remoteCanvasBg", "telemetryBg", "safetyOrbBg"),
        )
        compareColor("$base.remoteCanvasBg", alwaysDark.remoteCanvasBg, raw["remoteCanvasBg"], issues)
        compareColor("$base.telemetryBg", alwaysDark.telemetryBg, raw["telemetryBg"], issues)
        compareColor("$base.safetyOrbBg", alwaysDark.safetyOrbBg, raw["safetyOrbBg"], issues)
    }

    private fun compareFontStack(
        path: String,
        expected: List<String>,
        raw: Any?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        if (raw !is String) {
            issues += SpatialParityIssueV2(path, expected.toString(), raw?.toString() ?: "null")
            return
        }
        val actual = Regex("\"([^\"]+)\"|([A-Za-z0-9_-]+)").findAll(raw).map {
            it.groupValues[1].ifEmpty { it.groupValues[2] }
        }.toList()
        compareStringList(path, expected, actual, issues)
    }

    private fun compareLetterSpacing(
        path: String,
        expected: Float,
        raw: Any?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        if (raw !is String || !raw.endsWith("em")) {
            issues += SpatialParityIssueV2(path, "${expected}em", raw?.toString() ?: "null")
            return
        }
        val actual = raw.removeSuffix("em").toFloatOrNull()
        if (actual == null || kotlin.math.abs(actual - expected) > 0.000001f) {
            issues += SpatialParityIssueV2(path, expected.toString(), raw)
        }
    }

    private fun compareControls(
        base: String,
        expected: List<SpatialControlTokensV2>,
        raw: Map<*, *>,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        expected.forEach { control ->
            val entry = raw.mapValue(control.size.key, issues) ?: return@forEach
            val prefix = "$base.${control.size.key}"
            issues.compareValue("$prefix.height", control.heightDp, entry["height"])
            issues.compareValue("$prefix.mobileHeight", control.mobileHeightDp, entry["mobileHeight"])
            issues.compareNumber("$prefix.fontSize", control.fontSizeSp.toDouble(), entry["fontSize"])
            issues.compareValue("$prefix.icon", control.iconSizePx, entry["icon"])
            issues.compareValue("$prefix.padX", control.horizontalPaddingDp, entry["padX"])
            issues.compareValue("$prefix.radius", control.cornerRadiusDp, entry["radius"])
        }
    }

    private fun compareMotion(
        base: String,
        expected: SpatialMotionTokensV2,
        raw: Map<*, *>,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        issues.compareValue("$base.fastMs", expected.fastMs, raw["fastMs"])
        issues.compareValue("$base.baseMs", expected.baseMs, raw["baseMs"])
        val easing = raw["easing"]
        if (easing !is List<*> || easing.size != 4) {
            issues += SpatialParityIssueV2("$base.easing", expected.easing.coordinates.toString(), easing?.toString() ?: "null")
        } else {
            easing.forEachIndexed { index, value ->
                issues.compareNumber("$base.easing[$index]", expected.easing.coordinates[index].toDouble(), value)
            }
        }
        compareSpring("$base.springSnappy", expected.springSnappy, raw["springSnappy"], issues)
        compareSpring("$base.springGentle", expected.springGentle, raw["springGentle"], issues)
    }

    private fun compareSpring(
        path: String,
        expected: SpatialSpringTokensV2,
        raw: Any?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        if (raw !is Map<*, *>) {
            issues += SpatialParityIssueV2(path, "object", raw?.toString() ?: "null")
            return
        }
        issues.compareNumber("$path.damping", expected.damping.toDouble(), raw["damping"])
        issues.compareNumber("$path.stiffness", expected.stiffness.toDouble(), raw["stiffness"])
        issues.compareNumber("$path.mass", expected.mass.toDouble(), raw["mass"])
    }

    private fun compareCssColors(
        base: String,
        expected: SpatialColorTokensV2,
        vars: Map<String, String>,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        compareCssColorVar("$base.--bg", expected.bg, vars["--bg"], issues)
        compareCssColorVar("$base.--surface", expected.surface, vars["--surface"], issues)
        compareCssColorVar("$base.--surface-warm", expected.surfaceWarm, vars["--surface-warm"], issues)
        compareCssColorVar("$base.--fg", expected.fg, vars["--fg"], issues)
        compareCssColorVar("$base.--fg-2", expected.fg2, vars["--fg-2"], issues)
        compareCssColorVar("$base.--muted", expected.muted, vars["--muted"], issues)
        compareCssColorVar("$base.--meta", expected.meta, vars["--meta"], issues)
        compareCssColorVar("$base.--border", expected.border, vars["--border"], issues)
        compareCssColorVar("$base.--border-soft", expected.borderSoft, vars["--border-soft"], issues)
        compareCssColorVar("$base.--accent", expected.accent, vars["--accent"], issues)
        compareCssColorVar("$base.--accent-cyan", expected.accentCyan, vars["--accent-cyan"], issues)
        compareCssColorVar("$base.--ai-accent", expected.aiAccent, vars["--ai-accent"], issues)
        compareCssColorVar("$base.--success", expected.success, vars["--success"], issues)
        compareCssColorVar("$base.--warn", expected.warn, vars["--warn"], issues)
        compareCssColorVar("$base.--danger", expected.danger, vars["--danger"], issues)
    }

    private fun compareCssColorVar(
        path: String,
        expected: SpatialColorTokenV2,
        raw: String?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        if (raw == null) {
            issues += SpatialParityIssueV2(path, expected.canonical, "missing")
            return
        }
        val normalized = raw.trim()
        val actual = runCatching { SpatialColorTokenV2.parse(normalized) }.getOrNull()
            ?: runCatching {
                if (normalized.endsWith("px") || normalized.endsWith("ms")) null else SpatialColorTokenV2.parse(normalized.uppercase())
            }.getOrNull()
        if (actual == null) {
            issues += SpatialParityIssueV2(path, expected.canonical, raw)
            return
        }
        if (actual.red != expected.red || actual.green != expected.green || actual.blue != expected.blue ||
            kotlin.math.abs(actual.alpha - expected.alpha) > 0.000001f
        ) {
            issues += SpatialParityIssueV2(
                path,
                "rgba(${expected.red}, ${expected.green}, ${expected.blue}, ${expected.alpha})",
                "rgba(${actual.red}, ${actual.green}, ${actual.blue}, ${actual.alpha})",
            )
        }
    }

    private fun compareCubicBezier(
        path: String,
        expected: List<Float>,
        raw: String?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        if (raw == null) {
            issues += SpatialParityIssueV2(path, expected.toString(), "missing")
            return
        }
        val nums = Regex("""-?\d+(?:\.\d+)?""").findAll(raw).mapNotNull { it.value.toFloatOrNull() }.toList()
        if (nums.size != 4 || nums.indices.any { kotlin.math.abs(nums[it] - expected[it]) > 0.000001f }) {
            issues += SpatialParityIssueV2(path, expected.toString(), raw)
        }
    }

    private fun parseCssVariables(block: String): Map<String, String> =
        Regex("""(--[a-zA-Z0-9-]+)\s*:\s*([^;]+);""").findAll(block).associate {
            it.groupValues[1] to it.groupValues[2].trim()
        }

    private fun parseCssDeclarations(block: String): Map<String, String> {
        val inner = block.trim().removePrefix("{").removeSuffix("}")
        val declarations = linkedMapOf<String, String>()
        inner.split(';').forEach { rawEntry ->
            val entry = rawEntry.trim()
            if (entry.isEmpty()) return@forEach
            val colon = entry.indexOf(':')
            if (colon <= 0) return@forEach
            val property = entry.substring(0, colon).trim().lowercase(Locale.ROOT)
            val value = entry.substring(colon + 1).trim().replace(Regex("\\s+"), " ")
            if (property.matches(Regex("[a-z][a-z0-9-]*"))) {
                declarations[property] = value
            }
        }
        return declarations
    }

    private fun extractCssBlock(source: String, marker: String): String? =
        extractMarkerBlock(source, marker, '{', '}')

    private fun extractMarkerBlock(
        source: String,
        marker: String,
        open: Char,
        close: Char,
    ): String? {
        val startMarker = source.indexOf(marker)
        if (startMarker < 0) return null
        var openIndex = source.indexOf(open, startMarker + marker.length)
        if (openIndex < 0) return null
        // For selectors ending with `{` in the marker itself, start at that brace.
        if (marker.trimEnd().endsWith(open.toString())) openIndex = source.indexOf(open, startMarker)
        var depth = 0
        var inString = false
        var escaped = false
        var i = openIndex
        while (i < source.length) {
            val ch = source[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> inString = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return source.substring(openIndex, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }

    private fun parseTsConst(normalizedSource: String, name: String): Any? {
        val marker = Regex("""(?:export\s+)?const\s+$name\s*=\s*""").find(normalizedSource) ?: return null
        val start = marker.range.last + 1
        val open = normalizedSource[start]
        val close = when (open) {
            '{' -> '}'
            '[' -> ']'
            else -> return null
        }
        var depth = 0
        var inString = false
        var escaped = false
        var i = start
        while (i < normalizedSource.length) {
            val ch = normalizedSource[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> inString = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) {
                            val literal = normalizedSource.substring(start, i + 1)
                            val withoutTrailingCommas = stripTrailingCommasOutsideStrings(literal)
                            return SpatialMiniJsonParser(quoteUnquotedObjectKeys(withoutTrailingCommas)).parse()
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun stripCssComments(source: String): String = buildString {
        var i = 0
        var inQuote: Char? = null
        var escaped = false
        while (i < source.length) {
            val ch = source[i]
            if (inQuote != null) {
                append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == inQuote) inQuote = null
                i++
                continue
            }
            when {
                ch == '"' || ch == '\'' -> {
                    inQuote = ch
                    append(ch)
                    i++
                }
                ch == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < source.length && !(source[i] == '*' && source[i + 1] == '/')) i++
                    i += 2
                }
                else -> {
                    append(ch)
                    i++
                }
            }
        }
    }

    private fun stripJsComments(source: String): String = buildString {
        var i = 0
        var inString = false
        var escaped = false
        while (i < source.length) {
            val ch = source[i]
            if (inString) {
                append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                i++
                continue
            }
            when {
                ch == '"' -> {
                    inString = true
                    append(ch)
                    i++
                }
                ch == '/' && i + 1 < source.length && source[i + 1] == '/' -> {
                    i += 2
                    while (i < source.length && source[i] != '\n') i++
                }
                ch == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < source.length && !(source[i] == '*' && source[i + 1] == '/')) i++
                    i += 2
                }
                else -> {
                    append(ch)
                    i++
                }
            }
        }
    }

    /**
     * Removes TypeScript/JSON5 trailing commas outside string literals. A comma is removed only
     * when the next non-whitespace character is `}` or `]`.
     */
    private fun stripTrailingCommasOutsideStrings(literal: String): String = buildString {
        var inString = false
        var escaped = false
        var i = 0
        while (i < literal.length) {
            val ch = literal[i]
            if (inString) {
                append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                i++
                continue
            }
            if (ch == '"') {
                inString = true
                append(ch)
                i++
                continue
            }
            if (ch == ',') {
                var j = i + 1
                while (j < literal.length && literal[j].isWhitespace()) j++
                if (j < literal.length && (literal[j] == '}' || literal[j] == ']')) {
                    i++
                    continue
                }
            }
            append(ch)
            i++
        }
    }

    private fun quoteUnquotedObjectKeys(literal: String): String = buildString {
        var i = 0
        var inString = false
        var escaped = false
        while (i < literal.length) {
            val ch = literal[i]
            if (inString) {
                append(ch)
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                i++
                continue
            }
            if (ch == '"') {
                inString = true
                append(ch)
                i++
                continue
            }
            append(ch)
            if (ch == '{' || ch == ',') {
                val wsStart = i + 1
                var j = wsStart
                while (j < literal.length && literal[j].isWhitespace()) j++
                val keyStart = j
                while (j < literal.length && (literal[j].isLetterOrDigit() || literal[j] == '_' || literal[j] == '-')) j++
                if (j > keyStart) {
                    var k = j
                    while (k < literal.length && literal[k].isWhitespace()) k++
                    if (k < literal.length && literal[k] == ':') {
                        append(literal.substring(wsStart, keyStart))
                        append('"')
                        append(literal.substring(keyStart, j))
                        append('"')
                        i = j
                        continue
                    }
                }
            }
            i++
        }
    }

    private fun Map<*, *>.mapValue(key: String, issues: MutableList<SpatialParityIssueV2>): Map<*, *>? {
        val value = this[key]
        if (value !is Map<*, *>) {
            issues += SpatialParityIssueV2(key, "object", value?.toString() ?: "missing")
            return null
        }
        return value
    }

    private fun MutableList<SpatialParityIssueV2>.compareValue(path: String, expected: Any?, actual: Any?) {
        if (expected != actual) add(SpatialParityIssueV2(path, expected.toString(), actual?.toString() ?: "null"))
    }

    private fun MutableList<SpatialParityIssueV2>.compareNumber(path: String, expected: Double, actual: Any?) {
        val number = actual as? Number
        if (number == null || kotlin.math.abs(expected - number.toDouble()) > 0.000001) {
            add(SpatialParityIssueV2(path, expected.toString(), actual?.toString() ?: "null"))
        }
    }

    private fun compareIntList(
        path: String,
        expected: List<Int>,
        actual: Any?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        val list = actual as? List<*>
        if (list == null) {
            issues += SpatialParityIssueV2(path, expected.toString(), actual?.toString() ?: "null")
            return
        }
        val ints = mutableListOf<Int>()
        for (item in list) {
            val intValue = when (item) {
                is Int -> item
                is Long -> if (item in Int.MIN_VALUE..Int.MAX_VALUE) item.toInt() else null
                else -> null
            }
            if (intValue == null) {
                issues += SpatialParityIssueV2(path, expected.toString(), list.toString())
                return
            }
            ints += intValue
        }
        if (ints != expected) issues += SpatialParityIssueV2(path, expected.toString(), list.toString())
    }

    private fun compareStringList(
        path: String,
        expected: List<String>,
        actual: Any?,
        issues: MutableList<SpatialParityIssueV2>,
    ) {
        val list = actual as? List<*>
        if (list == null || list.any { it !is String }) {
            issues += SpatialParityIssueV2(path, expected.toString(), actual?.toString() ?: "null")
            return
        }
        val strings = list.map { it as String }
        if (strings != expected) issues += SpatialParityIssueV2(path, expected.toString(), strings.toString())
    }
}

private class SpatialMiniJsonParser(private val source: String) {
    private var index = 0

    fun parse(): Any? {
        skipWhitespace()
        val value = parseValue()
        skipWhitespace()
        require(index == source.length) { "Trailing characters after JSON value" }
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        require(index < source.length) { "Unexpected end of JSON" }
        val ch = source[index]
        return when (ch) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseKeyword("true", true)
            'f' -> parseKeyword("false", false)
            'n' -> parseKeyword("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected JSON character '$ch' at $index")
        }
    }

    private fun parseObject(): Map<String, Any?> {
        index++
        val result = linkedMapOf<String, Any?>()
        skipWhitespace()
        if (index < source.length && source[index] == '}') {
            index++
            return result
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            require(!result.containsKey(key)) { "Duplicate JSON key: $key" }
            skipWhitespace()
            require(index < source.length && source[index] == ':') { "Expected ':' at $index" }
            index++
            result[key] = parseValue()
            skipWhitespace()
            require(index < source.length) { "Unterminated JSON object" }
            when (source[index]) {
                '}' -> {
                    index++
                    return result
                }
                ',' -> index++
                else -> throw IllegalArgumentException("Expected ',' or '}' at $index")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        index++
        val result = mutableListOf<Any?>()
        skipWhitespace()
        if (index < source.length && source[index] == ']') {
            index++
            return result
        }
        while (true) {
            result += parseValue()
            skipWhitespace()
            require(index < source.length) { "Unterminated JSON array" }
            when (source[index]) {
                ']' -> {
                    index++
                    return result
                }
                ',' -> index++
                else -> throw IllegalArgumentException("Expected ',' or ']' at $index")
            }
        }
    }

    private fun parseString(): String {
        require(index < source.length && source[index] == '"') { "Expected JSON string at $index" }
        index++
        val out = StringBuilder()
        while (index < source.length) {
            val ch = source[index++]
            when (ch) {
                '"' -> return out.toString()
                '\\' -> {
                    require(index < source.length) { "Incomplete JSON escape" }
                    val escaped = source[index++]
                    when (escaped) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            require(index + 4 <= source.length) { "Incomplete unicode escape" }
                            val hex = source.substring(index, index + 4)
                            val code = hex.toIntOrNull(16)
                                ?: throw IllegalArgumentException("Invalid unicode escape: $hex")
                            out.append(code.toChar())
                            index += 4
                        }
                        else -> throw IllegalArgumentException("Unsupported JSON escape: \\$escaped")
                    }
                }
                else -> {
                    require(ch.code >= 0x20) { "Unescaped control character in JSON string" }
                    out.append(ch)
                }
            }
        }
        throw IllegalArgumentException("Unterminated JSON string")
    }

    private fun parseNumber(): Any {
        val start = index
        if (source[index] == '-') index++
        require(index < source.length && source[index].isDigit()) { "Invalid JSON number at $start" }
        if (source[index] == '0') {
            index++
            require(index >= source.length || !source[index].isDigit()) {
                "Leading zero is not allowed in JSON number at $start"
            }
        } else {
            while (index < source.length && source[index].isDigit()) index++
        }
        var floating = false
        if (index < source.length && source[index] == '.') {
            floating = true
            index++
            require(index < source.length && source[index].isDigit()) {
                "Expected digit after decimal point in JSON number at $start"
            }
            while (index < source.length && source[index].isDigit()) index++
        }
        if (index < source.length && (source[index] == 'e' || source[index] == 'E')) {
            floating = true
            index++
            if (index < source.length && (source[index] == '+' || source[index] == '-')) index++
            require(index < source.length && source[index].isDigit()) {
                "Expected digit in JSON exponent at $start"
            }
            while (index < source.length && source[index].isDigit()) index++
        }
        val token = source.substring(start, index)
        return if (floating) {
            val parsed = token.toDoubleOrNull()
                ?: throw IllegalArgumentException("JSON number out of range at $start: $token")
            require(parsed.isFinite()) { "JSON number overflow/non-finite at $start: $token" }
            parsed
        } else {
            val parsed = token.toLongOrNull()
                ?: throw IllegalArgumentException("JSON integer out of range at $start: $token")
            if (parsed in Int.MIN_VALUE..Int.MAX_VALUE) parsed.toInt() else parsed
        }
    }

    private fun parseKeyword(keyword: String, value: Any?): Any? {
        require(source.startsWith(keyword, index)) { "Invalid JSON literal at $index" }
        index += keyword.length
        return value
    }

    private fun skipWhitespace() {
        while (index < source.length) {
            when (source[index]) {
                ' ', '\t', '\r', '\n' -> index++
                else -> return
            }
        }
    }
}
