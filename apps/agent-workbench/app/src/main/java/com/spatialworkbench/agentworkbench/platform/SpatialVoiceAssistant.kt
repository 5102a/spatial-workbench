package com.spatialworkbench.agentworkbench.platform

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class VoiceAssistantPhase {
    IDLE,
    WAKE_STANDBY,
    LISTENING,
    TRANSCRIBING,
    SPEAKING,
    ERROR,
}

data class VoiceAssistantUiState(
    val phase: VoiceAssistantPhase = VoiceAssistantPhase.IDLE,
    val partialTranscript: String = "",
    val lastFinalTranscript: String = "",
    val lastWakePhrase: String = "",
    val rmsLevel: Float = 0f,
    val hasMicPermission: Boolean = false,
    val systemSttAvailable: Boolean = false,
    val systemTtsReady: Boolean = false,
    val onDeviceVoiceReady: Boolean = false,
    val onDeviceVoiceStatus: String = "",
    val lastError: String? = null,
)

/**
 * Dual-backend Spatial Voice Assistant pipeline for Pico Space Pro:
 * 1. Default (`SYSTEM_QUALCOMM`): binds to Pico Space Pro's built-in DSP-accelerated
 *    `QualcommSpeechService` (`SpeechRecognizer` + `TextToSpeech`) for zero-config voice control.
 * 2. Optional (`OPENAI_API`): captures 16kHz PCM16 via `AudioRecord`, encodes WAV in-memory,
 *    and calls OpenAI-compatible `/audio/transcriptions` (Whisper) and `/audio/speech` (TTS)
 *    with automatic fallback to system TTS.
 */
class SpatialVoiceAssistant(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(VoiceAssistantUiState())
    val state: StateFlow<VoiceAssistantUiState> = _state.asStateFlow()

    private enum class RecognitionMode {
        NONE,
        STANDBY,
        ACTIVE,
    }

    private val onDeviceEngine = OnDeviceSherpaVoiceEngine(appContext)
    private val audioTrackLock = Any()
    @Volatile
    private var activeAudioTrack: AudioTrack? = null
    @Volatile
    private var activePlaybackRms: Float = 0f
    @Volatile
    private var ttsPlaybackStartedAtMs: Long = 0L
    @Volatile
    private var duplexHardwareAec: Boolean = false
    @Volatile
    private var onBargeInCallback: (() -> Unit)? = null
    @Volatile
    private var onFuzzyWakeDecisionCallback: ((transcript: String, wakeWords: String) -> WakeWordMatch?)? = null
    @Volatile
    private var duplexThread: Thread? = null
    private val duplexLoopActive = AtomicBoolean(false)
    private val duplexStopRequested = AtomicBoolean(false)
    private val duplexActiveListen = AtomicBoolean(false)
    private val duplexFinishListenNow = AtomicBoolean(false)
    private val sessionActive = AtomicBoolean(false)
    @Volatile
    private var duplexActiveListenDeadlineMs: Long = 0L
    @Volatile
    private var sessionIdleDeadlineMs: Long = 0L
    @Volatile
    private var followUpWindowUntilMs: Long = 0L

    @Volatile
    private var recognizer: SpeechRecognizer? = null
    @Volatile
    private var recognitionMode: RecognitionMode = RecognitionMode.NONE
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var mediaPlayer: MediaPlayer? = null
    @Volatile
    private var activeTtsTempFile: File? = null
    @Volatile
    private var onFinalTranscriptCallback: ((String) -> Unit)? = null
    @Volatile
    private var onWakeOnlyCallback: (() -> Unit)? = null
    @Volatile
    private var onWakeCommandCallback: ((String) -> Unit)? = null
    @Volatile
    private var activeLocaleIsZh: Boolean = true
    @Volatile
    private var wakeStandbyDesired: Boolean = false
    @Volatile
    private var foregroundActive: Boolean = false
    @Volatile
    private var wakeWordsRaw: String = WakeWordMatcher.DEFAULT_WAKE_WORDS
    @Volatile
    private var standbyLocaleTag: String = "zh-CN"
    @Volatile
    private var standbySettings: AgentRuntimeSettings = AgentRuntimeSettings()
    @Volatile
    private var pendingPostTtsAction: (() -> Unit)? = null
    @Volatile
    private var vadStandbyThread: Thread? = null
    private var consecutiveStandbyErrors: Int = 0
    private var standbyRetryRunnable: Runnable? = null
    private var wakeGreetingFallbackRunnable: Runnable? = null
    private var recognitionGen: Long = 0L

    // Separate busy (recording+upload), stop (finish capture & upload), and cancel (discard audio).
    private val apiPipelineBusy = AtomicBoolean(false)
    private val apiRecordingActive = AtomicBoolean(false)
    private val apiRecordingCanceled = AtomicBoolean(false)
    private val vadStandbyActive = AtomicBoolean(false)
    private val vadStandbyStopRequested = AtomicBoolean(false)
    private val agentBusy = AtomicBoolean(false)
    private val ttsActive = AtomicBoolean(false)
    private val ttsGeneration = AtomicLong(0L)

    init {
        refreshCapabilities()
        initSystemTts()
        if (onDeviceEngine.isRuntimeAvailable() && onDeviceEngine.hasBundledModels()) {
            initOnDeviceEngineAsync()
        } else {
            _state.update { it.copy(onDeviceVoiceReady = false, onDeviceVoiceStatus = "未内置离线模型（使用 Windows 语音桥）") }
        }
    }

    private fun usesDuplexMode(settings: AgentRuntimeSettings): Boolean =
        settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED ||
            (settings.voiceEngineMode == VoiceEngineMode.OPENAI_API && settings.effectiveVoiceBaseUrl().isNotBlank())

    private fun initOnDeviceEngineAsync() {
        ioScope.launch {
            _state.update { it.copy(onDeviceVoiceStatus = "正在初始化片上离线语音模型…") }
            val readiness = onDeviceEngine.ensureInitialized()
            _state.update {
                it.copy(
                    onDeviceVoiceReady = readiness.ready,
                    onDeviceVoiceStatus = readiness.statusMessage,
                )
            }
            if (readiness.ready) {
                mainHandler.post { scheduleStandbyIfEligibleLocked(delayMs = 250L) }
            }
        }
    }

    fun refreshCapabilities() {
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val sttAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(appContext)
        }.getOrDefault(false)
        _state.update {
            it.copy(
                hasMicPermission = granted,
                systemSttAvailable = sttAvailable,
            )
        }
    }

    private fun initSystemTts() {
        mainHandler.post {
            runCatching {
                tts = TextToSpeech(appContext) { status ->
                    val ready = status == TextToSpeech.SUCCESS
                    if (ready) {
                        tts?.language = Locale.getDefault()
                        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            private fun parseGen(utteranceId: String?): Long =
                                utteranceId?.removePrefix("spatial-")?.toLongOrNull() ?: -1L

                            override fun onStart(utteranceId: String?) {
                                val gen = parseGen(utteranceId)
                                mainHandler.post {
                                    if (gen == ttsGeneration.get()) {
                                        pauseStandbyLocked()
                                        _state.update { it.copy(phase = VoiceAssistantPhase.SPEAKING) }
                                    }
                                }
                            }

                            override fun onDone(utteranceId: String?) {
                                val gen = parseGen(utteranceId)
                                mainHandler.post { onTtsFinishedLocked(gen) }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                val gen = parseGen(utteranceId)
                                mainHandler.post { onTtsFinishedLocked(gen) }
                            }
                        })
                    }
                    _state.update { it.copy(systemTtsReady = ready) }
                }
            }.onFailure { err ->
                Log.w(TAG, "System TTS init failed: ${err.message}")
            }
        }
    }

    fun configureWakeStandby(
        settings: AgentRuntimeSettings,
        localeTag: String,
        onWakeOnly: () -> Unit,
        onWakeCommand: (String) -> Unit,
        onBargeIn: () -> Unit = {},
        onFuzzyWakeDecision: ((transcript: String, wakeWords: String) -> WakeWordMatch?)? = null,
    ) {
        val prevMode = standbySettings.voiceEngineMode
        val prevUrl = standbySettings.effectiveVoiceBaseUrl()
        standbySettings = settings
        wakeStandbyDesired = settings.wakeWordEnabled
        wakeWordsRaw = settings.wakeWords.ifBlank { WakeWordMatcher.DEFAULT_WAKE_WORDS }
        standbyLocaleTag = localeTag
        activeLocaleIsZh = localeTag.startsWith("zh", ignoreCase = true)
        onWakeOnlyCallback = onWakeOnly
        onWakeCommandCallback = onWakeCommand
        onBargeInCallback = onBargeIn
        onFuzzyWakeDecisionCallback = onFuzzyWakeDecision
        refreshCapabilities()
        mainHandler.post {
            if (prevMode != settings.voiceEngineMode || prevUrl != settings.effectiveVoiceBaseUrl()) {
                pauseStandbyLocked()
            }
            if (!settings.wakeWordEnabled && !usesDuplexMode(settings)) {
                pauseStandbyLocked()
            } else {
                scheduleStandbyIfEligibleLocked(delayMs = 300L)
            }
        }
    }

    fun setForegroundActive(active: Boolean) {
        foregroundActive = active
        mainHandler.post {
            if (active) {
                refreshCapabilities()
                scheduleStandbyIfEligibleLocked(delayMs = 450L)
            } else {
                pauseStandbyLocked()
            }
        }
    }

    fun setAgentBusy(busy: Boolean) {
        agentBusy.set(busy)
        if (usesDuplexMode(standbySettings)) {
            // Keep the duplex loop running during agent turns so the user can barge in anytime.
            if (!busy) {
                mainHandler.post { scheduleStandbyIfEligibleLocked(delayMs = 250L) }
            }
            return
        }
        mainHandler.post {
            if (busy) {
                pauseStandbyLocked()
            } else {
                scheduleStandbyIfEligibleLocked(delayMs = 450L)
            }
        }
    }

    fun resumeWakeStandbyIfEligible() {
        mainHandler.post {
            scheduleStandbyIfEligibleLocked(delayMs = 450L)
        }
    }

    fun speakWakeGreetingAndListen(
        greeting: String,
        settings: AgentRuntimeSettings,
        localeTag: String,
        onTranscript: (String) -> Unit,
    ) {
        activeLocaleIsZh = localeTag.startsWith("zh", ignoreCase = true)
        val canUseOnDeviceTts = settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED &&
            onDeviceEngine.readiness.ttsReady
        val canUseApiTts = canUseOpenAiTts(settings)
        if (!settings.ttsReplyEnabled || (!canUseOnDeviceTts && !canUseApiTts && !_state.value.systemTtsReady)) {
            startListening(settings, localeTag, onTranscript)
            return
        }
        onFinalTranscriptCallback = onTranscript
        mainHandler.post {
            if (!usesDuplexMode(settings)) {
                pauseStandbyLocked()
            }
            cancelWakeGreetingFallbackLocked()
            pendingPostTtsAction = {
                startListening(settings, localeTag, onTranscript)
            }
            val fallback = Runnable {
                val action = pendingPostTtsAction
                pendingPostTtsAction = null
                action?.invoke()
            }
            wakeGreetingFallbackRunnable = fallback
            mainHandler.postDelayed(fallback, 4_000L)
        }
        speakSummary(greeting, settings, localeTag, clearPostTtsAction = false)
    }

    private fun canUseOpenAiTts(settings: AgentRuntimeSettings): Boolean {
        if (settings.voiceEngineMode != VoiceEngineMode.OPENAI_API) return false
        val base = settings.effectiveVoiceBaseUrl()
        if (base.isBlank()) return false
        return settings.effectiveVoiceApiKey().isNotBlank() ||
            WakeWordMatcher.extractLocalLoopbackPort(base) != null
    }

    fun isSessionActive(): Boolean = sessionActive.get()

    fun activateSessionWindow() {
        val deadline = System.currentTimeMillis() + SESSION_IDLE_TIMEOUT_MS
        sessionIdleDeadlineMs = deadline
        duplexActiveListenDeadlineMs = deadline
        sessionActive.set(true)
    }

    fun returnToStandby(
        speakGoodbye: Boolean = false,
        settings: AgentRuntimeSettings = standbySettings,
        localeTag: String = standbyLocaleTag,
    ) {
        sessionActive.set(false)
        duplexActiveListen.set(false)
        duplexFinishListenNow.set(false)
        sessionIdleDeadlineMs = 0L
        followUpWindowUntilMs = 0L
        if (speakGoodbye && settings.ttsReplyEnabled) {
            val goodbye = if (localeTag.startsWith("zh", ignoreCase = true)) {
                "好的，已回到待命状态。"
            } else {
                "Okay, returning to standby."
            }
            speakSummary(goodbye, settings, localeTag, clearPostTtsAction = true)
        } else {
            stopSpeaking()
            _state.update {
                it.copy(
                    phase = if (duplexLoopActive.get() && wakeStandbyDesired) {
                        VoiceAssistantPhase.WAKE_STANDBY
                    } else {
                        VoiceAssistantPhase.IDLE
                    },
                    partialTranscript = "",
                    rmsLevel = 0f,
                )
            }
        }
    }

    fun startListening(
        settings: AgentRuntimeSettings,
        localeTag: String,
        onTranscript: (String) -> Unit,
    ) {
        activeLocaleIsZh = localeTag.startsWith("zh", ignoreCase = true)
        refreshCapabilities()
        if (!_state.value.hasMicPermission) {
            _state.update {
                it.copy(
                    phase = VoiceAssistantPhase.ERROR,
                    lastError = if (activeLocaleIsZh) "未授予麦克风权限（RECORD_AUDIO）" else "Microphone permission (RECORD_AUDIO) is not granted",
                )
            }
            return
        }
        onFinalTranscriptCallback = onTranscript
        val expectedGen = ttsGeneration.incrementAndGet()
        val isDuplex = usesDuplexMode(settings)
        if (isDuplex) {
            // Keep the live duplex AudioRecord thread running without teardown — enter a
            // continuous 60-second active conversation session right away!
            duplexStopRequested.set(false)
            duplexFinishListenNow.set(false)
            activateSessionWindow()
            duplexActiveListen.set(true)
        }
        ttsActive.set(false)
        stopActiveAudioTrackImmediate()
        mainHandler.post {
            if (!isDuplex) {
                pauseStandbyLocked()
            } else {
                cancelStandbyRetryLocked()
            }
            cancelWakeGreetingFallbackLocked()
            pendingPostTtsAction = null
            runCatching { tts?.stop() }
            releaseMediaPlayerLocked()
            if (ttsGeneration.get() != expectedGen) return@post
            when (settings.voiceEngineMode) {
                VoiceEngineMode.ON_DEVICE_EMBEDDED -> startDuplexActiveListening(settings, localeTag)
                VoiceEngineMode.OPENAI_API -> startDuplexActiveListening(settings, localeTag)
                VoiceEngineMode.SYSTEM_QUALCOMM -> startSystemSpeechRecognizer(localeTag, standby = false)
            }
        }
    }

    /** Gracefully end capture and submit recorded audio for transcription. */
    fun stopListening() {
        if (duplexActiveListen.get()) {
            duplexFinishListenNow.set(true)
            return
        }
        if (apiRecordingActive.compareAndSet(true, false)) {
            return
        }
        mainHandler.post {
            runCatching { recognizer?.stopListening() }
        }
    }

    /** Immediately discard any in-flight recording, transcription, or TTS playback. */
    fun cancelAll() {
        sessionActive.set(false)
        duplexActiveListen.set(false)
        duplexFinishListenNow.set(false)
        sessionIdleDeadlineMs = 0L
        followUpWindowUntilMs = 0L
        apiRecordingCanceled.set(true)
        apiRecordingActive.set(false)
        stopSpeaking()
        mainHandler.post {
            cancelStandbyRetryLocked()
            cancelWakeGreetingFallbackLocked()
            pendingPostTtsAction = null
            recognitionMode = RecognitionMode.NONE
            runCatching { recognizer?.cancel() }
            _state.update {
                it.copy(
                    phase = if (duplexLoopActive.get() && wakeStandbyDesired) {
                        VoiceAssistantPhase.WAKE_STANDBY
                    } else {
                        VoiceAssistantPhase.IDLE
                    },
                    partialTranscript = "",
                    rmsLevel = 0f,
                    lastError = null,
                )
            }
            scheduleStandbyIfEligibleLocked(delayMs = 500L)
        }
    }

    fun clearError() {
        _state.update {
            it.copy(
                phase = if (it.phase == VoiceAssistantPhase.ERROR) VoiceAssistantPhase.IDLE else it.phase,
                lastError = null,
            )
        }
        resumeWakeStandbyIfEligible()
    }

    fun speakSummary(
        text: String,
        settings: AgentRuntimeSettings,
        localeTag: String,
        clearPostTtsAction: Boolean = true,
    ) {
        if (!settings.ttsReplyEnabled) {
            if (!clearPostTtsAction) {
                val curGen = ttsGeneration.get()
                mainHandler.post { onTtsFinishedLocked(curGen) }
            }
            return
        }
        val spoken = sanitizeForSpeech(text)
        if (spoken.isBlank()) {
            if (!clearPostTtsAction) {
                val curGen = ttsGeneration.get()
                mainHandler.post { onTtsFinishedLocked(curGen) }
            }
            return
        }
        // Mark ttsActive synchronously BEFORE returning; in duplex modes (Windows Bridge / On-Device)
        // keep duplex AudioRecord live throughout playback so the user can barge in anytime!
        ttsActive.set(true)
        ttsPlaybackStartedAtMs = 0L
        if (!usesDuplexMode(settings)) {
            mainHandler.post { pauseStandbyLocked() }
        } else {
            duplexActiveListen.set(false)
            duplexFinishListenNow.set(false)
        }
        val myGen = stopSpeakingAndAdvanceGen(clearPostTtsAction = clearPostTtsAction, keepTtsActive = true)

        if (settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED) {
            ioScope.launch {
                val ok = playOnDeviceKokoroTts(spoken, settings, myGen)
                if (!ok && ttsGeneration.get() == myGen) {
                    if (canUseOpenAiTts(settings)) {
                        val apiOk = playOpenAiTts(spoken, settings, myGen)
                        if (!apiOk && ttsGeneration.get() == myGen) {
                            speakWithSystemTts(spoken, localeTag, myGen)
                        }
                    } else {
                        speakWithSystemTts(spoken, localeTag, myGen)
                    }
                }
            }
        } else if (canUseOpenAiTts(settings)) {
            ioScope.launch {
                val ok = playOpenAiTts(spoken, settings, myGen)
                if (!ok && ttsGeneration.get() == myGen) {
                    speakWithSystemTts(spoken, localeTag, myGen)
                }
            }
        } else {
            speakWithSystemTts(spoken, localeTag, myGen)
        }
    }

    fun stopSpeaking() {
        stopSpeakingAndAdvanceGen(clearPostTtsAction = true, keepTtsActive = false)
    }

    private fun stopActiveAudioTrackImmediate() {
        activePlaybackRms = 0f
        ttsPlaybackStartedAtMs = 0L
        val track = synchronized(audioTrackLock) {
            val cur = activeAudioTrack
            activeAudioTrack = null
            cur
        }
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
        }
    }

    private fun stopSpeakingAndAdvanceGen(
        clearPostTtsAction: Boolean = true,
        keepTtsActive: Boolean = false,
    ): Long {
        val nextGen = ttsGeneration.incrementAndGet()
        if (!keepTtsActive) {
            ttsActive.set(false)
        }
        stopActiveAudioTrackImmediate()
        mainHandler.post {
            if (clearPostTtsAction) {
                cancelWakeGreetingFallbackLocked()
                pendingPostTtsAction = null
            }
            runCatching { tts?.stop() }
            releaseMediaPlayerLocked()
            if (!keepTtsActive) {
                _state.update {
                    if (it.phase == VoiceAssistantPhase.SPEAKING) {
                        it.copy(
                            phase = if (duplexLoopActive.get() && wakeStandbyDesired) {
                                VoiceAssistantPhase.WAKE_STANDBY
                            } else {
                                VoiceAssistantPhase.IDLE
                            },
                        )
                    } else {
                        it
                    }
                }
            }
        }
        return nextGen
    }

    private fun onTtsFinishedLocked(finishedGen: Long) {
        if (finishedGen != ttsGeneration.get()) return
        activePlaybackRms = 0f
        ttsPlaybackStartedAtMs = 0L
        cancelWakeGreetingFallbackLocked()
        val followUp = pendingPostTtsAction
        pendingPostTtsAction = null
        val stayInDuplexStandby = usesDuplexMode(standbySettings) && duplexLoopActive.get()
        if (followUp != null) {
            // Arm active listening BEFORE clearing ttsActive so the duplex loop transitions
            // seamlessly from SPEAKING -> LISTENING without flashing back to standby.
            if (stayInDuplexStandby) {
                duplexStopRequested.set(false)
                duplexFinishListenNow.set(false)
                activateSessionWindow()
                duplexActiveListen.set(true)
                _state.update {
                    it.copy(
                        phase = VoiceAssistantPhase.LISTENING,
                        partialTranscript = "",
                        rmsLevel = 0.08f,
                        lastError = null,
                    )
                }
            }
            ttsActive.set(false)
            followUp.invoke()
            return
        }
        ttsActive.set(false)
        if (stayInDuplexStandby && sessionActive.get()) {
            // Stay continuously in LISTENING for up to 60s of silence until user dismisses or times out.
            activateSessionWindow()
            duplexActiveListen.set(true)
            _state.update {
                it.copy(
                    phase = VoiceAssistantPhase.LISTENING,
                    partialTranscript = "",
                    rmsLevel = 0.08f,
                )
            }
            return
        }
        _state.update {
            if (it.phase == VoiceAssistantPhase.SPEAKING) {
                it.copy(phase = if (stayInDuplexStandby && wakeStandbyDesired) VoiceAssistantPhase.WAKE_STANDBY else VoiceAssistantPhase.IDLE)
            } else {
                it
            }
        }
        scheduleStandbyIfEligibleLocked(delayMs = 250L)
    }

    /**
     * Synthesize a gentle, zero-latency spatial earcon chime directly on-device via `AudioTrack`
     * so the user gets immediate tactile audio confirmation the instant "星澜同学" is heard.
     */
    fun playSpatialChime(ascending: Boolean = true) {
        ioScope.launch {
            runCatching {
                val sampleRate = 16_000
                val notes = if (ascending) doubleArrayOf(587.33, 880.0) else doubleArrayOf(659.25)
                val noteMs = if (ascending) 65 else 75
                val samplesPerNote = sampleRate * noteMs / 1000
                val pcm = ShortArray(samplesPerNote * notes.size)
                var offset = 0
                for (freq in notes) {
                    for (i in 0 until samplesPerNote) {
                        val t = i.toDouble() / sampleRate
                        val env = kotlin.math.sin(Math.PI * i.toDouble() / samplesPerNote)
                        val sample = (kotlin.math.sin(2.0 * Math.PI * freq * t) * env * 6_500.0).toInt()
                        pcm[offset++] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    }
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                try {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    Thread.sleep((noteMs * notes.size + 40).toLong())
                } finally {
                    runCatching { track.stop() }
                    runCatching { track.release() }
                }
            }
        }
    }

    private fun cancelStandbyRetryLocked() {
        standbyRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        standbyRetryRunnable = null
    }

    private fun cancelWakeGreetingFallbackLocked() {
        wakeGreetingFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        wakeGreetingFallbackRunnable = null
    }

    private fun pauseStandbyLocked() {
        cancelStandbyRetryLocked()
        vadStandbyStopRequested.set(true)
        duplexStopRequested.set(true)
        duplexActiveListen.set(false)
        duplexFinishListenNow.set(false)
        if (recognitionMode == RecognitionMode.STANDBY) {
            recognitionMode = RecognitionMode.NONE
            runCatching { recognizer?.cancel() }
        }
        _state.update {
            if (it.phase == VoiceAssistantPhase.WAKE_STANDBY) it.copy(phase = VoiceAssistantPhase.IDLE) else it
        }
    }

    private fun scheduleStandbyIfEligibleLocked(delayMs: Long) {
        cancelStandbyRetryLocked()
        if (!foregroundActive) return
        val cur = _state.value
        if (!cur.hasMicPermission) return
        val mode = standbySettings.voiceEngineMode
        if (usesDuplexMode(standbySettings)) {
            if (!wakeStandbyDesired && !duplexActiveListen.get()) return
            if (duplexLoopActive.get() && !duplexStopRequested.get()) return
            if (mode == VoiceEngineMode.ON_DEVICE_EMBEDDED && !onDeviceEngine.readiness.sttReady) return
            val runnable = Runnable {
                standbyRetryRunnable = null
                if (!foregroundActive || !_state.value.hasMicPermission) return@Runnable
                if (!usesDuplexMode(standbySettings)) return@Runnable
                if (!wakeStandbyDesired && !duplexActiveListen.get()) return@Runnable
                if (standbySettings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED && !onDeviceEngine.readiness.sttReady) {
                    return@Runnable
                }
                if (!duplexLoopActive.get()) {
                    startDuplexVoiceLoop(standbySettings, standbyLocaleTag)
                }
            }
            standbyRetryRunnable = runnable
            mainHandler.postDelayed(runnable, delayMs)
            return
        }
        if (!wakeStandbyDesired || agentBusy.get() || apiPipelineBusy.get() || ttsActive.get()) return
        val useApiVad = mode == VoiceEngineMode.OPENAI_API &&
            standbySettings.effectiveVoiceBaseUrl().isNotBlank()
        if (!useApiVad && !cur.systemSttAvailable) return
        if (cur.phase == VoiceAssistantPhase.LISTENING ||
            cur.phase == VoiceAssistantPhase.TRANSCRIBING ||
            cur.phase == VoiceAssistantPhase.SPEAKING ||
            recognitionMode == RecognitionMode.ACTIVE ||
            pendingPostTtsAction != null
        ) {
            return
        }
        val runnable = Runnable {
            standbyRetryRunnable = null
            if (!wakeStandbyDesired || !foregroundActive || agentBusy.get() || apiPipelineBusy.get() || ttsActive.get()) return@Runnable
            val latest = _state.value
            if (!latest.hasMicPermission) return@Runnable
            val activeSettings = standbySettings
            val apiMode = activeSettings.voiceEngineMode == VoiceEngineMode.OPENAI_API &&
                activeSettings.effectiveVoiceBaseUrl().isNotBlank()
            if (!apiMode && !latest.systemSttAvailable) return@Runnable
            if (latest.phase == VoiceAssistantPhase.LISTENING ||
                latest.phase == VoiceAssistantPhase.TRANSCRIBING ||
                latest.phase == VoiceAssistantPhase.SPEAKING ||
                recognitionMode == RecognitionMode.ACTIVE ||
                pendingPostTtsAction != null
            ) {
                return@Runnable
            }
            if (apiMode) {
                startApiVadWakeStandby(activeSettings, standbyLocaleTag)
            } else {
                startSystemSpeechRecognizer(standbyLocaleTag, standby = true)
            }
        }
        standbyRetryRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun startDuplexActiveListening(settings: AgentRuntimeSettings, localeTag: String) {
        if (settings.voiceEngineMode == VoiceEngineMode.OPENAI_API && settings.effectiveVoiceBaseUrl().isBlank()) {
            _state.update {
                it.copy(
                    phase = VoiceAssistantPhase.ERROR,
                    lastError = if (activeLocaleIsZh) "请先配置 Windows 语音桥 URL（如 http://127.0.0.1:18086/v1）" else "Configure Voice Bridge URL first",
                )
            }
            return
        }
        if (settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED && !onDeviceEngine.readiness.sttReady) {
            ioScope.launch {
                val readiness = onDeviceEngine.ensureInitialized()
                _state.update {
                    it.copy(
                        onDeviceVoiceReady = readiness.ready,
                        onDeviceVoiceStatus = readiness.statusMessage,
                    )
                }
                if (readiness.sttReady) {
                    mainHandler.post { startDuplexActiveListening(settings, localeTag) }
                } else {
                    _state.update {
                        it.copy(
                            phase = VoiceAssistantPhase.ERROR,
                            lastError = if (activeLocaleIsZh) "片上离线语音模型尚未就绪" else "On-device voice models not ready",
                        )
                    }
                }
            }
            return
        }
        duplexStopRequested.set(false)
        duplexFinishListenNow.set(false)
        activateSessionWindow()
        duplexActiveListen.set(true)
        _state.update {
            it.copy(
                phase = VoiceAssistantPhase.LISTENING,
                partialTranscript = "",
                rmsLevel = 0.08f,
                lastError = null,
            )
        }
        if (!duplexLoopActive.get()) {
            startDuplexVoiceLoop(settings, localeTag)
        }
    }

    /**
     * Open a live 16kHz AudioRecord with hardware AcousticEchoCanceler + NoiseSuppressor, probing
     * VOICE_COMMUNICATION first (for Qualcomm DSP AEC during barge-in) and automatically falling
     * back to MIC if VOICE_COMMUNICATION returns all-zero frames on the headset.
     */
    private fun openDuplexAudioRecord(
        sampleRate: Int,
        bufferBytes: Int,
    ): Triple<AudioRecord, String, Pair<AcousticEchoCanceler?, NoiseSuppressor?>> {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("RECORD_AUDIO permission missing")
        }
        val candidates = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
            MediaRecorder.AudioSource.MIC to "MIC",
        )
        var lastErr: Throwable? = null
        val probeBuf = ShortArray(512)
        for ((src, name) in candidates) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
            }.onFailure { lastErr = it }.getOrNull() ?: continue
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { rec.release() }
                continue
            }
            val aec = runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
                } else {
                    null
                }
            }.getOrNull()
            val ns = runCatching {
                if (NoiseSuppressor.isAvailable()) {
                    NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
                } else {
                    null
                }
            }.getOrNull()

            val startedOk = runCatching { rec.startRecording(); true }.onFailure { err ->
                lastErr = err
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { rec.release() }
            }.getOrDefault(false)
            if (!startedOk) continue

            // Probe up to 4 frames (128ms) to confirm non-zero PCM audio on PICO OS 6.
            var peakRms = 0f
            for (attempt in 0 until 4) {
                val n = rec.read(probeBuf, 0, probeBuf.size)
                if (n > 0) {
                    var sumSq = 0.0
                    for (i in 0 until n) sumSq += probeBuf[i].toDouble() * probeBuf[i].toDouble()
                    val rms = kotlin.math.sqrt(sumSq / n).toFloat()
                    if (rms > peakRms) peakRms = rms
                    if (peakRms >= 0.5f) break
                }
            }
            if (peakRms >= 0.5f || src == MediaRecorder.AudioSource.MIC) {
                duplexHardwareAec = aec?.enabled == true
                Log.i(TAG, "Duplex mic opened (source=$name, aec=$duplexHardwareAec, ns=${ns?.enabled == true}, probeRms=${"%.1f".format(peakRms)})")
                return Triple(rec, name, aec to ns)
            }
            Log.w(TAG, "Duplex mic source=$name returned zero PCM frames; falling back to MIC")
            runCatching { aec?.release() }
            runCatching { ns?.release() }
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        throw IllegalStateException("Duplex AudioRecord init failed: ${lastErr?.message ?: "unavailable"}")
    }

    /**
     * Persistent half/full-duplex voice loop supporting BOTH Windows RTX GPU Voice Bridge (`OPENAI_API`)
     * and optional On-Device Sherpa (`ON_DEVICE_EMBEDDED`):
     * - Hardware `VOICE_COMMUNICATION` + Qualcomm `AcousticEchoCanceler` + `NoiseSuppressor`
     * - Hands-free `"星澜同学"` wake-word standby + 7-second natural follow-up window
     * - True barge-in: listens continuously while星澜 is speaking via AudioTrack, cuts off playback
     *   in <20ms and aborts the active LLM turn the moment human speech breaks in without losing opening syllables!
     */
    private fun startDuplexVoiceLoop(settings: AgentRuntimeSettings, localeTag: String) {
        if (!duplexLoopActive.compareAndSet(false, true)) return
        duplexStopRequested.set(false)

        val worker = Thread({
            var record: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                stopVadStandbyAndWait(maxWaitMs = 450L)
                val sampleRate = 16_000
                val frameSamples = 512 // 32ms @ 16kHz
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(frameSamples * 6)
                val (openedRec, sourceName, effects) = openDuplexAudioRecord(sampleRate, minBuf * 2)
                record = openedRec
                aec = effects.first
                ns = effects.second

                val useOnDevice = settings.voiceEngineMode == VoiceEngineMode.ON_DEVICE_EMBEDDED
                if (useOnDevice) onDeviceEngine.resetVad()
                val bargeInGate = DuplexBargeInGate(hardwareAecEnabled = duplexHardwareAec)
                val preRoll = ArrayDeque<ByteArray>(18)
                val preRollMaxFrames = 16 // ~512ms pre-roll so opening syllables are never clipped
                val utteranceBuf = ByteArrayOutputStream(sampleRate * 4)
                val readBuf = ShortArray(frameSamples)
                val floatBuf = FloatArray(frameSamples)

                var noiseFloor = 12f
                var inSpeech = false
                var speechFrames = 0
                var silenceFrames = 0
                var lastHeartbeatMs = System.currentTimeMillis()
                var intervalPeakRms = 0f
                val decodedCount = java.util.concurrent.atomic.AtomicInteger(0)
                val consecutiveSttErrors = java.util.concurrent.atomic.AtomicInteger(0)
                val standbyDecodeInFlight = AtomicBoolean(false)
                val sttBackoffUntilMs = AtomicLong(0L)

                if (!duplexActiveListen.get() && !ttsActive.get() && wakeStandbyDesired) {
                    _state.update {
                        it.copy(
                            phase = VoiceAssistantPhase.WAKE_STANDBY,
                            partialTranscript = "",
                            rmsLevel = 0f,
                            lastError = null,
                        )
                    }
                }
                Log.i(
                    TAG,
                    "Duplex voice loop started (mode=${settings.voiceEngineMode.wireId}, source=$sourceName, aec=$duplexHardwareAec, endpoint=${settings.effectiveVoiceBaseUrl()}, locale=$localeTag)",
                )

                while (
                    !duplexStopRequested.get() &&
                    foregroundActive &&
                    standbySettings.voiceEngineMode == settings.voiceEngineMode &&
                    (wakeStandbyDesired || duplexActiveListen.get() || ttsActive.get())
                ) {
                    val activeRec = record ?: break
                    val read = activeRec.read(readBuf, 0, readBuf.size)
                    if (read <= 0) {
                        if (read < 0) Thread.sleep(30)
                        continue
                    }

                    var sumSq = 0.0
                    val frameBytes = ByteArray(read * 2)
                    val bb = ByteBuffer.wrap(frameBytes).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until read) {
                        val s = readBuf[i]
                        bb.putShort(s)
                        sumSq += s.toDouble() * s.toDouble()
                        if (useOnDevice && i < floatBuf.size) floatBuf[i] = s / 32768f
                    }
                    val rms = kotlin.math.sqrt(sumSq / read).toFloat()
                    if (rms > intervalPeakRms) intervalPeakRms = rms
                    val vadProb = if (useOnDevice && read == frameSamples) onDeviceEngine.computeVadProbability(floatBuf) else null
                    val nowMs = System.currentTimeMillis()

                    if (nowMs - lastHeartbeatMs >= 15_000L) {
                        Log.i(
                            TAG,
                            "Duplex heartbeat: noiseFloor=${"%.1f".format(noiseFloor)} peakRms=${"%.1f".format(intervalPeakRms)} tts=${ttsActive.get()} active=${duplexActiveListen.get()} decoded=${decodedCount.get()}",
                        )
                        intervalPeakRms = 0f
                        lastHeartbeatMs = nowMs
                    }

                    // 1. SPEAKING MONITOR (Barge-In detection only once AudioTrack is actively playing)
                    if (ttsActive.get()) {
                        if (preRoll.size >= preRollMaxFrames) preRoll.removeFirst()
                        preRoll.addLast(frameBytes)
                        val startedAt = ttsPlaybackStartedAtMs
                        if (startedAt <= 0L) {
                            bargeInGate.reset()
                            continue
                        }
                        val elapsedTts = (nowMs - startedAt).coerceAtLeast(0L)
                        val triggered = bargeInGate.feedFrame(
                            framePcm = frameBytes,
                            micRms = rms,
                            playbackRms = activePlaybackRms,
                            noiseFloor = noiseFloor,
                            vadProb = vadProb,
                            elapsedSinceTtsStartMs = elapsedTts,
                        )
                        if (triggered != null) {
                            Log.i(
                                TAG,
                                "Barge-in triggered! rms=${"%.1f".format(rms)} vadProb=$vadProb playbackRms=${"%.1f".format(activePlaybackRms)} aec=$duplexHardwareAec",
                            )
                            stopSpeakingAndAdvanceGen(clearPostTtsAction = true, keepTtsActive = false)
                            onBargeInCallback?.invoke()
                            utteranceBuf.reset()
                            val leadCount = (preRoll.size - triggered.size).coerceAtLeast(0)
                            var pIdx = 0
                            for (pf in preRoll) {
                                if (pIdx++ >= leadCount) break
                                utteranceBuf.write(pf)
                            }
                            for (tf in triggered) utteranceBuf.write(tf)
                            preRoll.clear()
                            inSpeech = true
                            speechFrames = triggered.size
                            silenceFrames = 0
                            duplexFinishListenNow.set(false)
                            activateSessionWindow()
                            duplexActiveListen.set(true)
                            _state.update {
                                it.copy(
                                    phase = VoiceAssistantPhase.LISTENING,
                                    partialTranscript = "",
                                    rmsLevel = (rms / 1500f).coerceIn(0.12f, 1f),
                                    lastError = null,
                                )
                            }
                        }
                        continue
                    } else {
                        bargeInGate.reset()
                    }

                    // 2. CONTINUOUS 60s ACTIVE SESSION / WAKE-WORD STANDBY
                    val isExplicitActive = duplexActiveListen.get() || sessionActive.get()
                    val isFollowUpOpen = !isExplicitActive && nowMs < followUpWindowUntilMs
                    if (isExplicitActive && !inSpeech && !agentBusy.get() && nowMs > sessionIdleDeadlineMs) {
                        Log.i(TAG, "Active listening session reached 60s idle timeout -> returning to wake standby")
                        sessionActive.set(false)
                        duplexActiveListen.set(false)
                        duplexFinishListenNow.set(false)
                        _state.update {
                            it.copy(
                                phase = if (wakeStandbyDesired) VoiceAssistantPhase.WAKE_STANDBY else VoiceAssistantPhase.IDLE,
                                rmsLevel = 0f,
                            )
                        }
                        continue
                    }

                    if (isExplicitActive && !agentBusy.get()) {
                        val normRms = (rms / 1500f).coerceIn(0.05f, 1f)
                        _state.update {
                            if (it.phase != VoiceAssistantPhase.TRANSCRIBING) {
                                it.copy(phase = VoiceAssistantPhase.LISTENING, rmsLevel = normRms)
                            } else {
                                it.copy(rmsLevel = normRms)
                            }
                        }
                    }

                    val energyThresh = maxOf(55f, noiseFloor * 2.8f)
                    val vadThresh = if (isExplicitActive || isFollowUpOpen) 0.40f else 0.46f
                    val isVoiceFrame = if (vadProb != null) {
                        vadProb >= vadThresh && rms >= maxOf(42f, noiseFloor * 1.35f)
                    } else {
                        rms >= energyThresh
                    }

                    var readyUtterance: ByteArray? = null
                    if (!inSpeech) {
                        if (preRoll.size >= preRollMaxFrames) preRoll.removeFirst()
                        preRoll.addLast(frameBytes)
                        if (isVoiceFrame) {
                            inSpeech = true
                            speechFrames = 1
                            silenceFrames = 0
                            if (isExplicitActive) activateSessionWindow()
                            utteranceBuf.reset()
                            for (pf in preRoll) utteranceBuf.write(pf)
                            preRoll.clear()
                            if (isFollowUpOpen) {
                                _state.update { it.copy(phase = VoiceAssistantPhase.LISTENING, lastError = null) }
                            }
                        } else {
                            noiseFloor = (noiseFloor * 0.94f + rms * 0.06f).coerceIn(3f, 650f)
                            if (isExplicitActive && duplexFinishListenNow.compareAndSet(true, false)) {
                                sessionActive.set(false)
                                duplexActiveListen.set(false)
                                _state.update {
                                    it.copy(
                                        phase = if (wakeStandbyDesired) VoiceAssistantPhase.WAKE_STANDBY else VoiceAssistantPhase.IDLE,
                                        rmsLevel = 0f,
                                    )
                                }
                            }
                        }
                    } else {
                        utteranceBuf.write(frameBytes)
                        if (isVoiceFrame) {
                            speechFrames++
                            silenceFrames = 0
                        } else {
                            silenceFrames++
                        }
                        val endSilenceFrames = if (isExplicitActive || isFollowUpOpen) 20 else 16 // ~640ms / ~512ms
                        val manualStop = isExplicitActive && duplexFinishListenNow.compareAndSet(true, false)
                        val maxFramesReached = utteranceBuf.size() >= sampleRate * 2 * 15
                        if (manualStop || silenceFrames >= endSilenceFrames || maxFramesReached) {
                            val minSpeech = if (isExplicitActive) 3 else 4
                            if (speechFrames >= minSpeech) {
                                readyUtterance = utteranceBuf.toByteArray()
                            } else if (isExplicitActive && !sessionActive.get()) {
                                duplexActiveListen.set(false)
                                _state.update {
                                    it.copy(
                                        phase = if (wakeStandbyDesired) VoiceAssistantPhase.WAKE_STANDBY else VoiceAssistantPhase.IDLE,
                                        rmsLevel = 0f,
                                    )
                                }
                            }
                            utteranceBuf.reset()
                            inSpeech = false
                            speechFrames = 0
                            silenceFrames = 0
                        }
                    }

                    val pcm = readyUtterance ?: continue
                    val wasDirectCommand = isExplicitActive || isFollowUpOpen
                    if (!wasDirectCommand && nowMs < sttBackoffUntilMs.get()) {
                        continue
                    }
                    if (!wasDirectCommand && !standbyDecodeInFlight.compareAndSet(false, true)) {
                        continue
                    }
                    if (wasDirectCommand) {
                        followUpWindowUntilMs = 0L
                        if (!agentBusy.get()) {
                            _state.update { it.copy(phase = VoiceAssistantPhase.TRANSCRIBING, rmsLevel = 0f) }
                        }
                    }

                    val latestSettings = standbySettings
                    val capturedWakeWords = wakeWordsRaw
                    // Offload STT HTTP + LLM wake decision to ioScope so the 32ms AudioRecord loop
                    // never stalls or drops barge-in frames while waiting on network responses.
                    ioScope.launch {
                        try {
                            val transcript = if (useOnDevice) {
                                onDeviceEngine.transcribePcm16(pcm, sampleRate = sampleRate).trim()
                            } else {
                                val wav = wrapPcmAsWav(pcm, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
                                val promptHint = WakeWordMatcher.buildWhisperPromptHint(capturedWakeWords)
                                runCatching {
                                    transcribeViaOpenAiApi(wav, latestSettings, localeTag, promptHint = promptHint)
                                }.onFailure { err ->
                                    val errs = consecutiveSttErrors.incrementAndGet()
                                    sttBackoffUntilMs.set(System.currentTimeMillis() + (errs * 800L).coerceAtMost(3_000L))
                                    Log.w(TAG, "Duplex API STT failed (#$errs): ${err.message}")
                                    if (errs >= 2 || wasDirectCommand) {
                                        _state.update {
                                            it.copy(
                                                lastError = if (activeLocaleIsZh) {
                                                    "Windows 语音桥识别暂不可达：${err.message?.take(60)}"
                                                } else {
                                                    "Voice Bridge STT unreachable: ${err.message?.take(60)}"
                                                },
                                            )
                                        }
                                    }
                                }.getOrNull().orEmpty().trim()
                            }
                            decodedCount.incrementAndGet()
                            if (transcript.isEmpty()) {
                                if (wasDirectCommand) {
                                    _state.update {
                                        it.copy(
                                            phase = if (sessionActive.get()) VoiceAssistantPhase.LISTENING
                                            else if (wakeStandbyDesired) VoiceAssistantPhase.WAKE_STANDBY
                                            else VoiceAssistantPhase.IDLE,
                                            rmsLevel = 0f,
                                        )
                                    }
                                }
                                return@launch
                            }
                            consecutiveSttErrors.set(0)
                            sttBackoffUntilMs.set(0L)

                            if (wasDirectCommand) {
                                activateSessionWindow()
                                if (WakeWordMatcher.isDismissalCommand(transcript)) {
                                    Log.i(TAG, "Dismissal command heard ('$transcript') -> returning to standby")
                                    onBargeInCallback?.invoke()
                                    returnToStandby(speakGoodbye = true, settings = latestSettings, localeTag = localeTag)
                                    return@launch
                                }
                                val finalCmd = when (val hit = WakeWordMatcher.match(listOf(transcript), capturedWakeWords)) {
                                    is WakeWordMatch.WakeWithCommand -> hit.command
                                    is WakeWordMatch.WakeOnly -> {
                                        onWakeOnlyCallback?.invoke()
                                        ""
                                    }
                                    null -> transcript
                                }
                                if (finalCmd.isNotEmpty()) {
                                    _state.update {
                                        it.copy(
                                            phase = if (sessionActive.get()) VoiceAssistantPhase.LISTENING
                                            else if (wakeStandbyDesired) VoiceAssistantPhase.WAKE_STANDBY
                                            else VoiceAssistantPhase.IDLE,
                                            lastFinalTranscript = finalCmd,
                                            partialTranscript = "",
                                            rmsLevel = 0f,
                                            lastError = null,
                                        )
                                    }
                                    val cb = onFinalTranscriptCallback ?: onWakeCommandCallback
                                    cb?.invoke(finalCmd)
                                }
                                return@launch
                            }

                            val hit = WakeWordMatcher.match(listOf(transcript), capturedWakeWords)
                                ?: if (WakeWordMatcher.shouldAskDecisionModel(transcript, capturedWakeWords)) {
                                    onFuzzyWakeDecisionCallback?.invoke(transcript, capturedWakeWords)
                                } else {
                                    null
                                }
                            when (hit) {
                                is WakeWordMatch.WakeWithCommand -> {
                                    Log.i(TAG, "Duplex wake + command: phrase=${hit.matchedPhrase}")
                                    activateSessionWindow()
                                    duplexActiveListen.set(true)
                                    _state.update {
                                        it.copy(
                                            lastWakePhrase = hit.matchedPhrase,
                                            lastFinalTranscript = hit.command,
                                            lastError = null,
                                        )
                                    }
                                    onWakeCommandCallback?.invoke(hit.command)
                                }
                                is WakeWordMatch.WakeOnly -> {
                                    Log.i(TAG, "Duplex wake-only: phrase=${hit.matchedPhrase}")
                                    activateSessionWindow()
                                    duplexActiveListen.set(true)
                                    _state.update {
                                        it.copy(
                                            lastWakePhrase = hit.matchedPhrase,
                                            lastError = null,
                                        )
                                    }
                                    onWakeOnlyCallback?.invoke()
                                }
                                null -> {
                                    Log.i(TAG, "Duplex standby heard non-wake speech (${transcript.length} chars)")
                                }
                            }
                        } finally {
                            if (!wasDirectCommand) {
                                standbyDecodeInFlight.set(false)
                            }
                        }
                    }
                }
            } catch (err: Throwable) {
                Log.w(TAG, "Duplex voice loop error: ${err.message}", err)
                _state.update {
                    it.copy(
                        phase = VoiceAssistantPhase.IDLE,
                        lastError = if (activeLocaleIsZh) "语音双工采集异常：${err.message}" else "Duplex voice error: ${err.message}",
                    )
                }
            } finally {
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { record?.stop() }
                runCatching { record?.release() }
                duplexThread = null
                duplexLoopActive.set(false)
                duplexActiveListen.set(false)
                _state.update {
                    if (it.phase == VoiceAssistantPhase.WAKE_STANDBY || it.phase == VoiceAssistantPhase.LISTENING) {
                        it.copy(phase = VoiceAssistantPhase.IDLE, rmsLevel = 0f)
                    } else {
                        it
                    }
                }
                if (foregroundActive && (wakeStandbyDesired || sessionActive.get()) && usesDuplexMode(standbySettings)) {
                    mainHandler.post { scheduleStandbyIfEligibleLocked(delayMs = 200L) }
                }
            }
        }, "spatial-voice-duplex")
        duplexThread = worker
        worker.start()
    }

    /**
     * Stream Kokoro-82M v1.1-zh neural TTS audio directly on Pico's ARM64 CPU via AudioTrack.
     * Supports instant <20ms barge-in cancellation mid-sentence and updates [activePlaybackRms]
     * continuously so the duplex barge-in gate cancels speaker bleed accurately.
     */
    private fun playOnDeviceKokoroTts(
        text: String,
        settings: AgentRuntimeSettings,
        expectedGen: Long,
    ): Boolean {
        if (!onDeviceEngine.readiness.ttsReady) {
            onDeviceEngine.ensureInitialized()
        }
        if (!onDeviceEngine.readiness.ttsReady) return false
        if (ttsGeneration.get() != expectedGen) return false

        val speakerId = OnDeviceSherpaVoiceEngine.resolveKokoroSpeakerId(settings.ttsVoice, text)
        var track: AudioTrack? = null
        var started = false
        try {
            val ok = onDeviceEngine.synthesizeStreaming(
                text = text,
                speakerId = speakerId,
                speed = 1.04f,
                shouldContinue = { ttsGeneration.get() == expectedGen },
                onChunk = { samples, sr ->
                    if (ttsGeneration.get() != expectedGen) return@synthesizeStreaming
                    if (track == null) {
                        val minBuf = AudioTrack.getMinBufferSize(
                            sr,
                            AudioFormat.CHANNEL_OUT_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                        ).coerceAtLeast(sr / 5 * 2)
                        val usage = if (duplexHardwareAec) {
                            AudioAttributes.USAGE_VOICE_COMMUNICATION
                        } else {
                            AudioAttributes.USAGE_ASSISTANT
                        }
                        val created = AudioTrack.Builder()
                            .setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(usage)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build(),
                            )
                            .setAudioFormat(
                                AudioFormat.Builder()
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setSampleRate(sr)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build(),
                            )
                            .setBufferSizeInBytes(minBuf * 2)
                            .setTransferMode(AudioTrack.MODE_STREAM)
                            .build()
                        val registered = synchronized(audioTrackLock) {
                            if (ttsGeneration.get() == expectedGen) {
                                activeAudioTrack = created
                                true
                            } else {
                                false
                            }
                        }
                        if (!registered) {
                            runCatching { created.release() }
                            return@synthesizeStreaming
                        }
                        track = created
                        created.play()
                        started = true
                        ttsPlaybackStartedAtMs = System.currentTimeMillis()
                        _state.update { it.copy(phase = VoiceAssistantPhase.SPEAKING) }
                    }
                    val curTrack = track ?: return@synthesizeStreaming
                    val sliceSize = (sr / 50).coerceAtLeast(256)
                    val pcmSlice = ShortArray(sliceSize)
                    var pos = 0
                    while (pos < samples.size && ttsGeneration.get() == expectedGen) {
                        val count = minOf(sliceSize, samples.size - pos)
                        var sumSq = 0.0
                        for (i in 0 until count) {
                            val clamped = (samples[pos + i] * 32767f).coerceIn(-32767f, 32767f).toInt()
                            pcmSlice[i] = clamped.toShort()
                            sumSq += clamped.toDouble() * clamped.toDouble()
                        }
                        activePlaybackRms = kotlin.math.sqrt(sumSq / count).toFloat()
                        val written = curTrack.write(pcmSlice, 0, count)
                        if (written < 0) break
                        pos += count
                    }
                },
            )
            if (started && ttsGeneration.get() == expectedGen) {
                var drained = 0
                while (drained < 140 && ttsGeneration.get() == expectedGen) {
                    Thread.sleep(20)
                    drained += 20
                }
            }
            if (ok && ttsGeneration.get() == expectedGen) {
                mainHandler.post { onTtsFinishedLocked(expectedGen) }
            }
            return ok
        } catch (err: Throwable) {
            Log.w(TAG, "On-device Kokoro playback error: ${err.message}", err)
            return false
        } finally {
            activePlaybackRms = 0f
            val localTrack = track
            if (localTrack != null) {
                synchronized(audioTrackLock) {
                    if (activeAudioTrack === localTrack) activeAudioTrack = null
                }
                runCatching { localTrack.stop() }
                runCatching { localTrack.release() }
            }
        }
    }

    private fun stopVadStandbyAndWait(maxWaitMs: Long = 450L) {
        vadStandbyStopRequested.set(true)
        val t = vadStandbyThread
        if (t != null && t !== Thread.currentThread() && t.isAlive) {
            runCatching { t.join(maxWaitMs) }
        }
    }

    private fun openHeadsetAudioRecord(
        sampleRate: Int,
        bufferBytes: Int,
        sourceIndex: Int = 0,
    ): Pair<AudioRecord, String> {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("RECORD_AUDIO permission missing")
        }
        // Prefer MIC / VOICE_COMMUNICATION on PICO OS 6: VOICE_RECOGNITION (6) shares
        // AUDIO_INPUT_FLAG_VOICE_RECOGNITION with system uid:0 wakeup and can deliver all-zero frames.
        val allSources = listOf(
            MediaRecorder.AudioSource.MIC to "MIC",
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
        )
        val ordered = allSources.indices.map { idx -> allSources[(sourceIndex + idx) % allSources.size] }
        var lastErr: Throwable? = null
        for ((src, name) in ordered) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
            }.onFailure { lastErr = it }.getOrNull()
            if (rec != null) {
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return rec to name
                }
                runCatching { rec.release() }
            }
        }
        throw IllegalStateException("AudioRecord init failed: ${lastErr?.message ?: "unavailable"}")
    }

    /**
     * Always-on hands-free wake-word standby powered by direct Android `AudioRecord` + adaptive
     * noise-floor VAD + local/remote Whisper endpoint. Works reliably on Pico Space Pro even when
     * Qualcomm's QASR DSP stub has no acoustic model flashed (`status -22`).
     */
    private fun startApiVadWakeStandby(settings: AgentRuntimeSettings, localeTag: String) {
        if (!vadStandbyActive.compareAndSet(false, true)) return
        vadStandbyStopRequested.set(false)

        val worker = Thread({
            var record: AudioRecord? = null
            var handoffTriggered = false
            try {
                val sampleRate = 16_000
                val frameSamples = 640 // 40ms @ 16kHz
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(frameSamples * 4)
                val (openedRec, sourceName) = openHeadsetAudioRecord(sampleRate, minBuf * 2, sourceIndex = 0)
                record = openedRec
                record.startRecording()
                Log.i(TAG, "VAD wake-word standby started (source=$sourceName, endpoint=${settings.effectiveVoiceBaseUrl()}, locale=$localeTag)")
                _state.update {
                    it.copy(
                        phase = VoiceAssistantPhase.WAKE_STANDBY,
                        partialTranscript = "",
                        rmsLevel = 0f,
                        lastError = null,
                    )
                }

                val vad = VadUtteranceSegmenter()
                val readBuf = ShortArray(frameSamples)
                var consecutiveSttErrors = 0
                var lastHeartbeatMs = System.currentTimeMillis()
                var intervalPeakRms = 0f
                var utteranceCount = 0

                while (
                    !vadStandbyStopRequested.get() &&
                    wakeStandbyDesired &&
                    foregroundActive &&
                    !agentBusy.get() &&
                    !ttsActive.get() &&
                    !apiPipelineBusy.get()
                ) {
                    val activeRecord = record ?: break
                    val read = activeRecord.read(readBuf, 0, readBuf.size)
                    if (read <= 0) {
                        if (read < 0) Thread.sleep(40)
                        continue
                    }
                    var sumSq = 0.0
                    val bytes = ByteArray(read * 2)
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until read) {
                        val s = readBuf[i]
                        bb.putShort(s)
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    val rms = kotlin.math.sqrt(sumSq / read).toFloat()
                    if (rms > intervalPeakRms) intervalPeakRms = rms
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastHeartbeatMs >= 10_000L) {
                        Log.i(
                            TAG,
                            "VAD heartbeat: noiseFloor=${"%.1f".format(vad.currentNoiseFloor())} peakRms=${"%.1f".format(intervalPeakRms)} utterances=$utteranceCount",
                        )
                        intervalPeakRms = 0f
                        lastHeartbeatMs = nowMs
                    }
                    val utterancePcm = vad.feedFrame(bytes, rms) ?: continue
                    utteranceCount++

                    if (vadStandbyStopRequested.get() || !wakeStandbyDesired || !foregroundActive || agentBusy.get() || ttsActive.get()) {
                        break
                    }

                    val wav = wrapPcmAsWav(utterancePcm, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
                    val promptHint = WakeWordMatcher.buildWhisperPromptHint(wakeWordsRaw)
                    val transcript = runCatching {
                        transcribeViaOpenAiApi(wav, settings, localeTag, promptHint = promptHint)
                    }.onFailure { err ->
                        consecutiveSttErrors++
                        Log.w(TAG, "VAD standby STT failed (#$consecutiveSttErrors): ${err.message}")
                        if (consecutiveSttErrors >= 3) {
                            _state.update {
                                it.copy(
                                    lastError = if (activeLocaleIsZh) {
                                        "语音识别服务暂不可达：${err.message?.take(60)}"
                                    } else {
                                        "Voice STT unreachable: ${err.message?.take(60)}"
                                    },
                                )
                            }
                        }
                    }.getOrNull()?.trim().orEmpty()

                    if (transcript.isEmpty()) {
                        if (consecutiveSttErrors > 0) {
                            Thread.sleep((consecutiveSttErrors * 1000L).coerceAtMost(4_000L))
                        }
                        continue
                    }
                    consecutiveSttErrors = 0
                    if (vadStandbyStopRequested.get() || !wakeStandbyDesired || !foregroundActive || agentBusy.get() || ttsActive.get()) {
                        break
                    }

                    when (val hit = WakeWordMatcher.match(listOf(transcript), wakeWordsRaw)) {
                        is WakeWordMatch.WakeWithCommand -> {
                            Log.i(TAG, "VAD wake-word + command detected (phrase=${hit.matchedPhrase})")
                            handoffTriggered = true
                            vadStandbyStopRequested.set(true)
                            runCatching { record?.stop() }
                            runCatching { record?.release() }
                            record = null
                            _state.update {
                                it.copy(
                                    phase = VoiceAssistantPhase.IDLE,
                                    partialTranscript = "",
                                    lastWakePhrase = hit.matchedPhrase,
                                    lastFinalTranscript = hit.command,
                                    rmsLevel = 0f,
                                    lastError = null,
                                )
                            }
                            onWakeCommandCallback?.invoke(hit.command)
                            break
                        }
                        is WakeWordMatch.WakeOnly -> {
                            Log.i(TAG, "VAD wake-word detected (phrase=${hit.matchedPhrase})")
                            handoffTriggered = true
                            vadStandbyStopRequested.set(true)
                            runCatching { record?.stop() }
                            runCatching { record?.release() }
                            record = null
                            _state.update {
                                it.copy(
                                    phase = VoiceAssistantPhase.IDLE,
                                    partialTranscript = "",
                                    lastWakePhrase = hit.matchedPhrase,
                                    rmsLevel = 0f,
                                    lastError = null,
                                )
                            }
                            onWakeOnlyCallback?.invoke()
                            break
                        }
                        null -> {
                            Log.i(TAG, "VAD standby heard non-wake utterance (${transcript.length} chars)")
                        }
                    }
                }
            } catch (err: Throwable) {
                Log.w(TAG, "VAD wake-word standby error: ${err.message}")
                _state.update {
                    it.copy(
                        phase = if (it.phase == VoiceAssistantPhase.WAKE_STANDBY) VoiceAssistantPhase.IDLE else it.phase,
                        lastError = if (activeLocaleIsZh) "语音待命初始化失败：${err.message}" else "Wake standby failed: ${err.message}",
                    )
                }
            } finally {
                runCatching { record?.stop() }
                runCatching { record?.release() }
                vadStandbyThread = null
                vadStandbyActive.set(false)
                if (!handoffTriggered) {
                    _state.update {
                        if (it.phase == VoiceAssistantPhase.WAKE_STANDBY) it.copy(phase = VoiceAssistantPhase.IDLE) else it
                    }
                }
            }
        }, "spatial-voice-vad-standby")
        vadStandbyThread = worker
        worker.start()
    }

    private fun releaseMediaPlayerLocked() {
        runCatching {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
            mediaPlayer = null
        }
        runCatching {
            activeTtsTempFile?.delete()
            activeTtsTempFile = null
        }
    }

    fun release() {
        wakeStandbyDesired = false
        foregroundActive = false
        ttsActive.set(false)
        duplexStopRequested.set(true)
        cancelAll()
        onDeviceEngine.release()
        ioScope.cancel()
        mainHandler.post {
            cancelStandbyRetryLocked()
            cancelWakeGreetingFallbackLocked()
            pendingPostTtsAction = null
            recognitionMode = RecognitionMode.NONE
            runCatching { recognizer?.destroy() }
            recognizer = null
            runCatching { tts?.shutdown() }
            tts = null
            releaseMediaPlayerLocked()
        }
    }

    private fun startSystemSpeechRecognizer(localeTag: String, standby: Boolean) {
        mainHandler.post {
            runCatching {
                if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                    if (!standby) {
                        _state.update {
                            it.copy(
                                phase = VoiceAssistantPhase.ERROR,
                                lastError = if (activeLocaleIsZh) {
                                    "系统语音识别不可用，请在设置中切换到 Whisper API"
                                } else {
                                    "System SpeechRecognizer unavailable; switch to Whisper API in Settings."
                                },
                            )
                        }
                    }
                    return@post
                }
                if (standby && (!wakeStandbyDesired || !foregroundActive || agentBusy.get() || ttsActive.get())) {
                    return@post
                }
                val switchingToActive = !standby && recognizer != null
                if (switchingToActive) {
                    // Destroy stale standby recognizer so an async cancel callback can never poison active capture.
                    runCatching { recognizer?.destroy() }
                    recognizer = null
                }
                val myRecGen = ++recognitionGen
                if (recognizer == null) {
                    recognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                        setRecognitionListener(createRecognitionListener(myRecGen))
                    }
                } else {
                    runCatching { recognizer?.cancel() }
                    recognizer?.setRecognitionListener(createRecognitionListener(myRecGen))
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, !standby)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, if (standby) 3 else 1)
                }
                recognitionMode = if (standby) RecognitionMode.STANDBY else RecognitionMode.ACTIVE
                _state.update {
                    if (standby) {
                        it.copy(
                            phase = VoiceAssistantPhase.WAKE_STANDBY,
                            partialTranscript = "",
                            rmsLevel = 0f,
                        )
                    } else {
                        it.copy(
                            phase = VoiceAssistantPhase.LISTENING,
                            partialTranscript = "",
                            rmsLevel = 0.08f,
                            lastError = null,
                        )
                    }
                }
                recognizer?.startListening(intent)
            }.onFailure { err ->
                recognitionMode = RecognitionMode.NONE
                Log.w(TAG, "SpeechRecognizer start failed (standby=$standby): ${err.message}")
                if (standby) {
                    consecutiveStandbyErrors++
                    if (consecutiveStandbyErrors >= 5) {
                        _state.update {
                            if (it.phase == VoiceAssistantPhase.WAKE_STANDBY) it.copy(phase = VoiceAssistantPhase.IDLE) else it
                        }
                    }
                    val backoff = (600L * (1L shl (consecutiveStandbyErrors - 1).coerceAtMost(3))).coerceAtMost(5_000L)
                    scheduleStandbyIfEligibleLocked(backoff)
                } else {
                    _state.update {
                        it.copy(
                            phase = VoiceAssistantPhase.ERROR,
                            lastError = err.message ?: "Speech recognition failed",
                        )
                    }
                }
            }
        }
    }

    private fun createRecognitionListener(expectedGen: Long): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (expectedGen != recognitionGen) return
            val mode = recognitionMode
            if (mode == RecognitionMode.STANDBY) {
                consecutiveStandbyErrors = 0
                _state.update { it.copy(phase = VoiceAssistantPhase.WAKE_STANDBY) }
            } else if (mode == RecognitionMode.ACTIVE) {
                _state.update { it.copy(phase = VoiceAssistantPhase.LISTENING, lastError = null) }
            }
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            if (expectedGen != recognitionGen || recognitionMode != RecognitionMode.ACTIVE) return
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
            _state.update { it.copy(rmsLevel = normalized) }
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (expectedGen != recognitionGen || recognitionMode != RecognitionMode.ACTIVE) return
            _state.update {
                if (it.phase == VoiceAssistantPhase.LISTENING) {
                    it.copy(phase = VoiceAssistantPhase.TRANSCRIBING, rmsLevel = 0f)
                } else {
                    it
                }
            }
        }

        override fun onError(error: Int) {
            if (expectedGen != recognitionGen) return
            val mode = recognitionMode
            recognitionMode = RecognitionMode.NONE
            if (mode == RecognitionMode.NONE) return

            if (mode == RecognitionMode.STANDBY) {
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    wakeStandbyDesired = false
                    _state.update {
                        it.copy(
                            phase = VoiceAssistantPhase.ERROR,
                            hasMicPermission = false,
                            lastError = if (activeLocaleIsZh) "缺少麦克风权限，口令唤醒已暂停" else "Missing mic permission; wake-word paused",
                        )
                    }
                    return
                }
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    consecutiveStandbyErrors = 0
                    scheduleStandbyIfEligibleLocked(delayMs = 350L)
                    return
                }
                consecutiveStandbyErrors++
                if (consecutiveStandbyErrors >= 3) {
                    runCatching { recognizer?.destroy() }
                    recognizer = null
                    _state.update {
                        it.copy(
                            phase = if (it.phase == VoiceAssistantPhase.WAKE_STANDBY) VoiceAssistantPhase.IDLE else it.phase,
                            lastError = if (activeLocaleIsZh) {
                                "系统语音识别硬件不可用（错误 $error），请在「控制中心 → 星澜 & A2A」切换到 Whisper 语音引擎"
                            } else {
                                "System SpeechRecognizer unavailable ($error); switch to Whisper API in Controls → Nova & A2A"
                            },
                        )
                    }
                    return
                }
                val backoff = (600L * (1L shl (consecutiveStandbyErrors - 1).coerceAtMost(3))).coerceAtMost(5_000L)
                scheduleStandbyIfEligibleLocked(delayMs = backoff)
                return
            }

            val isZh = activeLocaleIsZh
            val isSoftTimeout = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            val message = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> if (isZh) "未识别到清晰语音" else "No speech recognized"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> if (isZh) "说话超时" else "Speech input timed out"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> if (isZh) "缺少麦克风权限" else "Missing microphone permission"
                SpeechRecognizer.ERROR_AUDIO -> if (isZh) "麦克风采集异常" else "Microphone audio error"
                else -> if (isZh) "语音识别错误 ($error)" else "Speech error ($error)"
            }
            _state.update {
                it.copy(
                    phase = if (isSoftTimeout) VoiceAssistantPhase.IDLE else VoiceAssistantPhase.ERROR,
                    rmsLevel = 0f,
                    lastError = message,
                )
            }
            if (isSoftTimeout) {
                scheduleStandbyIfEligibleLocked(delayMs = 800L)
            }
        }

        override fun onResults(results: Bundle?) {
            if (expectedGen != recognitionGen) return
            val mode = recognitionMode
            recognitionMode = RecognitionMode.NONE
            if (mode == RecognitionMode.NONE) return
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()

            if (mode == RecognitionMode.STANDBY) {
                consecutiveStandbyErrors = 0
                when (val hit = WakeWordMatcher.match(matches, wakeWordsRaw)) {
                    is WakeWordMatch.WakeWithCommand -> {
                        Log.i(TAG, "Wake-word + command detected (phrase=${hit.matchedPhrase})")
                        _state.update {
                            it.copy(
                                phase = VoiceAssistantPhase.IDLE,
                                partialTranscript = "",
                                lastWakePhrase = hit.matchedPhrase,
                                lastFinalTranscript = hit.command,
                                rmsLevel = 0f,
                                lastError = null,
                            )
                        }
                        onWakeCommandCallback?.invoke(hit.command)
                    }
                    is WakeWordMatch.WakeOnly -> {
                        Log.i(TAG, "Wake-word detected (phrase=${hit.matchedPhrase})")
                        _state.update {
                            it.copy(
                                phase = VoiceAssistantPhase.IDLE,
                                partialTranscript = "",
                                lastWakePhrase = hit.matchedPhrase,
                                rmsLevel = 0f,
                                lastError = null,
                            )
                        }
                        onWakeOnlyCallback?.invoke()
                    }
                    null -> {
                        scheduleStandbyIfEligibleLocked(delayMs = 350L)
                    }
                }
                return
            }

            val text = matches.firstOrNull()?.trim().orEmpty()
            _state.update {
                it.copy(
                    phase = VoiceAssistantPhase.IDLE,
                    partialTranscript = "",
                    lastFinalTranscript = text.ifEmpty { it.lastFinalTranscript },
                    rmsLevel = 0f,
                    lastError = null,
                )
            }
            if (text.isNotEmpty()) {
                onFinalTranscriptCallback?.invoke(text)
            } else {
                scheduleStandbyIfEligibleLocked(delayMs = 450L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (expectedGen != recognitionGen || recognitionMode != RecognitionMode.ACTIVE) return
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (partial.isNotEmpty()) {
                _state.update { it.copy(partialTranscript = partial) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun startOpenAiApiRecording(settings: AgentRuntimeSettings, localeTag: String) {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.update {
                it.copy(
                    phase = VoiceAssistantPhase.ERROR,
                    hasMicPermission = false,
                    lastError = if (activeLocaleIsZh) "未授予麦克风权限" else "Microphone permission required",
                )
            }
            return
        }
        val baseUrl = settings.effectiveVoiceBaseUrl()
        if (baseUrl.isBlank()) {
            _state.update {
                it.copy(
                    phase = VoiceAssistantPhase.ERROR,
                    lastError = if (activeLocaleIsZh) "请先在智能体设置中配置 Whisper / API Base URL" else "Configure Whisper / LLM Base URL in Agent Settings first",
                )
            }
            return
        }
        if (!apiPipelineBusy.compareAndSet(false, true)) return
        apiRecordingCanceled.set(false)
        apiRecordingActive.set(true)

        _state.update {
            it.copy(
                phase = VoiceAssistantPhase.LISTENING,
                partialTranscript = "",
                rmsLevel = 0.08f,
                lastError = null,
            )
        }

        Thread({
            try {
                // Wait briefly for passive VAD AudioRecord to release microphone before active capture.
                stopVadStandbyAndWait(maxWaitMs = 450L)
                val sampleRate = 16_000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(3200)
                val pcmOut = ByteArrayOutputStream()
                var record: AudioRecord? = null
                try {
                    val (openedRec, activeSourceName) = openHeadsetAudioRecord(sampleRate, minBuf * 2, sourceIndex = 0)
                    record = openedRec
                    record.startRecording()
                    Log.i(TAG, "Active voice capture started (source=$activeSourceName)")
                    val readBuf = ShortArray(640) // 40ms frames matching VadUtteranceSegmenter
                    val maxDurationMs = 12_000L
                    val startedMs = System.currentTimeMillis()
                    var noiseFloor = 35f
                    var lastVoiceMs = startedMs
                    var heardSpeech = false
                    var speechFrames = 0

                    while (apiRecordingActive.get() && !apiRecordingCanceled.get() && (System.currentTimeMillis() - startedMs) < maxDurationMs) {
                        val activeRecord = record ?: break
                        val read = activeRecord.read(readBuf, 0, readBuf.size)
                        if (read <= 0) continue
                        var sumSq = 0.0
                        val bytes = ByteArray(read * 2)
                        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until read) {
                            val sample = readBuf[i]
                            bb.putShort(sample)
                            sumSq += sample.toDouble() * sample.toDouble()
                        }
                        pcmOut.write(bytes)
                        val rms = kotlin.math.sqrt(sumSq / read).toFloat()
                        val norm = (rms / 1600f).coerceIn(0.05f, 1f)
                        _state.update { it.copy(rmsLevel = norm) }
                        val speechThreshold = maxOf(75f, noiseFloor * 2.1f)
                        if (rms >= speechThreshold) {
                            speechFrames++
                            if (speechFrames >= 2) {
                                heardSpeech = true
                            }
                            lastVoiceMs = System.currentTimeMillis()
                        } else {
                            if (!heardSpeech) {
                                noiseFloor = (noiseFloor * 0.92f + rms * 0.08f).coerceIn(12f, 800f)
                            } else if ((System.currentTimeMillis() - lastVoiceMs) > 720L) {
                                break
                            }
                        }
                    }
                } catch (err: Throwable) {
                    Log.w(TAG, "AudioRecord error: ${err.message}")
                    _state.update {
                        it.copy(
                            phase = VoiceAssistantPhase.ERROR,
                            rmsLevel = 0f,
                            lastError = err.message ?: "Audio capture error",
                        )
                    }
                    return@Thread
                } finally {
                    apiRecordingActive.set(false)
                    runCatching { record?.stop() }
                    runCatching { record?.release() }
                }

                // Honor explicit cancelAll(): never upload or execute cancelled recordings!
                if (apiRecordingCanceled.get()) {
                    _state.update { it.copy(phase = VoiceAssistantPhase.IDLE, rmsLevel = 0f) }
                    return@Thread
                }

                val pcmBytes = pcmOut.toByteArray()
                if (pcmBytes.size < 3200) {
                    _state.update { it.copy(phase = VoiceAssistantPhase.IDLE, rmsLevel = 0f) }
                    return@Thread
                }

                _state.update { it.copy(phase = VoiceAssistantPhase.TRANSCRIBING, rmsLevel = 0f) }
                val wav = wrapPcmAsWav(pcmBytes, sampleRate = 16_000, channels = 1, bitsPerSample = 16)
                val transcript = runCatching {
                    transcribeViaOpenAiApi(
                        wavBytes = wav,
                        settings = settings,
                        localeTag = localeTag,
                        promptHint = WakeWordMatcher.buildWhisperPromptHint(wakeWordsRaw),
                    )
                }.onFailure { err ->
                    if (!apiRecordingCanceled.get()) {
                        Log.w(TAG, "Whisper API STT failed: ${err.message}")
                        _state.update {
                            it.copy(
                                phase = VoiceAssistantPhase.ERROR,
                                lastError = err.message ?: "Whisper transcription failed",
                            )
                        }
                    }
                }.getOrNull().orEmpty().trim()

                if (apiRecordingCanceled.get()) {
                    _state.update { it.copy(phase = VoiceAssistantPhase.IDLE) }
                    return@Thread
                }

                var handedOffTranscript = false
                if (transcript.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            phase = VoiceAssistantPhase.IDLE,
                            lastFinalTranscript = transcript,
                            lastError = null,
                        )
                    }
                    handedOffTranscript = true
                    onFinalTranscriptCallback?.invoke(transcript)
                } else if (_state.value.phase == VoiceAssistantPhase.TRANSCRIBING) {
                    _state.update { it.copy(phase = VoiceAssistantPhase.IDLE) }
                }
                if (!handedOffTranscript) {
                    resumeWakeStandbyIfEligible()
                }
            } finally {
                apiPipelineBusy.set(false)
                if (_state.value.phase == VoiceAssistantPhase.IDLE) {
                    resumeWakeStandbyIfEligible()
                }
            }
        }, "spatial-voice-rec").start()
    }

    private fun openHttpPost(url: String): HttpURLConnection {
        val uri = URI.create(url)
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") {
            "Unsupported voice API URL scheme '${scheme ?: ""}'"
        }
        return uri.toURL().openConnection() as HttpURLConnection
    }

    private fun redactVoiceSecrets(raw: String): String =
        raw
            .replace(Regex("Bearer\\s+[A-Za-z0-9._\\-]+", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .replace(Regex("sk-[A-Za-z0-9_\\-]{8,}"), "sk-[REDACTED]")
            .replace(Regex("AIza[A-Za-z0-9_\\-]{16,}"), "AIza[REDACTED]")

    private fun transcribeViaOpenAiApi(
        wavBytes: ByteArray,
        settings: AgentRuntimeSettings,
        localeTag: String,
        promptHint: String = "",
    ): String {
        val base = settings.effectiveVoiceBaseUrl().trimEnd('/')
        val url = if (base.endsWith("/audio/transcriptions")) base else "$base/audio/transcriptions"
        val boundary = "----SpatialVoice${UUID.randomUUID().toString().replace("-", "")}"
        val conn = openHttpPost(url)
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        val apiKey = settings.effectiveVoiceApiKey()
        if (apiKey.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            val langShort = localeTag.substringBefore('-').lowercase()
            conn.outputStream.use { out ->
                fun writeField(name: String, value: String) {
                    out.write("--$boundary\r\n".toByteArray(StandardCharsets.UTF_8))
                    out.write("Content-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                    out.write("$value\r\n".toByteArray(StandardCharsets.UTF_8))
                }
                writeField("model", settings.sttModel)
                if (langShort == "zh" || langShort == "en") {
                    writeField("language", langShort)
                }
                if (promptHint.isNotBlank()) {
                    writeField("prompt", promptHint)
                }
                out.write("--$boundary\r\n".toByteArray(StandardCharsets.UTF_8))
                out.write("Content-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\n".toByteArray(StandardCharsets.UTF_8))
                out.write("Content-Type: audio/wav\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out.write(wavBytes)
                out.write("\r\n--$boundary--\r\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(240).orEmpty()
                throw IllegalStateException("STT HTTP $code: ${redactVoiceSecrets(errBody)}")
            }
            val raw = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            return MiniJson.parseObject(raw).str("text").orEmpty()
        } finally {
            conn.disconnect()
        }
    }

    private fun playOpenAiTts(text: String, settings: AgentRuntimeSettings, expectedGen: Long): Boolean {
        val base = settings.effectiveVoiceBaseUrl().trimEnd('/')
        val url = if (base.endsWith("/audio/speech")) base else "$base/audio/speech"
        val body = jsonObject {
            put("model", settings.ttsModel)
            put("voice", settings.ttsVoice)
            put("input", text)
            put("response_format", "wav")
        }.stringify()
        val conn = runCatching { openHttpPost(url) }.getOrNull() ?: return false
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        val voiceKey = settings.effectiveVoiceApiKey()
        if (voiceKey.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer $voiceKey")
        }
        return try {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return false
            val contentType = conn.contentType?.lowercase().orEmpty()
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty() || ttsGeneration.get() != expectedGen) return false

            // Fast duplex AudioTrack path for 16-bit PCM RIFF/WAV (Qwen3-TTS / SAPI from Windows Bridge):
            // gives <20ms instant barge-in cancellation + real-time playback RMS for hardware AEC!
            if (bytes.size >= 44 &&
                bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte()
            ) {
                return playWavBytesViaAudioTrack(bytes, expectedGen)
            }

            val ext = if (contentType.contains("wav")) "wav" else "mp3"
            val tmpFile = File(appContext.cacheDir, "spatial_tts_${expectedGen}_${System.currentTimeMillis()}.$ext")
            tmpFile.writeBytes(bytes)
            mainHandler.post {
                if (ttsGeneration.get() != expectedGen) {
                    tmpFile.delete()
                    return@post
                }
                releaseMediaPlayerLocked()
                runCatching {
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(if (duplexHardwareAec) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        setDataSource(tmpFile.absolutePath)
                        setOnPreparedListener { player ->
                            if (ttsGeneration.get() != expectedGen) {
                                releaseMediaPlayerLocked()
                            } else {
                                if (!usesDuplexMode(settings)) pauseStandbyLocked()
                                ttsPlaybackStartedAtMs = System.currentTimeMillis()
                                _state.update { it.copy(phase = VoiceAssistantPhase.SPEAKING) }
                                player.start()
                            }
                        }
                        setOnCompletionListener {
                            if (mediaPlayer === this) {
                                releaseMediaPlayerLocked()
                            } else {
                                runCatching { release() }
                                tmpFile.delete()
                            }
                            onTtsFinishedLocked(expectedGen)
                        }
                        setOnErrorListener { _, _, _ ->
                            if (mediaPlayer === this) {
                                releaseMediaPlayerLocked()
                            } else {
                                runCatching { release() }
                                tmpFile.delete()
                            }
                            onTtsFinishedLocked(expectedGen)
                            true
                        }
                        prepareAsync()
                    }
                    mediaPlayer = mp
                    activeTtsTempFile = tmpFile
                }.onFailure {
                    tmpFile.delete()
                    onTtsFinishedLocked(expectedGen)
                }
            }
            true
        } catch (err: Throwable) {
            Log.w(TAG, "OpenAI TTS failed, falling back to system TTS: ${err.message}")
            false
        } finally {
            conn.disconnect()
        }
    }

    private fun playWavBytesViaAudioTrack(wavBytes: ByteArray, expectedGen: Long): Boolean {
        val bb = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
        var sampleRate = 24_000
        var channels = 1
        var audioFormat = 1
        var bitsPerSample = 16
        var sawFmt = false
        var sawData = false
        var dataOffset = 44
        var dataSize = 0
        var pos = 12
        while (pos + 8 <= wavBytes.size) {
            val id = String(wavBytes, pos, 4, StandardCharsets.US_ASCII)
            val chunkSize = bb.getInt(pos + 4).toLong() and 0xFFFFFFFFL
            val payloadPos = pos + 8
            if (id == "fmt " && payloadPos + 16 <= wavBytes.size) {
                audioFormat = bb.getShort(payloadPos).toInt() and 0xFFFF
                channels = bb.getShort(payloadPos + 2).toInt().coerceIn(1, 2)
                sampleRate = bb.getInt(payloadPos + 4).coerceIn(8_000, 48_000)
                bitsPerSample = bb.getShort(payloadPos + 14).toInt() and 0xFFFF
                sawFmt = true
            } else if (id == "data") {
                dataOffset = payloadPos
                val avail = (wavBytes.size - payloadPos).toLong().coerceAtLeast(0L)
                dataSize = minOf(chunkSize, avail).toInt()
                sawData = true
                break
            }
            val nextPos = payloadPos.toLong() + chunkSize + (chunkSize and 1L)
            if (nextPos <= pos.toLong() || nextPos > wavBytes.size.toLong()) break
            pos = nextPos.toInt()
        }
        if (!sawFmt || !sawData || audioFormat != 1 || bitsPerSample != 16 || dataSize < 2 || ttsGeneration.get() != expectedGen) {
            return false
        }

        val channelMask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate * channels / 10 * 2)
        val usage = if (duplexHardwareAec) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_ASSISTANT
        }
        var track: AudioTrack? = null
        return try {
            val created = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            val registered = synchronized(audioTrackLock) {
                if (ttsGeneration.get() == expectedGen) {
                    activeAudioTrack = created
                    true
                } else {
                    false
                }
            }
            if (!registered) {
                runCatching { created.release() }
                return false
            }
            track = created
            created.play()
            ttsPlaybackStartedAtMs = System.currentTimeMillis()
            _state.update { it.copy(phase = VoiceAssistantPhase.SPEAKING) }

            val sliceSamples = (sampleRate * channels / 50).coerceAtLeast(256)
            val sliceBytes = sliceSamples * 2
            val pcmShort = ShortArray(sliceSamples)
            var offset = dataOffset
            val end = dataOffset + dataSize
            while (offset + 2 <= end && ttsGeneration.get() == expectedGen) {
                val lenBytes = minOf(sliceBytes, end - offset) and -2
                val sampleCount = lenBytes / 2
                var sumSq = 0.0
                var i = 0
                var b = offset
                while (i < sampleCount) {
                    val lo = wavBytes[b].toInt() and 0xFF
                    val hi = wavBytes[b + 1].toInt()
                    val s = ((hi shl 8) or lo).toShort()
                    pcmShort[i] = s
                    sumSq += s.toDouble() * s.toDouble()
                    i++
                    b += 2
                }
                activePlaybackRms = kotlin.math.sqrt(sumSq / sampleCount).toFloat()
                val written = created.write(pcmShort, 0, sampleCount)
                if (written < 0) break
                offset += lenBytes
            }
            if (ttsGeneration.get() == expectedGen) {
                var drained = 0
                while (drained < 160 && ttsGeneration.get() == expectedGen) {
                    Thread.sleep(20)
                    drained += 20
                }
            }
            if (ttsGeneration.get() == expectedGen) {
                mainHandler.post { onTtsFinishedLocked(expectedGen) }
            }
            true
        } catch (err: Throwable) {
            Log.w(TAG, "AudioTrack WAV playback error: ${err.message}", err)
            false
        } finally {
            activePlaybackRms = 0f
            val localTrack = track
            if (localTrack != null) {
                synchronized(audioTrackLock) {
                    if (activeAudioTrack === localTrack) activeAudioTrack = null
                }
                runCatching { localTrack.stop() }
                runCatching { localTrack.release() }
            }
        }
    }

    private fun speakWithSystemTts(text: String, localeTag: String, expectedGen: Long) {
        mainHandler.post {
            if (ttsGeneration.get() != expectedGen) return@post
            val engine = tts
            if (engine == null) {
                onTtsFinishedLocked(expectedGen)
                return@post
            }
            val started = runCatching {
                pauseStandbyLocked()
                engine.language = if (localeTag.startsWith("zh", ignoreCase = true)) {
                    Locale.SIMPLIFIED_CHINESE
                } else {
                    Locale.US
                }
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "spatial-$expectedGen") == TextToSpeech.SUCCESS
            }.getOrDefault(false)
            if (!started) {
                onTtsFinishedLocked(expectedGen)
            }
        }
    }

    private fun sanitizeForSpeech(raw: String): String {
        val clean = raw
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("[`*_#>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (clean.length <= 140) clean else clean.take(136) + "…"
    }

    internal fun wrapPcmAsWav(
        pcm: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(StandardCharsets.US_ASCII))
            putInt(36 + pcm.size)
            put("WAVE".toByteArray(StandardCharsets.US_ASCII))
            put("fmt ".toByteArray(StandardCharsets.US_ASCII))
            putInt(16)
            putShort(1.toShort())
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(StandardCharsets.US_ASCII))
            putInt(pcm.size)
        }.array()
        return header + pcm
    }

    companion object {
        private const val TAG = "SpatialVoiceAssistant"
        private const val SESSION_IDLE_TIMEOUT_MS = 60_000L
    }
}
