package com.spatialworkbench.agentworkbench.spatialkit

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.sqrt

/**
 * Whether the host has reduced motion enabled. Primitives read this local to zero out
 * transitions and freeze decorative loops; the PICO eye-gaze compositor latency is exempt.
 */
val LocalSpatialReducedMotion = compositionLocalOf { false }

/**
 * Resolved motion values consumed by primitives. Everything derives from
 * [SpatialDesignTokensV2.motion] (`SpatialMotionTokensV2.REFERENCE`): fast 150ms, base 220ms,
 * cubic-bezier (0.2, 0, 0, 1), springSnappy / springGentle physics, and the 16ms PICO eye-gaze
 * compositor exception.
 */
data class SpatialMotionSpec(
    val reducedMotion: Boolean,
    val fastMs: Int,
    val baseMs: Int,
    val springsDisabled: Boolean,
    val picoCompositorEyeGazeLatencyMs: Int,
    val easing: SpatialCubicBezierV2,
    val springSnappy: SpatialSpringTokensV2,
    val springGentle: SpatialSpringTokensV2,
) {
    fun durationMs(tier: SpatialMotionTierV2): Int = when (tier) {
        SpatialMotionTierV2.FAST -> fastMs
        SpatialMotionTierV2.BASE -> baseMs
    }
}

object SpatialMotion {
    val tokens: SpatialMotionTokensV2
        get() = SpatialDesignTokensV2.motion

    val easing: Easing by lazy {
        val curve = tokens.easing
        CubicBezierEasing(curve.x1, curve.y1, curve.x2, curve.y2)
    }

    /** PICO compositor eye-gaze exception: never zeroed by reduced motion. */
    val picoCompositorEyeGazeLatencyMs: Int
        get() = tokens.picoCompositorEyeGazeLatencyMs

    fun resolve(reducedMotion: Boolean): SpatialMotionSpec {
        val resolved = tokens.resolve(
            if (reducedMotion) {
                SpatialMotionPreferenceV2.REDUCED
            } else {
                SpatialMotionPreferenceV2.STANDARD
            },
        )
        return SpatialMotionSpec(
            reducedMotion = resolved.reducedMotion,
            fastMs = resolved.fastMs,
            baseMs = resolved.baseMs,
            springsDisabled = resolved.springsDisabled,
            picoCompositorEyeGazeLatencyMs = resolved.picoCompositorEyeGazeLatencyMs,
            easing = tokens.easing,
            springSnappy = tokens.springSnappy,
            springGentle = tokens.springGentle,
        )
    }

    fun durationMs(tier: SpatialMotionTierV2, reducedMotion: Boolean): Int =
        tokens.effectiveDurationMs(tier, reducedMotion)

    fun <T> tweenSpec(tier: SpatialMotionTierV2, reducedMotion: Boolean): TweenSpec<T> =
        tween(durationMillis = durationMs(tier, reducedMotion), easing = easing)

    fun eyeGazeHoverTween(): TweenSpec<Float> =
        tween(durationMillis = picoCompositorEyeGazeLatencyMs, easing = easing)

    /**
     * Compose's spring API takes a damping ratio, while the design tokens carry physical damping
     * coefficient, stiffness and mass. Convert to the equivalent ratio for the same spring.
     */
    fun springDampingRatio(spring: SpatialSpringTokensV2): Float =
        spring.damping / (2f * sqrt(spring.stiffness * spring.mass))

    fun <T> springSpec(spring: SpatialSpringTokensV2, reducedMotion: Boolean): AnimationSpec<T> =
        if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = springDampingRatio(spring),
                stiffness = spring.stiffness,
            )
        }

    fun <T> springSnappy(reducedMotion: Boolean): AnimationSpec<T> =
        springSpec(tokens.springSnappy, reducedMotion)

    fun <T> springGentle(reducedMotion: Boolean): AnimationSpec<T> =
        springSpec(tokens.springGentle, reducedMotion)

    fun isReducedMotion(animatorDurationScale: Float): Boolean =
        !animatorDurationScale.isFinite() || animatorDurationScale <= 0f

    fun isReducedMotion(resolver: ContentResolver): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return isReducedMotion(scale)
    }
}

@Composable
fun rememberSystemReducedMotionPreference(): Boolean {
    val context = LocalContext.current
    var reducedMotion by remember(context) {
        mutableStateOf(SpatialMotion.isReducedMotion(context.contentResolver))
    }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reducedMotion = SpatialMotion.isReducedMotion(context.contentResolver)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val registered = runCatching {
            context.contentResolver.registerContentObserver(uri, false, observer)
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { context.contentResolver.unregisterContentObserver(observer) }
            }
        }
    }
    return reducedMotion
}
