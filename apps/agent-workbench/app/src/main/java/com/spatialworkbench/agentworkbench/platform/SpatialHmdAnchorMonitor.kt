package com.spatialworkbench.agentworkbench.platform

import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CockpitHmdAnchor(
    val x: Float = 0f,
    val y: Float = 1.38f,
    val z: Float = 0f,
    val yawDegrees: Float = 0f,
    val isLiveTracked: Boolean = false,
) {
    /**
     * Transforms a local cockpit offset (x = right, y = up from eye level, z = forward negative)
     * into Stage world coordinates centered on the user's real head position and horizontal facing yaw.
     */
    fun toWorldPosition(localX: Float, localY: Float, localZ: Float): Vector3 {
        val rad = Math.toRadians(yawDegrees.toDouble())
        val cosY = cos(rad).toFloat()
        val sinY = sin(rad).toFloat()
        return Vector3(
            x + localX * cosY + localZ * sinY,
            y + localY,
            z - localX * sinY + localZ * cosY,
        )
    }
}

/**
 * Tracks the headset's real 6DoF eye height and horizontal facing yaw via [HMDTrackingProvider]
 * so the 3-panel curved cockpit (left/right wings, overhead status pill, foreground desk prop,
 * and 360° sky horizon) automatically aligns with the user's true sitting or standing eye level
 * instead of floating too high above the center window.
 */
object SpatialHmdAnchorMonitor {
    private const val TAG = "SpatialHmdAnchor"
    private var provider: HMDTrackingProvider? = null
    private var listener: DataProvider.DataListener<HMDTrackingData>? = null
    private var refCount = 0
    private var started = false

    private val _latestPose = MutableStateFlow<CockpitHmdAnchor?>(null)
    val latestPose: StateFlow<CockpitHmdAnchor?> = _latestPose.asStateFlow()

    @Synchronized
    fun acquire() {
        refCount++
        if (started) return

        runCatching {
            val hmd = HMDTrackingProvider()
            val dataListener = object : DataProvider.DataListener<HMDTrackingData> {
                override fun onProvideData(data: HMDTrackingData) {
                    val pos = data.hmdPose.position
                    // Ignore uninitialized zero poses before SLAM converges
                    if (abs(pos.x) < 0.0001f && abs(pos.y) < 0.0001f && abs(pos.z) < 0.0001f) return
                    val fwd = data.hmdPose.rotation.rotateVector(Vector3(0f, 0f, -1f))
                    val yawDeg = Math.toDegrees(atan2(-fwd.x.toDouble(), -fwd.z.toDouble())).toFloat()
                    _latestPose.value = CockpitHmdAnchor(
                        x = pos.x,
                        y = pos.y,
                        z = pos.z,
                        yawDegrees = yawDeg,
                        isLiveTracked = true,
                    )
                }
            }
            hmd.addListener(dataListener)
            val result = hmd.start()
            if (result == DataProvider.StartResult.SUCCESS) {
                provider = hmd
                listener = dataListener
                started = true
            } else {
                runCatching { hmd.removeListener(dataListener) }
            }
            Log.i(TAG, "HMDTrackingProvider started: support=${hmd.supportState} result=$result")
        }.onFailure { err ->
            Log.w(TAG, "HMDTrackingProvider unavailable: ${err.message}")
        }
    }

    @Synchronized
    fun release() {
        refCount = (refCount - 1).coerceAtLeast(0)
        if (refCount > 0) return
        runCatching {
            listener?.let { provider?.removeListener(it) }
            provider?.stop()
        }
        listener = null
        provider = null
        started = false
    }
}
