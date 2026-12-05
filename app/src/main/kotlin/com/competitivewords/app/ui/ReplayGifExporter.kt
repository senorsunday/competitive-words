package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.util.AnimatedGifEncoder
import java.io.File

/**
 * Renders a turn-by-turn animated GIF (`.gif`) of any finished match replay and shares it
 * via FileProvider (`image/gif`).
 */
object ReplayGifExporter {

    private const val GIF_WIDTH = 480
    private const val GIF_HEIGHT = 590
    private const val MAX_FRAMES = 64

    fun generateReplayGifFile(
        context: Context,
        entry: MatchHistoryEntry,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ): File? {
        val finalBoard = entry.finalBoard ?: return null
        val allFrames = MatchReplay.buildFrames(
            finalBoard = finalBoard,
            playRecords = entry.playTurnRecords,
            seatIndices = entry.playerNamesBySeat.keys
        )
        if (allFrames.isEmpty()) return null

        val sampledFrames = sampleFrames(allFrames, MAX_FRAMES)
        val bitmap = Bitmap.createBitmap(GIF_WIDTH, GIF_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val gifFrames = ArrayList<AnimatedGifEncoder.GifFrame>(sampledFrames.size)

        try {
            sampledFrames.forEachIndexed { idx, frame ->
                val isFirst = idx == 0
                val isLast = idx == sampledFrames.lastIndex
                renderFrame(
                    canvas = canvas,
                    entry = entry,
                    frame = frame,
                    stepIndex = idx,
                    totalSteps = sampledFrames.lastIndex,
                    isFinalFrame = isLast,
                    boardTheme = boardTheme,
                    tileTheme = tileTheme
                )
                val pixels = IntArray(GIF_WIDTH * GIF_HEIGHT)
                bitmap.getPixels(pixels, 0, GIF_WIDTH, 0, 0, GIF_WIDTH, GIF_HEIGHT)
                val delayCs = when {
                    isLast -> 260
                    isFirst -> 85
                    else -> 110
                }
                gifFrames += AnimatedGifEncoder.GifFrame(pixels, delayCs)
            }
        } finally {
            bitmap.recycle()
        }

        val gifBytes = AnimatedGifEncoder.encode(
            width = GIF_WIDTH,
            height = GIF_HEIGHT,
            frames = gifFrames,
            loopCount = 0
        )

        val dir = File(context.cacheDir, "replays").apply { mkdirs() }
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(36).ifEmpty { "match" }
        val outFile = File(dir, "replay_$safeName.gif")
        outFile.writeBytes(gifBytes)
        return outFile
    }

    fun shareGifFile(context: Context, file: File, title: String): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/gif"
                putExtra(Intent.EXTRA_SUBJECT, "$title — Replay GIF")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
            true
        }.getOrDefault(false)
    }

    private fun sampleFrames(
        frames: List<MatchReplay.ReplayFrame>,
        maxFrames: Int
    ): List<MatchReplay.ReplayFrame> {
        if (frames.size <= maxFrames) return frames
        val result = ArrayList<MatchReplay.ReplayFrame>(maxFrames)
        val last = frames.lastIndex
        for (i in 0 until maxFrames) {
            val mapped = ((i.toLong() * last) / (maxFrames - 1)).toInt().coerceIn(0, last)
            result += frames[mapped]
        }
        return result
    }

    private fun renderFrame(
        canvas: Canvas,
        entry: MatchHistoryEntry,
        frame: MatchReplay.ReplayFrame,
        stepIndex: Int,
        totalSteps: Int,
        isFinalFrame: Boolean,
        boardTheme: BoardTheme,
        tileTheme: TileTheme
    ) {
        // 1. Solid deep emerald background
        canvas.drawColor(0xFF0E2924.toInt())

        // 2. Header bar
        val headerBg = Paint().apply { color = 0xFF143C34.toInt() }
        canvas.drawRect(0f, 0f, GIF_WIDTH.toFloat(), 88f, headerBg)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(truncate(entry.rulesetName, 26), 16f, 30f, titlePaint)

        val turnBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4D58D.toInt()
            textSize = 15f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val turnBadge = if (isFinalFrame) "FINAL" else "TURN $stepIndex/$totalSteps"
        canvas.drawText(turnBadge, GIF_WIDTH - 16f, 29f, turnBadgePaint)

        // Score strip
        val rankedSeats = entry.playerNamesBySeat.entries
            .sortedByDescending { frame.scoresBySeat[it.key] ?: 0 }
            .take(4)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG)
        val pillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        if (rankedSeats.isNotEmpty()) {
            val gap = 8f
            val totalWidth = GIF_WIDTH - 32f
            val pillW = (totalWidth - gap * (rankedSeats.size - 1)) / rankedSeats.size
            rankedSeats.forEachIndexed { idx, (seat, name) ->
                val score = frame.scoresBySeat[seat] ?: 0
                val left = 16f + idx * (pillW + gap)
                val rect = RectF(left, 44f, left + pillW, 76f)
                val isActor = frame.activeRecord?.seatIndex == seat
                pillBg.color = when {
                    isActor -> 0xFFB45309.toInt()
                    idx == 0 -> 0xFF1F5347.toInt()
                    else -> 0xFF0B1F1B.toInt()
                }
                canvas.drawRoundRect(rect, 8f, 8f, pillBg)
                val maxName = if (rankedSeats.size <= 2) 12 else 6
                val label = "${truncate(name, maxName)}: $score"
                canvas.drawText(label, left + 10f, 65f, pillText)
            }
        }

        // 3. Board container
        val boardTop = 98f
        val boardBox = 448f
        val boardLeft = (GIF_WIDTH - boardBox) / 2f
        val boardFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B1F1B.toInt() }
        canvas.drawRoundRect(
            RectF(boardLeft - 4f, boardTop - 4f, boardLeft + boardBox + 4f, boardTop + boardBox + 4f),
            10f,
            10f,
            boardFramePaint
        )
        drawBoard(
            canvas = canvas,
            board = frame.board,
            highlightedTurn = frame.highlightedTurnNumber,
            left = boardLeft,
            top = boardTop,
            size = boardBox,
            boardTheme = boardTheme,
            tileTheme = tileTheme
        )

        // 4. Footer caption bar
        val footerTop = 554f
        val footerBg = Paint().apply { color = 0xFF0B1F1B.toInt() }
        canvas.drawRect(0f, footerTop, GIF_WIDTH.toFloat(), GIF_HEIGHT.toFloat(), footerBg)

        val caption = buildCaption(entry, frame, isFinalFrame)
        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4D58D.toInt()
            textSize = 15f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(truncate(caption, 46), GIF_WIDTH / 2f, footerTop + 23f, captionPaint)
    }

    private fun buildCaption(
        entry: MatchHistoryEntry,
        frame: MatchReplay.ReplayFrame,
        isFinalFrame: Boolean
    ): String {
        val rec = frame.activeRecord
        if (rec == null) {
            return "${entry.boardSizeLabel} • ${entry.totalTurns} turns"
        }
        val actor = entry.playerNamesBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}"
        val words = rec.formedWords.joinToString(" + ") { it.displayLabel() }.ifBlank { "—" }
        val base = "#${rec.turnNumber} $actor: $words (+${rec.scoreDelta})"
        return if (isFinalFrame && entry.endReason.isNotBlank()) {
            "$base • ${entry.endReason}"
        } else {
            base
        }
    }

    private fun drawBoard(
        canvas: Canvas,
        board: Board,
        highlightedTurn: Int?,
        left: Float,
        top: Float,
        size: Float,
        boardTheme: BoardTheme,
        tileTheme: TileTheme
    ) {
        val cols = board.width.coerceAtLeast(1)
        val rows = board.height.coerceAtLeast(1)
        val cell = minOf(size / cols, size / rows)
        val ox = left + (size - cell * cols) / 2f
        val oy = top + (size - cell * rows) / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = 0x55000000
        }
        val highlightBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (cell * 0.11f).coerceIn(1.5f, 3.5f)
            color = 0xFFF59E0B.toInt()
        }
        val tileFaceColor = BoardPalette.tileFaceColor(tileTheme).toArgb()
        val tileInkColor = (BoardPalette.tileTextHex(tileTheme) or 0xFF000000L).toInt()
        val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tileInkColor
            textAlign = Paint.Align.CENTER
            textSize = (cell * 0.56f).coerceIn(8f, 26f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val ptsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tileInkColor
            textAlign = Paint.Align.RIGHT
            textSize = (cell * 0.24f).coerceIn(6f, 11f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val bonusTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = (cell * 0.32f).coerceIn(6f, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val centerCoord = Coord(cols / 2, rows / 2)

        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val c = Coord(x, y)
                val rx = ox + x * cell
                val ry = oy + y * cell
                val pad = (cell * 0.04f).coerceIn(0.5f, 1.5f)
                val rect = RectF(rx + pad, ry + pad, rx + cell - pad, ry + cell - pad)
                val placed = board.placedTiles[c]
                if (placed != null) {
                    val isNew = highlightedTurn != null && placed.placedOnTurn == highlightedTurn
                    fillPaint.color = if (isNew) 0xFFFFE599.toInt() else tileFaceColor
                    val radius = (cell * 0.14f).coerceIn(1.5f, 5f)
                    canvas.drawRoundRect(rect, radius, radius, fillPaint)
                    canvas.drawRoundRect(rect, radius, radius, if (isNew) highlightBorderPaint else borderPaint)

                    val sym = placed.tile.effectiveSymbol
                    val baseline = ry + cell * 0.5f - (letterPaint.descent() + letterPaint.ascent()) / 2f
                    canvas.drawText(sym, rx + cell * 0.48f, baseline, letterPaint)
                    if (cell >= 20f && !placed.tile.isBlank) {
                        canvas.drawText(
                            placed.tile.points.toString(),
                            rx + cell - pad - 2f,
                            ry + cell - pad - 2f,
                            ptsPaint
                        )
                    }
                } else {
                    val bonus = board.bonusAt(c)
                    fillPaint.color = if (bonus == BonusSquareType.BLOCKED) {
                        0xFF1F2937.toInt()
                    } else {
                        BoardPalette.bonusColor(bonus, dark = true, highContrast = false, boardTheme = boardTheme).toArgb()
                    }
                    canvas.drawRect(rect, fillPaint)
                    canvas.drawRect(rect, borderPaint)

                    if (cell >= 18f) {
                        val bLabel = when {
                            c == centerCoord && bonus != BonusSquareType.BLOCKED -> "★"
                            bonus == BonusSquareType.TRIPLE_WORD -> "TW"
                            bonus == BonusSquareType.DOUBLE_WORD -> "DW"
                            bonus == BonusSquareType.TRIPLE_LETTER -> "TL"
                            bonus == BonusSquareType.DOUBLE_LETTER -> "DL"
                            else -> ""
                        }
                        if (bLabel.isNotEmpty()) {
                            val bBase = ry + cell * 0.5f - (bonusTextPaint.descent() + bonusTextPaint.ascent()) / 2f
                            canvas.drawText(bLabel, rx + cell * 0.5f, bBase, bonusTextPaint)
                        }
                    }
                }
            }
        }
    }

    private fun truncate(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take((maxChars - 1).coerceAtLeast(1)) + "…"
    }
}
