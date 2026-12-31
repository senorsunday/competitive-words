package com.competitivewords.app

import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.data.QuickPlaySettings
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.ColorVisionPalette
import com.competitivewords.app.ui.theme.ReadingFont
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.engine.AchievementId
import com.competitivewords.core.engine.DeterministicBagReplay
import com.competitivewords.core.engine.DuplicateMatchEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.engine.WordBankEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

class LocalStorageBackupTest {

    private fun tempRepo(): LocalStorageRepository = AppTestFixtures.tempStorageRepo()

    @Test
    fun aRejectedBackupLeavesEveryExistingFileUntouched() {
        val root = Files.createTempDirectory("cw-restore-test").toFile()
        val repo = LocalStorageRepository(root)
        val historyFile = File(root, "match_history.json")
        historyFile.writeText("[{\"matchId\":\"kept\"}]")
        val before = historyFile.readText()
        val backup = org.json.JSONObject().apply {
            put("format", "competitive-words-backup")
            put("history", org.json.JSONArray())
            // Validated after the history section: the whole import must still be refused untouched.
            put("network", org.json.JSONObject().put("signalingUrl", "ws://relay.example.com"))
        }.toString()

        val result = repo.importBackupJson(backup)

        assertTrue(result.isFailure)
        assertEquals(before, historyFile.readText())
        assertFalse(File(root, "match_history.json.restore").exists())
    }

    @Test
    fun clearLocalDataReportsFilesItCouldNotDelete() {
        val root = Files.createTempDirectory("cw-clear-test").toFile()
        val repo = LocalStorageRepository(root)
        repo.saveWordBank(listOf(com.competitivewords.core.engine.WordBankEntry(word = "CAT", bestScore = 5)))
        // A non-empty directory where the history file belongs cannot be deleted with File.delete().
        File(root, "match_history.json").apply { mkdirs(); File(this, "stuck").writeText("x") }

        val leftovers = repo.clearAllLocalData(includeCustomRulesets = false)

        assertEquals(listOf("match_history.json"), leftovers)
        assertTrue("Deletable files are still removed", repo.loadWordBank().isEmpty())
        File(root, "match_history.json").deleteRecursively()
        assertEquals(emptyList<String>(), repo.clearAllLocalData(includeCustomRulesets = true))
    }

    @Test
    fun backupExportImportRoundTripPreservesProfileRulesetsHistoryWordBankDuplicateStatsAndInitialBag() {
        val src = tempRepo()
        val profile = src.loadOrCreateProfile("Tester")
        val blitz = RulesetPresets.allPresets().first { it.id == RulesetPresets.PresetId.QUICK_BLITZ }.ruleset
        src.saveRuleset(blitz)
        src.saveAccessibilitySettings(
            AccessibilitySettings(
                highContrast = true,
                boardTheme = BoardTheme.TOURNAMENT_EMERALD,
                tileTheme = TileTheme.SLATE_DARK,
                readingFont = ReadingFont.DYSLEXIA_FRIENDLY,
                colorVisionPalette = ColorVisionPalette.DEUTERANOPIA_PROTANOPIA,
                showBonusPatterns = true,
                showBoardCoordinates = true,
                reduceMotion = true,
                confirmBeforePlay = true,
                keepScreenOn = true,
                leftHandedControls = true,
                speechRate = 0.75f
            )
        )
        src.saveQuickPlaySettings(
            QuickPlaySettings(
                rulesetId = blitz.id,
                languageCode = "es",
                aiTier = 8,
                aiStyle = AiStyle.AGGRESSIVE,
                opponentCount = 2,
                boardSizeOverride = 11,
                clockModeOverride = MatchClockMode.PER_TURN,
                clockSecondsOverride = 60
            )
        )
        src.recordDailyCompletion("2026-11-27", 310)
        src.recordSolitaireScore(285)

        val wb = WordBankEngine.addOrUpdate(emptyList(), "QUARTZ", "en", bestScore = 54, note = "Top Q play")
        src.saveWordBank(wb)

        val dupSession = DuplicateMatchEngine.startSession("dup-1", Ruleset.classic(), aiTier = 6, rng = Random(3L))
            .copy(humanTotalScore = 210, aiTotalScore = 240, isFinished = true)
        src.recordDuplicateFinished(dupSession)

        val seats = listOf(
            PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
            PlayerSeat(1, "ai-tier-5", "Computer", PlayerKind.AI, aiTier = 5)
        )
        val orderedBag = LanguageRegistry.resolveTileDistribution(blitz).expandToBagTiles().shuffled(Random(99L))
        val deal = DeterministicBagReplay.createMatchFromOrderedBag("hist-1", blitz, seats, orderedBag)
        val finished = deal.state.copy(
            status = MatchStatus.FINISHED,
            scores = mapOf(0 to 240, 1 to 195),
            endReason = "Bag empty"
        )
        src.recordCompletedMatch(finished, initialBagTiles = orderedBag)

        val backupJson = src.exportBackupJson()

        // Restore into a completely fresh storage directory
        val dst = tempRepo()
        val importRes = dst.importBackupJson(backupJson)
        assertTrue("Import should succeed: ${importRes.exceptionOrNull()}", importRes.isSuccess)
        assertTrue("Expected at least 7 sections restored", importRes.getOrThrow() >= 7)

        val restoredProfile = dst.loadOrCreateProfile("Fallback")
        assertEquals(profile.publicKeyHex, restoredProfile.publicKeyHex)
        assertEquals("Tester", restoredProfile.displayName)
        val restoredA11y = dst.loadAccessibilitySettings()
        assertEquals(BoardTheme.TOURNAMENT_EMERALD, restoredA11y.boardTheme)
        assertEquals(TileTheme.SLATE_DARK, restoredA11y.tileTheme)
        assertTrue(restoredA11y.highContrast)
        assertEquals(ReadingFont.DYSLEXIA_FRIENDLY, restoredA11y.readingFont)
        assertEquals(ColorVisionPalette.DEUTERANOPIA_PROTANOPIA, restoredA11y.colorVisionPalette)
        assertTrue(restoredA11y.showBonusPatterns)
        assertTrue(restoredA11y.showBoardCoordinates)
        assertTrue(restoredA11y.reduceMotion)
        assertTrue(restoredA11y.confirmBeforePlay)
        assertTrue(restoredA11y.keepScreenOn)
        assertTrue(restoredA11y.leftHandedControls)
        assertEquals(0.75f, restoredA11y.speechRate, 0.001f)

        val resetA11y = restoredA11y.withAccessibilityDefaultsReset()
        assertEquals(BoardTheme.TOURNAMENT_EMERALD, resetA11y.boardTheme)
        assertEquals(TileTheme.SLATE_DARK, resetA11y.tileTheme)
        assertFalse(resetA11y.highContrast)
        assertEquals(ReadingFont.DEFAULT, resetA11y.readingFont)
        assertEquals(ColorVisionPalette.STANDARD, resetA11y.colorVisionPalette)
        assertFalse(resetA11y.confirmBeforePlay)
        assertFalse(resetA11y.leftHandedControls)
        assertEquals(1.0f, resetA11y.speechRate, 0.001f)

        val easyRead = resetA11y.withEasyReadEnabled(true)
        assertTrue(easyRead.isEasyReadActive)
        assertEquals(ReadingFont.HYPERLEGIBLE, easyRead.readingFont)
        assertTrue(easyRead.showBonusPatterns)
        assertTrue(easyRead.showBoardCoordinates)
        assertTrue(easyRead.reduceMotion)

        val restoredQp = dst.loadQuickPlaySettings()
        assertEquals(blitz.id, restoredQp.rulesetId)
        assertEquals("es", restoredQp.languageCode)
        assertEquals(8, restoredQp.aiTier)
        assertEquals(AiStyle.AGGRESSIVE, restoredQp.aiStyle)
        assertEquals(2, restoredQp.opponentCount)
        assertEquals(11, restoredQp.boardSizeOverride)
        assertEquals(MatchClockMode.PER_TURN, restoredQp.clockModeOverride)
        assertEquals(60, restoredQp.clockSecondsOverride)

        assertEquals(1, dst.loadWordBank().size)
        assertEquals("QUARTZ", dst.loadWordBank().first().word)
        assertEquals(1, dst.loadDuplicateStats().matchesCompleted)
        assertEquals(87, dst.loadDuplicateStats().bestEfficiencyPercent)

        val restoredHistory = dst.loadHistory()
        assertEquals(1, restoredHistory.size)
        val entry = restoredHistory.first()
        assertTrue("Restored history entry should support deterministic same-tile replay", entry.canReplaySameTiles)
        assertEquals(orderedBag, entry.initialBagTiles)
        assertEquals(blitz.boardWidth, entry.rulesetSnapshot?.boardWidth)
        assertEquals(2, entry.seatsSnapshot.size)
    }

    @Test
    fun accessibilityDailyAndAchievementDataLoadCleanly() {
        val dir = Files.createTempDirectory("cw-storage-load-test").toFile()
        File(dir, "accessibility_settings.json").writeText(
            """{"theme":"DARK","boardTheme":"WARM_WALNUT","tileTheme":"WARM_WOOD","highContrast":false,"fontScale":1.0}"""
        )
        File(dir, "daily_progress.json").writeText(
            """{"lastCompletedDate":"2026-11-20","completedDates":["2026-11-16","2026-11-17","2026-11-18","2026-11-19","2026-11-20"],"bestDailyScore":340,"solitaireBestScore":260}"""
        )
        File(dir, "achievements.json").writeText(
            """{"matchesPlayed":3,"dailyCompleted":7,"unlocked":{"DAILY_CHALLENGES_7":123456789},"processedMatches":["m1"]}"""
        )

        val repo = LocalStorageRepository(dir)
        val a11y = repo.loadAccessibilitySettings()
        assertEquals(BoardTheme.WARM_WALNUT, a11y.boardTheme)
        assertEquals(TileTheme.WARM_WOOD, a11y.tileTheme)

        val daily = repo.loadDailyProgress()
        assertEquals("2026-11-20", daily.lastCompletedDate)
        assertEquals(5, daily.totalCompleted)
        assertEquals(340, daily.bestDailyScore)

        val profile = repo.loadOrCreateProfile("CurrentUser")
        val ach = repo.loadAchievements(profile.publicKeyHex)
        val dailyBadge = ach.items.first { it.id == AchievementId.DAILY_CHALLENGES_7 }
        assertTrue("DAILY_CHALLENGES_7 unlock should load cleanly", dailyBadge.isUnlocked)
    }

    @Test
    fun replayedHistoryMatchIsPersistedAsReplayAndDoesNotChangeElo() {
        val repo = tempRepo()
        val profile = repo.loadOrCreateProfile("RatedPlayer")
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
            PlayerSeat(1, "ai-tier-8", "Tactician", PlayerKind.AI, aiTier = 8)
        )
        val bag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles().shuffled(Random(7L))
        val ratedMatch = DeterministicBagReplay.createMatchFromOrderedBag("rated-1", ruleset, seats, bag).state.copy(
            status = MatchStatus.FINISHED,
            scores = mapOf(0 to 360, 1 to 290),
            endReason = "Finished"
        )
        repo.recordCompletedMatch(ratedMatch, initialBagTiles = bag, isReplay = false)
        val before = repo.computeAnalytics(profile.publicKeyHex)

        val replayedMatch = DeterministicBagReplay.createMatchFromOrderedBag("replay-1", ruleset, seats, bag).state.copy(
            status = MatchStatus.FINISHED,
            scores = mapOf(0 to 500, 1 to 180),
            endReason = "Finished"
        )
        repo.recordCompletedMatch(replayedMatch, initialBagTiles = bag, isReplay = true)
        val after = repo.computeAnalytics(profile.publicKeyHex)

        assertTrue(repo.loadHistory().first { it.matchId == "replay-1" }.isReplay)
        assertFalse(repo.loadHistory().first { it.matchId == "rated-1" }.isReplay)
        assertEquals(before.currentElo, after.currentElo)
        assertEquals(before.peakElo, after.peakElo)
        assertEquals("The newest match is a replay, so its Elo delta is 0", 0, after.eloDeltaLastMatch)
        assertEquals(before.eloHistory, after.eloHistory)
    }

    @Test
    fun completedMatchKeepsPassesAndSwapsForTheTurnLogExports() {
        val repo = tempRepo()
        val profile = repo.loadOrCreateProfile("Logger")
        // The sample's plays are turns 1 and 2, so the pass and swap take turns 3 and 4.
        val entry = AppTestFixtures.sampleMatchHistoryEntry(matchId = "log-1").copy(
            totalTurns = 4,
            nonPlayTurnRecords = listOf(
                TurnRecord(3, 0, "p0", TurnAction.Pass, emptyList(), 0, 3L),
                TurnRecord(4, 1, "p1", TurnAction.TileSwap(listOf(5, 6)), emptyList(), 0, 4L)
            )
        )
        repo.saveMatchHistoryEntry(entry)
        val loaded = repo.loadHistory().first { it.matchId == "log-1" }
        assertTrue(loaded.hasCompleteTurnLog)
        val turns = loaded.exportTurnRecords()
        assertEquals(listOf(1, 2, 3, 4), turns.map { it.turnNumber })
        assertEquals(
            listOf("PlayWords", "PlayWords", "Pass", "TileSwap"),
            turns.map { it.action::class.simpleName }
        )
        assertEquals(listOf(5, 6), (turns.first { it.turnNumber == 4 }.action as TurnAction.TileSwap).tileIds)
        val csv = com.competitivewords.core.engine.MatchReplay.exportTurnLogCsv(
            loaded.rulesetName, loaded.playerNamesBySeat, turns, completeLog = loaded.hasCompleteTurnLog
        )
        assertTrue(csv.contains(",PASS,"))
        assertTrue(csv.contains(",SWAP,"))

        // An entry saved before passes were kept is labelled plays-only.
        val legacy = AppTestFixtures.sampleMatchHistoryEntry(matchId = "log-old")
        repo.saveMatchHistoryEntry(legacy)
        assertFalse(repo.loadHistory().first { it.matchId == "log-old" }.hasCompleteTurnLog)

        // Blasted tiles and clock penalties survive the history round trip for replays.
        val blasted = com.competitivewords.core.model.RemovedTileRecord(
            removedOnTurn = 4,
            placed = com.competitivewords.core.model.PlacedTile(
                com.competitivewords.core.model.Coord(7, 7),
                com.competitivewords.core.model.Tile(41, "?", 0, isBlank = true, assignedBlankSymbol = "Q"),
                placedOnTurn = 1
            )
        )
        val penalty = com.competitivewords.core.model.ScoreAdjustmentRecord(3, 1, -10)
        repo.saveMatchHistoryEntry(
            AppTestFixtures.sampleMatchHistoryEntry(matchId = "log-bomb")
                .copy(removedTiles = listOf(blasted), scoreAdjustments = listOf(penalty))
        )
        val bomb = repo.loadHistory().first { it.matchId == "log-bomb" }
        assertEquals(listOf(blasted), bomb.removedTiles)
        assertEquals(listOf(penalty), bomb.scoreAdjustments)
    }

    @Test
    fun backupImportRejectsMalformedAndWrongFormatWithoutCorruptingExistingData() {
        val repo = tempRepo()
        val original = repo.loadOrCreateProfile("SafeUser")

        assertTrue(repo.importBackupJson("not valid json {{{").isFailure)
        assertTrue(repo.importBackupJson("""{"format":"other-app"}""").isFailure)
        assertTrue(repo.importBackupJson("""{"format":"competitive-words-backup"}""").isFailure)
        assertTrue(repo.importBackupJson("""{"format":"competitive-words-backup","profile":{"displayName":"Broken"}}""").isFailure)

        val after = repo.loadOrCreateProfile("Fallback")
        assertEquals(original.publicKeyHex, after.publicKeyHex)
        assertEquals("SafeUser", after.displayName)
    }

    @Test
    fun onboardingFlagDefaultsFalseForNewUsersAndTrueAfterCompletion() {
        val repo = tempRepo()
        assertFalse(repo.hasCompletedOnboarding())
        repo.markOnboardingCompleted()
        assertTrue(repo.hasCompletedOnboarding())
    }

    @Test
    fun passphraseProtectedBackupRestoresKeyOnlyWithThePassphrase() {
        val src = tempRepo()
        val profile = src.loadOrCreateProfile("Tester")
        val json = src.exportBackupJson(keyPassphrase = "s3cret phrase".toCharArray())
        assertFalse("private key must not appear in plain text", json.contains(profile.privateKeyHex))
        assertTrue(json.contains("encryptedPrivateKey"))

        val missing = tempRepo().importBackupJson(json)
        assertTrue(missing.exceptionOrNull() is com.competitivewords.app.data.BackupPassphraseRequiredException)

        val wrong = tempRepo().importBackupJson(json, "nope".toCharArray())
        assertTrue(wrong.exceptionOrNull() is com.competitivewords.core.crypto.BackupKeyCipher.WrongPassphraseException)

        val dst = tempRepo()
        assertTrue(dst.importBackupJson(json, "s3cret phrase".toCharArray()).isSuccess)
        val restored = dst.loadOrCreateProfile("Other")
        assertEquals(profile.publicKeyHex, restored.publicKeyHex)
        assertEquals(profile.privateKeyHex, restored.privateKeyHex)
    }

    @Test
    fun blankPassphraseKeepsThePlainKeyBackup() {
        val src = tempRepo()
        val profile = src.loadOrCreateProfile("Tester")
        val json = src.exportBackupJson(keyPassphrase = CharArray(0))
        assertTrue(json.contains(profile.privateKeyHex))
        assertTrue(tempRepo().importBackupJson(json).isSuccess)
    }

    @Test
    fun aPlayerWhoRanOutOfTimeWhileAheadHasLostEvenAfterACloudRestore() {
        val repo = LocalStorageRepository(java.nio.file.Files.createTempDirectory("cw-forfeit").toFile())
        val me = "local-player"
        val seats = listOf(
            PlayerSeat(0, me, "You", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-tier-9", "Bot", PlayerKind.AI, aiTier = 9)
        )
        fun finish(id: String, loser: Int) {
            val state = MatchEngine.createInitialState(
                id, Ruleset.classic(), seats,
                mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))), mapOf(0 to 1, 1 to 1), 10
            ).copy(scores = mapOf(loser to 200, 1 - loser to 100))
            repo.recordCompletedMatch(MatchEngine.applyResign(state, loser, dueToClockExpiry = true))
        }

        finish("i-forfeit", loser = 0)
        assertEquals(setOf(1), repo.loadHistory().single().winningSeats)
        assertEquals(0 to 1, repo.computeStats(me).let { it.wins to it.losses })
        assertEquals(0 to 1, repo.computeAnalytics(me).let { it.wins to it.losses })
        assertTrue(repo.computeAnalytics(me).currentElo < 1200)
        assertTrue(repo.computeAiLadderProgress(me).beatenLevels.isEmpty())

        val restored = LocalStorageRepository(java.nio.file.Files.createTempDirectory("cw-forfeit-restore").toFile())
        restored.mergeCloudBackupJson(repo.exportCompactCloudBackupJson(me), me)
        assertEquals(setOf(1), restored.loadHistory().single().winningSeats)

        finish("bot-forfeits", loser = 1)
        assertEquals(1 to 1, repo.computeStats(me).let { it.wins to it.losses })
        assertEquals(1 to 1, repo.computeAnalytics(me).let { it.wins to it.losses })
        assertEquals(setOf(9), repo.computeAiLadderProgress(me).beatenLevels)
    }

    @Test
    fun matchesAgainstPeopleOnlyChangeEloWhenCheatProof() {
        val repo = tempRepo()
        val me = repo.loadOrCreateProfile("Me").publicKeyHex
        fun win(id: String, opponents: List<String>, cheatProof: Boolean = false): Int {
            val seats = (listOf(me) + opponents).mapIndexed { i, pid -> PlayerSeat(i, pid, "P$i", PlayerKind.HUMAN) }
            val state = MatchEngine.createInitialState(
                id, Ruleset.classic(), seats,
                seats.associate { it.seatIndex to listOf(Tile(it.seatIndex, "A", 1)) },
                seats.associate { it.seatIndex to 1 }, 10
            ).copy(status = MatchStatus.FINISHED, scores = seats.associate { it.seatIndex to 200 - 50 * it.seatIndex })
            repo.recordCompletedMatch(state, cheatProof = cheatProof)
            return repo.computeAnalytics(me).currentElo
        }

        val friend = "ab".repeat(32)
        for (opponent in listOf(friend, "web-1", "local-human-1", "remote-human-1")) {
            assertEquals(opponent, 1200, win("against-$opponent", listOf(opponent)))
        }
        assertEquals("A computer player doesn't make it fair", 1200, win("mixed", listOf("ai-tier-9", friend)))
        val afterLive = win("live", listOf(friend), cheatProof = true)
        assertTrue(afterLive > 1200)
        val restored = tempRepo()
        val _ = restored.mergeCloudBackupJson(repo.exportCompactCloudBackupJson(me), me).getOrThrow()
        assertEquals(afterLive, restored.computeAnalytics(me).currentElo)

        var elo = afterLive
        for (computer in listOf("ai-tier-9", "daily-ai-2026-12-24", "gb-ai-1", "ffa-bot-1", "item-bot-1")) {
            val next = win("against-$computer", listOf(computer))
            assertTrue(computer, next > elo)
            elo = next
        }
        assertEquals("Unrated wins are still wins", 11, repo.computeStats(me).wins)
    }

    @Test
    fun restoringOnANewPhoneKeepsStatsDuplicateRecordsAndUnratedMatches() {
        val oldPhone = tempRepo()
        val oldId = oldPhone.loadOrCreateProfile("Me").publicKeyHex
        fun finish(id: String, frozen: Boolean) {
            val seats = listOf(
                PlayerSeat(0, oldId, "Me", PlayerKind.HUMAN),
                PlayerSeat(1, "ai-tier-4", "Bot", PlayerKind.AI, aiTier = 4)
            )
            val state = MatchEngine.createInitialState(
                id, Ruleset.classic(), seats,
                mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))), mapOf(0 to 1, 1 to 1), 10
            ).copy(scores = mapOf(0 to 200, 1 to 100), eloFrozen = frozen)
            oldPhone.recordCompletedMatch(MatchEngine.applyResign(state, 1))
        }
        finish("rated", frozen = false)
        finish("unrated", frozen = true)
        val before = oldPhone.computeAnalytics(oldId)
        val duplicateStats = JSONObject("""{"matchesCompleted":3,"bestEfficiencyPercent":88,"bestHumanScore":210,"totalRoundsPlayed":30}""")
        val backup = JSONObject(oldPhone.exportCompactCloudBackupJson(oldId)).put("duplicateStats", duplicateStats)

        // Backups made before the owner was stored must restore too.
        for (json in listOf(backup.toString(), JSONObject(backup.toString()).apply { remove("playerId") }.toString())) {
            val newPhone = tempRepo()
            val newId = newPhone.loadOrCreateProfile("Me").publicKeyHex
            assertTrue(newId != oldId)
            val _ = newPhone.mergeCloudBackupJson(json, newId).getOrThrow()
            assertEquals(2, newPhone.computeStats(newId).wins)
            assertEquals(before.currentElo, newPhone.computeAnalytics(newId).currentElo)
            assertEquals(setOf(4), newPhone.computeAiLadderProgress(newId).beatenLevels)
            assertTrue(newPhone.loadHistory().single { it.matchId == "unrated" }.eloFrozen)
            assertEquals(88, newPhone.loadDuplicateStats().bestEfficiencyPercent)
            assertEquals(3, newPhone.loadDuplicateStats().matchesCompleted)
        }
    }

    private fun LocalStorageRepository.finishMatch(id: String, myId: String): MatchHistoryEntry {
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, myId, "Ana", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-tier-5", "Computer", PlayerKind.AI, aiTier = 5)
        )
        val bag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles().shuffled(Random(7L))
        val deal = DeterministicBagReplay.createMatchFromOrderedBag(id, ruleset, seats, bag)
        recordCompletedMatch(
            deal.state.copy(status = MatchStatus.FINISHED, scores = mapOf(0 to 240, 1 to 195)),
            initialBagTiles = bag
        )
        return loadHistory().first { it.matchId == id }
    }

    @Test
    fun aBackupThatIsTooBigLeavesOutTheOldestReplaysFirst() {
        val repo = tempRepo()
        val me = repo.loadOrCreateProfile("Ana").publicKeyHex
        for (id in listOf("oldest", "middle", "newest")) repo.finishMatch(id, me)
        repo.toggleFavoriteMatch("oldest")
        val fullSize = repo.exportBackupJson().toByteArray().size
        assertEquals(0, repo.exportBackupWithin(fullSize).matchesWithoutReplay)

        val backup = repo.exportBackupWithin(fullSize - 200)
        assertEquals(1, backup.matchesWithoutReplay)
        assertTrue(backup.json.toByteArray().size <= fullSize - 200)

        val newPhone = tempRepo()
        assertTrue(newPhone.importBackupJson(backup.json).isSuccess)
        val restored = newPhone.loadHistory().associateBy { it.matchId }
        assertEquals(setOf("oldest", "middle", "newest"), restored.keys)
        assertFalse("A favourite keeps its replay longest", restored.getValue("middle").canReplaySameTiles)
        assertTrue(restored.getValue("oldest").canReplaySameTiles)
        assertTrue(restored.getValue("newest").canReplaySameTiles)
        assertEquals(3, newPhone.computeStats(me).wins)

        assertTrue(repo.importBackupJson(backup.json).isSuccess)
        assertTrue("This phone still had the replay", repo.loadHistory().all { it.canReplaySameTiles })
    }

    @Test
    fun oneMatchCanBeDeletedFromHistory() {
        val repo = tempRepo()
        val me = repo.loadOrCreateProfile("Ana").publicKeyHex
        repo.finishMatch("a", me)
        repo.finishMatch("b", me)
        assertEquals(listOf("b"), repo.deleteHistoryMatch("a").map { it.matchId })
        assertEquals(listOf("b"), repo.loadHistory().map { it.matchId })
        assertEquals(1, repo.computeStats(me).matchesPlayed)
    }

    @Test
    fun aCoOpWinCountsForBothPartners() {
        val repo = tempRepo()
        val me = repo.loadOrCreateProfile("Ana").publicKeyHex
        val behindMyPartner = repo.finishMatch("coop", me).copy(finalScores = mapOf(0 to 100, 1 to 260))
        repo.saveMatchHistoryEntry(behindMyPartner.copy(teamWon = true))
        assertEquals(1, repo.computeStats(me).wins)
        repo.saveMatchHistoryEntry(behindMyPartner.copy(finalScores = mapOf(0 to 260, 1 to 80), teamWon = false))
        assertEquals("The team lost, even if I scored more", 1, repo.computeStats(me).losses)
        repo.saveMatchHistoryEntry(behindMyPartner.copy(endReason = "Team reached 350 points!"))
        assertEquals("Wins saved by older versions", 1, repo.computeStats(me).wins)
    }
}
