package com.competitivewords.app.crash

import android.content.Context
import android.os.Build
import com.competitivewords.app.BuildConfig
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** The developer's own server, even when the player has set another relay for their games. */
private const val CRASH_REPORT_URL = "https://competitive-words-signaling.fly.dev/crash"

/**
 * Both the choice and the unsent reports stay on this device: neither place is in Android's backup
 * (`backup_rules.xml` and `data_extraction_rules.xml` list only `competitive_words/`), so a new phone
 * starts with crash reports off.
 */
internal fun createCrashReporter(context: Context): CrashReporter {
    val prefs = context.getSharedPreferences("crash_reports", Context.MODE_PRIVATE)
    return CrashReporter(
        dir = File(context.noBackupFilesDir, "crash_reports"),
        choice = object : CrashReportChoice {
            override fun load(): Boolean = prefs.getBoolean("enabled", false)

            // Written before returning, so a crash right after the tap can't bring the old choice back.
            override fun save(enabled: Boolean): Boolean = prefs.edit().putBoolean("enabled", enabled).commit()
        },
        environment = {
            CrashReportEnvironment(
                appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                androidSdk = Build.VERSION.SDK_INT,
                // The model name from the maker, not the name the owner gave the phone.
                device = "${Build.MANUFACTURER} ${Build.MODEL}"
            )
        },
        sender = OkHttpCrashReportSender()
    )
}

internal class OkHttpCrashReportSender(private val url: String = CRASH_REPORT_URL) : CrashReportSender {
    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    @Volatile
    private var call: Call? = null

    override fun send(json: String, allowed: () -> Boolean): Int? {
        if (!allowed()) return null
        val request = Request.Builder()
            .url(url)
            .post(json.toByteArray().toRequestBody("application/json".toMediaType()))
            .build()
        val next = client.newCall(request)
        call = next
        return try {
            if (allowed()) next.execute().use { it.code } else null
        } finally {
            call = null
        }
    }

    override fun cancel() {
        call?.cancel()
    }
}
