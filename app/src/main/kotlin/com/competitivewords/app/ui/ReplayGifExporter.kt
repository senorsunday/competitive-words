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
 *
 * Each player receives a fixed color across the entire replay:
 * - Scoreboard pills stay in fixed seat order with a color bar matching that player's tiles.
 * - Newly placed tiles are highlighted with the acting player's color fill and bold border.
 * - Previously placed tiles retain a subtle colored bottom bar showing who played them.
 * - A 2-line footer banner clearly displays the acting player badge, turn number, points earned,
 *   and every word formed on that turn.
 */
object ReplayGifExporter {

    private const val GIF_WIDTH = 480
    private const val GIF_HEIGHT = 640
    private const val MAX_FRAMES = 64

    private data class PlayerPalette(
        val accent: Int,
        val tileFill: Int,
        val pillActiveBg: Int,
        val ownerBar: Int
    )

    private val SEAT_PALETTES = listOf(
        // Seat 0: Warm Gold / Amber
        PlayerPalette(
            accent = 0xFFD97706.toInt(),
            tileFill = 0xFFFEF08A.toInt(),
            pillActiveBg = 0xFFB45309.toInt(),
            ownerBar = 0xFFF59E0B.toInt()
        ),
        // Seat 1: Sky Cyan
        PlayerPalette(
            accent = 0xFF0284C7.toInt(),
            tileFill = 0xFFBAE6FD.toInt(),
            pillActiveBg = 0xFF0369A1.toInt(),
            ownerBar = 0xFF38BDF8.toInt()
        ),
        // Seat 2: Coral Rose
        PlayerPalette(
            accent = 0xFFE11D48.toInt(),
            tileFill = 0xFFFECDD3.toInt(),
            pillActiveBg = 0xFFBE123C.toInt(),
            ownerBar = 0xFFFB7185.toInt()
        ),
        // Seat 3: Vivid Violet
        PlayerPalette(
            accent = 0xFF7C3AED.toInt(),
            tileFill = 0xFFDDD6FE.toInt(),
            pillActiveBg = 0xFF6D28D9.toInt(),
            ownerBar = 0xFFA78BFA.toInt()
        )
    )

    private fun paletteForSeat(seatIndex: Int): PlayerPalette {
        val idx = ((seatIndex % SEAT_PALETTES.size) + SEAT_PALETTES.size) % SEAT_PALETTES.size
        return SEAT_PALETTES[idx]
    }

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
            seatIndices = entry.playerNamesBySeat.keys,
            shiftHistory = entry.shiftHistory
        )
        if (allFrames.isEmpty()) return null

        val turnToSeat = entry.playTurnRecords.associate { it.turnNumber to it.seatIndex }
        val sampledFrames = sampleFrames(allFrames, MAX_FRAMES)
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Bitmap.createBitmap(
                GIF_WIDTH,
                GIF_HEIGHT,
                Bitmap.Config.ARGB_8888,
                true,
                ColorSpace.get(ColorSpace.Named.SRGB)
            )
        } else {
            Bitmap.createBitmap(GIF_WIDTH, GIF_HEIGHT, Bitmap.Config.ARGB_8888)
        }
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
                    turnToSeat = turnToSeat,
                    stepIndex = idx,
                    totalSteps = sampledFrames.lastIndex,
                    isFinalFrame = isLast,
                    boardTheme = boardTheme,
                    tileTheme = tileTheme
                )
                val pixels = IntArray(GIF_WIDTH * GIF_HEIGHT)
                bitmap.getPixels(pixels, 0, GIF_WIDTH, 0, 0, GIF_WIDTH, GIF_HEIGHT)
                val delayCs = when {
                    isLast -> 320
                    isFirst -> 100
                    else -> 145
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
        turnToSeat: Map<Int, Int>,
        stepIndex: Int,
        totalSteps: Int,
        isFinalFrame: Boolean,
        boardTheme: BoardTheme,
        tileTheme: TileTheme
    ) {
        // 1. Solid deep emerald background
        canvas.drawColor(0xFF0E2924.toInt())

        // 2. Header bar (92px tall)
        val headerHeight = 92f
        val headerBg = Paint().apply { color = 0xFF143C34.toInt() }
        canvas.drawRect(0f, 0f, GIF_WIDTH.toFloat(), headerHeight, headerBg)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 19f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(truncate(entry.rulesetName, 25), 16f, 28f, titlePaint)

        val turnBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4D58D.toInt()
            textSize = 14f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val turnBadge = if (isFinalFrame) "FINAL" else "MOVE $stepIndex/$totalSteps"
        canvas.drawText(turnBadge, GIF_WIDTH - 16f, 27f, turnBadgePaint)

        // Fixed-order player scoreboard pills (so each player stays in their slot & color)
        val orderedSeats = entry.playerNamesBySeat.entries
            .sortedBy { it.key }
            .take(4)
        val topFinalScore = if (isFinalFrame) {
            orderedSeats.maxOfOrNull { frame.scoresBySeat[it.key] ?: 0 } ?: 0
        } else Int.MIN_VALUE

        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG)
        val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0xFFFFFFFF.toInt()
        }
        val pillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 13.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val pillScorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFDE68A.toInt()
            textSize = 13.5f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        if (orderedSeats.isNotEmpty()) {
            val gap = 8f
            val totalWidth = GIF_WIDTH - 32f
            val pillW = (totalWidth - gap * (orderedSeats.size - 1)) / orderedSeats.size
            orderedSeats.forEachIndexed { idx, (seat, name) ->
                val palette = paletteForSeat(seat)
                val score = frame.scoresBySeat[seat] ?: 0
                val left = 16f + idx * (pillW + gap)
                val rect = RectF(left, 42f, left + pillW, 80f)
                val isActor = frame.activeRecord?.seatIndex == seat
                val isWinner = isFinalFrame && score == topFinalScore

                pillBg.color = if (isActor) palette.pillActiveBg else 0xFF0B1F1B.toInt()
                canvas.drawRoundRect(rect, 8f, 8f, pillBg)

                // Colored left bar linking this player to their tiles on the board
                pillBg.color = palette.accent
                canvas.drawRoundRect(RectF(left, 42f, left + 6f, 80f), 4f, 4f, pillBg)

                if (isActor || isWinner) {
                    pillBorder.color = if (isActor) 0xFFFFFFFF.toInt() else 0xFFFACC15.toInt()
                    canvas.drawRoundRect(rect, 8f, 8f, pillBorder)
                }

                val prefix = when {
                    isWinner -> "★ "
                    isActor -> "▶ "
                    else -> ""
                }
                val maxName = when (orderedSeats.size) {
                    1 -> 20
                    2 -> 12
                    3 -> 7
                    else -> 5
                }
                val nameStr = "$prefix${truncate(name, maxName)}"
                val scoreStr = if (isActor && (frame.activeRecord?.scoreDelta ?: 0) > 0 && orderedSeats.size <= 2) {
                    "$score (+${frame.activeRecord!!.scoreDelta})"
                } else {
                    "$score"
                }
                canvas.drawText(nameStr, left + 12f, 66f, pillText)
                pillScorePaint.color = if (isActor) 0xFFFFFFFF.toInt() else 0xFFF4D58D.toInt()
                canvas.drawText(scoreStr, left + pillW - 8f, 66f, pillScorePaint)
            }
        }

        // 3. Board container (444px square centered between header and footer)
        val boardTop = 100f
        val boardBox = 444f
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
            activeSeatIndex = frame.activeRecord?.seatIndex,
            turnToSeat = turnToSeat,
            left = boardLeft,
            top = boardTop,
            size = boardBox,
            boardTheme = boardTheme,
            tileTheme = tileTheme
        )

        // 4. Rich 2-line Move Banner footer (88px tall: y = 552..640)
        val footerTop = 552f
        drawFooterBanner(
            canvas = canvas,
            entry = entry,
            frame = frame,
            isFinalFrame = isFinalFrame,
            footerTop = footerTop
        )
    }

    private fun drawFooterBanner(
        canvas: Canvas,
        entry: MatchHistoryEntry,
        frame: MatchReplay.ReplayFrame,
        isFinalFrame: Boolean,
        footerTop: Float
    ) {
        val footerBg = Paint().apply { color = 0xFF091B17.toInt() }
        canvas.drawRect(0f, footerTop, GIF_WIDTH.toFloat(), GIF_HEIGHT.toFloat(), footerBg)

        val dividerPaint = Paint().apply { color = 0xFF1F4D42.toInt() }
        canvas.drawRect(0f, footerTop, GIF_WIDTH.toFloat(), footerTop + 2f, dividerPaint)

        val rec = frame.activeRecord
        if (rec == null) {
            val startTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFF4D58D.toInt()
                textSize = 16f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val startSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFD1FAE5.toInt()
                textSize = 13.5f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            canvas.drawText(
                "MATCH START • ${entry.boardSizeLabel} • ${entry.totalTurns} turns",
                GIF_WIDTH / 2f,
                footerTop + 34f,
                startTitle
            )
            val playersLine = entry.playerNamesBySeat.entries
                .sortedBy { it.key }
                .joinToString(" vs ") { truncate(it.value, 14) }
            canvas.drawText(
                truncate(playersLine, 48),
                GIF_WIDTH / 2f,
                footerTop + 62f,
                startSub
            )
            return
        }

        val actorPalette = paletteForSeat(rec.seatIndex)
        val actorName = entry.playerNamesBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}"

        // Left colored accent bar matching the active player's tiles
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = actorPalette.accent }
        canvas.drawRect(0f, footerTop + 2f, 7f, GIF_HEIGHT.toFloat(), accentPaint)

        // Line 1: [ Player Badge ]  Turn #N           [ +XX pts ]
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val actorLabel = truncate(actorName, 18)
        val badgeW = (badgeTextPaint.measureText(actorLabel) + 20f).coerceAtMost(210f)
        val badgeRect = RectF(16f, footerTop + 12f, 16f + badgeW, footerTop + 38f)
        canvas.drawRoundRect(badgeRect, 7f, 7f, accentPaint)
        canvas.drawText(actorLabel, 26f, footerTop + 30f, badgeTextPaint)

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFA7F3D0.toInt()
            textSize = 13.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("Turn #${rec.turnNumber}", badgeRect.right + 10f, footerTop + 30f, metaPaint)

        // Right-aligned score delta pill
        val deltaText = "+${rec.scoreDelta} pts"
        val deltaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1C1917.toInt()
            textSize = 14f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val deltaW = deltaPaint.measureText(deltaText) + 18f
        val deltaRect = RectF(GIF_WIDTH - 14f - deltaW, footerTop + 12f, GIF_WIDTH - 14f, footerTop + 38f)
        val deltaBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFDE68A.toInt() }
        canvas.drawRoundRect(deltaRect, 7f, 7f, deltaBg)
        canvas.drawText(deltaText, deltaRect.centerX(), footerTop + 30f, deltaPaint)

        // Line 2: Clear word(s) played (plus winner callout on final frame)
        val wordsLine = if (rec.formedWords.isNotEmpty()) {
            rec.formedWords.joinToString("  +  ") { fw ->
                "${fw.displayLabel()} (${fw.score})"
            }
        } else {
            "—"
        }
        val finalText = if (isFinalFrame) {
            val ranked = entry.playerNamesBySeat.entries.sortedByDescending { frame.scoresBySeat[it.key] ?: 0 }
            val topScore = ranked.firstOrNull()?.let { frame.scoresBySeat[it.key] ?: 0 } ?: 0
            val winners = ranked.filter { (frame.scoresBySeat[it.key] ?: 0) == topScore }
            val winnerTag = if (winners.size > 1) {
                "TIE (${topScore})"
            } else {
                "★ ${truncate(winners.firstOrNull()?.value ?: "", 12)} WINS ($topScore)"
            }
            "Played: $wordsLine  •  $winnerTag"
        } else {
            "Played: $wordsLine"
        }
        val wordsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 16f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(truncate(finalText, 46), 16f, footerTop + 67f, wordsPaint)
    }

    private fun drawBoard(
        canvas: Canvas,
        board: Board,
        highlightedTurn: Int?,
        activeSeatIndex: Int?,
        turnToSeat: Map<Int, Int>,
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
        val activePalette = activeSeatIndex?.let { paletteForSeat(it) }
        val highlightBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (cell * 0.12f).coerceIn(1.8f, 3.6f)
            color = activePalette?.accent ?: 0xFFF59E0B.toInt()
        }
        val ownerBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val tileFaceColor = BoardPalette.tileFaceColor(tileTheme).toArgb()
        val tileInkColor = (BoardPalette.tileTextHex(tileTheme) or 0xFF000000L).toInt()
        val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tileInkColor
            textAlign = Paint.Align.CENTER
            textSize = (cell * 0.54f).coerceIn(8f, 25f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val ptsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tileInkColor
            textAlign = Paint.Align.RIGHT
            textSize = (cell * 0.23f).coerceIn(6f, 10.5f)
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
                    val tileSeat = turnToSeat[placed.placedOnTurn]
                    val tileOwnerPalette = tileSeat?.let { paletteForSeat(it) }

                    fillPaint.color = if (isNew && activePalette != null) {
                        activePalette.tileFill
                    } else if (isNew) {
                        0xFFFFE599.toInt()
                    } else {
                        tileFaceColor
                    }
                    val radius = (cell * 0.14f).coerceIn(1.5f, 5f)
                    canvas.drawRoundRect(rect, radius, radius, fillPaint)

                    // Subtle colored bottom strip showing who placed every tile on the board
                    if (tileOwnerPalette != null) {
                        val barH = (cell * 0.13f).coerceIn(2f, 4f)
                        ownerBarPaint.color = if (isNew) tileOwnerPalette.accent else tileOwnerPalette.ownerBar
                        canvas.drawRect(
                            rect.left + 1f,
                            rect.bottom - barH,
                            rect.right - 1f,
                            rect.bottom,
                            ownerBarPaint
                        )
                    }

                    canvas.drawRoundRect(rect, radius, radius, if (isNew) highlightBorderPaint else borderPaint)

                    val sym = placed.tile.effectiveSymbol
                    val baseline = ry + cell * 0.48f - (letterPaint.descent() + letterPaint.ascent()) / 2f
                    canvas.drawText(sym, rx + cell * 0.47f, baseline, letterPaint)
                    if (cell >= 20f && !placed.tile.isBlank) {
                        canvas.drawText(
                            placed.tile.points.toString(),
                            rx + cell - pad - 2f,
                            ry + cell - pad - 4f,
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
                            c == centerCoord && bonus != BonusSquareType.BLOCKED -> "✦"
                            bonus == BonusSquareType.TRIPLE_WORD -> "3W"
                            bonus == BonusSquareType.DOUBLE_WORD -> "2W"
                            bonus == BonusSquareType.QUADRUPLE_LETTER -> "4L"
                            bonus == BonusSquareType.TRIPLE_LETTER -> "3L"
                            bonus == BonusSquareType.DOUBLE_LETTER -> "2L"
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
