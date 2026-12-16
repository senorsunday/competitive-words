package com.competitivewords.core

import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.model.*
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.ReplayHtmlExporter
import org.junit.Assert.*
import org.junit.Test

class ReplayExportTest {

    private fun sampleReplay(): ReplayCodec.PortableReplay {
        val tiles = listOf(
            PlacedTile(Coord(3, 3), Tile(1, "C", 3), placedOnTurn = 1),
            PlacedTile(Coord(4, 3), Tile(2, "A", 1), placedOnTurn = 1),
            PlacedTile(Coord(5, 3), Tile(3, "", 0, isBlank = true, assignedBlankSymbol = "T"), placedOnTurn = 1),
            PlacedTile(Coord(4, 4), Tile(4, "R", 1), placedOnTurn = 2),
            PlacedTile(Coord(4, 5), Tile(5, "T", 1), placedOnTurn = 2)
        )
        val records = listOf(
            TurnRecord(
                turnNumber = 1,
                seatIndex = 0,
                playerId = "replay-seat-0",
                action = TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(3, 3), 1),
                        TilePlacementInput(Coord(4, 3), 2),
                        TilePlacementInput(Coord(5, 3), 3, "T")
                    )
                ),
                formedWords = listOf(
                    FormedWord("CAT", Axis.HORIZONTAL, listOf(Coord(3, 3), Coord(4, 3), Coord(5, 3)), 8)
                ),
                scoreDelta = 8,
                timestampEpochMs = 1_700_000_000_000L
            ),
            TurnRecord(
                turnNumber = 2,
                seatIndex = 1,
                playerId = "replay-seat-1",
                action = TurnAction.PlayWords(
                    listOf(
                        TilePlacementInput(Coord(4, 4), 4),
                        TilePlacementInput(Coord(4, 5), 5)
                    )
                ),
                formedWords = listOf(
                    FormedWord("ART", Axis.VERTICAL, listOf(Coord(4, 3), Coord(4, 4), Coord(4, 5)), 6)
                ),
                scoreDelta = 6,
                timestampEpochMs = 1_700_000_000_000L
            )
        )
        return ReplayCodec.PortableReplay(
            rulesetName = "Growing Board (Solo) | Test",
            boardWidth = 7,
            boardHeight = 7,
            topology = BoardTopology(),
            bonusSquares = mapOf(
                Coord(3, 3) to BonusSquareType.DOUBLE_WORD,
                Coord(0, 0) to BonusSquareType.TRIPLE_WORD
            ),
            placedTiles = tiles,
            playerNamesBySeat = mapOf(0 to "Alice;1", 1 to "Bob:2"),
            finalScores = mapOf(0 to 8, 1 to 6),
            highestWord = "CAT",
            highestWordScore = 8,
            totalTurns = 2,
            endReason = "No legal moves remaining",
            playTurnRecords = records,
            completedEpochMs = 1_700_000_000_000L
        )
    }

    @Test
    fun replayCodecRoundTripsCleanlyIncludingFromDeepLink() {
        val original = sampleReplay()
        val code = ReplayCodec.encode(original)
        assertTrue(code.startsWith(ReplayCodec.PREFIX))

        val decodedDirect = ReplayCodec.decode(code)
        assertEquals(original, decodedDirect)

        val deepLinkMessage = "Check out my game!\n${ReplayCodec.buildDeepLink(code)}\nTap to step through."
        val decodedFromLink = ReplayCodec.decode(deepLinkMessage)
        assertEquals(original, decodedFromLink)

        // Verify MatchReplay.buildFrames reconstructs 3 frames cleanly
        val frames = MatchReplay.buildFrames(
            decodedFromLink.toFinalBoard(),
            decodedFromLink.playTurnRecords,
            decodedFromLink.playerNamesBySeat.keys
        )
        assertEquals(3, frames.size)
        assertEquals(0, frames[0].board.placedTiles.size)
        assertEquals(3, frames[1].board.placedTiles.size)
        assertEquals(5, frames[2].board.placedTiles.size)
        assertEquals("T", frames[2].board.placedTiles[Coord(5, 3)]?.tile?.effectiveSymbol)
    }

    @Test
    fun replayCodecRejectsInvalidCode() {
        var threw = false
        try {
            ReplayCodec.decode("not a valid replay string")
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException for invalid replay code", threw)
    }

    @Test
    fun htmlExporterProducesSafeSelfContainedInteractiveViewer() {
        val xssReplay = sampleReplay().copy(
            rulesetName = "Evil </script><img src=x onerror=alert(1)>",
            playerNamesBySeat = mapOf(0 to "<script>alert(1)</script>", 1 to "Bob")
        )
        val code = ReplayCodec.encode(xssReplay)
        val html = ReplayHtmlExporter.exportHtml(xssReplay, shareCode = code)

        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("id=\"scrubber\""))
        assertTrue(html.contains("id=\"btnPlay\""))
        assertTrue(html.contains("CAT"))
        assertTrue(html.contains("ART"))
        assertTrue(html.contains(code))
        assertFalse(html.contains("Evil </script>"))
        assertFalse(html.contains("<script>alert(1)</script>"))
    }

    @Test
    fun animatedGifEncoderProducesValidLoopingGif89a() {
        val w = 32
        val h = 24
        val frame1 = IntArray(w * h) { idx ->
            if ((idx % w) < w / 2) 0xFF0E2924.toInt() else 0xFFF5EBD6.toInt()
        }
        val frame2 = IntArray(w * h) { idx ->
            if ((idx / w) < h / 2) 0xFFF59E0B.toInt() else 0xFF1D4ED8.toInt()
        }
        val bytes = com.competitivewords.core.util.AnimatedGifEncoder.encode(
            width = w,
            height = h,
            frames = listOf(
                com.competitivewords.core.util.AnimatedGifEncoder.GifFrame(frame1, 80),
                com.competitivewords.core.util.AnimatedGifEncoder.GifFrame(frame2, 140)
            )
        )
        assertTrue("GIF output unexpectedly small: ${bytes.size}", bytes.size > 800)
        assertEquals("GIF89a", String(bytes, 0, 6, Charsets.US_ASCII))
        assertEquals(0x3B.toByte(), bytes.last())
        val gif = decodeGif(bytes, w, h)
        assertEquals("Loop count 0 means continuous playback", 0, gif.loopCount)
        assertEquals(listOf(80, 140), gif.delaysCs)
        assertEquals(2, gif.frames.size)
        assertArrayEquals(frame1, gif.frames[0])
        assertArrayEquals(frame2, gif.frames[1])
        assertFalse(gif.frames[0].contentEquals(gif.frames[1]))
    }

    private class DecodedGif(val frames: List<IntArray>, val delaysCs: List<Int>, val loopCount: Int?)

    /** Structured GIF89a reader: palettes, GCE delays, NETSCAPE2.0 loop count and LZW-decoded full-canvas frames. */
    private fun decodeGif(b: ByteArray, w: Int, h: Int): DecodedGif {
        fun u8(at: Int) = b[at].toInt() and 0xFF
        fun le16(at: Int) = u8(at) or (u8(at + 1) shl 8)
        assertEquals("GIF89a", String(b, 0, 6, Charsets.US_ASCII))
        assertEquals(w, le16(6))
        assertEquals(h, le16(8))
        fun readPalette(at: Int, packed: Int): IntArray {
            val n = 1 shl ((packed and 7) + 1)
            return IntArray(n) { k -> (0xFF shl 24) or (u8(at + 3 * k) shl 16) or (u8(at + 3 * k + 1) shl 8) or u8(at + 3 * k + 2) }
        }
        var i = 13
        var global: IntArray? = null
        if (u8(10) and 0x80 != 0) {
            global = readPalette(i, u8(10))
            i += 3 * global.size
        }
        val frames = mutableListOf<IntArray>()
        val delays = mutableListOf<Int>()
        var loopCount: Int? = null
        fun readSubBlocks(): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val n = u8(i++)
                if (n == 0) return out.toByteArray()
                out.write(b, i, n)
                i += n
            }
        }
        while (true) {
            when (u8(i)) {
                0x21 -> {
                    val label = u8(i + 1)
                    i += 2
                    when (label) {
                        0xF9 -> {
                            assertEquals("GCE block size", 4, u8(i))
                            delays += le16(i + 2)
                            i += 5
                            assertEquals("GCE terminator", 0, u8(i++))
                        }
                        0xFF -> {
                            val size = u8(i)
                            val app = String(b, i + 1, size, Charsets.US_ASCII)
                            i += 1 + size
                            val data = readSubBlocks()
                            if (app == "NETSCAPE2.0") {
                                assertEquals(1, data[0].toInt())
                                loopCount = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
                            }
                        }
                        else -> readSubBlocks()
                    }
                }
                0x2C -> {
                    val fx = le16(i + 1); val fy = le16(i + 3); val fw = le16(i + 5); val fh = le16(i + 7)
                    assertEquals(listOf(0, 0, w, h), listOf(fx, fy, fw, fh))
                    val packed = u8(i + 9)
                    assertEquals("Interlaced frames not expected", 0, packed and 0x40)
                    i += 10
                    var palette = global
                    if (packed and 0x80 != 0) {
                        palette = readPalette(i, packed)
                        i += 3 * palette.size
                    }
                    val minCodeSize = u8(i++)
                    val indices = lzwDecode(readSubBlocks(), minCodeSize, w * h)
                    frames += IntArray(w * h) { k -> palette!![indices[k]] }
                }
                0x3B -> return DecodedGif(frames, delays, loopCount)
                else -> fail("Unexpected GIF block 0x${u8(i).toString(16)} at $i")
            }
        }
    }

    private fun lzwDecode(data: ByteArray, minCodeSize: Int, pixelCount: Int): IntArray {
        val clear = 1 shl minCodeSize
        val end = clear + 1
        val out = IntArray(pixelCount)
        var outPos = 0
        val prefix = IntArray(4096)
        val suffix = IntArray(4096)
        val stack = IntArray(4097)
        var codeSize = minCodeSize + 1
        var next = end + 1
        var prev = -1
        var first = 0
        var bitBuf = 0L
        var bits = 0
        var pos = 0
        while (outPos < pixelCount) {
            while (bits < codeSize) {
                if (pos >= data.size) fail("LZW stream ended after $outPos of $pixelCount pixels")
                bitBuf = bitBuf or ((data[pos++].toLong() and 0xFF) shl bits)
                bits += 8
            }
            val code = (bitBuf and ((1L shl codeSize) - 1)).toInt()
            bitBuf = bitBuf ushr codeSize
            bits -= codeSize
            if (code == clear) {
                codeSize = minCodeSize + 1; next = end + 1; prev = -1; continue
            }
            if (code == end) break
            if (prev == -1) {
                out[outPos++] = code; prev = code; first = code; continue
            }
            var sp = 0
            var c = code
            if (code >= next) { stack[sp++] = first; c = prev }
            while (c > end) { stack[sp++] = suffix[c]; c = prefix[c] }
            first = c
            stack[sp++] = c
            while (sp > 0 && outPos < pixelCount) out[outPos++] = stack[--sp]
            if (next < 4096) {
                prefix[next] = prev; suffix[next] = first; next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            prev = code
        }
        assertEquals("Decoded pixel count", pixelCount, outPos)
        return out
    }
}
