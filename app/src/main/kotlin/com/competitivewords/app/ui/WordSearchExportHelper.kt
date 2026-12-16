package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.core.model.Coord
import com.competitivewords.core.util.WordSearchExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil

/**
 * Renders and shares filled-in Word Search puzzles generated from completed match replays:
 * - High-resolution print-ready PNG puzzle sheet (optional Answer Key highlight)
 * - Self-contained offline interactive & printable HTML5 Word Search
 * - Monospaced plain-text grid + word bank
 */
object WordSearchExportHelper {

    private const val PNG_WIDTH = 1200

    fun buildPuzzleForEntry(
        entry: MatchHistoryEntry,
        seedOffset: Long = 0L
    ): WordSearchExporter.WordSearchPuzzle? {
        val board = entry.finalBoard ?: return null
        val lang = entry.rulesetSnapshot?.languageCodes?.firstOrNull() ?: "en"
        val baseSeed = WordSearchExporter.defaultSeed(entry.rulesetName, board)
        return WordSearchExporter.buildFromBoard(
            title = entry.rulesetName,
            finalBoard = board,
            playTurnRecords = entry.playTurnRecords,
            languageCode = lang,
            seed = baseSeed + seedOffset * 7919L
        )
    }

    fun renderPuzzleBitmap(
        puzzle: WordSearchExporter.WordSearchPuzzle,
        includeAnswerKey: Boolean = false
    ): Bitmap {
        val margin = 64f
        val headerHeight = 148f
        val gridMaxSpan = PNG_WIDTH - margin * 2f
        val cellSize = minOf(gridMaxSpan / puzzle.width.toFloat(), gridMaxSpan / puzzle.height.toFloat())
        val gridW = cellSize * puzzle.width
        val gridH = cellSize * puzzle.height
        val gridLeft = (PNG_WIDTH - gridW) / 2f
        val gridTop = margin + headerHeight

        val bank = puzzle.wordBank
        val cols = when {
            bank.size <= 8 -> 2
            bank.size <= 18 -> 3
            else -> 4
        }
        val rowsCount = if (bank.isEmpty()) 0 else ceil(bank.size / cols.toDouble()).toInt()
        val bankHeaderHeight = if (bank.isEmpty()) 0f else 64f
        val bankRowHeight = 44f
        val footerHeight = 64f
        val totalHeight = (gridTop + gridH + 40f + bankHeaderHeight + rowsCount * bankRowHeight + footerHeight)
            .toInt()
            .coerceAtLeast(1450)

        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Bitmap.createBitmap(
                PNG_WIDTH,
                totalHeight,
                Bitmap.Config.ARGB_8888,
                true,
                ColorSpace.get(ColorSpace.Named.SRGB)
            )
        } else {
            Bitmap.createBitmap(PNG_WIDTH, totalHeight, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(bmp)

        // Warm editorial off-white paper background
        canvas.drawColor(0xFFFCFBF7.toInt())

        // Outer border frame
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = 0xFFD8D2C5.toInt()
        }
        canvas.drawRoundRect(
            RectF(28f, 28f, PNG_WIDTH - 28f, totalHeight - 28f),
            24f,
            24f,
            framePaint
        )

        // Title & subtitle
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1A1D21.toInt()
            textSize = 44f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF5A6069.toInt()
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val headerTitle = if (includeAnswerKey) {
            "${puzzle.title} — Answer Key"
        } else {
            "${puzzle.title} — Word Search"
        }
        canvas.drawText(headerTitle.take(46), PNG_WIDTH / 2f, margin + 52f, titlePaint)
        canvas.drawText(
            "${puzzle.width}×${puzzle.height} Filled Grid  •  ${bank.size} Words to Find",
            PNG_WIDTH / 2f,
            margin + 96f,
            subtitlePaint
        )

        // Grid container background
        val gridBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        canvas.drawRect(gridLeft, gridTop, gridLeft + gridW, gridTop + gridH, gridBgPaint)

        val answerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFDE68A.toInt() }
        val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = 0xFFDCD6C9.toInt()
        }
        val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1A1D21.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = (cellSize * 0.56f).coerceIn(14f, 44f)
        }

        val fm = letterPaint.fontMetrics
        for (y in 0 until puzzle.height) {
            for (x in 0 until puzzle.width) {
                val left = gridLeft + x * cellSize
                val top = gridTop + y * cellSize
                val coord = Coord(x, y)
                if (includeAnswerKey && coord in puzzle.originalTileCoords) {
                    canvas.drawRect(left + 1f, top + 1f, left + cellSize - 1f, top + cellSize - 1f, answerFillPaint)
                }
                canvas.drawRect(left, top, left + cellSize, top + cellSize, gridLinePaint)

                val sym = puzzle.grid[y][x]
                val cx = left + cellSize / 2f
                val cy = top + cellSize / 2f - (fm.ascent + fm.descent) / 2f
                canvas.drawText(sym, cx, cy, letterPaint)
            }
        }

        // Bold outer border around the letter matrix
        val outerGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = 0xFF1A1D21.toInt()
        }
        canvas.drawRect(gridLeft, gridTop, gridLeft + gridW, gridTop + gridH, outerGridPaint)

        // Word Bank section
        if (bank.isNotEmpty()) {
            val bankTop = gridTop + gridH + 44f
            val bankHeadingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF0F766E.toInt()
                textSize = 26f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                letterSpacing = 0.08f
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText("WORDS TO FIND (${bank.size})", margin, bankTop + 26f, bankHeadingPaint)

            val wordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF1A1D21.toInt()
                textSize = 27f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textAlign = Paint.Align.LEFT
            }
            val colWidth = (PNG_WIDTH - margin * 2f) / cols.toFloat()
            val listStartY = bankTop + bankHeaderHeight + 10f
            for ((idx, word) in bank.withIndex()) {
                val col = idx % cols
                val row = idx / cols
                val x = margin + col * colWidth
                val y = listStartY + row * bankRowHeight
                canvas.drawText(word, x, y, wordPaint)
            }
        }

        return bmp
    }

    fun sharePuzzlePng(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: WordSearchExporter.WordSearchPuzzle,
        includeAnswerKey: Boolean
    ): Boolean = runCatching {
        val bmp = renderPuzzleBitmap(puzzle, includeAnswerKey = includeAnswerKey)
        val dir = File(context.cacheDir, "replays").apply { mkdirs() }
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifEmpty { "match" }
        val suffix = if (includeAnswerKey) "answers" else "puzzle"
        ShareCacheFiles.pruneStale(dir)
        val outFile = File(dir, "wordsearch_${safeName}_${suffix}_${ShareCacheFiles.uniqueToken()}.png")
        val encoded = try {
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        } finally {
            bmp.recycle()
        }
        if (!encoded) {
            // A partial PNG must not be shared.
            outFile.delete()
            error("PNG encoding failed")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_SUBJECT, "${puzzle.title} — Word Search")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    fun sharePuzzleHtml(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: WordSearchExporter.WordSearchPuzzle
    ): Boolean = runCatching {
        val html = WordSearchExporter.exportInteractiveHtml(puzzle)
        val dir = File(context.cacheDir, "replays").apply { mkdirs() }
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifEmpty { "match" }
        ShareCacheFiles.pruneStale(dir)
        val outFile = File(dir, "wordsearch_${safeName}_${ShareCacheFiles.uniqueToken()}.html")
        outFile.writeText(html, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_SUBJECT, "${puzzle.title} — Word Search")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    fun sharePuzzleText(
        context: Context,
        puzzle: WordSearchExporter.WordSearchPuzzle
    ): Boolean = runCatching {
        val text = WordSearchExporter.formatPlainText(puzzle)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "${puzzle.title} — Word Search")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    fun savePuzzlePngToPhone(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: WordSearchExporter.WordSearchPuzzle,
        includeAnswerKey: Boolean
    ): DeviceSaveHelper.SaveResult {
        val bmp = renderPuzzleBitmap(puzzle, includeAnswerKey = includeAnswerKey)
        return try {
            val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "match" }
            val suffix = if (includeAnswerKey) "answers" else "puzzle"
            DeviceSaveHelper.savePngToGallery(context, bmp, "wordsearch_${safeName}_$suffix.png")
        } finally {
            bmp.recycle()
        }
    }

    fun savePuzzleHtmlToPhone(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: WordSearchExporter.WordSearchPuzzle
    ): DeviceSaveHelper.SaveResult {
        val html = WordSearchExporter.exportInteractiveHtml(puzzle)
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "match" }
        return DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = html,
            rawFileName = "wordsearch_$safeName.html",
            mimeType = "text/html"
        )
    }
}

@Composable
fun WordSearchExportDialog(
    entry: MatchHistoryEntry,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val onPuzzleExported = LocalOnPuzzleExported.current

    var seedOffset by remember(entry.matchId) { mutableLongStateOf(0L) }
    var showAnswerKey by remember(entry.matchId) { mutableStateOf(false) }
    var exportingPng by remember { mutableStateOf(false) }

    val puzzle = remember(entry.matchId, seedOffset) {
        WordSearchExportHelper.buildPuzzleForEntry(entry, seedOffset)
    }

    AlertDialog(
        onDismissRequest = { if (!exportingPng) onDismiss() },
        title = {
            Text(
                text = tr(R.string.word_search_dialog_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (puzzle == null) {
                Text(tr(R.string.word_search_export_error))
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = tr(
                            R.string.word_search_dialog_subtitle,
                            puzzle.width,
                            puzzle.height,
                            puzzle.wordBank.size
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Live preview of the fully filled Word Search grid
                    WordSearchPreviewGrid(
                        puzzle = puzzle,
                        showAnswerKey = showAnswerKey,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(puzzle.width.toFloat() / puzzle.height.toFloat())
                            .testTag("word_search_preview_grid")
                    )

                    // Controls: Answer Key toggle + Reshuffle Filler letters
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = showAnswerKey,
                            onClick = { showAnswerKey = !showAnswerKey },
                            label = {
                                Text(
                                    tr(R.string.word_search_show_answers),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("word_search_answer_toggle")
                        )
                        OutlinedButton(
                            onClick = { seedOffset++ },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("word_search_reshuffle_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.word_search_reshuffle_filler), maxLines = 1)
                        }
                    }

                    // Direct Save to Phone actions
                    Text(
                        text = tr(R.string.export_section_save_to_phone),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            enabled = !exportingPng,
                            onClick = {
                                exportingPng = true
                                scope.launch {
                                    val saveResult = withContext(Dispatchers.Default) {
                                        WordSearchExportHelper.savePuzzlePngToPhone(
                                            context = context,
                                            entry = entry,
                                            puzzle = puzzle,
                                            includeAnswerKey = showAnswerKey
                                        )
                                    }
                                    exportingPng = false
                                    if (saveResult.awaitingPicker) {
                                        // The document picker reports the outcome; the export counts once its file is written.
                                        DeviceSaveHelper.pendingPickerCompletion = { onPuzzleExported() }
                                    } else if (saveResult.success) {
                                        onPuzzleExported()
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.export_saved_to_phone_toast, saveResult.locationLabel),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.word_search_export_error),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("word_search_save_png_btn")
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.export_save_png_short), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(
                            enabled = !exportingPng,
                            onClick = {
                                exportingPng = true
                                scope.launch {
                                    val saveResult = withContext(Dispatchers.IO) {
                                        WordSearchExportHelper.savePuzzleHtmlToPhone(context, entry, puzzle)
                                    }
                                    exportingPng = false
                                    if (saveResult.awaitingPicker) {
                                        // The document picker reports the outcome; the export counts once its file is written.
                                        DeviceSaveHelper.pendingPickerCompletion = { onPuzzleExported() }
                                    } else if (saveResult.success) {
                                        onPuzzleExported()
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.export_saved_to_phone_toast, saveResult.locationLabel),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            res.getString(R.string.word_search_export_error),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("word_search_save_html_btn")
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.export_save_html_short), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    // Export Actions
                    Button(
                        enabled = !exportingPng,
                        onClick = {
                            exportingPng = true
                            scope.launch {
                                val ok = withContext(Dispatchers.Default) {
                                    WordSearchExportHelper.sharePuzzlePng(
                                        context = context,
                                        entry = entry,
                                        puzzle = puzzle,
                                        includeAnswerKey = showAnswerKey
                                    )
                                }
                                exportingPng = false
                                if (ok) {
                                    onPuzzleExported()
                                    onDismiss()
                                } else {
                                    Toast.makeText(
                                        context,
                                        res.getString(R.string.word_search_export_error),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("word_search_export_png_btn")
                    ) {
                        if (exportingPng) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = if (showAnswerKey) tr(R.string.word_search_share_answers_png_btn)
                            else tr(R.string.word_search_share_png_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    FilledTonalButton(
                        enabled = !exportingPng,
                        onClick = {
                            exportingPng = true
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    WordSearchExportHelper.sharePuzzleHtml(context, entry, puzzle)
                                }
                                exportingPng = false
                                if (ok) {
                                    onPuzzleExported()
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, res.getString(R.string.word_search_export_error), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("word_search_export_html_btn")
                    ) {
                        Icon(AppIcons.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            tr(R.string.word_search_share_html_btn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = !exportingPng,
                            onClick = {
                                if (WordSearchExportHelper.sharePuzzleText(context, puzzle)) {
                                    onPuzzleExported()
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, res.getString(R.string.word_search_export_error), Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("word_search_export_text_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.word_search_share_text_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            enabled = !exportingPng,
                            onClick = {
                                clipboard.setText(AnnotatedString(WordSearchExporter.formatPlainText(puzzle)))
                                onPuzzleExported()
                                Toast.makeText(
                                    context,
                                    res.getString(R.string.word_search_copied_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("word_search_copy_text_btn")
                        ) {
                            Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.word_search_copy_text_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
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

@Composable
private fun WordSearchPreviewGrid(
    puzzle: WordSearchExporter.WordSearchPuzzle,
    showAnswerKey: Boolean,
    modifier: Modifier = Modifier
) {
    val paperBg = Color(0xFFFCFBF7)
    val gridLine = Color(0xFFD5CFC3)
    val inkColor = Color(0xFF1A1D21)
    val answerHighlight = Color(0xFFFDE68A)

    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.5.dp, inkColor.copy(alpha = 0.7f)),
        color = paperBg,
        modifier = modifier
    ) {
        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
            val cellW = size.width / puzzle.width.toFloat()
            val cellH = size.height / puzzle.height.toFloat()
            val cell = minOf(cellW, cellH)
            paint.textSize = (cell * 0.62f).coerceAtLeast(6f)
            paint.color = inkColor.toArgb()
            val fm = paint.fontMetrics

            for (y in 0 until puzzle.height) {
                for (x in 0 until puzzle.width) {
                    val left = x * cellW
                    val top = y * cellH
                    if (showAnswerKey && Coord(x, y) in puzzle.originalTileCoords) {
                        drawRect(
                            color = answerHighlight,
                            topLeft = Offset(left, top),
                            size = Size(cellW, cellH)
                        )
                    }
                    // Subtle gridlines
                    drawLine(
                        color = gridLine,
                        start = Offset(left, top),
                        end = Offset(left + cellW, top),
                        strokeWidth = 0.8f
                    )
                    drawLine(
                        color = gridLine,
                        start = Offset(left, top),
                        end = Offset(left, top + cellH),
                        strokeWidth = 0.8f
                    )
                    val sym = puzzle.grid[y][x]
                    val cx = left + cellW / 2f
                    val cy = top + cellH / 2f - (fm.ascent + fm.descent) / 2f
                    drawContext.canvas.nativeCanvas.drawText(sym, cx, cy, paint)
                }
            }
        }
    }
}
