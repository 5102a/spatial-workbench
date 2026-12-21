package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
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
    fun tabStateMatrixCoversEverySelectedEnabledFocusedCombination() {
        listOf(true, false).forEach { selected ->
            listOf(true, false).forEach { enabled ->
                listOf(true, false).forEach { focused ->
                    val state = SpatialPrimitiveSemantics.tab(
                        selected = selected,
                        enabled = enabled,
                        focused = focused,
                    )
                    assertEquals(Role.Tab, state.role)
                    assertEquals(selected, state.semanticsSelected)
                    assertEquals(selected, state.indicatorVisible)
                    assertEquals(enabled && focused, state.focusRingVisible)
                }
            }
        }
    }

    @Test
    fun controlStateMatrixCoversEveryInteractionCombination() {
        listOf(true, false).forEach { enabled ->
            listOf(true, false).forEach { loading ->
                listOf(true, false).forEach { selected ->
                    listOf(true, false).forEach { focused ->
                        listOf(true, false).forEach { hovered ->
                            listOf(true, false).forEach { pressed ->
                                val state = SpatialPrimitiveSemantics.control(
                                    enabled = enabled,
                                    loading = loading,
                                    selected = selected,
                                    focused = focused,
                                    hovered = hovered,
                                    pressed = pressed,
                                )
                                val interactive = enabled && !loading
                                assertEquals(interactive, state.interactiveEnabled)
                                assertEquals(selected, state.selected)
                                assertEquals(interactive && focused, state.focusRingVisible)
                                assertEquals(if (enabled) 1f else 0.45f, state.disabledAlpha, 0f)
                                val expectedScale = when {
                                    !interactive -> 1f
                                    pressed -> 0.97f
                                    hovered -> 1.02f
                                    else -> 1f
                                }
                                assertEquals(expectedScale, state.pressedScale, 0f)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun reducedMotionZeroesEveryMotionEntryPoint() {
        assertEquals(150, SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.FAST, reducedMotion = false).durationMillis)
        assertEquals(220, SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.BASE, reducedMotion = false).durationMillis)
        assertEquals(0, SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.FAST, reducedMotion = true).durationMillis)
        assertEquals(0, SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.BASE, reducedMotion = true).durationMillis)
        assertTrue(SpatialMotion.springSnappy<Float>(reducedMotion = true) is SnapSpec<Float>)
        assertTrue(SpatialMotion.springGentle<Float>(reducedMotion = true) is SnapSpec<Float>)
        assertTrue(SpatialMotion.springSnappy<Float>(reducedMotion = false) is SpringSpec<Float>)
        assertTrue(SpatialMotion.springGentle<Float>(reducedMotion = false) is SpringSpec<Float>)
        assertEquals(16, SpatialMotion.eyeGazeHoverTween().durationMillis)
    }

    @Test
    fun everyAnimationCallSiteDerivesSpecsFromSpatialMotion() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        val specDrivenCalls = listOf(
            "animateColorAsState(",
            "animateFloatAsState(",
            "animateDpAsState(",
        )
        val offsets = mutableListOf<Int>()
        specDrivenCalls.forEach { call ->
            var index = source.indexOf(call)
            while (index >= 0) {
                offsets += index
                index = source.indexOf(call, index + call.length)
            }
        }
        offsets.sort()
        assertTrue("Expected at least 14 spec-driven animation call sites, found ${offsets.size}", offsets.size >= 14)
        offsets.forEach { index ->
            val nextBoundary = offsets.firstOrNull { it > index } ?: source.length
            val argumentWindow = source.substring(index, minOf(nextBoundary, index + 800))
            assertTrue(
                "Animation call at offset $index must use a SpatialMotion spec",
                argumentWindow.contains("animationSpec = SpatialMotion."),
            )
            assertTrue(
                "Animation call at offset $index must honor reduced motion",
                argumentWindow.contains("reducedMotion"),
            )
        }

        val loopCalls = listOf("infiniteRepeatable(", "animateFloat(")
        val loopOffsets = mutableListOf<Int>()
        loopCalls.forEach { call ->
            var index = source.indexOf(call)
            while (index >= 0) {
                loopOffsets += index
                index = source.indexOf(call, index + call.length)
            }
        }
        assertTrue("Expected the decorative spinner loop to be audited", loopOffsets.isNotEmpty())
        loopOffsets.forEach { index ->
            val window = source.substring(maxOf(0, index - 700), minOf(source.length, index + 700))
            assertTrue(
                "Decorative loop at offset $index must be guarded by reduced motion",
                window.contains("reducedMotion"),
            )
        }
    }

    @Test
    fun tabsApplySelectableAndSemanticsOnTheSameModifierChain() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        val tabsBody = functionBody(source, "fun SpatialTabs(")
        val tabBox = callArguments(tabsBody, "Box(")

        assertTrue(tabBox.contains(".selectable("))
        assertTrue(tabBox.contains(".semantics(mergeDescendants = true)"))
        assertTrue(tabBox.contains(".hoverable(interactionSource)"))
        assertTrue(tabBox.contains("enabled = tabState.enabled"))
        assertTrue(tabBox.contains("role = tabState.role"))
        assertTrue(tabBox.contains("this.selected = tabState.semanticsSelected"))
        assertTrue(tabBox.contains("contentDescription = label"))
        assertTrue(tabBox.contains("onClick = { onSelect(idx) }"))
        assertFalse("The tab box must not be the outer selectable group", tabBox.contains("selectableGroup()"))

        assertTrue(
            "The tab selector must live inside the selectable group",
            tabsBody.indexOf("selectableGroup()") < tabsBody.indexOf("Box("),
        )
        assertTrue(tabsBody.contains("if (tabState.indicatorVisible) accent else accent.copy(alpha = 0f)"))
        val indicatorIndex = tabsBody.indexOf(".align(Alignment.BottomCenter)")
        assertTrue("Tab indicator must be rendered unconditionally", indicatorIndex > 0)
        val indicatorWindow = tabsBody.substring(indicatorIndex, minOf(tabsBody.length, indicatorIndex + 300))
        assertTrue(indicatorWindow.contains(".background(indicatorColor)"))
    }

    private data class BoxCall(
        val args: String,
        val body: String?,
    )

    @Test
    fun tabIndicatorIsNestedInMatchParentOverlaySoWrapContentTabsKeepTheirWidth() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        val tabsBody = functionBody(source, "fun SpatialTabs(")
        val tabsCode = codeOnly(tabsBody)

        // A bare fillMaxWidth() indicator child expands to the Row's remaining max width, so in
        // wrap-content mode the first tab swallowed the whole row (on the PICO 16:9 panel only
        // 控制端 rendered and search/close collapsed to zero width). The indicator must be hosted
        // in a matchParentSize() overlay that does not feed the tab's own width measurement.
        val bottomAlign = Regex("""\.\s*align\s*\(\s*Alignment\.BottomCenter\s*\)""")
        val fullWidth = Regex("""\.\s*fillMaxWidth\s*\(\s*\)""")
        val indicatorHeight = Regex("""\.\s*height\s*\(\s*2\.dp\s*\)""")
        val indicatorBackground = Regex("""\.\s*background\s*\(\s*indicatorColor\s*\)""")
        val matchParent = Regex("""\.\s*matchParentSize\s*\(\s*\)""")

        val overlayHosts = boxCalls(tabsCode).filter { box ->
            val body = box.body ?: return@filter false
            matchParent.containsMatchIn(box.args) &&
                bottomAlign.containsMatchIn(body) &&
                fullWidth.containsMatchIn(body) &&
                indicatorHeight.containsMatchIn(body) &&
                indicatorBackground.containsMatchIn(body)
        }
        assertEquals(
            "SpatialTabs must host the indicator in exactly one matchParentSize overlay",
            1,
            overlayHosts.size,
        )
        val overlay = overlayHosts.single()
        val overlayBody = overlay.body!!
        assertTrue("Overlay must carry matchParentSize()", matchParent.containsMatchIn(overlay.args))
        assertTrue("Overlay must anchor its indicator at the bottom center", bottomAlign.containsMatchIn(overlayBody))
        assertTrue("Overlay must size its indicator to full width", fullWidth.containsMatchIn(overlayBody))
        assertTrue("Overlay must give its indicator 2dp height", indicatorHeight.containsMatchIn(overlayBody))
        assertTrue("Overlay must tint its indicator with indicatorColor", indicatorBackground.containsMatchIn(overlayBody))
        val indicatorBoxes = boxCalls(overlayBody).filter { box ->
            bottomAlign.containsMatchIn(box.args) &&
                fullWidth.containsMatchIn(box.args) &&
                indicatorHeight.containsMatchIn(box.args) &&
                indicatorBackground.containsMatchIn(box.args)
        }
        assertEquals(
            "Indicator inside the matchParentSize overlay must be a single full-width 2dp bottom Box",
            1,
            indicatorBoxes.size,
        )
        val indicatorBox = indicatorBoxes.single()
        assertTrue("Indicator must align to bottom center", bottomAlign.containsMatchIn(indicatorBox.args))
        assertTrue("Indicator must fill the overlay width", fullWidth.containsMatchIn(indicatorBox.args))
        assertTrue("Indicator must be 2dp tall", indicatorHeight.containsMatchIn(indicatorBox.args))
        assertTrue("Indicator must use indicatorColor", indicatorBackground.containsMatchIn(indicatorBox.args))

        // Comment decoys must not satisfy or hide the structural Box scan.
        assertTrue(
            "Comment-only Box decoys must be stripped before structural scanning",
            codeOnly("// Box(modifier = Modifier.matchParentSize()) { Box(Modifier.fillMaxWidth()) }").isBlank(),
        )

        // The tab box itself must not carry the fillMaxWidth() indicator; its wrap-content width
        // comes from the label Text only.
        val tabBox = callArguments(tabsCode, "Box(")
        assertFalse(tabBox.contains(".fillMaxWidth()"))
    }

    private fun boxCalls(code: String): List<BoxCall> {
        val pattern = Regex("""(?<![A-Za-z0-9_])Box\s*\(""")
        val calls = mutableListOf<BoxCall>()
        pattern.findAll(code).forEach { match ->
            val openParen = match.range.last
            val closeParen = scanBalancedCode(code, openParen + 1, '(', ')') - 1
            if (closeParen <= openParen || code.getOrNull(closeParen) != ')') return@forEach
            var cursor = closeParen + 1
            while (cursor < code.length && code[cursor].isWhitespace()) cursor++
            var body: String? = null
            if (code.getOrNull(cursor) == '{') {
                val closeBrace = scanBalancedCode(code, cursor + 1, '{', '}') - 1
                if (closeBrace > cursor && code.getOrNull(closeBrace) == '}') {
                    body = code.substring(cursor + 1, closeBrace)
                }
            }
            calls += BoxCall(
                args = code.substring(openParen + 1, closeParen),
                body = body,
            )
        }
        return calls
    }

    private fun codeOnly(source: String): String {
        val builder = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val skipped = skipCodeLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                repeat(skipped - i) { builder.append(' ') }
                i = skipped
            } else {
                builder.append(source[i])
                i++
            }
        }
        return builder.toString()
    }

    private fun skipCodeLiteralOrComment(source: String, index: Int): Int? {
        if (source.startsWith("//", index)) {
            val newline = source.indexOf('\n', index + 2)
            return if (newline < 0) source.length else newline + 1
        }
        if (source.startsWith("/*", index)) {
            var depth = 1
            var i = index + 2
            while (i < source.length && depth > 0) {
                when {
                    source.startsWith("/*", i) -> {
                        depth++
                        i += 2
                    }
                    source.startsWith("*/", i) -> {
                        depth--
                        i += 2
                    }
                    else -> i++
                }
            }
            return i
        }
        return when (source[index]) {
            '"' -> skipCodeString(source, index)
            '\'' -> skipCodeChar(source, index)
            else -> null
        }
    }

    private fun skipCodeString(source: String, quoteIndex: Int): Int {
        if (source.startsWith("\"\"\"", quoteIndex)) {
            var i = quoteIndex + 3
            while (i < source.length) {
                if (source[i] == '$' && i + 1 < source.length && source[i + 1] == '{') {
                    i = scanBalancedCode(source, i + 2, '{', '}')
                } else if (source.startsWith("\"\"\"", i)) {
                    return i + 3
                } else {
                    i++
                }
            }
            return source.length
        }
        var i = quoteIndex + 1
        while (i < source.length) {
            when {
                source[i] == '\\' && i + 1 < source.length -> i += 2
                source[i] == '"' -> return i + 1
                source[i] == '\n' -> return i
                source[i] == '$' && i + 1 < source.length && source[i + 1] == '{' -> {
                    i = scanBalancedCode(source, i + 2, '{', '}')
                }
                else -> i++
            }
        }
        return source.length
    }

    private fun skipCodeChar(source: String, quoteIndex: Int): Int {
        var i = quoteIndex + 1
        while (i < source.length) {
            when (source[i]) {
                '\\' -> i += 2
                '\'' -> return i + 1
                '\n' -> return i
                else -> i++
            }
        }
        return source.length
    }

    private fun scanBalancedCode(source: String, startAfterOpen: Int, open: Char, close: Char): Int {
        var depth = 1
        var i = startAfterOpen
        while (i < source.length) {
            val skipped = skipCodeLiteralOrComment(source, i)
            if (skipped != null && skipped > i) {
                i = skipped
                continue
            }
            val c = source[i]
            if (c == open) {
                depth++
            } else if (c == close) {
                depth--
                if (depth == 0) return i + 1
            }
            i++
        }
        return source.length
    }

    @Test
    fun panelAndCardRecipesComeFromV2TokensOnly() {
        val spacing = SpatialDesignTokensV2.spacing
        val radii = SpatialDesignTokensV2.radii

        val regularPanel = SpatialPrimitiveTokens.panelRecipe(SpatialDensityV2.REGULAR)
        assertEquals(spacing.cardPadLgDp, regularPanel.paddingXDp)
        assertEquals(spacing.cardPadSmDp, regularPanel.paddingYDp)
        assertEquals(spacing.cardPadSmDp, regularPanel.contentSpacingDp)
        assertEquals(radii.cardLgDp, regularPanel.cornerRadiusDp)

        val compactPanel = SpatialPrimitiveTokens.panelRecipe(SpatialDensityV2.COMPACT)
        assertEquals(spacing.cardPadSmDp, compactPanel.paddingXDp)
        assertEquals(spacing.bentoGridGapMobileDp, compactPanel.paddingYDp)
        assertEquals(spacing.bentoGridGapMobileDp, compactPanel.contentSpacingDp)
        assertEquals(radii.cardLgDp, compactPanel.cornerRadiusDp)

        val regularCard = SpatialPrimitiveTokens.cardRecipe(SpatialDensityV2.REGULAR)
        assertEquals(spacing.cardPadSmDp, regularCard.contentPaddingDp)
        assertEquals(spacing.siblingControlsDp, regularCard.contentSpacingDp)
        assertEquals(radii.cardMdDp, regularCard.cornerRadiusDp)

        val compactCard = SpatialPrimitiveTokens.cardRecipe(SpatialDensityV2.COMPACT)
        assertEquals(spacing.cardPadSmDp, compactCard.contentPaddingDp)
        assertEquals(spacing.inlineIconTextDp, compactCard.contentSpacingDp)
        assertEquals(radii.cardMdDp, compactCard.cornerRadiusDp)

        assertEquals(2, SpatialDensityV2.entries.size)
        assertTrue(compactPanel.paddingXDp < regularPanel.paddingXDp)
        assertTrue(compactCard.contentSpacingDp < regularCard.contentSpacingDp)
    }

    @Test
    fun panelAndCardNoLongerGateOnLegacyV1FlagsOrRawDpDefaults() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        val panelBody = functionBody(source, "fun SpatialPanelScaffold(")
        val cardBody = functionBody(source, "fun SpatialGlassCard(")

        listOf("SpatialPanelScaffold" to panelBody, "SpatialGlassCard" to cardBody).forEach { (name, body) ->
            assertFalse("$name must not read legacy compactDensity", body.contains("compactDensity"))
            assertFalse("$name must not read legacy useAccentTopBar", body.contains("useAccentTopBar"))
            assertFalse("$name must not read legacy theme tokens", body.contains("LocalSpatialThemeTokens"))
            assertFalse("$name must not keep a raw 22.dp default", body.contains("22.dp"))
            assertFalse("$name must not keep a raw 16.dp default", body.contains("16.dp"))
        }

        assertTrue(panelBody.contains("paddingDp: Dp? = null"))
        assertTrue(panelBody.contains("density: SpatialDensityV2 = SpatialDensityV2.REGULAR"))
        assertTrue(panelBody.contains("accentTopBar: Boolean = false"))
        assertTrue(panelBody.contains("SpatialPrimitiveTokens.panelRecipe(density)"))
        assertTrue(panelBody.contains("paddingDp?.let { Modifier.padding(it) }"))

        assertTrue(cardBody.contains("contentPaddingDp: Dp? = null"))
        assertTrue(cardBody.contains("density: SpatialDensityV2 = SpatialDensityV2.REGULAR"))
        assertTrue(cardBody.contains("SpatialPrimitiveTokens.cardRecipe(density)"))
        assertTrue(cardBody.contains("contentPaddingDp ?: recipe.contentPaddingDp.dp"))
    }

    @Test
    fun legacyThemeAliasesMatchFrozenWp00DecisionAndRegistry() {
        val expected = mapOf(
            SpatialUiThemeId.ALPINE_GLASS to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.MIDNIGHT_COCKPIT to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.CYBER_HUD to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.MR_ADAPTIVE to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.WARM_ATELIER to SpatialDesignThemeV2.PORCELAIN_LIGHT,
            SpatialUiThemeId.ZEN_PAPER to SpatialDesignThemeV2.PORCELAIN_LIGHT,
        )
        assertEquals(expected, SpatialThemeAliasesV2.LEGACY_TO_V2)
        assertEquals(SpatialUiThemeId.entries.toSet(), SpatialThemeAliasesV2.LEGACY_TO_V2.keys)
        assertEquals(
            listOf(SpatialDesignThemeV2.SPATIAL_DARK, SpatialDesignThemeV2.PORCELAIN_LIGHT),
            SpatialThemeAliasesV2.dualModes,
        )

        SpatialUiThemeId.entries.forEach { themeId ->
            assertEquals(expected.getValue(themeId), SpatialThemeAliasesV2.v2ThemeFor(themeId))
            assertEquals(
                SpatialDesignSystemRegistry.resolveV2Theme(themeId),
                SpatialThemeAliasesV2.v2ThemeFor(themeId),
            )
            val aliasTokens = SpatialThemeAliasesV2.v2TokensFor(themeId)
            val registryTokens = SpatialDesignSystemRegistry.resolveV2Tokens(themeId)
            assertEquals(registryTokens.theme, aliasTokens.theme)
            assertEquals(registryTokens.colors.accent.canonical, aliasTokens.colors.accent.canonical)
            assertEquals(registryTokens.colors.bg.canonical, aliasTokens.colors.bg.canonical)
        }

        assertEquals(
            listOf(
                SpatialUiThemeId.ALPINE_GLASS,
                SpatialUiThemeId.MIDNIGHT_COCKPIT,
                SpatialUiThemeId.CYBER_HUD,
                SpatialUiThemeId.MR_ADAPTIVE,
            ),
            SpatialThemeAliasesV2.aliasesFor(SpatialDesignThemeV2.SPATIAL_DARK),
        )
        assertEquals(
            listOf(SpatialUiThemeId.WARM_ATELIER, SpatialUiThemeId.ZEN_PAPER),
            SpatialThemeAliasesV2.aliasesFor(SpatialDesignThemeV2.PORCELAIN_LIGHT),
        )
    }

    @Test
    fun aliasesOfTheSameModeShareIdenticalSwatchPreviews() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialUiKit.kt").readText()
        val swatchBody = functionBody(source, "fun SpatialThemeSwatchItem(")
        assertTrue(swatchBody.contains("SpatialThemeAliasesV2.v2TokensFor(themeId)"))

        val previews = SpatialUiThemeId.entries.associateWith { themeId ->
            val tokens = SpatialThemeAliasesV2.v2TokensFor(themeId)
            tokens.colors.accent.toComposeColor() to tokens.colors.bg.toComposeColor()
        }
        val darkPreview = previews.getValue(SpatialUiThemeId.ALPINE_GLASS)
        listOf(
            SpatialUiThemeId.MIDNIGHT_COCKPIT,
            SpatialUiThemeId.CYBER_HUD,
            SpatialUiThemeId.MR_ADAPTIVE,
        ).forEach { alias ->
            assertEquals("Alias $alias must render the same swatch as ALPINE_GLASS", darkPreview, previews.getValue(alias))
        }
        val lightPreview = previews.getValue(SpatialUiThemeId.WARM_ATELIER)
        assertEquals(lightPreview, previews.getValue(SpatialUiThemeId.ZEN_PAPER))
        assertNotEquals(darkPreview, lightPreview)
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

internal const val MAIN_SPATIALKIT =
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

internal fun functionBody(source: String, declaration: String): String {
    // The Kotlin sources are CRLF in this worktree; normalize so declaration boundaries match.
    val normalized = source.replace("\r\n", "\n")
    val start = normalized.indexOf(declaration)
    assertTrue("Missing declaration $declaration", start >= 0)
    val boundaries = listOf(
        normalized.indexOf("\n@Composable\nfun ", start + declaration.length),
        normalized.indexOf("\nprivate ", start + declaration.length),
        normalized.indexOf("\n/**", start + declaration.length),
    ).filter { it > start }
    val end = boundaries.minOrNull() ?: normalized.length
    return normalized.substring(start, end)
}

/** Returns the full argument list of the first [anchor] call, paren-matched. */
private fun callArguments(body: String, anchor: String): String {
    val anchorIndex = body.indexOf(anchor)
    assertTrue("Missing anchor $anchor", anchorIndex >= 0)
    val open = anchorIndex + anchor.length - 1
    var depth = 0
    var index = open
    while (index < body.length) {
        when (body[index]) {
            '(' -> depth++
            ')' -> {
                depth--
                if (depth == 0) return body.substring(open, index + 1)
            }
        }
        index++
    }
    error("Unbalanced call arguments after $anchor")
}
