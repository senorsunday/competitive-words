package com.competitivewords.app

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.network.LocalWebHostService
import com.competitivewords.app.network.WebHostBridge
import com.competitivewords.app.ui.GameSoundEffects
import com.competitivewords.app.ui.ShareCacheFiles
import com.competitivewords.app.ui.WebHostLifecycleCoordinator
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WebHostServiceAndUtilitiesRobolectricTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        LocalWebHostService.onStopRequested = null
        LocalWebHostService.onForegroundUnavailable = null
    }

    @After
    fun tearDown() {
        LocalWebHostService.onStopRequested = null
        LocalWebHostService.onForegroundUnavailable = null
    }

    // -------------------------------------------------------------------------
    // 1. ShareCacheFiles
    // -------------------------------------------------------------------------

    @Test
    fun shareCacheFiles_generatesUniqueTokensAndPrunesOnlyStaleFiles() {
        val tokens = (1..20).map { ShareCacheFiles.uniqueToken() }.toSet()
        assertEquals(20, tokens.size)
        tokens.forEach { token ->
            assertEquals(12, token.length)
            assertTrue(token.all { it in '0'..'9' || it in 'a'..'f' })
        }

        val dir = File(app.cacheDir, "share_cache_prune_${System.nanoTime()}").apply { mkdirs() }
        try {
            val nowMs = 1_700_000_000_000L
            val staleFile = File(dir, "old.gif").apply {
                writeText("old")
                setLastModified(nowMs - TimeUnit.HOURS.toMillis(25))
            }
            val recentFile = File(dir, "fresh.gif").apply {
                writeText("fresh")
                setLastModified(nowMs - TimeUnit.HOURS.toMillis(2))
            }
            val nestedDir = File(dir, "nested_dir").apply {
                mkdirs()
                setLastModified(nowMs - TimeUnit.DAYS.toMillis(5))
            }

            ShareCacheFiles.pruneStale(dir, nowMs = nowMs)

            assertFalse("Stale file older than 24h should be pruned", staleFile.exists())
            assertTrue("Recent file must be kept", recentFile.exists())
            assertTrue("Subdirectories must not be deleted", nestedDir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // 2. LocalWebHostService
    // -------------------------------------------------------------------------

    @Test
    fun localWebHostService_handlesStartNotificationAndStopAction() {
        val controller = Robolectric.buildService(LocalWebHostService::class.java).create()
        val service = controller.get()

        assertNull(service.onBind(null))

        val startIntent = Intent(app, LocalWebHostService::class.java).apply {
            action = "com.competitivewords.app.action.START_WEB_HOST"
            putExtra("extra_server_url", "https://192.168.1.42:8080")
        }
        service.onStartCommand(startIntent, 0, 1)

        val notifManager = app.getSystemService(NotificationManager::class.java)
        val channel = notifManager.getNotificationChannel("cw_local_web_host")
        assertNotNull("Expected foreground notification channel to be created", channel)
        val shadowService = Shadows.shadowOf(service)
        assertNotNull("Expected foreground notification", shadowService.lastForegroundNotification)
        assertFalse(shadowService.isStoppedBySelf)

        val stopCalled = AtomicBoolean(false)
        LocalWebHostService.onStopRequested = { stopCalled.set(true) }
        val stopIntent = Intent(app, LocalWebHostService::class.java).apply {
            action = "com.competitivewords.app.action.STOP_WEB_HOST"
        }
        service.onStartCommand(stopIntent, 0, 2)

        assertTrue("ACTION_STOP must invoke onStopRequested", stopCalled.get())
        assertTrue("ACTION_STOP must call stopSelf()", shadowService.isStoppedBySelf)

        controller.destroy()
    }

    @Test
    fun localWebHostService_companionStartAndStopDispatchServiceIntents() {
        assertTrue(LocalWebHostService.start(app, "https://127.0.0.1:8080"))
        val startedIntent = Shadows.shadowOf(app).nextStartedService
        assertNotNull(startedIntent)
        assertEquals("https://127.0.0.1:8080", startedIntent.getStringExtra("extra_server_url"))

        LocalWebHostService.stop(app)
        val stoppedIntent = Shadows.shadowOf(app).nextStoppedService
        assertNotNull(stoppedIntent)
    }

    // -------------------------------------------------------------------------
    // 3. WebHostLifecycleCoordinator
    // -------------------------------------------------------------------------

    private fun stubBridge(): WebHostBridge = AppTestFixtures.StubWebHostBridge()

    @Test
    fun webHostLifecycleCoordinator_startsReusesBumpsVersionAndStopsCleanly() {
        val coordinator = WebHostLifecycleCoordinator(app)
        val initialVersion = coordinator.currentVersion
        val liveLatch = CountDownLatch(1)
        val liveUrls = AtomicReference<List<String>>(emptyList())
        val alreadyRunningFlag = AtomicBoolean(true)
        val errorRef = AtomicReference<String?>(null)
        val bgUnavailableCount = AtomicInteger(0)

        try {
            coordinator.start(
                bridge = stubBridge(),
                onStopRequested = {},
                onLive = { urls, alreadyRunning ->
                    liveUrls.set(urls)
                    alreadyRunningFlag.set(alreadyRunning)
                    liveLatch.countDown()
                },
                onError = { errorRef.set(it) },
                onBackgroundHostingUnavailable = { bgUnavailableCount.incrementAndGet() }
            )

            assertTrue("Server should report live within 10s (error=${errorRef.get()})", liveLatch.await(10, TimeUnit.SECONDS))
            assertNull(errorRef.get())
            assertFalse("First start should report alreadyRunning=false", alreadyRunningFlag.get())
            assertTrue("Expected at least one reachable URL", liveUrls.get().isNotEmpty())
            val versionDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (coordinator.currentVersion <= initialVersion && System.nanoTime() < versionDeadline) {
                Thread.sleep(10)
            }
            assertTrue("State version should increment after start", coordinator.currentVersion > initialVersion)

            val versionBeforeBump = coordinator.currentVersion
            coordinator.bumpStateVersion()
            assertEquals(versionBeforeBump + 1L, coordinator.currentVersion)

            // Foreground unavailable signal after onLive should deliver immediately
            LocalWebHostService.onForegroundUnavailable?.invoke()
            assertEquals(1, bgUnavailableCount.get())

            // Second start while already running reuses existing server
            val secondLive = AtomicBoolean(false)
            val secondAlreadyRunning = AtomicBoolean(false)
            coordinator.start(
                bridge = stubBridge(),
                onStopRequested = {},
                onLive = { urls, alreadyRunning ->
                    secondLive.set(urls.isNotEmpty())
                    secondAlreadyRunning.set(alreadyRunning)
                },
                onError = { fail("Unexpected error on reuse: $it") }
            )
            assertTrue(secondLive.get())
            assertTrue("Second start while running must report alreadyRunning=true", secondAlreadyRunning.get())
        } finally {
            coordinator.stop()
        }

        assertNull("stop() must clear certificateFingerprint", coordinator.certificateFingerprint)
        assertNull("stop() must clear onStopRequested callback", LocalWebHostService.onStopRequested)
        assertNull("stop() must clear onForegroundUnavailable callback", LocalWebHostService.onForegroundUnavailable)
    }

    // -------------------------------------------------------------------------
    // 4. GameSoundEffects & CompetitiveWordsApplication
    // -------------------------------------------------------------------------

    @Test
    fun gameSoundEffects_andApplicationOnCreate_runSafelyUnderRobolectric() {
        GameSoundEffects.playTileTap()
        GameSoundEffects.playWordScored(isBigScore = false)
        GameSoundEffects.playWordScored(isBigScore = true)
        GameSoundEffects.playBingoFanfare()
        GameSoundEffects.playBidirectionalBonus()
        GameSoundEffects.playPalindromeBonus()
        GameSoundEffects.playBadgeUnlocked()
        GameSoundEffects.playInvalidMove()
        GameSoundEffects.playTurnReady()

        // CompetitiveWordsApplication.onCreate must safely skip PlayGamesSdk when project ID is placeholder
        val customApp = CompetitiveWordsApplication()
        val attachBase = android.content.ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", android.content.Context::class.java)
        attachBase.isAccessible = true
        attachBase.invoke(customApp, app)
        customApp.onCreate()
    }
}
