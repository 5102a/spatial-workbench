package com.spatialworkbench.agentworkbench.platform

import android.util.Log
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.eye.EyeTrackingData
import com.pico.spatial.tracking.eye.EyeTrackingProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EyeGazeTelemetry(
    val supported: Boolean = false,
    val active: Boolean = false,
    val statusText: String = "Idle",
    val originX: Float = 0f,
    val originY: Float = 0f,
    val originZ: Float = 0f,
    val timestamp: Long = 0L,
)

/**
 * Safe lifecycle wrapper around PICO Spatial SDK's [EyeTrackingProvider].
 * Gracefully degrades on emulators or when eye-tracking permission has not yet been granted,
 * while surfacing live hardware eye-tracking status and 3D gaze pose on Pico Space Pro.
 */
object SpatialEyeGazeMonitor {
    private const val TAG = "SpatialEyeGaze"
    private var provider: EyeTrackingProvider? = null
    private var listener: DataProvider.DataListener<EyeTrackingData>? = null
    private var refCount = 0
    private var started = false

    private val _telemetry = MutableStateFlow(EyeGazeTelemetry())
    val telemetry: StateFlow<EyeGazeTelemetry> = _telemetry.asStateFlow()

    @Synchronized
    fun acquire() {
        refCount++
        if (started) return

        runCatching {
            val eyeProvider = EyeTrackingProvider()
            val supportState = eyeProvider.supportState
            val supported = supportState == DataProvider.SupportState.SUPPORTED
            if (!supported) {
                _telemetry.value = EyeGazeTelemetry(
                    supported = false,
                    active = false,
                    statusText = "Support: ${supportState.name}",
                )
                return
            }

            val dataListener = object : DataProvider.DataListener<EyeTrackingData> {
                override fun onProvideData(data: EyeTrackingData) {
                    val pos = data.eyePose.position
                    _telemetry.value = EyeGazeTelemetry(
                        supported = true,
                        active = true,
                        statusText = "Active",
                        originX = pos.x,
                        originY = pos.y,
                        originZ = pos.z,
                        timestamp = data.timestamp,
                    )
                }
            }
            eyeProvider.addListener(dataListener)
            val result = eyeProvider.start()
            if (result == DataProvider.StartResult.SUCCESS) {
                provider = eyeProvider
                listener = dataListener
                started = true
            } else {
                runCatching { eyeProvider.removeListener(dataListener) }
            }
            _telemetry.value = EyeGazeTelemetry(
                supported = true,
                active = result == DataProvider.StartResult.SUCCESS,
                statusText = "Start: ${result.name}",
            )
            Log.i(TAG, "EyeTrackingProvider started: support=$supportState result=$result")
        }.onFailure { err ->
            Log.w(TAG, "EyeTrackingProvider unavailable: ${err.message}")
            _telemetry.value = EyeGazeTelemetry(
                supported = false,
                active = false,
                statusText = "Unavailable (${err.javaClass.simpleName})",
            )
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
