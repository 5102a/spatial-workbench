package com.spatialworkbench.agentworkbench.spatialkit

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpatialErrorBannerTest {
    @Test
    fun bannerExposesThreeSeveritiesWithNonColorLabelsAndMarkers() {
        assertEquals(3, SpatialErrorBannerSeverity.entries.size)
        assertEquals(
            listOf("success", "warning", "error"),
            SpatialErrorBannerSeverity.entries.map { severity -> severity.wireId },
        )
        assertEquals(
            listOf("success", "warn", "danger"),
            SpatialErrorBannerSeverity.entries.map { severity -> severity.colorRole },
        )
        assertEquals(3, SpatialErrorBannerSeverity.entries.map { severity -> severity.label }.toSet().size)
        assertEquals(3, SpatialErrorBannerSeverity.entries.map { severity -> severity.marker }.toSet().size)
        assertEquals(
            listOf(SpatialErrorActionKind.RETRY, SpatialErrorActionKind.CANCEL, SpatialErrorActionKind.ROLLBACK),
            SpatialErrorActionKind.entries,
        )
    }

    @Test
    fun severityColorsConsumeWp01TokensInBothThemes() {
        val dark = SpatialDesignTokensV2.dark.colors
        val light = SpatialDesignTokensV2.light.colors
        assertEquals(
            dark.success,
            SpatialErrorBannerSpec.severityColor(SpatialErrorBannerSeverity.SUCCESS, SpatialDesignThemeV2.SPATIAL_DARK),
        )
        assertEquals(
            dark.warn,
            SpatialErrorBannerSpec.severityColor(SpatialErrorBannerSeverity.WARNING, SpatialDesignThemeV2.SPATIAL_DARK),
        )
        assertEquals(
            dark.danger,
            SpatialErrorBannerSpec.severityColor(SpatialErrorBannerSeverity.ERROR, SpatialDesignThemeV2.SPATIAL_DARK),
        )
        assertEquals(
            light.success,
            SpatialErrorBannerSpec.severityColor(SpatialErrorBannerSeverity.SUCCESS, SpatialDesignThemeV2.PORCELAIN_LIGHT),
        )
        assertEquals(
            light.warn,
            SpatialErrorBannerSpec.severityColor(SpatialErrorBannerSeverity.WARNING, SpatialDesignThemeV2.PORCELAIN_LIGHT),
        )
        assertEquals(
            light.danger,
            SpatialErrorBannerSpec.severityColor(SpatialErrorBannerSeverity.ERROR, SpatialDesignThemeV2.PORCELAIN_LIGHT),
        )
    }

    @Test
    fun longMessageIsNotTruncatedAndStaysFullyAccessible() {
        val longMessage = (1..40).joinToString(" ") { index -> "segment-$index-detail" }
        assertTrue(longMessage.length > SpatialErrorBannerSpec.LONG_MESSAGE_THRESHOLD_CHARS)
        val model = SpatialErrorBannerModel(
            severity = SpatialErrorBannerSeverity.ERROR,
            title = "Stream lost",
            message = longMessage,
            actions = listOf(
                SpatialErrorBannerAction(SpatialErrorActionKind.RETRY, "Retry"),
                SpatialErrorBannerAction(SpatialErrorActionKind.CANCEL, "Cancel"),
            ),
        )
        assertTrue(SpatialErrorBannerSpec.isLongMessage(model))
        val policy = SpatialErrorBannerSpec.layoutPolicy()
        assertEquals(Int.MAX_VALUE, policy.messageMaxLines)
        assertTrue(policy.actionsPinned)
        assertEquals(200, policy.messageViewportMaxHeightDp)
        assertEquals(
            SpatialErrorBannerSpec.MESSAGE_VIEWPORT_MAX_HEIGHT_DP,
            policy.messageViewportMaxHeightDp,
        )

        val description = SpatialErrorBannerSpec.accessibilityDescription(model)
        assertTrue(description.contains("Error"))
        assertTrue(description.contains("Stream lost"))
        assertTrue(description.contains(longMessage))
        assertTrue(description.contains("Retry"))
        assertTrue(description.contains("Cancel"))
        assertFalse(description.contains("..."))

        val shortModel = model.copy(message = "short")
        assertFalse(SpatialErrorBannerSpec.isLongMessage(shortModel))
        assertTrue(SpatialErrorBannerSpec.accessibilityDescription(shortModel).contains("short"))
    }

    @Test
    fun actionsAreRecoverableAndDisabledActionsDoNotFire() {
        val invoked = mutableListOf<SpatialErrorActionKind>()
        val model = SpatialErrorBannerModel(
            severity = SpatialErrorBannerSeverity.WARNING,
            title = "Degraded",
            message = "Retry available",
            actions = listOf(
                SpatialErrorBannerAction(SpatialErrorActionKind.RETRY, "Retry", enabled = true),
                SpatialErrorBannerAction(SpatialErrorActionKind.ROLLBACK, "Rollback", enabled = false),
                SpatialErrorBannerAction(SpatialErrorActionKind.CANCEL, "Cancel", enabled = true),
            ),
        )
        val handler = SpatialErrorBannerActionHandler(model) { kind -> invoked += kind }

        assertTrue(handler.invoke(SpatialErrorActionKind.RETRY))
        assertFalse(handler.invoke(SpatialErrorActionKind.ROLLBACK))
        assertTrue(handler.invoke(SpatialErrorActionKind.CANCEL))
        assertFalse(handler.invoke(SpatialErrorActionKind.ROLLBACK))
        assertEquals(
            listOf(SpatialErrorActionKind.RETRY, SpatialErrorActionKind.CANCEL),
            invoked,
        )
        assertTrue(SpatialErrorBannerSpec.canInvoke(model, SpatialErrorActionKind.RETRY))
        assertFalse(SpatialErrorBannerSpec.canInvoke(model, SpatialErrorActionKind.ROLLBACK))
        assertTrue(
            SpatialErrorBannerSpec.accessibilityDescription(model).contains("Rollback (disabled)"),
        )
    }

    @Test
    fun allThreeStatesProduceDistinctAccessibilityDescriptions() {
        val descriptions = SpatialErrorBannerSeverity.entries.map { severity ->
            SpatialErrorBannerSpec.accessibilityDescription(
                SpatialErrorBannerModel(
                    severity = severity,
                    title = "Status title",
                    message = "Status message",
                ),
            )
        }
        assertEquals(3, descriptions.toSet().size)
        for ((severity, description) in SpatialErrorBannerSeverity.entries.zip(descriptions)) {
            assertTrue(description.startsWith("${severity.label}: Status title"))
            assertTrue(description.contains("Status message"))
        }
    }

    @Test
    fun bannerSourceContainsNoHardcodedColorLiterals() {
        val source = readComponentSource("SpatialErrorBanner.kt")
        assertFalse("hex color literal", Regex("#[0-9A-Fa-f]{6}").containsMatchIn(source))
        assertFalse("rgba color literal", Regex("rgba\\s*\\(").containsMatchIn(source))
        assertFalse("Color(...) literal", Regex("\\bColor\\s*\\(").containsMatchIn(source))
    }

    @Test
    fun bannerUsesPinnedViewportMobileActionHeightAndActionHandler() {
        val source = readComponentSource("SpatialErrorBanner.kt")
        assertTrue(source.contains("heightIn(max = policy.messageViewportMaxHeightDp.dp)"))
        assertTrue(source.contains("verticalScroll(rememberScrollState())"))
        assertTrue(source.contains("SpatialErrorBannerActionHandler(model, onAction)"))
        assertTrue(source.contains("actionHandler.invoke(action.kind)"))
        assertFalse(source.contains("onAction(action.kind)"))
        assertTrue(
            source.contains(".heightIn(min = SpatialErrorBannerSpec.actionButtonHeightDp.dp)"),
        )
        assertEquals(32, SpatialErrorBannerSpec.actionButtonHeightDp)
        assertEquals(
            SpatialControlScaleV2.SM.mobileHeightDp,
            SpatialErrorBannerSpec.actionButtonHeightDp,
        )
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
}
