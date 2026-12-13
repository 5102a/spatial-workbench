package com.spatialworkbench.agentworkbench.platform

import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandAim
import com.pico.spatial.tracking.hand.HandPinch
import com.pico.spatial.tracking.hand.HandTrackingData
import com.pico.spatial.tracking.hand.HandTrackingProvider
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class HandLaserState(
    val supported: Boolean = false,
    val active: Boolean = false,
    val handVisible: Boolean = false,
    val usingRightHand: Boolean = true,
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val pinchStrength: Float = 0f,
    val isPinched: Boolean = false,
    val statusText: String = "Idle",
)

/**
 * 90Hz PICO OS 6 Hand-Aim Laser Precision Controller powered by [HandTrackingProvider].
 * Converts the user's real-time 3D hand aim ray (`HandAim.aimPose`) into smooth, sub-pixel
 * 2D normalized desktop coordinates `(normX, normY)` plus hysteresis-filtered pinch state
 * so precise Windows desktop operations work effortlessly with a visible virtual laser beam.
 */
object SpatialHandLaserController {
    private const val TAG = "SpatialHandLaser"
    private const val PINCH_PRESS_THRESHOLD = 0.78f
    private const val PINCH_RELEASE_THRESHOLD = 0.54f
    private const val HALF_SPAN_YAW_RAD = (22.0 * PI / 180.0).toFloat()
    private const val HALF_SPAN_PITCH_RAD = (13.0 * PI / 180.0).toFloat()
    private const val SMOOTHING_ALPHA = 0.36f

    private var provider: HandTrackingProvider? = null
    private var listener: DataProvider.DataListener<HandTrackingData>? = null
    private var refCount = 0
    private var started = false

    @Volatile
    private var calibrated = false

    @Volatile
    private var centerYaw = 0f

    @Volatile
    private var centerPitch = 0f

    @Volatile
    private var lastRawYaw = 0f

    @Volatile
    private var lastRawPitch = 0f

    @Volatile
    private var smoothedX = 0.5f

    @Volatile
    private var smoothedY = 0.5f

    @Volatile
    private var pinched = false

    private val _state = MutableStateFlow(HandLaserState())
    val state: StateFlow<HandLaserState> = _state.asStateFlow()

    fun recenter() {
        centerYaw = lastRawYaw
        centerPitch = lastRawPitch
        smoothedX = 0.5f
        smoothedY = 0.5f
        calibrated = true
    }

    @Synchronized
    fun acquire() {
        refCount++
        if (started) return
        calibrated = false
        pinched = false
        runCatching {
            val handProvider = HandTrackingProvider()
            val support = handProvider.supportState
            if (support != DataProvider.SupportState.SUPPORTED) {
                _state.value = HandLaserState(
                    supported = false,
                    active = false,
                    statusText = "Support: ${support.name}",
                )
                return
            }
            val dataListener = object : DataProvider.DataListener<HandTrackingData> {
                override fun onProvideData(data: HandTrackingData) {
                    val rAim = data.rightAim
                    val lAim = data.leftAim
                    val rightReady = rAim != null && rAim.isReady
                    val leftReady = lAim != null && lAim.isReady
                    val aim: HandAim
                    val pinch: HandPinch?
                    val isRight: Boolean
                    when {
                        rightReady && rAim != null -> {
                            aim = rAim
                            pinch = data.rightPinch
                            isRight = true
                        }
                        leftReady && lAim != null -> {
                            aim = lAim
                            pinch = data.leftPinch
                            isRight = false
                        }
                        else -> {
                            pinched = false
                            if (_state.value.handVisible || _state.value.isPinched) {
                                _state.value = _state.value.copy(handVisible = false, isPinched = false)
                            }
                            return
                        }
                    }

                    val forward = aim.aimPose.rotation.rotateVector(Vector3(0f, 0f, -1f))
                    val rawYaw = atan2(forward.x, -forward.z)
                    val rawPitch = asin(forward.y.coerceIn(-1f, 1f))
                    lastRawYaw = rawYaw
                    lastRawPitch = rawPitch
                    if (!calibrated) {
                        centerYaw = rawYaw
                        centerPitch = rawPitch
                        smoothedX = 0.5f
                        smoothedY = 0.5f
                        calibrated = true
                    }

                    val deltaYaw = wrapAngle(rawYaw - centerYaw)
                    val deltaPitch = rawPitch - centerPitch
                    val targetX = (0.5f + deltaYaw / HALF_SPAN_YAW_RAD).coerceIn(0f, 1f)
                    val targetY = (0.5f - deltaPitch / HALF_SPAN_PITCH_RAD).coerceIn(0f, 1f)

                    smoothedX += (targetX - smoothedX) * SMOOTHING_ALPHA
                    smoothedY += (targetY - smoothedY) * SMOOTHING_ALPHA

                    val strength = if (pinch != null && pinch.isReady) pinch.pinchValue.coerceIn(0f, 1f) else 0f
                    pinched = if (pinched) {
                        strength > PINCH_RELEASE_THRESHOLD
                    } else {
                        strength >= PINCH_PRESS_THRESHOLD
                    }

                    _state.value = HandLaserState(
                        supported = true,
                        active = true,
                        handVisible = true,
                        usingRightHand = isRight,
                        normX = smoothedX,
                        normY = smoothedY,
                        pinchStrength = strength,
                        isPinched = pinched,
                        statusText = if (isRight) "Right Hand Laser" else "Left Hand Laser",
                    )
                }
            }
            handProvider.addListener(dataListener)
            val result = handProvider.start()
            if (result == DataProvider.StartResult.SUCCESS) {
                provider = handProvider
                listener = dataListener
                started = true
            } else {
                runCatching { handProvider.removeListener(dataListener) }
            }
            _state.value = HandLaserState(
                supported = true,
                active = result == DataProvider.StartResult.SUCCESS,
                statusText = "Start: ${result.name}",
            )
            Log.i(TAG, "HandTrackingProvider started: support=$support result=$result")
        }.onFailure { err ->
            Log.w(TAG, "HandTrackingProvider unavailable: ${err.message}")
            _state.value = HandLaserState(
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
        calibrated = false
        pinched = false
        _state.value = HandLaserState()
    }

    private fun wrapAngle(angle: Float): Float {
        var a = angle
        val twoPi = (2.0 * PI).toFloat()
        val pi = PI.toFloat()
        while (a > pi) a -= twoPi
        while (a < -pi) a += twoPi
        return a
    }
}
