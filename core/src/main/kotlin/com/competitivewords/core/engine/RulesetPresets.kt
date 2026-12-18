package com.competitivewords.core.engine

import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.BonusLayoutSpec
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.ChallengePolicy
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.MatchClockConfig
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.Ruleset

/**
 * Curated gallery of built-in playable ruleset presets highlighting the engine's
 * signature board sizes, wrapped topologies, clocks, challenge rules, and bilingual play.
 */
object RulesetPresets {

    enum class PresetId(val rulesetId: String) {
        STANDARD(Ruleset.CLASSIC_ID),
        QUICK_BLITZ("preset-quick-blitz-9x9"),
        TORUS_WRAP("preset-torus-15x15"),
        CYLINDER_WRAP("preset-cylinder-15x15"),
        MEGA_25("preset-mega-25x25"),
        TOURNAMENT("preset-tournament-15x15"),
        BILINGUAL_EN_ES("preset-bilingual-en-es"),
        FOUR_WAY_WORDS("preset-four-way-15x15"),
        MIRROR_PALINDROMES("preset-mirror-palindromes-15x15"),
        CROSSWORD_ISLANDS("preset-crossword-islands-15x15"),
        MYSTERY_BONUSES("preset-mystery-bonuses-15x15"),
        SHIFTY_BOARD("preset-shifty-board-11x11")
    }

    data class PresetDescriptor(
        val id: PresetId,
        val ruleset: Ruleset
    )

    fun allPresets(installedLexicons: List<LexiconRef> = emptyList()): List<PresetDescriptor> {
        fun lexFor(vararg langs: String): List<LexiconRef> {
            val matched = langs.mapNotNull { lang ->
                installedLexicons.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }
            }
            return matched.ifEmpty { installedLexicons.take(1) }
        }

        val enLex = lexFor("en")
        val bilingualLex = lexFor("en", "es")

        return listOf(
            PresetDescriptor(
                id = PresetId.STANDARD,
                ruleset = Ruleset.classic().copy(lexiconRefs = enLex)
            ),
            PresetDescriptor(
                id = PresetId.QUICK_BLITZ,
                ruleset = Ruleset(
                    id = PresetId.QUICK_BLITZ.rulesetId,
                    name = "Quick Blitz 9×9",
                    boardWidth = 9,
                    boardHeight = 9,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 909L),
                    rackSize = 7,
                    fullRackBonus = 40,
                    minBagSizeForSwap = 3,
                    matchClock = MatchClockConfig(
                        mode = MatchClockMode.PER_TURN,
                        perTurnSeconds = 60
                    ),
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex
                )
            ),
            PresetDescriptor(
                id = PresetId.TORUS_WRAP,
                ruleset = Ruleset(
                    id = PresetId.TORUS_WRAP.rulesetId,
                    name = "Torus Wrap 15×15",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = true, wrapVertical = true),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SYMMETRIC_RANDOM, seed = 2026L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex
                )
            ),
            PresetDescriptor(
                id = PresetId.CYLINDER_WRAP,
                ruleset = Ruleset(
                    id = PresetId.CYLINDER_WRAP.rulesetId,
                    name = "Cylinder Wrap 15×15",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = true, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 1515L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex
                )
            ),
            PresetDescriptor(
                id = PresetId.MEGA_25,
                ruleset = Ruleset(
                    id = PresetId.MEGA_25.rulesetId,
                    name = "Mega Board 25×25",
                    boardWidth = 25,
                    boardHeight = 25,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.REPEATING_GEOMETRIC, seed = 2525L),
                    rackSize = 8,
                    fullRackBonus = 60,
                    autoScaleTileBag = true,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex
                )
            ),
            PresetDescriptor(
                id = PresetId.TOURNAMENT,
                ruleset = Ruleset(
                    id = PresetId.TOURNAMENT.rulesetId,
                    name = "Tournament Standard",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 1001L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    matchClock = MatchClockConfig(
                        mode = MatchClockMode.CHESS_CLOCK,
                        chessTotalSeconds = 900,
                        overtimePenaltyPerMinute = 10
                    ),
                    challengePolicy = ChallengePolicy.DOUBLE_CHALLENGE,
                    overrideLock = true,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex
                )
            ),
            PresetDescriptor(
                id = PresetId.BILINGUAL_EN_ES,
                ruleset = Ruleset(
                    id = PresetId.BILINGUAL_EN_ES.rulesetId,
                    name = "Bilingual EN + ES",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 3400L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en", "es"),
                    splitDigraphsInMixedLanguage = true,
                    lexiconRefs = bilingualLex
                )
            ),
            PresetDescriptor(
                id = PresetId.FOUR_WAY_WORDS,
                ruleset = Ruleset(
                    id = PresetId.FOUR_WAY_WORDS.rulesetId,
                    name = "4-Way Words",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 4400L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex,
                    allowReverseHorizontal = true,
                    allowReverseVertical = true
                )
            ),
            PresetDescriptor(
                id = PresetId.MIRROR_PALINDROMES,
                ruleset = Ruleset(
                    id = PresetId.MIRROR_PALINDROMES.rulesetId,
                    name = "Mirror & Palindromes",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 5500L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex,
                    allowReverseHorizontal = true,
                    allowReverseVertical = true,
                    doubleBidirectionalWords = true,
                    triplePalindromeWords = true
                )
            ),
            PresetDescriptor(
                id = PresetId.CROSSWORD_ISLANDS,
                ruleset = Ruleset(
                    id = PresetId.CROSSWORD_ISLANDS.rulesetId,
                    name = "Crossword Islands 15×15",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(
                        kind = BonusLayoutKind.SCALED_CLASSIC,
                        seed = 6600L,
                        customOverrides = buildMap {
                            val blocks = listOf(
                                Coord(4, 4), Coord(10, 4), Coord(4, 10), Coord(10, 10),
                                Coord(7, 2), Coord(7, 12), Coord(2, 7), Coord(12, 7),
                                Coord(3, 5), Coord(11, 5), Coord(3, 9), Coord(11, 9),
                                Coord(5, 3), Coord(9, 3), Coord(5, 11), Coord(9, 11)
                            )
                            for (c in blocks) put(c, BonusSquareType.BLOCKED)
                        }
                    ),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex
                )
            ),
            PresetDescriptor(
                id = PresetId.MYSTERY_BONUSES,
                ruleset = Ruleset(
                    id = PresetId.MYSTERY_BONUSES.rulesetId,
                    name = "Mystery Bonuses 15×15",
                    boardWidth = 15,
                    boardHeight = 15,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SYMMETRIC_RANDOM, seed = 7700L),
                    rackSize = 7,
                    fullRackBonus = 50,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex,
                    mysteryBonusSquares = true
                )
            ),
            PresetDescriptor(
                id = PresetId.SHIFTY_BOARD,
                ruleset = Ruleset(
                    id = PresetId.SHIFTY_BOARD.rulesetId,
                    name = "Shifty Mode 11×11",
                    boardWidth = 11,
                    boardHeight = 11,
                    topology = BoardTopology(wrapHorizontal = false, wrapVertical = false),
                    bonusLayout = BonusLayoutSpec(BonusLayoutKind.SCALED_CLASSIC, seed = 8811L),
                    rackSize = 7,
                    fullRackBonus = 45,
                    minBagSizeForSwap = 5,
                    languageCodes = listOf("en"),
                    lexiconRefs = enLex,
                    shiftyIntervalTurns = ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS
                )
            )
        )
    }
}
