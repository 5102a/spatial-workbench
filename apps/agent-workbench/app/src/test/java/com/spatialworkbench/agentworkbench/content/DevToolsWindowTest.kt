package com.spatialworkbench.agentworkbench.content

import androidx.compose.ui.text.font.FontFamily
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignSystemRegistry
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialRoleDomainV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialThemeAliasesV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialUiThemeId
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DevToolsWindowTest {
    @Test
    fun diagnosticsRoleDomainAndReadOnlyTelemetryBoundaryAreDeclared() {
        assertEquals(SpatialRoleDomainV2.DIAGNOSTICS, DevToolsDiagnosticsSpec.roleDomain)
        assertEquals("diagnostics", DevToolsDiagnosticsSpec.roleDomain.wireName)
        assertFalse(DevToolsDiagnosticsSpec.MUTATES_HOST_DEFAULTS)

        val source = readDevToolsSource()
        val kdoc = leadingKDoc(source)
        assertTrue(kdoc.contains("DIAGNOSTICS"))
        assertTrue(kdoc.contains("never write Host defaults"))
        assertTrue(kdoc.contains("Read-only boundary"))
        assertTrue(kdoc.contains("125-degree"))
        val code = stripKotlinCommentsAndStrings(source)
        assertTrue(
            "Telemetry sampling must dispatch only local telemetry updates",
            code.contains("WorkspaceAction.UpdateDevToolsTelemetry"),
        )
        val hostDefaultWrites = listOf(
            "HostDefaults",
            "hostDefaults",
            "SetHost",
            "SaveHost",
            "UpdateHost",
        )
        hostDefaultWrites.forEach { marker ->
            assertFalse("DevToolsWindow.kt must not mutate Host defaults via $marker", code.contains(marker))
        }
    }

    @Test
    fun telemetryTypographyAndTabularSettingsComeFromV2Tokens() {
        val token = SpatialDesignTokensV2.typographyAndroidPico.telemetryMono
        assertTrue(token.usesMonospace)
        assertTrue(token.tabularNums)
        assertEquals(11f, SpatialDesignTokensV2.typography.telemetryMono.fontSizeSp, 0f)
        assertEquals(12.5f, token.fontSizeSp, 0f)
        assertEquals(1.42f, token.lineHeightMultiplier, 0f)
        assertEquals(-0.01f, token.letterSpacingEm, 0f)

        val style = DevToolsDiagnosticsSpec.telemetryStyle()
        assertEquals(FontFamily.Monospace, style.fontFamily)
        assertEquals("tnum", style.fontFeatureSettings)
        assertEquals(token.fontSizeSp, style.fontSize.value, 0f)
        assertEquals(token.fontSizeSp * token.lineHeightMultiplier, style.lineHeight.value, 0.01f)
        assertEquals(token.fontSizeSp * token.letterSpacingEm, style.letterSpacing.value, 0.01f)

        assertTrue(DevToolsDiagnosticsSpec.TELEMETRY_SOFT_WRAP)
        assertEquals(Int.MAX_VALUE, DevToolsDiagnosticsSpec.TELEMETRY_MAX_LINES)
    }

    @Test
    fun telemetryAndRouteLinesPreserveNumericFormatsWithoutTruncation() {
        assertEquals(
            "FPS 90 · Heap 256/512 MB · Containers 7 · EyeTracking: NotFoundMissingTrackingForVeryLongStatus",
            DevToolsDiagnosticsSpec.telemetryLine(
                fps = 90,
                heapUsedMb = 256,
                heapMaxMb = 512,
                containers = 7,
                eyeTrackingStatus = "NotFoundMissingTrackingForVeryLongStatus",
            ),
        )
        assertEquals(
            "Input Router · Active: Host · RTT: 12ms · Total: 42",
            DevToolsDiagnosticsSpec.inputRouterSummary(
                heading = "Input Router",
                endpointLabel = "Host",
                rttMs = 12L,
                totalDispatched = 42,
            ),
        )
        assertEquals(
            "Input Router · Active: Host · RTT: -- · Total: 0",
            DevToolsDiagnosticsSpec.inputRouterSummary(
                heading = "Input Router",
                endpointLabel = "Host",
                rttMs = null,
                totalDispatched = 0,
            ),
        )
        assertEquals(
            "[HOST] (25ms) pointer click 0.1234567890123456789",
            DevToolsDiagnosticsSpec.routeHistoryLine(
                endpointName = "HOST",
                rttMs = 25L,
                wireLine = "pointer click 0.1234567890123456789",
            ),
        )
        assertEquals(
            "[HOST] pointer key CTRL+C",
            DevToolsDiagnosticsSpec.routeHistoryLine(
                endpointName = "HOST",
                rttMs = null,
                wireLine = "pointer key CTRL+C",
            ),
        )

        val source = readDevToolsSource()
        assertTrue(source.contains("softWrap = DevToolsDiagnosticsSpec.TELEMETRY_SOFT_WRAP"))
        assertTrue(source.contains("maxLines = DevToolsDiagnosticsSpec.TELEMETRY_MAX_LINES"))
        assertTrue(source.contains("style = telemetryStyle"))
    }

    @Test
    fun alwaysDarkRouteLogPaletteIsStableAcrossDualModes() {
        val palette = DevToolsDiagnosticsSpec.routeLogPalette()

        assertEquals(SpatialAlwaysDarkTokensV2.TELEMETRY_BG, palette.background)
        assertEquals(SpatialDesignTokensV2.dark.colors.border, palette.border)
        assertEquals(SpatialDesignTokensV2.dark.colors.muted, palette.muted)
        assertEquals(SpatialDesignTokensV2.dark.colors.success, palette.delivered)
        assertEquals(SpatialDesignTokensV2.dark.colors.danger, palette.failed)
        assertNotEquals(SpatialDesignTokensV2.light.colors.bg, palette.background)
        assertNotEquals(SpatialDesignTokensV2.light.colors.border, palette.border)
        assertNotEquals(SpatialDesignTokensV2.light.colors.danger, palette.failed)
    }

    @Test
    fun legacyThemeAliasesResolveThroughDiagnosticsDualModes() {
        val expected = mapOf(
            SpatialUiThemeId.ALPINE_GLASS to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.MIDNIGHT_COCKPIT to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.CYBER_HUD to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.MR_ADAPTIVE to SpatialDesignThemeV2.SPATIAL_DARK,
            SpatialUiThemeId.WARM_ATELIER to SpatialDesignThemeV2.PORCELAIN_LIGHT,
            SpatialUiThemeId.ZEN_PAPER to SpatialDesignThemeV2.PORCELAIN_LIGHT,
        )
        assertEquals(expected, SpatialThemeAliasesV2.LEGACY_TO_V2)
        SpatialUiThemeId.entries.forEach { themeId ->
            val v2Theme = SpatialThemeAliasesV2.v2ThemeFor(themeId)
            val tokens = SpatialDesignSystemRegistry.resolveV2Tokens(themeId)
            assertEquals(expected.getValue(themeId), v2Theme)
            assertEquals(v2Theme, tokens.theme)
            assertEquals(
                "legacy theme $themeId must keep an always-dark route log",
                SpatialAlwaysDarkTokensV2.TELEMETRY_BG,
                DevToolsDiagnosticsSpec.routeLogPalette().background,
            )
        }
    }

    @Test
    fun sourceUsesV2RecipesAndContainsNoHardcodedColorLiterals() {
        val source = readDevToolsSource()
        val code = stripKotlinCommentsAndStrings(source)
        listOf(
            Regex("""(?<![A-Za-z0-9_])Color\s*\(\s*0x[0-9A-Fa-f]+"""),
            Regex("""#[0-9A-Fa-f]{6}\b"""),
            Regex("""(?<![A-Za-z0-9_])rgba?\s*\("""),
            Regex("""(?<![A-Za-z0-9_])Color\s*\("""),
        ).forEach { pattern ->
            val match = pattern.find(code)
            assertTrue("DevToolsWindow.kt must not contain hardcoded color ${pattern.pattern}: ${match?.value}", match == null)
        }
        assertTrue(code.contains("SpatialPrimitiveTokens.cardRecipe(SpatialDensityV2.REGULAR)"))
        assertTrue(code.contains("SpatialDesignTokensV2.spacing"))
        assertTrue(code.contains("SpatialDesignTokensV2.radii"))
        assertTrue(code.contains("LocalSpatialV2Tokens.current"))
        assertTrue(code.contains("SpatialPanelScaffold(density = SpatialDensityV2.REGULAR)"))
        assertFalse(code.contains("PicoTheme.typography"))
        assertFalse(code.contains("LocalSpatialThemeTokens"))
    }

    @Test
    fun composeSemanticsTreeAndVisualSnapshotAreExplicitlyUnverified() {
        assertFalse(DevToolsDiagnosticsSpec.COMPOSE_SEMANTICS_TREE_VERIFIED)
        assertFalse(DevToolsDiagnosticsSpec.VISUAL_SNAPSHOT_VERIFIED)
        val source = readDevToolsSource()
        assertTrue(source.contains("Compose runtime semantics tree"))
        assertTrue(source.contains("visual screenshot are"))
        assertTrue(source.contains("unverified", ignoreCase = true))
    }

    private fun readDevToolsSource(): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/content/DevToolsWindow.kt"
        val candidates = listOf(
            File(relative),
            File("apps/agent-workbench/app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("DevToolsWindow source not found: $relative")
    }

    private fun leadingKDoc(source: String): String {
        val start = source.indexOf("/**")
        val end = source.indexOf("*/", start)
        assertTrue("Missing DevToolsWindow KDoc", start >= 0 && end > start)
        return source.substring(start, end + 2)
    }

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
