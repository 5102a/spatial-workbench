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
import java.net.URLDecoder
import java.util.Locale

/**
 * Shared redaction engine for tool arguments, previews, agent events, and audit records.
 */
object SensitiveRedactor {
    const val DEFAULT_MAX_PREVIEW_CHARS: Int = 512

    private val ANSI_ESCAPE = Regex("\\u001B\\[[0-9;]*[A-Za-z]")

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
        "api-key",
        "access_token",
        "refresh_token",
        "auth_token",
        "private_key",
        "privatekey",
        "x-api-key",
        "xapikey",
        "client_secret",
        "aws_secret_access_key",
        "aws_secret_key",
        "passphrase",
        "secret_key",
        "sig",
        "signature",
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
    ).map { canonicalKey(it) }.toSet()

    private val URL_SENSITIVE_QUERY_KEYS: Set<String> = setOf(
        "token",
        "access_token",
        "refresh_token",
        "auth_token",
        "auth",
        "authorization",
        "key",
        "api_key",
        "api-key",
        "apikey",
        "sig",
        "signature",
        "secret",
        "password",
        "passwd",
        "session",
        "sessionid",
        "session_id",
        "cookie",
        "nonce",
        "relay_token",
        "relaytoken",
        "binding_mac",
        "bindingmac",
        "approver_session_proof",
        "approversessionproof",
        "ui_session_token",
        "uisessiontoken",
        "private_key",
        "privatekey",
        "x-api-key",
        "xapikey",
        "client_secret",
        "aws_secret_access_key",
        "aws_secret_key",
        "passphrase",
        "secret_key",
    ).map { canonicalKey(it) }.toSet()

    /**
     * Canonical key suffixes that mark a compound key as secret-bearing (`client_secret`,
     * `x-api-key`, `db_password`, `id_token`, ...). Exact matching alone would let such keys
     * through. `token` covers the whole `*token` family (`access_token`, `csrftoken`, ...);
     * bare `key` is intentionally absent so `public_key` stays readable.
     */
    private val SENSITIVE_KEY_SUFFIXES: Set<String> = setOf(
        "apikey",
        "secret",
        "password",
        "passwd",
        "privatekey",
        "passphrase",
        "token",
        "jwt",
        "sessionkey",
    )

    private fun isSensitiveKey(canonical: String): Boolean =
        canonical.isNotEmpty() &&
            (canonical in SENSITIVE_KEYS || SENSITIVE_KEY_SUFFIXES.any { canonical.endsWith(it) })

    private fun isSensitiveQueryKey(canonical: String): Boolean =
        canonical.isNotEmpty() &&
            (canonical in URL_SENSITIVE_QUERY_KEYS || SENSITIVE_KEY_SUFFIXES.any { canonical.endsWith(it) })

    private val PEM_PRIVATE_KEY = Regex(
        "-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----",
    )
    private val SK_TOKEN = Regex("sk-[A-Za-z0-9_-]{16,}")
    private val GH_TOKEN = Regex("gh[pousr]_[A-Za-z0-9]{20,}")
    private val AWS_KEY = Regex("AKIA[0-9A-Z]{16}")
    private val BEARER_TOKEN = Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{8,}")
    private val JWT_TOKEN = Regex("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}")
    private val URL_QUERY_SECRET = Regex(
        "([?&#])(token|access_token|refresh_token|auth_token|authorization|auth|key|api_key|api-key|apikey|sig|signature|secret|password|passwd|session|sessionid|session_id|cookie|nonce|id_token|bearer_token|csrftoken|session_key|sessionkey|jwt|binding_mac|bindingmac|approver_session_proof|approversessionproof|ui_session_token|uisessiontoken|relay_token|relaytoken|private_key|privatekey|passphrase|client_secret|aws_secret_access_key|aws_secret_key|secret_key|x-api-key|xapikey)=([^&#\\s]*)",
        RegexOption.IGNORE_CASE,
    )
    private val INLINE_SECRET_ASSIGN = Regex(
        "(?i)\\b(password|passwd|secret|api_key|api-key|apikey|access_token|refresh_token|auth_token|authorization|auth|token|id_token|bearer_token|csrftoken|session_key|sessionkey|jwt|signature|sig|relay_token|relaytoken|bearer|cookie|nonce|session_id|sessionid|binding_mac|bindingmac|approver_session_proof|approversessionproof|ui_session_token|uisessiontoken|private_key|privatekey|passphrase|client_secret|aws_secret_access_key|aws_secret_key|secret_key|x-api-key|xapikey)\\b\\s*([:=])\\s*[\"']?([^\\s\"',;&#}]+)[\"']?",
    )
    private val SCHEME_URL = Regex(
        "(?i)(?<![A-Za-z0-9+.-])[A-Za-z][A-Za-z0-9+.-]*://[^\\s\"'<>]+",
    )
    private val PROTOCOL_RELATIVE_URL = Regex(
        "(?<![A-Za-z0-9+.:/-])//[^\\s\"'<>]*@[^\\s\"'<>]+",
    )
    private val SCHEME_AUTHORITY_PREFIX = Regex("^(?:[A-Za-z][A-Za-z0-9+.-]*:)?//")

    fun redactText(raw: String, maxChars: Int = DEFAULT_MAX_PREVIEW_CHARS): String {
        val scrubbed = redactTextValue(raw)
        return truncate(scrubbed, maxChars)
    }

    fun redactUrl(rawUrl: String): String {
        val cleaned = stripControlChars(rawUrl)
        // Leading whitespace/control characters/BOM must not hide the scheme or protocol-relative
        // authority from the anchored userinfo parser. Drop that prefix from the sanitized URL
        // while leaving any trailing whitespace in the base untouched.
        val bodyStart = urlBodyStart(cleaned)
        val body = cleaned.substring(bodyStart)
        val queryIdx = body.indexOf('?')
        val hashIdx = body.indexOf('#')
        val baseEnd = listOf(queryIdx, hashIdx).filter { it >= 0 }.minOrNull() ?: body.length
        val base = stripUrlUserInfo(body.substring(0, baseEnd))
        val query = if (queryIdx >= 0 && (hashIdx < 0 || queryIdx < hashIdx)) {
            body.substring(queryIdx + 1, if (hashIdx >= 0) hashIdx else body.length)
        } else {
            ""
        }
        val fragment = if (hashIdx >= 0) body.substring(hashIdx + 1) else ""
        val sanitizedQuery = sanitizeQueryParams(query)
        val sanitizedFragment = sanitizeFragmentParams(fragment)
        val rebuilt = StringBuilder(base)
        if (queryIdx >= 0) {
            rebuilt.append('?').append(sanitizedQuery)
        }
        if (hashIdx >= 0) {
            rebuilt.append('#').append(sanitizedFragment)
        }
        return redactSecretsInText(rebuilt.toString())
    }

    private fun urlBodyStart(cleaned: String): Int {
        var i = 0
        while (i < cleaned.length) {
            val cp = cleaned.codePointAt(i)
            val leading = cp == '\uFEFF'.code ||
                Character.isWhitespace(cp) ||
                Character.isSpaceChar(cp) ||
                Character.isISOControl(cp) ||
                Character.getType(cp) == Character.FORMAT.toInt()
            if (leading) {
                i += Character.charCount(cp)
            } else {
                break
            }
        }
        return i
    }

    /**
     * Remove URL authority userinfo (`scheme://user:pass@host`) while keeping scheme, host,
     * port, and path intact for diagnostics. Uses the last `@` inside the authority so raw or
     * encoded `@` characters in credentials cannot leave a username/password tail behind.
     */
    private fun stripUrlUserInfo(base: String): String {
        val prefix = SCHEME_AUTHORITY_PREFIX.find(base) ?: return base
        val authorityStart = prefix.range.last + 1
        val pathIdx = base.indexOf('/', authorityStart)
        val authorityEnd = if (pathIdx < 0) base.length else pathIdx
        val atIdx = base.lastIndexOf('@', authorityEnd - 1)
        if (atIdx < authorityStart) return base
        return base.substring(0, authorityStart) + "[REDACTED]" + base.substring(atIdx)
    }

    private fun sanitizeQueryParams(raw: String): String {
        if (raw.isEmpty()) return raw
        return raw.split('&').mapNotNull { pair ->
            if (pair.isEmpty()) return@mapNotNull null
            val eqIdx = pair.indexOf('=')
            val rawKey = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            val decodedKey = runCatching { URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name()) }
                .getOrDefault(rawKey)
            val normalizedKey = canonicalKey(decodedKey)
            if (isSensitiveQueryKey(normalizedKey)) {
                "$rawKey=[REDACTED]"
            } else {
                pair
            }
        }.joinToString("&")
    }

    private fun sanitizeFragmentParams(raw: String): String {
        if (raw.isEmpty()) return raw
        // Fragments can be a direct parameter list (#token=...), an in-fragment query
        // (#/path?token=...), or a mixed route plus parameters. Preserve route text and
        // redact sensitive parameter values in every segment.
        val qIdx = raw.indexOf('?')
        if (qIdx >= 0) {
            val route = raw.substring(0, qIdx)
            val query = raw.substring(qIdx + 1)
            return "$route?${sanitizeQueryParams(query)}"
        }
        return sanitizeQueryParams(raw)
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
        val canonicalTool = AcpToolNameNormalizer.normalize(toolName) ?: toolName.trim().lowercase(Locale.ROOT)
        val redacted = redactObject(canonicalTool, args, depth = 0)
        return truncate(stripControlChars(redacted.stringify()), maxChars)
    }

    /**
     * Recursively redact a JSON value while preserving JSON types and container structure.
     * Used for tool results before they enter model history or execution records.
     */
    fun redactJsonValue(value: JsonValue): JsonValue = when (value) {
        JsonNull, is JsonBool, is JsonNumber -> value
        is JsonString -> JsonString(redactTextValue(value.value))
        is JsonArray -> JsonArray(value.items.map { redactJsonValue(it) })
        is JsonObject -> redactObject("", value, depth = 0)
    }

    /**
     * Parse and recursively redact a serialized JSON tool result. Returns valid JSON with
     * secret-bearing fields and inline/URL tokens replaced, preserving arrays and objects.
     */
    fun redactJsonString(rawJson: String): String {
        val parsed = runCatching { MiniJson.parse(rawJson) }.getOrNull()
        if (parsed == null) {
            return redactText(rawJson, maxChars = Int.MAX_VALUE)
        }
        return redactJsonValue(parsed).stringify()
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
            val keyLower = normalizeKey(key)
            if (isSensitiveKey(keyLower)) {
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
            if (isSensitiveKey(normalizeKey(k))) {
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
        is JsonString -> JsonString(redactTextValue(value.value))
        is JsonArray -> {
            if (depth > 8) {
                JsonString("[MAX_DEPTH]")
            } else {
                JsonArray(value.items.map { redactValue(canonicalTool, it, depth + 1) })
            }
        }
        is JsonObject -> redactObject(canonicalTool, value, depth)
    }

    private fun normalizeKey(raw: String): String = canonicalKey(raw)

    /**
     * Canonical form for secret-bearing key names. Besides trimming/lower-casing, separators
     * and control/whitespace characters are removed so `binding_mac`, `binding-mac`, and
     * `binding Mac` cannot bypass redaction.
     */
    fun canonicalKey(raw: String): String {
        val normalized = stripControlChars(raw).trim().lowercase(Locale.ROOT)
        val out = StringBuilder(normalized.length)
        for (ch in normalized) {
            if (ch == '_' || ch == '-' || ch.isWhitespace()) continue
            out.append(ch)
        }
        return out.toString()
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
        var out = redactInlineParamsInText(input)
        out = PEM_PRIVATE_KEY.replace(out, "[REDACTED_PRIVATE_KEY]")
        out = SK_TOKEN.replace(out, "[REDACTED_KEY]")
        out = GH_TOKEN.replace(out, "[REDACTED_TOKEN]")
        out = AWS_KEY.replace(out, "[REDACTED_AWS_KEY]")
        out = BEARER_TOKEN.replace(out, "Bearer [REDACTED]")
        out = JWT_TOKEN.replace(out, "[REDACTED_JWT]")
        out = URL_QUERY_SECRET.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}=[REDACTED]" }
        out = INLINE_SECRET_ASSIGN.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]" }
        return out
    }

    private fun redactInlineParamsInText(input: String): String {
        // Cover plain text and relative URLs (with or without a leading '?'), plus
        // fragments, without requiring an absolute scheme such as https://.
        val direct = Regex(
            "(^|[\\s?&#/,;])([A-Za-z0-9_%\\-\\[\\]\\.]+)=([^\\s&#\"'<>]+)",
        ).replace(input) { m ->
            val key = runCatching { URLDecoder.decode(m.groupValues[2], StandardCharsets.UTF_8.name()) }
                .getOrDefault(m.groupValues[2])
            val normalizedKey = canonicalKey(key)
            if (isSensitiveQueryKey(normalizedKey)) {
                "${m.groupValues[1]}${m.groupValues[2]}=[REDACTED]"
            } else {
                m.value
            }
        }
        val withJsonSecrets = Regex(
            "(?i)(\"(?:[^\"]*(?:token|secret|password|passwd|passphrase|cookie|nonce|auth|bearer|api[_-]?key|private[_-]?key|session[_-]?id|session[_-]?key|binding[_-]?mac|approver[_-]?session[_-]?proof|signature|jwt)[^\"]*)\"\\s*:\\s*)\"[^\"]*\"",
        ).replace(direct) { m -> "${m.groupValues[1]}\"[REDACTED]\"" }
        // `sig` is anchored to the whole key so benign keys such as `design`/`signal` stay readable.
        return Regex(
            "(?i)(\"(?:[^\"]*[_-])?sig\"\\s*:\\s*)\"[^\"]*\"",
        ).replace(withJsonSecrets) { m -> "${m.groupValues[1]}\"[REDACTED]\"" }
    }

    private fun redactTextValue(value: String): String {
        val cleaned = stripControlChars(value)
        val withUrls = if (cleaned.contains("://") || cleaned.contains("//")) {
            val schemeRedacted = SCHEME_URL.replace(cleaned) { m -> redactUrl(m.value) }
            PROTOCOL_RELATIVE_URL.replace(schemeRedacted) { m -> redactUrl(m.value) }
        } else {
            cleaned
        }
        return redactSecretsInText(withUrls)
    }

    private fun truncate(text: String, maxChars: Int): String {
        val limit = maxChars.coerceAtLeast(16)
        if (text.length <= limit) return text
        var cut = limit - 3
        if (cut > 0 && Character.isHighSurrogate(text[cut - 1])) cut -= 1
        return text.substring(0, cut) + "..."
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
