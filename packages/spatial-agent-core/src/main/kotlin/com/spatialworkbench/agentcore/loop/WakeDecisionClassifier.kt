package com.spatialworkbench.agentcore.loop

import com.spatialworkbench.agentcore.ai.HttpPiAiClient
import com.spatialworkbench.agentcore.ai.LlmEndpointConfig
import com.spatialworkbench.agentcore.ai.LlmReasoningEffort
import com.spatialworkbench.agentcore.ai.PiAiClient
import com.spatialworkbench.agentcore.ai.PiMessage
import com.spatialworkbench.agentcore.json.MiniJson
import java.util.concurrent.atomic.AtomicBoolean

data class WakeDecisionResult(
    val shouldWake: Boolean,
    val command: String = "",
    val confidence: Float = 1.0f,
    val rawResponse: String = "",
    val error: String? = null,
)

/**
 * Fast, zero-thinking semantic & phonetic wake-word decision gate powered by a lightweight LLM
 * (`reasoningEffort = OFF`, `temperature = 0`, strict JSON output).
 *
 * Handles fuzzy Mandarin/dialect homophones, n/l & in/ing confusion, and noisy ASR outputs
 * (e.g. "新南同学", "青蓝同学", "新来同学", "星男同学", "Hey Nover") for ANY configured wake phrase,
 * while rejecting casual unrelated speech.
 */
class WakeDecisionClassifier(
    private val aiClient: PiAiClient = HttpPiAiClient(),
) {
    fun decide(
        transcript: String,
        wakeWords: String,
        baseConfig: LlmEndpointConfig,
        abortFlag: AtomicBoolean = AtomicBoolean(false),
    ): WakeDecisionResult {
        val clean = transcript.trim()
        val effectiveLen = clean.count { it.isLetterOrDigit() }
        // Skip single-character fillers ("哦", "嗯") or very long essays unlikely to be a wake call.
        if (effectiveLen < 2 || effectiveLen > 60) {
            return WakeDecisionResult(shouldWake = false)
        }
        if (!baseConfig.isConfigured() || abortFlag.get()) {
            return WakeDecisionResult(shouldWake = false)
        }

        val fastConfig = baseConfig.copy(
            reasoningEffort = LlmReasoningEffort.OFF,
            temperature = 0.0f,
            maxTokens = 64,
            timeoutMs = minOf(baseConfig.timeoutMs, 3_500),
            streamingEnabled = false,
        )

        val systemPrompt = buildString {
            append("你是语音助手的唤醒词语义与谐音决策模型。目标唤醒口令：")
            append(wakeWords.trim().ifBlank { "星澜同学,你好星澜,hey nova" })
            append("。\n")
            append("判断输入的语音识别(ASR)文本开头（允许极短语气词如诶/嗯/喂）是否是在呼叫/唤醒助手。\n")
            append("关键规则：\n")
            append("1. 充分包容 ASR 常见同音字、近音字、声调偏差、平翘舌、n/l 混淆、in/ing 混淆、丢韵母（例如“星澜同学”可能被识别成“新南同学/青蓝同学/清蓝同学/新来同学/欣兰同学/星男同学/星朗同学/行蓝同学/星然同学”，“Hey Nova”可能被识别成“Hey Nover/Hi Nova”等），只要读音明显是在叫目标口令，wake=true。\n")
            append("2. 日常普通聊天、自言自语、未呼唤助手的句子（如“全局就是一个共享”“是真的太慢了”“今天天气不错”）必须判定 wake=false。\n")
            append("3. 若 wake=true，请把唤醒口令及其后的标点/语气词去掉，把剩余指令放入 command；仅呼叫无指令时 command 为空字符串。\n")
            append("4. 只输出单行严格 JSON，禁止任何额外文字或代码块：{\"wake\":true,\"command\":\"\"}")
        }

        return runCatching {
            val res = aiClient.complete(
                config = fastConfig,
                messages = listOf(
                    PiMessage.System(systemPrompt),
                    PiMessage.User("ASR文本：$clean"),
                ),
                tools = emptyList(),
                abortFlag = abortFlag,
                onTextDelta = {},
            )
            parseDecisionJson(res.text).copy(rawResponse = res.text.take(120))
        }.getOrElse { err ->
            WakeDecisionResult(shouldWake = false, error = err.message ?: err.javaClass.simpleName)
        }
    }

    internal fun parseDecisionJson(raw: String): WakeDecisionResult {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) {
            return WakeDecisionResult(shouldWake = false)
        }
        val jsonSlice = trimmed.substring(start, end + 1)
        return runCatching {
            val obj = MiniJson.parseObject(jsonSlice)
            val wake = obj.bool("wake") ?: false
            val cmd = if (wake) obj.str("command").orEmpty().trim() else ""
            WakeDecisionResult(shouldWake = wake, command = cmd)
        }.getOrElse {
            WakeDecisionResult(shouldWake = false)
        }
    }
}
