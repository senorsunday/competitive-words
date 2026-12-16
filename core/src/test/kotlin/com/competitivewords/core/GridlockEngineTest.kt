package com.competitivewords.core

import com.competitivewords.core.engine.GridlockEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.tiles.LanguageRegistry
import org.junit.Assert.*
import org.junit.Test

class GridlockEngineTest {

    private fun testLexicon(vararg words: String): CompositeLexicon =
        CoreTestFixtures.lexicon(*words, splitDigraphs = false)

    private fun gridFromRows(rows: List<String>): List<List<GridlockEngine.GridCell>> {
        val pointsMap = LanguageRegistry.ENGLISH.distribution.specs
            .filter { !it.isBlank }
            .associate { it.symbol to it.points }
        var id = 1
        return rows.map { row ->
            row.map { ch ->
                val sym = ch.uppercaseChar().toString()
                GridlockEngine.GridCell(id = id++, symbol = sym, points = pointsMap[sym] ?: 1)
            }
        }
    }

    @Test
    fun dailyGeneration_isDeterministicFull15x15WithNoBlanks() {
        val lex = testLexicon("CAT", "CATS", "DOG", "STAR", "PLANET", "QUARTZ")
        val s1 = GridlockEngine.generateDailySession("2026-12-13", "en", lex)!!
        val s2 = GridlockEngine.generateDailySession("2026-12-13", "en", lex)!!
        val sOtherDay = GridlockEngine.generateDailySession("2026-12-14", "en", lex)!!
        val sFrench = GridlockEngine.generateDailySession("2026-12-13", "fr", lex)!!

        assertEquals(15, s1.currentGrid.size)
        assertTrue(s1.currentGrid.all { it.size == 15 })
        assertTrue(s1.currentGrid.flatten().all { it.symbol.isNotBlank() && it.points > 0 })
        assertEquals(s1.initialGrid, s2.initialGrid)
        assertNotEquals(s1.initialGrid, sOtherDay.initialGrid)
        assertNotEquals(s1.initialGrid, sFrench.initialGrid)
        assertFalse(s1.hasShiftLimit)
        assertEquals(0, s1.initialEvaluation.wordCount)
        assertEquals(0, s1.initialEvaluation.totalScore)
        assertTrue(s1.oneStarThreshold < s1.twoStarThreshold)
        assertTrue(s1.twoStarThreshold < s1.threeStarThreshold)
    }

    @Test
    fun dailyGeneration_shufflesUntilZeroStartingWordsWithDenseLexicon() {
        val denseWords = arrayOf(
            "THE", "AND", "ARE", "ERA", "EAR", "ATE", "EAT", "TEA", "SEA", "SET",
            "SAT", "SIT", "TEN", "NET", "ONE", "TON", "NOT", "TAN", "ANT", "ART",
            "RAT", "TAR", "CAR", "ARC", "CAT", "ACT", "DOG", "GOD", "ORE", "ROE",
            "ION", "SIN", "TIN", "NIT", "RIN", "RAN", "RUN", "SUN", "FUN", "FAN",
            "MAN", "PAN", "CAN", "VAN", "BAN", "BAT", "MAT", "PAT", "HAT", "FAT",
            "LET", "MET", "PET", "BET", "GET", "JET", "WET", "RED", "BED", "FED",
            "LED", "WED", "DEN", "HEN", "MEN", "PEN", "ZEN", "END", "OLD", "NOD",
            "ROD", "SOD", "POD", "TOP", "POT", "OPT", "DOT", "HOT", "LOT", "GOT",
            "ROT", "COT", "BOT", "AGE", "APE", "ALE", "ACE", "ICE", "IRE", "DIE",
            "LIE", "PIE", "TIE", "OUT", "OUR", "OAR", "EAR", "EEL", "SEE", "BEE",
            "FEE", "TEE", "ALL", "ILL", "OIL", "AIR", "AID", "AIM", "ARM", "ARK"
        )
        val lex = testLexicon(*denseWords)
        for (date in listOf("2026-12-13", "2026-12-14", "2026-12-15")) {
            val session = GridlockEngine.generateDailySession(date, "en", lex)!!
            assertEquals("Starting grid for $date must have 0 valid words", 0, session.initialEvaluation.wordCount)
            assertEquals("Starting grid for $date must have 0 initial score", 0, session.initialEvaluation.totalScore)
            assertEquals(225, session.initialGrid.flatten().size)
        }
    }

    @Test
    fun dailyGenerationIsUnavailableWhenEveryArrangementHasWords() {
        // Every 3-letter string is a word, so no arrangement of the tiles can start word-free.
        val alphabet = ('A'..'Z').map { it.toString() }
        val everyTriple = alphabet.flatMap { a -> alphabet.flatMap { b -> alphabet.map { c -> a + b + c } } }
        val lex = CoreTestFixtures.lexicon(everyTriple, splitDigraphs = false)
        assertNull(GridlockEngine.generateDailySession("2026-12-13", "en", lex, GridlockEngine.GridSizePreset.SMALL))
    }

    @Test
    fun cyclicRowAndColumnShiftsWrapAndUndoRestoresOriginalGrid() {
        val lex = testLexicon("CAT", "CATS", "TAN", "STAR")
        val base = GridlockEngine.generateDailySession("2026-12-13", "en", lex)!!
        val origRow3 = base.currentGrid[3].map { it.symbol }
        val origCol5 = (0 until 15).map { y -> base.currentGrid[y][5].symbol }

        // Shift row 3 right by 1 -> last element wraps to index 0
        val afterRowRight = GridlockEngine.applyShift(base, GridlockEngine.ShiftAxis.ROW, 3, +1, lex)
        assertEquals(1, afterRowRight.shiftsUsed)
        assertEquals(origRow3.last(), afterRowRight.currentGrid[3][0].symbol)
        assertEquals(origRow3[0], afterRowRight.currentGrid[3][1].symbol)

        // Shift col 5 up by 1 -> index 0 wraps to index 14
        val afterColUp = GridlockEngine.applyShift(afterRowRight, GridlockEngine.ShiftAxis.COLUMN, 5, -1, lex)
        assertEquals(2, afterColUp.shiftsUsed)
        val expectedCol5Row0 = afterRowRight.currentGrid[1][5].symbol
        val expectedCol5Row14 = afterRowRight.currentGrid[0][5].symbol
        assertEquals(expectedCol5Row0, afterColUp.currentGrid[0][5].symbol)
        assertEquals(expectedCol5Row14, afterColUp.currentGrid[14][5].symbol)

        // Undo both shifts -> exact original grid and 0 shifts used
        val undo1 = GridlockEngine.undoLastShift(afterColUp, lex)
        val undo2 = GridlockEngine.undoLastShift(undo1, lex)
        assertEquals(0, undo2.shiftsUsed)
        assertEquals(base.initialGrid, undo2.currentGrid)
        assertEquals(origCol5, (0 until 15).map { y -> undo2.currentGrid[y][5].symbol })
    }

    @Test
    fun nonOverlappingScoringAndCrosswordIntersectionBonus() {
        // Build a controlled 5x5 sub-grid to verify exact DP scoring and intersection bonuses:
        // Row 0: C A T S Z  -> "CATS" (len 4: C3+A1+T1+S1 = 6 * 2 = 12), NOT "CAT" + "CATS"
        // Col 2: T O P Z Z  -> "TOP"  (len 3: T1+O1+P3 = 5 * 1 = 5), intersects "CATS" at (2,0) -> +5 bonus!
        val lex = testLexicon("CAT", "CATS", "TOP", "AT", "TO")
        val grid = gridFromRows(
            listOf(
                "CATSZ",
                "ZZOZZ",
                "ZZPZZ",
                "ZZZZZ",
                "ZZZZZ"
            )
        )
        val eval = GridlockEngine.evaluateGrid(grid, lex)
        // Only "CATS" (horizontal) and "TOP" (vertical) should be counted (no 2-letter words, no nested "CAT")
        assertEquals(2, eval.wordCount)
        assertEquals(setOf("CATS", "TOP"), eval.words.map { it.word }.toSet())
        val cats = eval.words.first { it.word == "CATS" }
        assertEquals(Axis.HORIZONTAL, cats.axis)
        assertEquals(12, cats.totalScore)
        val top = eval.words.first { it.word == "TOP" }
        assertEquals(Axis.VERTICAL, top.axis)
        assertEquals(5, top.totalScore)

        assertEquals(setOf(Coord(2, 0)), eval.intersectionCells)
        assertEquals(GridlockEngine.INTERSECTION_BONUS_POINTS, eval.intersectionBonus)
        assertEquals(12 + 5 + GridlockEngine.INTERSECTION_BONUS_POINTS, eval.totalScore)
    }

    @Test
    fun unlimitedShiftsWorkBeyond25AndSubmitLocksFurtherShifts() {
        val lex = testLexicon("STAR", "PLANET", "QUARTZ")
        var session = GridlockEngine.generateDailySession("2026-12-13", "en", lex)!!

        // Perform 40 shifts — no artificial move cap
        repeat(40) { i ->
            session = GridlockEngine.applyShift(
                session = session,
                axis = GridlockEngine.ShiftAxis.ROW,
                index = i % 15,
                delta = +1,
                lexicon = lex
            )
        }
        assertEquals(40, session.shiftsUsed)

        // Submit locks further shifts, share card includes date & counts without "/25", reset restores start
        val submitted = GridlockEngine.submitSession(session)
        assertTrue(submitted.isSubmitted)
        val afterLockedShift = GridlockEngine.applyShift(submitted, GridlockEngine.ShiftAxis.ROW, 0, +1, lex)
        // The whole session (grid, evaluation and history) is unchanged, not just the move count.
        assertEquals(submitted, afterLockedShift)

        val card = GridlockEngine.formatShareCard(submitted)
        assertTrue(card.contains("2026-12-13"))
        assertTrue(card.contains("words"))
        assertTrue(card.contains("Shifts: 40"))
        assertFalse(card.contains("/25"))

        val reset = GridlockEngine.resetSession(submitted)
        assertFalse(reset.isSubmitted)
        assertEquals(0, reset.shiftsUsed)
        assertEquals(reset.initialGrid, reset.currentGrid)
    }
}
