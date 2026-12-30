package com.competitivewords.web

import com.competitivewords.core.ai.AiDecisionTape
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.ai.RackLeaveEvaluator
import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import kotlin.random.Random

/**
 * Multi-mode factory, action executor, previewer, AI stepper, and real-time ticker
 * covering all 13 `:core` game mode families natively inside WebAssembly.
 */
internal object WasmModeHandlers {

    fun parseSeats(cfg: Map<String, String>, defaultAiTier: Int, defaultAiStyle: AiStyle): List<PlayerSeat> {
        if (cfg.containsKey("seats")) {
            val rawSeats = cfg["seats"]
            val arr = if (rawSeats.isNullOrBlank()) null else WasmJson.parseObjectArrayOrNull(rawSeats)
            if (arr.isNullOrEmpty()) {
                throw IllegalArgumentException("Invalid seats configuration")
            }
            return arr.take(4).mapIndexed { idx, obj ->
                val kind = if (obj["kind"]?.uppercase() == "AI") PlayerKind.AI else PlayerKind.HUMAN
                val name = obj["displayName"]?.trim()?.take(24).orEmpty()
                    .ifEmpty { if (kind == PlayerKind.AI) "AI Bot ${idx + 1}" else "Player ${idx + 1}" }
                val tier = (obj["aiTier"]?.toIntOrNull() ?: defaultAiTier)
                    .coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
                val style = AiStyle.entries.firstOrNull { it.name == obj["aiStyle"] } ?: defaultAiStyle
                PlayerSeat(
                    seatIndex = idx,
                    playerId = obj["playerId"]?.ifBlank { null } ?: if (kind == PlayerKind.AI) "ai-$idx" else "human-$idx",
                    displayName = name,
                    kind = kind,
                    aiTier = if (kind == PlayerKind.AI) tier else null,
                    aiStyle = style
                )
            }
        }

        val mode = cfg["mode"] ?: "SOLO_AI"
        val playerName = cfg["playerName"]?.trim()?.take(24).orEmpty().ifEmpty { "You" }
        val playerCount = (cfg["playerCount"]?.toIntOrNull() ?: 2).coerceIn(1, 4)

        if (mode == "SOLO_SOLITAIRE" || playerCount == 1) {
            return listOf(PlayerSeat(0, "human-0", playerName, PlayerKind.HUMAN))
        }
        val explicitAiCount = cfg["aiCount"]?.toIntOrNull()
        if (explicitAiCount != null) {
            val total = playerCount.coerceIn(2, 4)
            val bots = explicitAiCount.coerceIn(0, total - 1)
            val humans = total - bots
            val aiProfile = AiDifficulty.profile(defaultAiTier)
            return buildList {
                for (i in 0 until humans) {
                    add(
                        PlayerSeat(
                            seatIndex = i,
                            playerId = "human-$i",
                            displayName = if (i == 0) playerName else "Player ${i + 1}",
                            kind = PlayerKind.HUMAN
                        )
                    )
                }
                for (b in 0 until bots) {
                    val idx = humans + b
                    val suffix = if (bots > 1) " #${b + 1}" else ""
                    add(
                        PlayerSeat(
                            seatIndex = idx,
                            playerId = "ai-$idx",
                            displayName = "AI ${aiProfile.name}$suffix",
                            kind = PlayerKind.AI,
                            aiTier = defaultAiTier,
                            aiStyle = defaultAiStyle
                        )
                    )
                }
            }
        }
        if (mode == "PASS_AND_PLAY") {
            return (0 until playerCount.coerceIn(2, 4)).map { i ->
                PlayerSeat(
                    seatIndex = i,
                    playerId = "human-$i",
                    displayName = if (i == 0) playerName else "Player ${i + 1}",
                    kind = PlayerKind.HUMAN
                )
            }
        }
        val aiProfile = AiDifficulty.profile(defaultAiTier)
        return buildList {
            add(PlayerSeat(0, "human-0", playerName, PlayerKind.HUMAN))
            for (i in 1 until playerCount.coerceIn(2, 4)) {
                val suffix = if (playerCount > 2) " #$i" else ""
                add(
                    PlayerSeat(
                        seatIndex = i,
                        playerId = "ai-$i",
                        displayName = "AI ${aiProfile.name}$suffix",
                        kind = PlayerKind.AI,
                        aiTier = defaultAiTier,
                        aiStyle = defaultAiStyle
                    )
                )
            }
        }
    }

    fun startMode(
        cfg: Map<String, String>,
        loadedLexicons: Map<String, SingleLexicon>,
        rng: Random,
        matchCounter: Int
    ): ActiveSession {
        val gameMode = GameCatalog.normalizeModeId(cfg["gameMode"])
        val langCode = LanguageRegistry.get(cfg["language"] ?: "en").code
        val aiLevel = (cfg["aiLevel"]?.toIntOrNull() ?: 5).coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val aiStyle = AiStyle.entries.firstOrNull { it.name == cfg["aiStyle"] } ?: AiStyle.BALANCED
        val seed = cfg["seed"]?.toLongOrNull() ?: CorePlatform.currentTimeMillis()
        val seededRng = Random(seed)
        val isoDate = cfg["isoDate"]?.takeIf { it.isNotBlank() } ?: CorePlatform.todayIsoDate()

        fun requireLexicon(code: String = langCode): Pair<SingleLexicon, CompositeLexicon> {
            val single = loadedLexicons[code]
                ?: throw IllegalStateException("Dictionary for '$code' is not loaded yet.")
            return single to CompositeLexicon(listOf(single), splitDigraphs = false)
        }

        val session: ActiveSession = when (gameMode) {
            GameCatalog.MODE_ID_STANDARD, GameCatalog.MODE_ID_SHIFTY -> {
                val isShiftyMode = gameMode == GameCatalog.MODE_ID_SHIFTY
                val installedRefs = loadedLexicons.values.map { it.ref }
                val rawCustomRuleset = if (isShiftyMode) null else cfg["customRuleset"]?.takeIf { it.isNotBlank() }
                val chosenRuleset: Ruleset
                val targetLangs: List<String>
                val selected: List<SingleLexicon>
                if (rawCustomRuleset != null) {
                    chosenRuleset = WasmRulesetStudio.buildCustomRulesetFromJson(
                        rawJson = rawCustomRuleset,
                        installedRefs = installedRefs,
                        fallbackLang = langCode,
                        fallbackSeed = seed
                    )
                    targetLangs = chosenRuleset.languageCodes.ifEmpty { listOf(langCode) }
                    val missingLangs = targetLangs.filter { it !in loadedLexicons }
                    if (missingLangs.isNotEmpty() && !chosenRuleset.freePlayHonorRules) {
                        throw IllegalStateException("Dictionary for '${missingLangs.joinToString(", ")}' is not loaded yet.")
                    }
                    selected = targetLangs.mapNotNull { loadedLexicons[it] }
                        .ifEmpty { loadedLexicons[langCode]?.let { listOf(it) } ?: loadedLexicons.values.take(1).toList() }
                } else {
                    val presetKey = if (isShiftyMode) {
                        RulesetPresets.PresetId.SHIFTY_BOARD.name
                    } else {
                        cfg["preset"] ?: RulesetPresets.PresetId.STANDARD.name
                    }
                    val presetDesc = RulesetPresets.allPresets(installedRefs).firstOrNull { it.id.name == presetKey }
                        ?: RulesetPresets.allPresets(installedRefs).first()
                    targetLangs = if (presetDesc.id == RulesetPresets.PresetId.BILINGUAL_EN_ES &&
                        (cfg["language"].isNullOrBlank() || langCode == "en" || langCode == "es")
                    ) {
                        listOf("en", "es")
                    } else {
                        listOf(langCode)
                    }
                    val missingLangs = targetLangs.filter { it !in loadedLexicons }
                    if (missingLangs.isNotEmpty()) {
                        throw IllegalStateException("Dictionary for '${missingLangs.joinToString(", ")}' is not loaded yet.")
                    }
                    selected = targetLangs.map { loadedLexicons.getValue(it) }
                    val base = presetDesc.ruleset
                    val defaultShiftyInterval = if (isShiftyMode && base.shiftyIntervalTurns <= 0) 3 else base.shiftyIntervalTurns
                    val parsedShiftyInterval = cfg["shiftyIntervalTurns"]?.toIntOrNull()?.let { raw ->
                        if (raw <= 0) {
                            if (isShiftyMode) defaultShiftyInterval else 0
                        } else {
                            raw.coerceIn(
                                ShiftyBoardEngine.SUPPORTED_INTERVALS.first(),
                                ShiftyBoardEngine.SUPPORTED_INTERVALS.last()
                            )
                        }
                    } ?: defaultShiftyInterval
                    val rawLines = cfg["shiftyLineShiftsEnabled"]?.toBooleanStrictOrNull() ?: base.shiftyLineShiftsEnabled
                    val rawRings = cfg["shiftyRingRotationEnabled"]?.toBooleanStrictOrNull() ?: base.shiftyRingRotationEnabled
                    val effectiveLines = if (!rawLines && !rawRings) true else rawLines
                    val effectiveRings = rawRings
                    val effectiveRingCenterOnly = cfg["shiftyRingCenterOnly"]?.toBooleanStrictOrNull() ?: base.shiftyRingCenterOnly
                    chosenRuleset = base.copy(
                        languageCodes = targetLangs,
                        lexiconRefs = selected.map { it.ref },
                        matchClock = MatchClockConfig(mode = MatchClockMode.NONE),
                        challengePolicy = ChallengePolicy.NONE,
                        bonusLayout = base.bonusLayout.copy(seed = seed),
                        boardWidth = cfg["boardSize"]?.toIntOrNull()?.coerceIn(WasmRulesetStudio.MIN_DIM, WasmRulesetStudio.MAX_DIM) ?: base.boardWidth,
                        boardHeight = cfg["boardSize"]?.toIntOrNull()?.coerceIn(WasmRulesetStudio.MIN_DIM, WasmRulesetStudio.MAX_DIM) ?: base.boardHeight,
                        topology = BoardTopology(
                            wrapHorizontal = cfg["wrapH"]?.toBooleanStrictOrNull() ?: base.topology.wrapHorizontal,
                            wrapVertical = cfg["wrapV"]?.toBooleanStrictOrNull() ?: base.topology.wrapVertical
                        ),
                        mysteryBonusSquares = cfg["mysteryBonuses"]?.toBooleanStrictOrNull() ?: base.mysteryBonusSquares,
                        shiftyIntervalTurns = parsedShiftyInterval,
                        shiftyLineShiftsEnabled = effectiveLines,
                        shiftyRingRotationEnabled = effectiveRings,
                        shiftyRingCenterOnly = effectiveRingCenterOnly
                    )
                }
                val lex = CompositeLexicon(
                    lexicons = selected,
                    splitDigraphs = chosenRuleset.splitDigraphsInMixedLanguage && targetLangs.size > 1,
                    initialOverrides = chosenRuleset.wordOverrides
                )
                val seats = parseSeats(cfg, aiLevel, aiStyle)
                val ruleset = Ruleset.withBagForSeats(chosenRuleset, seats.size)
                val bag = LanguageRegistry.resolveTileDistribution(ruleset).expandToBagTiles().shuffled(seededRng).toMutableList()
                val racks = LinkedHashMap<Int, List<Tile>>()
                val rackCounts = LinkedHashMap<Int, Int>()
                for (seat in seats) {
                    val drawn = drawFromBag(bag, ruleset.rackSize)
                    racks[seat.seatIndex] = drawn
                    rackCounts[seat.seatIndex] = drawn.size
                }
                val state = MatchEngine.createInitialState(
                    matchId = cfg["matchId"]?.takeIf { it.isNotBlank() }
                        ?: if (cfg["seed"] != null) "web-$seed" else "web-$matchCounter-$seed",
                    ruleset = ruleset,
                    seats = seats,
                    initialRacks = racks,
                    initialRackCounts = rackCounts,
                    remainingBagCount = bag.size
                )
                ActiveSession.Standard(state = state, bag = bag, lexicon = lex, languageCode = targetLangs.first())
            }

            "DAILY_MATCH" -> {
                val (single, lex) = requireLexicon()
                val spec = DailyChallengeGenerator.buildDailySpec(
                    isoDate = isoDate,
                    languageCode = single.ref.languageCode,
                    lexiconRefs = listOf(single.ref)
                )
                val bag = spec.shuffledBag.toMutableList()
                val playerName = cfg["playerName"]?.trim()?.take(24).orEmpty().ifEmpty { "You" }
                val seats = listOf(
                    PlayerSeat(0, "daily-human", playerName, PlayerKind.HUMAN),
                    PlayerSeat(
                        1,
                        "daily-ai",
                        "Daily AI Lv.${spec.aiTier}",
                        PlayerKind.AI,
                        aiTier = spec.aiTier,
                        aiStyle = spec.aiStyle
                    )
                )
                val racks = LinkedHashMap<Int, List<Tile>>()
                val counts = LinkedHashMap<Int, Int>()
                for (seat in seats) {
                    val drawn = drawFromBag(bag, spec.ruleset.rackSize)
                    racks[seat.seatIndex] = drawn
                    counts[seat.seatIndex] = drawn.size
                }
                val state = MatchEngine.createInitialState(
                    matchId = "daily-$isoDate-${single.ref.languageCode}",
                    ruleset = spec.ruleset,
                    seats = seats,
                    initialRacks = racks,
                    initialRackCounts = counts,
                    remainingBagCount = bag.size
                )
                ActiveSession.Standard(
                    state = state,
                    bag = bag,
                    lexicon = lex,
                    languageCode = single.ref.languageCode,
                    dailyIsoDate = spec.isoDate,
                    dailyTheme = spec.theme.name
                )
            }

            "DUPLICATE" -> {
                val (single, lex) = requireLexicon()
                val base = DuplicateMatchEngine.buildBalancedRuleset(
                    languageCodes = listOf(single.ref.languageCode),
                    lexiconRefs = listOf(single.ref)
                )
                val session = DuplicateMatchEngine.startSession(
                    sessionId = "dup-$matchCounter-$seed",
                    ruleset = base,
                    aiTier = aiLevel,
                    rng = seededRng
                )
                ActiveSession.Duplicate(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "TERRITORY", "DRAFT", "BOMB_SQUARES", "COOP_CROSSWORD", "KING_OF_THE_HILL", "THEME_MODE" -> {
                val kind = SpecialModesEngine.SpecialModeKind.valueOf(gameMode)
                val parsedSeats = parseSeats(cfg, aiLevel, aiStyle)
                    .let { if (it.size < 2) it + PlayerSeat(1, "ai-1", "AI Lv.$aiLevel", PlayerKind.AI, aiTier = aiLevel, aiStyle = aiStyle) else it }
                val seats = if (kind == SpecialModesEngine.SpecialModeKind.COOP_CROSSWORD) {
                    parsedSeats.take(2).mapIndexed { idx, s -> s.copy(seatIndex = idx) }
                } else {
                    parsedSeats
                }
                val category = ThemeModeEngine.ThemeCategory.entries.firstOrNull {
                    it.name == cfg["themeCategory"]?.uppercase()
                } ?: ThemeModeEngine.ThemeCategory.FOODS
                val customWordsRaw = cfg["customThemeWords"]?.trim().orEmpty()
                val customTheme = if (kind == SpecialModesEngine.SpecialModeKind.THEME_MODE && customWordsRaw.isNotEmpty()) {
                    val parsed = ThemeModeEngine.parseCustomWordInput(customWordsRaw)
                    if (parsed.words.size >= ThemeModeEngine.MIN_CUSTOM_WORDS) {
                        ThemeModeEngine.CustomThemeDictionary(
                            id = "web-custom-$seed",
                            name = ThemeModeEngine.sanitizeCustomName(cfg["customThemeName"] ?: "Custom Theme").ifBlank { "Custom Theme" },
                            words = parsed.words
                        )
                    } else null
                } else null
                val coopTarget = (cfg["coopTarget"]?.toIntOrNull() ?: SpecialModesEngine.COOP_DEFAULT_TARGET).coerceIn(150, 1200)
                val themeRackSize = (cfg["themeRackSize"]?.toIntOrNull() ?: ThemeModeEngine.DEFAULT_RACK_SIZE)
                    .coerceIn(ThemeModeEngine.MIN_RACK_SIZE, ThemeModeEngine.MAX_RACK_SIZE)

                val lex: CompositeLexicon
                val refs: List<LexiconRef>
                val effectiveLang: String
                if (kind == SpecialModesEngine.SpecialModeKind.THEME_MODE) {
                    lex = if (customTheme != null) {
                        ThemeModeEngine.buildThemeLexicon(customTheme)
                    } else {
                        ThemeModeEngine.buildThemeLexicon(category)
                    }
                    refs = lex.lexicons.map { it.ref }
                    effectiveLang = "en"
                } else {
                    val (single, composite) = requireLexicon()
                    lex = composite
                    refs = listOf(single.ref)
                    effectiveLang = single.ref.languageCode
                }
                val session = SpecialModesEngine.createSession(
                    modeKind = kind,
                    seats = seats,
                    languageCode = effectiveLang,
                    lexiconRefs = refs,
                    coopTargetScore = coopTarget,
                    themeCategory = category,
                    customTheme = customTheme,
                    themeRackSize = themeRackSize,
                    seed = seed
                )
                ActiveSession.Special(session = session, lexicon = lex, languageCode = effectiveLang)
            }

            "ITEM_MODE" -> {
                val (single, lex) = requireLexicon()
                val boardSize = (cfg["boardSize"]?.toIntOrNull() ?: 11)
                    .coerceIn(ItemModeEngine.MIN_BOARD_SIZE, ItemModeEngine.MAX_BOARD_SIZE)
                val baseRuleset = ItemModeEngine.buildBalancedRuleset(
                    boardWidth = boardSize,
                    boardHeight = boardSize,
                    languageCodes = listOf(single.ref.languageCode),
                    lexiconRefs = listOf(single.ref)
                )
                val seats = parseSeats(cfg, aiLevel, aiStyle)
                    .let { if (it.size < 2) it + PlayerSeat(1, "ai-1", "AI Lv.$aiLevel", PlayerKind.AI, aiTier = aiLevel, aiStyle = aiStyle) else it }
                val unlockedPool = if (cfg["starterItemsOnly"]?.toBooleanStrictOrNull() == true) {
                    ItemType.entries.filter { it.rarity == ItemRarity.STARTER }
                } else {
                    ItemType.entries.toList()
                }
                val session = ItemModeEngine.startMultiplayerSession(
                    sessionId = "item-$matchCounter-$seed",
                    baseRuleset = baseRuleset,
                    seats = seats,
                    unlockedPool = unlockedPool,
                    rng = seededRng
                )
                ActiveSession.ItemMode(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "FREE_FOR_ALL", "FFA_GROWING" -> {
                val (single, lex) = requireLexicon()
                val isGrowing = gameMode == "FFA_GROWING" || cfg["growingBoard"]?.toBooleanStrictOrNull() == true
                val boardSize = (cfg["boardSize"]?.toIntOrNull() ?: 11).coerceIn(7, 21)
                val baseRuleset = FreeForAllEngine.buildBalancedRuleset(
                    growingBoard = isGrowing,
                    boardWidth = boardSize,
                    boardHeight = boardSize,
                    languageCodes = listOf(single.ref.languageCode),
                    lexiconRefs = listOf(single.ref)
                )
                val seats = parseSeats(cfg, aiLevel, aiStyle)
                val humanCount = seats.count { it.kind == PlayerKind.HUMAN }
                val aiCount = seats.count { it.kind == PlayerKind.AI }
                val session = if (humanCount >= 2) {
                    val mpBase = FreeForAllEngine.startMultiplayerSession(
                        sessionId = "ffa-mp-$matchCounter-$seed",
                        baseRuleset = baseRuleset,
                        humanPlayers = seats.map { it.playerId to it.displayName },
                        growingBoard = isGrowing,
                        boardSizeOverride = if (isGrowing) null else boardSize,
                        rng = seededRng
                    )
                    if (aiCount > 0) {
                        val normalizedSeats = seats.take(4).mapIndexed { idx, seat -> seat.copy(seatIndex = idx) }
                        val botStates = LinkedHashMap<Int, FreeForAllEngine.BotThinkState>()
                        for (seat in normalizedSeats) {
                            if (seat.kind == PlayerKind.AI) {
                                val initDelay = FreeForAllEngine.OPENING_GRACE_MS + seededRng.nextLong(500L, 1500L)
                                botStates[seat.seatIndex] = FreeForAllEngine.BotThinkState(
                                    seatIndex = seat.seatIndex,
                                    phase = FreeForAllEngine.BotPhase.SCANNING,
                                    remainingDelayMs = initDelay,
                                    totalPhaseDelayMs = initDelay
                                )
                            }
                        }
                        mpBase.copy(
                            seats = normalizedSeats,
                            botStates = botStates
                        )
                    } else {
                        mpBase
                    }
                } else {
                    FreeForAllEngine.startSession(
                        sessionId = "ffa-$matchCounter-$seed",
                        baseRuleset = baseRuleset,
                        humanName = seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.displayName ?: "You",
                        botCount = aiCount.coerceIn(1, 3),
                        aiTier = aiLevel,
                        growingBoard = isGrowing,
                        boardSizeOverride = if (isGrowing) null else boardSize,
                        rng = seededRng
                    )
                }
                ActiveSession.FreeForAll(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "GROWING_BOARD", "GROWING_SOLO", "GROWING_COOPERATIVE", "GROWING_COMPETITIVE" -> {
                val (single, lex) = requireLexicon()
                val variant = when (gameMode) {
                    "GROWING_SOLO" -> GrowingBoardEngine.GrowingBoardMode.SOLO
                    "GROWING_COOPERATIVE" -> GrowingBoardEngine.GrowingBoardMode.COOPERATIVE
                    "GROWING_COMPETITIVE" -> GrowingBoardEngine.GrowingBoardMode.COMPETITIVE
                    else -> GrowingBoardEngine.GrowingBoardMode.entries.firstOrNull {
                        it.name == cfg["growingVariant"]?.uppercase()
                    } ?: GrowingBoardEngine.GrowingBoardMode.SOLO
                }
                val hardDecay = cfg["hardModeDecay"]?.toBooleanStrictOrNull() ?: false
                val parsedDecayStyle = cfg["decayStyle"]?.uppercase()?.let { raw ->
                    GrowingBoardEngine.DecayStyle.entries.firstOrNull { it.name == raw }
                }
                val resolvedDecayStyle = GrowingBoardEngine.resolveDecayStyle(hardDecay, parsedDecayStyle)
                val effectiveHardDecay = resolvedDecayStyle != GrowingBoardEngine.DecayStyle.NONE
                val rawSeats = parseSeats(cfg, aiLevel, aiStyle)
                val effectiveSeats = when (variant) {
                    GrowingBoardEngine.GrowingBoardMode.SOLO -> listOf(rawSeats.first().copy(seatIndex = 0, kind = PlayerKind.HUMAN))
                    GrowingBoardEngine.GrowingBoardMode.COOPERATIVE -> {
                        val humans = rawSeats.filter { it.kind == PlayerKind.HUMAN }
                        if (humans.size >= 2) humans.take(4).mapIndexed { i, s -> s.copy(seatIndex = i) }
                        else listOf(
                            PlayerSeat(0, "coop-0", rawSeats.firstOrNull()?.displayName ?: "Player 1", PlayerKind.HUMAN),
                            PlayerSeat(1, "coop-1", "Partner", PlayerKind.HUMAN)
                        )
                    }
                    GrowingBoardEngine.GrowingBoardMode.COMPETITIVE -> {
                        if (rawSeats.size >= 2) rawSeats.take(4).mapIndexed { i, s -> s.copy(seatIndex = i) }
                        else listOf(
                            PlayerSeat(0, "grow-0", rawSeats.firstOrNull()?.displayName ?: "You", PlayerKind.HUMAN),
                            PlayerSeat(1, "grow-ai", "AI Lv.$aiLevel", PlayerKind.AI, aiTier = aiLevel, aiStyle = aiStyle)
                        )
                    }
                }
                val baseRuleset = GrowingBoardEngine.buildBalancedRuleset(
                    mode = variant,
                    hardModeDecay = effectiveHardDecay,
                    languageCodes = listOf(single.ref.languageCode),
                    lexiconRefs = listOf(single.ref),
                    decayStyle = resolvedDecayStyle
                )
                val showAllRacks = cfg["showAllRacks"]?.toBooleanStrictOrNull() ?: false
                val session = GrowingBoardEngine.startSession(
                    sessionId = "grow-$matchCounter-$seed",
                    mode = variant,
                    baseRuleset = baseRuleset,
                    seats = effectiveSeats,
                    showAllRacks = variant == GrowingBoardEngine.GrowingBoardMode.COOPERATIVE && showAllRacks,
                    hardModeDecay = effectiveHardDecay,
                    lexicon = lex,
                    rng = seededRng,
                    decayStyle = resolvedDecayStyle
                )
                ActiveSession.GrowingBoard(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "CLEAR_BAG", "CLEAR_THE_BAG" -> {
                val (single, lex) = requireLexicon()
                val session = ClearBagSolitaireEngine.startNew(
                    languageCode = single.ref.languageCode,
                    lexiconRefs = listOf(single.ref),
                    seed = seed
                )
                ActiveSession.ClearBag(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "SPEED_BLITZ" -> {
                val (single, lex) = requireLexicon()
                val session = SpeedBlitzEngine.startNew(
                    languageCode = single.ref.languageCode,
                    lexiconRefs = listOf(single.ref),
                    seed = seed
                )
                ActiveSession.SpeedBlitz(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "DAILY_PUZZLE" -> {
                val (single, lex) = requireLexicon()
                val spec = DailyPuzzleEngine.generateDailyPuzzle(
                    isoDate = isoDate,
                    languageCode = single.ref.languageCode,
                    lexicon = lex,
                    lexiconRefs = listOf(single.ref)
                ) ?: throw IllegalStateException("Could not generate Daily Puzzle for $isoDate with current dictionary.")
                ActiveSession.DailyPuzzle(spec = spec, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "DAILY_BOARD_CLEAR" -> {
                val (single, lex) = requireLexicon()
                val session = DailyBoardClearEngine.generateDaily(
                    isoDate = isoDate,
                    languageCode = single.ref.languageCode,
                    lexicon = lex
                )
                ActiveSession.DailyBoardClear(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "DAILY_BRIDGE" -> {
                val (single, lex) = requireLexicon()
                val session = DailyBridgeEngine.generateDaily(
                    isoDate = isoDate,
                    languageCode = single.ref.languageCode,
                    lexicon = lex,
                    lexiconRefs = listOf(single.ref)
                )
                ActiveSession.DailyBridge(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "GRIDLOCK", "GRIDLOCK_SMALL", "GRIDLOCK_MEDIUM", "GRIDLOCK_LARGE" -> {
                val (single, lex) = requireLexicon()
                val preset = when (gameMode) {
                    "GRIDLOCK_SMALL" -> GridlockEngine.GridSizePreset.SMALL
                    "GRIDLOCK_MEDIUM" -> GridlockEngine.GridSizePreset.MEDIUM
                    "GRIDLOCK_LARGE" -> GridlockEngine.GridSizePreset.LARGE
                    else -> GridlockEngine.GridSizePreset.entries.firstOrNull {
                        it.name == cfg["gridSize"]?.uppercase()
                    } ?: GridlockEngine.GridSizePreset.MEDIUM
                }
                val session = GridlockEngine.generateDailySession(
                    isoDate = isoDate,
                    languageCode = single.ref.languageCode,
                    lexicon = lex,
                    sizePreset = preset
                ) ?: throw IllegalStateException("Could not generate Daily Gridlock for $isoDate.")
                ActiveSession.Gridlock(session = session, lexicon = lex, languageCode = single.ref.languageCode)
            }

            "RACK_PRACTICE" -> {
                val (single, lex) = requireLexicon()
                val subMode = (cfg["subMode"] ?: "RACK").uppercase()
                val pMode = RackPracticeEngine.PracticeMode.entries.firstOrNull {
                    it.name == cfg["practiceMode"]?.uppercase()
                } ?: RackPracticeEngine.PracticeMode.STANDARD
                val rackSize = (cfg["rackSize"]?.toIntOrNull() ?: 7).coerceIn(5, 9)
                val includeBlank = cfg["includeBlank"]?.toBooleanStrictOrNull() ?: false
                val dist = LanguageRegistry.get(single.ref.languageCode).distribution
                val deckKind = RackPracticeEngine.CuratedDeckKind.entries.firstOrNull {
                    it.name == cfg["deckKind"]?.uppercase()
                } ?: RackPracticeEngine.CuratedDeckKind.TWO_LETTER

                val challenge = if (subMode == "RACK") {
                    RackPracticeEngine.generateChallenge(lex, dist, rackSize, seededRng, pMode, includeBlank)
                } else null
                val hookDrill = if (subMode == "HOOK") RackPracticeEngine.generateHookDrill(lex, seededRng) else null
                val leaveQuiz = if (subMode == "LEAVE") {
                    RackPracticeEngine.generateLeaveCoachQuiz(lex, dist, englishValues = single.ref.languageCode == "en", rng = seededRng)
                } else null
                val deckWords = if (subMode == "DECK") RackPracticeEngine.buildCuratedDeck(lex, deckKind) else emptyList()

                ActiveSession.RackPractice(
                    subMode = subMode,
                    practiceMode = pMode,
                    rackSize = rackSize,
                    includeBlank = includeBlank,
                    challenge = challenge,
                    hookDrill = hookDrill,
                    leaveQuiz = leaveQuiz,
                    deckKind = deckKind,
                    deckWords = deckWords,
                    lexicon = lex,
                    languageCode = single.ref.languageCode
                )
            }

            else -> throw IllegalArgumentException("Unsupported game mode: $gameMode")
        }
        session.sessionRng = AiDecisionTape(seed xor 0x5EED5EEDL)
        return session
    }

    /** [playJson] is a list of placements, or an object that also holds the blanks taken off the board. */
    fun previewForSeat(active: ActiveSession, seatIndex: Int, playJson: String): String {
        if (active is ActiveSession.DailyBoardClear) {
            val coords = parseCoordsOrNull(playJson)?.toSet()
                ?: return errorJson("Malformed coordinates payload")
            return when (val p = DailyBoardClearEngine.evaluateRemoval(active.session, coords, active.lexicon)) {
                is DailyBoardClearEngine.PeelPreview.Valid -> WasmJson.obj {
                    bool("ok", true)
                    bool("valid", true)
                    int("totalScore", p.scoreDelta)
                    int("fullRackBonus", 0)
                    arr("words") { obj { str("word", p.removedWord); int("score", p.scoreDelta); str("axis", "PEEL") } }
                }
                is DailyBoardClearEngine.PeelPreview.Invalid -> WasmJson.obj {
                    bool("ok", true)
                    bool("valid", false)
                    str("reason", p.reason)
                    int("totalScore", 0)
                }
            }
        }

        val play = parsePlayOrNull(playJson) ?: return errorJson("Malformed placements payload")
        val placements = play.placements
        if (placements.isEmpty()) {
            return WasmJson.obj {
                bool("ok", true)
                bool("valid", false)
                str("reason", "")
                int("totalScore", 0)
            }
        }

        val preview: MatchEngine.MovePreviewResult = when (active) {
            is ActiveSession.Standard -> {
                val effSeat = if (seatIndex >= 0) seatIndex else active.state.activeSeatIndex
                resolveLoopPreview(active.state, effSeat, play, active.lexicon).second
            }
            is ActiveSession.Duplicate -> DuplicateMatchEngine.previewHumanPlay(active.session, placements, active.lexicon)
            is ActiveSession.Special -> {
                val effSeat = if (seatIndex >= 0) seatIndex else active.session.activeSeatIndex
                if (active.session.activeSeatIndex != effSeat) {
                    MatchEngine.MovePreviewResult.Invalid("Not your turn", code = MatchEngine.InvalidMoveCode.NOT_YOUR_TURN)
                } else {
                    SpecialModesEngine.previewPlay(active.session, placements, active.lexicon)
                }
            }
            is ActiveSession.ItemMode -> {
                val effSeat = if (seatIndex >= 0) seatIndex else WasmStateSerializer.defaultItemModeSeat(active.session)
                ItemModeEngine.previewPlay(active.session, effSeat, placements, active.lexicon, play.blankExchanges)
            }
            is ActiveSession.FreeForAll -> {
                val effSeat = if (seatIndex >= 0) seatIndex else active.session.humanSeatIndex()
                FreeForAllEngine.previewPlayForSeat(active.session, effSeat, placements, active.lexicon, play.blankExchanges)
            }
            is ActiveSession.GrowingBoard -> {
                val effSeat = if (seatIndex >= 0) seatIndex else active.session.activeSeatIndex
                GrowingBoardEngine.previewPlay(active.session, effSeat, placements, active.lexicon, play.blankExchanges)
            }
            is ActiveSession.ClearBag -> ClearBagSolitaireEngine.previewPlay(active.session, placements, active.lexicon)
            is ActiveSession.SpeedBlitz -> SpeedBlitzEngine.previewPlay(active.session, placements, active.lexicon)
            is ActiveSession.DailyPuzzle -> {
                val state = DailyPuzzleEngine.buildPuzzleState(active.spec)
                MatchEngine.previewPlay(state, 0, TurnAction.PlayWords(placements), active.lexicon)
            }
            is ActiveSession.DailyBridge -> DailyBridgeEngine.previewPlay(active.session, placements, active.lexicon)
            is ActiveSession.DailyBoardClear, is ActiveSession.Gridlock, is ActiveSession.RackPractice ->
                MatchEngine.MovePreviewResult.Invalid("Placement preview not applicable in this mode")
        }

        return when (preview) {
            is MatchEngine.MovePreviewResult.Valid -> WasmJson.obj {
                bool("ok", true)
                bool("valid", true)
                int("totalScore", preview.totalScore)
                int("fullRackBonus", preview.fullRackBonusAwarded)
                arr("words") {
                    for (fw in preview.formedWords) {
                        obj {
                            str("word", fw.word)
                            int("score", fw.score)
                            str("axis", fw.axis.name)
                        }
                    }
                }
            }
            is MatchEngine.MovePreviewResult.AmbiguousCyclicLoop -> WasmJson.obj {
                bool("ok", true)
                bool("valid", false)
                str("reason", "Ambiguous wrapped loop")
                int("totalScore", 0)
            }
            is MatchEngine.MovePreviewResult.Invalid -> WasmJson.obj {
                bool("ok", true)
                bool("valid", false)
                str("reason", preview.reason)
                str("code", preview.code.name)
                arr("invalidWords") { for (w in preview.invalidWords) str(w) }
                int("totalScore", 0)
            }
        }
    }

    fun applySeatAction(
        active: ActiveSession,
        seatIndex: Int,
        actionMap: Map<String, String>,
        rng: Random
    ): Result<String?> {
        val type = (actionMap["type"] ?: "").uppercase()
        return try {
            when (active) {
                is ActiveSession.Standard -> {
                    val state = active.state
                    val effSeat = if (seatIndex >= 0) seatIndex else state.activeSeatIndex
                    if (type != "RESIGN" && state.activeSeatIndex != effSeat) {
                        return Result.failure(IllegalStateException("It is not seat $effSeat's turn."))
                    }
                    when (type) {
                        "PLAY" -> {
                            val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                            val exchanges = parseBlankExchangesOrNull(actionMap["blankExchanges"])
                                ?: return Result.failure(IllegalArgumentException("Malformed blank exchanges payload"))
                            val play = TurnAction.PlayWords(placements, blankExchanges = exchanges)
                            val (resolvedAction, preview) = resolveLoopPreview(state, effSeat, play, active.lexicon)
                            if (preview !is MatchEngine.MovePreviewResult.Valid) {
                                val msg = (preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid move"
                                return Result.failure(IllegalArgumentException(msg))
                            }
                            val drawn = drawFromBag(active.bag, placements.size)
                            active.state = MatchEngine.applyPlayWords(state, effSeat, resolvedAction, active.lexicon, drawn)
                            Result.success("Played ${preview.formedWords.joinToString(", ") { it.word }} (+${preview.totalScore})")
                        }
                        "SWAP" -> {
                            if (state.status != MatchStatus.IN_PROGRESS) {
                                return Result.failure(IllegalStateException("Match is already finished"))
                            }
                            if (effSeat in state.resignedSeats) {
                                return Result.failure(IllegalStateException("Resigned player cannot swap tiles"))
                            }
                            val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                            val ids = parsedIds.distinct()
                            val rack = state.racks[effSeat].orEmpty()
                            val toReturn = rack.filter { it.id in ids }
                            if (ids.isEmpty() || toReturn.size != ids.size) return Result.failure(IllegalArgumentException("Invalid tiles to swap"))
                            if (active.bag.size < state.ruleset.minBagSizeForSwap || active.bag.size < ids.size) {
                                return Result.failure(IllegalArgumentException("Not enough tiles in bag to swap"))
                            }
                            val candidateBag = active.bag.toMutableList()
                            val drawn = drawFromBag(candidateBag, ids.size)
                            candidateBag.addAll(toReturn)
                            candidateBag.shuffle(rng)
                            val nextState = MatchEngine.applyTileSwap(state, effSeat, ids, drawn)
                            active.bag.clear()
                            active.bag.addAll(candidateBag)
                            active.state = nextState
                            Result.success("Swapped ${ids.size} tile(s)")
                        }
                        "PASS" -> {
                            active.state = MatchEngine.applyPass(state, effSeat)
                            Result.success("Passed turn")
                        }
                        "CHALLENGE" -> {
                            if (state.status != MatchStatus.IN_PROGRESS) {
                                return Result.failure(IllegalStateException("Match is already finished"))
                            }
                            if (state.pendingChallenge == null) {
                                return Result.failure(IllegalStateException("No pending play to challenge"))
                            }
                            val outcome = MatchEngine.applyChallenge(state, effSeat, active.lexicon)
                            if (outcome.returnedDrawnTilesToBag.isNotEmpty()) {
                                active.bag.addAll(outcome.returnedDrawnTilesToBag)
                                active.bag.shuffle(rng)
                            }
                            active.state = outcome.newState
                            val msg = when {
                                outcome.upheld -> "Challenge upheld! Retracted ${outcome.invalidWords.joinToString(", ")}"
                                state.ruleset.challengePolicy == ChallengePolicy.FIVE_POINT_PENALTY ->
                                    "Challenge failed — all words valid (+5 pts to opponent)"
                                else -> "Challenge failed — all words valid (turn forfeited)"
                            }
                            Result.success(msg)
                        }
                        "RESIGN" -> {
                            active.state = MatchEngine.applyResign(state, effSeat)
                            Result.success("Resigned match")
                        }
                        else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Standard"))
                    }
                }

                is ActiveSession.Duplicate -> when (type) {
                    "PLAY" -> {
                        val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                        val preview = DuplicateMatchEngine.previewHumanPlay(active.session, placements, active.lexicon)
                        if (preview !is MatchEngine.MovePreviewResult.Valid) {
                            return Result.failure(IllegalArgumentException((preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid move"))
                        }
                        val (next, outcome) = DuplicateMatchEngine.resolveRound(active.session, TurnAction.PlayWords(placements), active.lexicon, rng)
                        active.session = next
                        active.lastOutcome = outcome
                        Result.success("Round ${outcome.roundNumber}: You +${outcome.humanScore} vs AI +${outcome.aiScore}")
                    }
                    "PASS" -> {
                        val (next, outcome) = DuplicateMatchEngine.resolveRound(active.session, TurnAction.Pass, active.lexicon, rng)
                        active.session = next
                        active.lastOutcome = outcome
                        Result.success("Round ${outcome.roundNumber}: Passed vs AI +${outcome.aiScore}")
                    }
                    "RESIGN", "FINISH" -> {
                        active.session = active.session.copy(isFinished = true)
                        Result.success("Duplicate session finished")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Duplicate"))
                }

                is ActiveSession.Special -> {
                    val s = active.session
                    val effSeat = if (seatIndex >= 0) seatIndex else s.activeSeatIndex
                    when (type) {
                        "PLAY" -> {
                            if (s.activeSeatIndex != effSeat) return Result.failure(IllegalStateException("Not your turn"))
                            val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                            val preview = SpecialModesEngine.previewPlay(s, placements, active.lexicon)
                            if (preview !is MatchEngine.MovePreviewResult.Valid) {
                                return Result.failure(IllegalArgumentException((preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid move"))
                            }
                            active.session = SpecialModesEngine.applyPlay(s, placements, active.lexicon)
                            Result.success(active.session.lastEventMessage ?: "Played +${preview.totalScore}")
                        }
                        "SWAP" -> {
                            if (s.activeSeatIndex != effSeat) return Result.failure(IllegalStateException("Not your turn"))
                            val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                            val ids = parsedIds.distinct()
                            val next = SpecialModesEngine.applySwap(s, ids)
                            if (next === s) return Result.failure(IllegalArgumentException("Cannot swap selected tiles right now"))
                            active.session = next
                            Result.success(next.lastEventMessage ?: "Swapped ${ids.size} tile(s)")
                        }
                        "PASS" -> {
                            if (s.activeSeatIndex != effSeat) return Result.failure(IllegalStateException("Not your turn"))
                            active.session = SpecialModesEngine.applyPass(s)
                            Result.success(active.session.lastEventMessage ?: "Passed turn")
                        }
                        "DRAFT_PICK" -> {
                            if (s.pendingDraftSeatIndex != effSeat) return Result.failure(IllegalStateException("Not your draft pick"))
                            val tileId = actionMap["tileId"]?.toIntOrNull() ?: return Result.failure(IllegalArgumentException("Missing tileId"))
                            val next = SpecialModesEngine.pickDraftTile(s, tileId)
                            if (next === s) return Result.failure(IllegalArgumentException("Cannot pick selected draft tile"))
                            active.session = next
                            Result.success("Drafted tile")
                        }
                        "DRAFT_AUTO" -> {
                            if (s.pendingDraftSeatIndex != effSeat) return Result.failure(IllegalStateException("Not your draft pick"))
                            val next = SpecialModesEngine.autoPickRemainingDraft(s)
                            if (next === s) return Result.failure(IllegalArgumentException("No draft tiles available to auto-pick"))
                            active.session = next
                            Result.success("Auto-drafted remaining tiles")
                        }
                        "COOP_GIFT" -> {
                            if (s.activeSeatIndex != effSeat) return Result.failure(IllegalStateException("Not your turn"))
                            val tileId = actionMap["tileId"]?.toIntOrNull() ?: return Result.failure(IllegalArgumentException("Missing tileId"))
                            val next = SpecialModesEngine.giftTileToPartner(s, tileId)
                            if (next === s) return Result.failure(IllegalArgumentException("Cannot gift tile right now"))
                            active.session = next
                            Result.success(next.lastEventMessage ?: "Gifted tile to partner")
                        }
                        "RESIGN" -> {
                            active.session = s.copy(matchState = MatchEngine.applyResign(s.matchState, effSeat))
                            Result.success("Resigned match")
                        }
                        else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for ${s.modeKind}"))
                    }
                }

                is ActiveSession.ItemMode -> {
                    val s = active.session
                    val effSeat = if (seatIndex >= 0) seatIndex else WasmStateSerializer.defaultItemModeSeat(s)
                    when (type) {
                        "PLAY" -> {
                            val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                            val exchanges = parseBlankExchangesOrNull(actionMap["blankExchanges"])
                                ?: return Result.failure(IllegalArgumentException("Malformed blank exchanges payload"))
                            val next = ItemModeEngine.applyPlay(s, effSeat, placements, active.lexicon, exchanges, rng)
                                ?: return Result.failure(IllegalArgumentException("Invalid Item Mode play"))
                            active.session = next
                            Result.success(next.recentEvents.lastOrNull()?.message)
                        }
                        "SWAP" -> {
                            val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                            val ids = parsedIds.distinct()
                            val next = ItemModeEngine.applySwap(s, effSeat, ids, rng)
                                ?: return Result.failure(IllegalArgumentException("Cannot swap selected tiles"))
                            active.session = next
                            Result.success(next.recentEvents.lastOrNull()?.message)
                        }
                        "PASS" -> {
                            val next = ItemModeEngine.applyPass(s, effSeat)
                                ?: return Result.failure(IllegalArgumentException("Cannot pass right now"))
                            active.session = next
                            Result.success(next.recentEvents.lastOrNull()?.message)
                        }
                        "FREE_EXCHANGE_BANNED" -> {
                            val next = ItemModeEngine.freeExchangeBannedTiles(s, effSeat, rng)
                                ?: return Result.failure(IllegalArgumentException("No banned tiles to exchange"))
                            active.session = next
                            Result.success(next.recentEvents.lastOrNull()?.message)
                        }
                        "USE_ITEM" -> {
                            val instanceId = actionMap["instanceId"]?.toIntOrNull()
                                ?: return Result.failure(IllegalArgumentException("Missing item instanceId"))
                            val target = parseItemTargetOrNull(actionMap)
                                ?: return Result.failure(IllegalArgumentException("Malformed item target payload"))
                            val next = ItemModeEngine.useItem(s, effSeat, instanceId, target, rng)
                                ?: return Result.failure(IllegalArgumentException("Item could not be activated with that target"))
                            active.session = next
                            Result.success(next.recentEvents.lastOrNull()?.message ?: "Item activated!")
                        }
                        "RESIGN", "FINISH" -> {
                            active.session = ItemModeEngine.finishSession(s, "Match ended by player")
                            Result.success("Match finished")
                        }
                        else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Item Mode"))
                    }
                }

                is ActiveSession.FreeForAll -> {
                    val s = active.session
                    val effSeat = if (seatIndex >= 0) seatIndex else s.humanSeatIndex()
                    when (type) {
                        "PLAY" -> {
                            val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                            val exchanges = parseBlankExchangesOrNull(actionMap["blankExchanges"])
                                ?: return Result.failure(IllegalArgumentException("Malformed blank exchanges payload"))
                            val res = FreeForAllEngine.applyPlayForSeat(s, effSeat, placements, active.lexicon, blankExchanges = exchanges, rng = rng)
                                ?: return Result.failure(IllegalArgumentException("Invalid or colliding real-time play"))
                            active.session = res.session
                            Result.success(res.session.recentEvents.lastOrNull()?.let { "${it.actorName}: ${it.summaryWord} (+${it.scoreDelta})" })
                        }
                        "SWAP" -> {
                            val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                            val ids = parsedIds.distinct()
                            val next = FreeForAllEngine.applySwapForSeat(s, effSeat, ids, rng)
                                ?: return Result.failure(IllegalArgumentException("Swap on cooldown or bag empty"))
                            active.session = next
                            Result.success("Swapped ${ids.size} tile(s)")
                        }
                        "FINISH", "RESIGN" -> {
                            active.session = FreeForAllEngine.finishSession(s, "Match ended")
                            Result.success("Free-for-All finished")
                        }
                        else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Free-for-All"))
                    }
                }

                is ActiveSession.GrowingBoard -> {
                    val s = active.session
                    val effSeat = if (seatIndex >= 0) seatIndex else s.activeSeatIndex
                    when (type) {
                        "PLAY" -> {
                            val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                            val exchanges = parseBlankExchangesOrNull(actionMap["blankExchanges"])
                                ?: return Result.failure(IllegalArgumentException("Malformed blank exchanges payload"))
                            val res = GrowingBoardEngine.applyPlay(s, effSeat, placements, active.lexicon, rng, exchanges)
                                ?: return Result.failure(IllegalArgumentException("Invalid Growing Board play"))
                            active.pendingDecayMs = 0L
                            active.session = res.first
                            Result.success("Played +${res.second.scoreDelta}")
                        }
                        "SWAP" -> {
                            val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                            val ids = parsedIds.distinct()
                            val res = GrowingBoardEngine.applySwap(s, effSeat, ids, active.lexicon, rng)
                                ?: return Result.failure(IllegalArgumentException("Swap not allowed (limit reached or empty bag)"))
                            active.pendingDecayMs = 0L
                            active.session = res.first
                            Result.success("Swapped ${ids.size} tile(s)")
                        }
                        "TOGGLE_SHOW_ALL_RACKS" -> {
                            if (s.mode != GrowingBoardEngine.GrowingBoardMode.COOPERATIVE) {
                                return Result.failure(IllegalArgumentException("Show All Racks is only available in Cooperative mode"))
                            }
                            active.session = s.copy(showAllRacks = !s.showAllRacks)
                            Result.success(if (active.session.showAllRacks) "Showing teammate racks" else "Teammate racks hidden")
                        }
                        "FINISH", "RESIGN" -> {
                            active.pendingDecayMs = 0L
                            active.endedByPlayer = true
                            active.session = s.copy(isFinished = true)
                            Result.success("Growing Board finished")
                        }
                        else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Growing Board"))
                    }
                }

                is ActiveSession.ClearBag -> when (type) {
                    "PLAY" -> {
                        val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                        val preview = ClearBagSolitaireEngine.previewPlay(active.session, placements, active.lexicon)
                        if (preview !is MatchEngine.MovePreviewResult.Valid) {
                            return Result.failure(IllegalArgumentException((preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid play"))
                        }
                        active.session = ClearBagSolitaireEngine.applyPlay(active.session, placements, active.lexicon)
                        Result.success("Played +${preview.totalScore}")
                    }
                    "SWAP" -> {
                        val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                            ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                        val ids = parsedIds.distinct()
                        val next = ClearBagSolitaireEngine.swapTiles(active.session, ids)
                        if (next === active.session) return Result.failure(IllegalArgumentException("No swaps left or bag empty"))
                        active.session = next
                        Result.success("Swapped ${ids.size} tile(s)")
                    }
                    "RESET" -> {
                        active.session = ClearBagSolitaireEngine.retrySameBag(active.session)
                        Result.success("Reset same bag")
                    }
                    "FINISH", "RESIGN" -> {
                        active.session = ClearBagSolitaireEngine.finishEarly(active.session)
                        Result.success("Finished early")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Clear the Bag"))
                }

                is ActiveSession.SpeedBlitz -> when (type) {
                    "PLAY" -> {
                        val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                        val preview = SpeedBlitzEngine.previewPlay(active.session, placements, active.lexicon)
                        if (preview !is MatchEngine.MovePreviewResult.Valid) {
                            return Result.failure(IllegalArgumentException((preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid play"))
                        }
                        active.session = SpeedBlitzEngine.applyPlay(active.session, placements, active.lexicon)
                        Result.success("+${preview.totalScore} pts (+${active.session.lastBonusSeconds}s)")
                    }
                    "BLITZ_DUMP", "SWAP" -> {
                        val next = SpeedBlitzEngine.dumpRack(active.session)
                        if (next === active.session) {
                            return Result.failure(IllegalArgumentException("Cannot dump rack right now"))
                        }
                        active.session = next
                        Result.success("Dumped rack (-8s)")
                    }
                    "BLITZ_PAUSE" -> {
                        val next = SpeedBlitzEngine.togglePause(active.session)
                        if (next === active.session) {
                            return Result.failure(IllegalArgumentException("Cannot pause finished Speed Blitz session"))
                        }
                        active.session = next
                        Result.success(if (active.session.isPaused) "Paused" else "Resumed")
                    }
                    "FINISH", "RESIGN" -> {
                        active.endedByPlayer = true
                        active.session = SpeedBlitzEngine.finishEarly(active.session)
                        Result.success("Speed Blitz ended")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Speed Blitz"))
                }

                is ActiveSession.DailyPuzzle -> when (type) {
                    "PLAY" -> {
                        val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                        val res = DailyPuzzleEngine.evaluateAttempt(active.spec, placements, active.lexicon)
                        active.lastAttempt = res
                        if (!res.isValid) return Result.failure(IllegalArgumentException(res.invalidReason ?: "Invalid puzzle play"))
                        Result.success("Scored ${res.score}/${active.spec.optimalScore} (${res.starsEarned}★)")
                    }
                    "PUZZLE_REVEAL" -> {
                        active.revealed = true
                        Result.success("Revealed optimal play (${active.spec.optimalScore} pts)")
                    }
                    "RESET" -> {
                        active.lastAttempt = null
                        active.revealed = false
                        Result.success("Puzzle reset")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Daily Puzzle"))
                }

                is ActiveSession.DailyBoardClear -> when (type) {
                    "PEEL", "PLAY" -> {
                        val coords = parseCoordsOrNull(actionMap["coords"] ?: actionMap["placements"] ?: "[]")?.toSet()
                            ?: return Result.failure(IllegalArgumentException("Malformed coordinates payload"))
                        val preview = DailyBoardClearEngine.evaluateRemoval(active.session, coords, active.lexicon)
                        if (preview !is DailyBoardClearEngine.PeelPreview.Valid) {
                            return Result.failure(IllegalArgumentException((preview as? DailyBoardClearEngine.PeelPreview.Invalid)?.reason ?: "Invalid peel"))
                        }
                        active.session = DailyBoardClearEngine.applyRemoval(active.session, coords, active.lexicon)
                        Result.success("Peeled ${preview.removedWord} (+${preview.scoreDelta})")
                    }
                    "UNDO" -> {
                        active.session = DailyBoardClearEngine.undoLastRemoval(active.session)
                        Result.success("Undid last peel")
                    }
                    "RESET" -> {
                        active.session = DailyBoardClearEngine.resetSession(active.session)
                        Result.success("Board reset")
                    }
                    "FINISH", "RESIGN" -> {
                        active.session = DailyBoardClearEngine.submitSession(active.session)
                        Result.success("Submitted Board Clear")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Board Clear"))
                }

                is ActiveSession.DailyBridge -> when (type) {
                    "PLAY" -> {
                        val placements = parsePlacementsOrNull(actionMap["placements"] ?: "[]")
                                ?: return Result.failure(IllegalArgumentException("Malformed placements payload"))
                        val preview = DailyBridgeEngine.previewPlay(active.session, placements, active.lexicon)
                        if (preview !is MatchEngine.MovePreviewResult.Valid) {
                            return Result.failure(IllegalArgumentException((preview as? MatchEngine.MovePreviewResult.Invalid)?.reason ?: "Invalid bridge play"))
                        }
                        active.session = DailyBridgeEngine.applyPlay(active.session, placements, active.lexicon)
                        Result.success(if (active.session.isConnected) "Bridge Connected! +${active.session.connectionBonusAwarded} bonus" else "Played +${preview.totalScore}")
                    }
                    "SWAP" -> {
                        val parsedIds = WasmJson.parseIntArrayOrNull(actionMap["tileIds"] ?: "[]")
                            ?: return Result.failure(IllegalArgumentException("Malformed tileIds payload"))
                        val ids = parsedIds.distinct()
                        val next = DailyBridgeEngine.swapTiles(active.session, ids)
                        if (next === active.session) return Result.failure(IllegalArgumentException("No swaps left or pool empty"))
                        active.session = next
                        Result.success("Swapped ${ids.size} tile(s)")
                    }
                    "RESET" -> {
                        active.session = DailyBridgeEngine.resetSession(active.session)
                        Result.success("Bridge reset")
                    }
                    "FINISH", "RESIGN" -> {
                        active.session = DailyBridgeEngine.giveUp(active.session)
                        Result.success("Bridge finished")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Daily Bridge"))
                }

                is ActiveSession.Gridlock -> when (type) {
                    "GRIDLOCK_SHIFT" -> {
                        val axis = if (actionMap["axis"]?.uppercase() == "COLUMN") GridlockEngine.ShiftAxis.COLUMN else GridlockEngine.ShiftAxis.ROW
                        val index = actionMap["index"]?.toIntOrNull() ?: return Result.failure(IllegalArgumentException("Missing index"))
                        val delta = actionMap["delta"]?.toIntOrNull() ?: return Result.failure(IllegalArgumentException("Missing delta"))
                        val next = GridlockEngine.applyShift(active.session, axis, index, delta, active.lexicon)
                        if (next === active.session) {
                            return Result.failure(IllegalArgumentException("Shift had no effect or is not allowed"))
                        }
                        active.session = next
                        Result.success("Shifted ${axis.name.lowercase()} ${index + 1}")
                    }
                    "UNDO" -> {
                        active.session = GridlockEngine.undoLastShift(active.session, active.lexicon)
                        Result.success("Undid last shift")
                    }
                    "RESET" -> {
                        active.session = GridlockEngine.resetSession(active.session)
                        Result.success("Gridlock reset")
                    }
                    "FINISH", "RESIGN" -> {
                        active.session = GridlockEngine.submitSession(active.session)
                        Result.success("Submitted Gridlock (${active.session.currentEvaluation.totalScore} pts)")
                    }
                    else -> Result.failure(IllegalArgumentException("Unsupported action '$type' for Gridlock"))
                }

                is ActiveSession.RackPractice -> handleRackPracticeAction(active, type, actionMap, rng)
            }
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    private fun handleRackPracticeAction(
        active: ActiveSession.RackPractice,
        type: String,
        actionMap: Map<String, String>,
        rng: Random
    ): Result<String?> {
        val profile = LanguageRegistry.get(active.languageCode)
        return when (type) {
            "PRACTICE_GUESS" -> {
                val ch = active.challenge ?: return Result.failure(IllegalStateException("No active rack challenge"))
                val word = actionMap["word"] ?: ""
                val eval = RackPracticeEngine.evaluateGuess(ch, word, profile, active.lexicon)
                if (!eval.isValid) {
                    val reason = when (eval.rejectReason) {
                        RackPracticeEngine.GuessRejectReason.CANNOT_FORM_FROM_RACK -> "Cannot form '${eval.normalizedWord}' from rack tiles"
                        RackPracticeEngine.GuessRejectReason.NOT_IN_LEXICON -> "'${eval.normalizedWord}' is not in dictionary"
                        else -> "Enter at least 2 letters"
                    }
                    active.lastFeedback = reason
                    return Result.failure(IllegalArgumentException(reason))
                }
                if (active.foundWords.any { it.word == eval.normalizedWord }) {
                    active.lastFeedback = "Already found ${eval.normalizedWord}!"
                    return Result.success(active.lastFeedback)
                }
                val entry = RackPracticeEngine.ScoredPracticeWord(
                    word = eval.normalizedWord,
                    score = eval.score,
                    isBingo = eval.isBingo,
                    isPalindrome = eval.isPalindrome,
                    reverseWord = eval.reverseWord
                )
                active.foundWords.add(0, entry)
                active.lastFeedback = buildString {
                    append("${entry.word} +${entry.score}")
                    if (entry.isBingo) append(" ★ BINGO!")
                    if (eval.isBestPossible) append(" • Best possible!")
                }
                Result.success(active.lastFeedback)
            }
            "PRACTICE_REVEAL" -> {
                active.revealed = true
                active.lastFeedback = "Revealed top words"
                Result.success(active.lastFeedback)
            }
            "PRACTICE_NEXT" -> {
                val sub = actionMap["subMode"]?.uppercase() ?: active.subMode
                active.subMode = sub
                actionMap["practiceMode"]?.uppercase()?.let { pm ->
                    RackPracticeEngine.PracticeMode.entries.firstOrNull { it.name == pm }?.let { active.practiceMode = it }
                }
                actionMap["rackSize"]?.toIntOrNull()?.let { active.rackSize = it.coerceIn(5, 9) }
                actionMap["includeBlank"]?.toBooleanStrictOrNull()?.let { active.includeBlank = it }
                active.foundWords.clear()
                active.revealed = false
                active.lastFeedback = null
                active.hookGuessed = emptySet()
                active.hookChecked = false
                active.leaveChosenIndex = null
                when (sub) {
                    "RACK" -> {
                        val generated = RackPracticeEngine.generateChallenge(
                            active.lexicon, profile.distribution, active.rackSize, rng, active.practiceMode, active.includeBlank
                        )
                        active.challenge = generated
                        if (generated.isUnavailable) {
                            val msg = "Not enough words in the active dictionary to generate a Rack Practice drill."
                            active.lastFeedback = msg
                            return Result.failure(IllegalStateException(msg))
                        }
                    }
                    "HOOK" -> {
                        val generated = RackPracticeEngine.generateHookDrill(active.lexicon, rng)
                        active.hookDrill = generated
                        if (generated == null) {
                            val msg = "Not enough words in the active dictionary to generate a Hook Drill."
                            active.lastFeedback = msg
                            return Result.failure(IllegalStateException(msg))
                        }
                    }
                    "LEAVE" -> {
                        val generated = RackPracticeEngine.generateLeaveCoachQuiz(
                            active.lexicon, profile.distribution, englishValues = active.languageCode == "en", rng = rng
                        )
                        active.leaveQuiz = generated
                        if (generated == null) {
                            val msg = "Not enough words in the active dictionary to generate a Leave Coach quiz."
                            active.lastFeedback = msg
                            return Result.failure(IllegalStateException(msg))
                        }
                    }
                    "DECK" -> {
                        val dk = RackPracticeEngine.CuratedDeckKind.entries.firstOrNull {
                            it.name == actionMap["deckKind"]?.uppercase()
                        } ?: active.deckKind
                        active.deckKind = dk
                        active.deckWords = RackPracticeEngine.buildCuratedDeck(active.lexicon, dk)
                    }
                }
                Result.success("Generated new drill")
            }
            "PRACTICE_HOOK" -> {
                val hd = active.hookDrill ?: return Result.failure(IllegalStateException("No active hook drill"))
                val letters = WasmJson.parseStringArray(actionMap["letters"] ?: "[]").map { it.uppercase() }.toSet()
                active.hookGuessed = letters
                active.hookChecked = true
                val hits = letters.intersect(hd.validHooks).size
                val misses = letters.minus(hd.validHooks).size
                active.lastFeedback = "Matched $hits/${hd.validHooks.size} hooks ($misses wrong)"
                Result.success(active.lastFeedback)
            }
            "PRACTICE_LEAVE" -> {
                val lq = active.leaveQuiz ?: return Result.failure(IllegalStateException("No active leave quiz"))
                val idx = actionMap["optionIndex"]?.toIntOrNull() ?: return Result.failure(IllegalArgumentException("Missing optionIndex"))
                if (idx !in lq.options.indices) return Result.failure(IllegalArgumentException("Invalid option"))
                active.leaveChosenIndex = idx
                val correct = idx == lq.bestOptionIndex
                active.lastFeedback = if (correct) "Optimal leave choice!" else "Best was ${lq.options[lq.bestOptionIndex].word}"
                Result.success(active.lastFeedback)
            }
            else -> Result.failure(IllegalArgumentException("Unsupported practice action '$type'"))
        }
    }

    fun computeAiTurn(active: ActiveSession, budgetMs: Int, rng: Random): String {
        val clampedBudget = budgetMs.coerceIn(250, 4_000).toLong()
        return when (active) {
            is ActiveSession.Special -> {
                val s = active.session
                if (s.isFinished) return errorJson("Match is already finished")
                val speaker = s.activeSeat.displayName
                val next = SpecialModesEngine.applyAiTurn(s, active.lexicon, rng)
                active.session = next
                val lastTurn = next.matchState.turnHistory.lastOrNull()
                val tookNewTurn = next.matchState.turnHistory.size > s.matchState.turnHistory.size
                WasmJson.obj {
                    bool("ok", true)
                    str("decisionKind", "PLAY")
                    str("speaker", speaker)
                    recordedDecisions(active)
                    int("appliedSeatIndex", s.activeSeatIndex)
                    if (tookNewTurn && lastTurn != null) {
                        raw("appliedAction", serializeTurnAction(lastTurn.action))
                    }
                    int("score", lastTurn?.scoreDelta ?: 0)
                    arr("words") { for (fw in lastTurn?.formedWords.orEmpty()) str(fw.word) }
                    str("rationale", next.lastEventMessage ?: "")
                    raw("state", WasmStateSerializer.serialize(active))
                }
            }
            is ActiveSession.ItemMode -> {
                val s = active.session
                if (s.isFinished) return errorJson("Match is already finished")
                val seat = s.activeSeat()
                if (seat.kind != PlayerKind.AI) return errorJson("Active seat is not controlled by AI")
                val next = ItemModeEngine.applyAiTurn(s, seat.seatIndex, active.lexicon, rng, clampedBudget)
                active.session = next
                val lastTurn = next.turnHistory.lastOrNull()
                WasmJson.obj {
                    bool("ok", true)
                    str("decisionKind", "PLAY")
                    str("speaker", seat.displayName)
                    recordedDecisions(active)
                    int("appliedSeatIndex", seat.seatIndex)
                    int("score", lastTurn?.scoreDelta ?: 0)
                    arr("words") { for (fw in lastTurn?.formedWords.orEmpty()) str(fw.word) }
                    str("rationale", next.recentEvents.lastOrNull()?.message ?: "")
                    raw("state", WasmStateSerializer.serialize(active))
                }
            }
            is ActiveSession.GrowingBoard -> {
                val s = active.session
                if (s.isFinished) return errorJson("Match is already finished")
                val seat = s.activeSeat()
                if (seat.kind != PlayerKind.AI) return errorJson("Active seat is not controlled by AI")
                val next = GrowingBoardEngine.applyAiTurn(s, seat.seatIndex, active.lexicon, rng, clampedBudget)
                active.pendingDecayMs = 0L
                active.session = next
                val lastTurn = next.sharedSlot().turnHistory.lastOrNull()
                val tookNewTurn = next.sharedSlot().turnHistory.size > s.sharedSlot().turnHistory.size
                WasmJson.obj {
                    bool("ok", true)
                    str("decisionKind", "PLAY")
                    str("speaker", seat.displayName)
                    recordedDecisions(active)
                    int("appliedSeatIndex", seat.seatIndex)
                    if (tookNewTurn && lastTurn != null) {
                        raw("appliedAction", serializeTurnAction(lastTurn.action))
                    }
                    int("score", lastTurn?.scoreDelta ?: 0)
                    arr("words") { for (fw in lastTurn?.formedWords.orEmpty()) str(fw.word) }
                    str("rationale", "")
                    raw("state", WasmStateSerializer.serialize(active))
                }
            }
            else -> errorJson("AI turn stepping is not used in this mode")
        }
    }

    fun tickSession(active: ActiveSession, deltaMs: Int, rng: Random): String {
        val changed = advanceClock(active, deltaMs, rng)
        return WasmJson.obj {
            bool("ok", true)
            bool("changed", changed)
            recordedDecisions(active)
            raw("state", WasmStateSerializer.serialize(active))
        }
    }

    /** Advances timed modes by [deltaMs]; returns whether the session changed. */
    fun advanceClock(active: ActiveSession, deltaMs: Int, rng: Random): Boolean {
        val dt = deltaMs.coerceIn(50, 5_000).toLong()
        var changed = false
        when (active) {
            is ActiveSession.Standard -> {
                val s = active.state
                if (s.status == MatchStatus.IN_PROGRESS && s.ruleset.matchClock.mode != MatchClockMode.NONE) {
                    val next = MatchEngine.tickClock(s, dt)
                    changed = next !== s
                    active.state = next
                }
            }
            is ActiveSession.FreeForAll -> {
                if (!active.session.isFinished) {
                    val res = FreeForAllEngine.tick(active.session, dt, active.lexicon, rng)
                    changed = res.session !== active.session
                    active.session = res.session
                }
            }
            is ActiveSession.SpeedBlitz -> {
                if (!active.session.isFinished && !active.session.isPaused) {
                    val next = SpeedBlitzEngine.tick(active.session, dt)
                    changed = next !== active.session
                    active.session = next
                }
            }
            is ActiveSession.ItemMode -> {
                if (active.session.isFrenzyActive) {
                    val res = ItemModeEngine.tickFrenzy(active.session, dt, active.lexicon, rng)
                    changed = res.session !== active.session
                    active.session = res.session
                }
            }
            is ActiveSession.GrowingBoard -> {
                if (active.session.hardModeDecay && !active.session.isFinished) {
                    active.pendingDecayMs += dt
                    val secs = (active.pendingDecayMs / 1000L).toInt()
                    if (secs >= 1) {
                        active.pendingDecayMs -= secs * 1000L
                        val next = GrowingBoardEngine.tickDecayTimer(active.session, active.lexicon, secs)
                        changed = next !== active.session
                        active.session = next
                    }
                } else {
                    active.pendingDecayMs = 0L
                }
            }
            else -> Unit
        }
        return changed
    }

    /** Adds the AI actions decided during this call, which a saved match needs to replay exactly. */
    fun WasmJson.ObjBuilder.recordedDecisions(active: ActiveSession) {
        val actions = active.sessionRng.drainRecorded()
        if (actions.isEmpty()) return
        arr("decisions") { for (a in actions) raw(serializeTurnAction(a)) }
    }

    fun parseTurnActionsOrNull(json: String): List<TurnAction>? {
        val objects = WasmJson.parseObjectArrayOrNull(json) ?: return null
        return objects.map { m ->
            when (m["type"]) {
                "PLAY" -> TurnAction.PlayWords(
                    placements = parsePlacementsOrNull(m["placements"] ?: "[]") ?: return null,
                    chosenLoopStarts = (WasmJson.parseObjectArrayOrNull(m["loopStarts"] ?: "[]") ?: return null)
                        .associate { (it["span"] ?: return null) to (it["start"]?.toIntOrNull() ?: return null) },
                    blankExchanges = parseBlankExchangesOrNull(m["blankExchanges"]) ?: return null
                )
                "SWAP" -> TurnAction.TileSwap(WasmJson.parseIntArrayOrNull(m["tileIds"] ?: "[]") ?: return null)
                "PASS" -> TurnAction.Pass
                "RESIGN" -> TurnAction.Resign
                else -> return null
            }
        }
    }

    fun suggestHint(active: ActiveSession, seatIndex: Int, budgetMs: Int, rng: Random): String {
        val synState: MatchState = when (active) {
            is ActiveSession.Standard -> active.state
            is ActiveSession.Duplicate -> DuplicateMatchEngine.asSyntheticMatchState(active.session)
            is ActiveSession.Special -> active.session.matchState
            is ActiveSession.ItemMode -> ItemModeEngine.asSyntheticMatchStateForAi(
                active.session,
                if (seatIndex >= 0) seatIndex else WasmStateSerializer.defaultItemModeSeat(active.session)
            )
            is ActiveSession.FreeForAll -> FreeForAllEngine.asSyntheticMatchState(
                active.session,
                if (seatIndex >= 0) seatIndex else active.session.humanSeatIndex()
            )
            is ActiveSession.GrowingBoard -> GrowingBoardEngine.asSyntheticMatchState(
                active.session,
                if (seatIndex >= 0) seatIndex else active.session.activeSeatIndex
            )
            is ActiveSession.ClearBag -> active.session.matchState
            is ActiveSession.SpeedBlitz -> active.session.matchState
            is ActiveSession.DailyBridge -> active.session.matchState
            else -> return errorJson("Hints are not available in this mode")
        }
        if (synState.status != MatchStatus.IN_PROGRESS) return errorJson("Match is finished")
        val effSeat = if (seatIndex >= 0 && synState.racks.containsKey(seatIndex)) seatIndex else synState.activeSeatIndex
        val bannedLetters = (active as? ActiveSession.ItemMode)?.session?.bannedLetters.orEmpty()
        val activeSymbols = LanguageRegistry.resolveTileDistribution(synState.ruleset).nonBlankSymbols
            .filterNot { it.uppercase() in bannedLetters }
        val decision = AiPlayerEngine.decide(
            state = synState,
            seatIndex = effSeat,
            lexicon = active.lexicon,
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
            arr("words") { for (w in candidate?.words.orEmpty()) str(w) }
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
            blankExchanges(play.blankExchanges)
        }
    }

    /** Whose rack the page shows when it names no seat, or null in modes without a rack to sort. */
    fun defaultRackSeat(active: ActiveSession): Int? = when (active) {
        is ActiveSession.Standard -> active.state.activeSeatIndex
        is ActiveSession.Special -> active.session.activeSeatIndex
        is ActiveSession.ItemMode -> WasmStateSerializer.defaultItemModeSeat(active.session)
        is ActiveSession.FreeForAll -> active.session.humanSeatIndex()
        is ActiveSession.GrowingBoard -> active.session.activeSeatIndex
        is ActiveSession.Duplicate, is ActiveSession.ClearBag,
        is ActiveSession.SpeedBlitz, is ActiveSession.DailyBridge -> 0
        else -> null
    }

    fun rackOf(active: ActiveSession, seat: Int): List<Tile>? = when (active) {
        is ActiveSession.Standard -> active.state.racks[seat]
        is ActiveSession.Duplicate -> active.session.sharedRack
        is ActiveSession.Special -> active.session.matchState.racks[seat]
        is ActiveSession.ItemMode -> active.session.racks[seat]
        is ActiveSession.FreeForAll -> active.session.racks[seat]
        is ActiveSession.GrowingBoard -> active.session.racks[seat]
        is ActiveSession.ClearBag -> active.session.matchState.racks[seat]
        is ActiveSession.SpeedBlitz -> active.session.matchState.racks[seat]
        is ActiveSession.DailyBridge -> active.session.matchState.racks[seat]
        else -> null
    }

    /** Puts [rack], the same tiles in another order, in front of [seat]. */
    fun setRack(active: ActiveSession, seat: Int, rack: List<Tile>) {
        fun MatchState.withRack() = copy(racks = racks + (seat to rack))
        when (active) {
            is ActiveSession.Standard -> active.state = active.state.withRack()
            is ActiveSession.Duplicate -> active.session = active.session.copy(sharedRack = rack)
            is ActiveSession.Special -> active.session = active.session.copy(matchState = active.session.matchState.withRack())
            is ActiveSession.ItemMode -> active.session = active.session.copy(racks = active.session.racks + (seat to rack))
            is ActiveSession.FreeForAll -> active.session = active.session.copy(racks = active.session.racks + (seat to rack))
            is ActiveSession.GrowingBoard -> active.session = active.session.copy(racks = active.session.racks + (seat to rack))
            is ActiveSession.ClearBag -> active.session = active.session.copy(matchState = active.session.matchState.withRack())
            is ActiveSession.SpeedBlitz -> active.session = active.session.copy(matchState = active.session.matchState.withRack())
            is ActiveSession.DailyBridge -> active.session = active.session.copy(matchState = active.session.matchState.withRack())
            else -> Unit
        }
    }

    private fun WasmJson.ObjBuilder.blankExchanges(exchanges: List<BlankExchange>) {
        arr("blankExchanges") {
            for (ex in exchanges) {
                obj {
                    int("x", ex.boardCoord.x)
                    int("y", ex.boardCoord.y)
                    int("tileId", ex.rackTileId)
                }
            }
        }
    }

    /** The blanks a play takes off the board, each for the matching letter tile put in its place. */
    fun parseBlankExchangesOrNull(json: String?): List<BlankExchange>? {
        val objects = WasmJson.parseObjectArrayOrNull(json ?: "[]") ?: return null
        return objects.map {
            BlankExchange(
                boardCoord = Coord(it["x"]?.toIntOrNull() ?: return null, it["y"]?.toIntOrNull() ?: return null),
                rackTileId = it["tileId"]?.toIntOrNull() ?: return null
            )
        }
    }

    fun parsePlayOrNull(playJson: String): TurnAction.PlayWords? {
        val fields = WasmJson.parseFlatObjectOrNull(playJson)
            ?: return parsePlacementsOrNull(playJson)?.let { TurnAction.PlayWords(it) }
        return TurnAction.PlayWords(
            placements = parsePlacementsOrNull(fields["placements"] ?: "[]") ?: return null,
            blankExchanges = parseBlankExchangesOrNull(fields["blankExchanges"]) ?: return null
        )
    }

    fun parsePlacementsOrNull(placementsJson: String): List<TilePlacementInput>? {
        val objects = WasmJson.parseObjectArrayOrNull(placementsJson) ?: return null
        val out = ArrayList<TilePlacementInput>(objects.size)
        for (m in objects) {
            val x = m["x"]?.toIntOrNull() ?: return null
            val y = m["y"]?.toIntOrNull() ?: return null
            val tileId = m["tileId"]?.toIntOrNull() ?: return null
            val blank = m["blank"]?.takeIf { it.isNotBlank() }
            out.add(TilePlacementInput(coord = Coord(x, y), tileId = tileId, assignedBlankSymbol = blank))
        }
        return out
    }

    fun parsePlacements(placementsJson: String): List<TilePlacementInput> =
        parsePlacementsOrNull(placementsJson) ?: emptyList()

    fun parseCoordsOrNull(json: String): List<Coord>? {
        val objects = WasmJson.parseObjectArrayOrNull(json) ?: return null
        val out = ArrayList<Coord>(objects.size)
        for (m in objects) {
            val x = m["x"]?.toIntOrNull() ?: return null
            val y = m["y"]?.toIntOrNull() ?: return null
            out.add(Coord(x, y))
        }
        return out
    }

    fun parseCoords(json: String): List<Coord> =
        parseCoordsOrNull(json) ?: emptyList()

    private fun parseItemTargetOrNull(m: Map<String, String>): ItemModeEngine.ItemTarget? {
        return when ((m["targetKind"] ?: "NONE").uppercase()) {
            "SEAT", "OPPONENT_SEAT", "ANY_SEAT" ->
                ItemModeEngine.ItemTarget.Seat(m["targetSeat"]?.toIntOrNull() ?: 0)
            "LETTER", "LETTER_TO_BAN", "BANNED_LETTER_TO_UNBAN" ->
                ItemModeEngine.ItemTarget.Letter((m["targetLetter"] ?: "").trim().uppercase())
            "RACK_TILE" ->
                ItemModeEngine.ItemTarget.RackTile(m["targetTileId"]?.toIntOrNull() ?: -1)
            "RACK_TILES", "RACK_TILES_MULTI" -> {
                val ids = WasmJson.parseIntArrayOrNull(m["targetTileIds"] ?: "[]") ?: return null
                ItemModeEngine.ItemTarget.RackTiles(ids)
            }
            "VOWEL_OR_CONSONANT", "DRAFT_PREFERENCE" ->
                ItemModeEngine.ItemTarget.DraftPreference(m["wantVowels"]?.toBooleanStrictOrNull() ?: true)
            "BOARD_COORD", "HOTSPOT_COORD", "CAGED_COORD" ->
                ItemModeEngine.ItemTarget.BoardCoord(Coord(m["x"]?.toIntOrNull() ?: 0, m["y"]?.toIntOrNull() ?: 0))
            "BOARD_WORD" -> {
                val coords = parseCoordsOrNull(m["coords"] ?: "[]") ?: return null
                ItemModeEngine.ItemTarget.BoardWord(coords)
            }
            else -> ItemModeEngine.ItemTarget.None
        }
    }

    fun resolveLoopPreview(
        state: MatchState,
        seatIndex: Int,
        action: TurnAction.PlayWords,
        lexicon: CompositeLexicon
    ): Pair<TurnAction.PlayWords, MatchEngine.MovePreviewResult> {
        var cur = action
        var preview = MatchEngine.previewPlay(state, seatIndex, cur, lexicon)
        repeat(4) {
            val amb = preview as? MatchEngine.MovePreviewResult.AmbiguousCyclicLoop ?: return cur to preview
            val pick = amb.validRotations.minByOrNull { lexicon.wordRank(it.word) }
                ?: amb.validRotations.firstOrNull()
                ?: return cur to preview
            cur = cur.copy(chosenLoopStarts = cur.chosenLoopStarts + (amb.spanKey to pick.rotationStart))
            preview = MatchEngine.previewPlay(state, seatIndex, cur, lexicon)
        }
        return cur to preview
    }

    fun drawFromBag(bag: MutableList<Tile>, count: Int): List<Tile> {
        val n = minOf(count, bag.size)
        if (n <= 0) return emptyList()
        val drawn = ArrayList<Tile>(n)
        repeat(n) { drawn.add(bag.removeAt(bag.lastIndex)) }
        return drawn
    }

    fun serializeTurnAction(action: TurnAction): String = when (action) {
        is TurnAction.PlayWords -> WasmJson.obj {
            str("type", "PLAY")
            arr("placements") {
                for (p in action.placements) {
                    obj {
                        int("x", p.coord.x)
                        int("y", p.coord.y)
                        int("tileId", p.tileId)
                        str("blank", p.assignedBlankSymbol ?: "")
                    }
                }
            }
            if (action.chosenLoopStarts.isNotEmpty()) {
                arr("loopStarts") {
                    for ((span, start) in action.chosenLoopStarts) obj { str("span", span); int("start", start) }
                }
            }
            if (action.blankExchanges.isNotEmpty()) blankExchanges(action.blankExchanges)
        }
        is TurnAction.TileSwap -> WasmJson.obj {
            str("type", "SWAP")
            arr("tileIds") { for (id in action.tileIds) int(id) }
        }
        is TurnAction.Pass -> WasmJson.obj { str("type", "PASS") }
        is TurnAction.Resign -> WasmJson.obj { str("type", "RESIGN") }
    }

    private fun errorJson(message: String): String = WasmJson.obj {
        bool("ok", false)
        str("error", message)
    }
}
