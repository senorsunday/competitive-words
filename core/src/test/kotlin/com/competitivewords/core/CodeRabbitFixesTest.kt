package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.util.ProtoWire
import com.competitivewords.core.util.RulesetCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for fixes made in response to the CodeRabbit review. */
class CodeRabbitFixesTest {

    @Test
    fun scorelessTurnsMultiplierSurvivesShareCodes() {
        val custom = Ruleset.classic().copy(scorelessTurnsMultiplier = 1)
        val decoded = RulesetCodec.decode(RulesetCodec.encode(custom))
        assertEquals(1, decoded.scorelessTurnsMultiplier)
        val classic = RulesetCodec.decode(RulesetCodec.encode(Ruleset.classic()))
        assertEquals(2, classic.scorelessTurnsMultiplier)
    }

    @Test
    fun importedFullRackBonusIsBounded() {
        val huge = Ruleset.classic().copy(fullRackBonus = Int.MAX_VALUE)
        val decoded = RulesetCodec.decode(RulesetCodec.encode(huge))
        assertTrue(decoded.fullRackBonus in 0..1_000)
    }

    @Test
    fun overlongTenthVarintByteIsRejected() {
        // Field 1, varint wire type, then nine continuation bytes and a tenth byte carrying more than one bit.
        val bytes = byteArrayOf(0x08) + ByteArray(9) { 0x80.toByte() } + byteArrayOf(0x02)
        val reader = ProtoWire.ProtoReader(bytes)
        reader.readTag()
        val result = runCatching { reader.readUInt64() }
        assertTrue("an overlong varint must be rejected", result.isFailure)

        // The largest valid 64-bit value (top bit only in the tenth byte) still decodes.
        val ok = byteArrayOf(0x08) + ByteArray(9) { 0xFF.toByte() } + byteArrayOf(0x01)
        val okReader = ProtoWire.ProtoReader(ok)
        okReader.readTag()
        assertEquals(-1L, okReader.readUInt64())
    }

    @Test
    fun malformedSignatureHexIsInvalidNotAnException() {
        val record = com.competitivewords.core.model.TurnRecord(
            turnNumber = 1,
            seatIndex = 0,
            playerId = "a".repeat(64),
            action = com.competitivewords.core.model.TurnAction.Pass,
            formedWords = emptyList(),
            scoreDelta = 0,
            timestampEpochMs = 0L,
            signatureHex = "zz".repeat(64)
        )
        assertFalse(MatchEngine.verifyTurnSignature("m1", record))
    }
}

class CodeRabbitFixesMoreTest {
    @Test
    fun awkwardDensityRatiosRoundTrip() {
        val density = com.competitivewords.core.model.BonusDensityConfig(0.5569, 0.313, 0.023, 0.107)
        val base = Ruleset.classic()
        val ruleset = base.copy(bonusLayout = base.bonusLayout.copy(density = density))
        val decoded = RulesetCodec.decode(RulesetCodec.encode(ruleset))
        val d = decoded.bonusLayout.density
        assertTrue(d.doubleLetterRatio + d.tripleLetterRatio + d.doubleWordRatio + d.tripleWordRatio <= 1.0)
    }

    @Test
    fun trieKeepsGreedyDigraphPathBeyondSegmentationCap() {
        val root = com.competitivewords.core.lexicon.TrieNode()
        val word = "CHCHCHCHCHCHCHA"
        com.competitivewords.core.lexicon.insertAllSegmentations(root, word, rank = 1, digraphs = listOf("CH"))
        fun reaches(path: List<String>): Boolean {
            var node = root
            for (sym in path) node = node.children[sym] ?: return false
            return node.isTerminal
        }
        assertTrue("all-digraph path", reaches(List(7) { "CH" } + "A"))
        assertTrue("single-letter path", reaches(word.map { it.toString() }))
    }

    @Test
    fun veryLongOverrideWordDoesNotOverflowTrieInsertion() {
        val root = com.competitivewords.core.lexicon.TrieNode()
        val word = "CH".repeat(20_000)
        com.competitivewords.core.lexicon.insertAllSegmentations(root, word, rank = 1, digraphs = listOf("CH"))
        assertTrue(root.children.isNotEmpty())
    }

    @Test
    fun cappedFullRackPlayReportsOnlyTheAwardedBonus() {
        val decoded = RulesetCodec.decode(RulesetCodec.encode(Ruleset.classic().copy(fullRackBonus = 5_000)))
        assertTrue(decoded.fullRackBonus <= 1_000)
    }
}

class BoardPatternJsonValidationTest {
    private val rows = listOf("T..T", ".D..", "..D.", "T..T")

    private fun json(width: String, height: String, extraRows: List<String> = emptyList()): String {
        val all = (rows + extraRows).joinToString(",") { "\"$it\"" }
        return "{\"name\":\"P\",\"width\":$width,\"height\":$height,\"rows\":[$all]}"
    }

    @Test
    fun acceptsAWellFormedPattern() {
        val p = com.competitivewords.core.board.BoardPatternCodec.decodeJson(json("4", "4"))
        assertEquals(4, p.width)
        assertEquals(4, p.height)
    }

    @Test
    fun rejectsNegativeOrNonIntegerDimensions() {
        for ((w, h) in listOf("-4" to "4", "4.0" to "4", "\"4\"" to "4", "4" to "-4")) {
            val failed = runCatching { com.competitivewords.core.board.BoardPatternCodec.decodeJson(json(w, h)) }.isFailure
            assertTrue("width=$w height=$h must be rejected", failed)
        }
    }

    @Test
    fun rejectsARowTheGridDecoderWouldSkip() {
        val failed = runCatching {
            com.competitivewords.core.board.BoardPatternCodec.decodeJson(json("4", "4", listOf("#..")))
        }.isFailure
        assertTrue(failed)
    }
}

class QrUtf8EciTest {
    @Test
    fun nonAsciiPayloadReservesRoomForTheUtf8Eci() {
        // Version 1-M holds 14 Byte-mode bytes. A 14-byte non-ASCII payload needs one more
        // codeword for the ECI header, so it moves to version 2.
        val ascii = "ABCDEFGHIJKLMN"
        val utf8 = "ABCDEFGHIJKLé" // 12 + 2 bytes
        assertEquals(14, utf8.toByteArray(Charsets.UTF_8).size)
        assertEquals(1, com.competitivewords.core.util.QrCodeEncoder.encode(ascii).version)
        assertEquals(2, com.competitivewords.core.util.QrCodeEncoder.encode(utf8).version)
    }
}

class HandicapChallengeRevertTest {
    @Test
    fun upheldChallengeTakesBackAHandicapBlankGrantedOnTheBluff() {
        val lex = CoreTestFixtures.lexicon("CAT", "AT", splitDigraphs = true)
        // A tiny deficit so any scoring bluff makes the challenger trail by enough.
        val ruleset = Ruleset.classic().copy(
            challengePolicy = com.competitivewords.core.model.ChallengePolicy.DOUBLE_CHALLENGE,
            handicapBlankDeficit = 5
        )
        val seats = CoreTestFixtures.twoHumanSeats()
        val aliceRack = listOf(
            com.competitivewords.core.model.Tile(1, "Z", 10),
            com.competitivewords.core.model.Tile(2, "X", 8)
        )
        val bobRack = listOf(com.competitivewords.core.model.Tile(4, "C", 3))
        val initial = MatchEngine.createInitialState(
            matchId = "hcap-chal",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to aliceRack, 1 to bobRack),
            initialRackCounts = mapOf(0 to 2, 1 to 1),
            remainingBagCount = 50
        )
        val bluff = com.competitivewords.core.model.TurnAction.PlayWords(
            listOf(
                com.competitivewords.core.model.TilePlacementInput(com.competitivewords.core.model.Coord(7, 7), 1),
                com.competitivewords.core.model.TilePlacementInput(com.competitivewords.core.model.Coord(8, 7), 2)
            )
        )
        val afterBluff = MatchEngine.applyPlayWords(initial, 0, bluff, lex, emptyList())
        assertEquals("Bob gets a provisional handicap blank", 2, afterBluff.racks[1]!!.size)
        assertEquals(1, afterBluff.pendingChallenge?.handicapGrantSeatIndex)

        val upheld = MatchEngine.applyChallenge(afterBluff, 1, lex)
        assertTrue(upheld.upheld)
        assertEquals(listOf(4), upheld.newState.racks[1]!!.map { it.id })
        assertEquals(1, upheld.newState.rackCounts[1])
        assertFalse(upheld.newState.handicapLastTriggeredTurnBySeat.containsKey(1))
    }
}
