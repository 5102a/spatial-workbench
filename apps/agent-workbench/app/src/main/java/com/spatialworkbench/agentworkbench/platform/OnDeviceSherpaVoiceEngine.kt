package com.spatialworkbench.agentworkbench.platform

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

data class OnDeviceVoiceReadiness(
    val runtimePresent: Boolean = false,
    val modelsBundled: Boolean = false,
    val ready: Boolean = false,
    val sttReady: Boolean = false,
    val ttsReady: Boolean = false,
    val vadReady: Boolean = false,
    val ttsSampleRate: Int = 24_000,
    val statusMessage: String = "",
)

/**
 * 100% on-device embedded neural voice engine powered by Sherpa-ONNX (arm64-v8a):
 * - Neural VAD: Silero VAD (`silero_vad.onnx`, 16kHz / 512-sample frames)
 * - Offline ZH+EN STT: Alibaba FunASR SenseVoiceSmall int8 (`sense-voice/model.int8.onnx`)
 * - Offline ZH+EN Cute Neural TTS: Kokoro-82M v1.1-zh int8 (`kokoro-v1_1/model.int8.onnx`)
 *
 * Uses reflection against `com.k2fsa.sherpa.onnx.*` so the module still compiles and passes
 * JVM tests on fresh clones before optional local binary model packs are fetched, while running
 * full native ONNX Runtime C++ inference on Pico Space Pro when bundled in the APK.
 */
class OnDeviceSherpaVoiceEngine(context: Context) {
    private val appContext = context.applicationContext
    private val initLock = Any()
    private val vadLock = Any()
    private val sttLock = Any()
    private val ttsLock = Any()
    private val released = AtomicBoolean(false)

    @Volatile
    var readiness: OnDeviceVoiceReadiness = OnDeviceVoiceReadiness()
        private set

    @Volatile
    private var vadInstance: Any? = null
    @Volatile
    private var vadComputeMethod: Method? = null
    @Volatile
    private var vadResetMethod: Method? = null

    @Volatile
    private var recognizerInstance: Any? = null
    @Volatile
    private var recCreateStreamMethod: Method? = null
    @Volatile
    private var recDecodeMethod: Method? = null
    @Volatile
    private var recGetResultMethod: Method? = null
    @Volatile
    private var streamAcceptWaveformMethod: Method? = null
    @Volatile
    private var streamReleaseMethod: Method? = null
    @Volatile
    private var resultGetTextMethod: Method? = null

    @Volatile
    private var ttsInstance: Any? = null
    @Volatile
    private var ttsGenerateWithCallbackMethod: Method? = null
    @Volatile
    private var ttsSampleRateValue: Int = 24_000

    fun isRuntimeAvailable(): Boolean = runCatching {
        Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer")
        true
    }.getOrDefault(false)

    fun hasBundledModels(): Boolean {
        val assets = appContext.assets
        val hasStt = assetExists(assets, "$ASSET_ROOT/sense-voice/model.int8.onnx")
        val hasTts = assetExists(assets, "$ASSET_ROOT/kokoro-v1_1/model.int8.onnx")
        return hasStt || hasTts
    }

    fun ensureInitialized(): OnDeviceVoiceReadiness {
        if (released.get()) return readiness
        if (readiness.ready) return readiness
        synchronized(initLock) {
            if (released.get() || readiness.ready) return readiness
            val runtimePresent = isRuntimeAvailable()
            if (!runtimePresent) {
                readiness = OnDeviceVoiceReadiness(
                    runtimePresent = false,
                    modelsBundled = false,
                    ready = false,
                    statusMessage = "Sherpa-ONNX AAR not bundled in APK",
                )
                return readiness
            }
            val modelsBundled = hasBundledModels()
            if (!modelsBundled) {
                readiness = OnDeviceVoiceReadiness(
                    runtimePresent = true,
                    modelsBundled = false,
                    ready = false,
                    statusMessage = "Embedded voice models not bundled in assets/$ASSET_ROOT",
                )
                return readiness
            }

            val modelRoot = File(appContext.filesDir, ASSET_ROOT)
            val t0 = System.currentTimeMillis()
            val extracted = runCatching {
                extractAssetsOnce(appContext.assets, ASSET_ROOT, modelRoot)
                true
            }.onFailure { err ->
                Log.e(TAG, "Failed extracting embedded voice models: ${err.message}", err)
            }.getOrDefault(false)
            if (!extracted) {
                readiness = OnDeviceVoiceReadiness(
                    runtimePresent = true,
                    modelsBundled = true,
                    ready = false,
                    statusMessage = "Failed extracting voice models to internal storage",
                )
                return readiness
            }

            val vadOk = initSileroVad(File(modelRoot, "silero_vad.onnx"))
            val sttOk = initSenseVoiceRecognizer(File(modelRoot, "sense-voice"))
            val ttsOk = initKokoroTts(File(modelRoot, "kokoro-v1_1"))
            val elapsedMs = System.currentTimeMillis() - t0
            Log.i(
                TAG,
                "On-device Sherpa engine initialized in ${elapsedMs}ms (vad=$vadOk, stt=$sttOk, tts=$ttsOk, ttsSr=$ttsSampleRateValue)",
            )
            readiness = OnDeviceVoiceReadiness(
                runtimePresent = true,
                modelsBundled = true,
                ready = sttOk || ttsOk,
                sttReady = sttOk,
                ttsReady = ttsOk,
                vadReady = vadOk,
                ttsSampleRate = ttsSampleRateValue,
                statusMessage = when {
                    sttOk && ttsOk -> "片上离线语音就绪（SenseVoice + Kokoro）"
                    sttOk -> "片上离线识别就绪（SenseVoice）"
                    ttsOk -> "片上离线合成就绪（Kokoro）"
                    else -> "片上离线语音初始化失败"
                },
            )
            return readiness
        }
    }

    fun computeVadProbability(window512: FloatArray): Float? {
        return synchronized(vadLock) {
            if (released.get()) return@synchronized null
            val vad = vadInstance ?: return@synchronized null
            val fn = vadComputeMethod ?: return@synchronized null
            runCatching {
                (fn.invoke(vad, window512) as? Number)?.toFloat()
            }.getOrNull()
        }
    }

    fun resetVad() {
        synchronized(vadLock) {
            if (released.get()) return@synchronized
            val vad = vadInstance ?: return@synchronized
            val fn = vadResetMethod ?: return@synchronized
            runCatching { fn.invoke(vad) }
        }
    }

    fun transcribePcm16(pcm16Bytes: ByteArray, sampleRate: Int = 16_000): String {
        if (pcm16Bytes.size < 640) return ""
        val sampleCount = pcm16Bytes.size / 2
        val floats = FloatArray(sampleCount)
        var i = 0
        var b = 0
        while (i < sampleCount) {
            val lo = pcm16Bytes[b].toInt() and 0xFF
            val hi = pcm16Bytes[b + 1].toInt()
            val sample = (hi shl 8) or lo
            floats[i] = sample / 32768f
            i++
            b += 2
        }
        return transcribeFloatSamples(floats, sampleRate)
    }

    fun transcribeFloatSamples(samples: FloatArray, sampleRate: Int = 16_000): String {
        if (samples.size < 320 || released.get()) return ""
        if (!readiness.sttReady) ensureInitialized()

        return synchronized(sttLock) {
            if (released.get()) return@synchronized ""
            val rec = recognizerInstance ?: return@synchronized ""
            val createStream = recCreateStreamMethod ?: return@synchronized ""
            val decode = recDecodeMethod ?: return@synchronized ""
            val getResult = recGetResultMethod ?: return@synchronized ""
            val acceptWave = streamAcceptWaveformMethod ?: return@synchronized ""
            val releaseStream = streamReleaseMethod ?: return@synchronized ""
            val getText = resultGetTextMethod ?: return@synchronized ""
            val t0 = System.currentTimeMillis()
            val stream = runCatching { createStream.invoke(rec) }.getOrNull() ?: return@synchronized ""
            try {
                acceptWave.invoke(stream, samples, sampleRate)
                decode.invoke(rec, stream)
                val res = getResult.invoke(rec, stream) ?: return@synchronized ""
                val rawText = (getText.invoke(res) as? String).orEmpty()
                val cleaned = cleanSenseVoiceOutput(rawText)
                Log.i(
                    TAG,
                    "On-device STT ${System.currentTimeMillis() - t0}ms (${"%.2f".format(samples.size / sampleRate.toFloat())}s audio) -> '$cleaned'",
                )
                cleaned
            } catch (err: Throwable) {
                Log.w(TAG, "On-device STT decode failed: ${err.message}")
                ""
            } finally {
                runCatching { releaseStream.invoke(stream) }
            }
        }
    }

    /**
     * Stream-synthesize [text] sentence-by-sentence directly on Pico's ARM64 CPU using Kokoro v1.1-zh.
     * Returning `false` from [shouldContinue] aborts native C++ generation immediately for barge-in!
     */
    fun synthesizeStreaming(
        text: String,
        speakerId: Int,
        speed: Float = 1.05f,
        shouldContinue: () -> Boolean,
        onChunk: (samples: FloatArray, sampleRate: Int) -> Unit,
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty() || released.get()) return false
        if (!readiness.ttsReady) ensureInitialized()

        return synchronized(ttsLock) {
            if (released.get() || !shouldContinue()) return@synchronized false
            val tts = ttsInstance ?: return@synchronized false
            val genMethod = ttsGenerateWithCallbackMethod ?: return@synchronized false
            val sr = ttsSampleRateValue
            val t0 = System.currentTimeMillis()
            var totalSamples = 0
            var firstChunkLogged = false
            val callback: Function1<FloatArray, Int> = { chunk ->
                if (!shouldContinue()) {
                    0
                } else {
                    if (chunk.isNotEmpty()) {
                        if (!firstChunkLogged) {
                            firstChunkLogged = true
                            Log.i(TAG, "On-device Kokoro TTS first chunk in ${System.currentTimeMillis() - t0}ms (sid=$speakerId)")
                        }
                        totalSamples += chunk.size
                        onChunk(chunk, sr)
                    }
                    if (shouldContinue()) 1 else 0
                }
            }
            val ok = runCatching {
                genMethod.invoke(tts, clean, speakerId, speed, callback)
                true
            }.onFailure { err ->
                Log.w(TAG, "On-device Kokoro TTS failed: ${err.message}", err)
            }.getOrDefault(false)
            Log.i(
                TAG,
                "On-device Kokoro TTS finished ok=$ok totalMs=${System.currentTimeMillis() - t0} audio=${"%.2f".format(totalSamples / sr.toFloat())}s",
            )
            ok && totalSamples > 0
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        synchronized(vadLock) {
            runCatching { vadInstance?.javaClass?.getMethod("release")?.invoke(vadInstance) }
            vadInstance = null
        }
        synchronized(sttLock) {
            runCatching { recognizerInstance?.javaClass?.getMethod("release")?.invoke(recognizerInstance) }
            recognizerInstance = null
        }
        synchronized(ttsLock) {
            runCatching { ttsInstance?.javaClass?.getMethod("release")?.invoke(ttsInstance) }
            ttsInstance = null
        }
    }

    private fun initSileroVad(modelFile: File): Boolean {
        if (!modelFile.exists()) return false
        return runCatching {
            val sileroCls = Class.forName("com.k2fsa.sherpa.onnx.SileroVadModelConfig")
            val sileroCfg = sileroCls.getConstructor().newInstance()
            sileroCls.getMethod("setModel", String::class.java).invoke(sileroCfg, modelFile.absolutePath)
            sileroCls.getMethod("setThreshold", Float::class.javaPrimitiveType).invoke(sileroCfg, 0.45f)
            sileroCls.getMethod("setMinSilenceDuration", Float::class.javaPrimitiveType).invoke(sileroCfg, 0.50f)
            sileroCls.getMethod("setMinSpeechDuration", Float::class.javaPrimitiveType).invoke(sileroCfg, 0.16f)
            sileroCls.getMethod("setWindowSize", Int::class.javaPrimitiveType).invoke(sileroCfg, 512)
            sileroCls.getMethod("setMaxSpeechDuration", Float::class.javaPrimitiveType).invoke(sileroCfg, 15.0f)

            val vadCfgCls = Class.forName("com.k2fsa.sherpa.onnx.VadModelConfig")
            val vadCfg = vadCfgCls.getConstructor().newInstance()
            vadCfgCls.getMethod("setSileroVadModelConfig", sileroCls).invoke(vadCfg, sileroCfg)
            vadCfgCls.getMethod("setSampleRate", Int::class.javaPrimitiveType).invoke(vadCfg, 16_000)
            vadCfgCls.getMethod("setNumThreads", Int::class.javaPrimitiveType).invoke(vadCfg, 1)
            vadCfgCls.getMethod("setProvider", String::class.java).invoke(vadCfg, "cpu")
            vadCfgCls.getMethod("setDebug", Boolean::class.javaPrimitiveType).invoke(vadCfg, false)

            val vadCls = Class.forName("com.k2fsa.sherpa.onnx.Vad")
            val ctor = vadCls.getConstructor(AssetManager::class.java, vadCfgCls)
            val vad = ctor.newInstance(null, vadCfg)
            val computeM = vadCls.getMethod("compute", FloatArray::class.java)
            val resetM = vadCls.getMethod("reset")
            synchronized(vadLock) {
                if (released.get()) {
                    runCatching { vadCls.getMethod("release").invoke(vad) }
                    return@synchronized false
                }
                vadComputeMethod = computeM
                vadResetMethod = resetM
                vadInstance = vad
                true
            }
        }.onFailure { err ->
            Log.w(TAG, "Silero VAD init failed: ${err.message}", err)
        }.getOrDefault(false)
    }

    private fun initSenseVoiceRecognizer(dir: File): Boolean {
        val modelFile = File(dir, "model.int8.onnx")
        val tokensFile = File(dir, "tokens.txt")
        if (!modelFile.exists() || !tokensFile.exists()) return false
        return runCatching {
            val svCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig")
            val svCfg = svCls.getConstructor().newInstance()
            svCls.getMethod("setModel", String::class.java).invoke(svCfg, modelFile.absolutePath)
            svCls.getMethod("setLanguage", String::class.java).invoke(svCfg, "auto")
            svCls.getMethod("setUseInverseTextNormalization", Boolean::class.javaPrimitiveType).invoke(svCfg, true)

            val modelCfgCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineModelConfig")
            val modelCfg = modelCfgCls.getConstructor().newInstance()
            modelCfgCls.getMethod("setSenseVoice", svCls).invoke(modelCfg, svCfg)
            modelCfgCls.getMethod("setTokens", String::class.java).invoke(modelCfg, tokensFile.absolutePath)
            modelCfgCls.getMethod("setNumThreads", Int::class.javaPrimitiveType).invoke(modelCfg, 4)
            modelCfgCls.getMethod("setProvider", String::class.java).invoke(modelCfg, "cpu")
            modelCfgCls.getMethod("setDebug", Boolean::class.javaPrimitiveType).invoke(modelCfg, false)

            val recCfgCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizerConfig")
            val recCfg = recCfgCls.getConstructor().newInstance()
            recCfgCls.getMethod("setModelConfig", modelCfgCls).invoke(recCfg, modelCfg)
            recCfgCls.getMethod("setDecodingMethod", String::class.java).invoke(recCfg, "greedy_search")

            val recCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer")
            val ctor = recCls.getConstructor(AssetManager::class.java, recCfgCls)
            val rec = ctor.newInstance(null, recCfg)

            val streamCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineStream")
            val resultCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizerResult")
            val createStreamM = recCls.getMethod("createStream")
            val decodeM = recCls.getMethod("decode", streamCls)
            val getResultM = recCls.getMethod("getResult", streamCls)
            val acceptWaveM = streamCls.getMethod("acceptWaveform", FloatArray::class.java, Int::class.javaPrimitiveType)
            val releaseStreamM = streamCls.getMethod("release")
            val getTextM = resultCls.getMethod("getText")
            synchronized(sttLock) {
                if (released.get()) {
                    runCatching { recCls.getMethod("release").invoke(rec) }
                    return@synchronized false
                }
                recCreateStreamMethod = createStreamM
                recDecodeMethod = decodeM
                recGetResultMethod = getResultM
                streamAcceptWaveformMethod = acceptWaveM
                streamReleaseMethod = releaseStreamM
                resultGetTextMethod = getTextM
                recognizerInstance = rec
                true
            }
        }.onFailure { err ->
            Log.e(TAG, "SenseVoice STT init failed: ${err.message}", err)
        }.getOrDefault(false)
    }

    private fun initKokoroTts(dir: File): Boolean {
        val modelFile = File(dir, "model.int8.onnx")
        val voicesFile = File(dir, "voices.bin")
        val tokensFile = File(dir, "tokens.txt")
        val dataDir = File(dir, "espeak-ng-data")
        val dictDir = File(dir, "dict")
        if (!modelFile.exists() || !voicesFile.exists() || !tokensFile.exists()) return false
        return runCatching {
            val lexicons = listOf("lexicon-us-en.txt", "lexicon-zh.txt")
                .map { File(dir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }
            val ruleFsts = listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
                .map { File(dir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }

            val kokoroCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig")
            val kokoroCfg = kokoroCls.getConstructor().newInstance()
            kokoroCls.getMethod("setModel", String::class.java).invoke(kokoroCfg, modelFile.absolutePath)
            kokoroCls.getMethod("setVoices", String::class.java).invoke(kokoroCfg, voicesFile.absolutePath)
            kokoroCls.getMethod("setTokens", String::class.java).invoke(kokoroCfg, tokensFile.absolutePath)
            if (dataDir.isDirectory) {
                kokoroCls.getMethod("setDataDir", String::class.java).invoke(kokoroCfg, dataDir.absolutePath)
            }
            if (dictDir.isDirectory) {
                kokoroCls.getMethod("setDictDir", String::class.java).invoke(kokoroCfg, dictDir.absolutePath)
            }
            if (lexicons.isNotEmpty()) {
                kokoroCls.getMethod("setLexicon", String::class.java).invoke(kokoroCfg, lexicons)
            }
            kokoroCls.getMethod("setLengthScale", Float::class.javaPrimitiveType).invoke(kokoroCfg, 1.0f)

            val ttsModelCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineTtsModelConfig")
            val ttsModelCfg = ttsModelCls.getConstructor().newInstance()
            ttsModelCls.getMethod("setKokoro", kokoroCls).invoke(ttsModelCfg, kokoroCfg)
            ttsModelCls.getMethod("setNumThreads", Int::class.javaPrimitiveType).invoke(ttsModelCfg, 4)
            ttsModelCls.getMethod("setProvider", String::class.java).invoke(ttsModelCfg, "cpu")
            ttsModelCls.getMethod("setDebug", Boolean::class.javaPrimitiveType).invoke(ttsModelCfg, false)

            val ttsCfgCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineTtsConfig")
            val ttsCfg = ttsCfgCls.getConstructor().newInstance()
            ttsCfgCls.getMethod("setModel", ttsModelCls).invoke(ttsCfg, ttsModelCfg)
            if (ruleFsts.isNotEmpty()) {
                ttsCfgCls.getMethod("setRuleFsts", String::class.java).invoke(ttsCfg, ruleFsts)
            }
            ttsCfgCls.getMethod("setMaxNumSentences", Int::class.javaPrimitiveType).invoke(ttsCfg, 1)

            val ttsCls = Class.forName("com.k2fsa.sherpa.onnx.OfflineTts")
            val ctor = ttsCls.getConstructor(AssetManager::class.java, ttsCfgCls)
            val tts = ctor.newInstance(null, ttsCfg)

            val srMethod = ttsCls.getMethod("sampleRate")
            val srVal = (srMethod.invoke(tts) as? Number)?.toInt() ?: 24_000
            val genMethod = ttsCls.getMethod(
                "generateWithCallback",
                String::class.java,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Function1::class.java,
            )
            synchronized(ttsLock) {
                if (released.get()) {
                    runCatching { ttsCls.getMethod("release").invoke(tts) }
                    return@synchronized false
                }
                ttsSampleRateValue = srVal
                ttsGenerateWithCallbackMethod = genMethod
                ttsInstance = tts
                true
            }
        }.onFailure { err ->
            Log.e(TAG, "Kokoro TTS init failed: ${err.message}", err)
        }.getOrDefault(false)
    }

    private fun assetExists(assets: AssetManager, path: String): Boolean = runCatching {
        assets.open(path).use { true }
    }.getOrDefault(false)

    private fun extractAssetsOnce(assets: AssetManager, assetPath: String, destDir: File) {
        val stamp = File(destDir, EXTRACT_STAMP)
        val hasSttAsset = assetExists(assets, "$assetPath/sense-voice/model.int8.onnx")
        val hasTtsAsset = assetExists(assets, "$assetPath/kokoro-v1_1/model.int8.onnx")
        val sttOk = !hasSttAsset || File(destDir, "sense-voice/model.int8.onnx").exists()
        val ttsOk = !hasTtsAsset || File(destDir, "kokoro-v1_1/model.int8.onnx").exists()
        if (stamp.exists() && (hasSttAsset || hasTtsAsset) && sttOk && ttsOk) {
            return
        }
        if (destDir.exists()) {
            destDir.deleteRecursively()
        }
        destDir.mkdirs()
        copyAssetRecursive(assets, assetPath, destDir)
        stamp.writeText("ok")
    }

    private fun copyAssetRecursive(assets: AssetManager, assetPath: String, destFile: File) {
        val children = assets.list(assetPath)
        if (!children.isNullOrEmpty()) {
            destFile.mkdirs()
            for (child in children) {
                copyAssetRecursive(assets, "$assetPath/$child", File(destFile, child))
            }
        } else {
            destFile.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "OnDeviceSherpaEngine"
        private const val ASSET_ROOT = "sherpa-models"
        private const val EXTRACT_STAMP = ".ready_sensevoice2024_kokoro11_v1"

        // Kokoro v1.1-zh speaker IDs (verified from model.int8.onnx speaker_names metadata)
        const val SPEAKER_ZH_CUTE_LIVELY = 11   // zf_017: bright energetic young Chinese girl
        const val SPEAKER_ZH_SWEET_CLEAR = 3    // zf_001: clear sweet young Chinese female
        const val SPEAKER_ZH_SOFT_WARM = 49     // zf_085: soft gentle Chinese girl
        const val SPEAKER_EN_BRIGHT = 0         // af_maple: natural bright young English female

        private val SENSE_VOICE_TAG_REGEX = Regex("<\\|[^|]+\\|>")

        internal fun cleanSenseVoiceOutput(raw: String): String =
            raw.replace(SENSE_VOICE_TAG_REGEX, "")
                .replace(Regex("\\s+"), " ")
                .trim()

        internal fun resolveKokoroSpeakerId(voicePref: String, text: String): Int {
            val hasCjk = text.any { it in '\u4e00'..'\u9fff' }
            val key = voicePref.trim().lowercase()
            key.toIntOrNull()?.let { numeric ->
                if (numeric in 0..102) return numeric
            }
            if (!hasCjk) return SPEAKER_EN_BRIGHT
            return when (key) {
                "sweet", "zf_001" -> SPEAKER_ZH_SWEET_CLEAR
                "soft", "warm", "zf_085" -> SPEAKER_ZH_SOFT_WARM
                "lively", "cute", "zf_017", "alloy", "nova", "" -> SPEAKER_ZH_CUTE_LIVELY
                else -> SPEAKER_ZH_CUTE_LIVELY
            }
        }
    }
}
