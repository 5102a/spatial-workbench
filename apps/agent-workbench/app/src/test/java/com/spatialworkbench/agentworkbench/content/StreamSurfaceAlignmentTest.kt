package com.spatialworkbench.agentworkbench.content

import com.aetherdesk.ffi.MobileTelemetry
import com.aetherdesk.sdk.AetherStreamState
import com.spatialworkbench.agentworkbench.spatialkit.SpatialAlwaysDarkTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialDesignTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorActionKind
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerActionHandler
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSeverity
import com.spatialworkbench.agentworkbench.spatialkit.SpatialErrorBannerSpec
import com.spatialworkbench.agentworkbench.spatialkit.SpatialIconTokensV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryFieldV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialTelemetryHudSpec
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP-04 contract tests for the stream surface migration: Always-Dark canvas tokens, triple-coded
 * status badges, WP-02B telemetry HUD / error banner usage, API-only labelling and the removal of
 * hardcoded colour literals.
 *
 * Honest limits: these are JVM model and source-level assertions. Compose runtime hit-testing and
 * accessibility-tree semantics for the HUD overlay, real rendering screenshots and HEVC/H.264
 * decode behaviour on device are NOT verified here.
 */
class StreamSurfaceAlignmentTest {
    @Test
    fun alwaysDarkCanvasUsesRemoteCanvasTokenUnderBothThemes() {
        assertEquals(StreamSurfaceAlwaysDark.canvasBackground, SpatialAlwaysDarkTokensV2.REMOTE_CANVAS_BG)
        assertEquals("#08101E", StreamSurfaceAlwaysDark.canvasBackground.canonical)
        assertEquals(StreamSurfaceAlwaysDark.overlayBackground, SpatialAlwaysDarkTokensV2.TELEMETRY_BG)
        assertEquals(SpatialDesignTokensV2.dark.colors, StreamSurfaceAlwaysDark.colors)
        assertNotEquals(SpatialDesignTokensV2.light.colors, StreamSurfaceAlwaysDark.colors)
        assertNotEquals(SpatialDesignTokensV2.light.colors.success, StreamSurfaceAlwaysDark.colors.success)
    }

    @Test
    fun badgeKindsAreTripleCodedWithFrozenIconsAndSemanticTokens() {
        val expectedTokens = mapOf(
            StreamSurfaceBadgeColorRole.SUCCESS to SpatialDesignTokensV2.dark.colors.success,
            StreamSurfaceBadgeColorRole.WARN to SpatialDesignTokensV2.dark.colors.warn,
            StreamSurfaceBadgeColorRole.DANGER to SpatialDesignTokensV2.dark.colors.danger,
            StreamSurfaceBadgeColorRole.ACCENT_CYAN to SpatialDesignTokensV2.dark.colors.accentCyan,
            StreamSurfaceBadgeColorRole.MUTED to SpatialDesignTokensV2.dark.colors.muted,
        )
        assertEquals(StreamSurfaceBadgeColorRole.entries.toSet(), expectedTokens.keys)
        for ((role, token) in expectedTokens) {
            assertEquals(token, StreamSurfaceAlwaysDark.badgeToken(role))
        }
        for (kind in StreamSurfaceBadgeKind.entries) {
            assertTrue(
                "${kind.name} icon ${kind.iconName} must be a frozen Phosphor name",
                kind.iconName in SpatialIconTokensV2.ICON_NAMES,
            )
            val model = StreamSurfaceBadgeModel(kind = kind, text = kind.name)
            assertEquals(kind.iconName, model.iconName)
            assertEquals(kind.colorRole, model.colorRole)
        }
        val connection = StreamSurfaceBadges.connection(StreamSurfaceBadgeKind.ERROR, "Connection Error")
        assertEquals(StreamSurfaceBadgeKind.ERROR, connection.kind)
        assertEquals(StreamSurfaceBadgeColorRole.DANGER, connection.colorRole)
    }

    @Test
    fun apiOnlyStateBadgesCarryTheApiOnlyLabel() {
        for (isZh in listOf(true, false)) {
            val readOnly = StreamSurfaceBadges.readOnly(isZh)
            val privacy = StreamSurfaceBadges.privacyScreen(isZh)
            assertEquals(StreamSurfaceBadgeKind.READ_ONLY, readOnly.kind)
            assertEquals(StreamSurfaceBadgeKind.PRIVACY_SCREEN, privacy.kind)
            for (badge in listOf(readOnly, privacy)) {
                val note = badge.apiOnlyNote
                assertNotNull("${badge.kind} must carry an API-only note", note)
                assertTrue("${badge.kind} note must name API-only", note!!.contains("API-only"))
            }
        }
    }

    @Test
    fun telemetrySnapshotMapsSdkTelemetryAndKeepsDecodePlaceholder() {
        val state = AetherStreamState(
            slotId = "slot-1",
            codec = "hevc",
            telemetry = MobileTelemetry(
                pathMode = "p2p",
                deliveryMode = "quic",
                rttMs = 12.4f,
                fps = 59.6f,
                bitrateKbps = 24500f,
                packetLossPct = 0.4f,
                fecRecoveries = 3u,
            ),
        )
        val snapshot = streamTelemetrySnapshot(state)
        assertEquals("p2p", snapshot.path)
        assertEquals("quic", snapshot.delivery)
        assertEquals("HEVC", snapshot.codec)
        assertEquals("12 ms", snapshot.rtt)
        assertEquals("60", snapshot.fps)
        assertEquals("24500 kbps", snapshot.bitrate)
        assertEquals("--", snapshot.decode)
        assertEquals("0.4%", snapshot.loss)
        assertEquals("3", snapshot.fec)
        assertEquals(SpatialTelemetryHudSpec.labels, snapshot.rows().map { it.first.name })

        val empty = streamTelemetrySnapshot(AetherStreamState(slotId = "slot-2"))
        assertEquals("H264", empty.codec)
        for ((field, value) in empty.rows()) {
            if (field == SpatialTelemetryFieldV2.CODEC) continue
            assertEquals("field $field must stay neutral without telemetry", "--", value)
        }
    }

    @Test
    fun errorBannerModelsExposeRetryAndCancelActionsThroughTheHandler() {
        val connect = StreamSurfaceErrorModels.connectNotice("host unreachable", isZh = false, isError = true)
        assertEquals(SpatialErrorBannerSeverity.ERROR, connect.severity)
        assertEquals(
            listOf(SpatialErrorActionKind.RETRY, SpatialErrorActionKind.CANCEL),
            connect.actions.map { it.kind },
        )
        assertTrue(SpatialErrorBannerSpec.canInvoke(connect, SpatialErrorActionKind.RETRY))
        assertFalse(SpatialErrorBannerSpec.canInvoke(connect, SpatialErrorActionKind.ROLLBACK))

        val invoked = mutableListOf<SpatialErrorActionKind>()
        val handler = SpatialErrorBannerActionHandler(connect) { kind -> invoked.add(kind) }
        assertTrue(handler.invoke(SpatialErrorActionKind.RETRY))
        assertFalse(handler.invoke(SpatialErrorActionKind.ROLLBACK))
        assertEquals(listOf(SpatialErrorActionKind.RETRY), invoked)

        val notice = StreamSurfaceErrorModels.connectNotice("host busy", isZh = false, isError = false)
        assertEquals(SpatialErrorBannerSeverity.WARNING, notice.severity)
        assertTrue(notice.title.isNotBlank())

        val detail = StreamSurfaceErrorModels.detailError("decoder failed", isZh = true)
        assertEquals(SpatialErrorBannerSeverity.ERROR, detail.severity)
        assertEquals(
            listOf(SpatialErrorActionKind.RETRY, SpatialErrorActionKind.CANCEL),
            detail.actions.map { it.kind },
        )
        assertEquals("decoder failed", detail.message)
    }

    @Test
    fun streamSurfacesUseWp02bHudAndBannerAndPreserveRecoveryWiring() {
        val window = readSource("content/StreamSurfaceWindow.kt")
        val decks = readSource("content/EmbeddedCockpitDecks.kt")
        for (source in listOf(window, decks)) {
            assertTrue(source.contains("SpatialTelemetryHudOverlay(snapshot = streamTelemetrySnapshot(aetherState))"))
            assertTrue(source.contains("SpatialErrorBanner("))
            assertTrue(source.contains("aetherState.viewOnly"))
            assertTrue(source.contains("aetherState.privacyActive"))
            assertTrue(source.contains("SpatialErrorActionKind.CANCEL"))
            assertTrue(source.contains("unverified", ignoreCase = true))
        }
        assertTrue(window.contains("SpatialErrorActionKind.RETRY -> connectAether()"))
        assertTrue(decks.contains("SpatialErrorActionKind.RETRY -> connectNow()"))
        assertTrue(decks.contains("SpatialErrorActionKind.CANCEL -> aetherSlot?.disconnect()"))
        assertFalse(SpatialTelemetryHudSpec.COMPOSE_SEMANTICS_TREE_VERIFIED)
    }

    @Test
    fun statusBadgeComposableAttachesNoInputModifiers() {
        val code = stripKotlinCommentsAndStrings(readSource("content/StreamSurfaceWindow.kt"))
        val body = extractFunctionBody(code, "internal fun StreamSurfaceStatusBadge(")
        assertTrue("status badge composable must be present", body.isNotBlank())
        for (modifier in listOf("clickable", "pointerInput", "focusable", "semantics")) {
            assertFalse(
                "status badge must not attach $modifier",
                identifierRegex(modifier).containsMatchIn(body),
            )
        }
    }

    @Test
    fun streamSurfaceSourcesContainNoHardcodedColorLiterals() {
        for (relative in listOf("content/StreamSurfaceWindow.kt", "content/EmbeddedCockpitDecks.kt")) {
            val code = stripKotlinCommentsAndStrings(readSource(relative))
            assertFalse("$relative must not contain Color(...) literals", ColorCallRegex.containsMatchIn(code))
            assertFalse("$relative must not contain hex literals", Regex("#[0-9A-Fa-f]{6}").containsMatchIn(code))
            assertFalse("$relative must not contain rgba literals", Regex("rgba\\s*\\(").containsMatchIn(code))
            assertFalse("$relative must not contain ARGB int literals", Regex("0x[0-9A-Fa-f]{6,8}").containsMatchIn(code))
        }
    }

    private fun readSource(relativePath: String): String {
        val relative = "src/main/java/com/spatialworkbench/agentworkbench/$relativePath"
        val candidates = listOf(
            File(relative),
            File("apps/agent-workbench/app/$relative"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Source not found: $relative")
    }

    private fun extractFunctionBody(code: String, signature: String): String {
        val normalized = code.replace("\r\n", "\n")
        val start = normalized.indexOf(signature)
        if (start < 0) return ""
        val end = normalized.indexOf("\n}\n", start)
        return if (end < 0) normalized.substring(start) else normalized.substring(start, end + 3)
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

    private companion object {
        val ColorCallRegex = Regex("\\bColor\\s*\\(")
    }
}
