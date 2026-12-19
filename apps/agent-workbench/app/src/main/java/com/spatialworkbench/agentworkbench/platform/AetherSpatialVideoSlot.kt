package com.spatialworkbench.agentworkbench.platform

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.aetherdesk.ffi.AetherMobileCore
import com.aetherdesk.ffi.MobileDisplayInfo
import com.aetherdesk.ffi.MobileEncodedFrame
import com.aetherdesk.ffi.MobileTelemetry
import com.aetherdesk.ffi.MobileViewerCallback
import com.aetherdesk.ffi.MobileViewerConnectInfo
import com.aetherdesk.ffi.MobileViewerSession
import com.aetherdesk.ffi.mapTouchToRemotePoint
import com.aetherdesk.ffi.virtualShortcutHidSequence
import com.aetherdesk.sdk.AetherConnectTarget
import com.aetherdesk.sdk.AetherConnectionState
import com.aetherdesk.sdk.AetherMouseButton
import com.aetherdesk.sdk.AetherStreamState
import com.aetherdesk.sdk.AndroidKeyToHidMapper
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Spatial-window optimized AetherDesk viewer slot built directly on top of
 * `com.aetherdesk:aether-client-sdk` (`AetherMobileCore`).
 *
 * Renders into a PICO OS 6 composited `TextureView` Surface and explicitly avoids Android
 * Emulator's broken `c2.goldfish.hevc.decoder` (which outputs solid YUV=0 green frames on
 * `COLOR_FormatSurface`), while preserving real Qualcomm hardware decoding on physical
 * Pico Space Pro headsets.
 *
 * The upstream 0.8.4 SDK does not implement automatic reconnect or HEVC fallback. This slot
 * owns bounded reconnect backoff and exposes decoder failures through [AetherStreamState.lastError]
 * so the UI can show them instead of silently presenting a black or green surface.
 */
internal interface SpatialViewerSession {
    fun disconnect()
    fun close()
    fun sendPointerMove(displayId: UInt, x: Float, y: Float, dx: Short, dy: Short)
    fun sendMouseButton(displayId: UInt, x: Float, y: Float, button: String, pressed: Boolean)
    fun sendMouseWheel(displayId: UInt, x: Float, y: Float, deltaX: Float, deltaY: Float)
    fun sendKey(hidUsage: UShort, pressed: Boolean)
    fun sendShortcutSequence(hidUsages: List<UShort>)
    fun sendSystemShortcut(name: String)
    fun sendClipboardText(text: String)
    fun selectDisplay(displayId: UInt)
    fun updateQuality(qualityPreset: String, targetFps: UShort)
    fun setViewOnly(viewOnly: Boolean)
    fun setPrivacyScreen(enabled: Boolean)
    fun requestKeyframe(displayId: UInt)
    fun sendPowerAction(action: String)
}

internal interface SpatialViewerCore {
    fun connectViewer(
        hostId: String,
        directAddr: String,
        relayUrl: String,
        relayToken: String,
        qualityPreset: String,
        targetFps: UShort,
        viewOnly: Boolean,
        callback: MobileViewerCallback,
    ): SpatialViewerSession
}

internal interface SpatialVideoSink {
    fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String?
    fun detachSurface()
    fun resetCodec()
    fun submitFrame(codecName: String, isKeyframe: Boolean, timestampUs: Long, annexB: ByteArray): DecodeOutcome
    fun release()
}

private class RealSpatialViewerSession(private val inner: MobileViewerSession) : SpatialViewerSession {
    override fun disconnect() = inner.disconnect()
    override fun close() = inner.close()
    override fun sendPointerMove(displayId: UInt, x: Float, y: Float, dx: Short, dy: Short) =
        inner.sendPointerMove(displayId, x, y, dx, dy)
    override fun sendMouseButton(displayId: UInt, x: Float, y: Float, button: String, pressed: Boolean) =
        inner.sendMouseButton(displayId, x, y, button, pressed)
    override fun sendMouseWheel(displayId: UInt, x: Float, y: Float, deltaX: Float, deltaY: Float) =
        inner.sendMouseWheel(displayId, x, y, deltaX, deltaY)
    override fun sendKey(hidUsage: UShort, pressed: Boolean) = inner.sendKey(hidUsage, pressed)
    override fun sendShortcutSequence(hidUsages: List<UShort>) = inner.sendShortcutSequence(hidUsages)
    override fun sendSystemShortcut(name: String) = inner.sendSystemShortcut(name)
    override fun sendClipboardText(text: String) = inner.sendClipboardText(text)
    override fun selectDisplay(displayId: UInt) = inner.selectDisplay(displayId)
    override fun updateQuality(qualityPreset: String, targetFps: UShort) =
        inner.updateQuality(qualityPreset, targetFps)
    override fun setViewOnly(viewOnly: Boolean) = inner.setViewOnly(viewOnly)
    override fun setPrivacyScreen(enabled: Boolean) = inner.setPrivacyScreen(enabled)
    override fun requestKeyframe(displayId: UInt) = inner.requestKeyframe(displayId)
    override fun sendPowerAction(action: String) = inner.sendPowerAction(action)
}

private class RealSpatialViewerCore(private val core: AetherMobileCore) : SpatialViewerCore {
    override fun connectViewer(
        hostId: String,
        directAddr: String,
        relayUrl: String,
        relayToken: String,
        qualityPreset: String,
        targetFps: UShort,
        viewOnly: Boolean,
        callback: MobileViewerCallback,
    ): SpatialViewerSession = RealSpatialViewerSession(
        core.connectViewer(
            hostId = hostId,
            directAddr = directAddr,
            relayUrl = relayUrl,
            relayToken = relayToken,
            qualityPreset = qualityPreset,
            targetFps = targetFps,
            viewOnly = viewOnly,
            callback = callback,
        ),
    )
}

private class SpatialMediaCodecDecoderSink(
    private val inner: SpatialMediaCodecDecoder,
) : SpatialVideoSink {
    override fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String? =
        inner.attachSurface(newSurface, width, height, codecName)
    override fun detachSurface() = inner.detachSurface()
    override fun resetCodec() = inner.resetCodec()
    override fun submitFrame(
        codecName: String,
        isKeyframe: Boolean,
        timestampUs: Long,
        annexB: ByteArray,
    ): DecodeOutcome = inner.submitFrame(codecName, isKeyframe, timestampUs, annexB)
    override fun release() = inner.release()
}

class AetherSpatialVideoSlot internal constructor(
    val slotId: String,
    private val viewerCore: SpatialViewerCore,
    private val decoder: SpatialVideoSink,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {
    constructor(
        slotId: String,
        core: AetherMobileCore,
    ) : this(
        slotId = slotId,
        viewerCore = RealSpatialViewerCore(core),
        decoder = SpatialMediaCodecDecoderSink(SpatialMediaCodecDecoder()),
    )

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lock = Any()

    // Bumped only on explicit connect / disconnect / release so setting updates (copy) keep retries alive.
    private var connectEpoch: Long = 0L
    private var currentGen: Long = 0L
    private var connectedGen: Long = 0L
    private var released: Boolean = false
    private var session: SpatialViewerSession? = null
    private var attachedSurface: Surface? = null
    private var pendingInitialDisplayId: UInt? = null
    private var pendingSelectDisplay: Boolean = false
    private var pendingPrivacyOverride: Boolean? = null
    private var retryJob: Job? = null
    private var retryAttempt: Int = 0
    private var lastTarget: AetherConnectTarget? = null
    private val heldMouseButtons: MutableSet<String> = mutableSetOf()
    private val heldKeys: MutableSet<UShort> = mutableSetOf()

    private val _state = MutableStateFlow(AetherStreamState(slotId = slotId))
    val state: StateFlow<AetherStreamState> = _state.asStateFlow()

    private val _clipboardEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val clipboardEvents: SharedFlow<String> = _clipboardEvents.asSharedFlow()

    fun attachSurface(surface: Surface) {
        synchronized(lock) {
            if (released) return
            val snap = _state.value
            attachedSurface = surface
            val decoderError = decoder.attachSurface(surface, snap.displayWidth, snap.displayHeight, snap.codec)
            _state.value = snap.copy(
                hasAttachedSurface = true,
                lastError = decoderError ?: snap.lastError.withoutDecoderError(),
            )
            if (connectedGen == currentGen) {
                session?.let { activeSession ->
                    applyInitialSessionCommandsLocked(activeSession)
                    runCatching { activeSession.requestKeyframe(_state.value.activeDisplayId) }
                }
            }
        }
    }

    fun detachSurface(surface: Surface? = null) {
        synchronized(lock) {
            if (released) return
            if (surface != null && attachedSurface !== surface) return
            releaseHeldInputsLocked()
            attachedSurface = null
            decoder.detachSurface()
            _state.value = _state.value.copy(hasAttachedSurface = false)
        }
    }

    fun connect(target: AetherConnectTarget) {
        val epoch = synchronized(lock) {
            if (released) return
            connectEpoch += 1L
            retryAttempt = 0
            retryJob?.cancel()
            retryJob = null
            lastTarget = target
            pendingPrivacyOverride = target.privacyScreenOverride
            pendingInitialDisplayId = target.initialDisplayId
            pendingSelectDisplay = target.initialDisplayId != null
            connectEpoch
        }
        startConnection(epoch)
    }

    private fun startConnection(expectedEpoch: Long) {
        val launchTarget: AetherConnectTarget
        val relayUrls: String
        val relayTokens: String
        val oldSession: SpatialViewerSession?
        val gen: Long
        synchronized(lock) {
            if (released || connectEpoch != expectedEpoch) return
            launchTarget = lastTarget ?: return
            relayUrls = launchTarget.effectiveRelayUrlSpec()
            relayTokens = launchTarget.effectiveRelayTokenSpec()
            oldSession = session
            retryJob?.cancel()
            retryJob = null
            releaseHeldInputsLocked(oldSession)
            session = null
            currentGen += 1L
            gen = currentGen
            connectedGen = 0L
            decoder.resetCodec()
            val prev = _state.value
            _state.value = AetherStreamState(
                slotId = slotId,
                hostId = launchTarget.hostId.trim(),
                connectionState = AetherConnectionState.CONNECTING,
                qualityPreset = launchTarget.qualityPreset,
                targetFps = launchTarget.targetFps,
                viewOnly = launchTarget.viewOnly,
                hasAttachedSurface = prev.hasAttachedSurface,
            )
        }
        oldSession?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }

        val callback = object : MobileViewerCallback {
            override fun onConnected(info: MobileViewerConnectInfo) {
                val activeSession: SpatialViewerSession?
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    val latestTarget = lastTarget
                    val desiredDisplayId = pendingInitialDisplayId ?: latestTarget?.initialDisplayId
                    val initialId = desiredDisplayId
                        ?.takeIf { wanted -> info.displays.any { it.displayId == wanted } }
                        ?: info.displays.firstOrNull { it.isPrimary }?.displayId
                        ?: info.displays.firstOrNull()?.displayId
                        ?: 0u
                    val activeDisplay = info.displays.firstOrNull { it.displayId == initialId }
                    val shouldSelectDisplay = desiredDisplayId != null && activeDisplay != null
                    val width = (activeDisplay?.width ?: info.displayWidth).toInt().coerceAtLeast(320)
                    val height = (activeDisplay?.height ?: info.displayHeight).toInt().coerceAtLeast(240)
                    _state.value = _state.value.copy(
                        connectionState = AetherConnectionState.CONNECTED,
                        hostName = info.hostName,
                        hostOs = info.hostOs,
                        codec = info.codec,
                        displayWidth = width,
                        displayHeight = height,
                        activeDisplayId = initialId,
                        displays = info.displays,
                        connectedAtMs = System.currentTimeMillis(),
                        lastError = _state.value.lastError.withoutDecoderError(),
                    )
                    connectedGen = gen
                    retryAttempt = 0
                    pendingInitialDisplayId = initialId
                    pendingSelectDisplay = shouldSelectDisplay
                    if (pendingPrivacyOverride == null) {
                        pendingPrivacyOverride = latestTarget?.privacyScreenOverride
                    }
                    reconfigureSurfaceLocked(width, height, info.codec)
                    activeSession = session
                }
                if (activeSession != null) {
                    applyInitialSessionCommands(activeSession, gen)
                }
            }

            override fun onVideoFrame(frame: MobileEncodedFrame) {
                val outcome = synchronized(lock) {
                    if (released || currentGen != gen) return
                    decoder.submitFrame(
                        codecName = frame.codec,
                        isKeyframe = frame.isKeyframe,
                        timestampUs = frame.timestampUs.toLong(),
                        annexB = frame.payload,
                    )
                }
                if (outcome.requestKeyframe) requestKeyframe(gen)
                if (outcome.error != null) updateDecoderError(gen, outcome.error)
            }

            override fun onDisplaysUpdated(displays: List<MobileDisplayInfo>) {
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    val cur = _state.value
                    val activeDisp = displays.firstOrNull { it.displayId == cur.activeDisplayId }
                        ?: displays.firstOrNull()
                    val resolvedId = activeDisp?.displayId ?: cur.activeDisplayId
                    val newW = activeDisp?.width?.toInt()?.coerceAtLeast(320) ?: cur.displayWidth
                    val newH = activeDisp?.height?.toInt()?.coerceAtLeast(240) ?: cur.displayHeight
                    val geometryChanged = resolvedId != cur.activeDisplayId ||
                        newW != cur.displayWidth ||
                        newH != cur.displayHeight
                    if (geometryChanged) releaseHeldInputsLocked()
                    _state.value = cur.copy(
                        displays = displays,
                        activeDisplayId = resolvedId,
                        displayWidth = newW,
                        displayHeight = newH,
                    )
                    if (geometryChanged) {
                        reconfigureSurfaceLocked(newW, newH, cur.codec)
                        session?.requestKeyframe(resolvedId)
                    }
                }
            }

            override fun onTelemetry(telemetry: MobileTelemetry) {
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    _state.value = _state.value.copy(telemetry = telemetry)
                }
            }

            override fun onClipboardText(text: String) {
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    _clipboardEvents.tryEmit(text)
                }
            }

            override fun onPrivacyState(active: Boolean) {
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    _state.value = _state.value.copy(privacyActive = active)
                }
            }

            override fun onHostNotice(level: UByte, message: String) {
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    _state.value = _state.value.copy(hostNotice = message.ifBlank { null })
                }
            }

            override fun onDisconnected(reason: String) {
                var epochToRetry = 0L
                val old = synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    epochToRetry = connectEpoch
                    val s = session
                    releaseHeldInputsLocked(s)
                    currentGen += 1L
                    session = null
                    connectedGen = 0L
                    pendingInitialDisplayId = null
                    pendingSelectDisplay = false
                    decoder.resetCodec()
                    _state.value = _state.value.copy(
                        connectionState = AetherConnectionState.DISCONNECTED,
                        telemetry = null,
                        lastError = reason.ifBlank { null },
                    )
                    s
                }
                old?.let {
                    runCatching { it.disconnect() }
                    runCatching { it.close() }
                }
                scheduleReconnect(epochToRetry)
            }
        }

        scope.launch {
            if (synchronized(lock) { released || currentGen != gen || connectEpoch != expectedEpoch }) return@launch
            try {
                val opened = viewerCore.connectViewer(
                    hostId = launchTarget.hostId.trim(),
                    directAddr = launchTarget.directAddr.trim(),
                    relayUrl = relayUrls,
                    relayToken = relayTokens,
                    qualityPreset = launchTarget.qualityPreset,
                    targetFps = launchTarget.targetFps.toUShort(),
                    viewOnly = launchTarget.viewOnly,
                    callback = callback,
                )
                var stale = false
                var shouldReplayInitial = false
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) {
                        stale = true
                    } else {
                        session = opened
                        val curState = _state.value
                        if (curState.viewOnly != launchTarget.viewOnly) {
                            runCatching { opened.setViewOnly(curState.viewOnly) }
                        }
                        if (curState.qualityPreset != launchTarget.qualityPreset ||
                            curState.targetFps != launchTarget.targetFps
                        ) {
                            runCatching {
                                opened.updateQuality(curState.qualityPreset, curState.targetFps.toUShort())
                            }
                        }
                        if (connectedGen == gen) {
                            shouldReplayInitial = true
                        }
                    }
                }
                if (stale) {
                    runCatching { opened.disconnect() }
                    runCatching { opened.close() }
                } else if (shouldReplayInitial) {
                    applyInitialSessionCommands(opened, gen)
                }
            } catch (e: Exception) {
                var epochToRetry = 0L
                val old = synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return@launch
                    epochToRetry = connectEpoch
                    val s = session
                    releaseHeldInputsLocked(s)
                    currentGen += 1L
                    session = null
                    connectedGen = 0L
                    pendingInitialDisplayId = null
                    pendingSelectDisplay = false
                    decoder.resetCodec()
                    _state.value = _state.value.copy(
                        connectionState = AetherConnectionState.ERROR,
                        telemetry = null,
                        lastError = e.message ?: "Failed to connect AetherDesk host",
                    )
                    s
                }
                old?.let {
                    runCatching { it.disconnect() }
                    runCatching { it.close() }
                }
                scheduleReconnect(epochToRetry)
            }
        }
    }

    private fun scheduleReconnect(expectedEpoch: Long) {
        synchronized(lock) {
            if (released || connectEpoch != expectedEpoch || lastTarget == null) return
            val delayMs = AetherReconnectPolicy.delayForAttempt(retryAttempt)
            if (delayMs == null) {
                _state.value = _state.value.copy(
                    connectionState = AetherConnectionState.ERROR,
                    lastError = _state.value.lastError ?: "AetherDesk connection lost; retries exhausted",
                )
                return
            }
            retryAttempt += 1
            val generation = currentGen
            retryJob?.cancel()
            retryJob = scope.launch {
                delayFn(delayMs)
                val shouldConnect = synchronized(lock) {
                    if (!released && currentGen == generation && connectEpoch == expectedEpoch && lastTarget != null) {
                        retryJob = null
                        true
                    } else {
                        false
                    }
                }
                if (shouldConnect) {
                    startConnection(expectedEpoch)
                }
            }
        }
    }

    private fun applyInitialSessionCommands(
        activeSession: SpatialViewerSession,
        gen: Long,
    ) {
        synchronized(lock) {
            if (released || currentGen != gen || session !== activeSession) return
            val initialId = pendingInitialDisplayId ?: _state.value.activeDisplayId
            if (pendingSelectDisplay) {
                runCatching { activeSession.selectDisplay(initialId) }
                    .onSuccess { if (pendingInitialDisplayId == initialId) pendingSelectDisplay = false }
            }
            pendingPrivacyOverride?.let { desired ->
                runCatching { activeSession.setPrivacyScreen(desired) }
                    .onSuccess { if (pendingPrivacyOverride == desired) pendingPrivacyOverride = null }
            }
            if (session === activeSession) runCatching { activeSession.requestKeyframe(initialId) }
        }
    }

    private fun applyInitialSessionCommandsLocked(activeSession: SpatialViewerSession) {
        val initialId = pendingInitialDisplayId ?: return
        if (pendingSelectDisplay) {
            runCatching { activeSession.selectDisplay(initialId) }
                .onSuccess { pendingSelectDisplay = false }
        }
        pendingPrivacyOverride?.let { desired ->
            runCatching { activeSession.setPrivacyScreen(desired) }
                .onSuccess { if (pendingPrivacyOverride == desired) pendingPrivacyOverride = null }
        }
    }

    fun disconnect() {
        val old = synchronized(lock) {
            if (released) return
            connectEpoch += 1L
            retryJob?.cancel()
            retryJob = null
            retryAttempt = 0
            lastTarget = null
            val s = session
            releaseHeldInputsLocked(s)
            currentGen += 1L
            connectedGen = 0L
            pendingInitialDisplayId = null
            pendingSelectDisplay = false
            pendingPrivacyOverride = null
            session = null
            decoder.resetCodec()
            _state.value = _state.value.copy(
                connectionState = AetherConnectionState.DISCONNECTED,
                telemetry = null,
            )
            s
        }
        old?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
    }

    fun release() {
        val old = synchronized(lock) {
            if (released) return
            released = true
            connectEpoch += 1L
            retryJob?.cancel()
            retryJob = null
            lastTarget = null
            val s = session
            releaseHeldInputsLocked(s)
            currentGen += 1L
            connectedGen = 0L
            pendingInitialDisplayId = null
            pendingSelectDisplay = false
            pendingPrivacyOverride = null
            attachedSurface = null
            session = null
            decoder.release()
            s
        }
        old?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        scope.cancel()
    }

    fun mapViewportPoint(x: Float, y: Float, viewportW: Float, viewportH: Float): Pair<Float, Float> {
        val snap = _state.value
        val pt = mapTouchToRemotePoint(
            touchX = x,
            touchY = y,
            viewportW = viewportW.coerceAtLeast(1f),
            viewportH = viewportH.coerceAtLeast(1f),
            videoW = snap.displayWidth.coerceAtLeast(1).toFloat(),
            videoH = snap.displayHeight.coerceAtLeast(1).toFloat(),
        )
        return pt.x.coerceIn(0f, 1f) to pt.y.coerceIn(0f, 1f)
    }

    private fun activeSessionLocked(): SpatialViewerSession? =
        session?.takeIf { connectedGen == currentGen && !_state.value.viewOnly }

    private fun releaseHeldInputsLocked(sessionOverride: SpatialViewerSession? = null) {
        val s = sessionOverride ?: activeSessionLocked()
        if (s != null) {
            val snap = _state.value
            heldMouseButtons.forEach { button ->
                runCatching {
                    s.sendMouseButton(snap.activeDisplayId, snap.cursorNormX, snap.cursorNormY, button, false)
                }
            }
            heldKeys.forEach { hid ->
                runCatching { s.sendKey(hid, false) }
            }
        }
        heldMouseButtons.clear()
        heldKeys.clear()
    }

    /** Releases all remote mouse buttons and keys currently held by this spatial window. */
    fun releaseHeldInputs() {
        synchronized(lock) { releaseHeldInputsLocked() }
    }

    /** Releases [button] only if this slot currently tracks it as pressed. */
    fun releaseMouseButtonIfHeld(
        normX: Float,
        normY: Float,
        button: AetherMouseButton,
    ) {
        synchronized(lock) {
            if (!heldMouseButtons.remove(button.wireValue)) return
            val s = activeSessionLocked() ?: return
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            runCatching {
                s.sendMouseButton(_state.value.activeDisplayId, x, y, button.wireValue, false)
            }
        }
    }

    fun sendPointerMove(normX: Float, normY: Float) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendPointerMove(_state.value.activeDisplayId, x, y, 0, 0)
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
        }
    }

    fun sendMouseButton(
        normX: Float,
        normY: Float,
        button: AetherMouseButton = AetherMouseButton.LEFT,
        pressed: Boolean,
    ) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val display = _state.value.activeDisplayId
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendMouseButton(display, x, y, button.wireValue, pressed)
            if (pressed) heldMouseButtons += button.wireValue else heldMouseButtons -= button.wireValue
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
        }
    }

    fun sendMouseClick(
        normX: Float,
        normY: Float,
        button: AetherMouseButton = AetherMouseButton.LEFT,
    ) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val display = _state.value.activeDisplayId
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            try {
                s.sendMouseButton(display, x, y, button.wireValue, true)
                heldMouseButtons += button.wireValue
                if (activeSessionLocked() !== s) return
                s.sendMouseButton(display, x, y, button.wireValue, false)
                heldMouseButtons -= button.wireValue
            } finally {
                if (heldMouseButtons.remove(button.wireValue)) {
                    runCatching { s.sendMouseButton(display, x, y, button.wireValue, false) }
                }
            }
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
        }
    }

    fun sendMouseScroll(
        deltaX: Float = 0f,
        deltaY: Float = 0f,
        normX: Float = _state.value.cursorNormX,
        normY: Float = _state.value.cursorNormY,
    ) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            s.sendMouseWheel(
                _state.value.activeDisplayId,
                normX.coerceIn(0f, 1f),
                normY.coerceIn(0f, 1f),
                deltaX,
                deltaY,
            )
        }
    }

    fun sendAndroidKeyCode(keyCode: Int, pressed: Boolean): Boolean {
        val hid = AndroidKeyToHidMapper.fromAndroidKeyCode(keyCode) ?: return false
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendKey(hid, pressed)
            if (pressed) heldKeys += hid else heldKeys -= hid
            return true
        }
    }

    /** Sends a raw HID usage through the same held-key tracking used by Android key events. */
    fun sendHidKey(hidUsage: UShort, pressed: Boolean): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendKey(hidUsage, pressed)
            if (pressed) heldKeys += hidUsage else heldKeys -= hidUsage
            return true
        }
    }

    fun sendText(text: String): Boolean {
        val s = synchronized(lock) { activeSessionLocked() } ?: return false
        val mapped = text.replace("\r\n", "\n").map { AndroidKeyToHidMapper.fromAsciiChar(it) }
        if (mapped.any { it == null }) {
            synchronized(lock) {
                if (activeSessionLocked() === s) s.sendClipboardText(text)
            }
            return false
        }
        mapped.forEach { pair ->
            val (hid, shift) = pair!!
            synchronized(lock) {
                val active = activeSessionLocked() ?: return false
                if (active !== s) return false
                var shiftDown = false
                var keyDown = false
                try {
                    if (shift) {
                        active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, true)
                        shiftDown = true
                        heldKeys += AndroidKeyToHidMapper.HID_LEFT_SHIFT
                    }
                    if (activeSessionLocked() !== s) return false
                    active.sendKey(hid, true)
                    keyDown = true
                    heldKeys += hid
                    if (activeSessionLocked() !== s) return false
                    active.sendKey(hid, false)
                    keyDown = false
                    heldKeys -= hid
                    if (activeSessionLocked() !== s) return false
                    if (shift) {
                        active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, false)
                        shiftDown = false
                        heldKeys -= AndroidKeyToHidMapper.HID_LEFT_SHIFT
                    }
                } finally {
                    if (keyDown) runCatching { active.sendKey(hid, false) }
                    if (keyDown) heldKeys -= hid
                    if (shiftDown) runCatching { active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, false) }
                    if (shiftDown) heldKeys -= AndroidKeyToHidMapper.HID_LEFT_SHIFT
                }
            }
        }
        return true
    }

    fun sendVirtualShortcut(name: String) {
        val s = synchronized(lock) { activeSessionLocked() } ?: return
        val seq = virtualShortcutHidSequence(name)
        if (seq.isEmpty()) return
        synchronized(lock) {
            if (activeSessionLocked() === s) s.sendShortcutSequence(seq)
        }
    }

    fun sendSystemShortcut(name: String) {
        synchronized(lock) { activeSessionLocked()?.sendSystemShortcut(name) }
    }

    fun sendClipboardText(text: String) {
        if (text.isNotEmpty()) synchronized(lock) { activeSessionLocked()?.sendClipboardText(text) }
    }

    fun sendPowerAction(action: String) {
        synchronized(lock) { activeSessionLocked()?.sendPowerAction(action) }
    }

    fun setViewOnly(viewOnly: Boolean) {
        synchronized(lock) {
            if (released) return
            if (viewOnly) releaseHeldInputsLocked()
            lastTarget = lastTarget?.copy(viewOnly = viewOnly)
            session?.setViewOnly(viewOnly)
            _state.value = _state.value.copy(viewOnly = viewOnly)
        }
    }

    fun setPrivacyScreen(enabled: Boolean) {
        synchronized(lock) {
            if (released) return
            pendingPrivacyOverride = enabled
            lastTarget = lastTarget?.copy(privacyScreenOverride = enabled)
            session?.setPrivacyScreen(enabled)
        }
    }

    fun selectDisplay(displayId: UInt) {
        synchronized(lock) {
            if (released) return
            releaseHeldInputsLocked()
            val cur = _state.value
            val target = cur.displays.firstOrNull { it.displayId == displayId }
            val newW = target?.width?.toInt()?.coerceAtLeast(320) ?: cur.displayWidth
            val newH = target?.height?.toInt()?.coerceAtLeast(240) ?: cur.displayHeight
            _state.value = cur.copy(activeDisplayId = displayId, displayWidth = newW, displayHeight = newH)
            pendingInitialDisplayId = displayId
            pendingSelectDisplay = true
            lastTarget = lastTarget?.copy(initialDisplayId = displayId)
            if (newW != cur.displayWidth || newH != cur.displayHeight) {
                reconfigureSurfaceLocked(newW, newH, cur.codec)
            }
            session?.selectDisplay(displayId)
        }
    }

    fun updateQuality(qualityPreset: String, targetFps: Int) {
        val clamped = targetFps.coerceIn(15, 120)
        synchronized(lock) {
            if (released) return
            lastTarget = lastTarget?.copy(qualityPreset = qualityPreset, targetFps = clamped)
            session?.updateQuality(qualityPreset, clamped.toUShort())
            _state.value = _state.value.copy(qualityPreset = qualityPreset, targetFps = clamped)
        }
    }

    fun requestKeyframe() {
        synchronized(lock) { session?.requestKeyframe(_state.value.activeDisplayId) }
    }

    private fun requestKeyframe(gen: Long) {
        synchronized(lock) {
            if (!released && currentGen == gen) {
                session?.requestKeyframe(_state.value.activeDisplayId)
            }
        }
    }

    private fun updateDecoderError(gen: Long, message: String) {
        synchronized(lock) {
            if (released || currentGen != gen) return
            _state.value = _state.value.copy(lastError = message)
        }
    }

    private fun reconfigureSurfaceLocked(width: Int, height: Int, codec: String) {
        val surf = attachedSurface
        if (surf != null && surf.isValid) {
            val error = decoder.attachSurface(surf, width, height, codec)
            if (error != null) {
                _state.value = _state.value.copy(lastError = error)
            } else {
                _state.value = _state.value.copy(lastError = _state.value.lastError.withoutDecoderError())
            }
        }
    }
}

private fun String?.withoutDecoderError(): String? =
    this?.takeUnless { it.startsWith("Video decoder unavailable for ") }

internal data class DecodeOutcome(
    val requestKeyframe: Boolean = false,
    val error: String? = null,
)

private class SpatialMediaCodecDecoder {
    companion object {
        private const val TAG = "SpatialAetherDecoder"
        private const val INIT_RETRY_COOLDOWN_MS = 2_000L
    }

    private val lock = Any()
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var currentMime: String = MediaFormat.MIMETYPE_VIDEO_AVC
    private var currentWidth: Int = 1920
    private var currentHeight: Int = 1080
    private var awaitingKeyframe: Boolean = true
    private var started: Boolean = false
    private var lastInitFailureAtMs: Long = Long.MIN_VALUE
    private var lastInitFailureMime: String? = null
    private var lastInitFailureError: String? = null
    private val bufferInfo = MediaCodec.BufferInfo()

    fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String? {
        return synchronized(lock) {
            surface = newSurface
            currentWidth = width.coerceAtLeast(320)
            currentHeight = height.coerceAtLeast(240)
            currentMime = mimeFor(codecName)
            lastInitFailureAtMs = Long.MIN_VALUE
            lastInitFailureMime = null
            lastInitFailureError = null
            releaseCodecLocked()
            if (newSurface != null && newSurface.isValid) {
                initCodecLocked(newSurface)
            } else {
                null
            }
        }
    }

    fun detachSurface() {
        synchronized(lock) {
            surface = null
            releaseCodecLocked()
        }
    }

    fun resetCodec() {
        synchronized(lock) {
            lastInitFailureAtMs = Long.MIN_VALUE
            lastInitFailureMime = null
            lastInitFailureError = null
            releaseCodecLocked()
        }
    }

    fun release() {
        synchronized(lock) {
            surface = null
            releaseCodecLocked()
        }
    }

    fun submitFrame(
        codecName: String,
        isKeyframe: Boolean,
        timestampUs: Long,
        annexB: ByteArray,
    ): DecodeOutcome {
        if (annexB.isEmpty()) return DecodeOutcome()
        return synchronized(lock) {
            val surf = surface ?: return DecodeOutcome()
            if (!surf.isValid) return DecodeOutcome()
            val targetMime = mimeFor(codecName)
            if (codec == null || targetMime != currentMime) {
                currentMime = targetMime
                releaseCodecLocked()
                val now = android.os.SystemClock.elapsedRealtime()
                if (lastInitFailureMime == targetMime &&
                    now - lastInitFailureAtMs in 0 until INIT_RETRY_COOLDOWN_MS
                ) {
                    return DecodeOutcome(error = lastInitFailureError)
                }
                val initError = initCodecLocked(surf)
                if (initError != null) return DecodeOutcome(error = initError)
            }
            val mc = codec ?: return DecodeOutcome()
            if (!started) return DecodeOutcome()
            if (awaitingKeyframe && !isKeyframe) return DecodeOutcome()
            if (isKeyframe) awaitingKeyframe = false

            var needKeyframe = false
            var error: String? = null
            try {
                val inputIndex = mc.dequeueInputBuffer(8_000L)
                if (inputIndex >= 0) {
                    val buf = mc.getInputBuffer(inputIndex)
                    if (buf != null) {
                        buf.clear()
                        if (annexB.size <= buf.capacity()) {
                            buf.put(annexB)
                            val flags = if (isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            mc.queueInputBuffer(inputIndex, 0, annexB.size, timestampUs, flags)
                        } else {
                            mc.queueInputBuffer(inputIndex, 0, 0, timestampUs, 0)
                            awaitingKeyframe = true
                            needKeyframe = true
                        }
                    }
                }
                drainOutputLocked(mc)
            } catch (e: Exception) {
                Log.w(TAG, "Decode error, resetting codec: ${e.message}")
                releaseCodecLocked()
                error = initCodecLocked(surf)
                needKeyframe = true
            }
            if (error == null && started) {
                lastInitFailureAtMs = Long.MIN_VALUE
                lastInitFailureMime = null
                lastInitFailureError = null
            }
            DecodeOutcome(requestKeyframe = needKeyframe, error = error)
        }
    }

    private fun mimeFor(codecName: String): String =
        if (codecName.equals("hevc", ignoreCase = true) || codecName.equals("h265", ignoreCase = true)) {
            MediaFormat.MIMETYPE_VIDEO_HEVC
        } else {
            MediaFormat.MIMETYPE_VIDEO_AVC
        }

    private fun selectDecoderName(mime: String): String? {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
        val candidates = list.filter { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
        // Prefer genuine hardware decoders (e.g. c2.qti.hevc.decoder on Pico Space Pro),
        // explicitly skipping Android Emulator's c2.goldfish.* which renders solid green on TextureView.
        val realHardware = candidates.firstOrNull { info ->
            val lower = info.name.lowercase()
            !lower.contains("goldfish") &&
                !lower.contains("secure") &&
                !lower.startsWith("c2.android.") &&
                !lower.startsWith("omx.google.")
        }
        if (realHardware != null) return realHardware.name

        val swCodec2 = candidates.firstOrNull { info ->
            info.name.equals("c2.android.hevc.decoder", ignoreCase = true) ||
                info.name.equals("c2.android.avc.decoder", ignoreCase = true) ||
                info.name.lowercase().startsWith("c2.android.")
        }
        return swCodec2?.name
    }

    private fun initCodecLocked(surf: Surface): String? {
        return try {
            val format = MediaFormat.createVideoFormat(currentMime, currentWidth, currentHeight)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            format.setInteger(MediaFormat.KEY_PRIORITY, 0)
            val chosenName = selectDecoderName(currentMime)
            val mc = if (chosenName != null) {
                MediaCodec.createByCodecName(chosenName)
            } else {
                MediaCodec.createDecoderByType(currentMime)
            }
            codec = mc
            mc.configure(format, surf, null, 0)
            mc.start()
            started = true
            awaitingKeyframe = true
            lastInitFailureAtMs = Long.MIN_VALUE
            lastInitFailureMime = null
            lastInitFailureError = null
            Log.i(TAG, "Started decoder=${mc.name} mime=$currentMime (${currentWidth}x${currentHeight})")
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting decoder $currentMime: ${e.message}")
            releaseCodecLocked()
            val message = "Video decoder unavailable for $currentMime: ${e.message ?: e.javaClass.simpleName}"
            lastInitFailureAtMs = android.os.SystemClock.elapsedRealtime()
            lastInitFailureMime = currentMime
            lastInitFailureError = message
            message
        }
    }

    private fun drainOutputLocked(mc: MediaCodec) {
        while (true) {
            val outIndex = mc.dequeueOutputBuffer(bufferInfo, 0L)
            when {
                outIndex >= 0 -> mc.releaseOutputBuffer(outIndex, true)
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED ->
                    Log.i(TAG, "Output format changed: ${mc.outputFormat}")
                else -> break
            }
        }
    }

    private fun releaseCodecLocked() {
        started = false
        awaitingKeyframe = true
        val mc = codec
        codec = null
        if (mc != null) {
            runCatching { mc.stop() }
            runCatching { mc.release() }
        }
    }
}
