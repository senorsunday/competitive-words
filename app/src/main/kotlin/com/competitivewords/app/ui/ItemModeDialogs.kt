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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.core.engine.ItemInstance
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
    ItemType.BAN_LETTER -> tr(R.string.item_name_ban_letter)
    ItemType.UNBAN_LETTER -> tr(R.string.item_name_unban_letter)
    ItemType.EXTRA_TURN -> tr(R.string.item_name_extra_turn)
    ItemType.SCRAMBLE_RACK -> tr(R.string.item_name_scramble_rack)
    ItemType.EXPAND_BOARD -> tr(R.string.item_name_expand_board)
    ItemType.SHRINK_BOARD -> tr(R.string.item_name_shrink_board)
    ItemType.BLITZ_FRENZY -> tr(R.string.item_name_blitz_frenzy)
    ItemType.DOUBLE_WORD_BLESSING -> tr(R.string.item_name_double_word)
    ItemType.WILDCARD_FORGE -> tr(R.string.item_name_wildcard_forge)
}

@Composable
internal fun itemTypeDescription(type: ItemType): String = when (type) {
    ItemType.ROTATE_90 -> tr(R.string.item_desc_rotate_90)
    ItemType.OVERWRITE_TILE -> tr(R.string.item_desc_overwrite_tile)
    ItemType.PEEK_RACK -> tr(R.string.item_desc_peek_rack)
    ItemType.OVERFLOW_RACK -> tr(R.string.item_desc_overflow_rack)
    ItemType.REVEAL_BAG -> tr(R.string.item_desc_reveal_bag)
    ItemType.BAN_LETTER -> tr(R.string.item_desc_ban_letter)
    ItemType.UNBAN_LETTER -> tr(R.string.item_desc_unban_letter)
    ItemType.EXTRA_TURN -> tr(R.string.item_desc_extra_turn)
    ItemType.SCRAMBLE_RACK -> tr(R.string.item_desc_scramble_rack)
    ItemType.EXPAND_BOARD -> tr(R.string.item_desc_expand_board)
    ItemType.SHRINK_BOARD -> tr(R.string.item_desc_shrink_board)
    ItemType.BLITZ_FRENZY -> tr(R.string.item_desc_blitz_frenzy)
    ItemType.DOUBLE_WORD_BLESSING -> tr(R.string.item_desc_double_word)
    ItemType.WILDCARD_FORGE -> tr(R.string.item_desc_wildcard_forge)
}

@Composable
internal fun itemRarityLabel(rarity: ItemRarity): String = when (rarity) {
    ItemRarity.STARTER -> tr(R.string.item_rarity_starter)
    ItemRarity.UNCOMMON -> tr(R.string.item_rarity_uncommon)
    ItemRarity.RARE -> tr(R.string.item_rarity_rare)
    ItemRarity.EPIC -> tr(R.string.item_rarity_epic)
}

@Composable
internal fun itemUnlockRequirementText(type: ItemType, progress: ItemUnlockProgress): String {
    return when {
        type.requiredMatchesWon > 0 ->
            tr(R.string.item_req_wins, progress.matchesWon.coerceAtMost(type.requiredMatchesWon), type.requiredMatchesWon)
        type.requiredMatchesPlayed > 0 ->
            tr(R.string.item_req_matches, progress.matchesPlayed.coerceAtMost(type.requiredMatchesPlayed), type.requiredMatchesPlayed)
        type.requiredTotalPoints > 0 ->
            tr(R.string.item_req_points, progress.totalPointsScored.coerceAtMost(type.requiredTotalPoints), type.requiredTotalPoints)
        type.requiredTotalWords > 0 ->
            tr(R.string.item_req_words, progress.totalWordsPlayed.coerceAtMost(type.requiredTotalWords), type.requiredTotalWords)
        type.requiredItemsUsed > 0 ->
            tr(R.string.item_req_items_used, progress.totalItemsUsed.coerceAtMost(type.requiredItemsUsed), type.requiredItemsUsed)
        else -> tr(R.string.item_status_starter)
    }
}

internal fun itemUnlockProgressFraction(type: ItemType, progress: ItemUnlockProgress): Float {
    if (progress.isUnlocked(type)) return 1f
    return when {
        type.requiredMatchesWon > 0 -> (progress.matchesWon.toFloat() / type.requiredMatchesWon).coerceIn(0f, 1f)
        type.requiredMatchesPlayed > 0 -> (progress.matchesPlayed.toFloat() / type.requiredMatchesPlayed).coerceIn(0f, 1f)
        type.requiredTotalPoints > 0 -> (progress.totalPointsScored.toFloat() / type.requiredTotalPoints).coerceIn(0f, 1f)
        type.requiredTotalWords > 0 -> (progress.totalWordsPlayed.toFloat() / type.requiredTotalWords).coerceIn(0f, 1f)
        type.requiredItemsUsed > 0 -> (progress.totalItemsUsed.toFloat() / type.requiredItemsUsed).coerceIn(0f, 1f)
        else -> 1f
    }
}

@Composable
internal fun ItemVaultDialog(
    progress: ItemUnlockProgress,
    onToggleSandboxAll: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val unlockedCount = progress.unlockedItems().size
    val totalCount = ItemType.entries.size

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
                                tr(R.string.item_vault_sandbox_desc),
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
                                            text = type.badgeGlyph,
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
                                            text = itemTypeDisplayName(type),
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
                                        text = itemTypeDescription(type),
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
                            if (!unlocked) {
                                val frac = itemUnlockProgressFraction(type, progress)
                                LinearProgressIndicator(
                                    progress = { frac },
                                    modifier = Modifier.fillMaxWidth().height(5.dp),
                                    color = rarityColor
                                )
                                Text(
                                    text = itemUnlockRequirementText(type, progress),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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
    onConfirm: (ItemTarget) -> Unit,
    onDismiss: () -> Unit
) {
    val humanSeat = session.humanSeatIndex()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "${instance.type.badgeGlyph} ${itemTypeDisplayName(instance.type)}",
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
                    itemTypeDescription(instance.type),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when (instance.type.targetKind) {
                    ItemTargetKind.OPPONENT_SEAT -> {
                        val opponents = session.seats.filter { it.seatIndex != humanSeat }
                        opponents.forEach { seat ->
                            FilledTonalButton(
                                onClick = { onConfirm(ItemTarget.Seat(seat.seatIndex)) },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    "${seat.displayName} (${session.racks[seat.seatIndex].orEmpty().size} tiles)",
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    ItemTargetKind.ANY_SEAT -> {
                        session.seats.forEach { seat ->
                            val isSelf = seat.seatIndex == humanSeat
                            val label = if (isSelf) {
                                tr(R.string.item_target_self_rack, seat.displayName, session.racks[seat.seatIndex].orEmpty().size)
                            } else {
                                "${seat.displayName} (${session.racks[seat.seatIndex].orEmpty().size} tiles)"
                            }
                            FilledTonalButton(
                                onClick = { onConfirm(ItemTarget.Seat(seat.seatIndex)) },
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
                                    Button(
                                        onClick = { onConfirm(ItemTarget.Letter(sym)) },
                                        modifier = Modifier.defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                                    ) {
                                        Text(sym, fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    }

                    ItemTargetKind.RACK_TILE -> {
                        val rackTiles: List<Tile> = session.racks[humanSeat].orEmpty().filterNot { it.isBlank }
                        if (rackTiles.isEmpty()) {
                            Text(
                                tr(R.string.item_no_forgable_tiles),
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

                    ItemTargetKind.NONE -> Unit
                }
            }
        },
        confirmButton = {},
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
    onWatchReplay: () -> Unit,
    onExportReplay: () -> Unit,
    onPlayAgain: () -> Unit,
    onChangeSetup: () -> Unit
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
        }
    }
}
