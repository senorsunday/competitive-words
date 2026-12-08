package com.competitivewords.core.engine

/**
 * Catalog of all 14 single-use tactical items in **Item Mode**, along with gameplay-based
 * unlock progression (100% earned by playing — zero monetization or randomness gates).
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
    val requiredMatchesPlayed: Int = 0,
    val requiredMatchesWon: Int = 0,
    val requiredTotalPoints: Int = 0,
    val requiredTotalWords: Int = 0,
    val requiredItemsUsed: Int = 0
) {
    ROTATE_90(
        id = "rotate_90",
        badgeGlyph = "⟳",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.NONE
    ),
    OVERWRITE_TILE(
        id = "overwrite_tile",
        badgeGlyph = "⬆",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.NONE
    ),
    PEEK_RACK(
        id = "peek_rack",
        badgeGlyph = "👁",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.OPPONENT_SEAT
    ),
    OVERFLOW_RACK(
        id = "overflow_rack",
        badgeGlyph = "+3",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.NONE
    ),
    REVEAL_BAG(
        id = "reveal_bag",
        badgeGlyph = "🎒",
        rarity = ItemRarity.STARTER,
        targetKind = ItemTargetKind.NONE
    ),
    BAN_LETTER(
        id = "ban_letter",
        badgeGlyph = "⊘",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.LETTER_TO_BAN,
        requiredTotalWords = 3
    ),
    UNBAN_LETTER(
        id = "unban_letter",
        badgeGlyph = "✓",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.BANNED_LETTER_TO_UNBAN,
        requiredItemsUsed = 2
    ),
    EXTRA_TURN(
        id = "extra_turn",
        badgeGlyph = "+1",
        rarity = ItemRarity.UNCOMMON,
        targetKind = ItemTargetKind.NONE,
        requiredTotalPoints = 100
    ),
    SCRAMBLE_RACK(
        id = "scramble_rack",
        badgeGlyph = "⇄",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.ANY_SEAT,
        requiredTotalPoints = 200
    ),
    EXPAND_BOARD(
        id = "expand_board",
        badgeGlyph = "⤢",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        requiredMatchesPlayed = 1
    ),
    SHRINK_BOARD(
        id = "shrink_board",
        badgeGlyph = "⤡",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        requiredTotalPoints = 300
    ),
    BLITZ_FRENZY(
        id = "blitz_frenzy",
        badgeGlyph = "⚡",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.NONE,
        requiredMatchesWon = 1
    ),
    DOUBLE_WORD_BLESSING(
        id = "double_word",
        badgeGlyph = "2×",
        rarity = ItemRarity.RARE,
        targetKind = ItemTargetKind.NONE,
        requiredTotalPoints = 450
    ),
    WILDCARD_FORGE(
        id = "wildcard_forge",
        badgeGlyph = "★",
        rarity = ItemRarity.EPIC,
        targetKind = ItemTargetKind.RACK_TILE,
        requiredMatchesWon = 2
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
 * Persistent player unlock progress for Item Mode.
 */
data class ItemUnlockProgress(
    val matchesPlayed: Int = 0,
    val matchesWon: Int = 0,
    val totalPointsScored: Int = 0,
    val totalWordsPlayed: Int = 0,
    val totalItemsUsed: Int = 0,
    val unlockedItemIds: Set<String> = starterItemIds(),
    val sandboxAllUnlocked: Boolean = false
) {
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
            totalItemsUsed >= type.requiredItemsUsed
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
        itemsUsedDelta: Int = 0
    ): Pair<ItemUnlockProgress, List<ItemType>> {
        val before = unlockedItems().toSet()
        val updated = copy(
            matchesPlayed = matchesPlayed + matchesPlayedDelta,
            matchesWon = matchesWon + matchesWonDelta,
            totalPointsScored = totalPointsScored + pointsDelta,
            totalWordsPlayed = totalWordsPlayed + wordsDelta,
            totalItemsUsed = totalItemsUsed + itemsUsedDelta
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
