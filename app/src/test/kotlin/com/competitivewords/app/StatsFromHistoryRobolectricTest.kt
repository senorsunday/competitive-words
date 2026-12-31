package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.ui.AppUiState
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.core.engine.PlayerAnalyticsEngine
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What a player's own stats count, and what they leave out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StatsFromHistoryRobolectricTest {

    private val me = "local-player"

    /** Seat 0 scored 10 with CAT, seat 1 scored 6 with ART. */
    private fun sample(id: String) = AppTestFixtures.sampleMatchHistoryEntry(matchId = id)

    @Test
    fun myBestWordIsOneThatIPlayed() {
        val repo = AppTestFixtures.tempStorageRepo()
        repo.saveMatchHistoryEntry(sample("behind").copy(playerIdsBySeat = mapOf(0 to "ai-tier-5", 1 to me)))
        assertEquals("ART" to 6, repo.computeStats(me).let { it.highestScoringWord to it.highestWordScore })
        assertEquals("ART" to 6, repo.computeAnalytics(me).let { it.highestWord to it.highestWordScore })
    }

    @Test
    fun playingAloneIsNeitherAWinNorALoss() {
        val repo = AppTestFixtures.tempStorageRepo()
        repo.saveMatchHistoryEntry(
            sample("alone").copy(
                playerIdsBySeat = mapOf(0 to me),
                playerNamesBySeat = mapOf(0 to "Alice"),
                finalScores = mapOf(0 to 10)
            )
        )
        val stats = repo.computeStats(me)
        assertEquals(Triple(1, 0, 0), Triple(stats.matchesPlayed, stats.wins, stats.losses))
        assertEquals(10, stats.averageScore)
    }

    @Test
    fun aCoopPartnerIsNotAnOpponent() {
        val repo = AppTestFixtures.tempStorageRepo()
        val ids = mapOf(0 to me, 1 to "ai-tier-9")
        repo.saveMatchHistoryEntry(sample("crossword").copy(playerIdsBySeat = ids, teamWon = true))
        repo.saveMatchHistoryEntry(sample("growing").copy(playerIdsBySeat = ids, rulesetName = "Growing Board (Co-op)"))

        val stats = repo.computeStats(me)
        assertEquals("Only the crossword can be won", 1 to 0, stats.wins to stats.losses)
        assertTrue(stats.headToHeadWinsByPeerId.isEmpty())
        val analytics = repo.computeAnalytics(me)
        assertEquals(2, analytics.totalMatches)
        assertEquals(0, analytics.competitiveMatches)
        assertEquals(PlayerAnalyticsEngine.INITIAL_ELO, analytics.currentElo)
        assertTrue(analytics.headToHead.isEmpty())
    }

    @Test
    fun aBackupOfMoreThanAThousandGamesCanBeRestored() {
        val old = AppTestFixtures.tempStorageRepo()
        old.saveMatchHistoryEntry(sample("game-0").copy(finalBoard = null, playTurnRecords = emptyList()))
        val backup = JSONObject(old.exportBackupJson())
        val one = backup.getJSONArray("history").getJSONObject(0).toString()
        backup.put("history", JSONArray().apply {
            repeat(1_001) { put(JSONObject(one).put("matchId", "game-$it")) }
        })

        val restored = AppTestFixtures.tempStorageRepo()
        val _ = restored.importBackupJson(backup.toString()).getOrThrow()
        assertEquals(1_001, restored.loadHistory().size)
    }

    @Test
    fun statsFollowTheHistoryWhicheverModeAddedToIt() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = AppViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()
        val myId = viewModel.uiState.value.profile.publicKeyHex
        assertEquals(0, viewModel.uiState.value.stats.matchesPlayed)

        val history = LocalStorageRepository(app)
            .saveMatchHistoryEntry(sample("item").copy(playerIdsBySeat = mapOf(0 to myId, 1 to "item-bot-1")))
        val field = AppViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(viewModel) as MutableStateFlow<AppUiState>
        flow.value = flow.value.copy(matchHistory = history)

        val deadline = System.currentTimeMillis() + 30_000
        while (viewModel.uiState.value.stats.matchesPlayed == 0 && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertEquals(1, viewModel.uiState.value.stats.wins)
        assertEquals(1, viewModel.uiState.value.analytics.wins)
    }
}
