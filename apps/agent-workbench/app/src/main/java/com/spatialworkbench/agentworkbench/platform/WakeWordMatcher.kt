package com.spatialworkbench.agentworkbench.platform

import java.net.URI

sealed interface WakeWordMatch {
    val matchedPhrase: String

    data class WakeOnly(override val matchedPhrase: String) : WakeWordMatch

    data class WakeWithCommand(
        override val matchedPhrase: String,
        val command: String,
    ) : WakeWordMatch
}

/**
 * Pure, zero-Android-dependency wake-word matcher & loopback port parser for 星澜 (Nova).
 * Supports Chinese/English multi-phrase wake lists, punctuation/filler stripping, ASR homophone
 * aliases for "星澜" (Qualcomm STT often transcribes 星澜 as 星兰/新兰/星蓝), and strict word-boundary
 * matching for Latin wake phrases so words like "innovation" never false-trigger "nova".
 */
object WakeWordMatcher {
    const val DEFAULT_WAKE_WORDS = "星澜同学,你好星澜,hey nova"

    private val TONGXUE_XINGLAN_ALIASES = listOf(
        "星兰同学",
        "新兰同学",
        "星蓝同学",
        "兴兰同学",
        "心兰同学",
        "星南同学",
        "新南同学",
        "西南同学",
        "新郎同学",
        "青蓝同学",
        "清蓝同学",
        "新来同学",
        "星岚同学",
        "星朗同学",
        "欣兰同学",
        "馨兰同学",
        "星男同学",
    )

    // Full combinatorial Mandarin & regional-accent homophone matrix for "星澜同学"
    // (x/s/q/j/sh + in/ing/i/ian, l/n/r + an/ang/ai/ian/in/ing/a + split "l+an" pairs, tong + xue).
    // Covers >200,000 zero-latency permutations without blocking the microphone thread.
    private val FUZZY_XING_CHARS = setOf(
        '星', '猩', '腥', '惺', '兴', '刑', '形', '型', '行', '幸', '性', '姓', '醒', '省',
        '新', '薪', '辛', '芯', '心', '欣', '昕', '馨', '信', '鑫', '锌',
        '西', '希', '稀', '熙', '溪', '惜', '息', '悉', '吸', '昔', '席', '习', '袭', '锡', '喜', '洗', '细', '戏', '系',
        '青', '清', '轻', '倾', '氢', '晴', '情', '擎', '请', '庆',
        '亲', '侵', '钦', '秦', '琴', '勤', '芹',
        '金', '津', '斤', '筋', '今', '禁', '进', '近', '劲', '紧', '锦', '尽',
        '银', '音', '阴', '因', '茵', '殷', '迎', '营', '盈', '影', '应', '颖',
        '思', '司', '斯', '丝', '诗', '师', '狮', '施', '失', '时', '十', '实', '石', '史', '使', '始',
        '生', '声', '升', '胜', '圣', '盛',
        '仙', '先', '鲜', '纤', '闲', '贤', '弦', '咸', '显', '险', '现', '线', '限', '献',
        '小', '晓', '肖', '萧', '销', '消', '笑',
    )
    private val FUZZY_LAN_CHARS = setOf(
        '澜', '兰', '蓝', '拦', '栏', '婪', '岚', '榄', '览', '懒', '缆', '烂', '滥',
        '难', '南', '男', '楠', '喃', '腩', '暖',
        '狼', '郎', '廊', '朗', '浪', '琅', '榔', '囊', '娘',
        '来', '莱', '赖', '籁', '然', '燃', '染', '冉', '鸾', '峦', '卵', '乱',
        '连', '联', '莲', '怜', '廉', '脸', '练', '炼', '恋', '链', '年', '念', '黏', '粘',
        '林', '淋', '临', '邻', '琳', '霖', '凛', '吝',
        '灵', '凌', '铃', '陵', '零', '龄', '玲', '领', '岭', '令', '宁', '凝', '拧', '柠',
        '拉', '啦', '辣', '蜡', '腊', '娜', '那', '纳', '呐', '拿', '哪', '乐', '勒', '诺', '洛', '落',
        '安', '按', '岸', '暗', '案',
    )
    private val FUZZY_SPLIT_LAN_FIRST = setOf('立', '丽', '利', '理', '李', '里', '力', '历', '妮', '尼', '泥', '你', '拟', '兰', '蓝')
    private val FUZZY_SPLIT_LAN_SECOND = setOf('安', '岸', '按', '暗', '恩', '昂', '阿', '啊')
    private val FUZZY_TONG_CHARS = setOf('同', '通', '童', '铜', '桐', '瞳', '筒', '统', '彤')
    private val FUZZY_XUE_CHARS = setOf('学', '穴', '雪', '鞋', '协', '薛', '血')
    private val FUZZY_GREET_PREFIXES = listOf("你好", "您好", "哈喽", "哈罗", "嗨", "嘿")

    private val PREFIXED_XINGLAN_ALIASES = listOf(
        "你好星兰",
        "你好新兰",
        "你好星蓝",
        "你好兴兰",
        "你好心兰",
    )

    private val BARE_XINGLAN_ALIASES = listOf(
        "星兰",
        "新兰",
        "星蓝",
        "兴兰",
        "心兰",
    )

    private val XIAOLAN_PHONETIC_ALIASES = listOf("小兰", "晓兰")

    private const val MAX_LEADING_FILLER_CHARS = 4

    private val TRAILING_FILLERS = setOf(
        ' ', '\t', '\n', '\r',
        ',', '，', '.', '。', '!', '！', '?', '？', ':', '：', ';', '；', '、',
        '啊', '呀', '呢', '哈', '嗯', '诶', '哎',
    )

    fun parseWakeWords(raw: String): List<String> {
        val seen = LinkedHashSet<String>()
        raw.split(',', '，', '、', ';', '；', '\n').forEach { token ->
            val trimmed = token.trim()
            if (trimmed.isNotEmpty() && seen.none { it.equals(trimmed, ignoreCase = true) }) {
                seen += trimmed
            }
        }
        return seen.toList()
    }

    fun match(candidates: List<String>, rawWakeWords: String): WakeWordMatch? {
        val basePhrases = parseWakeWords(rawWakeWords).ifEmpty { parseWakeWords(DEFAULT_WAKE_WORDS) }
        val expanded = LinkedHashSet<String>(basePhrases)
        if (basePhrases.any { it.equals("星澜同学", ignoreCase = true) }) {
            expanded.addAll(TONGXUE_XINGLAN_ALIASES)
        }
        if (basePhrases.any { it.equals("你好星澜", ignoreCase = true) }) {
            expanded.addAll(PREFIXED_XINGLAN_ALIASES)
        }
        if (basePhrases.any { it.equals("星澜", ignoreCase = true) }) {
            expanded.addAll(BARE_XINGLAN_ALIASES)
        }
        if (basePhrases.any { it.equals("小澜", ignoreCase = true) }) {
            expanded.addAll(XIAOLAN_PHONETIC_ALIASES)
        }

        val sortedPhrases = expanded
            .map { phrase -> phrase to normalizeWithMap(phrase).first }
            .filter { (_, norm) -> norm.isNotEmpty() }
            .sortedByDescending { (_, norm) -> norm.length }

        var fallbackWakeOnly: WakeWordMatch.WakeOnly? = null

        for (candidate in candidates) {
            val trimmed = candidate.trim()
            if (trimmed.isEmpty()) continue
            val (normText, origIndices) = normalizeWithMap(trimmed)
            if (normText.isEmpty()) continue

            for ((displayPhrase, normPhrase) in sortedPhrases) {
                val matchIdx = findPhraseIndex(normText, normPhrase, trimmed, origIndices)
                if (matchIdx < 0) continue

                val endNormIdx = matchIdx + normPhrase.length - 1
                val afterOrigIdx = origIndices[endNormIdx] + 1
                val remainder = stripLeadingFillers(
                    if (afterOrigIdx <= trimmed.length) trimmed.substring(afterOrigIdx) else "",
                )
                if (remainder.isNotEmpty()) {
                    return WakeWordMatch.WakeWithCommand(
                        matchedPhrase = displayPhrase,
                        command = remainder,
                    )
                }
                if (fallbackWakeOnly == null) {
                    fallbackWakeOnly = WakeWordMatch.WakeOnly(matchedPhrase = displayPhrase)
                }
                break
            }

            // Fast 0ms combinatorial phonetic matrix fallback for "星澜同学" / "你好星澜" so all
            // Mandarin & dialect ASR confusions (新郎/西南/青蓝/新来/金立安同学...) trigger instantaneously.
            if (basePhrases.any { it.equals("星澜同学", ignoreCase = true) }) {
                val fuzzySpan = findFuzzyXinglanTongxueSpan(normText)
                if (fuzzySpan != null) {
                    val (fuzzyIdx, fuzzyLen) = fuzzySpan
                    val endNormIdx = fuzzyIdx + fuzzyLen - 1
                    val matchedSlice = normText.substring(fuzzyIdx, fuzzyIdx + fuzzyLen)
                    val afterOrigIdx = origIndices[endNormIdx] + 1
                    val remainder = stripLeadingFillers(
                        if (afterOrigIdx <= trimmed.length) trimmed.substring(afterOrigIdx) else "",
                    )
                    if (remainder.isNotEmpty()) {
                        return WakeWordMatch.WakeWithCommand(
                            matchedPhrase = matchedSlice,
                            command = remainder,
                        )
                    }
                    if (fallbackWakeOnly == null) {
                        fallbackWakeOnly = WakeWordMatch.WakeOnly(matchedPhrase = matchedSlice)
                    }
                }
            }
            if (basePhrases.any { it.equals("你好星澜", ignoreCase = true) }) {
                val greetSpan = findFuzzyGreetXinglanSpan(normText)
                if (greetSpan != null) {
                    val (gIdx, gLen) = greetSpan
                    val endNormIdx = gIdx + gLen - 1
                    val matchedSlice = normText.substring(gIdx, gIdx + gLen)
                    val afterOrigIdx = origIndices[endNormIdx] + 1
                    val remainder = stripLeadingFillers(
                        if (afterOrigIdx <= trimmed.length) trimmed.substring(afterOrigIdx) else "",
                    )
                    if (remainder.isNotEmpty()) {
                        return WakeWordMatch.WakeWithCommand(
                            matchedPhrase = matchedSlice,
                            command = remainder,
                        )
                    }
                    if (fallbackWakeOnly == null) {
                        fallbackWakeOnly = WakeWordMatch.WakeOnly(matchedPhrase = matchedSlice)
                    }
                }
            }
        }
        return fallbackWakeOnly
    }

    /**
     * Lightweight 0ms pre-filter before calling the LLM wake decision model so casual unrelated
     * background sentences never block the duplex microphone loop with an unnecessary HTTP call.
     */
    fun shouldAskDecisionModel(transcript: String, rawWakeWords: String): Boolean {
        val norm = normalizeWithMap(transcript).first
        if (norm.length < 2 || norm.length > 42) return false
        val basePhrases = parseWakeWords(rawWakeWords).ifEmpty { parseWakeWords(DEFAULT_WAKE_WORDS) }
        val isCustomWake = basePhrases.any { phrase ->
            !phrase.equals("星澜同学", ignoreCase = true) &&
                !phrase.equals("你好星澜", ignoreCase = true) &&
                !phrase.equals("hey nova", ignoreCase = true)
        }
        if (isCustomWake) return true
        val head = norm.take(10)
        if (head.any { it in FUZZY_TONG_CHARS } && head.any { it in FUZZY_XUE_CHARS }) return true
        if (head.contains("nova") || head.contains("nover") || head.contains("诺瓦") || head.contains("诺娃") || head.contains("糯瓦")) {
            return true
        }
        if (head.startsWith("你好") || head.startsWith("您好") || head.startsWith("hey") || head.startsWith("hi")) {
            return true
        }
        return false
    }

    private fun findFuzzyXinglanTongxueSpan(normText: String): Pair<Int, Int>? {
        if (normText.length < 4) return null
        val maxStart4 = minOf(MAX_LEADING_FILLER_CHARS, normText.length - 4)
        for (i in 0..maxStart4) {
            if (normText[i] in FUZZY_XING_CHARS &&
                normText[i + 1] in FUZZY_LAN_CHARS &&
                normText[i + 2] in FUZZY_TONG_CHARS &&
                normText[i + 3] in FUZZY_XUE_CHARS
            ) {
                return i to 4
            }
        }
        // Also match 5-char split-vowel ASR outputs like "金立安同学" (jīn + lì-ān + tóng-xué)
        if (normText.length >= 5) {
            val maxStart5 = minOf(MAX_LEADING_FILLER_CHARS, normText.length - 5)
            for (i in 0..maxStart5) {
                if (normText[i] in FUZZY_XING_CHARS &&
                    normText[i + 1] in FUZZY_SPLIT_LAN_FIRST &&
                    normText[i + 2] in FUZZY_SPLIT_LAN_SECOND &&
                    normText[i + 3] in FUZZY_TONG_CHARS &&
                    normText[i + 4] in FUZZY_XUE_CHARS
                ) {
                    return i to 5
                }
            }
        }
        return null
    }

    private fun findFuzzyGreetXinglanSpan(normText: String): Pair<Int, Int>? {
        for (prefix in FUZZY_GREET_PREFIXES) {
            val minLen = prefix.length + 2
            if (normText.length < minLen) continue
            val maxStart = minOf(MAX_LEADING_FILLER_CHARS, normText.length - minLen)
            for (i in 0..maxStart) {
                if (normText.startsWith(prefix, startIndex = i)) {
                    val xIdx = i + prefix.length
                    if (normText[xIdx] in FUZZY_XING_CHARS && normText[xIdx + 1] in FUZZY_LAN_CHARS) {
                        return i to minLen
                    }
                }
            }
        }
        return null
    }

    /**
     * Returns the port if [baseUrl] points to local loopback (`http://127.0.0.1:<port>/...` or
     * `http://localhost:<port>/...`), or null otherwise.
     */
    fun extractLocalLoopbackPort(baseUrl: String): Int? {
        val uri = runCatching { URI.create(baseUrl.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        if (host != "127.0.0.1" && host != "localhost") return null
        val port = uri.port
        return if (port in 1..65535) port else null
    }

    fun buildWhisperPromptHint(rawWakeWords: String): String {
        val phrases = parseWakeWords(rawWakeWords).ifEmpty { parseWakeWords(DEFAULT_WAKE_WORDS) }
        return "${phrases.joinToString("，")}。星澜同学，切到串流工作站、巨幕影院、深色主题、开启透视、关闭右翼、发现远端智能体。"
    }

    private val DISMISSAL_PHRASES = setOf(
        "退下", "退下吧", "休眠", "去休眠", "回到待命", "进入待命", "待命", "待命吧",
        "退出", "退出对话", "结束对话", "停止对话", "关闭对话", "先这样", "先这样吧",
        "不用了", "没事了", "再见", "拜拜", "去休息", "休息吧", "你先休息", "闭嘴",
        "bye", "goodbye", "standby", "gotosleep", "sleep", "dismiss", "exit",
    )

    /**
     * Returns true when a short utterance explicitly asks 星澜 to end the active listening session
     * and return to calm wake-word standby (avoids false positives on longer normal requests).
     */
    fun isDismissalCommand(transcript: String): Boolean {
        val norm = normalizeWithMap(transcript).first
        if (norm.isEmpty() || norm.length > 12) return false
        if (norm in DISMISSAL_PHRASES) return true
        return (norm.startsWith("好的") && norm.removePrefix("好的") in DISMISSAL_PHRASES) ||
            (norm.startsWith("好了") && norm.removePrefix("好了") in DISMISSAL_PHRASES) ||
            (norm.startsWith("行了") && norm.removePrefix("行了") in DISMISSAL_PHRASES)
    }

    private fun normalizeWithMap(text: String): Pair<String, IntArray> {
        val sb = StringBuilder(text.length)
        val indices = IntArray(text.length)
        var outLen = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch.isLetterOrDigit()) {
                sb.append(ch.lowercaseChar())
                indices[outLen++] = i
            }
        }
        return sb.toString() to indices.copyOf(outLen)
    }

    private fun findPhraseIndex(
        normText: String,
        normPhrase: String,
        origText: String,
        origIndices: IntArray,
    ): Int {
        val startsAscii = normPhrase.first().isAsciiLetterOrDigit()
        val endsAscii = normPhrase.last().isAsciiLetterOrDigit()
        var searchFrom = 0
        while (searchFrom <= normText.length - normPhrase.length) {
            val idx = normText.indexOf(normPhrase, startIndex = searchFrom)
            if (idx < 0) return -1
            // Anchor wake words near utterance start (allowing at most short leading fillers like "嗯，"/"诶")
            // so casual mid-sentence mentions ("今天去新兰广场" / "Chevy Nova yesterday") never false-trigger.
            if (idx > MAX_LEADING_FILLER_CHARS) return -1
            val origStart = origIndices[idx]
            val origEnd = origIndices[idx + normPhrase.length - 1]
            val beforeOk = !startsAscii || origStart == 0 || !origText[origStart - 1].isAsciiLetterOrDigit()
            val afterOk = !endsAscii || origEnd + 1 >= origText.length || !origText[origEnd + 1].isAsciiLetterOrDigit()
            if (beforeOk && afterOk) return idx
            searchFrom = idx + 1
        }
        return -1
    }

    private fun Char.isAsciiLetterOrDigit(): Boolean =
        (this in 'a'..'z') || (this in 'A'..'Z') || (this in '0'..'9')

    private fun stripLeadingFillers(raw: String): String {
        var idx = 0
        while (idx < raw.length && raw[idx] in TRAILING_FILLERS) {
            idx++
        }
        return raw.substring(idx).trim()
    }
}

/**
 * Pure, adaptive noise-floor Voice Activity Detection (VAD) utterance segmenter for 40ms PCM16
 * frames (640 samples @ 16kHz mono), calibrated for Pico Space Pro's quiet headset mic gain.
 * Maintains a 400ms pre-roll ring buffer so wake-word onsets ("星澜同学") are never clipped,
 * ignores brief clicks (<240ms), and endpoints snappily after ~640ms silence.
 */
class VadUtteranceSegmenter(
    private val preRollFrames: Int = 10,
    private val onsetFramesRequired: Int = 2,
    private val minSpeechFrames: Int = 6,
    private val silenceEndFrames: Int = 16,
    private val maxUtteranceFrames: Int = 150,
    private val minRmsFloor: Float = 75f,
    private val noiseMultiplier: Float = 2.1f,
) {
    private val preRoll = ArrayDeque<ByteArray>(preRollFrames + 1)
    private val utteranceFrames = ArrayList<ByteArray>()
    private var noiseFloor: Float = 35f
    private var inSpeech: Boolean = false
    private var onsetStreak: Int = 0
    private var speechFrames: Int = 0
    private var silenceFrames: Int = 0

    fun reset() {
        preRoll.clear()
        utteranceFrames.clear()
        inSpeech = false
        onsetStreak = 0
        speechFrames = 0
        silenceFrames = 0
    }

    fun currentNoiseFloor(): Float = noiseFloor

    fun isInSpeech(): Boolean = inSpeech

    /**
     * Feed one 40ms PCM16 frame and its RMS amplitude. Returns concatenated PCM16 utterance bytes
     * (including pre-roll) when a valid speech utterance completes, or null while listening.
     */
    fun feedFrame(pcmBytes: ByteArray, rms: Float): ByteArray? {
        val threshold = maxOf(minRmsFloor, noiseFloor * noiseMultiplier)
        val isVoice = rms >= threshold

        if (!inSpeech) {
            if (isVoice) {
                onsetStreak++
                if (onsetStreak >= onsetFramesRequired) {
                    inSpeech = true
                    speechFrames = onsetStreak
                    silenceFrames = 0
                    utteranceFrames.clear()
                    preRoll.forEach { utteranceFrames.add(it) }
                    utteranceFrames.add(pcmBytes.copyOf())
                    preRoll.clear()
                } else {
                    pushPreRoll(pcmBytes.copyOf())
                }
            } else {
                onsetStreak = 0
                noiseFloor = (noiseFloor * 0.94f + rms * 0.06f).coerceIn(12f, 800f)
                pushPreRoll(pcmBytes.copyOf())
            }
            return null
        }

        utteranceFrames.add(pcmBytes.copyOf())
        if (isVoice) {
            speechFrames++
            silenceFrames = 0
        } else {
            silenceFrames++
        }

        val reachedSilenceEnd = silenceFrames >= silenceEndFrames
        val reachedMaxLen = utteranceFrames.size >= maxUtteranceFrames
        if (!reachedSilenceEnd && !reachedMaxLen) {
            return null
        }

        val valid = speechFrames >= minSpeechFrames
        val totalBytes = if (valid) utteranceFrames.sumOf { it.size } else 0
        val result = if (valid && totalBytes > 0) {
            ByteArray(totalBytes).also { out ->
                var offset = 0
                for (chunk in utteranceFrames) {
                    chunk.copyInto(out, destinationOffset = offset)
                    offset += chunk.size
                }
            }
        } else {
            null
        }
        reset()
        return result
    }

    private fun pushPreRoll(frame: ByteArray) {
        if (preRoll.size >= preRollFrames) {
            preRoll.removeFirst()
        }
        preRoll.addLast(frame)
    }
}
