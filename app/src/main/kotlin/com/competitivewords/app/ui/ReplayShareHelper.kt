package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.ReplayHtmlExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Helper utilities and dialog for exporting, saving to device, and sharing match replays & reports:
 * - Save directly to Phone Gallery (`Pictures/CompetitiveWords`): Board PNG Card & Animated Replay GIF
 * - Save directly to Phone Downloads (`Downloads/CompetitiveWords`): Interactive HTML, Text Report (`.txt`),
 *   Turn Log Spreadsheet (`.csv`), and Portable Match Archive (`.json`)
 * - Printable Puzzles: Word Search & Crossword with Auto-Generated Clues
 * - Share & Copy: Rich Text Match Report, Image Card, Animated GIF, Interactive HTML, Replay Code/Link
 */
object ReplayShareHelper {

    fun toPortableReplay(entry: MatchHistoryEntry): ReplayCodec.PortableReplay? {
        val board = entry.finalBoard ?: return null
        return ReplayCodec.PortableReplay(
            rulesetName = entry.rulesetName,
            boardWidth = board.width,
            boardHeight = board.height,
            topology = board.topology,
            bonusSquares = board.bonusSquares,
            placedTiles = board.placedTiles.values.toList(),
            playerNamesBySeat = entry.playerNamesBySeat,
            finalScores = entry.finalScores,
            highestWord = entry.highestWord,
            highestWordScore = entry.highestWordScore,
            totalTurns = entry.totalTurns,
            endReason = entry.endReason,
            // Plays and the passes, swaps and resignations between them, each once and in order.
            playTurnRecords = entry.exportTurnRecords(),
            completedEpochMs = entry.completedEpochMs,
            shiftHistory = entry.shiftHistory
        )
    }

    fun fromPortableReplay(
        replay: ReplayCodec.PortableReplay,
        importedId: String = "replay-${System.currentTimeMillis()}"
    ): MatchHistoryEntry {
        val finalBoard = replay.toFinalBoard()
        val summaries = replay.playTurnRecords.sortedBy { it.turnNumber }.map { rec ->
            val actor = replay.playerNamesBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}"
            val words = rec.formedWords.joinToString(" + ") { it.displayLabel() }.ifBlank { "—" }
            "#${rec.turnNumber} $actor: $words (+${rec.scoreDelta})"
        }
        return MatchHistoryEntry(
            matchId = importedId,
            rulesetName = replay.rulesetName,
            boardSizeLabel = "${replay.boardWidth}×${replay.boardHeight}",
            topologyLabel = replay.topology.label,
            completedEpochMs = if (replay.completedEpochMs > 0L) replay.completedEpochMs else System.currentTimeMillis(),
            playerNamesBySeat = replay.playerNamesBySeat,
            playerIdsBySeat = replay.playerNamesBySeat.keys.associateWith { "replay-seat-$it" },
            finalScores = replay.finalScores,
            highestWord = replay.highestWord.ifBlank { "—" },
            highestWordScore = replay.highestWordScore,
            totalTurns = replay.totalTurns.coerceAtLeast(replay.playTurnRecords.size),
            endReason = replay.endReason.ifBlank { "Shared Replay" },
            finalBoard = finalBoard,
            turnSummaries = summaries,
            playTurnRecords = replay.playTurnRecords.filter { it.action is TurnAction.PlayWords },
            nonPlayTurnRecords = replay.playTurnRecords.filter { it.action !is TurnAction.PlayWords },
            isReplay = true,
            shiftHistory = replay.shiftHistory
        )
    }

    fun encodeReplayCode(entry: MatchHistoryEntry): String? {
        val portable = toPortableReplay(entry) ?: return null
        return runCatching { ReplayCodec.encode(portable) }.getOrNull()
    }

    fun formatRichTextReport(entry: MatchHistoryEntry): String = MatchReplay.formatShareSummary(
        rulesetName = entry.rulesetName,
        boardSizeLabel = entry.boardSizeLabel,
        topologyLabel = entry.topologyLabel,
        playerNamesBySeat = entry.playerNamesBySeat,
        finalScores = entry.finalScores,
        highestWord = entry.highestWord,
        highestWordScore = entry.highestWordScore,
        totalTurns = entry.totalTurns,
        endReason = entry.endReason,
        playRecords = entry.playTurnRecords,
        finalBoard = entry.finalBoard,
        rackSize = entry.rackSize,
        fullRackBonus = entry.fullRackBonus,
        resignedSeats = entry.resignedSeats
    )

    fun shareRichTextReport(context: Context, entry: MatchHistoryEntry): Boolean = runCatching {
        val text = formatRichTextReport(entry)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "${entry.rulesetName} — Match Report")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    private fun safeId(entry: MatchHistoryEntry): String =
        entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(28).ifEmpty { "match" }

    fun saveInteractiveHtmlToPhone(context: Context, entry: MatchHistoryEntry): DeviceSaveHelper.SaveResult {
        val portable = toPortableReplay(entry) ?: return DeviceSaveHelper.SaveResult(false, "")
        val code = runCatching { ReplayCodec.encode(portable) }.getOrNull()
        val html = ReplayHtmlExporter.exportHtml(portable, shareCode = code)
        return DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = html,
            rawFileName = "replay_${safeId(entry)}.html",
            mimeType = "text/html"
        )
    }

    fun saveTextReportToPhone(context: Context, entry: MatchHistoryEntry): DeviceSaveHelper.SaveResult {
        val text = formatRichTextReport(entry)
        return DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = text,
            rawFileName = "match_report_${safeId(entry)}.txt",
            mimeType = "text/plain"
        )
    }

    fun saveTurnLogCsvToPhone(context: Context, entry: MatchHistoryEntry): DeviceSaveHelper.SaveResult {
        val csv = MatchReplay.exportTurnLogCsv(
            rulesetName = entry.rulesetName,
            playerNamesBySeat = entry.playerNamesBySeat,
            playRecords = entry.exportTurnRecords(),
            completeLog = entry.hasCompleteTurnLog
        )
        return DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = csv,
            rawFileName = "match_turns_${safeId(entry)}.csv",
            mimeType = "text/csv"
        )
    }

    fun saveMatchJsonToPhone(context: Context, entry: MatchHistoryEntry): DeviceSaveHelper.SaveResult {
        val json = MatchReplay.exportMatchJson(
            matchId = entry.matchId,
            rulesetName = entry.rulesetName,
            boardSizeLabel = entry.boardSizeLabel,
            topologyLabel = entry.topologyLabel,
            playerNamesBySeat = entry.playerNamesBySeat,
            finalScores = entry.finalScores,
            highestWord = entry.highestWord,
            highestWordScore = entry.highestWordScore,
            totalTurns = entry.totalTurns,
            endReason = entry.endReason,
            playRecords = entry.exportTurnRecords(),
            finalBoard = entry.finalBoard,
            completeLog = entry.hasCompleteTurnLog
        )
        return DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = json,
            rawFileName = "match_data_${safeId(entry)}.json",
            mimeType = "application/json"
        )
    }

    fun shareInteractiveHtml(context: Context, entry: MatchHistoryEntry): Boolean {
        val portable = toPortableReplay(entry) ?: return false
        return runCatching {
            val code = runCatching { ReplayCodec.encode(portable) }.getOrNull()
            val html = ReplayHtmlExporter.exportHtml(portable, shareCode = code)
            val dir = File(context.cacheDir, "replays").apply { mkdirs() }
            ShareCacheFiles.pruneStale(dir)
            val outFile = File(dir, "replay_${safeId(entry)}_${ShareCacheFiles.uniqueToken()}.html")
            outFile.writeText(html, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/html"
                putExtra(Intent.EXTRA_SUBJECT, "${entry.rulesetName} — Replay")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
            true
        }.getOrDefault(false)
    }

    fun shareReplayCodeAndLink(
        context: Context,
        entry: MatchHistoryEntry,
        linkFormat: com.competitivewords.core.util.ShareLinkFormat = com.competitivewords.core.util.ShareLinkFormat.DIRECT_URI
    ): Boolean {
        val code = encodeReplayCode(entry) ?: return false
        val link = ReplayCodec.buildDeepLink(code, linkFormat)
        val ranked = entry.playerNamesBySeat.entries
            .sortedByDescending { entry.finalScores[it.key] ?: 0 }
            .joinToString(" • ") { "${it.value}: ${entry.finalScores[it.key] ?: 0}" }
        val shareText = buildString {
            appendLine("${entry.rulesetName} (${entry.boardSizeLabel})")
            if (ranked.isNotBlank()) appendLine(ranked)
            appendLine()
            appendLine(link)
            appendLine()
            append(code)
        }
        return runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "${entry.rulesetName} — Replay")
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
            true
        }.getOrDefault(false)
    }
}

@Composable
fun ReplayExportDialog(
    entry: MatchHistoryEntry,
    onDismiss: () -> Unit,
    onShareImageCard: (() -> Unit)? = null,
    onShareTextSummary: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val useWebRedirect = LocalUseWebRedirectLinks.current
    val onToggleWebRedirect = LocalOnSetUseWebRedirectLinks.current
    var busyWork by remember { mutableStateOf(false) }
    // A failed export keeps this dialog open so the player can retry or pick another option.
    val showExportFailed: () -> Unit = {
        Toast.makeText(context, res.getString(R.string.replay_export_failed), Toast.LENGTH_SHORT).show()
    }
    var showWordSearchDialog by remember { mutableStateOf(false) }
    var showCrosswordDialog by remember { mutableStateOf(false) }
    var showGifOptionsDialog by remember { mutableStateOf(false) }
    val canExportReplay = entry.finalBoard != null

    fun showSaveFeedback(result: DeviceSaveHelper.SaveResult) {
        if (result.awaitingPicker) {
            // The document picker reports the outcome when the user finishes.
        } else if (result.success) {
            Toast.makeText(
                context,
                res.getString(R.string.export_saved_to_phone_toast, result.locationLabel),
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

    if (showWordSearchDialog && canExportReplay) {
        WordSearchExportDialog(
            entry = entry,
            onDismiss = {
                showWordSearchDialog = false
                onDismiss()
            }
        )
        return
    }
    if (showCrosswordDialog && canExportReplay) {
        CrosswordExportDialog(
            entry = entry,
            onDismiss = {
                showCrosswordDialog = false
                onDismiss()
            }
        )
        return
    }
    if (showGifOptionsDialog && canExportReplay) {
        GifExportOptionsDialog(
            entry = entry,
            onDismiss = {
                showGifOptionsDialog = false
                onDismiss()
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busyWork) onDismiss() },
        title = {
            Text(
                tr(R.string.replay_export_dialog_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            val scrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .fadeWhileMoreBelow(scrollState, AlertDialogDefaults.containerColor)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr(R.string.replay_export_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // ===== Section 1: Save Directly to Phone =====
                Text(
                    text = tr(R.string.export_section_save_to_phone),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                SideBySideOrStacked {
                    FilledTonalButton(
                        enabled = !busyWork,
                        onClick = {
                            busyWork = true
                            scope.launch {
                                val res = withContext(Dispatchers.Default) {
                                    ShareCardRenderer.saveMatchHistoryCardToPhone(context, entry)
                                }
                                busyWork = false
                                showSaveFeedback(res)
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_save_card_png_btn")
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        FullButtonLabel(tr(R.string.export_save_board_png_btn))
                    }
                    if (canExportReplay) {
                        FilledTonalButton(
                            enabled = !busyWork,
                            onClick = { showGifOptionsDialog = true },
                            shape = ExportButtonShape,
                            contentPadding = ExportButtonPadding,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("replay_save_gif_btn")
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            FullButtonLabel(tr(R.string.export_save_gif_btn))
                        }
                    }
                }

                if (canExportReplay) {
                    FilledTonalButton(
                        enabled = !busyWork,
                        onClick = {
                            busyWork = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    ReplayShareHelper.saveInteractiveHtmlToPhone(context, entry)
                                }
                                busyWork = false
                                showSaveFeedback(result)
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_save_html_btn")
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        FullButtonLabel(tr(R.string.export_save_html_replay_btn))
                    }
                }

                SideBySideOrStacked(spacing = 6.dp) {
                    OutlinedButton(
                        enabled = !busyWork,
                        onClick = {
                            busyWork = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    ReplayShareHelper.saveTextReportToPhone(context, entry)
                                }
                                busyWork = false
                                showSaveFeedback(result)
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_save_txt_btn")
                    ) {
                        FullButtonLabel(tr(R.string.export_save_txt_short))
                    }
                    OutlinedButton(
                        enabled = !busyWork,
                        onClick = {
                            busyWork = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    ReplayShareHelper.saveTurnLogCsvToPhone(context, entry)
                                }
                                busyWork = false
                                showSaveFeedback(result)
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_save_csv_btn")
                    ) {
                        FullButtonLabel(tr(R.string.export_save_csv_short))
                    }
                    OutlinedButton(
                        enabled = !busyWork,
                        onClick = {
                            busyWork = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    ReplayShareHelper.saveMatchJsonToPhone(context, entry)
                                }
                                busyWork = false
                                showSaveFeedback(result)
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_save_json_btn")
                    ) {
                        FullButtonLabel(tr(R.string.export_save_json_short))
                    }
                }

                // ===== Section 2: Printable Puzzles =====
                if (canExportReplay) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Text(
                        text = tr(R.string.export_section_puzzles),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    FilledTonalButton(
                        enabled = !busyWork,
                        onClick = { showWordSearchDialog = true },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_word_search_btn")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        FullButtonLabel(tr(R.string.replay_export_word_search_btn))
                    }
                    FilledTonalButton(
                        enabled = !busyWork,
                        onClick = { showCrosswordDialog = true },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_crossword_btn")
                    ) {
                        Icon(AppIcons.Spellcheck, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        FullButtonLabel(tr(R.string.replay_export_crossword_btn))
                    }
                }

                // ===== Section 3: Share & Copy =====
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                Text(
                    text = tr(R.string.export_section_share),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )

                if (canExportReplay) {
                    Button(
                        enabled = !busyWork,
                        onClick = { showGifOptionsDialog = true },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_gif_btn")
                    ) {
                        Icon(AppIcons.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        FullButtonLabel(tr(R.string.replay_export_gif_btn))
                    }

                    FilledTonalButton(
                        enabled = !busyWork,
                        onClick = {
                            busyWork = true
                            scope.launch {
                                val started = withContext(Dispatchers.IO) {
                                    ReplayShareHelper.shareInteractiveHtml(context, entry)
                                }
                                busyWork = false
                                if (started) onDismiss() else showExportFailed()
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_html_btn")
                    ) {
                        Icon(AppIcons.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        FullButtonLabel(tr(R.string.replay_export_html_btn))
                    }
                }

                // Share Board Card Image (always available via callback or default renderer)
                OutlinedButton(
                    enabled = !busyWork,
                    onClick = {
                        if (onShareImageCard != null) {
                            onDismiss()
                            onShareImageCard()
                        } else if (ShareCardRenderer.shareMatchHistoryCard(context, entry)) {
                            onDismiss()
                        } else {
                            showExportFailed()
                        }
                    },
                    shape = ExportButtonShape,
                    contentPadding = ExportButtonPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("replay_share_card_png_btn")
                ) {
                    Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    FullButtonLabel(tr(R.string.share_card_image_btn))
                }

                // Share Rich Text Report + Copy Text Report
                SideBySideOrStacked {
                    OutlinedButton(
                        enabled = !busyWork,
                        onClick = {
                            if (onShareTextSummary != null) {
                                onDismiss()
                                onShareTextSummary()
                            } else if (ReplayShareHelper.shareRichTextReport(context, entry)) {
                                onDismiss()
                            } else {
                                showExportFailed()
                            }
                        },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_share_text_report_btn")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        FullButtonLabel(tr(R.string.replay_export_text_summary_btn))
                    }
                    OutlinedButton(
                        enabled = !busyWork,
                        onClick = {
                            clipboard.setText(AnnotatedString(ReplayShareHelper.formatRichTextReport(entry)))
                            Toast.makeText(
                                context,
                                res.getString(R.string.export_text_report_copied_toast),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        shape = ExportButtonShape,
                        contentPadding = ExportButtonPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_copy_text_report_btn")
                    ) {
                        Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        FullButtonLabel(tr(R.string.export_copy_report_btn))
                    }
                }

                if (canExportReplay) {
                    ShareLinkFormatSelector(
                        useWebRedirect = useWebRedirect,
                        onToggle = onToggleWebRedirect,
                        compact = true,
                        tagPrefix = "replay_dialog_link_format"
                    )
                    SideBySideOrStacked {
                        OutlinedButton(
                            enabled = !busyWork,
                            onClick = {
                                val started = ReplayShareHelper.shareReplayCodeAndLink(
                                    context = context,
                                    entry = entry,
                                    linkFormat = currentShareLinkFormat(useWebRedirect)
                                )
                                if (started) onDismiss() else showExportFailed()
                            },
                            shape = ExportButtonShape,
                            contentPadding = ExportButtonPadding,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("replay_export_code_share_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            FullButtonLabel(tr(R.string.replay_export_code_share_btn))
                        }
                        OutlinedButton(
                            enabled = !busyWork,
                            onClick = {
                                val code = ReplayShareHelper.encodeReplayCode(entry)
                                if (code != null) {
                                    clipboard.setText(AnnotatedString(code))
                                    Toast.makeText(
                                        context,
                                        res.getString(R.string.replay_code_copied_toast),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    onDismiss()
                                } else {
                                    showExportFailed()
                                }
                            },
                            shape = ExportButtonShape,
                            contentPadding = ExportButtonPadding,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("replay_export_copy_code_btn")
                        ) {
                            Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            FullButtonLabel(tr(R.string.replay_export_copy_code_btn))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(enabled = !busyWork, onClick = onDismiss) { Text(tr(R.string.action_close)) }
        }
    )
}
