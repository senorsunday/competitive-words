package com.competitivewords.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.ui.AppViewModel
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.util.MessageTurnCodec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** A game in which the player takes a hint moves none of that player's achievements. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HintsAndAchievementsRobolectricTest {

    private val me = "local-player"
    private val application get() = ApplicationProvider.getApplicationContext<Application>()

    // ---- What is stored ----

    /** A game I won with 300 points, against the computer unless told otherwise. */
    private fun wonMatch(
        id: String,
        opponent: PlayerSeat? = PlayerSeat(1, "ai-tier-8", "Bot", PlayerKind.AI, aiTier = 8)
    ): MatchState {
        val seats = listOfNotNull(PlayerSeat(0, me, "You", PlayerKind.HUMAN), opponent)
        return MatchEngine.createInitialState(
            matchId = id,
            ruleset = Ruleset.classic(),
            seats = seats,
            initialRacks = seats.associate { it.seatIndex to listOf(Tile(it.seatIndex, "A", 1)) },
            initialRackCounts = seats.associate { it.seatIndex to 1 },
            remainingBagCount = 0
        ).copy(status = MatchStatus.FINISHED, scores = seats.associate { it.seatIndex to 300 - 100 * it.seatIndex })
    }

    private fun LocalStorageRepository.finish(match: MatchState, usedHints: Boolean = false) {
        recordCompletedMatch(match, usedHints = usedHints)
        recordMatchForAchievements(match, me, loadDailyProgress(), customRulesetCount = 0)
    }

    private fun LocalStorageRepository.progress(id: AchievementId) =
        loadAchievements(me).items.first { it.id == id }.currentValue

    /** Matches played, matches won, points scored and the strongest computer beaten. */
    private fun LocalStorageRepository.totals() = listOf(
        AchievementId.VETERAN_PLAYER, AchievementId.FIRST_VICTORY, AchievementId.POINT_HARVESTER, AchievementId.BEAT_HARD_AI
    ).map { progress(it) }

    @Test
    fun aGameWithMyHintCountsForNothingAndTheNextOneCountsAgain() {
        val dir = java.nio.file.Files.createTempDirectory("cw-hints").toFile()
        LocalStorageRepository(dir).markHintTaken(me, "hinted")

        // The app was closed and opened again before the game ended.
        val repo = LocalStorageRepository(dir)
        repo.finish(wonMatch("hinted"), usedHints = true)
        assertEquals(listOf(0, 0, 0, 0), repo.totals())
        assertTrue(repo.loadAchievements(me).items.none { it.isUnlocked })
        assertTrue(repo.loadHistory().single().ownerUsedHints)

        repo.finish(wonMatch("on-my-own"))
        assertEquals(listOf(1, 1, 300, 8), repo.totals())
    }

    @Test
    fun aHintTakenByAnotherPlayerOnThisPhoneDoesNotTouchMyAchievements() {
        val repo = AppTestFixtures.tempStorageRepo()
        repo.finish(wonMatch("shared", PlayerSeat(1, "local-human-1", "Ben", PlayerKind.HUMAN)), usedHints = true)
        assertEquals(listOf(1, 1, 300, 0), repo.totals())
        repo.loadHistory().single().let { assertEquals(true to false, it.usedHints to it.ownerUsedHints) }
    }

    @Test
    fun aDailyMatchFinishedWithAHintIsDoneButCountsOnlyOncePlayedWithoutOne() {
        val repo = AppTestFixtures.tempStorageRepo()
        repo.recordDailyCompletion("2026-12-30", 200, tookHint = true)
        assertTrue(repo.loadDailyProgress().isDateCompleted("2026-12-30"))
        assertEquals(0, repo.progress(AchievementId.DAILY_CHALLENGES_7))
        assertEquals(0, repo.progress(AchievementId.FIRST_DAILY_CHALLENGE))

        repo.recordDailyCompletion("2026-12-30", 150)
        assertEquals(1, repo.progress(AchievementId.DAILY_CHALLENGES_7))
        // Playing it once more with a hint doesn't take that away.
        repo.recordDailyCompletion("2026-12-30", 250, tookHint = true)
        assertEquals(1, repo.loadDailyProgress().totalCompletedHintFree)
    }

    @Test
    fun aSolitaireScoreWithAHintIsMyBestButNotAnAchievement() {
        val repo = AppTestFixtures.tempStorageRepo()
        repo.recordSolitaireScore(120)
        repo.recordSolitaireScore(260, tookHint = true)
        assertEquals(260, repo.loadDailyProgress().solitaireBestScore)
        assertEquals(120, repo.progress(AchievementId.SOLITAIRE_250))
    }

    @Test
    fun scoresSavedBeforeThisStillCount() {
        val dir = java.nio.file.Files.createTempDirectory("cw-hints").toFile()
        val repo = LocalStorageRepository(dir)
        repo.recordSolitaireScore(260)
        val file = dir.walk().single { it.isFile && it.readText().contains("solitaireBestHintFree") }
        file.writeText(JSONObject(file.readText()).apply { remove("solitaireBestHintFree") }.toString())
        assertEquals(260, repo.progress(AchievementId.SOLITAIRE_250))
    }

    @Test
    fun achievementsRebuiltFromTheHistoryLeaveOutGamesWithMyHints() {
        val dir = java.nio.file.Files.createTempDirectory("cw-hints").toFile()
        val repo = LocalStorageRepository(dir)
        repo.recordCompletedMatch(wonMatch("hinted"), usedHints = true)
        repo.recordCompletedMatch(wonMatch("on-my-own"))
        assertFalse(File(dir, "achievements.json").exists())
        assertEquals(listOf(1, 1, 300, 8), repo.totals())
    }

    @Test
    fun threeStarsOnTheDailyPuzzleCountOnlyBeforeItsAnswerWasShown() {
        val repo = AppTestFixtures.tempStorageRepo()
        repo.recordDailyPuzzleAttempt("2026-12-29", score = 10, stars = 1)
        repo.recordDailyPuzzleAttempt("2026-12-29", score = 40, stars = 3)
        assertEquals("The puzzle still shows its stars", 3, repo.loadDailyProgress().puzzleStarsFor("2026-12-29"))
        assertEquals(0, repo.progress(AchievementId.DAILY_PUZZLE_THREE_STARS))

        repo.recordDailyPuzzleAttempt("2026-12-30", score = 40, stars = 3)
        assertEquals(1, repo.progress(AchievementId.DAILY_PUZZLE_THREE_STARS))
        // Trying that one again takes nothing away.
        repo.recordDailyPuzzleAttempt("2026-12-30", score = 10, stars = 1)
        repo.recordDailyPuzzleAttempt("2026-12-30", score = 40, stars = 3)
        assertEquals(1, repo.loadDailyProgress().firstTryThreeStarPuzzles)
    }

    @Test
    fun aCloudBackupKeepsRetriedAndFirstTryPuzzlesApart() {
        val old = AppTestFixtures.tempStorageRepo()
        for (date in listOf("2026-12-28", "2026-12-29")) {
            old.recordDailyPuzzleAttempt(date, score = 10, stars = 1)
            old.recordDailyPuzzleAttempt(date, score = 40, stars = 3)
        }
        val phone = AppTestFixtures.tempStorageRepo()
        phone.recordDailyPuzzleAttempt("2026-12-29", score = 40, stars = 3)
        val _ = phone.mergeCloudBackupJson(old.exportCompactCloudBackupJson(me), me).getOrThrow()
        assertEquals(3, phone.loadDailyProgress().puzzleStarsFor("2026-12-28"))
        assertEquals(setOf("2026-12-28"), phone.loadDailyProgress().puzzleRetriedDates)
        assertEquals(1, phone.loadDailyProgress().firstTryThreeStarPuzzles)
    }

    @Test
    fun aCloudBackupBringsTheHintsAlong() {
        val old = AppTestFixtures.tempStorageRepo()
        old.markHintTaken(me, "still-playing")
        old.recordDailyCompletion("2026-12-29", 200, tookHint = true)
        old.recordDailyCompletion("2026-12-30", 200, tookHint = true)
        old.recordSolitaireScore(260, tookHint = true)

        val phone = AppTestFixtures.tempStorageRepo()
        phone.recordDailyCompletion("2026-12-30", 100)
        val _ = phone.mergeCloudBackupJson(old.exportCompactCloudBackupJson(me), me).getOrThrow()
        assertEquals(2, phone.loadDailyProgress().totalCompleted)
        assertEquals(1, phone.progress(AchievementId.DAILY_CHALLENGES_7))
        assertEquals(0, phone.progress(AchievementId.SOLITAIRE_250))
        phone.finish(wonMatch("still-playing"))
        assertEquals(0, phone.progress(AchievementId.VETERAN_PLAYER))
    }

    // ---- In the app ----

    private fun AppViewModel.match() = uiState.value.activeMatch!!

    private fun AppViewModel.gamesCounted() =
        uiState.value.achievements.first { it.id == AchievementId.VETERAN_PLAYER }.currentValue

    private fun AppViewModel.takeHint() {
        requestSoloHint()
        val deadline = System.currentTimeMillis() + 60_000
        while (uiState.value.hintLoading) {
            assertTrue("Timed out waiting for the hint", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    /** Plays the best move of the puzzle for [date] and says how far the three-star achievement is. */
    private fun playBestMove(date: String): Int {
        val viewModel = AppViewModel(application)
        viewModel.loadDailyPuzzle(date)
        val deadline = System.currentTimeMillis() + 60_000
        while (viewModel.uiState.value.dailyPuzzleLoading) {
            assertTrue("Timed out waiting for the puzzle", System.currentTimeMillis() < deadline)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        val puzzle = viewModel.uiState.value.dailyPuzzle!!
        for (p in puzzle.optimalPlacements) {
            assertTrue(viewModel.placeDailyPuzzleTile(puzzle.rack.first { it.id == p.tileId }, p.coord, p.assignedBlankSymbol))
        }
        viewModel.submitDailyPuzzleAttempt()
        assertEquals(3, viewModel.uiState.value.dailyPuzzleAttempt!!.starsEarned)
        return viewModel.uiState.value.achievements.first { it.id == AchievementId.DAILY_PUZZLE_THREE_STARS }.currentValue
    }

    @Test
    fun replayingTheAnswerOfTheDailyPuzzleEarnsNoBadge() {
        LocalStorageRepository(application).recordDailyPuzzleAttempt("2026-12-29", score = 1, stars = 0)
        assertEquals(0, playBestMove("2026-12-29"))
        assertEquals(1, playBestMove("2026-12-30"))
    }

    private fun startWithBen(viewModel: AppViewModel, mode: ConnectionMode, bensId: String) {
        viewModel.setConnectionMode(mode)
        viewModel.updateLobbySeats(
            listOf(
                PlayerSeat(0, viewModel.uiState.value.profile.publicKeyHex, "Ana", PlayerKind.HUMAN),
                PlayerSeat(1, bensId, "Ben", PlayerKind.HUMAN)
            )
        )
        viewModel.startLocalMatch()
    }

    @Test
    fun aSolitaireGameWithAHintMovesNothingEvenAfterItIsReopened() {
        val first = AppViewModel(application)
        first.startSolitaireMatch()
        first.takeHint()
        val id = first.match().matchId

        val viewModel = AppViewModel(application)
        assertTrue(viewModel.resumeSavedMatch(id))
        assertTrue(id in viewModel.uiState.value.hintedMatchIds)
        viewModel.resignActiveSeat()
        assertEquals(MatchStatus.FINISHED, viewModel.match().status)
        assertEquals(0, viewModel.gamesCounted())

        viewModel.startSolitaireMatch()
        assertFalse(viewModel.match().matchId in viewModel.uiState.value.hintedMatchIds)
        viewModel.resignActiveSeat()
        assertEquals(1, viewModel.gamesCounted())
    }

    @Test
    fun onASharedPhoneOnlyTheOwnersHintCounts() {
        val viewModel = AppViewModel(application)
        startWithBen(viewModel, ConnectionMode.PASS_AND_PLAY, "local-human-1")
        viewModel.passTurn()
        assertEquals(1, viewModel.match().activeSeatIndex)
        viewModel.takeHint()
        assertTrue("The game is unrated for both", viewModel.uiState.value.usedHintsInActiveMatch)
        assertTrue(viewModel.uiState.value.hintedMatchIds.isEmpty())
        viewModel.resignActiveSeat()
        assertEquals(1, viewModel.gamesCounted())

        startWithBen(viewModel, ConnectionMode.PASS_AND_PLAY, "local-human-1")
        viewModel.takeHint()
        assertEquals(setOf(viewModel.match().matchId), viewModel.uiState.value.hintedMatchIds)
        viewModel.resignActiveSeat()
        assertEquals("Still only the first game", 1, viewModel.gamesCounted())
    }

    @Test
    fun aHintIsRememberedWhenTheOtherPlayersTurnArrives() {
        val viewModel = AppViewModel(application)
        startWithBen(viewModel, ConnectionMode.SMS_MMS_RCS, "remote-human-1")
        viewModel.takeHint()
        viewModel.passTurn()
        val afterMine = viewModel.match()
        val afterBens = MatchEngine.applyPass(afterMine, 1)
        assertTrue(viewModel.importMessageTurn(MessageTurnCodec.encode(afterBens, emptyList())))
        assertTrue(viewModel.uiState.value.usedHintsInActiveMatch)

        // Ben's phone ends the game.
        val over = viewModel.match().let { it.copy(turnNumber = it.turnNumber + 1, status = MatchStatus.FINISHED) }
        assertTrue(viewModel.importMessageTurn(MessageTurnCodec.encode(over, emptyList())))
        assertEquals(0, viewModel.gamesCounted())
        assertTrue(LocalStorageRepository(application).loadHistory().single { it.matchId == over.matchId }.ownerUsedHints)
    }
}
