package com.competitivewords.web

import com.competitivewords.core.ai.AiCommentaryEngine
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.ai.AiPlayerEngine
import com.competitivewords.core.engine.*
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.lexicon.LexiconTextParser
import com.competitivewords.core.lexicon.SingleLexicon
import com.competitivewords.core.model.*
import com.competitivewords.core.platform.CorePlatform
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.ui.BoardPaletteTokens
import kotlin.random.Random

/**
 * Stateful WebAssembly controller bridging ALL `:core` game mode engines, 12-level AI,
 * and host-authoritative multiplayer state sanitization to the browser UI.
 */
internal object WasmGameController {

    private val loadedLexicons = LinkedHashMap<String, SingleLexicon>()
    private var activeSession: ActiveSession? = null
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
            str("todayIsoDate", CorePlatform.todayIsoDate())
            str("defaultModeId", GameCatalog.MODE_ID_STANDARD)
            arr("modeCategories") {
                for (cat in GameCatalog.modeCategories) {
                    obj {
                        str("id", cat.id)
                        str("title", cat.title)
                    }
                }
            }
            arr("modes") {
                for (m in GameCatalog.modes) {
                    obj {
                        str("id", m.id)
                        str("categoryId", m.categoryId)
                        str("title", m.title)
                        str("shortTitle", m.shortTitle)
                        str("description", m.description)
                        str("welcomeMessage", m.welcomeMessage)
                        bool("supportsMultiplayer", m.supportsMultiplayer)
                        bool("isSoloOnly", m.isSoloOnly)
                        bool("usesPresets", m.usesPresets)
                        bool("usesBoardSize", m.usesBoardSize)
                        bool("usesCoopTarget", m.usesCoopTarget)
                        bool("usesGrowingDecay", m.usesGrowingDecay)
                        bool("usesThemeOptions", m.usesThemeOptions)
                        bool("usesGridlockSize", m.usesGridlockSize)
                        bool("usesPracticeOptions", m.usesPracticeOptions)
                        bool("usesLanguage", m.usesLanguage)
                        bool("alwaysNeedsAi", m.alwaysNeedsAi)
                        bool("supportsAiStyle", m.supportsAiStyle)
                        bool("isInDevelopment", m.isInDevelopment)
                    }
                }
            }
            arr("items") {
                for (meta in GameCatalog.allItemsMetadata) {
                    val t = meta.type
                    obj {
                        str("id", t.id)
                        str("type", t.name)
                        str("name", meta.name)
                        str("description", meta.description)
                        str("glyph", t.badgeGlyph)
                        str("rarity", t.rarity.name)
                        str("targetKind", t.targetKind.name)
                    }
                }
            }
            arr("presets") {
                for (preset in RulesetPresets.allPresets()) {
                    val r = preset.ruleset
                    obj {
                        str("id", preset.id.name)
                        str("name", GameCatalog.presetTitle(preset.id))
                        int("width", r.boardWidth)
                        int("height", r.boardHeight)
                        bool("wrapH", r.topology.wrapHorizontal)
                        bool("wrapV", r.topology.wrapVertical)
                        bool("shifty", r.isShiftyMode)
                        int("shiftyIntervalTurns", r.shiftyIntervalTurns)
                        bool("shiftyLineShiftsEnabled", r.shiftyLineShiftsEnabled)
                        bool("shiftyRingRotationEnabled", r.shiftyRingRotationEnabled)
                        bool("shiftyRingCenterOnly", r.shiftyRingCenterOnly)
                        bool("fourWay", r.hasOppositeDirections)
                        bool("allowReverseH", r.allowReverseHorizontal)
                        bool("allowReverseV", r.allowReverseVertical)
                        bool("bidirectional", r.isBidirectionalDoubleEffective())
                        bool("doubleBidirectionalWords", r.doubleBidirectionalWords)
                        bool("triplePalindromeWords", r.triplePalindromeWords)
                        bool("allowStealBlank", r.allowStealBlank)
                        bool("mysteryBonusSquares", r.mysteryBonusSquares)
                        int("handicapBlankDeficit", r.handicapBlankDeficit)
                        str("bonusKind", r.bonusLayout.kind.name)
                        str("geometricPattern", r.bonusLayout.geometricPattern.name)
                        long("seed", r.bonusLayout.seed)
                        double("dlRatio", r.bonusLayout.density.doubleLetterRatio)
                        double("tlRatio", r.bonusLayout.density.tripleLetterRatio)
                        double("dwRatio", r.bonusLayout.density.doubleWordRatio)
                        double("twRatio", r.bonusLayout.density.tripleWordRatio)
                        bool("autoScaleTileBag", r.autoScaleTileBag)
                        int("targetTileBagSize", r.targetTileBagSize)
                        int("minBagSizeForSwap", r.minBagSizeForSwap)
                        bool("freePlayHonorRules", r.freePlayHonorRules)
                        str("challengePolicy", r.challengePolicy.name)
                        bool("overrideLock", r.overrideLock)
                        str("clockMode", r.matchClock.mode.name)
                        int("perTurnSeconds", r.matchClock.perTurnSeconds)
                        int("chessTotalSeconds", r.matchClock.chessTotalSeconds)
                        str("overtimePolicy", r.matchClock.overtimePolicy.name)
                        bool("disconnected", false)
                        int("rackSize", r.rackSize)
                        int("fullRackBonus", r.fullRackBonus)
                        bool("splitDigraphsInMixedLanguage", r.splitDigraphsInMixedLanguage)
                        str("language", r.languageCodes.firstOrNull() ?: "en")
                        arr("languageCodes") {
                            for (code in r.languageCodes) str(code)
                        }
                    }
                }
            }
            arr("languages") {
                for (profile in LanguageRegistry.ALL_LANGUAGES.values) {
                    obj {
                        str("code", profile.code)
                        str("displayName", profile.displayName)
                        str("lexiconFile", GameCatalog.bundledLexiconFiles[profile.code])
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
            arr("aiStyles") {
                for (st in GameCatalog.aiStyles) {
                    obj {
                        str("id", st.id)
                        str("label", st.label)
                        str("summary", st.summary)
                    }
                }
            }
            arr("sortModes") {
                for (sm in GameCatalog.rackSortModes) {
                    obj {
                        str("id", sm.id)
                        str("label", sm.label)
                    }
                }
            }
            arr("themeCategories") {
                for (cat in ThemeModeEngine.ThemeCategory.entries) {
                    obj {
                        str("id", cat.name)
                        str("name", GameCatalog.themeCategoryLabel(cat))
                        int("wordCount", ThemeModeEngine.wordsFor(cat).size)
                    }
                }
            }
            arr("practiceSubModes") {
                for (sm in GameCatalog.practiceSubModes) {
                    obj {
                        str("id", sm.id)
                        str("label", sm.label)
                    }
                }
            }
            arr("practiceModes") {
                for (pm in RackPracticeEngine.PracticeMode.entries) {
                    obj {
                        str("id", pm.name)
                        str("name", GameCatalog.practiceModeLabel(pm))
                    }
                }
            }
            arr("curatedDecks") {
                for (dk in RackPracticeEngine.CuratedDeckKind.entries) {
                    obj {
                        str("id", dk.name)
                        str("name", GameCatalog.curatedDeckLabel(dk))
                    }
                }
            }
            arr("gridlockSizes") {
                for (gs in GameCatalog.gridlockSizes) {
                    obj {
                        str("id", gs.id)
                        str("label", gs.label)
                        str("summary", gs.summary)
                    }
                }
            }
            arr("boardSizes") {
                for (bs in GameCatalog.boardSizeOptions) {
                    obj {
                        str("id", bs.id)
                        str("label", bs.label)
                    }
                }
            }
            int("growingBoardTotalStages", GrowingBoardEngine.STAGES.size)
            arr("growingBoardMilestones") {
                for (st in GrowingBoardEngine.STAGES.take(15)) {
                    obj {
                        int("stageIndex", st.stageIndex)
                        int("boardSize", st.boardSize)
                        int("scoreThreshold", st.scoreThreshold)
                        int("bagTilesAdded", st.bagTilesAdded)
                        str("rewardType", st.rewardType.name)
                    }
                }
            }
            arr("quickReactions") {
                for (qr in GameCatalog.quickReactions) {
                    obj {
                        str("id", qr.id)
                        str("emoji", qr.emoji)
                        str("label", qr.label)
                    }
                }
            }
            obj("themeTokens") {
                obj("bonus") {
                    str("tw", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TRIPLE_WORD_HEX))
                    str("dw", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DOUBLE_WORD_HEX))
                    str("tl", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TRIPLE_LETTER_HEX))
                    str("dl", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DOUBLE_LETTER_HEX))
                    str("ql", BoardPaletteTokens.toCssHex(BoardPaletteTokens.QUADRUPLE_LETTER_HEX))
                    str("blocked", BoardPaletteTokens.toCssHex(BoardPaletteTokens.BLOCKED_SQUARE_HEX))
                    str("mystery", BoardPaletteTokens.toCssHex(BoardPaletteTokens.MYSTERY_BONUS_HEX))
                    str("start", BoardPaletteTokens.toCssHex(BoardPaletteTokens.START_ZONE_BORDER_HEX))
                    str("wrapSeam", BoardPaletteTokens.toCssHex(BoardPaletteTokens.WRAP_SEAM_HEX))
                }
                arr("bonusPalettes") {
                    for (palette in BoardPaletteTokens.COLOR_VISION_PALETTES) {
                        obj {
                            str("id", palette.id)
                            str("label", palette.label)
                            obj("standard") {
                                str("tw", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.TRIPLE_WORD, false, palette.id)))
                                str("dw", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.DOUBLE_WORD, false, palette.id)))
                                str("tl", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.TRIPLE_LETTER, false, palette.id)))
                                str("dl", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.DOUBLE_LETTER, false, palette.id)))
                                str("ql", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.QUADRUPLE_LETTER, false, palette.id)))
                                str("blocked", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.BLOCKED, false, palette.id)))
                                str("mystery", BoardPaletteTokens.toCssHex(BoardPaletteTokens.MYSTERY_BONUS_HEX))
                                str("start", BoardPaletteTokens.toCssHex(BoardPaletteTokens.START_ZONE_BORDER_HEX))
                                str("emptyLight", BoardPaletteTokens.toCssHex(BoardPaletteTokens.boardEmptyCellHex(BoardPaletteTokens.BOARD_THEME_WARM_IVORY, false, false, palette.id)))
                                str("emptyDark", BoardPaletteTokens.toCssHex(BoardPaletteTokens.boardEmptyCellHex(BoardPaletteTokens.BOARD_THEME_WARM_IVORY, true, false, palette.id)))
                            }
                            obj("highContrast") {
                                str("tw", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.TRIPLE_WORD, true, palette.id)))
                                str("dw", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.DOUBLE_WORD, true, palette.id)))
                                str("tl", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.TRIPLE_LETTER, true, palette.id)))
                                str("dl", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.DOUBLE_LETTER, true, palette.id)))
                                str("ql", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.QUADRUPLE_LETTER, true, palette.id)))
                                str("blocked", BoardPaletteTokens.toCssHex(BoardPaletteTokens.bonusHex(BonusSquareType.BLOCKED, true, palette.id)))
                                str("mystery", BoardPaletteTokens.toCssHex(BoardPaletteTokens.HC_MYSTERY_BONUS_HEX))
                                str("start", BoardPaletteTokens.toCssHex(BoardPaletteTokens.START_ZONE_BORDER_HEX))
                                str("emptyLight", BoardPaletteTokens.toCssHex(BoardPaletteTokens.boardEmptyCellHex(BoardPaletteTokens.BOARD_THEME_WARM_IVORY, false, true, palette.id)))
                                str("emptyDark", BoardPaletteTokens.toCssHex(BoardPaletteTokens.boardEmptyCellHex(BoardPaletteTokens.BOARD_THEME_WARM_IVORY, true, true, palette.id)))
                            }
                        }
                    }
                }
                obj("tile") {
                    str("face", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_FACE_LIGHT_HEX))
                    str("draftFace", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_FACE_DRAFT_HEX))
                    str("lastMoveFace", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_FACE_LAST_MOVE_HEX))
                    str("lastMoveBorder", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_BORDER_LAST_MOVE_HEX))
                    str("ink", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_TEXT_HEX))
                    str("border", BoardPaletteTokens.toCssHex(BoardPaletteTokens.TILE_BORDER_DEFAULT_HEX))
                }
                obj("cursor") {
                    str("outerRing", BoardPaletteTokens.toCssHex(BoardPaletteTokens.CURSOR_OUTER_RING_HEX))
                    str("innerRing", BoardPaletteTokens.toCssHex(BoardPaletteTokens.CURSOR_INNER_RING_HEX))
                    str("badgeBg", BoardPaletteTokens.toCssHex(BoardPaletteTokens.CURSOR_BADGE_BG_HEX))
                    str("badgeFg", BoardPaletteTokens.toCssHex(BoardPaletteTokens.CURSOR_BADGE_FG_HEX))
                }
                obj("badges") {
                    str("valid", BoardPaletteTokens.toCssHex(BoardPaletteTokens.VALID_BADGE_HEX))
                    str("validHc", BoardPaletteTokens.toCssHex(BoardPaletteTokens.VALID_BADGE_HC_HEX))
                    str("warning", BoardPaletteTokens.toCssHex(BoardPaletteTokens.WARNING_BADGE_HEX))
                    str("warningHc", BoardPaletteTokens.toCssHex(BoardPaletteTokens.WARNING_BADGE_HC_HEX))
                    str("error", BoardPaletteTokens.toCssHex(BoardPaletteTokens.ERROR_BADGE_HEX))
                    str("errorHc", BoardPaletteTokens.toCssHex(BoardPaletteTokens.ERROR_BADGE_HC_HEX))
                }
                obj("rackWood") {
                    str("base", BoardPaletteTokens.toCssHex(BoardPaletteTokens.RACK_WOOD_HEX))
                    str("lip", BoardPaletteTokens.toCssHex(BoardPaletteTokens.RACK_LIP_HEX))
                }
                arr("boardThemes") {
                    for (bt in BoardPaletteTokens.BOARD_THEMES) {
                        obj {
                            str("id", bt.id)
                            str("label", bt.label)
                            str("emptyCellLight", BoardPaletteTokens.toCssHex(bt.emptyCellLight))
                            str("emptyCellDark", BoardPaletteTokens.toCssHex(bt.emptyCellDark))
                            str("gridLineLight", BoardPaletteTokens.toCssHex(bt.gridLineLight))
                            str("gridLineDark", BoardPaletteTokens.toCssHex(bt.gridLineDark))
                            str("swatchPrimary", BoardPaletteTokens.toCssHex(bt.swatchPrimary))
                            str("swatchSecondary", BoardPaletteTokens.toCssHex(bt.swatchSecondary))
                        }
                    }
                }
                arr("tileThemes") {
                    for (tt in BoardPaletteTokens.TILE_THEMES) {
                        obj {
                            str("id", tt.id)
                            str("label", tt.label)
                            str("face", BoardPaletteTokens.toCssHex(tt.faceHex))
                            str("ink", BoardPaletteTokens.toCssHex(tt.textHex))
                            str("border", BoardPaletteTokens.toCssHex(tt.borderHex))
                        }
                    }
                }
                arr("readingFonts") {
                    for (rf in BoardPaletteTokens.READING_FONTS) {
                        obj {
                            str("id", rf.id)
                            str("label", rf.label)
                            str("displayStack", rf.cssDisplayStack)
                            str("bodyStack", rf.cssBodyStack)
                            double("letterSpacingEm", rf.letterSpacingEm)
                        }
                    }
                }
                obj("schemes") {
                    for (sc in BoardPaletteTokens.ALL_SCHEMES) {
                        obj(sc.id) {
                            str("primary", BoardPaletteTokens.toCssHex(sc.primary))
                            str("onPrimary", BoardPaletteTokens.toCssHex(sc.onPrimary))
                            str("primaryContainer", BoardPaletteTokens.toCssHex(sc.primaryContainer))
                            str("onPrimaryContainer", BoardPaletteTokens.toCssHex(sc.onPrimaryContainer))
                            str("secondary", BoardPaletteTokens.toCssHex(sc.secondary))
                            str("onSecondary", BoardPaletteTokens.toCssHex(sc.onSecondary))
                            str("secondaryContainer", BoardPaletteTokens.toCssHex(sc.secondaryContainer))
                            str("onSecondaryContainer", BoardPaletteTokens.toCssHex(sc.onSecondaryContainer))
                            str("tertiary", BoardPaletteTokens.toCssHex(sc.tertiary))
                            str("onTertiary", BoardPaletteTokens.toCssHex(sc.onTertiary))
                            str("error", BoardPaletteTokens.toCssHex(sc.error))
                            str("onError", BoardPaletteTokens.toCssHex(sc.onError))
                            str("bg", BoardPaletteTokens.toCssHex(sc.background))
                            str("panel", BoardPaletteTokens.toCssHex(sc.surface))
                            str("surfaceVariant", BoardPaletteTokens.toCssHex(sc.surfaceVariant))
                            str("text", BoardPaletteTokens.toCssHex(sc.onSurface))
                            str("textMuted", BoardPaletteTokens.toCssHex(sc.onSurfaceVariant))
                            str("outline", BoardPaletteTokens.toCssHex(sc.outline))
                            str("outlineVariant", BoardPaletteTokens.toCssHex(sc.outlineVariant))
                            str("boardBackdrop", BoardPaletteTokens.toCssHex(sc.boardBackdrop))
                            str("cell", BoardPaletteTokens.toCssHex(sc.emptyCell))
                            str("gridLine", BoardPaletteTokens.toCssHex(sc.gridLine))
                            str("danger", BoardPaletteTokens.toCssHex(sc.error))
                        }
                    }
                }
                obj("dark") {
                    str("bg", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_BACKGROUND_HEX))
                    str("panel", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_SURFACE_HEX))
                    str("cell", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_EMPTY_CELL_HEX))
                    str("text", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_ON_SURFACE_HEX))
                    str("textMuted", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_ON_SURFACE_VARIANT_HEX))
                    str("primary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_PRIMARY_HEX))
                    str("onPrimary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_ON_PRIMARY_HEX))
                    str("secondary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_SECONDARY_HEX))
                    str("onSecondary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_ON_SECONDARY_HEX))
                    str("danger", BoardPaletteTokens.toCssHex(BoardPaletteTokens.DARK_ERROR_HEX))
                }
                obj("light") {
                    str("bg", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_BACKGROUND_HEX))
                    str("panel", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_SURFACE_HEX))
                    str("cell", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_EMPTY_CELL_HEX))
                    str("text", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_ON_SURFACE_HEX))
                    str("textMuted", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_ON_SURFACE_VARIANT_HEX))
                    str("primary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_PRIMARY_HEX))
                    str("onPrimary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_ON_PRIMARY_HEX))
                    str("secondary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_SECONDARY_HEX))
                    str("onSecondary", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_ON_SECONDARY_HEX))
                    str("danger", BoardPaletteTokens.toCssHex(BoardPaletteTokens.LIGHT_ERROR_HEX))
                }
            }
        }
    }

    fun loadLexicon(languageCode: String, displayName: String, rawText: String): String {
        return try {
            val parsed = LexiconTextParser.parseLines(languageCode, rawText.lineSequence())
            if (parsed.wordRanks.isEmpty()) {
                return errorJson("Dictionary contains no valid words")
            }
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
            (activeSession as? ActiveSession.Standard)?.let { std ->
                if (code in std.state.ruleset.languageCodes) {
                    val list = std.state.ruleset.languageCodes.mapNotNull { loadedLexicons[it] }
                    val split = std.state.ruleset.splitDigraphsInMixedLanguage && std.state.ruleset.languageCodes.size > 1
                    std.lexicon = CompositeLexicon(list, splitDigraphs = split, initialOverrides = std.state.ruleset.wordOverrides)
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

    /** Unified entry point starting ANY of the 13 game mode families. */
    fun startMode(configJson: String): String {
        return try {
            val cfg = WasmJson.parseFlatObjectOrNull(configJson)
                ?: return errorJson("Invalid match configuration JSON")
            val seed = cfg["seed"]?.toLongOrNull() ?: CorePlatform.currentTimeMillis()
            rng = Random(seed)
            matchCounter++
            val session = WasmModeHandlers.startMode(cfg, loadedLexicons, rng, matchCounter)
            activeSession = session
            recentCommentaryIds.clear()
            lastCommentary = null
            lastCommentarySpeaker = null
            WasmJson.obj {
                bool("ok", true)
                raw("state", WasmStateSerializer.serialize(session))
            }
        } catch (e: Throwable) {
            errorJson(e.message ?: "Could not start game mode")
        }
    }

    fun getState(): String {
        val active = activeSession ?: return errorJson("No active match")
        return WasmJson.obj {
            bool("ok", true)
            raw("state", WasmStateSerializer.serialize(active))
        }
    }

    /** Returns a per-seat sanitized state JSON so a multiplayer host never leaks opponent racks. */
    fun getStateForSeat(viewerSeatIndex: Int): String {
        val active = activeSession ?: return errorJson("No active match")
        if (!WasmStateSerializer.hasSeat(active, viewerSeatIndex)) {
            return errorJson("Invalid viewer seat index: $viewerSeatIndex")
        }
        return WasmJson.obj {
            bool("ok", true)
            int("viewerSeatIndex", viewerSeatIndex)
            raw("state", WasmStateSerializer.serialize(active, viewerSeatIndex))
        }
    }

    fun previewMove(placementsJson: String): String = previewSeatMove(-1, placementsJson)

    fun previewSeatMove(seatIndex: Int, placementsJson: String): String {
        val active = activeSession ?: return errorJson("No active match")
        if (active is ActiveSession.Standard) {
            val effSeat = if (seatIndex >= 0) seatIndex else active.state.activeSeatIndex
            val placements = WasmModeHandlers.parsePlacementsOrNull(placementsJson)
                ?: return errorJson("Malformed placements payload")
            if (placements.isEmpty()) {
                return WasmJson.obj {
                    bool("ok", true); bool("valid", false); str("reason", ""); int("totalScore", 0)
                }
            }
            val (_, res) = WasmModeHandlers.resolveLoopPreview(active.state, effSeat, TurnAction.PlayWords(placements), active.lexicon)
            if (res is MatchEngine.MovePreviewResult.Valid) {
                val rackById = active.state.racks[effSeat].orEmpty().associateBy { it.id }
                val draftMap = LinkedHashMap<Coord, Tile>()
                for (p in placements) {
                    val base = rackById[p.tileId] ?: continue
                    draftMap[p.coord] = if (base.isBlank && !p.assignedBlankSymbol.isNullOrBlank()) base.copy(symbol = p.assignedBlankSymbol) else base
                }
                val breakdowns = runCatching { TileInspector.buildDraftBreakdowns(active.state, draftMap, res) }.getOrDefault(emptyList())
                return WasmJson.obj {
                    bool("ok", true)
                    bool("valid", true)
                    int("totalScore", res.totalScore)
                    int("fullRackBonus", res.fullRackBonusAwarded)
                    arr("words") {
                        for (fw in res.formedWords) obj { str("word", fw.word); int("score", fw.score); str("axis", fw.axis.name) }
                    }
                    arr("breakdowns") {
                        for (bd in breakdowns) obj { str("word", bd.word); int("score", bd.totalWordScore); str("formula", bd.formulaText()) }
                    }
                }
            }
        }
        return WasmModeHandlers.previewForSeat(active, seatIndex, placementsJson)
    }

    fun applySeatAction(seatIndex: Int, actionJson: String): String {
        val active = activeSession ?: return errorJson("No active match")
        val actionMap = WasmJson.parseFlatObjectOrNull(actionJson)
            ?: return errorJson("Invalid action JSON payload")
        val prevStandard = (active as? ActiveSession.Standard)?.let { Triple(it.state.board, it.state.scores, it.state.turnHistory.size) }
        val result = WasmModeHandlers.applySeatAction(active, seatIndex, actionMap, active.sessionRng)
        return result.fold(
            onSuccess = { msg ->
                if (active is ActiveSession.Standard && prevStandard != null && active.state.turnHistory.size > prevStandard.third) {
                    maybeGenerateAiReaction(prevStandard.first, active.state, prevStandard.second, active.lexicon)
                }
                val score = when (active) {
                    is ActiveSession.Standard -> active.state.turnHistory.lastOrNull()?.scoreDelta ?: 0
                    else -> 0
                }
                WasmJson.obj {
                    bool("ok", true)
                    str("message", msg)
                    int("score", score)
                    str("commentary", lastCommentary)
                    str("commentarySpeaker", lastCommentarySpeaker)
                    with(WasmModeHandlers) { recordedDecisions(active) }
                    raw("state", WasmStateSerializer.serialize(active, if (seatIndex >= 0) seatIndex else null))
                }
            },
            onFailure = { err -> errorJson(err.message ?: "Action failed") }
        )
    }

    fun playMove(placementsJson: String): String {
        if (WasmModeHandlers.parsePlacementsOrNull(placementsJson) == null) {
            return errorJson("Malformed placements payload")
        }
        return applySeatAction(-1, WasmJson.obj { str("type", "PLAY"); raw("placements", placementsJson) })
    }

    fun swapTiles(tileIdsCsv: String): String {
        val parts = tileIdsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return errorJson("Malformed tileIds payload")
        val ids = ArrayList<Int>(parts.size)
        for (p in parts) {
            val id = p.toIntOrNull() ?: return errorJson("Malformed tileIds payload")
            ids.add(id)
        }
        return applySeatAction(-1, WasmJson.obj {
            str("type", "SWAP")
            arr("tileIds") { for (id in ids) int(id) }
        })
    }

    fun passTurn(): String = applySeatAction(-1, WasmJson.obj { str("type", "PASS") })

    fun resignMatch(): String = applySeatAction(-1, WasmJson.obj { str("type", "RESIGN") })

    fun tickSession(deltaMs: Int): String {
        val active = activeSession ?: return errorJson("No active match")
        return WasmModeHandlers.tickSession(active, deltaMs, active.sessionRng)
    }

    /**
     * Re-applies one step of a saved match: a player's ACTION, an AI_TURN, or a run of clock TICKs. AI moves
     * come from the step's recorded "decisions", so the result never depends on how fast this device searches.
     */
    fun replayStep(stepJson: String): String {
        val active = activeSession ?: return errorJson("No active match")
        val step = WasmJson.parseFlatObjectOrNull(stepJson) ?: return errorJson("Invalid saved step")
        val decisions = WasmModeHandlers.parseTurnActionsOrNull(step["decisions"] ?: "[]")
            ?: return errorJson("Invalid saved AI decisions")
        val tape = active.sessionRng
        tape.startReplay(decisions)
        return try {
            when (step["kind"]) {
                "ACTION" -> applySeatAction(step["seatIndex"]?.toIntOrNull() ?: -1, step["action"] ?: "")
                "AI_TURN" -> computeAiTurn(step["budgetMs"]?.toIntOrNull() ?: 1_100)
                "TICK" -> {
                    val deltaMs = step["deltaMs"]?.toIntOrNull() ?: return errorJson("Invalid saved clock step")
                    repeat(step["count"]?.toIntOrNull() ?: 1) { WasmModeHandlers.advanceClock(active, deltaMs, tape) }
                    WasmJson.obj { bool("ok", true) }
                }
                else -> errorJson("Unknown saved step")
            }
        } finally {
            tape.endReplay()
            tape.drainRecorded()
        }
    }

    fun computeAiTurn(budgetMs: Int): String {
        val active = activeSession ?: return errorJson("No active match")
        if (active !is ActiveSession.Standard) {
            return WasmModeHandlers.computeAiTurn(active, budgetMs, active.sessionRng)
        }
        val state = active.state
        val lex = active.lexicon
        if (state.status != MatchStatus.IN_PROGRESS) return errorJson("Match is already finished")
        val seatIndex = state.activeSeatIndex
        val seat = state.seats.getOrNull(seatIndex) ?: return errorJson("Invalid seat")
        if (seat.kind != PlayerKind.AI) return errorJson("Active seat is not controlled by AI")

        if (MatchEngine.shouldComputerChallenge(state)) {
            val outcome = MatchEngine.applyChallenge(state, seatIndex, lex)
            if (outcome.returnedDrawnTilesToBag.isNotEmpty()) {
                active.bag.addAll(outcome.returnedDrawnTilesToBag)
                active.bag.shuffle(active.sessionRng)
            }
            active.state = outcome.newState
            // The computer still has its turn; the page asks for it next.
            return WasmJson.obj {
                bool("ok", true)
                str("decisionKind", "CHALLENGE")
                str("speaker", seat.displayName)
                with(WasmModeHandlers) { recordedDecisions(active) }
                int("appliedSeatIndex", seatIndex)
                int("score", 0)
                arr("words") { for (w in outcome.invalidWords) str(w) }
                str("rationale", "Challenge upheld! Retracted ${outcome.invalidWords.joinToString(", ")}")
                raw("state", WasmStateSerializer.serialize(active))
            }
        }

        return try {
            val activeSymbols = LanguageRegistry.resolveTileDistribution(state.ruleset).nonBlankSymbols
            val decision = active.sessionRng.recordOrReplay {
                AiPlayerEngine.decide(
                    state = state,
                    seatIndex = seatIndex,
                    lexicon = lex,
                    tier = seat.aiTier ?: 5,
                    activeSymbols = activeSymbols,
                    budgetMs = budgetMs.coerceIn(250, 4_000).toLong(),
                    rng = Random(state.turnHistory.size * 9973L + seatIndex * 131L + 17L),
                    style = seat.aiStyle
                )
            }
            val effectiveAction: TurnAction
            val nextState = when (val action = decision.action) {
                is TurnAction.PlayWords -> {
                    effectiveAction = action
                    val drawn = WasmModeHandlers.drawFromBag(active.bag, action.placements.size)
                    MatchEngine.applyPlayWords(state, seatIndex, action, lex, drawn)
                }
                is TurnAction.TileSwap -> {
                    val rack = state.racks[seatIndex].orEmpty()
                    val toReturn = rack.filter { it.id in action.tileIds }
                    if (toReturn.isNotEmpty() && active.bag.size >= state.ruleset.minBagSizeForSwap && active.bag.size >= toReturn.size) {
                        val ids = toReturn.map { it.id }
                        effectiveAction = TurnAction.TileSwap(ids)
                        val drawn = WasmModeHandlers.drawFromBag(active.bag, toReturn.size)
                        active.bag.addAll(toReturn)
                        active.bag.shuffle(active.sessionRng)
                        MatchEngine.applyTileSwap(state, seatIndex, ids, drawn)
                    } else {
                        effectiveAction = TurnAction.Pass
                        MatchEngine.applyPass(state, seatIndex)
                    }
                }
                else -> {
                    effectiveAction = TurnAction.Pass
                    MatchEngine.applyPass(state, seatIndex)
                }
            }
            active.state = nextState
            val lastTurn = nextState.turnHistory.lastOrNull()
            WasmJson.obj {
                bool("ok", true)
                str("decisionKind", decision.kind.name)
                str("speaker", seat.displayName)
                with(WasmModeHandlers) { recordedDecisions(active) }
                int("appliedSeatIndex", seatIndex)
                raw("appliedAction", WasmModeHandlers.serializeTurnAction(effectiveAction))
                int("score", lastTurn?.scoreDelta ?: 0)
                arr("words") { for (w in lastTurn?.formedWords?.map { it.word }.orEmpty()) str(w) }
                str("rationale", decision.explanation)
                raw("state", WasmStateSerializer.serialize(active))
            }
        } catch (_: Throwable) {
            val fallback = MatchEngine.applyPass(state, seatIndex)
            active.state = fallback
            WasmJson.obj {
                bool("ok", true)
                str("decisionKind", "PASS")
                str("speaker", seat.displayName)
                with(WasmModeHandlers) { recordedDecisions(active) }
                int("appliedSeatIndex", seatIndex)
                raw("appliedAction", WasmModeHandlers.serializeTurnAction(TurnAction.Pass))
                int("score", 0)
                arr("words") {}
                str("rationale", "Passed turn")
                raw("state", WasmStateSerializer.serialize(active))
            }
        }
    }

    fun suggestHint(budgetMs: Int): String {
        val active = activeSession ?: return errorJson("No active match")
        return WasmModeHandlers.suggestHint(active, -1, budgetMs, rng)
    }

    fun sortRack(modeName: String): String {
        val active = activeSession ?: return errorJson("No active match")
        val mode = RackSortMode.entries.firstOrNull { it.name == modeName } ?: RackSortMode.SHUFFLE
        when (active) {
            is ActiveSession.Standard -> {
                val idx = active.state.activeSeatIndex
                val rack = active.state.racks[idx] ?: return errorJson("No rack available")
                active.state = active.state.copy(racks = active.state.racks + (idx to RackSorter.sort(rack, mode, rng)))
            }
            is ActiveSession.Duplicate -> {
                active.session = active.session.copy(sharedRack = RackSorter.sort(active.session.sharedRack, mode, rng))
            }
            is ActiveSession.Special -> {
                val idx = active.session.activeSeatIndex
                val rack = active.session.matchState.racks[idx] ?: return errorJson("No rack available")
                active.session = active.session.copy(
                    matchState = active.session.matchState.copy(racks = active.session.matchState.racks + (idx to RackSorter.sort(rack, mode, rng)))
                )
            }
            is ActiveSession.ItemMode -> {
                val idx = WasmStateSerializer.defaultItemModeSeat(active.session)
                val rack = active.session.racks[idx] ?: return errorJson("No rack available")
                active.session = active.session.copy(racks = active.session.racks + (idx to RackSorter.sort(rack, mode, rng)))
            }
            is ActiveSession.FreeForAll -> {
                val idx = active.session.humanSeatIndex()
                val rack = active.session.racks[idx] ?: return errorJson("No rack available")
                active.session = active.session.copy(racks = active.session.racks + (idx to RackSorter.sort(rack, mode, rng)))
            }
            is ActiveSession.GrowingBoard -> {
                val idx = active.session.activeSeatIndex
                val rack = active.session.racks[idx] ?: return errorJson("No rack available")
                active.session = active.session.copy(racks = active.session.racks + (idx to RackSorter.sort(rack, mode, rng)))
            }
            is ActiveSession.ClearBag -> {
                val sorted = RackSorter.sort(active.session.rack, mode, rng)
                active.session = active.session.copy(
                    matchState = active.session.matchState.copy(racks = mapOf(0 to sorted))
                )
            }
            is ActiveSession.SpeedBlitz -> {
                val sorted = RackSorter.sort(active.session.rack, mode, rng)
                active.session = active.session.copy(
                    matchState = active.session.matchState.copy(racks = mapOf(0 to sorted))
                )
            }
            is ActiveSession.DailyBridge -> {
                val sorted = RackSorter.sort(active.session.rack, mode, rng)
                active.session = active.session.copy(
                    matchState = active.session.matchState.copy(racks = mapOf(0 to sorted))
                )
            }
            else -> return errorJson("Rack sorting not available in this mode")
        }
        return WasmJson.obj {
            bool("ok", true)
            raw("state", WasmStateSerializer.serialize(active))
        }
    }

    fun getBagTracker(): String = getBagTrackerForSeat(-1)

    fun getBagTrackerForSeat(viewerSeatIndex: Int): String {
        val active = activeSession ?: return errorJson("No active match")
        if (viewerSeatIndex >= 0 && !WasmStateSerializer.hasSeat(active, viewerSeatIndex)) {
            return errorJson("Invalid viewer seat index: $viewerSeatIndex")
        }
        val state = when (active) {
            is ActiveSession.Standard -> active.state
            is ActiveSession.Special -> active.session.matchState
            is ActiveSession.Duplicate -> {
                val syn = DuplicateMatchEngine.asSyntheticMatchState(active.session)
                syn.copy(
                    racks = mapOf(0 to active.session.sharedRack, 1 to emptyList()),
                    rackCounts = mapOf(0 to active.session.sharedRack.size, 1 to 0)
                )
            }
            is ActiveSession.ItemMode -> ItemModeEngine.asSyntheticMatchState(
                active.session,
                if (viewerSeatIndex >= 0) viewerSeatIndex else active.session.activeSeatIndex
            )
            is ActiveSession.FreeForAll -> FreeForAllEngine.asSyntheticMatchState(
                active.session,
                if (viewerSeatIndex >= 0) viewerSeatIndex else active.session.humanSeatIndex()
            )
            is ActiveSession.GrowingBoard -> GrowingBoardEngine.asSyntheticMatchState(
                active.session,
                if (viewerSeatIndex >= 0) viewerSeatIndex else active.session.activeSeatIndex
            )
            is ActiveSession.ClearBag -> active.session.matchState
            is ActiveSession.DailyBridge -> active.session.matchState
            else -> return errorJson("Tile Bag Tracker not available in this mode")
        }
        val viewerSeat = if (viewerSeatIndex >= 0 && state.seats.any { it.seatIndex == viewerSeatIndex }) {
            viewerSeatIndex
        } else {
            state.seats.firstOrNull { it.kind == PlayerKind.HUMAN && it.seatIndex == state.activeSeatIndex }?.seatIndex
                ?: state.seats.firstOrNull { it.kind == PlayerKind.HUMAN }?.seatIndex
        }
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
        val active = activeSession ?: return errorJson("No active match")
        val state = when (active) {
            is ActiveSession.Standard -> active.state
            is ActiveSession.Special -> active.session.matchState
            is ActiveSession.Duplicate -> DuplicateMatchEngine.asSyntheticMatchState(active.session)
            is ActiveSession.ItemMode -> ItemModeEngine.asSyntheticMatchState(active.session, active.session.activeSeatIndex)
            is ActiveSession.FreeForAll -> FreeForAllEngine.asSyntheticMatchState(active.session, active.session.humanSeatIndex())
            is ActiveSession.GrowingBoard -> GrowingBoardEngine.asSyntheticMatchState(active.session, active.session.activeSeatIndex)
            is ActiveSession.ClearBag -> active.session.matchState
            is ActiveSession.SpeedBlitz -> active.session.matchState
            is ActiveSession.DailyBridge -> active.session.matchState
            else -> return WasmJson.obj { bool("ok", true); bool("hasTile", false) }
        }
        val inspection = TileInspector.inspectPlayedTile(state, Coord(x, y))
            ?: return WasmJson.obj { bool("ok", true); bool("hasTile", false) }
        return WasmJson.obj {
            bool("ok", true)
            bool("hasTile", true)
            str("symbol", inspection.symbol)
            int("points", inspection.points)
            bool("isBlank", inspection.isBlank)
            int("placedOnTurn", inspection.placedOnTurn)
            str("placedByName", inspection.placedByName)
            arr("words") {
                for (w in inspection.words) obj { str("word", w.word); int("score", w.totalWordScore); str("formula", w.formulaText()) }
            }
        }
    }

    fun lookupWord(rawWord: String): String = lookupWordInLanguage(rawWord, "")

    fun lookupWordInLanguage(rawWord: String, languageCode: String): String {
        val active = activeSession
        val requestedLang = languageCode.trim().takeIf { it.isNotEmpty() }?.let { LanguageRegistry.get(it).code }
        val useExplicitLang = requestedLang != null
        val primaryLang = if (useExplicitLang) {
            requestedLang
        } else {
            active?.languageCode ?: loadedLexicons.keys.firstOrNull() ?: "en"
        }
        val lex = if (useExplicitLang) {
            val single = loadedLexicons[primaryLang]
                ?: return errorJson("Dictionary for '$primaryLang' is not loaded yet.")
            CompositeLexicon(listOf(single), false)
        } else {
            active?.lexicon ?: loadedLexicons[primaryLang]?.let { CompositeLexicon(listOf(it), false) }
                ?: return errorJson("No active dictionary")
        }
        val candidateLangs = if (useExplicitLang) {
            listOf(primaryLang)
        } else {
            when (active) {
                is ActiveSession.Standard -> active.state.ruleset.languageCodes.ifEmpty { listOf(primaryLang) }
                else -> lex.lexicons.map { it.ref.languageCode }.distinct().ifEmpty { listOf(primaryLang) }
            }
        }
        var chosen = RackPracticeEngine.lookupWord(lex, rawWord, LanguageRegistry.get(candidateLangs.first()), maxSuggestions = 12)
        if (!chosen.isExactMatch && candidateLangs.size > 1) {
            var bestAltSuggestions: RackPracticeEngine.LookupResult? = null
            for (lang in candidateLangs.drop(1)) {
                val alt = RackPracticeEngine.lookupWord(lex, rawWord, LanguageRegistry.get(lang), maxSuggestions = 12)
                if (alt.isExactMatch) {
                    chosen = alt
                    break
                }
                if (chosen.prefixSuggestions.isEmpty() && alt.prefixSuggestions.isNotEmpty() && bestAltSuggestions == null) {
                    bestAltSuggestions = alt
                }
            }
            if (!chosen.isExactMatch && bestAltSuggestions != null) {
                chosen = bestAltSuggestions
            }
        }
        return WasmJson.obj {
            bool("ok", true)
            str("word", chosen.normalizedQuery)
            bool("valid", chosen.isExactMatch)
            int("rank", if (chosen.isExactMatch) lex.wordRank(chosen.normalizedQuery) else -1)
            bool("isPalindrome", chosen.isPalindrome)
            str("reverseWord", chosen.reverseWord)
            arr("frontHooks") { for (h in chosen.frontHooks) str(h) }
            arr("backHooks") { for (h in chosen.backHooks) str(h) }
            arr("suggestions") { for (s in chosen.prefixSuggestions) str(s) }
        }
    }

    fun previewBonusLayout(configJson: String): String =
        WasmRulesetStudio.previewBonusLayout(configJson)

    fun getTileDistribution(configJson: String): String =
        WasmRulesetStudio.getTileDistribution(configJson)

    fun parseBoardPattern(rawInput: String): String =
        WasmRulesetStudio.parseBoardPattern(rawInput)

    fun exportBoardPatternAscii(configJson: String): String =
        WasmRulesetStudio.exportBoardPatternAscii(configJson)

    fun exportMatchReplay(): String {
        val active = activeSession ?: return errorJson("No active match")
        return WasmReplayExporter.export(active)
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

    private fun errorJson(message: String): String = WasmJson.obj {
        bool("ok", false)
        str("error", message)
    }
}
