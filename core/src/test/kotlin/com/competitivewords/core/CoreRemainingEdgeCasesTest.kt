package com.competitivewords.core

import com.competitivewords.core.board.BoardPattern
import com.competitivewords.core.board.BoardPatternCodec
import com.competitivewords.core.board.BoardPatternTransforms
import com.competitivewords.core.board.PaintSymmetryMode
import com.competitivewords.core.board.PatternFitMode
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.AnimatedGifEncoder
import com.competitivewords.core.util.QrCodeEncoder
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class CoreRemainingEdgeCasesTest {

    // -------------------------------------------------------------------------
    // 1. QrCodeEncoder version scaling, UTF-8 ECI, finder invariants, and bounds
    // -------------------------------------------------------------------------

    @Test
    fun qrCodeEncoder_scalesVersionsHandlesUtf8AndValidatesFinders() {
        val tiny = QrCodeEncoder.encode("")
        val shortAscii = QrCodeEncoder.encode("CW2:HELLO")
        val medium = QrCodeEncoder.encode("https://example.com/cw?code=" + "A".repeat(120))
        val longPayload = QrCodeEncoder.encode("CWT2:" + "B".repeat(500))
        val utf8 = QrCodeEncoder.encode("Παιχνίδι·日本語·Українська")

        assertTrue(tiny.size >= 21)
        assertTrue(shortAscii.size <= medium.size)
        assertTrue(medium.size < longPayload.size)

        for (matrix in listOf(tiny, shortAscii, medium, longPayload, utf8)) {
            assertEquals("QR size must follow 17 + 4*v", 0, (matrix.size - 17) % 4)
            assertEquals(matrix.size * matrix.size, matrix.modules.size)
            for ((ox, oy) in listOf(0 to 0, (matrix.size - 7) to 0, 0 to (matrix.size - 7))) {
                assertTrue("Finder top-left corner ($ox,$oy) must be dark", matrix.isDark(ox, oy))
                assertTrue("Finder center (${ox + 3},${oy + 3}) must be dark", matrix.isDark(ox + 3, oy + 3))
                assertFalse("Finder inner white ring (${ox + 1},${oy + 1}) must be light", matrix.isDark(ox + 1, oy + 1))
            }
        }

        var threw = false
        try {
            QrCodeEncoder.encode("X".repeat(5000))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Oversized QR payload must throw IllegalArgumentException", threw)
    }

    // -------------------------------------------------------------------------
    // 2. RackPracticeEngine modes, blanks, hooks, leave quiz, and curated decks
    // -------------------------------------------------------------------------

    @Test
    fun rackPracticeEngine_allModesBlanksHooksLeaveQuizAndCuratedDecks() {
        val lex = CoreTestFixtures.lexicon(
            "AA", "QI", "ZA", "XI", "XU", "AT", "TA", "IN", "ON", "AN", "AS", "IS", "IT", "TO", "NO",
            "CAT", "CATS", "SCAT", "CART", "CARTS", "STAR", "STARS", "RAT", "RATS", "ART", "ARTS",
            "TAR", "TARS", "ARE", "EAR", "ERA", "EAT", "ATE", "TEA", "SEA", "SAT", "SET", "TEN", "NET",
            "TON", "NOT", "ONE", "SON", "SUN", "RUN", "RAN", "MAN", "MEN", "PAN", "PEN", "PIN", "TIN",
            "SIN", "WIN", "FIN", "BIN", "DIN", "GIN", "KIN", "LIN", "MAT", "MET", "PAT", "PET", "PIT",
            "LEVEL", "RADAR", "KAYAK", "RETAINS", "RETINAS", "NASTIER", "STAINER", "ANESTRI", "ANTSIER",
            "RATINES", "STEARIN", "AEIOU", "EUOI", "AUREI", "OUIJA", "AUDIO", "ADIEU",
            "CRY", "DRY", "FRY", "TRY", "SHY", "SKY", "SLY", "SPY", "STY", "WRY", "QAT", "QIS",
            "JAZ", "ZAX", "ZEK", "JUT", "BOX", "FOX", "VEX", "WAX", "TAXI", "QUIZ"
        )
        val dist = LanguageRegistry.ENGLISH.distribution
        val profile = LanguageRegistry.ENGLISH

        for (mode in RackPracticeEngine.PracticeMode.entries) {
            val ch = RackPracticeEngine.generateChallenge(
                lexicon = lex,
                distribution = dist,
                rackSize = 7,
                rng = Random(42),
                mode = mode,
                includeBlank = (mode == RackPracticeEngine.PracticeMode.STANDARD)
            )
            assertEquals(7, ch.tiles.size)
            if (mode == RackPracticeEngine.PracticeMode.STANDARD) {
                assertTrue("includeBlank=true should place a blank tile on rack", ch.tiles.any { it.isBlank })
            }
        }

        val standard = RackPracticeEngine.generateChallenge(
            lexicon = lex,
            distribution = dist,
            rackSize = 7,
            rng = Random(7),
            mode = RackPracticeEngine.PracticeMode.STANDARD,
            includeBlank = false
        )
        val bestWord = standard.validWords.firstOrNull()?.word
        if (bestWord != null) {
            val validEval = RackPracticeEngine.evaluateGuess(standard, bestWord, profile, lex)
            assertTrue(validEval.isValid)
            assertNull(validEval.rejectReason)
        }
        val emptyEval = RackPracticeEngine.evaluateGuess(standard, "   ", profile, lex)
        assertFalse(emptyEval.isValid)
        assertNotNull(emptyEval.rejectReason)

        val notWordEval = RackPracticeEngine.evaluateGuess(standard, "ZZZZZZZ", profile, lex)
        assertFalse(notWordEval.isValid)
        assertNotNull(notWordEval.rejectReason)

        // Hook drill & Leave coach quiz
        val hookDrill = RackPracticeEngine.generateHookDrill(lex, rng = Random(11))
        assertNotNull(hookDrill)
        assertTrue(hookDrill!!.validHooks.isNotEmpty())

        val leaveQuizEn = RackPracticeEngine.generateLeaveCoachQuiz(lex, dist, englishValues = true, rng = Random(13))
        assertNotNull(leaveQuizEn)
        assertTrue(leaveQuizEn!!.options.size >= 2)
        val leaveQuizIntl = RackPracticeEngine.generateLeaveCoachQuiz(lex, dist, englishValues = false, rng = Random(13))
        assertNotNull(leaveQuizIntl)

        // All 6 curated study decks
        for (kind in RackPracticeEngine.CuratedDeckKind.entries) {
            val words = RackPracticeEngine.buildCuratedDeck(lex, kind, maxResults = 50)
            assertTrue("Expected curated deck $kind to be non-empty", words.isNotEmpty())
        }
    }

    // -------------------------------------------------------------------------
    // 3. BoardPatternCodec & BoardPatternTransforms
    // -------------------------------------------------------------------------

    @Test
    fun boardPatternCodec_transformsFitModesAndCorruptInputRejection() {
        val base = BoardPattern(
            name = "Diamond 7x7",
            width = 7,
            height = 7,
            bonuses = mapOf(
                Coord(0, 0) to BonusSquareType.TRIPLE_WORD,
                Coord(1, 2) to BonusSquareType.DOUBLE_LETTER,
                Coord(3, 3) to BonusSquareType.DOUBLE_WORD
            )
        )

        // 4x 90-degree rotations == original bonuses
        var rotated = base.bonuses
        var rw = 7
        var rh = 7
        repeat(4) {
            val (nextBonuses, nw, nh) = BoardPatternTransforms.rotateClockwise90(rotated, rw, rh)
            rotated = nextBonuses
            rw = nw
            rh = nh
        }
        assertEquals(7, rw)
        assertEquals(7, rh)
        assertEquals(base.bonuses, rotated)

        // Double horizontal & double vertical flips == original bonuses
        val hFlipped = BoardPatternTransforms.flipHorizontal(
            BoardPatternTransforms.flipHorizontal(base.bonuses, 7, 7), 7, 7
        )
        assertEquals(base.bonuses, hFlipped)
        val vFlipped = BoardPatternTransforms.flipVertical(
            BoardPatternTransforms.flipVertical(base.bonuses, 7, 7), 7, 7
        )
        assertEquals(base.bonuses, vFlipped)

        // Symmetry targets for every mode
        for (sym in PaintSymmetryMode.entries) {
            val targets = BoardPatternTransforms.symmetryTargets(Coord(1, 2), 7, 7, sym)
            assertTrue(targets.isNotEmpty())
            assertTrue(Coord(1, 2) in targets)
        }

        // Border, corners, diagonals helpers
        val border = BoardPatternTransforms.applyBorder(emptyMap(), 5, 5, BonusSquareType.DOUBLE_LETTER)
        assertEquals(16, border.size)
        val corners = BoardPatternTransforms.applyCorners(emptyMap(), 5, 5, BonusSquareType.TRIPLE_WORD)
        assertEquals(4, corners.size)
        val diags = BoardPatternTransforms.applyDiagonals(emptyMap(), 5, 5, BonusSquareType.DOUBLE_WORD)
        assertEquals(9, diags.size)

        // Fit modes onto larger target dimensions
        for (fit in PatternFitMode.entries) {
            val fitted = BoardPatternTransforms.fitOntoDimensions(base, 11, 11, fit)
            if (fit == PatternFitMode.RESIZE_TO_PATTERN) {
                assertEquals(7, fitted.width)
                assertEquals(7, fitted.height)
            } else {
                assertEquals(11, fitted.width)
                assertEquals(11, fitted.height)
            }
            assertTrue(fitted.bonuses.isNotEmpty())
        }

        // Round-trips across compact, ASCII, JSON, and auto-detect decode()
        val compact = BoardPatternCodec.encodeCompact(base)
        assertEquals(base.bonuses, BoardPatternCodec.decode(compact).bonuses)
        val ascii = BoardPatternCodec.encodeAsciiGrid(base, includeHeader = true)
        assertEquals(base.bonuses, BoardPatternCodec.decode(ascii).bonuses)
        val json = BoardPatternCodec.encodeJson(base)
        assertEquals(base.bonuses, BoardPatternCodec.decode(json).bonuses)

        // Corrupt inputs rejected cleanly
        for (bad in listOf("", "CWB1:not-valid-base64!!!", "{broken json", "???\n???")) {
            var threw = false
            try {
                BoardPatternCodec.decode(bad)
            } catch (_: Exception) {
                threw = true
            }
            assertTrue("Expected decode to reject corrupt input: '$bad'", threw)
        }
    }

    // -------------------------------------------------------------------------
    // 4. AnimatedGifEncoder multi-frame, play-once, StreamWriter, and guards
    // -------------------------------------------------------------------------

    @Test
    fun animatedGifEncoder_streamWriterBufferReuseLoopCountsAndGuards() {
        val w = 8
        val h = 6
        val red = 0xFFFF0000.toInt()
        val green = 0xFF00FF00.toInt()
        val blue = 0xFF0000FF.toInt()

        val playOnceBytes = AnimatedGifEncoder.encode(
            width = w,
            height = h,
            frames = listOf(
                AnimatedGifEncoder.GifFrame(IntArray(w * h) { red }, delayCentiseconds = 25),
                AnimatedGifEncoder.GifFrame(IntArray(w * h) { green }, delayCentiseconds = 50)
            ),
            loopCount = -1
        )
        val decodedOnce = GifTestDecoder.decode(playOnceBytes, w, h)
        assertEquals(2, decodedOnce.frames.size)
        assertEquals(listOf(25, 50), decodedOnce.delaysCs)
        assertNull("loopCount=-1 should omit NETSCAPE2.0 loop extension", decodedOnce.loopCount)

        val baos = ByteArrayOutputStream()
        val writer = AnimatedGifEncoder.StreamWriter(baos, w, h, loopCount = 2, animated = true)
        val reusableBuf = IntArray(w * h)
        for ((color, delay) in listOf(red to 10, green to 20, blue to 30)) {
            reusableBuf.fill(color)
            writer.addFrame(reusableBuf, delayCentiseconds = delay)
        }
        writer.finish()

        val decodedStream = GifTestDecoder.decode(baos.toByteArray(), w, h)
        assertEquals(3, decodedStream.frames.size)
        assertEquals(listOf(10, 20, 30), decodedStream.delaysCs)
        assertEquals(2, decodedStream.loopCount)

        var postFinishThrew = false
        try {
            writer.addFrame(reusableBuf, 10)
        } catch (_: IllegalStateException) {
            postFinishThrew = true
        }
        assertTrue("Adding a frame after finish() must throw", postFinishThrew)

        val emptyWriter = AnimatedGifEncoder.StreamWriter(ByteArrayOutputStream(), w, h)
        var emptyFinishThrew = false
        try {
            emptyWriter.finish()
        } catch (_: IllegalArgumentException) {
            emptyFinishThrew = true
        }
        assertTrue("Finishing with zero frames must throw", emptyFinishThrew)
    }
}
