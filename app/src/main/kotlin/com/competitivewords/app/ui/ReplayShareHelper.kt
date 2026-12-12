package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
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
import com.competitivewords.core.model.BoardTopology
import com.competitivewords.core.util.ReplayCodec
import com.competitivewords.core.util.ReplayHtmlExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Helper utilities and dialog for exporting & sharing interactive game replays:
 * - Animated looping `.gif` replay video (turn-by-turn board progression)
 * - Self-contained offline `.html` interactive replay viewer (anyone can step through in any browser)
 * - Compact in-app Replay Code (`CWR1:...`) & `competitivewords://replay?data=...` deep link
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
            playTurnRecords = entry.playTurnRecords,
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
            playTurnRecords = replay.playTurnRecords,
            isReplay = true,
            shiftHistory = replay.shiftHistory
        )
    }

    fun encodeReplayCode(entry: MatchHistoryEntry): String? {
        val portable = toPortableReplay(entry) ?: return null
        return runCatching { ReplayCodec.encode(portable) }.getOrNull()
    }

    fun shareInteractiveHtml(context: Context, entry: MatchHistoryEntry): Boolean {
        val portable = toPortableReplay(entry) ?: return false
        return runCatching {
            val code = runCatching { ReplayCodec.encode(portable) }.getOrNull()
            val html = ReplayHtmlExporter.exportHtml(portable, shareCode = code)
            val dir = File(context.cacheDir, "replays").apply { mkdirs() }
            val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(36).ifEmpty { "match" }
            val outFile = File(dir, "replay_$safeName.html")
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
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val useWebRedirect = LocalUseWebRedirectLinks.current
    val onToggleWebRedirect = LocalOnSetUseWebRedirectLinks.current
    var exportingGif by remember { mutableStateOf(false) }
    val canExportReplay = entry.finalBoard != null

    AlertDialog(
        onDismissRequest = { if (!exportingGif) onDismiss() },
        title = {
            Text(
                tr(R.string.replay_export_dialog_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(R.string.replay_export_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (canExportReplay) {
                    Button(
                        enabled = !exportingGif,
                        onClick = {
                            exportingGif = true
                            scope.launch {
                                val gifFile = withContext(Dispatchers.Default) {
                                    runCatching {
                                        ReplayGifExporter.generateReplayGifFile(context, entry)
                                    }.getOrNull()
                                }
                                exportingGif = false
                                if (gifFile != null) {
                                    ReplayGifExporter.shareGifFile(context, gifFile, entry.rulesetName)
                                    onDismiss()
                                } else {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.replay_export_gif_error),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_gif_btn")
                    ) {
                        if (exportingGif) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(tr(R.string.replay_export_gif_generating))
                        } else {
                            Icon(AppIcons.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(tr(R.string.replay_export_gif_btn))
                        }
                    }
                    FilledTonalButton(
                        enabled = !exportingGif,
                        onClick = {
                            ReplayShareHelper.shareInteractiveHtml(context, entry)
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_html_btn")
                    ) {
                        Icon(AppIcons.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.replay_export_html_btn))
                    }
                    ShareLinkFormatSelector(
                        useWebRedirect = useWebRedirect,
                        onToggle = onToggleWebRedirect,
                        compact = true,
                        tagPrefix = "replay_dialog_link_format"
                    )
                    FilledTonalButton(
                        enabled = !exportingGif,
                        onClick = {
                            ReplayShareHelper.shareReplayCodeAndLink(
                                context = context,
                                entry = entry,
                                linkFormat = currentShareLinkFormat(useWebRedirect)
                            )
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_code_share_btn")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.replay_export_code_share_btn))
                    }
                    OutlinedButton(
                        enabled = !exportingGif,
                        onClick = {
                            val code = ReplayShareHelper.encodeReplayCode(entry)
                            if (code != null) {
                                clipboard.setText(AnnotatedString(code))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.replay_code_copied_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            onDismiss()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("replay_export_copy_code_btn")
                    ) {
                        Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.replay_export_copy_code_btn))
                    }
                }
                if (onShareImageCard != null) {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onShareImageCard()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.share_card_image_btn))
                    }
                }
                if (onShareTextSummary != null) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onShareTextSummary()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(tr(R.string.replay_export_text_summary_btn))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_close)) }
        }
    )
}
