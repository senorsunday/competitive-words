package com.competitivewords.app.ui

import android.content.res.Resources
import com.competitivewords.app.data.DailyChallengeProgress
import com.competitivewords.app.data.LexiconPackRepository
import com.competitivewords.app.data.QuickPlaySettings
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.engine.DailyChallengeGenerator
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.RulesetPresets
import com.competitivewords.core.lexicon.CompositeLexicon
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerProfile
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile
import com.competitivewords.core.model.WordOverrideList
import com.competitivewords.core.tiles.LanguageRegistry
import java.util.UUID
import kotlin.random.Random

/**
 * Pure/repository-backed builder for Solo, Quick Play, Daily Challenge, Solitaire,
 * and Deterministic Replay matches — keeping AppViewModel lean and unit-testable.
 */
class SoloModesCoordinator(
    private val lexiconRepo: LexiconPackRepository
) {
    data class BuiltMatchBundle(
        val state: MatchState,
        val lexicon: CompositeLexicon,
        val remainingBagTiles: ArrayDeque<Tile>,
        val initialBagTiles: List<Tile>,
        val dailyIsoDate: String? = null,
        val isReplay: Boolean = false
    )

    data class QuickPlaySetup(
        val ruleset: Ruleset,
        val seats: List<PlayerSeat>
    )

    fun resolveQuickPlayRuleset(
        settings: QuickPlaySettings,
        savedRulesets: List<Ruleset>,
        installedLexicons: List<LexiconRef>,
        activeRuleset: Ruleset
    ): Ruleset {
        val presets = RulesetPresets.allPresets(installedLexicons).map { it.ruleset }
        val base = savedRulesets.firstOrNull { it.id == settings.rulesetId }
            ?: presets.firstOrNull { it.id == settings.rulesetId }
            ?: activeRuleset

        var resolved = base
        if (settings.languageCode.isNotBlank()) {
            val matchedLex = installedLexicons.filter { it.languageCode.equals(settings.languageCode, ignoreCase = true) }
            if (matchedLex.isNotEmpty()) {
                val sameLanguage = resolved.languageCodes.singleOrNull()
                    ?.equals(matchedLex.first().languageCode, ignoreCase = true) == true
                resolved = resolved.copy(
                    languageCodes = listOf(matchedLex.first().languageCode),
                    lexiconRefs = listOf(matchedLex.first()),
                    // Custom tile counts belong to the letters of the language they were made for.
                    customTileDistribution = resolved.customTileDistribution.takeIf { sameLanguage }
                )
            }
        } else if (resolved.lexiconRefs.isEmpty() && installedLexicons.isNotEmpty()) {
            val matched = resolved.languageCodes.mapNotNull { lang ->
                installedLexicons.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }
            }.ifEmpty { installedLexicons.take(1) }
            resolved = resolved.copy(lexiconRefs = matched)
        }

        if (settings.boardSizeOverride in 4..100) {
            resolved = resolved.copy(
                boardWidth = settings.boardSizeOverride,
                boardHeight = settings.boardSizeOverride
            )
        }

        settings.clockModeOverride?.let { mode ->
            val secs = settings.clockSecondsOverride
            resolved = resolved.copy(
                matchClock = when (mode) {
                    com.competitivewords.core.model.MatchClockMode.NONE ->
                        com.competitivewords.core.model.MatchClockConfig(mode = com.competitivewords.core.model.MatchClockMode.NONE)
                    com.competitivewords.core.model.MatchClockMode.PER_TURN ->
                        com.competitivewords.core.model.MatchClockConfig(
                            mode = com.competitivewords.core.model.MatchClockMode.PER_TURN,
                            perTurnSeconds = if (secs > 0) secs else 60
                        )
                    com.competitivewords.core.model.MatchClockMode.CHESS_CLOCK ->
                        com.competitivewords.core.model.MatchClockConfig(
                            mode = com.competitivewords.core.model.MatchClockMode.CHESS_CLOCK,
                            chessTotalSeconds = if (secs > 0) secs else 600
                        )
                }
            )
        }
        return resolved
    }

    fun buildCustomizedQuickPlay(
        settings: QuickPlaySettings,
        profile: PlayerProfile,
        savedRulesets: List<Ruleset>,
        installedLexicons: List<LexiconRef>,
        activeRuleset: Ruleset,
        res: Resources
    ): QuickPlaySetup {
        val clampedTier = settings.aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val oppCount = settings.opponentCount.coerceIn(1, 3)
        val resolvedRuleset = resolveQuickPlayRuleset(settings, savedRulesets, installedLexicons, activeRuleset)
        val baseLabel = AppLocalization.computerSeatName(res, clampedTier)
        val seats = buildList {
            add(PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN))
            for (i in 1..oppCount) {
                val seatName = if (oppCount == 1) baseLabel else "$baseLabel #$i"
                val botId = if (i == 1) "ai-tier-$clampedTier" else "ai-tier-$clampedTier-$i"
                add(
                    PlayerSeat(
                        seatIndex = i,
                        playerId = botId,
                        displayName = seatName,
                        kind = PlayerKind.AI,
                        aiTier = clampedTier,
                        aiRunnerPeerId = profile.publicKeyHex,
                        aiStyle = settings.aiStyle
                    )
                )
            }
        }
        return QuickPlaySetup(ruleset = resolvedRuleset, seats = seats)
    }

    fun buildQuickMatchVsAiSeats(
        aiTier: Int,
        aiStyle: AiStyle,
        profile: PlayerProfile,
        res: Resources
    ): List<PlayerSeat> {
        val clamped = aiTier.coerceIn(AiDifficulty.MIN_LEVEL, AiDifficulty.MAX_LEVEL)
        val label = AppLocalization.computerSeatName(res, clamped)
        return listOf(
            PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
            PlayerSeat(
                seatIndex = 1,
                playerId = "ai-tier-$clamped",
                displayName = label,
                kind = PlayerKind.AI,
                aiTier = clamped,
                aiRunnerPeerId = profile.publicKeyHex,
                aiStyle = aiStyle
            )
        )
    }

    fun buildDailyChallengeMatch(
        isoDate: String,
        profile: PlayerProfile,
        installedLexicons: List<LexiconRef>,
        activeRuleset: Ruleset,
        dailyProgress: DailyChallengeProgress,
        res: Resources
    ): BuiltMatchBundle {
        val isDailyReplay = dailyProgress.isDateCompleted(isoDate)
        val langCode = activeRuleset.languageCodes.firstOrNull() ?: "en"
        val matchingRefs = installedLexicons.filter { it.languageCode == langCode }
            .ifEmpty { installedLexicons.take(1) }
        val spec = DailyChallengeGenerator.buildDailySpec(
            isoDate = isoDate,
            languageCode = matchingRefs.firstOrNull()?.languageCode ?: "en",
            lexiconRefs = matchingRefs
        )
        val lex = lexiconRepo.buildCompositeLexicon(
            lexiconIds = spec.ruleset.lexiconRefs.map { it.id },
            splitDigraphs = false,
            overrides = spec.ruleset.wordOverrides
        )
        val bagQueue = ArrayDeque(spec.shuffledBag)
        val aiName = AppLocalization.computerSeatName(res, spec.aiTier)
        val seats = listOf(
            PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN),
            PlayerSeat(
                seatIndex = 1,
                playerId = "daily-ai-${spec.isoDate}",
                displayName = aiName,
                kind = PlayerKind.AI,
                aiTier = spec.aiTier,
                aiRunnerPeerId = profile.publicKeyHex,
                aiStyle = spec.aiStyle
            )
        )
        val racks = mutableMapOf<Int, List<Tile>>()
        val counts = mutableMapOf<Int, Int>()
        for (seat in seats) {
            val drawn = drawTiles(bagQueue, spec.ruleset.rackSize)
            racks[seat.seatIndex] = drawn
            counts[seat.seatIndex] = drawn.size
        }
        val state = MatchEngine.createInitialState(
            matchId = "daily-${spec.isoDate}-${UUID.randomUUID().toString().take(8)}",
            ruleset = spec.ruleset,
            seats = seats,
            initialRacks = racks,
            initialRackCounts = counts,
            remainingBagCount = bagQueue.size
        )
        return BuiltMatchBundle(
            state = state,
            lexicon = lex,
            remainingBagTiles = bagQueue,
            initialBagTiles = spec.shuffledBag.toList(),
            dailyIsoDate = spec.isoDate,
            isReplay = isDailyReplay
        )
    }

    fun buildSolitaireMatch(
        profile: PlayerProfile,
        ruleset: Ruleset,
        installedLexicons: List<LexiconRef> = emptyList()
    ): BuiltMatchBundle {
        val seats = listOf(PlayerSeat(0, profile.publicKeyHex, profile.displayName, PlayerKind.HUMAN))
        // Pass installed packs so a ruleset with no explicit lexiconRefs resolves by its languages
        // (instead of falling back to English).
        val lex = buildCompositeLexicon(ruleset, ruleset.wordOverrides, installedLexicons)
        val dist = LanguageRegistry.resolveTileDistribution(ruleset)
        val shuffled = dist.expandToBagTiles().shuffled(Random.Default)
        val bagQueue = ArrayDeque(shuffled)
        val drawn = drawTiles(bagQueue, ruleset.rackSize)
        val state = MatchEngine.createInitialState(
            matchId = "solitaire-${UUID.randomUUID().toString().take(12)}",
            ruleset = ruleset,
            seats = seats,
            initialRacks = mapOf(0 to drawn),
            initialRackCounts = mapOf(0 to drawn.size),
            remainingBagCount = bagQueue.size
        )
        return BuiltMatchBundle(
            state = state,
            lexicon = lex,
            remainingBagTiles = bagQueue,
            initialBagTiles = shuffled,
            dailyIsoDate = null,
            isReplay = false
        )
    }

    fun buildOrderedBagMatch(
        ruleset: Ruleset,
        seats: List<PlayerSeat>,
        orderedBag: List<Tile>,
        isSameTilesReplay: Boolean
    ): BuiltMatchBundle {
        val lex = buildCompositeLexicon(ruleset, ruleset.wordOverrides)
        val bagQueue = ArrayDeque(orderedBag)
        val racks = mutableMapOf<Int, List<Tile>>()
        val counts = mutableMapOf<Int, Int>()
        for (seat in seats) {
            val drawn = drawTiles(bagQueue, ruleset.rackSize)
            racks[seat.seatIndex] = drawn
            counts[seat.seatIndex] = drawn.size
        }
        val state = MatchEngine.createInitialState(
            matchId = UUID.randomUUID().toString(),
            ruleset = ruleset,
            seats = seats,
            initialRacks = racks,
            initialRackCounts = counts,
            remainingBagCount = bagQueue.size
        )
        return BuiltMatchBundle(
            state = state,
            lexicon = lex,
            remainingBagTiles = bagQueue,
            initialBagTiles = orderedBag.toList(),
            dailyIsoDate = null,
            isReplay = isSameTilesReplay
        )
    }

    fun buildCompositeLexicon(
        ruleset: Ruleset,
        overrides: WordOverrideList = ruleset.wordOverrides,
        installedLexicons: List<LexiconRef> = emptyList()
    ): CompositeLexicon {
        val lexIds = ruleset.lexiconRefs.map { it.id }.ifEmpty {
            ruleset.languageCodes.mapNotNull { lang ->
                installedLexicons.firstOrNull { it.languageCode.equals(lang, ignoreCase = true) }?.id
            }.ifEmpty { installedLexicons.take(1).map { it.id } }
        }
        return lexiconRepo.buildCompositeLexicon(
            lexiconIds = lexIds,
            splitDigraphs = ruleset.splitDigraphsInMixedLanguage && ruleset.languageCodes.size > 1,
            overrides = overrides
        )
    }

    private fun drawTiles(queue: ArrayDeque<Tile>, count: Int): List<Tile> = buildList {
        repeat(minOf(count, queue.size)) {
            add(queue.removeFirst())
        }
    }
}
