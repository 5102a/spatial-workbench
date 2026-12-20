package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.ui.text.font.FontFamily
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialTelemetryHudTest {
    @Test
    fun hudExposesExactlyNineFrozenLabelsInOrder() {
        assertEquals(9, SpatialTelemetryHudSpec.fields.size)
        assertEquals(
            listOf("PATH", "DELIVERY", "CODEC", "RTT", "FPS", "BITRATE", "DECODE", "LOSS", "FEC"),
            SpatialTelemetryHudSpec.labels,
        )
        assertEquals(SpatialTelemetryFieldV2.entries.toList(), SpatialTelemetryHudSpec.fields)
        assertEquals(SpatialDesignTokensV2.hud, SpatialTelemetryHudSpec.contract)

        val snapshot = SpatialTelemetrySnapshot(
            path = "direct",
            delivery = "p2p",
            codec = "HEVC",
            rtt = "12ms",
            fps = "90",
            bitrate = "24.0M",
            decode = "3.2ms",
            loss = "0.1%",
            fec = "4",
        )
        assertEquals(9, snapshot.rows().size)
        assertEquals("90", snapshot.valueFor(SpatialTelemetryFieldV2.FPS))
        assertEquals("direct", snapshot.valueFor(SpatialTelemetryFieldV2.PATH))
        assertEquals("--", SpatialTelemetrySnapshot().valueFor(SpatialTelemetryFieldV2.FEC))
        assertEquals(
            SpatialTelemetryHudSpec.labels,
            snapshot.rows().map { row -> row.first.name },
        )
    }

    @Test
    fun alwaysDarkPaletteIsIdenticalAcrossGlobalThemes() {
        val darkPalette = SpatialTelemetryHudSpec.resolvePalette(SpatialDesignThemeV2.SPATIAL_DARK)
        val lightPalette = SpatialTelemetryHudSpec.resolvePalette(SpatialDesignThemeV2.PORCELAIN_LIGHT)

        assertEquals(darkPalette, lightPalette)
        assertEquals(SpatialAlwaysDarkTokensV2.TELEMETRY_BG, darkPalette.background)
        assertEquals("rgba(10, 14, 22, 0.64)", darkPalette.background.canonical)
        assertEquals(10, darkPalette.background.red)
        assertEquals(14, darkPalette.background.green)
        assertEquals(22, darkPalette.background.blue)
        assertEquals(0.64f, darkPalette.background.alpha, 0f)
        assertEquals(SpatialDesignTokensV2.dark.colors.border, darkPalette.border)
        assertEquals(SpatialDesignTokensV2.dark.colors.muted, darkPalette.label)
        assertEquals(SpatialDesignTokensV2.dark.colors.fg, darkPalette.value)
        assertNotEquals(SpatialDesignTokensV2.light.colors.bg, darkPalette.background)
        assertNotEquals(SpatialDesignTokensV2.light.colors.fg, darkPalette.value)
    }

    @Test
    fun hudGeometryAndTypographyMatchFrozenSpec() {
        assertEquals(14, SpatialTelemetryHudSpec.CORNER_RADIUS_DP)
        assertEquals(SpatialDesignTokensV2.hud.cornerRadiusDp, SpatialTelemetryHudSpec.CORNER_RADIUS_DP)
        assertEquals(232, SpatialTelemetryHudSpec.WIDTH_DP)
        assertEquals(18, SpatialTelemetryHudSpec.EDGE_INSET_DP)
        assertTrue(SpatialDesignTokensV2.hud.monospace)
        assertTrue(SpatialDesignTokensV2.hud.tabularNums)
        assertFalse(SpatialDesignTokensV2.hud.selectableText)

        val typography = SpatialTelemetryHudSpec.typography
        assertTrue(typography.usesMonospace)
        assertTrue(typography.tabularNums)
        assertEquals(11f, SpatialDesignTokensV2.typography.telemetryMono.fontSizeSp, 0f)
        assertEquals(12.5f, typography.fontSizeSp, 0f)

        val style = SpatialTelemetryHudSpec.textStyle()
        assertEquals(FontFamily.Monospace, style.fontFamily)
        assertEquals("tnum", style.fontFeatureSettings)
        assertEquals(12.5f, style.fontSize.value, 0f)
    }

    /**
     * 模型级契约测试（model-level contract test）：只驱动 SpatialHudPassThroughRouter，不接触
     * 真实 Compose 命中测试；真实 Compose 触摸/滚动/按键命中隔离保留在未验证项。
     */
    @Test
    fun modelContractSyntheticTouchScrollAndKeyPassThroughToUnderlyingCanvas() {
        val canvasBounds = SpatialHudBounds(left = 0f, top = 0f, width = 1280f, height = 720f)
        val hudBounds = SpatialHudBounds(left = 1030f, top = 460f, width = 232f, height = 240f)
        val router = SpatialHudPassThroughRouter.forHudOverlay(canvasBounds, hudBounds)

        val events = listOf(
            SpatialHudSyntheticEvent.Touch(x = 1100f, y = 520f, action = "tap"),
            SpatialHudSyntheticEvent.Scroll(x = 1100f, y = 520f, deltaY = -40f),
            SpatialHudSyntheticEvent.Key("Enter"),
        )
        assertEquals(setOf("touch", "scroll", "key"), events.map { event -> event.kind }.toSet())
        assertEquals(
            SpatialDesignTokensV2.hud.passThroughEventKinds,
            events.map { event -> event.kind }.toSet(),
        )

        for (event in events) {
            val result = router.dispatch(event)
            assertEquals(event.kind, result.eventKind)
            assertEquals(SpatialHudPassThroughRouter.UNDERLYING_LAYER_ID, result.targetLayerId)
            assertEquals(
                listOf(
                    SpatialHudPassThroughRouter.HUD_LAYER_ID,
                    SpatialHudPassThroughRouter.UNDERLYING_LAYER_ID,
                ),
                result.visitedLayerIds,
            )
            assertFalse(result.interceptedByHud)
        }

        val outsideHud = router.dispatch(SpatialHudSyntheticEvent.Touch(x = 12f, y = 12f))
        assertEquals(SpatialHudPassThroughRouter.UNDERLYING_LAYER_ID, outsideHud.targetLayerId)
        assertEquals(
            listOf(SpatialHudPassThroughRouter.UNDERLYING_LAYER_ID),
            outsideHud.visitedLayerIds,
        )
        assertFalse(outsideHud.interceptedByHud)

        val edgeScroll = router.dispatch(SpatialHudSyntheticEvent.Scroll(x = 1262f, y = 700f, deltaY = 12f))
        assertEquals(SpatialHudPassThroughRouter.UNDERLYING_LAYER_ID, edgeScroll.targetLayerId)
        assertFalse(edgeScroll.interceptedByHud)
    }

    @Test
    fun hudSourceAttachesNoInputOrAccessibilityModifiers() {
        val code = stripKotlinCommentsAndStrings(readComponentSource("SpatialTelemetryHud.kt"))
        val forbidden = SpatialDesignTokensV2.hud.forbiddenModifierNames
        assertEquals(setOf("pointerInput", "clickable", "focusable", "semantics"), forbidden)
        for (name in forbidden) {
            assertFalse(
                "HUD source must not use $name",
                identifierRegex(name).containsMatchIn(code),
            )
        }
        assertFalse(SpatialDesignTokensV2.hud.capturesPointerInput)
        assertFalse(SpatialDesignTokensV2.hud.focusable)
        assertFalse(SpatialDesignTokensV2.hud.exposesSemanticsNode)
        assertTrue(SpatialDesignTokensV2.hud.pointerEventsNoneEquivalent)
    }

    @Test
    fun composableSourceContainsNoForbiddenPointerOrAccessibilityModifiers() {
        val code = stripKotlinCommentsAndStrings(readComponentSource("SpatialTelemetryHud.kt"))
        assertTrue(
            SpatialTelemetryHudSpec.FORBIDDEN_MODIFIERS.containsAll(
                SpatialDesignTokensV2.hud.forbiddenModifierNames,
            ),
        )
        val required = listOf(
            "clickable",
            "combinedClickable",
            "longClickable",
            "draggable",
            "scrollable",
            "pointerInput",
            "pointerInteropFilter",
            "toggleable",
            "selectable",
        )
        for (name in required) {
            assertTrue("forbidden table must include $name", name in SpatialTelemetryHudSpec.FORBIDDEN_MODIFIERS)
        }
        for (name in SpatialTelemetryHudSpec.FORBIDDEN_MODIFIERS) {
            assertFalse(
                "Composable source must not use forbidden modifier $name",
                identifierRegex(name).containsMatchIn(code),
            )
        }
    }

    @Test
    fun semanticsContractIsTokenLevelOnlyAndComposeTreeIsUnverified() {
        assertFalse(SpatialDesignTokensV2.hud.exposesSemanticsNode)
        assertFalse(SpatialTelemetryHudSpec.COMPOSE_SEMANTICS_TREE_VERIFIED)
        val source = readComponentSource("SpatialTelemetryHud.kt")
        assertTrue(source.contains("exposesSemanticsNode"))
        assertTrue(source.contains("unverified", ignoreCase = true))
        val code = stripKotlinCommentsAndStrings(source)
        assertFalse(identifierRegex("semantics").containsMatchIn(code))
    }

    @Test
    fun hudSourceContainsNoHardcodedColorLiterals() {
        assertNoHardcodedColors(readComponentSource("SpatialTelemetryHud.kt"))
    }

    private fun readComponentSource(fileName: String): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/spatialkit/$fileName"
        val candidates = listOf(
            File(relative),
            File("apps/agent-workbench/app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Component source not found: $relative")
    }

    private fun assertNoHardcodedColors(source: String) {
        assertFalse("hex color literal", Regex("#[0-9A-Fa-f]{6}").containsMatchIn(source))
        assertFalse("rgba color literal", Regex("rgba\\s*\\(").containsMatchIn(source))
        assertFalse("Color(...) literal", Regex("\\bColor\\s*\\(").containsMatchIn(source))
    }

    private fun identifierRegex(name: String): Regex =
        Regex("(?<![A-Za-z0-9_])${Regex.escape(name)}(?![A-Za-z0-9_])")

    private fun stripKotlinCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        var index = 0
        while (index < source.length) {
            val ch = source[index]
            if (ch == '/' && index + 1 < source.length && source[index + 1] == '*') {
                index += 2
                while (index + 1 < source.length &&
                    !(source[index] == '*' && source[index + 1] == '/')
                ) {
                    index += 1
                }
                index = minOf(source.length, index + 2)
                out.append(' ')
            } else if (ch == '/' && index + 1 < source.length && source[index + 1] == '/') {
                while (index < source.length && source[index] != '\n') index += 1
                out.append(' ')
            } else if (ch == '"') {
                index += 1
                while (index < source.length) {
                    if (source[index] == '\\') {
                        index += 2
                        continue
                    }
                    if (source[index] == '"') {
                        index += 1
                        break
                    }
                    index += 1
                }
                out.append(' ')
            } else {
                out.append(ch)
                index += 1
            }
        }
        return out.toString()
    }
}
