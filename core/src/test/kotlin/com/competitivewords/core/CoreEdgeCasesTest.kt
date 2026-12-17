package com.competitivewords.core

import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.util.CompactCompression
import com.competitivewords.core.util.DeterministicTileBag
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.ProtoWire
import com.competitivewords.core.util.SeededTurnCodec
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.Base64
import kotlin.random.Random

/**
 * Targeted edge-case, boundary-threshold, corruption, and security-sanitization tests
 * across `:core` solo engines, codecs, compression, achievements, and Theme Mode.
 */
class CoreEdgeCasesTest {

    // -------------------------------------------------------------------------
    // 1. ClearBagSolitaireEngine edge cases
    // -------------------------------------------------------------------------

    @Test
    fun clearBagSolitaire_unknownLanguageFallbackAndSwapGuardsPreserveTiles() {
        val started = ClearBagSolitaireEngine.startNew(languageCode = "xx-invalid", seed = 77L)
        assertEquals("en", started.languageCode)
        assertEquals(ClearBagSolitaireEngine.BAG_SIZE, started.tilesRemaining)
        assertEquals(ClearBagSolitaireEngine.RACK_SIZE, started.rack.size)

        // No-op swaps: empty selection, IDs not on rack, swapsRemaining == 0, empty bag
        assertSame(started, ClearBagSolitaireEngine.swapTiles(started, emptyList()))
        assertSame(started, ClearBagSolitaireEngine.swapTiles(started, listOf(999_999)))
        val zeroSwaps = started.copy(swapsRemaining = 0)
        assertSame(zeroSwaps, ClearBagSolitaireEngine.swapTiles(zeroSwaps, listOf(started.rack.first().id)))
        val emptyBag = started.copy(remainingBag = emptyList())
        assertSame(emptyBag, ClearBagSolitaireEngine.swapTiles(emptyBag, listOf(started.rack.first().id)))

        // Partial-bag swap: selecting 5 tiles when only 2 remain in bag must preserve rack size & total tiles
        val smallBagSession = started.copy(remainingBag = started.remainingBag.take(2))
        val requestedIds = smallBagSession.rack.take(5).map { it.id }
        val swapped = ClearBagSolitaireEngine.swapTiles(smallBagSession, requestedIds)
        assertEquals(ClearBagSolitaireEngine.RACK_SIZE, swapped.rack.size)
        assertEquals(2, swapped.remainingBag.size)
        assertEquals(smallBagSession.tilesRemaining, swapped.tilesRemaining)
        assertEquals(smallBagSession.swapsRemaining - 1, swapped.swapsRemaining)
        // The tiles actually move: both bag tiles reach the rack, two selected tiles go back to the bag,
        // and the three selected tiles that could not be exchanged stay on the rack.
        val rackIdsAfter = swapped.rack.map { it.id }.toSet()
        val bagIdsAfter = swapped.remainingBag.map { it.id }.toSet()
        assertTrue(rackIdsAfter.containsAll(smallBagSession.remainingBag.map { it.id }))
        assertEquals(2, bagIdsAfter.size)
        assertTrue("Only selected tiles may return to the bag", requestedIds.containsAll(bagIdsAfter))
        assertTrue(rackIdsAfter.containsAll(requestedIds - bagIdsAfter))
        assertTrue(rackIdsAfter.containsAll(smallBagSession.rack.map { it.id } - requestedIds.toSet()))
    }

    @Test
    fun clearBagSolitaire_finishEarlyClampsZeroStarsAndRetryRestoresState() {
        val lex = CoreTestFixtures.lexicon("CAT", "AT", "TO")
        val started = ClearBagSolitaireEngine.startNew("en", seed = 42L)

        // Finish early with 0 score -> penalty clamps totalScore at 0, never negative
        val finished = ClearBagSolitaireEngine.finishEarly(started)
        assertTrue(finished.isFinished)
        assertFalse(finished.isBagCleared)
        assertTrue(finished.remainingPenalty > 0)
        assertEquals(0, finished.totalScore)
        assertEquals(0, finished.starsEarned())

        // Subsequent operations on finished session are rejected / no-ops
        val preview = ClearBagSolitaireEngine.previewPlay(finished, emptyList(), lex)
        assertTrue(preview is MatchEngine.MovePreviewResult.Invalid)
        assertSame(finished, ClearBagSolitaireEngine.applyPlay(finished, emptyList(), lex))
        assertSame(finished, ClearBagSolitaireEngine.swapTiles(finished, listOf(finished.rack.first().id)))
        assertSame(finished, ClearBagSolitaireEngine.finishEarly(finished))

        // Exact star thresholds when bag cleared
        assertEquals(3, started.copy(isBagCleared = true, turnsTaken = 11).starsEarned())
        assertEquals(2, started.copy(isBagCleared = true, turnsTaken = 12).starsEarned())
        assertEquals(2, started.copy(isBagCleared = true, turnsTaken = 14).starsEarned())
        assertEquals(1, started.copy(isBagCleared = true, turnsTaken = 15).starsEarned())
        assertEquals(0, started.copy(isBagCleared = false, turnsTaken = 5).starsEarned())

        // Retry same bag restores initial rack, initial bag, score, and swap budget
        val retried = ClearBagSolitaireEngine.retrySameBag(finished)
        assertFalse(retried.isFinished)
        assertEquals(started.initialRack, retried.rack)
        assertEquals(started.initialBag, retried.remainingBag)
        assertEquals(ClearBagSolitaireEngine.INITIAL_SWAPS, retried.swapsRemaining)
        assertEquals(0, retried.remainingPenalty)
        assertEquals(0, retried.turnsTaken)
    }

    // -------------------------------------------------------------------------
    // 2. DailyBridgeEngine edge cases
    // -------------------------------------------------------------------------

    @Test
    fun dailyBridge_emptyLexiconFallbackAndOrthogonalOnlyConnectivity() {
        val emptyLex = CoreTestFixtures.EMPTY_LEXICON
        val session = DailyBridgeEngine.generateDaily("2026-07-04", "unknown-lang", emptyLex)
        assertEquals("en", session.languageCode)
        assertEquals("NORTH", session.northAnchorWord)
        assertEquals("SOUTH", session.southAnchorWord)
        assertFalse(session.isConnected)
        assertEquals(0, session.starsEarned())

        // Empty anchor sets never connect
        assertFalse(DailyBridgeEngine.isBridgeConnected(session.initialBoard, emptySet(), session.southAnchorCoords))
        assertFalse(DailyBridgeEngine.isBridgeConnected(session.initialBoard, session.northAnchorCoords, emptySet()))

        // Diagonal chain between north (row 1) and south (row 9) must NOT count as connected
        val diagonalTiles = (2..8).map { row ->
            val col = (row % 2) + 4 // alternates x=4 and x=5: purely diagonal steps
            PlacedTile(Coord(col, row), Tile(1000 + row, "A", 1), placedOnTurn = 1)
        }
        val diagBoard = session.initialBoard.withPlacements(diagonalTiles)
        assertFalse(DailyBridgeEngine.isBridgeConnected(diagBoard, session.northAnchorCoords, session.southAnchorCoords))

        // Winding orthogonal path connecting north anchor (x=4, y=1) to south anchor (x=4, y=9) MUST connect
        val windingCoords = listOf(
            Coord(4, 2), Coord(4, 3), Coord(5, 3), Coord(6, 3),
            Coord(6, 4), Coord(6, 5), Coord(5, 5), Coord(4, 5),
            Coord(4, 6), Coord(4, 7), Coord(4, 8)
        )
        val windingTiles = windingCoords.mapIndexed { idx, c ->
            PlacedTile(c, Tile(2000 + idx, "E", 1), placedOnTurn = 1)
        }
        val connectedBoard = session.initialBoard.withPlacements(windingTiles)
        assertTrue(DailyBridgeEngine.isBridgeConnected(connectedBoard, session.northAnchorCoords, session.southAnchorCoords))
    }

    @Test
    fun dailyBridge_tinyLexiconUsesItsOwnWordsAsAnchors() {
        // A dictionary with only a two-letter word must still yield anchors a first move can cross.
        val session = DailyBridgeEngine.generateDaily("2026-07-04", "en", CoreTestFixtures.lexicon("AA"))
        assertEquals("AA", session.northAnchorWord)
        assertEquals("AA", session.southAnchorWord)

        // A word too long to fit across the board can't be an anchor, so the built-in pair is used.
        val longOnly = DailyBridgeEngine.generateDaily("2026-07-04", "en", CoreTestFixtures.lexicon("ELEPHANTINE"))
        assertEquals("NORTH", longOnly.northAnchorWord)
        assertEquals("SOUTH", longOnly.southAnchorWord)
    }

    @Test
    fun dailyBridge_partialPoolSwapStarThresholdsAndGiveUpReset() {
        val lex = CoreTestFixtures.lexicon("NORTH", "SOUTH", "STONE", "WATER")
        val session = DailyBridgeEngine.generateDaily("2026-07-05", "en", lex)

        // Partial pool swap preserves rack size and total tiles
        val lowPool = session.copy(remainingPool = session.remainingPool.take(2))
        val swapIds = lowPool.rack.take(5).map { it.id }
        val afterSwap = DailyBridgeEngine.swapTiles(lowPool, swapIds)
        assertEquals(DailyBridgeEngine.RACK_SIZE, afterSwap.rack.size)
        assertEquals(2, afterSwap.remainingPool.size)
        assertEquals(lowPool.tilesLeft, afterSwap.tilesLeft)
        assertEquals(lowPool.swapsRemaining - 1, afterSwap.swapsRemaining)
        val bridgeRackIds = afterSwap.rack.map { it.id }.toSet()
        val bridgePoolIds = afterSwap.remainingPool.map { it.id }.toSet()
        assertTrue(bridgeRackIds.containsAll(lowPool.remainingPool.map { it.id }))
        assertEquals(2, bridgePoolIds.size)
        assertTrue("Only selected tiles may return to the pool", swapIds.containsAll(bridgePoolIds))
        assertTrue(bridgeRackIds.containsAll(swapIds - bridgePoolIds))

        // Star thresholds including score-based 3-star override at playsMade == 7
        val baseConnected = session.copy(isConnected = true)
        assertEquals(3, baseConnected.copy(playsMade = 4).starsEarned())
        assertEquals(2, baseConnected.copy(playsMade = 6).starsEarned())
        assertEquals(1, baseConnected.copy(playsMade = 7, connectionBonusAwarded = 100).starsEarned())
        assertEquals(3, baseConnected.copy(playsMade = 7, connectionBonusAwarded = 220).starsEarned())

        // Give up locks preview/apply/swap and formats incomplete share card; reset restores everything
        val gaveUp = DailyBridgeEngine.giveUp(afterSwap)
        assertTrue(gaveUp.isFinished)
        assertTrue(DailyBridgeEngine.previewPlay(gaveUp, emptyList(), lex) is MatchEngine.MovePreviewResult.Invalid)
        assertSame(gaveUp, DailyBridgeEngine.swapTiles(gaveUp, listOf(gaveUp.rack.first().id)))
        assertTrue(DailyBridgeEngine.formatShareCard(gaveUp).contains("Bridge Incomplete"))
        assertTrue(DailyBridgeEngine.formatShareCard(baseConnected.copy(playsMade = 3)).contains("Bridge Connected in 3 plays"))

        val reset = DailyBridgeEngine.resetSession(gaveUp)
        assertFalse(reset.isFinished)
        assertEquals(session.initialRack, reset.rack)
        assertEquals(session.initialPool, reset.remainingPool)
        assertEquals(DailyBridgeEngine.INITIAL_SWAPS, reset.swapsRemaining)
    }

    // -------------------------------------------------------------------------
    // 3. SpeedBlitzEngine edge cases
    // -------------------------------------------------------------------------

    @Test
    fun speedBlitz_tickGuardsStreakExpiryTimeoutAndDumpRack() {
        val base = SpeedBlitzEngine.startNew("bad-lang", seed = 99L)
        assertEquals("en", base.languageCode)

        // Non-positive delta is a strict no-op
        assertSame(base, SpeedBlitzEngine.tick(base, 0L))
        assertSame(base, SpeedBlitzEngine.tick(base, -5_000L))

        // Paused session does not advance clock
        val paused = SpeedBlitzEngine.togglePause(base)
        assertTrue(paused.isPaused)
        assertSame(paused, SpeedBlitzEngine.tick(paused, 10_000L))

        // Streak window expiration breaks currentStreak while preserving bestStreak
        val midStreak = base.copy(
            elapsedMillis = 10_000L,
            lastPlayElapsedMillis = 10_000L,
            currentStreak = 3,
            bestStreak = 3
        )
        assertEquals(1.5, midStreak.streakMultiplier, 0.001)
        assertEquals(2.0, midStreak.copy(currentStreak = 4).streakMultiplier, 0.001)
        assertEquals(1.25, midStreak.copy(currentStreak = 2).streakMultiplier, 0.001)
        assertEquals(1.0, midStreak.copy(currentStreak = 1).streakMultiplier, 0.001)

        val stillInWindow = SpeedBlitzEngine.tick(midStreak, SpeedBlitzEngine.STREAK_WINDOW_MS)
        assertEquals(3, stillInWindow.currentStreak)
        val expired = SpeedBlitzEngine.tick(stillInWindow, 1L)
        assertEquals(0, expired.currentStreak)
        assertEquals(3, expired.bestStreak)

        // Dump rack replenishes low tile queue, resets streak, and finishes when clock <= penalty
        val nearEnd = midStreak.copy(
            remainingMillis = SpeedBlitzEngine.DUMP_RACK_PENALTY_MS,
            tileQueue = midStreak.tileQueue.take(3)
        )
        val dumped = SpeedBlitzEngine.dumpRack(nearEnd)
        assertTrue(dumped.isFinished)
        assertEquals(0L, dumped.remainingMillis)
        assertEquals(0, dumped.currentStreak)
        assertEquals(-8, dumped.lastBonusSeconds)
        assertEquals(SpeedBlitzEngine.RACK_SIZE, dumped.rack.size)
        assertTrue(dumped.tileQueue.size > 20) // replenished endless stream

        // togglePause is a no-op once finished; finishEarly clears isPaused
        assertSame(dumped, SpeedBlitzEngine.togglePause(dumped))
        val finishedFromPause = SpeedBlitzEngine.finishEarly(paused)
        assertTrue(finishedFromPause.isFinished)
        assertFalse(finishedFromPause.isPaused)
    }

    @Test
    fun speedBlitz_applyPlayCapsClockAtFiveMinutesAndReplenishesQueue() {
        val lex = CoreTestFixtures.lexicon("CAT", "AT", "CATS")
        val started = SpeedBlitzEngine.startNew("en", seed = 101L)
        val customRack = CoreTestFixtures.tilesOf("CATDEFG", startId = 900)
        val rigged = started.copy(
            matchState = started.matchState.copy(
                racks = mapOf(0 to customRack),
                rackCounts = mapOf(0 to customRack.size)
            ),
            tileQueue = started.tileQueue.take(2), // force endless queue replenishment
            remainingMillis = 299_000L // near 300_000ms cap
        )
        val center = SpeedBlitzEngine.BOARD_SIZE / 2
        val placements = listOf(
            TilePlacementInput(Coord(center - 1, center), customRack[0].id),
            TilePlacementInput(Coord(center, center), customRack[1].id),
            TilePlacementInput(Coord(center + 1, center), customRack[2].id)
        )
        val played = SpeedBlitzEngine.applyPlay(rigged, placements, lex)
        assertEquals(300_000L, played.remainingMillis)
        assertEquals(1, played.currentStreak)
        assertEquals(1, played.bestStreak)
        assertTrue(played.wordsPlayed.contains("CAT"))
        assertTrue(played.tileQueue.size > 50)
        assertEquals(SpeedBlitzEngine.RACK_SIZE, played.rack.size)
    }

    // -------------------------------------------------------------------------
    // 4. DailyBoardClearEngine edge cases
    // -------------------------------------------------------------------------

    @Test
    fun dailyBoardClear_emptyLexiconFallbackAndInvalidRemovalGuards() {
        val emptyLex = CoreTestFixtures.EMPTY_LEXICON
        val session = DailyBoardClearEngine.generateDaily("2026-08-01", "zz", emptyLex)
        assertEquals("en", session.languageCode)
        assertEquals(5, session.initialTileCount) // "WORDS" fallback across row 5

        val lex = CoreTestFixtures.lexicon("WORDS", "WORD", "OR")

        // Empty selection
        assertTrue(DailyBoardClearEngine.evaluateRemoval(session, emptySet(), lex) is DailyBoardClearEngine.PeelPreview.Invalid)
        // Unoccupied coord
        assertTrue(DailyBoardClearEngine.evaluateRemoval(session, setOf(Coord(0, 0)), lex) is DailyBoardClearEngine.PeelPreview.Invalid)
        // Non-contiguous gap (W at x=3, R at x=5)
        assertTrue(
            DailyBoardClearEngine.evaluateRemoval(session, setOf(Coord(3, 5), Coord(5, 5)), lex)
                is DailyBoardClearEngine.PeelPreview.Invalid
        )
        // Removing middle 'O' leaves invalid 2+ letter fragment "RDS"
        val badMid = DailyBoardClearEngine.evaluateRemoval(session, setOf(Coord(4, 5)), lex)
        assertTrue(badMid is DailyBoardClearEngine.PeelPreview.Invalid)
        assertTrue((badMid as DailyBoardClearEngine.PeelPreview.Invalid).invalidFragments.contains("RDS"))

        // Diagonal selection on multi-row board rejected
        val extraTile = PlacedTile(Coord(4, 6), Tile(99, "A", 1), placedOnTurn = 0)
        val multiRow = session.copy(board = session.board.withPlacements(listOf(extraTile)))
        assertTrue(
            DailyBoardClearEngine.evaluateRemoval(multiRow, setOf(Coord(3, 5), Coord(4, 6)), lex)
                is DailyBoardClearEngine.PeelPreview.Invalid
        )

        // Submitted session rejects all removals
        val submitted = DailyBoardClearEngine.submitSession(session)
        assertTrue(
            DailyBoardClearEngine.evaluateRemoval(submitted, setOf(Coord(7, 5)), lex)
                is DailyBoardClearEngine.PeelPreview.Invalid
        )
    }

    @Test
    fun dailyBoardClear_perfectClearUndoReopensAndStarBoundaries() {
        val emptyLex = CoreTestFixtures.EMPTY_LEXICON
        val session = DailyBoardClearEngine.generateDaily("2026-08-02", "en", emptyLex) // "WORDS" at x=3..7, y=5
        val lex = CoreTestFixtures.lexicon("WORDS", "WORD")

        // Undo on empty history is no-op
        assertSame(session, DailyBoardClearEngine.undoLastRemoval(session))

        // Peel 'S' (leaves valid "WORD"), then peel entire "WORD" -> perfect clear!
        val afterS = DailyBoardClearEngine.applyRemoval(session, setOf(Coord(7, 5)), lex)
        assertEquals(4, afterS.remainingTiles)
        assertFalse(afterS.isSubmitted)

        val cleared = DailyBoardClearEngine.applyRemoval(
            afterS,
            setOf(Coord(3, 5), Coord(4, 5), Coord(5, 5), Coord(6, 5)),
            lex
        )
        assertTrue(cleared.isFullyCleared)
        assertTrue(cleared.isSubmitted)
        assertEquals(DailyBoardClearEngine.PERFECT_CLEAR_BONUS, cleared.perfectClearBonus)
        assertEquals(3, cleared.starsEarned())

        // A submitted perfect clear is final: Undo leaves it unchanged so it cannot be recorded twice
        val undone = DailyBoardClearEngine.undoLastRemoval(cleared)
        assertSame(cleared, undone)
        assertTrue(undone.isSubmitted)

        // Star percentage thresholds (with 100 initial tiles so remaining maps 1:1 to %)
        val fake100 = session.copy(initialTileCount = 100)
        val makeWithRemaining = { rem: Int ->
            val tiles = (0 until rem).associate { i ->
                val c = Coord(i % 11, i / 11)
                c to PlacedTile(c, Tile(i + 1, "A", 1), 0)
            }
            fake100.copy(board = fake100.board.copy(placedTiles = tiles))
        }
        assertEquals(3, makeWithRemaining(0).starsEarned())
        assertEquals(2, makeWithRemaining(25).starsEarned()) // 75% cleared
        assertEquals(1, makeWithRemaining(60).starsEarned()) // 40% cleared
        assertEquals(0, makeWithRemaining(61).starsEarned()) // 39% cleared

        // Reset restores initial board
        val reset = DailyBoardClearEngine.resetSession(cleared)
        assertEquals(session.initialBoard, reset.board)
        assertEquals(0, reset.totalScore)
        assertFalse(reset.isSubmitted)
    }

    // -------------------------------------------------------------------------
    // 5. WordBankEngine edge cases
    // -------------------------------------------------------------------------

    @Test
    fun wordBank_normalizationNumericNoteFilterMasteryCapAndStudyRack() {
        assertEquals("QUARTZ", WordBankEngine.normalize("  q-u.a1r2t3z! "))
        assertEquals("", WordBankEngine.normalize("12345!"))

        // Reject < 2-letter words
        assertTrue(WordBankEngine.addOrUpdate(emptyList(), "A").isEmpty())
        assertTrue(WordBankEngine.addOrUpdate(emptyList(), "99!").isEmpty())

        // Merge preserves max score, keeps old note when new note is blank, moves entry to front
        var bank = WordBankEngine.addOrUpdate(emptyList(), "CAT", bestScore = 30, note = "50pt hook", nowEpochMs = 100L)
        bank = WordBankEngine.addOrUpdate(bank, "DOG", bestScore = 20, note = "starter", nowEpochMs = 200L)
        bank = WordBankEngine.addOrUpdate(bank, "cat!", bestScore = 15, note = "", nowEpochMs = 300L)
        assertEquals(listOf("CAT", "DOG"), bank.map { it.word })
        assertEquals(30, bank.first().bestScore)
        assertEquals("50pt hook", bank.first().note)

        // Filter matches words, text notes, AND numeric-only note queries; blank returns all
        assertEquals(2, WordBankEngine.filter(bank, "   ").size)
        assertEquals(listOf("CAT"), WordBankEngine.filter(bank, "50").map { it.word })
        assertEquals(listOf("DOG"), WordBankEngine.filter(bank, "start").map { it.word })
        assertTrue(WordBankEngine.filter(bank, "999").isEmpty())

        // Mastery caps at MAX_MASTERY_LEVEL (5) and missed review resets to 0 with 15-min retry
        var now = 1_000_000L
        repeat(8) {
            bank = WordBankEngine.recordReview(bank, "CAT", remembered = true, nowEpochMs = now)
            now += 1000L
        }
        val masteredCat = bank.first { it.word == "CAT" }
        assertEquals(WordBankEngine.MAX_MASTERY_LEVEL, masteredCat.masteryLevel)
        assertEquals(8, masteredCat.reviewCount)

        val missedAt = 2_000_000L
        bank = WordBankEngine.recordReview(bank, "CAT", remembered = false, nowEpochMs = missedAt)
        val resetCat = bank.first { it.word == "CAT" }
        assertEquals(0, resetCat.masteryLevel)
        assertEquals(missedAt + 15L * 60_000L, resetCat.nextReviewEpochMs)

        // Unknown / blank word in recordReview is safe no-op
        assertEquals(bank, WordBankEngine.recordReview(bank, "???", remembered = true, nowEpochMs = missedAt))

        // dueForReview sorts by (masteryLevel, nextReviewEpochMs, addedEpochMs)
        val eHigh = WordBankEntry("HIGH", masteryLevel = 2, nextReviewEpochMs = 100L, addedEpochMs = 10L)
        val eLowLate = WordBankEntry("LATE", masteryLevel = 0, nextReviewEpochMs = 500L, addedEpochMs = 10L)
        val eLowEarly = WordBankEntry("EARLY", masteryLevel = 0, nextReviewEpochMs = 200L, addedEpochMs = 10L)
        val eFuture = WordBankEntry("FUTURE", masteryLevel = 0, nextReviewEpochMs = 9999L, addedEpochMs = 10L)
        val due = WordBankEngine.dueForReview(listOf(eHigh, eLowLate, eLowEarly, eFuture), nowEpochMs = 1000L)
        assertEquals(listOf("EARLY", "LATE", "HIGH"), due.map { it.word })

        // Study rack truncates overly long word to rackSize and clamps rackSize < 2
        val longEntry = WordBankEntry("CONGRATULATIONS")
        val study7 = WordBankEngine.buildStudyRack(longEntry, rackSize = 7, random = Random(5L))
        assertEquals(7, study7.size)
        val tinyRack = WordBankEngine.buildStudyRack(longEntry, rackSize = 1, random = Random(5L))
        assertEquals(2, tinyRack.size)
    }

    // -------------------------------------------------------------------------
    // 6. CompactCompression edge cases & bomb guards
    // -------------------------------------------------------------------------

    @Test
    fun compactCompression_emptyTinyRepetitiveAndSecurityGuards() {
        // Empty input round-trip picks ALGO_RAW
        val emptyCompressed = CompactCompression.compressSmallest(ByteArray(0))
        assertEquals(CompactCompression.ALGO_RAW, emptyCompressed[0])
        assertArrayEquals(ByteArray(0), CompactCompression.decompress(emptyCompressed))

        // Tiny incompressible input picks ALGO_RAW
        val tiny = byteArrayOf(11, 42, 99, 7)
        val tinyCompressed = CompactCompression.compressSmallest(tiny)
        assertEquals(CompactCompression.ALGO_RAW, tinyCompressed[0])
        assertArrayEquals(tiny, CompactCompression.decompress(tinyCompressed))

        // Large repetitive input compresses dramatically smaller
        val repetitive = "COMPETITIVE_WORDS_".repeat(200).toByteArray()
        val small = CompactCompression.compressSmallest(repetitive)
        assertTrue(small.size < repetitive.size / 4)
        assertArrayEquals(repetitive, CompactCompression.decompress(small))

        // Error & security guards
        assertThrows(IllegalArgumentException::class.java) { CompactCompression.decompress(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { CompactCompression.decompress(byteArrayOf(0x7F, 1, 2)) }
        assertThrows(IllegalArgumentException::class.java) {
            CompactCompression.decompress(byteArrayOf(CompactCompression.ALGO_RAW, 1, 2, 3, 4), maxOutputBytes = 3)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CompactCompression.inflateRaw(byteArrayOf(1, 2, 3), maxOutputBytes = 0)
        }
        // Truncated deflate stream rejected
        val deflated = CompactCompression.deflateRaw(repetitive)
        assertThrows(IllegalArgumentException::class.java) {
            CompactCompression.inflateRaw(deflated.copyOf(maxOf(1, deflated.size / 2)), maxOutputBytes = 64 * 1024)
        }
        // Deflate bomb exceeding maxOutputBytes rejected
        assertThrows(IllegalArgumentException::class.java) {
            CompactCompression.decompress(byteArrayOf(CompactCompression.ALGO_DEFLATE) + deflated, maxOutputBytes = 64)
        }
        // Corrupt Zstd payload rejected cleanly when Zstd is available
        if (CompactCompression.isZstdAvailable()) {
            assertThrows(IllegalArgumentException::class.java) {
                CompactCompression.decompress(byteArrayOf(CompactCompression.ALGO_ZSTD_22, 0x01, 0x02, 0x03, 0x04))
            }
        }
    }

    // -------------------------------------------------------------------------
    // 7. JoinInviteCodec sanitization, corruption & unknown-field resilience
    // -------------------------------------------------------------------------

    @Test
    fun joinInviteCodec_localUrlSanitizationCoversAllBoundaries() {
        // Allowed loopback & RFC1918 / link-local hosts
        val allowed = listOf(
            "http://localhost:8080/play",
            "https://[::1]:8443/room",
            "http://127.0.0.1:9000",
            "http://10.0.0.42:8080",
            "http://172.16.0.1:8080",
            "http://172.31.255.254:8080",
            "http://192.168.1.55:8080/game",
            "http://169.254.10.20:8080"
        )
        for (url in allowed) {
            assertEquals("Expected allowed URL: $url", url, JoinInviteCodec.sanitizeLocalWebUrl(url))
        }

        // Rejected schemes, credentials, public hosts, out-of-range IPv4, oversized URL
        val rejected = listOf(
            "",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "intent://scan/#Intent;end",
            "http://user:pass@192.168.1.5:8080",
            "https://evil.example.com/phish",
            "http://172.15.255.255:8080",
            "http://172.32.0.1:8080",
            "http://192.169.0.1:8080",
            "http://256.0.0.1:8080",
            "http://192.168.1.1/" + "a".repeat(520)
        )
        for (url in rejected) {
            assertEquals("Expected rejected URL: $url", "", JoinInviteCodec.sanitizeLocalWebUrl(url))
        }
    }

    @Test
    fun joinInviteCodec_sanitizesControlCharsInvalidFieldsAndRejectsCorruption() {
        // Craft raw protobuf with control chars, out-of-range channel, invalid port, unsafe URL, and unknown field #99
        val rawProto = ProtoWire.encode {
            writeUInt32(1, 999, omitIfDefault = false) // invalid channel ordinal -> FIREBASE_CLOUD
            writeString(2, "Ho\u0000st\nName\t")
            writeString(3, "AB\u0007CD")
            writeString(4, "https://attacker.com/steal")
            writeUInt32(6, 70_000) // invalid port -> 0
            writeUInt32(10, 99) // uhfBandOrdinal clamped to 16
            writeString(99, "future-unknown-field") // skipped cleanly
        }
        val decoded = JoinInviteCodec.decodeBytes(rawProto)
        assertEquals(JoinInviteCodec.JoinChannel.FIREBASE_CLOUD, decoded.channel)
        assertEquals("HostName", decoded.hostName)
        assertEquals("ABCD", decoded.roomCode)
        assertEquals("", decoded.webUrl)
        assertEquals(0, decoded.lanPort)
        assertEquals(16, decoded.uhfBandOrdinal)

        // CRC32 bit-flip corruption throws checksum mismatch
        val validCode = JoinInviteCodec.encode(
            JoinInviteCodec.JoinInvite(
                channel = JoinInviteCodec.JoinChannel.LOCAL_WEB_HOST,
                hostName = "Alice",
                webUrl = "http://192.168.1.10:8080"
            )
        )
        val payloadBytes = Base64.getUrlDecoder().decode(validCode.removePrefix(JoinInviteCodec.PREFIX))
        payloadBytes[1] = (payloadBytes[1].toInt() xor 0xFF).toByte() // flip CRC byte
        val tampered = JoinInviteCodec.PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes)
        val ex = assertThrows(IllegalArgumentException::class.java) { JoinInviteCodec.decode(tampered) }
        assertTrue(ex.message.orEmpty().contains("checksum", ignoreCase = true))

        // Missing prefix and oversized input rejected
        assertThrows(IllegalArgumentException::class.java) { JoinInviteCodec.decode("NOT_AN_INVITE") }
        assertThrows(IllegalArgumentException::class.java) {
            JoinInviteCodec.decode(JoinInviteCodec.PREFIX + "A".repeat(40_000))
        }
    }

    // -------------------------------------------------------------------------
    // 8. SeededTurnCodec edge cases (incl. eloFrozen regression & malformed inputs)
    // -------------------------------------------------------------------------

    @Test
    fun seededTurnCodec_returnsNullOnIneligibleStatesAndRoundTripsAllFlagsAndActions() {
        val customRuleset = Ruleset.classic().copy(
            id = "custom-seeded",
            name = "Custom Clock",
            boardWidth = 11,
            boardHeight = 11,
            matchClock = MatchClockConfig(
                mode = MatchClockMode.CHESS_CLOCK,
                chessTotalSeconds = 300
            )
        )
        val seats = CoreTestFixtures.twoHumanSeats()
        val bagSeed = 1234567L
        val orderedBag = DeterministicTileBag.initialBag(customRuleset, bagSeed)
        val deal = DeterministicBagReplay.createMatchFromOrderedBag(
            matchId = "seedtest1",
            ruleset = customRuleset.copy(freePlayHonorRules = true),
            seats = seats,
            orderedBag = orderedBag
        )
        var state = deal.state.copy(
            bagSeed = bagSeed,
            eloFrozen = true,
            activeOverrides = WordOverrideList(
                id = "ov1",
                name = "House",
                addedWords = setOf("ZQX"),
                bannedWords = setOf("QI")
            ),
            remainingClockMillis = mapOf(0 to 240_500L, 1 to -1_250L) // sub-second and overtime clocks must survive
        )
        var bag = deal.remainingBag
        val emptyLex = CoreTestFixtures.EMPTY_LEXICON

        // Ineligible guard cases return null
        assertNull(SeededTurnCodec.tryEncodeCompressedBytes(state.copy(bagSeed = null), bag))
        assertNull(SeededTurnCodec.tryEncodeCompressedBytes(state.copy(seats = emptyList()), bag))
        assertNull(
            SeededTurnCodec.tryEncodeCompressedBytes(
                state.copy(
                    pendingChallenge = PendingChallenge(
                        turnNumber = 1,
                        moverSeatIndex = 0,
                        placedCoords = emptyList(),
                        playedTiles = emptyList(),
                        drawnReplacementTiles = emptyList(),
                        scoreDelta = 0,
                        formedWords = emptyList(),
                        unverifiedWords = listOf("ZZZ")
                    )
                ),
                bag
            )
        )

        // Turn 1: PlayWords (2 tiles horizontally across center)
        val r0 = state.racks[0].orEmpty()
        val c = customRuleset.boardWidth / 2
        val playTiles = r0.take(2)
        val playAction = TurnAction.PlayWords(
            placements = playTiles.mapIndexed { i, t ->
                TilePlacementInput(Coord(c + i, c), t.id, assignedBlankSymbol = if (t.isBlank) "A" else null)
            }
        )
        val (drawn1, bag1) = DeterministicBagReplay.drawNext(bag, playTiles.size)
        bag = bag1
        state = MatchEngine.applyPlayWords(state, 0, playAction, emptyLex, drawn1)

        // Turn 2: TileSwap (seat 1 swaps 2 tiles)
        val r1 = state.racks[1].orEmpty()
        val swapTiles = r1.take(2)
        bag = DeterministicTileBag.shuffleAfterSwap(bag, swapTiles, bagSeed, state.turnNumber)
        val (drawn2, bag2) = DeterministicBagReplay.drawNext(bag, swapTiles.size)
        bag = bag2
        state = MatchEngine.applyTileSwap(state, 1, swapTiles.map { it.id }, drawn2)

        // Turn 3: Pass (seat 0)
        state = MatchEngine.applyPass(state, 0)

        // Turn 4: Resign (seat 1)
        state = MatchEngine.applyResign(state, 1)

        val encoded = SeededTurnCodec.tryEncodeCompressedBytes(state, bag)
        assertNotNull(encoded)
        val decoded = SeededTurnCodec.decodeCompressedBytes(encoded!!)
        assertEquals(state.scores, decoded.state.scores)
        assertEquals(state.turnNumber, decoded.state.turnNumber)
        assertEquals(MatchStatus.FINISHED, decoded.state.status)
        assertEquals(bag.size, decoded.remainingBagTiles.size)
        assertEquals(setOf("ZQX"), decoded.state.activeOverrides.addedWords)
        assertEquals(setOf("QI"), decoded.state.activeOverrides.bannedWords)
        assertEquals(240_500L, decoded.state.remainingClockMillis[0])
        assertEquals(-1_250L, decoded.state.remainingClockMillis[1])
        assertTrue("eloFrozen flag must survive CWT3 round-trip", decoded.state.eloFrozen)
    }

    @Test
    fun seededTurnCodec_rejectsMalformedVersionSeatCountAndTurnOverflow() {
        fun wrapRaw(bytes: ByteArray): ByteArray = byteArrayOf(CompactCompression.ALGO_RAW) + bytes

        // Truncated header
        assertThrows(IllegalArgumentException::class.java) {
            SeededTurnCodec.decodeCompressedBytes(wrapRaw(byteArrayOf(6)))
        }
        // Unsupported version 99
        assertThrows(IllegalArgumentException::class.java) {
            SeededTurnCodec.decodeCompressedBytes(wrapRaw(byteArrayOf(99, 1, 1, 1, 'a'.code.toByte(), 0, 2)))
        }
        // Invalid seat count (0 and 5)
        for (badSeats in listOf(0, 5)) {
            val out = ByteArrayOutputStream().apply {
                write(6) // version
                write(1) // FLAG_PRESET_RULESET
                write(1) // bagSeed=1
                write(1); write('m'.code) // matchId="m"
                write(0) // preset=CLASSIC
                write(badSeats)
            }.toByteArray()
            assertThrows(IllegalArgumentException::class.java) {
                SeededTurnCodec.decodeCompressedBytes(wrapRaw(out))
            }
        }
        // Claimed turnCount exceeds remaining bit payload
        val overflowTurns = ByteArrayOutputStream().apply {
            write(6) // version
            write(1) // FLAG_PRESET_RULESET
            write(1) // bagSeed=1
            write(1); write('m'.code) // matchId="m"
            write(0) // preset=CLASSIC
            write(1) // 1 seat
            write(0) // human seat byte
            write(1); write('p'.code) // playerId
            write(1); write('A'.code) // displayName
            write(100) // claims 100 turns (needs >= 200 bits) with 0 bytes remaining!
        }.toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            SeededTurnCodec.decodeCompressedBytes(wrapRaw(overflowTurns))
        }
    }

    // -------------------------------------------------------------------------
    // 9. AchievementEngine invariants & clamping edge cases
    // -------------------------------------------------------------------------

    @Test
    fun achievementEngine_catalogIntegrityClampingAndPermanentTimestamps() {
        val definedIds = AchievementEngine.DEFINITIONS.map { it.id }
        assertEquals("No duplicate AchievementDefinitions allowed", definedIds.size, definedIds.toSet().size)
        assertEquals(
            "Every AchievementId must have a definition",
            AchievementId.entries.toSet(),
            definedIds.toSet()
        )
        assertTrue(AchievementEngine.DEFINITIONS.all { it.targetValue > 0 })

        val def = AchievementDefinition(
            AchievementId.RISING_CHAMPION,
            AchievementCategory.MILESTONES,
            BadgeTier.SILVER,
            AchievementDifficulty.MEDIUM,
            targetValue = 10
        )
        // Negative value clamps to 0
        val neg = AchievementProgress(def, currentValue = -5, unlockedAtEpochMs = null)
        assertEquals(0, neg.clampedCurrent)
        assertEquals(0, neg.progressPercent)
        assertFalse(neg.isInProgress)

        // Overflow value clamps to target
        val over = AchievementProgress(def, currentValue = 999, unlockedAtEpochMs = null)
        assertEquals(10, over.clampedCurrent)
        assertEquals(100, over.progressPercent)

        // Unlocked achievement stays 100% even if live stat drops below target
        val unlockedLow = AchievementProgress(def, currentValue = 2, unlockedAtEpochMs = 1234L)
        assertTrue(unlockedLow.isUnlocked)
        assertEquals(10, unlockedLow.clampedCurrent)
        assertEquals(1f, unlockedLow.progressFraction, 0.0001f)
        assertFalse(unlockedLow.isInProgress)

        // Permanent unlock timestamp is never overwritten even when stats drop back to 0
        val firstEval = AchievementEngine.evaluate(
            stats = AchievementStatsSnapshot(customRulesetsCreated = 3),
            existingUnlocks = emptyMap(),
            nowEpochMs = 5_000L
        )
        assertEquals(5_000L, firstEval.updatedUnlockMap[AchievementId.ARCHITECT])
        val secondEval = AchievementEngine.evaluate(
            stats = AchievementStatsSnapshot(customRulesetsCreated = 0),
            existingUnlocks = firstEval.updatedUnlockMap,
            nowEpochMs = 9_999L
        )
        assertEquals(5_000L, secondEval.updatedUnlockMap[AchievementId.ARCHITECT])
        assertTrue(secondEval.newlyUnlocked.isEmpty())

        // Language family normalization & non-finished / non-participant match contribution guards
        assertEquals("en", AchievementEngine.normalizeLanguageFamily("  "))
        assertEquals("pt", AchievementEngine.normalizeLanguageFamily("PT_BR"))
        assertEquals("zh", AchievementEngine.normalizeLanguageFamily("zh-Hant"))

        val inProgress = MatchEngine.createInitialState(
            matchId = "ach-1",
            ruleset = Ruleset.classic(),
            seats = CoreTestFixtures.twoHumanSeats(),
            initialRacks = mapOf(0 to emptyList(), 1 to emptyList()),
            initialRackCounts = mapOf(0 to 0, 1 to 0),
            remainingBagCount = 0
        )
        assertFalse(AchievementEngine.extractMatchContribution(inProgress, "p0").participated)
        assertFalse(
            AchievementEngine.extractMatchContribution(inProgress.copy(status = MatchStatus.FINISHED), "outsider").participated
        )
    }

    // -------------------------------------------------------------------------
    // 10. ThemeModeEngine custom dictionary & edge cases
    // -------------------------------------------------------------------------

    @Test
    fun themeModeEngine_customParsingNameSanitizationAndSmallBagEdgeCases() {
        assertEquals("My Custom Theme", ThemeModeEngine.sanitizeCustomName("   My   Custom\t\nTheme  "))
        assertEquals(
            ThemeModeEngine.MAX_CUSTOM_NAME_LENGTH,
            ThemeModeEngine.sanitizeCustomName("A".repeat(80)).length
        )

        // Blank input
        val blank = ThemeModeEngine.parseCustomWordInput("   \n\t  ")
        assertTrue(blank.words.isEmpty())
        assertEquals(0, blank.ignoredTokenCount)
        assertEquals(0, blank.duplicateCount)

        // Mixed punctuation, duplicates, too-short (1), too-long (14), numeric, accented
        val parsed = ThemeModeEngine.parseCustomWordInput(
            "pizza!, (TACO); pizza, a, superlongwordx, pi3za, café, soup|RAMEN"
        )
        assertEquals(listOf("PIZZA", "RAMEN", "SOUP", "TACO"), parsed.words)
        assertEquals(1, parsed.duplicateCount)
        assertEquals(4, parsed.ignoredTokenCount) // "a", "superlongwordx", "pi3za", "café"

        // Empty/invalid word list falls back cleanly and reports HARD grade
        val emptyDist = ThemeModeEngine.buildBalancedTileDistributionFromWords(listOf("123", "x"))
        assertTrue(emptyDist.totalTiles > 0)
        val emptyReport = ThemeModeEngine.analyzeBalanceForWords(emptyList())
        assertEquals(0, emptyReport.wordCount)
        assertEquals(0, emptyReport.openingPlayableRatePercent)
        assertEquals(ThemeModeEngine.BalanceGrade.HARD, emptyReport.grade)

        // Blank count clamping (2..24)
        val clampedLow = ThemeModeEngine.buildBalancedTileDistributionFromWords(listOf("PIZZA", "PASTA", "BREAD"), blankCount = 0)
        val clampedHigh = ThemeModeEngine.buildBalancedTileDistributionFromWords(listOf("PIZZA", "PASTA", "BREAD"), blankCount = 99)
        assertEquals(2, clampedLow.specs.first { it.isBlank }.count)
        assertEquals(24, clampedHigh.specs.first { it.isBlank }.count)

        // drawPlayableOpeningRack when bagQueue.size <= rackSize drains entire queue without losing tiles
        val tinyQueue = ArrayDeque(CoreTestFixtures.tilesOf("PIZZA"))
        val lex = ThemeModeEngine.buildLexiconFromWords("t", "T", listOf("PIZZA"))
        val rack = ThemeModeEngine.drawPlayableOpeningRack(tinyQueue, rackSize = 10, lexicon = lex, rng = Random(1L))
        assertEquals(5, rack.size)
        assertTrue(tinyQueue.isEmpty())
    }
}
