package com.competitivewords.core

import com.competitivewords.core.ai.BoardDefense
import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.util.AnimatedGifEncoder
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * Additional `:core` edge-case coverage for GIF LZW encoding, AI board defense (torus/shifty/blanks),
 * Duplicate Mode branching & double-pass endings, Ladder/Series invariants, TileBagTracker privacy,
 * and Shifty-aware TileInspector breakdowns.
 */
class CoreAdvancedEdgeCasesTest {

    // -------------------------------------------------------------------------
    // 1. AnimatedGifEncoder edge cases (play-once, 1x1, LZW clear-code reset)
    // -------------------------------------------------------------------------

    @Test
    fun animatedGifEncoder_playOnceOmitsNetscapeBlockAndLzwResetsCleanly() {
        val netscapeTag = "NETSCAPE2.0".toByteArray(Charsets.US_ASCII)
        fun containsSubarray(haystack: ByteArray, needle: ByteArray): Boolean {
            outer@ for (i in 0..(haystack.size - needle.size)) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return true
            }
            return false
        }

        val frameA = AnimatedGifEncoder.GifFrame(IntArray(4) { 0xFF143C34.toInt() }, delayCentiseconds = -10)
        val frameB = AnimatedGifEncoder.GifFrame(IntArray(4) { 0xFFF59E0B.toInt() }, delayCentiseconds = 999_999)

        // Play-once (loopCount = -1) omits NETSCAPE2.0 even with multiple frames
        val playOnce = AnimatedGifEncoder.encode(2, 2, listOf(frameA, frameB), loopCount = -1)
        assertEquals("GIF89a", String(playOnce.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), playOnce.last())
        assertFalse("Play-once GIF must omit NETSCAPE2.0 extension", containsSubarray(playOnce, netscapeTag))

        // Looping (loopCount = 0) includes NETSCAPE2.0
        val looping = AnimatedGifEncoder.encode(2, 2, listOf(frameA, frameB), loopCount = 0)
        assertTrue("Looping GIF must include NETSCAPE2.0 extension", containsSubarray(looping, netscapeTag))

        // Minimal 1x1 frame works cleanly
        val tiny = AnimatedGifEncoder.encode(1, 1, listOf(AnimatedGifEncoder.GifFrame(intArrayOf(0xFFFFFFFF.toInt()))))
        assertEquals("GIF89a", String(tiny.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), tiny.last())

        // High-entropy 100x100 frame forces LZW table overflow (>4096 codes) and clear-code reset
        val rng = Random(2026L)
        val noisy = IntArray(100 * 100) { (0xFF shl 24) or rng.nextInt(0xFFFFFF) }
        val encodedNoisy = AnimatedGifEncoder.encode(100, 100, listOf(AnimatedGifEncoder.GifFrame(noisy, 50)))
        assertEquals("GIF89a", String(encodedNoisy.copyOfRange(0, 6), Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), encodedNoisy.last())
        // Decode independently: the stream must cross at least one table reset (leading clear + one more)
        // and every pixel must land on a nearby palette color.
        val decodedNoisy = GifTestDecoder.decode(encodedNoisy, 100, 100)
        assertEquals(1, decodedNoisy.frames.size)
        assertTrue(
            "Noisy frame must reach a second LZW clear code, saw ${decodedNoisy.clearCodesPerFrame}",
            decodedNoisy.clearCodesPerFrame.single() >= 2
        )
        val noisyOut = decodedNoisy.frames.single()
        assertEquals(100 * 100, noisyOut.size)
        var maxChannelError = 0
        for (i in noisy.indices) {
            for (shift in intArrayOf(16, 8, 0)) {
                val d = kotlin.math.abs(((noisy[i] ushr shift) and 0xFF) - ((noisyOut[i] ushr shift) and 0xFF))
                if (d > maxChannelError) maxChannelError = d
            }
        }
        assertTrue("Quantization error per channel too large: $maxChannelError", maxChannelError <= 64)

        // Dimension guards
        assertThrows(IllegalArgumentException::class.java) {
            AnimatedGifEncoder.encode(65536, 1, listOf(AnimatedGifEncoder.GifFrame(IntArray(65536))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AnimatedGifEncoder.encode(1, -1, listOf(AnimatedGifEncoder.GifFrame(IntArray(0))))
        }
    }

    // -------------------------------------------------------------------------
    // 2. BoardDefense edge cases (blanks, hooks, torus wrap, Shifty imminentShift)
    // -------------------------------------------------------------------------

    @Test
    fun boardDefense_handlesEmptyBlanksHooksTorusAndImminentShift() {
        val lex = CoreTestFixtures.lexicon("CAT", "CATS", "AT", "TA")

        // Empty placements return 0.0
        val emptyBoard = CoreTestFixtures.makeBoard(size = 9)
        assertEquals(0.0, BoardDefense.evaluate(emptyBoard, emptyList(), emptyList(), lex, listOf("S"), 1.0), 0.0001)

        // Blank tile assigned 'A' beside empty 3L does NOT incur vowel-next-to-TL penalty, while real 'A' DOES
        val tlBoard = CoreTestFixtures.makeBoard(
            size = 9,
            tiles = mapOf(Coord(4, 4) to PlacedTile(Coord(4, 4), Tile(1, "C", 3), 1)),
            bonusSquares = mapOf(Coord(5, 5) to BonusSquareType.TRIPLE_LETTER)
        )
        val realVowel = PlacedTile(Coord(5, 4), Tile(2, "A", 1, isBlank = false), 2)
        val blankVowel = PlacedTile(Coord(5, 4), Tile(3, "", 0, isBlank = true, assignedBlankSymbol = "A"), 2)
        val realDef = BoardDefense.evaluate(tlBoard, listOf(realVowel), emptyList(), lex, emptyList(), 0.0)
        val blankDef = BoardDefense.evaluate(tlBoard, listOf(blankVowel), emptyList(), lex, emptyList(), 0.0)
        assertTrue("Non-blank vowel beside empty 3L should score lower defense ($realDef) than blank ($blankDef)", realDef < blankDef)

        // Hook exposure onto empty TRIPLE_WORD penalizes CAT when CATS is valid
        val twHookBoard = CoreTestFixtures.makeBoard(
            size = 9,
            bonusSquares = mapOf(Coord(7, 4) to BonusSquareType.TRIPLE_WORD)
        )
        val catPlaced = listOf(
            PlacedTile(Coord(4, 4), Tile(10, "C", 3), 1),
            PlacedTile(Coord(5, 4), Tile(11, "A", 1), 1),
            PlacedTile(Coord(6, 4), Tile(12, "T", 1), 1)
        )
        val catWord = FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(4, 4), Coord(5, 4), Coord(6, 4)), score = 5)
        val withHookPenalty = BoardDefense.evaluate(twHookBoard, catPlaced, listOf(catWord), lex, listOf("S"), hookFactor = 1.0)
        val noHookPenalty = BoardDefense.evaluate(twHookBoard, catPlaced, listOf(catWord), lex, listOf("Z"), hookFactor = 1.0)
        assertTrue("Exposing valid -S hook onto 3W ($withHookPenalty) must score worse than non-hook ($noHookPenalty)", withHookPenalty < noHookPenalty)

        // Torus wrap board evaluates cleanly across edge (x=0 wraps adjacent to x=6) without infinite loop
        val torusBoard = CoreTestFixtures.makeBoard(
            size = 7,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            bonusSquares = mapOf(Coord(6, 3) to BonusSquareType.TRIPLE_WORD)
        )
        val edgeMove = listOf(PlacedTile(Coord(0, 3), Tile(20, "A", 1), 1))
        val torusDefense = BoardDefense.evaluate(torusBoard, edgeMove, emptyList(), lex, emptyList(), 0.0)
        assertTrue("Opening 3W across torus wrap boundary must incur negative defense", torusDefense < 0.0)

        // Imminent shift evaluates post-shift exposure cleanly
        val shift = ScheduledBoardShift(
            axis = Axis.HORIZONTAL,
            index = 4,
            direction = ShiftDirection.RIGHT,
            triggerAfterTurnNumber = 1
        )
        val shiftedDef = BoardDefense.evaluate(
            before = twHookBoard,
            placed = catPlaced,
            formedWords = listOf(catWord),
            lexicon = lex,
            hookSymbols = listOf("S"),
            hookFactor = 1.0,
            imminentShift = shift,
            shiftTurnNumber = 1
        )
        assertTrue("Shifted defense evaluation must remain finite", shiftedDef.isFinite())
    }

    // -------------------------------------------------------------------------
    // 3. DuplicateMatchEngine edge cases
    // -------------------------------------------------------------------------

    @Test
    fun duplicateMatchEngine_exhaustedBranchNoIdCollisionsDoublePassAndTies() {
        val tinyDist = TileDistribution(listOf(TileSpec("A", count = 3, points = 1)))
        val tinyRuleset = Ruleset.classic().copy(
            boardWidth = 5,
            boardHeight = 5,
            rackSize = 3,
            autoScaleTileBag = false,
            customTileDistribution = tinyDist
        )

        // Board already consumes all 3 'A' tiles -> startSessionFromBoard returns null
        val fullBoard = CoreTestFixtures.makeBoard(
            size = 5,
            tiles = mapOf(
                Coord(1, 2) to PlacedTile(Coord(1, 2), Tile(1, "A", 1), 1),
                Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(2, "A", 1), 1),
                Coord(3, 2) to PlacedTile(Coord(3, 2), Tile(3, "A", 1), 1)
            )
        )
        assertNull(DuplicateMatchEngine.startSessionFromBoard("dup-empty", tinyRuleset, fullBoard))

        // Board uses tile IDs 1..2 -> startSessionFromBoard must ensure zero tile ID collisions in rack/bag
        val partialBoard = CoreTestFixtures.makeBoard(
            size = 5,
            tiles = mapOf(
                Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(1, "A", 1), 1),
                Coord(3, 2) to PlacedTile(Coord(3, 2), Tile(2, "A", 1), 1)
            )
        )
        val largerDist = TileDistribution(listOf(TileSpec("A", count = 6, points = 1), TileSpec("T", count = 4, points = 1)))
        val branched = DuplicateMatchEngine.startSessionFromBoard(
            sessionId = "dup-branch",
            ruleset = tinyRuleset.copy(customTileDistribution = largerDist),
            initialBoard = partialBoard,
            rng = Random(7L)
        )
        assertNotNull(branched)
        val boardIds = partialBoard.placedTiles.values.map { it.tile.id }.toSet()
        val poolIds = (branched!!.sharedRack + branched.remainingBag).map { it.id }.toSet()
        assertTrue("Branched rack/bag IDs must never collide with existing board IDs", (boardIds intersect poolIds).isEmpty())
        assertTrue(branched.isSandboxBranch)

        // Efficiency percent boundaries
        assertEquals(100, branched.copy(humanTotalScore = 0, aiTotalScore = 0).efficiencyPercent)
        assertEquals(999, branched.copy(humanTotalScore = 500, aiTotalScore = 1).efficiencyPercent)

        // Double-pass with empty lexicon: 1st round refreshes rack, 2nd round finishes match
        val emptyLex = CoreTestFixtures.EMPTY_LEXICON
        val (afterPass1, out1) = DuplicateMatchEngine.resolveRound(branched, TurnAction.Pass, emptyLex, Random(11L))
        assertEquals("TIE", out1.masterWinner)
        assertEquals(1, afterPass1.consecutiveNoPlayRounds)
        assertFalse(afterPass1.isFinished)

        val (afterPass2, _) = DuplicateMatchEngine.resolveRound(afterPass1, TurnAction.Pass, emptyLex, Random(12L))
        assertTrue(afterPass2.isFinished)

        // Single pass with empty bag finishes immediately
        val emptyBagSession = branched.copy(remainingBag = emptyList())
        val (afterEmptyBagPass, _) = DuplicateMatchEngine.resolveRound(emptyBagSession, TurnAction.Pass, emptyLex, Random(13L))
        assertTrue(afterEmptyBagPass.isFinished)

        // Finished session guards
        assertTrue(
            DuplicateMatchEngine.previewHumanPlay(afterPass2, emptyList(), emptyLex)
                is MatchEngine.MovePreviewResult.Invalid
        )
        assertThrows(IllegalArgumentException::class.java) {
            DuplicateMatchEngine.resolveRound(afterPass2, TurnAction.Pass, emptyLex)
        }

        // Exact score tie commits human play to master board with masterWinner == "TIE"
        val tieLex = CoreTestFixtures.lexicon("AT")
        val tieSession = DuplicateMatchEngine.startSession("dup-tie", Ruleset.classic(), aiTier = 10, rng = Random(5L)).copy(
            sharedRack = CoreTestFixtures.tilesOf("AT", startId = 500)
        )
        val center = tieSession.board.width / 2
        val humanAt = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(center, center), 500),
                TilePlacementInput(Coord(center + 1, center), 501)
            )
        )
        val (afterTie, tieOutcome) = DuplicateMatchEngine.resolveRound(tieSession, humanAt, tieLex, Random(5L))
        assertEquals("TIE", tieOutcome.masterWinner)
        assertEquals(tieOutcome.humanScore, tieOutcome.aiScore)
        assertEquals(0, afterTie.turnHistory.last().seatIndex) // Human wins ties on master board

        // Stats summary aggregation
        val summary = DuplicateMatchEngine.DuplicateStatsSummary()
            .recordFinishedSession(afterTie.copy(humanTotalScore = 80, aiTotalScore = 100))
            .recordFinishedSession(afterTie.copy(humanTotalScore = 60, aiTotalScore = 100))
        assertEquals(2, summary.matchesCompleted)
        assertEquals(80, summary.bestHumanScore)
        assertEquals(80, summary.bestEfficiencyPercent)
        assertEquals(2, summary.totalRoundsPlayed)
    }

    // -------------------------------------------------------------------------
    // 4. AiLadderProgress & BestOfSeriesState edge cases
    // -------------------------------------------------------------------------

    @Test
    fun ladderAndSeries_outOfRangeLevelsIdempotencyAndDrawPrecedence() {
        var ladder = AiLadderProgress()
        assertEquals(1, ladder.nextTargetLevel)
        assertFalse(ladder.isAllCleared)

        // Out-of-range levels ignored
        ladder = ladder.withLevelBeaten(0).withLevelBeaten(-3).withLevelBeaten(13).withLevelBeaten(99)
        assertEquals(0, ladder.clearedCount)

        // Skipping a level keeps nextTargetLevel at lowest unbeaten gap
        ladder = ladder.withLevelBeaten(1).withLevelBeaten(3)
        assertEquals(2, ladder.nextTargetLevel)

        // Beating all 1..12 completes ladder
        for (lvl in 1..12) ladder = ladder.withLevelBeaten(lvl)
        assertTrue(ladder.isAllCleared)
        assertEquals(12, ladder.clearedCount)
        assertEquals(1f, ladder.completionFraction, 0.0001f)
        assertEquals(12, ladder.nextTargetLevel)

        // Best-of-3 series invariants
        var series = BestOfSeriesState(opponentLabel = "Bot", aiTier = 5, targetWins = 2)
        assertEquals(3, series.bestOfTotal)

        // Contradictory humanWon=true + isDraw=true counts ONLY as a single draw
        series = series.recordOutcome("m1", humanWon = true, isDraw = true)
        assertEquals(0, series.humanWins)
        assertEquals(0, series.opponentWins)
        assertEquals(1, series.draws)
        assertEquals(1, series.gamesPlayed)

        // Duplicate matchId is a strict no-op
        assertSame(series, series.recordOutcome("m1", humanWon = true, isDraw = false))

        // Opponent wins 2 games -> series completes with humanWonSeries == false
        series = series.recordOutcome("m2", humanWon = false, isDraw = false)
        assertFalse(series.isComplete)
        series = series.recordOutcome("m3", humanWon = false, isDraw = false)
        assertTrue(series.isComplete)
        assertFalse(series.humanWonSeries)

        // Subsequent outcomes after completion are ignored
        assertSame(series, series.recordOutcome("m4", humanWon = true, isDraw = false))
    }

    // -------------------------------------------------------------------------
    // 5. TileBagTracker privacy, blanks, endgame exactness & Unicode vowels
    // -------------------------------------------------------------------------

    @Test
    fun tileBagTracker_enforcesRackPrivacyBlankSubtractionAndUnicodeVowels() {
        val customDist = TileDistribution(
            listOf(
                TileSpec("É", count = 2, points = 1),
                TileSpec("Ω", count = 1, points = 2),
                TileSpec("Я", count = 1, points = 3),
                TileSpec("K", count = 2, points = 5),
                TileSpec("", count = 2, points = 0, isBlank = true)
            )
        )
        val ruleset = Ruleset.classic().copy(customTileDistribution = customDist)
        val board = CoreTestFixtures.makeBoard(
            size = 7,
            tiles = mapOf(
                // Blank assigned 'K' must subtract from blanks, NOT from 'K'!
                Coord(3, 3) to PlacedTile(Coord(3, 3), Tile(1, "", 0, isBlank = true, assignedBlankSymbol = "K"), 1)
            )
        )
        val state = MatchState(
            matchId = "tracker-1",
            ruleset = ruleset,
            board = board,
            seats = CoreTestFixtures.twoHumanSeats(),
            scores = mapOf(0 to 0, 1 to 0),
            racks = mapOf(
                0 to listOf(Tile(2, "É", 1)),
                1 to listOf(Tile(3, "K", 5), Tile(4, "", 0, isBlank = true))
            ),
            rackCounts = mapOf(0 to 1, 1 to 2),
            remainingBagCount = 0,
            activeSeatIndex = 0,
            turnNumber = 2,
            consecutiveScorelessTurns = 0,
            status = MatchStatus.IN_PROGRESS
        )

        // Seat 0 sees board (1 blank) + own rack (1 'É') subtracted, NEVER opponent's rack!
        val seat0View = TileBagTracker.computeUnseenTiles(state, viewerSeatIndex = 0)
        assertEquals(6, seat0View.totalUnseen) // 8 total - 1 board blank - 1 own É
        assertEquals(1, seat0View.blankCount) // 2 - 1 board blank (opponent blank stays unseen!)
        assertEquals(2, seat0View.entries.first { it.symbol == "K" }.remainingCount) // K untouched by blank or opponent
        assertEquals(3, seat0View.vowelCount) // 1 É + 1 Ω + 1 Я
        assertEquals(2, seat0View.consonantCount) // 2 K
        assertEquals(seat0View.totalUnseen, seat0View.vowelCount + seat0View.consonantCount + seat0View.blankCount)
        assertTrue("Bag empty + opponent has tiles -> isOpponentRackExact must be true", seat0View.isOpponentRackExact)

        // Spectator (viewerSeatIndex = null) does not subtract seat 0's rack either
        val spectatorView = TileBagTracker.computeUnseenTiles(state, viewerSeatIndex = null)
        assertEquals(7, spectatorView.totalUnseen)

        // Finished match subtracts ALL racks and clears opponentRackCount
        val finishedView = TileBagTracker.computeUnseenTiles(state.copy(status = MatchStatus.FINISHED), viewerSeatIndex = 0)
        assertEquals(4, finishedView.totalUnseen) // 6 - 1 K - 1 blank from seat 1
        assertEquals(0, finishedView.opponentRackCount)
        assertFalse(finishedView.isOpponentRackExact)
    }

    // -------------------------------------------------------------------------
    // 6. TileInspector shifted-tile recovery & formulaText formatting
    // -------------------------------------------------------------------------

    @Test
    fun tileInspector_emptySquareShiftedTileRecoveryAndFormulaFormatting() {
        val boardBeforeShift = CoreTestFixtures.makeBoard(
            size = 7,
            bonusSquares = mapOf(Coord(3, 3) to BonusSquareType.DOUBLE_WORD)
        )
        assertNull(TileInspector.inspectPlayedTile(boardBeforeShift, emptyList(), emptyMap(), 7, 50, Coord(3, 3)))

        // Simulate turn 1 placing "CAT" at x=2..4, y=3 (tiles 10, 11, 12), then row 3 shifts +1 right (to x=3..5)
        val shiftedBoard = boardBeforeShift.withPlacements(
            listOf(
                PlacedTile(Coord(3, 3), Tile(10, "C", 3), placedOnTurn = 1),
                PlacedTile(Coord(4, 3), Tile(11, "A", 1), placedOnTurn = 1),
                PlacedTile(Coord(5, 3), Tile(12, "", 0, isBlank = true, assignedBlankSymbol = "T"), placedOnTurn = 1)
            )
        )
        val turn1 = TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "p0",
            action = TurnAction.PlayWords(
                listOf(
                    TilePlacementInput(Coord(2, 3), 10),
                    TilePlacementInput(Coord(3, 3), 11),
                    TilePlacementInput(Coord(4, 3), 12, "T")
                )
            ),
            formedWords = listOf(
                // Legacy un-snapshotted FormedWord to exercise shifted-tile fallback path
                FormedWord(
                    word = "CAT",
                    axis = Axis.HORIZONTAL,
                    coords = listOf(Coord(2, 3), Coord(3, 3), Coord(4, 3)),
                    score = 8
                )
            ),
            scoreDelta = 8,
            timestampEpochMs = 1000L
        )

        val inspected = TileInspector.inspectPlayedTile(
            board = shiftedBoard,
            turnHistory = listOf(turn1),
            playerNamesBySeat = mapOf(0 to "Alice"),
            rackSize = 7,
            fullRackBonus = 50,
            coord = Coord(5, 3) // shifted blank 'T' (originally at Coord(4, 3))
        )
        assertNotNull(inspected)
        assertEquals("Alice", inspected!!.placedByName)
        assertEquals("T", inspected.symbol)
        assertTrue(inspected.isBlank)
        assertEquals(1, inspected.words.size)
        assertEquals("CAT", inspected.words.first().rawWord)

        // WordScoreBreakdown.formulaText covers blank, letter mult, stacked word mults, and palindrome triple
        val breakdown = WordScoreBreakdown(
            turnNumber = 2,
            seatIndex = 0,
            playerName = "Alice",
            word = "LEVEL",
            axis = Axis.HORIZONTAL,
            isClosedLoop = false,
            letterParts = listOf(
                LetterScorePart(Coord(0, 0), "L", 1, 1, 1, isBlank = false, isNewlyPlaced = true, wordMultiplierOnSquare = 2),
                LetterScorePart(Coord(1, 0), "E", 1, 2, 2, isBlank = false, isNewlyPlaced = true, wordMultiplierOnSquare = 1),
                LetterScorePart(Coord(2, 0), "V", 0, 1, 0, isBlank = true, isNewlyPlaced = true, wordMultiplierOnSquare = 3)
            ),
            letterSum = 3,
            wordMultiplier = 18,
            wordMultipliersApplied = listOf(2, 3),
            totalWordScore = 54,
            turnFullRackBonus = 0,
            turnTotalScore = 54,
            bidirectionalBonus = BidirectionalWordBonus.PALINDROME_TRIPLE
        )
        val formula = breakdown.formulaText()
        assertTrue(formula.contains("E(1×2L=2)"))
        assertTrue(formula.contains("V(0, blank)"))
        assertTrue(formula.contains("2W × 3W × 3 ↔"))
        assertTrue(formula.endsWith("= 54 pts"))
    }
}
