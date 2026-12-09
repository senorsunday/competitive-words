package com.competitivewords.core.engine

/**
 * Catalog of all 15 single-use tactical items in **Item Mode**, along with gameplay-based
 * multi-match unlock progression (100% earned by playing — zero monetization or randomness gates)
 * and power-calibrated base drop weights.
 *
 * **Tile Stacker** ([ItemType.OVERWRITE_TILE]) is the sole starter item; the remaining 14 items
 * unlock gradually across matches through compound gameplay milestones so players cannot unlock
 * the entire catalog in a single game.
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
    RACK_TILE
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
    val requiredDistinctItemsUsed: Int = 0
) {
    OVERWRITE_TILE(
        id = "overwrite_tile",
        badgeGlyph = "⬆",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.NONE,
        powerRating = 3,
        baseDropWeight = 11.0
    ),
    PEEK_RACK(
        id = "peek_rack",
        badgeGlyph = "👁",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.OPPONENT_SEAT,
        powerRating = 1,
        baseDropWeight = 18.0,
        requiredTotalWords = 8
    ),
    REVEAL_BAG(
        id = "reveal_bag",
        badgeGlyph = "🎒",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.NONE,
        powerRating = 1,
        baseDropWeight = 18.0,
        requiredItemDropsClaimed = 3
    ),
    ROTATE_90(
        id = "rotate_90",
        badgeGlyph = "⟳",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.NONE,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredMatchesPlayed = 1,
        requiredStackedTilesPlayed = 2
    ),
    BAN_LETTER(
        id = "ban_letter",
        badgeGlyph = "⊘",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.LETTER_TO_BAN,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredMatchesPlayed = 2,
        requiredTotalWords = 20
    ),
    UNBAN_LETTER(
        id = "unban_letter",
        badgeGlyph = "✓",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.BANNED_LETTER_TO_UNBAN,
        powerRating = 1,
        baseDropWeight = 18.0,
        requiredItemsUsed = 6,
        requiredLongestWordLength = 6
    ),
    CAGED_WORDS(
        id = "caged_words",
        badgeGlyph = "⛓",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredMatchesPlayed = 3,
        requiredTotalPoints = 600
    ),
    OVERFLOW_RACK(
        id = "overflow_rack",
        badgeGlyph = "+3",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredMatchesPlayed = 4,
        requiredItemDropsClaimed = 10
    ),
    EXPAND_BOARD(
        id = "expand_board",
        badgeGlyph = "⤢",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 2,
        baseDropWeight = 14.0,
        requiredMatchesWon = 2,
        requiredTotalWords = 45
    ),
    SHRINK_BOARD(
        id = "shrink_board",
        badgeGlyph = "⤡",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 3,
        baseDropWeight = 11.0,
        requiredMatchesPlayed = 5,
        requiredDistinctItemsUsed = 4
    ),
    SCRAMBLE_RACK(
        id = "scramble_rack",
        badgeGlyph = "⇄",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.ANY_SEAT,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredMatchesWon = 3,
        requiredItemsUsed = 15
    ),
    DOUBLE_WORD_BLESSING(
        id = "double_word",
        badgeGlyph = "2×",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        powerRating = 4,
        baseDropWeight = 7.5,
        requiredBestWordScore = 30,
        requiredTotalPoints = 1400
    ),
    EXTRA_TURN(
        id = "extra_turn",
        badgeGlyph = "+1",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.NONE,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredMatchesWon = 5,
        requiredTotalPoints = 2200
    ),
    WILDCARD_FORGE(
        id = "wildcard_forge",
        badgeGlyph = "★",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.RACK_TILE,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredMatchesWon = 6,
        requiredLongestWordLength = 7,
        requiredDistinctItemsUsed = 6
    ),
    BLITZ_FRENZY(
        id = "blitz_frenzy",
        badgeGlyph = "⚡",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.NONE,
        powerRating = 5,
        baseDropWeight = 4.5,
        requiredMatchesWon = 8,
        requiredItemsUsed = 30
    );

    companion object {
        fun fromId(id: String): ItemType? = entries.firstOrNull { it.id == id }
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
    val itemUsageCounts: Map<String, Int> = emptyMap(),
    val unlockedItemIds: Set<String> = starterItemIds(),
    val sandboxAllUnlocked: Boolean = false
) {
    fun distinctItemsUsedCount(): Int = itemUsageCounts.count { it.value > 0 }

    fun usageCount(type: ItemType): Int = (itemUsageCounts[type.id] ?: 0).coerceAtLeast(0)

    fun isUnlocked(type: ItemType): Boolean {
        if (sandboxAllUnlocked) return true
        if (type.id in unlockedItemIds) return true
        return meetsRequirement(type)
    }

    fun meetsRequirement(type: ItemType): Boolean {
        return matchesPlayed >= type.requiredMatchesPlayed &&
            matchesWon >= type.requiredMatchesWon &&
            totalPointsScored >= type.requiredTotalPoints &&
            totalWordsPlayed >= type.requiredTotalWords &&
            totalItemsUsed >= type.requiredItemsUsed &&
            bestSingleWordScore >= type.requiredBestWordScore &&
            longestWordLength >= type.requiredLongestWordLength &&
            itemDropsClaimed >= type.requiredItemDropsClaimed &&
            stackedTilesPlayed >= type.requiredStackedTilesPlayed &&
            distinctItemsUsedCount() >= type.requiredDistinctItemsUsed
    }

    /**
     * Returns overall `[0f..1f]` progress toward unlocking [type], averaging across every active
     * requirement when an item has compound criteria.
     */
    fun progressFraction(type: ItemType): Float {
        if (isUnlocked(type)) return 1f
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
        if (parts.isEmpty()) return 1f
        return (parts.sum() / parts.size).coerceIn(0f, 1f)
    }

    fun unlockedItems(): List<ItemType> = ItemType.entries.filter { isUnlocked(it) }

    fun lockedItems(): List<ItemType> = ItemType.entries.filterNot { isUnlocked(it) }

    /**
     * Recomputes newly unlocked items after incrementing stats, returning the updated progress
     * and the list of items unlocked by this delta.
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
