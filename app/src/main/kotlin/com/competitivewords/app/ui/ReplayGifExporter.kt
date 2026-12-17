package com.competitivewords.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
import kotlin.math.roundToInt

/**
 * Renders a customizable turn-by-turn animated GIF (`.gif`) of any finished match replay.
 *
 * Supports:
 * - Output resolution presets (Compact 360px, Standard 480px, HD 640px)
 * - Per-play duration, final-frame hold, and loop toggle
 * - Start & End play range clipping (e.g., full match, endgame, or best-play highlight clip)
 * - Progressive board heatmaps (Cumulative Scoring Heat or Activity Recency Wave)
 * - Player play highlighting (All Players color-coded, Active Turn only, Focus Single Player, or Clean Classic)
 * - Optional scoreboard, tile owner bars, and word/play footer banner
 */
object ReplayGifExporter {

    private const val BASE_WIDTH = 480f
    private const val MAX_FRAMES = 72

    enum class GifSizePreset(val width: Int, val fullHeight: Int) {
        COMPACT(360, 480),
        STANDARD(480, 640),
        HD(640, 854)
    }

    enum class GifHeatmapMode {
        OFF,
        SCORING_HEAT,
        ACTIVITY_RECENCY
    }

    enum class GifHighlightMode {
        ALL_PLAYERS,
        ACTIVE_TURN_ONLY,
        FOCUS_PLAYER,
        CLEAN_CLASSIC
    }

    data class GifExportOptions(
        val sizePreset: GifSizePreset = GifSizePreset.STANDARD,
        val frameDelayMs: Int = 1400,
        val endHoldMs: Int = 3200,
        val startPlayIndex: Int = 0,
        val endPlayIndex: Int? = null,
        val heatmapMode: GifHeatmapMode = GifHeatmapMode.OFF,
        val highlightMode: GifHighlightMode = GifHighlightMode.ALL_PLAYERS,
        val focusSeatIndex: Int? = null,
        val showOwnerBars: Boolean = true,
        val showScoreboard: Boolean = true,
        val showWordBanner: Boolean = true,
        val loopForever: Boolean = true
    )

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

    /**
     * Estimates output frame count and total animation duration in seconds for UI preview.
     */
    fun estimateExportStats(totalMoves: Int, options: GifExportOptions): Pair<Int, Int> {
        val maxIdx = totalMoves.coerceAtLeast(0)
        val start = options.startPlayIndex.coerceIn(0, maxIdx)
        val end = (options.endPlayIndex ?: maxIdx).coerceIn(start, maxIdx)
        val rawCount = (end - start + 1).coerceAtLeast(1)
        val frameCount = rawCount.coerceAtMost(MAX_FRAMES)
        val stepMs = options.frameDelayMs.coerceIn(300, 5000)
        val holdMs = options.endHoldMs.coerceIn(800, 8000)
        val totalMs = if (frameCount <= 1) holdMs else (frameCount - 1) * stepMs + holdMs
        return frameCount to ((totalMs + 500) / 1000).coerceAtLeast(1)
    }

    fun generateReplayGifFile(
        context: Context,
        entry: MatchHistoryEntry,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        tileTheme: TileTheme = TileTheme.CLASSIC_IVORY,
        options: GifExportOptions = GifExportOptions()
    ): File? {
        val finalBoard = entry.finalBoard ?: return null
        val allFrames = MatchReplay.buildFrames(
            finalBoard = finalBoard,
            playRecords = entry.playTurnRecords,
            seatIndices = entry.playerNamesBySeat.keys,

            shiftHistory = entry.shiftHistory,

            scoreAdjustments = entry.scoreAdjustments,
            removedTiles = entry.removedTiles,
            nonPlayRecords = entry.nonPlayTurnRecords.orEmpty()
        )
        if (allFrames.isEmpty()) return null

        val maxIdx = allFrames.lastIndex
        val startIdx = options.startPlayIndex.coerceIn(0, maxIdx)
        val endIdx = (options.endPlayIndex ?: maxIdx).coerceIn(startIdx, maxIdx)
        val clippedWithOrigIdx = (startIdx..endIdx).map { it to allFrames[it] }
        val sampledPairs = sampleIndexedFrames(clippedWithOrigIdx, MAX_FRAMES)

        // Precompute progressive scoring heat maps up to every original frame index
        val progressiveHeatByFrame: List<Map<Coord, Float>> = if (options.heatmapMode != GifHeatmapMode.OFF) {
            buildProgressiveHeatmaps(allFrames, options.heatmapMode)
        } else {
            emptyList()
        }

        val scale = options.sizePreset.width / BASE_WIDTH
        val headerLogical = if (options.showScoreboard) 92f else 36f
        val footerLogical = if (options.showWordBanner) 88f else 12f
        val boardLogical = 444f
        val logicalHeight = headerLogical + 8f + boardLogical + 8f + footerLogical
        val gifWidth = options.sizePreset.width
        val gifHeight = (logicalHeight * scale).roundToInt().coerceAtLeast(240)

        val turnToSeat = entry.playTurnRecords.associate { it.turnNumber to it.seatIndex }
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Bitmap.createBitmap(
                gifWidth,
                gifHeight,
                Bitmap.Config.ARGB_8888,
                true,
                ColorSpace.get(ColorSpace.Named.SRGB)
            )
        } else {
            Bitmap.createBitmap(gifWidth, gifHeight, Bitmap.Config.ARGB_8888)
        }
        val canvas = Canvas(bitmap)

        val normalDelayCs = (options.frameDelayMs.coerceIn(300, 5000) / 10).coerceAtLeast(30)
        val firstDelayCs = ((normalDelayCs * 75) / 100).coerceIn(minOf(40, normalDelayCs), normalDelayCs)
        val endDelayCs = (options.endHoldMs.coerceIn(800, 8000) / 10).coerceAtLeast(80)

        val dir = File(context.cacheDir, "replays").apply { mkdirs() }
        val safeName = entry.matchId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32).ifEmpty { "match" }
        val heatTag = when (options.heatmapMode) {
            GifHeatmapMode.OFF -> ""
            GifHeatmapMode.SCORING_HEAT -> "_heat"
            GifHeatmapMode.ACTIVITY_RECENCY -> "_wave"
        }
        ShareCacheFiles.pruneStale(dir)
        val outFile = File(dir, "replay_${safeName}_${ShareCacheFiles.uniqueToken()}${heatTag}.gif")

        // Each frame is encoded into the file as soon as it is rendered, and one pixel buffer is
        // reused, so an HD export holds a single frame in memory instead of all of them.
        val pixels = IntArray(gifWidth * gifHeight)
        var completed = false
        try {
            java.io.BufferedOutputStream(java.io.FileOutputStream(outFile), 64 * 1024).use { fileOut ->
                val gif = AnimatedGifEncoder.StreamWriter(
                    out = fileOut,
                    width = gifWidth,
                    height = gifHeight,
                    loopCount = if (options.loopForever) 0 else -1,
                    animated = sampledPairs.size > 1
                )
                sampledPairs.forEachIndexed { listPos, (origIdx, frame) ->
                    val isFirst = listPos == 0
                    val isLast = listPos == sampledPairs.lastIndex
                    val isMatchFinalFrame = origIdx == allFrames.lastIndex
                    val heatMap = progressiveHeatByFrame.getOrNull(origIdx) ?: emptyMap()

                    canvas.save()
                    canvas.scale(scale, scale)
                    renderFrame(
                        canvas = canvas,
                        logicalHeight = logicalHeight,
                        headerHeight = headerLogical,
                        entry = entry,
                        frame = frame,
                        turnToSeat = turnToSeat,
                        stepIndex = origIdx,
                        totalSteps = allFrames.lastIndex,
                        isMatchFinalFrame = isMatchFinalFrame,
                        heatMap = heatMap,
                        options = options,
                        boardTheme = boardTheme,
                        tileTheme = tileTheme
                    )
                    canvas.restore()

                    bitmap.getPixels(pixels, 0, gifWidth, 0, 0, gifWidth, gifHeight)
                    val delayCs = when {
                        isLast -> endDelayCs
                        isFirst -> firstDelayCs
                        else -> normalDelayCs
                    }
                    gif.addFrame(pixels, delayCs)
                }
                gif.finish()
            }
            completed = true
        } finally {
            bitmap.recycle()
            if (!completed) outFile.delete()
        }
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

    /**
     * Computes normalized `[0f..1f]` heat intensity per board coordinate at each replay step.
     */
    internal fun buildProgressiveHeatmaps(
        frames: List<MatchReplay.ReplayFrame>,
        mode: GifHeatmapMode
    ): List<Map<Coord, Float>> {
        if (mode == GifHeatmapMode.OFF) return List(frames.size) { emptyMap() }

        val cumulativePoints = HashMap<Coord, Float>()
        val result = ArrayList<Map<Coord, Float>>(frames.size)

        if (mode == GifHeatmapMode.SCORING_HEAT) {
            // Compute raw cumulative score maps per frame, then normalize against running peak
            val rawMaps = ArrayList<Map<Coord, Float>>(frames.size)
            var globalMax = 1f
            for (frame in frames) {
                val rec = frame.activeRecord
                val turnNum = frame.highlightedTurnNumber
                if (rec != null && turnNum != null) {
                    val newCoords = frame.board.placedTiles.entries
                        .filter { it.value.placedOnTurn == turnNum }
                        .map { it.key }
                    val scoreGain = rec.scoreDelta.coerceAtLeast(1).toFloat()
                    if (newCoords.isNotEmpty()) {
                        // Distribute turn's score heat across placed tiles + immediate cross-word neighbors
                        val primaryHeat = scoreGain / newCoords.size.coerceAtLeast(1)
                        val primarySet = newCoords.toHashSet()
                        for (c in newCoords) {
                            val updated = (cumulativePoints[c] ?: 0f) + primaryHeat
                            cumulativePoints[c] = updated
                            if (updated > globalMax) globalMax = updated
                        }
                        // Also add secondary heat to existing adjacent tiles that anchored this scoring play
                        val dirs = arrayOf(Coord(1, 0), Coord(-1, 0), Coord(0, 1), Coord(0, -1))
                        val anchors = HashSet<Coord>()
                        for (c in newCoords) {
                            for (d in dirs) {
                                val nb = Coord(c.x + d.x, c.y + d.y)
                                if (nb !in primarySet && nb in frame.board.placedTiles) {
                                    anchors.add(nb)
                                }
                            }
                        }
                        for (a in anchors) {
                            val updated = (cumulativePoints[a] ?: 0f) + primaryHeat * 0.45f
                            cumulativePoints[a] = updated
                            if (updated > globalMax) globalMax = updated
                        }
                    }
                }
                rawMaps.add(HashMap(cumulativePoints))
            }
            val denom = globalMax.coerceAtLeast(1f)
            for (m in rawMaps) {
                result.add(m.mapValues { (_, v) -> (v / denom).coerceIn(0.08f, 1f) })
            }
        } else {
            // ACTIVITY_RECENCY: newer placements burn hottest (1.0), cooling gracefully over subsequent turns
            for (frame in frames) {
                val curTurn = frame.highlightedTurnNumber ?: 0
                val map = HashMap<Coord, Float>(frame.board.placedTiles.size)
                for ((coord, placed) in frame.board.placedTiles) {
                    val age = (curTurn - placed.placedOnTurn).coerceAtLeast(0)
                    val intensity = when {
                        age == 0 -> 1.0f
                        age == 1 -> 0.80f
                        age == 2 -> 0.64f
                        age <= 4 -> 0.46f
                        age <= 7 -> 0.30f
                        else -> 0.16f
                    }
                    map[coord] = intensity
                }
                result.add(map)
            }
        }
        return result
    }

    private fun heatColorForIntensity(intensity: Float, mode: GifHeatmapMode): Int {
        val t = intensity.coerceIn(0f, 1f)
        return if (mode == GifHeatmapMode.SCORING_HEAT) {
            // Cool Teal -> Warm Gold -> Fiery Orange -> Hot Crimson
            when {
                t < 0.33f -> lerpColor(0xFF0D9488.toInt(), 0xFFFACC15.toInt(), t / 0.33f)
                t < 0.66f -> lerpColor(0xFFFACC15.toInt(), 0xFFF97316.toInt(), (t - 0.33f) / 0.33f)
                else -> lerpColor(0xFFF97316.toInt(), 0xFFDC2626.toInt(), (t - 0.66f) / 0.34f)
            }
        } else {
            // Cool Deep Indigo -> Violet -> Coral -> Bright Gold
            when {
                t < 0.40f -> lerpColor(0xFF312E81.toInt(), 0xFF7C3AED.toInt(), t / 0.40f)
                t < 0.75f -> lerpColor(0xFF7C3AED.toInt(), 0xFFF97316.toInt(), (t - 0.40f) / 0.35f)
                else -> lerpColor(0xFFF97316.toInt(), 0xFFFDE047.toInt(), (t - 0.75f) / 0.25f)
            }
        }
    }

    private fun lerpColor(start: Int, end: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val r = (Color.red(start) + (Color.red(end) - Color.red(start)) * f).roundToInt()
        val g = (Color.green(start) + (Color.green(end) - Color.green(start)) * f).roundToInt()
        val b = (Color.blue(start) + (Color.blue(end) - Color.blue(start)) * f).roundToInt()
        return Color.rgb(r, g, b)
    }

    private fun blendColors(base: Int, overlay: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        val r = (Color.red(base) * inv + Color.red(overlay) * a).roundToInt()
        val g = (Color.green(base) * inv + Color.green(overlay) * a).roundToInt()
        val b = (Color.blue(base) * inv + Color.blue(overlay) * a).roundToInt()
        return Color.rgb(r, g, b)
    }

    private fun sampleIndexedFrames(
        frames: List<Pair<Int, MatchReplay.ReplayFrame>>,
        maxFrames: Int
    ): List<Pair<Int, MatchReplay.ReplayFrame>> {
        if (frames.size <= maxFrames) return frames
        val result = ArrayList<Pair<Int, MatchReplay.ReplayFrame>>(maxFrames)
        val last = frames.lastIndex
        for (i in 0 until maxFrames) {
            val mapped = ((i.toLong() * last) / (maxFrames - 1)).toInt().coerceIn(0, last)
            result += frames[mapped]
        }
        return result
    }

    private fun renderFrame(
        canvas: Canvas,
        logicalHeight: Float,
        headerHeight: Float,
        entry: MatchHistoryEntry,
        frame: MatchReplay.ReplayFrame,
        turnToSeat: Map<Int, Int>,
        stepIndex: Int,
        totalSteps: Int,
        isMatchFinalFrame: Boolean,
        heatMap: Map<Coord, Float>,
        options: GifExportOptions,
        boardTheme: BoardTheme,
        tileTheme: TileTheme
    ) {
        val width = BASE_WIDTH

        // 1. Solid deep emerald background
        canvas.drawColor(0xFF0E2924.toInt())

        // 2. Header bar
        val headerBg = Paint().apply { color = 0xFF143C34.toInt() }
        canvas.drawRect(0f, 0f, width, headerHeight, headerBg)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 18.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(truncate(entry.rulesetName, 21), 16f, 26f, titlePaint)

        // Optional heatmap mini legend pill in header
        if (options.heatmapMode != GifHeatmapMode.OFF) {
            val legendLabel = if (options.heatmapMode == GifHeatmapMode.SCORING_HEAT) "HEAT" else "WAVE"
            val legendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFCBD5E1.toInt()
                textSize = 10f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val barLeft = 262f
            val barTop = 14f
            val barW = 72f
            val barH = 11f
            canvas.drawText(legendLabel, barLeft - 36f, 23f, legendPaint)
            val segs = 12
            val segW = barW / segs
            val segPaint = Paint()
            for (s in 0 until segs) {
                segPaint.color = heatColorForIntensity((s + 0.5f) / segs, options.heatmapMode)
                canvas.drawRect(barLeft + s * segW, barTop, barLeft + (s + 1) * segW + 0.5f, barTop + barH, segPaint)
            }
        }

        val turnBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF4D58D.toInt()
            textSize = 13.5f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val turnBadge = if (isMatchFinalFrame) "FINAL" else "MOVE $stepIndex/$totalSteps"
        canvas.drawText(turnBadge, width - 16f, 25f, turnBadgePaint)

        // Fixed-order player scoreboard pills
        if (options.showScoreboard) {
            val orderedSeats = entry.playerNamesBySeat.entries
                .sortedBy { it.key }
                .take(4)
            // The final frame shows settled scores (after end-of-game rack adjustments), which can
            // change the winner relative to the running play scores.
            val displayScores: Map<Int, Int> = if (isMatchFinalFrame && entry.finalScores.isNotEmpty()) {
                entry.finalScores
            } else {
                frame.scoresBySeat
            }
            val topFinalScore = if (isMatchFinalFrame) {
                orderedSeats.maxOfOrNull { displayScores[it.key] ?: 0 } ?: 0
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
                val totalWidth = width - 32f
                val pillW = (totalWidth - gap * (orderedSeats.size - 1)) / orderedSeats.size
                orderedSeats.forEachIndexed { idx, (seat, name) ->
                    val palette = paletteForSeat(seat)
                    val score = displayScores[seat] ?: 0
                    val left = 16f + idx * (pillW + gap)
                    val rect = RectF(left, 42f, left + pillW, 80f)
                    val isActor = frame.activeRecord?.seatIndex == seat
                    val isFocused = options.highlightMode == GifHighlightMode.FOCUS_PLAYER && options.focusSeatIndex == seat
                    val isMuted = options.highlightMode == GifHighlightMode.FOCUS_PLAYER &&
                        options.focusSeatIndex != null && options.focusSeatIndex != seat
                    val isWinner = isMatchFinalFrame && score == topFinalScore

                    pillBg.color = when {
                        isActor && !isMuted -> palette.pillActiveBg
                        isFocused -> 0xFF134E4A.toInt()
                        else -> 0xFF0B1F1B.toInt()
                    }
                    canvas.drawRoundRect(rect, 8f, 8f, pillBg)

                    pillBg.color = if (isMuted) 0xFF475569.toInt() else palette.accent
                    canvas.drawRoundRect(RectF(left, 42f, left + 6f, 80f), 4f, 4f, pillBg)

                    if ((isActor && !isMuted) || isWinner || isFocused) {
                        pillBorder.color = when {
                            isWinner -> 0xFFFACC15.toInt()
                            isActor -> 0xFFFFFFFF.toInt()
                            else -> palette.accent
                        }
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
                    pillText.color = if (isMuted) 0xFF94A3B8.toInt() else 0xFFFFFFFF.toInt()
                    canvas.drawText(nameStr, left + 12f, 66f, pillText)
                    pillScorePaint.color = if (isMuted) 0xFF94A3B8.toInt() else if (isActor) 0xFFFFFFFF.toInt() else 0xFFF4D58D.toInt()
                    canvas.drawText(scoreStr, left + pillW - 8f, 66f, pillScorePaint)
                }
            }
        }

        // 3. Board container (444px square centered)
        val boardTop = headerHeight + 8f
        val boardBox = 444f
        val boardLeft = (width - boardBox) / 2f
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
            heatMap = heatMap,
            options = options,
            left = boardLeft,
            top = boardTop,
            size = boardBox,
            boardTheme = boardTheme,
            tileTheme = tileTheme
        )

        // 4. Optional Move Banner footer
        if (options.showWordBanner) {
            val footerTop = boardTop + boardBox + 8f
            drawFooterBanner(
                canvas = canvas,
                logicalHeight = logicalHeight,
                entry = entry,
                frame = frame,
                isMatchFinalFrame = isMatchFinalFrame,
                footerTop = footerTop
            )
        }
    }

    private fun drawFooterBanner(
        canvas: Canvas,
        logicalHeight: Float,
        entry: MatchHistoryEntry,
        frame: MatchReplay.ReplayFrame,
        isMatchFinalFrame: Boolean,
        footerTop: Float
    ) {
        val width = BASE_WIDTH
        val footerBg = Paint().apply { color = 0xFF091B17.toInt() }
        canvas.drawRect(0f, footerTop, width, logicalHeight, footerBg)

        val dividerPaint = Paint().apply { color = 0xFF1F4D42.toInt() }
        canvas.drawRect(0f, footerTop, width, footerTop + 2f, dividerPaint)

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
                width / 2f,
                footerTop + 34f,
                startTitle
            )
            val playersLine = entry.playerNamesBySeat.entries
                .sortedBy { it.key }
                .joinToString(" vs ") { truncate(it.value, 14) }
            canvas.drawText(
                truncate(playersLine, 48),
                width / 2f,
                footerTop + 62f,
                startSub
            )
            return
        }

        val actorPalette = paletteForSeat(rec.seatIndex)
        val actorName = entry.playerNamesBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}"

        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = actorPalette.accent }
        canvas.drawRect(0f, footerTop + 2f, 7f, logicalHeight, accentPaint)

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

        val deltaText = "+${rec.scoreDelta} pts"
        val deltaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1C1917.toInt()
            textSize = 14f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val deltaW = deltaPaint.measureText(deltaText) + 18f
        val deltaRect = RectF(width - 14f - deltaW, footerTop + 12f, width - 14f, footerTop + 38f)
        val deltaBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFDE68A.toInt() }
        canvas.drawRoundRect(deltaRect, 7f, 7f, deltaBg)
        canvas.drawText(deltaText, deltaRect.centerX(), footerTop + 30f, deltaPaint)

        val wordsLine = if (rec.formedWords.isNotEmpty()) {
            rec.formedWords.joinToString("  +  ") { fw ->
                "${fw.displayLabel()} (${fw.score})"
            }
        } else {
            "—"
        }
        val finalText = if (isMatchFinalFrame) {
            val settled = entry.finalScores.ifEmpty { frame.scoresBySeat }
            val ranked = entry.playerNamesBySeat.entries.sortedByDescending { settled[it.key] ?: 0 }
            val topScore = ranked.firstOrNull()?.let { settled[it.key] ?: 0 } ?: 0
            val winners = ranked.filter { (settled[it.key] ?: 0) == topScore }
            val winnerTag = if (winners.size > 1) {
                "TIE ($topScore)"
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
        heatMap: Map<Coord, Float>,
        options: GifExportOptions,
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
            strokeWidth = (cell * 0.13f).coerceIn(1.8f, 3.8f)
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
                    val isFocusedSeatTile = options.highlightMode == GifHighlightMode.FOCUS_PLAYER &&
                        options.focusSeatIndex != null && tileSeat == options.focusSeatIndex
                    val isNonFocusedSeatTile = options.highlightMode == GifHighlightMode.FOCUS_PLAYER &&
                        options.focusSeatIndex != null && tileSeat != options.focusSeatIndex

                    var baseTileColor = when (options.highlightMode) {
                        GifHighlightMode.ALL_PLAYERS -> when {
                            isNew && activePalette != null -> activePalette.tileFill
                            isNew -> 0xFFFFE599.toInt()
                            else -> tileFaceColor
                        }
                        GifHighlightMode.ACTIVE_TURN_ONLY -> if (isNew) {
                            activePalette?.tileFill ?: 0xFFFFE599.toInt()
                        } else {
                            tileFaceColor
                        }
                        GifHighlightMode.FOCUS_PLAYER -> when {
                            isFocusedSeatTile && isNew -> tileOwnerPalette?.tileFill ?: 0xFFFEF08A.toInt()
                            isFocusedSeatTile -> blendColors(tileFaceColor, tileOwnerPalette?.tileFill ?: 0xFFFEF08A.toInt(), 0.42f)
                            isNonFocusedSeatTile -> blendColors(tileFaceColor, 0xFF334155.toInt(), 0.35f)
                            else -> tileFaceColor
                        }
                        GifHighlightMode.CLEAN_CLASSIC -> if (isNew) 0xFFFFF3C4.toInt() else tileFaceColor
                    }

                    val heatIntensity = heatMap[c]
                    if (options.heatmapMode != GifHeatmapMode.OFF && heatIntensity != null) {
                        val hColor = heatColorForIntensity(heatIntensity, options.heatmapMode)
                        val blendAlpha = if (isNew) 0.56f else (0.28f + heatIntensity * 0.44f)
                        baseTileColor = blendColors(baseTileColor, hColor, blendAlpha)
                    }

                    fillPaint.color = baseTileColor
                    val radius = (cell * 0.14f).coerceIn(1.5f, 5f)
                    canvas.drawRoundRect(rect, radius, radius, fillPaint)

                    val drawOwnerBar = options.showOwnerBars &&
                        tileOwnerPalette != null &&
                        options.highlightMode != GifHighlightMode.ACTIVE_TURN_ONLY &&
                        options.highlightMode != GifHighlightMode.CLEAN_CLASSIC &&
                        !isNonFocusedSeatTile

                    if (drawOwnerBar) {
                        val barH = (cell * 0.14f).coerceIn(2f, 4.2f)
                        ownerBarPaint.color = if (isNew) tileOwnerPalette.accent else tileOwnerPalette.ownerBar
                        canvas.drawRect(
                            rect.left + 1f,
                            rect.bottom - barH,
                            rect.right - 1f,
                            rect.bottom,
                            ownerBarPaint
                        )
                    }

                    val showHighlightStroke = when (options.highlightMode) {
                        GifHighlightMode.FOCUS_PLAYER -> isFocusedSeatTile
                        else -> isNew
                    }
                    if (showHighlightStroke) {
                        highlightBorderPaint.color = when {
                            options.highlightMode == GifHighlightMode.CLEAN_CLASSIC -> 0xFFD97706.toInt()
                            options.highlightMode == GifHighlightMode.FOCUS_PLAYER -> tileOwnerPalette?.accent ?: 0xFFF59E0B.toInt()
                            else -> activePalette?.accent ?: 0xFFF59E0B.toInt()
                        }
                        canvas.drawRoundRect(rect, radius, radius, highlightBorderPaint)
                    } else {
                        canvas.drawRoundRect(rect, radius, radius, borderPaint)
                    }

                    // Ensure high text legibility over dark hot/indigo heatmap tiles
                    val lum = (0.299 * Color.red(baseTileColor) + 0.587 * Color.green(baseTileColor) + 0.114 * Color.blue(baseTileColor))
                    val ink = if (lum < 122.0) 0xFFFFFFFF.toInt() else tileInkColor
                    letterPaint.color = ink
                    ptsPaint.color = ink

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
