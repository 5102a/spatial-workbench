package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.spatialkit.PerHostViewerOverrides
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokenV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialColorTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialControlScaleV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialControlSizeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialCubicBezierV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDisplayScaleModeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialEffectiveViewerConfigV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialFontFamiliesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialFontWeightV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialGridV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHostSafetyOrbContractV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHostViewerDefaultsV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHudContractV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIconResolutionV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIconTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialMotionPreferenceV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialMotionTierV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialMotionTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialOpticalOverridesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialOpticalTargetV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialPerHostViewerOverridesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialQualityPresetV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRadiusTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSafetyOrbInputPolicyV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSafetyOrbLayerV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialSpacingTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryFieldV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypographyScaleV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUpstreamTokenParityV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWeightsV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHudCompositionModeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialHudInputPolicyV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialInputLockPolicyV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTypographyRoleV2
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SpatialDesignTokensV2Test {
    @Test
    fun defaultIsSpatialDarkAndOnlyTwoCanonicalThemesExist() {
        assertEquals(SpatialDesignThemeV2.SPATIAL_DARK, SpatialDesignTokensV2.defaultTheme)
        assertEquals(SpatialDesignThemeV2.SPATIAL_DARK, SpatialDesignTokensV2.defaultTokens.theme)
        assertEquals(2, SpatialDesignThemeV2.entries.size)
        assertEquals(2, SpatialDesignTokensV2.themes.size)
        assertEquals(listOf("Spatial Dark", "Porcelain Light"), SpatialDesignThemeV2.entries.map { it.displayName })
        assertTrue(SpatialDesignThemeV2.SPATIAL_DARK.isDark)
        assertFalse(SpatialDesignThemeV2.PORCELAIN_LIGHT.isDark)
        assertEquals("2.0.0", SpatialDesignTokensV2.SCHEMA_VERSION)
        assertEquals("6627c9e80a33c16e87f80db86dc187a289414219", SpatialDesignTokensV2.UPSTREAM_SOURCE_COMMIT)
    }

    @Test
    fun darkColorTokensMatchUpstreamJsonExactly() {
        val c = SpatialDesignTokensV2.dark.colors
        assertColor("#0A0E17", c.bg)
        assertColor("rgba(22, 29, 44, 0.74)", c.surface)
        assertColor("rgba(34, 44, 66, 0.68)", c.surfaceWarm)
        assertColor("#F4F7FC", c.fg)
        assertColor("#C7D2E3", c.fg2)
        assertColor("#8494AD", c.muted)
        assertColor("#5D6D86", c.meta)
        assertColor("rgba(255, 255, 255, 0.11)", c.border)
        assertColor("rgba(255, 255, 255, 0.06)", c.borderSoft)
        assertColor("#3B82F6", c.accent)
        assertColor("#38BDF8", c.accentCyan)
        assertColor("#818CF8", c.aiAccent)
        assertColor("#34D399", c.success)
        assertColor("#FBBF24", c.warn)
        assertColor("#FB7185", c.danger)

        assertEquals(10, c.bg.red)
        assertEquals(14, c.bg.green)
        assertEquals(23, c.bg.blue)
        assertEquals(1f, c.bg.alpha, 0f)
        assertEquals(0xFF0A0E17.toInt(), c.bg.argb)
        assertEquals(0.74f, c.surface.alpha, 0.0001f)
        assertEquals(189, c.surface.alphaChannel)
        assertEquals(22, c.surface.red)
        assertEquals(29, c.surface.green)
        assertEquals(44, c.surface.blue)
        assertNull(c.surface.hex)
    }

    @Test
    fun porcelainLightColorTokensMatchUpstreamJsonExactly() {
        val c = SpatialDesignTokensV2.light.colors
        assertColor("#F3F6FB", c.bg)
        assertColor("rgba(255, 255, 255, 0.88)", c.surface)
        assertColor("rgba(235, 241, 250, 0.85)", c.surfaceWarm)
        assertColor("#0F172A", c.fg)
        assertColor("#334155", c.fg2)
        assertColor("#64748B", c.muted)
        assertColor("#94A3B8", c.meta)
        assertColor("rgba(15, 23, 42, 0.09)", c.border)
        assertColor("rgba(15, 23, 42, 0.05)", c.borderSoft)
        assertColor("#2563EB", c.accent)
        assertColor("#0EA5E9", c.accentCyan)
        assertColor("#6366F1", c.aiAccent)
        assertColor("#16A34A", c.success)
        assertColor("#D97706", c.warn)
        assertColor("#DC2626", c.danger)

        assertEquals(243, c.bg.red)
        assertEquals(246, c.bg.green)
        assertEquals(251, c.bg.blue)
        assertEquals(0.88f, c.surface.alpha, 0.0001f)
        assertEquals(224, c.surface.alphaChannel)
        assertEquals(15, c.border.red)
        assertEquals(23, c.border.green)
        assertEquals(42, c.border.blue)
        assertEquals(0.09f, c.border.alpha, 0.0001f)
    }

    @Test
    fun alwaysDarkSurfacesStayIndependentOfDualMode() {
        assertColor("#08101E", SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG)
        assertColor("rgba(10, 14, 22, 0.64)", SpatialAlwaysDarkTokensV2.TELEMETRY_BG)
        assertColor("rgba(12, 18, 32, 0.90)", SpatialAlwaysDarkTokensV2.SAFETY_ORB_BG)
        assertEquals(46, SpatialAlwaysDarkTokensV2.SAFETY_ORB_SIZE_PT)
        assertEquals("only dark", SpatialAlwaysDarkTokensV2.CSS_COLOR_SCHEME)
        assertEquals(SpatialAlwaysDarkTokensV2.SURFACES, SpatialDesignTokensV2.alwaysDark)
        assertEquals(8, SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG.red)
        assertEquals(16, SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG.green)
        assertEquals(30, SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG.blue)
        assertEquals(0.64f, SpatialAlwaysDarkTokensV2.TELEMETRY_BG.alpha, 0.0001f)
        assertEquals(0.90f, SpatialAlwaysDarkTokensV2.SAFETY_ORB_BG.alpha, 0.0001f)
        assertEquals(10, SpatialDesignTokensV2.alwaysDark.telemetryBg.red)
        assertEquals(14, SpatialDesignTokensV2.alwaysDark.telemetryBg.green)
        assertEquals(22, SpatialDesignTokensV2.alwaysDark.telemetryBg.blue)
    }

    @Test
    fun legacySixThemesMapToTheCanonicalDualModesDuringMigration() {
        assertEquals(6, SpatialUiThemeId.entries.size)
        assertEquals(
            SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialDesignSystemRegistry.resolveV2Theme(SpatialUiThemeId.ALPINE_GLASS),
        )
        assertEquals(
            SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialDesignSystemRegistry.resolveV2Theme(SpatialUiThemeId.MIDNIGHT_COCKPIT),
        )
        assertEquals(
            SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialDesignSystemRegistry.resolveV2Theme(SpatialUiThemeId.CYBER_HUD),
        )
        assertEquals(
            SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialDesignSystemRegistry.resolveV2Theme(SpatialUiThemeId.MR_ADAPTIVE),
        )
        assertEquals(
            SpatialDesignThemeV2.PORCELAIN_LIGHT,
            SpatialDesignSystemRegistry.resolveV2Theme(SpatialUiThemeId.WARM_ATELIER),
        )
        assertEquals(
            SpatialDesignThemeV2.PORCELAIN_LIGHT,
            SpatialDesignSystemRegistry.resolveV2Theme(SpatialUiThemeId.ZEN_PAPER),
        )

        assertEquals(
            SpatialDesignTokensV2.dark,
            SpatialDesignSystemRegistry.resolveV2Tokens(SpatialUiThemeId.ALPINE_GLASS),
        )
        assertEquals(
            SpatialDesignTokensV2.light,
            SpatialDesignSystemRegistry.resolveV2Tokens(SpatialUiThemeId.ZEN_PAPER),
        )
        assertEquals(
            SpatialDesignTokensV2.light,
            SpatialDesignSystemRegistry.resolveV2Tokens(SpatialUiThemeId.WARM_ATELIER),
        )
        assertEquals(
            SpatialDesignTokensV2.dark,
            SpatialDesignSystemRegistry.resolveV2Tokens(SpatialUiThemeId.CYBER_HUD),
        )
        assertNotEquals(
            SpatialDesignSystemRegistry.resolveV2Tokens(SpatialUiThemeId.ALPINE_GLASS),
            SpatialDesignSystemRegistry.resolveV2Tokens(SpatialUiThemeId.WARM_ATELIER),
        )
    }

    @Test
    fun legacySurfaceTokensRemainReadableAndUnchangedDuringMigration() {
        SpatialUiThemeId.entries.forEach { themeId ->
            val legacy = SpatialDesignSystemRegistry.tokensFor(themeId)
            assertEquals(themeId, legacy.themeId)
            assertEquals(32, legacy.windowCornerRadiusDp)
            assertEquals(56, legacy.multiWindowGapDp)
            assertTrue(legacy.panelFill.a in 0.70f..0.95f)
        }
        assertTrue(SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ALPINE_GLASS).isDarkSurface)
        assertFalse(SpatialDesignSystemRegistry.tokensFor(SpatialUiThemeId.ZEN_PAPER).isDarkSurface)
        assertEquals("ALPINE_GLASS", SpatialDesignSystemRegistry.nextTheme(SpatialUiThemeId.ZEN_PAPER).name)
    }

    @Test
    fun colorParserKeepsCanonicalSpellingAndRejectsInvalidValues() {
        val hex = SpatialColorTokenV2.parse("#3b82f6")
        assertEquals("#3b82f6", hex.canonical)
        assertEquals("#3B82F6", hex.hex)
        assertEquals(0xFF3B82F6.toInt(), hex.argb)
        val rgba = SpatialColorTokenV2.parse("rgba(10, 14, 22, 0.64)")
        assertEquals("rgba(10, 14, 22, 0.64)", rgba.canonical)
        assertNull(rgba.hex)
        assertEquals(22, rgba.blue)
        assertEquals(0.64f, rgba.rgba.a, 0.0001f)
        assertThrowsIllegalArgument { SpatialColorTokenV2.parse("#XYZ") }
        assertThrowsIllegalArgument { SpatialColorTokenV2.parse("rgb(1,2,3)") }
        assertThrowsIllegalArgument { SpatialColorTokenV2.parse("rgba(999, 0, 0, 1)") }
        assertThrowsIllegalArgument { SpatialColorTokenV2.parse("rgba(0, 0, 0, 1.5)") }
        assertThrowsIllegalArgument { SpatialColorTokenV2( "#000000", 256, 0, 0, 1f, "#000000") }
    }

    @Test
    fun fontFamiliesAndWeightsPreserveReferenceStacksAndOnlyAllowThreeWeights() {
        val families = SpatialDesignTokensV2.fontFamilies
        assertEquals(
            listOf(
                "Inter",
                "SF Pro Text",
                "Segoe UI Variable",
                "MiSans",
                "PingFang SC",
                "Noto Sans SC",
                "Microsoft YaHei UI",
                "sans-serif",
            ),
            families.sans,
        )
        assertEquals(
            listOf(
                "Inter",
                "SF Pro Display",
                "Segoe UI Variable",
                "MiSans",
                "PingFang SC",
                "Noto Sans SC",
                "Microsoft YaHei UI",
                "sans-serif",
            ),
            families.display,
        )
        assertEquals(
            listOf("JetBrains Mono", "SF Mono", "Cascadia Mono", "Consolas", "monospace"),
            families.mono,
        )
        assertTrue(families.tabularNumsMono)
        assertEquals(listOf(400, 500, 600), SpatialDesignTokensV2.weights)
        assertEquals(SpatialFontWeightV2.REGULAR, SpatialFontWeightV2.fromWeight(400))
        assertEquals(SpatialFontWeightV2.MEDIUM, SpatialFontWeightV2.fromWeight(500))
        assertEquals(SpatialFontWeightV2.SEMIBOLD, SpatialFontWeightV2.fromWeight(600))
        assertEquals(600, SpatialWeightsV2.requireValid(600))
        assertThrowsIllegalArgument { SpatialWeightsV2.requireValid(700) }
        assertThrowsIllegalArgument { SpatialWeightsV2.requireValid(300) }
        assertThrowsIllegalArgument { SpatialFontWeightV2.fromWeight(700) }
        assertThrowsIllegalArgument { SpatialFontWeightV2.fromWeight(100) }
    }

    @Test
    fun typographyReferenceRetainsUpstreamSmallSizesAndStyles() {
        val scale = SpatialDesignTokensV2.typography
        val title = scale.forRole(SpatialTypographyRoleV2.PAGE_TITLE)
        assertEquals(20f, title.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.SEMIBOLD, title.weight)
        assertEquals(1.25f, title.lineHeightMultiplier, 0f)
        assertEquals(-0.02f, title.letterSpacingEm, 0f)

        val section = scale.forRole(SpatialTypographyRoleV2.SECTION_TITLE)
        assertEquals(16f, section.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.SEMIBOLD, section.weight)
        assertEquals(1.30f, section.lineHeightMultiplier, 0f)
        assertEquals(-0.015f, section.letterSpacingEm, 0f)

        val card = scale.forRole(SpatialTypographyRoleV2.CARD_TITLE)
        assertEquals(14f, card.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.SEMIBOLD, card.weight)
        assertEquals(1.35f, card.lineHeightMultiplier, 0f)
        assertEquals(-0.01f, card.letterSpacingEm, 0f)

        val body = scale.forRole(SpatialTypographyRoleV2.BODY)
        assertEquals(13f, body.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.REGULAR, body.weight)
        assertEquals(1.48f, body.lineHeightMultiplier, 0f)
        assertEquals(0f, body.letterSpacingEm, 0f)

        val control = scale.forRole(SpatialTypographyRoleV2.CONTROL)
        assertEquals(13f, control.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.MEDIUM, control.weight)
        assertEquals(1.35f, control.lineHeightMultiplier, 0f)
        assertEquals(0f, control.letterSpacingEm, 0f)

        val caption = scale.forRole(SpatialTypographyRoleV2.CAPTION)
        assertEquals(11.5f, caption.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.REGULAR, caption.weight)
        assertEquals(1.42f, caption.lineHeightMultiplier, 0f)
        assertEquals(0f, caption.letterSpacingEm, 0f)

        val telemetry = scale.forRole(SpatialTypographyRoleV2.TELEMETRY_MONO)
        assertEquals(11f, telemetry.fontSizeSp, 0f)
        assertEquals(SpatialFontWeightV2.MEDIUM, telemetry.weight)
        assertEquals(1.42f, telemetry.lineHeightMultiplier, 0f)
        assertEquals(-0.01f, telemetry.letterSpacingEm, 0f)
        assertTrue(telemetry.usesMonospace)
        assertTrue(telemetry.tabularNums)
    }

    @Test
    fun picoOpticalOverrideRaisesOnlySubMinimumSizesAndKeepsReferenceImmutable() {
        assertEquals(12.5f, SpatialOpticalOverridesV2.PICO_MIN_READABLE_FONT_SP, 0f)
        assertEquals(12.5f, SpatialOpticalOverridesV2.androidPicoFontSizeSp(11f), 0f)
        assertEquals(12.5f, SpatialOpticalOverridesV2.androidPicoFontSizeSp(11.5f), 0f)
        assertEquals(12.5f, SpatialOpticalOverridesV2.androidPicoFontSizeSp(12f), 0f)
        assertEquals(12.5f, SpatialOpticalOverridesV2.androidPicoFontSizeSp(12.5f), 0f)
        assertEquals(13f, SpatialOpticalOverridesV2.androidPicoFontSizeSp(13f), 0f)
        assertEquals(20f, SpatialOpticalOverridesV2.androidPicoFontSizeSp(20f), 0f)
        assertEquals(12.5f, SpatialOpticalOverridesV2.fontSizeSpFor(11f, SpatialOpticalTargetV2.ANDROID_PICO), 0f)
        assertEquals(11f, SpatialOpticalOverridesV2.fontSizeSpFor(11f, SpatialOpticalTargetV2.REFERENCE), 0f)
        assertEquals(11.5f, SpatialDesignTokensV2.typography.caption.fontSizeSp, 0f)
        assertEquals(11f, SpatialDesignTokensV2.typography.telemetryMono.fontSizeSp, 0f)
        assertEquals(12.5f, SpatialDesignTokensV2.typographyAndroidPico.caption.fontSizeSp, 0f)
        assertEquals(12.5f, SpatialDesignTokensV2.typographyAndroidPico.telemetryMono.fontSizeSp, 0f)
        assertEquals(13f, SpatialDesignTokensV2.typographyAndroidPico.body.fontSizeSp, 0f)
        assertEquals(20f, SpatialDesignTokensV2.typographyAndroidPico.pageTitle.fontSizeSp, 0f)
        assertTrue(SpatialDesignTokensV2.typographyAndroidPico.telemetryMono.tabularNums)
        assertEquals(11f, SpatialDesignTokensV2.typography.telemetryMono.fontSizeSp, 0f)
        assertThrowsIllegalArgument { SpatialOpticalOverridesV2.androidPicoFontSizeSp(0f) }
        assertThrowsIllegalArgument { SpatialOpticalOverridesV2.androidPicoFontSizeSp(-1f) }
        assertThrowsIllegalArgument { SpatialOpticalOverridesV2.androidPicoFontSizeSp(Float.NaN) }
        assertThrowsIllegalArgument { SpatialOpticalOverridesV2.androidPicoFontSizeSp(Float.POSITIVE_INFINITY) }
    }

    @Test
    fun spacingRadiiAndControlsMatchUpstreamMatrix() {
        val spacing = SpatialDesignTokensV2.spacing
        assertEquals(6, spacing.inlineIconTextDp)
        assertEquals(8, spacing.siblingControlsDp)
        assertEquals(12, spacing.bentoGridGapDp)
        assertEquals(10, spacing.bentoGridGapMobileDp)
        assertEquals(14, spacing.cardPadSmDp)
        assertEquals(18, spacing.cardPadLgDp)
        assertEquals(18, spacing.sectionGapDp)
        assertEquals(listOf(4, 8, 12, 16, 20, 24, 32, 48), spacing.scaleDp)

        val radii = SpatialDesignTokensV2.radii
        assertEquals(8, radii.cardSmDp)
        assertEquals(14, radii.cardMdDp)
        assertEquals(18, radii.cardLgDp)
        assertEquals(9999, radii.cardPillDp)
        assertEquals(999, radii.controlXsDp)
        assertEquals(7, radii.controlSmDp)
        assertEquals(9, radii.controlMdDp)
        assertEquals(11, radii.controlLgDp)
        assertEquals(14, radii.hudOverlayDp)

        assertEquals(4, SpatialDesignTokensV2.controls.size)
        assertControl(SpatialControlScaleV2.forSize(SpatialControlSizeV2.XS), 22, 22, 11f, 12, 8, 999)
        assertControl(SpatialControlScaleV2.forSize(SpatialControlSizeV2.SM), 28, 32, 12f, 14, 10, 7)
        assertControl(SpatialControlScaleV2.forSize(SpatialControlSizeV2.MD), 34, 38, 13f, 16, 14, 9)
        assertControl(SpatialControlScaleV2.forSize(SpatialControlSizeV2.LG), 40, 48, 14f, 17, 16, 11)
        assertEquals(listOf("xs", "sm", "md", "lg"), SpatialDesignTokensV2.controls.map { it.size.key })
        assertEquals(
            listOf(12.5f, 12.5f, 13f, 14f),
            SpatialDesignTokensV2.controlsAndroidPico.map { it.fontSizeSp },
        )
        assertEquals(listOf(11f, 12f, 13f, 14f), SpatialDesignTokensV2.controls.map { it.fontSizeSp })
        assertEquals(12.5f, SpatialControlScaleV2.XS.androidPicoFontSizeSp, 0f)
        assertEquals(12.5f, SpatialControlScaleV2.SM.androidPicoFontSizeSp, 0f)
    }

    @Test
    fun layoutMotionSpringsAndReducedMotionMatchContract() {
        val layout = SpatialDesignTokensV2.layout
        assertEquals(36, layout.titlebarHeightPx)
        assertEquals(190, layout.pcSidebarWidthPx)
        assertEquals(252, layout.pcInspectorWidthPx)
        assertEquals(2, layout.pcWorkbenchColumns)
        assertEquals("16 / 9.5", layout.previewAspectRatio)
        assertEquals(46, layout.safetyOrbSizePt)
        assertEquals(50, layout.mobileSettingRowMinHeightPx)
        assertEquals(48, layout.mobilePrimaryCtaHeightPx)
        assertEquals(56, layout.mobileFloatingTabHeightPx)

        val motion = SpatialDesignTokensV2.motion
        assertEquals(150, motion.fastMs)
        assertEquals(220, motion.baseMs)
        assertEquals(SpatialMotionTokensV2.REFERENCE, motion)
        assertEquals(listOf(0.2f, 0f, 0f, 1f), motion.easing.coordinates)
        assertEquals(26f, motion.springSnappy.damping, 0f)
        assertEquals(320f, motion.springSnappy.stiffness, 0f)
        assertEquals(0.9f, motion.springSnappy.mass, 0f)
        assertEquals(24f, motion.springGentle.damping, 0f)
        assertEquals(220f, motion.springGentle.stiffness, 0f)
        assertEquals(1.0f, motion.springGentle.mass, 0f)
        assertEquals(16, motion.picoCompositorEyeGazeLatencyMs)

        val standard = motion.resolve(SpatialMotionPreferenceV2.STANDARD)
        assertEquals(150, standard.fastMs)
        assertEquals(220, standard.baseMs)
        assertFalse(standard.springsDisabled)
        assertFalse(standard.reducedMotion)
        assertEquals(16, standard.picoCompositorEyeGazeLatencyMs)
        assertEquals(150, motion.effectiveDurationMs(SpatialMotionTierV2.FAST, false))
        assertEquals(220, motion.effectiveDurationMs(SpatialMotionTierV2.BASE, false))

        val reduced = motion.resolve(SpatialMotionPreferenceV2.REDUCED)
        assertEquals(0, reduced.fastMs)
        assertEquals(0, reduced.baseMs)
        assertTrue(reduced.springsDisabled)
        assertTrue(reduced.reducedMotion)
        assertEquals(16, reduced.picoCompositorEyeGazeLatencyMs)
        assertEquals(0, motion.effectiveDurationMs(SpatialMotionTierV2.FAST, true))
        assertEquals(0, motion.effectiveDurationMs(SpatialMotionTierV2.BASE, true))
    }

    @Test
    fun gridConversionRoundsHalfUpAndStrokeNeverDropsBelowOnePixel() {
        assertEquals(4f, SpatialGridV2.LOGICAL_GRID_DP, 0f)
        assertEquals(1f, SpatialGridV2.MIN_STROKE_WIDTH_PX, 0f)
        assertEquals(0, SpatialGridV2.roundHalfUpToDevicePx(0f))
        assertEquals(1, SpatialGridV2.roundHalfUpToDevicePx(0.5f))
        assertEquals(1, SpatialGridV2.roundHalfUpToDevicePx(0.5001f))
        assertEquals(2, SpatialGridV2.roundHalfUpToDevicePx(1.5f))
        assertEquals(3, SpatialGridV2.roundHalfUpToDevicePx(2.5f))
        assertEquals(0, SpatialGridV2.roundHalfUpToDevicePx(0.4999f))

        assertEquals(4, SpatialGridV2.gridStepDevicePx(1f))
        assertEquals(6, SpatialGridV2.gridStepDevicePx(1.375f))
        assertEquals(6, SpatialGridV2.gridStepDevicePx(1.5f))
        assertEquals(7, SpatialGridV2.gridStepDevicePx(1.625f))
        assertEquals(10, SpatialGridV2.gridStepDevicePx(2.5f))
        assertEquals(12, SpatialGridV2.gridStepDevicePx(3f))
        assertEquals(4, SpatialGridV2.dpToDevicePx(4f, 1f))
        assertEquals(6, SpatialGridV2.dpToDevicePx(4f, 1.375f))
        assertEquals(8, SpatialGridV2.dpToDevicePx(16f, 0.5f))
        assertEquals(2, SpatialGridV2.dpToDevicePx(0.5f, 3f))
        assertEquals(5, SpatialGridV2.dpToDevicePx(4.5f, 1f))

        assertEquals(1, SpatialGridV2.strokeWidthPx(0.25f, 1f))
        assertEquals(1, SpatialGridV2.strokeWidthPx(0.1f, 1f))
        assertEquals(1, SpatialGridV2.strokeWidthPx(1f, 1f))
        assertEquals(2, SpatialGridV2.strokeWidthPx(1f, 1.5f))
        assertThrowsIllegalArgument { SpatialGridV2.roundHalfUpToDevicePx(-0.1f) }
        assertThrowsIllegalArgument { SpatialGridV2.roundHalfUpToDevicePx(Float.NaN) }
        assertThrowsIllegalArgument { SpatialGridV2.roundHalfUpToDevicePx(Float.POSITIVE_INFINITY) }
        assertThrowsIllegalArgument { SpatialGridV2.dpToDevicePx(-1f, 1f) }
        assertThrowsIllegalArgument { SpatialGridV2.dpToDevicePx(1f, 0f) }
        assertThrowsIllegalArgument { SpatialGridV2.dpToDevicePx(1f, -1f) }
        assertThrowsIllegalArgument { SpatialGridV2.gridStepDevicePx(0f) }
        assertThrowsIllegalArgument { SpatialGridV2.gridStepDevicePx(Float.NaN) }
        assertThrowsIllegalArgument { SpatialGridV2.strokeWidthPx(0f, 1f) }
        assertThrowsIllegalArgument { SpatialGridV2.strokeWidthPx(-1f, 1f) }
    }

    @Test
    fun roleDomainsExposeTheFourRequiredWireNames() {
        assertEquals(
            listOf("viewer", "host", "app", "diagnostics"),
            SpatialDesignTokensV2.roleDomains.map { it.wireName },
        )
        assertEquals(
            listOf("viewer", "host", "app", "diagnostics"),
            SpatialDesignTokensV2.roleDomainNames,
        )
        assertEquals(SpatialRoleDomainV2.VIEWER, SpatialRoleDomainV2.entries[0])
        assertEquals(SpatialRoleDomainV2.HOST, SpatialRoleDomainV2.entries[1])
        assertEquals(SpatialRoleDomainV2.APP, SpatialRoleDomainV2.entries[2])
        assertEquals(SpatialRoleDomainV2.DIAGNOSTICS, SpatialRoleDomainV2.entries[3])
    }

    @Test
    fun phosphorIconContractHasVersionLicenseSizesAndWarningFallback() {
        assertEquals("Phosphor Icons Regular", SpatialIconTokensV2.LIBRARY_NAME)
        assertEquals("2.1.1", SpatialIconTokensV2.VERSION)
        assertEquals("regular", SpatialIconTokensV2.WEIGHT)
        assertEquals("0 0 256 256", SpatialIconTokensV2.VIEW_BOX)
        assertEquals("MIT", SpatialIconTokensV2.LICENSE_ID)
        assertEquals("Copyright (c) 2020-2021 Phosphor Icons", SpatialIconTokensV2.LICENSE_COPYRIGHT)
        assertEquals(
            "06B91E022B7EE899A63EFCED879392A74F0BACBDA54E4467E9F663220D173A10",
            SpatialIconTokensV2.REFERENCE_FONT_SHA256,
        )
        assertNull(SpatialIconTokensV2.VERIFIED_PACKAGE_TARBALL_SHA256)
        assertEquals(listOf(12, 14, 16, 18, 19), SpatialIconTokensV2.JSON_DECLARED_DISPLAY_SIZES_PX)
        assertEquals(listOf(12, 14, 16, 17, 18, 19), SpatialIconTokensV2.ALLOWED_DISPLAY_SIZES_PX)
        assertEquals(59, SpatialIconTokensV2.ICON_NAMES.size)
        assertEquals(59, SpatialIconTokensV2.ICON_NAMES.toSet().size)
        assertTrue(SpatialIconTokensV2.ICON_NAMES.contains("warning-circle"))
        assertEquals(listOf(12, 14, 16, 17, 18, 19), SpatialIconTokensV2.ALLOWED_DISPLAY_SIZES_PX.map {
            SpatialIconTokensV2.requireDisplaySizePx(it)
        })
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireDisplaySizePx(13) }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireDisplaySizePx(20) }

        val available = SpatialIconTokensV2.resolve("gear-six")
        assertTrue(available is SpatialIconResolutionV2.Available)
        assertEquals("gear-six", available.requestedName)
        val missing = SpatialIconTokensV2.resolve("not-an-icon")
        assertTrue(missing is SpatialIconResolutionV2.Missing)
        val missingResolution = missing as SpatialIconResolutionV2.Missing
        assertEquals("warning-circle", missingResolution.fallbackIconName)
        assertEquals("SPATIAL_ICON_MISSING_FALLBACK", missingResolution.warningCode)
        assertTrue(missingResolution.emitWarning)
        assertTrue(missingResolution.fallbackIconName in SpatialIconTokensV2.ICON_NAMES)

        assertEquals(listOf("phosphor-regular-svg"), SpatialIconTokensV2.ALLOWED_SOURCE_USAGES)
        assertEquals("phosphor-regular-svg", SpatialIconTokensV2.requireAllowedSourceUsage("PHOSPHOR-REGULAR-SVG"))
        assertEquals("phosphor-regular-svg", SpatialIconTokensV2.requireAllowedSourceUsage("  phosphor-regular-svg  "))
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("emoji") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("lucide") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("raw-unicode-symbols") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("mixed-stroke-weights") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("material-icons") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("phosphor-bold-svg") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("") }
        assertThrowsIllegalArgument { SpatialIconTokensV2.requireAllowedSourceUsage("\uD83D\uDE00") }
    }

    @Test
    fun hudContractKeepsPointerEventsNoneEquivalentAndNonFocusableSemantics() {
        val hud = SpatialDesignTokensV2.hud
        assertEquals(SpatialHudCompositionModeV2.NATIVE_COMPOSE_OVERLAY, hud.compositionMode)
        assertEquals(SpatialHudInputPolicyV2.PASS_THROUGH_TO_UNDERLYING_LAYER, hud.inputPolicy)
        assertTrue(hud.pointerEventsNoneEquivalent)
        assertFalse(hud.capturesPointerInput)
        assertFalse(hud.focusable)
        assertFalse(hud.exposesSemanticsNode)
        assertEquals(setOf("pointerInput", "clickable", "focusable", "semantics"), hud.forbiddenModifierNames)
        assertFalse(hud.webViewAllowedByDefault)
        assertTrue(hud.webViewRequiresAdAndChiefApproval)
        assertTrue(hud.webViewMustRemainNonInteractive)
        assertFalse(hud.canEmbedWebView(adApproved = false, chiefApproved = false))
        assertFalse(hud.canEmbedWebView(adApproved = true, chiefApproved = false))
        assertFalse(hud.canEmbedWebView(adApproved = false, chiefApproved = true))
        assertTrue(hud.canEmbedWebView(adApproved = true, chiefApproved = true))
        assertEquals(14, hud.cornerRadiusDp)
        assertEquals(9, hud.telemetryFields.size)
        assertEquals(
            listOf("PATH", "DELIVERY", "CODEC", "RTT", "FPS", "BITRATE", "DECODE", "LOSS", "FEC"),
            hud.telemetryFields.map { it.name },
        )
        assertEquals(SpatialAlwaysDarkTokensV2.TELEMETRY_BG, hud.background)
        assertTrue(hud.monospace)
        assertTrue(hud.tabularNums)
        assertFalse(hud.selectableText)
        assertEquals(setOf("touch", "scroll", "key"), hud.passThroughEventKinds)
        assertEquals(hud, SpatialDesignTokensV2.hud)
    }

    @Test
    fun hostSafetyOrbContractEnforcesAlwaysDarkLocalFirstAndEmergencyRelease() {
        val orb = SpatialDesignTokensV2.safetyOrb
        assertEquals(46, orb.sizePt)
        assertTrue(orb.alwaysDark)
        assertEquals(SpatialAlwaysDarkTokensV2.SAFETY_ORB_BG, orb.background)
        assertEquals("border-emerald-400/60", orb.outlineRecipe)
        assertEquals(SpatialSafetyOrbLayerV2.HOST_WINDOW_NATIVE_TOP_MOST, orb.layer)
        assertEquals(
            SpatialSafetyOrbInputPolicyV2.LOCAL_PHYSICAL_EXCEPT_EMERGENCY_BUTTON_ONLY,
            orb.inputPolicy,
        )
        assertTrue(orb.localFirstHitTarget)
        assertFalse(orb.remoteMayDisable)
        assertFalse(orb.remoteMayClick)
        assertTrue(orb.emergencyButtonAlwaysLocal)
        assertTrue(orb.emergencyAccessibleWhileInputLocked)
        assertTrue(orb.emergencyClickDisconnectsImmediately)
        assertTrue(orb.emergencyClickReleasesAllInputAndCapture)
        assertEquals(8, orb.edgeSnapMarginDp)
        assertTrue(orb.supportsDragRecall)
        assertEquals(SpatialInputLockPolicyV2.FORWARD_REMOTE_INPUT_ONLY, orb.inputLockPolicy)
        assertFalse(orb.systemLevelUnescapableInputLockAllowed)
        assertTrue(orb.localCursorFreeInsideViewer)
        assertTrue(orb.localEmergencyShortcutAlwaysIntercepted)
        assertEquals(1000, orb.localEscapeHoldMs)
        assertTrue(orb.picoControllerEmergencyChordAlwaysLocal)
        assertEquals(orb, SpatialDesignTokensV2.safetyOrb)

        assertEquals(orb, SpatialHostSafetyOrbContractV2())
        assertEquals(spatialHud(), SpatialHudContractV2())
        assertNotNull(SpatialDesignTokensV2.hud)
    }

    @Test
    fun contractTypesRejectDisallowedBoundaryValues() {
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(sizePt = 44) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(alwaysDark = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(background = SpatialDesignTokensV2.light.colors.bg) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(outlineRecipe = "border-red-500") }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(localFirstHitTarget = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(remoteMayDisable = true) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(remoteMayClick = true) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(emergencyButtonAlwaysLocal = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(emergencyAccessibleWhileInputLocked = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(emergencyClickDisconnectsImmediately = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(emergencyClickReleasesAllInputAndCapture = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(supportsDragRecall = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(systemLevelUnescapableInputLockAllowed = true) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(localCursorFreeInsideViewer = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(localEmergencyShortcutAlwaysIntercepted = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(localEscapeHoldMs = 500) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(picoControllerEmergencyChordAlwaysLocal = false) }
        assertThrowsIllegalArgument { SpatialHostSafetyOrbContractV2(edgeSnapMarginDp = 4) }

        assertThrowsIllegalArgument { SpatialHudContractV2(pointerEventsNoneEquivalent = false) }
        assertThrowsIllegalArgument { SpatialHudContractV2(cornerRadiusDp = 16) }
        assertThrowsIllegalArgument { SpatialHudContractV2(capturesPointerInput = true) }
        assertThrowsIllegalArgument { SpatialHudContractV2(focusable = true) }
        assertThrowsIllegalArgument { SpatialHudContractV2(exposesSemanticsNode = true) }
        assertThrowsIllegalArgument {
            SpatialHudContractV2(forbiddenModifierNames = setOf("pointerInput", "clickable", "focusable"))
        }
        assertThrowsIllegalArgument {
            SpatialHudContractV2(
                forbiddenModifierNames = setOf("pointerInput", "clickable", "focusable", "semantics", "draggable"),
            )
        }
        assertThrowsIllegalArgument { SpatialHudContractV2(webViewAllowedByDefault = true) }
        assertThrowsIllegalArgument { SpatialHudContractV2(webViewRequiresAdAndChiefApproval = false) }
        assertThrowsIllegalArgument { SpatialHudContractV2(webViewMustRemainNonInteractive = false) }
        assertThrowsIllegalArgument {
            SpatialHudContractV2(telemetryFields = SpatialTelemetryFieldV2.entries.drop(1))
        }
        assertThrowsIllegalArgument {
            SpatialHudContractV2(telemetryFields = SpatialTelemetryFieldV2.entries.reversed())
        }
        assertThrowsIllegalArgument { SpatialHudContractV2(background = SpatialDesignTokensV2.light.colors.bg) }
        assertThrowsIllegalArgument { SpatialHudContractV2(monospace = false) }
        assertThrowsIllegalArgument { SpatialHudContractV2(tabularNums = false) }
        assertThrowsIllegalArgument { SpatialHudContractV2(selectableText = true) }
        assertThrowsIllegalArgument { SpatialHudContractV2(passThroughEventKinds = setOf("touch", "scroll")) }
        assertThrowsIllegalArgument {
            SpatialHudContractV2(passThroughEventKinds = setOf("touch", "scroll", "key", "drag"))
        }
    }

    @Test
    fun tokenDataTypesRejectInvalidInitValues() {
        val validFamilies = SpatialFontFamiliesV2.REFERENCE
        assertThrowsIllegalArgument { validFamilies.copy(sans = emptyList()) }
        assertThrowsIllegalArgument { validFamilies.copy(display = emptyList()) }
        assertThrowsIllegalArgument { validFamilies.copy(mono = emptyList()) }
        assertThrowsIllegalArgument { validFamilies.copy(tabularNumsMono = false) }

        val validStyle = SpatialTypographyScaleV2.REFERENCE.body
        assertThrowsIllegalArgument { validStyle.copy(fontSizeSp = 0f) }
        assertThrowsIllegalArgument { validStyle.copy(fontSizeSp = Float.NaN) }
        assertThrowsIllegalArgument { validStyle.copy(lineHeightMultiplier = 0f) }
        assertThrowsIllegalArgument { validStyle.copy(lineHeightMultiplier = Float.POSITIVE_INFINITY) }
        assertThrowsIllegalArgument { validStyle.copy(letterSpacingEm = Float.NaN) }

        val validScale = SpatialTypographyScaleV2.REFERENCE
        assertThrowsIllegalArgument {
            validScale.copy(telemetryMono = validScale.telemetryMono.copy(usesMonospace = false))
        }
        assertThrowsIllegalArgument {
            validScale.copy(telemetryMono = validScale.telemetryMono.copy(tabularNums = false))
        }
        assertThrowsIllegalArgument { validScale.withMinimumFontSizeSp(0f) }
        assertThrowsIllegalArgument { validScale.withMinimumFontSizeSp(Float.NaN) }

        val validSpacing = SpatialSpacingTokensV2.REFERENCE
        assertThrowsIllegalArgument { validSpacing.copy(inlineIconTextDp = -1) }
        assertThrowsIllegalArgument { validSpacing.copy(sectionGapDp = -2) }
        assertThrowsIllegalArgument { validSpacing.copy(scaleDp = emptyList()) }
        assertThrowsIllegalArgument { validSpacing.copy(scaleDp = listOf(4, 0, 8)) }

        val validRadii = SpatialRadiusTokensV2.REFERENCE
        assertThrowsIllegalArgument { validRadii.copy(cardSmDp = -1) }
        assertThrowsIllegalArgument { validRadii.copy(hudOverlayDp = -1) }

        val validControl = SpatialControlScaleV2.MD
        assertThrowsIllegalArgument { validControl.copy(heightDp = 0) }
        assertThrowsIllegalArgument { validControl.copy(mobileHeightDp = 0) }
        assertThrowsIllegalArgument { validControl.copy(fontSizeSp = 0f) }
        assertThrowsIllegalArgument { validControl.copy(fontSizeSp = Float.POSITIVE_INFINITY) }
        assertThrowsIllegalArgument { validControl.copy(horizontalPaddingDp = -1) }
        assertThrowsIllegalArgument { validControl.copy(cornerRadiusDp = -1) }
        assertThrowsIllegalArgument { validControl.copy(iconSizePx = 13) }

        val validLayout = SpatialLayoutTokensV2.REFERENCE
        assertThrowsIllegalArgument { validLayout.copy(titlebarHeightPx = 0) }
        assertThrowsIllegalArgument { validLayout.copy(pcWorkbenchColumns = -1) }
        assertThrowsIllegalArgument { validLayout.copy(previewAspectRatio = "   ") }

        val validBezier = SpatialCubicBezierV2.STANDARD
        assertThrowsIllegalArgument { validBezier.copy(x1 = Float.NaN) }
        assertThrowsIllegalArgument { validBezier.copy(y1 = Float.POSITIVE_INFINITY) }
        assertThrowsIllegalArgument { validBezier.copy(x1 = -0.1f) }
        assertThrowsIllegalArgument { validBezier.copy(x2 = 1.1f) }

        val validSpring = SpatialMotionTokensV2.REFERENCE.springSnappy
        assertThrowsIllegalArgument { validSpring.copy(damping = 0f) }
        assertThrowsIllegalArgument { validSpring.copy(stiffness = -10f) }
        assertThrowsIllegalArgument { validSpring.copy(mass = Float.NaN) }

        val validMotion = SpatialMotionTokensV2.REFERENCE
        assertThrowsIllegalArgument { validMotion.copy(fastMs = 0) }
        assertThrowsIllegalArgument { validMotion.copy(baseMs = -1) }
        assertThrowsIllegalArgument { validMotion.copy(picoCompositorEyeGazeLatencyMs = -1) }

        assertThrowsIllegalArgument { SpatialColorTokenV2("", 0, 0, 0, 1f, "#000000") }
        assertThrowsIllegalArgument { SpatialColorTokenV2("#000000", 0, -1, 0, 1f, "#000000") }
        assertThrowsIllegalArgument { SpatialColorTokenV2("#000000", 0, 0, 0, Float.NaN, "#000000") }
        assertThrowsIllegalArgument {
            SpatialOpticalOverridesV2.fontSizeSpFor(0f, SpatialOpticalTargetV2.REFERENCE)
        }
        assertThrowsIllegalArgument {
            SpatialOpticalOverridesV2.fontSizeSpFor(Float.NaN, SpatialOpticalTargetV2.REFERENCE)
        }
    }

    @Test
    fun upstreamProvenanceConstantsAreSha256HexStrings() {
        val hex = Regex("^[0-9A-F]{64}$")
        assertTrue(hex.matches(SpatialDesignTokensV2.UPSTREAM_TOKENS_JSON_SHA256))
        assertTrue(hex.matches(SpatialDesignTokensV2.UPSTREAM_TOKENS_CSS_SHA256))
        assertTrue(hex.matches(SpatialDesignTokensV2.UPSTREAM_ICONS_RS_SHA256))
        assertTrue(hex.matches(SpatialDesignTokensV2.UPSTREAM_TOKENS_INDEX_TS_SHA256))
        assertTrue(hex.matches(SpatialDesignTokensV2.UPSTREAM_CONTRACTS_CONFIG_TS_SHA256))
        assertTrue(hex.matches(SpatialIconTokensV2.REFERENCE_FONT_SHA256))
        assertEquals(
            SpatialDesignTokensV2.UPSTREAM_TOKENS_JSON_SHA256,
            sha256Hex(readUpstreamResourceBytes("design-tokens.json")),
        )
        assertEquals(
            SpatialDesignTokensV2.UPSTREAM_TOKENS_CSS_SHA256,
            sha256Hex(readUpstreamResourceBytes("tokens.css")),
        )
        assertEquals(
            SpatialDesignTokensV2.UPSTREAM_ICONS_RS_SHA256,
            sha256Hex(readUpstreamResourceBytes("icons.rs")),
        )
        assertEquals(
            SpatialDesignTokensV2.UPSTREAM_TOKENS_INDEX_TS_SHA256,
            sha256Hex(readUpstreamResourceBytes("tokens-index.ts")),
        )
        assertEquals(
            SpatialDesignTokensV2.UPSTREAM_CONTRACTS_CONFIG_TS_SHA256,
            sha256Hex(readUpstreamResourceBytes("contracts-config.ts")),
        )
    }

    @Test
    fun perHostViewerOverridesEnforceControllerSideBoundaryAndInheritance() {
        assertTrue(SpatialPerHostViewerOverridesV2.CONTROLLER_SIDE_ONLY)
        assertFalse(SpatialPerHostViewerOverridesV2.MUTATES_REMOTE_HOST_DEFAULTS)
        assertTrue(SpatialPerHostViewerOverridesV2.PERSISTS_ON_CONTROLLER_LOCAL_DEVICE)
        assertFalse(SpatialPerHostViewerOverridesV2.WRITES_SESSION_LOG)
        assertFalse(SpatialPerHostViewerOverridesV2.WRITES_CREDENTIALS)
        assertEquals(SpatialRoleDomainV2.VIEWER, SpatialPerHostViewerOverridesV2.ROLE_DOMAIN)
        assertEquals(SpatialRoleDomainV2.VIEWER, SpatialDesignTokensV2.viewerRoleDomain)
        assertEquals(
            listOf(
                "quality_preset",
                "target_fps",
                "display_scale_mode",
                "enable_audio",
                "enable_clipboard_sync",
                "privacy_screen",
                "view_only",
            ),
            SpatialPerHostViewerOverridesV2.FIELD_NAMES,
        )
        assertEquals(SpatialPerHostViewerOverridesV2.FIELD_NAMES, SpatialDesignTokensV2.perHostViewerOverrideFields)

        val empty: PerHostViewerOverrides = SpatialDesignTokensV2.perHostViewerOverridesContract
        assertFalse(empty.hasAnyOverride())
        assertEquals(emptyMap<String, Any>(), empty.toWireMap())
        assertEquals("{}", empty.encodeWireJson())
        assertEquals(empty, PerHostViewerOverrides.decodeWireJson("{}"))

        val hostDefaults = SpatialHostViewerDefaultsV2(
            qualityPreset = SpatialQualityPresetV2.CODING_SHARP,
            targetFps = 60,
            displayScaleMode = SpatialDisplayScaleModeV2.FIT,
            enableAudio = true,
            enableClipboardSync = true,
            privacyScreen = false,
            viewOnly = false,
        )
        assertEquals(
            SpatialEffectiveViewerConfigV2(
                qualityPreset = SpatialQualityPresetV2.CODING_SHARP,
                targetFps = 60,
                displayScaleMode = SpatialDisplayScaleModeV2.FIT,
                enableAudio = true,
                enableClipboardSync = true,
                privacyScreen = false,
                viewOnly = false,
            ),
            empty.resolveAgainst(hostDefaults),
        )

        val partial = PerHostViewerOverrides(
            qualityPreset = SpatialQualityPresetV2.BANDWIDTH_SAVER,
            targetFps = 30,
            viewOnly = true,
        )
        assertTrue(partial.hasAnyOverride())
        val resolved = partial.resolveAgainst(hostDefaults)
        assertEquals(SpatialQualityPresetV2.BANDWIDTH_SAVER, resolved.qualityPreset)
        assertEquals(30, resolved.targetFps)
        assertEquals(SpatialDisplayScaleModeV2.FIT, resolved.displayScaleMode)
        assertTrue(resolved.enableAudio)
        assertTrue(resolved.enableClipboardSync)
        assertFalse(resolved.privacyScreen)
        assertTrue(resolved.viewOnly)
        // Host defaults remain untouched after resolution.
        assertEquals(SpatialQualityPresetV2.CODING_SHARP, hostDefaults.qualityPreset)
        assertEquals(60, hostDefaults.targetFps)
        assertFalse(hostDefaults.viewOnly)

        val full = PerHostViewerOverrides(
            qualityPreset = SpatialQualityPresetV2.SMOOTH,
            targetFps = 240,
            displayScaleMode = SpatialDisplayScaleModeV2.ACTUAL,
            enableAudio = false,
            enableClipboardSync = false,
            privacyScreen = true,
            viewOnly = true,
        )
        assertEquals(full, PerHostViewerOverrides.fromWireMap(full.toWireMap()))
        assertEquals(full, PerHostViewerOverrides.decodeWireJson(full.encodeWireJson()))
        assertEquals(15, PerHostViewerOverrides(targetFps = 15).targetFps)
        assertEquals(240, PerHostViewerOverrides(targetFps = 240).targetFps)
        assertEquals(
            empty,
            PerHostViewerOverrides.decodeWireJson("""{"quality_preset":null,"target_fps":null,"view_only":null}"""),
        )
        assertEquals(
            PerHostViewerOverrides(qualityPreset = SpatialQualityPresetV2.SMOOTH),
            PerHostViewerOverrides.decodeWireJson("""{"quality_preset":"\u0053mooth"}"""),
        )
    }

    @Test
    fun perHostViewerOverridesRejectInvalidWirePayloadsAndBounds() {
        assertThrowsIllegalArgument { PerHostViewerOverrides(targetFps = 14) }
        assertThrowsIllegalArgument { PerHostViewerOverrides(targetFps = 241) }
        assertThrowsIllegalArgument {
            SpatialHostViewerDefaultsV2(
                qualityPreset = SpatialQualityPresetV2.CODING_SHARP,
                targetFps = 14,
                displayScaleMode = SpatialDisplayScaleModeV2.FIT,
                enableAudio = true,
                enableClipboardSync = true,
                privacyScreen = false,
                viewOnly = false,
            )
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("allow_power_control" to true))
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("target_fps" to 60.5))
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("target_fps" to Long.MAX_VALUE))
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("target_fps" to "60"))
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("enable_audio" to "true"))
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("quality_preset" to "Ultra"))
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.fromWireMap(mapOf("display_scale_mode" to "cover"))
        }
        assertThrowsIllegalArgument { PerHostViewerOverrides.decodeWireJson("[]") }
        assertThrowsIllegalArgument { PerHostViewerOverrides.decodeWireJson("null") }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":60,"target_fps":120}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":60,}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":60} {}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":60.0}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":060}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":6e1}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":9999999999}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":1e400}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":-1e400}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("{\u00A0\"target_fps\":60}")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"target_fps":{}}""")
        }
        assertThrowsIllegalArgument {
            PerHostViewerOverrides.decodeWireJson("""{"lock_on_disconnect":true}""")
        }
    }

    @Test
    fun upstreamSnapshotParityMatchesAllFiveFrozenFiles() {
        val snapshot = SpatialDesignTokensV2.paritySnapshot
        val tokensJson = readUpstreamResourceText("design-tokens.json")
        val tokensCss = readUpstreamResourceText("tokens.css")
        val tokensIndexTs = readUpstreamResourceText("tokens-index.ts")
        val iconsRs = readUpstreamResourceText("icons.rs")
        val contractsConfigTs = readUpstreamResourceText("contracts-config.ts")

        assertEquals(emptyList<Any>(), SpatialUpstreamTokenParityV2.compareDesignTokensJson(tokensJson, snapshot))
        assertEquals(emptyList<Any>(), SpatialUpstreamTokenParityV2.compareTokensCss(tokensCss, snapshot))
        assertEquals(emptyList<Any>(), SpatialUpstreamTokenParityV2.compareTokensIndexTs(tokensIndexTs, snapshot))
        assertEquals(emptyList<Any>(), SpatialUpstreamTokenParityV2.compareIconsRs(iconsRs, snapshot.iconLibrary))
        assertEquals(emptyList<Any>(), SpatialUpstreamTokenParityV2.compareContractsConfigTs(contractsConfigTs))
    }

    @Test
    fun upstreamSnapshotParityDetectsDriftAndShadowedComments() {
        val snapshot = SpatialDesignTokensV2.paritySnapshot
        val driftedJson = readUpstreamResourceText("design-tokens.json")
            .replace("\"semibold\": 600", "\"semibold\": 600,\n      \"bold\": 700")
            .replace("\"danger\": \"#FB7185\"", "\"danger\": \"#FB7185\",\n        \"unexpected\": \"#123456\"")
        val jsonIssues = SpatialUpstreamTokenParityV2.compareDesignTokensJson(driftedJson, snapshot)
        assertTrue(jsonIssues.any { it.path == "meta.weights.keys" })
        assertTrue(jsonIssues.any { it.path == "meta.colors.dark.keys" })

        val brokenCss = readUpstreamResourceText("tokens.css")
            .replace(".surface-always-dark {\n    color-scheme: only dark;", ".surface-always-dark {\n    --note-color-scheme: only dark;\n    color-scheme: light;")
            .replace("--weight-semibold: 600;", "--weight-semibold: 700;")
            .replace("--ctrl-h-md: 34px;", "--ctrl-h-md: 36px;")
            .replace("--radius-ctrl-md: 9px;", "--radius-ctrl-md: 10px;")
            .replace("--gap-grid: 12px;", "--gap-grid: 14px;")
        val cssIssues = SpatialUpstreamTokenParityV2.compareTokensCss(brokenCss, snapshot)
        assertTrue(cssIssues.any { it.path == "css..surface-always-dark.color-scheme" })
        assertTrue(cssIssues.any { it.path == "css.--weight-semibold" })
        assertTrue(cssIssues.any { it.path == "css.--ctrl-h-md" })
        assertTrue(cssIssues.any { it.path == "css.--radius-ctrl-md" })
        assertTrue(cssIssues.any { it.path == "css.--gap-grid" })

        val missingConstTs = readUpstreamResourceText("tokens-index.ts")
            .replace("export const ICON_SIZES =", "export const REMOVED_ICON_SIZES =")
        assertTrue(
            SpatialUpstreamTokenParityV2.compareTokensIndexTs(missingConstTs, snapshot)
                .any { it.path == "tokens-index.ICON_SIZES" },
        )

        val wrongTypeConstTs = readUpstreamResourceText("tokens-index.ts")
            .replace(
                "export const ICON_SIZES = {\n  xs: 12,\n  sm: 14,\n  md: 16,\n  lg: 17,\n  cardTitle: 18,\n  dock: 19,\n} as const;",
                "export const ICON_SIZES = [12, 14] as const;",
            )
            .replace("semibold: 600,", "semibold: 600,\n  bold: 700,")
        val wrongTypeIssues = SpatialUpstreamTokenParityV2.compareTokensIndexTs(wrongTypeConstTs, snapshot)
        assertTrue(wrongTypeIssues.any { it.path == "tokens-index.ICON_SIZES" && it.expected == "object" })
        assertTrue(wrongTypeIssues.any { it.path == "tokens-index.TYPOGRAPHY_WEIGHTS.keys" })

        val badIconSizesTs = readUpstreamResourceText("tokens-index.ts")
            .replace("dock: 19,", "dock: \"19px\",")
        assertTrue(
            SpatialUpstreamTokenParityV2.compareTokensIndexTs(badIconSizesTs, snapshot)
                .any { it.path == "tokens-index.ICON_SIZES" },
        )

        val driftedContractsTs = readUpstreamResourceText("contracts-config.ts")
            .replace("Never mutates the remote Host's own default configuration.", "Mutates Host defaults.")
            .replace("z.number().int().min(15).max(240).nullable().optional()", "z.number().int().min(1).max(240).nullable().optional()")
        val contractIssues = SpatialUpstreamTokenParityV2.compareContractsConfigTs(driftedContractsTs)
        assertTrue(contractIssues.any { it.path == "contracts.host-default-boundary" })
        assertTrue(contractIssues.any { it.path == "contracts.target_fps.bounds" })
    }

    private fun readUpstreamResourceBytes(fileName: String): ByteArray {
        val stream = requireNotNull(
            javaClass.classLoader.getResourceAsStream("design-system-upstream/$fileName"),
        ) { "Missing upstream resource: $fileName" }
        return stream.use { it.readBytes() }
    }

    private fun readUpstreamResourceText(fileName: String): String =
        readUpstreamResourceBytes(fileName).toString(Charsets.UTF_8)

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }

    private fun assertColor(canonical: String, token: SpatialColorTokenV2) {
        assertEquals(canonical, token.canonical)
        assertTrue(token.red in 0..255 && token.green in 0..255 && token.blue in 0..255)
        assertTrue(token.alpha.isFinite() && token.alpha in 0f..1f)
        if (canonical.startsWith("#")) {
            assertEquals(canonical.uppercase(), token.hex)
            assertEquals(1f, token.alpha, 0f)
        }
    }

    private fun assertControl(
        token: com.spatialworkbench.agentworkbench.spatialkit.SpatialControlTokensV2,
        height: Int,
        mobileHeight: Int,
        font: Float,
        icon: Int,
        padX: Int,
        radius: Int,
    ) {
        assertEquals(height, token.heightDp)
        assertEquals(mobileHeight, token.mobileHeightDp)
        assertEquals(font, token.fontSizeSp, 0f)
        assertEquals(icon, token.iconSizePx)
        assertEquals(padX, token.horizontalPaddingDp)
        assertEquals(radius, token.cornerRadiusDp)
    }

    private fun assertNotEquals(first: Any?, second: Any?) {
        assertFalse(first == second)
    }

    private fun spatialHud(): SpatialHudContractV2 = SpatialHudContractV2()

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
