package com.competitivewords.core

import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemTarget
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockFeatDetector
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.ScoreBreakdownBuilder
import com.competitivewords.core.engine.ScoreEntryKind
import com.competitivewords.core.engine.ScoreBreakdownEntry
import com.competitivewords.core.lexicon.CompositeLexicon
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

    private val sharedLexicon: CompositeLexicon by lazy {
        CoreTestFixtures.lexicon(
            listOf(
                "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "BE", "DO", "GO", "NO", "SO", "UP", "WE",
                "CAT", "BAT", "RAT", "HAT", "MAT", "SAT", "PAT", "CAR", "BAR", "TAR", "DOG", "TAG", "TAB",
                "CATS", "BATS", "RATS", "HATS", "MATS", "STAR", "RATE", "TARE", "TEAR", "CART", "PART",
                "STONE", "TONE", "NOTE", "ATE", "EAT", "TEA", "SEA", "SET", "NET", "TEN", "TAN", "PAN", "CAP"
            ),
            splitDigraphs = false,
            id = "en-item-test"
        )
    }

    private fun testLexicon(): CompositeLexicon = sharedLexicon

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
        val bonusCoord = Coord(2, 1)
        s = s.copy(
            board = s.board.copy(
                placedTiles = mapOf(origCoord to PlacedTile(origCoord, tile, 1)),
                bonusSquares = mapOf(bonusCoord to BonusSquareType.QUADRUPLE_LETTER)
            )
        )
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

        // The off-center bonus (2, 1) must move to (H-1-1, 2) = (9, 2) and leave its old square.
        assertEquals(BonusSquareType.QUADRUPLE_LETTER, after.board.bonusAt(Coord(9, 2)))
        assertEquals(BonusSquareType.NONE, after.board.bonusAt(bonusCoord))
        assertEquals(1, after.board.bonusSquares.count { it.value != BonusSquareType.NONE })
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
        // The same replacement on an unstacked square succeeds, so the rejection is about stacking.
        val unstackedPreview = ItemModeEngine.previewPlay(
            stackedSession.copy(stackedCoords = emptySet()),
            0,
            listOf(TilePlacementInput(Coord(4, 5), 983)),
            lex
        )
        assertTrue("Overwriting an unstacked square must be valid, got $unstackedPreview", unstackedPreview is MatchEngine.MovePreviewResult.Valid)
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

        // Every unlockable item is bound 1:1 to a unique official AchievementId
        val unlockables = ItemType.entries.filter { it != ItemType.OVERWRITE_TILE }
        assertEquals(28, unlockables.size)
        val linkedAchievements = unlockables.mapNotNull { it.requiredAchievement }
        assertEquals(28, linkedAchievements.size)
        assertEquals(28, linkedAchievements.toSet().size)

        // Starting a fresh session gives players Tile Stacker as their starter item
        val start = ItemModeEngine.startSession(
            sessionId = "it-starter",
            baseRuleset = Ruleset.classic(emptyList()),
            humanName = "You",
            unlockedPool = fresh.unlockedItems(),
            rng = Random(7)
        )
        assertEquals(listOf(ItemType.OVERWRITE_TILE), start.heldItems(0).map { it.type })

        // Simulate a solid ordinary Game 1 (win, 1 drop claimed, 1 stacked tile, 22-pt 4-letter word)
        // without specialized feats (no palindromes, target words, 2x2/3x3 grids, 8+ letter words, or cross-mode badges):
        // Early starter-friendly items unlock, while specialized & cross-mode items remain locked!
        val (afterGame1, unlocked1) = fresh.withRecordedActivity(
            matchesPlayedDelta = 1,
            matchesWonDelta = 1,
            pointsDelta = 180,
            wordsDelta = 10,
            itemsUsedDelta = 2,
            bestWordScoreObserved = 22,
            longestWordLengthObserved = 4,
            itemDropsClaimedDelta = 1,
            stackedTilesPlayedDelta = 1,
            usedItemType = ItemType.OVERWRITE_TILE
        )
        assertTrue(ItemType.PEEK_RACK in unlocked1)
        assertTrue(ItemType.ROTATE_90 in unlocked1)
        assertTrue(ItemType.HOTSPOT_DOUBLE_LETTER in unlocked1)
        assertFalse(afterGame1.isUnlocked(ItemType.REVEAL_BAG))
        assertFalse(afterGame1.isUnlocked(ItemType.FREE_MULLIGAN))
        assertFalse(afterGame1.isUnlocked(ItemType.BALANCED_DRAFT))
        assertFalse(afterGame1.isUnlocked(ItemType.DROP_BEACON))
        assertFalse(afterGame1.isUnlocked(ItemType.BAN_LETTER))
        assertFalse(afterGame1.isUnlocked(ItemType.UNBAN_LETTER))
        assertFalse(afterGame1.isUnlocked(ItemType.CAGED_WORDS))
        assertFalse(afterGame1.isUnlocked(ItemType.CAGE_BREAKER))
        assertFalse(afterGame1.isUnlocked(ItemType.HOTSPOT_TRIPLE_LETTER))
        assertFalse(afterGame1.isUnlocked(ItemType.GILD_TILE))
        assertFalse(afterGame1.isUnlocked(ItemType.OVERFLOW_RACK))
        assertFalse(afterGame1.isUnlocked(ItemType.ISLAND_ANCHOR))
        assertFalse(afterGame1.isUnlocked(ItemType.EXPAND_BOARD))
        assertFalse(afterGame1.isUnlocked(ItemType.SHRINK_BOARD))
        assertFalse(afterGame1.isUnlocked(ItemType.SCRAMBLE_RACK))
        assertFalse(afterGame1.isUnlocked(ItemType.HOTSPOT_DOUBLE_WORD))
        assertFalse(afterGame1.isUnlocked(ItemType.DOUBLE_WORD_BLESSING))
        assertFalse(afterGame1.isUnlocked(ItemType.TILE_CLONE))
        assertFalse(afterGame1.isUnlocked(ItemType.EXTRA_TURN))
        assertFalse(afterGame1.isUnlocked(ItemType.MIRROR_CHARM))
        assertFalse(afterGame1.isUnlocked(ItemType.WILDCARD_FORGE))
        assertFalse(afterGame1.isUnlocked(ItemType.HOTSPOT_TRIPLE_WORD))
        assertFalse(afterGame1.isUnlocked(ItemType.WORD_ZAPPER))
        assertFalse(afterGame1.isUnlocked(ItemType.WORD_STEALER))
        assertFalse(afterGame1.isUnlocked(ItemType.BLITZ_FRENZY))

        // Partial progress fraction reflects partial completion (REVEAL_BAG needs 2 drops, 1 claimed -> 0.5)
        assertEquals(0.5f, afterGame1.progressFraction(ItemType.REVEAL_BAG), 0.001f)
        // WILDCARD_FORGE needs an 8-letter word, longest observed 4 -> 0.5
        assertEquals(0.5f, afterGame1.progressFraction(ItemType.WILDCARD_FORGE), 0.001f)

        // Completing varied feats + cross-mode achievements unlocks all 29 items cleanly without grinding
        val (withAllFeats, _) = afterGame1.withRecordedActivity(
            bestWordScoreObserved = 42,
            longestWordLengthObserved = 8,
            itemDropsClaimedDelta = 1,
            wordsFormedInTurnObserved = 2,
            palindromesPlayedDelta = 1,
            grid2x2Delta = 1,
            grid3x3Delta = 1,
            doubleLetterWordsDelta = 1,
            highValueTileWordsDelta = 1,
            edgeTilesDelta = 1,
            cornerTilesDelta = 1,
            playedWordsUpper = setOf("STAR", "GOLD", "ZAP", "ECHO")
        )
        val (veteran, syncedItems) = withAllFeats.withSyncedAchievements(
            setOf(
                com.competitivewords.core.engine.AchievementId.ARCHITECT,
                com.competitivewords.core.engine.AchievementId.SOLITAIRE_250,
                com.competitivewords.core.engine.AchievementId.WRAP_NAVIGATOR,
                com.competitivewords.core.engine.AchievementId.FOUR_WAY_THINKER,
                com.competitivewords.core.engine.AchievementId.FIRST_BINGO,
                com.competitivewords.core.engine.AchievementId.MIRROR_MASTER,
                com.competitivewords.core.engine.AchievementId.BEAT_HARD_AI
            )
        )
        assertEquals(
            setOf(
                ItemType.DROP_BEACON,
                ItemType.ISLAND_ANCHOR,
                ItemType.SHRINK_BOARD,
                ItemType.SCRAMBLE_RACK,
                ItemType.EXTRA_TURN,
                ItemType.MIRROR_CHARM,
                ItemType.WORD_STEALER
            ),
            syncedItems.toSet()
        )
        assertEquals(29, ItemType.entries.size)
        assertEquals(ItemType.entries.size, veteran.unlockedItems().size)

        // Sandbox still unlocks all 29 immediately
        val sandbox = fresh.copy(sandboxAllUnlocked = true)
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

    @Test
    fun overflowRackRefillsOnlyToBaseRackSizeOnExpiringTurn() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-overflow-exp", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(31))
        val seededRack = listOf(
            Tile(2100, "C", 3), Tile(2101, "A", 1), Tile(2102, "T", 1),
            Tile(2103, "S", 1), Tile(2104, "E", 1), Tile(2105, "R", 1),
            Tile(2106, "N", 1), Tile(2107, "O", 1), Tile(2108, "I", 1),
            Tile(2109, "L", 1)
        )
        // Simulate expiring turn (turnsLeft == 1) with a 10-tile rack
        s = s.copy(
            racks = s.racks + (0 to seededRack),
            extraRackTurnsLeftBySeat = mapOf(0 to 1)
        )
        val afterExpiringPlay = ItemModeEngine.applyPlay(
            session = s,
            seatIndex = 0,
            placements = listOf(
                TilePlacementInput(Coord(4, 5), 2100),
                TilePlacementInput(Coord(5, 5), 2101),
                TilePlacementInput(Coord(6, 5), 2102)
            ),
            lexicon = lex,
            rng = Random(32)
        )!!
        assertNull("Overflow duration must expire after the 2nd turn", afterExpiringPlay.extraRackTurnsLeftBySeat[0])
        assertEquals(
            "Expiring overflow turn must not refill back up to 10 tiles",
            ruleset.rackSize,
            afterExpiringPlay.racks[0]!!.size
        )
    }

    @Test
    fun multiplayerScalesTimedDurationsAndScrambleImmunityBySeatCount() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-4p-scale", ruleset, "You", botCount = 3, boardSize = 11, rng = Random(33))
        assertEquals(4, s.seats.size)

        // Scramble immunity scales to 4 turns in a 4-seat game so the target isn't re-scrambled before their turn
        s = withItem(s, 0, ItemType.SCRAMBLE_RACK, 2201)
        val afterScramble = ItemModeEngine.useItem(s, 0, 2201, ItemTarget.Seat(1), Random(34))!!
        assertEquals(4, afterScramble.scrambleImmunityTurnsBySeat[1])

        // Ban duration scales to 8 turns in a 4-seat game (2 full rounds)
        val withBan = withItem(afterScramble.copy(itemsUsedThisTurn = 0), 0, ItemType.BAN_LETTER, 2202)
        val afterBan = ItemModeEngine.useItem(withBan, 0, 2202, ItemTarget.Letter("E"))!!
        assertEquals(8, afterBan.bannedLetterTurnsLeft["E"])

        // Reveal Bag scales to 8 turns in a 4-seat game
        val withReveal = withItem(afterBan.copy(itemsUsedThisTurn = 0), 0, ItemType.REVEAL_BAG, 2203)
        val afterReveal = ItemModeEngine.useItem(withReveal, 0, 2203)!!
        assertEquals(8, afterReveal.bagRevealedTurnsLeft)

        // Hyper Blitz cooldown scales to 8 turns in a 4-seat game
        val withBlitz = withItem(afterReveal.copy(itemsUsedThisTurn = 0), 0, ItemType.BLITZ_FRENZY, 2204)
        val frenzy = ItemModeEngine.useItem(withBlitz, 0, 2204)!!
        val ended = ItemModeEngine.tickFrenzy(frenzy, ItemModeEngine.BLITZ_FRENZY_DURATION_MS + 500L, lex)
        assertEquals(8, ended.session.frenzyCooldownTurns)
    }

    @Test
    fun cagedWordsEnforcesBoardCapAndHasTierThreePowerRating() {
        assertEquals(3, ItemType.CAGED_WORDS.powerRating)
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-cage-cap", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(35))
        val cap = ItemModeEngine.maxCagedTilesForBoard(s.board)
        assertTrue("11x11 board cage cap should be at least 6", cap >= 6)

        val placed = (0 until cap).associate { i ->
            Coord(i % 11, i / 11) to PlacedTile(Coord(i % 11, i / 11), Tile(2300 + i, "A", 1), 1)
        }
        s = withItem(
            s.copy(
                board = s.board.copy(placedTiles = placed),
                cagedCoords = placed.keys
            ),
            0,
            ItemType.CAGED_WORDS,
            2350
        )
        assertFalse("CAGED_WORDS must be blocked once board reaches cage cap", ItemModeEngine.canUseItem(s, 0, ItemType.CAGED_WORDS))
        assertNull(ItemModeEngine.useItem(s, 0, 2350))
    }

    @Test
    fun fullInventoryItemDropSquareGrantsConsolationBonus() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-drop-bonus", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(36))
        val dropCoord = Coord(6, 5)
        val rack = listOf(Tile(2400, "A", 1), Tile(2401, "T", 1))
        s = s.copy(
            inventories = s.inventories + (0 to listOf(ItemInstance(1, ItemType.ROTATE_90), ItemInstance(2, ItemType.PEEK_RACK))),
            itemDropCoords = setOf(dropCoord),
            racks = s.racks + (0 to rack)
        )
        val placements = listOf(TilePlacementInput(Coord(5, 5), 2400), TilePlacementInput(dropCoord, 2401))
        val baseScore = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        val after = ItemModeEngine.applyPlay(s, 0, placements, lex, rng = Random(37))!!
        assertEquals(ItemModeEngine.MAX_HELD_ITEMS, after.heldItems(0).size)
        assertEquals(
            "Covering an Item Drop square with full inventory must award +${ItemModeEngine.FULL_INVENTORY_DROP_BONUS_PTS} pts",
            baseScore + ItemModeEngine.FULL_INVENTORY_DROP_BONUS_PTS,
            after.scores[0]
        )
    }

    @Test
    fun freeExchangeBannedTilesIsTurnGatedAndUnbanStaysLockedInGameOne() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-ban-gate", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(38))
        s = s.copy(
            activeSeatIndex = 1,
            bannedLetterTurnsLeft = mapOf("C" to 6),
            racks = s.racks + (0 to listOf(Tile(2500, "C", 3), Tile(2501, "A", 1)))
        )
        assertNull(
            "Out-of-turn freeExchangeBannedTiles must be rejected outside Hyper Blitz",
            ItemModeEngine.freeExchangeBannedTiles(s, seatIndex = 0, rng = Random(39))
        )

        // UNBAN_LETTER unlocks via FIVE_LETTER_WORD (5+ letter word) rather than match count grind
        val (fourLetterOnly, _) = ItemUnlockProgress().withRecordedActivity(
            longestWordLengthObserved = 4
        )
        assertFalse("UNBAN_LETTER must stay locked on a 4-letter word", fourLetterOnly.isUnlocked(ItemType.UNBAN_LETTER))
        val (fiveLetterPlayed, unlockedFive) = fourLetterOnly.withRecordedActivity(
            longestWordLengthObserved = 5
        )
        assertTrue("UNBAN_LETTER must unlock on a 5-letter word", fiveLetterPlayed.isUnlocked(ItemType.UNBAN_LETTER))
        assertTrue(ItemType.UNBAN_LETTER in unlockedFive)
    }

    @Test
    fun goingOutInItemModeAwardsCappedGoOutBonus() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-go-out", ruleset, "You", botCount = 2, boardSize = 11, rng = Random(40))
        // Empty bag; seat 0 plays its last 2 tiles "AT". Seat 1 holds 28 pts (per-rack cap 20) and
        // seat 2 holds 4 pts, so the uncapped bonus 20 + 4 = 24 also exceeds the total-bonus cap of 20.
        val humanLastTiles = listOf(Tile(2600, "A", 1), Tile(2601, "T", 1))
        val botLeftover = listOf(Tile(2610, "Q", 10), Tile(2611, "Z", 10), Tile(2612, "X", 8))
        val bot2Leftover = listOf(Tile(2620, "V", 4))
        s = s.copy(
            tileBag = emptyList(),
            itemDropCoords = emptySet(),
            racks = mapOf(0 to humanLastTiles, 1 to botLeftover, 2 to bot2Leftover),
            scores = mapOf(0 to 50, 1 to 50, 2 to 50)
        )
        val placements = listOf(TilePlacementInput(Coord(5, 5), 2600), TilePlacementInput(Coord(6, 5), 2601))
        val wordPts = (ItemModeEngine.previewPlay(s, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        val finished = ItemModeEngine.applyPlay(s, 0, placements, lex, rng = Random(41))!!
        assertTrue(finished.isFinished)
        assertEquals(20, ItemModeEngine.ENDGAME_RACK_PENALTY_CAP)
        assertEquals("Per-rack deduction capped at 20", 50 - 20, finished.scores[1])
        assertEquals("Second opponent loses its full 4 pts", 50 - 4, finished.scores[2])
        assertEquals("Total go-out bonus capped at 20, not 24", 50 + wordPts + 20, finished.scores[0])
    }

    @Test
    fun freeMulliganSwapsUpToThreeTilesWithoutSpendingTurn() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-mulligan", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(42))
        val rack = listOf(
            Tile(3001, "Q", 10), Tile(3002, "Z", 10), Tile(3003, "X", 8),
            Tile(3004, "A", 1), Tile(3005, "E", 1), Tile(3006, "T", 1), Tile(3007, "S", 1)
        )
        val bag = listOf(Tile(3010, "R", 1), Tile(3011, "N", 1), Tile(3012, "O", 1), Tile(3013, "L", 1))
        s = withItem(s.copy(racks = s.racks + (0 to rack), tileBag = bag), 0, ItemType.FREE_MULLIGAN, 3100)

        // Rejects empty selection or >3 tiles
        assertNull(ItemModeEngine.useItem(s, 0, 3100, ItemTarget.RackTiles(emptyList()), Random(43)))
        assertNull(ItemModeEngine.useItem(s, 0, 3100, ItemTarget.RackTiles(listOf(3001, 3002, 3003, 3004)), Random(43)))

        // Valid 3-tile swap preserves turn & consecutiveScorelessTurns
        val after = ItemModeEngine.useItem(s, 0, 3100, ItemTarget.RackTiles(listOf(3001, 3002, 3003)), Random(43))!!
        assertEquals(0, after.activeSeatIndex)
        assertEquals(0, after.consecutiveScorelessTurns)
        assertEquals(7, after.racks[0]!!.size)
        assertEquals(4, after.tileBag.size)
        assertTrue(after.racks[0]!!.none { it.id in setOf(3001, 3002, 3003) })
        assertTrue(setOf(3001, 3002, 3003).all { id -> after.tileBag.any { it.id == id } })
    }

    @Test
    fun balancedDraftDrawsRequestedVowelsOrConsonantsWithoutSpendingTurn() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-draft", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(44))
        val consonantRack = listOf(
            Tile(3201, "B", 3), Tile(3202, "C", 3), Tile(3203, "D", 2),
            Tile(3204, "G", 2), Tile(3205, "T", 1), Tile(3206, "R", 1), Tile(3207, "N", 1)
        )
        val mixedBag = listOf(
            Tile(3210, "A", 1), Tile(3211, "E", 1), Tile(3212, "K", 5), Tile(3213, "M", 3)
        )
        s = withItem(s.copy(racks = s.racks + (0 to consonantRack), tileBag = mixedBag), 0, ItemType.BALANCED_DRAFT, 3250)

        val draftedVowels = ItemModeEngine.useItem(s, 0, 3250, ItemTarget.DraftPreference(wantVowels = true), Random(45))!!
        assertEquals(0, draftedVowels.activeSeatIndex)
        assertEquals(7, draftedVowels.racks[0]!!.size)
        assertEquals(2, draftedVowels.racks[0]!!.count { ItemModeEngine.isVowelSymbol(it.symbol) })

        // Requesting consonants when bag has consonants pulls consonants
        val s2 = withItem(
            draftedVowels.copy(
                itemsUsedThisTurn = 0,
                racks = draftedVowels.racks + (0 to listOf(
                    Tile(3301, "A", 1), Tile(3302, "E", 1), Tile(3303, "I", 1),
                    Tile(3304, "O", 1), Tile(3305, "U", 1), Tile(3306, "A", 1), Tile(3307, "E", 1)
                )),
                tileBag = listOf(Tile(3310, "T", 1), Tile(3311, "S", 1), Tile(3312, "A", 1))
            ),
            0,
            ItemType.BALANCED_DRAFT,
            3251
        )
        val draftedConsonants = ItemModeEngine.useItem(s2, 0, 3251, ItemTarget.DraftPreference(wantVowels = false), Random(46))!!
        assertEquals(2, draftedConsonants.racks[0]!!.count { !ItemModeEngine.isVowelSymbol(it.symbol) && !it.isBlank })
    }

    @Test
    fun cageBreakerShattersLocalCagesAwardsBonusAndIsFilteredWhenNoCages() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-cage-break", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(47))

        // Unusable & filtered from drops when no caged tiles exist
        assertFalse(ItemModeEngine.canUseItem(s, 0, ItemType.CAGE_BREAKER))
        val noCageProbs = ItemModeEngine.computeNormalizedDropProbabilities(
            pool = listOf(ItemType.CAGE_BREAKER, ItemType.PEEK_RACK),
            playerItemUsageCounts = emptyMap(),
            hasCagedTiles = false
        )
        assertEquals("Only Peek Rack is eligible with no cages", setOf(ItemType.PEEK_RACK), noCageProbs.filterValues { it > 0.0 }.keys)
        val withCageProbs = ItemModeEngine.computeNormalizedDropProbabilities(
            pool = listOf(ItemType.CAGE_BREAKER, ItemType.PEEK_RACK),
            playerItemUsageCounts = emptyMap(),
            hasCagedTiles = true
        )
        assertTrue((withCageProbs[ItemType.CAGE_BREAKER] ?: 0.0) > 0.0)

        val center = Coord(5, 5)
        val adjacent = Coord(6, 6) // Chebyshev distance 1 -> shattered
        val distant = Coord(1, 1)  // Chebyshev distance 4 -> untouched
        val placed = mapOf(
            center to PlacedTile(center, Tile(3401, "C", 3), 1),
            adjacent to PlacedTile(adjacent, Tile(3402, "A", 1), 1),
            distant to PlacedTile(distant, Tile(3403, "T", 1), 1)
        )
        s = withItem(
            s.copy(
                board = s.board.copy(placedTiles = placed),
                cagedCoords = setOf(center, adjacent, distant),
                scores = mapOf(0 to 20, 1 to 20)
            ),
            0,
            ItemType.CAGE_BREAKER,
            3450
        )
        assertTrue(ItemModeEngine.canUseItem(s, 0, ItemType.CAGE_BREAKER))
        val after = ItemModeEngine.useItem(s, 0, 3450, ItemTarget.BoardCoord(center))!!
        assertFalse(center in after.cagedCoords)
        assertFalse(adjacent in after.cagedCoords)
        assertTrue("Distant cage outside 3x3 zone must stay intact", distant in after.cagedCoords)
        assertEquals(20 + ItemModeEngine.CAGE_BREAKER_BONUS, after.scores[0])
    }

    @Test
    fun dropBeaconSpawnsDropSquaresUpToBoardCap() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-beacon", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(48))
        s = withItem(s.copy(itemDropCoords = setOf(Coord(0, 0))), 0, ItemType.DROP_BEACON, 3500)

        assertTrue(ItemModeEngine.canUseItem(s, 0, ItemType.DROP_BEACON))
        val after = ItemModeEngine.useItem(s, 0, 3500, ItemTarget.None, Random(49))!!
        assertEquals(1 + ItemModeEngine.DROP_BEACON_SPAWN_COUNT, after.itemDropCoords.size)

        // When already at board drop cap, Drop Beacon cannot be used
        val cap = ItemModeEngine.maxDropBeaconCount(after.board)
        val filledDrops = (0 until cap).map { Coord(it % 11, it / 11) }.toSet()
        val capped = withItem(after.copy(itemsUsedThisTurn = 0, itemDropCoords = filledDrops), 0, ItemType.DROP_BEACON, 3501)
        assertFalse(ItemModeEngine.canUseItem(capped, 0, ItemType.DROP_BEACON))
        assertNull(ItemModeEngine.useItem(capped, 0, 3501, ItemTarget.None, Random(50)))
    }

    @Test
    fun hotspotSeedVariantsPlantBonusesScoreOnceShiftOnTransformAndBlockLeaderTripleWord() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-hotspot", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(51))
        val target2L = Coord(6, 5)
        val target3L = Coord(7, 5)
        val target2W = Coord(5, 6)
        val target3W = Coord(5, 7)

        // Ensure target squares have no pre-existing bonus so they are valid hotspot targets
        val cleanBonuses = s.board.bonusSquares - setOf(target2L, target3L, target2W, target3W)
        s = s.copy(board = s.board.copy(bonusSquares = cleanBonuses), itemDropCoords = emptySet())

        // Test all 4 Hotspot Seed variants plant their exact BonusSquareType
        val pairs = listOf(
            ItemType.HOTSPOT_DOUBLE_LETTER to (target2L to BonusSquareType.DOUBLE_LETTER),
            ItemType.HOTSPOT_TRIPLE_LETTER to (target3L to BonusSquareType.TRIPLE_LETTER),
            ItemType.HOTSPOT_DOUBLE_WORD to (target2W to BonusSquareType.DOUBLE_WORD),
            ItemType.HOTSPOT_TRIPLE_WORD to (target3W to BonusSquareType.TRIPLE_WORD)
        )
        var cur = s
        pairs.forEachIndexed { idx, (itemType, pair) ->
            val (coord, expectedBonus) = pair
            assertEquals(expectedBonus, itemType.hotspotBonusType)
            cur = withItem(cur.copy(itemsUsedThisTurn = 0), 0, itemType, 3600 + idx)
            cur = ItemModeEngine.useItem(cur, 0, 3600 + idx, ItemTarget.BoardCoord(coord))!!
            assertEquals(expectedBonus, cur.board.bonusSquares[coord])
        }

        // Playing "AT" across (5,5)-(6,5) triggers the planted 2L at (6,5) and consumes that seeded hotspot
        val rack = listOf(Tile(3650, "A", 1), Tile(3651, "T", 1))
        val withRack = cur.copy(racks = cur.racks + (0 to rack))
        val placements = listOf(TilePlacementInput(Coord(5, 5), 3650), TilePlacementInput(target2L, 3651))
        val preview = ItemModeEngine.previewPlay(withRack, 0, placements, lex) as MatchEngine.MovePreviewResult.Valid
        val afterPlay = ItemModeEngine.applyPlay(withRack, 0, placements, lex, rng = Random(52))!!
        assertTrue("Planted 2L hotspot must boost AT score above 2", preview.totalScore >= 3)
        assertNull("Planted hotspot square must be consumed once covered", afterPlay.board.bonusSquares[target2L])

        // Expanding board shifts remaining planted hotspot at (5,7) -> (6,8)
        val expanded = ItemModeEngine.useItem(
            withItem(afterPlay.copy(activeSeatIndex = 0, itemsUsedThisTurn = 0), 0, ItemType.EXPAND_BOARD, 3660),
            0,
            3660
        )!!
        assertEquals(BonusSquareType.TRIPLE_WORD, expanded.board.bonusSquares[Coord(6, 8)])

        // Big leader must not receive HOTSPOT_TRIPLE_WORD from balanced drop pool
        val rng = Random(53)
        repeat(100) {
            val picked = ItemModeEngine.pickBalancedPoolItem(
                pool = listOf(ItemType.HOTSPOT_TRIPLE_WORD, ItemType.HOTSPOT_DOUBLE_LETTER),
                bannedLetters = emptySet(),
                isTrailing = false,
                isBigLeader = true,
                isOnBonusTurn = false,
                rng = rng
            )
            assertEquals(ItemType.HOTSPOT_DOUBLE_LETTER, picked)
        }
    }

    @Test
    fun islandAnchorAllowsDisconnectedMultiTilePlayOnly() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-island", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(54))
        // Seed existing board with "AT" at center (5,5)-(6,5)
        val existing = mapOf(
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(3700, "A", 1), 1),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(3701, "T", 1), 1)
        )
        val rack = listOf(Tile(3710, "C", 3), Tile(3711, "A", 1), Tile(3712, "T", 1))
        s = withItem(
            s.copy(
                board = s.board.copy(placedTiles = existing),
                racks = s.racks + (0 to rack),
                itemDropCoords = emptySet()
            ),
            0,
            ItemType.ISLAND_ANCHOR,
            3750
        )

        val remotePlacements = listOf(
            TilePlacementInput(Coord(0, 0), 3710),
            TilePlacementInput(Coord(1, 0), 3711),
            TilePlacementInput(Coord(2, 0), 3712)
        )
        // Without Island Anchor, disconnected play at (0,0)-(2,0) is rejected
        assertTrue(ItemModeEngine.previewPlay(s, 0, remotePlacements, lex) is MatchEngine.MovePreviewResult.Invalid)

        // Arm Island Anchor -> 1-tile disconnected play still rejected, 3-tile "CAT" accepted
        val armed = ItemModeEngine.useItem(s, 0, 3750, ItemTarget.None)!!
        assertEquals(0, armed.islandAnchorArmedSeat)
        assertTrue(
            ItemModeEngine.previewPlay(armed, 0, listOf(TilePlacementInput(Coord(0, 0), 3710)), lex) is MatchEngine.MovePreviewResult.Invalid
        )
        val validPreview = ItemModeEngine.previewPlay(armed, 0, remotePlacements, lex)
        assertTrue("Armed Island Anchor must allow disconnected 3-tile word", validPreview is MatchEngine.MovePreviewResult.Valid)

        val afterPlay = ItemModeEngine.applyPlay(armed, 0, remotePlacements, lex, rng = Random(55))!!
        assertNull("Island Anchor arm must clear after playing", afterPlay.islandAnchorArmedSeat)
        assertEquals("C", afterPlay.board.placedTiles[Coord(0, 0)]?.tile?.symbol)
    }

    @Test
    fun gildTileAddsPermanentPointsCappedAtMaximum() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-gild", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(56))
        val rack = listOf(
            Tile(3801, "A", 1),
            Tile(3802, "Q", 10),
            Tile(3803, "Z", ItemModeEngine.MAX_GILDED_TILE_POINTS),
            Tile(3804, "?", 0, isBlank = true)
        )
        s = withItem(s.copy(racks = s.racks + (0 to rack)), 0, ItemType.GILD_TILE, 3850)

        // Cannot gild blank tile or tile already at max points
        assertNull(ItemModeEngine.useItem(s, 0, 3850, ItemTarget.RackTile(3804)))
        assertNull(ItemModeEngine.useItem(s, 0, 3850, ItemTarget.RackTile(3803)))

        // Gilding 'A' (1 pt) adds +4 -> 5 pts
        val afterA = ItemModeEngine.useItem(s, 0, 3850, ItemTarget.RackTile(3801))!!
        assertEquals(1 + ItemModeEngine.GILD_TILE_BONUS_PTS, afterA.racks[0]!!.first { it.id == 3801 }.points)

        // Gilding 'Q' (10 pts) caps at MAX_GILDED_TILE_POINTS (14 pts)
        val withSecond = withItem(afterA.copy(itemsUsedThisTurn = 0), 0, ItemType.GILD_TILE, 3851)
        val afterQ = ItemModeEngine.useItem(withSecond, 0, 3851, ItemTarget.RackTile(3802))!!
        assertEquals(ItemModeEngine.MAX_GILDED_TILE_POINTS, afterQ.racks[0]!!.first { it.id == 3802 }.points)
    }

    @Test
    fun tileCloneDuplicatesNonBlankTileWithFreshId() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-clone", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(57))
        val rack = listOf(Tile(3901, "S", 1), Tile(3902, "?", 0, isBlank = true))
        s = withItem(s.copy(racks = s.racks + (0 to rack), nextTileId = 5000), 0, ItemType.TILE_CLONE, 3950)

        // Cannot clone a blank wildcard
        assertNull(ItemModeEngine.useItem(s, 0, 3950, ItemTarget.RackTile(3902)))

        val after = ItemModeEngine.useItem(s, 0, 3950, ItemTarget.RackTile(3901))!!
        val clonedRack = after.racks[0]!!
        assertEquals(3, clonedRack.size)
        assertEquals(2, clonedRack.count { it.symbol == "S" && it.points == 1 })
        assertEquals(3, clonedRack.map { it.id }.toSet().size)
        assertEquals(5001, after.nextTileId)
    }

    @Test
    fun mirrorCharmCopiesOpponentLastNonMirrorItemAndCannotMirrorSelf() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-mirror", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(58))
        s = withItem(s, 0, ItemType.MIRROR_CHARM, 4000)

        // Cannot use Mirror Charm before any opponent has activated an item
        assertNull(s.lastMirrorableItemForSeat(0))
        assertFalse(ItemModeEngine.canUseItem(s, 0, ItemType.MIRROR_CHARM))
        assertNull(ItemModeEngine.useItem(s, 0, 4000, ItemTarget.None))

        // A history holding only the user's own activation must not be mirrorable.
        val selfOnly = s.copy(recentActivatedItems = listOf(0 to ItemType.DOUBLE_WORD_BLESSING))
        assertNull(selfOnly.lastMirrorableItemForSeat(0))
        assertFalse(ItemModeEngine.canUseItem(selfOnly, 0, ItemType.MIRROR_CHARM))
        assertNull(ItemModeEngine.useItem(selfOnly, 0, 4000, ItemTarget.None))

        // Seat 1 activates DOUBLE_WORD_BLESSING -> Seat 0 can now mirror it
        val seat1Turn = withItem(s.copy(activeSeatIndex = 1, itemsUsedThisTurn = 0), 1, ItemType.DOUBLE_WORD_BLESSING, 4001)
        val afterOpp = ItemModeEngine.useItem(seat1Turn, 1, 4001, ItemTarget.None)!!
        assertEquals(ItemType.DOUBLE_WORD_BLESSING, afterOpp.lastMirrorableItemForSeat(0))

        // The user's own later activation (a different effect) must be skipped in favor of the opponent's.
        val backToSeat0 = afterOpp.copy(
            activeSeatIndex = 0,
            itemsUsedThisTurn = 0,
            recentActivatedItems = afterOpp.recentActivatedItems + (0 to ItemType.GILD_TILE)
        )
        assertEquals(ItemType.DOUBLE_WORD_BLESSING, backToSeat0.lastMirrorableItemForSeat(0))
        assertTrue(ItemModeEngine.canUseItem(backToSeat0, 0, ItemType.MIRROR_CHARM))
        val mirrored = ItemModeEngine.useItem(backToSeat0, 0, 4000, ItemTarget.None)!!
        assertEquals(0, mirrored.doubleWordArmedSeat)
        assertTrue(mirrored.heldItems(0).none { it.instanceId == 4000 })
        // Recent activated items records the mirrored effect, never MIRROR_CHARM itself
        assertFalse(mirrored.recentActivatedItems.any { it.second == ItemType.MIRROR_CHARM })
        assertEquals(ItemType.DOUBLE_WORD_BLESSING, mirrored.lastMirrorableItemForSeat(1))
    }

    @Test
    fun wordStealerDivertsOpponentsNextWordPointsAndRecordsScoreBreakdown() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-steal", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(61))
        val oppRack = listOf(
            Tile(4100, "C", 3), Tile(4101, "A", 1), Tile(4102, "T", 1),
            Tile(4103, "S", 1), Tile(4104, "E", 1)
        )
        s = withItem(
            s.copy(
                itemDropCoords = emptySet(),
                racks = s.racks + (1 to oppRack),
                scores = mapOf(0 to 10, 1 to 15)
            ),
            0,
            ItemType.WORD_STEALER,
            4150
        )
        s = withItem(s, 0, ItemType.WORD_STEALER, 4151)

        // Cannot target self
        assertNull(ItemModeEngine.useItem(s, 0, 4150, ItemTarget.Seat(0)))

        // Seat 0 curses Seat 1
        val cursed = ItemModeEngine.useItem(s, 0, 4150, ItemTarget.Seat(1))!!
        assertEquals(0, cursed.wordStealTargetToThief[1])

        // Double-cursing an already targeted opponent is rejected
        assertNull(ItemModeEngine.useItem(cursed.copy(itemsUsedThisTurn = 0), 0, 4151, ItemTarget.Seat(1)))

        // Pass to Seat 1 -> Seat 1 plays "CAT" across center
        val oppTurn = ItemModeEngine.applyPass(cursed, 0)!!
        assertEquals(1, oppTurn.activeSeatIndex)
        val catPlacements = listOf(
            TilePlacementInput(Coord(4, 5), 4100),
            TilePlacementInput(Coord(5, 5), 4101),
            TilePlacementInput(Coord(6, 5), 4102)
        )
        val expectedPts = (ItemModeEngine.previewPlay(oppTurn, 1, catPlacements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        assertTrue(expectedPts > 0)

        val afterStolenPlay = ItemModeEngine.applyPlay(oppTurn, 1, catPlacements, lex, rng = Random(62))!!
        // Thief (Seat 0) receives ALL word points; Victim (Seat 1) receives 0 word points!
        assertEquals(10 + expectedPts, afterStolenPlay.scores[0])
        assertEquals(15, afterStolenPlay.scores[1])
        assertFalse("Word Stealer curse must clear after opponent plays a word", afterStolenPlay.wordStealTargetToThief.containsKey(1))

        // Score breakdown must clearly show the stolen gain for Seat 0 and stolen loss (0 pts) for Seat 1
        val seat0Entries = ScoreBreakdownBuilder.fromItemSession(afterStolenPlay, 0)
        val seat1Entries = ScoreBreakdownBuilder.fromItemSession(afterStolenPlay, 1)
        assertTrue(seat0Entries.any { it.kind == ScoreEntryKind.STOLEN_WORD_GAIN && it.totalDelta == expectedPts })
        assertTrue(seat1Entries.any { it.kind == ScoreEntryKind.STOLEN_WORD_LOSS && it.totalDelta == 0 })
        assertEquals(afterStolenPlay.scores[0], seat0Entries.sumOf { it.totalDelta })
        assertEquals(afterStolenPlay.scores[1], seat1Entries.sumOf { it.totalDelta })

        // Subsequent word by Seat 1 scores normally for Seat 1
        val nextOppTurn = afterStolenPlay.copy(activeSeatIndex = 1)
        val extPlacements = listOf(TilePlacementInput(Coord(7, 5), 4103))
        val extPts = (ItemModeEngine.previewPlay(nextOppTurn, 1, extPlacements, lex) as MatchEngine.MovePreviewResult.Valid).totalScore
        val afterNormal = ItemModeEngine.applyPlay(nextOppTurn, 1, extPlacements, lex, rng = Random(63))!!
        assertEquals(15 + extPts, afterNormal.scores[1])
        assertEquals(10 + expectedPts, afterNormal.scores[0])
    }

    @Test
    fun wordZapperRemovesBoardWordRecyclesTilesAndPreservesScores() {
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-zap", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(64))

        // Empty board: Word Zapper cannot be used
        assertFalse(ItemModeEngine.canUseItem(s, 0, ItemType.WORD_ZAPPER))
        assertTrue(ItemModeEngine.findZappableBoardWords(s.board).isEmpty())

        // Seed intersecting words: "CAT" across (4,5)-(6,5) and "AT" down (5,5)-(5,6)
        val tiles = mapOf(
            Coord(4, 5) to PlacedTile(Coord(4, 5), Tile(4201, "C", 3), 1),
            Coord(5, 5) to PlacedTile(Coord(5, 5), Tile(4202, "A", 1), 1),
            Coord(6, 5) to PlacedTile(Coord(6, 5), Tile(4203, "T", 1), 1),
            Coord(5, 6) to PlacedTile(Coord(5, 6), Tile(4204, "T", 1), 2)
        )
        s = withItem(
            s.copy(
                board = s.board.copy(placedTiles = tiles),
                cagedCoords = setOf(Coord(4, 5)),
                stackedCoords = setOf(Coord(6, 5)),
                scores = mapOf(0 to 42, 1 to 35)
            ),
            0,
            ItemType.WORD_ZAPPER,
            4250
        )

        val candidates = ItemModeEngine.findZappableBoardWords(s.board)
        val catWord = candidates.firstOrNull { it.word == "CAT" }
        assertNotNull("Expected CAT in zappable words: $candidates", catWord)
        assertTrue(candidates.any { it.word == "AT" })
        assertTrue(ItemModeEngine.canUseItem(s, 0, ItemType.WORD_ZAPPER))

        val bagBefore = s.tileBag.size
        val zapped = ItemModeEngine.useItem(s, 0, 4250, ItemTarget.BoardWord(catWord!!.coords), Random(65))!!

        // CAT tiles removed from board, intersecting tail tile at (5,6) preserved
        assertNull(zapped.board.tileAt(Coord(4, 5)))
        assertNull(zapped.board.tileAt(Coord(5, 5)))
        assertNull(zapped.board.tileAt(Coord(6, 5)))
        assertNotNull(zapped.board.tileAt(Coord(5, 6)))
        assertFalse(Coord(4, 5) in zapped.cagedCoords)
        assertFalse(Coord(6, 5) in zapped.stackedCoords)

        // Removed tiles recycled back to bag & ALL player scores strictly preserved!
        assertEquals(bagBefore + 3, zapped.tileBag.size)
        assertTrue(setOf(4201, 4202, 4203).all { id -> zapped.tileBag.any { it.id == id } })
        assertEquals(42, zapped.scores[0])
        assertEquals(35, zapped.scores[1])
    }

    @Test
    fun scoreBreakdownSumsToExactPlayerScoreAcrossItemsDropsAndEndgame() {
        val lex = testLexicon()
        val ruleset = Ruleset.classic(emptyList())
        var s = ItemModeEngine.startSession("it-breakdown", ruleset, "You", botCount = 1, boardSize = 11, rng = Random(66))
        val dropCoord = Coord(6, 5)
        val cageCoord = Coord(1, 1)
        s = s.copy(
            board = s.board.copy(
                placedTiles = mapOf(cageCoord to PlacedTile(cageCoord, Tile(4300, "Z", 10), 1))
            ),
            cagedCoords = setOf(cageCoord),
            bannedLetterTurnsLeft = mapOf("Q" to 4),
            itemDropCoords = setOf(dropCoord),
            tileBag = emptyList(),
            racks = mapOf(
                0 to listOf(Tile(4310, "A", 1), Tile(4311, "T", 1)),
                1 to listOf(Tile(4320, "K", 5), Tile(4321, "K", 5))
            ),
            inventories = mapOf(
                0 to listOf(
                    ItemInstance(4350, ItemType.UNBAN_LETTER),
                    ItemInstance(4351, ItemType.CAGE_BREAKER)
                ),
                1 to emptyList()
            ),
            scores = mapOf(0 to 0, 1 to 20),
            // Seat 1's opening 20 points come with their own entry, so nothing needs an adjustment.
            scoreEntries = listOf(
                ScoreBreakdownEntry(turnNumber = 0, seatIndex = 1, kind = ScoreEntryKind.WORD_PLAY, title = "Opening", totalDelta = 20)
            )
        )

        // 1. UNBAN_LETTER (+5)
        s = ItemModeEngine.useItem(s, 0, 4350, ItemTarget.Letter("Q"))!!
        // 2. CAGE_BREAKER (+4)
        s = ItemModeEngine.useItem(s.copy(itemsUsedThisTurn = 0), 0, 4351, ItemTarget.BoardCoord(cageCoord))!!
        // 3. Refill bag inventory to MAX_HELD_ITEMS=2 + DOUBLE_WORD_BLESSING so covering dropCoord grants +6 drop bonus too
        s = s.copy(
            itemsUsedThisTurn = 0,
            inventories = s.inventories + (0 to listOf(
                ItemInstance(4352, ItemType.DOUBLE_WORD_BLESSING),
                ItemInstance(4353, ItemType.PEEK_RACK),
                ItemInstance(4354, ItemType.REVEAL_BAG)
            ))
        )
        s = ItemModeEngine.useItem(s, 0, 4352, ItemTarget.None)!! // Leaves 2 held items -> full inventory!

        // 4. Seat 0 plays last 2 tiles "AT" across dropCoord (empties rack with empty bag -> goes out for +10, Seat 1 -10)
        // Use Island Anchor armed so "AT" at (5,5)-(6,5) is valid even though (1,1) has a tile
        val readyToFinish = s.copy(islandAnchorArmedSeat = 0)
        val finished = ItemModeEngine.applyPlay(
            readyToFinish,
            0,
            listOf(TilePlacementInput(Coord(5, 5), 4310), TilePlacementInput(dropCoord, 4311)),
            lex,
            rng = Random(67)
        )!!
        assertTrue(finished.isFinished)

        val seat0Breakdown = ScoreBreakdownBuilder.fromItemSession(finished, 0)
        val seat1Breakdown = ScoreBreakdownBuilder.fromItemSession(finished, 1)

        assertEquals(
            "Seat 0 breakdown entries must sum exactly to final score",
            finished.scores[0],
            seat0Breakdown.sumOf { it.totalDelta }
        )
        assertEquals(
            "Seat 1 breakdown entries must sum exactly to final score",
            finished.scores[1],
            seat1Breakdown.sumOf { it.totalDelta }
        )
        // Every point is attributed to its event, with the right amount: no unexplained remainder.
        fun amounts(entries: List<ScoreBreakdownEntry>, kind: ScoreEntryKind) =
            entries.filter { it.kind == kind }.map { it.totalDelta }
        assertTrue(seat0Breakdown.none { it.kind == ScoreEntryKind.ADJUSTMENT })
        assertTrue(seat1Breakdown.none { it.kind == ScoreEntryKind.ADJUSTMENT })
        assertEquals("Letter amnesty +5, then cage breaking +4", listOf(5, 4), amounts(seat0Breakdown, ScoreEntryKind.ITEM_BONUS))
        val wordPlay = seat0Breakdown.single { it.kind == ScoreEntryKind.WORD_PLAY }
        assertEquals("AT scores 2, doubled by the blessing", 4, wordPlay.totalDelta)
        assertEquals(listOf(2, 2), wordPlay.parts.map { it.points })
        assertEquals("Full-inventory drop bonus", listOf(6), amounts(seat0Breakdown, ScoreEntryKind.DROP_BONUS))
        assertEquals("Go-out bonus is the opponent's KK rack", listOf(10), amounts(seat0Breakdown, ScoreEntryKind.ENDGAME_GO_OUT_BONUS))
        assertEquals(listOf(-10), amounts(seat1Breakdown, ScoreEntryKind.ENDGAME_RACK_PENALTY))
        assertEquals(29, finished.scores[0])
        assertEquals(10, finished.scores[1])
    }

    @Test
    fun unifiedAchievementsAndVariedFeatsUnlockItemsAcrossModes() {
        // 1. Palindrome detector requires 3+ letters
        assertFalse(ItemUnlockFeatDetector.isPalindromeWord("AA"))
        assertTrue(ItemUnlockFeatDetector.isPalindromeWord("level"))
        assertTrue(ItemUnlockFeatDetector.hasDoubleLetter("BOOK"))
        assertFalse(ItemUnlockFeatDetector.hasDoubleLetter("CAT"))

        // 2. Valid 2x2 and 3x3 board grid detection
        val ruleset = Ruleset.classic(emptyList()).copy(boardWidth = 7, boardHeight = 7)
        var board = MatchEngine.createBoard(ruleset)
        var id = 5000
        val twoByTwo = mutableListOf<PlacedTile>()
        for (x in 2..3) {
            for (y in 2..3) {
                twoByTwo += PlacedTile(Coord(x, y), Tile(id++, "A", 1), placedOnTurn = 1)
            }
        }
        board = board.withPlacements(twoByTwo)
        val gridWords = setOf("AA", "AAE", "EEE")
        val isGridWord: (String) -> Boolean = { it in gridWords }
        assertTrue(ItemUnlockFeatDetector.hasValidGridContaining(board, setOf(Coord(3, 3)), 2, isGridWord))
        assertFalse(ItemUnlockFeatDetector.hasValidGridContaining(board, setOf(Coord(3, 3)), 3, isGridWord))
        assertFalse(
            "A filled block whose lines are not words is not a word square",
            ItemUnlockFeatDetector.hasValidGridContaining(board, setOf(Coord(3, 3)), 2) { false }
        )

        // Expand into a filled 3x3 block at (2..4, 2..4)
        val threeByThreeExtras = mutableListOf<PlacedTile>()
        for (x in 2..4) {
            for (y in 2..4) {
                if (board.tileAt(Coord(x, y)) == null) {
                    threeByThreeExtras += PlacedTile(Coord(x, y), Tile(id++, "E", 1), placedOnTurn = 2)
                }
            }
        }
        board = board.withPlacements(threeByThreeExtras)
        assertTrue(ItemUnlockFeatDetector.hasValidGridContaining(board, setOf(Coord(4, 4)), 3, isGridWord))

        // 3. Target words, 8+ letter words, palindromes, 2x2/3x3 grids all unlock their bound items
        val (p1, u1) = ItemUnlockProgress().withRecordedActivity(
            playedWordsUpper = setOf("MOON", "COIN", "BOOM", "TWIN"),
            longestWordLengthObserved = 8,
            palindromesPlayedDelta = 1,
            grid2x2Delta = 1,
            grid3x3Delta = 1
        )
        assertTrue(ItemType.HOTSPOT_TRIPLE_LETTER in u1) // MOON -> TARGET_CELESTIAL
        assertTrue(ItemType.GILD_TILE in u1)             // COIN -> TARGET_TREASURE
        assertTrue(ItemType.WORD_ZAPPER in u1)           // BOOM -> TARGET_ZAP
        assertTrue(ItemType.TILE_CLONE in u1)            // TWIN -> TARGET_ECHO
        assertTrue(ItemType.UNBAN_LETTER in u1)          // 5+ letter word
        assertTrue(ItemType.OVERFLOW_RACK in u1)         // 6+ letter word
        assertTrue(ItemType.WILDCARD_FORGE in u1)        // 8+ letter word
        assertTrue(ItemType.DOUBLE_WORD_BLESSING in u1)  // Palindrome
        assertTrue(ItemType.CAGED_WORDS in u1)           // 2x2 grid
        assertTrue(ItemType.HOTSPOT_TRIPLE_WORD in u1)   // 3x3 grid

        // 4. Existing achievements unlocked in other modes unlock their bound items via withSyncedAchievements
        val (p2, u2) = p1.withSyncedAchievements(
            setOf(
                com.competitivewords.core.engine.AchievementId.BEAT_HARD_AI,
                com.competitivewords.core.engine.AchievementId.BIG_WORD_40,
                com.competitivewords.core.engine.AchievementId.FIRST_BINGO
            )
        )
        assertTrue(ItemType.WORD_STEALER in u2)
        assertTrue(ItemType.BLITZ_FRENZY in u2)
        assertTrue(ItemType.EXTRA_TURN in u2)
        assertTrue(p2.isUnlocked(ItemType.WORD_STEALER))
        assertTrue(p2.isUnlocked(ItemType.BLITZ_FRENZY))
        assertTrue(p2.isUnlocked(ItemType.EXTRA_TURN))
    }
}
