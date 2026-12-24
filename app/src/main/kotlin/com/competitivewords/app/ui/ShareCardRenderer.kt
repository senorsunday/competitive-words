package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.engine.DailyPuzzleEngine
import com.competitivewords.core.engine.MatchStandings
import com.competitivewords.core.model.Board
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.MatchState
import java.io.File
import java.io.FileOutputStream

/**
 * Renders crisp 1080x1350 visual PNG summary cards onto an offscreen Android Canvas
 * and shares them via FileProvider (`image/png`).
 */
object ShareCardRenderer {

    private const val CARD_WIDTH = 1080
    private const val CARD_HEIGHT = 1350

    fun renderMatchHistoryBitmap(
        context: Context,
        entry: MatchHistoryEntry,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ): Bitmap {
        val rankedSeats = MatchStandings.rankedSeats(entry.playerNamesBySeat.keys, entry.finalScores, entry.resignedSeats)
        val ranked = rankedSeats
            .map { seat -> entry.playerNamesBySeat.getValue(seat) to (entry.finalScores[seat] ?: 0) }

        val subtitle = "${entry.boardSizeLabel} • ${entry.topologyLabel} • ${entry.totalTurns} turns"
        val highlight = if (entry.highestWord.isNotBlank() && entry.highestWordScore > 0) {
            "Best Word: ${entry.highestWord} (+${entry.highestWordScore} pts)"
        } else {
            entry.endReason
        }
        return renderCardBitmap(
            appTitle = context.getString(R.string.app_name),
            headerTitle = entry.rulesetName,
            headerSubtitle = subtitle,
            board = entry.finalBoard,
            rows = ranked,
            ranks = MatchStandings.ranks(rankedSeats, entry.finalScores, entry.resignedSeats),
            highlightLine = highlight,
            footerNote = entry.endReason,
            boardTheme = boardTheme,
            tileTheme = tileTheme
        )
    }

    fun shareMatchHistoryCard(
        context: Context,
        entry: MatchHistoryEntry,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ): Boolean {
        val bitmap = runCatching { renderMatchHistoryBitmap(context, entry, boardTheme, tileTheme) }.getOrNull() ?: return false
        return shareBitmap(context, bitmap, "match_card_${entry.matchId.take(12)}.png", entry.rulesetName)
    }

    fun saveMatchHistoryCardToPhone(
        context: Context,
        entry: MatchHistoryEntry,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ): DeviceSaveHelper.SaveResult {
        val bitmap = renderMatchHistoryBitmap(context, entry, boardTheme, tileTheme)
        return try {
            val safeId = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(24).ifEmpty { "match" }
            DeviceSaveHelper.savePngToGallery(context, bitmap, "match_card_$safeId.png")
        } finally {
            bitmap.recycle()
        }
    }

    fun shareMatchStateCard(
        context: Context,
        match: MatchState,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ) {
        val rankedSeats = MatchStandings.rankedSeats(match.seats.map { it.seatIndex }, match.scores, match.resignedSeats)
        val ranked = rankedSeats
            .map { seat -> match.seats.first { it.seatIndex == seat }.displayName to (match.scores[seat] ?: 0) }
        val bestWord = match.turnHistory
            .flatMap { it.formedWords }
            .maxByOrNull { it.score }
        val highlight = if (bestWord != null) {
            "Best Word: ${bestWord.displayLabel()} (+${bestWord.score} pts)"
        } else {
            "${match.turnHistory.size} turns"
        }
        val topoLabel = match.ruleset.topology::class.simpleName ?: "Flat"
        val subtitle = "${match.board.width}×${match.board.height} • $topoLabel"
        val bitmap = renderCardBitmap(
            appTitle = context.getString(R.string.app_name),
            headerTitle = match.ruleset.name,
            headerSubtitle = subtitle,
            board = match.board,
            rows = ranked,
            ranks = MatchStandings.ranks(rankedSeats, match.scores, match.resignedSeats),
            highlightLine = highlight,
            footerNote = "${match.turnHistory.size} turns",
            boardTheme = boardTheme,
            tileTheme = tileTheme
        )
        shareBitmap(context, bitmap, "match_summary_${match.matchId.take(12)}.png", match.ruleset.name)
    }

    fun shareDailyPuzzleCard(
        context: Context,
        spec: DailyPuzzleEngine.DailyPuzzleSpec,
        attempt: DailyPuzzleEngine.AttemptResult,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY
    ) {
        val stars = "★".repeat(attempt.starsEarned.coerceIn(0, 3)) +
            "☆".repeat((3 - attempt.starsEarned).coerceIn(0, 3))
        val rows = listOf(
            "Your Score ($stars)" to attempt.score,
            "Optimal Score (${attempt.percentOfOptimal}%)" to spec.optimalScore
        )
        val highlight = "Played: ${attempt.displayWords.joinToString(", ")}"
        val footer = "Optimal: ${spec.optimalDisplayWords.joinToString(", ")} (${spec.optimalScore} pts)"
        val bitmap = renderCardBitmap(
            appTitle = context.getString(R.string.app_name),
            headerTitle = "Daily Puzzle • ${spec.isoDate}",
            headerSubtitle = "${spec.board.width}×${spec.board.height} • $stars • ${attempt.percentOfOptimal}%",
            board = spec.board,
            rows = rows,
            highlightLine = highlight,
            footerNote = footer,
            boardTheme = boardTheme,
            tileTheme = tileTheme
        )
        shareBitmap(context, bitmap, "daily_puzzle_${spec.isoDate}.png", "Daily Puzzle ${spec.isoDate}")
    }

    private fun renderCardBitmap(
        appTitle: String,
        headerTitle: String,
        headerSubtitle: String,
        board: Board?,
        rows: List<Pair<String, Int>>,
        highlightLine: String,
        footerNote: String,
        boardTheme: BoardTheme,
        tileTheme: TileTheme,
        ranks: List<Int>? = null
    ): Bitmap {
        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Bitmap.createBitmap(
                CARD_WIDTH,
                CARD_HEIGHT,
                Bitmap.Config.ARGB_8888,
                true,
                ColorSpace.get(ColorSpace.Named.SRGB)
            )
        } else {
            Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(bmp)

        // Background gradient
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, CARD_HEIGHT.toFloat(),
                intArrayOf(0xFF0E2924.toInt(), 0xFF143C34.toInt(), 0xFF0B1F1B.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(), bgPaint)

        // Subtle decorative gold border frame
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = 0x55E2B766
        }
        canvas.drawRoundRect(RectF(28f, 28f, CARD_WIDTH - 28f, CARD_HEIGHT - 28f), 36f, 36f, framePaint)

        // Header brand
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2B766.toInt()
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        canvas.drawText(appTitle.uppercase(), 64f, 96f, brandPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(truncateText(headerTitle, 28), 64f, 162f, titlePaint)

        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFCDE6DE.toInt()
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText(truncateText(headerSubtitle, 48), 64f, 206f, subtitlePaint)

        // Mini-board container
        val boardTop = 238f
        val boardBoxSize = 640f
        val boardLeft = (CARD_WIDTH - boardBoxSize) / 2f
        val cardSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0A1D19.toInt()
        }
        canvas.drawRoundRect(
            RectF(boardLeft - 16f, boardTop - 16f, boardLeft + boardBoxSize + 16f, boardTop + boardBoxSize + 16f),
            24f,
            24f,
            cardSurfacePaint
        )
        if (board != null) {
            drawMiniBoard(
                canvas = canvas,
                board = board,
                left = boardLeft,
                top = boardTop,
                size = boardBoxSize,
                boardTheme = boardTheme,
                tileTheme = tileTheme
            )
        }

        // Standings section
        var y = boardTop + boardBoxSize + 64f
        val rowBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2B766.toInt()
            textSize = 38f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val maxRows = rows.take(4)
        maxRows.forEachIndexed { idx, (label, pts) ->
            // Match standings share a rank on equal scores (1, 1, 3); other cards keep their row order.
            val rank = ranks?.getOrNull(idx) ?: (idx + 1)
            rowBgPaint.color = if (rank == 1) 0xFF1F5347.toInt() else 0xFF13332C.toInt()
            val rowRect = RectF(64f, y, CARD_WIDTH - 64f, y + 68f)
            canvas.drawRoundRect(rowRect, 16f, 16f, rowBgPaint)
            val prefix = if (rank == 1) "★ " else "#$rank "
            canvas.drawText(truncateText("$prefix$label", 26), 90f, y + 46f, namePaint)
            canvas.drawText("$pts pts", CARD_WIDTH - 90f, y + 47f, scorePaint)
            y += 80f
        }

        // Highlight & Footer
        if (highlightLine.isNotBlank()) {
            val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFF4D58D.toInt()
                textSize = 30f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            canvas.drawText(truncateText(highlightLine, 44), 64f, (y + 34f).coerceAtMost(CARD_HEIGHT - 96f), hiPaint)
        }
        if (footerNote.isNotBlank()) {
            val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFA5C4BC.toInt()
                textSize = 24f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            canvas.drawText(truncateText(footerNote, 56), 64f, CARD_HEIGHT - 54f, footPaint)
        }

        return bmp
    }

    private fun drawMiniBoard(
        canvas: Canvas,
        board: Board,
        left: Float,
        top: Float,
        size: Float,
        boardTheme: BoardTheme,
        tileTheme: TileTheme
    ) {
        val cols = board.width.coerceAtLeast(1)
        val rows = board.height.coerceAtLeast(1)
        val cell = minOf(size / cols, size / rows)
        val actualW = cell * cols
        val actualH = cell * rows
        val ox = left + (size - actualW) / 2f
        val oy = top + (size - actualH) / 2f

        val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (cell * 0.04f).coerceAtLeast(1f)
            color = 0x44000000
        }
        val tileFaceColor = BoardPalette.tileFaceColor(tileTheme).toArgb()
        val tileInkColor = (BoardPalette.tileTextHex(tileTheme) or 0xFF000000L).toInt()
        val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tileInkColor
            textAlign = Paint.Align.CENTER
            textSize = (cell * 0.56f).coerceIn(8f, 34f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        for (y in 0 until rows) {
            for (x in 0 until cols) {
                val c = Coord(x, y)
                val rx = ox + x * cell
                val ry = oy + y * cell
                val rect = RectF(rx + 1f, ry + 1f, rx + cell - 1f, ry + cell - 1f)
                val placed = board.placedTiles[c]
                if (placed != null) {
                    cellPaint.color = tileFaceColor
                    canvas.drawRoundRect(rect, cell * 0.14f, cell * 0.14f, cellPaint)
                    canvas.drawRoundRect(rect, cell * 0.14f, cell * 0.14f, borderPaint)
                    val sym = placed.tile.effectiveSymbol
                    val baseline = ry + cell * 0.5f - (letterPaint.descent() + letterPaint.ascent()) / 2f
                    canvas.drawText(sym, rx + cell * 0.5f, baseline, letterPaint)
                } else {
                    val bonus = board.bonusAt(c)
                    cellPaint.color = if (bonus == BonusSquareType.BLOCKED) {
                        0xFF222831.toInt()
                    } else {
                        BoardPalette.bonusColor(bonus, dark = true, highContrast = false, boardTheme = boardTheme).toArgb()
                    }
                    canvas.drawRect(rect, cellPaint)
                    canvas.drawRect(rect, borderPaint)
                }
            }
        }
    }

    internal fun safeShareCardFile(cacheDir: File, rawFileName: String): File {
        val dir = File(cacheDir, "share_cards").apply { mkdirs() }
        val sanitized = rawFileName
            .replace("..", "_")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.')
            .take(80)
            .ifBlank { "share_card.png" }
        val stem = if (sanitized.endsWith(".png", ignoreCase = true)) sanitized.dropLast(4) else sanitized
        // Each share gets its own file, so an earlier recipient never reads a later card.
        ShareCacheFiles.pruneStale(dir)
        val outFile = File(dir, "${stem}_${ShareCacheFiles.uniqueToken()}.png")
        require(outFile.canonicalFile.parentFile == dir.canonicalFile) { "Invalid share card filename" }
        return outFile
    }

    /** Returns true when the share sheet was opened. */
    private fun shareBitmap(context: Context, bitmap: Bitmap, fileName: String, subject: String): Boolean {
        return try {
            val outFile = safeShareCardFile(context.cacheDir, fileName)
            val encoded = FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            if (!encoded) {
                // A partial PNG must not be shared.
                outFile.delete()
                return false
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, null))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun truncateText(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take((maxChars - 1).coerceAtLeast(1)) + "…"
    }
}
