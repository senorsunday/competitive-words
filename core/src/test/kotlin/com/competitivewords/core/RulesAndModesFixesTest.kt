package com.competitivewords.core

import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.engine.BestOfSeriesState
import com.competitivewords.core.engine.DailyBoardClearEngine
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.SpecialModesEngine
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.TilePlacementInput
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Rules shared by both apps: small boards, big racks, Hyper Blitz, bombs, co-op and the daily board. */
class RulesAndModesFixesTest {

    private fun row(y: Int, fromX: Int, letters: String, startId: Int): Map<Coord, PlacedTile> =
        CoreTestFixtures.tilesOf(letters, startId).mapIndexed { i, tile ->
            Coord(fromX + i, y) to PlacedTile(Coord(fromX + i, y), tile, 1)
        }.toMap()

    @Test
    fun theDailyBoardClearPuzzleIsTheSameOnEveryPlatform() {
        // web/wasm-engine.test.mjs expects this same board from the same word list.
        val daily = DailyBoardClearEngine.generateDaily("2026-05-10", "en", CoreTestFixtures.bundledEnglishLexicon)
        val letters = daily.initialBoard.placedTiles.entries
            .sortedWith(compareBy({ it.key.y }, { it.key.x }))
            .joinToString(" ") { (at, placed) -> "${at.x},${at.y},${placed.tile.effectiveSymbol}" }
        assertEquals(EXPECTED_DAILY_BOARD, letters)
    }

    @Test
    fun aSmallBoardsBagFillsEveryRack() {
        val small = Ruleset.classic().copy(id = "small", boardWidth = 5, boardHeight = 5)
        val forFour = Ruleset.withBagForSeats(small, 4)
        val tiles = LanguageRegistry.resolveTileDistribution(forFour).expandToBagTiles().size
        assertTrue("4 racks of 7 need more than $tiles tiles", tiles >= 28)
        val received = RulesetCodec.decode(RulesetCodec.encode(forFour))
        assertEquals("Other devices must deal the same bag", tiles, LanguageRegistry.resolveTileDistribution(received).expandToBagTiles().size)
        assertSame("Two racks already fit", small, Ruleset.withBagForSeats(small, 2))
        val classic = Ruleset.classic()
        assertSame(classic, Ruleset.withBagForSeats(classic, 4))
    }

    @Test
    fun playingEveryTileOfAnOversizedRackEarnsTheFullRackBonus() {
        val lexicon = CoreTestFixtures.lexicon("NOTEBOOK")
        val ruleset = Ruleset.classic()
        val rack = CoreTestFixtures.tilesOf("NOTEBOOK")
        val state = MatchEngine.createInitialState(
            "m", ruleset, CoreTestFixtures.twoHumanSeats(), mapOf(0 to rack), mapOf(0 to 8, 1 to 7), 50
        )
        val play = TurnAction.PlayWords(rack.mapIndexed { i, t -> TilePlacementInput(Coord(3 + i, 7), t.id) })
        val preview = MatchEngine.previewPlay(state, 0, play, lexicon) as MatchEngine.MovePreviewResult.Valid
        assertEquals(ruleset.fullRackBonus, preview.fullRackBonusAwarded)
    }

    @Test
    fun aWordThatNeedsAStolenBlankCountsAsALegalPlay() {
        val lexicon = CoreTestFixtures.lexicon("CAT", "CATS")
        val seats = CoreTestFixtures.twoHumanSeats()
        fun search(steal: Boolean): AiPlayerEngine.LegalPlaySearch {
            val state = MatchEngine.createInitialState(
                "m", Ruleset.classic().copy(allowStealBlank = steal), seats,
                mapOf(0 to CoreTestFixtures.tilesOf("TQQ", 50)), mapOf(0 to 3, 1 to 7), 0
            )
            val blankT = Tile(12, "", 0, isBlank = true, assignedBlankSymbol = "T")
            val board = state.board.copy(
                placedTiles = row(7, 6, "CA", 10) + (Coord(8, 7) to PlacedTile(Coord(8, 7), blankT, 1))
            )
            return AiPlayerEngine.searchLegalPlay(state.copy(board = board, turnNumber = 2), 0, lexicon, listOf("C", "A", "T", "S"), 20_000L)
        }
        assertEquals(AiPlayerEngine.LegalPlaySearch.NONE, search(steal = false))
        assertEquals(AiPlayerEngine.LegalPlaySearch.FOUND, search(steal = true))
    }

    private fun hyperBlitz(): ItemModeEngine.ItemModeSession {
        val session = ItemModeEngine.startSession(
            "blitz", Ruleset.classic(emptyList()), "You", botCount = 1, boardSize = 11, rng = Random(5)
        )
        val armed = session.copy(inventories = session.inventories + (0 to listOf(ItemInstance(701, ItemType.BLITZ_FRENZY))))
        return ItemModeEngine.useItem(armed, 0, 701, ItemModeEngine.ItemTarget.None)!!
    }

    @Test
    fun onePlayerPassingOverAndOverDoesNotEndAHyperBlitz() {
        var session = hyperBlitz()
        repeat(6) { session = ItemModeEngine.applyPass(session, 0) ?: session }
        assertFalse("The computer never passed", session.isFinished)
        repeat(2) { session = ItemModeEngine.applyPass(session, 1) ?: session }
        assertTrue("Now everyone has passed twice", session.isFinished)
    }

    @Test
    fun aStuckBotLooksAgainWhenTheBoardChanges() {
        val lexicon = CoreTestFixtures.lexicon("CAT")
        val blitz = hyperBlitz()
        val rack = CoreTestFixtures.tilesOf("CATS", 960)
        val stuck = blitz.copy(
            racks = blitz.racks + (0 to rack),
            frenzyBotStates = mapOf(1 to FreeForAllEngine.BotThinkState(1, FreeForAllEngine.BotPhase.STUCK))
        )
        val placements = rack.take(3).mapIndexed { i, t -> TilePlacementInput(Coord(4 + i, 5), t.id) }
        val after = ItemModeEngine.applyPlay(stuck, 0, placements, lexicon)!!
        assertEquals(FreeForAllEngine.BotPhase.SCANNING, after.frenzyBotStates.getValue(1).phase)
        assertTrue(after.frenzyBotStates.getValue(1).remainingDelayMs > 0)
    }

    @Test
    fun hintsSeeCagedSquaresAsBlocked() {
        val session = hyperBlitz()
        val caged = session.copy(
            board = session.board.copy(placedTiles = row(5, 4, "CAT", 10)),
            cagedCoords = setOf(Coord(6, 5))
        )
        val seen = ItemModeEngine.asSyntheticMatchStateForAi(caged, 0)
        assertEquals(BonusSquareType.BLOCKED, seen.board.bonusSquares[Coord(7, 5)])
    }

    private fun specialSession(kind: SpecialModesEngine.SpecialModeKind) = SpecialModesEngine.createSession(
        modeKind = kind,
        seats = CoreTestFixtures.twoHumanSeats(),
        languageCode = "en",
        lexiconRefs = listOf(CoreTestFixtures.DEFAULT_LEXICON_REF),
        seed = 21L
    )

    @Test
    fun aBombCannotExplodeAfterThePlayThatEndsTheMatch() {
        val lexicon = CoreTestFixtures.lexicon("CAT")
        val start = specialSession(SpecialModesEngine.SpecialModeKind.BOMB_SQUARES)
        val rack = CoreTestFixtures.tilesOf("CAT", 1001)
        val lastPlay = start.copy(
            remainingBag = emptyList(),
            bombsByCoord = mapOf(Coord(8, 8) to 1),
            matchState = start.matchState.copy(
                racks = start.matchState.racks + (0 to rack),
                rackCounts = start.matchState.rackCounts + (0 to 3),
                remainingBagCount = 0
            )
        )
        val placements = rack.mapIndexed { i, t -> TilePlacementInput(Coord(7 + i, 7), t.id) }
        val end = SpecialModesEngine.applyPlay(lastPlay, placements, lexicon)
        assertTrue(end.isFinished)
        assertEquals("The final word must stay on the board", 3, end.matchState.board.placedTiles.size)
        assertEquals(emptySet<Coord>(), end.lastBlastCoords)
    }

    @Test
    fun coopGamesHaveOneSharedResult() {
        val coop = specialSession(SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD)
        assertNull("Still playing", coop.teamResult())
        val over = coop.copy(matchState = MatchEngine.applyResign(coop.matchState, 0))
        assertEquals(false, over.teamResult())
        assertEquals(true, over.copy(coopVictory = true).teamResult())
        val rivals = specialSession(SpecialModesEngine.SpecialModeKind.TERRITORY)
        assertNull(rivals.copy(matchState = MatchEngine.applyResign(rivals.matchState, 0)).teamResult())
    }

    @Test
    fun aSeriesCountsOnlyItsOwnGames() {
        val series = BestOfSeriesState("Computer", 5, currentMatchId = "game-1")
        assertSame(series, series.recordOutcome("another-match", humanWon = true, isDraw = false))
        val afterOne = series.recordOutcome("game-1", humanWon = true, isDraw = false)
        assertEquals(1, afterOne.humanWins)
        assertTrue(afterOne.includes("game-1"))
        assertFalse(afterOne.includes("another-match"))
        assertEquals(2, afterOne.copy(currentMatchId = "game-2").recordOutcome("game-2", humanWon = true, isDraw = false).humanWins)
    }

    /** An easy computer player whose only word needs the blank already on the board, against someone who can't move. */
    private fun growingBoardWithOnlyAStolenBlankPlay(bag: List<Tile>): GrowingBoardEngine.GrowingBoardSession {
        val start = GrowingBoardEngine.startSession(
            sessionId = "gb-steal",
            mode = GrowingBoardEngine.GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = listOf(
                PlayerSeat(0, "human", "Ann", PlayerKind.HUMAN),
                PlayerSeat(1, "bot", "Bot", PlayerKind.AI, aiTier = 1)
            ),
            rng = Random(7)
        )
        val slot = start.sharedSlot()
        val word = listOf(Tile(901, "C", 3), Tile(902, "A", 1), Tile(903, "", 0, isBlank = true, assignedBlankSymbol = "T"))
        val board = slot.board.withPlacements(word.mapIndexed { i, t -> PlacedTile(Coord(i, 2), t, placedOnTurn = 1) })
        val maxSwaps = 100
        return start.copy(
            activeSeatIndex = 1,
            turnNumber = 9,
            racks = mapOf(0 to listOf(Tile(911, "Q", 10)), 1 to listOf(Tile(921, "T", 1), Tile(922, "V", 4))),
            slots = start.slots.mapValues {
                slot.copy(board = board, tileBag = bag, consecutiveSwaps = maxSwaps, seatConsecutiveSwaps = mapOf(0 to maxSwaps, 1 to maxSwaps))
            }
        )
    }

    @Test
    fun aGrowingBoardComputerTurnAlwaysMovesTheGameOn() {
        val lexicon = CoreTestFixtures.lexicon("CAT", "CATS")
        for (bag in listOf(emptyList(), CoreTestFixtures.tilesOf("EEEEEEEE", 2001))) {
            val before = growingBoardWithOnlyAStolenBlankPlay(bag)
            val after = GrowingBoardEngine.applyAiTurn(before, 1, lexicon, Random(1))
            assertTrue(
                "The computer must play its word instead of being asked again forever (bag of ${bag.size})",
                after.sharedSlot().turnHistory.lastOrNull()?.formedWords.orEmpty().any { it.word == "CATS" }
            )
        }
    }

    @Test
    fun aBusyDeviceStillFindsAWord() {
        val seats = listOf(PlayerSeat(0, "human", "Ann", PlayerKind.HUMAN), PlayerSeat(1, "bot", "Bot", PlayerKind.AI, aiTier = 5))
        val state = MatchEngine.createInitialState(
            "busy", Ruleset.classic(), seats,
            mapOf(0 to CoreTestFixtures.tilesOf("CATERSI", 1), 1 to CoreTestFixtures.tilesOf("CATERSI", 11)),
            mapOf(0 to 7, 1 to 7), 80
        )
        val previousClock = AiPlayerEngine.searchClockNs
        try {
            for (tier in listOf(1, 5, 10, AiDifficulty.MAX_LEVEL)) {
                // Two seconds go by right after the search starts, as when the browser cleans up its memory.
                var reads = 0
                AiPlayerEngine.searchClockNs = { if (reads++ == 0) 0L else 2_000_000_000L }
                val decision = AiPlayerEngine.decide(
                    state, 0, CoreTestFixtures.bundledEnglishLexicon, tier, ('A'..'Z').map { it.toString() },
                    budgetMs = 900L, rng = Random(3)
                )
                assertTrue("Level $tier: ${decision.action}", decision.action is TurnAction.PlayWords)
            }
        } finally {
            AiPlayerEngine.searchClockNs = previousClock
        }
    }

    private companion object {
        const val EXPECTED_DAILY_BOARD =
            "2,0,D 7,0,C 2,1,I 3,1,N 4,1,S 5,1,O 6,1,F 7,1,A 8,1,R 2,2,G 7,2,R 2,3,S 6,3,D " +
                "7,3,E 8,3,E 9,3,D 10,3,S 3,4,B 5,4,C 7,4,E 2,5,H 3,5,O 4,5,R 5,5,R 6,5,O 7,5,R 3,6,L 5,6,E 8,6,D 3,7,T 5,7,A 8,7,E 5,8,T 8,8,N 4,9,F 5,9,O 6,9,N 7,9,T 8,9,S 5,10,R 8,10,E"
    }
}
