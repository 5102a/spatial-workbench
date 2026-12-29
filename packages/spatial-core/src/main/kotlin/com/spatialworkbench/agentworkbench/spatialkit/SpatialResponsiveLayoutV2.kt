package com.spatialworkbench.agentworkbench.spatialkit

import java.math.BigDecimal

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
 * Two-tier text scaling. [STANDARD] is the default system font scale; [LARGE_ACCESSIBILITY] is
 * the large-font accessibility tier. Every metric derived from [factor] stays finite and within
 * the declared bounds.
 */
enum class SpatialFontScaleV2(val factor: Float) {
    STANDARD(1.0f),
    LARGE_ACCESSIBILITY(1.3f),
    ;

    companion object {
        val DEFAULT: SpatialFontScaleV2 = STANDARD
    }
}

/** Fixture language for the deterministic replay matrix. */
enum class SpatialFixtureLanguageV2(val tag: String) {
    ZH("zh"),
    EN("en"),
}

/** Fixture theme for the deterministic replay matrix. Mirrors the two v2 design themes. */
enum class SpatialFixtureThemeV2(val isDark: Boolean) {
    LIGHT(false),
    DARK(true),
}

/**
 * Single source of truth for window width breakpoints. Pure Kotlin with no Compose or Android
 * dependencies so the classification stays directly unit-testable on the JVM.
 */
object SpatialResponsiveWidthV2 {
    const val COMPACT_MAX_EXCLUSIVE_DP = 600f
    const val MEDIUM_MAX_EXCLUSIVE_DP = 960f

    /** Window width substituted when the caller supplies an unusable width. */
    const val RECOVERY_WINDOW_WIDTH_DP = 360f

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

    /**
     * Returns a finite positive width. Unusable inputs recover to [RECOVERY_WINDOW_WIDTH_DP]; any
     * other finite positive width is preserved so real narrow windows keep their true geometry.
     */
    fun recoverWidthDp(widthDp: Float): Float =
        if (widthDp.isFinite() && widthDp > 0f) widthDp else RECOVERY_WINDOW_WIDTH_DP
}

/** Exact width taken by [columns] columns of [columnWidthDp] separated by [gutterDp]. */
private fun occupiedWidth(columns: Int, columnWidthDp: Float, gutterDp: Float): BigDecimal =
    BigDecimal.valueOf(columns.toLong()).multiply(BigDecimal(columnWidthDp.toDouble()))
        .add(BigDecimal.valueOf((columns - 1).toLong()).multiply(BigDecimal(gutterDp.toDouble())))

/**
 * Deterministic responsive layout metrics. All values are in dp, finite, non-negative and
 * satisfy `columns * columnWidthDp + (columns - 1) * gutterDp <= contentWidthDp <= windowWidthDp`
 * in exact arithmetic.
 */
data class SpatialLayoutMetricsV2(
    val windowWidthDp: Float,
    val widthClass: SpatialWidthClassV2,
    val fontScale: SpatialFontScaleV2,
    val effectiveFontScale: Float,
    val marginDp: Float,
    val gutterDp: Float,
    val contentWidthDp: Float,
    val columns: Int,
    val minColumnWidthDp: Float,
    val columnWidthDp: Float,
) {
    init {
        val lengths = listOf(
            windowWidthDp,
            marginDp,
            gutterDp,
            contentWidthDp,
            minColumnWidthDp,
            columnWidthDp,
        )
        require(lengths.all { it.isFinite() && it >= 0f }) {
            "Layout lengths must be finite and non-negative"
        }
        val maxColumns = SpatialResponsiveLayoutV2.maxColumns(widthClass)
        require(columns in 1..maxColumns) { "columns must be within 1..$maxColumns for $widthClass" }
        require(
            effectiveFontScale.isFinite() &&
                effectiveFontScale >= SpatialResponsiveLayoutV2.MIN_EFFECTIVE_FONT_SCALE &&
                effectiveFontScale <= SpatialResponsiveLayoutV2.MAX_EFFECTIVE_FONT_SCALE,
        ) {
            "effectiveFontScale must be finite and within the supported font scale range"
        }
        require(contentWidthDp <= windowWidthDp) { "contentWidthDp must not exceed windowWidthDp" }
        require(occupiedWidth(columns, columnWidthDp, gutterDp) <= BigDecimal(contentWidthDp.toDouble())) {
            "Columns and gutters must fit within contentWidthDp"
        }
        // Offsets are `(index * stride).toFloat()`; a finite last offset and last edge keep
        // adjacent columns from overlapping or overflowing the Float range.
        val stride = columnWidthDp.toDouble() + gutterDp.toDouble()
        val lastOffset = ((columns - 1).toDouble() * stride).toFloat()
        val lastEdge = (lastOffset.toDouble() + columnWidthDp.toDouble()).toFloat()
        require(lastOffset.isFinite() && lastEdge.isFinite()) { "Last column edge must be finite" }
    }

    /** Column slots laid out left to right inside the content box; never overlapping. */
    val columnOffsetsDp: List<Float>
        get() = List(columns) { index -> (index.toDouble() * (columnWidthDp.toDouble() + gutterDp.toDouble())).toFloat() }
}

/**
 * Pure responsive layout calculator. Language and theme never change geometry; only window width
 * and font scale do, so switching locale or theme can never reflow or clip content.
 */
object SpatialResponsiveLayoutV2 {
    const val MARGIN_COMPACT_DP = 16f
    const val MARGIN_MEDIUM_DP = 24f
    const val MARGIN_EXPANDED_DP = 32f

    const val GUTTER_COMPACT_DP = 12f
    const val GUTTER_MEDIUM_DP = 16f
    const val GUTTER_EXPANDED_DP = 24f

    /** Content never grows past this width so EXPANDED windows keep readable line lengths. */
    const val MAX_CONTENT_WIDTH_DP = 840f

    const val MAX_COLUMNS_COMPACT = 1
    const val MAX_COLUMNS_MEDIUM = 2
    const val MAX_COLUMNS_EXPANDED = 3

    /** Narrowest column at [SpatialFontScaleV2.STANDARD]; scales linearly with font scale. */
    const val BASE_MIN_COLUMN_WIDTH_DP = 160f

    /** Font scales outside this range are clamped so metrics stay bounded. */
    const val MIN_EFFECTIVE_FONT_SCALE = 1.0f
    const val MAX_EFFECTIVE_FONT_SCALE = 2.0f

    /**
     * Normalizes a raw system font scale. Non-finite, non-positive and NaN inputs recover to
     * [SpatialFontScaleV2.DEFAULT]; other values are clamped to
     * [MIN_EFFECTIVE_FONT_SCALE]..[MAX_EFFECTIVE_FONT_SCALE] before selecting the tier.
     */
    fun resolveFontScale(fontScale: Float): SpatialFontScaleV2 =
        tierFor(effectiveFontScale(fontScale))

    /** Effective linear factor applied to text-driven metrics; always within the clamped range. */
    fun effectiveFontScale(fontScale: Float): Float {
        if (!fontScale.isFinite() || fontScale <= 0f) return SpatialFontScaleV2.DEFAULT.factor
        return fontScale.coerceIn(MIN_EFFECTIVE_FONT_SCALE, MAX_EFFECTIVE_FONT_SCALE)
    }

    private fun tierFor(effective: Float): SpatialFontScaleV2 =
        if (effective >= SpatialFontScaleV2.LARGE_ACCESSIBILITY.factor) {
            SpatialFontScaleV2.LARGE_ACCESSIBILITY
        } else {
            SpatialFontScaleV2.STANDARD
        }

    /**
     * Computes layout metrics for a window. Invalid widths recover to
     * [SpatialResponsiveWidthV2.RECOVERY_WINDOW_WIDTH_DP] and invalid font scales to
     * [SpatialFontScaleV2.DEFAULT]; the result is always finite, non-negative and laid out
     * inside `[marginDp, windowWidthDp - marginDp]`.
     */
    fun resolve(widthDp: Float, fontScale: Float = SpatialFontScaleV2.DEFAULT.factor): SpatialLayoutMetricsV2 {
        val windowWidth = SpatialResponsiveWidthV2.recoverWidthDp(widthDp)
        val widthClass = SpatialResponsiveWidthV2.fromWidthDp(windowWidth)
        val scale = effectiveFontScale(fontScale)
        // Windows narrower than four class margins keep a proportional margin so the content box
        // always stays inside the window instead of overflowing it.
        val margin = minOf(marginDp(widthClass), windowWidth / 4f)
        val gutter = minOf(gutterDp(widthClass), windowWidth / 4f)
        val minColumnWidth = BASE_MIN_COLUMN_WIDTH_DP * scale
        val contentWidth = (windowWidth - margin * 2f).coerceIn(0f, MAX_CONTENT_WIDTH_DP)
        val columns = columnsFor(widthClass, contentWidth, gutter, minColumnWidth)
        val columnWidth = fitColumnWidth(contentWidth, gutter, columns)
        return SpatialLayoutMetricsV2(
            windowWidthDp = windowWidth,
            widthClass = widthClass,
            fontScale = tierFor(scale),
            effectiveFontScale = scale,
            marginDp = margin,
            gutterDp = gutter,
            contentWidthDp = contentWidth,
            columns = columns,
            minColumnWidthDp = minColumnWidth,
            columnWidthDp = columnWidth,
        )
    }

    /** Class margin for a window at least four margins wide; narrower windows scale it down. */
    fun marginDp(widthClass: SpatialWidthClassV2): Float = when (widthClass) {
        SpatialWidthClassV2.COMPACT -> MARGIN_COMPACT_DP
        SpatialWidthClassV2.MEDIUM -> MARGIN_MEDIUM_DP
        SpatialWidthClassV2.EXPANDED -> MARGIN_EXPANDED_DP
    }

    fun gutterDp(widthClass: SpatialWidthClassV2): Float = when (widthClass) {
        SpatialWidthClassV2.COMPACT -> GUTTER_COMPACT_DP
        SpatialWidthClassV2.MEDIUM -> GUTTER_MEDIUM_DP
        SpatialWidthClassV2.EXPANDED -> GUTTER_EXPANDED_DP
    }

    fun maxColumns(widthClass: SpatialWidthClassV2): Int = when (widthClass) {
        SpatialWidthClassV2.COMPACT -> MAX_COLUMNS_COMPACT
        SpatialWidthClassV2.MEDIUM -> MAX_COLUMNS_MEDIUM
        SpatialWidthClassV2.EXPANDED -> MAX_COLUMNS_EXPANDED
    }

    /**
     * Widest Float column width for which [columns] columns and their gutters fit
     * [contentWidthDp] exactly. Float division can round up by one ULP, so the quotient is
     * stepped down with [Math.nextDown] until the exact footprint fits.
     */
    private fun fitColumnWidth(contentWidthDp: Float, gutterDp: Float, columns: Int): Float {
        val available = BigDecimal(contentWidthDp.toDouble())
        var width = ((contentWidthDp - gutterDp * (columns - 1)) / columns).coerceAtLeast(0f)
        while (occupiedWidth(columns, width, gutterDp) > available) {
            width = Math.nextDown(width)
        }
        return width
    }

    /**
     * Largest column count up to the class cap whose columns each meet [minColumnWidthDp]. A
     * content box narrower than one column still yields one column so there is always a slot.
     *
     * Arguments outside the valid domain (non-finite, negative content width or gutter,
     * non-positive minimum column width) return 1 rather than throwing. The comparison runs in
     * exact [BigDecimal] arithmetic so Float overflow and rounding cannot inflate the count.
     */
    fun columnsFor(
        widthClass: SpatialWidthClassV2,
        contentWidthDp: Float,
        gutterDp: Float,
        minColumnWidthDp: Float,
    ): Int {
        val valid = contentWidthDp.isFinite() && gutterDp.isFinite() && minColumnWidthDp.isFinite() &&
            contentWidthDp >= 0f && gutterDp >= 0f && minColumnWidthDp > 0f
        if (!valid) return 1
        val available = BigDecimal(contentWidthDp.toDouble())
        val gutter = BigDecimal(gutterDp.toDouble())
        val minColumn = BigDecimal(minColumnWidthDp.toDouble())
        val maxColumns = maxColumns(widthClass)
        for (count in maxColumns downTo 1) {
            val needed = BigDecimal.valueOf(count.toLong()).multiply(minColumn)
                .add(BigDecimal.valueOf((count - 1).toLong()).multiply(gutter))
            if (needed <= available) return count
        }
        return 1
    }
}

/** One replayable entry of the 24-combination fixture matrix. */
data class SpatialResponsiveCombinationV2(
    /** Stable replay key, for example `zh-light-compact-standard`. */
    val id: String,
    val language: SpatialFixtureLanguageV2,
    val theme: SpatialFixtureThemeV2,
    val windowWidthDp: Float,
    val fontScale: SpatialFontScaleV2,
    val metrics: SpatialLayoutMetricsV2,
) {
    init {
        require(id.isNotBlank()) { "Combination id must not be blank" }
        require(windowWidthDp.isFinite() && windowWidthDp == metrics.windowWidthDp) {
            "Combination width must be finite and match its metrics"
        }
        require(fontScale == metrics.fontScale) { "Combination font scale must match its metrics" }
    }
}

/**
 * Deterministic input matrix: 2 languages x 2 themes x 3 window widths x 2 font scales = 24
 * combinations in a fixed order, so offline replay and later emulator runs compare like for like.
 */
object SpatialResponsiveFixtureV2 {
    const val COMPACT_WINDOW_WIDTH_DP = 360f
    const val MEDIUM_WINDOW_WIDTH_DP = 720f
    const val EXPANDED_WINDOW_WIDTH_DP = 1280f
    const val COMBINATION_COUNT = 24

    private val WINDOW_WIDTHS = listOf(
        COMPACT_WINDOW_WIDTH_DP,
        MEDIUM_WINDOW_WIDTH_DP,
        EXPANDED_WINDOW_WIDTH_DP,
    )

    /** Always returns the same 24 combinations in the same order with identical metrics. */
    fun combinations(): List<SpatialResponsiveCombinationV2> {
        val result = ArrayList<SpatialResponsiveCombinationV2>(COMBINATION_COUNT)
        for (language in SpatialFixtureLanguageV2.entries) {
            for (theme in SpatialFixtureThemeV2.entries) {
                for (width in WINDOW_WIDTHS) {
                    for (fontScale in SpatialFontScaleV2.entries) {
                        val widthClass = SpatialResponsiveWidthV2.fromWidthDp(width)
                        val id = "${language.tag}-${theme.name.lowercase()}-" +
                            "${widthClass.name.lowercase()}-${fontScale.name.lowercase()}"
                        result.add(
                            SpatialResponsiveCombinationV2(
                                id = id,
                                language = language,
                                theme = theme,
                                windowWidthDp = width,
                                fontScale = fontScale,
                                metrics = SpatialResponsiveLayoutV2.resolve(width, fontScale.factor),
                            ),
                        )
                    }
                }
            }
        }
        return result
    }
}
