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
import com.spatialworkbench.agentworkbench.streaming.AetherReconnectState
import com.spatialworkbench.agentworkbench.streaming.AetherTargetValidator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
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
 * The upstream 0.8.4 SDK leaves reconnect and codec-negotiation recovery to the workbench. This
 * slot separates a one-shot HEVC fallback from the normal bounded retry budget, and the decoder
 * returns [DecodeOutcome] to the slot without invoking any slot callback while holding its own
 * lock.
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
    fun setPreferAvcOnly(prefer: Boolean)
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
    override fun setPreferAvcOnly(prefer: Boolean) = inner.setPreferAvcOnly(prefer)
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

    // Bumped only on explicit connect/disconnect/release. Retry and fallback reconnect calls keep
    // the same connectEpoch so setting updates do not cancel an in-flight recovery.
    private var connectEpoch: Long = 0L
    private var currentGen: Long = 0L
    private var connectedGen: Long = 0L
    private var released: Boolean = false
    private var session: SpatialViewerSession? = null
    private var attachedSurface: Surface? = null
    private var lastTarget: AetherConnectTarget? = null
    private var reconnectJob: Job? = null
    private var manualDisconnect: Boolean = false
    private var reconnectAttempt: Int = 0
    private var forceH264Fallback: Boolean = false
    private var hevcFallbackAttempted: Boolean = false
    private var hevcFallbackPending: Boolean = false
    private var targetViewOnly: Boolean = false
    private var preferredDisplayId: UInt? = null
    private var pendingInitialDisplayId: UInt? = null
    private var privacyScreenOverride: Boolean? = null
    private var pendingPrivacyOverride: Boolean? = null
    private var pendingSelectDisplay: Boolean = false
    private val heldMouseButtons: MutableSet<String> = mutableSetOf()
    private val heldKeys: MutableSet<UShort> = mutableSetOf()

    private val _state = MutableStateFlow(AetherStreamState(slotId = slotId))
    val state: StateFlow<AetherStreamState> = _state.asStateFlow()

    /**
     * Remote clipboard text pushed by the host.
     *
     * API-only: no UI surface collects this flow and there is no clipboard control in WP-04. See
     * [AetherSpatialVideoSlotCapabilities] — exposing the SDK event is not a wired feature.
     */
    private val _clipboardEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val clipboardEvents: SharedFlow<String> = _clipboardEvents.asSharedFlow()

    private val _reconnectState = MutableStateFlow(AetherReconnectState())
    val reconnectState: StateFlow<AetherReconnectState> = _reconnectState.asStateFlow()

    fun attachSurface(surface: Surface) {
        synchronized(lock) {
            if (released) return
            val snap = _state.value
            attachedSurface = surface
            val decoderError = decoder.attachSurface(
                surface,
                snap.displayWidth,
                snap.displayHeight,
                effectiveCodec(snap.codec),
            )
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
            cancelReconnectLocked()
            manualDisconnect = false
            reconnectAttempt = 0
            hevcFallbackAttempted = false
            hevcFallbackPending = false
            forceH264Fallback = false
            targetViewOnly = target.viewOnly
            decoder.setPreferAvcOnly(false)
            val requestedTarget = normalizeTarget(target)
            val hostChanged = lastTarget?.hostId?.trim()
                ?.equals(requestedTarget.hostId.trim(), ignoreCase = true) == false
            if (hostChanged) preferredDisplayId = null
            val requestedInitial = requestedTarget.initialDisplayId ?: preferredDisplayId ?: _state.value.activeDisplayId
                .takeIf { active -> active != 0u && _state.value.displays.any { it.displayId == active } }
            pendingInitialDisplayId = requestedInitial
            pendingSelectDisplay = requestedInitial != null
            pendingPrivacyOverride = requestedTarget.privacyScreenOverride
            privacyScreenOverride = requestedTarget.privacyScreenOverride
            lastTarget = requestedTarget.copy(viewOnly = targetViewOnly)
            _reconnectState.value = AetherReconnectPolicy.idleState()
            connectEpoch
        }
        startConnection(epoch)
    }

    private fun normalizeTarget(target: AetherConnectTarget): AetherConnectTarget =
        target.copy(
            qualityPreset = AetherTargetValidator.normalizeQualityPreset(target.qualityPreset),
            targetFps = target.targetFps.coerceIn(15, 60),
        )

    private fun effectiveCodec(codec: String): String = if (forceH264Fallback) "h264" else codec

    private fun startConnection(expectedEpoch: Long) {
        val target: AetherConnectTarget
        val relayUrls: String
        val relayTokens: String
        val oldSession: SpatialViewerSession?
        val gen: Long
        synchronized(lock) {
            if (released || connectEpoch != expectedEpoch) return
            val latest = lastTarget ?: return
            target = latest.copy(viewOnly = targetViewOnly)
            relayUrls = target.effectiveRelayUrlSpec()
            relayTokens = target.effectiveRelayTokenSpec()
            oldSession = session
            cancelReconnectLocked()
            releaseHeldInputsLocked(oldSession)
            session = null
            currentGen += 1L
            gen = currentGen
            connectedGen = 0L
            decoder.resetCodec()
            if (privacyScreenOverride != null) {
                pendingPrivacyOverride = privacyScreenOverride
            }
            val prev = _state.value
            _state.value = AetherStreamState(
                slotId = slotId,
                hostId = target.hostId.trim(),
                connectionState = AetherConnectionState.CONNECTING,
                qualityPreset = target.qualityPreset,
                targetFps = target.targetFps,
                viewOnly = targetViewOnly,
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
                val initialId: UInt
                val shouldSelectDisplay: Boolean
                val replayPrivacyOverride: Boolean?
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    val latestTarget = lastTarget
                    val desiredInitial = pendingInitialDisplayId ?: latestTarget?.initialDisplayId
                    initialId = desiredInitial?.takeIf { requested ->
                        info.displays.any { it.displayId == requested }
                    } ?: info.displays.firstOrNull { it.isPrimary }?.displayId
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
                        lastError = _state.value.lastError.withoutDecoderError(),
                    )
                    connectedGen = gen
                    reconnectAttempt = 0
                    hevcFallbackPending = false
                    _reconnectState.value = AetherReconnectPolicy.idleState()
                    pendingInitialDisplayId = initialId
                    pendingSelectDisplay = desiredInitial != null && activeDisplay != null
                    if (pendingPrivacyOverride == null) {
                        pendingPrivacyOverride = latestTarget?.privacyScreenOverride
                    }
                    reconfigureSurfaceLocked(width, height, info.codec)
                    activeSession = session
                    shouldSelectDisplay = pendingSelectDisplay
                    replayPrivacyOverride = pendingPrivacyOverride
                    preferredDisplayId = initialId
                }
                activeSession?.let { opened ->
                    applyInitialSessionCommands(opened, gen, initialId, shouldSelectDisplay, replayPrivacyOverride)
                }
            }

            override fun onVideoFrame(frame: MobileEncodedFrame) {
                val outcome = synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    decoder.submitFrame(
                        codecName = frame.codec,
                        isKeyframe = frame.isKeyframe,
                        timestampUs = frame.timestampUs.toLong(),
                        annexB = frame.payload,
                    )
                }
                if (outcome.requestKeyframe) requestKeyframe(gen)
                outcome.error?.let { updateDecoderError(gen, it) }
                if (outcome.hevcFallbackRequested) {
                    triggerHevcFallback(
                        gen,
                        outcome.error ?: "HEVC hardware decoder unavailable; falling back to H.264",
                    )
                }
            }

            override fun onDisplaysUpdated(displays: List<MobileDisplayInfo>) {
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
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
                    preferredDisplayId = resolvedId
                    if (geometryChanged) {
                        reconfigureSurfaceLocked(newW, newH, cur.codec)
                        session?.requestKeyframe(resolvedId)
                    }
                }
            }

            override fun onTelemetry(telemetry: MobileTelemetry) {
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    _state.value = _state.value.copy(telemetry = telemetry)
                }
            }

            override fun onClipboardText(text: String) {
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    _clipboardEvents.tryEmit(text)
                }
            }

            override fun onPrivacyState(active: Boolean) {
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    _state.value = _state.value.copy(privacyActive = active)
                }
            }

            override fun onHostNotice(level: UByte, message: String) {
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    _state.value = _state.value.copy(hostNotice = message.ifBlank { null })
                }
            }

            override fun onDisconnected(reason: String) {
                val cleanReason = reason.ifBlank { "Connection lost" }
                var epochToRetry = 0L
                val old = synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return
                    epochToRetry = connectEpoch
                    val s = session
                    releaseHeldInputsLocked(s)
                    currentGen += 1L
                    session = null
                    connectedGen = 0L
                    pendingPrivacyOverride = null
                    decoder.resetCodec()
                    _state.value = _state.value.copy(
                        connectionState = AetherConnectionState.DISCONNECTED,
                        telemetry = null,
                        lastError = cleanReason,
                    )
                    s
                }
                old?.let {
                    runCatching { it.disconnect() }
                    runCatching { it.close() }
                }
                scheduleReconnect(epochToRetry, cleanReason)
            }
        }

        scope.launch {
            if (synchronized(lock) { released || currentGen != gen || connectEpoch != expectedEpoch }) return@launch
            try {
                val opened = viewerCore.connectViewer(
                    hostId = target.hostId.trim(),
                    directAddr = target.directAddr.trim(),
                    relayUrl = relayUrls,
                    relayToken = relayTokens,
                    qualityPreset = target.qualityPreset,
                    targetFps = target.targetFps.toUShort(),
                    viewOnly = targetViewOnly,
                    callback = callback,
                )
                var stale = false
                var replayDisplayId: UInt? = null
                var replaySelect = false
                var replayPrivacy: Boolean? = null
                synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) {
                        stale = true
                    } else {
                        session = opened
                        val curState = _state.value
                        if (curState.viewOnly != target.viewOnly) {
                            runCatching { opened.setViewOnly(curState.viewOnly) }
                        }
                        if (curState.qualityPreset != target.qualityPreset ||
                            curState.targetFps != target.targetFps
                        ) {
                            runCatching {
                                opened.updateQuality(curState.qualityPreset, curState.targetFps.toUShort())
                            }
                        }
                        if (connectedGen == gen && pendingInitialDisplayId != null) {
                            replayDisplayId = pendingInitialDisplayId
                            replaySelect = pendingSelectDisplay
                            replayPrivacy = pendingPrivacyOverride
                        }
                    }
                }
                if (stale) {
                    runCatching { opened.disconnect() }
                    runCatching { opened.close() }
                    return@launch
                }
                val replayId = replayDisplayId
                if (replayId != null) {
                    applyInitialSessionCommands(
                        opened,
                        gen,
                        replayId,
                        replaySelect,
                        replayPrivacy,
                    )
                }
            } catch (e: Exception) {
                val reason = e.message ?: "Failed to connect AetherDesk host"
                var epochToRetry = 0L
                val old = synchronized(lock) {
                    if (released || currentGen != gen || connectEpoch != expectedEpoch) return@launch
                    epochToRetry = connectEpoch
                    val s = session
                    releaseHeldInputsLocked(s)
                    currentGen += 1L
                    session = null
                    connectedGen = 0L
                    pendingPrivacyOverride = null
                    decoder.resetCodec()
                    _state.value = _state.value.copy(
                        connectionState = AetherConnectionState.ERROR,
                        telemetry = null,
                        lastError = reason,
                    )
                    s
                }
                old?.let {
                    runCatching { it.disconnect() }
                    runCatching { it.close() }
                }
                scheduleReconnect(epochToRetry, reason)
            }
        }
    }

    private fun triggerHevcFallback(gen: Long, reason: String) {
        var oldSession: SpatialViewerSession? = null
        var shouldReconnect = false
        var fallbackEpoch = 0L
        var fallbackGen = 0L
        synchronized(lock) {
            if (released || currentGen != gen) return
            fallbackEpoch = connectEpoch
            if (!hevcFallbackAttempted) {
                hevcFallbackAttempted = true
                hevcFallbackPending = true
                forceH264Fallback = true
                decoder.setPreferAvcOnly(true)
                cancelReconnectLocked()
                releaseHeldInputsLocked()
                currentGen += 1L
                fallbackGen = currentGen
                oldSession = session
                session = null
                connectedGen = 0L
                decoder.resetCodec()
                _state.value = _state.value.copy(
                    connectionState = AetherConnectionState.DISCONNECTED,
                    telemetry = null,
                    lastError = reason,
                )
                _reconnectState.value = AetherReconnectPolicy.idleState(reason)
                shouldReconnect = true
            } else {
                hevcFallbackPending = false
                cancelReconnectLocked()
                val terminalError = hevcFallbackTerminalError(reason)
                releaseHeldInputsLocked()
                currentGen += 1L
                connectedGen = 0L
                oldSession = session
                session = null
                pendingInitialDisplayId = null
                pendingSelectDisplay = false
                pendingPrivacyOverride = null
                decoder.resetCodec()
                _state.value = _state.value.copy(
                    connectionState = AetherConnectionState.ERROR,
                    telemetry = null,
                    lastError = terminalError,
                )
                _reconnectState.value = AetherReconnectPolicy.exhaustedState(terminalError)
            }
        }
        oldSession?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        if (!shouldReconnect) return
        scope.launch {
            // A zero-delay suspension point lets callers/tests supersede this fallback with an
            // explicit connect(); production still resumes immediately.
            delayFn(0L)
            val canReconnect = synchronized(lock) {
                if (released || manualDisconnect || connectEpoch != fallbackEpoch || currentGen != fallbackGen) {
                    false
                } else {
                    hevcFallbackPending = false
                    true
                }
            }
            if (canReconnect) {
                startConnection(fallbackEpoch)
            }
        }
    }

    private fun scheduleReconnect(expectedEpoch: Long, reason: String) {
        val (generation, delayMs) = synchronized(lock) {
            if (released || manualDisconnect || connectEpoch != expectedEpoch || lastTarget == null) return
            if (reconnectAttempt >= AetherReconnectPolicy.MAX_ATTEMPTS) {
                _reconnectState.value = AetherReconnectPolicy.exhaustedState(reason)
                _state.value = _state.value.copy(
                    connectionState = AetherConnectionState.ERROR,
                    telemetry = null,
                    lastError = reason,
                )
                return
            }
            val attemptToRun = AetherReconnectPolicy.nextAttempt(reconnectAttempt, manualDisconnect) ?: return
            reconnectAttempt = attemptToRun
            _reconnectState.value = AetherReconnectPolicy.retryingState(attemptToRun, reason)
            currentGen to AetherReconnectPolicy.delayMsForAttempt(attemptToRun - 1)
        }
        synchronized(lock) {
            if (released || manualDisconnect || connectEpoch != expectedEpoch) return
            cancelReconnectLocked()
            reconnectJob = scope.launch {
                delayFn(delayMs)
                val canReconnect = synchronized(lock) {
                    if (released || manualDisconnect || connectEpoch != expectedEpoch ||
                        currentGen != generation || lastTarget == null
                    ) {
                        false
                    } else {
                        reconnectJob = null
                        true
                    }
                }
                if (canReconnect) startConnection(expectedEpoch)
            }
        }
    }

    private fun updateDecoderError(gen: Long, message: String) {
        synchronized(lock) {
            if (released || currentGen != gen) return
            _state.value = _state.value.copy(lastError = message)
        }
    }

    private fun requestKeyframe(gen: Long) {
        synchronized(lock) {
            if (!released && currentGen == gen) {
                session?.requestKeyframe(_state.value.activeDisplayId)
            }
        }
    }

    private fun hevcFallbackTerminalError(reason: String): String =
        "HEVC decoder fallback failed: AetherDesk SDK 0.8.4 has no codec negotiation " +
            "parameter, so the host could not be forced to H.264 ($reason)"

    private fun cancelReconnectLocked() {
        reconnectJob?.cancel()
        reconnectJob = null
    }

    fun disconnect() {
        val old = synchronized(lock) {
            if (released) return
            connectEpoch += 1L
            manualDisconnect = true
            cancelReconnectLocked()
            reconnectAttempt = 0
            hevcFallbackPending = false
            val s = session
            releaseHeldInputsLocked(s)
            currentGen += 1L
            connectedGen = 0L
            session = null
            pendingInitialDisplayId = null
            pendingSelectDisplay = false
            pendingPrivacyOverride = null
            decoder.resetCodec()
            _reconnectState.value = AetherReconnectPolicy.idleState()
            _state.value = _state.value.copy(
                connectionState = AetherConnectionState.DISCONNECTED,
                telemetry = null,
                lastError = null,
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
            manualDisconnect = true
            cancelReconnectLocked()
            val s = session
            releaseHeldInputsLocked(s)
            currentGen += 1L
            connectedGen = 0L
            attachedSurface = null
            session = null
            pendingInitialDisplayId = null
            pendingSelectDisplay = false
            pendingPrivacyOverride = null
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
        session?.takeIf { connectedGen == currentGen && !targetViewOnly }

    private fun releaseHeldInputsLocked(sessionOverride: SpatialViewerSession? = null) {
        val s = sessionOverride ?: session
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
            val s = activeSessionLocked() ?: session ?: return
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            runCatching {
                s.sendMouseButton(_state.value.activeDisplayId, x, y, button.wireValue, false)
            }
        }
    }

    fun sendPointerMove(normX: Float, normY: Float): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendPointerMove(_state.value.activeDisplayId, x, y, 0, 0)
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
            return true
        }
    }

    fun sendMouseButton(
        normX: Float,
        normY: Float,
        button: AetherMouseButton = AetherMouseButton.LEFT,
        pressed: Boolean,
    ): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            val display = _state.value.activeDisplayId
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            s.sendMouseButton(display, x, y, button.wireValue, pressed)
            if (pressed) heldMouseButtons += button.wireValue else heldMouseButtons -= button.wireValue
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
            return true
        }
    }

    fun sendMouseClick(
        normX: Float,
        normY: Float,
        button: AetherMouseButton = AetherMouseButton.LEFT,
    ): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            val display = _state.value.activeDisplayId
            val x = normX.coerceIn(0f, 1f)
            val y = normY.coerceIn(0f, 1f)
            var sent = false
            try {
                s.sendMouseButton(display, x, y, button.wireValue, true)
                heldMouseButtons += button.wireValue
                if (activeSessionLocked() !== s) return false
                s.sendMouseButton(display, x, y, button.wireValue, false)
                heldMouseButtons -= button.wireValue
                sent = true
            } finally {
                if (heldMouseButtons.remove(button.wireValue)) {
                    runCatching { s.sendMouseButton(display, x, y, button.wireValue, false) }
                }
            }
            _state.value = _state.value.copy(cursorNormX = x, cursorNormY = y)
            return sent
        }
    }

    fun sendMouseScroll(
        deltaX: Float = 0f,
        deltaY: Float = 0f,
        normX: Float = _state.value.cursorNormX,
        normY: Float = _state.value.cursorNormY,
    ): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendMouseWheel(
                _state.value.activeDisplayId,
                normX.coerceIn(0f, 1f),
                normY.coerceIn(0f, 1f),
                deltaX,
                deltaY,
            )
            return true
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
                        shiftDown = true
                        active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, true)
                        heldKeys += AndroidKeyToHidMapper.HID_LEFT_SHIFT
                    }
                    if (activeSessionLocked() !== s) return false
                    keyDown = true
                    active.sendKey(hid, true)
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
                    if (keyDown) {
                        heldKeys -= hid
                        runCatching { active.sendKey(hid, false) }
                    }
                    if (shiftDown) {
                        heldKeys -= AndroidKeyToHidMapper.HID_LEFT_SHIFT
                        runCatching { active.sendKey(AndroidKeyToHidMapper.HID_LEFT_SHIFT, false) }
                    }
                }
            }
        }
        return true
    }

    fun sendVirtualShortcut(name: String): Boolean {
        val seq = virtualShortcutHidSequence(name)
        if (seq.isEmpty()) return false
        val s = synchronized(lock) { activeSessionLocked() } ?: return false
        synchronized(lock) {
            if (activeSessionLocked() !== s) return false
            s.sendShortcutSequence(seq)
            return true
        }
    }

    fun sendSystemShortcut(name: String): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendSystemShortcut(name)
            return true
        }
    }

    /**
     * API-only: no UI control calls this. [sendText] falls back to the SDK clipboard call only for
     * characters that cannot be mapped to HID usages; that internal fallback is not a clipboard
     * feature and must not be presented as one.
     */
    fun sendClipboardText(text: String): Boolean {
        if (text.isEmpty()) return false
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendClipboardText(text)
            return true
        }
    }

    /** API-only: no UI control calls this; host power actions are not wired in WP-04. */
    fun sendPowerAction(action: String): Boolean {
        synchronized(lock) {
            val s = activeSessionLocked() ?: return false
            s.sendPowerAction(action)
            return true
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
            preferredDisplayId = displayId
            lastTarget = lastTarget?.copy(initialDisplayId = displayId)
            if (newW != cur.displayWidth || newH != cur.displayHeight) {
                reconfigureSurfaceLocked(newW, newH, cur.codec)
            }
            session?.selectDisplay(displayId)
        }
    }

    fun updateQuality(qualityPreset: String, targetFps: Int) {
        val normalized = AetherTargetValidator.normalizeQualityPreset(qualityPreset)
        val clamped = targetFps.coerceIn(15, 60)
        synchronized(lock) {
            if (released) return
            lastTarget = lastTarget?.copy(
                qualityPreset = normalized,
                targetFps = clamped,
                viewOnly = targetViewOnly,
            )
            session?.updateQuality(normalized, clamped.toUShort())
            _state.value = _state.value.copy(qualityPreset = normalized, targetFps = clamped)
        }
    }

    /**
     * API-only: no UI control calls this. [connect] honors `AetherConnectTarget.viewOnly`, which
     * every current UI caller leaves at its default `false`, so the stream surface is never
     * read-only from the UI.
     */
    fun setViewOnly(viewOnly: Boolean) {
        synchronized(lock) {
            if (released) return
            targetViewOnly = viewOnly
            if (viewOnly) releaseHeldInputsLocked()
            lastTarget = lastTarget?.copy(viewOnly = targetViewOnly)
            session?.setViewOnly(targetViewOnly)
            _state.value = _state.value.copy(viewOnly = targetViewOnly)
        }
    }

    /**
     * Tracks canvas focus without turning this slot into view-only mode. Losing focus releases
     * held remote keys/buttons; hand-laser and ACP input remain usable regardless of focus.
     */
    fun setFocusActive(active: Boolean) {
        synchronized(lock) {
            if (released) return
            if (active) {
                session?.setViewOnly(targetViewOnly)
            } else {
                releaseHeldInputsLocked()
            }
        }
    }

    /**
     * API-only: no UI control calls this. The resulting [AetherStreamState.privacyActive] value is
     * only observable state; observing it does not wire the privacy screen.
     */
    fun setPrivacyScreen(enabled: Boolean) {
        synchronized(lock) {
            if (released) return
            privacyScreenOverride = enabled
            pendingPrivacyOverride = enabled
            lastTarget = lastTarget?.copy(privacyScreenOverride = enabled)
            session?.setPrivacyScreen(enabled)
        }
    }

    fun requestKeyframe() {
        synchronized(lock) { session?.requestKeyframe(_state.value.activeDisplayId) }
    }

    private fun applyInitialSessionCommands(
        activeSession: SpatialViewerSession,
        gen: Long,
        displayId: UInt,
        shouldSelectDisplay: Boolean,
        privacyOverride: Boolean?,
    ) {
        synchronized(lock) {
            if (released || session !== activeSession || currentGen != gen) return
            if (shouldSelectDisplay) {
                runCatching { activeSession.selectDisplay(displayId) }
                    .onSuccess { pendingSelectDisplay = false }
            }
            if (released || session !== activeSession || currentGen != gen) return
            if (privacyOverride != null) {
                runCatching { activeSession.setPrivacyScreen(privacyOverride) }
                    .onSuccess { if (pendingPrivacyOverride == privacyOverride) pendingPrivacyOverride = null }
            }
            if (released || session !== activeSession || currentGen != gen) return
            runCatching { activeSession.requestKeyframe(displayId) }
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

    private fun reconfigureSurfaceLocked(width: Int, height: Int, codec: String) {
        val surf = attachedSurface
        if (surf != null && surf.isValid) {
            val error = decoder.attachSurface(surf, width, height, effectiveCodec(codec))
            _state.value = _state.value.copy(
                lastError = error ?: _state.value.lastError.withoutDecoderError(),
            )
        }
    }
}

private fun String?.withoutDecoderError(): String? =
    this?.takeUnless { it.startsWith("Video decoder unavailable for ") }

internal data class DecodeOutcome(
    val requestKeyframe: Boolean = false,
    val hevcFallbackRequested: Boolean = false,
    val error: String? = null,
)

/**
 * Honest UI wiring state of an AetherDesk SDK 0.8.4 capability exposed by [AetherSpatialVideoSlot].
 */
internal enum class AetherSdkCapabilityWiring(val wireId: String) {
    /** A UI surface in this app really calls the capability. */
    WIRED_IN_UI("wired-in-ui"),

    /** The SDK call exists on the slot but no UI surface calls it. */
    API_ONLY_NOT_WIRED("api-only-not-wired"),
}

/**
 * One declared capability of [AetherSpatialVideoSlot] together with its real wiring state.
 *
 * This is a statement of fact about this repository, not a feature flag: it never enables,
 * disables or proxies an SDK call.
 */
internal data class AetherSdkCapabilityStatus(
    val id: String,
    val sdkApi: String,
    val wiring: AetherSdkCapabilityWiring,
    val note: String,
) {
    init {
        require(id.isNotBlank()) { "Capability id must not be blank" }
        require(sdkApi.isNotBlank()) { "Capability sdkApi must not be blank" }
        require(note.isNotBlank()) { "Capability note must not be blank" }
    }

    val isApiOnly: Boolean
        get() = wiring == AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED
}

/**
 * WP-04 wiring ledger for the AetherDesk SDK 0.8.4 viewer capabilities.
 *
 * WP-00 decision 7 and the alignment plan forbid treating an exposed SDK API as a wired feature.
 * Every capability below therefore records whether a UI surface actually calls it; the four
 * capabilities that no UI surface calls are declared
 * [AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED] and any UI that pre-wires them must render
 * [API_ONLY_UI_LABEL_ZH] / [API_ONLY_UI_LABEL_EN].
 *
 * The wiring state was read from the WP-04 stream surfaces only
 * (`StreamSurfaceWindow.kt`, `EmbeddedCockpitDecks.kt`); no Host or SDK capability is invented here.
 */
internal object AetherSpatialVideoSlotCapabilities {
    const val API_ONLY_UI_LABEL_ZH = "仅 UI 预接线 / API-only 未接线"
    const val API_ONLY_UI_LABEL_EN = "UI pre-wiring only / API-only, not wired"

    const val POINTER_AND_KEYBOARD = "pointerAndKeyboard"
    const val QUALITY_AND_FPS = "qualityAndFps"
    const val DISPLAY_SELECTION = "displaySelection"
    const val KEYFRAME_REQUEST = "keyframeRequest"
    const val CLIPBOARD = "clipboard"
    const val PRIVACY_SCREEN = "privacyScreen"
    const val VIEW_ONLY = "viewOnly"
    const val POWER = "power"

    val entries: List<AetherSdkCapabilityStatus> = listOf(
        AetherSdkCapabilityStatus(
            id = POINTER_AND_KEYBOARD,
            sdkApi = "sendPointerMove/sendMouseButton/sendMouseScroll/sendAndroidKeyCode/sendText/sendVirtualShortcut",
            wiring = AetherSdkCapabilityWiring.WIRED_IN_UI,
            note = "Both stream surfaces forward pointer, key and shortcut input to the remote host.",
        ),
        AetherSdkCapabilityStatus(
            id = QUALITY_AND_FPS,
            sdkApi = "updateQuality",
            wiring = AetherSdkCapabilityWiring.WIRED_IN_UI,
            note = "Both stream surfaces expose the quality preset segmented control.",
        ),
        AetherSdkCapabilityStatus(
            id = DISPLAY_SELECTION,
            sdkApi = "selectDisplay",
            wiring = AetherSdkCapabilityWiring.WIRED_IN_UI,
            note = "StreamSurfaceWindow exposes one button per host display.",
        ),
        AetherSdkCapabilityStatus(
            id = KEYFRAME_REQUEST,
            sdkApi = "requestKeyframe",
            wiring = AetherSdkCapabilityWiring.WIRED_IN_UI,
            note = "Both stream surfaces expose an IDR/keyframe button.",
        ),
        AetherSdkCapabilityStatus(
            id = CLIPBOARD,
            sdkApi = "sendClipboardText/clipboardEvents",
            wiring = AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED,
            note = "No clipboard UI and no clipboardEvents collector; sendText only falls back to " +
                "the SDK clipboard call for characters without a HID mapping.",
        ),
        AetherSdkCapabilityStatus(
            id = PRIVACY_SCREEN,
            sdkApi = "setPrivacyScreen/privacyActive",
            wiring = AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED,
            note = "No UI control calls setPrivacyScreen; privacyActive is observed as state only.",
        ),
        AetherSdkCapabilityStatus(
            id = VIEW_ONLY,
            sdkApi = "setViewOnly/viewOnly",
            wiring = AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED,
            note = "No UI control calls setViewOnly and no UI passes viewOnly = true to connect().",
        ),
        AetherSdkCapabilityStatus(
            id = POWER,
            sdkApi = "sendPowerAction",
            wiring = AetherSdkCapabilityWiring.API_ONLY_NOT_WIRED,
            note = "No UI control calls sendPowerAction; host power actions are not offered.",
        ),
    )

    val apiOnlyIds: List<String> = entries.filter { it.isApiOnly }.map { it.id }

    fun statusFor(id: String): AetherSdkCapabilityStatus? = entries.firstOrNull { it.id == id }

    fun requireStatus(id: String): AetherSdkCapabilityStatus =
        statusFor(id) ?: error("Unknown AetherDesk SDK capability: $id")
}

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
    private var preferAvcOnly: Boolean = false
    private var hevcRejected: Boolean = false
    private val bufferInfo = MediaCodec.BufferInfo()

    fun attachSurface(newSurface: Surface?, width: Int, height: Int, codecName: String): String? =
        synchronized(lock) {
            surface = newSurface
            currentWidth = width.coerceAtLeast(320)
            currentHeight = height.coerceAtLeast(240)
            currentMime = if (preferAvcOnly) MediaFormat.MIMETYPE_VIDEO_AVC else mimeFor(codecName)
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

    fun setPreferAvcOnly(prefer: Boolean) {
        synchronized(lock) {
            preferAvcOnly = prefer
            hevcRejected = false
            if (prefer && currentMime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
                releaseCodecLocked()
            }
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
            if (targetMime == MediaFormat.MIMETYPE_VIDEO_HEVC && preferAvcOnly) {
                val requestFallback = !hevcRejected
                if (requestFallback) {
                    hevcRejected = true
                }
                return DecodeOutcome(
                    hevcFallbackRequested = requestFallback,
                    error = "HEVC stream received after H.264 fallback",
                )
            }
            if (codec == null || targetMime != currentMime) {
                currentMime = targetMime
                releaseCodecLocked()
                val now = android.os.SystemClock.elapsedRealtime()
                if (lastInitFailureMime == targetMime &&
                    now - lastInitFailureAtMs in 0 until INIT_RETRY_COOLDOWN_MS
                ) {
                    return DecodeOutcome(
                        hevcFallbackRequested = targetMime == MediaFormat.MIMETYPE_VIDEO_HEVC,
                        error = lastInitFailureError,
                    )
                }
                val initError = initCodecLocked(surf)
                if (initError != null) {
                    return DecodeOutcome(
                        hevcFallbackRequested = targetMime == MediaFormat.MIMETYPE_VIDEO_HEVC,
                        error = initError,
                    )
                }
            }
            val mc = codec ?: return DecodeOutcome()
            if (!started) return DecodeOutcome()
            if (awaitingKeyframe && !isKeyframe) return DecodeOutcome()
            if (isKeyframe) awaitingKeyframe = false

            var needKeyframe = false
            var error: String? = null
            var hevcFailure = false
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
                hevcFailure = currentMime == MediaFormat.MIMETYPE_VIDEO_HEVC
                val decodeError = "Video decoder failed for $currentMime: " +
                    (e.message ?: e.javaClass.simpleName)
                releaseCodecLocked()
                val reinitError = initCodecLocked(surf)
                error = reinitError ?: decodeError
                if (currentMime == MediaFormat.MIMETYPE_VIDEO_HEVC && reinitError != null) {
                    hevcFailure = true
                }
                needKeyframe = true
            }
            if (error == null && started) {
                lastInitFailureAtMs = Long.MIN_VALUE
                lastInitFailureMime = null
                lastInitFailureError = null
            }
            DecodeOutcome(
                requestKeyframe = needKeyframe,
                hevcFallbackRequested = hevcFailure,
                error = error,
            )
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
            val message = "Video decoder unavailable for $currentMime: " +
                (e.message ?: e.javaClass.simpleName)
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
