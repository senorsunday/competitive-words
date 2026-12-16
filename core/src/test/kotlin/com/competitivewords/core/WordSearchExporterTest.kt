package com.competitivewords.core

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.PlacedTile
import com.competitivewords.core.model.Tile
import com.competitivewords.core.util.WordSearchExporter
import org.junit.Assert.*
import org.junit.Test

class WordSearchExporterTest {

    private fun sampleBoard(): Board {
        // Place "STAR" horizontally at (2,3)..(5,3) and "TONE" vertically at (3,3)..(3,6)
        // with 'E' played as a blank tile assigned to 'E'
        val placed = mapOf(
            Coord(2, 3) to PlacedTile(Coord(2, 3), Tile(1, "S", 1), placedOnTurn = 1),
            Coord(3, 3) to PlacedTile(Coord(3, 3), Tile(2, "T", 1), placedOnTurn = 1),
            Coord(4, 3) to PlacedTile(Coord(4, 3), Tile(3, "A", 1), placedOnTurn = 1),
            Coord(5, 3) to PlacedTile(Coord(5, 3), Tile(4, "R", 1), placedOnTurn = 1),
            Coord(3, 4) to PlacedTile(Coord(3, 4), Tile(5, "O", 1), placedOnTurn = 2),
            Coord(3, 5) to PlacedTile(Coord(3, 5), Tile(6, "N", 1), placedOnTurn = 2),
            Coord(3, 6) to PlacedTile(Coord(3, 6), Tile(7, "", 0, isBlank = true, assignedBlankSymbol = "E"), placedOnTurn = 2)
        )
        return Board(
            width = 11,
            height = 11,
            topology = BoardTopology(),
            bonusSquares = emptyMap(),
            startZone = com.competitivewords.core.model.StartZone(5..5, 5..5),
            placedTiles = placed
        )
    }

    @Test
    fun wrappedRowsAndColumnsKeepWordsThatCrossTheEdge() {
        fun t(x: Int, y: Int, id: Int, s: String) = Coord(x, y) to PlacedTile(Coord(x, y), Tile(id, s, 1), 1)
        val placed = mapOf(
            // Row 2: C at column 6, then A, T at columns 0 and 1 reads CAT across the wrap.
            t(6, 2, 1, "C"), t(0, 2, 2, "A"), t(1, 2, 3, "T"),
            // Column 4 fully occupied by D-O-G-S-H-O-E on a 7-high board: one run, each square once.
            t(4, 0, 10, "D"), t(4, 1, 11, "O"), t(4, 2, 12, "G"), t(4, 3, 13, "S"),
            t(4, 4, 14, "H"), t(4, 5, 15, "O"), t(4, 6, 16, "E")
        )
        val wrapped = Board(
            width = 7, height = 7,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            bonusSquares = emptyMap(),
            startZone = com.competitivewords.core.model.StartZone(3..3, 3..3),
            placedTiles = placed
        )
        val puzzle = WordSearchExporter.buildFromBoard("Wrap", wrapped, languageCode = "en", seed = 1L)
        val cat = puzzle.words.single { it.word == "CAT" }
        assertEquals(listOf(Coord(6, 2), Coord(0, 2), Coord(1, 2)), cat.coords)
        assertFalse("AT alone is only part of CAT", puzzle.words.any { it.word == "AT" })
        val column = puzzle.words.single { it.coords.all { c -> c.x == 4 } && it.coords.size > 1 }
        assertEquals("DOGSHOE", column.word)
        assertEquals(7, column.coords.toSet().size)
        assertTrue(puzzle.wrapHorizontal && puzzle.wrapVertical)
        assertTrue(WordSearchExporter.exportInteractiveHtml(puzzle).contains("const WRAP_H=true,WRAP_V=true;"))

        // The same tiles without wrapping: the edge splits CAT, leaving AT.
        val flat = WordSearchExporter.buildFromBoard("Flat", wrapped.copy(topology = BoardTopology()), languageCode = "en", seed = 1L)
        assertTrue(flat.words.any { it.word == "AT" })
        assertFalse(flat.words.any { it.word == "CAT" })
    }

    @Test
    fun buildFromBoard_fillsEveryCellAndPreservesAllPlayedWords() {
        val board = sampleBoard()
        val puzzle = WordSearchExporter.buildFromBoard(
            title = "Standard Match",
            finalBoard = board,
            languageCode = "en",
            seed = 42L
        )

        // Entire 11x11 grid must be filled with non-blank uppercase letters
        assertEquals(11, puzzle.height)
        assertTrue(puzzle.grid.all { it.size == 11 })
        assertTrue(puzzle.grid.flatten().all { it.isNotBlank() && it == it.uppercase() })

        // Every original played tile (including blank assigned 'E') must stay in place
        assertEquals("S", puzzle.grid[3][2])
        assertEquals("T", puzzle.grid[3][3])
        assertEquals("A", puzzle.grid[3][4])
        assertEquals("R", puzzle.grid[3][5])
        assertEquals("O", puzzle.grid[4][3])
        assertEquals("N", puzzle.grid[5][3])
        assertEquals("E", puzzle.grid[6][3])
        assertEquals(board.placedTiles.keys, puzzle.originalTileCoords)

        // Both horizontal "STAR" and vertical "TONE" must be extracted into the word bank
        assertEquals(listOf("STAR", "TONE"), puzzle.wordBank)
    }

    @Test
    fun reshufflingSeed_changesFillerWithoutMovingMatchTiles() {
        val board = sampleBoard()
        val p1 = WordSearchExporter.buildFromBoard("Match", board, languageCode = "en", seed = 100L)
        val p2 = WordSearchExporter.buildFromBoard("Match", board, languageCode = "en", seed = 999L)

        // Original match tiles stay identical
        for (coord in board.placedTiles.keys) {
            assertEquals(p1.grid[coord.y][coord.x], p2.grid[coord.y][coord.x])
        }
        // Empty filler cells change across different seeds
        assertNotEquals(p1.grid, p2.grid)
    }

    @Test
    fun textAndHtmlExportsContainGridAndWordBank() {
        val board = sampleBoard()
        val puzzle = WordSearchExporter.buildFromBoard("Championship Game", board, languageCode = "en", seed = 7L)

        val text = WordSearchExporter.formatPlainText(puzzle)
        assertTrue(text.contains("Championship Game"))
        assertTrue(text.contains("WORDS TO FIND (2)"))
        assertTrue(text.contains("STAR"))
        assertTrue(text.contains("TONE"))

        val html = WordSearchExporter.exportInteractiveHtml(puzzle)
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("Show Answer Key"))
        assertTrue(html.contains("\"STAR\""))
        assertTrue(html.contains("\"TONE\""))
    }
}
