package com.spatialworkbench.agentcore.ai

import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.MiniJson
import com.spatialworkbench.agentcore.json.jsonObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified multi-provider LLM abstraction modeled after Pi's `pi-ai` layer.
 * Supports OpenAI-compatible APIs (OpenAI, DeepSeek, Qwen, Doubao, OpenRouter, Ollama, vLLM),
 * Anthropic Messages API, and Google Gemini REST API with zero third-party HTTP dependencies.
 */
enum class LlmProviderKind(
    val wireId: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
) {
    OPENAI_COMPATIBLE(
        wireId = "openai_compatible",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
    ),
    ANTHROPIC(
        wireId = "anthropic",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-sonnet-4-20250514",
    ),
    GEMINI(
        wireId = "gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-2.5-flash",
    );

    companion object {
        fun parse(raw: String?): LlmProviderKind =
            entries.firstOrNull {
                it.wireId.equals(raw?.trim(), ignoreCase = true) ||
                    it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: OPENAI_COMPATIBLE
    }
}

enum class LlmReasoningEffort(val wireId: String) {
    OFF("off"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    companion object {
        fun parse(raw: String?): LlmReasoningEffort =
            entries.firstOrNull {
                it.wireId.equals(raw?.trim(), ignoreCase = true) ||
                    it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: OFF
    }
}

data class LlmEndpointConfig(
    val provider: LlmProviderKind = LlmProviderKind.OPENAI_COMPATIBLE,
    val baseUrl: String = LlmProviderKind.OPENAI_COMPATIBLE.defaultBaseUrl,
    val apiKey: String = "",
    val model: String = LlmProviderKind.OPENAI_COMPATIBLE.defaultModel,
    val reasoningEffort: LlmReasoningEffort = LlmReasoningEffort.OFF,
    val temperature: Float = 0.25f,
    val maxTokens: Int = 2048,
    val timeoutMs: Int = 45_000,
    val streamingEnabled: Boolean = true,
) {
    fun isConfigured(): Boolean =
        baseUrl.trim().isNotEmpty() && model.trim().isNotEmpty() &&
            (apiKey.trim().isNotEmpty() || isLocalBaseUrl())

    fun isLocalBaseUrl(): Boolean {
        val uri = runCatching { URI.create(baseUrl.trim()) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        return host == "127.0.0.1" ||
            host == "localhost" ||
            host.startsWith("192.168.") ||
            host.startsWith("10.")
    }
}

data class PiToolSpec(
    val name: String,
    val description: String,
    val parametersSchema: JsonObject,
)

data class PiToolCall(
    val id: String,
    val name: String,
    val arguments: JsonObject,
    val parseError: String? = null,
)

sealed interface PiMessage {
    data class System(val content: String) : PiMessage
    data class User(val content: String) : PiMessage
    data class Assistant(
        val content: String = "",
        val toolCalls: List<PiToolCall> = emptyList(),
    ) : PiMessage
    data class ToolResult(
        val toolCallId: String,
        val toolName: String,
        val content: String,
        val isError: Boolean = false,
    ) : PiMessage
}

data class PiAiTurnResult(
    val text: String,
    val toolCalls: List<PiToolCall> = emptyList(),
    val finishReason: String = "stop",
)

interface PiAiClient {
    fun complete(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
        abortFlag: AtomicBoolean,
        onTextDelta: (String) -> Unit,
    ): PiAiTurnResult

    fun abortRequest(abortFlag: AtomicBoolean) {}

    fun abortActiveRequest() {}
}

class PiAiException(message: String, val httpStatus: Int? = null) : RuntimeException(message)

/**
 * Pure JDK `HttpURLConnection` implementation of [PiAiClient] working identically on JVM 11
 * and Android API 35 (Pico Space Pro), with per-run active-socket abort and secret redaction.
 */
class HttpPiAiClient : PiAiClient {
    private val activeConns = ConcurrentHashMap<AtomicBoolean, HttpURLConnection>()

    override fun abortRequest(abortFlag: AtomicBoolean) {
        activeConns.remove(abortFlag)?.let { conn ->
            runCatching { conn.disconnect() }
        }
    }

    override fun abortActiveRequest() {
        val keys = activeConns.keys.toList()
        for (key in keys) {
            abortRequest(key)
        }
    }

    override fun complete(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
        abortFlag: AtomicBoolean,
        onTextDelta: (String) -> Unit,
    ): PiAiTurnResult {
        if (!config.isConfigured()) {
            throw PiAiException("LLM API is not configured. Set baseUrl, model, and apiKey first.")
        }
        if (abortFlag.get()) return PiAiTurnResult("", emptyList(), "aborted")
        return when (config.provider) {
            LlmProviderKind.OPENAI_COMPATIBLE ->
                callOpenAiCompatible(config, messages, tools, abortFlag, onTextDelta)
            LlmProviderKind.ANTHROPIC ->
                callAnthropic(config, messages, tools, abortFlag, onTextDelta)
            LlmProviderKind.GEMINI ->
                callGemini(config, messages, tools, abortFlag, onTextDelta)
        }
    }

    private fun callOpenAiCompatible(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
        abortFlag: AtomicBoolean,
        onTextDelta: (String) -> Unit,
    ): PiAiTurnResult {
        val base = config.baseUrl.trim().trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val wireToCanonical = PiAiProtocolCodec.buildWireToCanonicalMap(tools)
        val body = PiAiProtocolCodec.buildOpenAiRequest(config, messages, tools)
        val conn = openPost(url, config.timeoutMs)
        activeConns[abortFlag] = conn
        if (config.apiKey.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        if (config.streamingEnabled) {
            conn.setRequestProperty("Accept", "text/event-stream, application/json")
        }
        try {
            writeBody(conn, body.stringify())
            val status = conn.responseCode
            if (status !in 200..299) {
                throw PiAiException("LLM HTTP $status: ${redactSecrets(readError(conn), config.apiKey)}", status)
            }
            val contentType = conn.contentType?.lowercase().orEmpty()
            return if (config.streamingEnabled && contentType.contains("text/event-stream")) {
                BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    PiAiProtocolCodec.parseOpenAiSseLines(
                        readLine = {
                            if (abortFlag.get()) {
                                conn.disconnect()
                                null
                            } else {
                                reader.readLine()
                            }
                        },
                        abortFlag = abortFlag,
                        wireToCanonical = wireToCanonical,
                        onTextDelta = onTextDelta,
                    )
                }
            } else {
                val raw = readStream(conn)
                val parsed = PiAiProtocolCodec.parseOpenAiResponse(raw, wireToCanonical)
                if (parsed.text.isNotEmpty()) onTextDelta(parsed.text)
                parsed
            }
        } catch (err: Throwable) {
            if (abortFlag.get()) return PiAiTurnResult("", emptyList(), "aborted")
            throw err
        } finally {
            activeConns.remove(abortFlag, conn)
            conn.disconnect()
        }
    }

    private fun callAnthropic(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
        abortFlag: AtomicBoolean,
        onTextDelta: (String) -> Unit,
    ): PiAiTurnResult {
        if (abortFlag.get()) return PiAiTurnResult("", emptyList(), "aborted")
        val base = config.baseUrl.trim().trimEnd('/')
        val url = if (base.endsWith("/messages")) base else "$base/messages"
        val wireToCanonical = PiAiProtocolCodec.buildWireToCanonicalMap(tools)
        val body = PiAiProtocolCodec.buildAnthropicRequest(config, messages, tools)
        val conn = openPost(url, config.timeoutMs)
        activeConns[abortFlag] = conn
        conn.setRequestProperty("x-api-key", config.apiKey.trim())
        conn.setRequestProperty("anthropic-version", "2023-06-01")
        try {
            writeBody(conn, body.stringify())
            val status = conn.responseCode
            if (status !in 200..299) {
                throw PiAiException("Anthropic HTTP $status: ${redactSecrets(readError(conn), config.apiKey)}", status)
            }
            val parsed = PiAiProtocolCodec.parseAnthropicResponse(readStream(conn), wireToCanonical)
            if (parsed.text.isNotEmpty()) onTextDelta(parsed.text)
            return parsed
        } catch (err: Throwable) {
            if (abortFlag.get()) return PiAiTurnResult("", emptyList(), "aborted")
            throw err
        } finally {
            activeConns.remove(abortFlag, conn)
            conn.disconnect()
        }
    }

    private fun callGemini(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
        abortFlag: AtomicBoolean,
        onTextDelta: (String) -> Unit,
    ): PiAiTurnResult {
        if (abortFlag.get()) return PiAiTurnResult("", emptyList(), "aborted")
        val base = config.baseUrl.trim().trimEnd('/')
        val model = config.model.trim().removePrefix("models/")
        val url = "$base/models/$model:generateContent"
        val wireToCanonical = PiAiProtocolCodec.buildWireToCanonicalMap(tools)
        val body = PiAiProtocolCodec.buildGeminiRequest(config, messages, tools)
        val conn = openPost(url, config.timeoutMs)
        activeConns[abortFlag] = conn
        if (config.apiKey.isNotBlank()) {
            conn.setRequestProperty("x-goog-api-key", config.apiKey.trim())
        }
        try {
            writeBody(conn, body.stringify())
            val status = conn.responseCode
            if (status !in 200..299) {
                throw PiAiException("Gemini HTTP $status: ${redactSecrets(readError(conn), config.apiKey)}", status)
            }
            val parsed = PiAiProtocolCodec.parseGeminiResponse(readStream(conn), wireToCanonical)
            if (parsed.text.isNotEmpty()) onTextDelta(parsed.text)
            return parsed
        } catch (err: Throwable) {
            if (abortFlag.get()) return PiAiTurnResult("", emptyList(), "aborted")
            throw err
        } finally {
            activeConns.remove(abortFlag, conn)
            conn.disconnect()
        }
    }

    private fun openPost(url: String, timeoutMs: Int): HttpURLConnection {
        val uri = runCatching { URI.create(url) }.getOrElse {
            throw PiAiException("Invalid LLM URL: ${it.message}")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            throw PiAiException("Unsupported LLM URL scheme '${scheme ?: ""}' (only http/https allowed)")
        }
        val conn = uri.toURL().openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = timeoutMs.coerceIn(5_000, 120_000)
        conn.readTimeout = timeoutMs.coerceIn(5_000, 120_000)
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        return conn
    }

    private fun writeBody(conn: HttpURLConnection, payload: String) {
        conn.outputStream.use { os ->
            os.write(payload.toByteArray(StandardCharsets.UTF_8))
            os.flush()
        }
    }

    private fun readStream(conn: HttpURLConnection): String =
        conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

    private fun readError(conn: HttpURLConnection): String =
        runCatching {
            conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
        }.getOrNull()?.take(400) ?: conn.responseMessage.orEmpty()

    private fun redactSecrets(raw: String, literalApiKey: String = ""): String {
        var sanitized = raw
        val key = literalApiKey.trim()
        if (key.length >= 8) {
            sanitized = sanitized.replace(key, "[REDACTED]")
        }
        return sanitized
            .replace(Regex("Bearer\\s+[A-Za-z0-9._\\-]+", RegexOption.IGNORE_CASE), "Bearer [REDACTED]")
            .replace(Regex("sk-[A-Za-z0-9_\\-]{8,}"), "sk-[REDACTED]")
            .replace(Regex("AIza[A-Za-z0-9_\\-]{16,}"), "AIza[REDACTED]")
    }
}

internal fun parseToolArgumentsStrict(raw: String): Pair<JsonObject, String?> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return JsonObject() to null
    return runCatching { MiniJson.parseObject(trimmed) to null }
        .getOrElse { err -> JsonObject() to "Malformed JSON tool arguments: ${err.message}" }
}

/**
 * Pure request/response wire codecs for OpenAI-compatible, Anthropic, and Gemini APIs.
 * Automatically encodes dotted canonical tool names (`workspace.get_state`) into strict
 * provider-compliant identifiers (`workspace__get_state` matching `^[a-zA-Z0-9_-]{1,64}$`)
 * and decodes them back on tool calls.
 */
object PiAiProtocolCodec {
    fun encodeToolWireName(canonical: String): String =
        canonical.trim().replace(".", "__").replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)

    fun buildWireToCanonicalMap(tools: List<PiToolSpec>): Map<String, String> =
        tools.associate { encodeToolWireName(it.name) to it.name }

    fun decodeToolWireName(wireName: String, wireToCanonical: Map<String, String>): String =
        wireToCanonical[wireName] ?: wireName.replace("__", ".")

    fun buildOpenAiRequest(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
    ): JsonObject = jsonObject {
        put("model", config.model.trim())
        put("temperature", config.temperature.toDouble())
        put("max_tokens", config.maxTokens)
        put("stream", config.streamingEnabled)
        if (config.reasoningEffort != LlmReasoningEffort.OFF) {
            put("reasoning_effort", config.reasoningEffort.wireId)
        }
        putArray("messages", messages.map { msg ->
            when (msg) {
                is PiMessage.System -> jsonObject {
                    put("role", "system")
                    put("content", msg.content)
                }
                is PiMessage.User -> jsonObject {
                    put("role", "user")
                    put("content", msg.content)
                }
                is PiMessage.Assistant -> jsonObject {
                    put("role", "assistant")
                    put("content", msg.content)
                    if (msg.toolCalls.isNotEmpty()) {
                        putArray("tool_calls", msg.toolCalls.map { tc ->
                            jsonObject {
                                put("id", tc.id)
                                put("type", "function")
                                putObject("function") {
                                    put("name", encodeToolWireName(tc.name))
                                    put("arguments", tc.arguments.stringify())
                                }
                            }
                        })
                    }
                }
                is PiMessage.ToolResult -> jsonObject {
                    put("role", "tool")
                    put("tool_call_id", msg.toolCallId)
                    put("name", encodeToolWireName(msg.toolName))
                    put("content", msg.content)
                }
            }
        })
        if (tools.isNotEmpty()) {
            putArray("tools", tools.map { tool ->
                jsonObject {
                    put("type", "function")
                    putObject("function") {
                        put("name", encodeToolWireName(tool.name))
                        put("description", tool.description)
                        put("parameters", tool.parametersSchema)
                    }
                }
            })
            put("tool_choice", "auto")
        }
    }

    fun parseOpenAiResponse(
        rawJson: String,
        wireToCanonical: Map<String, String> = emptyMap(),
    ): PiAiTurnResult {
        val root = MiniJson.parseObject(rawJson)
        val first = root.arr("choices")?.items?.firstOrNull() as? JsonObject
            ?: throw PiAiException("OpenAI response missing choices[0]")
        val finish = first.str("finish_reason") ?: "stop"
        val message = first.obj("message") ?: JsonObject()
        val text = message.str("content").orEmpty()
        val calls = message.arr("tool_calls")?.items.orEmpty().mapIndexedNotNull { idx, item ->
            val obj = item as? JsonObject ?: return@mapIndexedNotNull null
            val fn = obj.obj("function") ?: return@mapIndexedNotNull null
            val wireName = fn.str("name")?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            val (argsObj, parseErr) = parseToolArgumentsStrict(fn.str("arguments").orEmpty())
            PiToolCall(
                id = obj.str("id").orEmpty().ifBlank { "call_$idx" },
                name = decodeToolWireName(wireName, wireToCanonical),
                arguments = argsObj,
                parseError = parseErr,
            )
        }
        return PiAiTurnResult(text = text, toolCalls = calls, finishReason = finish)
    }

    /**
     * Pure WHATWG SSE frame parser for OpenAI-compatible streams.
     * Buffers multi-line `data:` blocks until blank line and ignores empty keep-alive `data:` frames.
     */
    fun parseOpenAiSseLines(
        readLine: () -> String?,
        abortFlag: AtomicBoolean,
        wireToCanonical: Map<String, String> = emptyMap(),
        onTextDelta: (String) -> Unit,
    ): PiAiTurnResult {
        val textBuf = StringBuilder()
        val toolCallBuilders = LinkedHashMap<Int, PartialToolCall>()
        val eventDataBuf = StringBuilder()
        var finishReason = "stop"
        var done = false

        fun flushEvent() {
            val payload = eventDataBuf.toString().trim()
            eventDataBuf.setLength(0)
            if (payload.isEmpty()) return
            if (payload == "[DONE]") {
                done = true
                return
            }
            val root = runCatching { MiniJson.parseObject(payload) }.getOrNull() ?: return
            root.obj("error")?.let { errObj ->
                val msg = errObj.str("message") ?: errObj.str("type") ?: payload.take(200)
                throw PiAiException("LLM stream error: $msg")
            }
            val choices = root.arr("choices")?.items ?: return
            val first = choices.firstOrNull() as? JsonObject ?: return
            first.str("finish_reason")?.takeIf { it.isNotBlank() }?.let { finishReason = it }
            val delta = first.obj("delta") ?: return
            delta.str("content")?.takeIf { it.isNotEmpty() }?.let { chunk ->
                textBuf.append(chunk)
                onTextDelta(chunk)
            }
            delta.arr("tool_calls")?.items?.forEach { tcVal ->
                val tcObj = tcVal as? JsonObject ?: return@forEach
                val idx = tcObj.int("index") ?: 0
                val builder = toolCallBuilders.getOrPut(idx) { PartialToolCall() }
                tcObj.str("id")?.takeIf { it.isNotBlank() }?.let { builder.id = it }
                val fn = tcObj.obj("function")
                fn?.str("name")?.takeIf { it.isNotBlank() }?.let { builder.name = it }
                fn?.str("arguments")?.let { builder.argsBuf.append(it) }
            }
        }

        while (!done) {
            if (abortFlag.get()) {
                return PiAiTurnResult(textBuf.toString(), emptyList(), "aborted")
            }
            val line = readLine() ?: break
            if (line.isEmpty()) {
                flushEvent()
                continue
            }
            if (line.startsWith(":")) continue
            if (line.startsWith("data:")) {
                val chunk = line.removePrefix("data:").let { if (it.startsWith(" ")) it.substring(1) else it }
                if (chunk == "[DONE]") {
                    flushEvent()
                    done = true
                    break
                }
                if (chunk.isEmpty()) continue
                if (eventDataBuf.isNotEmpty()) eventDataBuf.append('\n')
                eventDataBuf.append(chunk)
            }
        }
        if (!done && eventDataBuf.isNotEmpty()) {
            flushEvent()
        }

        val toolCalls = toolCallBuilders.entries.sortedBy { it.key }.mapNotNull { (idx, b) ->
            if (b.name.isBlank()) return@mapNotNull null
            val (argsObj, parseErr) = parseToolArgumentsStrict(b.argsBuf.toString())
            PiToolCall(
                id = b.id.ifBlank { "call_$idx" },
                name = decodeToolWireName(b.name, wireToCanonical),
                arguments = argsObj,
                parseError = parseErr,
            )
        }
        return PiAiTurnResult(
            text = textBuf.toString(),
            toolCalls = toolCalls,
            finishReason = finishReason,
        )
    }

    fun buildAnthropicRequest(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
    ): JsonObject = jsonObject {
        put("model", config.model.trim())
        if (config.reasoningEffort != LlmReasoningEffort.OFF) {
            val lowerModel = config.model.trim().lowercase()
            val supportsAdaptive = lowerModel.contains("deepseek") ||
                lowerModel.contains("4-6") ||
                lowerModel.contains("4.6")
            if (supportsAdaptive) {
                put("max_tokens", config.maxTokens)
                putObject("thinking") { put("type", "adaptive") }
                putObject("output_config") { put("effort", config.reasoningEffort.wireId) }
            } else {
                val budget = when (config.reasoningEffort) {
                    LlmReasoningEffort.LOW -> 1024
                    LlmReasoningEffort.MEDIUM -> 2048
                    LlmReasoningEffort.HIGH -> 4096
                    LlmReasoningEffort.OFF -> 0
                }
                put("max_tokens", maxOf(config.maxTokens, budget + 1024))
                putObject("thinking") {
                    put("type", "enabled")
                    put("budget_tokens", budget)
                }
            }
        } else {
            put("max_tokens", config.maxTokens)
            put("temperature", config.temperature.toDouble())
        }
        val systemText = messages.filterIsInstance<PiMessage.System>()
            .joinToString("\n\n") { it.content }
        if (systemText.isNotBlank()) {
            put("system", systemText)
        }
        // Coalesce consecutive user / tool_result messages into a single `role: "user"` block list
        // so Anthropic Messages API never rejects adjacent user turns with HTTP 400.
        val convMessages = ArrayList<JsonObject>()
        var pendingUserBlocks: ArrayList<JsonObject>? = null

        fun flushUserBlocks() {
            val blocks = pendingUserBlocks ?: return
            if (blocks.isNotEmpty()) {
                convMessages += jsonObject {
                    put("role", "user")
                    putArray("content", blocks)
                }
            }
            pendingUserBlocks = null
        }

        for (msg in messages) {
            when (msg) {
                is PiMessage.System -> Unit
                is PiMessage.User -> {
                    val blocks = pendingUserBlocks ?: ArrayList<JsonObject>().also { pendingUserBlocks = it }
                    blocks += jsonObject {
                        put("type", "text")
                        put("text", msg.content)
                    }
                }
                is PiMessage.ToolResult -> {
                    val blocks = pendingUserBlocks ?: ArrayList<JsonObject>().also { pendingUserBlocks = it }
                    blocks += jsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", msg.toolCallId)
                        put("content", msg.content)
                        put("is_error", msg.isError)
                    }
                }
                is PiMessage.Assistant -> {
                    flushUserBlocks()
                    val blocks = ArrayList<JsonObject>()
                    if (msg.content.isNotBlank()) {
                        blocks += jsonObject {
                            put("type", "text")
                            put("text", msg.content)
                        }
                    }
                    msg.toolCalls.forEach { tc ->
                        blocks += jsonObject {
                            put("type", "tool_use")
                            put("id", tc.id)
                            put("name", encodeToolWireName(tc.name))
                            put("input", tc.arguments)
                        }
                    }
                    if (blocks.isEmpty()) {
                        blocks += jsonObject {
                            put("type", "text")
                            put("text", " ")
                        }
                    }
                    convMessages += jsonObject {
                        put("role", "assistant")
                        putArray("content", blocks)
                    }
                }
            }
        }
        flushUserBlocks()
        putArray("messages", convMessages)
        if (tools.isNotEmpty()) {
            putArray("tools", tools.map { tool ->
                jsonObject {
                    put("name", encodeToolWireName(tool.name))
                    put("description", tool.description)
                    put("input_schema", tool.parametersSchema)
                }
            })
        }
    }

    fun parseAnthropicResponse(
        rawJson: String,
        wireToCanonical: Map<String, String> = emptyMap(),
    ): PiAiTurnResult {
        val root = MiniJson.parseObject(rawJson)
        val stopReason = root.str("stop_reason") ?: "end_turn"
        val textParts = ArrayList<String>()
        val calls = ArrayList<PiToolCall>()
        root.arr("content")?.items.orEmpty().forEachIndexed { idx, item ->
            val block = item as? JsonObject ?: return@forEachIndexed
            when (block.str("type")) {
                "text" -> block.str("text")?.let { textParts += it }
                "tool_use" -> {
                    val wireName = block.str("name").orEmpty()
                    if (wireName.isNotBlank()) {
                        calls += PiToolCall(
                            id = block.str("id").orEmpty().ifBlank { "toolu_$idx" },
                            name = decodeToolWireName(wireName, wireToCanonical),
                            arguments = block.obj("input") ?: JsonObject(),
                        )
                    }
                }
            }
        }
        return PiAiTurnResult(
            text = textParts.joinToString(""),
            toolCalls = calls,
            finishReason = stopReason,
        )
    }

    fun buildGeminiRequest(
        config: LlmEndpointConfig,
        messages: List<PiMessage>,
        tools: List<PiToolSpec>,
    ): JsonObject = jsonObject {
        val systemText = messages.filterIsInstance<PiMessage.System>()
            .joinToString("\n\n") { it.content }
        if (systemText.isNotBlank()) {
            putObject("systemInstruction") {
                putArray("parts", listOf(jsonObject { put("text", systemText) }))
            }
        }
        putObject("generationConfig") {
            put("temperature", config.temperature.toDouble())
            put("maxOutputTokens", config.maxTokens)
            if (config.reasoningEffort != LlmReasoningEffort.OFF) {
                val lowerModel = config.model.trim().lowercase()
                putObject("thinkingConfig") {
                    if (lowerModel.contains("2.5")) {
                        val budget = when (config.reasoningEffort) {
                            LlmReasoningEffort.LOW -> 1024
                            LlmReasoningEffort.MEDIUM -> 4096
                            LlmReasoningEffort.HIGH -> 8192
                            LlmReasoningEffort.OFF -> 0
                        }
                        put("thinkingBudget", budget)
                    } else {
                        put("thinkingLevel", config.reasoningEffort.wireId.uppercase())
                    }
                }
            }
        }
        // Coalesce consecutive user / functionResponse parts into one `role: "user"` turn.
        val contents = ArrayList<JsonObject>()
        var pendingUserParts: ArrayList<JsonObject>? = null

        fun flushUserParts() {
            val parts = pendingUserParts ?: return
            if (parts.isNotEmpty()) {
                contents += jsonObject {
                    put("role", "user")
                    putArray("parts", parts)
                }
            }
            pendingUserParts = null
        }

        for (msg in messages) {
            when (msg) {
                is PiMessage.System -> Unit
                is PiMessage.User -> {
                    val parts = pendingUserParts ?: ArrayList<JsonObject>().also { pendingUserParts = it }
                    parts += jsonObject { put("text", msg.content) }
                }
                is PiMessage.ToolResult -> {
                    val parts = pendingUserParts ?: ArrayList<JsonObject>().also { pendingUserParts = it }
                    val parsedPayload = runCatching { MiniJson.parseObject(msg.content) }
                        .getOrElse { jsonObject { put("output", msg.content) } }
                    parts += jsonObject {
                        putObject("functionResponse") {
                            put("name", encodeToolWireName(msg.toolName))
                            put("response", parsedPayload)
                        }
                    }
                }
                is PiMessage.Assistant -> {
                    flushUserParts()
                    val parts = ArrayList<JsonObject>()
                    if (msg.content.isNotBlank()) {
                        parts += jsonObject { put("text", msg.content) }
                    }
                    msg.toolCalls.forEach { tc ->
                        parts += jsonObject {
                            putObject("functionCall") {
                                put("name", encodeToolWireName(tc.name))
                                put("args", tc.arguments)
                            }
                        }
                    }
                    if (parts.isEmpty()) {
                        parts += jsonObject { put("text", " ") }
                    }
                    contents += jsonObject {
                        put("role", "model")
                        putArray("parts", parts)
                    }
                }
            }
        }
        flushUserParts()
        putArray("contents", contents)
        if (tools.isNotEmpty()) {
            putArray("tools", listOf(
                jsonObject {
                    putArray("functionDeclarations", tools.map { tool ->
                        jsonObject {
                            put("name", encodeToolWireName(tool.name))
                            put("description", tool.description)
                            put("parameters", tool.parametersSchema)
                        }
                    })
                },
            ))
        }
    }

    fun parseGeminiResponse(
        rawJson: String,
        wireToCanonical: Map<String, String> = emptyMap(),
    ): PiAiTurnResult {
        val root = MiniJson.parseObject(rawJson)
        val cand = root.arr("candidates")?.items?.firstOrNull() as? JsonObject
            ?: throw PiAiException("Gemini response missing candidates[0]")
        val finish = cand.str("finishReason") ?: "STOP"
        val parts = cand.obj("content")?.arr("parts")?.items.orEmpty()
        val textParts = ArrayList<String>()
        val calls = ArrayList<PiToolCall>()
        parts.forEachIndexed { idx, item ->
            val part = item as? JsonObject ?: return@forEachIndexed
            if (part.bool("thought") != true) {
                part.str("text")?.let { textParts += it }
            }
            part.obj("functionCall")?.let { fc ->
                val wireName = fc.str("name").orEmpty()
                if (wireName.isNotBlank()) {
                    calls += PiToolCall(
                        id = "gemini_call_$idx",
                        name = decodeToolWireName(wireName, wireToCanonical),
                        arguments = fc.obj("args") ?: JsonObject(),
                    )
                }
            }
        }
        return PiAiTurnResult(
            text = textParts.joinToString(""),
            toolCalls = calls,
            finishReason = finish,
        )
    }

    private class PartialToolCall {
        var id: String = ""
        var name: String = ""
        val argsBuf: StringBuilder = StringBuilder()
    }
}
