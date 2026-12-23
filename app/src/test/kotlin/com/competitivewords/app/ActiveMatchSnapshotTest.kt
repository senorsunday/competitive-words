package com.competitivewords.app

import com.competitivewords.app.data.ActiveMatchSnapshot
import com.competitivewords.app.data.LocalStorageRepository
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Verifies full JSON round-trip persistence for in-progress local matches (Issue #3),
 * including board tiles, bonus layout, racks, remaining tile bag, turn history, clocks,
 * active word overrides, and Honor Rules (freePlayHonorRules).
 */
class ActiveMatchSnapshotTest {

    @Test
    fun encodeAndDecodeActiveMatchSnapshotPreservesFullMatchState() {
        val single = LexiconLoader.loadFromText("en", "en", "English", "CAT\nCATS\nAT")
        val lex = CompositeLexicon(listOf(single), splitDigraphs = true)
        val ruleset = Ruleset.classic().copy(
            id = "custom-clock-honor",
            name = "Timed Free-Play",
            freePlayHonorRules = true,
            matchClock = MatchClockConfig(
                mode = MatchClockMode.CHESS_CLOCK,
                chessTotalSeconds = 600,
                overtimePolicy = ChessOvertimePolicy.POINT_PENALTY_PER_MINUTE
            )
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-8", "Tactician", PlayerKind.AI, aiTier = 8, aiRunnerPeerId = "p0", aiStyle = AiStyle.WORDSMITH)
        )
        val rack0 = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1), Tile(4, "", 0, isBlank = true))
        val rack1 = listOf(Tile(5, "S", 1), Tile(6, "E", 1))
        val bag = listOf(Tile(7, "Q", 10), Tile(8, "Z", 10), Tile(9, "R", 1))

        var state = MatchEngine.createInitialState(
            matchId = "snap-match-42",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = bag.size
        )
        val play = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(8, 7), 2),
                TilePlacementInput(Coord(9, 7), 3)
            )
        )
        state = MatchEngine.applyPlayWords(state, 0, play, lex, drawnReplacementTiles = listOf(bag[0]))
        state = MatchEngine.tickClock(state, 12_000L)
        state = MatchEngine.applyPass(state, 1)

        val remainingBag = bag.drop(1)
        val original = ActiveMatchSnapshot(state = state, remainingBagTiles = remainingBag, savedEpochMs = 1_700_000_000_000L)
        val json = LocalStorageRepository.encodeActiveMatchSnapshot(original)
        val decoded = LocalStorageRepository.decodeActiveMatchSnapshot(json)

        assertNotNull("Decoded ActiveMatchSnapshot must not be null", decoded)
        val restored = decoded!!.state
        assertEquals(state.matchId, restored.matchId)
        assertEquals(state.ruleset.freePlayHonorRules, restored.ruleset.freePlayHonorRules)
        assertEquals(state.ruleset.matchClock, restored.ruleset.matchClock)
        assertEquals(state.scores, restored.scores)
        assertEquals(state.activeSeatIndex, restored.activeSeatIndex)
        assertEquals(state.turnNumber, restored.turnNumber)
        assertEquals(state.remainingClockMillis, restored.remainingClockMillis)
        assertEquals(state.board.placedTiles.size, restored.board.placedTiles.size)
        assertEquals("C", restored.board.tileAt(Coord(7, 7))?.tile?.symbol)
        assertEquals(state.racks[0]?.map { it.id }, restored.racks[0]?.map { it.id })
        assertEquals(state.racks[1]?.map { it.id }, restored.racks[1]?.map { it.id })
        assertEquals(remainingBag.map { it.id }, decoded.remainingBagTiles.map { it.id })
        assertEquals(2, restored.turnHistory.size)
        assertTrue(restored.turnHistory[0].action is TurnAction.PlayWords)
        assertTrue(restored.turnHistory[1].action is TurnAction.Pass)
        assertEquals(AiStyle.WORDSMITH, restored.seats[1].aiStyle)
    }

    @Test
    fun multiSlotPersistencePrioritizesHumanGamesMigratesLegacyAndTracksCapacityWithoutSilentEviction() {
        val dir = java.nio.file.Files.createTempDirectory("cw-multislot-test").toFile()
        val repo = LocalStorageRepository(dir)
        val localId = "local-player"
        val ruleset = Ruleset.classic()

        fun buildSnap(id: String, humanOpponent: Boolean, myTurn: Boolean, savedAt: Long): ActiveMatchSnapshot {
            val seats = if (humanOpponent) {
                listOf(
                    PlayerSeat(0, localId, "You", PlayerKind.HUMAN),
                    PlayerSeat(1, "friend-1", "Friend", PlayerKind.HUMAN)
                )
            } else {
                listOf(
                    PlayerSeat(0, localId, "You", PlayerKind.HUMAN),
                    PlayerSeat(1, "ai-tier-5", "Bot", PlayerKind.AI, aiTier = 5)
                )
            }
            val state = MatchEngine.createInitialState(
                matchId = id,
                ruleset = ruleset,
                seats = seats,
                initialRacks = mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))),
                initialRackCounts = mapOf(0 to 1, 1 to 1),
                remainingBagCount = 10
            ).copy(activeSeatIndex = if (myTurn) 0 else 1)
            return ActiveMatchSnapshot(
                state = state,
                remainingBagTiles = listOf(Tile(3, "C", 3)),
                savedEpochMs = savedAt,
                isReplay = false,
                connectionModeName = if (humanOpponent) "INTERNET_WEBRTC" else "PASS_AND_PLAY"
            )
        }

        val botOlder = buildSnap("bot-older", humanOpponent = false, myTurn = true, savedAt = 1_000L)
        val botNewer = buildSnap("bot-newer", humanOpponent = false, myTurn = true, savedAt = 5_000L)
        val humanWaiting = buildSnap("human-waiting", humanOpponent = true, myTurn = false, savedAt = 2_000L)
        val humanMyTurn = buildSnap("human-my-turn", humanOpponent = true, myTurn = true, savedAt = 1_500L)

        repo.saveInProgressMatch(botOlder)
        repo.saveInProgressMatch(botNewer)
        repo.saveInProgressMatch(humanWaiting)
        repo.saveInProgressMatch(humanMyTurn)

        val ordered = repo.loadInProgressMatches(localId)
        assertEquals(4, ordered.size)
        // Human games pinned ahead of bot games; your turn ahead of waiting; newer ahead of older
        assertEquals(listOf("human-my-turn", "human-waiting", "bot-newer", "bot-older"), ordered.map { it.state.matchId })
        assertFalse(repo.isAtSavedMatchCapacity())

        // Fill up to MAX_SAVED_IN_PROGRESS_MATCHES and verify capacity detection without silent eviction
        for (i in 1..(LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES - 4)) {
            repo.saveInProgressMatch(buildSnap("extra-$i", humanOpponent = false, myTurn = true, savedAt = 6_000L + i))
        }
        assertEquals(LocalStorageRepository.MAX_SAVED_IN_PROGRESS_MATCHES, repo.loadInProgressMatches(localId).size)
        assertTrue(repo.isAtSavedMatchCapacity())
        assertNotNull("Oldest saved match must not be silently evicted", repo.loadInProgressMatch("bot-older"))

        // Explicit deletion frees capacity
        repo.deleteInProgressMatch("bot-older")
        assertFalse(repo.isAtSavedMatchCapacity())
        assertNull(repo.loadInProgressMatch("bot-older"))
    }

    @Test
    fun usedHintsPersistsAcrossSnapshotAndHistoryAndFreezesElo() {
        val dir = java.nio.file.Files.createTempDirectory("cw-hints-elo-test").toFile()
        val repo = LocalStorageRepository(dir)
        val localId = "local-player"
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, localId, "You", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-tier-8", "Bot", PlayerKind.AI, aiTier = 8)
        )
        val state = MatchEngine.createInitialState(
            matchId = "hint-match-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))),
            initialRackCounts = mapOf(0 to 1, 1 to 1),
            remainingBagCount = 10
        ).copy(scores = mapOf(0 to 420, 1 to 280))

        // Save in-progress snapshot with usedHints = true and verify round-trip
        repo.saveActiveMatch(
            state = state,
            remainingBagTiles = listOf(Tile(3, "C", 3)),
            usedHints = true
        )
        val reloaded = repo.loadInProgressMatch("hint-match-1")
        assertNotNull(reloaded)
        assertTrue("usedHints must survive snapshot reload", reloaded!!.usedHints)

        // Record completed match with usedHints = true and verify Elo stays at initial 1200
        repo.recordCompletedMatch(
            state = state.copy(status = MatchStatus.FINISHED),
            usedHints = true
        )
        val history = repo.loadHistory()
        assertEquals(1, history.size)
        assertTrue(history.first().usedHints)

        val analytics = repo.computeAnalytics(localId)
        assertEquals(com.competitivewords.core.engine.PlayerAnalyticsEngine.INITIAL_ELO, analytics.currentElo)
        assertEquals(0, analytics.eloDeltaLastMatch)
    }

    @Test
    fun activeMatchSnapshotAndHistoryPreservePendingChallengeAndBlankExchanges() {
        val dir = java.nio.file.Files.createTempDirectory("cw-challenge-steal-test").toFile()
        val repo = LocalStorageRepository(dir)
        val single = LexiconLoader.loadFromText("en", "en", "English", "CAT\nCATS\nAT")
        val lex = CompositeLexicon(listOf(single), splitDigraphs = true)
        val ruleset = Ruleset.classic().copy(
            challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE,
            allowStealBlank = true
        )
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        val rack0 = listOf(
            Tile(1, "C", 3),
            Tile(2, "", 0, isBlank = true),
            Tile(3, "T", 1)
        )
        val rack1 = listOf(
            Tile(4, "A", 1),
            Tile(5, "Z", 10)
        )
        var state = MatchEngine.createInitialState(
            matchId = "challenge-steal-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = 20
        )
        // Turn 1: Alice plays C[blank=A]T across center
        state = MatchEngine.applyPlayWords(
            state,
            0,
            TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 2, assignedBlankSymbol = "A"),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            lex,
            drawnReplacementTiles = emptyList()
        )
        // Turn 2: Bob steals the blank at (8,7) with his real A (id=4) and bluffs CAT[blank=Z] (CATZ)
        val stealExchange = BlankExchange(boardCoord = Coord(8, 7), rackTileId = 4)
        val bluffPlay = TurnAction.PlayWords(
            placements = listOf(TilePlacementInput(Coord(10, 7), 2, assignedBlankSymbol = "Z")),
            blankExchanges = listOf(stealExchange)
        )
        state = MatchEngine.applyPlayWords(state, 1, bluffPlay, lex, drawnReplacementTiles = emptyList())
        assertNotNull("Bluff under DOUBLE_CHALLENGE must create pendingChallenge", state.pendingChallenge)
        assertNotNull(state.pendingChallenge?.boardBeforePlay)

        // Round-trip via ActiveMatchSnapshot
        val snap = ActiveMatchSnapshot(state = state, remainingBagTiles = emptyList(), savedEpochMs = 1_700_000_000_000L)
        val decoded = LocalStorageRepository.decodeActiveMatchSnapshot(
            LocalStorageRepository.encodeActiveMatchSnapshot(snap)
        )
        assertNotNull(decoded)
        val restored = decoded!!.state
        assertNotNull("pendingChallenge must survive autosave reload", restored.pendingChallenge)
        assertEquals(1, restored.pendingChallenge!!.moverSeatIndex)
        assertEquals(listOf("CATZ"), restored.pendingChallenge!!.formedWords)
        assertNotNull("boardBeforePlay must survive autosave reload", restored.pendingChallenge!!.boardBeforePlay)
        assertEquals(rack1.map { it.id }, restored.pendingChallenge!!.moverRackBeforePlay?.map { it.id })

        val lastAction = restored.turnHistory.last().action as TurnAction.PlayWords
        assertEquals(listOf(stealExchange), lastAction.blankExchanges)

        // Challenging on the reloaded snapshot must cleanly roll back both the bluff AND the blank steal
        val challengeOutcome = MatchEngine.applyChallenge(restored, challengerSeatIndex = 0, lexicon = lex)
        assertTrue(challengeOutcome.upheld)
        assertNull(challengeOutcome.newState.board.tileAt(Coord(10, 7)))
        assertEquals(2, challengeOutcome.newState.board.tileAt(Coord(8, 7))?.tile?.id)
        assertTrue(challengeOutcome.newState.board.tileAt(Coord(8, 7))?.tile?.isBlank == true)
        assertEquals(rack1.map { it.id }, challengeOutcome.newState.racks[1]?.map { it.id })

        // Verify MatchHistoryEntry also persists blankExchanges for finished-match replay
        repo.recordCompletedMatch(state = state.copy(status = MatchStatus.FINISHED))
        val history = repo.loadHistory()
        assertEquals(1, history.size)
        val historyLastPlay = history.first().playTurnRecords.last().action as TurnAction.PlayWords
        assertEquals(listOf(stealExchange), historyLastPlay.blankExchanges)
    }

    @Test
    fun legacyActiveMatchMigrationDoesNotOverwriteExistingSlotAndDeleteCleansOnlyMatchingLegacy() {
        val dir = java.nio.file.Files.createTempDirectory("cw-legacy-migration-test").toFile()
        val repo = LocalStorageRepository(dir)
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "You", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-5", "Bot", PlayerKind.AI, aiTier = 5)
        )
        fun makeSnap(id: String, score0: Int, savedAt: Long): ActiveMatchSnapshot {
            val st = MatchEngine.createInitialState(
                matchId = id,
                ruleset = ruleset,
                seats = seats,
                initialRacks = mapOf(0 to listOf(Tile(1, "A", 1)), 1 to listOf(Tile(2, "B", 3))),
                initialRackCounts = mapOf(0 to 1, 1 to 1),
                remainingBagCount = 10
            ).copy(scores = mapOf(0 to score0, 1 to 0))
            return ActiveMatchSnapshot(state = st, remainingBagTiles = emptyList(), savedEpochMs = savedAt)
        }

        // 1. Existing slot has newer state (score 120), while legacy active_match.json holds stale state (score 15) for the same matchId.
        val newerSlot = makeSnap("shared-match", score0 = 120, savedAt = 9_000L)
        val olderLegacy = makeSnap("shared-match", score0 = 15, savedAt = 1_000L)
        repo.saveInProgressMatch(newerSlot)

        val legacyFile = java.io.File(dir, "active_match.json")
        legacyFile.writeText(LocalStorageRepository.encodeActiveMatchSnapshot(olderLegacy).toString())
        assertTrue(legacyFile.exists())

        val loaded = repo.loadInProgressMatches("p0")
        assertEquals(1, loaded.size)
        assertEquals(
            "Legacy active_match.json must never overwrite an already-migrated slot file",
            120,
            loaded.first().state.scores[0]
        )
        assertFalse("Legacy file should be cleaned up after migration check", legacyFile.exists())

        // 2. deleteInProgressMatch must NOT delete legacy active_match.json if it belongs to a different matchId
        val otherLegacy = makeSnap("other-match", score0 = 77, savedAt = 5_000L)
        legacyFile.writeText(LocalStorageRepository.encodeActiveMatchSnapshot(otherLegacy).toString())
        assertTrue(repo.deleteInProgressMatch("shared-match"))
        assertTrue("Legacy file belonging to a different matchId must remain untouched", legacyFile.exists())

        // 3. deleteInProgressMatch MUST delete legacy active_match.json when its matchId matches
        assertTrue(repo.deleteInProgressMatch("other-match"))
        assertFalse("Legacy file matching deleted matchId must be removed", legacyFile.exists())
        assertTrue("Idempotent delete on an already-absent matchId succeeds", repo.deleteInProgressMatch("missing-id"))
    }
}
