package com.spatialworkbench.agentcore.loop

import com.spatialworkbench.agentcore.ai.HttpPiAiClient
import com.spatialworkbench.agentcore.ai.LlmEndpointConfig
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import com.spatialworkbench.agentcore.ai.PiAiClient
import com.spatialworkbench.agentcore.ai.PiMessage
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated fast spoken-style rewriter that transforms rich, structured agent replies into
 * crisp, warm, natural spoken sentences suitable for TTS playback — explicitly forcing
 * [LlmReasoningEffort.OFF] (no thinking tokens) on the same fast model (e.g. `deepseek-v4.1-flash`)
 * so the main Agent's reasoning model stays untouched while voice output stays cute and concise.
 */
class SpokenSpeechRewriter(
    private val aiClient: PiAiClient = HttpPiAiClient(),
) {
    fun rewriteForSpeech(
        rawReply: String,
        baseConfig: LlmEndpointConfig,
        isZh: Boolean,
        abortFlag: AtomicBoolean = AtomicBoolean(false),
    ): String {
        val trimmed = rawReply.trim()
        if (trimmed.isEmpty()) return ""
        if (isAlreadyCrispSpokenText(trimmed)) {
            return trimmed
        }
        if (!baseConfig.isConfigured() || abortFlag.get()) {
            return fallbackSanitize(trimmed)
        }
        val fastConfig = baseConfig.copy(
            reasoningEffort = LlmReasoningEffort.OFF,
            temperature = 0.5f,
            maxTokens = 220,
            timeoutMs = minOf(baseConfig.timeoutMs, 18_000),
            streamingEnabled = false,
        )
        val systemPrompt = if (isZh) {
            "你是空间智能助手「星澜」的口播文本整理器。请把输入的智能体回复整理成 1 到 3 句自然、清晰、像真人口播一样的标准中文口语：" +
                "语气平和干练，不要装可爱、不要用“好嘞/呀/啦”等刻意卖萌词；保留核心结论、关键事实和明确结果；" +
                "严禁包含 Markdown、星号、代码块、URL、文件路径、编号列表、JSON 或英文枚举名；" +
                "总长度控制在 100 字以内，直接输出最终要播报的句子，不要加前缀或引号。"
        } else {
            "You are Nova's spoken-voice editor. Convert the assistant reply into 1 to 2 clear, calm, natural human-sounding spoken sentences " +
                "keeping the key facts and outcomes, with zero markdown, code, URLs, paths, bullet lists, or enum constants. " +
                "Keep it under 45 words and output only the final spoken text."
        }
        return runCatching {
            val res = aiClient.complete(
                config = fastConfig,
                messages = listOf(
                    PiMessage.System(systemPrompt),
                    PiMessage.User(trimmed.take(2400)),
                ),
                tools = emptyList(),
                abortFlag = abortFlag,
                onTextDelta = {},
            )
            val spoken = fallbackSanitize(res.text)
            spoken.ifBlank { fallbackSanitize(trimmed) }
        }.getOrElse {
            fallbackSanitize(trimmed)
        }
    }

    internal fun isAlreadyCrispSpokenText(text: String): Boolean {
        if (text.length > 34) return false
        if (text.contains('\n') || text.contains("http://") || text.contains("https://")) return false
        if (text.contains("```") || text.contains('`') || text.contains('*') || text.contains('#')) return false
        if (Regex("[A-Z]{3,}_[A-Z]{2,}").containsMatchIn(text)) return false
        if (Regex("^\\s*([-•]|\\d+[.)])\\s+").containsMatchIn(text)) return false
        return true
    }

    internal fun fallbackSanitize(raw: String): String {
        val clean = raw
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("https?://\\S+"), " ")
            .replace(Regex("(?m)^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|?\\s*$"), " ")
            .replace('|', ' ')
            .replace(Regex("[`*_#>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (clean.length <= 130) clean else clean.take(126) + "…"
    }
}
