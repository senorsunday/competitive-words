package com.competitivewords.app.crash

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The facts about the app and phone that go into a report. */
internal data class CrashReportEnvironment(
    val appVersion: String,
    val androidSdk: Int,
    val device: String
)

/**
 * Turns a crash into the JSON that is sent: which exception, where in the code, the app and Android
 * version, the phone model and the day.
 *
 * It leaves out every exception message, because messages can quote what the app was working on, such
 * as a name, a room code or a rack. The signaling server refuses a report that holds anything else
 * (`crash_reports.go`); both test suites check the same sample.
 */
internal object CrashReport {
    private const val MAX_CAUSES = 4
    private const val MAX_FRAMES = 30

    private val notInCode = Regex("[^0-9A-Za-z_$.<>:()-]")
    private val notInAppVersion = Regex("[^0-9A-Za-z._ ()-]")
    private val notInDevice = Regex("[^0-9A-Za-z _.,()+/-]")

    fun toJson(error: Throwable, environment: CrashReportEnvironment, nowMs: Long): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(nowMs))
        // Every value below is limited to characters that need no JSON escaping.
        return buildString {
            append("""{"v":1,"app":"${environment.appVersion.replace(notInAppVersion, "_")}",""")
            append(""""android":${environment.androidSdk},""")
            append(""""device":"${environment.device.replace(notInDevice, "_").take(80).ifBlank { "Unknown" }}",""")
            append(""""day":"$day","causes":[""")
            causesOf(error).joinTo(this, ",") { cause ->
                val frames = cause.stackTrace.take(MAX_FRAMES).joinToString(",") { "\"${code(frame(it))}\"" }
                """{"type":"${code(cause.javaClass.name)}","frames":[$frames]}"""
            }
            append("]}")
        }
    }

    /** The error and what caused it; a cause that points back to an earlier one ends the list. */
    private fun causesOf(error: Throwable): List<Throwable> {
        val causes = mutableListOf(error)
        while (causes.size < MAX_CAUSES) {
            val next = causes.last().cause ?: break
            if (causes.any { it === next }) break
            causes += next
        }
        return causes
    }

    private fun frame(element: StackTraceElement): String {
        val source = when {
            element.isNativeMethod -> "Native"
            element.fileName == null -> "Unknown"
            element.lineNumber < 0 -> element.fileName
            else -> "${element.fileName}:${element.lineNumber}"
        }
        return "${element.className}.${element.methodName}($source)"
    }

    private fun code(text: String): String = text.replace(notInCode, "_").take(300)
}
