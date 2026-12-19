package com.spatialworkbench.acp.security

import com.spatialworkbench.agentcore.json.JsonArray
import com.spatialworkbench.agentcore.json.JsonBool
import com.spatialworkbench.agentcore.json.JsonNull
import com.spatialworkbench.agentcore.json.JsonNumber
import com.spatialworkbench.agentcore.json.JsonObject
import com.spatialworkbench.agentcore.json.JsonString
import com.spatialworkbench.agentcore.json.JsonValue
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Deterministic canonical JSON serializer, SHA-256 / HMAC-SHA256 primitives,
 * constant-time comparison, and CSPRNG helpers using JDK standard libraries only.
 */
object CanonicalJsonHasher {
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val secureRandom = SecureRandom()
    private const val MAX_NUMBER_TOKEN_CHARS = 256
    private const val MAX_NUMBER_PRECISION = 100
    private const val MAX_NUMBER_SCALE = 1000
    private val JSON_NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

    fun canonicalJson(value: JsonValue): String {
        val sb = StringBuilder()
        writeCanonical(value, sb)
        return sb.toString()
    }

    fun canonicalJsonSha256(value: JsonValue): String =
        sha256Hex(canonicalJson(value))

    fun sha256Hex(input: String): String =
        sha256Hex(input.toByteArray(StandardCharsets.UTF_8))

    fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun hmacSha256Hex(secret: ByteArray, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret, "HmacSHA256"))
        return toHex(mac.doFinal(message.toByteArray(StandardCharsets.UTF_8)))
    }

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(
            a.toByteArray(StandardCharsets.UTF_8),
            b.toByteArray(StandardCharsets.UTF_8),
        )

    fun randomBytes(length: Int): ByteArray {
        val bytes = ByteArray(length)
        secureRandom.nextBytes(bytes)
        return bytes
    }

    fun randomHex(byteLength: Int): String = toHex(randomBytes(byteLength))

    fun toHex(bytes: ByteArray): String {
        val hex = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hex[i * 2] = HEX_CHARS[v ushr 4]
            hex[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(hex)
    }

    private fun writeCanonical(value: JsonValue, sb: StringBuilder) {
        when (value) {
            JsonNull -> sb.append("null")
            is JsonBool -> sb.append(if (value.value) "true" else "false")
            is JsonNumber -> {
                // Use the original JSON token when available so integers beyond IEEE-754's
                // 53-bit exact range (for example 2^53 and 2^53+1) cannot collide.
                val raw = value.rawText
                val decimal = if (raw != null) {
                    require(raw.length <= MAX_NUMBER_TOKEN_CHARS) {
                        "JSON number token exceeds $MAX_NUMBER_TOKEN_CHARS characters"
                    }
                    require(raw.isNotEmpty() && JSON_NUMBER.matches(raw)) {
                        "Invalid JSON number token '$raw'"
                    }
                    try {
                        BigDecimal(raw)
                    } catch (err: NumberFormatException) {
                        throw IllegalArgumentException("Invalid JSON number token '$raw'", err)
                    }
                } else {
                    if (value.value.isNaN() || value.value.isInfinite()) {
                        throw IllegalArgumentException("Non-finite JSON number cannot be canonicalized")
                    }
                    val candidate = try {
                        BigDecimal.valueOf(value.value)
                    } catch (err: NumberFormatException) {
                        throw IllegalArgumentException("Invalid JSON number value '${value.value}'", err)
                    }
                    requireSane(candidate, "number")
                    candidate
                }
                if (raw != null) requireSane(decimal, raw)
                if (decimal.compareTo(BigDecimal.ZERO) == 0) {
                    sb.append('0')
                } else {
                    sb.append(decimal.stripTrailingZeros().toPlainString())
                }
            }
            is JsonString -> writeCanonicalString(value.value, sb)
            is JsonArray -> {
                sb.append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    writeCanonical(item, sb)
                }
                sb.append(']')
            }
            is JsonObject -> {
                sb.append('{')
                val sortedEntries = value.fields.entries.sortedBy { it.key }
                sortedEntries.forEachIndexed { i, (k, v) ->
                    if (i > 0) sb.append(',')
                    writeCanonicalString(k, sb)
                    sb.append(':')
                    writeCanonical(v, sb)
                }
                sb.append('}')
            }
        }
    }

    private fun writeCanonicalString(raw: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private fun requireSane(decimal: BigDecimal, label: String) {
        require(decimal.precision() <= MAX_NUMBER_PRECISION) {
            "JSON number precision exceeds $MAX_NUMBER_PRECISION digits: $label"
        }
        require(kotlin.math.abs(decimal.scale()) <= MAX_NUMBER_SCALE) {
            "JSON number exponent scale exceeds $MAX_NUMBER_SCALE: $label"
        }
    }
}
