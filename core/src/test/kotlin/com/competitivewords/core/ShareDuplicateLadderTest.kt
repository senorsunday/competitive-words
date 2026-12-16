package com.competitivewords.core

import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class ShareDuplicateLadderTest {

    @Test
    fun shareCardFormatterGeneratesCompactEmojiGridAndDailyHeader() {
        val ruleset = Ruleset.classic()
        val board = MatchEngine.createBoard(ruleset).withPlacements(
            listOf(
                PlacedTile(Coord(7, 7), Tile(1, "Q", 10), 1),
                PlacedTile(Coord(8, 7), Tile(2, "I", 1), 1)
            )
        )
        val card = MatchShareCardFormatter.format(
            MatchShareCardFormatter.ShareCardInput(
                rulesetName = ruleset.name,
                boardWidth = 15,
                boardHeight = 15,
                topologyLabel = "Flat",
                rankedScores = listOf("You" to 380, "Grandmaster" to 340),
                highestWordScore = 64,
                totalTurns = 22,
                board = board,
                dailyIsoDate = "2026-11-27"
            )
        )
        assertTrue(card.contains("2026-11-27"))
        assertFalse("Share card must not include streak flame", card.contains("🔥"))
        assertTrue(card.contains("🥇 You: 380 pts"))
        assertTrue(card.contains("64 pts"))
        assertTrue(card.contains("🟨"))
        assertTrue(card.contains("⬜"))
    }

    @Test
    fun rackSorterSortsAlphabeticallyHighPointsAndVowelsFirst() {
        val rack = listOf(
            Tile(1, "Z", 10),
            Tile(2, "A", 1),
            Tile(3, "", 0, isBlank = true),
            Tile(4, "C", 3),
            Tile(5, "E", 1)
        )
        val alpha = RackSorter.sort(rack, RackSortMode.ALPHABETICAL)
        assertEquals(listOf("A", "C", "E", "Z", ""), alpha.map { it.symbol })

        val highPts = RackSorter.sort(rack, RackSortMode.HIGH_POINTS)
        assertEquals(listOf("Z", "C", "A", "E", ""), highPts.map { it.symbol })

        val vowels = RackSorter.sort(rack, RackSortMode.VOWELS_FIRST)
        assertEquals(listOf("A", "E", "C", "Z", ""), vowels.map { it.symbol })
    }

    @Test
    fun rackSorterAutoSortRespectsDeterministicModesOnly() {
        assertFalse(RackSortMode.SHUFFLE.isDeterministic)
        assertTrue(RackSortMode.ALPHABETICAL.isDeterministic)
        assertTrue(RackSortMode.HIGH_POINTS.isDeterministic)
        assertTrue(RackSortMode.VOWELS_FIRST.isDeterministic)

        // Simulate existing sorted rack + newly drawn / returned tiles appended at the end
        val withNewTiles = listOf(
            Tile(1, "C", 3),
            Tile(2, "T", 1),
            Tile(3, "A", 1),
            Tile(4, "Z", 10),
            Tile(5, "E", 1)
        )
        assertEquals(withNewTiles, RackSorter.sortIfAuto(withNewTiles, RackSortMode.SHUFFLE))
        assertEquals(
            listOf("A", "C", "E", "T", "Z"),
            RackSorter.sortIfAuto(withNewTiles, RackSortMode.ALPHABETICAL).map { it.symbol }
        )
        assertEquals(
            listOf("Z", "C", "A", "E", "T"),
            RackSorter.sortIfAuto(withNewTiles, RackSortMode.HIGH_POINTS).map { it.symbol }
        )
        assertEquals(
            listOf("A", "E", "C", "T", "Z"),
            RackSorter.sortIfAuto(withNewTiles, RackSortMode.VOWELS_FIRST).map { it.symbol }
        )
    }

    @Test
    fun duplicateModeResolvesSharedRackRoundAndAdvancesBoard() {
        val words = "CAT\nCATS\nACT\nACTS\nCAST\nAT\nTA\nSAT\n"
        val single = LexiconLoader.loadFromStream("dup", "en", "Dup", words.byteInputStream())
        val lex = CompositeLexicon(listOf(single), splitDigraphs = true)
        val ruleset = Ruleset.classic()
        val rack = listOf(
            Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1), Tile(4, "S", 1),
            Tile(5, "E", 1), Tile(6, "R", 1), Tile(7, "N", 1)
        )
        val session = DuplicateMatchEngine.DuplicateSession(
            sessionId = "dup-1",
            ruleset = ruleset,
            aiTier = 6,
            board = MatchEngine.createBoard(ruleset),
            sharedRack = rack,
            remainingBag = listOf(Tile(8, "O", 1), Tile(9, "D", 2), Tile(10, "L", 1), Tile(11, "I", 1))
        )
        // Human plays "CAT" across center (7,7)-(9,7)
        val humanPlay = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(8, 7), 2),
                TilePlacementInput(Coord(9, 7), 3)
            )
        )
        // Frozen search clock: the AI's reply depends on the seed, not on the 900 ms deadline.
        val (nextSession, outcome) = CoreTestFixtures.withUnboundedAiSearch {
            DuplicateMatchEngine.resolveRound(session, humanPlay, lex, Random(1))
        }
        assertEquals(1, outcome.roundNumber)
        assertTrue(outcome.humanScore > 0)
        assertTrue(outcome.aiScore >= outcome.humanScore) // AI finds CATS/CAST (4 letters) >= CAT (3 letters)
        assertEquals(2, nextSession.roundNumber)
        assertTrue(nextSession.board.placedTiles.size >= 3)
        assertEquals(outcome.humanScore, nextSession.humanTotalScore)
        assertEquals(outcome.aiScore, nextSession.aiTotalScore)
        assertEquals(7, nextSession.sharedRack.size)
    }

    @Test
    fun ladderAndBestOfSeriesTrackCompletionIdempotently() {
        var ladder = AiLadderProgress()
        assertEquals(1, ladder.nextTargetLevel)
        ladder = ladder.withLevelBeaten(1).withLevelBeaten(2).withLevelBeaten(5)
        assertEquals(3, ladder.clearedCount)
        assertEquals(3, ladder.nextTargetLevel)
        assertFalse(ladder.isAllCleared)

        var series = BestOfSeriesState(opponentLabel = "AI L5", aiTier = 5, targetWins = 2)
        assertEquals(3, series.bestOfTotal)
        series = series.recordOutcome("m1", humanWon = true, isDraw = false)
        series = series.recordOutcome("m1", humanWon = true, isDraw = false) // idempotent!
        assertEquals(1, series.humanWins)
        assertFalse(series.isComplete)
        series = series.recordOutcome("m2", humanWon = false, isDraw = false)
        series = series.recordOutcome("m3", humanWon = true, isDraw = false)
        assertTrue(series.isComplete)
        assertTrue(series.humanWonSeries)
        assertEquals(2, series.humanWins)
        assertEquals(1, series.opponentWins)
    }

    @Test
    fun shareCardIncludesFourWayRuleTagsAndBestSpecialWord() {
        val ruleset = RulesetPresets.allPresets().first { it.id == RulesetPresets.PresetId.MIRROR_PALINDROMES }.ruleset
        val seats = listOf(
            PlayerSeat(0, "p0", "You", PlayerKind.HUMAN),
            PlayerSeat(1, "ai-5", "AI", PlayerKind.AI, aiTier = 5)
        )
        val state = MatchEngine.createInitialState(
            matchId = "mirror-share-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to emptyList(), 1 to emptyList()),
            initialRackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0
        ).copy(
            scores = mapOf(0 to 412, 1 to 350),
            turnHistory = listOf(
                TurnRecord(
                    turnNumber = 1,
                    seatIndex = 0,
                    playerId = "p0",
                    action = TurnAction.PlayWords(emptyList()),
                    formedWords = listOf(
                        FormedWord(
                            word = "RADAR",
                            axis = Axis.HORIZONTAL,
                            coords = listOf(Coord(7, 7)),
                            score = 36,
                            bidirectionalBonus = BidirectionalWordBonus.PALINDROME_TRIPLE
                        )
                    ),
                    scoreDelta = 36,
                    timestampEpochMs = 1_000L
                )
            )
        )

        val input = MatchShareCardFormatter.fromMatchState(state)
        assertEquals(listOf("→↓←↑", "↔×2", "×3"), input.ruleTags)
        assertEquals("RADAR ×3 (36 pts)", input.bestSpecialWordLabel)

        val formatted = MatchShareCardFormatter.format(input)
        assertTrue(formatted.contains("→↓←↑ ↔×2 ×3"))
        assertTrue(formatted.contains("RADAR ×3 (36 pts)"))
    }
}
