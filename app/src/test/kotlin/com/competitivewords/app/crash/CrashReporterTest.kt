package com.competitivewords.app.crash

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class CrashReporterTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val environment = CrashReportEnvironment("2.0 (2)", 36, "Google Pixel 9")
    private val noon = 1_798_372_800_000L // 2026-12-27T12:00:00Z

    private class FakeChoice(var stored: Boolean = false, var canSave: Boolean = true) : CrashReportChoice {
        override fun load() = stored
        override fun save(enabled: Boolean): Boolean {
            if (canSave) stored = enabled
            return canSave
        }
    }

    private class FakeSender(var status: Int? = 204) : CrashReportSender {
        val sent = mutableListOf<String>()
        var cancelled = 0
        var beforeAllowed: () -> Unit = {}
        override fun send(json: String, allowed: () -> Boolean): Int? {
            beforeAllowed()
            if (!allowed()) return null
            sent += json
            return status
        }

        override fun cancel() {
            cancelled++
        }
    }

    private var originalHandler: Thread.UncaughtExceptionHandler? = null
    private val passedOn = mutableListOf<Throwable>()
    private val systemHandler = Thread.UncaughtExceptionHandler { _, e -> passedOn += e }

    @Before
    fun setUp() {
        originalHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(systemHandler)
    }

    @After
    fun tearDown() = Thread.setDefaultUncaughtExceptionHandler(originalHandler)

    private val dir: File get() = File(folder.root, "reports")
    private fun savedReports(): List<File> = dir.listFiles().orEmpty().sortedBy { it.name }

    private fun reporter(choice: CrashReportChoice, sender: CrashReportSender) =
        CrashReporter(dir, choice, { environment }, sender) { noon }

    private fun crash(error: Throwable = IllegalStateException("boom")) =
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)

    // --- What a report holds ---

    /** The signaling server's crash_reports_test.go accepts this same report. */
    @Test
    fun reportMatchesTheSampleTheServerAccepts() {
        val cause = IOException("rack QXZJKVW").apply {
            stackTrace = arrayOf(StackTraceElement("java.io.File", "read", null, -2))
        }
        val error = IllegalStateException("Ann in room ABC234", cause).apply {
            stackTrace = arrayOf(
                StackTraceElement("com.competitivewords.app.ui.AppViewModel", "<init>", "AppViewModel.kt", 42),
                StackTraceElement("com.competitivewords.app.ui.AppViewModel\$load\$1", "invoke", null, -1)
            )
        }
        assertEquals(
            """{"v":1,"app":"2.0 (2)","android":36,"device":"Google Pixel 9","day":"2026-12-27",""" +
                """"causes":[{"type":"java.lang.IllegalStateException","frames":["com.competitivewords.app.ui.AppViewModel.<init>(AppViewModel.kt:42)","com.competitivewords.app.ui.AppViewModel${'$'}load${'$'}1.invoke(Unknown)"]},""" +
                """{"type":"java.io.IOException","frames":["java.io.File.read(Native)"]}]}""",
            CrashReport.toJson(error, environment, noon)
        )
    }

    @Test
    fun reportHoldsNoExceptionMessage() {
        val error = RuntimeException("player Ann", IllegalArgumentException("room ABC234", IOException("token s3cret")))
        error.addSuppressed(IOException("rack QXZJKVW"))
        val json = CrashReport.toJson(error, environment, noon)
        listOf("Ann", "ABC234", "s3cret", "QXZJKVW").forEach { assertFalse("$it leaked: $json", json.contains(it)) }
    }

    @Test
    fun oddValuesCannotBreakTheReport() {
        val error = RuntimeException().apply {
            stackTrace = Array(200) { StackTraceElement("a.B\"\\\n", "method with spaces", "é.kt", 1) }
        }
        val json = CrashReport.toJson(error, CrashReportEnvironment("2.0 (2)", 36, "\"\\\n小米"), noon)
        assertTrue(json, json.contains(""""device":"_____""""))
        assertEquals(30, Regex(Regex.escape("a.B___.method_with_spaces(_.kt:1)")).findAll(json).count())
        // The server takes at most 16 KB, even when every name is at its longest.
        val longest = generateSequence(RuntimeException() as Throwable) { RuntimeException(it) }.take(9).last()
        generateSequence(longest) { it.cause }.forEach { t ->
            t.stackTrace = Array(200) { StackTraceElement("c".repeat(80), "m".repeat(25), "File.kt", 12345) }
        }
        val size = CrashReport.toJson(longest, environment, noon).length
        assertTrue("$size bytes", size < 16 * 1024)
    }

    @Test
    fun causesThatPointAtEachOtherEnd() {
        val a = RuntimeException()
        val b = RuntimeException(a)
        a.initCause(b)
        assertEquals(2, Regex("\"type\"").findAll(CrashReport.toJson(a, environment, noon)).count())
    }

    // --- Off until the player turns it on ---

    @Test
    fun withoutOptInNothingIsHookedSavedOrSent() {
        val sender = FakeSender()
        val reporter = reporter(FakeChoice(), sender)
        reporter.start()

        assertFalse(reporter.enabled.value)
        assertSame(systemHandler, Thread.getDefaultUncaughtExceptionHandler())
        crash()
        assertEquals(1, passedOn.size)
        assertFalse(dir.exists())
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun afterOptInACrashIsSavedThenSentOnTheNextStart() {
        val choice = FakeChoice()
        val sender = FakeSender()
        reporter(choice, sender).setEnabled(true)
        assertTrue(choice.stored)
        val error = IllegalStateException("boom")
        crash(error)

        assertEquals("the system still handles the crash", listOf<Throwable>(error), passedOn)
        assertEquals(1, savedReports().size)
        assertTrue("nothing is sent while crashing", sender.sent.isEmpty())

        Thread.setDefaultUncaughtExceptionHandler(systemHandler) // a new process
        val saved = savedReports().single().readText()
        val nextStart = reporter(choice, sender)
        nextStart.start()
        waitUntil { savedReports().isEmpty() }
        assertTrue(nextStart.enabled.value)
        assertEquals(listOf(saved), sender.sent)
    }

    @Test
    fun turningItOffStopsEverythingAndDeletesUnsentReports() {
        val choice = FakeChoice()
        val sender = FakeSender()
        val reporter = reporter(choice, sender)
        reporter.setEnabled(true)
        val hooked = Thread.getDefaultUncaughtExceptionHandler()!!
        crash()
        reporter.setEnabled(false)

        assertFalse(choice.stored)
        assertEquals(1, sender.cancelled)
        assertTrue(savedReports().isEmpty())
        assertSame(systemHandler, Thread.getDefaultUncaughtExceptionHandler())
        // Even a handler that someone kept a reference to saves nothing now.
        hooked.uncaughtException(Thread.currentThread(), RuntimeException())
        assertTrue(savedReports().isEmpty())
        reporter.sendPending()
        assertTrue(sender.sent.isEmpty())
    }

    @Test
    fun turningItOffDuringASendStopsIt() {
        val sender = FakeSender()
        val reporter = reporter(FakeChoice(), sender)
        reporter.setEnabled(true)
        crash()
        crash()
        sender.beforeAllowed = { reporter.setEnabled(false) }
        reporter.sendPending()
        assertTrue(sender.sent.isEmpty())
        assertTrue(savedReports().isEmpty())
    }

    @Test
    fun aChoiceThatCannotBeSavedStaysOff() {
        val reporter = reporter(FakeChoice(canSave = false), FakeSender())
        reporter.setEnabled(true)
        assertFalse(reporter.enabled.value)
        assertSame(systemHandler, Thread.getDefaultUncaughtExceptionHandler())
    }

    // --- Sending ---

    @Test
    fun aReportWaitsUntilTheServerTakesOrRefusesIt() {
        val sender = FakeSender()
        val reporter = reporter(FakeChoice(), sender)
        reporter.setEnabled(true)
        crash()
        for (retry in listOf(null, 404, 429, 500)) {
            sender.status = retry
            reporter.sendPending()
            assertEquals("after $retry", 1, savedReports().size)
        }
        sender.status = 400
        reporter.sendPending()
        assertTrue(savedReports().isEmpty())
    }

    @Test
    fun onlyTheNewestFiveReportsAreKept() {
        var now = noon
        val reporter = CrashReporter(dir, FakeChoice(), { environment }, FakeSender()) { now++ }
        reporter.setEnabled(true)
        repeat(8) { crash() }
        assertEquals((3L..7L).map { noon + it }, savedReports().map { it.name.substringBefore('-').toLong() })
    }

    @Test
    fun aReporterThatFailsStillLetsTheSystemHandleTheCrash() {
        val reporter = CrashReporter(dir, FakeChoice(), { throw OutOfMemoryError() }, FakeSender()) { noon }
        reporter.setEnabled(true)
        crash()
        assertEquals(1, passedOn.size)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            assertTrue("timed out", System.nanoTime() < deadline)
            Thread.sleep(5)
        }
    }
}
