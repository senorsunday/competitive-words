package com.competitivewords.app

import com.competitivewords.app.firebase.GrowingBoardSessionCodec
import com.competitivewords.app.firebase.ItemModeSessionCodec
import com.competitivewords.app.ui.ConnectionMode
import com.competitivewords.app.ui.TurnTransferCoordinator
import com.competitivewords.app.ui.projectGrowingBoardSessionToMatchState
import com.competitivewords.core.engine.GrowingBoardEngine
import com.competitivewords.core.engine.GrowingBoardEngine.GrowingBoardMode
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.PeekEffect
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.model.Axis
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.ExecutedBoardShift
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.ScheduledBoardShift
import com.competitivewords.app.network.WireCodec
import com.competitivewords.core.model.ShiftDirection
import com.competitivewords.core.model.ShiftKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MultiplayerModeCodecsTest {

    private fun twoHumanSeats(): List<PlayerSeat> = listOf(
        PlayerSeat(0, "peer-a", "Alice", PlayerKind.HUMAN),
        PlayerSeat(1, "peer-b", "Bob", PlayerKind.HUMAN)
    )

    @Test
    fun itemModeCodecRoundTripsItemStateAndDisablesShifty() {
        val shiftyRuleset = Ruleset.classic().copy(shiftyIntervalTurns = 2)
        val base = ItemModeEngine.startMultiplayerSession(
            sessionId = "im-mp-1",
            baseRuleset = shiftyRuleset,
            seats = twoHumanSeats(),
            unlockedPool = listOf(
                ItemType.OVERWRITE_TILE,
                ItemType.WORD_STEALER,
                ItemType.WORD_ZAPPER
            ),
            rng = Random(42)
        )
        assertEquals(0, base.ruleset.shiftyIntervalTurns)
        val enriched = base.copy(
            scores = mapOf(0 to 44, 1 to 31),
            turnNumber = 4,
            activeSeatIndex = 1,
            wordStealTargetToThief = mapOf(1 to 0),
            cagedCoords = setOf(Coord(7, 7), Coord(8, 7))
        )

        val json = ItemModeSessionCodec.encode(enriched)
        assertTrue(ItemModeSessionCodec.isItemModeSnapshot(json))
        assertFalse(GrowingBoardSessionCodec.isGrowingBoardSnapshot(json))

        val decoded = ItemModeSessionCodec.decode(json)
        assertNotNull(decoded)
        decoded!!
        assertEquals("im-mp-1", decoded.sessionId)
        assertEquals(0, decoded.ruleset.shiftyIntervalTurns)
        assertEquals(4, decoded.turnNumber)
        assertEquals(1, decoded.activeSeatIndex)
        assertEquals(mapOf(0 to 44, 1 to 31), decoded.scores)
        assertEquals(mapOf(1 to 0), decoded.wordStealTargetToThief)
        assertEquals(setOf(Coord(7, 7), Coord(8, 7)), decoded.cagedCoords)
        assertEquals(enriched.inventories[0]?.map { it.type }, decoded.inventories[0]?.map { it.type })
        assertEquals(enriched.racks[0]?.map { it.symbol }, decoded.racks[0]?.map { it.symbol })
    }

    @Test
    fun itemModeCodecPeerRedactionHidesOpponentRackAndBagUnlessPeeked() {
        val base = ItemModeEngine.startMultiplayerSession(
            sessionId = "im-redact-1",
            baseRuleset = Ruleset.classic(),
            seats = twoHumanSeats(),
            rng = Random(7)
        )

        val peer0Json = ItemModeSessionCodec.encodeForPeer(base, recipientSeatIndex = 0)
        val decoded0 = ItemModeSessionCodec.decode(peer0Json)!!
        assertEquals(base.racks[0]?.map { it.symbol }, decoded0.racks[0]?.map { it.symbol })
        assertTrue(decoded0.racks[1]!!.all { it.symbol == "?" })
        assertTrue(decoded0.tileBag.all { it.symbol == "?" })

        // With Spyglass active for seat 0 peeking seat 1, seat 1's rack is revealed
        val withPeek = base.copy(peekEffectsBySeat = mapOf(0 to PeekEffect(targetSeatIndex = 1, turnsRemaining = 2)))
        val decodedPeek = ItemModeSessionCodec.decode(
            ItemModeSessionCodec.encodeForPeer(withPeek, recipientSeatIndex = 0)
        )!!
        assertEquals(base.racks[1]?.map { it.symbol }, decodedPeek.racks[1]?.map { it.symbol })
    }

    @Test
    fun itemModeCompactTurnCodeDeepLinkUhfAndRouting() {
        val session = ItemModeEngine.startMultiplayerSession(
            sessionId = "im-code-1",
            baseRuleset = Ruleset.classic().copy(shiftyIntervalTurns = 3),
            seats = twoHumanSeats(),
            rng = Random(99)
        )
        val code = ItemModeSessionCodec.encodeCompactTurnCode(session)
        assertTrue(code.startsWith(ItemModeSessionCodec.TURN_CODE_PREFIX))
        assertTrue(ItemModeSessionCodec.isItemTurnCode(code))

        val shareMsg = ItemModeSessionCodec.formatShareMessage(session, code)
        assertTrue(shareMsg.contains(ItemModeSessionCodec.DEEP_LINK_PREFIX))

        val decodedFromMsg = ItemModeSessionCodec.decodeCompactTurnCode(shareMsg)
        assertNotNull(decodedFromMsg)
        assertEquals(session.sessionId, decodedFromMsg!!.sessionId)
        assertEquals(0, decodedFromMsg.ruleset.shiftyIntervalTurns)

        val uhfBytes = ItemModeSessionCodec.encodeCompactBytes(session)
        val decodedUhf = ItemModeSessionCodec.decodeCompactBytes(uhfBytes)
        assertNotNull(decodedUhf)
        assertEquals(session.sessionId, decodedUhf!!.sessionId)

        val coordinator = TurnTransferCoordinator()
        val smsParsed = coordinator.classifyIncomingPayload(shareMsg, viaUhf = false)
        assertTrue(smsParsed is TurnTransferCoordinator.ParsedTransferPayload.ItemModeTurnPacket)
        assertEquals(
            ConnectionMode.SMS_MMS_RCS,
            (smsParsed as TurnTransferCoordinator.ParsedTransferPayload.ItemModeTurnPacket).targetMode
        )
        val uhfParsed = coordinator.classifyIncomingPayload(code, viaUhf = true)
        assertEquals(
            ConnectionMode.UHF_RADIO,
            (uhfParsed as TurnTransferCoordinator.ParsedTransferPayload.ItemModeTurnPacket).targetMode
        )

        val tagged = ItemModeSessionCodec.tagRoomRulesetName("Classic")
        assertTrue(ItemModeSessionCodec.isItemModeRoomRuleset(tagged))
        assertEquals("Classic", ItemModeSessionCodec.stripRoomRulesetPrefix(tagged))
    }

    @Test
    fun growingBoardCodecRoundTripsNonHardAndHardMode() {
        val nonHard = GrowingBoardEngine.startSession(
            sessionId = "gb-nonhard-1",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = twoHumanSeats(),
            hardModeDecay = false,
            rng = Random(11)
        ).copy(
            turnNumber = 5,
            activeSeatIndex = 1,
            scores = mapOf(0 to 62, 1 to 48)
        )

        val nonHardJson = GrowingBoardSessionCodec.encode(nonHard)
        assertTrue(GrowingBoardSessionCodec.isGrowingBoardSnapshot(nonHardJson))
        assertFalse(ItemModeSessionCodec.isItemModeSnapshot(nonHardJson))

        val decodedNonHard = GrowingBoardSessionCodec.decode(nonHardJson)
        assertNotNull(decodedNonHard)
        decodedNonHard!!
        assertEquals("gb-nonhard-1", decodedNonHard.sessionId)
        assertEquals(GrowingBoardMode.COMPETITIVE, decodedNonHard.mode)
        assertFalse(decodedNonHard.hardModeDecay)
        assertEquals(5, decodedNonHard.turnNumber)
        assertEquals(1, decodedNonHard.activeSeatIndex)
        assertEquals(mapOf(0 to 62, 1 to 48), decodedNonHard.scores)
        assertEquals("Bob", decodedNonHard.activeSeat().displayName)

        val hardCoop = GrowingBoardEngine.startSession(
            sessionId = "gb-hard-coop-1",
            mode = GrowingBoardMode.COOPERATIVE,
            baseRuleset = Ruleset.classic(),
            seats = twoHumanSeats(),
            showAllRacks = true,
            hardModeDecay = true,
            rng = Random(22)
        ).copy(
            decaySecondsRemaining = 19,
            decayGraceSecondsRemaining = 3,
            seatDecaySeconds = mapOf(0 to 19, 1 to 19),
            seatDecayGraceSeconds = mapOf(0 to 3, 1 to 3),
            decayRingsLost = 1
        )

        val decodedHard = GrowingBoardSessionCodec.decode(GrowingBoardSessionCodec.encode(hardCoop))
        assertNotNull(decodedHard)
        decodedHard!!
        assertTrue(decodedHard.hardModeDecay)
        assertEquals(GrowingBoardMode.COOPERATIVE, decodedHard.mode)
        assertTrue(decodedHard.showAllRacks)
        assertEquals(19, decodedHard.decaySecondsRemaining)
        assertEquals(3, decodedHard.decayGraceSecondsRemaining)
        assertEquals(1, decodedHard.decayRingsLost)
    }

    @Test
    fun growingBoardCodecCompactTurnCodeUhfRoutingAndPrefixes() {
        val session = GrowingBoardEngine.startSession(
            sessionId = "gb-code-1",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = twoHumanSeats(),
            hardModeDecay = false,
            rng = Random(33)
        )

        val code = GrowingBoardSessionCodec.encodeCompactTurnCode(session)
        assertTrue(code.startsWith(GrowingBoardSessionCodec.TURN_CODE_PREFIX))
        assertTrue(GrowingBoardSessionCodec.isGrowingBoardTurnCode(code))

        val shareMsg = GrowingBoardSessionCodec.formatShareMessage(session, code)
        assertTrue(shareMsg.contains(GrowingBoardSessionCodec.DEEP_LINK_PREFIX))

        val decoded = GrowingBoardSessionCodec.decodeCompactTurnCode(shareMsg)
        assertNotNull(decoded)
        assertEquals(session.sessionId, decoded!!.sessionId)

        val uhfDecoded = GrowingBoardSessionCodec.decodeCompactBytes(
            GrowingBoardSessionCodec.encodeCompactBytes(session)
        )
        assertNotNull(uhfDecoded)
        assertEquals(session.sessionId, uhfDecoded!!.sessionId)

        val coordinator = TurnTransferCoordinator()
        val smsParsed = coordinator.classifyIncomingPayload(shareMsg, viaUhf = false)
        assertTrue(smsParsed is TurnTransferCoordinator.ParsedTransferPayload.GrowingBoardTurnPacket)
        assertEquals(
            ConnectionMode.SMS_MMS_RCS,
            (smsParsed as TurnTransferCoordinator.ParsedTransferPayload.GrowingBoardTurnPacket).targetMode
        )
        val uhfParsed = coordinator.classifyIncomingPayload(code, viaUhf = true)
        assertEquals(
            ConnectionMode.UHF_RADIO,
            (uhfParsed as TurnTransferCoordinator.ParsedTransferPayload.GrowingBoardTurnPacket).targetMode
        )

        // All 4 ruleset prefixes
        val tComp = GrowingBoardSessionCodec.tagRoomRulesetName("Classic", GrowingBoardMode.COMPETITIVE, false)
        val tCoop = GrowingBoardSessionCodec.tagRoomRulesetName("Classic", GrowingBoardMode.COOPERATIVE, false)
        val tHard = GrowingBoardSessionCodec.tagRoomRulesetName("Classic", GrowingBoardMode.COMPETITIVE, true)
        val tHardCoop = GrowingBoardSessionCodec.tagRoomRulesetName("Classic", GrowingBoardMode.COOPERATIVE, true)

        assertTrue(GrowingBoardSessionCodec.isGrowingBoardRoomRuleset(tComp))
        assertFalse(GrowingBoardSessionCodec.isHardGrowingBoardRoomRuleset(tComp))
        assertFalse(GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(tComp))

        assertTrue(GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(tCoop))
        assertFalse(GrowingBoardSessionCodec.isHardGrowingBoardRoomRuleset(tCoop))

        assertTrue(GrowingBoardSessionCodec.isHardGrowingBoardRoomRuleset(tHard))
        assertFalse(GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(tHard))

        assertTrue(GrowingBoardSessionCodec.isHardGrowingBoardRoomRuleset(tHardCoop))
        assertTrue(GrowingBoardSessionCodec.isCoopGrowingBoardRoomRuleset(tHardCoop))

        assertEquals("Classic", GrowingBoardSessionCodec.stripRoomRulesetPrefix(tComp))
        assertEquals("Classic", GrowingBoardSessionCodec.stripRoomRulesetPrefix(tCoop))
        assertEquals("Classic", GrowingBoardSessionCodec.stripRoomRulesetPrefix(tHard))
        assertEquals("Classic", GrowingBoardSessionCodec.stripRoomRulesetPrefix(tHardCoop))
    }

    @Test
    fun growingBoardIsNewerThanHandlesTurnsAndHardModeTimerCountdown() {
        val t1 = GrowingBoardEngine.startSession(
            sessionId = "gb-rev-1",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = Ruleset.classic(),
            seats = twoHumanSeats(),
            hardModeDecay = true,
            rng = Random(44)
        ).copy(
            turnNumber = 2,
            activeSeatIndex = 0,
            decaySecondsRemaining = 30,
            seatDecaySeconds = mapOf(0 to 30, 1 to 30),
            decayGraceSecondsRemaining = 5,
            seatDecayGraceSeconds = mapOf(0 to 5, 1 to 5)
        )

        val tickedDown = t1.copy(
            decaySecondsRemaining = 27,
            seatDecaySeconds = mapOf(0 to 27, 1 to 30)
        )
        assertTrue(GrowingBoardSessionCodec.isNewerThan(tickedDown, t1))
        assertFalse(GrowingBoardSessionCodec.isNewerThan(t1, tickedDown))

        val nextTurn = t1.copy(turnNumber = 3, activeSeatIndex = 1, decaySecondsRemaining = 35)
        assertTrue(GrowingBoardSessionCodec.isNewerThan(nextTurn, tickedDown))
        assertFalse(GrowingBoardSessionCodec.isNewerThan(tickedDown, nextTurn))

        val projected = projectGrowingBoardSessionToMatchState(nextTurn)
        assertEquals("gb-rev-1", projected.matchId)
        assertEquals(3, projected.turnNumber)
        assertEquals(1, projected.activeSeatIndex)
        assertEquals(2, projected.seats.size)
    }

    @Test
    fun wireCodecRoundTripsShiftyRingRotationStateAndItemModeStripsShifty() {
        val ringRules = Ruleset.classic().copy(
            shiftyIntervalTurns = 3,
            shiftyLineShiftsEnabled = false,
            shiftyRingRotationEnabled = true,
            shiftyRingCenterOnly = true
        )
        val wireDecodedRules = WireCodec.decodeRuleset(WireCodec.encodeRuleset(ringRules))
        assertEquals(3, wireDecodedRules.shiftyIntervalTurns)
        assertFalse(wireDecodedRules.shiftyLineShiftsEnabled)
        assertTrue(wireDecodedRules.shiftyRingRotationEnabled)
        assertTrue(wireDecodedRules.shiftyRingCenterOnly)

        val base = ItemModeEngine.startMultiplayerSession(
            sessionId = "im-ring-1",
            baseRuleset = ringRules,
            seats = twoHumanSeats(),
            rng = Random(123)
        )
        assertEquals(0, base.ruleset.shiftyIntervalTurns)
        assertFalse(base.ruleset.isShiftyMode)

        val decoded = ItemModeSessionCodec.decode(ItemModeSessionCodec.encode(base))!!
        assertEquals(0, decoded.ruleset.shiftyIntervalTurns)
        assertFalse(decoded.ruleset.isShiftyMode)
    }

    @Test
    fun growingBoardAndFreeForAllCodecsPreserveMysteryBonusesAndDirectionalWordFlags() {
        val specialRules = Ruleset.classic().copy(
            mysteryBonusSquares = true,
            allowReverseHorizontal = true,
            allowReverseVertical = true,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )

        val gbSession = GrowingBoardEngine.startSession(
            sessionId = "gb-mystery-1",
            mode = GrowingBoardMode.COMPETITIVE,
            baseRuleset = specialRules,
            seats = twoHumanSeats(),
            hardModeDecay = false,
            rng = Random(77)
        )
        val gbDecoded = GrowingBoardSessionCodec.decode(GrowingBoardSessionCodec.encode(gbSession))
        assertNotNull(gbDecoded)
        assertTrue(gbDecoded!!.ruleset.mysteryBonusSquares)
        assertTrue(gbDecoded.ruleset.allowReverseHorizontal)
        assertTrue(gbDecoded.ruleset.allowReverseVertical)
        assertTrue(gbDecoded.ruleset.doubleBidirectionalWords)
        assertTrue(gbDecoded.ruleset.triplePalindromeWords)

        val ffaSession = com.competitivewords.core.engine.FreeForAllEngine.startSession(
            sessionId = "ffa-mystery-1",
            baseRuleset = specialRules,
            humanName = "Alice",
            botCount = 1,
            aiTier = 5,
            growingBoard = false,
            rng = Random(88)
        )
        val ffaDecoded = com.competitivewords.app.firebase.FreeForAllSessionCodec.decode(
            com.competitivewords.app.firebase.FreeForAllSessionCodec.encode(ffaSession),
            fallbackRuleset = Ruleset.classic()
        )
        assertNotNull(ffaDecoded)
        assertTrue(ffaDecoded!!.ruleset.mysteryBonusSquares)
        assertTrue(ffaDecoded.ruleset.doubleBidirectionalWords)
        assertTrue(ffaDecoded.ruleset.triplePalindromeWords)
    }
}

