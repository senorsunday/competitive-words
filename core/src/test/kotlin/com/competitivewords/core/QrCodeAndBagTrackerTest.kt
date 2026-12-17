package com.competitivewords.core

import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.TileBagTracker
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconLoader
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.QrCodeEncoder
import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.StandardCharsets

/**
 * Verifies ISO/IEC 18004 compliance of [QrCodeEncoder] (including full format-info verification,
 * bit-extraction, Reed-Solomon zero-syndrome check, and exact UTF-8 round-trip decode across
 * Versions 1–6) and strict rack privacy of [TileBagTracker].
 */
class QrCodeAndBagTrackerTest {

    @Test
    fun qrCodeEncoderProducesValidDecodableMatricesAcrossVersions1To6() {
        val payloads = listOf(
            "http://10.0.0.5:8080",                                              // Version 2 (20 B)
            "http://192.168.1.42:8080",                                          // Version 2 (24 B)
            "HI",                                                                // Version 1 (2 B)
            "http://192.168.100.200:8080/?join=classic",                         // Version 3 (41 B)
            "http://competitive-words-local-host.lan:8080/play?room=ABC123",     // Version 4 (61 B)
            "http://192.168.1.1:8080/" + "a".repeat(55),                         // Version 5 (79 B)
            "http://192.168.1.1:8080/" + "b".repeat(80)                          // Version 6 (104 B)
        )

        for (payload in payloads) {
            val qr = QrCodeEncoder.encode(payload)
            val n = qr.size
            assertEquals("QR size must match version formula 17 + 4*v", 17 + 4 * qr.version, n)

            // 1. Verify all three 7x7 finder patterns
            for ((fx, fy) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
                for (dy in 0 until 7) {
                    for (dx in 0 until 7) {
                        val expectedDark = dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4)
                        assertEquals(
                            "Finder mismatch at ($fx+$dx, $fy+$dy) for '$payload'",
                            expectedDark,
                            qr.isDark(fx + dx, fy + dy)
                        )
                    }
                }
            }

            // 2. Verify dark module at (8, n - 8)
            assertTrue("Dark module must be set at (8, size-8)", qr.isDark(8, n - 8))

            // 3. Verify both format info copies match identically and encode ECC-M + qr.mask
            var fmt1 = 0
            for (i in 0..5) fmt1 = (fmt1 shl 1) or if (qr.isDark(i, 8)) 1 else 0
            fmt1 = (fmt1 shl 1) or if (qr.isDark(7, 8)) 1 else 0
            fmt1 = (fmt1 shl 1) or if (qr.isDark(8, 8)) 1 else 0
            fmt1 = (fmt1 shl 1) or if (qr.isDark(8, 7)) 1 else 0
            for (i in 5 downTo 0) fmt1 = (fmt1 shl 1) or if (qr.isDark(8, i)) 1 else 0

            var fmt2 = 0
            for (i in 0..6) fmt2 = (fmt2 shl 1) or if (qr.isDark(8, n - 1 - i)) 1 else 0
            for (i in 0..7) fmt2 = (fmt2 shl 1) or if (qr.isDark(n - 8 + i, 8)) 1 else 0

            assertEquals("Both QR format info copies must be identical", fmt1, fmt2)
            val unmaskedFmt = fmt1 xor 0x5412
            val eccBits = (unmaskedFmt ushr 13) and 0x3
            val maskBits = (unmaskedFmt ushr 10) and 0x7
            assertEquals("ECC level must be M (00)", 0, eccBits)
            assertEquals("Mask bits must match chosen mask", qr.mask, maskBits)
            // Full 15-bit word, including the 10 BCH parity bits, from ISO/IEC 18004 Table C.1 (ECC level M).
            val expectedEccMFormatWords = intArrayOf(
                0b101010000010010, 0b101000100100101, 0b101111001111100, 0b101101101001011,
                0b100010111111001, 0b100000011001110, 0b100111110010111, 0b100101010100000
            )
            assertEquals("Format word (with BCH parity) for mask ${qr.mask}", expectedEccMFormatWords[qr.mask], fmt1)

            // 4. Unmask data modules, deinterleave blocks, verify RS syndromes == 0, and decode UTF-8 payload!
            val decoded = decodeByteModeEccM(qr)
            assertEquals("QR round-trip decode must match exact input URL", payload, decoded)
        }
    }

    private fun decodeByteModeEccM(qr: QrCodeEncoder.QrMatrix): String {
        val n = qr.size
        val isFn = BooleanArray(n * n)
        fun mark(x: Int, y: Int) { if (x in 0 until n && y in 0 until n) isFn[y * n + x] = true }
        for (i in 0 until n) { mark(6, i); mark(i, 6) }
        for ((cx, cy) in listOf(3 to 3, n - 4 to 3, 3 to n - 4)) {
            for (dy in -4..4) for (dx in -4..4) mark(cx + dx, cy + dy)
        }
        val align = when (qr.version) {
            1 -> intArrayOf()
            2 -> intArrayOf(6, 18)
            3 -> intArrayOf(6, 22)
            4 -> intArrayOf(6, 26)
            5 -> intArrayOf(6, 30)
            else -> intArrayOf(6, 34)
        }
        for (cy in align) for (cx in align) {
            if ((cx == 6 && cy == 6) || (cx == 6 && cy == n - 7) || (cx == n - 7 && cy == 6)) continue
            for (dy in -2..2) for (dx in -2..2) mark(cx + dx, cy + dy)
        }
        for (i in 0..8) { mark(8, i); mark(i, 8) }
        for (i in 0 until 8) { mark(n - 1 - i, 8); mark(8, n - 1 - i) }
        mark(8, n - 8)

        val bits = ArrayList<Int>()
        var right = n - 1
        var upward = true
        while (right >= 1) {
            if (right == 6) right = 5
            for (step in 0 until n) {
                val r = if (upward) n - 1 - step else step
                for (j in 0..1) {
                    val c = right - j
                    if (!isFn[r * n + c]) {
                        val inv = when (qr.mask) {
                            0 -> (r + c) % 2 == 0
                            1 -> r % 2 == 0
                            2 -> c % 3 == 0
                            3 -> (r + c) % 3 == 0
                            4 -> ((r / 2) + (c / 3)) % 2 == 0
                            5 -> ((r * c) % 2) + ((r * c) % 3) == 0
                            6 -> (((r * c) % 2) + ((r * c) % 3)) % 2 == 0
                            7 -> (((r + c) % 2) + ((r * c) % 3)) % 2 == 0
                            else -> false
                        }
                        val bit = if (qr.isDark(c, r) xor inv) 1 else 0
                        bits.add(bit)
                    }
                }
            }
            upward = !upward
            right -= 2
        }

        val numBytes = bits.size / 8
        val raw = IntArray(numBytes) { i ->
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i * 8 + b]
            v
        }

        val (numBlocks, dataPerBlock, ecPerBlock) = when (qr.version) {
            1 -> Triple(1, 16, 10)
            2 -> Triple(1, 28, 16)
            3 -> Triple(1, 44, 26)
            4 -> Triple(2, 32, 18)
            5 -> Triple(2, 43, 24)
            else -> Triple(4, 27, 16)
        }
        assertEquals(numBlocks * (dataPerBlock + ecPerBlock), raw.size)

        // De-interleave blocks and verify Reed-Solomon syndromes == 0 on every block!
        val gfExp = IntArray(512)
        val gfLog = IntArray(256)
        var v = 1
        for (i in 0 until 255) {
            gfExp[i] = v
            gfLog[v] = i
            v = v shl 1
            if (v >= 256) v = v xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]
        fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

        val dataStream = ArrayList<Int>()
        for (blk in 0 until numBlocks) {
            val cw = IntArray(dataPerBlock + ecPerBlock)
            for (i in 0 until dataPerBlock) {
                cw[i] = raw[i * numBlocks + blk]
                dataStream.add(cw[i])
            }
            for (i in 0 until ecPerBlock) {
                cw[dataPerBlock + i] = raw[numBlocks * dataPerBlock + i * numBlocks + blk]
            }
            // Evaluate codeword polynomial at alpha^0 .. alpha^(ecPerBlock-1) -> every syndrome MUST be 0!
            for (rootIdx in 0 until ecPerBlock) {
                val x = gfExp[rootIdx]
                var acc = 0
                for (coeff in cw) {
                    acc = mul(acc, x) xor coeff
                }
                assertEquals("RS syndrome $rootIdx failed for version ${qr.version} block $blk", 0, acc)
            }
        }

        // Parse Byte mode (0100) + 8-bit length + UTF-8 bytes
        val dataBits = ArrayList<Int>(dataStream.size * 8)
        for (b in dataStream) {
            for (i in 7 downTo 0) dataBits.add((b ushr i) and 1)
        }
        var p = 0
        fun readBits(cnt: Int): Int {
            var r = 0
            repeat(cnt) { r = (r shl 1) or dataBits[p++] }
            return r
        }
        assertEquals("Mode indicator must be Byte (0100)", 0b0100, readBits(4))
        val byteLen = readBits(8)
        val out = ByteArray(byteLen) { readBits(8).toByte() }
        return String(out, StandardCharsets.UTF_8)
    }

    @Test
    fun tileBagTrackerPreservesOpponentRackPrivacyAndSubtractsBoardAndBlanksFairly() {
        val ruleset = Ruleset.classic()
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val totalTiles = dist.totalTiles // 100 in classic English
        val lex = CompositeLexicon(listOf(LexiconLoader.loadFromText("en", "en", "English", "CAT\nCAZ")), splitDigraphs = true)

        val seats = listOf(
            PlayerSeat(0, "p0", "Alice", PlayerKind.HUMAN),
            PlayerSeat(1, "p1", "Bob", PlayerKind.HUMAN)
        )
        // Alice has C, A, Blank (assigned T when played -> must decrement Blank count, NOT T count!)
        // Bob secretly holds Z (10 pts, total=1 in English) — MUST remain counted as unseen for Alice!
        val rack0 = listOf(
            Tile(1, "C", 3), Tile(2, "A", 1), Tile(3, "", 0, isBlank = true), Tile(4, "E", 1)
        )
        val rack1 = listOf(Tile(5, "Z", 10), Tile(6, "Q", 10))
        var state = MatchEngine.createInitialState(
            matchId = "bag-privacy-test",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to rack0, 1 to rack1),
            initialRackCounts = mapOf(0 to rack0.size, 1 to rack1.size),
            remainingBagCount = totalTiles - rack0.size - rack1.size
        )

        // Alice plays C, A, Blank(as T) across center
        val play = TurnAction.PlayWords(
            listOf(
                TilePlacementInput(Coord(7, 7), 1),
                TilePlacementInput(Coord(8, 7), 2),
                TilePlacementInput(Coord(9, 7), 3, assignedBlankSymbol = "T")
            )
        )
        state = MatchEngine.applyPlayWords(state, 0, play, lex, drawnReplacementTiles = emptyList())

        // Compute unseen tiles from Alice's perspective (seat 0):
        // Visible to Alice: board (C, A, Blank) + Alice's rack (E) = 4 tiles.
        // Unseen to Alice: 100 - 4 = 96 tiles (94 in bag + 2 in Bob's rack).
        val aliceView = TileBagTracker.computeUnseenTiles(state, viewerSeatIndex = 0)
        assertEquals(totalTiles - 4, aliceView.totalUnseen)
        assertEquals(2, aliceView.opponentRackCount)

        val zEntry = aliceView.entries.first { it.symbol == "Z" }
        assertEquals("Bob's hidden Z must still appear unseen to Alice!", 1, zEntry.remainingCount)
        val qEntry = aliceView.entries.first { it.symbol == "Q" }
        assertEquals("Bob's hidden Q must still appear unseen to Alice!", 1, qEntry.remainingCount)

        // Blank used as 'T' must decrement '?' (2 -> 1), NOT 'T' (stays at 6)!
        val blankEntry = aliceView.entries.first { it.isBlank }
        assertEquals(1, blankEntry.remainingCount)
        val tEntry = aliceView.entries.first { it.symbol == "T" }
        assertEquals(6, tEntry.remainingCount)

        // Alice's own 'E' in rack is subtracted (12 -> 11)
        val eEntry = aliceView.entries.first { it.symbol == "E" }
        assertEquals(11, eEntry.remainingCount)

        // From Bob's perspective (seat 1), his own Z and Q ARE subtracted (0 unseen), while Alice's E is unseen (12)
        val bobView = TileBagTracker.computeUnseenTiles(state, viewerSeatIndex = 1)
        assertEquals(0, bobView.entries.first { it.symbol == "Z" }.remainingCount)
        assertEquals(12, bobView.entries.first { it.symbol == "E" }.remainingCount)
    }
}
