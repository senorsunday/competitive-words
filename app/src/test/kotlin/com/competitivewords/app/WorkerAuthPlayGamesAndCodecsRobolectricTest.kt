package com.competitivewords.app

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.competitivewords.app.firebase.CloudTurnCheckScheduler
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import com.competitivewords.app.firebase.FreeForAllSessionCodec
import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.firebase.ItemModeSessionCodec
import com.competitivewords.app.playgames.PlayGamesConfig
import com.competitivewords.app.playgames.PlayGamesCoordinator
import com.competitivewords.app.playgames.PlayGamesStatus
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkerAuthPlayGamesAndCodecsRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        try {
            if (!WorkManager.isInitialized()) {
                WorkManager.initialize(context, Configuration.Builder().build())
            }
        } catch (_: Throwable) {
            // Already initialized by another test in the same JVM
        }
    }

    // -------------------------------------------------------------------------
    // 1. CloudTurnCheckScheduler & Notification Permission
    // -------------------------------------------------------------------------

    @Test
    fun cloudTurnCheckScheduler_enqueuesAndCancelsUniquePeriodicWork() {
        CloudTurnCheckScheduler.syncSchedule(context, enabled = true)
        val wm = WorkManager.getInstance(context)
        val enqueued = wm.getWorkInfosForUniqueWork(CloudTurnCheckScheduler.UNIQUE_WORK_NAME)
            .get(5, TimeUnit.SECONDS)
        assertTrue(
            "Expected periodic work to be scheduled",
            enqueued.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
        )

        CloudTurnCheckScheduler.syncSchedule(context, enabled = false)
        val cancelled = wm.getWorkInfosForUniqueWork(CloudTurnCheckScheduler.UNIQUE_WORK_NAME)
            .get(5, TimeUnit.SECONDS)
        assertTrue(
            "Expected periodic work to be cancelled",
            cancelled.isEmpty() || cancelled.all { it.state == WorkInfo.State.CANCELLED }
        )
    }

    @Test
    fun cloudTurnNotificationManager_checksPostNotificationsPermissionOnApi36() {
        val app = context as Application
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(CloudTurnNotificationManager.hasNotificationPermission(context))

        shadowApp.grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(CloudTurnNotificationManager.hasNotificationPermission(context))
    }

    // -------------------------------------------------------------------------
    // 2. PlayGamesCoordinator Unconfigured Safe No-Op Lifecycle
    // -------------------------------------------------------------------------

    @Test
    fun playGamesCoordinator_unconfiguredIdsSafelyNoOpLifecycle() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val statuses = mutableListOf<PlayGamesStatus>()
            val coordinator = PlayGamesCoordinator(context, scope) { statuses.add(it) }
            val configured = PlayGamesConfig.isConfigured(context)
            assertEquals(configured, coordinator.initialStatus().isConfigured)
            assertFalse(coordinator.initialStatus().isSignedIn)

            val activity = Robolectric.buildActivity(Activity::class.java).create().get()
            coordinator.attachActivity(activity)
            assertTrue(statuses.isNotEmpty())
            assertEquals(configured, statuses.last().isConfigured)

            if (!configured) {
                val signInResult = AtomicBoolean(true)
                coordinator.signIn { ok, _ -> signInResult.set(ok) }
                assertFalse("Unconfigured Play Games signIn must return false", signInResult.get())
            }

            coordinator.detachActivity(activity)
            // After detach, signIn must return false cleanly
            val afterDetach = AtomicBoolean(true)
            coordinator.signIn { ok, _ -> afterDetach.set(ok) }
            assertFalse(afterDetach.get())
        } finally {
            scope.cancel()
        }
    }

    // -------------------------------------------------------------------------
    // 3. Session Codec Summaries, Prefix Detection, and Monotonic Revisions
    // -------------------------------------------------------------------------

    @Test
    fun sessionCodecs_buildScoresSummaryAndMonotonicSyncRevisions() {
        val ruleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9)
        val lex = AppTestFixtures.bundledEnglishLexicon

        // FreeForAllSessionCodec
        assertTrue(FreeForAllSessionCodec.isFfaRoomRuleset("${FreeForAllSessionCodec.FFA_RULESET_PREFIX}11×11"))
        assertFalse(FreeForAllSessionCodec.isFfaRoomRuleset("Classic 15×15"))

        val ffaSession = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-sum-1",
            baseRuleset = ruleset,
            humanPlayers = listOf("p1" to "VeryLongDisplayNameAlice", "p2" to "Bob"),
            growingBoard = false,
            boardSizeOverride = 9
        ).copy(scores = mapOf(0 to 42, 1 to 19))
        val ffaSummary = FreeForAllSessionCodec.buildScoresSummary(ffaSession)
        assertTrue(ffaSummary.contains("VeryLongDispla: 42"))
        assertTrue(ffaSummary.contains("Bob: 19"))
        assertTrue(ffaSummary.length <= 200)

        // GrowingBoardSessionCodec: Co-op vs Competitive summaries & syncRevision monotonicity
        val coopSession = GrowingBoardEngine.startSession(
            sessionId = "gb-coop-1",
            mode = GrowingBoardEngine.GrowingBoardMode.COOPERATIVE,
            baseRuleset = ruleset,
            seats = AppTestFixtures.twoHumanSeats("Alice", "Bob"),
            showAllRacks = true,
            hardModeDecay = false,
            lexicon = lex
        ).copy(scores = mapOf(0 to 15, 1 to 25))
        val coopSummary = GrowingBoardSessionCodec.buildScoresSummary(coopSession)
        assertTrue("Expected Team summary, got: $coopSummary", coopSummary.startsWith("Team: 40 ("))

        val compSession = coopSession.copy(
            mode = GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
            turnNumber = 3,
            decayRingsLost = 1,
            isFinished = false
        )
        val compSummary = GrowingBoardSessionCodec.buildScoresSummary(compSession)
        assertEquals("Alice: 15 · Bob: 25", compSummary)

        val revBase = GrowingBoardSessionCodec.syncRevision(compSession)
        val revDecay = GrowingBoardSessionCodec.syncRevision(compSession.copy(decayRingsLost = 2))
        val revFinished = GrowingBoardSessionCodec.syncRevision(compSession.copy(isFinished = true))
        val revNextTurn = GrowingBoardSessionCodec.syncRevision(compSession.copy(turnNumber = 4))
        assertTrue(revDecay > revBase)
        assertTrue(revFinished > revDecay)
        assertTrue(revNextTurn > revFinished)

        // ItemModeSessionCodec: summary & non-wrapping syncRevision past 100 events
        val itemSeats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val itemSession = ItemModeEngine.startMultiplayerSession(
            sessionId = "item-sum-1",
            baseRuleset = ruleset,
            seats = itemSeats,
            unlockedPool = ItemUnlockProgress().unlockedItems(),
            playerItemUsageCounts = emptyMap()
        ).copy(scores = mapOf(0 to 31, 1 to 28), turnNumber = 2)
        assertEquals("Alice: 31 · Bob: 28", ItemModeSessionCodec.buildScoresSummary(itemSession))

        val ev99 = ItemModeEngine.ItemEvent(
            sequenceNumber = 99,
            seatIndex = 0,
            actorName = "Alice",
            message = "Used Mulligan",
            itemType = ItemType.FREE_MULLIGAN,
            isItemActivation = true
        )
        val ev100 = ev99.copy(sequenceNumber = 100)
        val rev99 = ItemModeSessionCodec.syncRevision(itemSession.copy(recentEvents = listOf(ev99)))
        val rev100 = ItemModeSessionCodec.syncRevision(itemSession.copy(recentEvents = listOf(ev99, ev100)))
        val revItemFinished = ItemModeSessionCodec.syncRevision(
            itemSession.copy(recentEvents = listOf(ev99, ev100), isFinished = true)
        )
        assertTrue("Event 100 must NOT wrap below event 99", rev100 > rev99)
        assertTrue(revItemFinished > rev100)
    }
}
