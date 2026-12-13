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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 */
class AetherSpatialVideoSlot(
    val slotId: String,
    private val core: AetherMobileCore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val decoder = SpatialMediaCodecDecoder(onRequestKeyframe = { requestKeyframe() })

    private var currentGen: Long = 0L
    private var connectedGen: Long = 0L
    private var released: Boolean = false
    private var session: MobileViewerSession? = null
    private var attachedSurface: Surface? = null

    private val _state = MutableStateFlow(AetherStreamState(slotId = slotId))
    val state: StateFlow<AetherStreamState> = _state.asStateFlow()

    fun attachSurface(surface: Surface) {
        synchronized(lock) {
            if (released) return
            val snap = _state.value
            attachedSurface = surface
            decoder.attachSurface(surface, snap.displayWidth, snap.displayHeight, snap.codec)
            session?.requestKeyframe(snap.activeDisplayId)
            _state.value = snap.copy(hasAttachedSurface = true)
        }
    }

    fun detachSurface(surface: Surface? = null) {
        synchronized(lock) {
            if (released) return
            if (surface != null && attachedSurface !== surface) return
            attachedSurface = null
            decoder.detachSurface()
            _state.value = _state.value.copy(hasAttachedSurface = false)
        }
    }

    fun connect(target: AetherConnectTarget) {
        if (synchronized(lock) { released }) return
        val relayUrls = target.effectiveRelayUrlSpec()
        val relayTokens = target.effectiveRelayTokenSpec()
        val oldSession: MobileViewerSession?
        val gen: Long
        synchronized(lock) {
            if (released) return
            oldSession = session
            session = null
            currentGen += 1L
            gen = currentGen
            connectedGen = 0L
            decoder.resetCodec()
            val prev = _state.value
            _state.value = AetherStreamState(
                slotId = slotId,
                hostId = target.hostId.trim(),
                connectionState = AetherConnectionState.CONNECTING,
                qualityPreset = target.qualityPreset,
                targetFps = target.targetFps,
                viewOnly = target.viewOnly,
                hasAttachedSurface = prev.hasAttachedSurface,
            )
        }
        oldSession?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }

        val callback = object : MobileViewerCallback {
            override fun onConnected(info: MobileViewerConnectInfo) {
                val activeSession: MobileViewerSession?
                val initialId: UInt
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    initialId = info.displays.firstOrNull { it.isPrimary }?.displayId
                        ?: info.displays.firstOrNull()?.displayId
                        ?: 0u
                    val activeDisplay = info.displays.firstOrNull { it.displayId == initialId }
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
                        lastError = null,
                    )
                    connectedGen = gen
                    reconfigureSurfaceLocked(width, height, info.codec)
                    activeSession = session
                }
                activeSession?.let { runCatching { it.requestKeyframe(initialId) } }
            }

            override fun onVideoFrame(frame: MobileEncodedFrame) {
                val active = synchronized(lock) { !released && currentGen == gen }
                if (!active) return
                decoder.submitFrame(
                    codecName = frame.codec,
                    isKeyframe = frame.isKeyframe,
                    timestampUs = frame.timestampUs.toLong(),
                    annexB = frame.payload,
                )
            }

            override fun onDisplaysUpdated(displays: List<MobileDisplayInfo>) {
                synchronized(lock) {
                    if (released || currentGen != gen) return
                    val cur = _state.value
                    val activeDisp = displays.firstOrNull { it.displayId == cur.activeDisplayId } ?: displays.firstOrNull()
                    val resolvedId = activeDisp?.displayId ?: cur.activeDisplayId
                    val newW = activeDisp?.width?.toInt()?.coerceAtLeast(320) ?: cur.displayWidth
                    val newH = activeDisp?.height?.toInt()?.coerceAtLeast(240) ?: cur.displayHeight
                    _state.value = cur.copy(
                        displays = displays,
                        activeDisplayId = resolvedId,
                        displayWidth = newW,
                        displayHeight = newH,
                    )
                    if (newW != cur.displayWidth || newH != cur.displayHeight) {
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

            override fun onClipboardText(text: String) = Unit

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
                val old = synchronized(lock) {
                    if (released || currentGen != gen) return
                    currentGen += 1L
                    val s = session
                    session = null
                    connectedGen = 0L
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
            }
        }

        scope.launch {
            if (synchronized(lock) { released || currentGen != gen }) return@launch
            try {
                val opened = core.connectViewer(
                    hostId = target.hostId.trim(),
                    directAddr = target.directAddr.trim(),
                    relayUrl = relayUrls,
                    relayToken = relayTokens,
                    qualityPreset = target.qualityPreset,
                    targetFps = target.targetFps.toUShort(),
                    viewOnly = target.viewOnly,
                    callback = callback,
                )
                val stale = synchronized(lock) {
                    if (released || currentGen != gen) {
                        true
                    } else {
                        session = opened
                        if (connectedGen == gen) {
                            runCatching { opened.requestKeyframe(_state.value.activeDisplayId) }
                        }
                        false
                    }
                }
                if (stale) {
                    runCatching { opened.disconnect() }
                    runCatching { opened.close() }
                }
            } catch (e: Exception) {
                synchronized(lock) {
                    if (released || currentGen != gen) return@launch
                    currentGen += 1L
                    session = null
                    connectedGen = 0L
                    decoder.resetCodec()
                    _state.value = _state.value.copy(
                        connectionState = AetherConnectionState.ERROR,
                        telemetry = null,
                        lastError = e.message ?: "Failed to connect AetherDesk host",
                    )
                }
            }
        }
    }

    fun disconnect() {
        val old = synchronized(lock) {
            if (released) return
            currentGen += 1L
            connectedGen = 0L
            val s = session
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
            currentGen += 1L
            connectedGen = 0L
            attachedSurface = null
            val s = session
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

    private fun activeSessionLocked(): MobileViewerSession? =
        session?.takeIf { connectedGen == currentGen && !_state.value.viewOnly }

    fun sendPointerMove(normX: Float, normY: Float) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendPointerMove(_state.value.activeDisplayId, x, y, 0, 0)
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
        }
    }

    fun sendMouseButton(normX: Float, normY: Float, button: AetherMouseButton = AetherMouseButton.LEFT, pressed: Boolean) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val display = _state.value.activeDisplayId
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendMouseButton(display, x, y, button.wireValue, pressed)
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
        }
    }

    fun sendMouseClick(normX: Float, normY: Float, button: AetherMouseButton = AetherMouseButton.LEFT) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val display = _state.value.activeDisplayId
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendMouseButton(display, x, y, button.wireValue, true)
            s.sendMouseButton(display, x, y, button.wireValue, false)
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
        }
    }

    fun sendMouseScroll(deltaX: Float = 0f, deltaY: Float = 0f) {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return
            val cur = _state.value
            s.sendMouseWheel(cur.activeDisplayId, cur.cursorNormX, cur.cursorNormY, deltaX, deltaY)
        }
    }

    fun sendAndroidKeyCode(keyCode: Int, pressed: Boolean): Boolean {
        val hid = AndroidKeyToHidMapper.fromAndroidKeyCode(keyCode) ?: return false
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendKey(hid, pressed)
            return true
        }
    }

    fun sendText(text: String): Boolean {
        val s = synchronized(lock) { activeSessionLocked() } ?: return false
        val mapped = text.replace("\r\n", "\n").map { AndroidKeyToHidMapper.fromAsciiChar(it) }
        if (mapped.any { it == null }) {
            synchronized(lock) { activeSessionLocked()?.sendClipboardText(text) }
            return false
        }
        mapped.forEach { pair ->
            val (hid, shift) = pair!!
            synchronized(lock) {
                val active = activeSessionLocked() ?: return false
                if (shift) active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, true)
                active.sendKey(hid, true)
                active.sendKey(hid, false)
                if (shift) active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, false)
            }
        }
        return true
    }

    fun sendVirtualShortcut(name: String) {
        val seq = virtualShortcutHidSequence(name)
        if (seq.isEmpty()) return
        synchronized(lock) { activeSessionLocked()?.sendShortcutSequence(seq) }
    }

    fun selectDisplay(displayId: UInt) {
        synchronized(lock) {
            if (released) return
            val cur = _state.value
            val target = cur.displays.firstOrNull { it.displayId == displayId }
            val newW = target?.width?.toInt()?.coerceAtLeast(320) ?: cur.displayWidth
            val newH = target?.height?.toInt()?.coerceAtLeast(240) ?: cur.displayHeight
            _state.value = cur.copy(activeDisplayId = displayId, displayWidth = newW, displayHeight = newH)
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
            session?.updateQuality(qualityPreset, clamped.toUShort())
            _state.value = _state.value.copy(qualityPreset = qualityPreset, targetFps = clamped)
        }
    }

    fun requestKeyframe() {
        synchronized(lock) { session?.requestKeyframe(_state.value.activeDisplayId) }
    }

    private fun reconfigureSurfaceLocked(width: Int, height: Int, codec: String) {
        val surf = attachedSurface
        if (surf != null && surf.isValid) {
            decoder.attachSurface(surf, width, height, codec)
        }
    }
}

private class SpatialMediaCodecDecoder(
    private val onRequestKeyframe: () -> Unit,
) {
    companion object {
        private const val TAG = "SpatialAetherDecoder"
    }

    private val lock = Any()
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var currentMime: String = MediaFormat.MIMETYPE_VIDEO_AVC
    private var currentWidth: Int = 1920
    private var currentHeight: Int = 1080
    private var awaitingKeyframe: Boolean = true
    private var started: Boolean = false
    private val bufferInfo = MediaCodec.BufferInfo()

    fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String) {
        synchronized(lock) {
            surface = newSurface
            currentWidth = width.coerceAtLeast(320)
            currentHeight = height.coerceAtLeast(240)
            currentMime = mimeFor(codecName)
            releaseCodecLocked()
            if (newSurface != null && newSurface.isValid) {
                initCodecLocked(newSurface)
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
        synchronized(lock) { releaseCodecLocked() }
    }

    fun release() {
        synchronized(lock) {
            surface = null
            releaseCodecLocked()
        }
    }

    fun submitFrame(codecName: String, isKeyframe: Boolean, timestampUs: Long, annexB: ByteArray) {
        if (annexB.isEmpty()) return
        synchronized(lock) {
            val surf = surface ?: return
            if (!surf.isValid) return
            val targetMime = mimeFor(codecName)
            if (codec == null || targetMime != currentMime) {
                currentMime = targetMime
                releaseCodecLocked()
                initCodecLocked(surf)
            }
            val mc = codec ?: return
            if (!started) return
            if (awaitingKeyframe && !isKeyframe) return
            if (isKeyframe) awaitingKeyframe = false

            var needKeyframe = false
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
                initCodecLocked(surf)
                needKeyframe = true
            }
            if (needKeyframe) {
                onRequestKeyframe()
            }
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

    private fun initCodecLocked(surf: Surface) {
        try {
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
            Log.i(TAG, "Started decoder=${mc.name} mime=$currentMime (${currentWidth}x${currentHeight})")
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting decoder $currentMime: ${e.message}")
            releaseCodecLocked()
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
