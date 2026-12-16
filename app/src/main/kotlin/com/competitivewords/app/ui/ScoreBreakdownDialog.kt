package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.ScoreBreakdownEntry
import com.competitivewords.core.engine.ScoreEntryKind
import com.competitivewords.core.model.PlayerSeat

/**
 * Reusable modal showing a complete, auditable per-player breakdown of how every point
 * was earned, stolen, awarded by items, or deducted at endgame.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerScoreBreakdownDialog(
    seats: List<PlayerSeat>,
    scores: Map<Int, Int>,
    initialSeatIndex: Int,
    entriesForSeat: (Int) -> List<ScoreBreakdownEntry>,
    onDismiss: () -> Unit
) {
    val validInitial = seats.firstOrNull { it.seatIndex == initialSeatIndex }?.seatIndex
        ?: seats.firstOrNull()?.seatIndex
        ?: 0
    var selectedSeatIndex by remember(initialSeatIndex, seats) { mutableIntStateOf(validInitial) }

    val entries = remember(selectedSeatIndex, scores, entriesForSeat) { entriesForSeat(selectedSeatIndex) }
    val runningTotals = remember(entries) {
        var acc = 0
        entries.map { entry ->
            acc += entry.totalDelta
            acc
        }
    }
    val selectedTotal = scores[selectedSeatIndex] ?: runningTotals.lastOrNull() ?: 0

    val wordsTotal = remember(entries) {
        entries.filter { it.kind == ScoreEntryKind.WORD_PLAY }.sumOf { it.totalDelta }
    }
    val stolenTotal = remember(entries) {
        entries.filter { it.kind == ScoreEntryKind.STOLEN_WORD_GAIN }.sumOf { it.totalDelta }
    }
    val itemBonusTotal = remember(entries) {
        entries.filter { it.kind == ScoreEntryKind.ITEM_BONUS || it.kind == ScoreEntryKind.DROP_BONUS }
            .sumOf { it.totalDelta }
    }
    val endgameTotal = remember(entries) {
        entries.filter {
            it.kind == ScoreEntryKind.ENDGAME_GO_OUT_BONUS ||
                it.kind == ScoreEntryKind.ENDGAME_RACK_PENALTY
        }.sumOf { it.totalDelta }
    }
    // Other adjustments (e.g. clock penalties during play) get their own pill, not Endgame's.
    val adjustmentTotal = remember(entries) {
        entries.filter { it.kind == ScoreEntryKind.ADJUSTMENT }.sumOf { it.totalDelta }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr(R.string.score_breakdown_title),
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = tr(R.string.score_breakdown_entries_count, entries.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("score_breakdown_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Player switcher chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    seats.forEach { seat ->
                        val sc = scores[seat.seatIndex] ?: 0
                        FilterChip(
                            selected = seat.seatIndex == selectedSeatIndex,
                            onClick = { selectedSeatIndex = seat.seatIndex },
                            label = {
                                Text(
                                    text = "${seat.displayName} · $sc",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("score_breakdown_seat_${seat.seatIndex}")
                        )
                    }
                }

                // Compact category summary pills
                if (entries.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SummaryCategoryPill(
                            label = tr(R.string.score_breakdown_cat_words, wordsTotal),
                            isPositive = wordsTotal >= 0
                        )
                        if (stolenTotal != 0) {
                            SummaryCategoryPill(
                                label = tr(R.string.score_breakdown_cat_stolen, stolenTotal),
                                isPositive = stolenTotal > 0
                            )
                        }
                        if (itemBonusTotal != 0) {
                            SummaryCategoryPill(
                                label = tr(R.string.score_breakdown_cat_bonuses, itemBonusTotal),
                                isPositive = itemBonusTotal > 0
                            )
                        }
                        if (endgameTotal != 0) {
                            val signed = if (endgameTotal > 0) "+$endgameTotal" else "$endgameTotal"
                            SummaryCategoryPill(
                                label = tr(R.string.score_breakdown_cat_endgame, signed),
                                isPositive = endgameTotal >= 0
                            )
                        }
                        if (adjustmentTotal != 0) {
                            val signed = if (adjustmentTotal > 0) "+$adjustmentTotal" else "$adjustmentTotal"
                            SummaryCategoryPill(
                                label = tr(R.string.score_breakdown_cat_adjustments, signed),
                                isPositive = adjustmentTotal >= 0
                            )
                        }
                    }
                }

                // Detailed chronological list of every scoring event
                if (entries.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.score_breakdown_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(entries) { idx, entry ->
                            ScoreBreakdownRowCard(
                                entry = entry,
                                runningTotal = runningTotals[idx]
                            )
                        }
                    }
                }

                // Verified total footer
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr(R.string.score_breakdown_total_label),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = selectedTotal.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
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
private fun SummaryCategoryPill(label: String, isPositive: Boolean) {
    Surface(
        color = if (isPositive) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        shape = RoundedCornerShape(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (isPositive) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ScoreBreakdownRowCard(
    entry: ScoreBreakdownEntry,
    runningTotal: Int
) {
    val badge = when (entry.kind) {
        ScoreEntryKind.WORD_PLAY -> "T${entry.turnNumber}"
        ScoreEntryKind.STOLEN_WORD_GAIN -> "💸 T${entry.turnNumber}"
        ScoreEntryKind.STOLEN_WORD_LOSS -> "💸 T${entry.turnNumber}"
        ScoreEntryKind.ITEM_BONUS -> "★ T${entry.turnNumber}"
        ScoreEntryKind.DROP_BONUS -> "★ T${entry.turnNumber}"
        ScoreEntryKind.ENDGAME_GO_OUT_BONUS,
        ScoreEntryKind.ENDGAME_RACK_PENALTY -> tr(R.string.score_breakdown_end_badge)
        ScoreEntryKind.ADJUSTMENT -> "±"
    }
    val deltaText = when {
        entry.totalDelta > 0 -> "+${entry.totalDelta}"
        entry.totalDelta < 0 -> "${entry.totalDelta}"
        else -> "0"
    }
    val deltaColor = when {
        entry.totalDelta > 0 -> MaterialTheme.colorScheme.primary
        entry.totalDelta < 0 -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val containerColor = when (entry.kind) {
        ScoreEntryKind.STOLEN_WORD_GAIN -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
        ScoreEntryKind.STOLEN_WORD_LOSS,
        ScoreEntryKind.ENDGAME_RACK_PENALTY -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f)
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (entry.parts.isNotEmpty()) {
                    val partsLine = entry.parts.joinToString(" · ") { part ->
                        val sign = if (part.points >= 0) "+" else ""
                        "${part.label} $sign${part.points}"
                    }
                    Text(
                        text = partsLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!entry.note.isNullOrBlank()) {
                    Text(
                        text = entry.note!!,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (entry.kind == ScoreEntryKind.STOLEN_WORD_LOSS) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        }
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = deltaText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = deltaColor
                )
                Text(
                    text = "= $runningTotal",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
