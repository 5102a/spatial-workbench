package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.spatialkit.SpatialFixtureLanguageV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialFixtureThemeV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialFontScaleV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialLayoutMetricsV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveFixtureV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveLayoutV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SpatialResponsiveLayoutV2Test {
    @Test
    fun widthClassEnumIsComplete() {
        assertEquals(
            listOf(
                SpatialWidthClassV2.COMPACT,
                SpatialWidthClassV2.MEDIUM,
                SpatialWidthClassV2.EXPANDED,
            ),
            SpatialWidthClassV2.entries.toList(),
        )
    }

    @Test
    fun breakpointConstantsMatchDesignValues() {
        assertEquals(600f, SpatialResponsiveWidthV2.COMPACT_MAX_EXCLUSIVE_DP, 0f)
        assertEquals(960f, SpatialResponsiveWidthV2.MEDIUM_MAX_EXCLUSIVE_DP, 0f)
    }

    @Test
    fun widthsBelowCompactThresholdClassifyAsCompact() {
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(1f))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(360f))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(599.9f))
    }

    @Test
    fun compactThresholdIsExclusive() {
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(600f))
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(600.1f))
    }

    @Test
    fun mediumRangeStopsBeforeExpandedThreshold() {
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(720f))
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(959.9f))
    }

    @Test
    fun expandedThresholdIsInclusive() {
        assertEquals(SpatialWidthClassV2.EXPANDED, SpatialResponsiveWidthV2.fromWidthDp(960f))
        assertEquals(SpatialWidthClassV2.EXPANDED, SpatialResponsiveWidthV2.fromWidthDp(1920f))
    }

    @Test
    fun nonPositiveWidthsFailSafeToCompact() {
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(0f))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(-0.0f))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(-1f))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(-960f))
    }

    @Test
    fun nonFiniteWidthsFailSafeToCompact() {
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(Float.NaN))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(Float.POSITIVE_INFINITY))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun compactBoundaryNeighborsAreExact() {
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(599f))
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(600f))
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(601f))
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveWidthV2.fromWidthDp(599.9999f))
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(600.0001f))
    }

    @Test
    fun expandedBoundaryNeighborsAreExact() {
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(959f))
        assertEquals(SpatialWidthClassV2.EXPANDED, SpatialResponsiveWidthV2.fromWidthDp(960f))
        assertEquals(SpatialWidthClassV2.EXPANDED, SpatialResponsiveWidthV2.fromWidthDp(961f))
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveWidthV2.fromWidthDp(959.9999f))
        assertEquals(SpatialWidthClassV2.EXPANDED, SpatialResponsiveWidthV2.fromWidthDp(960.0001f))
    }

    @Test
    fun integerBoundariesClassifyWholeDpWidths() {
        val classes = (595..965).map { SpatialResponsiveWidthV2.fromWidthDp(it.toFloat()) }
        val firstMedium = classes.indexOf(SpatialWidthClassV2.MEDIUM)
        val firstExpanded = classes.indexOf(SpatialWidthClassV2.EXPANDED)
        assertEquals(600 - 595, firstMedium)
        assertEquals(960 - 595, firstExpanded)
        assertEquals(SpatialWidthClassV2.EXPANDED, classes.last())
    }

    @Test
    fun layoutMetricsSwitchClassExactlyAtBreakpoints() {
        assertEquals(SpatialWidthClassV2.COMPACT, SpatialResponsiveLayoutV2.resolve(599f).widthClass)
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveLayoutV2.resolve(600f).widthClass)
        assertEquals(SpatialWidthClassV2.MEDIUM, SpatialResponsiveLayoutV2.resolve(959f).widthClass)
        assertEquals(SpatialWidthClassV2.EXPANDED, SpatialResponsiveLayoutV2.resolve(960f).widthClass)
        assertEquals(16f, SpatialResponsiveLayoutV2.resolve(599f).marginDp, 0f)
        assertEquals(24f, SpatialResponsiveLayoutV2.resolve(600f).marginDp, 0f)
        assertEquals(32f, SpatialResponsiveLayoutV2.resolve(960f).marginDp, 0f)
    }

    @Test
    fun fontScaleTiersResolveAndClamp() {
        assertEquals(SpatialFontScaleV2.STANDARD, SpatialResponsiveLayoutV2.resolveFontScale(1.0f))
        assertEquals(SpatialFontScaleV2.STANDARD, SpatialResponsiveLayoutV2.resolveFontScale(1.29f))
        assertEquals(SpatialFontScaleV2.LARGE_ACCESSIBILITY, SpatialResponsiveLayoutV2.resolveFontScale(1.3f))
        assertEquals(SpatialFontScaleV2.LARGE_ACCESSIBILITY, SpatialResponsiveLayoutV2.resolveFontScale(2.0f))
        assertEquals(2.0f, SpatialResponsiveLayoutV2.effectiveFontScale(Float.MAX_VALUE), 0f)
        assertEquals(1.0f, SpatialResponsiveLayoutV2.effectiveFontScale(Float.MIN_VALUE), 0f)
        assertEquals(1.0f, SpatialResponsiveLayoutV2.effectiveFontScale(0.5f), 0f)
    }

    @Test
    fun invalidFontScalesRecoverToStandard() {
        val invalid = listOf(0f, -0.0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        for (fontScale in invalid) {
            val metrics = SpatialResponsiveLayoutV2.resolve(720f, fontScale)
            assertEquals("fontScale $fontScale", SpatialFontScaleV2.STANDARD, metrics.fontScale)
            assertEquals("fontScale $fontScale", 1.0f, metrics.effectiveFontScale, 0f)
            assertEquals(SpatialResponsiveLayoutV2.resolve(720f), metrics)
        }
    }

    @Test
    fun invalidWidthsRecoverToCompliantMetrics() {
        val invalid = listOf(0f, -0.0f, -1f, -960f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        for (width in invalid) {
            val metrics = SpatialResponsiveLayoutV2.resolve(width)
            assertEquals("width $width", SpatialResponsiveWidthV2.RECOVERY_WINDOW_WIDTH_DP, metrics.windowWidthDp, 0f)
            assertEquals("width $width", SpatialWidthClassV2.COMPACT, metrics.widthClass)
            assertCompliant(metrics)
        }
    }

    @Test
    fun extremeWidthsStayFiniteAndBounded() {
        val tiny = SpatialResponsiveLayoutV2.resolve(Float.MIN_VALUE)
        assertEquals(SpatialWidthClassV2.COMPACT, tiny.widthClass)
        assertEquals(1, tiny.columns)
        assertTrue(tiny.marginDp <= tiny.windowWidthDp / 2f)
        assertTrue(tiny.contentWidthDp <= tiny.windowWidthDp)
        assertCompliant(tiny)

        val narrow = SpatialResponsiveLayoutV2.resolve(40f)
        assertEquals(10f, narrow.marginDp, 0f)
        assertEquals(20f, narrow.contentWidthDp, 0f)
        assertEquals(20f, narrow.columnWidthDp, 0f)
        assertCompliant(narrow)

        val huge = SpatialResponsiveLayoutV2.resolve(Float.MAX_VALUE, Float.MAX_VALUE)
        assertEquals(SpatialWidthClassV2.EXPANDED, huge.widthClass)
        assertEquals(SpatialFontScaleV2.LARGE_ACCESSIBILITY, huge.fontScale)
        assertEquals(SpatialResponsiveLayoutV2.MAX_CONTENT_WIDTH_DP, huge.contentWidthDp, 0f)
        assertEquals(2.0f, huge.effectiveFontScale, 0f)
        assertCompliant(huge)
    }

    @Test
    fun everyWidthClassAndFontScaleCombinationIsCompliant() {
        val widths = listOf(1f, 8f, 16f, 32f, 40f, 360f, 599f, 600f, 720f, 959f, 960f, 1280f, 4000f)
        val scales = listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)
        for (width in widths) {
            for (scale in scales) {
                val metrics = SpatialResponsiveLayoutV2.resolve(width, scale)
                assertCompliant(metrics)
                assertEquals(
                    "$width/$scale",
                    metrics.widthClass,
                    SpatialResponsiveWidthV2.fromWidthDp(width),
                )
                assertEquals(
                    "$width/$scale",
                    SpatialResponsiveLayoutV2.BASE_MIN_COLUMN_WIDTH_DP * metrics.effectiveFontScale,
                    metrics.minColumnWidthDp,
                    1e-4f,
                )
                assertTrue("$width/$scale", metrics.columns <= SpatialResponsiveLayoutV2.maxColumns(metrics.widthClass))
                assertTrue("$width/$scale", metrics.columns >= 1)
            }
        }
    }

    @Test
    fun largeFontScaleReducesColumnsInsteadOfShrinkingText() {
        val standard = SpatialResponsiveLayoutV2.resolve(1280f, 1.0f)
        val largest = SpatialResponsiveLayoutV2.resolve(1280f, 2.0f)
        assertEquals(3, standard.columns)
        assertEquals(2, largest.columns)
        assertTrue(largest.columnWidthDp >= largest.minColumnWidthDp)
    }

    @Test
    fun fixtureMatrixHas24DeterministicCombinations() {
        val first = SpatialResponsiveFixtureV2.combinations()
        val second = SpatialResponsiveFixtureV2.combinations()
        assertEquals(SpatialResponsiveFixtureV2.COMBINATION_COUNT, first.size)
        assertEquals(first, second)
        assertEquals(24, first.map { it.id }.toSet().size)
        assertEquals(
            listOf(
                SpatialFixtureLanguageV2.ZH to SpatialFixtureThemeV2.LIGHT,
                SpatialFixtureLanguageV2.EN to SpatialFixtureThemeV2.DARK,
            ),
            listOf(first.first().language to first.first().theme, first.last().language to first.last().theme),
        )
        assertEquals("zh-light-compact-standard", first.first().id)
        assertEquals("en-dark-expanded-large_accessibility", first.last().id)
    }

    @Test
    fun fixtureMatrixCoversEveryAxisValue() {
        val combinations = SpatialResponsiveFixtureV2.combinations()
        assertEquals(SpatialFixtureLanguageV2.entries.toSet(), combinations.map { it.language }.toSet())
        assertEquals(SpatialFixtureThemeV2.entries.toSet(), combinations.map { it.theme }.toSet())
        assertEquals(
            SpatialWidthClassV2.entries.toSet(),
            combinations.map { it.metrics.widthClass }.toSet(),
        )
        assertEquals(SpatialFontScaleV2.entries.toSet(), combinations.map { it.fontScale }.toSet())
        assertEquals(24, combinations.map { "${it.language}${it.theme}${it.windowWidthDp}${it.fontScale}" }.toSet().size)
    }

    @Test
    fun fixtureMatrixMetricsAreCompliantAndNonOverlapping() {
        for (combination in SpatialResponsiveFixtureV2.combinations()) {
            val metrics = combination.metrics
            assertEquals(combination.id, combination.windowWidthDp, metrics.windowWidthDp, 0f)
            assertEquals(combination.id, combination.fontScale, metrics.fontScale)
            assertEquals(combination.id, combination.fontScale.factor, metrics.effectiveFontScale, 0f)
            assertCompliant(metrics)
            val offsets = metrics.columnOffsetsDp
            assertEquals(combination.id, metrics.columns, offsets.size)
            offsets.zipWithNext().forEach { (left, right) ->
                assertTrue(combination.id, right - left - metrics.columnWidthDp >= metrics.gutterDp - 1e-3f)
            }
            assertTrue(
                combination.id,
                offsets.last() + metrics.columnWidthDp <= metrics.contentWidthDp + 1e-3f,
            )
            assertTrue(combination.id, offsets.first() >= 0f)
        }
    }

    @Test
    fun fixtureGeometryIsIndependentOfLanguageAndTheme() {
        val byGeometry = SpatialResponsiveFixtureV2.combinations().groupBy { it.windowWidthDp to it.fontScale }
        assertEquals(6, byGeometry.size)
        for ((_, group) in byGeometry) {
            assertEquals(4, group.size)
            assertEquals(1, group.map { it.metrics }.toSet().size)
        }
    }

    @Test
    fun fixtureColumnsMatchWidthClass() {
        val columnsByWidth = SpatialResponsiveFixtureV2.combinations()
            .filter { it.fontScale == SpatialFontScaleV2.STANDARD }
            .associate { it.metrics.widthClass to it.metrics.columns }
        assertEquals(
            mapOf(
                SpatialWidthClassV2.COMPACT to 1,
                SpatialWidthClassV2.MEDIUM to 2,
                SpatialWidthClassV2.EXPANDED to 3,
            ),
            columnsByWidth,
        )
    }

    @Test
    fun columnsForRejectsOverflowAndRoundingCounterexamples() {
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(
                SpatialWidthClassV2.EXPANDED,
                Float.MAX_VALUE,
                Float.MAX_VALUE / 2f,
                Float.MAX_VALUE / 2f,
            ),
        )
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.EXPANDED, Float.MAX_VALUE, Float.MAX_VALUE, 160f),
        )
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.MEDIUM, 48f, 16f, Math.nextUp(16f)),
        )
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.EXPANDED, 160f, 160f, Float.MIN_VALUE),
        )
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.EXPANDED, 0f, 24f, -24f),
        )
    }

    @Test
    fun columnsForReturnsOneOutsideItsValidDomain() {
        val invalid = listOf(
            Triple(Float.NaN, 24f, 160f),
            Triple(Float.POSITIVE_INFINITY, 24f, 160f),
            Triple(840f, Float.NaN, 160f),
            Triple(840f, 24f, Float.NaN),
            Triple(840f, 24f, Float.NEGATIVE_INFINITY),
            Triple(-1f, 24f, 160f),
            Triple(840f, -24f, 160f),
            Triple(840f, 24f, 0f),
            Triple(840f, 24f, -160f),
        )
        for ((content, gutter, minColumn) in invalid) {
            assertEquals(
                "$content/$gutter/$minColumn",
                1,
                SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.EXPANDED, content, gutter, minColumn),
            )
        }
    }

    @Test
    fun columnsForCountsExactlyAtWholeColumnBoundaries() {
        assertEquals(
            2,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.MEDIUM, 336f, 16f, 160f),
        )
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.MEDIUM, 335.9999f, 16f, 160f),
        )
        assertEquals(
            3,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.EXPANDED, 528f, 24f, 160f),
        )
        assertEquals(
            2,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.MEDIUM, 840f, 24f, 160f),
        )
        assertEquals(
            1,
            SpatialResponsiveLayoutV2.columnsFor(SpatialWidthClassV2.COMPACT, 4000f, 24f, 160f),
        )
    }

    @Test
    fun layoutMetricsRejectInvalidCopies() {
        val valid = SpatialResponsiveLayoutV2.resolve(720f)
        assertThrows(IllegalArgumentException::class.java) { valid.copy(windowWidthDp = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(windowWidthDp = Float.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(marginDp = -1f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(gutterDp = Float.NEGATIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(contentWidthDp = -0.5f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columnWidthDp = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(minColumnWidthDp = -1f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columns = 0) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(effectiveFontScale = 0.5f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(effectiveFontScale = 2.5f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(effectiveFontScale = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(columnWidthDp = Float.MAX_VALUE, gutterDp = Float.MAX_VALUE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(columns = Int.MAX_VALUE, columnWidthDp = Float.MAX_VALUE, gutterDp = 0f)
        }
        assertEquals(valid, valid.copy())
    }

    @Test
    fun layoutMetricsRejectColumnCountAndRightEdgeCopies() {
        val valid = SpatialResponsiveLayoutV2.resolve(1280f)
        assertEquals(3, valid.columns)
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columns = 4) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columns = 4, columnWidthDp = 192f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columns = Int.MAX_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columnWidthDp = 265f) }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(columns = 16_777_220, gutterDp = Float.fromBits(0x737ffffc))
        }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(windowWidthDp = 839.9f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(columnWidthDp = 265f, gutterDp = 23f) }
        assertEquals(valid, valid.copy(columnWidthDp = 264f))
    }

    @Test
    fun layoutMetricsRejectColumnCountAndRightEdgeConstruction() {
        fun build(columns: Int, columnWidthDp: Float, gutterDp: Float) = SpatialLayoutMetricsV2(
            windowWidthDp = 1280f,
            widthClass = SpatialWidthClassV2.EXPANDED,
            fontScale = SpatialFontScaleV2.STANDARD,
            effectiveFontScale = 1.0f,
            marginDp = 32f,
            gutterDp = gutterDp,
            contentWidthDp = 840f,
            columns = columns,
            minColumnWidthDp = 160f,
            columnWidthDp = columnWidthDp,
        )
        assertThrows(IllegalArgumentException::class.java) { build(4, 192f, 24f) }
        assertThrows(IllegalArgumentException::class.java) { build(Int.MAX_VALUE, 264f, 24f) }
        assertThrows(IllegalArgumentException::class.java) { build(3, 265f, 24f) }
        assertThrows(IllegalArgumentException::class.java) { build(16_777_220, 264f, Float.fromBits(0x737ffffc)) }
        assertThrows(IllegalArgumentException::class.java) { build(3, 264f, Float.MAX_VALUE) }
        assertEquals(3, build(3, 264f, 24f).columns)
    }

    @Test
    fun resolvedColumnsNeverOverflowTheContentBoxExactly() {
        val widths = (4..8000).map { it / 4f } + listOf(
            Float.MIN_VALUE,
            Float.MAX_VALUE,
            0f,
            -1f,
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
        )
        val scales = listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f, Float.MAX_VALUE, Float.NaN)
        for (width in widths) {
            for (scale in scales) {
                val metrics = SpatialResponsiveLayoutV2.resolve(width, scale)
                val label = "$width/$scale"
                assertTrue(label, metrics.contentWidthDp <= metrics.windowWidthDp)
                assertTrue(
                    label,
                    BigDecimal.valueOf(metrics.columns.toLong())
                        .multiply(BigDecimal(metrics.columnWidthDp.toDouble()))
                        .add(BigDecimal.valueOf((metrics.columns - 1).toLong()).multiply(BigDecimal(metrics.gutterDp.toDouble())))
                        .compareTo(BigDecimal(metrics.contentWidthDp.toDouble())) <= 0,
                )
                val offsets = metrics.columnOffsetsDp
                assertTrue(label, offsets.all { it.isFinite() && it >= 0f })
                assertTrue(label, offsets.last() + metrics.columnWidthDp <= metrics.contentWidthDp + 1e-3f)
            }
        }
    }

    @Test
    fun combinationRejectsInvalidCopies() {
        val valid = SpatialResponsiveFixtureV2.combinations().first()
        assertThrows(IllegalArgumentException::class.java) { valid.copy(windowWidthDp = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(windowWidthDp = 720f) }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(id = "") }
        assertThrows(IllegalArgumentException::class.java) { valid.copy(id = "   ") }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(fontScale = SpatialFontScaleV2.LARGE_ACCESSIBILITY)
        }
        assertThrows(IllegalArgumentException::class.java) {
            valid.copy(metrics = SpatialResponsiveLayoutV2.resolve(720f))
        }
        assertEquals(valid, valid.copy())
    }

    private fun assertCompliant(metrics: SpatialLayoutMetricsV2) {
        val values = listOf(
            metrics.windowWidthDp,
            metrics.marginDp,
            metrics.gutterDp,
            metrics.contentWidthDp,
            metrics.minColumnWidthDp,
            metrics.columnWidthDp,
            metrics.effectiveFontScale,
        ) + metrics.columnOffsetsDp
        assertTrue(values.all { it.isFinite() && it >= 0f })
        assertTrue(metrics.columns >= 1)
        assertEquals(
            metrics.contentWidthDp,
            metrics.columnWidthDp * metrics.columns + metrics.gutterDp * (metrics.columns - 1),
            1e-3f,
        )
        assertTrue(metrics.contentWidthDp <= metrics.windowWidthDp)
        assertTrue(metrics.contentWidthDp <= SpatialResponsiveLayoutV2.MAX_CONTENT_WIDTH_DP)
        assertTrue(metrics.marginDp * 2f + metrics.contentWidthDp <= metrics.windowWidthDp + 1e-3f)
        assertTrue(metrics.marginDp <= SpatialResponsiveLayoutV2.marginDp(metrics.widthClass))
        assertTrue(metrics.gutterDp <= SpatialResponsiveLayoutV2.gutterDp(metrics.widthClass))
        assertTrue(
            metrics.columnWidthDp + 1e-3f >= metrics.minColumnWidthDp ||
                metrics.contentWidthDp < metrics.minColumnWidthDp,
        )
    }
}
