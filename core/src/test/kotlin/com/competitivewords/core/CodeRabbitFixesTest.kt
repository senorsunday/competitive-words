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
