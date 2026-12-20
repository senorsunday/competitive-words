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

    private val JSON_NUMBER_REGEX = Regex("^-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?$")

    fun parseFlatObject(json: String): Map<String, String> = parseFlatObjectOrNull(json) ?: emptyMap()

    fun parseFlatObjectOrNull(json: String): Map<String, String>? {
        val result = LinkedHashMap<String, String>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '{') return null
        i = skipWs(json, i + 1)
        if (i < json.length && json[i] == '}') {
            return if (skipWs(json, i + 1) == json.length) result else null
        }
        while (true) {
            i = skipWs(json, i)
            if (i >= json.length || json[i] != '"') return null
            val (key, afterKey) = readStringOrNull(json, i) ?: return null
            i = skipWs(json, afterKey)
            if (i >= json.length || json[i] != ':') return null
            i = skipWs(json, i + 1)
            if (i >= json.length) return null
            when (json[i]) {
                '"' -> {
                    val (value, afterVal) = readStringOrNull(json, i) ?: return null
                    result[key] = value
                    i = afterVal
                }
                '{' -> {
                    val end = findMatchingDelimiter(json, i, '{', '}')
                    if (end < 0) return null
                    result[key] = json.substring(i, end + 1)
                    i = end + 1
                }
                '[' -> {
                    val end = findMatchingDelimiter(json, i, '[', ']')
                    if (end < 0) return null
                    result[key] = json.substring(i, end + 1)
                    i = end + 1
                }
                else -> {
                    val start = i
                    while (i < json.length && json[i] != ',' && json[i] != '}' && !json[i].isWhitespace()) {
                        i++
                    }
                    val token = json.substring(start, i)
                    if (token.isEmpty()) return null
                    val validPrimitive = token == "true" || token == "false" || token == "null" || JSON_NUMBER_REGEX.matches(token)
                    if (!validPrimitive) return null
                    if (token != "null") result[key] = token
                }
            }
            i = skipWs(json, i)
            if (i >= json.length) return null
            when (json[i]) {
                ',' -> i++
                '}' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        return if (skipWs(json, i) == json.length) result else null
    }

    private val JSON_INT_REGEX = Regex("^-?(0|[1-9][0-9]*)$")

    fun parseIntArray(json: String): List<Int> = parseIntArrayOrNull(json) ?: emptyList()

    fun parseIntArrayOrNull(json: String): List<Int>? {
        val result = ArrayList<Int>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '[') return null
        i = skipWs(json, i + 1)
        if (i < json.length && json[i] == ']') {
            return if (skipWs(json, i + 1) == json.length) result else null
        }
        while (true) {
            i = skipWs(json, i)
            val start = i
            while (i < json.length && json[i] != ',' && json[i] != ']' && !json[i].isWhitespace()) {
                i++
            }
            val token = json.substring(start, i)
            if (token.isEmpty() || !JSON_INT_REGEX.matches(token)) return null
            val parsed = token.toIntOrNull() ?: return null
            result.add(parsed)
            i = skipWs(json, i)
            if (i >= json.length) return null
            when (json[i]) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        return if (skipWs(json, i) == json.length) result else null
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
                val (s, next) = readStringOrNull(json, i) ?: break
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

    fun parseStringArrayOrNull(json: String): List<String>? {
        val result = ArrayList<String>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '[') return null
        i = skipWs(json, i + 1)
        if (i < json.length && json[i] == ']') {
            return if (skipWs(json, i + 1) == json.length) result else null
        }
        while (true) {
            i = skipWs(json, i)
            if (i >= json.length || json[i] != '"') return null
            val (s, next) = readStringOrNull(json, i) ?: return null
            result.add(s)
            i = skipWs(json, next)
            if (i >= json.length) return null
            when (json[i]) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        return if (skipWs(json, i) == json.length) result else null
    }

    fun parseObjectArray(json: String): List<Map<String, String>> = parseObjectArrayOrNull(json) ?: emptyList()

    fun parseObjectArrayOrNull(json: String): List<Map<String, String>>? {
        val result = ArrayList<Map<String, String>>()
        var i = skipWs(json, 0)
        if (i >= json.length || json[i] != '[') return null
        i = skipWs(json, i + 1)
        if (i < json.length && json[i] == ']') {
            return if (skipWs(json, i + 1) == json.length) result else null
        }
        while (true) {
            i = skipWs(json, i)
            if (i >= json.length || json[i] != '{') return null
            val end = findMatchingDelimiter(json, i, '{', '}')
            if (end < 0) return null
            val parsed = parseFlatObjectOrNull(json.substring(i, end + 1)) ?: return null
            result.add(parsed)
            i = skipWs(json, end + 1)
            if (i >= json.length) return null
            when (json[i]) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        return if (skipWs(json, i) == json.length) result else null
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

    private fun readStringOrNull(s: String, start: Int): Pair<String, Int>? {
        if (start >= s.length || s[start] != '"') return null
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val ch = s[i++]
            if (ch == '"') return sb.toString() to i
            if (ch == '\\') {
                if (i >= s.length) return null
                when (val esc = s[i++]) {
                    '"', '\\', '/' -> sb.append(esc)
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 4 > s.length) return null
                        val hex = s.substring(i, i + 4).toIntOrNull(16) ?: return null
                        sb.append(hex.toChar())
                        i += 4
                    }
                    else -> return null
                }
            } else {
                sb.append(ch)
            }
        }
        return null
    }
}
