package com.spatialworkbench.agentworkbench.spatialkit

import java.math.BigDecimal
import java.math.RoundingMode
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
        val normalized = source.trim().lowercase()
        require(normalized.isNotEmpty()) { "Icon source usage must not be blank" }
        require(normalized !in FORBIDDEN_USAGES) {
            "Forbidden icon source usage: $normalized"
        }
        require(normalized.all { it.code in 32..126 }) {
            "Raw Unicode symbols are not allowed as icon sources"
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
    val hud: SpatialHudContractV2 = SpatialHudContractV2()
    val safetyOrb: SpatialHostSafetyOrbContractV2 = SpatialHostSafetyOrbContractV2()

    fun themeFor(theme: SpatialDesignThemeV2): SpatialThemeTokensV2 = when (theme) {
        SpatialDesignThemeV2.SPATIAL_DARK -> dark
        SpatialDesignThemeV2.PORCELAIN_LIGHT -> light
    }

    fun typographyFor(target: SpatialOpticalTargetV2): SpatialTypographyScaleV2 = when (target) {
        SpatialOpticalTargetV2.REFERENCE -> typography
        SpatialOpticalTargetV2.ANDROID_PICO -> typographyAndroidPico
    }
}
