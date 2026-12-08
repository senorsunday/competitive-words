package com.competitivewords.core

import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemTarget
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * Comprehensive verification of **Item Mode** covering all 14 single-use tactical items,
 * single-use consumption, free banned-letter swaps, Hyper Blitz unlimited turns + fair bot pacing,
 * and gameplay-driven unlock progression.
 */
class ItemModeEngineTest {

    private fun testLexicon(): CompositeLexicon {
        val words = listOf(
            "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "BE", "DO", "GO", "NO", "SO", "UP", "WE",
            "CAT", "BAT", "RAT", "HAT", "MAT", "SAT", "PAT", "CAR", "BAR", "TAR", "DOG", "TAG", "TAB",
            "CATS", "BATS", "RATS", "HATS", "MATS", "STAR", "RATE", "TARE", "TEAR", "CART", "PART",
            "STONE", "TONE", "NOTE", "ATE", "EAT", "TEA", "SEA", "SET", "NET", "TEN", "TAN", "PAN", "CAP"
        )
        val single = LexiconLoader.loadFromStream("en-item-test", "en", "Test", words.joinToString("\n").byteInputStream())
        return CompositeLexicon(listOf(single), splitDigraphs = false)
    }

    private fun withItem(
        session: ItemModeEngine.ItemModeSession,
        seatIndex: Int,
        type: ItemType,
        instanceId: Int = 900
    ): ItemModeEngine.ItemModeSession {
        val cur = session.inventories[seatIndex].orEmpty()
        return session.copy(inventories = session.inventories + (seatIndex to (cur + ItemInstance(instanceId, type))))
    }

    @Test
    fun rotate90RotatesTilesBonusesAndConsumesSingleUseItem() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-rot", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(1))
        val origCoord = Coord(5, 3)
        val tile = Tile(id = 700, symbol = "A", points = 1)
        s = s.copy(board = s.board.copy(placedTiles = mapOf(origCoord to PlacedTile(origCoord, tile, 1))))
        s = withItem(s, 0, ItemType.ROTATE_90, instanceId = 501)

        val beforeCount = s.heldItems(0).size
        val after = ItemModeEngine.useItem(s, 0, 501, ItemTarget.None)
        assertNotNull(after)
        after!!

        // Single-use item must be consumed
        assertEquals(beforeCount - 1, after.heldItems(0).size)
        assertTrue(after.heldItems(0).none { it.instanceId == 501 })

        // (x=5, y=3) on 11x11 rotated 90° clockwise -> (H-1-y, x) = (7, 5)
        val expected = Coord(11 - 1 - 3, 5)
        assertNull(after.board.tileAt(origCoord))
        assertEquals("A", after.board.tileAt(expected)?.tile?.symbol)
    }

    @Test
    fun overwriteTileAllowsStackingOnOccupiedSquareAndScoringValidWord() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-stack", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(2))
        // Place "CAT" across center (4,5)-(6,5)
        val boardTiles = mapOf(
            Coord(4, 5) to PlacedTile(Coord(4, 5), Tile(801, "C", 3), 1),
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(802, "A", 1), 1),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(803, "T", 1), 1)
        )
        val humanRack = listOf(
            Tile(810, "B", 3),
            Tile(811, "S", 1),
            Tile(812, "E", 1)
        )
        s = s.copy(
            board = s.board.copy(placedTiles = boardTiles),
            racks = s.racks + (0 to humanRack)
        )
        s = withItem(s, 0, ItemType.OVERWRITE_TILE, instanceId = 502)

        // Without Tile Stacker, placing 'B' on occupied (4,5) MUST fail
        val blocked = ItemModeEngine.previewPlay(
            s, 0, listOf(TilePlacementInput(Coord(4, 5), 810), TilePlacementInput(Coord(7, 5), 811)), lex
        )
        assertTrue(blocked is MatchEngine.MovePreviewResult.Invalid)

        // Activate Tile Stacker (single-use)
        val armed = ItemModeEngine.useItem(s, 0, 502, ItemTarget.None)!!
        assertEquals(0, armed.overwriteArmedSeat)

        // Now stack 'B' directly on top of 'C' at (4,5) + 'S' at (7,5) -> forms "BATS"!
        val placements = listOf(
            TilePlacementInput(Coord(4, 5), 810),
            TilePlacementInput(Coord(7, 5), 811)
        )
        val pv = ItemModeEngine.previewPlay(armed, 0, placements, lex)
        assertTrue("Expected Valid stacked play, got $pv", pv is MatchEngine.MovePreviewResult.Valid)

        val played = ItemModeEngine.applyPlay(armed, 0, placements, lex)
        assertNotNull(played)
        assertEquals("B", played!!.board.tileAt(Coord(4, 5))?.tile?.symbol)
        assertTrue(Coord(4, 5) in played.stackedCoords)
        assertNull("Overwrite arm must clear after play", played.overwriteArmedSeat)
    }

    @Test
    fun banUnbanLetterAndFreeExchangeWithoutSpendingTurn() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-ban", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(3))
        val rack = listOf(
            Tile(901, "C", 3),
            Tile(902, "A", 1),
            Tile(903, "T", 1),
            Tile(904, "R", 1)
        )
        s = s.copy(racks = s.racks + (0 to rack))
        s = withItem(s, 0, ItemType.BAN_LETTER, instanceId = 503)
        s = withItem(s, 0, ItemType.UNBAN_LETTER, instanceId = 504)

        val banned = ItemModeEngine.useItem(s, 0, 503, ItemTarget.Letter("C"))!!
        assertTrue("C" in banned.bannedLetters)
        assertTrue(banned.hasBannedTilesOnRack(0))

        // Playing "CAT" using banned 'C' must be rejected
        val rejected = ItemModeEngine.previewPlay(
            banned,
            0,
            listOf(
                TilePlacementInput(Coord(5, 5), 901),
                TilePlacementInput(Coord(6, 5), 902),
                TilePlacementInput(Coord(7, 5), 903)
            ),
            lex
        )
        assertTrue(rejected is MatchEngine.MovePreviewResult.Invalid)

        // FREE exchange swaps banned 'C' without advancing activeSeatIndex or turnNumber!
        val swapped = ItemModeEngine.freeExchangeBannedTiles(banned, 0, Random(99))
        assertNotNull(swapped)
        assertEquals(banned.activeSeatIndex, swapped!!.activeSeatIndex)
        assertEquals(banned.turnNumber, swapped.turnNumber)
        assertEquals(rack.size, swapped.racks[0]!!.size)
        assertTrue("Old banned tile 901 must be removed from rack", swapped.racks[0]!!.none { it.id == 901 })

        // Unban lifts embargo
        val unbanned = ItemModeEngine.useItem(swapped, 0, 504, ItemTarget.Letter("C"))!!
        assertFalse("C" in unbanned.bannedLetters)
    }

    @Test
    fun peekOverflowRevealBagExtraTurnScrambleExpandShrinkDoubleWordWildcardForge() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-all", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(4))

        // PEEK_RACK
        s = withItem(s, 0, ItemType.PEEK_RACK, 601)
        s = ItemModeEngine.useItem(s, 0, 601, ItemTarget.Seat(1))!!
        assertEquals(1, s.peekEffectsBySeat[0]?.targetSeatIndex)
        assertEquals(ItemModeEngine.PEEK_DURATION_TURNS, s.peekEffectsBySeat[0]?.turnsRemaining)

        // OVERFLOW_RACK (+3 tiles & +3 rack cap)
        val prevRackSize = s.racks[0]!!.size
        s = withItem(s, 0, ItemType.OVERFLOW_RACK, 602)
        s = ItemModeEngine.useItem(s, 0, 602, ItemTarget.None)!!
        assertEquals(prevRackSize + ItemModeEngine.OVERFLOW_EXTRA_SLOTS, s.racks[0]!!.size)
        assertEquals(s.ruleset.rackSize + ItemModeEngine.OVERFLOW_EXTRA_SLOTS, s.effectiveRackLimit(0))

        // REVEAL_BAG
        s = withItem(s, 0, ItemType.REVEAL_BAG, 603)
        s = ItemModeEngine.useItem(s, 0, 603, ItemTarget.None)!!
        assertTrue(s.isBagRevealed())
        assertEquals(ItemModeEngine.REVEAL_BAG_DURATION_TURNS, s.bagRevealedTurnsLeft)

        // SCRAMBLE_RACK (replace opponent's rack keeping EXACT same tile count!)
        val oppBefore = s.racks[1]!!
        s = withItem(s, 0, ItemType.SCRAMBLE_RACK, 604)
        s = ItemModeEngine.useItem(s, 0, 604, ItemTarget.Seat(1), Random(123))!!
        assertEquals(oppBefore.size, s.racks[1]!!.size)
        assertNotEquals(oppBefore.map { it.id }, s.racks[1]!!.map { it.id })

        // EXPAND_BOARD (11 -> 13) & SHRINK_BOARD (13 -> 11)
        s = withItem(s, 0, ItemType.EXPAND_BOARD, 605)
        s = ItemModeEngine.useItem(s, 0, 605, ItemTarget.None)!!
        assertEquals(13, s.board.width)
        assertEquals(13, s.board.height)

        s = withItem(s, 0, ItemType.SHRINK_BOARD, 606)
        s = ItemModeEngine.useItem(s, 0, 606, ItemTarget.None)!!
        assertEquals(11, s.board.width)
        assertEquals(11, s.board.height)

        // WILDCARD_FORGE (turns chosen rack tile into a Blank)
        val firstNonBlank = s.racks[0]!!.first { !it.isBlank }
        s = withItem(s, 0, ItemType.WILDCARD_FORGE, 607)
        s = ItemModeEngine.useItem(s, 0, 607, ItemTarget.RackTile(firstNonBlank.id))!!
        assertTrue(s.racks[0]!!.first { it.id == firstNonBlank.id }.isBlank)

        // DOUBLE_WORD_BLESSING (doubles score) + EXTRA_TURN (keeps activeSeatIndex = 0!)
        val controlledRack = listOf(Tile(950, "C", 3), Tile(951, "A", 1), Tile(952, "T", 1))
        s = s.copy(racks = s.racks + (0 to controlledRack))
        val placements = listOf(
            TilePlacementInput(Coord(5, 5), 950),
            TilePlacementInput(Coord(6, 5), 951),
            TilePlacementInput(Coord(7, 5), 952)
        )
        val baseScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore

        s = withItem(s, 0, ItemType.DOUBLE_WORD_BLESSING, 608)
        s = ItemModeEngine.useItem(s, 0, 608, ItemTarget.None)!!
        s = withItem(s, 0, ItemType.EXTRA_TURN, 609)
        s = ItemModeEngine.useItem(s, 0, 609, ItemTarget.None)!!

        val doubledScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        assertEquals(baseScore * 2, doubledScore)

        val afterPlay = ItemModeEngine.applyPlay(s, 0, placements, lex)!!
        assertEquals(doubledScore, afterPlay.scores[0])
        assertEquals("EXTRA_TURN must keep human as activeSeatIndex", 0, afterPlay.activeSeatIndex)
    }

    @Test
    fun blitzFrenzyEnablesUnlimitedTurnsAndReturnsToTurnsWhenTimerExpires() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-blitz", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(5))
        s = withItem(s, 0, ItemType.BLITZ_FRENZY, 701)

        val frenzy = ItemModeEngine.useItem(s, 0, 701, ItemTarget.None)!!
        assertTrue(frenzy.isFrenzyActive)
        assertEquals(ItemModeEngine.BLITZ_FRENZY_DURATION_MS, frenzy.frenzyRemainingMs)
        assertTrue(frenzy.frenzyBotStates.containsKey(1))

        // Play back-to-back words during Hyper Blitz without waiting for turn lock!
        val rack = listOf(
            Tile(960, "C", 3), Tile(961, "A", 1), Tile(962, "T", 1),
            Tile(963, "S", 1), Tile(964, "A", 1), Tile(965, "T", 1)
        )
        val seeded = frenzy.copy(racks = frenzy.racks + (0 to rack))
        val first = ItemModeEngine.applyPlay(
            seeded,
            0,
            listOf(
                TilePlacementInput(Coord(5, 5), 960),
                TilePlacementInput(Coord(6, 5), 961),
                TilePlacementInput(Coord(7, 5), 962)
            ),
            lex
        )!!
        assertTrue("Still in frenzy after play", first.isFrenzyActive)

        // Immediately play a second word vertically off 'T' at (7,5) -> "AT" (7,4)-(7,5) or "SAT"
        val second = ItemModeEngine.applyPlay(
            first,
            0,
            listOf(TilePlacementInput(Coord(8, 5), 963)),
            lex
        )
        assertNotNull("Human must be able to play back-to-back during Hyper Blitz", second)

        // Tick down past 30s -> frenzy cleanly ends and returns to normal turns
        val ended = ItemModeEngine.tickFrenzy(second!!, ItemModeEngine.BLITZ_FRENZY_DURATION_MS + 500L, lex)
        assertTrue(ended.frenzyJustEnded)
        assertFalse(ended.session.isFrenzyActive)
        assertEquals(0L, ended.session.frenzyRemainingMs)
    }

    @Test
    fun unlockProgressUnlocksItemsAtMilestonesAndSupportsSandboxAll() {
        val fresh = ItemUnlockProgress()
        assertEquals(5, fresh.unlockedItems().size)
        assertTrue(fresh.isUnlocked(ItemType.ROTATE_90))
        assertFalse(fresh.isUnlocked(ItemType.BAN_LETTER))
        assertFalse(fresh.isUnlocked(ItemType.BLITZ_FRENZY))

        // Playing 3 words unlocks BAN_LETTER; using 2 items unlocks UNBAN_LETTER; winning 1 match unlocks EXPAND_BOARD & BLITZ_FRENZY
        val (p1, unlocked1) = fresh.withRecordedActivity(wordsDelta = 3, itemsUsedDelta = 2, pointsDelta = 120)
        assertTrue(ItemType.BAN_LETTER in unlocked1)
        assertTrue(ItemType.UNBAN_LETTER in unlocked1)
        assertTrue(ItemType.EXTRA_TURN in unlocked1)

        val (p2, unlocked2) = p1.withRecordedActivity(matchesPlayedDelta = 1, matchesWonDelta = 1)
        assertTrue(ItemType.EXPAND_BOARD in unlocked2)
        assertTrue(ItemType.BLITZ_FRENZY in unlocked2)

        // Sandbox unlocks all 14 immediately
        val sandbox = fresh.copy(sandboxAllUnlocked = true)
        assertEquals(ItemType.entries.size, sandbox.unlockedItems().size)
    }
}
