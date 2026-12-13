package com.spatialworkbench.agentcore.json

/**
 * Zero-dependency RFC-8259 JSON AST, parser, and serializer shared across pure-JVM tests
 * and Android/PICO OS 6 runtime without adding external serialization dependencies.
 */
sealed interface JsonValue {
    fun stringify(): String = MiniJson.stringify(this)
}

data object JsonNull : JsonValue

data class JsonBool(val value: Boolean) : JsonValue

data class JsonNumber(val value: Double, val rawText: String? = null) : JsonValue {
    constructor(value: Int) : this(value.toDouble(), value.toString())
    constructor(value: Long) : this(value.toDouble(), value.toString())

    fun asInt(): Int = value.toInt()
    fun asLong(): Long = value.toLong()
    fun asFloat(): Float = value.toFloat()
}

data class JsonString(val value: String) : JsonValue

data class JsonArray(val items: List<JsonValue> = emptyList()) : JsonValue {
    val size: Int get() = items.size
    operator fun get(index: Int): JsonValue = items[index]
    fun strings(): List<String> = items.mapNotNull { (it as? JsonString)?.value }
}

data class JsonObject(val fields: Map<String, JsonValue> = emptyMap()) : JsonValue {
    operator fun get(key: String): JsonValue? = fields[key]
    fun str(key: String): String? = (fields[key] as? JsonString)?.value
    fun bool(key: String): Boolean? = (fields[key] as? JsonBool)?.value
    fun int(key: String): Int? = (fields[key] as? JsonNumber)?.asInt()
    fun float(key: String): Float? = (fields[key] as? JsonNumber)?.asFloat()
    fun double(key: String): Double? = (fields[key] as? JsonNumber)?.value
    fun obj(key: String): JsonObject? = fields[key] as? JsonObject
    fun arr(key: String): JsonArray? = fields[key] as? JsonArray
    fun stringList(key: String): List<String> = arr(key)?.strings().orEmpty()
}

class JsonObjectBuilder {
    private val map = LinkedHashMap<String, JsonValue>()
    fun put(key: String, value: JsonValue) { map[key] = value }
    fun put(key: String, value: String?) { map[key] = value?.let(::JsonString) ?: JsonNull }
    fun put(key: String, value: Boolean) { map[key] = JsonBool(value) }
    fun put(key: String, value: Int) { map[key] = JsonNumber(value) }
    fun put(key: String, value: Long) { map[key] = JsonNumber(value) }
    fun put(key: String, value: Double) { map[key] = JsonNumber(value) }
    fun put(key: String, value: Float) { map[key] = JsonNumber(value.toDouble()) }
    fun putObject(key: String, block: JsonObjectBuilder.() -> Unit) {
        map[key] = jsonObject(block)
    }
    fun putArray(key: String, items: List<JsonValue>) {
        map[key] = JsonArray(items)
    }
    fun putStringArray(key: String, items: List<String>) {
        map[key] = JsonArray(items.map(::JsonString))
    }
    fun build(): JsonObject = JsonObject(map)
}

fun jsonObject(block: JsonObjectBuilder.() -> Unit): JsonObject =
    JsonObjectBuilder().apply(block).build()

fun jsonArray(vararg items: JsonValue): JsonArray = JsonArray(items.toList())

class JsonParseException(message: String) : IllegalArgumentException(message)

object MiniJson {
    fun parse(input: String): JsonValue {
        val parser = Parser(input)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw JsonParseException("Unexpected trailing character at index ${parser.pos}")
        }
        return value
    }

    fun parseObject(input: String): JsonObject {
        val parsed = parse(input)
        return parsed as? JsonObject
            ?: throw JsonParseException("Expected JSON object, got ${parsed::class.simpleName}")
    }

    fun stringify(value: JsonValue): String {
        val sb = StringBuilder()
        writeValue(value, sb)
        return sb.toString()
    }

    fun escapeString(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        writeString(raw, sb)
        return sb.toString()
    }

    private fun writeValue(value: JsonValue, sb: StringBuilder) {
        when (value) {
            JsonNull -> sb.append("null")
            is JsonBool -> sb.append(if (value.value) "true" else "false")
            is JsonNumber -> {
                val raw = value.rawText
                if (raw != null && raw.isNotBlank()) {
                    sb.append(raw)
                } else if (value.value.isNaN() || value.value.isInfinite()) {
                    sb.append("null")
                } else if (value.value % 1.0 == 0.0 && value.value in -9e15..9e15) {
                    sb.append(value.value.toLong())
                } else {
                    sb.append(value.value)
                }
            }
            is JsonString -> writeString(value.value, sb)
            is JsonArray -> {
                sb.append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    writeValue(item, sb)
                }
                sb.append(']')
            }
            is JsonObject -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.fields) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k, sb)
                    sb.append(':')
                    writeValue(v, sb)
                }
                sb.append('}')
            }
        }
    }

    private fun writeString(raw: String, sb: StringBuilder) {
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

    private class Parser(private val src: String, private val maxDepth: Int = 64) {
        var pos: Int = 0
        private var depth: Int = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                when (src[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun parseValue(): JsonValue {
            skipWhitespace()
            if (isAtEnd()) throw JsonParseException("Unexpected end of JSON input")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonString(parseString())
                't' -> parseLiteral("true", JsonBool(true))
                'f' -> parseLiteral("false", JsonBool(false))
                'n' -> parseLiteral("null", JsonNull)
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonParseException("Unexpected character '$ch' at index $pos")
            }
        }

        private fun parseObject(): JsonObject {
            if (++depth > maxDepth) {
                throw JsonParseException("JSON nesting exceeds maxDepth=$maxDepth")
            }
            try {
                pos++ // '{'
                skipWhitespace()
                val map = LinkedHashMap<String, JsonValue>()
                if (!isAtEnd() && src[pos] == '}') {
                    pos++
                    return JsonObject(map)
                }
                while (true) {
                    skipWhitespace()
                    if (isAtEnd() || src[pos] != '"') {
                        throw JsonParseException("Expected object key string at index $pos")
                    }
                    val key = parseString()
                    skipWhitespace()
                    if (isAtEnd() || src[pos] != ':') {
                        throw JsonParseException("Expected ':' after key '$key' at index $pos")
                    }
                    pos++
                    val value = parseValue()
                    map[key] = value
                    skipWhitespace()
                    if (isAtEnd()) throw JsonParseException("Unterminated JSON object")
                    when (src[pos]) {
                        ',' -> pos++
                        '}' -> {
                            pos++
                            return JsonObject(map)
                        }
                        else -> throw JsonParseException("Expected ',' or '}' at index $pos")
                    }
                }
            } finally {
                depth--
            }
        }

        private fun parseArray(): JsonArray {
            if (++depth > maxDepth) {
                throw JsonParseException("JSON nesting exceeds maxDepth=$maxDepth")
            }
            try {
                pos++ // '['
                skipWhitespace()
                val list = ArrayList<JsonValue>()
                if (!isAtEnd() && src[pos] == ']') {
                    pos++
                    return JsonArray(list)
                }
                while (true) {
                    list.add(parseValue())
                    skipWhitespace()
                    if (isAtEnd()) throw JsonParseException("Unterminated JSON array")
                    when (src[pos]) {
                        ',' -> pos++
                        ']' -> {
                            pos++
                            return JsonArray(list)
                        }
                        else -> throw JsonParseException("Expected ',' or ']' at index $pos")
                    }
                }
            } finally {
                depth--
            }
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw JsonParseException("Unterminated escape sequence")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) {
                                    throw JsonParseException("Invalid unicode escape at index $pos")
                                }
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw JsonParseException("Invalid hex '$hex' at index $pos")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw JsonParseException("Invalid escape '\\$esc' at index $pos")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) {
                            throw JsonParseException("Unescaped control character at index $pos")
                        }
                        sb.append(ch)
                    }
                }
            }
            throw JsonParseException("Unterminated JSON string")
        }

        private fun parseLiteral(literal: String, result: JsonValue): JsonValue {
            if (!src.startsWith(literal, pos)) {
                throw JsonParseException("Expected '$literal' at index $pos")
            }
            pos += literal.length
            return result
        }

        private fun parseNumber(): JsonNumber {
            val start = pos
            if (src[pos] == '-') pos++
            if (isAtEnd() || src[pos] !in '0'..'9') {
                throw JsonParseException("Invalid number at index $start")
            }
            if (src[pos] == '0') {
                pos++
            } else {
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && src[pos] == '.') {
                pos++
                if (isAtEnd() || src[pos] !in '0'..'9') {
                    throw JsonParseException("Invalid fractional number at index $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                if (isAtEnd() || src[pos] !in '0'..'9') {
                    throw JsonParseException("Invalid exponent at index $start")
                }
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val raw = src.substring(start, pos)
            val parsed = raw.toDoubleOrNull()
                ?: throw JsonParseException("Number out of range '$raw' at index $start")
            return JsonNumber(parsed, raw)
        }
    }
}
