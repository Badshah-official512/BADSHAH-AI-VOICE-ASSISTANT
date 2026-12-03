package dev.pages.badshah222ai.data.voice.live

/**
 * Minimal dependency-free JSON for the Live protocol layer.
 *
 * Why not org.json: the protocol layer must be unit-testable on a plain JVM
 * (CI `testDebugUnitTest`), where android.jar's org.json is a stub that throws.
 * This parser/builder covers exactly what the Gemini Live wire protocol needs
 * (objects, arrays, strings with escapes incl. \uXXXX, numbers, booleans,
 * null) and nothing more. It is deliberately small so its behaviour can be
 * verified by the unit tests in LiveProtocolTest.
 *
 * Values are represented as: null, Boolean, Long, Double, String,
 * Map<String, Any?> (insertion-ordered), List<Any?>.
 */
object LiveJson {

    class JsonException(message: String) : IllegalArgumentException(message)

    /** Build an insertion-ordered JSON object value. */
    fun obj(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        linkedMapOf(*pairs)

    /** Serialise a value to compact JSON. */
    fun stringify(value: Any?): String {
        val sb = StringBuilder()
        writeValue(sb, value)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Long, is Int -> sb.append(value.toString())
            is Double -> {
                if (value.isNaN() || value.isInfinite()) throw JsonException("non-finite number")
                sb.append(value.toString())
            }
            is Float -> {
                if (value.isNaN() || value.isInfinite()) throw JsonException("non-finite number")
                sb.append(value.toString())
            }
            is String -> writeString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(sb, k.toString())
                    sb.append(':')
                    writeValue(sb, v)
                }
                sb.append('}')
            }
            is List<*> -> {
                sb.append('[')
                var first = true
                for (v in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeValue(sb, v)
                }
                sb.append(']')
            }
            else -> throw JsonException("unsupported JSON value: ${value::class.java.name}")
        }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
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

    /** Parse a JSON document. Throws [JsonException] on malformed input. */
    fun parse(text: String): Any? = Parser(text).parseDocument()

    private class Parser(private val text: String) {
        private var pos = 0

        fun parseDocument(): Any? {
            val v = parseValue()
            skipWs()
            if (pos != text.length) throw JsonException("trailing characters at $pos")
            return v
        }

        private fun skipWs() {
            while (pos < text.length && text[pos] in " \t\n\r") pos++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= text.length) throw JsonException("unexpected end of input")
            return when (val c = text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> expectLiteral("true", true)
                'f' -> expectLiteral("false", false)
                'n' -> expectLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw JsonException("unexpected character '$c' at $pos")
            }
        }

        private fun expectLiteral(literal: String, value: Any?): Any? {
            if (!text.startsWith(literal, pos)) throw JsonException("bad literal at $pos")
            pos += literal.length
            return value
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // {
            val map = linkedMapOf<String, Any?>()
            skipWs()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= text.length || text[pos] != '"') throw JsonException("expected object key at $pos")
                val key = parseString()
                skipWs()
                if (pos >= text.length || text[pos] != ':') throw JsonException("expected ':' at $pos")
                pos++
                map[key] = parseValue()
                skipWs()
                if (pos >= text.length) throw JsonException("unterminated object")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw JsonException("expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // [
            val list = arrayListOf<Any?>()
            skipWs()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWs()
                if (pos >= text.length) throw JsonException("unterminated array")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw JsonException("expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            pos++ // opening quote
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) throw JsonException("unterminated escape")
                        when (val e = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = readHex4()
                                val code = hex.toInt(16)
                                if (code in 0xD800..0xDBFF) {
                                    // High surrogate: expect a low surrogate next.
                                    if (pos + 1 < text.length && text[pos] == '\\' && text[pos + 1] == 'u') {
                                        pos += 2
                                        val low = readHex4().toInt(16)
                                        if (low in 0xDC00..0xDFFF) {
                                            sb.appendCodePoint(0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00))
                                        } else {
                                            throw JsonException("bad low surrogate")
                                        }
                                    } else {
                                        throw JsonException("unpaired high surrogate")
                                    }
                                } else if (code in 0xDC00..0xDFFF) {
                                    throw JsonException("unpaired low surrogate")
                                } else {
                                    sb.append(code.toChar())
                                }
                            }
                            else -> throw JsonException("bad escape '\\$e'")
                        }
                    }
                    else -> {
                        if (c.code < 0x20) throw JsonException("unescaped control character")
                        sb.append(c)
                    }
                }
            }
            throw JsonException("unterminated string")
        }

        private fun readHex4(): String {
            if (pos + 4 > text.length) throw JsonException("bad \\u escape")
            val hex = text.substring(pos, pos + 4)
            if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                throw JsonException("bad \\u escape: $hex")
            }
            pos += 4
            return hex
        }

        private fun parseNumber(): Any {
            val start = pos
            if (pos < text.length && text[pos] == '-') pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
            var isDouble = false
            if (pos < text.length && text[pos] == '.') {
                isDouble = true
                pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isDouble = true
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            val raw = text.substring(start, pos)
            return try {
                if (isDouble) raw.toDouble() else raw.toLong()
            } catch (e: NumberFormatException) {
                throw JsonException("bad number: $raw")
            }
        }
    }

    // ---- typed accessors over parsed values ----

    @Suppress("UNCHECKED_CAST")
    fun asMap(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun asList(value: Any?): List<Any?>? = value as? List<Any?>

    fun asString(value: Any?): String? = value as? String

    fun asBoolean(value: Any?): Boolean? = value as? Boolean

    fun asLong(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> value.toLong()
        else -> null
    }

    fun asDouble(value: Any?): Double? = when (value) {
        is Double -> value
        is Float -> value.toDouble()
        is Long -> value.toDouble()
        is Int -> value.toDouble()
        else -> null
    }
}
