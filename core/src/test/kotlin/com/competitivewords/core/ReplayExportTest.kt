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
        assertFalse(html.contains("\"★\""))
        assertFalse(html.contains("\"✦\""))
    }

    @Test
    fun htmlExporterStylesStartSquareBeforeBonusesAndHandlesEmptyTurns() {
        val emptyReplay = sampleReplay().copy(
            placedTiles = emptyList(),
            playTurnRecords = emptyList(),
            finalScores = mapOf(0 to 0, 1 to 0),
            highestWord = "",
            highestWordScore = 0,
            totalTurns = 0,
            endReason = "Resigned"
        )
        val html = ReplayHtmlExporter.exportHtml(emptyReplay)

        val startRuleIdx = html.indexOf(".cell.b-S{")
        val doubleLetterIdx = html.indexOf(".cell.b-2L{")
        val tripleWordIdx = html.indexOf(".cell.b-3W{")
        assertTrue("Start-square CSS rule .cell.b-S must be emitted", startRuleIdx >= 0)
        assertTrue(
            ".cell.b-S must appear before bonus square rules so stacked bonus colors win the cascade",
            startRuleIdx < doubleLetterIdx && doubleLetterIdx < tripleWordIdx
        )
        assertTrue(
            "Start-square rule must include inset ring highlight",
            html.contains(".cell.b-S{background:var(--b2w);color:#4a1016;box-shadow:inset 0 0 0 1.5px")
        )
        assertTrue("Empty-turns export must still contain valid frames array", html.contains("\"frames\":[{"))
        assertTrue("Empty-turns export must still carry CSP header", html.contains("Content-Security-Policy"))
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
        val gif = GifTestDecoder.decode(bytes, w, h)
        assertEquals("Loop count 0 means continuous playback", 0, gif.loopCount)
        assertEquals(listOf(80, 140), gif.delaysCs)
        assertEquals(2, gif.frames.size)
        assertArrayEquals(frame1, gif.frames[0])
        assertArrayEquals(frame2, gif.frames[1])
        assertFalse(gif.frames[0].contentEquals(gif.frames[1]))
    }

    @Test
    fun streamingGifWriterMatchesTheInMemoryEncoderWithOneReusedBuffer() {
        val w = 6
        val h = 4
        val frames = (0 until 3).map { f ->
            com.competitivewords.core.util.AnimatedGifEncoder.GifFrame(
                IntArray(w * h) { p -> (0xFF shl 24) or ((p * 40 + f * 90) and 0xFFFFFF) },
                delayCentiseconds = 50 + f
            )
        }
        val expected = com.competitivewords.core.util.AnimatedGifEncoder.encode(w, h, frames, loopCount = 0)

        val out = java.io.ByteArrayOutputStream()
        val writer = com.competitivewords.core.util.AnimatedGifEncoder.StreamWriter(out, w, h, loopCount = 0, animated = true)
        val buffer = IntArray(w * h)
        for (frame in frames) {
            frame.argbPixels.copyInto(buffer)
            writer.addFrame(buffer, frame.delayCentiseconds)
        }
        writer.finish()

        org.junit.Assert.assertArrayEquals(expected, out.toByteArray())
    }
}
