package com.competitivewords.web

/**
 * Minimal, dependency-free JSON writer and lightweight parser for the Wasm <-> JS bridge.
 * Keeps the compiled WebAssembly module small without third-party serialization dependencies.
 */
internal object WasmJson {

    fun escape(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        val hex = ch.code.toString(16).padStart(4, '0')
                        sb.append("\\u").append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    class ObjBuilder {
        private val sb = StringBuilder("{")
        private var first = true

        private fun sep(key: String) {
            if (!first) sb.append(',')
            first = false
            sb.append(escape(key)).append(':')
        }

        fun str(key: String, value: String?) {
            sep(key)
            if (value == null) sb.append("null") else sb.append(escape(value))
        }

        fun int(key: String, value: Int?) {
            sep(key)
            if (value == null) sb.append("null") else sb.append(value)
        }

        fun long(key: String, value: Long?) {
            sep(key)
            if (value == null) sb.append("null") else sb.append(value)
        }

        fun double(key: String, value: Double?) {
            sep(key)
            if (value == null || !value.isFinite()) sb.append("null") else sb.append(value)
        }

        fun bool(key: String, value: Boolean) {
            sep(key)
            sb.append(if (value) "true" else "false")
        }

        fun raw(key: String, jsonLiteral: String) {
            sep(key)
            sb.append(jsonLiteral)
        }

        fun obj(key: String, block: ObjBuilder.() -> Unit) {
            sep(key)
            sb.append(WasmJson.obj(block))
        }

        fun arr(key: String, block: ArrBuilder.() -> Unit) {
            sep(key)
            sb.append(WasmJson.arr(block))
        }

        fun build(): String = sb.append('}').toString()
    }

    class ArrBuilder {
        private val sb = StringBuilder("[")
        private var first = true

        private fun sep() {
            if (!first) sb.append(',')
            first = false
        }

        fun str(value: String) {
            sep()
            sb.append(escape(value))
        }

        fun int(value: Int) {
            sep()
            sb.append(value)
        }

        fun raw(jsonLiteral: String) {
            sep()
            sb.append(jsonLiteral)
        }

        fun obj(block: ObjBuilder.() -> Unit) {
            sep()
            sb.append(WasmJson.obj(block))
        }

        fun build(): String = sb.append(']').toString()
    }

    fun obj(block: ObjBuilder.() -> Unit): String = ObjBuilder().apply(block).build()

    fun arr(block: ArrBuilder.() -> Unit): String = ArrBuilder().apply(block).build()

    fun parseFlatObject(json: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '{') return result
        i++
        while (i < json.length) {
            i = skipWs(json, i)
            if (i >= json.length || json[i] == '}') break
            if (json[i] == ',') {
                i++
                continue
            }
            if (json[i] != '"') break
            val (key, afterKey) = readString(json, i)
            i = skipWs(json, afterKey)
            if (i >= json.length || json[i] != ':') break
            i = skipWs(json, i + 1)
            if (i >= json.length) break
            when (json[i]) {
                '"' -> {
                    val (value, afterVal) = readString(json, i)
                    result[key] = value
                    i = afterVal
                }
                '{' -> {
                    val end = findMatchingDelimiter(json, i, '{', '}')
                    if (end < 0) break
                    result[key] = json.substring(i, end + 1)
                    i = end + 1
                }
                '[' -> {
                    val end = findMatchingDelimiter(json, i, '[', ']')
                    if (end < 0) break
                    result[key] = json.substring(i, end + 1)
                    i = end + 1
                }
                else -> {
                    val start = i
                    while (i < json.length && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) {
                        i++
                    }
                    val token = json.substring(start, i)
                    if (token != "null") result[key] = token
                }
            }
        }
        return result
    }

    fun parseIntArray(json: String): List<Int> {
        val trimmed = json.trim()
        val inner = if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        if (inner.isBlank()) return emptyList()
        return inner.split(',').mapNotNull { it.trim().trim('"').toIntOrNull() }
    }

    fun parseStringArray(json: String): List<String> {
        val result = ArrayList<String>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '[') return result
        i++
        while (i < json.length) {
            i = skipWs(json, i)
            if (i >= json.length || json[i] == ']') break
            if (json[i] == ',') {
                i++
                continue
            }
            if (json[i] == '"') {
                val (s, next) = readString(json, i)
                result.add(s)
                i = next
            } else {
                val start = i
                while (i < json.length && json[i] != ',' && json[i] != ']') i++
                val tok = json.substring(start, i).trim()
                if (tok.isNotEmpty() && tok != "null") result.add(tok)
            }
        }
        return result
    }

    fun parseObjectArray(json: String): List<Map<String, String>> {
        val result = ArrayList<Map<String, String>>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '[') return result
        i++
        while (i < json.length) {
            i = skipWs(json, i)
            if (i >= json.length || json[i] == ']') break
            if (json[i] == ',') {
                i++
                continue
            }
            if (json[i] != '{') break
            val end = findMatchingDelimiter(json, i, '{', '}')
            if (end < 0) break
            result.add(parseFlatObject(json.substring(i, end + 1)))
            i = end + 1
        }
        return result
    }

    private fun findMatchingDelimiter(s: String, start: Int, open: Char, close: Char): Int {
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until s.length) {
            val ch = s[i]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return -1
    }

    private fun skipWs(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    private fun findMatchingBrace(s: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until s.length) {
            val ch = s[i]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return -1
    }

    private fun readString(s: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val ch = s[i++]
            if (ch == '"') return sb.toString() to i
            if (ch == '\\' && i < s.length) {
                when (val esc = s[i++]) {
                    '"', '\\', '/' -> sb.append(esc)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 4 <= s.length) {
                            val hex = s.substring(i, i + 4).toIntOrNull(16)
                            if (hex != null) sb.append(hex.toChar())
                            i += 4
                        }
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(ch)
            }
        }
        return sb.toString() to i
    }
}
