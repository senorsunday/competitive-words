package com.competitivewords.core.util

/**
 * JSON string escaping that is also safe inside an inline `<script>` element.
 * HTML delimiters are escaped so embedded data can never close the script or open markup.
 */
object ScriptSafeJson {
    /** Escapes [s] for use between JSON double quotes; the quotes are not added. */
    fun escape(s: String): String = buildString(s.length + 8) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '<' -> append("\\u003C")
                '>' -> append("\\u003E")
                '&' -> append("\\u0026")
                '\'' -> append("\\u0027")
                ' ' -> append("\\u2028")
                ' ' -> append("\\u2029")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
    }

    /** Returns [s] as a quoted, script-safe JSON string literal. */
    fun quote(s: String): String = "\"" + escape(s) + "\""
}
