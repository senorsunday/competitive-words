package com.competitivewords.core

import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Play-tests and verifies Growing Board balance, expansion mechanics, coordinate shifting,
 * Cooperative show-all-racks toggle, Competitive independent board expansion, and termination
 * when no legal moves remain.
 */
class GrowingBoardBalanceTest {

    private fun loadEnglishLexicon(): CompositeLexicon {
        val candidates = listOf(
            File("app/src/main/assets/lexicons/en-open.lex"),
            File("../app/src/main/assets/lexicons/en-open.lex")
        )
        val file = candidates.firstOrNull { it.exists() }
        val single = if (file != null) {
            val rawBytes = file.readBytes()
            val isGzip = rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte()
            val stream = if (isGzip) java.util.zip.GZIPInputStream(rawBytes.inputStream()) else rawBytes.inputStream()
            stream.use { s ->
                LexiconLoader.loadFromStream("en-test", "en", "English Open", s)
            }
        } else {
            val fallback = listOf(
                "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "BE", "DO", "GO", "NO", "SO", "UP", "WE",
                "CAT", "DOG", "BAT", "RAT", "HAT", "MAT", "SAT", "PAT", "TAP", "TOP", "POT", "COT", "DOT",
                "CAR", "BAR", "TAR", "FAR", "JAR", "ARE", "EAR", "ERA", "ATE", "EAT", "TEA", "SEA", "SET",
                "NET", "TEN", "PEN", "PAN", "PIN", "TIN", "SIN", "WIN", "RUN", "SUN", "FUN", "GUN", "TON",
                "STAR", "RATE", "TARE", "TEAR", "CART", "PART", "TRAP", "ART", "ARTS", "RATS", "TARS",
                "TONE", "NOTE", "BONE", "CONE", "DONE", "GONE", "LONE", "ZONE", "STONE", "STONES", "TONES",
                "WATER", "LATER", "RATED", "TRADE", "TREAD", "GREAT", "GRATE", "BOARD", "GROWN", "GROWS",
                "WORDS", "WORLD", "SCORE", "TILES", "GAMES", "PLAYS", "POINT", "STACK", "TRAIN", "BRAIN",
                "PLANE", "PLANT", "PLATE", "SLATE", "STALE", "LEAST", "STEAL", "TALES", "RAISE", "ARISE"
            )
            LexiconLoader.loadFromStream("en-test", "en", "English Test", fallback.joinToString("\n").byteInputStream())
        }
        return CompositeLexicon(lexicons = listOf(single), splitDigraphs = false)
    }

    @Test
    fun soloModePlaytestReachesMultipleExpansionsAndTerminatesCleanly() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Solo AI", PlayerKind.AI, aiTier = 9))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-solo-test",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(2026)
        )

        assertEquals(7, session.activeSlot().board.width)
        assertEquals(7, session.activeSlot().board.height)
        assertEquals(21, session.activeSlot().tileBag.size) // 28 total - 7 in rack

        var steps = 0
        var expansionsObserved = 0
        val rng = Random(2026)
        while (!session.isFinished && steps < 140) {
            val prevSize = session.activeSlot().board.width
            session = GrowingBoardEngine.applyAiTurn(session, session.activeSeatIndex, lexicon, rng = rng, budgetMs = 250L)
            if (session.activeSlot().board.width > prevSize) {
                expansionsObserved++
                assertNotNull(session.lastExpansionEvent)
                assertTrue(session.lastExpansionEvent!!.tilesAdded > 0)
            }
            steps++
        }

        assertTrue(
            "Solo Growing Board should finish cleanly when out of legal moves (ran $steps steps, score=${session.scores[0]}, size=${session.maxBoardSizeReached()})",
            session.isFinished
        )
        assertTrue(
            "Playtest balance check: skilled Solo run should expand at least 3 times (observed $expansionsObserved, final size ${session.maxBoardSizeReached()}x${session.maxBoardSizeReached()}, score ${session.scores[0]})",
            expansionsObserved >= 3
        )
        assertTrue(
            "Solo run should achieve a rewarding score (got ${session.scores[0]})",
            (session.scores[0] ?: 0) >= 200
        )

        // Verify coordinate shifting kept finalBoard & turnHistory 100% compatible with MatchReplay!
        val slot = session.activeSlot()
        val frames = MatchReplay.buildFrames(slot.board, slot.turnHistory, listOf(0))
        assertEquals(slot.turnHistory.size + 1, frames.size)
        val lastFrame = frames.last()
        assertEquals(slot.board.placedTiles.size, lastFrame.board.placedTiles.size)
        for (rec in slot.turnHistory) {
            for (fw in rec.formedWords) {
                for (c in fw.coords) {
                    assertTrue(c.x in 0 until slot.board.width && c.y in 0 until slot.board.height)
                    assertNotNull("Shifted coord $c must hold a placed tile on final board", slot.board.placedTiles[c])
                }
            }
        }
    }

    @Test
    fun cooperativeModeSharesBoardAndTogglesShowAllRacks() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.AI, aiTier = 7),
            PlayerSeat(1, "p2", "Bob", PlayerKind.AI, aiTier = 7)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-coop-test",
            mode = GrowingBoardMode.COOPERATIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            showAllRacks = false,
            lexicon = lexicon,
            rng = Random(77)
        )

        assertFalse(session.showAllRacks)
        session = GrowingBoardEngine.toggleShowAllRacks(session)
        assertTrue(session.showAllRacks)
        assertEquals("Cooperative shares 1 board slot", 1, session.slots.size)
        assertEquals("Coop starts with 28 + 7*(2-1) - 14 = 21 tiles in bag", 21, session.activeSlot().tileBag.size)

        val rng = Random(77)
        var turns = 0
        while (!session.isFinished && turns < 30) {
            session = GrowingBoardEngine.applyAiTurn(session, session.activeSeatIndex, lexicon, rng = rng, budgetMs = 200L)
            turns++
        }

        assertTrue("Coop team should cross Stage 1 threshold", session.teamScore() >= GrowingBoardEngine.STAGES[1].scoreThreshold)
        assertTrue("Shared board should expand on combined team score", session.activeSlot().board.width >= 9)
    }

    @Test
    fun competitiveModeSharesBoardWithIndividualExpandingBoundaries() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Pro AI", PlayerKind.AI, aiTier = 10),
            PlayerSeat(1, "p2", "Novice AI", PlayerKind.AI, aiTier = 1)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-comp-test",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(314)
        )

        assertEquals("Competitive uses one shared board", 1, session.slots.size)
        assertEquals(7, session.unlockedSizeForSeat(0))
        assertEquals(7, session.unlockedSizeForSeat(1))

        val rng = Random(314)
        var sawDivergentBoundaries = false
        var verifiedOuterRingBlockedForSmallerPlayer = false
        var steps = 0
        while (!session.isFinished && steps < 45) {
            session = GrowingBoardEngine.applyAiTurn(session, session.activeSeatIndex, lexicon, rng = rng, budgetMs = 200L)
            val s0 = session.unlockedSizeForSeat(0)
            val s1 = session.unlockedSizeForSeat(1)
            if (s0 != s1) {
                sawDivergentBoundaries = true
                val smallerSeat = if (s0 < s1) 0 else 1
                val masked = GrowingBoardEngine.boardMaskedForSeat(session, smallerSeat)
                // Corner (0, 0) of the larger shared board must be blocked for the smaller-boundary player
                if (!masked.placedTiles.containsKey(Coord(0, 0))) {
                    assertEquals(BonusSquareType.BLOCKED, masked.bonusAt(Coord(0, 0)))
                    verifiedOuterRingBlockedForSmallerPlayer = true
                }
            }
            steps++
        }

        assertTrue(
            "Competitive players share one board while boundaries expand individually",
            sawDivergentBoundaries || session.unlockedSizeForSeat(0) > 7 || session.unlockedSizeForSeat(1) > 7
        )
        if (sawDivergentBoundaries) {
            assertTrue("Outer ring must be blocked for trailing player", verifiedOuterRingBlockedForSmallerPlayer)
        }
        val historySeats = session.sharedSlot().turnHistory.map { it.seatIndex }.toSet()
        assertTrue("Both players' moves live on the shared board history", historySeats.contains(0) && historySeats.contains(1))
    }

    @Test
    fun expandBoardRingShiftsAllTilesAndPreservesBonuses() {
        val initial = GrowingBoardEngine.createInitialSevenBySevenBoard()
        val tile = Tile(id = 1, symbol = "A", points = 1)
        val withTile = initial.copy(
            placedTiles = mapOf(Coord(3, 3) to PlacedTile(Coord(3, 3), tile, 1))
        )
        val expanded = GrowingBoardEngine.expandBoardRing(withTile, newStageIndex = 1)
        assertEquals(9, expanded.width)
        assertEquals(9, expanded.height)
        assertEquals(1, expanded.placedTiles.size)
        assertEquals(tile, expanded.placedTiles[Coord(4, 4)]?.tile)
        assertEquals(BonusSquareType.DOUBLE_WORD, expanded.bonusSquares[Coord(4, 4)])
        assertEquals(BonusSquareType.TRIPLE_WORD, expanded.bonusSquares[Coord(0, 0)])
        assertEquals(BonusSquareType.TRIPLE_WORD, expanded.bonusSquares[Coord(8, 8)])
    }
}
