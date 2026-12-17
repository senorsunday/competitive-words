package com.competitivewords.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Interactive studio dialog allowing players to customize Animated Replay GIF exports before
 * saving directly to the phone gallery or sharing:
 * - Heatmap mode (Off, Scoring Heat, Activity Wave)
 * - Player highlight mode (All Players, Active Turn, Focus Single Player, Clean)
 * - Resolution preset (Compact 360px, Standard 480px, HD 640px)
 * - Per-play duration & Loop toggle
 * - Start & End play range clipping (with quick presets like Last 10 or Best Play)
 * - Overlay switches (Scoreboard, Word Banner, Owner Bars)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GifExportOptionsDialog(
    entry: MatchHistoryEntry,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val scope = rememberCoroutineScope()
    // With no plays only frame 0 (the final board) exists, so the range stays at 0.
    val totalPlays = entry.playTurnRecords.size
    val orderedSeats = remember(entry.playerNamesBySeat) {
        entry.playerNamesBySeat.entries.sortedBy { it.key }
    }
    val bestPlayIndex = remember(entry.playTurnRecords) {
        val sorted = entry.playTurnRecords.sortedBy { it.turnNumber }
        val bestIdx = sorted.indices.maxByOrNull { sorted[it].scoreDelta } ?: 0
        (bestIdx + 1).coerceIn(0, totalPlays)
    }

    var sizePreset by remember { mutableStateOf(ReplayGifExporter.GifSizePreset.STANDARD) }
    var frameDelayMs by remember { mutableIntStateOf(1400) }
    var startPlay by remember { mutableIntStateOf(0) }
    var endPlay by remember { mutableIntStateOf(totalPlays) }
    var heatmapMode by remember { mutableStateOf(ReplayGifExporter.GifHeatmapMode.OFF) }
    var highlightMode by remember { mutableStateOf(ReplayGifExporter.GifHighlightMode.ALL_PLAYERS) }
    var focusSeatIndex by remember { mutableStateOf(orderedSeats.firstOrNull()?.key) }
    var showOwnerBars by remember { mutableStateOf(true) }
    var showScoreboard by remember { mutableStateOf(true) }
    var showWordBanner by remember { mutableStateOf(true) }
    var loopForever by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    val currentOptions = remember(
        sizePreset, frameDelayMs, startPlay, endPlay, heatmapMode,
        highlightMode, focusSeatIndex, showOwnerBars, showScoreboard, showWordBanner, loopForever
    ) {
        ReplayGifExporter.GifExportOptions(
            sizePreset = sizePreset,
            frameDelayMs = frameDelayMs,
            endHoldMs = (frameDelayMs * 2).coerceIn(2200, 5000),
            startPlayIndex = startPlay,
            endPlayIndex = endPlay,
            heatmapMode = heatmapMode,
            highlightMode = highlightMode,
            focusSeatIndex = if (highlightMode == ReplayGifExporter.GifHighlightMode.FOCUS_PLAYER) focusSeatIndex else null,
            showOwnerBars = showOwnerBars,
            showScoreboard = showScoreboard,
            showWordBanner = showWordBanner,
            loopForever = loopForever
        )
    }

    val (estFrames, estSeconds) = remember(totalPlays, currentOptions) {
        ReplayGifExporter.estimateExportStats(totalPlays, currentOptions)
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr(R.string.gif_options_title),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = tr(R.string.gif_options_estimate, estFrames, estSeconds, sizePreset.width),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1. Heatmap Mode
                Text(
                    text = tr(R.string.gif_opt_heatmap_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        ReplayGifExporter.GifHeatmapMode.OFF to R.string.gif_opt_heatmap_off,
                        ReplayGifExporter.GifHeatmapMode.SCORING_HEAT to R.string.gif_opt_heatmap_score,
                        ReplayGifExporter.GifHeatmapMode.ACTIVITY_RECENCY to R.string.gif_opt_heatmap_recency
                    ).forEach { (mode, labelRes) ->
                        FilterChip(
                            selected = heatmapMode == mode,
                            enabled = !busy,
                            onClick = { heatmapMode = mode },
                            label = { Text(tr(labelRes), maxLines = 1) },
                            modifier = Modifier.testTag("gif_heatmap_${mode.name.lowercase()}")
                        )
                    }
                }

                // 2. Player Highlighting
                Text(
                    text = tr(R.string.gif_opt_highlight_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        ReplayGifExporter.GifHighlightMode.ALL_PLAYERS to R.string.gif_opt_highlight_all,
                        ReplayGifExporter.GifHighlightMode.ACTIVE_TURN_ONLY to R.string.gif_opt_highlight_turn,
                        ReplayGifExporter.GifHighlightMode.FOCUS_PLAYER to R.string.gif_opt_highlight_focus,
                        ReplayGifExporter.GifHighlightMode.CLEAN_CLASSIC to R.string.gif_opt_highlight_clean
                    ).forEach { (mode, labelRes) ->
                        FilterChip(
                            selected = highlightMode == mode,
                            enabled = !busy,
                            onClick = { highlightMode = mode },
                            label = { Text(tr(labelRes), maxLines = 1) },
                            modifier = Modifier.testTag("gif_highlight_${mode.name.lowercase()}")
                        )
                    }
                }
                if (highlightMode == ReplayGifExporter.GifHighlightMode.FOCUS_PLAYER && orderedSeats.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        orderedSeats.forEach { (seat, name) ->
                            FilterChip(
                                selected = focusSeatIndex == seat,
                                enabled = !busy,
                                onClick = { focusSeatIndex = seat },
                                label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }

                // 3. Size & Duration
                Text(
                    text = tr(R.string.gif_opt_size_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        ReplayGifExporter.GifSizePreset.COMPACT to R.string.gif_opt_size_small,
                        ReplayGifExporter.GifSizePreset.STANDARD to R.string.gif_opt_size_medium,
                        ReplayGifExporter.GifSizePreset.HD to R.string.gif_opt_size_hd
                    ).forEach { (preset, labelRes) ->
                        FilterChip(
                            selected = sizePreset == preset,
                            enabled = !busy,
                            onClick = { sizePreset = preset },
                            label = { Text(tr(labelRes), maxLines = 1) },
                            modifier = Modifier.weight(1f).testTag("gif_size_${preset.name.lowercase()}")
                        )
                    }
                }

                Text(
                    text = tr(R.string.gif_opt_speed_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        600 to "0.6s",
                        1000 to "1.0s",
                        1400 to "1.4s",
                        2200 to "2.2s"
                    ).forEach { (ms, label) ->
                        FilterChip(
                            selected = frameDelayMs == ms,
                            enabled = !busy,
                            onClick = { frameDelayMs = ms },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.weight(1f).testTag("gif_speed_$ms")
                        )
                    }
                }

                // 4. Start & End Play Range
                Text(
                    text = tr(R.string.gif_opt_range_heading, startPlay, endPlay, totalPlays),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AssistChip(
                        enabled = !busy,
                        onClick = { startPlay = 0; endPlay = totalPlays },
                        label = { Text(tr(R.string.gif_opt_range_full)) }
                    )
                    if (totalPlays >= 6) {
                        AssistChip(
                            enabled = !busy,
                            onClick = { startPlay = (totalPlays - 10).coerceAtLeast(0); endPlay = totalPlays },
                            label = { Text(tr(R.string.gif_opt_range_endgame)) }
                        )
                    }
                    AssistChip(
                        enabled = !busy && totalPlays > 0,
                        onClick = {
                            startPlay = (bestPlayIndex - 2).coerceAtLeast(0)
                            endPlay = (bestPlayIndex + 2).coerceAtMost(totalPlays)
                        },
                        label = { Text(tr(R.string.gif_opt_range_best_play)) }
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr(R.string.gif_opt_start_play, startPlay),
                                style = MaterialTheme.typography.labelMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    enabled = !busy && startPlay > 0,
                                    onClick = { startPlay = (startPlay - 1).coerceAtLeast(0) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) { Text("−") }
                                OutlinedButton(
                                    enabled = !busy && startPlay < endPlay,
                                    onClick = { startPlay = (startPlay + 1).coerceAtMost(endPlay) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) { Text("+") }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr(R.string.gif_opt_end_play, endPlay),
                                style = MaterialTheme.typography.labelMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    enabled = !busy && endPlay > startPlay,
                                    onClick = { endPlay = (endPlay - 1).coerceAtLeast(startPlay) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) { Text("−") }
                                OutlinedButton(
                                    enabled = !busy && endPlay < totalPlays,
                                    onClick = { endPlay = (endPlay + 1).coerceAtMost(totalPlays) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                ) { Text("+") }
                            }
                        }
                    }
                }

                // 5. Overlays & Loop toggles
                Text(
                    text = tr(R.string.gif_opt_overlays_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = showScoreboard,
                        enabled = !busy,
                        onClick = { showScoreboard = !showScoreboard },
                        label = { Text(tr(R.string.gif_opt_show_scoreboard)) }
                    )
                    FilterChip(
                        selected = showWordBanner,
                        enabled = !busy,
                        onClick = { showWordBanner = !showWordBanner },
                        label = { Text(tr(R.string.gif_opt_show_banner)) }
                    )
                    FilterChip(
                        selected = showOwnerBars,
                        enabled = !busy,
                        onClick = { showOwnerBars = !showOwnerBars },
                        label = { Text(tr(R.string.gif_opt_show_owner_bars)) }
                    )
                    FilterChip(
                        selected = loopForever,
                        enabled = !busy,
                        onClick = { loopForever = !loopForever },
                        label = { Text(tr(R.string.gif_opt_loop_forever)) }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                // Action buttons: Save to Phone + Share
                if (busy) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(tr(R.string.replay_export_gif_generating), fontWeight = FontWeight.Medium)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                busy = true
                                scope.launch {
                                    val saveResult = withContext(Dispatchers.Default) {
                                        val gifFile = runCatching {
                                            ReplayGifExporter.generateReplayGifFile(
                                                context = context,
                                                entry = entry,
                                                options = currentOptions
                                            )
                                        }.getOrNull()
                                        if (gifFile != null) {
                                            val safeId = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "match" }
                                            DeviceSaveHelper.saveGifToGallery(context, gifFile, "replay_$safeId.gif")
                                        } else {
                                            DeviceSaveHelper.SaveResult(false, "")
                                        }
                                    }
                                    busy = false
                                    if (saveResult.awaitingPicker) {
                                        // The document picker reports the outcome when the user finishes.
                                    } else if (saveResult.success) {
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.export_saved_to_phone_toast, saveResult.locationLabel),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.export_save_failed_toast),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("gif_studio_save_btn")
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.gif_studio_save_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = {
                                busy = true
                                scope.launch {
                                    val gifFile = withContext(Dispatchers.Default) {
                                        runCatching {
                                            ReplayGifExporter.generateReplayGifFile(
                                                context = context,
                                                entry = entry,
                                                options = currentOptions
                                            )
                                        }.getOrNull()
                                    }
                                    busy = false
                                    val shared = gifFile != null &&
                                        ReplayGifExporter.shareGifFile(context, gifFile, entry.rulesetName)
                                    if (shared) {
                                        onDismiss()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.replay_export_gif_error),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("gif_studio_share_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.gif_studio_share_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text(tr(R.string.action_close))
            }
        }
    )
}
