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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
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
import com.competitivewords.app.data.WordDefinitionRepository
import com.competitivewords.core.model.Coord
import com.competitivewords.core.util.CrosswordClueGenerator
import com.competitivewords.core.util.CrosswordExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Renders and shares numbered Crossword puzzles (with hints/clues) generated from completed match replays:
 * - High-resolution print-ready PNG crossword sheet with Across & Down clues
 * - Self-contained offline interactive & printable HTML5 Crossword solver
 * - Clean monospaced plain-text grid + clues
 */
object CrosswordExportHelper {

    private const val PNG_WIDTH = 1200

    fun buildPuzzleForEntry(entry: MatchHistoryEntry): CrosswordExporter.CrosswordPuzzle? {
        val board = entry.finalBoard ?: return null
        val lang = entry.rulesetSnapshot?.languageCodes?.firstOrNull() ?: "en"
        return CrosswordExporter.buildFromBoard(
            title = entry.rulesetName,
            finalBoard = board,
            playTurnRecords = entry.playTurnRecords,
            playerNamesBySeat = entry.playerNamesBySeat,
            languageCode = lang,
            cropToUsedBounds = true
        )
    }

    private fun wrapLine(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isBlank()) return emptyList()
        // A single token wider than the column is broken into pieces that fit.
        val words = text.split(" ").flatMap { token -> splitOversizedToken(token, paint, maxWidth) }
        val lines = ArrayList<String>()
        var current = StringBuilder()
        for (w in words) {
            val candidate = if (current.isEmpty()) w else "$current $w"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) lines.add(current.toString())
                current = StringBuilder(w)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }

    private fun splitOversizedToken(token: String, paint: Paint, maxWidth: Float): List<String> {
        if (token.isEmpty() || paint.measureText(token) <= maxWidth) return listOf(token)
        val pieces = ArrayList<String>()
        var start = 0
        while (start < token.length) {
            var end = start + 1
            while (end < token.length && paint.measureText(token, start, end + 1) <= maxWidth) end++
            pieces.add(token.substring(start, end))
            start = end
        }
        return pieces
    }

    /** Thrown when the clues can't fit within the PNG's maximum height, even at the smallest font. */
    class CluesDoNotFitException : IllegalStateException("Crossword clues don't fit in one image")

    private const val MAX_PNG_HEIGHT = 4200

    fun renderCrosswordBitmap(
        puzzle: CrosswordExporter.CrosswordPuzzle,
        hintStyle: CrosswordExporter.HintStyle = CrosswordExporter.HintStyle.SMART_CLUES,
        customHints: Map<String, String> = emptyMap(),
        includeAnswerKey: Boolean = false
    ): Bitmap {
        val margin = 60f
        val headerHeight = 140f
        val gridMaxW = PNG_WIDTH - margin * 2f
        val gridMaxH = 820f
        val cellSize = minOf(
            gridMaxW / puzzle.width.coerceAtLeast(1).toFloat(),
            gridMaxH / puzzle.height.coerceAtLeast(1).toFloat()
        ).coerceIn(28f, 76f)
        val gridW = cellSize * puzzle.width
        val gridH = cellSize * puzzle.height
        val gridLeft = (PNG_WIDTH - gridW) / 2f
        val gridTop = margin + headerHeight

        val cluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1F242B.toInt()
            textSize = 23f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val colGap = 40f
        val colWidth = (PNG_WIDTH - margin * 2f - colGap) / 2f
        val cluesTop = gridTop + gridH + 48f
        val cluesHeaderH = 44f
        val footerH = 64f

        // Every clue must appear: shrink the clue text until they all fit, or refuse the export.
        var lineHeight = 31f
        var acrossLines: List<String> = emptyList()
        var downLines: List<String> = emptyList()
        var neededHeight = Float.MAX_VALUE
        for (fontSize in listOf(23f, 20f, 17f, 15f)) {
            cluePaint.textSize = fontSize
            lineHeight = fontSize * 1.35f
            acrossLines = puzzle.acrossEntries.flatMap { e ->
                val ans = if (includeAnswerKey) " [${e.word}]" else ""
                wrapLine("${e.number}. ${e.directionMarker}${e.hintFor(hintStyle, customHints)}$ans", cluePaint, colWidth)
            }
            downLines = puzzle.downEntries.flatMap { e ->
                val ans = if (includeAnswerKey) " [${e.word}]" else ""
                wrapLine("${e.number}. ${e.directionMarker}${e.hintFor(hintStyle, customHints)}$ans", cluePaint, colWidth)
            }
            val clueRows = maxOf(acrossLines.size, downLines.size)
            neededHeight = cluesTop + cluesHeaderH + 14f + clueRows * lineHeight + footerH
            if (neededHeight <= MAX_PNG_HEIGHT) break
        }
        if (neededHeight > MAX_PNG_HEIGHT) throw CluesDoNotFitException()
        val totalHeight = neededHeight.toInt().coerceIn(1350, MAX_PNG_HEIGHT)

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

        canvas.drawColor(0xFFFCFBF7.toInt())

        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = 0xFFD8D2C5.toInt()
        }
        canvas.drawRoundRect(
            RectF(26f, 26f, PNG_WIDTH - 26f, totalHeight - 26f),
            24f,
            24f,
            framePaint
        )

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF171A1F.toInt()
            textSize = 42f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF5A6069.toInt()
            textSize = 24f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        val headerTitle = if (includeAnswerKey) {
            "${puzzle.title} — Crossword Key"
        } else {
            "${puzzle.title} — Crossword"
        }
        canvas.drawText(headerTitle.take(46), PNG_WIDTH / 2f, margin + 48f, titlePaint)
        canvas.drawText(
            "${puzzle.width}×${puzzle.height}  •  ${puzzle.acrossEntries.size} Across  •  ${puzzle.downEntries.size} Down",
            PNG_WIDTH / 2f,
            margin + 90f,
            subtitlePaint
        )

        val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF171A1F.toInt() }
        val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            color = 0xFF334155.toInt()
        }
        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF334155.toInt()
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = (cellSize * 0.25f).coerceIn(10f, 18f)
        }
        val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF171A1F.toInt()
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = (cellSize * 0.54f).coerceIn(14f, 40f)
        }
        val fm = letterPaint.fontMetrics

        for (y in 0 until puzzle.height) {
            for (x in 0 until puzzle.width) {
                val left = gridLeft + x * cellSize
                val top = gridTop + y * cellSize
                val c = Coord(x, y)
                val sym = puzzle.cellLetters[c]
                if (sym == null) {
                    canvas.drawRect(left, top, left + cellSize, top + cellSize, blackPaint)
                } else {
                    canvas.drawRect(left, top, left + cellSize, top + cellSize, whitePaint)
                    canvas.drawRect(left, top, left + cellSize, top + cellSize, linePaint)
                    val num = puzzle.cellNumbers[c]
                    if (num != null) {
                        canvas.drawText(
                            num.toString(),
                            left + cellSize * 0.08f,
                            top + numPaint.textSize + cellSize * 0.04f,
                            numPaint
                        )
                    }
                    if (includeAnswerKey) {
                        val cx = left + cellSize / 2f
                        val cy = top + cellSize * 0.56f - (fm.ascent + fm.descent) / 2f
                        canvas.drawText(sym, cx, cy, letterPaint)
                    }
                }
            }
        }

        val outerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = 0xFF171A1F.toInt()
        }
        canvas.drawRect(gridLeft, gridTop, gridLeft + gridW, gridTop + gridH, outerBorder)

        val colHeadingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1D4ED8.toInt()
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.07f
        }
        canvas.drawText("ACROSS", margin, cluesTop + 26f, colHeadingPaint)
        canvas.drawText("DOWN", margin + colWidth + colGap, cluesTop + 26f, colHeadingPaint)

        val listStartY = cluesTop + cluesHeaderH + 14f
        acrossLines.forEachIndexed { idx, line ->
            canvas.drawText(line, margin, listStartY + idx * lineHeight, cluePaint)
        }
        downLines.forEachIndexed { idx, line ->
            canvas.drawText(line, margin + colWidth + colGap, listStartY + idx * lineHeight, cluePaint)
        }

        return bmp
    }

    fun shareCrosswordPng(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: CrosswordExporter.CrosswordPuzzle,
        hintStyle: CrosswordExporter.HintStyle,
        customHints: Map<String, String>,
        includeAnswerKey: Boolean
    ): Boolean = runCatching {
        val bmp = renderCrosswordBitmap(puzzle, hintStyle, customHints, includeAnswerKey)
        val dir = File(context.cacheDir, "replays").apply { mkdirs() }
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifEmpty { "match" }
        val suffix = if (includeAnswerKey) "key" else "puzzle"
        ShareCacheFiles.pruneStale(dir)
        val outFile = File(dir, "crossword_${safeName}_${suffix}_${ShareCacheFiles.uniqueToken()}.png")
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
            putExtra(Intent.EXTRA_SUBJECT, "${puzzle.title} — Crossword")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    fun shareCrosswordHtml(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: CrosswordExporter.CrosswordPuzzle,
        hintStyle: CrosswordExporter.HintStyle,
        customHints: Map<String, String>
    ): Boolean = runCatching {
        val html = CrosswordExporter.exportInteractiveHtml(puzzle, hintStyle, customHints)
        val dir = File(context.cacheDir, "replays").apply { mkdirs() }
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifEmpty { "match" }
        ShareCacheFiles.pruneStale(dir)
        val outFile = File(dir, "crossword_${safeName}_${ShareCacheFiles.uniqueToken()}.html")
        outFile.writeText(html, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_SUBJECT, "${puzzle.title} — Interactive Crossword")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    fun shareCrosswordText(
        context: Context,
        puzzle: CrosswordExporter.CrosswordPuzzle,
        hintStyle: CrosswordExporter.HintStyle,
        customHints: Map<String, String>,
        includeAnswerKey: Boolean
    ): Boolean = runCatching {
        val text = CrosswordExporter.formatPlainText(puzzle, hintStyle, customHints, includeAnswerKey)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "${puzzle.title} — Crossword")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(sendIntent, null))
        true
    }.getOrDefault(false)

    fun saveCrosswordPngToPhone(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: CrosswordExporter.CrosswordPuzzle,
        hintStyle: CrosswordExporter.HintStyle,
        customHints: Map<String, String>,
        includeAnswerKey: Boolean
    ): DeviceSaveHelper.SaveResult {
        val bmp = try {
            renderCrosswordBitmap(puzzle, hintStyle, customHints, includeAnswerKey)
        } catch (_: CluesDoNotFitException) {
            return DeviceSaveHelper.SaveResult(success = false, locationLabel = "")
        }
        return try {
            val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "match" }
            val suffix = if (includeAnswerKey) "key" else "puzzle"
            DeviceSaveHelper.savePngToGallery(context, bmp, "crossword_${safeName}_$suffix.png")
        } finally {
            bmp.recycle()
        }
    }

    fun saveCrosswordHtmlToPhone(
        context: Context,
        entry: MatchHistoryEntry,
        puzzle: CrosswordExporter.CrosswordPuzzle,
        hintStyle: CrosswordExporter.HintStyle,
        customHints: Map<String, String>
    ): DeviceSaveHelper.SaveResult {
        val html = CrosswordExporter.exportInteractiveHtml(puzzle, hintStyle, customHints)
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "match" }
        return DeviceSaveHelper.saveTextDocumentToDownloads(
            context = context,
            content = html,
            rawFileName = "crossword_$safeName.html",
            mimeType = "text/html"
        )
    }
}

private const val CLUE_PREVIEW_COUNT = 8

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CrosswordExportDialog(
    entry: MatchHistoryEntry,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val onPuzzleExported = LocalOnPuzzleExported.current
    var hintStyle by remember { mutableStateOf(CrosswordExporter.HintStyle.SMART_CLUES) }
    var showAnswerKey by remember { mutableStateOf(false) }
    var showAllClues by remember { mutableStateOf(false) }
    var customHints by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var editingEntry by remember { mutableStateOf<CrosswordExporter.CrosswordEntry?>(null) }
    var editDraft by remember { mutableStateOf("") }
    var renderingPng by remember { mutableStateOf(false) }
    var onlineCluesByWord by remember(entry.matchId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var fetchingOnlineClues by remember(entry.matchId) { mutableStateOf(false) }
    var usedWiktionaryClues by remember(entry.matchId) { mutableStateOf(false) }
    // Online clues send the board's words to Wiktionary, so they are fetched only when asked for.
    var onlineLookupRequested by remember(entry.matchId) { mutableStateOf(false) }

    val basePuzzle = remember(entry.matchId, entry.finalBoard) {
        CrosswordExportHelper.buildPuzzleForEntry(entry)
    }
    val wordsWithoutOfflineClue = remember(basePuzzle) {
        basePuzzle?.allEntries.orEmpty()
            .map { it.word.uppercase() }
            .distinct()
            .filter { !CrosswordClueGenerator.hasOfflineDefinitionClue(it, basePuzzle!!.languageCode) }
            .take(30)
    }

    // Enrich words lacking an offline clue via the Wiktionary REST API, once the player asks.
    LaunchedEffect(basePuzzle, onlineLookupRequested) {
        if (!onlineLookupRequested) return@LaunchedEffect
        if (basePuzzle == null || basePuzzle.totalWords == 0) return@LaunchedEffect
        val wordsToLookup = wordsWithoutOfflineClue
        if (wordsToLookup.isEmpty()) return@LaunchedEffect

        fetchingOnlineClues = true
        val resolved = LinkedHashMap<String, String>()
        var anyRemote = false
        for (word in wordsToLookup) {
            val def = WordDefinitionRepository.lookup(word, basePuzzle.languageCode)
            if (def != null) {
                val clue = CrosswordClueGenerator.sanitizeDefinitionAsClue(
                    word = word,
                    rawDefinition = def.definition,
                    partOfSpeech = def.partOfSpeech
                )
                if (!clue.isNullOrBlank()) {
                    resolved[word] = clue
                    if (def.sourceUrl != null) anyRemote = true
                    onlineCluesByWord = HashMap(resolved)
                }
            }
        }
        usedWiktionaryClues = anyRemote
        fetchingOnlineClues = false
    }

    val puzzle = remember(basePuzzle, onlineCluesByWord) {
        basePuzzle?.withResolvedClues(onlineCluesByWord)
    }

    if (puzzle == null || puzzle.totalWords == 0) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(tr(R.string.crossword_export_title), fontWeight = FontWeight.Bold) },
            text = { Text(tr(R.string.crossword_export_empty)) },
            confirmButton = {
                TextButton(onClick = onDismiss) { Text(tr(R.string.action_close)) }
            }
        )
        return
    }

    editingEntry?.let { target ->
        AlertDialog(
            onDismissRequest = { editingEntry = null },
            title = {
                val dirLabel = if (target.axis == com.competitivewords.core.model.Axis.HORIZONTAL) {
                    tr(R.string.crossword_across_label)
                } else {
                    tr(R.string.crossword_down_label)
                }
                Text(tr(R.string.crossword_edit_clue_title, target.number, dirLabel, target.word))
            },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    label = { Text(tr(R.string.crossword_edit_clue_hint)) },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("crossword_clue_edit_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = editDraft.trim()
                        customHints = if (cleaned.isEmpty()) {
                            customHints - target.entryId()
                        } else {
                            customHints + (target.entryId() to cleaned)
                        }
                        editingEntry = null
                    },
                    modifier = Modifier.testTag("crossword_clue_save_btn")
                ) {
                    Text(tr(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingEntry = null }) { Text(tr(R.string.action_cancel)) }
            }
        )
    }

    AlertDialog(
        onDismissRequest = { if (!renderingPng) onDismiss() },
        title = {
            Text(
                text = tr(R.string.crossword_export_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = tr(
                        R.string.crossword_export_meta,
                        puzzle.width,
                        puzzle.height,
                        puzzle.acrossEntries.size,
                        puzzle.downEntries.size
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Live crossword preview
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CrosswordPreviewGrid(
                        puzzle = puzzle,
                        showAnswerKey = showAnswerKey,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(
                                (puzzle.width.toFloat() / puzzle.height.coerceAtLeast(1).toFloat())
                                    .coerceIn(0.7f, 1.5f)
                            )
                            .padding(8.dp)
                    )
                }

                // Hint Style chips
                Text(
                    text = tr(R.string.crossword_hint_style_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        CrosswordExporter.HintStyle.SMART_CLUES to R.string.crossword_style_smart,
                        CrosswordExporter.HintStyle.ANAGRAM to R.string.crossword_style_anagram,
                        CrosswordExporter.HintStyle.FIRST_LETTER to R.string.crossword_style_first_letter,
                        CrosswordExporter.HintStyle.LENGTH_ONLY to R.string.crossword_style_length
                    ).forEach { (style, labelRes) ->
                        FilterChip(
                            selected = hintStyle == style,
                            onClick = { hintStyle = style },
                            label = { Text(tr(labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("crossword_style_${style.name.lowercase()}")
                        )
                    }
                }

                // Answer Key toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr(R.string.crossword_show_answers),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = showAnswerKey,
                        onCheckedChange = { showAnswerKey = it },
                        modifier = Modifier.testTag("crossword_answer_key_switch")
                    )
                }

                // Interactive clue list (tap any clue to customize!)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tr(R.string.crossword_clues_preview_heading),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (fetchingOnlineClues) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                Text(
                                    text = tr(R.string.crossword_generating_clues_status),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (usedWiktionaryClues) {
                            Text(
                                text = tr(R.string.crossword_clues_wiktionary_attribution),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (!onlineLookupRequested && wordsWithoutOfflineClue.isNotEmpty()) {
                            TextButton(
                                onClick = { onlineLookupRequested = true },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(tr(R.string.crossword_lookup_clues_online, wordsWithoutOfflineClue.size))
                            }
                        }
                        if (puzzle.acrossEntries.isNotEmpty()) {
                            Text(
                                text = tr(R.string.crossword_across_label),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            puzzle.acrossEntries.take(if (showAllClues) Int.MAX_VALUE else CLUE_PREVIEW_COUNT).forEach { e ->
                                CrosswordClueRow(
                                    entry = e,
                                    hintText = e.directionMarker + e.hintFor(hintStyle, customHints),
                                    showAnswer = showAnswerKey,
                                    onEdit = {
                                        editDraft = e.hintFor(hintStyle, customHints)
                                        editingEntry = e
                                    }
                                )
                            }
                        }
                        if (puzzle.downEntries.isNotEmpty()) {
                            Text(
                                text = tr(R.string.crossword_down_label),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            puzzle.downEntries.take(if (showAllClues) Int.MAX_VALUE else CLUE_PREVIEW_COUNT).forEach { e ->
                                CrosswordClueRow(
                                    entry = e,
                                    hintText = e.directionMarker + e.hintFor(hintStyle, customHints),
                                    showAnswer = showAnswerKey,
                                    onEdit = {
                                        editDraft = e.hintFor(hintStyle, customHints)
                                        editingEntry = e
                                    }
                                )
                            }
                        }
                        val hiddenClues = (puzzle.acrossEntries.size - CLUE_PREVIEW_COUNT).coerceAtLeast(0) +
                            (puzzle.downEntries.size - CLUE_PREVIEW_COUNT).coerceAtLeast(0)
                        if (hiddenClues > 0) {
                            TextButton(
                                onClick = { showAllClues = !showAllClues },
                                modifier = Modifier.testTag("crossword_toggle_all_clues")
                            ) {
                                Text(
                                    if (showAllClues) tr(R.string.crossword_show_fewer_clues)
                                    else tr(R.string.crossword_show_all_clues, puzzle.acrossEntries.size + puzzle.downEntries.size)
                                )
                            }
                        }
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
                        enabled = !renderingPng,
                        onClick = {
                            renderingPng = true
                            scope.launch {
                                val saveResult = withContext(Dispatchers.Default) {
                                    CrosswordExportHelper.saveCrosswordPngToPhone(
                                        context = context,
                                        entry = entry,
                                        puzzle = puzzle,
                                        hintStyle = hintStyle,
                                        customHints = customHints,
                                        includeAnswerKey = showAnswerKey
                                    )
                                }
                                renderingPng = false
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
                                    Toast.makeText(context, res.getString(R.string.crossword_export_error), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("crossword_save_png_btn")
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.export_save_png_short), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        enabled = !renderingPng,
                        onClick = {
                            renderingPng = true
                            scope.launch {
                                val saveResult = withContext(Dispatchers.IO) {
                                    CrosswordExportHelper.saveCrosswordHtmlToPhone(
                                        context = context,
                                        entry = entry,
                                        puzzle = puzzle,
                                        hintStyle = hintStyle,
                                        customHints = customHints
                                    )
                                }
                                renderingPng = false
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
                                    Toast.makeText(context, res.getString(R.string.crossword_export_error), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("crossword_save_html_btn")
                    ) {
                        Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.export_save_html_short), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                // Export actions
                Button(
                    enabled = !renderingPng,
                    onClick = {
                        renderingPng = true
                        scope.launch {
                            val ok = withContext(Dispatchers.Default) {
                                CrosswordExportHelper.shareCrosswordPng(
                                    context = context,
                                    entry = entry,
                                    puzzle = puzzle,
                                    hintStyle = hintStyle,
                                    customHints = customHints,
                                    includeAnswerKey = showAnswerKey
                                )
                            }
                            renderingPng = false
                            if (ok) {
                                onPuzzleExported()
                            } else {
                                Toast.makeText(context, res.getString(R.string.crossword_export_error), Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("crossword_share_png_btn")
                ) {
                    if (renderingPng) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = if (showAnswerKey) tr(R.string.crossword_share_key_png_btn) else tr(R.string.crossword_share_png_btn),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    enabled = !renderingPng,
                    onClick = {
                        renderingPng = true
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                CrosswordExportHelper.shareCrosswordHtml(
                                    context = context,
                                    entry = entry,
                                    puzzle = puzzle,
                                    hintStyle = hintStyle,
                                    customHints = customHints
                                )
                            }
                            renderingPng = false
                            if (ok) {
                                onPuzzleExported()
                            } else {
                                Toast.makeText(context, res.getString(R.string.crossword_export_error), Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("crossword_share_html_btn")
                ) {
                    Icon(AppIcons.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.crossword_share_html_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = !renderingPng,
                        onClick = {
                            val started = CrosswordExportHelper.shareCrosswordText(
                                context = context,
                                puzzle = puzzle,
                                hintStyle = hintStyle,
                                customHints = customHints,
                                includeAnswerKey = showAnswerKey
                            )
                            if (started) {
                                onPuzzleExported()
                            } else {
                                Toast.makeText(context, res.getString(R.string.crossword_export_error), Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("crossword_share_text_btn")
                    ) {
                        Text(tr(R.string.crossword_share_text_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        enabled = !renderingPng,
                        onClick = {
                            val text = CrosswordExporter.formatPlainText(puzzle, hintStyle, customHints, showAnswerKey)
                            clipboard.setText(AnnotatedString(text))
                            onPuzzleExported()
                            Toast.makeText(context, res.getString(R.string.crossword_copied_toast), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("crossword_copy_text_btn")
                    ) {
                        Text(tr(R.string.crossword_copy_text_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !renderingPng,
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

@Composable
private fun CrosswordClueRow(
    entry: CrosswordExporter.CrosswordEntry,
    hintText: String,
    showAnswer: Boolean,
    onEdit: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "${entry.number}. $hintText" + if (showAnswer) " [${entry.word}]" else "",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = tr(R.string.crossword_edit_clue_cd),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun CrosswordPreviewGrid(
    puzzle: CrosswordExporter.CrosswordPuzzle,
    showAnswerKey: Boolean,
    modifier: Modifier = Modifier
) {
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val blackColor = Color(0xFF171A1F)
    val whiteColor = Color(0xFFFFFFFF)
    val numPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = 0xFF334155.toInt()
        }
    }
    val letterPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = 0xFF171A1F.toInt()
        }
    }

    ComposeCanvas(modifier = modifier) {
        val w = puzzle.width.coerceAtLeast(1)
        val h = puzzle.height.coerceAtLeast(1)
        val cell = minOf(size.width / w, size.height / h)
        val ox = (size.width - cell * w) / 2f
        val oy = (size.height - cell * h) / 2f

        numPaint.textSize = (cell * 0.28f).coerceIn(7f, 14f)
        letterPaint.textSize = (cell * 0.52f).coerceIn(9f, 24f)
        val fm = letterPaint.fontMetrics

        for (y in 0 until h) {
            for (x in 0 until w) {
                val left = ox + x * cell
                val top = oy + y * cell
                val c = Coord(x, y)
                val sym = puzzle.cellLetters[c]
                if (sym == null) {
                    drawRect(color = blackColor, topLeft = Offset(left, top), size = Size(cell, cell))
                } else {
                    drawRect(color = whiteColor, topLeft = Offset(left, top), size = Size(cell, cell))
                    drawRect(
                        color = lineColor,
                        topLeft = Offset(left, top),
                        size = Size(cell, cell),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f)
                    )
                    val num = puzzle.cellNumbers[c]
                    if (num != null) {
                        drawContext.canvas.nativeCanvas.drawText(
                            num.toString(),
                            left + cell * 0.08f,
                            top + numPaint.textSize + cell * 0.04f,
                            numPaint
                        )
                    }
                    if (showAnswerKey) {
                        drawContext.canvas.nativeCanvas.drawText(
                            sym,
                            left + cell / 2f,
                            top + cell * 0.56f - (fm.ascent + fm.descent) / 2f,
                            letterPaint
                        )
                    }
                }
            }
        }
    }
}
