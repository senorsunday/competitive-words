package com.competitivewords.core.engine

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.TurnRecord

/**
 * Catalog of all 29 single-use tactical items in **Item Mode**, along with varied,
 * skill-and-discovery unlock challenges (100% earned by playing — no tedious grind walls)
 * and power-calibrated base drop weights.
 *
 * **Tile Stacker** ([ItemType.OVERWRITE_TILE]) is the sole starter item; the remaining 28 items
 * each have a single, distinct unlock challenge spanning wordplay tricks, target words,
 * palindromes, long words (up to 8+ letters), valid 2×2 / 3×3 crossword grids, and light milestones.
 */
enum class ItemRarity {
    STARTER,
    UNCOMMON,
    RARE,
    EPIC
}

enum class ItemTargetKind {
    NONE,
    OPPONENT_SEAT,
    ANY_SEAT,
    LETTER_TO_BAN,
    BANNED_LETTER_TO_UNBAN,
    RACK_TILE,
    RACK_TILES_MULTI,
    VOWEL_OR_CONSONANT,
    HOTSPOT_COORD,
    CAGED_COORD,
    BOARD_WORD
}

enum class ItemType(
    val id: String,
    val badgeGlyph: String,
    val rarity: ItemRarity,
    val targetKind: ItemTargetKind,
    /** Tactical benefit strength on a 1..5 scale (1 = light intel/utility, 5 = game-defining spike). */
    val powerRating: Int,
    /**
     * Base drop weight inversely calibrated to [powerRating] so high-impact items drop noticeably
     * less frequently than light utility/intel items.
     */
    val baseDropWeight: Double,
    val requiredMatchesPlayed: Int = 0,
    val requiredMatchesWon: Int = 0,
    val requiredTotalPoints: Int = 0,
    val requiredTotalWords: Int = 0,
    val requiredItemsUsed: Int = 0,
    val requiredBestWordScore: Int = 0,
    val requiredLongestWordLength: Int = 0,
    val requiredItemDropsClaimed: Int = 0,
    val requiredStackedTilesPlayed: Int = 0,
    val requiredDistinctItemsUsed: Int = 0,
    val requiredMultiWordsInTurn: Int = 0,
    val requiredPalindromesPlayed: Int = 0,
    val requiredGrid2x2Count: Int = 0,
    val requiredGrid3x3Count: Int = 0,
    val requiredDoubleLetterWords: Int = 0,
    val requiredHighValueTileWords: Int = 0,
    val requiredBlankTileWords: Int = 0,
    val requiredEdgePlays: Int = 0,
    val requiredCornerPlays: Int = 0,
    /** Playing ANY one of these uppercase words satisfies the target-word unlock challenge. */
    val requiredTargetWordsAnyOf: List<String> = emptyList(),
    /** Official achievement whose completion unlocks this item (null for the Starter item). */
    val requiredAchievement: AchievementId? = null
) {
    // ---- Starter (1) ----
    OVERWRITE_TILE(
        id = "overwrite_tile",
        badgeGlyph = "⬆",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.NONE,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredAchievement = null
    ),

    // ---- Uncommon (10) — Quick, varied wordplay, board discoveries & existing achievements ----
    PEEK_RACK(
        id = "peek_rack",
        badgeGlyph = "👁",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.OPPONENT_SEAT,
        powerRating = 1,
        baseDropWeight = 18.0,
        requiredMatchesWon = 1,
        requiredAchievement = AchievementId.FIRST_VICTORY
    ),
    REVEAL_BAG(
        id = "reveal_bag",
        badgeGlyph = "🎒",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.NONE,
        powerRating = 1,
        baseDropWeight = 18.0,
        requiredItemDropsClaimed = 2,
        requiredAchievement = AchievementId.ITEM_DROP_HUNTER
    ),
    FREE_MULLIGAN(
        id = "free_mulligan",
        badgeGlyph = "↺",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.RACK_TILES_MULTI,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredDoubleLetterWords = 1,
        requiredAchievement = AchievementId.DOUBLE_LETTER_PLAY
    ),
    ROTATE_90(
        id = "rotate_90",
        badgeGlyph = "⟳",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.NONE,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredStackedTilesPlayed = 1,
        requiredAchievement = AchievementId.TILE_STACK_PLAY
    ),
    BALANCED_DRAFT(
        id = "balanced_draft",
        badgeGlyph = "⚖",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.VOWEL_OR_CONSONANT,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredMultiWordsInTurn = 2,
        requiredAchievement = AchievementId.DOUBLE_CROSS_PLAY
    ),
    DROP_BEACON(
        id = "drop_beacon",
        badgeGlyph = "✦",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.NONE,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredAchievement = AchievementId.ARCHITECT
    ),
    HOTSPOT_DOUBLE_LETTER(
        id = "hotspot_2l",
        badgeGlyph = "2L",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.HOTSPOT_COORD,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredBestWordScore = 18,
        requiredAchievement = AchievementId.SOLID_WORD_18
    ),
    BAN_LETTER(
        id = "ban_letter",
        badgeGlyph = "⊘",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.LETTER_TO_BAN,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredHighValueTileWords = 1,
        requiredAchievement = AchievementId.RARE_TILE_STRIKE
    ),
    UNBAN_LETTER(
        id = "unban_letter",
        badgeGlyph = "✓",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.BANNED_LETTER_TO_UNBAN,
        powerRating = 1,
        baseDropWeight = 18.0,
        requiredLongestWordLength = 5,
        requiredAchievement = AchievementId.FIVE_LETTER_WORD
    ),
    CAGE_BREAKER(
        id = "cage_breaker",
        badgeGlyph = "⚒",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.CAGED_COORD,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredEdgePlays = 1,
        requiredAchievement = AchievementId.EDGE_EXPLORER
    ),

    // ---- Rare (12) — Target words, palindromes, 2×2 grids & cross-mode achievements ----
    CAGED_WORDS(
        id = "caged_words",
        badgeGlyph = "⛓",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredGrid2x2Count = 1,
        requiredAchievement = AchievementId.GRID_2X2_BUILDER
    ),
    EXPAND_BOARD(
        id = "expand_board",
        badgeGlyph = "⤢",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredCornerPlays = 1,
        requiredAchievement = AchievementId.CORNER_CONQUEROR
    ),
    HOTSPOT_TRIPLE_LETTER(
        id = "hotspot_3l",
        badgeGlyph = "3L",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.HOTSPOT_COORD,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredTargetWordsAnyOf = listOf("STAR", "SUN", "MOON"),
        requiredAchievement = AchievementId.TARGET_CELESTIAL
    ),
    GILD_TILE(
        id = "gild_tile",
        badgeGlyph = "+4",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.RACK_TILE,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredTargetWordsAnyOf = listOf("GOLD", "GEM", "COIN"),
        requiredAchievement = AchievementId.TARGET_TREASURE
    ),
    OVERFLOW_RACK(
        id = "overflow_rack",
        badgeGlyph = "+3",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredLongestWordLength = 6,
        requiredAchievement = AchievementId.SIX_LETTER_WORD
    ),
    ISLAND_ANCHOR(
        id = "island_anchor",
        badgeGlyph = "⚓",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredAchievement = AchievementId.SOLITAIRE_250
    ),
    SHRINK_BOARD(
        id = "shrink_board",
        badgeGlyph = "⤡",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredAchievement = AchievementId.WRAP_NAVIGATOR
    ),
    WORD_ZAPPER(
        id = "word_zapper",
        badgeGlyph = "💥",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.BOARD_WORD,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredTargetWordsAnyOf = listOf("ZAP", "POW", "BOOM"),
        requiredAchievement = AchievementId.TARGET_ZAP
    ),
    SCRAMBLE_RACK(
        id = "scramble_rack",
        badgeGlyph = "⇄",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.ANY_SEAT,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredAchievement = AchievementId.FOUR_WAY_THINKER
    ),
    HOTSPOT_DOUBLE_WORD(
        id = "hotspot_2w",
        badgeGlyph = "2W",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.HOTSPOT_COORD,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredBestWordScore = 30,
        requiredAchievement = AchievementId.HOT_WORD_30
    ),
    DOUBLE_WORD_BLESSING(
        id = "double_word",
        badgeGlyph = "2×",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredPalindromesPlayed = 1,
        requiredAchievement = AchievementId.PALINDROME_PLAY
    ),
    TILE_CLONE(
        id = "tile_clone",
        badgeGlyph = "⧉",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.RACK_TILE,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredTargetWordsAnyOf = listOf("ECHO", "TWIN", "COPY"),
        requiredAchievement = AchievementId.TARGET_ECHO
    ),

    // ---- Epic (6) — Signature achievements (8+ letter word, 3×3 grid, Bingo, Mirror, Hard AI, 40+ word) ----
    EXTRA_TURN(
        id = "extra_turn",
        badgeGlyph = "+1",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.NONE,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredAchievement = AchievementId.FIRST_BINGO
    ),
    MIRROR_CHARM(
        id = "mirror_charm",
        badgeGlyph = "◈",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.NONE,
        powerRating = 4,
        baseDropWeight = 6.0,
        requiredAchievement = AchievementId.MIRROR_MASTER
    ),
    WORD_STEALER(
        id = "word_stealer",
        badgeGlyph = "💸",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.OPPONENT_SEAT,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredAchievement = AchievementId.BEAT_HARD_AI
    ),
    WILDCARD_FORGE(
        id = "wildcard_forge",
        badgeGlyph = "★",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.RACK_TILE,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredLongestWordLength = 8,
        requiredAchievement = AchievementId.OCTO_WORDSMITH
    ),
    HOTSPOT_TRIPLE_WORD(
        id = "hotspot_3w",
        badgeGlyph = "3W",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.HOTSPOT_COORD,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredGrid3x3Count = 1,
        requiredAchievement = AchievementId.GRID_3X3_MASTER
    ),
    BLITZ_FRENZY(
        id = "blitz_frenzy",
        badgeGlyph = "⚡",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.NONE,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredBestWordScore = 40,
        requiredAchievement = AchievementId.BIG_WORD_40
    );

    /** Returns the [BonusSquareType] planted by Hotspot Seed variants, or null for non-hotspot items. */
    val hotspotBonusType: BonusSquareType?
        get() = when (this) {
            HOTSPOT_DOUBLE_LETTER -> BonusSquareType.DOUBLE_LETTER
            HOTSPOT_TRIPLE_LETTER -> BonusSquareType.TRIPLE_LETTER
            HOTSPOT_DOUBLE_WORD -> BonusSquareType.DOUBLE_WORD
            HOTSPOT_TRIPLE_WORD -> BonusSquareType.TRIPLE_WORD
            else -> null
        }

    companion object {
        fun fromId(id: String): ItemType? = entries.firstOrNull { it.id == id }

        /** Returns the Item Mode item unlocked by [achievementId], or null if none is bound to it. */
        fun forAchievement(achievementId: AchievementId): ItemType? =
            entries.firstOrNull { it.requiredAchievement == achievementId }

        /** All uppercase words referenced by any item's target-word unlock challenge. */
        val allCatalogTargetWords: Set<String> = entries
            .flatMap { it.requiredTargetWordsAnyOf }
            .map { it.uppercase() }
            .toSet()
    }
}

/**
 * Single-use instance of an item held in a player's inventory.
 */
data class ItemInstance(
    val instanceId: Int,
    val type: ItemType
)

/**
 * Pure-Kotlin snapshot of skill & board-geometry feats observed on a single valid word play.
 */
data class PlayUnlockObservation(
    val bestWordScore: Int = 0,
    val longestWordLength: Int = 0,
    val wordsFormedInTurn: Int = 0,
    val palindromesPlayed: Int = 0,
    val grid2x2Formed: Boolean = false,
    val grid3x3Formed: Boolean = false,
    val doubleLetterWordPlayed: Boolean = false,
    val highValueTilePlayed: Boolean = false,
    val blankTilePlayed: Boolean = false,
    val edgeTilePlayed: Boolean = false,
    val cornerTilePlayed: Boolean = false,
    val playedWordsUpper: Set<String> = emptySet()
)

/**
 * Detects wordplay tricks (palindromes, 8+ letter words, double letters, target words,
 * rare/blank tiles) and board-geometry feats (valid 2×2 / 3×3 grids, edges, corners)
 * on any committed Item Mode play.
 */
object ItemUnlockFeatDetector {

    const val MIN_PALINDROME_LENGTH: Int = 3
    const val HIGH_VALUE_TILE_MIN_POINTS: Int = 8

    fun isPalindromeWord(word: String): Boolean {
        val clean = word.trim().uppercase()
        if (clean.length < MIN_PALINDROME_LENGTH) return false
        return clean == clean.reversed()
    }

    fun hasDoubleLetter(word: String): Boolean {
        val clean = word.trim().uppercase()
        if (clean.length < 2) return false
        for (i in 0 until clean.lastIndex) {
            if (clean[i] == clean[i + 1]) return true
        }
        return false
    }

    /**
     * Returns true if any newly placed coordinate in [placedCoords] participates in a completely
     * filled [gridSize]×[gridSize] square block on [board]. Because [board] only contains
     * lexicon-validated plays, every row and column through the block forms valid dictionary words.
     */
    /**
     * True when a fully filled [gridSize]×[gridSize] block that contains a placed tile reads as a
     * word square: every in-block row and every in-block column is accepted by [isWord].
     * Each size is judged on its own, since valid 3-letter lines say nothing about the 2×2 blocks inside.
     */
    fun hasValidGridContaining(
        board: Board,
        placedCoords: Set<Coord>,
        gridSize: Int,
        isWord: (String) -> Boolean
    ): Boolean {
        if (gridSize <= 1 || placedCoords.isEmpty()) return false
        if (board.width < gridSize || board.height < gridSize) return false
        val checkedOrigins = HashSet<Coord>()
        for (c in placedCoords) {
            for (dx in 0 until gridSize) {
                for (dy in 0 until gridSize) {
                    val ox = c.x - dx
                    val oy = c.y - dy
                    if (ox < 0 || oy < 0 || ox + gridSize > board.width || oy + gridSize > board.height) continue
                    val origin = Coord(ox, oy)
                    if (!checkedOrigins.add(origin)) continue
                    if (isWordSquareAt(board, ox, oy, gridSize, isWord)) return true
                }
            }
        }
        return false
    }

    private fun isWordSquareAt(board: Board, ox: Int, oy: Int, n: Int, isWord: (String) -> Boolean): Boolean {
        val letters = Array(n) { arrayOfNulls<String>(n) }
        for (iy in 0 until n) {
            for (ix in 0 until n) {
                val sym = board.tileAt(Coord(ox + ix, oy + iy))?.tile?.effectiveSymbol
                if (sym.isNullOrEmpty()) return false
                letters[iy][ix] = sym
            }
        }
        for (iy in 0 until n) {
            if (!isWord((0 until n).joinToString("") { letters[iy][it]!! }.uppercase())) return false
        }
        for (ix in 0 until n) {
            if (!isWord((0 until n).joinToString("") { letters[it][ix]!! }.uppercase())) return false
        }
        return true
    }

    fun inspectPlay(
        boardAfterPlay: Board,
        turnRecord: TurnRecord?,
        placedCoords: Set<Coord>,
        fallbackScoreDelta: Int = 0,
        isWord: (String) -> Boolean
    ): PlayUnlockObservation {
        val words = turnRecord?.formedWords.orEmpty()
        val upperWords = words.map { it.word.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
        val longest = upperWords.maxOfOrNull { it.length } ?: 0
        // Use the best individual word score; the turn total can include several words and the
        // full-rack bonus, which would unlock word-score requirements no single word met.
        val score = words.maxOfOrNull { it.score }?.coerceAtLeast(0) ?: 0
        val palindromes = upperWords.count { isPalindromeWord(it) }
        val doubleLetter = upperWords.any { hasDoubleLetter(it) }
        val placedTiles = placedCoords.mapNotNull { boardAfterPlay.tileAt(it)?.tile }
        val highValue = placedTiles.any { !it.isBlank && it.points >= HIGH_VALUE_TILE_MIN_POINTS }
        val blankPlayed = placedTiles.any { it.isBlank }
        val maxX = boardAfterPlay.width - 1
        val maxY = boardAfterPlay.height - 1
        val edgePlayed = placedCoords.any { c -> c.x == 0 || c.y == 0 || c.x == maxX || c.y == maxY }
        val cornerPlayed = placedCoords.any { c -> (c.x == 0 || c.x == maxX) && (c.y == 0 || c.y == maxY) }
        val grid3x3 = hasValidGridContaining(boardAfterPlay, placedCoords, 3, isWord)
        val grid2x2 = hasValidGridContaining(boardAfterPlay, placedCoords, 2, isWord)

        return PlayUnlockObservation(
            bestWordScore = score,
            longestWordLength = longest,
            wordsFormedInTurn = words.size,
            palindromesPlayed = palindromes,
            grid2x2Formed = grid2x2,
            grid3x3Formed = grid3x3,
            doubleLetterWordPlayed = doubleLetter,
            highValueTilePlayed = highValue,
            blankTilePlayed = blankPlayed,
            edgeTilePlayed = edgePlayed,
            cornerTilePlayed = cornerPlayed,
            playedWordsUpper = upperWords
        )
    }
}

/**
 * Persistent player unlock progression & per-item usage history for Item Mode.
 */
data class ItemUnlockProgress(
    val matchesPlayed: Int = 0,
    val matchesWon: Int = 0,
    val totalPointsScored: Int = 0,
    val totalWordsPlayed: Int = 0,
    val totalItemsUsed: Int = 0,
    val bestSingleWordScore: Int = 0,
    val longestWordLength: Int = 0,
    val itemDropsClaimed: Int = 0,
    val stackedTilesPlayed: Int = 0,
    val maxWordsInSinglePlay: Int = 0,
    val palindromesPlayed: Int = 0,
    val grid2x2Count: Int = 0,
    val grid3x3Count: Int = 0,
    val doubleLetterWordsPlayed: Int = 0,
    val highValueTileWordsPlayed: Int = 0,
    val blankTileWordsPlayed: Int = 0,
    val edgeTilesPlayed: Int = 0,
    val cornerTilesPlayed: Int = 0,
    val playedTargetWords: Set<String> = emptySet(),
    val itemUsageCounts: Map<String, Int> = emptyMap(),
    val unlockedItemIds: Set<String> = starterItemIds(),
    val unlockedAchievementIds: Set<AchievementId> = emptySet(),
    val sandboxAllUnlocked: Boolean = false
) {
    fun distinctItemsUsedCount(): Int = itemUsageCounts.count { it.value > 0 }

    fun usageCount(type: ItemType): Int = (itemUsageCounts[type.id] ?: 0).coerceAtLeast(0)

    fun hasPlayedTargetWordFor(type: ItemType): Boolean {
        if (type.requiredTargetWordsAnyOf.isEmpty()) return true
        return type.requiredTargetWordsAnyOf.any { it.uppercase() in playedTargetWords }
    }

    private fun hasInlineItemProgressRequirement(type: ItemType): Boolean =
        type.requiredMatchesPlayed > 0 ||
            type.requiredMatchesWon > 0 ||
            type.requiredTotalPoints > 0 ||
            type.requiredTotalWords > 0 ||
            type.requiredItemsUsed > 0 ||
            type.requiredBestWordScore > 0 ||
            type.requiredLongestWordLength > 0 ||
            type.requiredItemDropsClaimed > 0 ||
            type.requiredStackedTilesPlayed > 0 ||
            type.requiredDistinctItemsUsed > 0 ||
            type.requiredMultiWordsInTurn > 0 ||
            type.requiredPalindromesPlayed > 0 ||
            type.requiredGrid2x2Count > 0 ||
            type.requiredGrid3x3Count > 0 ||
            type.requiredDoubleLetterWords > 0 ||
            type.requiredHighValueTileWords > 0 ||
            type.requiredBlankTileWords > 0 ||
            type.requiredEdgePlays > 0 ||
            type.requiredCornerPlays > 0 ||
            type.requiredTargetWordsAnyOf.isNotEmpty()

    fun isUnlocked(type: ItemType): Boolean {
        if (sandboxAllUnlocked) return true
        if (type.id in unlockedItemIds) return true
        return meetsRequirement(type)
    }

    fun meetsRequirement(type: ItemType): Boolean {
        val ach = type.requiredAchievement
        if (ach == null) return true
        if (ach in unlockedAchievementIds) return true
        if (!hasInlineItemProgressRequirement(type)) return false
        return matchesPlayed >= type.requiredMatchesPlayed &&
            matchesWon >= type.requiredMatchesWon &&
            totalPointsScored >= type.requiredTotalPoints &&
            totalWordsPlayed >= type.requiredTotalWords &&
            totalItemsUsed >= type.requiredItemsUsed &&
            bestSingleWordScore >= type.requiredBestWordScore &&
            longestWordLength >= type.requiredLongestWordLength &&
            itemDropsClaimed >= type.requiredItemDropsClaimed &&
            stackedTilesPlayed >= type.requiredStackedTilesPlayed &&
            distinctItemsUsedCount() >= type.requiredDistinctItemsUsed &&
            maxWordsInSinglePlay >= type.requiredMultiWordsInTurn &&
            palindromesPlayed >= type.requiredPalindromesPlayed &&
            grid2x2Count >= type.requiredGrid2x2Count &&
            grid3x3Count >= type.requiredGrid3x3Count &&
            doubleLetterWordsPlayed >= type.requiredDoubleLetterWords &&
            highValueTileWordsPlayed >= type.requiredHighValueTileWords &&
            blankTileWordsPlayed >= type.requiredBlankTileWords &&
            edgeTilesPlayed >= type.requiredEdgePlays &&
            cornerTilesPlayed >= type.requiredCornerPlays &&
            hasPlayedTargetWordFor(type)
    }

    /**
     * Returns overall `[0f..1f]` progress toward unlocking [type], preferring the linked
     * [achievementProgress] when supplied so Item Vault and Achievements stay 100% consistent.
     */
    fun progressFraction(type: ItemType, achievementProgress: AchievementProgress? = null): Float {
        if (isUnlocked(type)) return 1f
        if (achievementProgress != null && type.requiredAchievement == achievementProgress.id) {
            return achievementProgress.progressFraction
        }
        val parts = mutableListOf<Float>()
        if (type.requiredMatchesPlayed > 0) {
            parts.add((matchesPlayed.toFloat() / type.requiredMatchesPlayed).coerceIn(0f, 1f))
        }
        if (type.requiredMatchesWon > 0) {
            parts.add((matchesWon.toFloat() / type.requiredMatchesWon).coerceIn(0f, 1f))
        }
        if (type.requiredTotalPoints > 0) {
            parts.add((totalPointsScored.toFloat() / type.requiredTotalPoints).coerceIn(0f, 1f))
        }
        if (type.requiredTotalWords > 0) {
            parts.add((totalWordsPlayed.toFloat() / type.requiredTotalWords).coerceIn(0f, 1f))
        }
        if (type.requiredItemsUsed > 0) {
            parts.add((totalItemsUsed.toFloat() / type.requiredItemsUsed).coerceIn(0f, 1f))
        }
        if (type.requiredBestWordScore > 0) {
            parts.add((bestSingleWordScore.toFloat() / type.requiredBestWordScore).coerceIn(0f, 1f))
        }
        if (type.requiredLongestWordLength > 0) {
            parts.add((longestWordLength.toFloat() / type.requiredLongestWordLength).coerceIn(0f, 1f))
        }
        if (type.requiredItemDropsClaimed > 0) {
            parts.add((itemDropsClaimed.toFloat() / type.requiredItemDropsClaimed).coerceIn(0f, 1f))
        }
        if (type.requiredStackedTilesPlayed > 0) {
            parts.add((stackedTilesPlayed.toFloat() / type.requiredStackedTilesPlayed).coerceIn(0f, 1f))
        }
        if (type.requiredDistinctItemsUsed > 0) {
            parts.add((distinctItemsUsedCount().toFloat() / type.requiredDistinctItemsUsed).coerceIn(0f, 1f))
        }
        if (type.requiredMultiWordsInTurn > 0) {
            parts.add((maxWordsInSinglePlay.toFloat() / type.requiredMultiWordsInTurn).coerceIn(0f, 1f))
        }
        if (type.requiredPalindromesPlayed > 0) {
            parts.add((palindromesPlayed.toFloat() / type.requiredPalindromesPlayed).coerceIn(0f, 1f))
        }
        if (type.requiredGrid2x2Count > 0) {
            parts.add((grid2x2Count.toFloat() / type.requiredGrid2x2Count).coerceIn(0f, 1f))
        }
        if (type.requiredGrid3x3Count > 0) {
            parts.add((grid3x3Count.toFloat() / type.requiredGrid3x3Count).coerceIn(0f, 1f))
        }
        if (type.requiredDoubleLetterWords > 0) {
            parts.add((doubleLetterWordsPlayed.toFloat() / type.requiredDoubleLetterWords).coerceIn(0f, 1f))
        }
        if (type.requiredHighValueTileWords > 0) {
            parts.add((highValueTileWordsPlayed.toFloat() / type.requiredHighValueTileWords).coerceIn(0f, 1f))
        }
        if (type.requiredBlankTileWords > 0) {
            parts.add((blankTileWordsPlayed.toFloat() / type.requiredBlankTileWords).coerceIn(0f, 1f))
        }
        if (type.requiredEdgePlays > 0) {
            parts.add((edgeTilesPlayed.toFloat() / type.requiredEdgePlays).coerceIn(0f, 1f))
        }
        if (type.requiredCornerPlays > 0) {
            parts.add((cornerTilesPlayed.toFloat() / type.requiredCornerPlays).coerceIn(0f, 1f))
        }
        if (type.requiredTargetWordsAnyOf.isNotEmpty()) {
            parts.add(if (hasPlayedTargetWordFor(type)) 1f else 0f)
        }
        if (parts.isEmpty()) {
            return if (type.requiredAchievement == null) 1f else 0f
        }
        return (parts.sum() / parts.size).coerceIn(0f, 1f)
    }

    /**
     * Synchronizes item unlocks with the set of officially unlocked [AchievementId]s so earning
     * an achievement in any game mode unlocks its linked Item Mode item immediately.
     */
    fun withSyncedAchievements(unlockedAchievements: Set<AchievementId>): Pair<ItemUnlockProgress, List<ItemType>> {
        val before = unlockedItems().toSet()
        val mergedAch = unlockedAchievementIds + unlockedAchievements
        val updated = copy(unlockedAchievementIds = mergedAch)
        val newlyUnlocked = ItemType.entries.filter { it !in before && updated.meetsRequirement(it) }
        val persistedIds = updated.unlockedItemIds + newlyUnlocked.map { it.id }
        return updated.copy(unlockedItemIds = persistedIds) to newlyUnlocked
    }

    fun unlockedItems(): List<ItemType> = ItemType.entries.filter { isUnlocked(it) }

    fun lockedItems(): List<ItemType> = ItemType.entries.filterNot { isUnlocked(it) }

    /**
     * Recomputes newly unlocked items after incrementing stats and recording observed feats,
     * returning the updated progress and the list of items unlocked by this delta.
     */
    fun withRecordedActivity(
        matchesPlayedDelta: Int = 0,
        matchesWonDelta: Int = 0,
        pointsDelta: Int = 0,
        wordsDelta: Int = 0,
        itemsUsedDelta: Int = 0,
        bestWordScoreObserved: Int = 0,
        longestWordLengthObserved: Int = 0,
        itemDropsClaimedDelta: Int = 0,
        stackedTilesPlayedDelta: Int = 0,
        wordsFormedInTurnObserved: Int = 0,
        palindromesPlayedDelta: Int = 0,
        grid2x2Delta: Int = 0,
        grid3x3Delta: Int = 0,
        doubleLetterWordsDelta: Int = 0,
        highValueTileWordsDelta: Int = 0,
        blankTileWordsDelta: Int = 0,
        edgeTilesDelta: Int = 0,
        cornerTilesDelta: Int = 0,
        playedWordsUpper: Set<String> = emptySet(),
        usedItemType: ItemType? = null
    ): Pair<ItemUnlockProgress, List<ItemType>> {
        val before = unlockedItems().toSet()
        val effectiveItemsDelta = if (usedItemType != null) maxOf(itemsUsedDelta, 1) else itemsUsedDelta
        val nextUsageCounts = if (usedItemType != null) {
            val prev = (itemUsageCounts[usedItemType.id] ?: 0).coerceAtLeast(0)
            itemUsageCounts + (usedItemType.id to (prev + 1))
        } else {
            itemUsageCounts
        }
        val matchingTargets = playedWordsUpper
            .map { it.trim().uppercase() }
            .filter { it in ItemType.allCatalogTargetWords }
        val updated = copy(
            matchesPlayed = matchesPlayed + matchesPlayedDelta.coerceAtLeast(0),
            matchesWon = matchesWon + matchesWonDelta.coerceAtLeast(0),
            totalPointsScored = totalPointsScored + pointsDelta.coerceAtLeast(0),
            totalWordsPlayed = totalWordsPlayed + wordsDelta.coerceAtLeast(0),
            totalItemsUsed = totalItemsUsed + effectiveItemsDelta.coerceAtLeast(0),
            bestSingleWordScore = maxOf(bestSingleWordScore, bestWordScoreObserved),
            longestWordLength = maxOf(longestWordLength, longestWordLengthObserved),
            itemDropsClaimed = itemDropsClaimed + itemDropsClaimedDelta.coerceAtLeast(0),
            stackedTilesPlayed = stackedTilesPlayed + stackedTilesPlayedDelta.coerceAtLeast(0),
            maxWordsInSinglePlay = maxOf(maxWordsInSinglePlay, wordsFormedInTurnObserved),
            palindromesPlayed = palindromesPlayed + palindromesPlayedDelta.coerceAtLeast(0),
            grid2x2Count = grid2x2Count + grid2x2Delta.coerceAtLeast(0),
            grid3x3Count = grid3x3Count + grid3x3Delta.coerceAtLeast(0),
            doubleLetterWordsPlayed = doubleLetterWordsPlayed + doubleLetterWordsDelta.coerceAtLeast(0),
            highValueTileWordsPlayed = highValueTileWordsPlayed + highValueTileWordsDelta.coerceAtLeast(0),
            blankTileWordsPlayed = blankTileWordsPlayed + blankTileWordsDelta.coerceAtLeast(0),
            edgeTilesPlayed = edgeTilesPlayed + edgeTilesDelta.coerceAtLeast(0),
            cornerTilesPlayed = cornerTilesPlayed + cornerTilesDelta.coerceAtLeast(0),
            playedTargetWords = playedTargetWords + matchingTargets,
            itemUsageCounts = nextUsageCounts
        )
        val newlyUnlocked = ItemType.entries.filter { it !in before && updated.meetsRequirement(it) }
        val persistedIds = updated.unlockedItemIds + newlyUnlocked.map { it.id }
        return updated.copy(unlockedItemIds = persistedIds) to newlyUnlocked
    }

    companion object {
        fun starterItemIds(): Set<String> = ItemType.entries
            .filter { it.rarity == ItemRarity.STARTER }
            .map { it.id }
            .toSet()
    }
}
