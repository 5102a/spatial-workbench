package com.spatialworkbench.agentworkbench

import com.spatialworkbench.agentworkbench.spatialkit.SpatialResponsiveWidthV2
import com.spatialworkbench.agentworkbench.spatialkit.SpatialWidthClassV2
import org.junit.Assert.assertEquals
import org.junit.Test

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
}
