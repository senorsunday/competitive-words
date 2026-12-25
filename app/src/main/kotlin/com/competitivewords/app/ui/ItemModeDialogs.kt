package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.competitivewords.app.R
import com.competitivewords.core.engine.AchievementProgress
import com.competitivewords.core.engine.ItemInstance
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemModeEngine.ItemEvent
import com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
import com.competitivewords.core.engine.ItemModeEngine.ItemTarget
import com.competitivewords.core.engine.ItemRarity
import com.competitivewords.core.engine.ItemTargetKind
import com.competitivewords.core.engine.ItemType
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.model.Tile
import com.competitivewords.core.tiles.LanguageRegistry

@Composable
internal fun itemTypeDisplayName(type: ItemType): String = when (type) {
    ItemType.ROTATE_90 -> tr(R.string.item_name_rotate_90)
    ItemType.OVERWRITE_TILE -> tr(R.string.item_name_overwrite_tile)
    ItemType.PEEK_RACK -> tr(R.string.item_name_peek_rack)
    ItemType.OVERFLOW_RACK -> tr(R.string.item_name_overflow_rack)
    ItemType.REVEAL_BAG -> tr(R.string.item_name_reveal_bag)
    ItemType.CAGED_WORDS -> tr(R.string.item_name_caged_words)
    ItemType.BAN_LETTER -> tr(R.string.item_name_ban_letter)
    ItemType.UNBAN_LETTER -> tr(R.string.item_name_unban_letter)
    ItemType.EXTRA_TURN -> tr(R.string.item_name_extra_turn)
    ItemType.SCRAMBLE_RACK -> tr(R.string.item_name_scramble_rack)
    ItemType.EXPAND_BOARD -> tr(R.string.item_name_expand_board)
    ItemType.SHRINK_BOARD -> tr(R.string.item_name_shrink_board)
    ItemType.BLITZ_FRENZY -> tr(R.string.item_name_blitz_frenzy)
    ItemType.DOUBLE_WORD_BLESSING -> tr(R.string.item_name_double_word)
    ItemType.WILDCARD_FORGE -> tr(R.string.item_name_wildcard_forge)
    ItemType.FREE_MULLIGAN -> tr(R.string.item_name_free_mulligan)
    ItemType.BALANCED_DRAFT -> tr(R.string.item_name_balanced_draft)
    ItemType.CAGE_BREAKER -> tr(R.string.item_name_cage_breaker)
    ItemType.DROP_BEACON -> tr(R.string.item_name_drop_beacon)
    ItemType.HOTSPOT_DOUBLE_LETTER -> tr(R.string.item_name_hotspot_2l)
    ItemType.HOTSPOT_TRIPLE_LETTER -> tr(R.string.item_name_hotspot_3l)
    ItemType.HOTSPOT_DOUBLE_WORD -> tr(R.string.item_name_hotspot_2w)
    ItemType.HOTSPOT_TRIPLE_WORD -> tr(R.string.item_name_hotspot_3w)
    ItemType.ISLAND_ANCHOR -> tr(R.string.item_name_island_anchor)
    ItemType.GILD_TILE -> tr(R.string.item_name_gild_tile)
    ItemType.TILE_CLONE -> tr(R.string.item_name_tile_clone)
    ItemType.WORD_ZAPPER -> tr(R.string.item_name_word_zapper)
    ItemType.WORD_STEALER -> tr(R.string.item_name_word_stealer)
    ItemType.MIRROR_CHARM -> tr(R.string.item_name_mirror_charm)
}

@Composable
internal fun itemTypeDescription(type: ItemType): String = when (type) {
    ItemType.ROTATE_90 -> tr(R.string.item_desc_rotate_90)
    ItemType.OVERWRITE_TILE -> tr(R.string.item_desc_overwrite_tile)
    ItemType.PEEK_RACK -> tr(R.string.item_desc_peek_rack)
    ItemType.OVERFLOW_RACK -> tr(R.string.item_desc_overflow_rack)
    ItemType.REVEAL_BAG -> tr(R.string.item_desc_reveal_bag)
    ItemType.CAGED_WORDS -> tr(R.string.item_desc_caged_words)
    ItemType.BAN_LETTER -> tr(R.string.item_desc_ban_letter)
    ItemType.UNBAN_LETTER -> tr(R.string.item_desc_unban_letter)
    ItemType.EXTRA_TURN -> tr(R.string.item_desc_extra_turn)
    ItemType.SCRAMBLE_RACK -> tr(R.string.item_desc_scramble_rack)
    ItemType.EXPAND_BOARD -> tr(R.string.item_desc_expand_board)
    ItemType.SHRINK_BOARD -> tr(R.string.item_desc_shrink_board)
    ItemType.BLITZ_FRENZY -> tr(R.string.item_desc_blitz_frenzy)
    ItemType.DOUBLE_WORD_BLESSING -> tr(R.string.item_desc_double_word)
    ItemType.WILDCARD_FORGE -> tr(R.string.item_desc_wildcard_forge)
    ItemType.FREE_MULLIGAN -> tr(R.string.item_desc_free_mulligan)
    ItemType.BALANCED_DRAFT -> tr(R.string.item_desc_balanced_draft)
    ItemType.CAGE_BREAKER -> tr(R.string.item_desc_cage_breaker)
    ItemType.DROP_BEACON -> tr(R.string.item_desc_drop_beacon)
    ItemType.HOTSPOT_DOUBLE_LETTER -> tr(R.string.item_desc_hotspot_2l)
    ItemType.HOTSPOT_TRIPLE_LETTER -> tr(R.string.item_desc_hotspot_3l)
    ItemType.HOTSPOT_DOUBLE_WORD -> tr(R.string.item_desc_hotspot_2w)
    ItemType.HOTSPOT_TRIPLE_WORD -> tr(R.string.item_desc_hotspot_3w)
    ItemType.ISLAND_ANCHOR -> tr(R.string.item_desc_island_anchor)
    ItemType.GILD_TILE -> tr(R.string.item_desc_gild_tile)
    ItemType.TILE_CLONE -> tr(R.string.item_desc_tile_clone)
    ItemType.WORD_ZAPPER -> tr(R.string.item_desc_word_zapper)
    ItemType.WORD_STEALER -> tr(R.string.item_desc_word_stealer)
    ItemType.MIRROR_CHARM -> tr(R.string.item_desc_mirror_charm)
}

@Composable
internal fun itemRarityLabel(rarity: ItemRarity): String = when (rarity) {
    ItemRarity.STARTER -> tr(R.string.item_rarity_starter)
    ItemRarity.UNCOMMON -> tr(R.string.item_rarity_uncommon)
    ItemRarity.RARE -> tr(R.string.item_rarity_rare)
    ItemRarity.EPIC -> tr(R.string.item_rarity_epic)
}

@Composable
internal fun itemUnlockRequirementLines(
    type: ItemType,
    progress: ItemUnlockProgress,
    linkedAchievement: AchievementProgress? = null
): List<Pair<String, Boolean>> {
    val res = LocalAppResources.current
    val achId = type.requiredAchievement
    if (achId != null) {
        val achTitle = AppLocalization.achievementTitle(res, achId)
        val achDesc = AppLocalization.achievementDesc(res, achId)
        val done = progress.isUnlocked(type) || (linkedAchievement?.isUnlocked == true)
        val progressSuffix = linkedAchievement?.let {
            " (${tr(R.string.ach_progress_fraction, it.clampedCurrent, it.targetValue)})"
        }.orEmpty()
        return listOf(
            tr(R.string.item_vault_ach_label, achTitle) to done,
            "$achDesc$progressSuffix" to done
        )
    }
    return listOf(tr(R.string.item_status_starter) to true)
}

internal fun itemUnlockProgressFraction(
    type: ItemType,
    progress: ItemUnlockProgress,
    linkedAchievement: AchievementProgress? = null
): Float = progress.progressFraction(type, linkedAchievement)

@Composable
internal fun ItemVaultDialog(
    progress: ItemUnlockProgress,
    achievements: List<AchievementProgress> = emptyList(),
    onToggleSandboxAll: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val achievementsById = remember(achievements) { achievements.associateBy { it.id } }
    val unlockedPool = progress.unlockedItems()
    val unlockedCount = unlockedPool.size
    val totalCount = ItemType.entries.size
    val dropProbabilities = ItemModeEngine.computeNormalizedDropProbabilities(
        pool = unlockedPool,
        playerItemUsageCounts = progress.itemUsageCounts,
        bannedLetters = setOf("A")
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    tr(R.string.item_vault_title),
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    tr(R.string.item_vault_subtitle, unlockedCount, totalCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    tr(R.string.item_vault_drop_balance_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                tr(R.string.item_vault_sandbox_title),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                tr(R.string.item_vault_sandbox_desc, totalCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = progress.sandboxAllUnlocked,
                            onCheckedChange = onToggleSandboxAll,
                            modifier = Modifier.testTag("item_vault_sandbox_switch")
                        )
                    }
                }

                ItemType.entries.forEach { type ->
                    val unlocked = progress.isUnlocked(type)
                    val rarityColor = when (type.rarity) {
                        ItemRarity.STARTER -> MaterialTheme.colorScheme.secondary
                        ItemRarity.UNCOMMON -> MaterialTheme.colorScheme.primary
                        ItemRarity.RARE -> MaterialTheme.colorScheme.tertiary
                        ItemRarity.EPIC -> MaterialTheme.colorScheme.error
                    }
                    OutlinedCard(
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (unlocked) rarityColor.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                        ),
                        colors = CardDefaults.outlinedCardColors(
                            containerColor = if (unlocked) {
                                MaterialTheme.colorScheme.surface
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = if (unlocked) rarityColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = if (unlocked) type.badgeGlyph else "?",
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (unlocked) rarityColor else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (unlocked) itemTypeDisplayName(type) else tr(R.string.item_locked_mystery_name),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            color = rarityColor.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = itemRarityLabel(type.rarity),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = rarityColor,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (unlocked) itemTypeDescription(type) else tr(R.string.item_locked_mystery_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (unlocked) Icons.Default.CheckCircle else Icons.Default.Lock,
                                    contentDescription = if (unlocked) tr(R.string.item_status_unlocked) else tr(R.string.item_status_locked),
                                    tint = if (unlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            if (unlocked) {
                                val rawPct = ((dropProbabilities[type] ?: 0.0) * 100.0).coerceIn(0.0, 100.0)
                                // Show one decimal below 1% instead of rounding a rare drop up to 1%.
                                val pct = java.text.NumberFormat.getNumberInstance(
                                    LocalAppResources.current.configuration.locales[0]
                                ).apply {
                                    maximumFractionDigits = if (rawPct > 0.0 && rawPct < 1.0) 1 else 0
                                    minimumFractionDigits = 0
                                }.format(if (rawPct > 0.0 && rawPct < 0.1) 0.1 else rawPct)
                                val usedCount = progress.usageCount(type)
                                Text(
                                    text = tr(R.string.item_vault_drop_rate_line, pct, usedCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = rarityColor
                                )
                            } else {
                                val linkedAch = type.requiredAchievement?.let { achievementsById[it] }
                                val frac = itemUnlockProgressFraction(type, progress, linkedAch)
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(5.dp),
                                    color = rarityColor
                                )
                                itemUnlockRequirementLines(type, progress, linkedAch).forEachIndexed { idx, (reqText, done) ->
                                    Text(
                                        text = if (idx == 0) reqText else "• $reqText",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (idx == 0 || done) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ItemTargetPickerDialog(
    instance: ItemInstance,
    session: ItemModeSession,
    viewingSeatIndex: Int = session.humanSeatIndex(),
    effectiveTypeOverride: ItemType? = null,
    onConfirm: (ItemTarget) -> Unit,
    onDismiss: () -> Unit
) {
    val humanSeat = viewingSeatIndex
    val effectiveType = effectiveTypeOverride ?: instance.type
    var selectedMulliganIds by remember(instance.instanceId) { mutableStateOf(emptySet<Int>()) }
    val maxMulliganCount = minOf(ItemModeEngine.FREE_MULLIGAN_MAX_TILES, session.tileBag.size).coerceAtLeast(1)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "${effectiveType.badgeGlyph} ${itemTypeDisplayName(effectiveType)}",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    itemTypeDescription(effectiveType),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when (effectiveType.targetKind) {
                    ItemTargetKind.OPPONENT_SEAT -> {
                        val opponents = session.seats.filter { it.seatIndex != humanSeat }
                        opponents.forEach { seat ->
                            val alreadyTargetedByStealer = effectiveType == ItemType.WORD_STEALER &&
                                seat.seatIndex in session.wordStealTargetToThief
                            val baseLabel = "${seat.displayName} (${session.racks[seat.seatIndex].orEmpty().size} tiles)"
                            val label = if (alreadyTargetedByStealer) {
                                "$baseLabel · ${tr(R.string.item_target_already_cursed_suffix)}"
                            } else {
                                baseLabel
                            }
                            FilledTonalButton(
                                onClick = { onConfirm(ItemTarget.Seat(seat.seatIndex)) },
                                enabled = !alreadyTargetedByStealer,
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(label, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    ItemTargetKind.ANY_SEAT -> {
                        session.seats.forEach { seat ->
                            val isSelf = seat.seatIndex == humanSeat
                            val shieldTurns = session.scrambleImmunityTurnsBySeat[seat.seatIndex] ?: 0
                            val shielded = shieldTurns > 0
                            val baseLabel = if (isSelf) {
                                tr(R.string.item_target_self_rack, seat.displayName, session.racks[seat.seatIndex].orEmpty().size)
                            } else {
                                "${seat.displayName} (${session.racks[seat.seatIndex].orEmpty().size} tiles)"
                            }
                            val label = if (shielded) {
                                "$baseLabel · ${tr(R.string.item_target_shielded_suffix, shieldTurns)}"
                            } else {
                                baseLabel
                            }
                            FilledTonalButton(
                                onClick = { onConfirm(ItemTarget.Seat(seat.seatIndex)) },
                                enabled = !shielded && session.racks[seat.seatIndex].orEmpty().isNotEmpty(),
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(label, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    ItemTargetKind.LETTER_TO_BAN -> {
                        val symbols = LanguageRegistry.resolveTileDistribution(session.ruleset).nonBlankSymbols
                            .filterNot { it.uppercase() in session.bannedLetters }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            symbols.forEach { sym ->
                                FilledTonalButton(
                                    onClick = { onConfirm(ItemTarget.Letter(sym)) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) {
                                    Text(sym, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }

                    ItemTargetKind.BANNED_LETTER_TO_UNBAN -> {
                        if (session.bannedLetters.isEmpty()) {
                            Text(
                                tr(R.string.item_no_banned_letters),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                session.bannedLetters.sorted().forEach { sym ->
                                    val left = session.bannedLetterTurnsLeft[sym] ?: 0
                                    Button(
                                        onClick = { onConfirm(ItemTarget.Letter(sym)) },
                                        modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                                    ) {
                                        Text("$sym (${left}t)", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    }

                    ItemTargetKind.RACK_TILE -> {
                        val rackTiles: List<Tile> = if (effectiveType == ItemType.GILD_TILE) {
                            session.racks[humanSeat].orEmpty().filter { !it.isBlank && it.points < ItemModeEngine.MAX_GILDED_TILE_POINTS }
                        } else {
                            session.racks[humanSeat].orEmpty().filterNot { it.isBlank }
                        }
                        if (rackTiles.isEmpty()) {
                            Text(
                                text = if (effectiveType == ItemType.GILD_TILE) {
                                    tr(R.string.item_target_no_gildable_tiles)
                                } else {
                                    tr(R.string.item_no_forgable_tiles)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rackTiles.forEach { tile ->
                                    FilledTonalButton(
                                        onClick = { onConfirm(ItemTarget.RackTile(tile.id)) },
                                        modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                                    ) {
                                        Text("${tile.symbol} (${tile.points})", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    }

                    ItemTargetKind.RACK_TILES_MULTI -> {
                        val rackTiles = session.racks[humanSeat].orEmpty()
                        Text(
                            text = tr(R.string.item_target_mulligan_hint, maxMulliganCount),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rackTiles.forEach { tile ->
                                val selected = tile.id in selectedMulliganIds
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        selectedMulliganIds = if (selected) {
                                            selectedMulliganIds - tile.id
                                        } else if (selectedMulliganIds.size < maxMulliganCount) {
                                            selectedMulliganIds + tile.id
                                        } else {
                                            selectedMulliganIds
                                        }
                                    },
                                    label = {
                                        val sym = if (tile.isBlank) "?" else tile.symbol
                                        Text("$sym (${tile.points})", fontWeight = FontWeight.ExtraBold)
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                )
                            }
                        }
                    }

                    ItemTargetKind.VOWEL_OR_CONSONANT -> {
                        FilledTonalButton(
                            onClick = { onConfirm(ItemTarget.DraftPreference(wantVowels = true)) },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(tr(R.string.item_target_draft_vowels), fontWeight = FontWeight.Bold)
                        }
                        FilledTonalButton(
                            onClick = { onConfirm(ItemTarget.DraftPreference(wantVowels = false)) },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(tr(R.string.item_target_draft_consonants), fontWeight = FontWeight.Bold)
                        }
                    }

                    ItemTargetKind.BOARD_WORD -> {
                        val words = remember(session.board) { ItemModeEngine.findZappableBoardWords(session.board) }
                        if (words.isEmpty()) {
                            Text(
                                text = tr(R.string.item_target_no_zappable_words),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            words.forEach { candidate ->
                                val dirArrow = if (candidate.horizontal) "→" else "↓"
                                FilledTonalButton(
                                    onClick = { onConfirm(ItemTarget.BoardWord(candidate.coords)) },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text(
                                        text = "${candidate.word} · $dirArrow (${candidate.coords.size})",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    ItemTargetKind.HOTSPOT_COORD,
                    ItemTargetKind.CAGED_COORD,
                    ItemTargetKind.NONE -> Unit
                }
            }
        },
        confirmButton = {
            if (effectiveType.targetKind == ItemTargetKind.RACK_TILES_MULTI) {
                Button(
                    onClick = { onConfirm(ItemTarget.RackTiles(selectedMulliganIds.toList())) },
                    enabled = selectedMulliganIds.isNotEmpty(),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.item_target_mulligan_confirm, selectedMulliganIds.size), fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_cancel))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RevealedTileBagDialog(
    session: ItemModeSession,
    onDismiss: () -> Unit
) {
    val grouped = session.tileBag
        .groupingBy { if (it.isBlank) "?" else it.symbol }
        .eachCount()
        .toList()
        .sortedBy { it.first }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    tr(R.string.item_bag_dialog_title, session.tileBag.size),
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    tr(R.string.item_bag_dialog_turns_left, session.bagRevealedTurnsLeft),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            if (grouped.isEmpty()) {
                Text(tr(R.string.item_bag_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    grouped.forEach { (sym, count) ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "$sym × $count",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

@Composable
internal fun ItemModeFinishedCard(
    session: ItemModeSession,
    onShowScoreBreakdown: () -> Unit,
    onWatchReplay: () -> Unit,
    onExportReplay: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeSetup: () -> Unit,
    onBackToLobby: (() -> Unit)? = null
) {
    val sortedSeats = session.seats.sortedByDescending { session.scores[it.seatIndex] ?: 0 }
    val winner = sortedSeats.firstOrNull()
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        ),
        modifier = Modifier.fillMaxWidth().testTag("item_mode_finished_card")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = tr(R.string.item_finished_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold
            )
            if (winner != null) {
                Text(
                    text = "${winner.displayName}: ${session.scores[winner.seatIndex] ?: 0} pts",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            session.endReason?.let { reason ->
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            sortedSeats.forEachIndexed { idx, seat ->
                val sc = session.scores[seat.seatIndex] ?: 0
                val pen = session.endgameRackPenalties[seat.seatIndex] ?: 0
                val penNote = if (pen > 0) " (-$pen rack)" else ""
                Text(
                    text = "#${idx + 1} ${seat.displayName}: $sc$penNote",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (idx == 0) FontWeight.Bold else FontWeight.Normal
                )
            }
            FilledTonalButton(
                onClick = onShowScoreBreakdown,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("item_finished_score_breakdown_btn")
            ) {
                Text(tr(R.string.score_breakdown_open_btn), fontWeight = FontWeight.Bold)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onWatchReplay,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.gb_watch_replay_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onExportReplay,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.replay_export_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onChangeSetup,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.gb_new_setup_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onPlayAgain,
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.gb_play_again_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (onBackToLobby != null) BackToLobbyButton(onBackToLobby, Modifier.fillMaxWidth())
        }
    }
}

/**
 * Full-clarity Item Menu showing each held item grouped with its **count** and **full effect description**
 * before the player decides to activate it. Strictly communicates the 1-item-per-turn and 2-item capacity rules.
 */
@Composable
internal fun ItemMenuDialog(
    items: List<ItemInstance>,
    session: ItemModeSession,
    viewingSeatIndex: Int = session.humanSeatIndex(),
    canInteract: Boolean,
    onSelectItem: (ItemInstance) -> Unit,
    onDismiss: () -> Unit
) {
    val humanSeat = viewingSeatIndex
    val grouped = items.groupBy { it.type }
    val statusNote = when {
        session.isFrenzyActive -> tr(R.string.item_belt_locked_blitz)
        !session.canUseMoreItemsThisTurn() -> tr(R.string.item_belt_limit_reached)
        !canInteract -> tr(R.string.item_menu_wait_turn)
        else -> tr(R.string.item_menu_one_per_turn_hint)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr(R.string.item_menu_title, items.size, ItemModeEngine.MAX_HELD_ITEMS),
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = statusNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (!session.canUseMoreItemsThisTurn() || session.isFrenzyActive) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (items.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.item_menu_empty_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    grouped.forEach { (type, instances) ->
                        val firstInstance = instances.first()
                        val count = instances.size
                        val canUse = canInteract && ItemModeEngine.canUseItem(session, humanSeat, type)
                        val rarityColor = when (type.rarity) {
                            ItemRarity.STARTER -> MaterialTheme.colorScheme.secondary
                            ItemRarity.UNCOMMON -> MaterialTheme.colorScheme.primary
                            ItemRarity.RARE -> MaterialTheme.colorScheme.tertiary
                            ItemRarity.EPIC -> MaterialTheme.colorScheme.error
                        }
                        OutlinedCard(
                            border = BorderStroke(
                                width = if (canUse) 1.5.dp else 1.dp,
                                color = if (canUse) rarityColor.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("item_menu_row_${type.id}")
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        color = rarityColor.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = type.badgeGlyph,
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = rarityColor
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = itemTypeDisplayName(type),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Surface(
                                                color = MaterialTheme.colorScheme.primaryContainer,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = tr(R.string.item_menu_count_badge, count),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = itemTypeDescription(type),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (type == ItemType.MIRROR_CHARM) {
                                            val mirrored = session.lastMirrorableItemForSeat(humanSeat)
                                            Text(
                                                text = if (mirrored != null) {
                                                    tr(R.string.item_mirror_ready_note, itemTypeDisplayName(mirrored))
                                                } else {
                                                    tr(R.string.item_mirror_empty_note)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = if (mirrored != null) rarityColor else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (!canUse && canInteract && session.canUseMoreItemsThisTurn() && !session.isFrenzyActive) {
                                        Text(
                                            text = tr(R.string.item_menu_unavailable_now),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                        )
                                    }
                                    Button(
                                        onClick = { onSelectItem(firstInstance) },
                                        enabled = canUse,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("item_menu_use_${type.id}")
                                    ) {
                                        Text(tr(R.string.item_menu_use_btn), fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("item_menu_close_btn")
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

/**
 * Full-focus, strictly **manually dismissed** splash screen displayed whenever ANY player
 * (human or AI) activates an item, ensuring crystal-clear visibility of what happened.
 */
@Composable
internal fun ItemUsedSplashDialog(
    event: ItemEvent,
    onDismiss: () -> Unit
) {
    val type = event.itemType ?: return
    val rarityColor = when (type.rarity) {
        ItemRarity.STARTER -> MaterialTheme.colorScheme.secondary
        ItemRarity.UNCOMMON -> MaterialTheme.colorScheme.primary
        ItemRarity.RARE -> MaterialTheme.colorScheme.tertiary
        ItemRarity.EPIC -> MaterialTheme.colorScheme.error
    }

    Dialog(
        onDismissRequest = { /* Strictly manually dismissed via the Continue button */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 8.dp,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(2.5.dp, rarityColor),
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .widthIn(max = 440.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive }
                .testTag("item_used_splash_dialog")
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
              // The details scroll and Continue stays in a fixed footer, so the only way to dismiss
              // this dialog is reachable on short windows and at large font sizes.
              Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
              ) {
                Surface(
                    color = rarityColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = tr(R.string.item_splash_header),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = rarityColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }

                Surface(
                    color = rarityColor.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(2.dp, rarityColor.copy(alpha = 0.55f)),
                    modifier = Modifier.size(76.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = type.badgeGlyph,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = rarityColor
                        )
                    }
                }

                Text(
                    text = itemTypeDisplayName(type),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )

                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = tr(R.string.item_splash_used_by, event.actorName),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                Text(
                    text = event.message,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = itemTypeDescription(type),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
              }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("item_splash_dismiss_btn")
                ) {
                    Text(
                        text = tr(R.string.item_splash_continue_btn),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

