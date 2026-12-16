package com.competitivewords.core

import com.competitivewords.core.ai.AiCommentaryLocalizations
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.CommentaryCategory
import com.competitivewords.core.ai.CommentaryVars
import com.competitivewords.core.board.BoardGeometry
import com.competitivewords.core.engine.DailyPuzzleEngine
import com.competitivewords.core.engine.MatchShareCardFormatter
import com.competitivewords.core.lexicon.WordGlossary
import com.competitivewords.core.model.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Closes coverage gaps across previously under-tested `:core` modules:
 * - [AiCommentaryLocalizations] across all 14 supported languages and categories
 * - [BoardGeometry] error branches, island-anchor disconnected plays, wrapped closed loops & anchors
 * - [DailyPuzzleEngine] date themes, determinism, star/percent bounds, evaluation & share cards
 * - [AiDifficulty] clamping, monotonicity across all 12 tiers, bands, and playstyles
 * - [WordGlossary] offline lookup normalization and missing-word handling
 * - [MatchShareCardFormatter] ties, 4-player podiums, rule tags, bingos, and empty/null boards
 */
class CoreCoverageGapsTest {

    // -------------------------------------------------------------------------
    // 1. AiCommentaryLocalizations (14 languages × categories & bonus names)
    // -------------------------------------------------------------------------

    @Test
    fun aiCommentaryLocalizations_normalizesLanguagesAndRendersEveryCategoryWithoutArtifacts() {
        assertEquals("yue", AiCommentaryLocalizations.normalizeLanguage("zh-HK"))
        assertEquals("yue", AiCommentaryLocalizations.normalizeLanguage("zh_MO"))
        assertEquals("yue", AiCommentaryLocalizations.normalizeLanguage("zh-Hant-HK"))
        assertEquals("yue", AiCommentaryLocalizations.normalizeLanguage("yue-Hant"))
        assertEquals("zh", AiCommentaryLocalizations.normalizeLanguage("zh-CN"))
        assertEquals("es", AiCommentaryLocalizations.normalizeLanguage("es_MX"))
        assertEquals("pt", AiCommentaryLocalizations.normalizeLanguage("pt-BR"))
        assertEquals("en", AiCommentaryLocalizations.normalizeLanguage("xx-ZZ"))
        assertEquals("en", AiCommentaryLocalizations.normalizeLanguage("   "))

        val activeBonuses = listOf(
            BonusSquareType.TRIPLE_WORD,
            BonusSquareType.DOUBLE_WORD,
            BonusSquareType.QUADRUPLE_LETTER,
            BonusSquareType.TRIPLE_LETTER,
            BonusSquareType.DOUBLE_LETTER
        )
        val sampleVars = CommentaryVars(
            primaryWord = "QUARTZ",
            scoreDelta = 42,
            hookWord = "QUARTZY",
            hookBonusLabel = "Triple Word",
            rareLetter = "Z",
            wordCount = 2,
            swapCount = 3,
            mirrorWord = "ZTRAUQ",
            reverseWord = "LIVE"
        )

        assertEquals(
            setOf("en", "es", "fr", "de", "it", "pt", "nl", "pl", "sv", "ru", "el", "uk", "zh", "yue"),
            AiCommentaryLocalizations.SUPPORTED_CODES
        )
        for (lang in AiCommentaryLocalizations.SUPPORTED_CODES) {
            assertTrue(
                "fallbackWordLabel must be non-blank for $lang",
                AiCommentaryLocalizations.fallbackWordLabel(lang).isNotBlank()
            )
            assertNull(AiCommentaryLocalizations.bonusFriendlyName(BonusSquareType.NONE, lang))
            assertNull(AiCommentaryLocalizations.bonusFriendlyName(BonusSquareType.BLOCKED, lang))
            for (bonus in activeBonuses) {
                val label = AiCommentaryLocalizations.bonusFriendlyName(bonus, lang)
                assertFalse("Bonus label for $bonus/$lang must not be blank", label.isNullOrBlank())
            }
            val map = if (lang == "en") {
                assertNull("English uses the default template path", AiCommentaryLocalizations.templatesFor("en"))
                com.competitivewords.core.ai.AiCommentaryEngine.englishTemplatesByCategory()
            } else {
                AiCommentaryLocalizations.templatesFor(lang)
            }
            assertNotNull("Expected localized commentary templates for $lang", map)
            // The engine falls back to English only for a missing locale, not per category, so every
            // locale must cover every category.
            assertEquals("Categories for $lang", CommentaryCategory.entries.toSet(), map!!.keys)
            val seenIds = mutableSetOf<String>()
            for ((cat, templates) in map) {
                assertTrue("Category $cat for $lang must have >= 1 template", templates.isNotEmpty())
                for (tmpl in templates) {
                    assertTrue("Duplicate template id '${tmpl.id}' in $lang", seenIds.add(tmpl.id))
                    assertEquals(cat, tmpl.category)
                    val rendered = tmpl.render(sampleVars)
                    assertTrue("Rendered template '${tmpl.id}' in $lang must not be blank", rendered.isNotBlank())
                    assertFalse("Rendered template '${tmpl.id}' leaked literal 'null'", rendered.contains("null"))
                    assertFalse("Rendered template '${tmpl.id}' leaked unformatted '%s'", rendered.contains("%s"))
                }
            }
        }
        assertNull(AiCommentaryLocalizations.templatesFor("unknown"))
    }

    // -------------------------------------------------------------------------
    // 2. BoardGeometry (every error branch, disconnected anchor, closed loops)
    // -------------------------------------------------------------------------

    @Test
    fun boardGeometry_validatesEveryErrorBranchAndIslandAnchorDisconnect() {
        val board = CoreTestFixtures.makeBoard(
            size = 7,
            bonusSquares = mapOf(Coord(2, 2) to BonusSquareType.BLOCKED)
        )
        val tileA = Tile(1, "A", 1)
        val tileT = Tile(2, "T", 1)
        val unassignedBlank = Tile(3, "", 0, isBlank = true)

        fun assertGeoError(
            b: Board,
            placements: Map<Coord, Tile>,
            expected: BoardGeometry.PlacementGeometryError,
            allowDisconnected: Boolean = false
        ) {
            val res = BoardGeometry.extractPlacementSpans(b, placements, allowDisconnected)
            assertTrue("Expected Invalid($expected), got $res", res is BoardGeometry.PlacementGeometryResult.Invalid)
            assertEquals(expected, (res as BoardGeometry.PlacementGeometryResult.Invalid).error)
        }

        // Empty placement
        assertGeoError(board, emptyMap(), BoardGeometry.PlacementGeometryError.EMPTY_PLACEMENT)
        // Out of bounds (negative and >= width)
        assertGeoError(board, mapOf(Coord(-1, 3) to tileA), BoardGeometry.PlacementGeometryError.OUT_OF_BOUNDS)
        assertGeoError(board, mapOf(Coord(7, 3) to tileA), BoardGeometry.PlacementGeometryError.OUT_OF_BOUNDS)
        // Blocked square
        assertGeoError(board, mapOf(Coord(2, 2) to tileA, Coord(3, 2) to tileT), BoardGeometry.PlacementGeometryError.SQUARE_BLOCKED)
        // Unassigned blank
        assertGeoError(board, mapOf(Coord(3, 3) to unassignedBlank, Coord(4, 3) to tileT), BoardGeometry.PlacementGeometryError.BLANK_NEEDS_SYMBOL)
        // Not single line
        assertGeoError(board, mapOf(Coord(3, 3) to tileA, Coord(4, 4) to tileT), BoardGeometry.PlacementGeometryError.NOT_SINGLE_LINE)
        // Opening must cover start zone (3,3) unless allowDisconnected
        assertGeoError(board, mapOf(Coord(0, 0) to tileA, Coord(1, 0) to tileT), BoardGeometry.PlacementGeometryError.OPENING_START_ZONE)
        // Opening must be at least 2 tiles
        assertGeoError(board, mapOf(Coord(3, 3) to tileA), BoardGeometry.PlacementGeometryError.OPENING_MIN_TWO)
        // Non-contiguous gap on empty board
        assertGeoError(board, mapOf(Coord(3, 3) to tileA, Coord(5, 3) to tileT), BoardGeometry.PlacementGeometryError.NOT_CONTIGUOUS)

        // Disconnected opening allowed when allowDisconnected = true (2+ tiles)
        val islandOpening = BoardGeometry.extractPlacementSpans(
            board,
            mapOf(Coord(0, 0) to tileA, Coord(1, 0) to tileT),
            allowDisconnected = true
        )
        assertTrue(islandOpening is BoardGeometry.PlacementGeometryResult.Valid)

        // Populated board checks: occupied square, must connect, disconnected single-tile vs 2-tile island
        val populated = board.withPlacements(
            listOf(
                PlacedTile(Coord(3, 3), tileA, placedOnTurn = 1),
                PlacedTile(Coord(4, 3), tileT, placedOnTurn = 1)
            )
        )
        assertGeoError(populated, mapOf(Coord(3, 3) to Tile(4, "C", 3)), BoardGeometry.PlacementGeometryError.SQUARE_OCCUPIED)
        assertGeoError(populated, mapOf(Coord(0, 0) to Tile(4, "C", 3), Coord(1, 0) to Tile(5, "A", 1)), BoardGeometry.PlacementGeometryError.MUST_CONNECT_EXISTING)
        assertGeoError(
            populated,
            mapOf(Coord(0, 0) to Tile(4, "C", 3)),
            BoardGeometry.PlacementGeometryError.OPENING_MIN_TWO,
            allowDisconnected = true
        )
        val islandMidgame = BoardGeometry.extractPlacementSpans(
            populated,
            mapOf(Coord(0, 0) to Tile(4, "C", 3), Coord(1, 0) to Tile(5, "A", 1)),
            allowDisconnected = true
        )
        assertTrue(islandMidgame is BoardGeometry.PlacementGeometryResult.Valid)

        // Single-tile placement picks VERTICAL primaryAxis when vertical span is longer than horizontal
        val verticalHookBoard = populated.withPlacements(
            listOf(PlacedTile(Coord(3, 4), Tile(6, "R", 1), placedOnTurn = 2))
        )
        val singleRes = BoardGeometry.extractPlacementSpans(
            verticalHookBoard,
            mapOf(Coord(3, 5) to Tile(7, "T", 1))
        )
        assertTrue(singleRes is BoardGeometry.PlacementGeometryResult.Valid)
        assertEquals(Axis.VERTICAL, (singleRes as BoardGeometry.PlacementGeometryResult.Valid).primaryAxis)
    }

    @Test
    fun boardGeometry_closedLoopReadingsAndTorusAnchorSquares() {
        val torus = Board(
            width = 4,
            height = 4,
            topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
            bonusSquares = mapOf(Coord(0, 1) to BonusSquareType.BLOCKED),
            startZone = StartZone(1..2, 1..2),
            placedTiles = mapOf(
                Coord(0, 0) to PlacedTile(Coord(0, 0), Tile(1, "S", 1), 1),
                Coord(1, 0) to PlacedTile(Coord(1, 0), Tile(2, "T", 1), 1),
                Coord(2, 0) to PlacedTile(Coord(2, 0), Tile(3, "A", 1), 1),
                Coord(3, 0) to PlacedTile(Coord(3, 0), Tile(4, "R", 1), 1)
            )
        )

        // Full row on horizontal-wrap board produces a closed loop with 4 forward + 4 reverse rotations
        val span = BoardGeometry.extractSpanThrough(torus, Coord(2, 0), Axis.HORIZONTAL) { c ->
            torus.tileAt(c)?.tile?.effectiveSymbol
        }
        assertTrue("Full wrapped row must be flagged as closed loop", span.isClosedLoop)
        val forwardOnly = span.readingCandidates(allowReverse = false)
        assertEquals(listOf("STAR", "TARS", "ARST", "RSTA"), forwardOnly.map { it.word })
        assertTrue(forwardOnly.none { it.isReversed })

        val forwardAndRev = span.readingCandidates(allowReverse = true)
        assertEquals(8, forwardAndRev.size)
        assertTrue("Reverse closed loop must include RATS", forwardAndRev.any { it.word == "RATS" && it.isReversed })

        // Non-closed span with allowReverse returns forward + reversed
        val openSpan = BoardGeometry.ExtractedSpan(
            spanKey = "H:1:0",
            axis = Axis.HORIZONTAL,
            coords = listOf(Coord(0, 1), Coord(1, 1), Coord(2, 1)),
            symbols = listOf("T", "A", "P"),
            isClosedLoop = false
        )
        assertEquals(listOf("TAP"), openSpan.readingCandidates(allowReverse = false).map { it.word })
        assertEquals(listOf("TAP", "PAT"), openSpan.readingCandidates(allowReverse = true).map { it.word })

        // Torus anchors wrap across row 0 <-> row 3 and exclude blocked (0,1)
        val anchors = BoardGeometry.findAnchorSquares(torus).toSet()
        assertTrue("Torus vertical wrap should expose (0,3) as anchor adjacent to (0,0)", Coord(0, 3) in anchors)
        assertFalse("Blocked square (0,1) must not be an anchor", Coord(0, 1) in anchors)
        assertFalse("Occupied square (1,0) must not be an anchor", Coord(1, 0) in anchors)

        // Empty board anchors return non-blocked start zone squares only
        val emptyWithBlockedStart = Board(
            width = 4,
            height = 4,
            topology = BoardTopology(),
            bonusSquares = mapOf(Coord(1, 1) to BonusSquareType.BLOCKED),
            startZone = StartZone(1..2, 1..2),
            placedTiles = emptyMap()
        )
        val emptyAnchors = BoardGeometry.findAnchorSquares(emptyWithBlockedStart).toSet()
        assertEquals(setOf(Coord(2, 1), Coord(1, 2), Coord(2, 2)), emptyAnchors)
    }

    // -------------------------------------------------------------------------
    // 3. DailyPuzzleEngine (themes, determinism, evaluation, stars, share card)
    // -------------------------------------------------------------------------

    @Test
    fun dailyPuzzleEngine_themesDeterminismEvaluationAndShareCardFormatting() {
        // 2026-06-03 = Wednesday (BONUS_HUNTER), 2026-06-05 = Friday (MIRROR_PALINDROME),
        // 2026-06-07 = Sunday (MIRROR_PALINDROME), 2026-06-01 = Monday (CLASSIC_CROSSWORD)
        assertEquals(DailyPuzzleEngine.PuzzleTheme.BONUS_HUNTER, DailyPuzzleEngine.themeForDate("2026-06-03"))
        assertEquals(DailyPuzzleEngine.PuzzleTheme.MIRROR_PALINDROME, DailyPuzzleEngine.themeForDate("2026-06-05"))
        assertEquals(DailyPuzzleEngine.PuzzleTheme.MIRROR_PALINDROME, DailyPuzzleEngine.themeForDate("2026-06-07"))
        assertEquals(DailyPuzzleEngine.PuzzleTheme.CLASSIC_CROSSWORD, DailyPuzzleEngine.themeForDate("2026-06-01"))
        assertEquals(DailyPuzzleEngine.PuzzleTheme.CLASSIC_CROSSWORD, DailyPuzzleEngine.themeForDate("not-a-date"))

        assertEquals(
            DailyPuzzleEngine.seedForDate("2026-06-03", "EN"),
            DailyPuzzleEngine.seedForDate("2026-06-03", "en")
        )
        assertNotEquals(
            DailyPuzzleEngine.seedForDate("2026-06-03", "en"),
            DailyPuzzleEngine.seedForDate("2026-06-04", "en")
        )

        val lex = CoreTestFixtures.lexicon(
            listOf(
                "AT", "TO", "IN", "ON", "AN", "AS", "IT", "IS", "BE", "DO", "GO", "NO", "SO", "UP", "WE",
                "OR", "OF", "TA", "RE", "ER", "AR", "EN", "ET", "TI", "SI", "AI", "AE", "OE", "OI", "QI", "ZA",
                "CAT", "DOG", "BAT", "RAT", "HAT", "MAT", "SAT", "PAT", "TAP", "TOP", "POT", "COT", "DOT",
                "CAR", "BAR", "TAR", "FAR", "JAR", "ARE", "EAR", "ERA", "ATE", "EAT", "TEA", "SEA", "SET",
                "NET", "TEN", "PEN", "PAN", "PIN", "TIN", "SIN", "WIN", "RUN", "SUN", "FUN", "GUN", "TON",
                "ART", "ANT", "AND", "END", "OLD", "ONE", "OUT", "OUR", "OWN", "RED", "RID", "ROD", "NOD",
                "STAR", "RATE", "TARE", "TEAR", "CART", "PART", "TRAP", "TONE", "NOTE", "BONE", "CONE",
                "DONE", "GONE", "LONE", "STONE", "STARE", "CRATE", "TRACE", "TRAIN", "RAIN", "PAIN", "MAIN",
                "WATER", "LATER", "RATED", "TRADE", "TREAD", "GREAT", "GRATE", "BOARD", "WORDS", "SCORE"
            ),
            splitDigraphs = false
        )
        val specA = DailyPuzzleEngine.generateDailyPuzzle("2026-06-03", "unknown-lang", lex)!!
        val specB = DailyPuzzleEngine.generateDailyPuzzle("2026-06-03", "en", lex)!!
        assertEquals("Unknown language must fall back to en", "en", specA.languageCode)
        assertEquals(DailyPuzzleEngine.PuzzleTheme.BONUS_HUNTER, specA.theme)
        assertEquals(specA.rack.map { it.symbol }, specB.rack.map { it.symbol })
        assertEquals(specA.board.placedTiles.keys, specB.board.placedTiles.keys)
        assertTrue("Generated puzzle should have a positive optimal score", specA.optimalScore > 0)
        assertTrue("Optimal placements must be non-empty", specA.optimalPlacements.isNotEmpty())

        // A lexicon whose only word can't fit the 11x11 board has no legal move: no puzzle.
        val tooLong = CoreTestFixtures.lexicon(listOf("CONVERSATION"), splitDigraphs = false)
        assertNull(CoreTestFixtures.withUnboundedAiSearch { DailyPuzzleEngine.generateDailyPuzzle("2026-06-03", "en", tooLong) })

        // A slow device (here a clock that jumps a second per reading) gets the same puzzle as a fast one.
        val fast = CoreTestFixtures.withUnboundedAiSearch { DailyPuzzleEngine.generateDailyPuzzle("2026-06-04", "en", lex)!! }
        val previousClock = com.competitivewords.core.ai.AiPlayerEngine.searchClockNs
        val ticks = java.util.concurrent.atomic.AtomicLong()
        com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = { ticks.addAndGet(1_000_000_000L) }
        val slow = try {
            DailyPuzzleEngine.generateDailyPuzzle("2026-06-04", "en", lex)!!
        } finally {
            com.competitivewords.core.ai.AiPlayerEngine.searchClockNs = previousClock
        }
        assertEquals(fast.board, slow.board)
        assertEquals(fast.rack.map { it.id }, slow.rack.map { it.id })
        assertEquals(fast.optimalScore, slow.optimalScore)
        assertEquals(fast.threeStarThreshold, slow.threeStarThreshold)

        // Evaluating optimal placements reproduces exact optimal score and 3 stars / 100%
        val optAttempt = DailyPuzzleEngine.evaluateAttempt(specA, specA.optimalPlacements, lex)
        assertTrue("Optimal play must evaluate as valid", optAttempt.isValid)
        assertEquals(specA.optimalScore, optAttempt.score)
        assertEquals(3, optAttempt.starsEarned)
        assertEquals(100, optAttempt.percentOfOptimal)

        // Empty placement evaluates cleanly as invalid
        val invalidAttempt = DailyPuzzleEngine.evaluateAttempt(specA, emptyList(), lex)
        assertFalse(invalidAttempt.isValid)
        assertNotNull(invalidAttempt.invalidReason)

        // Threshold and clamping helpers
        assertEquals(0, specA.strictStarsForScore(0))
        assertEquals(0, specA.strictStarsForScore((specA.oneStarThreshold - 1).coerceAtLeast(0)))
        assertEquals(1, specA.strictStarsForScore(specA.oneStarThreshold))
        assertEquals(2, specA.strictStarsForScore(specA.twoStarThreshold))
        assertEquals(3, specA.strictStarsForScore(specA.threeStarThreshold))
        assertEquals(100, specA.percentOfOptimal(specA.optimalScore + 50))
        assertEquals(0, specA.copy(optimalScore = 0).percentOfOptimal(25))

        val bonusCard = DailyPuzzleEngine.formatShareCard(specA, specA.optimalScore, 3)
        assertTrue(bonusCard.contains("Bonus Hunter"))
        assertTrue(bonusCard.contains("★★★"))

        val mirrorCard = DailyPuzzleEngine.formatShareCard(
            specA.copy(theme = DailyPuzzleEngine.PuzzleTheme.MIRROR_PALINDROME),
            playerScore = 0,
            starsEarned = 0
        )
        assertTrue(mirrorCard.contains("→↓←↑"))
        assertTrue(mirrorCard.contains("☆☆☆"))
    }

    // -------------------------------------------------------------------------
    // 4. AiDifficulty (12-tier monotonicity, clamping, bands & styles)
    // -------------------------------------------------------------------------

    @Test
    fun aiDifficulty_isMonotonicAcrossAllTwelveLevelsAndClampsOutOfRange() {
        assertEquals(12, AiDifficulty.profiles.size)
        for (lvl in 1..12) {
            val p = AiDifficulty.profile(lvl)
            assertEquals(lvl, p.level)
            assertTrue(p.name.isNotBlank())
            assertTrue(p.summary.isNotBlank())
            assertTrue(p.label.contains("Level $lvl"))
            assertEquals(p.name, AiDifficulty.name(lvl))
            assertEquals(p.label, AiDifficulty.label(lvl))
            assertTrue(lvl in AiDifficulty.Band.of(lvl).levels)
        }

        // Verify monotonic non-decreasing strength progression from level 1 to 12
        for (i in 0 until AiDifficulty.profiles.lastIndex) {
            val lo = AiDifficulty.profiles[i]
            val hi = AiDifficulty.profiles[i + 1]
            assertTrue("vocabularyRankLimit must be non-decreasing", hi.vocabularyRankLimit >= lo.vocabularyRankLimit)
            assertTrue("boardVision must be non-decreasing", hi.boardVision >= lo.boardVision)
            assertTrue("leaveWeight must be non-decreasing", hi.leaveWeight >= lo.leaveWeight)
            assertTrue("defenseWeight must be non-decreasing", hi.defenseWeight >= lo.defenseWeight)
            assertTrue("swapSkill must be non-decreasing", hi.swapSkill >= lo.swapSkill)
            assertTrue("scoreAwareness must be non-decreasing", hi.scoreAwareness >= lo.scoreAwareness)
            assertTrue("endgameSkill must be non-decreasing", hi.endgameSkill >= lo.endgameSkill)
            assertTrue("lookaheadMoves must be non-decreasing", hi.lookaheadMoves >= lo.lookaheadMoves)
        }

        // Out-of-range clamping
        assertEquals(1, AiDifficulty.profile(-10).level)
        assertEquals(1, AiDifficulty.profile(0).level)
        assertEquals(12, AiDifficulty.profile(99).level)
        assertEquals(AiDifficulty.Band.EASY, AiDifficulty.Band.of(-5))
        assertEquals(AiDifficulty.Band.EXPERT, AiDifficulty.Band.of(42))

        for (style in AiStyle.entries) {
            assertTrue(AiDifficulty.styleName(style).isNotBlank())
            assertTrue(AiDifficulty.styleSummary(style).isNotBlank())
        }
    }

    // -------------------------------------------------------------------------
    // 5. WordGlossary (offline lookup normalization)
    // -------------------------------------------------------------------------

    @Test
    fun wordGlossary_handlesNormalizationTacticalWordsAndUnknowns() {
        val qi = WordGlossary.lookup("  qi ")
        assertNotNull(qi)
        assertEquals("QI", qi!!.word)
        assertTrue(qi.partOfSpeech.isNotBlank())
        assertTrue(qi.definition.isNotBlank())

        for (w in listOf("AA", "ZA", "XI", "QAT", "ZAX", "VEX", "KIP", "YUK")) {
            val entry = WordGlossary.lookup(w.lowercase())
            assertNotNull("Expected offline glossary entry for $w", entry)
            assertTrue(entry!!.definition.isNotBlank())
        }
        assertNull(WordGlossary.lookup(""))
        assertNull(WordGlossary.lookup("   "))
        assertNull(WordGlossary.lookup("XYZZYNOTINLIST"))
    }

    // -------------------------------------------------------------------------
    // 6. MatchShareCardFormatter (ties, 4-player podium, rule tags, bingos)
    // -------------------------------------------------------------------------

    @Test
    fun matchShareCardFormatter_handlesTiesFourPlayersRuleTagsAndNullBoard() {
        val ruleset = Ruleset.classic().copy(
            allowReverseHorizontal = true,
            allowReverseVertical = true,
            doubleBidirectionalWords = true,
            triplePalindromeWords = true
        )
        val tags = MatchShareCardFormatter.extractRuleTags(ruleset)
        assertEquals(listOf("→↓←↑", "↔×2", "×3"), tags)

        val tiedCard = MatchShareCardFormatter.format(
            MatchShareCardFormatter.ShareCardInput(
                rulesetName = "Mirror Blitz",
                boardWidth = 11,
                boardHeight = 11,
                topologyLabel = "Flat",
                rankedScores = listOf("Alice" to 210, "Bob" to 210, "Cara" to 180, "Dan" to 120),
                highestWordScore = 64,
                totalTurns = 18,
                board = null,
                dailyIsoDate = "2026-06-05",
                ruleTags = tags,
                highestWord = "LEVEL",
                highestWordPlayer = "Alice",
                longestWord = "QUARTZ",
                totalWordsPlayed = 22,
                bingoCount = 1,
                endReason = "Bag empty"
            )
        )
        assertTrue(tiedCard.contains("Daily — 2026-06-05"))
        assertTrue(tiedCard.contains("Tied at 210 pts"))
        assertTrue(tiedCard.contains("🥇 Alice: 210 pts"))
        assertTrue(tiedCard.contains("🥈 Bob: 210 pts"))
        assertTrue(tiedCard.contains("🥉 Cara: 180 pts"))
        assertTrue(tiedCard.contains("• Dan: 120 pts"))
        assertTrue(tiedCard.contains("1 Bingo"))
        assertTrue(tiedCard.contains("→↓←↑ ↔×2 ×3"))
    }
}
