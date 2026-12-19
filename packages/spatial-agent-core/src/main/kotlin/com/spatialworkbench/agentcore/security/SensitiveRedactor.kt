package com.spatialworkbench.agentcore.security

import com.spatialworkbench.agentcore.json.JsonArray
import com.spatialworkbench.agentcore.json.JsonBool
import com.spatialworkbench.agentcore.json.JsonNull
import com.spatialworkbench.agentcore.json.JsonNumber
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonString
import com.spatialworkbench.agentcore.json.JsonValue
import com.spatialworkbench.agentcore.json.MiniJson
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Shared redaction engine for tool arguments, previews, agent events, and audit records.
 */
object SensitiveRedactor {
    const val DEFAULT_MAX_PREVIEW_CHARS: Int = 512

    private val SENSITIVE_KEYS: Set<String> = setOf(
        "apikey",
        "api_key",
        "token",
        "auth",
        "authorization",
        "bearer",
        "secret",
        "password",
        "passwd",
        "private_key",
        "privatekey",
        "relaytoken",
        "relay_token",
        "nonce",
        "binding_mac",
        "bindingmac",
        "cookie",
        "sessionid",
        "session_id",
        "approversessionproof",
        "approver_session_proof",
        "uisessiontoken",
        "ui_session_token",
    )

    private val URL_SENSITIVE_QUERY_KEYS: Set<String> = setOf(
        "token",
        "access_token",
        "auth",
        "key",
        "api_key",
        "apikey",
        "sig",
        "signature",
        "secret",
        "password",
        "passwd",
        "session",
        "sessionid",
    )

    private val ANSI_ESCAPE = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val PEM_PRIVATE_KEY = Regex(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----",
    )
    private val SK_TOKEN = Regex("sk-[A-Za-z0-9_-]{16,}")
    private val GH_TOKEN = Regex("gh[pousr]_[A-Za-z0-9]{20,}")
    private val AWS_KEY = Regex("AKIA[0-9A-Z]{16}")
    private val BEARER_TOKEN = Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val JWT_TOKEN = Regex("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}")
    private val URL_QUERY_SECRET = Regex(
        "([?&])(token|access_token|auth|key|api_key|apikey|sig|signature|secret|password|passwd|session|sessionid)=([^&#\\s]*)",
        RegexOption.IGNORE_CASE,
    )
    private val INLINE_SECRET_ASSIGN = Regex(
        "(?i)(password|passwd|secret|api_key|apikey|access_token|relay_token|relaytoken)\\s*([:=])\\s*\"?([^\\s\"',;}]+)\"?",
    )

    fun redactText(raw: String, maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS): String {
        val scrubbed = redactSecretsInText(stripControlChars(raw))
        return truncate(scrubbed, maxChars)
    }

    fun redactUrl(rawUrl: String): String {
        val cleaned = stripControlChars(rawUrl)
        val queryIdx = cleaned.indexOf('?')
        if (queryIdx < 0) return redactSecretsInText(cleaned)
        val base = cleaned.substring(0, queryIdx)
        val rest = cleaned.substring(queryIdx + 1)
        val hashIdx = rest.indexOf('#')
        val query = if (hashIdx >= 0) rest.substring(0, hashIdx) else rest
        val fragment = if (hashIdx >= 0) rest.substring(hashIdx) else ""
        val sanitizedParams = query.split('&').mapNotNull { pair ->
            if (pair.isEmpty()) return@mapNotNull null
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            if (key.lowercase() in URL_SENSITIVE_QUERY_KEYS) {
                "$key=[REDACTED]"
            } else {
                pair
            }
        }
        val rebuilt = if (sanitizedParams.isEmpty()) base else "$base?${sanitizedParams.joinToString("&")}"
        return redactSecretsInText(rebuilt + fragment)
    }

    fun redactArgsJson(
        toolName: String,
        rawArgsJson: String,
        maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS,
    ): String {
        val parsed = runCatching { MiniJson.parseObject(rawArgsJson) }.getOrNull()
            ?: return redactText(rawArgsJson, maxChars)
        return redactArgsPreview(toolName, parsed, maxChars)
    }

    fun redactArgsPreview(
        toolName: String,
        args: JsonObject,
        maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS,
    ): String {
        val canonicalTool = AcpToolNameNormalizer.normalize(toolName) ?: toolName.trim().lowercase()
        val redacted = redactObject(canonicalTool, args, depth = 0)
        return truncate(stripControlChars(redacted.stringify()), maxChars)
    }

    fun redactObject(
        canonicalTool: String,
        obj: JsonObject,
        depth: Int = 0,
    ): JsonObject {
        if (depth > 8) return JsonObject(mapOf("_truncated" to JsonString("[MAX_DEPTH]")))
        val out = LinkedHashMap<String, JsonValue>()
        for ((key, value) in obj.fields) {
            val safeKey = stripControlChars(key)
            val keyLower = key.lowercase()
            if (keyLower in SENSITIVE_KEYS) {
                out[safeKey] = JsonString("[REDACTED]")
                continue
            }
            if (depth == 0) {
                when {
                    canonicalTool == "stream.send_input" && keyLower == "text" && value is JsonString -> {
                        out[safeKey] = JsonString("[REDACTED len=${value.value.length}]")
                        continue
                    }
                    canonicalTool == "workspace.write_file" && keyLower == "content" && value is JsonString -> {
                        val bytes = value.value.toByteArray(StandardCharsets.UTF_8)
                        val hash = sha256Hex(bytes).take(16)
                        out[safeKey] = JsonString("[REDACTED len=${bytes.size} sha256=$hash]")
                        continue
                    }
                    canonicalTool == "mcp.call_tool" && keyLower == "arguments" && value is JsonObject -> {
                        out[safeKey] = summarizeMcpArguments(value)
                        continue
                    }
                    (canonicalTool == "web.fetch" || canonicalTool == "web.search") &&
                        keyLower == "url" && value is JsonString -> {
                        out[safeKey] = JsonString(redactUrl(value.value))
                        continue
                    }
                }
            }
            out[safeKey] = redactValue(canonicalTool, value, depth + 1)
        }
        return JsonObject(out)
    }

    private fun summarizeMcpArguments(args: JsonObject): JsonObject {
        val summary = LinkedHashMap<String, JsonValue>()
        for ((k, v) in args.fields) {
            val safeKey = stripControlChars(k)
            if (k.lowercase() in SENSITIVE_KEYS) {
                summary[safeKey] = JsonString("[REDACTED]")
            } else {
                val descriptor = when (v) {
                    JsonNull -> "null"
                    is JsonBool -> "bool"
                    is JsonNumber -> "number"
                    is JsonString -> "string(len=${v.value.length})"
                    is JsonArray -> "array(size=${v.size})"
                    is JsonObject -> "object(keys=${v.fields.size})"
                }
                summary[safeKey] = JsonString(descriptor)
            }
        }
        return JsonObject(summary)
    }

    private fun redactValue(canonicalTool: String, value: JsonValue, depth: Int): JsonValue = when (value) {
        JsonNull, is JsonBool, is JsonNumber -> value
        is JsonString -> JsonString(redactSecretsInText(stripControlChars(value.value)))
        is JsonArray -> {
            if (depth > 8) {
                JsonString("[MAX_DEPTH]")
            } else {
                JsonArray(value.items.take(32).map { redactValue(canonicalTool, it, depth + 1) })
            }
        }
        is JsonObject -> redactObject(canonicalTool, value, depth)
    }

    fun stripControlChars(raw: String): String {
        val withoutAnsi = ANSI_ESCAPE.replace(raw, "")
        val sb = StringBuilder(withoutAnsi.length)
        for (ch in withoutAnsi) {
            if (ch == '\r' || ch == '\n' || ch.code < 0x20 || ch.code == 0x7F) {
                sb.append(' ')
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun redactSecretsInText(input: String): String {
        var out = PEM_PRIVATE_KEY.replace(input, "[REDACTED_PRIVATE_KEY]")
        out = SK_TOKEN.replace(out, "[REDACTED_KEY]")
        out = GH_TOKEN.replace(out, "[REDACTED_TOKEN]")
        out = AWS_KEY.replace(out, "[REDACTED_AWS_KEY]")
        out = BEARER_TOKEN.replace(out, "Bearer [REDACTED]")
        out = JWT_TOKEN.replace(out, "[REDACTED_JWT]")
        out = URL_QUERY_SECRET.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}=[REDACTED]" }
        out = INLINE_SECRET_ASSIGN.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]" }
        return out
    }

    private fun truncate(text: String, maxChars: Int): String {
        val limit = maxChars.coerceAtLeast(16)
        return if (text.length <= limit) text else text.take(limit - 3) + "..."
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hex = CharArray(digest.size * 2)
        val chars = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = chars[v ushr 4]
            hex[i * 2 + 1] = chars[v and 0x0F]
        }
        return String(hex)
    }
}
