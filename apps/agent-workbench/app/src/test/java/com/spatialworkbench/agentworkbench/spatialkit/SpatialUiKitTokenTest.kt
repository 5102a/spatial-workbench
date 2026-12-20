package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpatialUiKitTokenTest {

    @Test
    fun controlSizeMatrixMatchesV2TokensForXsThroughLg() {
        val expected = mapOf(
            SpatialControlSizeV2.XS to listOf(22, 22, 12, 8, 999),
            SpatialControlSizeV2.SM to listOf(28, 32, 14, 10, 7),
            SpatialControlSizeV2.MD to listOf(34, 38, 16, 14, 9),
            SpatialControlSizeV2.LG to listOf(40, 48, 17, 16, 11),
        )
        val expectedPicoFontSizes = mapOf(
            SpatialControlSizeV2.XS to 12.5f,
            SpatialControlSizeV2.SM to 12.5f,
            SpatialControlSizeV2.MD to 13f,
            SpatialControlSizeV2.LG to 14f,
        )

        SpatialControlSizeV2.entries.forEach { size ->
            val control = SpatialPrimitiveTokens.control(size)
            val reference = SpatialDesignTokensV2.controls.first { it.size == size }
            val pico = SpatialDesignTokensV2.controlsAndroidPico.first { it.size == size }
            val values = listOf(
                control.heightDp,
                control.mobileHeightDp,
                control.iconSizePx,
                control.horizontalPaddingDp,
                control.cornerRadiusDp,
            )
            assertEquals("Control matrix mismatch for $size", expected.getValue(size), values)
            assertEquals(size, control.size)
            assertEquals(reference.heightDp, control.heightDp)
            assertEquals(reference.mobileHeightDp, control.mobileHeightDp)
            assertEquals(reference.iconSizePx, control.iconSizePx)
            assertEquals(reference.horizontalPaddingDp, control.horizontalPaddingDp)
            assertEquals(reference.cornerRadiusDp, control.cornerRadiusDp)
            assertEquals(pico, control)
            assertEquals(expectedPicoFontSizes.getValue(size), control.fontSizeSp, 1e-6f)
            assertTrue(control.fontSizeSp >= SpatialOpticalOverridesV2.PICO_MIN_READABLE_FONT_SP)
        }
        assertEquals(4, SpatialDesignTokensV2.controls.size)
        assertEquals(11f, SpatialDesignTokensV2.controls.first { it.size == SpatialControlSizeV2.XS }.fontSizeSp, 0f)
        assertEquals(12f, SpatialDesignTokensV2.controls.first { it.size == SpatialControlSizeV2.SM }.fontSizeSp, 0f)
    }

    @Test
    fun compactFlagMapsToSmAndDefaultMapsToMd() {
        assertEquals(SpatialControlSizeV2.SM, SpatialPrimitiveTokens.controlFor(compact = true).size)
        assertEquals(SpatialControlSizeV2.MD, SpatialPrimitiveTokens.controlFor(compact = false).size)
        assertEquals(28, SpatialPrimitiveTokens.controlFor(compact = true).heightDp)
        assertEquals(34, SpatialPrimitiveTokens.controlFor(compact = false).heightDp)
    }

    @Test
    fun typographyStylesUseV2TokensAndAllowedWeights() {
        val pico = SpatialDesignTokensV2.typographyAndroidPico
        val expectedRoles = listOf(
            SpatialTypographyRoleV2.PAGE_TITLE to SpatialTypography.windowTitle,
            SpatialTypographyRoleV2.SECTION_TITLE to SpatialTypography.sectionTitle,
            SpatialTypographyRoleV2.CARD_TITLE to SpatialTypography.cardTitle,
            SpatialTypographyRoleV2.BODY to SpatialTypography.body,
            SpatialTypographyRoleV2.CONTROL to SpatialTypography.button,
            SpatialTypographyRoleV2.CAPTION to SpatialTypography.meta,
            SpatialTypographyRoleV2.TELEMETRY_MONO to SpatialTypography.telemetryMono,
        )
        expectedRoles.forEach { (role, style) ->
            val token = pico.forRole(role)
            assertEquals(token, SpatialPrimitiveTokens.typography(role))
            assertEquals(token.fontSizeSp.sp, style.fontSize)
            assertEquals((token.fontSizeSp * token.lineHeightMultiplier).sp, style.lineHeight)
            assertEquals((token.fontSizeSp * token.letterSpacingEm).sp, style.letterSpacing)
            val expectedWeight = when (token.weight) {
                SpatialFontWeightV2.REGULAR -> FontWeight.Normal
                SpatialFontWeightV2.MEDIUM -> FontWeight.Medium
                SpatialFontWeightV2.SEMIBOLD -> FontWeight.SemiBold
            }
            assertEquals(expectedWeight, style.fontWeight)
            assertTrue(style.fontSize!!.value >= SpatialOpticalOverridesV2.PICO_MIN_READABLE_FONT_SP)
        }

        assertEquals(FontFamily.Monospace, SpatialTypography.telemetryMono.fontFamily)
        assertEquals("tnum", SpatialTypography.telemetryMono.fontFeatureSettings)
        assertEquals(12.5f.sp, SpatialTypography.buttonCompact.fontSize)
        assertEquals(13f.sp, SpatialTypography.button.fontSize)
        assertEquals(12.5f.sp, SpatialTypography.badge.fontSize)

        val allowedWeights = setOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)
        listOf(
            SpatialTypography.windowTitle,
            SpatialTypography.sectionTitle,
            SpatialTypography.cardTitle,
            SpatialTypography.body,
            SpatialTypography.button,
            SpatialTypography.buttonCompact,
            SpatialTypography.meta,
            SpatialTypography.badge,
            SpatialTypography.telemetryMono,
        ).forEach { style ->
            assertTrue("Weight ${style.fontWeight} is outside v2 400/500/600", allowedWeights.contains(style.fontWeight))
        }
        assertEquals(listOf(400, 500, 600), SpatialDesignTokensV2.weights)
    }

    @Test
    fun colorsComeFromV2ThemeTokens() {
        val darkAccent = SpatialDesignTokensV2.dark.colors.accent
        val lightAccent = SpatialDesignTokensV2.light.colors.accent
        val darkCompose = darkAccent.toComposeColor()
        val lightCompose = lightAccent.toComposeColor()

        assertEquals(darkAccent.red / 255f, darkCompose.red, 1e-6f)
        assertEquals(darkAccent.green / 255f, darkCompose.green, 1e-6f)
        assertEquals(darkAccent.blue / 255f, darkCompose.blue, 1e-6f)
        assertEquals(darkAccent.alpha, darkCompose.alpha, 1e-6f)
        assertEquals(lightAccent.red / 255f, lightCompose.red, 1e-6f)
        assertEquals(lightAccent.green / 255f, lightCompose.green, 1e-6f)
        assertEquals(lightAccent.blue / 255f, lightCompose.blue, 1e-6f)
        assertNotEquals(darkCompose, lightCompose)

        val halfAlpha = darkAccent.toComposeColor(alphaScale = 0.5f)
        assertEquals((darkAccent.alpha * 0.5f), halfAlpha.alpha, COLOR_CHANNEL_TOLERANCE)
        val clamped = darkAccent.toComposeColor(alphaScale = 5f)
        assertEquals(1f, clamped.alpha, 1e-6f)

        SpatialUiThemeId.entries.forEach { themeId ->
            val theme = SpatialDesignSystemRegistry.resolveV2Tokens(themeId)
            assertNotNull(theme.colors.accent)
            assertTrue(theme.colors.accent.canonical.isNotBlank())
            assertEquals(theme.theme, SpatialDesignSystemRegistry.resolveV2Theme(themeId))
        }
    }

    @Test
    fun colorMixingPreservesChannelsAndClampsFraction() {
        val base = Color(red = 0.2f, green = 0.4f, blue = 0.6f, alpha = 0.8f)
        val accent = Color(red = 0.8f, green = 0.6f, blue = 0.2f, alpha = 0.4f)
        val mixed = mixColors(base, accent, 0.25f, alpha = 0.9f)

        // Compose Color quantizes channels to 8-bit (1/255) precision.
        assertEquals(0.2f * 0.75f + 0.8f * 0.25f, mixed.red, COLOR_CHANNEL_TOLERANCE)
        assertEquals(0.4f * 0.75f + 0.6f * 0.25f, mixed.green, COLOR_CHANNEL_TOLERANCE)
        assertEquals(0.6f * 0.75f + 0.2f * 0.25f, mixed.blue, COLOR_CHANNEL_TOLERANCE)
        assertEquals(0.9f, mixed.alpha, COLOR_CHANNEL_TOLERANCE)

        val clampedLow = mixColors(base, accent, -3f)
        assertEquals(base.red, clampedLow.red, COLOR_CHANNEL_TOLERANCE)
        assertEquals(base.alpha, clampedLow.alpha, COLOR_CHANNEL_TOLERANCE)
        val clampedHigh = mixColors(base, accent, 7f)
        assertEquals(accent.red, clampedHigh.red, COLOR_CHANNEL_TOLERANCE)
        assertEquals(accent.green, clampedHigh.green, COLOR_CHANNEL_TOLERANCE)
        assertEquals(accent.blue, clampedHigh.blue, COLOR_CHANNEL_TOLERANCE)
        assertEquals(base.alpha, clampedHigh.alpha, COLOR_CHANNEL_TOLERANCE)
    }

    @Test
    fun controlStateResolverCoversSelectedDisabledAndFocus() {
        val focusedSelected = SpatialPrimitiveSemantics.control(
            enabled = true,
            loading = false,
            selected = true,
            focused = true,
            hovered = false,
            pressed = false,
        )
        assertTrue(focusedSelected.interactiveEnabled)
        assertTrue(focusedSelected.selected)
        assertTrue(focusedSelected.focusRingVisible)
        assertEquals(1f, focusedSelected.disabledAlpha, 0f)
        assertEquals(1f, focusedSelected.pressedScale, 0f)

        val disabled = SpatialPrimitiveSemantics.control(
            enabled = false,
            loading = false,
            selected = true,
            focused = true,
            hovered = true,
            pressed = true,
        )
        assertFalse(disabled.interactiveEnabled)
        assertFalse(disabled.focusRingVisible)
        assertEquals(0.45f, disabled.disabledAlpha, 0f)
        assertEquals(1f, disabled.pressedScale, 0f)

        val loading = SpatialPrimitiveSemantics.control(
            enabled = true,
            loading = true,
            selected = false,
            focused = true,
            hovered = true,
            pressed = true,
        )
        assertFalse(loading.interactiveEnabled)
        assertFalse(loading.focusRingVisible)
        assertEquals(1f, loading.disabledAlpha, 0f)
        assertEquals(1f, loading.pressedScale, 0f)

        val hovered = SpatialPrimitiveSemantics.control(
            enabled = true,
            loading = false,
            selected = false,
            focused = false,
            hovered = true,
            pressed = false,
        )
        assertEquals(1.02f, hovered.pressedScale, 0f)
        assertFalse(hovered.focusRingVisible)

        val pressed = hovered.copy(pressed = true)
        assertEquals(0.97f, pressed.pressedScale, 0f)
    }

    @Test
    fun tabStateResolverExposesRoleTabSelectedIndicatorAndFocus() {
        val selected = SpatialPrimitiveSemantics.tab(selected = true, enabled = true, focused = true)
        assertEquals(Role.Tab, selected.role)
        assertTrue(selected.semanticsSelected)
        assertTrue(selected.indicatorVisible)
        assertTrue(selected.focusRingVisible)

        val unselected = SpatialPrimitiveSemantics.tab(selected = false, enabled = true, focused = false)
        assertEquals(Role.Tab, unselected.role)
        assertFalse(unselected.semanticsSelected)
        assertFalse(unselected.indicatorVisible)
        assertFalse(unselected.focusRingVisible)

        val disabled = SpatialPrimitiveSemantics.tab(selected = true, enabled = false, focused = true)
        assertEquals(Role.Tab, disabled.role)
        assertTrue(disabled.semanticsSelected)
        assertTrue(disabled.indicatorVisible)
        assertFalse(disabled.focusRingVisible)
    }

    @Test
    fun tabsSourceWiresRoleTabSelectedSemanticsAndVisibleIndicator() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        val tabsBody = functionBody(source, "fun SpatialTabs(")
        assertTrue("SpatialTabs must group selectable tabs", tabsBody.contains("selectableGroup()"))
        assertTrue("SpatialTabs must use Modifier.selectable", tabsBody.contains(".selectable("))
        assertTrue("SpatialTabs must set Role.Tab via resolver", tabsBody.contains("role = tabState.role"))
        assertTrue("SpatialTabs must set selected semantics", tabsBody.contains("this.selected = tabState.semanticsSelected"))
        assertTrue("SpatialTabs must render a visible selected indicator", tabsBody.contains("tabState.indicatorVisible"))
        assertTrue("SpatialTabs must animate with motion tokens", tabsBody.contains("SpatialMotion.tweenSpec"))
        assertTrue("SpatialTabs must honor reduced motion", tabsBody.contains("LocalSpatialReducedMotion.current"))

        assertTrue(source.contains("collectIsFocusedAsState"))
        assertTrue(source.contains("focusRingVisible"))
        assertTrue(source.contains("disabled()"))

        val segmentedBody = functionBody(source, "fun SpatialSegmentedControl(")
        assertTrue(segmentedBody.contains("SpatialPrimitiveTokens.controlFor(compact)"))
        assertTrue(segmentedBody.contains("this.selected = selected"))

        val buttonBody = functionBody(source, "fun SpatialGlassButton(")
        assertTrue(buttonBody.contains("SpatialPrimitiveTokens.controlFor(compact)"))
        assertTrue(buttonBody.contains("controlTextStyle(control)"))
        assertTrue(buttonBody.contains("SpatialIconSize.forControlSize(control.size)"))
        assertTrue(buttonBody.contains("springSnappy"))

        val providerBody = functionBody(source, "fun SpatialThemeProvider(")
        assertTrue(providerBody.contains("resolveV2Tokens(themeId)"))
        assertTrue(providerBody.contains("LocalSpatialV2Tokens provides v2Tokens"))
        assertTrue(providerBody.contains("LocalSpatialReducedMotion provides effectiveReducedMotion"))
    }

    @Test
    fun primitivesHaveNoHardcodedColorLiterals() {
        val files = listOf(
            "SpatialUiKit.kt",
            "SpatialIcon.kt",
            "SpatialMotion.kt",
        )
        val literalPatterns = listOf(
            Regex("""Color\s*\(\s*0x"""),
            Regex("""#[0-9A-Fa-f]{6}"""),
            Regex("""rgba\s*\("""),
        )
        val namedColorPattern = Regex(
            """Color\.(White|Black|Transparent|Red|Green|Blue|Gray|Yellow|Cyan|Magenta)\b""",
        )

        files.forEach { fileName ->
            val source = locateAppFile(MAIN_SPATIALKIT + fileName).readText()
            literalPatterns.forEach { pattern ->
                val match = pattern.find(source)
                assertTrue(
                    "$fileName must not contain hardcoded color literal ${pattern.pattern} (found: ${match?.value})",
                    match == null,
                )
            }
            if (fileName != "SpatialIcon.kt") {
                val match = namedColorPattern.find(source)
                assertTrue(
                    "$fileName must not contain named hardcoded color ${match?.value}",
                    match == null,
                )
            }
        }

        val uiKitSource = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        assertTrue(uiKitSource.contains("LocalSpatialV2Tokens.current"))
        assertTrue(uiKitSource.contains(".toComposeColor("))
        assertTrue(uiKitSource.contains("SpatialDesignTokensV2.spacing"))
        assertTrue(uiKitSource.contains("SpatialDesignTokensV2.radii"))
        assertTrue(uiKitSource.contains("SpatialMotion.picoCompositorEyeGazeLatencyMs"))
    }
}

private const val COLOR_CHANNEL_TOLERANCE = 0.005f

private const val MAIN_SPATIALKIT =
    "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/"

internal fun locateAppFile(relativeToApp: String): File {
    val candidates = listOf(
        File(relativeToApp),
        File("app/$relativeToApp"),
        File("../$relativeToApp"),
        File("apps/agent-workbench/$relativeToApp"),
        File("apps/agent-workbench/app/$relativeToApp"),
    )
    return candidates.firstOrNull { it.isFile }
        ?: error("Unable to locate app file '$relativeToApp' from ${File(".").absolutePath}")
}

private fun functionBody(source: String, declaration: String): String {
    val start = source.indexOf(declaration)
    assertTrue("Missing declaration $declaration", start >= 0)
    val nextComposable = source.indexOf("\n@Composable\nfun ", start + declaration.length)
    val nextPrivate = source.indexOf("\nprivate ", start + declaration.length)
    val candidates = listOf(nextComposable, nextPrivate).filter { it > start }
    val end = candidates.minOrNull() ?: source.length
    return source.substring(start, end)
}
