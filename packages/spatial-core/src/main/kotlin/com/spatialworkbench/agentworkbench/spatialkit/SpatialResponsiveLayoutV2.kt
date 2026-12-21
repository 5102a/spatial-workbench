package com.spatialworkbench.agentworkbench.spatialkit

/**
 * Material-style window width classes used by responsive layouts.
 *
 * COMPACT covers phone-width windows, MEDIUM covers narrow tablet windows, and EXPANDED covers
 * desktop-class windows. Thresholds are defined once in [SpatialResponsiveWidthV2].
 */
enum class SpatialWidthClassV2 {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

/**
 * Single source of truth for window width breakpoints. Pure Kotlin with no Compose or Android
 * dependencies so the classification stays directly unit-testable on the JVM.
 */
object SpatialResponsiveWidthV2 {
    const val COMPACT_MAX_EXCLUSIVE_DP = 600f
    const val MEDIUM_MAX_EXCLUSIVE_DP = 960f

    /**
     * Classifies [widthDp] into a width class. Non-positive, non-finite, and otherwise invalid
     * inputs fail safe to [SpatialWidthClassV2.COMPACT] instead of throwing.
     */
    fun fromWidthDp(widthDp: Float): SpatialWidthClassV2 {
        if (!widthDp.isFinite() || widthDp <= 0f) return SpatialWidthClassV2.COMPACT
        return when {
            widthDp < COMPACT_MAX_EXCLUSIVE_DP -> SpatialWidthClassV2.COMPACT
            widthDp < MEDIUM_MAX_EXCLUSIVE_DP -> SpatialWidthClassV2.MEDIUM
            else -> SpatialWidthClassV2.EXPANDED
        }
    }
}
