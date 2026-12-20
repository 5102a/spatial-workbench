package com.spatialworkbench.agentworkbench.spatialkit

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class SpatialMotionTest {

    @Test
    fun standardMotionResolvesV2ReferenceTokens() {
        val tokens = SpatialDesignTokensV2.motion
        val resolved = SpatialMotion.resolve(reducedMotion = false)

        assertFalse(resolved.reducedMotion)
        assertFalse(resolved.springsDisabled)
        assertEquals(150, resolved.fastMs)
        assertEquals(220, resolved.baseMs)
        assertEquals(16, resolved.picoCompositorEyeGazeLatencyMs)
        assertEquals(150, resolved.durationMs(SpatialMotionTierV2.FAST))
        assertEquals(220, resolved.durationMs(SpatialMotionTierV2.BASE))
        assertEquals(listOf(0.2f, 0f, 0f, 1f), resolved.easing.coordinates)
        assertEquals(tokens.easing, resolved.easing)
        assertEquals(26f, resolved.springSnappy.damping, 0f)
        assertEquals(320f, resolved.springSnappy.stiffness, 0f)
        assertEquals(0.9f, resolved.springSnappy.mass, 0f)
        assertEquals(24f, resolved.springGentle.damping, 0f)
        assertEquals(220f, resolved.springGentle.stiffness, 0f)
        assertEquals(1.0f, resolved.springGentle.mass, 0f)
        assertEquals(150, SpatialMotion.durationMs(SpatialMotionTierV2.FAST, reducedMotion = false))
        assertEquals(220, SpatialMotion.durationMs(SpatialMotionTierV2.BASE, reducedMotion = false))
    }

    @Test
    fun reducedMotionZerosDurationsAndDisablesSprings() {
        val resolved = SpatialMotion.resolve(reducedMotion = true)

        assertTrue(resolved.reducedMotion)
        assertTrue(resolved.springsDisabled)
        assertEquals(0, resolved.fastMs)
        assertEquals(0, resolved.baseMs)
        assertEquals(0, resolved.durationMs(SpatialMotionTierV2.FAST))
        assertEquals(0, resolved.durationMs(SpatialMotionTierV2.BASE))
        assertEquals(0, SpatialMotion.durationMs(SpatialMotionTierV2.FAST, reducedMotion = true))
        assertEquals(0, SpatialMotion.durationMs(SpatialMotionTierV2.BASE, reducedMotion = true))

        val fastTween = SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.FAST, reducedMotion = true)
        val baseTween = SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.BASE, reducedMotion = true)
        assertEquals(0, fastTween.durationMillis)
        assertEquals(0, baseTween.durationMillis)
        assertEquals(150, SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.FAST, reducedMotion = false).durationMillis)
        assertEquals(220, SpatialMotion.tweenSpec<Float>(SpatialMotionTierV2.BASE, reducedMotion = false).durationMillis)

        val reducedSpring = SpatialMotion.springSnappy<Float>(reducedMotion = true)
        assertTrue(reducedSpring is SnapSpec)
        assertFalse(reducedSpring is SpringSpec)
        val reducedGentle = SpatialMotion.springGentle<Float>(reducedMotion = true)
        assertTrue(reducedGentle is SnapSpec)
        assertFalse(reducedGentle is SpringSpec)
    }

    @Test
    fun standardSpringsUseTokenStiffnessAndDampingRatio() {
        val snappy = SpatialMotion.springSnappy<Float>(reducedMotion = false)
        assertTrue(snappy is SpringSpec)
        val snappySpec = snappy as SpringSpec<Float>
        assertEquals(320f, snappySpec.stiffness, 0f)
        assertEquals(
            26f / (2f * sqrt(320f * 0.9f)),
            snappySpec.dampingRatio,
            1e-5f,
        )

        val gentle = SpatialMotion.springGentle<Float>(reducedMotion = false)
        assertTrue(gentle is SpringSpec)
        val gentleSpec = gentle as SpringSpec<Float>
        assertEquals(220f, gentleSpec.stiffness, 0f)
        assertEquals(
            24f / (2f * sqrt(220f * 1.0f)),
            gentleSpec.dampingRatio,
            1e-5f,
        )
        assertTrue(snappySpec.dampingRatio > 0f)
        assertTrue(gentleSpec.dampingRatio > 0f)
    }

    @Test
    fun picoCompositorEyeGazeLatencyIsExemptFromReducedMotion() {
        val reduced = SpatialMotion.resolve(reducedMotion = true)
        val standard = SpatialMotion.resolve(reducedMotion = false)

        assertEquals(16, reduced.picoCompositorEyeGazeLatencyMs)
        assertEquals(16, standard.picoCompositorEyeGazeLatencyMs)
        assertEquals(16, SpatialMotion.picoCompositorEyeGazeLatencyMs)
        assertEquals(16, SpatialMotion.eyeGazeHoverTween().durationMillis)
        assertEquals(16, SpatialDesignTokensV2.motion.picoCompositorEyeGazeLatencyMs)
    }

    @Test
    fun easingCurveMatchesTokenCoordinates() {
        val expected = CubicBezierEasing(0.2f, 0f, 0f, 1f)
        assertEquals(0f, SpatialMotion.easing.transform(0f), 1e-5f)
        assertEquals(1f, SpatialMotion.easing.transform(1f), 1e-5f)
        assertEquals(expected.transform(0.25f), SpatialMotion.easing.transform(0.25f), 1e-5f)
        assertEquals(expected.transform(0.5f), SpatialMotion.easing.transform(0.5f), 1e-5f)
        assertEquals(expected.transform(0.75f), SpatialMotion.easing.transform(0.75f), 1e-5f)
    }

    @Test
    fun springDampingRatioMatchesPhysicalTokenFormula() {
        val tokens = SpatialDesignTokensV2.motion
        val snappyRatio = SpatialMotion.springDampingRatio(tokens.springSnappy)
        val gentleRatio = SpatialMotion.springDampingRatio(tokens.springGentle)

        assertEquals(26f / (2f * sqrt(320f * 0.9f)), snappyRatio, 1e-6f)
        assertEquals(24f / (2f * sqrt(220f * 1.0f)), gentleRatio, 1e-6f)
        assertTrue(snappyRatio.isFinite() && snappyRatio > 0f)
        assertTrue(gentleRatio.isFinite() && gentleRatio > 0f)
        assertNotEquals(snappyRatio, gentleRatio, 1e-4f)
    }

    @Test
    fun animatorDurationScaleReducedMotionDetection() {
        assertTrue(SpatialMotion.isReducedMotion(0f))
        assertTrue(SpatialMotion.isReducedMotion(-1f))
        assertTrue(SpatialMotion.isReducedMotion(Float.NaN))
        assertTrue(SpatialMotion.isReducedMotion(Float.NEGATIVE_INFINITY))
        assertFalse(SpatialMotion.isReducedMotion(1f))
        assertFalse(SpatialMotion.isReducedMotion(0.5f))
        assertFalse(SpatialMotion.isReducedMotion(2f))
    }
}
