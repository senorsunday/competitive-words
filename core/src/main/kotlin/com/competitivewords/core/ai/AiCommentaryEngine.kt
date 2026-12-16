package com.competitivewords.core.ai

import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.*
import kotlin.math.abs
import kotlin.random.Random

enum class CommentaryCategory {
    FULL_RACK_BINGO,
    PALINDROME_TRIPLE,
    BIDIRECTIONAL_DOUBLE,
    BLOCKED_TRIPLE_WORD,
    OPENED_TRIPLE_WORD,
    SETUP_EASY_PLURAL_OR_HOOK,
    HUGE_SCORE,
    RARE_HIGH_VALUE_TILE,
    TOOK_THE_LEAD,
    MULTI_WORD_COMBO,
    DOUBLE_WORD_PLAY,
    OPENING_MOVE,
    CLOSE_GAME,
    HUMAN_SWAPPED,
    HUMAN_PASSED,
    GENERAL_PLAY
}

data class AiCommentaryMessage(
    val templateId: String,
    val category: CommentaryCategory,
    val speakerSeatIndex: Int,
    val speakerName: String,
    val aiTier: Int,
    val text: String
)

/**
 * Pure-Kotlin contextual commentary engine for AI opponents reacting to human player actions.
 *
 * Privacy / Fairness guarantee:
 * This engine intentionally takes ONLY public board, score, and turn information — never any
 * player's Rack tiles — making it architecturally impossible to leak hidden tiles.
 */
object AiCommentaryEngine {

    const val DEFAULT_RECENT_HISTORY_LIMIT = 20

    /**
     * Generates a non-repeating AI commentary message reacting to a human player's completed turn.
     *
     * @param prevBoard Board state immediately before the human turn.
     * @param afterBoard Board state immediately after the human turn.
     * @param scoresBefore Public scores before the turn.
     * @param scoresAfter Public scores after the turn.
     * @param ruleset Active match ruleset.
     * @param aiSeat The AI seat that will speak.
     * @param turnRecord The public [TurnRecord] for the human's action.
     * @param lexicon Active match lexicon (used only to spot public board hooks like plurals).
     * @param recentTemplateIds Recently used template IDs to avoid repetition.
     * @param rng Random source for selecting among applicable templates.
     * @param languageCode BCP-47 / 2-letter UI language code (defaults to English).
     */
    fun reactToHumanTurn(
        prevBoard: Board,
        afterBoard: Board,
        scoresBefore: Map<Int, Int>,
        scoresAfter: Map<Int, Int>,
        ruleset: Ruleset,
        aiSeat: PlayerSeat,
        turnRecord: TurnRecord,
        lexicon: CompositeLexicon,
        recentTemplateIds: Collection<String> = emptyList(),
        rng: Random = Random.Default,
        languageCode: String = "en"
    ): AiCommentaryMessage? {
        if (aiSeat.kind != PlayerKind.AI) return null
        val humanSeatIndex = turnRecord.seatIndex
        if (humanSeatIndex == aiSeat.seatIndex) return null

        val action = turnRecord.action
        if (action is TurnAction.Resign) return null

        val lang = AiCommentaryLocalizations.normalizeLanguage(languageCode)
        val tier = (aiSeat.aiTier ?: 5).coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val recentSet = recentTemplateIds.toSet()

        val vars: CommentaryVars
        val tieredCategories: List<List<CommentaryCategory>>

        when (action) {
            is TurnAction.TileSwap -> {
                vars = CommentaryVars(
                    primaryWord = "",
                    scoreDelta = 0,
                    hookWord = null,
                    hookBonusLabel = null,
                    rareLetter = null,
                    wordCount = 0,
                    swapCount = action.tileIds.size
                )
                tieredCategories = listOf(listOf(CommentaryCategory.HUMAN_SWAPPED))
            }

            is TurnAction.Pass -> {
                vars = CommentaryVars(
                    primaryWord = "",
                    scoreDelta = 0,
                    hookWord = null,
                    hookBonusLabel = null,
                    rareLetter = null,
                    wordCount = 0,
                    swapCount = 0
                )
                tieredCategories = listOf(listOf(CommentaryCategory.HUMAN_PASSED))
            }

            is TurnAction.PlayWords -> {
                val placedCoords = action.placements.map { it.coord }.toSet()
                val primaryWord = turnRecord.formedWords.maxByOrNull { it.score }?.word
                    ?: turnRecord.formedWords.firstOrNull()?.word
                    ?: AiCommentaryLocalizations.fallbackWordLabel(lang)

                val palindromeWord = turnRecord.formedWords
                    .filter { it.bidirectionalBonus == BidirectionalWordBonus.PALINDROME_TRIPLE }
                    .maxByOrNull { it.score }
                val bidirectionalWord = turnRecord.formedWords
                    .filter { it.bidirectionalBonus == BidirectionalWordBonus.BIDIRECTIONAL_DOUBLE }
                    .maxByOrNull { it.score }

                val mysteryBonuses = ruleset.mysteryBonusSquares
                val hookInfo = findPublicPluralOrHookSetup(afterBoard, turnRecord.formedWords, lexicon, lang, mysteryBonuses)
                val rareLetter = findRarePlayedSymbol(afterBoard, placedCoords)
                val blockedTw = didBlockOrClaimTripleWord(prevBoard, afterBoard, placedCoords, mysteryBonuses)
                val openedTw = didOpenUnusedTripleWord(prevBoard, afterBoard, placedCoords, mysteryBonuses)
                val isBingo = action.placements.size == ruleset.rackSize
                val isHugeScore = !isBingo && turnRecord.scoreDelta >= 35
                val usedDoubleWord = turnRecord.turnNumber > 1 &&
                    placedCoords.any { prevBoard.bonusAt(it) == BonusSquareType.DOUBLE_WORD }
                val multiWord = turnRecord.formedWords.size >= 2

                val humanBefore = scoresBefore[humanSeatIndex] ?: 0
                val aiBefore = scoresBefore[aiSeat.seatIndex] ?: 0
                val humanAfter = scoresAfter[humanSeatIndex] ?: 0
                val aiAfter = scoresAfter[aiSeat.seatIndex] ?: 0
                val tookLead = humanBefore <= aiBefore && humanAfter > aiAfter && turnRecord.turnNumber >= 2
                val closeGame = turnRecord.turnNumber >= 4 && abs(humanAfter - aiAfter) <= 10
                val isOpening = turnRecord.turnNumber == 1

                vars = CommentaryVars(
                    primaryWord = primaryWord,
                    scoreDelta = turnRecord.scoreDelta,
                    hookWord = hookInfo?.first,
                    hookBonusLabel = hookInfo?.second,
                    rareLetter = rareLetter,
                    wordCount = turnRecord.formedWords.size,
                    swapCount = 0,
                    mirrorWord = palindromeWord?.word ?: bidirectionalWord?.word,
                    reverseWord = bidirectionalWord?.reverseWord,
                    bidirectionalWord = bidirectionalWord?.word
                )

                val tier1 = buildList {
                    if (isBingo) add(CommentaryCategory.FULL_RACK_BINGO)
                    if (palindromeWord != null) add(CommentaryCategory.PALINDROME_TRIPLE)
                    if (bidirectionalWord != null) add(CommentaryCategory.BIDIRECTIONAL_DOUBLE)
                    if (blockedTw) add(CommentaryCategory.BLOCKED_TRIPLE_WORD)
                    if (openedTw) add(CommentaryCategory.OPENED_TRIPLE_WORD)
                    if (hookInfo != null) add(CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK)
                }
                val tier2 = buildList {
                    if (isHugeScore) add(CommentaryCategory.HUGE_SCORE)
                    if (rareLetter != null) add(CommentaryCategory.RARE_HIGH_VALUE_TILE)
                    if (tookLead) add(CommentaryCategory.TOOK_THE_LEAD)
                    if (multiWord) add(CommentaryCategory.MULTI_WORD_COMBO)
                    if (usedDoubleWord) add(CommentaryCategory.DOUBLE_WORD_PLAY)
                    if (isOpening) add(CommentaryCategory.OPENING_MOVE)
                }
                val tier3 = buildList {
                    if (closeGame) add(CommentaryCategory.CLOSE_GAME)
                    add(CommentaryCategory.GENERAL_PLAY)
                }
                tieredCategories = listOf(tier1, tier2, tier3).filter { it.isNotEmpty() }
            }

            is TurnAction.Resign -> return null
        }

        // Gather templates from highest applicable tier first, preferring ones not used recently.
        val activeMap = AiCommentaryLocalizations.templatesFor(lang) ?: templatesByCategory
        val chosen = pickNonRepeatingTemplate(tieredCategories, activeMap, recentSet, rng) ?: return null
        return AiCommentaryMessage(
            templateId = chosen.id,
            category = chosen.category,
            speakerSeatIndex = aiSeat.seatIndex,
            speakerName = aiSeat.displayName,
            aiTier = tier,
            text = chosen.render(vars.forCategory(chosen.category))
        )
    }

    private fun pickNonRepeatingTemplate(
        tieredCategories: List<List<CommentaryCategory>>,
        categoryMap: Map<CommentaryCategory, List<CommentaryTemplate>>,
        recentSet: Set<String>,
        rng: Random
    ): CommentaryTemplate? {
        for (tierCats in tieredCategories) {
            val pool = tierCats.flatMap { categoryMap[it].orEmpty() }
            val fresh = pool.filterNot { it.id in recentSet }
            if (fresh.isNotEmpty()) {
                return fresh[rng.nextInt(fresh.size)]
            }
        }
        // If every applicable template was somehow in recentSet, fall back to the highest tier pool.
        val fallbackPool = tieredCategories.firstOrNull().orEmpty().flatMap { categoryMap[it].orEmpty() }
        if (fallbackPool.isEmpty()) return null
        return fallbackPool[rng.nextInt(fallbackPool.size)]
    }

    /**
     * True when the human either claimed a Triple Word square directly OR placed a tile that
     * blocked an open line right next to a Triple Word square that already had an approach tile.
     * When [mysteryBonusSquares] is true, unrevealed empty TW squares are never inspected.
     */
    private fun didBlockOrClaimTripleWord(
        prevBoard: Board,
        afterBoard: Board,
        placedCoords: Set<Coord>,
        mysteryBonusSquares: Boolean
    ): Boolean {
        if (placedCoords.any { prevBoard.bonusAt(it) == BonusSquareType.TRIPLE_WORD }) {
            return true
        }
        if (mysteryBonusSquares) return false
        // Check if an unused TW square already had an open orthogonal neighbor before the turn,
        // and the human placed another adjacent tile closing off / blocking the easy play onto the TW.
        for ((twCoord, bonus) in prevBoard.bonusSquares) {
            if (bonus != BonusSquareType.TRIPLE_WORD) continue
            if (prevBoard.tileAt(twCoord) != null) continue
            val neighbors = orthogonalNeighbors(afterBoard, twCoord)
            val occupiedBefore = neighbors.count { prevBoard.tileAt(it) != null }
            val occupiedAfter = neighbors.count { afterBoard.tileAt(it) != null }
            if (occupiedBefore >= 1 && occupiedAfter > occupiedBefore) {
                return true
            }
        }
        return false
    }

    /**
     * True when the human placed a tile orthogonally adjacent to a fresh unused Triple Word square
     * (opening up a juicy Triple Word lane for the next turn).
     * Never fires on unrevealed empty Mystery Bonus Squares.
     */
    private fun didOpenUnusedTripleWord(
        prevBoard: Board,
        afterBoard: Board,
        placedCoords: Set<Coord>,
        mysteryBonusSquares: Boolean
    ): Boolean {
        if (mysteryBonusSquares) return false
        for ((twCoord, bonus) in prevBoard.bonusSquares) {
            if (bonus != BonusSquareType.TRIPLE_WORD) continue
            if (afterBoard.tileAt(twCoord) != null) continue
            val neighbors = orthogonalNeighbors(afterBoard, twCoord)
            val hadNeighborBefore = neighbors.any { prevBoard.tileAt(it) != null }
            val newlyTouched = neighbors.any { it in placedCoords }
            if (!hadNeighborBefore && newlyTouched) {
                return true
            }
        }
        return false
    }

    /**
     * Checks public board geometry + dictionary ONLY to see if a played word left an open
     * adjacent square that accepts an easy plural ('S') or bonus-square 1-letter hook.
     * Returns (baseWord, bonusLabelOrNull) if found.
     * Never reveals empty Mystery Bonus Squares.
     */
    private fun findPublicPluralOrHookSetup(
        afterBoard: Board,
        formedWords: List<FormedWord>,
        lexicon: CompositeLexicon,
        lang: String,
        mysteryBonusSquares: Boolean
    ): Pair<String, String?>? {
        var bestFallback: Pair<String, String?>? = null
        for (fw in formedWords) {
            if (fw.isClosedLoop || fw.coords.isEmpty()) continue
            val first = fw.coords.first()
            val last = fw.coords.last()
            // Coords are in reading order; a reversed word reads against the axis, so "after" is the -1 step.
            val readDir = if (fw.isReversed) -1 else 1

            // Check back-hook square right after the word (blocked squares can't take a tile)
            val afterSquare = afterBoard.topology.step(last, fw.axis, readDir, afterBoard.width, afterBoard.height)
            if (afterSquare != null && afterBoard.tileAt(afterSquare) == null && !afterBoard.isBlocked(afterSquare)) {
                // Make sure the square beyond afterSquare is empty (otherwise extending forms a longer unknown word)
                val beyond = afterBoard.topology.step(afterSquare, fw.axis, readDir, afterBoard.width, afterBoard.height)
                if (beyond == null || afterBoard.tileAt(beyond) == null) {
                    val bonus = if (mysteryBonusSquares) BonusSquareType.NONE else afterBoard.bonusAt(afterSquare)
                    val bonusLabel = AiCommentaryLocalizations.bonusFriendlyName(bonus, lang)
                    // Plural 'S' hook is the classic easy setup
                    if (lexicon.isValidWord(fw.word + "S")) {
                        if (bonus != BonusSquareType.NONE) {
                            return fw.word to bonusLabel
                        }
                        if (bestFallback == null) {
                            bestFallback = fw.word to null
                        }
                    } else if (bonus != BonusSquareType.NONE) {
                        // Any common 1-letter hook onto a bonus square (D, E, R, Y)
                        val commonHooks = listOf("D", "E", "R", "Y")
                        if (commonHooks.any { lexicon.isValidWord(fw.word + it) }) {
                            return fw.word to bonusLabel
                        }
                    }
                }
            }

            // Check front-hook square right before the word (e.g., S + TOP -> STOP) onto a bonus square
            val beforeSquare = afterBoard.topology.step(first, fw.axis, -readDir, afterBoard.width, afterBoard.height)
            if (beforeSquare != null && afterBoard.tileAt(beforeSquare) == null && !afterBoard.isBlocked(beforeSquare)) {
                val prior = afterBoard.topology.step(beforeSquare, fw.axis, -readDir, afterBoard.width, afterBoard.height)
                if (prior == null || afterBoard.tileAt(prior) == null) {
                    val bonus = if (mysteryBonusSquares) BonusSquareType.NONE else afterBoard.bonusAt(beforeSquare)
                    if (bonus != BonusSquareType.NONE && lexicon.isValidWord("S" + fw.word)) {
                        return fw.word to AiCommentaryLocalizations.bonusFriendlyName(bonus, lang)
                    }
                }
            }
        }
        return bestFallback
    }

    private fun findRarePlayedSymbol(afterBoard: Board, placedCoords: Set<Coord>): String? {
        return placedCoords
            .mapNotNull { afterBoard.tileAt(it)?.tile }
            .filter { !it.isBlank && (it.points >= 8 || it.symbol in setOf("Q", "Z", "X", "J")) }
            .maxByOrNull { it.points }
            ?.symbol
    }

    private fun orthogonalNeighbors(board: Board, coord: Coord): List<Coord> = buildList {
        board.topology.step(coord, Axis.HORIZONTAL, -1, board.width, board.height)?.let { add(it) }
        board.topology.step(coord, Axis.HORIZONTAL, 1, board.width, board.height)?.let { add(it) }
        board.topology.step(coord, Axis.VERTICAL, -1, board.width, board.height)?.let { add(it) }
        board.topology.step(coord, Axis.VERTICAL, 1, board.width, board.height)?.let { add(it) }
    }

    /** English templates grouped by category (the default template path). */
    internal fun englishTemplatesByCategory(): Map<CommentaryCategory, List<CommentaryTemplate>> = templatesByCategory

    /** Total number of distinct English message templates across all categories. */
    fun totalTemplateCount(): Int = allTemplates.size

    /** Set of all language codes with dedicated AI commentary templates. */
    fun supportedLanguageCodes(): Set<String> = AiCommentaryLocalizations.SUPPORTED_CODES

    /** Number of templates available for the given [languageCode]. */
    fun templateCountForLanguage(languageCode: String): Int {
        val lang = AiCommentaryLocalizations.normalizeLanguage(languageCode)
        val map = AiCommentaryLocalizations.templatesFor(lang) ?: templatesByCategory
        return map.values.sumOf { it.size }
    }

    private val allTemplates: List<CommentaryTemplate> = listOf(
        // ---- FULL_RACK_BINGO (9) ----
        CommentaryTemplate("bingo_1", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "Whoa, a full-rack play with \"${v.primaryWord}\" for ${v.scoreDelta} points! Hat tip to you!"
        },
        CommentaryTemplate("bingo_2", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "Clearing the whole rack with \"${v.primaryWord}\"? That's a showstopper!"
        },
        CommentaryTemplate("bingo_3", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "${v.scoreDelta} points in one shot — \"${v.primaryWord}\" really shook up the board!"
        },
        CommentaryTemplate("bingo_4", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "Every single letter down at once! \"${v.primaryWord}\" is tough to follow."
        },
        CommentaryTemplate("bingo_5", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "A full-rack bonus with \"${v.primaryWord}\"! Remind me never to underestimate you."
        },
        CommentaryTemplate("bingo_6", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "Well played! Dropping \"${v.primaryWord}\" for ${v.scoreDelta} points is pure magic."
        },
        CommentaryTemplate("bingo_7", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "Boom! All letters played for \"${v.primaryWord}\" — I've got some catching up to do!"
        },
        CommentaryTemplate("bingo_8", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "You emptied the whole tray with \"${v.primaryWord}\"! Brilliant find."
        },
        CommentaryTemplate("bingo_9", CommentaryCategory.FULL_RACK_BINGO) { v ->
            "A full-rack masterclass with \"${v.primaryWord}\" (${v.scoreDelta} pts)! Take a bow."
        },

        // ---- PALINDROME_TRIPLE (6) ----
        CommentaryTemplate("pal_1", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "A triple-score palindrome with \"$w\"! Same forward and backward — pure artistry!"
        },
        CommentaryTemplate("pal_2", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "\"$w\" ×3! Landing a palindrome for triple points is next-level wordcraft."
        },
        CommentaryTemplate("pal_3", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Whoa, symmetrical perfection! \"$w\" scores triple (+${v.scoreDelta} pts)!"
        },
        CommentaryTemplate("pal_4", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Front to back, back to front — \"$w\" just cashed in that ×3 palindrome bonus!"
        },
        CommentaryTemplate("pal_5", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "A mirror-perfect palindrome! \"$w\" for ${v.scoreDelta} points is hard to beat."
        },
        CommentaryTemplate("pal_6", CommentaryCategory.PALINDROME_TRIPLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "You spotted \"$w\" as a palindrome! Triple points well earned."
        },

        // ---- BIDIRECTIONAL_DOUBLE (6) ----
        CommentaryTemplate("bidir_1", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Two words in one! \"$pair\" scores double (+${v.scoreDelta} pts)!"
        },
        CommentaryTemplate("bidir_2", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "\"$w\" and \"$it\"" } ?: "\"$w\""
            "Sneaky mirror play! Reading $pair both ways doubles the score!"
        },
        CommentaryTemplate("bidir_3", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w/$it" } ?: w
            "A bidirectional ×2 combo with \"$pair\"! Great eye for reversals."
        },
        CommentaryTemplate("bidir_4", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val rev = v.reverseWord
            if (rev != null) {
                "\"$w\" forward, \"$rev\" backward — double points in one clean move!"
            } else {
                "Valid both ways! \"$w\" just doubled up for ${v.scoreDelta} points!"
            }
        },
        CommentaryTemplate("bidir_5", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            "Cashing in the both-ways ×2 house rule with \"$w\" — sharp thinking!"
        },
        CommentaryTemplate("bidir_6", CommentaryCategory.BIDIRECTIONAL_DOUBLE) { v ->
            val w = v.mirrorWord ?: v.primaryWord
            val pair = v.reverseWord?.let { "$w / $it" } ?: w
            "Double value for \"$pair\"! Playing both directions pays off big."
        },

        // ---- BLOCKED_TRIPLE_WORD (9) ----
        CommentaryTemplate("block_tw_1", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "Hey! I was eyeing that Triple Word square!"
        },
        CommentaryTemplate("block_tw_2", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "Smart defense — shutting down that Triple Word before I could get to it."
        },
        CommentaryTemplate("block_tw_3", CommentaryCategory.BLOCKED_TRIPLE_WORD) { v ->
            "Sneaky move with \"${v.primaryWord}\" — right across my favorite Triple Word lane!"
        },
        CommentaryTemplate("block_tw_4", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "There goes that Triple Word opportunity! Good block."
        },
        CommentaryTemplate("block_tw_5", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "You read my mind and locked down that Triple Word spot."
        },
        CommentaryTemplate("block_tw_6", CommentaryCategory.BLOCKED_TRIPLE_WORD) { v ->
            "Nice play! \"${v.primaryWord}\" takes that Triple Word right off the table."
        },
        CommentaryTemplate("block_tw_7", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "No free Triple Words for me today, huh? Fair enough!"
        },
        CommentaryTemplate("block_tw_8", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "Well timed — grabbing that Triple Word lane keeps me on my toes."
        },
        CommentaryTemplate("block_tw_9", CommentaryCategory.BLOCKED_TRIPLE_WORD) { _ ->
            "Ouch, you beat me to the Triple Word! Time for Plan B."
        },

        // ---- OPENED_TRIPLE_WORD (9) ----
        CommentaryTemplate("open_tw_1", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "Ooh, leaving a Triple Word square wide open? Living dangerously!"
        },
        CommentaryTemplate("open_tw_2", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "Playing right next to an open Triple Word — bold strategy!"
        },
        CommentaryTemplate("open_tw_3", CommentaryCategory.OPENED_TRIPLE_WORD) { v ->
            "\"${v.primaryWord}\" opens the door right next to a Triple Word! Let's see what happens."
        },
        CommentaryTemplate("open_tw_4", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "Leaving that Triple Word lane open is very generous of you!"
        },
        CommentaryTemplate("open_tw_5", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "My eyes went straight to that open Triple Word square!"
        },
        CommentaryTemplate("open_tw_6", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "Daring move — stepping right up to the edge of a Triple Word!"
        },
        CommentaryTemplate("open_tw_7", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "That Triple Word square is glowing like a neon sign now!"
        },
        CommentaryTemplate("open_tw_8", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "Opening up a Triple Word lane makes this game really exciting!"
        },
        CommentaryTemplate("open_tw_9", CommentaryCategory.OPENED_TRIPLE_WORD) { _ ->
            "Brave play right beside the Triple Word — let's see if it pays off!"
        },

        // ---- SETUP_EASY_PLURAL_OR_HOOK (10) ----
        CommentaryTemplate("hook_1", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val bonusPart = v.hookBonusLabel?.let { " right onto a $it square" } ?: ""
            "Leaving an open plural spot on \"$w\"$bonusPart — bold move!"
        },
        CommentaryTemplate("hook_2", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "Ooh, \"$w\" looks awfully inviting for a quick extension!"
        },
        CommentaryTemplate("hook_3", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val bonusPart = v.hookBonusLabel?.let { " next to a $it" } ?: ""
            "Leaving room to build right off \"$w\"$bonusPart — I love an open board!"
        },
        CommentaryTemplate("hook_4", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "Careful — \"$w\" leaves a very tempting hook open on the board!"
        },
        CommentaryTemplate("hook_5", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "Setting up an easy plural on \"$w\"? You're keeping this game lively!"
        },
        CommentaryTemplate("hook_6", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            val bonusPart = v.hookBonusLabel?.let { " — and right onto a $it square too!" } ?: "!"
            "That open spot beside \"$w\" is practically waving at me$bonusPart"
        },
        CommentaryTemplate("hook_7", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "Nice word \"$w\", though that open tail end might spark some easy points!"
        },
        CommentaryTemplate("hook_8", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "Leaving a clean hook off \"$w\" — very sporting of you!"
        },
        CommentaryTemplate("hook_9", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "\"$w\" leaves a classic plural setup right in the open!"
        },
        CommentaryTemplate("hook_10", CommentaryCategory.SETUP_EASY_PLURAL_OR_HOOK) { v ->
            val w = v.hookWord ?: v.primaryWord
            "Wait a second — anyone could piggyback right onto \"$w\" for easy points!"
        },

        // ---- HUGE_SCORE (9) ----
        CommentaryTemplate("huge_1", CommentaryCategory.HUGE_SCORE) { v ->
            "${v.scoreDelta} points for \"${v.primaryWord}\"! Now that's a heavy hitter."
        },
        CommentaryTemplate("huge_2", CommentaryCategory.HUGE_SCORE) { v ->
            "Whoa — ${v.scoreDelta} points in a single turn! Nice spot with \"${v.primaryWord}\"."
        },
        CommentaryTemplate("huge_3", CommentaryCategory.HUGE_SCORE) { v ->
            "You really racked up the points with \"${v.primaryWord}\" (+${v.scoreDelta})!"
        },
        CommentaryTemplate("huge_4", CommentaryCategory.HUGE_SCORE) { v ->
            "Impressive! \"${v.primaryWord}\" for ${v.scoreDelta} points puts real pressure on me."
        },
        CommentaryTemplate("huge_5", CommentaryCategory.HUGE_SCORE) { v ->
            "Did you see that score jump? +${v.scoreDelta} from \"${v.primaryWord}\"!"
        },
        CommentaryTemplate("huge_6", CommentaryCategory.HUGE_SCORE) { v ->
            "Ouch, ${v.scoreDelta} points! You didn't hold back on \"${v.primaryWord}\"."
        },
        CommentaryTemplate("huge_7", CommentaryCategory.HUGE_SCORE) { v ->
            "What a play! \"${v.primaryWord}\" just lit up the scoreboard."
        },
        CommentaryTemplate("huge_8", CommentaryCategory.HUGE_SCORE) { v ->
            "A ${v.scoreDelta}-point strike! Clearly you know your way around this board."
        },
        CommentaryTemplate("huge_9", CommentaryCategory.HUGE_SCORE) { v ->
            "Bravo! \"${v.primaryWord}\" for ${v.scoreDelta} points is hard to beat."
        },

        // ---- RARE_HIGH_VALUE_TILE (8) ----
        CommentaryTemplate("rare_1", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "Dropping that \"${v.rareLetter}\" in \"${v.primaryWord}\" — smooth move!"
        },
        CommentaryTemplate("rare_2", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "Putting the big \"${v.rareLetter}\" to work right away! Well spotted."
        },
        CommentaryTemplate("rare_3", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "That \"${v.rareLetter}\" tile sure packs a punch in \"${v.primaryWord}\"!"
        },
        CommentaryTemplate("rare_4", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "Always feels great to land a \"${v.rareLetter}\" on the board, doesn't it?"
        },
        CommentaryTemplate("rare_5", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "Clever use of \"${v.rareLetter}\" in \"${v.primaryWord}\" — no holding back!"
        },
        CommentaryTemplate("rare_6", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "A high-value \"${v.rareLetter}\" play! That's how you pile up points."
        },
        CommentaryTemplate("rare_7", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "Nice spot for that \"${v.rareLetter}\" — \"${v.primaryWord}\" fits like a glove."
        },
        CommentaryTemplate("rare_8", CommentaryCategory.RARE_HIGH_VALUE_TILE) { v ->
            "Unloading \"${v.rareLetter}\" for ${v.scoreDelta} points — crisp play!"
        },

        // ---- TOOK_THE_LEAD (8) ----
        CommentaryTemplate("lead_1", CommentaryCategory.TOOK_THE_LEAD) { v ->
            "And just like that, \"${v.primaryWord}\" puts you in the lead!"
        },
        CommentaryTemplate("lead_2", CommentaryCategory.TOOK_THE_LEAD) { _ ->
            "Hey, you just pulled ahead! Time for me to focus."
        },
        CommentaryTemplate("lead_3", CommentaryCategory.TOOK_THE_LEAD) { v ->
            "\"${v.primaryWord}\" flips the scoreboard! Challenge accepted."
        },
        CommentaryTemplate("lead_4", CommentaryCategory.TOOK_THE_LEAD) { _ ->
            "Taking over first place — nicely done! Let's see if I can answer back."
        },
        CommentaryTemplate("lead_5", CommentaryCategory.TOOK_THE_LEAD) { _ ->
            "Oh, there goes my lead! Good push."
        },
        CommentaryTemplate("lead_6", CommentaryCategory.TOOK_THE_LEAD) { _ ->
            "Back in front! This is turning into a great match."
        },
        CommentaryTemplate("lead_7", CommentaryCategory.TOOK_THE_LEAD) { v ->
            "\"${v.primaryWord}\" nudges you into the lead — game on!"
        },
        CommentaryTemplate("lead_8", CommentaryCategory.TOOK_THE_LEAD) { _ ->
            "You've taken the top spot! I'll have to sharpen my pencil."
        },

        // ---- MULTI_WORD_COMBO (8) ----
        CommentaryTemplate("multi_1", CommentaryCategory.MULTI_WORD_COMBO) { v ->
            "Scoring ${v.wordCount} words in one turn — tidy craftsmanship!"
        },
        CommentaryTemplate("multi_2", CommentaryCategory.MULTI_WORD_COMBO) { v ->
            "A ${v.wordCount}-word combo anchored by \"${v.primaryWord}\"! Very slick."
        },
        CommentaryTemplate("multi_3", CommentaryCategory.MULTI_WORD_COMBO) { v ->
            "Stacking ${v.wordCount} words together like a crossword pro!"
        },
        CommentaryTemplate("multi_4", CommentaryCategory.MULTI_WORD_COMBO) { v ->
            "Nice parallel play — ${v.wordCount} words for ${v.scoreDelta} points!"
        },
        CommentaryTemplate("multi_5", CommentaryCategory.MULTI_WORD_COMBO) { _ ->
            "Love a good multi-word overlap — squeezing extra points out of every tile!"
        },
        CommentaryTemplate("multi_6", CommentaryCategory.MULTI_WORD_COMBO) { v ->
            "Clever interlocking with \"${v.primaryWord}\" to score ${v.wordCount} words at once!"
        },
        CommentaryTemplate("multi_7", CommentaryCategory.MULTI_WORD_COMBO) { _ ->
            "Double duty on those letters! Great eye for cross-words."
        },
        CommentaryTemplate("multi_8", CommentaryCategory.MULTI_WORD_COMBO) { v ->
            "Weaving ${v.wordCount} words together in a single move — sharp!"
        },

        // ---- DOUBLE_WORD_PLAY (8) ----
        CommentaryTemplate("dw_1", CommentaryCategory.DOUBLE_WORD_PLAY) { v ->
            "Doubling up \"${v.primaryWord}\" for ${v.scoreDelta} points — smart placement!"
        },
        CommentaryTemplate("dw_2", CommentaryCategory.DOUBLE_WORD_PLAY) { _ ->
            "Grabbing that Double Word square before I could — nicely done."
        },
        CommentaryTemplate("dw_3", CommentaryCategory.DOUBLE_WORD_PLAY) { v ->
            "Good eye landing \"${v.primaryWord}\" right on the Double Word!"
        },
        CommentaryTemplate("dw_4", CommentaryCategory.DOUBLE_WORD_PLAY) { _ ->
            "Always pays to claim those Double Word squares early!"
        },
        CommentaryTemplate("dw_5", CommentaryCategory.DOUBLE_WORD_PLAY) { v ->
            "That Double Word boost made \"${v.primaryWord}\" really count!"
        },
        CommentaryTemplate("dw_6", CommentaryCategory.DOUBLE_WORD_PLAY) { _ ->
            "Snagging another Double Word! You've got good board vision."
        },
        CommentaryTemplate("dw_7", CommentaryCategory.DOUBLE_WORD_PLAY) { v ->
            "\"${v.primaryWord}\" on a Double Word — efficient and effective."
        },
        CommentaryTemplate("dw_8", CommentaryCategory.DOUBLE_WORD_PLAY) { _ ->
            "Two times the points on that square — hard to argue with that!"
        },

        // ---- OPENING_MOVE (8) ----
        CommentaryTemplate("open_1", CommentaryCategory.OPENING_MOVE) { v ->
            "\"${v.primaryWord}\" to kick things off! Have a great game!"
        },
        CommentaryTemplate("open_2", CommentaryCategory.OPENING_MOVE) { v ->
            "And we're off! Solid opening with \"${v.primaryWord}\"."
        },
        CommentaryTemplate("open_3", CommentaryCategory.OPENING_MOVE) { v ->
            "Starting strong with \"${v.primaryWord}\" (+${v.scoreDelta}) — let's play!"
        },
        CommentaryTemplate("open_4", CommentaryCategory.OPENING_MOVE) { v ->
            "\"${v.primaryWord}\" sets the stage nicely. My turn to build off it!"
        },
        CommentaryTemplate("open_5", CommentaryCategory.OPENING_MOVE) { v ->
            "Good luck! \"${v.primaryWord}\" is a great way to open the board."
        },
        CommentaryTemplate("open_6", CommentaryCategory.OPENING_MOVE) { v ->
            "First word on the board: \"${v.primaryWord}\"! Here we go."
        },
        CommentaryTemplate("open_7", CommentaryCategory.OPENING_MOVE) { v ->
            "Right on the center star with \"${v.primaryWord}\" — nice start!"
        },
        CommentaryTemplate("open_8", CommentaryCategory.OPENING_MOVE) { v ->
            "Love that opener! Let's see where \"${v.primaryWord}\" takes us."
        },

        // ---- CLOSE_GAME (8) ----
        CommentaryTemplate("close_1", CommentaryCategory.CLOSE_GAME) { _ ->
            "Neck and neck! Every single point counts right now."
        },
        CommentaryTemplate("close_2", CommentaryCategory.CLOSE_GAME) { _ ->
            "What a close match — this could go either way!"
        },
        CommentaryTemplate("close_3", CommentaryCategory.CLOSE_GAME) { v ->
            "\"${v.primaryWord}\" keeps this game razor close!"
        },
        CommentaryTemplate("close_4", CommentaryCategory.CLOSE_GAME) { _ ->
            "Not much daylight between our scores — great back-and-forth!"
        },
        CommentaryTemplate("close_5", CommentaryCategory.CLOSE_GAME) { _ ->
            "Keeping me right on the edge of my seat with a score this tight!"
        },
        CommentaryTemplate("close_6", CommentaryCategory.CLOSE_GAME) { _ ->
            "A real nail-biter! I love a closely contested board."
        },
        CommentaryTemplate("close_7", CommentaryCategory.CLOSE_GAME) { _ ->
            "We're practically trading punches point for point!"
        },
        CommentaryTemplate("close_8", CommentaryCategory.CLOSE_GAME) { _ ->
            "Still anyone's game — this is fun!"
        },

        // ---- HUMAN_SWAPPED (8) ----
        CommentaryTemplate("swap_1", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Trading in for fresh letters? Sometimes a reset is the smartest move."
        },
        CommentaryTemplate("swap_2", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Fishing for better luck in the tile bag — I've been there!"
        },
        CommentaryTemplate("swap_3", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Swapping tiles to set up a bigger turn next time? Wise choice."
        },
        CommentaryTemplate("swap_4", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Giving the bag a good shake — hope the next draw is friendlier!"
        },
        CommentaryTemplate("swap_5", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Ah, trading letters! I'll take the free turn while I can."
        },
        CommentaryTemplate("swap_6", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Nothing wrong with refreshing the tray — I'll be ready for your comeback."
        },
        CommentaryTemplate("swap_7", CommentaryCategory.HUMAN_SWAPPED) { v ->
            val countWord = if (v.swapCount == 1) "a tile" else "${v.swapCount} tiles"
            "Swapping $countWord — planning something big for next turn, I bet!"
        },
        CommentaryTemplate("swap_8", CommentaryCategory.HUMAN_SWAPPED) { _ ->
            "Fresh letters on the way! Let's see what I can do in the meantime."
        },

        // ---- HUMAN_PASSED (8) ----
        CommentaryTemplate("pass_1", CommentaryCategory.HUMAN_PASSED) { _ ->
            "Passing this turn? No worries — let me try to open a spot up."
        },
        CommentaryTemplate("pass_2", CommentaryCategory.HUMAN_PASSED) { _ ->
            "Tough board right now! Let's see if I can get things moving."
        },
        CommentaryTemplate("pass_3", CommentaryCategory.HUMAN_PASSED) { _ ->
            "I'll take it from here and see if I can open a new lane."
        },
        CommentaryTemplate("pass_4", CommentaryCategory.HUMAN_PASSED) { _ ->
            "Taking a breather on this turn — fair enough!"
        },
        CommentaryTemplate("pass_5", CommentaryCategory.HUMAN_PASSED) { _ ->
            "Passing back to me — let's see what I can cook up."
        },
        CommentaryTemplate("pass_6", CommentaryCategory.HUMAN_PASSED) { _ ->
            "Tight spots on the board! Maybe my next word will give you a fresh hook."
        },
        CommentaryTemplate("pass_7", CommentaryCategory.HUMAN_PASSED) { _ ->
            "All right, back to me — I'll try to shake the board loose."
        },
        CommentaryTemplate("pass_8", CommentaryCategory.HUMAN_PASSED) { _ ->
            "Sometimes patience pays off. Let's see what I can play!"
        },

        // ---- GENERAL_PLAY (12) ----
        CommentaryTemplate("gen_1", CommentaryCategory.GENERAL_PLAY) { v ->
            "Nice word — \"${v.primaryWord}\" for ${v.scoreDelta} points!"
        },
        CommentaryTemplate("gen_2", CommentaryCategory.GENERAL_PLAY) { v ->
            "Good find with \"${v.primaryWord}\"! Let me look for a reply."
        },
        CommentaryTemplate("gen_3", CommentaryCategory.GENERAL_PLAY) { v ->
            "\"${v.primaryWord}\" fits right in there nicely."
        },
        CommentaryTemplate("gen_4", CommentaryCategory.GENERAL_PLAY) { v ->
            "Solid play — +${v.scoreDelta} points keeps the scoreboard ticking."
        },
        CommentaryTemplate("gen_5", CommentaryCategory.GENERAL_PLAY) { v ->
            "Hmm, \"${v.primaryWord}\" gives me something to think about!"
        },
        CommentaryTemplate("gen_6", CommentaryCategory.GENERAL_PLAY) { v ->
            "Clean placement with \"${v.primaryWord}\"!"
        },
        CommentaryTemplate("gen_7", CommentaryCategory.GENERAL_PLAY) { v ->
            "I like \"${v.primaryWord}\" — classic word choice."
        },
        CommentaryTemplate("gen_8", CommentaryCategory.GENERAL_PLAY) { v ->
            "Steady points with \"${v.primaryWord}\" (+${v.scoreDelta}). My turn!"
        },
        CommentaryTemplate("gen_9", CommentaryCategory.GENERAL_PLAY) { v ->
            "Good eye spotting \"${v.primaryWord}\" on that part of the board."
        },
        CommentaryTemplate("gen_10", CommentaryCategory.GENERAL_PLAY) { v ->
            "Well placed! Let's see how I can build off \"${v.primaryWord}\"."
        },
        CommentaryTemplate("gen_11", CommentaryCategory.GENERAL_PLAY) { v ->
            "\"${v.primaryWord}\" — short, sweet, and effective."
        },
        CommentaryTemplate("gen_12", CommentaryCategory.GENERAL_PLAY) { v ->
            "Keeping the board interesting with \"${v.primaryWord}\"!"
        }
    )

    private val templatesByCategory: Map<CommentaryCategory, List<CommentaryTemplate>> =
        allTemplates.groupBy { it.category }
}
