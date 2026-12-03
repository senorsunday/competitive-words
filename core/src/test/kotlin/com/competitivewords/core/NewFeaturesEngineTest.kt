package com.competitivewords.core

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.util.RulesetCodec
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class NewFeaturesEngineTest {

    private fun richLexicon(): CompositeLexicon {
        val words = """
            CAT
            CATS
            SCAT
            CHAT
            COAT
            CATE
            ATE
            EAT
            TEA
            RATE
            RATES
            CRATE
            STARE
            TEAR
            TEARS
            STAR
            RATS
            TAR
            ART
            RAT
            RADAR
            LEVEL
            NOON
            DEED
            CAR
            CARS
            CART
            CARTS
            SCAR
            CARE
            CARES
            RACE
            RACES
            ACE
            ACES
            ARE
            ERA
            EAR
            EARS
            SEA
            SEAT
            EAST
            SAT
            SET
            AT
            TO
            ON
            NO
            IN
            IT
            IS
            AS
            OR
            OF
            THE
            AND
            FOR
            ONE
            TWO
            TEN
            NET
            TON
            NOT
            TOP
            POT
            OPT
            STOP
            POTS
            SPOT
            TOPS
            POST
        """.trimIndent()
        return CompositeLexicon(
            listOf(LexiconLoader.loadFromText("en", "en", "TestEn", words)),
            splitDigraphs = true
        )
    }

    @Test
    fun stealTheBlankAllowsReclaimingBoardBlankAndPlayingItSameTurn() {
        val lex = richLexicon()
        val ruleset = Ruleset.classic().copy(allowStealBlank = true)
        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        // Alice plays C + [blank as A] + T across center (7,7)-(9,7)
        val blankTile = Tile(id = 99, symbol = "", points = 0, isBlank = true)
        val aliceRack = listOf(Tile(1, "C", 3), blankTile, Tile(3, "T", 1))
        val bobRack = listOf(Tile(10, "A", 1), Tile(11, "E", 1), Tile(12, "S", 1))
        val initial = MatchEngine.createInitialState(
            matchId = "steal-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to aliceRack, 1 to bobRack),
            initialRackCounts = mapOf(0 to 3, 1 to 3),
            remainingBagCount = 50
        )

        val afterAlice = MatchEngine.applyPlayWords(
            state = initial,
            seatIndex = 0,
            action = TurnAction.PlayWords(
                placements = listOf(
                    TilePlacementInput(Coord(7, 7), 1),
                    TilePlacementInput(Coord(8, 7), 99, assignedBlankSymbol = "A"),
                    TilePlacementInput(Coord(9, 7), 3)
                )
            ),
            lexicon = lex,
            drawnReplacementTiles = emptyList()
        )
        assertTrue(afterAlice.board.tileAt(Coord(8, 7))!!.tile.isBlank)

        // Bob has matching 'A' (id=10), so findStealableBlanks finds Coord(8,7)
        val stealable = MatchEngine.findStealableBlanks(afterAlice.board, afterAlice.racks[1]!!)
        assertEquals(1, stealable.size)
        assertEquals(Coord(8, 7), stealable.first().boardCoord)
        assertEquals(10, stealable.first().rackTileId)

        // Bob steals the blank with 'A' and plays the reclaimed blank as 'S' at (10,7) to form CATS
        val stealAction = TurnAction.PlayWords(
            placements = listOf(
                TilePlacementInput(Coord(10, 7), 99, assignedBlankSymbol = "S")
            ),
            blankExchanges = stealable
        )
        val preview = MatchEngine.previewPlay(afterAlice, 1, stealAction, lex)
        assertTrue("Steal-the-blank move should be valid, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
        val valid = preview as MatchEngine.MovePreviewResult.Valid
        assertEquals(listOf("CATS"), valid.formedWords.map { it.word })

        val afterBob = MatchEngine.applyPlayWords(afterAlice, 1, stealAction, lex, emptyList())
        // Coord(8,7) now holds Bob's real non-blank 'A' tile; Coord(10,7) holds the blank as 'S'
        val swappedCell = afterBob.board.tileAt(Coord(8, 7))!!
        assertFalse(swappedCell.tile.isBlank)
        assertEquals("A", swappedCell.tile.symbol)
        assertEquals(10, swappedCell.tile.id)
        val newBlankCell = afterBob.board.tileAt(Coord(10, 7))!!
        assertTrue(newBlankCell.tile.isBlank)
        assertEquals("S", newBlankCell.tile.assignedBlankSymbol)

        // When allowStealBlank is disabled, the same exchange is rejected with STEAL_BLANK_INVALID
        val disabledState = afterAlice.copy(ruleset = ruleset.copy(allowStealBlank = false))
        val rejected = MatchEngine.previewPlay(disabledState, 1, stealAction, lex)
        assertTrue(rejected is MatchEngine.MovePreviewResult.Invalid)
        assertEquals(MatchEngine.InvalidMoveCode.STEAL_BLANK_INVALID, (rejected as MatchEngine.MovePreviewResult.Invalid).code)

        // RulesetCodec preserves allowStealBlank across share-code round-trip
        val encoded = RulesetCodec.encode(ruleset)
        val decoded = RulesetCodec.decode(encoded)
        assertTrue(decoded.allowStealBlank)

        // AI also considers stealing the blank when allowed
        val aiSeats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "ai1", "AI", PlayerKind.AI, aiTier = 9)
        )
        val aiState = afterAlice.copy(seats = aiSeats)
        val aiDecision = AiPlayerEngine.decide(
            state = aiState,
            seatIndex = 1,
            lexicon = lex,
            tier = 9,
            activeSymbols = listOf("A", "C", "E", "R", "S", "T"),
            budgetMs = 300L,
            rng = Random(123)
        )
        assertTrue("AI should produce a valid move", aiDecision.action is TurnAction.PlayWords)
    }

    @Test
    fun themedDailyChallengeRotatesByDayOfWeekAndDailyPuzzleIsDeterministic() {
        // 2026-12-02 is Wednesday, 2026-12-04 is Friday, 2026-12-06 is Sunday
        val wed = DailyChallengeGenerator.buildDailySpec("2026-12-02", "en")
        assertEquals(DailyChallengeGenerator.DailyTheme.BLITZ_9X9, wed.theme)
        assertEquals(9, wed.ruleset.boardWidth)
        assertEquals(9, wed.ruleset.boardHeight)

        val fri = DailyChallengeGenerator.buildDailySpec("2026-12-04", "en")
        assertEquals(DailyChallengeGenerator.DailyTheme.MIRROR_PALINDROMES, fri.theme)
        assertTrue(fri.ruleset.allowReverseHorizontal)
        assertTrue(fri.ruleset.doubleBidirectionalWords)
        assertTrue(fri.ruleset.triplePalindromeWords)

        val sun = DailyChallengeGenerator.buildDailySpec("2026-12-06", "en")
        assertEquals(DailyChallengeGenerator.DailyTheme.TORUS_WRAP, sun.theme)
        assertTrue(sun.ruleset.topology.wrapHorizontal)
        assertTrue(sun.ruleset.topology.wrapVertical)

        // Daily One-Move Tactical Puzzle determinism + evaluation + share card
        val lex = richLexicon()
        val p1 = DailyPuzzleEngine.generateDailyPuzzle("2026-12-03", "en", lex)
        val p2 = DailyPuzzleEngine.generateDailyPuzzle("2026-12-03", "en", lex)
        assertEquals(p1.board.placedTiles.keys, p2.board.placedTiles.keys)
        assertEquals(p1.rack.map { it.id }, p2.rack.map { it.id })
        assertEquals(p1.optimalScore, p2.optimalScore)
        assertEquals(11, p1.ruleset.boardWidth)
        assertEquals(11, p1.ruleset.boardHeight)

        if (p1.optimalPlacements.isNotEmpty()) {
            val attempt = DailyPuzzleEngine.evaluateAttempt(p1, p1.optimalPlacements, lex)
            assertTrue("Optimal placements must validate cleanly", attempt.isValid)
            assertEquals(p1.optimalScore, attempt.score)
            assertEquals(3, attempt.starsEarned)
            assertEquals(100, attempt.percentOfOptimal)
            val card = DailyPuzzleEngine.formatShareCard(p1, attempt.score, attempt.starsEarned)
            assertTrue(card.contains("★★★"))
            assertTrue(card.contains("2026-12-03"))
        }
    }

    @Test
    fun wordLookupComputesFrontAndBackHooksAccurately() {
        val lex = richLexicon()
        val res = RackPracticeEngine.lookupWord(lex, "cat", LanguageRegistry.ENGLISH)
        assertTrue(res.isExactMatch)
        assertTrue("Expected S front hook for SCAT, got ${res.frontHooks}", "S" in res.frontHooks)
        assertTrue("Expected S back hook for CATS, got ${res.backHooks}", "S" in res.backHooks)
        assertTrue("Expected E back hook for CATE, got ${res.backHooks}", "E" in res.backHooks)

        val starRes = RackPracticeEngine.lookupWord(lex, "car", LanguageRegistry.ENGLISH)
        assertTrue("S" in starRes.frontHooks) // SCAR
        assertTrue("S" in starRes.backHooks) // CARS
        assertTrue("T" in starRes.backHooks) // CART
        assertTrue("E" in starRes.backHooks) // CARE
    }

    @Test
    fun tileBagTrackerProvidesVcbSplitAndEndgameOpponentDeductionAndDraftBreakdown() {
        val lex = richLexicon()
        val ruleset = Ruleset.classic()
        val seats = listOf(
            PlayerSeat(0, "p0", "You", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Opponent", PlayerKind.AI, aiTier = 6)
        )
        val myRack = listOf(Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "T", 1))
        val oppRack = listOf(Tile(4, "E", 1), Tile(5, "Z", 10))
        val state = MatchEngine.createInitialState(
            matchId = "endgame-1",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to myRack, 1 to oppRack),
            initialRackCounts = mapOf(0 to 3, 1 to 2),
            remainingBagCount = 0
        )

        val summary = TileBagTracker.computeUnseenTiles(state, viewerSeatIndex = 0)
        assertTrue("When bag is 0 and opponent has tiles, isOpponentRackExact must be true", summary.isOpponentRackExact)
        assertEquals(summary.totalUnseen, summary.vowelCount + summary.consonantCount + summary.blankCount)
        assertTrue(summary.vowelCount > 0)
        assertTrue(summary.consonantCount > 0)
        assertTrue(summary.blankCount > 0)

        // Draft breakdown produces itemized formula before playing
        val draftPlacements = mapOf(
            Coord(7, 7) to myRack[0],
            Coord(8, 7) to myRack[1],
            Coord(9, 7) to myRack[2]
        )
        val action = TurnAction.PlayWords(
            placements = draftPlacements.map { (c, t) -> TilePlacementInput(c, t.id) }
        )
        val preview = MatchEngine.previewPlay(state, 0, action, lex) as MatchEngine.MovePreviewResult.Valid
        val breakdowns = TileInspector.buildDraftBreakdowns(state, draftPlacements, preview)
        assertEquals(1, breakdowns.size)
        assertEquals("CAT", breakdowns.first().rawWord)
        assertEquals(preview.totalScore, breakdowns.first().totalWordScore)
        assertTrue(breakdowns.first().formulaText().contains("C(3)"))
    }

    @Test
    fun analyticsTracksWordcraftRatedBreakdownHintFreeStreakAndUnlocksPureTactician() {
        val opp = listOf(PlayerAnalyticsEngine.OpponentSummary("ai-tier-7", "AI L7", aiTier = 7))
        val records = buildList {
            // 5 consecutive rated, hint-free wins
            for (i in 1..5) {
                add(
                    PlayerAnalyticsEngine.CompletedMatchRecord(
                        matchId = "win-$i",
                        completedEpochMs = i * 1_000L,
                        topologyLabel = "Flat",
                        boardSizeLabel = "15×15",
                        myScore = 320,
                        topOpponentScore = 250,
                        opponents = opp,
                        highestWord = "RADAR",
                        highestWordScore = 45,
                        isReplay = false,
                        usedHints = false,
                        wordsPlayed = 10,
                        turnsPlayed = 10,
                        bingosCount = 1,
                        reverseWordsCount = 2,
                        bidirectionalDoubleCount = 1,
                        palindromeTripleCount = 1
                    )
                )
            }
            // 1 hint-assisted win (resets current hint-free streak, counted as unrated hint)
            add(
                PlayerAnalyticsEngine.CompletedMatchRecord(
                    matchId = "hint-win",
                    completedEpochMs = 6_000L,
                    topologyLabel = "Flat",
                    boardSizeLabel = "15×15",
                    myScore = 400,
                    topOpponentScore = 200,
                    opponents = opp,
                    highestWord = "STAR",
                    highestWordScore = 30,
                    isReplay = false,
                    usedHints = true,
                    wordsPlayed = 8,
                    turnsPlayed = 8
                )
            )
            // 1 replay match
            add(
                PlayerAnalyticsEngine.CompletedMatchRecord(
                    matchId = "replay-1",
                    completedEpochMs = 7_000L,
                    topologyLabel = "Flat",
                    boardSizeLabel = "15×15",
                    myScore = 310,
                    topOpponentScore = 290,
                    opponents = opp,
                    highestWord = "CAT",
                    highestWordScore = 12,
                    isReplay = true,
                    usedHints = false,
                    wordsPlayed = 6,
                    turnsPlayed = 6
                )
            )
        }

        val report = PlayerAnalyticsEngine.compute(records)
        assertEquals(5, report.ratedMatches)
        assertEquals(1, report.unratedHintMatches)
        assertEquals(1, report.unratedReplayMatches)
        assertEquals(5, report.bestHintFreeWinStreak)
        assertEquals(0, report.currentHintFreeWinStreak)
        assertEquals(64, report.totalWordsPlayed)
        assertEquals(5, report.totalBingos)
        assertEquals(10, report.totalReverseWords)
        assertEquals(5, report.totalBidirectionalDoubles)
        assertEquals(5, report.totalPalindromeTriples)
        assertTrue(report.averagePointsPerTurn > 0)

        // Pure Tactician (HINT_FREE_STREAK_5) unlocks at bestHintFreeWinStreak >= 5
        val eval = AchievementEngine.evaluate(
            AchievementStatsSnapshot(bestHintFreeWinStreak = report.bestHintFreeWinStreak),
            nowEpochMs = 99_999L
        )
        assertTrue(eval.newlyUnlocked.any { it.id == AchievementId.HINT_FREE_STREAK_5 })
    }
}
