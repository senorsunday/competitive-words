package com.competitivewords.core

import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * On a wrapped row that a play fills completely, the row is a ring and any rotation of it can be
 * the word. The AI must find those plays, along the play and across it.
 */
class AiWrappedRingTest {

    private val seats = listOf(
        PlayerSeat(0, "ai0", "Bot", PlayerKind.AI, aiTier = 12, aiRunnerPeerId = "local"),
        PlayerSeat(1, "p1", "Human", PlayerKind.HUMAN)
    )

    /** A 4x4 board, wrapping left to right, with C A T in the first three squares of [row]. */
    private fun ringState(rack: List<Tile>, row: Int): MatchState {
        val ruleset = Ruleset.classic().copy(
            boardWidth = 4,
            boardHeight = 4,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = false)
        )
        val base = MatchEngine.createInitialState("ring", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to rack.size, 1 to 7), 20)
        val cat = CoreTestFixtures.tilesOf("CAT", startId = 100)
        val board = base.board.copy(
            placedTiles = cat.mapIndexed { x, t -> Coord(x, row) to PlacedTile(Coord(x, row), t, 0) }.toMap()
        )
        return base.copy(board = board, turnNumber = 1)
    }

    private fun choose(state: MatchState, vararg words: String): TurnAction =
        CoreTestFixtures.withUnboundedAiSearch {
            AiPlayerEngine.chooseTurn(
                state, 0, CoreTestFixtures.lexicon(*words), 12,
                LanguageRegistry.ENGLISH.distribution.nonBlankSymbols, budgetMs = 2_000L, rng = Random(1)
            )
        }

    @Test
    fun aTileThatClosesTheRowIntoARotatedWordIsFound() {
        // CATS is not a word, but the ring S-C-A-T read from the S is.
        val state = ringState(CoreTestFixtures.tilesOf("S"), row = 1)
        val move = choose(state, "CAT", "SCAT")
        assertTrue("Expected the ring play, got $move", move is TurnAction.PlayWords)
        move as TurnAction.PlayWords
        assertEquals(listOf(Coord(3, 1)), move.placements.map { it.coord })
        assertTrue(MatchEngine.previewPlay(state, 0, move, CoreTestFixtures.lexicon("CAT", "SCAT")) is MatchEngine.MovePreviewResult.Valid)
    }

    @Test
    fun aCrossWordThatClosesTheRowIntoARotatedWordIsAllowed() {
        // A down the last column, then S closing the row: AS down, SCAT across the ring.
        val state = ringState(CoreTestFixtures.tilesOf("AS"), row = 1)
        val move = choose(state, "CAT", "SCAT", "AS")
        assertTrue("Expected a play, got $move", move is TurnAction.PlayWords)
        move as TurnAction.PlayWords
        assertEquals(setOf(Coord(3, 0), Coord(3, 1)), move.placements.map { it.coord }.toSet())
        assertTrue(MatchEngine.previewPlay(state, 0, move, CoreTestFixtures.lexicon("CAT", "SCAT", "AS")) is MatchEngine.MovePreviewResult.Valid)
    }

    @Test
    fun aRingIsFoundEvenWhenNoWordStartsWithTheRowsExistingLetters() {
        // C A T S on a five-wide wrapped row, and only the rotation E-C-A-T-S is a word: the
        // linear prefix CATS leads nowhere in the dictionary, but the ring still closes.
        val ruleset = Ruleset.classic().copy(
            boardWidth = 5,
            boardHeight = 5,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = false)
        )
        val rack = CoreTestFixtures.tilesOf("E")
        val base = MatchEngine.createInitialState("ring5", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 1, 1 to 7), 20)
        val cats = CoreTestFixtures.tilesOf("CATS", startId = 100)
        val state = base.copy(
            board = base.board.copy(
                placedTiles = cats.mapIndexed { x, t -> Coord(x, 2) to PlacedTile(Coord(x, 2), t, 0) }.toMap()
            ),
            turnNumber = 1
        )
        val move = choose(state, "ECATS")
        assertTrue("Expected the ring play, got $move", move is TurnAction.PlayWords)
        move as TurnAction.PlayWords
        assertEquals(listOf(Coord(4, 2)), move.placements.map { it.coord })
    }

    @Test
    fun aRingCrossWordIsAllowedForASymbolThatStartsNoWord() {
        // C A _ S on a wrapped row. T in the gap closes the ring as S-C-A-T, but no word starts with T,
        // so the cross-check must not limit itself to symbols that begin a word.
        val ruleset = Ruleset.classic().copy(
            boardWidth = 4,
            boardHeight = 4,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = false)
        )
        val rack = CoreTestFixtures.tilesOf("AT")
        val base = MatchEngine.createInitialState("ring-t", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 2, 1 to 7), 20)
        val row = CoreTestFixtures.tilesOf("CAS", startId = 100)
        val coords = listOf(Coord(0, 1), Coord(1, 1), Coord(3, 1))
        val state = base.copy(
            board = base.board.copy(
                placedTiles = row.mapIndexed { i, t -> coords[i] to PlacedTile(coords[i], t, 0) }.toMap()
            ),
            turnNumber = 1
        )
        val move = choose(state, "SCAT", "AT")
        assertTrue("Expected a play, got $move", move is TurnAction.PlayWords)
        move as TurnAction.PlayWords
        assertEquals(setOf(Coord(2, 0), Coord(2, 1)), move.placements.map { it.coord }.toSet())
        assertTrue(MatchEngine.previewPlay(state, 0, move, CoreTestFixtures.lexicon("SCAT", "AT")) is MatchEngine.MovePreviewResult.Valid)
    }

    @Test
    fun aRowThatIsNotAWordAnywhereDoesNotHideOtherPlays() {
        // The row of an opening play on a 4x4 wrapped board is a ring only when all 4 squares are filled.
        val ruleset = Ruleset.classic().copy(
            boardWidth = 4, boardHeight = 4, topology = BoardTopology(wrapHorizontal = true, wrapVertical = true)
        )
        val rack = CoreTestFixtures.tilesOf("FLDRIBG")
        val state = MatchEngine.createInitialState("open", ruleset, seats, mapOf(0 to rack, 1 to emptyList()), mapOf(0 to 7, 1 to 7), 6)
        assertEquals(
            AiPlayerEngine.LegalPlaySearch.FOUND,
            CoreTestFixtures.withUnboundedAiSearch {
                AiPlayerEngine.searchLegalPlay(
                    state, 0, CoreTestFixtures.bundledEnglishLexicon, LanguageRegistry.ENGLISH.distribution.nonBlankSymbols, 5_000L
                )
            }
        )
    }
}
