package com.competitivewords.core

import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.FreeForAllEngine.BotPhase
import com.competitivewords.core.engine.FreeForAllEngine.EventKind
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * Verifies real-time Free-for-All (No Turns) mechanics and critical AI balance guarantees:
 * 1. Bot play delay strictly scales with word length, tiles placed, AI skill tier, and bot count.
 * 2. Spot-taken reconsideration delay scales with canceled plan complexity & directness.
 * 3. When a human takes a bot's planned spot (or invalidates its cross-word), the bot immediately
 *    drops its plan, enters RECONSIDERING, and waits extra time before scanning again.
 * 4. True turnless simultaneous play: human can play back-to-back words without waiting for bots,
 *    bots commit plays on their own clocks, and MatchReplay reconstructs the full history.
 * 5. Optional Growing Board Free-for-All expands smoothly and shifts bots' planned coords (+1, +1).
 */
class FreeForAllEngineTest {

    private fun loadTestLexicon(): CompositeLexicon = CoreTestFixtures.bundledEnglishLexicon

    @Test
    fun playDelayScalesStrictlyWithWordLengthTilesPlacedTierAndBotCount() {
        for (tier in listOf(1, 6, 12)) {
            val d2 = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 2, tilesPlaced = 2, botCount = 1, applyJitter = false)
            val d4 = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 4, tilesPlaced = 3, botCount = 1, applyJitter = false)
            val d6 = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 6, tilesPlaced = 5, botCount = 1, applyJitter = false)
            val d7 = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 7, tilesPlaced = 7, botCount = 1, applyJitter = false)

            assertTrue("Tier $tier: 4-letter ($d4) must take longer than 2-letter ($d2)", d4 > d2)
            assertTrue("Tier $tier: 6-letter ($d6) must take longer than 4-letter ($d4)", d6 > d4)
            assertTrue("Tier $tier: 7-letter bingo ($d7) must take longer than 6-letter ($d6)", d7 > d6)
            // Long-word extra kicks in cleanly at 6+ letters
            val d5Same = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 5, tilesPlaced = 5, botCount = 1, applyJitter = false)
            val d6Same = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 6, tilesPlaced = 5, botCount = 1, applyJitter = false)
            assertTrue(
                "6-letter word should include LONG_WORD_EXTRA_PER_LETTER_MS above 5-letter word",
                (d6Same - d5Same) >= FreeForAllEngine.LONG_WORD_EXTRA_PER_LETTER_MS
            )
            // Same six-letter word, more tiles placed: placing each tile must cost time on its own.
            val d6Few = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 6, tilesPlaced = 2, botCount = 1, applyJitter = false)
            val d6Many = FreeForAllEngine.computePlayDelayMs(tier, wordLength = 6, tilesPlaced = 6, botCount = 1, applyJitter = false)
            assertTrue("Tier $tier: placing 6 tiles ($d6Many) must take longer than 2 ($d6Few)", d6Many > d6Few)
        }

        // Higher AI tier plays faster than lower AI tier for the same word
        val lv1 = FreeForAllEngine.computePlayDelayMs(1, wordLength = 5, tilesPlaced = 4, botCount = 1, applyJitter = false)
        val lv6 = FreeForAllEngine.computePlayDelayMs(6, wordLength = 5, tilesPlaced = 4, botCount = 1, applyJitter = false)
        val lv12 = FreeForAllEngine.computePlayDelayMs(12, wordLength = 5, tilesPlaced = 4, botCount = 1, applyJitter = false)
        assertTrue("Lv1 ($lv1) > Lv6 ($lv6) > Lv12 ($lv12)", lv1 > lv6 && lv6 > lv12)

        // Multi-bot pace scaling slows individual bots when 2 or 3 bots play simultaneously
        val oneBot = FreeForAllEngine.computePlayDelayMs(6, wordLength = 4, tilesPlaced = 3, botCount = 1, applyJitter = false)
        val twoBots = FreeForAllEngine.computePlayDelayMs(6, wordLength = 4, tilesPlaced = 3, botCount = 2, applyJitter = false)
        val threeBots = FreeForAllEngine.computePlayDelayMs(6, wordLength = 4, tilesPlaced = 3, botCount = 3, applyJitter = false)
        assertTrue("1 bot ($oneBot) < 2 bots ($twoBots) < 3 bots ($threeBots)", oneBot < twoBots && twoBots < threeBots)
    }

    @Test
    fun reconsiderDelayScalesWithCanceledPlanComplexityDirectnessAndTier() {
        val directSmall = FreeForAllEngine.computeReconsiderDelayMs(6, plannedTilesCount = 2, directCollision = true, botCount = 1, applyJitter = false)
        val directLarge = FreeForAllEngine.computeReconsiderDelayMs(6, plannedTilesCount = 6, directCollision = true, botCount = 1, applyJitter = false)
        val indirectSmall = FreeForAllEngine.computeReconsiderDelayMs(6, plannedTilesCount = 2, directCollision = false, botCount = 1, applyJitter = false)
        val lv1Direct = FreeForAllEngine.computeReconsiderDelayMs(1, plannedTilesCount = 4, directCollision = true, botCount = 1, applyJitter = false)
        val lv12Direct = FreeForAllEngine.computeReconsiderDelayMs(12, plannedTilesCount = 4, directCollision = true, botCount = 1, applyJitter = false)

        assertTrue("Larger canceled plan ($directLarge) must add more rethink time than small ($directSmall)", directLarge > directSmall)
        assertTrue("Direct square collision ($directSmall) hurts more than indirect invalidation ($indirectSmall)", directSmall > indirectSmall)
        assertTrue("Lv1 ($lv1Direct) rethinks slower than Lv12 ($lv12Direct)", lv1Direct > lv12Direct)
        assertTrue("Even Lv12 reconsideration enforces a meaningful >= 1.2s pause", lv12Direct >= 1_200L)
    }

    @Test
    fun takingBotsPlannedSpotForcesImmediateReconsiderationWithExtraDelay() {
        val lexicon = loadTestLexicon()
        val rng = Random(42)
        var session = FreeForAllEngine.startSession(
            sessionId = "ffa-reconsider-test",
            baseRuleset = Ruleset.classic(),
            humanName = "Tester",
            botCount = 1,
            aiTier = 8,
            growingBoard = false,
            boardSizeOverride = 11,
            rng = rng
        )
        // Give both human and bot clean racks that can play on center (5,5)
        val humanRack = listOf(
            Tile(9001, "C", 3), Tile(9002, "A", 1), Tile(9003, "T", 1),
            Tile(9004, "S", 1), Tile(9005, "E", 1), Tile(9006, "R", 1), Tile(9007, "N", 1)
        )
        val botRack = listOf(
            Tile(9101, "R", 1), Tile(9102, "A", 1), Tile(9103, "T", 1),
            Tile(9104, "E", 1), Tile(9105, "S", 1), Tile(9106, "T", 1), Tile(9107, "O", 1)
        )
        session = session.copy(racks = mapOf(0 to humanRack, 1 to botRack))

        // Tick just enough for Bot 1's initial SCANNING timer to expire and enter PLACING
        val initialScanMs = session.botStates[1]!!.remainingDelayMs
        val afterScan = FreeForAllEngine.tick(session, deltaMs = initialScanMs, lexicon = lexicon, rng = rng, aiSearchBudgetMs = 400L)
        session = afterScan.session
        val botAfterScan = session.botStates[1]!!
        assertEquals("Bot should now be in PLACING phase after scanning", BotPhase.PLACING, botAfterScan.phase)
        assertTrue("Bot must have concrete planned placements covering center (5,5)", botAfterScan.plannedPlacements.any { it.coord == Coord(5, 5) })
        assertTrue("Bot must wait a word-length-scaled delay >= 1500ms before committing", botAfterScan.remainingDelayMs >= 1_500L)

        // Before the bot finishes placing, the human steals center (5,5) by playing "CAT" across (4,5)-(6,5)!
        val humanPlay = listOf(
            TilePlacementInput(Coord(4, 5), 9001),
            TilePlacementInput(Coord(5, 5), 9002),
            TilePlacementInput(Coord(6, 5), 9003)
        )
        val afterHuman = requireNotNull(
            FreeForAllEngine.applyHumanPlay(session, humanPlay, lexicon, rng = rng)
        )
        val botAfterCollision = afterHuman.session.botStates[1]!!
        assertTrue("Bot 1 must be reported in botsForcedToReconsider", 1 in afterHuman.botsForcedToReconsider)
        assertEquals("Bot must immediately switch to RECONSIDERING when its spot is taken", BotPhase.RECONSIDERING, botAfterCollision.phase)
        assertTrue("Canceled plan placements must be cleared", botAfterCollision.plannedPlacements.isEmpty())
        assertEquals("Reconsider counter must increment to 1", 1, botAfterCollision.reconsiderCount)
        assertTrue(
            "Bot must wait meaningful reconsideration delay (>= 1200ms) before scanning again",
            botAfterCollision.remainingDelayMs >= 1_200L
        )
        assertTrue(
            "Live event feed should announce BOT_RECONSIDERING",
            afterHuman.session.recentEvents.any { it.kind == EventKind.BOT_RECONSIDERING && it.seatIndex == 1 }
        )

        // Ticking 500ms while reconsidering must NOT let the bot place or scan yet!
        val midRethink = FreeForAllEngine.tick(afterHuman.session, deltaMs = 500L, lexicon = lexicon, rng = rng)
        assertEquals(BotPhase.RECONSIDERING, midRethink.session.botStates[1]!!.phase)
        assertTrue(midRethink.botsCommittedPlay.isEmpty())
    }

    @Test
    fun humanCanPlayConsecutivelyWithoutTurnsWhileBotsPlaySimultaneouslyAndReplayWorks() {
        val lexicon = loadTestLexicon()
        val rng = Random(77)
        var session = FreeForAllEngine.startSession(
            sessionId = "ffa-turnless-test",
            baseRuleset = Ruleset.classic(),
            humanName = "Speedster",
            botCount = 2,
            aiTier = 9,
            growingBoard = false,
            boardSizeOverride = 11,
            rng = rng
        )
        val humanRack = listOf(
            Tile(9201, "C", 3), Tile(9202, "A", 1), Tile(9203, "T", 1),
            Tile(9204, "O", 1), Tile(9205, "T", 1), Tile(9206, "S", 1), Tile(9207, "E", 1)
        )
        session = session.copy(racks = session.racks + (0 to humanRack))

        // Play #1 by human: "CAT" horizontally at (4,5)-(6,5)
        val play1 = requireNotNull(
            FreeForAllEngine.applyHumanPlay(
                session,
                listOf(
                    TilePlacementInput(Coord(4, 5), 9201),
                    TilePlacementInput(Coord(5, 5), 9202),
                    TilePlacementInput(Coord(6, 5), 9203)
                ),
                lexicon,
                rng = rng
            )
        )
        session = play1.session
        assertEquals(1, session.turnHistory.size)
        assertEquals(0, session.turnHistory.last().seatIndex)

        // Immediately play #2 by human (no waiting for any bot turn!): "OAT" vertically through 'A' at (5,5)
        val play2 = requireNotNull(
            FreeForAllEngine.applyHumanPlay(
                session,
                listOf(
                    TilePlacementInput(Coord(5, 4), 9204),
                    TilePlacementInput(Coord(5, 6), 9205)
                ),
                lexicon,
                rng = rng
            )
        )
        session = play2.session
        assertEquals("Human must be able to play back-to-back words without turns", 2, session.turnHistory.size)
        assertEquals(0, session.turnHistory[0].seatIndex)
        assertEquals(0, session.turnHistory[1].seatIndex)

        // Now advance real-time simulation in 500ms steps until at least one bot commits a word
        var botPlayed = false
        var steps = 0
        while (!botPlayed && steps < 60 && !session.isFinished) {
            val tickRes = FreeForAllEngine.tick(session, deltaMs = 500L, lexicon = lexicon, rng = rng, aiSearchBudgetMs = 250L)
            session = tickRes.session
            if (tickRes.botsCommittedPlay.isNotEmpty()) botPlayed = true
            steps++
        }
        assertTrue("At least one bot should commit a real-time word within 30s simulated time", botPlayed)
        assertTrue("Turn history should record both human and bot plays", session.turnHistory.any { it.seatIndex > 0 })

        // Verify full MatchReplay frame reconstruction works cleanly on Free-for-All history
        val finished = FreeForAllEngine.finishSession(session, "Test complete")
        val playTurns = finished.turnHistory.filter { it.action is TurnAction.PlayWords }
        val frames = MatchReplay.buildFrames(
            finalBoard = finished.board,
            playRecords = playTurns,
            seatIndices = finished.seats.map { it.seatIndex }
        )
        assertEquals(playTurns.size + 1, frames.size)
        assertTrue("Opening frame must be empty", frames[0].board.placedTiles.isEmpty())
        val catCoords = setOf(Coord(4, 5), Coord(5, 5), Coord(6, 5))
        assertEquals(catCoords, frames[1].board.placedTiles.keys)
        assertEquals("CAT", catCoords.sortedBy { it.x }.joinToString("") { frames[1].board.placedTiles.getValue(it).tile.symbol })
        assertEquals(catCoords + Coord(5, 4) + Coord(5, 6), frames[2].board.placedTiles.keys)
        assertEquals("O", frames[2].board.placedTiles.getValue(Coord(5, 4)).tile.symbol)
        val botFrameIdx = playTurns.indexOfFirst { it.seatIndex > 0 } + 1
        assertTrue(botFrameIdx >= 3)
        val botCoords = (playTurns[botFrameIdx - 1].action as TurnAction.PlayWords).placements.map { it.coord }
        assertTrue("Bot play must appear in its frame", botCoords.all { it in frames[botFrameIdx].board.placedTiles })
        assertEquals(finished.board.placedTiles, frames.last().board.placedTiles)
    }

    @Test
    fun growingBoardFreeForAllExpandsAndShiftsBotPlannedCoords() {
        val lexicon = loadTestLexicon()
        val rng = Random(101)
        var session = FreeForAllEngine.startSession(
            sessionId = "ffa-growing-test",
            baseRuleset = Ruleset.classic(),
            humanName = "Grower",
            botCount = 1,
            aiTier = 7,
            growingBoard = true,
            rng = rng
        )
        assertEquals(5, session.board.width)
        assertEquals(5, session.board.height)

        // Stage 1 is BOARD_SIZE (5x5 -> 7x7). Seed the score just below it, so one play crosses
        // only that milestone and not the Stage 2 refill.
        assertEquals(GrowingBoardEngine.StageRewardType.BOARD_SIZE, GrowingBoardEngine.STAGES[1].rewardType)
        val stage1Thresh = GrowingBoardEngine.effectiveStageThreshold(
            stage = GrowingBoardEngine.STAGES[1],
            mode = GrowingBoardEngine.GrowingBoardMode.COOPERATIVE,
            seatCount = session.seats.size,
            decayedRingInset = 0,
            languageScale = session.languageThresholdScale
        )
        val humanRack = listOf(
            Tile(9501, "C", 3), Tile(9502, "A", 1), Tile(9503, "T", 1),
            Tile(9504, "E", 1), Tile(9505, "R", 1), Tile(9506, "S", 1), Tile(9507, "N", 1)
        )
        // A bot plan that stays legal after the human's CAT: an S at (4,2) makes CATS. The expansion
        // must keep it and move it by (+1, +1) to (5,3).
        val botRack = listOf(Tile(9601, "S", 1)) + session.racks[1]!!.drop(1)
        val seededBot = session.botStates[1]!!.copy(
            phase = BotPhase.PLACING,
            remainingDelayMs = 4_000L,
            totalPhaseDelayMs = 4_000L,
            plannedPlacements = listOf(TilePlacementInput(Coord(4, 2), 9601)),
            plannedWordLength = 4
        )
        session = session.copy(
            scores = mapOf(0 to (stage1Thresh - 1), 1 to 0),
            racks = session.racks + (0 to humanRack) + (1 to botRack),
            botStates = mapOf(1 to seededBot)
        )

        val res = requireNotNull(
            FreeForAllEngine.applyHumanPlay(
                session,
                listOf(
                    TilePlacementInput(Coord(1, 2), 9501),
                    TilePlacementInput(Coord(2, 2), 9502),
                    TilePlacementInput(Coord(3, 2), 9503)
                ),
                lexicon,
                rng = rng
            )
        )
        assertTrue("Crossing Stage 1 threshold must expand Growing Board FFA", res.boardExpandedByOneRing)
        assertEquals("Only the first milestone is reached", 1, res.session.growingStageIndex)
        assertEquals(7, res.session.board.width)
        assertEquals(7, res.session.board.height)
        assertTrue(
            "Live event feed should log BOARD_EXPANDED",
            res.session.recentEvents.any { it.kind == EventKind.BOARD_EXPANDED && it.boardExpandedFrom == 5 && it.boardExpandedTo == 7 }
        )
        // Newly occupied human coords must be shifted by (+1, +1) -> (2,3), (3,3), (4,3)
        assertTrue(Coord(3, 3) in res.newlyOccupiedCoords)
        assertEquals("A", res.session.board.tileAt(Coord(3, 3))?.tile?.symbol)

        // The bot's still-legal plan survives, with the same tiles, shifted by (+1, +1).
        val bot = res.session.botStates.getValue(1)
        assertEquals(BotPhase.PLACING, bot.phase)
        assertEquals(listOf(9601), bot.plannedPlacements.map { it.tileId })
        assertEquals(listOf(Coord(5, 3)), bot.plannedPlacements.map { it.coord })
    }

    @Test
    fun multiplayerHumanSessionSupportsSimultaneousPlaysAndSwaps() {
        val lexicon = loadTestLexicon()
        val rng = Random(202)
        var session = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-mp-test",
            baseRuleset = Ruleset.classic(),
            humanPlayers = listOf("uid-alice" to "Alice", "uid-bob" to "Bob"),
            growingBoard = false,
            boardSizeOverride = 11,
            rng = rng
        )

        assertTrue(session.isMultiHuman())
        assertEquals(0, session.botCount())
        assertEquals(0, session.seatIndexForPlayer("uid-alice"))
        assertEquals(1, session.seatIndexForPlayer("uid-bob"))

        val aliceRack = listOf(Tile(9601, "C", 3), Tile(9602, "A", 1), Tile(9603, "T", 1))
        val bobRack = listOf(Tile(9611, "O", 1), Tile(9612, "T", 1), Tile(9613, "S", 1))
        session = session.copy(racks = mapOf(0 to aliceRack, 1 to bobRack))

        // Alice (seat 0) plays "CAT" across center (4,5)-(6,5)
        val afterAlice = requireNotNull(
            FreeForAllEngine.applyPlayForSeat(
                session = session,
                seatIndex = 0,
                placements = listOf(
                    TilePlacementInput(Coord(4, 5), 9601),
                    TilePlacementInput(Coord(5, 5), 9602),
                    TilePlacementInput(Coord(6, 5), 9603)
                ),
                lexicon = lexicon,
                rng = rng
            )
        ).session
        assertEquals(1, afterAlice.boardVersion)
        assertTrue((afterAlice.scores[0] ?: 0) > 0)

        // Bob (seat 1) immediately plays "OAT" vertically through 'A' at (5,5)
        val afterBob = requireNotNull(
            FreeForAllEngine.applyPlayForSeat(
                session = afterAlice,
                seatIndex = 1,
                placements = listOf(
                    TilePlacementInput(Coord(5, 4), 9611),
                    TilePlacementInput(Coord(5, 6), 9612)
                ),
                lexicon = lexicon,
                rng = rng
            )
        ).session
        assertEquals(2, afterBob.boardVersion)
        assertTrue((afterBob.scores[1] ?: 0) > 0)
        assertEquals(2, afterBob.turnHistory.size)

        // Bob swaps remaining tile 'S' without waiting for Alice
        val swapRes = FreeForAllEngine.applySwapForSeat(afterBob, seatIndex = 1, tileIds = listOf(9613), rng = rng)
        assertNotNull(swapRes)
        assertTrue(swapRes!!.rackForSeat(1).none { it.id == 9613 })
    }

    @Test
    fun swapCooldownPreventsRapidBagCyclingPerSeatWithoutBlockingOtherSeats() {
        val rng = Random(303)
        val session = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-swap-cd",
            baseRuleset = Ruleset.classic(),
            humanPlayers = listOf("uid-a" to "Alice", "uid-b" to "Bob"),
            growingBoard = false,
            boardSizeOverride = 11,
            rng = rng
        )
        val t0 = 100_000L
        val aliceTile = session.rackForSeat(0).first().id
        val bobTile = session.rackForSeat(1).first().id

        // Alice swaps at t0 -> succeeds and starts cooldown
        val afterAliceSwap = FreeForAllEngine.applySwapForSeat(session, seatIndex = 0, tileIds = listOf(aliceTile), rng = rng, nowEpochMs = t0)
        assertNotNull(afterAliceSwap)
        assertEquals(FreeForAllEngine.HUMAN_SWAP_COOLDOWN_MS, afterAliceSwap!!.swapCooldownRemainingMs(0, t0))

        // Immediate second swap by Alice (t0 + 500ms) is rejected
        val aliceNewTile = afterAliceSwap.rackForSeat(0).first().id
        assertNull(
            "Back-to-back swap inside cooldown window must be rejected",
            FreeForAllEngine.applySwapForSeat(afterAliceSwap, seatIndex = 0, tileIds = listOf(aliceNewTile), rng = rng, nowEpochMs = t0 + 500L)
        )

        // Bob is unaffected by Alice's cooldown and can swap immediately at t0 + 500ms
        val afterBobSwap = FreeForAllEngine.applySwapForSeat(afterAliceSwap, seatIndex = 1, tileIds = listOf(bobTile), rng = rng, nowEpochMs = t0 + 500L)
        assertNotNull("Another seat must not be blocked by Alice's swap cooldown", afterBobSwap)

        // Once HUMAN_SWAP_COOLDOWN_MS elapses, Alice can swap again
        val afterCooldown = FreeForAllEngine.applySwapForSeat(
            afterBobSwap!!,
            seatIndex = 0,
            tileIds = listOf(aliceNewTile),
            rng = rng,
            nowEpochMs = t0 + FreeForAllEngine.HUMAN_SWAP_COOLDOWN_MS
        )
        assertNotNull("Seat 0 must be allowed to swap again once cooldown expires", afterCooldown)
    }

    @Test
    fun multiHumanEmptyBagStalemateChecksAllHumanSeatsBeforeEnding() {
        val lexicon = loadTestLexicon()
        val rng = Random(304)
        var session = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-mp-stalemate",
            baseRuleset = Ruleset.classic(),
            humanPlayers = listOf("uid-a" to "Alice", "uid-b" to "Bob"),
            growingBoard = false,
            boardSizeOverride = 11,
            rng = rng
        )
        // Seat 0 (Alice) has only unplayable 'Q'; Seat 1 (Bob) has "CAT" which can play on center (5,5)
        session = session.copy(
            tileBag = emptyList(),
            racks = mapOf(
                0 to listOf(Tile(9701, "Q", 10)),
                1 to listOf(Tile(9702, "C", 3), Tile(9703, "A", 1), Tile(9704, "T", 1))
            )
        )
        val tickRes = FreeForAllEngine.tick(session, deltaMs = 500L, lexicon = lexicon, rng = rng)
        assertFalse(
            "Match must NOT end as stalemate when Seat 0 is stuck but Seat 1 still has a legal move",
            tickRes.session.isFinished
        )

        // Now give Seat 1 an unplayable single 'Q' too -> stalemate must end the match
        val bothStuck = tickRes.session.copy(
            racks = mapOf(0 to listOf(Tile(9701, "Q", 10)), 1 to listOf(Tile(9705, "Q", 10)))
        )
        val stuckTick = FreeForAllEngine.tick(bothStuck, deltaMs = 500L, lexicon = lexicon, rng = rng)
        assertTrue("Match must finish when ALL human seats have no legal plays with an empty bag", stuckTick.session.isFinished)
    }

    @Test
    fun goingOutInFreeForAllAwardsCappedGoOutBonus() {
        val lexicon = loadTestLexicon()
        val rng = Random(305)
        var session = FreeForAllEngine.startSession(
            sessionId = "ffa-go-out",
            baseRuleset = Ruleset.classic(),
            humanName = "Finisher",
            botCount = 1,
            aiTier = 5,
            growingBoard = false,
            boardSizeOverride = 11,
            rng = rng
        )
        // Empty bag; human plays final "AT", bot holds 25 pts of tiles (penalty capped at ENDGAME_RACK_PENALTY_CAP = 20)
        val humanRack = listOf(Tile(9801, "A", 1), Tile(9802, "T", 1))
        val botRack = listOf(Tile(9810, "Q", 10), Tile(9811, "Z", 10), Tile(9812, "K", 5))
        session = session.copy(
            tileBag = emptyList(),
            racks = mapOf(0 to humanRack, 1 to botRack),
            scores = mapOf(0 to 40, 1 to 40)
        )
        val placements = listOf(TilePlacementInput(Coord(5, 5), 9801), TilePlacementInput(Coord(6, 5), 9802))
        val pv = FreeForAllEngine.previewHumanPlay(session, placements, lexicon) as MatchEngine.MovePreviewResult.Valid

        val res = FreeForAllEngine.applyHumanPlay(session, placements, lexicon, rng = rng)!!
        assertTrue(res.session.isFinished)
        assertEquals(
            "Player going out must receive opponent leftover penalty capped at ${FreeForAllEngine.ENDGAME_RACK_PENALTY_CAP}",
            40 + pv.totalScore + FreeForAllEngine.ENDGAME_RACK_PENALTY_CAP,
            res.session.scores[0]
        )
        assertEquals(40 - FreeForAllEngine.ENDGAME_RACK_PENALTY_CAP, res.session.scores[1])
    }
}
