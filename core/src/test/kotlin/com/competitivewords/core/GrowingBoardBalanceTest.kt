package com.competitivewords.core

import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.GrowingBoardEngine.StageRewardType
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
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

    private fun loadEnglishLexicon(): CompositeLexicon = CoreTestFixtures.bundledEnglishLexicon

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
        // Pre-warm the shared immutable trie once before dispatching parallel trials.
        lexicon.root
        val seeds = listOf(101, 202, 303, 404)

        fun runSoloTrial(aiTier: Int, seed: Int, maxTurns: Int = 75): GrowingBoardEngine.GrowingBoardSession {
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
                // A budget far above the search's real cost (a few ms a turn here), so results depend on
                // the seed, not on how fast the machine running the test is.
                session = GrowingBoardEngine.applyAiTurn(session, 0, lexicon, rng = rng, budgetMs = 60_000L)
                step++
            }
            return session
        }

        data class TrialKey(val tier: Int, val seed: Int)
        val sub9Tiers = listOf(5, 7, 8)
        val allTrials = (sub9Tiers + 10).flatMap { tier -> seeds.map { seed -> TrialKey(tier, seed) } }
        val pool = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(2, 3))
        val trialResults = try {
            val futures = allTrials.associateWith { key ->
                pool.submit(Callable { runSoloTrial(key.tier, key.seed) })
            }
            futures.mapValues { (_, future) -> future.get() }
        } finally {
            pool.shutdown()
        }

        // Test AI below level 9 (levels 5, 7, 8)
        var sub9Wins = 0
        var sub9Total = 0
        val sub9Log = StringBuilder()
        for (tier in sub9Tiers) {
            var tierWins = 0
            var scoreSum = 0
            var stageSum = 0
            for (seed in seeds) {
                val res = trialResults.getValue(TrialKey(tier, seed))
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

        // Test AI level 10
        var lv10Wins = 0
        var lv10ScoreSum = 0
        var lv10StageSum = 0
        for (seed in seeds) {
            val res = trialResults.getValue(TrialKey(10, seed))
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
            "Strong AI (Lv10) should clear the challenge in at least half the trials, got $lv10Wins/${seeds.size} ($summary)",
            lv10Wins * 2 >= seeds.size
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

        // Tick 1 second -> hits 0 -> outer ring decays in-place (7x7 playable -> 5x5 playable)
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = 1)
        assertEquals(7, session.sharedSlot().board.width)
        assertEquals(5, session.sharedSlot().activePlayableSize)
        assertEquals(1, session.sharedSlot().decayedRingInset)
        assertEquals(1, session.decayRingsLost)
        assertEquals(1, session.voidedTilesCount)
        val decayEvent = requireNotNull(session.lastDecayEvent)
        assertEquals(1, decayEvent.fallenTilesCount)
        assertEquals(7, decayEvent.fromSize)
        assertEquals(5, decayEvent.toSize)
        assertEquals(GrowingBoardEngine.DECAY_GRACE_SECONDS, session.decayGraceSecondsRemaining)
        // Fallen outer tile MUST NOT return to the tile bag and MUST be replaced by a BLOCKED tile!
        assertEquals(bagSizeBefore, session.sharedSlot().tileBag.size)
        assertFalse(session.sharedSlot().tileBag.any { it.id == outerTile.id })
        assertNull(session.sharedSlot().board.placedTiles[Coord(0, 0)])
        assertEquals(BonusSquareType.BLOCKED, session.sharedSlot().board.bonusAt(Coord(0, 0)))
        assertTrue(Coord(0, 0) in session.sharedSlot().decayedTileCoords)
        // Inner tile stays in place at (3,3)
        assertEquals(innerTile, session.sharedSlot().board.placedTiles[Coord(3, 3)]?.tile)

        // If the ring later reappears via expansion, empty squares reopen while decayed tile stays BLOCKED!
        val regrown = GrowingBoardEngine.expandBoardRing(session.sharedSlot().board, newStageIndex = 4)
        assertEquals(9, regrown.width)
        assertNull("Fallen tile must remain unusable/gone when board expands", regrown.placedTiles[Coord(1, 1)])
        assertEquals(BonusSquareType.BLOCKED, regrown.bonusAt(Coord(1, 1)))
        assertEquals(innerTile, regrown.placedTiles[Coord(4, 4)]?.tile)
    }

    @Test
    fun hardModeDecayBelowFiveByFiveReplacesOuterRingWithBlockedTilesWithoutCrashing() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-hard-5x5-decay",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            lexicon = lexicon,
            rng = Random(99)
        )
        assertEquals(5, session.sharedSlot().board.width)
        assertEquals(5, session.sharedSlot().activePlayableSize)

        // Place a tile on the 5x5 outer edge (0,2) and center (2,2)
        val edgeTile = Tile(id = 9101, symbol = "Q", points = 10)
        val centerTile = Tile(id = 9102, symbol = "A", points = 1)
        val seededBoard = session.sharedSlot().board.copy(
            placedTiles = mapOf(
                Coord(0, 2) to PlacedTile(Coord(0, 2), edgeTile, 1),
                Coord(2, 2) to PlacedTile(Coord(2, 2), centerTile, 1)
            )
        )
        session = session.copy(
            slots = mapOf(
                GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = seededBoard)
            ),
            decaySecondsRemaining = 1
        )

        // Decay 1: 5x5 playable -> 3x3 playable center (must NOT crash!)
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = 1)
        assertEquals(5, session.sharedSlot().board.width)
        assertEquals(3, session.sharedSlot().activePlayableSize)
        assertEquals(1, session.sharedSlot().decayedRingInset)
        assertEquals(1, session.decayRingsLost)
        assertEquals(1, session.voidedTilesCount)
        assertNull(session.sharedSlot().board.placedTiles[Coord(0, 2)])
        assertEquals(BonusSquareType.BLOCKED, session.sharedSlot().board.bonusAt(Coord(0, 2)))
        assertEquals(BonusSquareType.BLOCKED, session.sharedSlot().board.bonusAt(Coord(4, 4)))
        assertEquals(centerTile, session.sharedSlot().board.placedTiles[Coord(2, 2)]?.tile)
        assertEquals(3, session.lastDecayEvent?.toSize)
        assertFalse(session.lastDecayEvent?.collapsed ?: true)
        assertEquals(GrowingBoardEngine.DECAY_GRACE_SECONDS, session.decayGraceSecondsRemaining)
        assertEquals(GrowingBoardEngine.DECAY_RESET_SECONDS, session.decaySecondsRemaining)

        // Post-decay grace pause absorbs DECAY_GRACE_SECONDS before the countdown resumes
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = GrowingBoardEngine.DECAY_GRACE_SECONDS)
        assertEquals(0, session.decayGraceSecondsRemaining)
        assertEquals(GrowingBoardEngine.DECAY_RESET_SECONDS, session.decaySecondsRemaining)

        // Decay 2 from 3x3 playable -> collapses cleanly without crashing, replacing remaining tiles with BLOCKED
        session = session.copy(decaySecondsRemaining = 1)
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = 1)
        assertTrue(session.isFinished)
        assertEquals(0, session.sharedSlot().activePlayableSize)
        assertTrue(session.sharedSlot().board.placedTiles.isEmpty())
        assertEquals(BonusSquareType.BLOCKED, session.sharedSlot().board.bonusAt(Coord(2, 2)))
        assertEquals(2, session.voidedTilesCount)
        assertEquals(true, session.lastDecayEvent?.collapsed)
        assertEquals(0, session.decayGraceSecondsRemaining)
    }

    @Test
    fun cooperativeModeSharesBoardAndTogglesShowAllRacks() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN, aiTier = 9),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN, aiTier = 9)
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
        assertTrue(frames[0].board.placedTiles.isEmpty())
        assertEquals("Final replay frame must match the shared board", slot.board.placedTiles, frames.last().board.placedTiles)
        val playFrames = frames.drop(1)
        for ((k, frame) in playFrames.withIndex()) {
            val turn = frame.turnNumber
            assertEquals(
                "Frame ${k + 1} must hold exactly the tiles placed by turn $turn",
                slot.board.placedTiles.filterValues { it.placedOnTurn <= turn }.keys,
                frame.board.placedTiles.keys
            )
            if (k > 0) assertTrue(frame.board.placedTiles.keys.containsAll(playFrames[k - 1].board.placedTiles.keys))
        }
        // Replay frames are drawn on the final (expanded) board, so early tiles appear at their shifted coordinates.
        assertEquals(slot.board.width, frames[1].board.width)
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
                val largerSeat = 1 - smallerSeat
                val largerView = GrowingBoardEngine.boardMaskedForSeat(session, largerSeat)
                if (!masked.placedTiles.containsKey(Coord(0, 0)) && session.unlockedSizeForSeat(largerSeat) >= largerView.width) {
                    assertEquals(BonusSquareType.BLOCKED, masked.bonusAt(Coord(0, 0)))
                    assertNotEquals(
                        "The same outer square stays open for the seat that expanded",
                        BonusSquareType.BLOCKED,
                        largerView.bonusAt(Coord(0, 0))
                    )
                    verifiedOuterRingBlockedForSmallerPlayer = true
                }
            }
            steps++
        }

        // Seed 314 (Pro vs Novice) deterministically makes one seat expand while the other stays behind.
        assertTrue("Competitive boundaries must diverge for this seed", sawDivergentBoundaries)
        assertTrue("Outer ring must be blocked for trailing player", verifiedOuterRingBlockedForSmallerPlayer)
    }

    @Test
    fun hardModeDecayTimeGainCapsAndDiminishesAtHigherStages() {
        assertEquals(120, GrowingBoardEngine.MAX_DECAY_SECONDS)
        assertEquals(25, GrowingBoardEngine.MAX_PLAY_DECAY_GAIN_SECONDS)

        // Stage 0: 1.0 pts/sec, capped at 25s
        assertEquals(15, GrowingBoardEngine.computePlayDecayTimeGain(score = 15, stageIndex = 0))
        assertEquals(25, GrowingBoardEngine.computePlayDecayTimeGain(score = 80, stageIndex = 0))

        // Stage 6: 1.35 pts/sec -> 20 pts gives floor(20 / 1.35) = 14s
        val stage6Gain = GrowingBoardEngine.computePlayDecayTimeGain(score = 20, stageIndex = 6)
        assertTrue("Stage 6 gain ($stage6Gain) should be lower than Stage 0 (20)", stage6Gain in 10..16)

        // Stage 12: 1.70 pts/sec -> diminishes further while always awarding >= 1s for positive score
        val stage12Gain = GrowingBoardEngine.computePlayDecayTimeGain(score = 20, stageIndex = 12)
        assertTrue("Stage 12 gain ($stage12Gain) should be lower than Stage 6 ($stage6Gain)", stage12Gain < stage6Gain)
        assertEquals(1, GrowingBoardEngine.computePlayDecayTimeGain(score = 1, stageIndex = 30))
        assertEquals(0, GrowingBoardEngine.computePlayDecayTimeGain(score = 0, stageIndex = 0))
    }

    @Test
    fun hardModeEdgeSaveExpansionBonusAndSwapBreatherWorkTogether() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-hard-bonuses",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            lexicon = lexicon,
            rng = Random(123)
        )

        // Swap breather anti-farm: swapping 3+ tiles on first consecutive swap adds +5s; 2nd consecutive swap does NOT
        session = session.copy(decaySecondsRemaining = 30)
        val threeTiles = session.activeRack().take(3).map { it.id }
        session = requireNotNull(
            GrowingBoardEngine.applySwap(session, 0, threeTiles, lexicon, rng = Random(123))
        ).first
        assertEquals(
            30 + GrowingBoardEngine.SWAP_DECAY_BREATHER_SECONDS,
            session.decaySecondsRemaining
        )
        // Second consecutive swap must not farm another +5s
        val nextThree = session.activeRack().take(3).map { it.id }
        session = requireNotNull(
            GrowingBoardEngine.applySwap(session, 0, nextThree, lexicon, rng = Random(123))
        ).first
        assertEquals(
            30 + GrowingBoardEngine.SWAP_DECAY_BREATHER_SECONDS,
            session.decaySecondsRemaining
        )

        // Place a word that touches the outer edge of the 5x5 board (x=0..2, y=2 -> "CAT" spanning center (2,2) to edge (0,2))
        // and set starting score just below Stage 1 threshold so this play triggers BOARD_SIZE expansion too!
        val cTile = Tile(id = 8001, symbol = "C", points = 3)
        val aTile = Tile(id = 8002, symbol = "A", points = 1)
        val tTile = Tile(id = 8003, symbol = "T", points = 1)
        val extraTiles = listOf(
            Tile(id = 8004, symbol = "E", points = 1),
            Tile(id = 8005, symbol = "R", points = 1),
            Tile(id = 8006, symbol = "S", points = 1),
            Tile(id = 8007, symbol = "N", points = 1)
        )
        val stage1Threshold = session.effectiveThreshold(GrowingBoardEngine.STAGES[1])
        session = session.copy(
            racks = mapOf(0 to listOf(cTile, aTile, tTile) + extraTiles),
            scores = mapOf(0 to (stage1Threshold - 1)),
            decaySecondsRemaining = 20,
            decayGraceSecondsRemaining = 3
        )
        val placements = listOf(
            TilePlacementInput(Coord(0, 2), cTile.id),
            TilePlacementInput(Coord(1, 2), aTile.id),
            TilePlacementInput(Coord(2, 2), tTile.id)
        )
        val preview = GrowingBoardEngine.previewPlay(session, 0, placements, lexicon)
        assertTrue("Expected CAT on row 2 touching edge to be valid, got $preview", preview is MatchEngine.MovePreviewResult.Valid)
        val validPreview = preview as MatchEngine.MovePreviewResult.Valid

        val afterPlay = requireNotNull(
            GrowingBoardEngine.applyPlay(session, 0, placements, lexicon, rng = Random(123))
        ).first
        val bonus = requireNotNull(afterPlay.lastPlayBonus)
        assertEquals(GrowingBoardEngine.EDGE_SAVE_SCORE_BONUS, bonus.edgeSaveScore)
        assertEquals(GrowingBoardEngine.EDGE_SAVE_DECAY_BONUS_SECONDS, bonus.edgeSaveSeconds)
        assertEquals(GrowingBoardEngine.BOARD_EXPANSION_DECAY_BONUS_SECONDS, bonus.expansionBonusSeconds)
        assertEquals("Playing a word clears active decay grace pause", 0, afterPlay.decayGraceSecondsRemaining)
        assertEquals("Board should have expanded from 5x5 to 7x7", 7, afterPlay.sharedSlot().board.width)

        val expectedScoreDelta = validPreview.totalScore
        assertEquals((stage1Threshold - 1) + expectedScoreDelta, afterPlay.scores[0])
        val expectedTimeGain = GrowingBoardEngine.computePlayDecayTimeGain(expectedScoreDelta, stageIndex = 0) +
            GrowingBoardEngine.EDGE_SAVE_DECAY_BONUS_SECONDS +
            GrowingBoardEngine.BOARD_EXPANSION_DECAY_BONUS_SECONDS
        assertEquals(
            (20 + expectedTimeGain).coerceAtMost(GrowingBoardEngine.MAX_DECAY_SECONDS),
            afterPlay.decaySecondsRemaining
        )
    }

    @Test
    fun openingRacksGuaranteeVowelAndConsonantBalance() {
        val lexicon = loadEnglishLexicon()
        val vowels = setOf("A", "E", "I", "O", "U")
        val seats = listOf(
            PlayerSeat(0, "p1", "One", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Two", PlayerKind.HUMAN)
        )
        for (seed in 1..20) {
            val session = GrowingBoardEngine.startSession(
                sessionId = "gb-rack-$seed",
                mode = GrowingBoardMode.COOPERATIVE,
                baseRuleset = Ruleset.classic(),
                seats = seats,
                lexicon = lexicon,
                rng = Random(seed * 997)
            )
            for (seat in seats) {
                val rack = session.racks[seat.seatIndex].orEmpty()
                assertEquals(7, rack.size)
                val vowelCount = rack.count { it.isBlank || it.symbol.uppercase() in vowels }
                val consonantCount = rack.count { it.isBlank || it.symbol.uppercase() !in vowels }
                assertTrue("Seed $seed seat ${seat.seatIndex} must have >=2 vowels, got $vowelCount ($rack)", vowelCount >= 2)
                assertTrue("Seed $seed seat ${seat.seatIndex} must have >=2 consonants, got $consonantCount ($rack)", consonantCount >= 2)
            }
        }
    }

    @Test
    fun cooperativeScalesThresholdsAndRefillsByTeamSize() {
        val stage1 = GrowingBoardEngine.STAGES[1] // BOARD_SIZE
        val stage2 = GrowingBoardEngine.STAGES[2] // TILES
        assertEquals(stage1.scoreThreshold, GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.SOLO, 1))
        assertEquals(stage1.scoreThreshold, GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.COMPETITIVE, 4))

        val coop2 = GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.COOPERATIVE, 2)
        val coop3 = GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.COOPERATIVE, 3)
        val coop4 = GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.COOPERATIVE, 4)
        assertTrue("2p coop threshold ($coop2) > solo (${stage1.scoreThreshold})", coop2 > stage1.scoreThreshold)
        assertTrue("3p coop threshold ($coop3) > 2p ($coop2)", coop3 > coop2)
        assertTrue("4p coop threshold ($coop4) > 3p ($coop3)", coop4 > coop3)

        val baseRefill = stage2.bagTilesAdded
        assertEquals(baseRefill, GrowingBoardEngine.effectiveTileRefillCount(baseRefill, GrowingBoardMode.SOLO, 1))
        assertEquals(baseRefill + 4, GrowingBoardEngine.effectiveTileRefillCount(baseRefill, GrowingBoardMode.COOPERATIVE, 2))
        assertEquals(baseRefill + 12, GrowingBoardEngine.effectiveTileRefillCount(baseRefill, GrowingBoardMode.COOPERATIVE, 4))
    }

    @Test
    fun competitiveUnderdogEdgeBonusRewardsTrailingPlayerOnOwnBoundary() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Leader", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Underdog", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-underdog",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(7)
        )

        // Expand shared board to 9x9 (Leader at stage 3 -> 9x9, Underdog still at stage 0 -> 5x5 -> 2 rings behind!)
        var bigBoard = GrowingBoardEngine.expandBoardRing(session.sharedSlot().board, newStageIndex = 1)
        bigBoard = GrowingBoardEngine.expandBoardRing(bigBoard, newStageIndex = 3)
        assertEquals(9, bigBoard.width)

        val cTile = Tile(id = 7001, symbol = "C", points = 3)
        val aTile = Tile(id = 7002, symbol = "A", points = 1)
        val tTile = Tile(id = 7003, symbol = "T", points = 1)
        val extra = listOf(
            Tile(id = 7004, symbol = "E", points = 1),
            Tile(id = 7005, symbol = "R", points = 1),
            Tile(id = 7006, symbol = "S", points = 1),
            Tile(id = 7007, symbol = "N", points = 1)
        )
        session = session.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = bigBoard, stageIndex = 3)),
            playerStages = mapOf(0 to 3, 1 to 0),
            activeSeatIndex = 1,
            racks = mapOf(
                0 to session.racks[0].orEmpty(),
                1 to listOf(cTile, aTile, tTile) + extra
            )
        )

        assertEquals(9, session.unlockedSizeForSeat(0))
        assertEquals(5, session.unlockedSizeForSeat(1))
        assertEquals(2, GrowingBoardEngine.competitiveRingsBehindLeader(session, 1))
        assertEquals(0, GrowingBoardEngine.competitiveRingsBehindLeader(session, 0))

        // On a 9x9 board, Underdog's 5x5 window spans coords 2..6 (center = 4,4). Coord(2,4) is on their outer ring!
        assertTrue(GrowingBoardEngine.isCoordOnSeatOuterRing(9, 5, Coord(2, 4)))
        assertFalse(GrowingBoardEngine.isCoordOnSeatOuterRing(9, 5, Coord(4, 4)))

        val placements = listOf(
            TilePlacementInput(Coord(2, 4), cTile.id),
            TilePlacementInput(Coord(3, 4), aTile.id),
            TilePlacementInput(Coord(4, 4), tTile.id)
        )
        val after = requireNotNull(
            GrowingBoardEngine.applyPlay(session, 1, placements, lexicon, rng = Random(7))
        ).first
        val bonus = requireNotNull(after.lastPlayBonus)
        assertEquals(2 * GrowingBoardEngine.UNDERDOG_BONUS_PER_RING, bonus.underdogScore)
    }

    @Test
    fun lateGameSymmetricBlockingPillarsAppearStartingAt17x17() {
        var board = GrowingBoardEngine.createInitialFiveByFiveBoard()
        var stage = 1
        // Expand 5 -> 7 -> 9 -> 11 -> 13 -> 15: no blocking pillars yet
        while (board.width < 15) {
            board = GrowingBoardEngine.expandBoardRing(board, newStageIndex = stage)
            stage += 2
            val blockedCount = board.bonusSquares.values.count { it == BonusSquareType.BLOCKED }
            assertEquals("No pillars expected at ${board.width}x${board.width}", 0, blockedCount)
        }
        assertEquals(15, board.width)

        // Expand 15 -> 17: exactly 4 rotational-symmetric BLOCKED pillars on the new outer ring
        board = GrowingBoardEngine.expandBoardRing(board, newStageIndex = stage)
        assertEquals(17, board.width)
        val blockedCoords = board.bonusSquares.filterValues { it == BonusSquareType.BLOCKED }.keys
        assertEquals("Expected 4 symmetric blocking pillars on 17x17", 4, blockedCoords.size)
        val last = board.width - 1
        for (c in blockedCoords) {
            // Every pillar must sit on the outer ring and have its 90-degree rotation also present
            assertTrue("Pillar $c must be on outer ring", c.x == 0 || c.x == last || c.y == 0 || c.y == last)
            val rotated = Coord(last - c.y, c.x)
            assertTrue("Pillar $c must have 90-degree partner $rotated", rotated in blockedCoords)
        }
        // Corners and midpoints must remain non-blocked bonus squares
        assertNotEquals(BonusSquareType.BLOCKED, board.bonusAt(Coord(0, 0)))
        assertNotEquals(BonusSquareType.BLOCKED, board.bonusAt(Coord(8, 0)))
    }

    @Test
    fun swapBreatherAntiFarmAndPerSeatMultiplayerSwapLimitsWork() {
        val lexicon = loadEnglishLexicon()
        assertFalse(GrowingBoardEngine.swapQualifiesForDecayBreather(seatConsecutiveSwaps = 0, swappedCount = 1, bagSize = 10))
        assertFalse(GrowingBoardEngine.swapQualifiesForDecayBreather(seatConsecutiveSwaps = 0, swappedCount = 2, bagSize = 10))
        assertTrue(GrowingBoardEngine.swapQualifiesForDecayBreather(seatConsecutiveSwaps = 0, swappedCount = 3, bagSize = 10))
        assertFalse(GrowingBoardEngine.swapQualifiesForDecayBreather(seatConsecutiveSwaps = 1, swappedCount = 4, bagSize = 10))
        assertTrue(GrowingBoardEngine.swapQualifiesForDecayBreather(seatConsecutiveSwaps = 0, swappedCount = 2, bagSize = 2))

        // In 3-player Co-op, Seat 0 and Seat 1 swapping must NOT lock Seat 2 out of swapping
        val seats = listOf(
            PlayerSeat(0, "p1", "A", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "B", PlayerKind.HUMAN),
            PlayerSeat(2, "p3", "C", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-per-seat-swap",
            mode = GrowingBoardMode.COOPERATIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(44)
        )
        session = requireNotNull(
            GrowingBoardEngine.applySwap(session, 0, listOf(session.racks[0]!!.first().id), lexicon, Random(44))
        ).first
        assertEquals(1, session.activeSeatIndex)
        session = requireNotNull(
            GrowingBoardEngine.applySwap(session, 1, listOf(session.racks[1]!!.first().id), lexicon, Random(44))
        ).first
        assertEquals(2, session.activeSeatIndex)
        assertTrue("Seat 2 should still be able to swap after seats 0 and 1 swapped", GrowingBoardEngine.canSeatSwap(session, 2))
        val afterSeat2Swap = GrowingBoardEngine.applySwap(session, 2, listOf(session.racks[2]!!.first().id), lexicon, Random(44))
        assertNotNull("Seat 2 swap must succeed", afterSeat2Swap)
        assertEquals(1, afterSeat2Swap!!.first.sharedSlot().consecutiveSwapsForSeat(2))
    }

    @Test
    fun fullSpan5x5BonusAndHardModeWordLengthTimeBonusApply() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-full-span",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            lexicon = lexicon,
            rng = Random(55)
        )
        // Play 5-letter "WATER" across row 2 of 5x5 board (0,2..4,2)
        val letters = listOf("W" to 4, "A" to 1, "T" to 1, "E" to 1, "R" to 1, "S" to 1, "N" to 1)
        val tiles = letters.mapIndexed { idx, (sym, pts) -> Tile(id = 6001 + idx, symbol = sym, points = pts) }
        session = session.copy(
            racks = mapOf(0 to tiles),
            decaySecondsRemaining = 25
        )
        val placements = (0 until 5).map { i -> TilePlacementInput(Coord(i, 2), tiles[i].id) }
        val preview = GrowingBoardEngine.previewPlay(session, 0, placements, lexicon)
        assertTrue("Expected WATER full-span play to be valid, got $preview", preview is MatchEngine.MovePreviewResult.Valid)

        val (after, _) = requireNotNull(GrowingBoardEngine.applyPlay(session, 0, placements, lexicon, Random(55)))
        val bonus = requireNotNull(after.lastPlayBonus)
        assertEquals(GrowingBoardEngine.FIVE_BY_FIVE_FULL_SPAN_SCORE_BONUS, bonus.fullSpanScore)
        assertEquals(GrowingBoardEngine.WORD_LENGTH_TIME_BONUS_5, bonus.wordLengthSeconds)
        assertEquals(GrowingBoardEngine.EDGE_SAVE_SCORE_BONUS, bonus.edgeSaveScore)
    }

    @Test
    fun competitiveCatchUpScalingAndFrontierUnlockBonusWork() {
        val lexicon = loadEnglishLexicon()
        assertEquals(10, GrowingBoardEngine.effectiveCompetitiveCatchUpTiles(20, seatCount = 2))
        assertEquals(6, GrowingBoardEngine.effectiveCompetitiveCatchUpTiles(20, seatCount = 3))
        assertEquals(5, GrowingBoardEngine.effectiveCompetitiveCatchUpTiles(20, seatCount = 4))

        val seats = listOf(
            PlayerSeat(0, "p1", "Leader", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Trailer", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-frontier",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(88)
        )
        // Expand shared board to 7x7 and have the leader already claim 2 corners of the 7x7 ring + center anchor 'A'
        val expanded7 = GrowingBoardEngine.expandBoardRing(session.sharedSlot().board, newStageIndex = 1)
        val claimedBoard = expanded7.copy(
            placedTiles = mapOf(
                Coord(0, 0) to PlacedTile(Coord(0, 0), Tile(9501, "S", 1), 1),
                Coord(6, 0) to PlacedTile(Coord(6, 0), Tile(9502, "A", 1), 1),
                Coord(3, 3) to PlacedTile(Coord(3, 3), Tile(9503, "A", 1), 1)
            )
        )
        assertEquals(2, GrowingBoardEngine.countClaimedCornersOnRing(claimedBoard, unlockedSize = 7))

        val cTile = Tile(id = 7501, symbol = "C", points = 3)
        val tTile = Tile(id = 7503, symbol = "T", points = 1)
        val extra = listOf(
            Tile(id = 7504, symbol = "E", points = 1),
            Tile(id = 7505, symbol = "R", points = 1),
            Tile(id = 7506, symbol = "S", points = 1),
            Tile(id = 7507, symbol = "N", points = 1),
            Tile(id = 7508, symbol = "O", points = 1)
        )
        val stage1Thresh = GrowingBoardEngine.STAGES[1].scoreThreshold
        session = session.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = claimedBoard, stageIndex = 1)),
            playerStages = mapOf(0 to 1, 1 to 0),
            scores = mapOf(0 to stage1Thresh + 20, 1 to stage1Thresh - 2),
            activeSeatIndex = 1,
            racks = mapOf(
                0 to session.racks[0].orEmpty(),
                1 to listOf(cTile, tTile) + extra
            )
        )
        // Trailer plays C + T around center anchor 'A' at (3,3) to form CAT inside their 5x5 window (1..5)
        val placements = listOf(
            TilePlacementInput(Coord(2, 3), cTile.id),
            TilePlacementInput(Coord(4, 3), tTile.id)
        )
        val (after, rec) = requireNotNull(GrowingBoardEngine.applyPlay(session, 1, placements, lexicon, Random(88)))
        val bonus = requireNotNull(after.lastPlayBonus)
        assertEquals(GrowingBoardEngine.FRONTIER_UNLOCK_BONUS, bonus.frontierBonusScore)
        assertEquals(1, after.stageIndexForSeat(1))
        assertEquals((stage1Thresh - 2) + rec.scoreDelta, after.scores[1])
    }

    @Test
    fun decayRecoveryDiscountAndLargeBoardResetScalingWork() {
        val stage5 = GrowingBoardEngine.STAGES[5] // BOARD_SIZE 11x11
        val stage4 = GrowingBoardEngine.STAGES[4] // TILES
        val normalThreshold = GrowingBoardEngine.effectiveStageThreshold(stage5, GrowingBoardMode.SOLO, 1, decayedRingInset = 0)
        val recoveryThreshold = GrowingBoardEngine.effectiveStageThreshold(stage5, GrowingBoardMode.SOLO, 1, decayedRingInset = 1)
        assertTrue("Recovery threshold ($recoveryThreshold) should be < normal ($normalThreshold)", recoveryThreshold < normalThreshold)
        assertTrue("Recovery threshold ($recoveryThreshold) must remain > previous stage (${stage4.scoreThreshold})", recoveryThreshold > stage4.scoreThreshold)
        // TILES stage does not get discounted
        assertEquals(
            GrowingBoardEngine.effectiveStageThreshold(stage4, GrowingBoardMode.SOLO, 1, decayedRingInset = 0),
            GrowingBoardEngine.effectiveStageThreshold(stage4, GrowingBoardMode.SOLO, 1, decayedRingInset = 1)
        )

        // Large-board decay reset timer scaling
        assertEquals(30, GrowingBoardEngine.decayResetSecondsForSize(15))
        assertEquals(32, GrowingBoardEngine.decayResetSecondsForSize(17))
        assertEquals(34, GrowingBoardEngine.decayResetSecondsForSize(19))
        assertEquals(36, GrowingBoardEngine.decayResetSecondsForSize(21))
        assertEquals(42, GrowingBoardEngine.decayResetSecondsForSize(35))
    }

    @Test
    fun lateGameSoftCapQuadLettersGuaranteedBlanksAndSmartRefillPityWork() {
        // 1. Late-game stepDelta soft cap <= 360
        val stages = GrowingBoardEngine.STAGES
        for (i in 1 until stages.size) {
            val delta = stages[i].scoreThreshold - stages[i - 1].scoreThreshold
            assertTrue("Stage $i delta ($delta) should be capped at ${GrowingBoardEngine.LATE_GAME_STEP_DELTA_CAP}", delta <= GrowingBoardEngine.LATE_GAME_STEP_DELTA_CAP)
        }

        // 2. Quad-Letter (4L) squares appear on 21x21 outer ring midpoints
        var board = GrowingBoardEngine.createInitialFiveByFiveBoard()
        var stage = 1
        while (board.width < 21) {
            board = GrowingBoardEngine.expandBoardRing(board, newStageIndex = stage)
            stage += 2
        }
        assertEquals(21, board.width)
        val quadCount = board.bonusSquares.values.count { it == BonusSquareType.QUADRUPLE_LETTER }
        assertEquals("Expected 4 symmetric 4L squares on 21x21 outer ring", 4, quadCount)
        assertEquals(BonusSquareType.QUADRUPLE_LETTER, board.bonusAt(Coord(10, 0)))

        // 3. Alternating late-game TILES refills guarantee a blank tile
        assertFalse(GrowingBoardEngine.shouldGuaranteeBlankOnRefill(10))
        assertTrue(GrowingBoardEngine.shouldGuaranteeBlankOnRefill(12))
        assertFalse(GrowingBoardEngine.shouldGuaranteeBlankOnRefill(14))
        assertTrue(GrowingBoardEngine.shouldGuaranteeBlankOnRefill(16))

        // 4. Smart refill vowel/consonant pity nudges skewed bags back toward ~40% vowels
        val dist = com.competitivewords.core.tiles.LanguageRegistry.mergeLanguages(listOf("en"), false)
        val vowelsSet = setOf("A", "E", "I", "O", "U")
        fun vowels(tiles: List<Tile>) = tiles.count { !it.isBlank && it.symbol.uppercase() in vowelsSet }

        // Guaranteed-blank refills are checked on their own.
        val (blankRefill, _) = GrowingBoardEngine.generateBalancedRefillBatch(
            distribution = dist,
            count = 20,
            startTileId = 50,
            existingBag = emptyList(),
            guaranteeBlank = true,
            rng = Random(2026)
        )
        assertEquals(20, blankRefill.size)
        assertTrue("Guaranteed blank must be present", blankRefill.any { it.isBlank })

        // Only the existing bag differs between these two refills: same seed, count and blank setting.
        val consonantHeavyBag = (1..20).map { Tile(id = it, symbol = "T", points = 1) }
        val (vowelRefill, _) = GrowingBoardEngine.generateBalancedRefillBatch(
            distribution = dist,
            count = 20,
            startTileId = 100,
            existingBag = consonantHeavyBag,
            guaranteeBlank = false,
            rng = Random(2026)
        )
        assertEquals(20, vowelRefill.size)
        val vowelsInConsonantPity = vowels(vowelRefill)

        val vowelHeavyBag = (1..20).map { Tile(id = it, symbol = "A", points = 1) }
        val (consonantRefill, _) = GrowingBoardEngine.generateBalancedRefillBatch(
            distribution = dist,
            count = 20,
            startTileId = 100,
            existingBag = vowelHeavyBag,
            guaranteeBlank = false,
            rng = Random(2026)
        )
        assertEquals(20, consonantRefill.size)
        val vowelsInVowelPity = vowels(consonantRefill)
        assertTrue(
            "Consonant-heavy bag refill ($vowelsInConsonantPity vowels) should add more vowels than vowel-heavy bag refill ($vowelsInVowelPity vowels)",
            vowelsInConsonantPity > vowelsInVowelPity
        )
    }

    @Test
    fun cooperativeRejectsAiBotsAndGrantsHandoffGraceOnHumanTurnSwitch() {
        val lexicon = loadEnglishLexicon()
        val mixedSeats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bot 1", PlayerKind.AI, aiTier = 6)
        )
        var rejected = false
        try {
            GrowingBoardEngine.startSession(
                sessionId = "gb-coop-bot-reject",
                mode = GrowingBoardMode.COOPERATIVE,
                baseRuleset = Ruleset.classic(),
                seats = mixedSeats,
                lexicon = lexicon,
                rng = Random(11)
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("Cooperative Growing Board must reject AI bot seats", rejected)

        // Two human Co-op players in Hard Mode do NOT auto-countdown — timed handoffs pause until manually unpaused
        val humanSeats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-coop-handoff",
            mode = GrowingBoardMode.COOPERATIVE,
            baseRuleset = Ruleset.classic(),
            seats = humanSeats,
            hardModeDecay = true,
            lexicon = lexicon,
            rng = Random(12)
        )
        val firstTileId = session.racks[0]!!.first().id
        val (afterSwap, _) = requireNotNull(
            GrowingBoardEngine.applySwap(session, 0, listOf(firstTileId), lexicon, Random(12))
        )
        assertEquals(1, afterSwap.activeSeatIndex)
        assertEquals(
            "Timed Co-op handoffs rely on manual unpause rather than an automatic grace countdown",
            0,
            afterSwap.decayGraceSecondsRemaining
        )
    }

    @Test
    fun competitiveHardModeUsesIndependentDecayTimersPersonalBoundariesAndAiThinkTime() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Human", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bot Lv8", PlayerKind.AI, aiTier = 8)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-comp-indep",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            lexicon = lexicon,
            rng = Random(31)
        )
        assertEquals(GrowingBoardEngine.INITIAL_DECAY_SECONDS, session.decaySecondsForSeat(0))
        assertEquals(GrowingBoardEngine.INITIAL_DECAY_SECONDS, session.decaySecondsForSeat(1))

        // Ticking 10s on Seat 0's turn ONLY drains Seat 0's timer, leaving Seat 1 untouched
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = 10)
        assertEquals(GrowingBoardEngine.INITIAL_DECAY_SECONDS - 10, session.decaySecondsForSeat(0))
        assertEquals(GrowingBoardEngine.INITIAL_DECAY_SECONDS, session.decaySecondsForSeat(1))

        // Forcing Seat 0's timer to 0 decays ONLY Seat 0's personal boundary (5 -> 3), leaving Seat 1 at 5x5!
        session = session.copy(
            decaySecondsRemaining = 1,
            seatDecaySeconds = session.seatDecaySeconds + (0 to 1)
        )
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = 1)
        assertEquals(1, session.decayRingsLostForSeat(0))
        assertEquals(0, session.decayRingsLostForSeat(1))
        assertEquals(3, session.unlockedSizeForSeat(0))
        assertEquals(5, session.unlockedSizeForSeat(1))
        assertEquals(GrowingBoardEngine.DECAY_GRACE_SECONDS, session.decayGraceSecondsForSeat(0))
        assertEquals(0, session.decayGraceSecondsForSeat(1))

        // Verify AI simulated think time deduction formula decreases smoothly with higher AI tier
        assertTrue(GrowingBoardEngine.aiSimulatedThinkSeconds(1) > GrowingBoardEngine.aiSimulatedThinkSeconds(12))
        assertTrue(GrowingBoardEngine.aiSimulatedThinkSeconds(12) >= 7)

        // Give AI (Seat 1) the turn with 15s left; AI think deduction (9s at Lv8) must apply before play/swap
        val aiTurnSession = session.copy(
            activeSeatIndex = 1,
            decaySecondsRemaining = 15,
            seatDecaySeconds = session.seatDecaySeconds + (1 to 15),
            racks = session.racks + (1 to listOf(
                Tile(9901, "Q", 10), Tile(9902, "Q", 10), Tile(9903, "Q", 10),
                Tile(9904, "Q", 10), Tile(9905, "Q", 10), Tile(9906, "Q", 10), Tile(9907, "Q", 10)
            ))
        )
        val afterAi = GrowingBoardEngine.applyAiTurn(aiTurnSession, 1, lexicon, rng = Random(31), budgetMs = 150L)
        assertTrue(
            "AI turn in Competitive Hard Mode must deduct simulated think time from AI's own clock",
            afterAi.decaySecondsForSeat(1) < 15
        )
    }

    @Test
    fun nonEnglishLanguageThresholdScalingStaysBoundedAndEnglishIsExact() {
        val enDist = com.competitivewords.core.tiles.LanguageRegistry.mergeLanguages(listOf("en"), false)
        assertEquals(1.0, GrowingBoardEngine.languageThresholdMultiplier(enDist), 0.0001)

        // High-point custom distribution clamps at LANGUAGE_SCALE_MAX (1.15)
        val highPtDist = TileDistribution(
            specs = listOf(
                TileSpec(symbol = "A", count = 50, points = 5),
                TileSpec(symbol = "B", count = 50, points = 5),
                TileSpec(symbol = "", count = 2, points = 0, isBlank = true)
            )
        )
        assertEquals(GrowingBoardEngine.LANGUAGE_SCALE_MAX, GrowingBoardEngine.languageThresholdMultiplier(highPtDist), 0.0001)

        // Low-point custom distribution clamps at LANGUAGE_SCALE_MIN (0.88)
        val lowPtDist = TileDistribution(
            specs = listOf(
                TileSpec(symbol = "A", count = 50, points = 1),
                TileSpec(symbol = "B", count = 50, points = 1),
                TileSpec(symbol = "", count = 2, points = 0, isBlank = true)
            )
        )
        assertEquals(GrowingBoardEngine.LANGUAGE_SCALE_MIN, GrowingBoardEngine.languageThresholdMultiplier(lowPtDist), 0.0001)

        // Effective stage threshold scales proportionally with languageScale
        val stage1 = GrowingBoardEngine.STAGES[1]
        val baseT = GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.SOLO, 1, languageScale = 1.0)
        val hiT = GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.SOLO, 1, languageScale = 1.15)
        val loT = GrowingBoardEngine.effectiveStageThreshold(stage1, GrowingBoardMode.SOLO, 1, languageScale = 0.88)
        assertTrue("Higher-point language threshold ($hiT) > English ($baseT)", hiT > baseT)
        assertTrue("Lower-point language threshold ($loT) < English ($baseT)", loT < baseT)
    }

    @Test
    fun competitiveEndgameSubtractsCappedUnplayedRackPenalty() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-endgame-pen",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(66)
        )
        // Fill every square except (0,0), empty the bag, and give Alice 12 pts in rack & Bob 40 pts in rack (capped at 20)
        val fullTiles = LinkedHashMap<Coord, PlacedTile>()
        val board = session.sharedSlot().board
        var tid = 5000
        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                val c = Coord(x, y)
                if (c != Coord(0, 0)) {
                    fullTiles[c] = PlacedTile(c, Tile(tid++, "Q", 10), 1)
                }
            }
        }
        val lockedBoard = board.copy(placedTiles = fullTiles)
        val aliceRack = listOf(Tile(6101, "Z", 10), Tile(6102, "A", 1), Tile(6103, "E", 1)) // 12 pts
        val bobRack = listOf(Tile(6201, "Q", 10), Tile(6202, "Z", 10), Tile(6203, "J", 8), Tile(6204, "X", 8), Tile(6205, "K", 5)) // 41 pts -> capped 20
        val oneTileBag = listOf(Tile(6301, "Q", 10))
        session = session.copy(
            scores = mapOf(0 to 50, 1 to 50),
            racks = mapOf(0 to aliceRack, 1 to bobRack),
            slots = mapOf(
                GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(
                    board = lockedBoard,
                    tileBag = oneTileBag,
                    seatConsecutiveSwaps = mapOf(0 to 1, 1 to GrowingBoardEngine.MAX_CONSECUTIVE_SWAPS)
                )
            )
        )
        // Alice takes her 2nd consecutive swap -> neither player has legal words or remaining swaps -> match finishes!
        val (finished, _) = requireNotNull(
            GrowingBoardEngine.applySwap(session, 0, listOf(aliceRack.first().id), lexicon, Random(66))
        )
        assertTrue("Match must finish when no legal moves or swaps remain", finished.isFinished)
        val bobPenalty = finished.endgameRackPenalties[1] ?: 0
        assertEquals(GrowingBoardEngine.COMPETITIVE_ENDGAME_RACK_PENALTY_CAP, bobPenalty)
        assertEquals(50 - GrowingBoardEngine.COMPETITIVE_ENDGAME_RACK_PENALTY_CAP, finished.scores[1])
        val alicePenalty = finished.endgameRackPenalties[0] ?: 0
        assertTrue("Alice penalty ($alicePenalty) must be positive and <= cap", alicePenalty in 1..GrowingBoardEngine.COMPETITIVE_ENDGAME_RACK_PENALTY_CAP)
        assertEquals(50 - alicePenalty, finished.scores[0])
    }

    @Test
    fun stealTheBlankIsEnabledAndWorksInGrowingBoard() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-steal-blank",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            lexicon = lexicon,
            rng = Random(91)
        )
        assertTrue("Steal the Blank must be enabled in Growing Board", session.ruleset.allowStealBlank)

        // Seed board with "CAT" on row 2 where 'A' at (2,2) is a played blank tile
        val blankA = Tile(id = 8801, symbol = "", points = 0, isBlank = true, assignedBlankSymbol = "A")
        val seededBoard = session.sharedSlot().board.copy(
            placedTiles = mapOf(
                Coord(1, 2) to PlacedTile(Coord(1, 2), Tile(8800, "C", 3), 1),
                Coord(2, 2) to PlacedTile(Coord(2, 2), blankA, 1),
                Coord(3, 2) to PlacedTile(Coord(3, 2), Tile(8802, "T", 1), 1)
            )
        )
        val realA = Tile(id = 8901, symbol = "A", points = 1)
        val tTile = Tile(id = 8902, symbol = "T", points = 1)
        val rack = listOf(
            realA, tTile,
            Tile(8903, "E", 1), Tile(8904, "R", 1), Tile(8905, "S", 1), Tile(8906, "N", 1), Tile(8907, "O", 1)
        )
        session = session.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = seededBoard)),
            racks = mapOf(0 to rack)
        )

        // Steal the blank 'A' at (2,2) using realA, then immediately play the stolen blank as 'O' at (2,1) + 'T' at (2,3) -> "OAT" vertically!
        val exchanges = listOf(BlankExchange(boardCoord = Coord(2, 2), rackTileId = realA.id))
        val placements = listOf(
            TilePlacementInput(Coord(2, 1), blankA.id, assignedBlankSymbol = "O"),
            TilePlacementInput(Coord(2, 3), tTile.id)
        )
        val preview = GrowingBoardEngine.previewPlay(session, 0, placements, lexicon, blankExchanges = exchanges)
        assertTrue("Expected Steal-the-Blank play OAT to be valid, got $preview", preview is MatchEngine.MovePreviewResult.Valid)

        val (after, _) = requireNotNull(
            GrowingBoardEngine.applyPlay(session, 0, placements, lexicon, rng = Random(91), blankExchanges = exchanges)
        )
        // Board at (2,2) must now hold the real non-blank 'A' tile, and (2,1) holds the stolen blank assigned 'O'
        assertEquals(realA.id, after.sharedSlot().board.tileAt(Coord(2, 2))?.tile?.id)
        assertFalse(after.sharedSlot().board.tileAt(Coord(2, 2))!!.tile.isBlank)
        assertEquals(blankA.id, after.sharedSlot().board.tileAt(Coord(2, 1))?.tile?.id)
        assertEquals("O", after.sharedSlot().board.tileAt(Coord(2, 1))?.tile?.assignedBlankSymbol)
    }

    @Test
    fun aSeatStaysEligibleWhenTheLegalMoveSearchCannotFinish() {
        // No word in this lexicon can be formed, so a finished search proves there is no play.
        val single = LexiconLoader.loadFromStream("none", "en", "None", "QQQQQQQQQQ".byteInputStream())
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = false)
        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-inconclusive",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            lexicon = CoreTestFixtures.bundledEnglishLexicon,
            rng = Random(7)
        )
        val finished = CoreTestFixtures.withUnboundedAiSearch {
            GrowingBoardEngine.hasAnyLegalWordPlay(session, 0, lexicon)
        }
        assertFalse("A completed search with no word proves there is no play", finished)

        // A clock that jumps a second per reading stops every search before it can conclude.
        val previousClock = com.competitivewords.core.ai.AiPlayerEngine.searchClockNs
        val ticks = java.util.concurrent.atomic.AtomicLong()
        com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = { ticks.addAndGet(1_000_000_000L) }
        val inconclusive = try {
            GrowingBoardEngine.hasAnyLegalWordPlay(session, 0, lexicon)
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previousClock
        }
        assertTrue("An unfinished search must not skip the seat or end the game", inconclusive)
    }

    @Test
    fun aStuckSeatThatCannotSwapIsPassedOnceALongerSearchFindsNoPlay() {
        val single = LexiconLoader.loadFromStream("none", "en", "None", "QQQQQQQQQQ".byteInputStream())
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = false)
        val started = GrowingBoardEngine.startSession(
            sessionId = "gb-stuck",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            lexicon = CoreTestFixtures.bundledEnglishLexicon,
            rng = Random(7)
        )
        // An empty bag means the seat cannot swap, so only a word play could keep it on turn.
        val session = started.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to started.sharedSlot().copy(tileBag = emptyList()))
        )
        assertFalse(GrowingBoardEngine.canSeatSwap(session, 0))

        val previousClock = com.competitivewords.core.ai.AiPlayerEngine.searchClockNs
        val ticks = java.util.concurrent.atomic.AtomicLong()
        com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = { ticks.addAndGet(1_000_000_000L) }
        val stillUnknown = try {
            GrowingBoardEngine.recheckActiveSeatWithoutMoves(session, lexicon)
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previousClock
        }
        assertNull("An inconclusive recheck keeps the seat on turn", stillUnknown)

        val advanced = CoreTestFixtures.withUnboundedAiSearch {
            GrowingBoardEngine.recheckActiveSeatWithoutMoves(session, lexicon)
        }
        assertNotNull("A finished search with no play must move the game on", advanced)
        assertTrue("The only seat has no play or swap, so the game ends", advanced!!.isFinished || advanced.sharedSlot().isFinished)
        assertTrue("Moving the turn on advances the turn number, so peers accept it", advanced.turnNumber > session.turnNumber)
    }

    @Test
    fun aSeatProvenStuckIsNotPickedAgainByALaterInconclusiveSearch() {
        val single = LexiconLoader.loadFromStream("none", "en", "None", "QQQQQQQQQQ".byteInputStream())
        val lexicon = CompositeLexicon(listOf(single), splitDigraphs = false)
        val started = GrowingBoardEngine.startSession(
            sessionId = "gb-stuck-proven",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = listOf(PlayerSeat(0, "p1", "Tester", PlayerKind.HUMAN)),
            lexicon = CoreTestFixtures.bundledEnglishLexicon,
            rng = Random(7)
        )
        val session = started.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to started.sharedSlot().copy(tileBag = emptyList()))
        )
        val previousClock = com.competitivewords.core.ai.AiPlayerEngine.searchClockNs
        // Count how many clock reads the conclusive recheck search itself makes.
        val reads = java.util.concurrent.atomic.AtomicLong()
        val recheckReads = try {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = { reads.incrementAndGet(); 0L }
            com.competitivewords.core.ai.AiPlayerEngine.searchLegalPlay(
                GrowingBoardEngine.asSyntheticMatchState(session, 0), 0, lexicon,
                com.competitivewords.core.tiles.LanguageRegistry.mergeLanguages(
                    languageCodes = session.ruleset.languageCodes, splitDigraphs = false
                ).nonBlankSymbols,
                60_000L
            )
            reads.get()
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previousClock
        }
        // The recheck finishes normally; every later search runs out of time at once.
        val calls = java.util.concurrent.atomic.AtomicLong()
        val result = try {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = {
                val n = calls.incrementAndGet()
                if (n <= recheckReads) 0L else n * 1_000_000_000_000L
            }
            GrowingBoardEngine.recheckActiveSeatWithoutMoves(session, lexicon)
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previousClock
        }
        assertNotNull("A proven no-play recheck must move the game on", result)
        assertTrue(
            "The proven-stuck seat must not be chosen again by an inconclusive search",
            result!!.isFinished || result.sharedSlot().isFinished
        )
    }

    @Test
    fun chaseHardModeDecaysOutwardFromCenterShiftsStartZoneAndCollapses() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Runner", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-chase-solo",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            hardModeDecay = true,
            decayStyle = GrowingBoardEngine.DecayStyle.CHASE,
            lexicon = lexicon,
            rng = Random(42)
        )

        assertTrue(session.hardModeDecay)
        assertTrue(session.isChaseDecay)
        assertEquals(GrowingBoardEngine.DecayStyle.CHASE, session.effectiveDecayStyle)
        assertEquals("solo_chase", session.slotKey)
        assertEquals(0, session.sharedSlot().decayedCenterRadius)
        assertEquals(0, session.sharedSlot().decayedCenterSize)
        assertEquals(setOf(Coord(2, 2)), GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 0))

        // 1st Chase decay tick: center (2,2) becomes BLOCKED (1x1 void), startZone shifts to 3x3 ring so Turn 1 stays legal
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = GrowingBoardEngine.INITIAL_DECAY_SECONDS)
        assertFalse(session.isFinished)
        assertEquals(1, session.sharedSlot().decayedCenterRadius)
        assertEquals(1, session.sharedSlot().decayedCenterSize)
        assertTrue(session.sharedSlot().board.isBlocked(Coord(2, 2)))
        assertFalse(session.sharedSlot().board.isBlocked(Coord(1, 1)))
        assertEquals(true, session.lastDecayEvent?.isChase)
        assertEquals(0, session.lastDecayEvent?.fromSize)
        assertEquals(1, session.lastDecayEvent?.toSize)
        assertEquals(false, session.lastDecayEvent?.collapsed)
        assertEquals(8, GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 0).size)
        assertTrue(session.sharedSlot().board.startZone.contains(Coord(1, 1)))

        // Place a legal opening word on the unblocked 3x3 ring (row 1: "AT" at (1,1)-(2,1))
        val aTile = Tile(9101, "A", 1)
        val tTile = Tile(9102, "T", 1)
        val seededForPlay = session.copy(
            racks = mapOf(0 to listOf(aTile, tTile, Tile(9103, "E", 1), Tile(9104, "R", 1), Tile(9105, "S", 1), Tile(9106, "N", 1), Tile(9107, "O", 1)))
        )
        val playRes = GrowingBoardEngine.applyPlay(
            session = seededForPlay,
            seatIndex = 0,
            placements = listOf(TilePlacementInput(Coord(1, 1), aTile.id), TilePlacementInput(Coord(2, 1), tTile.id)),
            lexicon = lexicon,
            rng = Random(42)
        )
        assertNotNull("Opening play on unblocked ring around decayed center must succeed", playRes)
        var afterPlay = playRes!!.first
        // Touching the Chase danger ring grants the Edge Save bonus (+3 pts, +4s)
        assertEquals(GrowingBoardEngine.EDGE_SAVE_SCORE_BONUS, afterPlay.lastPlayBonus?.edgeSaveScore)
        assertEquals(GrowingBoardEngine.EDGE_SAVE_DECAY_BONUS_SECONDS, afterPlay.lastPlayBonus?.edgeSaveSeconds)

        // 2nd Chase decay tick: 3x3 ring decays, voiding both tiles of "AT" and leaving the 5x5 outer perimeter playable
        val drain2 = afterPlay.decaySecondsRemaining + afterPlay.decayGraceSecondsRemaining
        afterPlay = GrowingBoardEngine.tickDecayTimer(afterPlay, lexicon, elapsedSeconds = drain2)
        assertFalse(afterPlay.isFinished)
        assertEquals(2, afterPlay.sharedSlot().decayedCenterRadius)
        assertEquals(3, afterPlay.sharedSlot().decayedCenterSize)
        assertEquals(2, afterPlay.voidedTilesCount)
        assertEquals(2, afterPlay.lastDecayEvent?.fallenTilesCount)
        assertTrue(afterPlay.sharedSlot().board.isBlocked(Coord(1, 1)))
        assertTrue(afterPlay.sharedSlot().board.isBlocked(Coord(2, 1)))
        assertFalse(afterPlay.sharedSlot().board.isBlocked(Coord(0, 0)))
        assertEquals(16, GrowingBoardEngine.outerActiveRingCoordsForSeat(afterPlay, 0).size)

        // 3rd Chase decay tick: void swallows the 5x5 outer perimeter -> match collapses!
        val drain3 = afterPlay.decaySecondsRemaining + afterPlay.decayGraceSecondsRemaining
        val collapsed = GrowingBoardEngine.tickDecayTimer(afterPlay, lexicon, elapsedSeconds = drain3)
        assertTrue(collapsed.isFinished)
        assertEquals(0, collapsed.sharedSlot().activePlayableSize)
        assertEquals(true, collapsed.lastDecayEvent?.collapsed)
        assertEquals(true, collapsed.lastDecayEvent?.isChase)
    }

    @Test
    fun chaseHardModeExpansionOutrunsCenterVoidAndPreservesCenterRadius() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(PlayerSeat(0, "p1", "Runner", PlayerKind.HUMAN))
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-chase-expand",
            mode = GrowingBoardMode.SOLO,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            decayStyle = GrowingBoardEngine.DecayStyle.CHASE,
            lexicon = lexicon,
            rng = Random(77)
        )
        // Seed "CAT" across center row 2, decay center (2,2), then score past Stage 2 (7x7 board expansion)
        val seededBoard = session.sharedSlot().board.copy(
            placedTiles = mapOf(
                Coord(1, 2) to PlacedTile(Coord(1, 2), Tile(8101, "C", 3), 1),
                Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(8102, "A", 1), 1),
                Coord(3, 2) to PlacedTile(Coord(3, 2), Tile(8103, "T", 1), 1)
            )
        )
        session = session.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = seededBoard))
        )
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = GrowingBoardEngine.INITIAL_DECAY_SECONDS)
        assertEquals(1, session.sharedSlot().decayedCenterRadius)
        assertEquals(1, session.voidedTilesCount)
        assertTrue(session.sharedSlot().board.isBlocked(Coord(2, 2)))

        // Give score just below Stage 2 (7x7 BOARD_SIZE) so playing "AT" at (1,1)-(2,1) triggers outward expansion!
        val stage2Threshold = session.effectiveThreshold(GrowingBoardEngine.STAGES[2], 0)
        val aTile = Tile(8201, "A", 1)
        val rTile = Tile(8202, "R", 1)
        session = session.copy(
            scores = mapOf(0 to (stage2Threshold - 2).coerceAtLeast(0)),
            racks = mapOf(0 to listOf(aTile, rTile, Tile(8203, "E", 1), Tile(8204, "S", 1), Tile(8205, "T", 1), Tile(8206, "N", 1), Tile(8207, "O", 1)))
        )
        // Play 'A' at (1,1) connecting vertically to 'C' at (1,2) -> wait, "AC" isn't valid; play 'O' at (1,1) -> "OC"? Let's play 'A' at (3,1) -> "AT" vertically with 'T' at (3,2)!
        val (expanded, _) = requireNotNull(
            GrowingBoardEngine.applyPlay(
                session = session,
                seatIndex = 0,
                placements = listOf(TilePlacementInput(Coord(3, 1), aTile.id)),
                lexicon = lexicon,
                rng = Random(77)
            )
        )
        assertEquals("Chase expansion must grow physical board outward to 7x7", 7, expanded.sharedSlot().board.width)
        assertEquals(7, expanded.sharedSlot().activePlayableSize)
        assertEquals("Center void radius must stay at 1 after outward expansion", 1, expanded.sharedSlot().decayedCenterRadius)
        assertTrue("Shifted center (3,3) must remain BLOCKED", expanded.sharedSlot().board.isBlocked(Coord(3, 3)))
        assertEquals(
            "Next Chase danger ring on expanded 7x7 board must be the 8 squares around (3,3)",
            GrowingBoardEngine.centerRingCoords(7, 1),
            GrowingBoardEngine.outerActiveRingCoordsForSeat(expanded, 0)
        )
    }

    @Test
    fun chaseCompetitiveHardModeIsolatesPerSeatCenterDecay() {
        val lexicon = loadEnglishLexicon()
        val seats = listOf(
            PlayerSeat(0, "p1", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p2", "Bob", PlayerKind.HUMAN)
        )
        var session = GrowingBoardEngine.startSession(
            sessionId = "gb-chase-comp",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = seats,
            decayStyle = GrowingBoardEngine.DecayStyle.CHASE,
            lexicon = lexicon,
            rng = Random(53)
        )
        assertEquals("competitive_chase", session.slotKey)

        // Seed a tile at center (2,2)
        val seededBoard = session.sharedSlot().board.copy(
            placedTiles = mapOf(
                Coord(2, 2) to PlacedTile(Coord(2, 2), Tile(7001, "A", 1), 1),
                Coord(3, 2) to PlacedTile(Coord(3, 2), Tile(7002, "T", 1), 1)
            )
        )
        session = session.copy(
            slots = mapOf(GrowingBoardEngine.SHARED_SLOT_KEY to session.sharedSlot().copy(board = seededBoard))
        )

        // Seat 0 times out -> ONLY Seat 0's personal center void advances to radius 1!
        session = GrowingBoardEngine.tickDecayTimer(session, lexicon, elapsedSeconds = GrowingBoardEngine.INITIAL_DECAY_SECONDS)
        assertEquals(1, session.centerDecayRadiusForSeat(0))
        assertEquals(0, session.centerDecayRadiusForSeat(1))
        assertEquals(5, session.unlockedSizeForSeat(0))
        assertEquals(5, session.unlockedSizeForSeat(1))

        val aliceView = GrowingBoardEngine.boardMaskedForSeat(session, 0)
        val bobView = GrowingBoardEngine.boardMaskedForSeat(session, 1)
        assertTrue("Alice's masked board must block decayed center (2,2)", aliceView.isBlocked(Coord(2, 2)))
        assertNull("Alice cannot attach to tile inside her decayed center", aliceView.tileAt(Coord(2, 2)))
        assertFalse("Bob's masked board must NOT be harmed by Alice's timeout", bobView.isBlocked(Coord(2, 2)))
        assertNotNull("Bob still sees the tile at (2,2)", bobView.tileAt(Coord(2, 2)))
        assertEquals(8, GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 0).size)
        assertEquals(setOf(Coord(2, 2)), GrowingBoardEngine.outerActiveRingCoordsForSeat(session, 1))
    }
}
