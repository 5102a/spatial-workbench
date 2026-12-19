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
                val d = value.value
                if (d.isNaN() || d.isInfinite()) {
                    sb.append("null")
                } else if (d == 0.0) {
                    sb.append('0')
                } else if (d % 1.0 == 0.0 && d in -9e15..9e15) {
                    sb.append(d.toLong())
                } else {
                    sb.append(BigDecimal.valueOf(d).stripTrailingZeros().toPlainString())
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
}
