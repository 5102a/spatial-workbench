package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest

class SpatialIconTest {

    @Test
    fun allFrozenIconNamesResolveWithGeneratedPathData() {
        assertEquals(59, SpatialIconTokensV2.ICON_NAMES.size)
        assertEquals(SpatialIconTokensV2.ICON_NAMES, SpatialIcons.names)
        assertEquals(59, SpatialIcons.names.toSet().size)

        SpatialIcons.names.forEach { name ->
            val path = SpatialIcons.pathData(name)
            assertNotNull("Missing generated path data for $name", path)
            assertTrue("Path data too short for $name", path!!.length > 20)
            assertTrue("Path data should start with a move command for $name", path.startsWith("M") || path.startsWith("m"))

            val resolution = SpatialIcons.resolve(name)
            assertEquals(name, resolution.requestedName)
            assertEquals(name, resolution.iconName)
            assertFalse("Known icon $name must not use fallback", resolution.fallbackUsed)
            assertNull("Known icon $name must not warn", resolution.warning)

            val vector = SpatialIcons.vectorFor(name)
            assertEquals("phosphor-regular-$name", vector.name)
            assertEquals(24.dp, vector.defaultWidth)
            assertEquals(24.dp, vector.defaultHeight)
            assertEquals(256f, vector.viewportWidth, 0f)
            assertEquals(256f, vector.viewportHeight, 0f)
            assertTrue("Vector root should contain a path for $name", vector.root.size > 0)
        }
    }

    @Test
    fun unknownIconFallsBackToWarningCircleAndWarns() {
        val resolution = SpatialIcons.resolve("definitely-not-a-phosphor-icon")

        assertEquals("definitely-not-a-phosphor-icon", resolution.requestedName)
        assertEquals(SpatialIconTokensV2.MISSING_ICON_FALLBACK, resolution.iconName)
        assertEquals("warning-circle", resolution.iconName)
        assertTrue(resolution.fallbackUsed)
        val warning = resolution.warning
        assertNotNull(warning)
        assertEquals("SPATIAL_ICON_MISSING_FALLBACK", warning!!.warningCode)
        assertEquals(SpatialIconTokensV2.MISSING_ICON_WARNING_CODE, warning.warningCode)
        assertEquals("definitely-not-a-phosphor-icon", warning.requestedName)
        assertEquals("warning-circle", warning.fallbackIconName)
        assertTrue(warning.message.contains("SPATIAL_ICON_MISSING_FALLBACK"))
        assertTrue(warning.message.contains("definitely-not-a-phosphor-icon"))
        assertTrue(warning.message.contains("warning-circle"))

        var captured: SpatialIconWarning? = null
        val rendered = SpatialIcons.resolveForRender("missing-icon") { captured = it }
        assertTrue(rendered.fallbackUsed)
        assertNotNull(captured)
        assertEquals("SPATIAL_ICON_MISSING_FALLBACK", captured!!.warningCode)

        val fallbackVector = SpatialIcons.vectorFor("missing-icon")
        assertEquals("phosphor-regular-warning-circle", fallbackVector.name)
        assertEquals(SpatialIcons.pathData("warning-circle"), SpatialIcons.pathData(SpatialIconTokensV2.MISSING_ICON_FALLBACK))
    }

    @Test
    fun iconMetadataMatchesFrozenPhosphorRegularVersion() {
        assertEquals("Phosphor Icons Regular", SpatialIcons.LIBRARY_NAME)
        assertEquals("2.1.1", SpatialIcons.VERSION)
        assertEquals("regular", SpatialIcons.WEIGHT)
        assertEquals("0 0 256 256", SpatialIcons.VIEW_BOX)
        assertEquals(SpatialIconTokensV2.LIBRARY_NAME, SpatialIcons.LIBRARY_NAME)
        assertEquals(SpatialIconTokensV2.VERSION, SpatialIcons.VERSION)
        assertEquals(SpatialIconTokensV2.WEIGHT, SpatialIcons.WEIGHT)
        assertEquals(SpatialIconTokensV2.VIEW_BOX, SpatialIcons.VIEW_BOX)
        assertTrue(SpatialIcons.CORE_PACKAGE_URL.endsWith("@phosphor-icons/core/-/core-2.1.1.tgz"))
        assertEquals(
            "313332be6190b724da24107addd781799b48bf76b13963f24501112ffe1baadd",
            SpatialIcons.CORE_PACKAGE_SHA256,
        )
        assertEquals(
            "c74ab1decb33d7cefa22a7c412345e30d28ac39941b3be6837bc956cbef654d0",
            SpatialIcons.WEB_PACKAGE_SHA256,
        )
        assertEquals(SpatialIconTokensV2.REFERENCE_FONT_SHA256, SpatialIcons.REFERENCE_FONT_SHA256)
        assertEquals(64, SpatialIcons.CORE_PACKAGE_SHA256.length)
        assertEquals(64, SpatialIcons.WEB_PACKAGE_SHA256.length)
        assertTrue(SpatialIcons.CORE_PACKAGE_SHA256.matches(Regex("[0-9a-f]{64}")))
        assertTrue(SpatialIcons.WEB_PACKAGE_SHA256.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun displaySizeMatrixMatchesFrozenSizesAndControlTokens() {
        val sizes = SpatialIconSize.entries.map { it.dp }
        assertEquals(listOf(12, 14, 16, 17, 18, 19), sizes)
        assertEquals(SpatialIconTokensV2.ALLOWED_DISPLAY_SIZES_PX, sizes)

        SpatialIconSize.entries.forEach { size ->
            assertEquals(size.dp, SpatialIconTokensV2.requireDisplaySizePx(size.dp))
            assertEquals(size, SpatialIconSize.fromDisplaySizePx(size.dp))
            assertEquals(size.dp, size.displaySizePx)
        }

        val controlIconSizes = SpatialDesignTokensV2.controls.associate { it.size to it.iconSizePx }
        assertEquals(12, controlIconSizes[SpatialControlSizeV2.XS])
        assertEquals(14, controlIconSizes[SpatialControlSizeV2.SM])
        assertEquals(16, controlIconSizes[SpatialControlSizeV2.MD])
        assertEquals(17, controlIconSizes[SpatialControlSizeV2.LG])
        assertEquals(SpatialIconSize.XS, SpatialIconSize.forControlSize(SpatialControlSizeV2.XS))
        assertEquals(SpatialIconSize.SM, SpatialIconSize.forControlSize(SpatialControlSizeV2.SM))
        assertEquals(SpatialIconSize.MD, SpatialIconSize.forControlSize(SpatialControlSizeV2.MD))
        assertEquals(SpatialIconSize.LG, SpatialIconSize.forControlSize(SpatialControlSizeV2.LG))

        try {
            SpatialIconSize.fromDisplaySizePx(15)
            fail("Display size 15 is not in the frozen size matrix")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.isNotBlank())
        }
    }

    @Test
    fun licenseAndNoticeAssetsShipPhosphorProvenance() {
        val license = locateAppFile("src/main/assets/licenses/phosphor/LICENSE").readText()
        val notice = locateAppFile("src/main/assets/licenses/phosphor/NOTICE.txt").readText()

        assertTrue(license.contains("MIT License"))
        assertTrue(license.contains("Phosphor Icons"))
        assertTrue(license.contains("Permission is hereby granted"))

        assertTrue(notice.contains("Phosphor Icons Regular v2.1.1"))
        assertTrue(notice.contains("Version: 2.1.1"))
        assertTrue(notice.contains("Tarball SHA-256: 313332be6190b724da24107addd781799b48bf76b13963f24501112ffe1baadd"))
        assertTrue(notice.contains("Tarball SHA-256: c74ab1decb33d7cefa22a7c412345e30d28ac39941b3be6837bc956cbef654d0"))
        assertTrue(notice.contains("Phosphor.ttf SHA-256: 06b91e022b7ee899a63efced879392a74f0bacbda54e4467e9f663220d173a10"))
        assertTrue(notice.contains("Icon count: 59"))
        assertTrue(notice.contains("SPATIAL_ICON_MISSING_FALLBACK"))
        assertTrue(notice.contains("warning-circle"))

        assertTrue(notice.contains("https://registry.npmjs.org/@phosphor-icons/core/-/core-2.1.1.tgz"))
        assertTrue(notice.contains("https://registry.npmjs.org/@phosphor-icons/web/-/web-2.1.1.tgz"))
        assertTrue(notice.contains("Generation method"))
        assertTrue(notice.contains("assets/regular/<name>.svg"))
        assertTrue(notice.contains("viewBox \"0 0 256 256\""))
        assertTrue(notice.contains("follow-up PR"))

        val provenanceLine = Regex("^([a-z0-9-]+) assets/regular/([a-z0-9-]+)\\.svg ([0-9a-f]{64}) ([0-9a-f]{64})$")
        val noticeIcons = notice.lines().filter { provenanceLine.matches(it) }
        assertEquals(59, noticeIcons.size)
        SpatialIcons.names.forEach { name ->
            val line = noticeIcons.singleOrNull { it.startsWith("$name ") }
            assertNotNull("NOTICE must list provenance for $name", line)
            val match = provenanceLine.matchEntire(line!!)!!
            assertEquals("Source path must match the icon name for $name", name, match.groupValues[2])
            assertEquals(64, match.groupValues[3].length)
            assertEquals(64, match.groupValues[4].length)
        }
    }

    @Test
    fun noticePathDataShaMatchesEmbeddedIconPaths() {
        val notice = locateAppFile("src/main/assets/licenses/phosphor/NOTICE.txt").readText()
        val provenanceLine = Regex("^([a-z0-9-]+) assets/regular/[a-z0-9-]+\\.svg ([0-9a-f]{64}) ([0-9a-f]{64})$")
        val recorded = notice.lines()
            .mapNotNull { provenanceLine.matchEntire(it) }
            .associate { it.groupValues[1] to it.groupValues[3] }
        assertEquals(59, recorded.size)

        SpatialIcons.names.forEach { name ->
            val path = SpatialIcons.pathData(name)
            assertNotNull("Missing generated path data for $name", path)
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(path!!.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte) }
            assertEquals("Embedded path data for $name must match the NOTICE digest", recorded[name], digest)
        }
    }

    @Test
    fun iconSourceDocumentsPinnedProvenanceAndGenerationMethod() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialIcon.kt").readText()

        assertTrue(source.contains("https://registry.npmjs.org/@phosphor-icons/core/-/core-2.1.1.tgz"))
        assertTrue(source.contains("https://registry.npmjs.org/@phosphor-icons/web/-/web-2.1.1.tgz"))
        assertTrue(source.contains(SpatialIcons.CORE_PACKAGE_SHA256))
        assertTrue(source.contains(SpatialIcons.WEB_PACKAGE_SHA256))
        assertTrue(source.contains("assets/regular/<name>.svg"))
        assertTrue(source.contains("viewBox=\"0 0 256 256\""))
        assertTrue(source.contains("exactly one `<path>`"))
        assertTrue(source.contains("follow-up PR"))
    }

    @Test
    fun missingIconWarningsAreReportedOncePerRequestedName() {
        val previousSink = SpatialIcons.warningSink
        val captured = mutableListOf<SpatialIconWarning>()
        try {
            SpatialIcons.warningSink = { warning -> captured += warning }

            val first = SpatialIcons.resolve("warn-once-probe-icon").warning
            assertNotNull(first)
            SpatialIcons.reportWarning(first!!)
            SpatialIcons.reportWarning(first)
            SpatialIcons.reportWarning(first)
            assertEquals(1, captured.size)
            assertEquals("warn-once-probe-icon", captured.single().requestedName)
            assertEquals("SPATIAL_ICON_MISSING_FALLBACK", captured.single().warningCode)

            val second = SpatialIcons.resolve("warn-once-other-icon").warning
            assertNotNull(second)
            SpatialIcons.reportWarning(second!!)
            SpatialIcons.reportWarning(second)
            assertEquals(2, captured.size)
            assertEquals("warn-once-other-icon", captured.last().requestedName)
        } finally {
            SpatialIcons.warningSink = previousSink
        }
    }

    @Test
    fun resolveForRenderDoesNotReportOrLogByDefault() {
        val previousSink = SpatialIcons.warningSink
        var sinkCalls = 0
        try {
            SpatialIcons.warningSink = { sinkCalls++ }

            val resolution = SpatialIcons.resolveForRender("default-no-report-probe")
            assertTrue(resolution.fallbackUsed)
            assertNotNull(resolution.warning)
            assertEquals("resolveForRender must stay pure by default", 0, sinkCalls)

            var explicit: SpatialIconWarning? = null
            val forwarded = SpatialIcons.resolveForRender("explicit-sink-probe") { explicit = it }
            assertTrue(forwarded.fallbackUsed)
            assertNotNull(explicit)
            assertEquals("explicit sink must not touch the global sink", 0, sinkCalls)
        } finally {
            SpatialIcons.warningSink = previousSink
        }
    }

    @Test
    fun spatialIconComposableReportsWarningsViaSideEffectOnly() {
        val source = locateAppFile(MAIN_SPATIALKIT + "SpatialIcon.kt").readText()
        val body = functionBody(source, "fun SpatialIcon(")

        assertTrue(body.contains("SpatialIcons.resolve(name)"))
        assertTrue(body.contains("SideEffect { SpatialIcons.reportWarning(warning) }"))
        assertFalse("SpatialIcon must not log during composition", body.contains("Log."))
        assertFalse("SpatialIcon must not resolve through the warning-forwarding helper", body.contains("resolveForRender"))

        assertTrue(source.contains("fun reportWarning("))
        assertTrue(source.contains("warnedNames"))
        assertTrue(source.contains("never during composition"))
    }
}
