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

        // Unban lifts embargo on next turn and awards +5 Amnesty Bonus
        val nextTurn = swapped.copy(itemsUsedThisTurn = 0)
        val scoreBeforeUnban = nextTurn.scores[0] ?: 0
        val unbanned = ItemModeEngine.useItem(nextTurn, 0, 504, ItemTarget.Letter("C"))!!
        assertFalse("C" in unbanned.bannedLetters)
        assertEquals(scoreBeforeUnban + ItemModeEngine.UNBAN_AMNESTY_BONUS, unbanned.scores[0])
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
        s = withItem(s.copy(itemsUsedThisTurn = 0), 0, ItemType.OVERFLOW_RACK, 602)
        s = ItemModeEngine.useItem(s, 0, 602, ItemTarget.None)!!
        assertEquals(prevRackSize + ItemModeEngine.OVERFLOW_EXTRA_SLOTS, s.racks[0]!!.size)
        assertEquals(s.ruleset.rackSize + ItemModeEngine.OVERFLOW_EXTRA_SLOTS, s.effectiveRackLimit(0))

        // REVEAL_BAG
        s = withItem(s.copy(itemsUsedThisTurn = 0), 0, ItemType.REVEAL_BAG, 603)
        s = ItemModeEngine.useItem(s, 0, 603, ItemTarget.None)!!
        assertTrue(s.isBagRevealed())
        assertEquals(ItemModeEngine.REVEAL_BAG_DURATION_TURNS, s.bagRevealedTurnsLeft)

        // SCRAMBLE_RACK (replace opponent's rack keeping EXACT same tile count + grants 2t shield!)
        val oppBefore = s.racks[1]!!
        s = withItem(s.copy(itemsUsedThisTurn = 0), 0, ItemType.SCRAMBLE_RACK, 604)
        s = ItemModeEngine.useItem(s, 0, 604, ItemTarget.Seat(1), Random(123))!!
        assertEquals(oppBefore.size, s.racks[1]!!.size)
        assertNotEquals(oppBefore.map { it.id }, s.racks[1]!!.map { it.id })
        assertTrue(s.hasScrambleImmunity(1))

        // EXPAND_BOARD (11 -> 13) & SHRINK_BOARD (13 -> 11)
        s = withItem(s.copy(itemsUsedThisTurn = 0), 0, ItemType.EXPAND_BOARD, 605)
        s = ItemModeEngine.useItem(s, 0, 605, ItemTarget.None)!!
        assertEquals(13, s.board.width)
        assertEquals(13, s.board.height)

        s = withItem(s.copy(itemsUsedThisTurn = 0), 0, ItemType.SHRINK_BOARD, 606)
        s = ItemModeEngine.useItem(s, 0, 606, ItemTarget.None)!!
        assertEquals(11, s.board.width)
        assertEquals(11, s.board.height)

        // WILDCARD_FORGE (turns chosen rack tile into a Blank)
        val firstNonBlank = s.racks[0]!!.first { !it.isBlank }
        s = withItem(s.copy(itemsUsedThisTurn = 0), 0, ItemType.WILDCARD_FORGE, 607)
        s = ItemModeEngine.useItem(s, 0, 607, ItemTarget.RackTile(firstNonBlank.id))!!
        assertTrue(s.racks[0]!!.first { it.id == firstNonBlank.id }.isBlank)

        // DOUBLE_WORD_BLESSING (doubles score) on turn A
        val controlledRack = listOf(Tile(950, "C", 3), Tile(951, "A", 1), Tile(952, "T", 1))
        s = s.copy(racks = s.racks + (0 to controlledRack), itemsUsedThisTurn = 0)
        val placements = listOf(
            TilePlacementInput(Coord(5, 5), 950),
            TilePlacementInput(Coord(6, 5), 951),
            TilePlacementInput(Coord(7, 5), 952)
        )
        val baseScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore

        s = withItem(s, 0, ItemType.DOUBLE_WORD_BLESSING, 608)
        s = ItemModeEngine.useItem(s, 0, 608, ItemTarget.None)!!
        val doubledScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        assertEquals(baseScore * 2, doubledScore)

        val afterDouble = ItemModeEngine.applyPlay(s, 0, placements, lex)!!
        assertEquals(doubledScore, afterDouble.scores[0])

        // EXTRA_TURN keeps activeSeatIndex = 0 and flags isOnBonusTurn
        var sExtra = afterDouble.copy(activeSeatIndex = 0, itemsUsedThisTurn = 0)
        sExtra = withItem(sExtra, 0, ItemType.EXTRA_TURN, 609)
        sExtra = ItemModeEngine.useItem(sExtra, 0, 609, ItemTarget.None)!!
        val afterExtraPass = ItemModeEngine.applyPass(sExtra, 0)!!
        assertEquals("EXTRA_TURN must keep human as activeSeatIndex", 0, afterExtraPass.activeSeatIndex)
        assertTrue("Entering extra turn must flag isOnBonusTurn", afterExtraPass.isOnBonusTurn)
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
        assertTrue(
            "Bots must give human at least 2s grace head start in Blitz",
            frenzy.frenzyBotStates[1]!!.remainingDelayMs >= ItemModeEngine.FRENZY_HUMAN_GRACE_MS
        )

        // Items are locked during active Hyper Blitz
        val withExtraItem = withItem(frenzy, 0, ItemType.REVEAL_BAG, 702)
        assertNull("Cannot use items during Hyper Blitz", ItemModeEngine.useItem(withExtraItem, 0, 702))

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

        // Immediately play a second word extending "CAT" -> "CATS"
        val second = ItemModeEngine.applyPlay(
            first,
            0,
            listOf(TilePlacementInput(Coord(8, 5), 963)),
            lex
        )
        assertNotNull("Human must be able to play back-to-back during Hyper Blitz", second)

        // Tick down past 25s -> frenzy cleanly ends and activates 4-turn cooldown
        val ended = ItemModeEngine.tickFrenzy(second!!, ItemModeEngine.BLITZ_FRENZY_DURATION_MS + 500L, lex)
        assertTrue(ended.frenzyJustEnded)
        assertFalse(ended.session.isFrenzyActive)
        assertEquals(0L, ended.session.frenzyRemainingMs)
        assertEquals(ItemModeEngine.FRENZY_COOLDOWN_TURNS, ended.session.frenzyCooldownTurns)

        // Cannot immediately re-trigger Blitz while cooldown > 0
        val withSecondBlitz = withItem(ended.session, 0, ItemType.BLITZ_FRENZY, 703)
        assertNull(ItemModeEngine.useItem(withSecondBlitz, 0, 703))
    }

    @Test
    fun enforcesOneItemPerTurnAndResetsAfterTurnAdvances() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-cap", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(11))
        s = withItem(s, 0, ItemType.REVEAL_BAG, 801)
        s = withItem(s, 0, ItemType.EXPAND_BOARD, 802)

        val afterFirst = ItemModeEngine.useItem(s, 0, 801)
        assertNotNull(afterFirst)
        assertEquals(1, afterFirst!!.itemsUsedThisTurn)
        assertFalse(ItemModeEngine.canUseItem(afterFirst, 0, ItemType.EXPAND_BOARD))
        assertNull("Second item in the same turn must be rejected", ItemModeEngine.useItem(afterFirst, 0, 802))

        // Advance turn twice (human pass -> bot pass -> back to human) -> cap resets
        val afterHumanPass = ItemModeEngine.applyPass(afterFirst, 0)!!
        assertEquals(0, afterHumanPass.itemsUsedThisTurn)
        val backToHuman = ItemModeEngine.applyPass(afterHumanPass, 1)!!
        assertEquals(0, backToHuman.activeSeatIndex)
        assertEquals(0, backToHuman.itemsUsedThisTurn)
        assertNotNull(ItemModeEngine.useItem(backToHuman, 0, 802))
    }

    @Test
    fun timedLetterBansExpireAndCapAtTwoReplacingOldest() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-ban-bal", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(12))
        s = withItem(s, 0, ItemType.BAN_LETTER, 810)
        s = withItem(s, 0, ItemType.BAN_LETTER, 811)
        s = withItem(s, 0, ItemType.BAN_LETTER, 812)

        // Ban 'E' (6t)
        s = ItemModeEngine.useItem(s, 0, 810, ItemTarget.Letter("E"))!!
        assertEquals(ItemModeEngine.BAN_DURATION_TURNS, s.bannedLetterTurnsLeft["E"])

        // Advance 2 turns so 'E' drops to 4t remaining
        s = ItemModeEngine.applyPass(s, 0)!!
        s = ItemModeEngine.applyPass(s, 1)!!
        assertEquals(ItemModeEngine.BAN_DURATION_TURNS - 2, s.bannedLetterTurnsLeft["E"])

        // Ban 'S' (6t) -> now 2 active bans: E (4t), S (6t)
        s = ItemModeEngine.useItem(s, 0, 811, ItemTarget.Letter("S"))!!
        assertEquals(setOf("E", "S"), s.bannedLetters)

        // Ban 'T' on next turn -> cap of 2 replaces oldest ('E')!
        s = s.copy(itemsUsedThisTurn = 0)
        s = ItemModeEngine.useItem(s, 0, 812, ItemTarget.Letter("T"))!!
        assertEquals(ItemModeEngine.MAX_BANNED_LETTERS, s.bannedLetters.size)
        assertFalse("Oldest ban 'E' must be replaced by 3rd ban", "E" in s.bannedLetters)
        assertTrue("S" in s.bannedLetters && "T" in s.bannedLetters)

        // Advance 6 turns (passing resets scoreless if we alternate, so simulate via copy of scoreless) -> bans expire
        repeat(ItemModeEngine.BAN_DURATION_TURNS) {
            val active = s.activeSeatIndex
            s = ItemModeEngine.applyPass(s.copy(consecutiveScorelessTurns = 0), active)!!
        }
        assertTrue("All timed bans must expire after 6 turns", s.bannedLetters.isEmpty())
    }

    @Test
    fun extraTurnCannotChainDuringBonusTurn() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-extra-cap", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(13))
        s = withItem(s, 0, ItemType.EXTRA_TURN, 820)
        s = withItem(s, 0, ItemType.EXTRA_TURN, 821)

        s = ItemModeEngine.useItem(s, 0, 820)!!
        val bonusTurnSession = ItemModeEngine.applyPass(s, 0)!!
        assertEquals(0, bonusTurnSession.activeSeatIndex)
        assertTrue(bonusTurnSession.isOnBonusTurn)
        assertFalse(ItemModeEngine.canUseItem(bonusTurnSession, 0, ItemType.EXTRA_TURN))
        assertNull("Cannot chain Extra Turn during a bonus turn", ItemModeEngine.useItem(bonusTurnSession, 0, 821))
    }

    @Test
    fun doubleWordBlessingCapsBonusAtFortyPoints() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-2x-cap", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(14))
        // Construct high-point tiles ("CAT" with 20+20+20 = 60 base points -> > 40!)
        val highRack = listOf(Tile(970, "C", 20), Tile(971, "A", 20), Tile(972, "T", 20))
        s = s.copy(racks = s.racks + (0 to highRack))
        val placements = listOf(
            TilePlacementInput(Coord(5, 5), 970),
            TilePlacementInput(Coord(6, 5), 971),
            TilePlacementInput(Coord(7, 5), 972)
        )
        val baseScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        assertTrue("Base score must exceed 40 to test cap (was $baseScore)", baseScore > ItemModeEngine.MAX_DOUBLE_WORD_BONUS)

        s = withItem(s, 0, ItemType.DOUBLE_WORD_BLESSING, 830)
        s = ItemModeEngine.useItem(s, 0, 830)!!
        val boostedScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        assertEquals(baseScore + ItemModeEngine.MAX_DOUBLE_WORD_BONUS, boostedScore)
    }

    @Test
    fun stackedSquareCannotBeOverwrittenAgainAndSafeguardsHold() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-safeguards", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(15))

        // Rotate 90° blocked on empty board
        s = withItem(s, 0, ItemType.ROTATE_90, 840)
        assertNull("ROTATE_90 must be rejected on an empty board", ItemModeEngine.useItem(s, 0, 840))

        // Overflow Rack cannot stack twice
        s = withItem(s, 0, ItemType.OVERFLOW_RACK, 841)
        s = withItem(s, 0, ItemType.OVERFLOW_RACK, 842)
        s = ItemModeEngine.useItem(s, 0, 841)!!
        assertNull(
            "OVERFLOW_RACK must not double-stack while already active",
            ItemModeEngine.useItem(s.copy(itemsUsedThisTurn = 0), 0, 842)
        )

        // Already-stacked tile cannot be re-stacked
        val boardTiles = mapOf(
            Coord(4, 5) to PlacedTile(Coord(4, 5), Tile(980, "B", 3), 1),
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(981, "A", 1), 1),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(982, "T", 1), 1)
        )
        val stackedSession = s.copy(
            board = s.board.copy(placedTiles = boardTiles),
            stackedCoords = setOf(Coord(4, 5)),
            overwriteArmedSeat = 0,
            racks = s.racks + (0 to listOf(Tile(983, "C", 3), Tile(984, "S", 1)))
        )
        val restackPreview = ItemModeEngine.previewPlay(
            stackedSession,
            0,
            listOf(TilePlacementInput(Coord(4, 5), 983)),
            lex
        )
        assertTrue("Re-stacking a locked stacked square must fail", restackPreview is MatchEngine.MovePreviewResult.Invalid)
    }

    @Test
    fun shrinkBoardRecyclesEdgeTilesAndBlocksOverSixOuterRingTiles() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-shrink-bal", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(16))

        // Place 2 tiles on the outer ring (x=0) -> shrink succeeds and recycles both tiles back into tileBag!
        val twoEdgeTiles = mapOf(
            Coord(0, 2) to PlacedTile(Coord(0, 2), Tile(990, "Q", 10), 1),
            Coord(0, 3) to PlacedTile(Coord(0, 3), Tile(991, "Z", 10), 1)
        )
        s = s.copy(board = s.board.copy(placedTiles = twoEdgeTiles))
        val bagSizeBefore = s.tileBag.size
        s = withItem(s, 0, ItemType.SHRINK_BOARD, 850)
        val shrunk = ItemModeEngine.useItem(s, 0, 850)!!
        assertEquals(9, shrunk.board.width)
        assertEquals(bagSizeBefore + 2, shrunk.tileBag.size)
        assertTrue(shrunk.tileBag.any { it.id == 990 } && shrunk.tileBag.any { it.id == 991 })

        // Place 7 tiles (> MAX_SHRINK_DROPPED_TILES = 6) on outer ring -> Shrink Board blocked!
        val sevenEdgeTiles = (0 until 7).associate { y ->
            Coord(0, y) to PlacedTile(Coord(0, y), Tile(1000 + y, "A", 1), 1)
        }
        val crowded = shrunk.copy(board = shrunk.board.copy(placedTiles = sevenEdgeTiles), itemsUsedThisTurn = 0)
        val crowdedWithItem = withItem(crowded, 0, ItemType.SHRINK_BOARD, 851)
        assertFalse(ItemModeEngine.canUseItem(crowdedWithItem, 0, ItemType.SHRINK_BOARD))
        assertNull("Shrink must be blocked when > 6 outer-ring tiles would be trimmed", ItemModeEngine.useItem(crowdedWithItem, 0, 851))
    }

    @Test
    fun scrambleRackEnforcesMinBagAndGrantsTwoTurnImmunity() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-scramble-bal", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(17))
        s = withItem(s, 0, ItemType.SCRAMBLE_RACK, 860)
        s = withItem(s, 0, ItemType.SCRAMBLE_RACK, 861)

        // Blocked when bag has < MIN_BAG_FOR_SCRAMBLE tiles
        val tinyBag = s.copy(tileBag = s.tileBag.take(ItemModeEngine.MIN_BAG_FOR_SCRAMBLE - 1))
        assertNull(ItemModeEngine.useItem(tinyBag, 0, 860, ItemTarget.Seat(1)))

        // Succeeds with full bag and grants seat 1 Scramble Immunity for 2 turns
        val afterScramble = ItemModeEngine.useItem(s, 0, 860, ItemTarget.Seat(1))!!
        assertEquals(ItemModeEngine.SCRAMBLE_IMMUNITY_TURNS, afterScramble.scrambleImmunityTurnsBySeat[1])
        assertNull(
            "Cannot immediately re-scramble shielded seat",
            ItemModeEngine.useItem(afterScramble.copy(itemsUsedThisTurn = 0), 0, 861, ItemTarget.Seat(1))
        )

        // After 2 turn advances, immunity expires and seat 1 can be targeted again
        val t1 = ItemModeEngine.applyPass(afterScramble, 0)!!
        val t2 = ItemModeEngine.applyPass(t1, 1)!!
        assertFalse(t2.hasScrambleImmunity(1))
        assertNotNull(ItemModeEngine.useItem(t2, 0, 861, ItemTarget.Seat(1)))
    }

    @Test
    fun sparseItemDropSquaresReplaceBonusesAndEnforceCapacityAndLeaderCap() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        val allItems = ItemType.entries.toList()

        // 1. Leader snowball cap: when leading by >= 40 pts, never drop EXTRA_TURN / BLITZ_FRENZY / DOUBLE_WORD_BLESSING
        val rng = Random(42)
        repeat(100) {
            val drop = ItemModeEngine.pickBalancedPoolItem(
                pool = allItems,
                bannedLetters = emptySet(),
                isTrailing = false,
                isBigLeader = true,
                isOnBonusTurn = false,
                rng = rng
            )
            assertFalse("Leader should not receive Extra Turn snowball drop", drop == ItemType.EXTRA_TURN)
            assertFalse("Leader should not receive Blitz Frenzy snowball drop", drop == ItemType.BLITZ_FRENZY)
            assertFalse("Leader should not receive 2x Golden Word snowball drop", drop == ItemType.DOUBLE_WORD_BLESSING)
        }

        // 2. Item Mode board has zero classic letter/word bonuses and sparse (<= 10%) Item Drop squares
        var s = ItemModeEngine.startSession(
            "it-drops", ruleset, "You", botCount = 1, boardSize = 11, unlockedPool = allItems, rng = Random(18)
        )
        assertTrue(
            "Item Mode must not have letter/word multiplier squares",
            s.board.bonusSquares.values.none { it != BonusSquareType.NONE && it != BonusSquareType.BLOCKED }
        )
        val maxAllowedDrops = (s.board.width * s.board.height * ItemModeEngine.ITEM_DROP_MAX_RATIO).toInt()
        assertTrue("Item Mode must seed sparse Item Drop squares", s.itemDropCoords.isNotEmpty())
        assertTrue(
            "Item Drop squares (${s.itemDropCoords.size}) must be <= 10% ($maxAllowedDrops)",
            s.itemDropCoords.size <= maxAllowedDrops
        )
        assertEquals(ItemModeEngine.STARTING_ITEMS_PER_SEAT, s.heldItems(0).size)
        assertEquals(2, ItemModeEngine.MAX_HELD_ITEMS)

        // 3. Playing onto an Item Drop square awards 1 item, consumes that square, and caps capacity at 2
        val targetDrop = Coord(6, 5)
        val tinyRack = listOf(Tile(1100, "A", 1), Tile(1101, "T", 1))
        s = s.copy(
            inventories = s.inventories + (0 to listOf(ItemInstance(1, ItemType.ROTATE_90))),
            itemDropCoords = setOf(targetDrop),
            racks = s.racks + (0 to tinyRack)
        )
        val afterPickup = ItemModeEngine.applyPlay(
            s,
            0,
            listOf(TilePlacementInput(Coord(5, 5), 1100), TilePlacementInput(targetDrop, 1101)),
            lex,
            rng = Random(19)
        )!!
        assertEquals("Playing across an Item Drop square awards 1 item up to cap 2", 2, afterPickup.heldItems(0).size)
        assertFalse("Consumed Item Drop square must be removed", targetDrop in afterPickup.itemDropCoords)
        assertNotNull("lastAwardedItem should be recorded", afterPickup.lastAwardedItem)

        // 4. Capacity strictly capped at MAX_HELD_ITEMS = 2 even if playing over another Item Drop square
        val secondDrop = Coord(7, 5)
        val atCap = afterPickup.copy(
            activeSeatIndex = 0,
            itemDropCoords = setOf(secondDrop),
            racks = afterPickup.racks + (0 to listOf(Tile(1102, "E", 1)))
        )
        val stillCapped = ItemModeEngine.applyPlay(
            atCap,
            0,
            listOf(TilePlacementInput(secondDrop, 1102)),
            lex,
            rng = Random(20)
        )!!
        assertEquals("Inventory must never exceed MAX_HELD_ITEMS = 2", ItemModeEngine.MAX_HELD_ITEMS, stillCapped.heldItems(0).size)
    }

    @Test
    fun cagedWordsBlocksAdjacentPlaysOverwritesAndTransformsOnBoardShift() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-cage", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(25))
        s = withItem(s, 0, ItemType.CAGED_WORDS, instanceId = 901)

        // Cannot arm CAGED_WORDS on an empty board (would lock the entire game on turn 1)
        assertFalse(ItemModeEngine.canUseItem(s, 0, ItemType.CAGED_WORDS))
        assertNull(ItemModeEngine.useItem(s, 0, 901))

        // Seed an initial uncaged word "AT" at (5,5)-(6,5)
        val initialTiles = mapOf(
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(1200, "A", 1), 1),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(1201, "T", 1), 1)
        )
        s = s.copy(
            board = s.board.copy(placedTiles = initialTiles),
            racks = s.racks + (0 to listOf(Tile(1210, "C", 3), Tile(1211, "E", 1), Tile(1212, "S", 1)))
        )
        assertTrue(ItemModeEngine.canUseItem(s, 0, ItemType.CAGED_WORDS))

        // Arm CAGED_WORDS -> sets cagedWordsArmedSeat and logs an item activation event for splash UI
        val armed = ItemModeEngine.useItem(s, 0, 901)!!
        assertEquals(0, armed.cagedWordsArmedSeat)
        assertTrue(armed.recentEvents.last().isItemActivation)
        assertEquals(ItemType.CAGED_WORDS, armed.recentEvents.last().itemType)

        // Play 'C' at (4,5) to form "CAT" -> (4,5) becomes caged and arm clears
        val afterCagedPlay = ItemModeEngine.applyPlay(
            armed,
            0,
            listOf(TilePlacementInput(Coord(4, 5), 1210)),
            lex
        )!!
        assertNull("cagedWordsArmedSeat must clear after next word", afterCagedPlay.cagedWordsArmedSeat)
        assertTrue("Newly placed tile (4,5) must be caged", Coord(4, 5) in afterCagedPlay.cagedCoords)

        // Future play attempting to play off the caged tile (4,5) (e.g. 'A' at (4,4) forming "AC" or 'S' at (4,6)) must fail
        val opponentSession = afterCagedPlay.copy(
            activeSeatIndex = 1,
            racks = afterCagedPlay.racks + (1 to listOf(Tile(1220, "A", 1), Tile(1221, "T", 1), Tile(1222, "B", 3)))
        )
        val playOffCaged = ItemModeEngine.previewPlay(
            opponentSession,
            1,
            listOf(TilePlacementInput(Coord(4, 6), 1220), TilePlacementInput(Coord(4, 7), 1221)),
            lex
        )
        assertTrue("Playing off a caged tile must be rejected", playOffCaged is MatchEngine.MovePreviewResult.Invalid)

        // Overwriting a caged tile must also be blocked even with OVERWRITE_TILE armed
        val overwriteOnCaged = ItemModeEngine.previewPlay(
            opponentSession.copy(overwriteArmedSeat = 1),
            1,
            listOf(TilePlacementInput(Coord(4, 5), 1222)),
            lex
        )
        assertTrue("Overwriting a caged tile must be rejected", overwriteOnCaged is MatchEngine.MovePreviewResult.Invalid)

        // Rotating the board 90° clockwise rotates cagedCoords accurately: (4,5) on 11x11 -> (11-1-5, 4) = (5,4)
        val readyToRotate = withItem(opponentSession.copy(activeSeatIndex = 0, itemsUsedThisTurn = 0), 0, ItemType.ROTATE_90, 902)
        val rotated = ItemModeEngine.useItem(readyToRotate, 0, 902)!!
        assertTrue(Coord(5, 4) in rotated.cagedCoords)
        assertFalse(Coord(4, 5) in rotated.cagedCoords)

        // Expanding the board shifts cagedCoords by (+1, +1) -> (6,5)
        val readyToExpand = withItem(rotated.copy(itemsUsedThisTurn = 0), 0, ItemType.EXPAND_BOARD, 903)
        val expanded = ItemModeEngine.useItem(readyToExpand, 0, 903)!!
        assertTrue(Coord(6, 5) in expanded.cagedCoords)
    }

    @Test
    fun tileStackerIsSoleStarterAndCatalogCannotBeUnlockedInOneGame() {
        val fresh = ItemUnlockProgress()
        // Tile Stacker (OVERWRITE_TILE) MUST be the only starter item
        assertEquals(listOf(ItemType.OVERWRITE_TILE), fresh.unlockedItems())
        assertTrue(fresh.isUnlocked(ItemType.OVERWRITE_TILE))
        assertFalse(fresh.isUnlocked(ItemType.ROTATE_90))
        assertFalse(fresh.isUnlocked(ItemType.PEEK_RACK))
        assertFalse(fresh.isUnlocked(ItemType.CAGED_WORDS))
        assertFalse(fresh.isUnlocked(ItemType.BAN_LETTER))
        assertFalse(fresh.isUnlocked(ItemType.BLITZ_FRENZY))

        // Starting a fresh session gives players Tile Stacker as their starter item
        val start = ItemModeEngine.startSession(
            sessionId = "it-starter",
            baseRuleset = Ruleset.classic(emptyList()),
            humanName = "You",
            unlockedPool = fresh.unlockedItems(),
            rng = Random(7)
        )
        assertEquals(listOf(ItemType.OVERWRITE_TILE), start.heldItems(0).map { it.type })

        // Simulate a strong single game (1 match played, 1 win, 420 pts, 18 words, 5 items used,
        // 36-pt word, 7-letter word, 4 drops claimed, 2 stacked tiles):
        // Early items unlock, but late/rare/epic items remain locked so you cannot finish in 1 game!
        val (afterGame1, unlocked1) = fresh.withRecordedActivity(
            matchesPlayedDelta = 1,
            matchesWonDelta = 1,
            pointsDelta = 420,
            wordsDelta = 18,
            itemsUsedDelta = 5,
            bestWordScoreObserved = 36,
            longestWordLengthObserved = 7,
            itemDropsClaimedDelta = 4,
            stackedTilesPlayedDelta = 2,
            usedItemType = ItemType.OVERWRITE_TILE
        )
        assertTrue(ItemType.PEEK_RACK in unlocked1)
        assertTrue(ItemType.REVEAL_BAG in unlocked1)
        assertTrue(ItemType.ROTATE_90 in unlocked1)
        assertTrue("Single game must unlock <= 5 total items (was ${afterGame1.unlockedItems().size})", afterGame1.unlockedItems().size <= 5)
        assertFalse(afterGame1.isUnlocked(ItemType.BAN_LETTER))
        assertFalse(afterGame1.isUnlocked(ItemType.CAGED_WORDS))
        assertFalse(afterGame1.isUnlocked(ItemType.OVERFLOW_RACK))
        assertFalse(afterGame1.isUnlocked(ItemType.EXPAND_BOARD))
        assertFalse(afterGame1.isUnlocked(ItemType.SHRINK_BOARD))
        assertFalse(afterGame1.isUnlocked(ItemType.SCRAMBLE_RACK))
        assertFalse(afterGame1.isUnlocked(ItemType.DOUBLE_WORD_BLESSING))
        assertFalse(afterGame1.isUnlocked(ItemType.EXTRA_TURN))
        assertFalse(afterGame1.isUnlocked(ItemType.WILDCARD_FORGE))
        assertFalse(afterGame1.isUnlocked(ItemType.BLITZ_FRENZY))

        // Compound progress fraction smoothly reflects partial completion (e.g. BAN_LETTER needs 2 matches & 20 words)
        val banFrac = afterGame1.progressFraction(ItemType.BAN_LETTER)
        assertTrue("Expected partial progress for BAN_LETTER, got $banFrac", banFrac > 0.5f && banFrac < 1.0f)

        // Multi-match career with diverse item usage unlocks mid & epic tiers
        var prog = afterGame1
        for (t in listOf(ItemType.PEEK_RACK, ItemType.REVEAL_BAG, ItemType.ROTATE_90, ItemType.BAN_LETTER, ItemType.CAGED_WORDS)) {
            prog = prog.withRecordedActivity(usedItemType = t).first
        }
        val (veteran, _) = prog.withRecordedActivity(
            matchesPlayedDelta = 8,
            matchesWonDelta = 7,
            pointsDelta = 2_000,
            wordsDelta = 40,
            itemsUsedDelta = 25,
            itemDropsClaimedDelta = 10
        )
        assertEquals(ItemType.entries.size, veteran.unlockedItems().size)

        // Sandbox still unlocks all 15 immediately
        val sandbox = fresh.copy(sandboxAllUnlocked = true)
        assertEquals(15, ItemType.entries.size)
        assertEquals(ItemType.entries.size, sandbox.unlockedItems().size)
    }

    @Test
    fun dropRatesScaleInverselyWithItemBenefitAndPlayerUsageFrequency() {
        val allItems = ItemType.entries.toList()

        // 1. Benefit balancing: light intel items (powerRating=1) have strictly higher drop probability
        //    than game-defining spikes (powerRating=5) when usage counts are equal.
        val baselineProbs = ItemModeEngine.computeNormalizedDropProbabilities(
            pool = allItems,
            playerItemUsageCounts = emptyMap(),
            bannedLetters = setOf("E")
        )
        assertEquals(1.0, baselineProbs.values.sum(), 1e-6)
        assertTrue(baselineProbs[ItemType.REVEAL_BAG]!! > baselineProbs[ItemType.OVERWRITE_TILE]!!)
        assertTrue(baselineProbs[ItemType.OVERWRITE_TILE]!! > baselineProbs[ItemType.DOUBLE_WORD_BLESSING]!!)
        assertTrue(baselineProbs[ItemType.DOUBLE_WORD_BLESSING]!! > baselineProbs[ItemType.EXTRA_TURN]!!)
        assertTrue(baselineProbs[ItemType.PEEK_RACK]!! > baselineProbs[ItemType.BLITZ_FRENZY]!! * 3.0)

        // 2. Inverse player-usage weighting: heavily using an item reduces its drop probability
        //    relative to an equally powered unused item, and never hits 0.
        val heavyStackerUsage = mapOf(ItemType.OVERWRITE_TILE.id to 12)
        val afterHeavyUseProbs = ItemModeEngine.computeNormalizedDropProbabilities(
            pool = listOf(ItemType.OVERWRITE_TILE, ItemType.BAN_LETTER, ItemType.SHRINK_BOARD),
            playerItemUsageCounts = heavyStackerUsage
        )
        assertTrue(
            "Heavily used Tile Stacker must drop far less often than unused equal-power Ban Letter",
            afterHeavyUseProbs[ItemType.OVERWRITE_TILE]!! < afterHeavyUseProbs[ItemType.BAN_LETTER]!! * 0.4
        )
        assertTrue(
            "Heavily used item must still keep a non-zero floor drop chance",
            afterHeavyUseProbs[ItemType.OVERWRITE_TILE]!! > 0.05
        )

        // 3. Relative excess normalization: even if all items have been used 50+ times, the least-used
        //    item still maintains a clear drop advantage over a more heavily used item.
        val veteranUsage = mapOf(
            ItemType.OVERWRITE_TILE.id to 70,
            ItemType.BAN_LETTER.id to 50
        )
        val veteranProbs = ItemModeEngine.computeNormalizedDropProbabilities(
            pool = listOf(ItemType.OVERWRITE_TILE, ItemType.BAN_LETTER),
            playerItemUsageCounts = veteranUsage
        )
        assertTrue(veteranProbs[ItemType.BAN_LETTER]!! > veteranProbs[ItemType.OVERWRITE_TILE]!! * 3.0)

        // 4. Empirical sampling confirms heavily used item drops far less often than unused equal-power item
        val rng = Random(2026)
        var stackerDrops = 0
        var banDrops = 0
        repeat(1000) {
            when (
                ItemModeEngine.pickBalancedPoolItem(
                    pool = listOf(ItemType.OVERWRITE_TILE, ItemType.BAN_LETTER),
                    bannedLetters = emptySet(),
                    isTrailing = false,
                    isBigLeader = false,
                    isOnBonusTurn = false,
                    playerItemUsageCounts = mapOf(ItemType.OVERWRITE_TILE.id to 16),
                    rng = rng
                )
            ) {
                ItemType.OVERWRITE_TILE -> stackerDrops++
                ItemType.BAN_LETTER -> banDrops++
                else -> Unit
            }
        }
        assertTrue("Expected BAN_LETTER ($banDrops) to drop much more often than heavily used OVERWRITE_TILE ($stackerDrops)", banDrops > stackerDrops * 3)

        // 5. Using an item during a session immediately increments session.playerItemUsageCounts
        val s = withItem(
            ItemModeEngine.startSession("it-use-track", Ruleset.classic(emptyList()), "You", rng = Random(9)),
            0,
            ItemType.REVEAL_BAG,
            950
        )
        val used = ItemModeEngine.useItem(s, 0, 950)!!
        assertEquals(1, used.playerItemUsageCounts[ItemType.REVEAL_BAG.id])
    }
}
