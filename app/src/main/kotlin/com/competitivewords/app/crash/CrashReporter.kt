package com.competitivewords.app.crash

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

/** Sends one report. Returns the HTTP status, or null when nothing was sent. */
internal interface CrashReportSender {
    /** Checks [allowed] after the request can be cancelled, so a [cancel] can't slip past it. */
    fun send(json: String, allowed: () -> Boolean): Int?

    /** Stops a request that is under way. */
    fun cancel()
}

/** Where the player's choice is kept. */
internal interface CrashReportChoice {
    fun load(): Boolean
    fun save(enabled: Boolean): Boolean
}

/**
 * Opt-in crash reports. Until the player turns them on in Settings, this hooks into nothing, writes
 * nothing and contacts no server.
 *
 * While they are on, a crash is saved in [dir] and sent the next time the app starts, because a crashing
 * process can't be trusted with network work. Turning them off removes the hook, cancels a request that
 * is under way and deletes every report that was not sent.
 */
class CrashReporter internal constructor(
    private val dir: File,
    private val choice: CrashReportChoice,
    private val environment: () -> CrashReportEnvironment,
    private val sender: CrashReportSender,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private val handler = Thread.UncaughtExceptionHandler { crashedThread, error ->
        // Nothing here may stop the system's own crash handling, which ends the app.
        try {
            save(error)
        } catch (_: Throwable) {
        }
        previousHandler?.uncaughtException(crashedThread, error)
    }

    /** Call once when the app starts. Does nothing unless the player turned crash reports on. */
    fun start() {
        if (!choice.load()) return
        synchronized(lock) {
            _enabled.value = true
            hook()
        }
        thread(name = "crash-report-sender", isDaemon = true) { sendPending() }
    }

    fun setEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (enabled) {
                // Only a choice that will be remembered counts as turning reports on.
                if (!choice.save(true)) return
                _enabled.value = true
                hook()
            } else {
                _enabled.value = false
                choice.save(false)
                unhook()
                pending().forEach { it.delete() }
            }
        }
        if (!enabled) sender.cancel()
    }

    internal fun sendPending() {
        for (file in pending()) {
            val json = try {
                file.readText()
            } catch (_: Exception) {
                continue
            }
            val status = try {
                sender.send(json) { _enabled.value }
            } catch (_: Exception) {
                null
            }
            when (status) {
                // Sent, or refused for good: 400 and 413 mean that this report will never be accepted.
                in 200..299, 400, 413 -> file.delete()
                // Offline, busy or turned off: whatever is still here waits for the next start.
                else -> return
            }
        }
    }

    private fun save(error: Throwable) {
        val now = nowMs()
        val json = CrashReport.toJson(error, environment(), now)
        synchronized(lock) {
            if (!_enabled.value) return
            dir.mkdirs()
            pending().dropLast(MAX_PENDING - 1).forEach { it.delete() }
            val name = "%013d-%s".format(java.util.Locale.ROOT, now, UUID.randomUUID())
            val partial = File(dir, "$name.tmp")
            partial.writeText(json)
            partial.renameTo(File(dir, "$name$SUFFIX"))
        }
    }

    /** Reports that wait to be sent, oldest first. */
    private fun pending(): List<File> =
        dir.listFiles { file -> file.name.endsWith(SUFFIX) }.orEmpty().sortedBy { it.name }

    private fun hook() {
        if (Thread.getDefaultUncaughtExceptionHandler() === handler) return
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(handler)
    }

    private fun unhook() {
        // If something else has hooked in since, leave its chain alone: with reports off, save() does nothing.
        if (Thread.getDefaultUncaughtExceptionHandler() === handler) {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    private companion object {
        const val MAX_PENDING = 5
        const val SUFFIX = ".json"
    }
}
