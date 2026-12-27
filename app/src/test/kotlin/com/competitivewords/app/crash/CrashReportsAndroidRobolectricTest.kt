package com.competitivewords.app.crash

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.CompetitiveWordsApplication
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.LocalAppResources
import com.competitivewords.app.ui.ProfileAndSettingsScreen
import com.competitivewords.app.ui.SettingsCategory
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrashReportsAndroidRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: CompetitiveWordsApplication
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
    }

    @After
    fun tearDown() = Thread.setDefaultUncaughtExceptionHandler(handlerBefore)

    @Test
    fun theSettingsSwitchStartsOffAndIsRemembered() {
        val vm = AppViewModel(app)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides app.resources) {
                CompetitiveWordsTheme {
                    val state by vm.uiState.collectAsState()
                    ProfileAndSettingsScreen(
                        uiState = state,
                        viewModel = vm,
                        onOpenLexicons = {},
                        onBack = {},
                        initialCategory = SettingsCategory.ABOUT
                    )
                }
            }
        }
        val switch = composeRule.onNodeWithTag("settings_crash_reports_switch")
        switch.performScrollTo().assertIsOff()
        assertSame(handlerBefore, Thread.getDefaultUncaughtExceptionHandler())

        switch.performClick()
        composeRule.waitForIdle()
        switch.assertIsOn()
        assertTrue(createCrashReporter(app).also { it.start() }.enabled.value)

        switch.performClick()
        composeRule.waitForIdle()
        switch.assertIsOff()
        assertFalse(createCrashReporter(app).also { it.start() }.enabled.value)
    }

    @Test
    fun theSenderPostsTheReportAndReturnsTheStatus() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 10_000
            val received = CompletableFuture.supplyAsync {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                    val length = headers.first { it.startsWith("Content-Length:", ignoreCase = true) }
                        .substringAfter(':').trim().toInt()
                    val body = CharArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }
                    socket.getOutputStream().write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
                    headers to String(body)
                }
            }
            val sender = OkHttpCrashReportSender("http://127.0.0.1:${server.localPort}/crash")
            assertEquals(204, sender.send("""{"v":1}""") { true })
            val (headers, body) = received.get(10, TimeUnit.SECONDS)
            assertEquals("POST /crash HTTP/1.1", headers.first())
            assertTrue(headers.toString(), headers.any { it.equals("Content-Type: application/json", ignoreCase = true) })
            assertEquals("""{"v":1}""", body)
        }
    }

    @Test
    fun theSenderContactsNobodyWhenReportsWereTurnedOff() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val sender = OkHttpCrashReportSender("http://127.0.0.1:${server.localPort}/crash")
            var asked = 0
            // Turned off between the first check and the request.
            assertNull(sender.send("{}") { asked++ == 0 })
            server.soTimeout = 200
            assertTrue(runCatching { server.accept() }.exceptionOrNull() is java.net.SocketTimeoutException)
        }
    }
}
