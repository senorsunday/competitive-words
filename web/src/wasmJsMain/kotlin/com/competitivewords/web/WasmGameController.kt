package com.competitivewords.web

import com.competitivewords.core.ai.AiCommentaryEngine
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RackSortMode
import com.competitivewords.core.engine.RackSorter
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.engine.TileBagTracker
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconTextParser
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Stateful WebAssembly controller bridging the shared `:core` game engine + 12-level AI
 * to the browser UI. All match validation, scoring, bag draws, Shifty Board shifts,
 * tile inspection, and AI move search run natively inside WebAssembly.
 */
internal object WasmGameController {

    private val loadedLexicons = LinkedHashMap<String, SingleLexicon>()
    private var activeLexicon: CompositeLexicon? = null
    private var activeState: MatchState? = null
    private var tileBag: MutableList<Tile> = mutableListOf()
    private var rng: Random = Random(1337L)
    private var recentCommentaryIds: ArrayDeque<String> = ArrayDeque()
    private var lastCommentary: String? = null
    private var lastCommentarySpeaker: String? = null
    private var matchCounter: Int = 0

    fun init(seed: Double): String {
        val longSeed = if (seed.isFinite() && seed != 0.0) seed.toLong() else CorePlatform.currentTimeMillis()
        rng = Random(longSeed)
        return WasmJson.obj {
            bool("ok", true)
            arr("presets") {
                for (preset in RulesetPresets.allPresets()) {
                    val r = preset.ruleset
                    obj {
                        str("id", preset.id.name)
                        str("name", r.name)
                        int("width", r.boardWidth)
                        int("height", r.boardHeight)
                        bool("wrapH", r.topology.wrapHorizontal)
                        bool("wrapV", r.topology.wrapVertical)
                        bool("shifty", r.isShiftyMode)
                        bool("fourWay", r.hasOppositeDirections)
                        bool("bidirectional", r.isBidirectionalDoubleEffective())
                        bool("disconnected", false)
                        int("rackSize", r.rackSize)
                        int("fullRackBonus", r.fullRackBonus)
                        str("language", r.languageCodes.firstOrNull() ?: "en")
                    }
                }
            }
            arr("languages") {
                for (profile in LanguageRegistry.ALL_LANGUAGES.values) {
                    obj {
                        str("code", profile.code)
                        str("displayName", profile.displayName)
                        int("tileCount", profile.distribution.totalTiles)
                        bool("hasDigraphs", profile.digraphs.isNotEmpty())
                    }
                }
            }
            arr("aiLevels") {
                for (p in AiDifficulty.profiles) {
                    obj {
                        int("level", p.level)
                        str("name", p.name)
                        str("label", p.label)
                        str("summary", p.summary)
                    }
                }
            }
        }
    }

    fun loadLexicon(languageCode: String, displayName: String, rawText: String): String {
        return try {
            val parsed = LexiconTextParser.parseLines(languageCode, rawText.lineSequence())
            val code = parsed.profile.code
            val ref = LexiconRef(
                id = "web-$code",
                languageCode = code,
                displayName = displayName.ifBlank { parsed.profile.displayName },
                sha256 = "web-${code}-${parsed.sortedWords.size}",
                isUserImported = false
            )
            val single = SingleLexicon(
                ref = ref,
                language = parsed.profile,
                words = parsed.wordRanks.keys,
                wordRanks = parsed.wordRanks
            )
            loadedLexicons[code] = single
            // If a match is already running in this language, hot-swap the active lexicon seamlessly.
            activeState?.let { st ->
                if (code in st.ruleset.languageCodes) {
                    activeLexicon = buildCompositeLexicon(st.ruleset)
                }
            }
            WasmJson.obj {
                bool("ok", true)
                str("languageCode", code)
                str("displayName", ref.displayName)
                int("wordCount", single.words.size)
                bool("hasRanks", single.hasFamiliarityRanks)
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Failed to load dictionary")
        }
    }

    fun newMatch(configJson: String): String {
        return try {
            val cfg = WasmJson.parseFlatObject(configJson)
            val presetKey = cfg["preset"] ?: RulesetPresets.PresetId.CLASSIC.name
            val langCode = LanguageRegistry.get(cfg["language"] ?: "en").code
            val mode = cfg["mode"] ?: "SOLO_AI"
            val aiLevel = (cfg["aiLevel"]?.toIntOrNull() ?: 5).coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
            val aiStyle = AiStyle.entries.firstOrNull { it.name == cfg["aiStyle"] } ?: AiStyle.BALANCED
            val playerCount = (cfg["playerCount"]?.toIntOrNull() ?: 2).coerceIn(2, 4)
            val playerName = cfg["playerName"]?.trim()?.take(24).orEmpty().ifEmpty { "You" }
            val seed = cfg["seed"]?.toLongOrNull() ?: CorePlatform.currentTimeMillis()
            rng = Random(seed)

            val installedRefs = loadedLexicons.values.map { it.ref }
            val presetDescriptor = RulesetPresets.allPresets(installedRefs)
                .firstOrNull { it.id.name == presetKey }
                ?: RulesetPresets.allPresets(installedRefs).first()

            val targetLangs = if (presetDescriptor.id == RulesetPresets.PresetId.BILINGUAL_EN_ES &&
                "en" in loadedLexicons && "es" in loadedLexicons && cfg["language"].isNullOrBlank()
            ) {
                listOf("en", "es")
            } else {
                listOf(langCode)
            }

            val selectedLexicons = targetLangs.mapNotNull { loadedLexicons[it] }
            if (selectedLexicons.isEmpty()) {
                return errorJson("Dictionary for '$langCode' is not loaded yet.")
            }

            val baseRuleset = presetDescriptor.ruleset
            val ruleset = baseRuleset.copy(
                languageCodes = targetLangs,
                lexiconRefs = selectedLexicons.map { it.ref },
                // Keep web matches relaxed without ticking timers unless explicitly added later.
                matchClock = MatchClockConfig(mode = MatchClockMode.NONE),
                challengePolicy = ChallengePolicy.NONE,
                bonusLayout = baseRuleset.bonusLayout.copy(seed = seed)
            )

            val composite = buildCompositeLexicon(ruleset)
            val distribution = LanguageRegistry.resolveTileDistribution(ruleset)
            val shuffledBag = distribution.expandToBagTiles().shuffled(rng).toMutableList()

            val seats = buildList {
                if (mode == "PASS_AND_PLAY") {
                    for (i in 0 until playerCount) {
                        add(
                            PlayerSeat(
                                seatIndex = i,
                                playerId = "human-$i",
                                displayName = if (i == 0) playerName else "Player ${i + 1}",
                                kind = PlayerKind.HUMAN
                            )
                        )
                    }
                } else {
                    add(
                        PlayerSeat(
                            seatIndex = 0,
                            playerId = "human-0",
                            displayName = playerName,
                            kind = PlayerKind.HUMAN
                        )
                    )
                    val aiProfile = AiDifficulty.profile(aiLevel)
                    for (i in 1 until playerCount) {
                        val suffix = if (playerCount > 2) " #$i" else ""
                        add(
                            PlayerSeat(
                                seatIndex = i,
                                playerId = "ai-$i",
                                displayName = "AI ${aiProfile.name}$suffix",
                                kind = PlayerKind.AI,
                                aiTier = aiLevel,
                                aiStyle = aiStyle
                            )
                        )
                    }
                }
            }

            val racks = LinkedHashMap<Int, List<Tile>>()
            val rackCounts = LinkedHashMap<Int, Int>()
            for (seat in seats) {
                val drawn = drawFromBag(shuffledBag, ruleset.rackSize)
                racks[seat.seatIndex] = drawn
                rackCounts[seat.seatIndex] = drawn.size
            }

            matchCounter++
            val matchId = "web-$matchCounter-$seed"
            val initialState = MatchEngine.createInitialState(
                matchId = matchId,
                ruleset = ruleset,
                seats = seats,
                initialRacks = racks,
                initialRackCounts = rackCounts,
                remainingBagCount = shuffledBag.size
            )

            activeLexicon = composite
            activeState = initialState
            tileBag = shuffledBag
            recentCommentaryIds.clear()
            lastCommentary = null
            lastCommentarySpeaker = null

            WasmJson.obj {
                bool("ok", true)
                raw("state", serializeState(initialState, composite))
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Could not start match")
        }
    }

    fun getState(): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        return WasmJson.obj {
            bool("ok", true)
            raw("state", serializeState(state, lex))
        }
    }

    fun previewMove(placementsJson: String): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        val placements = parsePlacements(placementsJson)
        if (placements.isEmpty()) {
            return WasmJson.obj {
                bool("ok", true)
                bool("valid", false)
                str("reason", "")
                int("totalScore", 0)
            }
        }
        val action = TurnAction.PlayWords(placements = placements)
        val seat = state.activeSeatIndex
        return when (val result = MatchEngine.previewPlay(state, seat, action, lex)) {
            is MatchEngine.MovePreviewResult.Valid -> {
                val rackById = state.racks[seat].orEmpty().associateBy { it.id }
                val draftMap = LinkedHashMap<Coord, Tile>()
                for (p in placements) {
                    val base = rackById[p.tileId] ?: continue
                    val resolved = if (base.isBlank && !p.assignedBlankSymbol.isNullOrBlank()) {
                        base.copy(symbol = p.assignedBlankSymbol)
                    } else {
                        base
                    }
                    draftMap[p.coord] = resolved
                }
                val breakdowns = runCatching {
                    TileInspector.buildDraftBreakdowns(state, draftMap, result)
                }.getOrDefault(emptyList())

                WasmJson.obj {
                    bool("ok", true)
                    bool("valid", true)
                    int("totalScore", result.totalScore)
                    int("fullRackBonus", result.fullRackBonusAwarded)
                    arr("words") {
                        for (fw in result.formedWords) {
                            obj {
                                str("word", fw.word)
                                int("score", fw.score)
                                str("axis", fw.axis.name)
                            }
                        }
                    }
                    arr("breakdowns") {
                        for (bd in breakdowns) {
                            obj {
                                str("word", bd.word)
                                int("score", bd.totalWordScore)
                                str("formula", bd.formulaText())
                            }
                        }
                    }
                }
            }
            is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> {
                val firstChoice = result.validRotations.firstOrNull()
                if (firstChoice != null) {
                    val disambiguated = TurnAction.PlayWords(
                        placements = placements,
                        chosenLoopStarts = mapOf(result.spanKey to firstChoice.rotationStart)
                    )
                    val resolved = MatchEngine.previewPlay(state, seat, disambiguated, lex)
                    if (resolved is MatchEngine.MovePreviewResult.Valid) {
                        return WasmJson.obj {
                            bool("ok", true)
                            bool("valid", true)
                            int("totalScore", resolved.totalScore)
                            int("fullRackBonus", resolved.fullRackBonusAwarded)
                            arr("words") {
                                for (fw in resolved.formedWords) {
                                    obj {
                                        str("word", fw.word)
                                        int("score", fw.score)
                                        str("axis", fw.axis.name)
                                    }
                                }
                            }
                        }
                    }
                }
                WasmJson.obj {
                    bool("ok", true)
                    bool("valid", false)
                    str("reason", "Ambiguous wrapped loop")
                    int("totalScore", 0)
                }
            }
            is MatchEngine.MovePreviewResult.Invalid -> {
                WasmJson.obj {
                    bool("ok", true)
                    bool("valid", false)
                    str("reason", result.reason)
                    str("code", result.code.name)
                    arr("invalidWords") {
                        for (w in result.invalidWords) str(w)
                    }
                    int("totalScore", 0)
                }
            }
        }
    }

    fun playMove(placementsJson: String): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        return try {
            val seat = state.activeSeatIndex
            val placements = parsePlacements(placementsJson)
            var action = TurnAction.PlayWords(placements = placements)
            var preview = MatchEngine.previewPlay(state, seat, action, lex)
            if (preview is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop) {
                val chosen = preview.validRotations.firstOrNull()
                if (chosen != null) {
                    action = action.copy(chosenLoopStarts = mapOf(preview.spanKey to chosen.rotationStart))
                    preview = MatchEngine.previewPlay(state, seat, action, lex)
                }
            }
            if (preview !is MatchEngine.MovePreviewResult.Valid) {
                val msg = (preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid move"
                return errorJson(msg)
            }

            val drawn = drawFromBag(tileBag, placements.size)
            val prevBoard = state.board
            val prevScores = state.scores
            val nextState = MatchEngine.applyPlayWords(
                state = state,
                seatIndex = seat,
                action = action,
                lexicon = lex,
                drawnReplacementTiles = drawn
            )
            activeState = nextState
            maybeGenerateAiReaction(prevBoard, nextState, prevScores, lex)

            WasmJson.obj {
                bool("ok", true)
                int("score", preview.totalScore)
                str("commentary", lastCommentary)
                str("commentarySpeaker", lastCommentarySpeaker)
                raw("state", serializeState(nextState, lex))
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Failed to play move")
        }
    }

    fun swapTiles(tileIdsCsv: String): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        return try {
            val seat = state.activeSeatIndex
            val ids = tileIdsCsv.split(',').mapNotNull { it.trim().toIntOrNull() }.distinct()
            if (ids.isEmpty()) return errorJson("Select at least one tile to swap.")
            val rack = state.racks[seat].orEmpty()
            val toReturn = rack.filter { it.id in ids }
            if (toReturn.size != ids.size) return errorJson("Selected tiles are not on your rack.")
            if (tileBag.size < state.ruleset.minBagSizeForSwap || tileBag.size < ids.size) {
                return errorJson("Not enough tiles in the bag to swap.")
            }

            val drawn = drawFromBag(tileBag, ids.size)
            tileBag.addAll(toReturn)
            tileBag.shuffle(rng)

            val prevBoard = state.board
            val prevScores = state.scores
            val nextState = MatchEngine.applyTileSwap(
                state = state,
                seatIndex = seat,
                swappedTileIds = ids,
                replacementTiles = drawn
            )
            activeState = nextState
            maybeGenerateAiReaction(prevBoard, nextState, prevScores, lex)

            WasmJson.obj {
                bool("ok", true)
                str("commentary", lastCommentary)
                str("commentarySpeaker", lastCommentarySpeaker)
                raw("state", serializeState(nextState, lex))
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Could not swap tiles")
        }
    }

    fun passTurn(): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        return try {
            val prevBoard = state.board
            val prevScores = state.scores
            val nextState = MatchEngine.applyPass(state, state.activeSeatIndex)
            activeState = nextState
            maybeGenerateAiReaction(prevBoard, nextState, prevScores, lex)

            WasmJson.obj {
                bool("ok", true)
                str("commentary", lastCommentary)
                str("commentarySpeaker", lastCommentarySpeaker)
                raw("state", serializeState(nextState, lex))
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Could not pass turn")
        }
    }

    fun resignMatch(): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        return try {
            val nextState = MatchEngine.applyResign(state, state.activeSeatIndex)
            activeState = nextState
            WasmJson.obj {
                bool("ok", true)
                raw("state", serializeState(nextState, lex))
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Could not resign match")
        }
    }

    fun computeAiTurn(budgetMs: Int): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        if (state.status != MatchStatus.IN_PROGRESS) {
            return errorJson("Match is already finished")
        }
        val seatIndex = state.activeSeatIndex
        val seat = state.seats.getOrNull(seatIndex) ?: return errorJson("Invalid seat")
        if (seat.kind != PlayerKind.AI) {
            return errorJson("Active seat is not controlled by AI")
        }

        return try {
            val activeSymbols = LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
            val decision = AiPlayerEngine.decide(
                state = state,
                seatIndex = seatIndex,
                lexicon = lex,
                tier = seat.aiTier ?: 5,
                activeSymbols = activeSymbols,
                budgetMs = budgetMs.coerceIn(250, 4_000).toLong(),
                rng = rng,
                style = seat.aiStyle
            )

            val nextState = when (val action = decision.action) {
                is TurnAction.PlayWords -> {
                    val drawn = drawFromBag(tileBag, action.placements.size)
                    MatchEngine.applyPlayWords(
                        state = state,
                        seatIndex = seatIndex,
                        action = action,
                        lexicon = lex,
                        drawnReplacementTiles = drawn
                    )
                }
                is TurnAction.TileSwap -> {
                    val rack = state.racks[seatIndex].orEmpty()
                    val toReturn = rack.filter { it.id in action.tileIds }
                    if (toReturn.isNotEmpty() && tileBag.size >= state.ruleset.minBagSizeForSwap && tileBag.size >= toReturn.size) {
                        val drawn = drawFromBag(tileBag, toReturn.size)
                        tileBag.addAll(toReturn)
                        tileBag.shuffle(rng)
                        MatchEngine.applyTileSwap(state, seatIndex, toReturn.map { it.id }, drawn)
                    } else {
                        MatchEngine.applyPass(state, seatIndex)
                    }
                }
                else -> MatchEngine.applyPass(state, seatIndex)
            }

            activeState = nextState
            val lastTurn = nextState.turnHistory.lastOrNull()
            val words = lastTurn?.formedWords?.map { it.word }.orEmpty()
            val scoreDelta = lastTurn?.scoreDelta ?: 0

            WasmJson.obj {
                bool("ok", true)
                str("decisionKind", decision.kind.name)
                str("speaker", seat.displayName)
                int("score", scoreDelta)
                arr("words") {
                    for (w in words) str(w)
                }
                str("rationale", decision.explanation)
                raw("state", serializeState(nextState, lex))
            }
        } catch (e: Throwable) {
            // Fall back to Pass if anything unexpected occurs so a game never deadlocks.
            val fallback = MatchEngine.applyPass(state, seatIndex)
            activeState = fallback
            WasmJson.obj {
                bool("ok", true)
                str("decisionKind", "PASS")
                str("speaker", seat.displayName)
                int("score", 0)
                arr("words") {}
                str("rationale", "Passed turn")
                raw("state", serializeState(fallback, lex))
            }
        }
    }

    fun suggestHint(budgetMs: Int): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        if (state.status != MatchStatus.IN_PROGRESS) return errorJson("Match is finished")
        val seatIndex = state.activeSeatIndex
        val activeSymbols = LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
        val decision = AiPlayerEngine.decide(
            state = state,
            seatIndex = seatIndex,
            lexicon = lex,
            tier = AiDifficulty.MAX_LEVEL,
            activeSymbols = activeSymbols,
            budgetMs = budgetMs.coerceIn(300, 2_000).toLong(),
            rng = rng,
            coachMode = RackLeaveEvaluator.CoachMode.MAX_POINTS
        )
        val play = decision.action as? TurnAction.PlayWords
            ?: return WasmJson.obj {
                bool("ok", true)
                bool("found", false)
                str("reason", "No playable word found — consider swapping or passing.")
            }

        val candidate = decision.chosen
        return WasmJson.obj {
            bool("ok", true)
            bool("found", true)
            int("score", candidate?.rawScore ?: 0)
            arr("words") {
                for (w in candidate?.words.orEmpty()) str(w)
            }
            arr("placements") {
                for (p in play.placements) {
                    obj {
                        int("x", p.coord.x)
                        int("y", p.coord.y)
                        int("tileId", p.tileId)
                        str("blank", p.assignedBlankSymbol)
                    }
                }
            }
        }
    }

    fun sortRack(modeName: String): String {
        val state = activeState ?: return errorJson("No active match")
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        val seatIndex = state.activeSeatIndex
        val currentRack = state.racks[seatIndex] ?: return errorJson("No rack available")
        val mode = RackSortMode.entries.firstOrNull { it.name == modeName } ?: RackSortMode.SHUFFLE
        val sorted = RackSorter.sort(currentRack, mode, rng)
        val updatedRacks = state.racks.toMutableMap().apply { put(seatIndex, sorted) }
        val nextState = state.copy(racks = updatedRacks)
        activeState = nextState
        return WasmJson.obj {
            bool("ok", true)
            raw("state", serializeState(nextState, lex))
        }
    }

    fun getBagTracker(): String {
        val state = activeState ?: return errorJson("No active match")
        val viewerSeat = state.seats.firstOrNull { it.kind == PlayerKind.HUMAN && it.seatIndex == state.activeSeatIndex }?.seatIndex
            ?: state.seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex
        val summary = TileBagTracker.computeUnseenTiles(state, viewerSeat)
        return WasmJson.obj {
            bool("ok", true)
            int("totalUnseen", summary.totalUnseen)
            int("bagCount", summary.bagCount)
            int("opponentRackCount", summary.opponentRackCount)
            int("vowelCount", summary.vowelCount)
            int("consonantCount", summary.consonantCount)
            int("blankCount", summary.blankCount)
            bool("isOpponentRackExact", summary.isOpponentRackExact)
            arr("entries") {
                for (entry in summary.entries) {
                    obj {
                        str("symbol", if (entry.isBlank) "?" else entry.symbol)
                        bool("isBlank", entry.isBlank)
                        int("points", entry.points)
                        int("remaining", entry.remainingCount)
                        int("total", entry.totalCount)
                    }
                }
            }
        }
    }

    fun inspectSquare(x: Int, y: Int): String {
        val state = activeState ?: return errorJson("No active match")
        val coord = Coord(x, y)
        val inspection = TileInspector.inspectPlayedTile(state, coord)
            ?: return WasmJson.obj {
                bool("ok", true)
                bool("hasTile", false)
            }
        return WasmJson.obj {
            bool("ok", true)
            bool("hasTile", true)
            str("symbol", inspection.symbol)
            int("points", inspection.points)
            bool("isBlank", inspection.isBlank)
            int("placedOnTurn", inspection.placedOnTurn)
            str("placedByName", inspection.placedByName)
            arr("words") {
                for (w in inspection.words) {
                    obj {
                        str("word", w.word)
                        int("score", w.totalWordScore)
                        str("formula", w.formulaText())
                    }
                }
            }
        }
    }

    fun lookupWord(rawWord: String): String {
        val lex = activeLexicon ?: return errorJson("No active dictionary")
        val primaryLang = activeState?.ruleset?.languageCodes?.firstOrNull() ?: "en"
        val normalized = LanguageRegistry.get(primaryLang).normalizeWord(rawWord)
        val valid = normalized.length >= 2 && lex.isValidWord(normalized)
        return WasmJson.obj {
            bool("ok", true)
            str("word", normalized)
            bool("valid", valid)
            int("rank", if (valid) lex.wordRank(normalized) else -1)
        }
    }

    private fun buildCompositeLexicon(ruleset: Ruleset): CompositeLexicon {
        val list = ruleset.languageCodes.mapNotNull { loadedLexicons[it] }
        val split = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1
        return CompositeLexicon(list, splitDigraphs = split, initialOverrides = ruleset.wordOverrides)
    }

    private fun drawFromBag(bag: MutableList<Tile>, count: Int): List<Tile> {
        val n = minOf(count, bag.size)
        if (n <= 0) return emptyList()
        val drawn = ArrayList<Tile>(n)
        repeat(n) {
            drawn.add(bag.removeAt(bag.lastIndex))
        }
        return drawn
    }

    private fun maybeGenerateAiReaction(
        prevBoard: Board,
        nextState: MatchState,
        prevScores: Map<Int, Int>,
        lex: CompositeLexicon
    ) {
        val lastRecord = nextState.turnHistory.lastOrNull() ?: return
        val aiSeat = nextState.seats.firstOrNull { it.kind == PlayerKind.AI } ?: return
        val langCode = nextState.ruleset.languageCodes.firstOrNull() ?: "en"
        val uiLang = LanguageRegistry.get(langCode).uiLanguageCode
        val msg = AiCommentaryEngine.reactToHumanTurn(
            prevBoard = prevBoard,
            afterBoard = nextState.board,
            scoresBefore = prevScores,
            scoresAfter = nextState.scores,
            ruleset = nextState.ruleset,
            aiSeat = aiSeat,
            turnRecord = lastRecord,
            lexicon = lex,
            recentTemplateIds = recentCommentaryIds,
            rng = rng,
            languageCode = uiLang
        )
        if (msg != null) {
            recentCommentaryIds.addLast(msg.templateId)
            while (recentCommentaryIds.size > AiCommentaryEngine.DEFAULT_RECENT_HISTORY_LIMIT) {
                recentCommentaryIds.removeFirst()
            }
            lastCommentary = msg.text
            lastCommentarySpeaker = msg.speakerName
        } else {
            lastCommentary = null
            lastCommentarySpeaker = null
        }
    }

    private fun parsePlacements(placementsJson: String): List<TilePlacementInput> {
        val rawItems = WasmJson.parseObjectArray(placementsJson)
        return rawItems.mapNotNull { m ->
            val x = m["x"]?.toIntOrNull() ?: return@mapNotNull null
            val y = m["y"]?.toIntOrNull() ?: return@mapNotNull null
            val tileId = m["tileId"]?.toIntOrNull() ?: return@mapNotNull null
            val blank = m["blank"]?.takeIf { it.isNotBlank() }
            TilePlacementInput(coord = Coord(x, y), tileId = tileId, assignedBlankSymbol = blank)
        }
    }

    private fun serializeState(state: MatchState, lex: CompositeLexicon): String {
        val board = state.board
        val activeSeat = state.seats.getOrNull(state.activeSeatIndex)
        val visibleRackSeat = when {
            activeSeat?.kind == PlayerKind.HUMAN -> state.activeSeatIndex
            else -> state.seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex ?: state.activeSeatIndex
        }
        val activeSymbols = LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
        val lastTurn = state.turnHistory.lastOrNull()
        val lastTurnCoords = (lastTurn?.action as? TurnAction.PlayWords)?.placements?.map { it.coord }?.toSet().orEmpty()

        return WasmJson.obj {
            str("matchId", state.matchId)
            str("status", state.status.name)
            str("endReason", state.endReason)
            int("turnNumber", state.turnNumber)
            int("activeSeatIndex", state.activeSeatIndex)
            bool("activeIsAi", activeSeat?.kind == PlayerKind.AI)
            int("remainingBagCount", state.remainingBagCount)
            int("minBagSizeForSwap", state.ruleset.minBagSizeForSwap)
            int("rackSize", state.ruleset.rackSize)
            int("fullRackBonus", state.ruleset.fullRackBonus)
            int("dictionaryWordCount", lex.totalWordCount())
            str("rulesetName", state.ruleset.name)
            bool("wrapH", board.topology.wrapHorizontal)
            bool("wrapV", board.topology.wrapVertical)
            bool("shiftyEnabled", state.ruleset.isShiftyMode)
            str("languageCode", state.ruleset.languageCodes.firstOrNull() ?: "en")
            arr("blankChoices") {
                for (sym in activeSymbols) str(sym)
            }
            obj("board") {
                int("width", board.width)
                int("height", board.height)
                arr("startZone") {
                    for (c in board.startZone.squares()) {
                        obj {
                            int("x", c.x)
                            int("y", c.y)
                        }
                    }
                }
                arr("bonuses") {
                    for ((coord, bonus) in board.bonusSquares) {
                        if (bonus != BonusSquareType.NONE) {
                            obj {
                                int("x", coord.x)
                                int("y", coord.y)
                                str("type", bonus.name)
                                str("code", bonus.code)
                            }
                        }
                    }
                }
                arr("tiles") {
                    for ((coord, placed) in board.placedTiles) {
                        obj {
                            int("x", coord.x)
                            int("y", coord.y)
                            int("tileId", placed.tile.id)
                            str("symbol", placed.tile.symbol)
                            int("points", placed.tile.points)
                            bool("isBlank", placed.tile.isBlank)
                            int("placedOnTurn", placed.placedOnTurn)
                            bool("isLastTurn", coord in lastTurnCoords)
                        }
                    }
                }
            }
            state.pendingBoardShift?.let { shift ->
                obj("pendingShift") {
                    str("axis", shift.axis.name)
                    int("index", shift.index)
                    str("direction", shift.direction.name)
                    str("kind", shift.kind.name)
                    int("triggerAfterTurn", shift.triggerAfterTurnNumber)
                    int("turnsUntil", (shift.triggerAfterTurnNumber - state.turnNumber + 1).coerceAtLeast(1))
                    int("ringMinX", shift.ringMinX)
                    int("ringMinY", shift.ringMinY)
                    int("ringSize", shift.ringSize)
                }
            }
            arr("seats") {
                for (seat in state.seats) {
                    obj {
                        int("seatIndex", seat.seatIndex)
                        str("displayName", seat.displayName)
                        str("kind", seat.kind.name)
                        int("aiTier", seat.aiTier)
                        int("score", state.scores[seat.seatIndex] ?: 0)
                        int("rackCount", state.rackCounts[seat.seatIndex] ?: state.racks[seat.seatIndex]?.size ?: 0)
                        bool("isActive", seat.seatIndex == state.activeSeatIndex && state.status == MatchStatus.IN_PROGRESS)
                        bool("resigned", seat.seatIndex in state.resignedSeats)
                    }
                }
            }
            int("visibleRackSeat", visibleRackSeat)
            arr("rack") {
                for (tile in state.racks[visibleRackSeat].orEmpty()) {
                    obj {
                        int("id", tile.id)
                        str("symbol", tile.symbol)
                        int("points", tile.points)
                        bool("isBlank", tile.isBlank)
                    }
                }
            }
            arr("history") {
                for (rec in state.turnHistory.takeLast(20).reversed()) {
                    val speakerName = state.seats.getOrNull(rec.seatIndex)?.displayName ?: "Player"
                    obj {
                        int("turnNumber", rec.turnNumber)
                        int("seatIndex", rec.seatIndex)
                        str("playerName", speakerName)
                        str(
                            "action",
                            when (rec.action) {
                                is TurnAction.PlayWords -> "PLAY"
                                is TurnAction.TileSwap -> "SWAP"
                                is TurnAction.Pass -> "PASS"
                                is TurnAction.Resign -> "RESIGN"
                            }
                        )
                        int("scoreDelta", rec.scoreDelta)
                        arr("words") {
                            for (fw in rec.formedWords) {
                                obj {
                                    str("word", fw.word)
                                    int("score", fw.score)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun errorJson(message: String): String = WasmJson.obj {
        bool("ok", false)
        str("error", message)
    }
}
