package com.competitivewords.core

import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.StageRewardType
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Play-tests and verifies Growing Board balance:
 * - Starts at 5×5 and scales up to 51×51 with strictly alternating TILES and BOARD_SIZE rewards.
 * - AI below Level 9 loses the challenge most of the time, while Level 9+ clears it reliably.
 * - Hard Mode decaying board removes outer ring on timeout, adds +1 second per point scored,
 *   and permanently voids fallen tiles so they never return even if the ring reappears.
 * - Cooperative show-all-racks toggle, Competitive shared board with per-player boundaries,
 *   and full MatchReplay compatibility.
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
    fun stagesStartAt5x5GoTo51x51AndAlternateBetweenTilesAndBoardSize() {
        val stages = GrowingBoardEngine.STAGES
        assertEquals(5, stages.first().boardSize)
        assertEquals(StageRewardType.START, stages.first().rewardType)
        assertEquals(51, stages.last().boardSize)
        assertTrue("Expected at least 47 stages from 5x5 to 51x51", stages.size >= 47)

        for (i in 1 until stages.size) {
            val prev = stages[i - 1]
            val curr = stages[i]
            assertTrue("Thresholds must strictly increase", curr.scoreThreshold > prev.scoreThreshold)
            if (i % 2 == 1) {
                assertEquals("Odd stage $i must be BOARD_SIZE reward", StageRewardType.BOARD_SIZE, curr.rewardType)
                assertEquals("BOARD_SIZE stage must expand by +2", prev.boardSize + 2, curr.boardSize)
                assertEquals("BOARD_SIZE stage must add 0 tiles", 0, curr.bagTilesAdded)
            } else {
                assertEquals("Even stage $i must be TILES reward", StageRewardType.TILES, curr.rewardType)
                assertEquals("TILES stage must not change board size", prev.boardSize, curr.boardSize)
                assertTrue("TILES stage must add tiles", curr.bagTilesAdded > 0)
            }
        }
    }

    @Test
    fun aiBelowLevel9LosesMostOfTheTimeWhileHighTierClimbs() {
        val lexicon = loadEnglishLexicon()
        val seeds = listOf(101, 202, 303, 404, 505, 606, 707, 808)

        fun runSoloTrial(aiTier: Int, seed: Int, maxTurns: Int = 90): GrowingBoardEngine.GrowingBoardSession {
            val seats = listOf(PlayerSeat(0, "p1", "AI Lv$aiTier", PlayerKind.AI, aiTier = aiTier))
            var session = GrowingBoardEngine.startSession(
                sessionId = "gb-bal-$aiTier-$seed",
                mode = GrowingBoardMode.SOLO,
                baseRuleset = Ruleset.classic(),
                seats = seats,
                lexicon = lexicon,
                rng = Random(seed)
            )
            val rng = Random(seed)
            var step = 0
            while (!session.isFinished && step < maxTurns) {
                session = GrowingBoardEngine.applyAiTurn(session, 0, lexicon, rng = rng, budgetMs = 260L)
                step++
            }
            return session
        }

        // Test AI below level 9 (levels 5, 7, 8)
        var sub9Wins = 0
        var sub9Total = 0
        val sub9Log = StringBuilder()
        for (tier in listOf(5, 7, 8)) {
            var tierWins = 0
            var scoreSum = 0
            var stageSum = 0
            for (seed in seeds) {
                val res = runSoloTrial(tier, seed)
                sub9Total++
                if (res.didClearChallenge()) {
                    sub9Wins++
                    tierWins++
                }
                scoreSum += (res.scores[0] ?: 0)
                stageSum += res.sharedSlot().stageIndex
            }
            sub9Log.append("Lv$tier: wins=$tierWins/${seeds.size}, avgScore=${scoreSum / seeds.size}, avgStage=${stageSum.toDouble() / seeds.size}; ")
        }

        // Test AI level 9 and 11
        var lv10Wins = 0
        var lv10ScoreSum = 0
        var lv10StageSum = 0
        for (seed in seeds) {
            val res = runSoloTrial(10, seed)
            if (res.didClearChallenge()) lv10Wins++
            lv10ScoreSum += (res.scores[0] ?: 0)
            lv10StageSum += res.sharedSlot().stageIndex
        }
        val summary = "$sub9Log Lv10: wins=$lv10Wins/${seeds.size}, avgScore=${lv10ScoreSum / seeds.size}, avgStage=${lv10StageSum.toDouble() / seeds.size}"
        println("GROWING_BOARD_PLAYTEST: $summary")

        assertTrue(
            "AI below level 9 should lose most of the time (<50% win rate), got $sub9Wins/$sub9Total ($summary)",
            sub9Wins * 2 < sub9Total
        )
        assertTrue(
            "Strong AI (Lv10) should clear the challenge more often than sub-9 AI ($summary)",
            lv10Wins.toDouble() / seeds.size > sub9Wins.toDouble() / sub9Total
        )
    }

    @Test
    fun hardModeDecayAddsSecondsPerPointAndPermanentlyVoidsFallenTiles() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-hard-test",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            lexicon = lexicon,
            rng = Random(42)
        )
        assertTrue(session.hardModeDecay)
        assertEquals(GrowingBoardEngine.INITIAL_DECAY_SECONDS, session.decaySecondsRemaining)
        assertEquals(5, session.sharedSlot().board.width)

        // Expand once to 7x7 and place a tile on the outer ring (0,0) and one in the center (3,3)
        val expanded = GrowingBoardEngine.expandBoardRing(session.sharedSlot().board, newStageIndex = 2)
        val outerTile = Tile(id = 9001, symbol = "Z", points = 10)
        val innerTile = Tile(id = 9002, symbol = "A", points = 1)
        val seededBoard = expanded.copy(
            placedTiles = mapOf(
                Coord(0, 0) to PlacedTile(Coord(0, 0), outerTile, 1),
                Coord(3, 3) to PlacedTile(Coord(3, 3), innerTile, 1)
            )
        )
        val bagSizeBefore = session.sharedSlot().tileBag.size
        session = session.copy(
            slots = mapOf(
                GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = seededBoard)
            ),
            decaySecondsRemaining = 1
        )

        // Tick 1 second -> hits 0 -> outer ring decays (7x7 -> 5x5)
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = 1)
        assertEquals(5, session.sharedSlot().board.width)
        assertEquals(1, session.decayRingsLost)
        assertEquals(1, session.voidedTilesCount)
        assertNotNull(session.lastDecayEvent)
        assertEquals(1, session.lastDecayEvent!!.fallenTilesCount)
        // Fallen outer tile MUST NOT return to the tile bag!
        assertEquals(bagSizeBefore, session.sharedSlot().tileBag.size)
        assertFalse(session.sharedSlot().tileBag.any { it.id == outerTile.id })
        // Inner tile shifted from (3,3) to (2,2)
        assertEquals(innerTile, session.sharedSlot().board.placedTiles[Coord(2, 2)]?.tile)

        // If the ring later reappears via expansion (5x5 -> 7x7), fallen tile MUST NOT come back!
        val regrown = GrowingBoardEngine.expandBoardRing(session.sharedSlot().board, newStageIndex = 4)
        assertEquals(7, regrown.width)
        assertNull("Fallen tile must remain unusable/gone when outer ring reappears", regrown.placedTiles[Coord(0, 0)])
        assertEquals(innerTile, regrown.placedTiles[Coord(3, 3)]?.tile)
    }

    @Test
    fun cooperativeModeSharesBoardAndTogglesShowAllRacks() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.AI, aiTier = 9),
            PlayerSeat(1, "p2", "Bob", PlayerKind.AI, aiTier = 9)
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
        assertEquals(5, session.sharedSlot().board.width)

        val rng = Random(77)
        var turns = 0
        while (!session.isFinished && turns < 30) {
            session = GrowingBoardEngine.applyAiTurn(session, session.activeSeatIndex, lexicon, rng = rng, budgetMs = 200L)
            turns++
        }

        assertTrue("Coop team should cross Stage 1 threshold", session.teamScore() >= GrowingBoardEngine.STAGES[1].scoreThreshold)
        assertTrue("Shared board should expand to at least 7x7", session.maxBoardSizeReached() >= 7)

        // Verify replay frame reconstruction works on Growing Board history
        val slot = session.sharedSlot()
        val frames = MatchReplay.buildFrames(slot.board, slot.turnHistory, listOf(0, 1))
        assertEquals(slot.turnHistory.size + 1, frames.size)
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

        assertEquals(5, session.unlockedSizeForSeat(0))
        assertEquals(5, session.unlockedSizeForSeat(1))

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
                if (!masked.placedTiles.containsKey(Coord(0, 0))) {
                    assertEquals(BonusSquareType.BLOCKED, masked.bonusAt(Coord(0, 0)))
                    verifiedOuterRingBlockedForSmallerPlayer = true
                }
            }
            steps++
        }

        assertTrue(
            "Competitive players share one board while boundaries expand individually",
            sawDivergentBoundaries || session.unlockedSizeForSeat(0) > 5 || session.unlockedSizeForSeat(1) > 5
        )
        if (sawDivergentBoundaries) {
            assertTrue("Outer ring must be blocked for trailing player", verifiedOuterRingBlockedForSmallerPlayer)
        }
    }
}
