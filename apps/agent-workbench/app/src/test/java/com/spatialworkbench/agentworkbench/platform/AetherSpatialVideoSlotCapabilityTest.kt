package com.spatialworkbench.agentworkbench.platform

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP-04 API-only labelling contract for [AetherSpatialVideoSlot]: the four SDK capabilities with
 * no UI caller must be declared API-only, documented as such on the slot, and never called from
 * the stream UI surfaces.
 */
class AetherSpatialVideoSlotCapabilityTest {
    @Test
    fun apiOnlyCapabilitiesAreExactlyTheFourUnwiredSdkCalls() {
        assertEquals(
            listOf(
                AetherSpatialVideoSlotCapabilities.CLIPBOARD,
                AetherSpatialVideoSlotCapabilities.PRIVACY_SCREEN,
                AetherSpatialVideoSlotCapabilities.VIEW_ONLY,
                AetherSpatialVideoSlotCapabilities.POWER,
            ),
            AetherSpatialVideoSlotCapabilities.apiOnlyIds,
        )
        for (id in AetherSpatialVideoSlotCapabilities.apiOnlyIds) {
            val status = AetherSpatialVideoSlotCapabilities.requireStatus(id)
            assertTrue(status.isApiOnly)
            assertEquals(AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED, status.wiring)
            assertTrue(status.note.isNotBlank())
        }
        for (id in listOf(
            AetherSpatialVideoSlotCapabilities.POINTER_AND_KEYBOARD,
            AetherSpatialVideoSlotCapabilities.QUALITY_AND_FPS,
            AetherSpatialVideoSlotCapabilities.DISPLAY_SELECTION,
            AetherSpatialVideoSlotCapabilities.KEYFRAME_REQUEST,
        )) {
            assertEquals(
                AetherSdkCapabilityWiring.WIRED_IN_UI,
                AetherSpatialVideoSlotCapabilities.requireStatus(id).wiring,
            )
        }
        assertNull(AetherSpatialVideoSlotCapabilities.statusFor("unknown"))
    }

    @Test
    fun capabilityIdsAreUniqueAndUiLabelsNameApiOnly() {
        val ids = AetherSpatialVideoSlotCapabilities.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(AetherSpatialVideoSlotCapabilities.API_ONLY_UI_LABEL_ZH.contains("API-only"))
        assertTrue(AetherSpatialVideoSlotCapabilities.API_ONLY_UI_LABEL_EN.contains("API-only"))
        assertNotNull(AetherSpatialVideoSlotCapabilities.statusFor(AetherSpatialVideoSlotCapabilities.POWER))
    }

    @Test
    fun streamUiSurfacesNeverCallApiOnlySlotApis() {
        val sources = listOf(
            "content/StreamSurfaceWindow.kt",
            "content/EmbeddedCockpitDecks.kt",
        ).map { stripKotlinCommentsAndStrings(readSource(it)) }
        for (code in sources) {
            for (api in listOf(
                "sendClipboardText",
                "sendPowerAction",
                "setViewOnly",
                "setPrivacyScreen",
                "clipboardEvents",
            )) {
                assertFalse(
                    "stream UI must not call API-only $api",
                    identifierRegex(api).containsMatchIn(code),
                )
            }
        }
    }

    @Test
    fun slotSourceMarksEveryApiOnlyCallAsApiOnly() {
        val source = readSource("platform/AetherSpatialVideoSlot.kt")
        val apiOnlyMentions = Regex("API-only").findAll(source).count()
        assertTrue(
            "expected API-only KDoc on the four unwired calls and clipboardEvents, found $apiOnlyMentions",
            apiOnlyMentions >= 5,
        )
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
