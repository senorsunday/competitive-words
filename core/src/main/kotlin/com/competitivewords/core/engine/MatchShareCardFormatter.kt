package com.competitivewords.core.engine

import com.competitivewords.core.model.Board
import com.competitivewords.core.model.MatchState

/**
 * Generates spoiler-free, social-friendly match result cards (5×5 emoji heat grid +
 * ranked scores, best word score, and Daily Challenge date header) for sharing in messages.
 */
object MatchShareCardFormatter {

    data class ShareCardInput(
        val rulesetName: String,
        val boardWidth: Int,
        val boardHeight: Int,
        val topologyLabel: String,
        val rankedScores: List<Pair<String, Int>>, // (displayName, score), first place first
        val highestWordScore: Int,
        val totalTurns: Int,
        val board: Board?,
        val dailyIsoDate: String? = null,
        val ruleTags: List<String> = emptyList(),
        val bestSpecialWordLabel: String? = null,
        val highestWord: String? = null,
        val highestWordPlayer: String? = null,
        val longestWord: String? = null,
        val totalWordsPlayed: Int = 0,
        val bingoCount: Int = 0,
        val topPlays: List<String> = emptyList(),
        val endReason: String? = null,
        /** False when first place came from the others resigning, not from the score. */
        val decidedByScore: Boolean = true
    )

    fun extractRuleTags(ruleset: com.competitivewords.core.model.Ruleset): List<String> = buildList {
        if (ruleset.allowReverseHorizontal || ruleset.allowReverseVertical) {
            val dirTag = buildString {
                append("→↓")
                if (ruleset.allowReverseHorizontal) append("←")
                if (ruleset.allowReverseVertical) append("↑")
            }
            add(dirTag)
        }
        if (ruleset.isBidirectionalDoubleEffective()) add("↔×2")
        if (ruleset.isPalindromeTripleEffective()) add("×3")
    }

    fun fromMatchState(
        state: MatchState,
        dailyIsoDate: String? = null
    ): ShareCardInput {
        val nameBySeat = state.seats.associate { it.seatIndex to it.displayName }
        val rankedSeats = MatchStandings.rankedSeats(state.seats.map { it.seatIndex }, state.scores, state.resignedSeats)
        val ranked = rankedSeats.map { seat -> nameBySeat.getValue(seat) to (state.scores[seat] ?: 0) }
        val wordPlays = state.turnHistory.flatMap { rec ->
            val player = nameBySeat[rec.seatIndex] ?: "Player ${rec.seatIndex + 1}"
            rec.formedWords.map { fw -> Triple(fw, player, rec.scoreDelta) }
        }
        val bestEntry = wordPlays.maxByOrNull { it.first.score }
        val bestWordScore = bestEntry?.first?.score ?: 0
        val longestWord = wordPlays.maxByOrNull { it.first.word.length }?.first?.word
        val bingoCount = state.turnHistory.count { rec ->
            val a = rec.action as? com.competitivewords.core.model.TurnAction.PlayWords
            // Same rule as the live match and analytics: no bonus, no bingo.
            a != null && state.ruleset.fullRackBonus > 0 && a.placements.size >= state.ruleset.rackSize
        }
        val topPlays = wordPlays
            .sortedByDescending { it.first.score }
            .distinctBy { it.first.word.uppercase() to it.second }
            .take(5)
            .map { (fw, player, _) -> "${fw.displayLabel()} (+${fw.score}, $player)" }
        val bestSpecial = wordPlays
            .map { it.first }
            .filter { it.bidirectionalBonus != com.competitivewords.core.model.BidirectionalWordBonus.NONE }
            .maxByOrNull { it.score }
            ?.let { "${it.displayLabel()} (${it.score} pts)" }
        return ShareCardInput(
            rulesetName = state.ruleset.name,
            boardWidth = state.ruleset.boardWidth,
            boardHeight = state.ruleset.boardHeight,
            topologyLabel = state.ruleset.topology.label,
            rankedScores = ranked,
            highestWordScore = bestWordScore,
            totalTurns = state.turnHistory.size,
            board = state.board,
            dailyIsoDate = dailyIsoDate,
            ruleTags = extractRuleTags(state.ruleset),
            bestSpecialWordLabel = bestSpecial,
            highestWord = bestEntry?.first?.displayLabel(),
            highestWordPlayer = bestEntry?.second,
            longestWord = longestWord,
            totalWordsPlayed = wordPlays.size,
            bingoCount = bingoCount,
            topPlays = topPlays,
            endReason = state.endReason,
            decidedByScore = rankedSeats.getOrNull(1)?.let { it !in state.resignedSeats } ?: true
        )
    }

    fun format(input: ShareCardInput): String = buildString {
        if (!input.dailyIsoDate.isNullOrBlank()) {
            append("📅 Competitive Words Daily — ").append(input.dailyIsoDate).append('\n')
        } else {
            append("🏆 Competitive Words Match Result\n")
        }
        append(input.rulesetName)
            .append(" (").append(input.boardWidth).append('×').append(input.boardHeight)
            .append(' ').append(input.topologyLabel).append(")")
        if (input.ruleTags.isNotEmpty()) {
            append("  •  ").append(input.ruleTags.joinToString(" "))
        }
        append('\n')

        if (input.rankedScores.size >= 2) {
            val first = input.rankedScores[0]
            val second = input.rankedScores[1]
            val margin = first.second - second.second
            if (!input.decidedByScore) {
                append("👑 Winner: ").append(first.first).append('\n')
            } else if (margin == 0) {
                append("🤝 Final: Tied at ").append(first.second).append(" pts\n")
            } else {
                append("👑 Winner: ").append(first.first).append(" (+").append(margin).append(" pts margin)\n")
            }
        }
        input.rankedScores.forEachIndexed { idx, (name, score) ->
            val medal = when {
                idx == 0 -> "🥇"
                idx == 1 -> "🥈"
                idx == 2 -> "🥉"
                else -> "•"
            }
            append(medal).append(' ').append(name).append(": ").append(score).append(" pts\n")
        }

        // Rich best-word line (includes actual word + player when available)
        append("✨ Best word: ")
        if (!input.highestWord.isNullOrBlank()) {
            append(input.highestWord).append(" (").append(input.highestWordScore).append(" pts")
            if (!input.highestWordPlayer.isNullOrBlank()) {
                append(", ").append(input.highestWordPlayer)
            }
            append(")")
        } else {
            append(input.highestWordScore).append(" pts")
        }
        append("  •  ").append(input.totalTurns).append(" turns\n")

        // Key match stats line
        val statsParts = buildList {
            if (input.totalWordsPlayed > 0) add("${input.totalWordsPlayed} words")
            if (!input.longestWord.isNullOrBlank()) add("Longest: ${input.longestWord} (${input.longestWord.length})")
            if (input.bingoCount > 0) add("${input.bingoCount} ${if (input.bingoCount == 1) "Bingo" else "Bingos"}")
        }
        if (statsParts.isNotEmpty()) {
            append("📊 ").append(statsParts.joinToString("  •  ")).append('\n')
        }
        input.bestSpecialWordLabel?.let { special ->
            append("🪞 Bonus play: ").append(special).append('\n')
        }
        if (input.topPlays.isNotEmpty()) {
            append("🏅 Top plays: ").append(input.topPlays.joinToString(", ")).append('\n')
        }
        if (!input.endReason.isNullOrBlank()) {
            append("🏁 ").append(input.endReason).append('\n')
        }

        input.board?.let { board ->
            append('\n')
            append(renderEmojiMiniGrid(board, gridSize = 5))
        }
    }.trimEnd()

    /**
     * Generates a readable cropped plain-text letter grid of [board] with row/column labels.
     */
    fun renderAsciiBoard(board: Board): String {
        val placed = board.placedTiles
        if (placed.isEmpty()) return "(empty board)"
        val minX = placed.keys.minOf { it.x }
        val maxX = placed.keys.maxOf { it.x }
        val minY = placed.keys.minOf { it.y }
        val maxY = placed.keys.maxOf { it.y }
        // Spreadsheet-style labels (A..Z, AA, AB, ...) stay distinct on boards wider than 26, and whole
        // tile symbols (e.g. digraph tiles) are kept; cells widen only when something needs it.
        fun columnLabel(index: Int): String {
            var n = index + 1
            val sb = StringBuilder()
            while (n > 0) {
                val r = (n - 1) % 26
                sb.append('A' + r)
                n = (n - 1) / 26
            }
            return sb.reverse().toString()
        }
        val cells = HashMap<com.competitivewords.core.model.Coord, String>()
        for ((coord, p) in placed) cells[coord] = p.tile.effectiveSymbol.uppercase().ifEmpty { "·" }
        val cellWidth = maxOf(
            (minX..maxX).maxOf { columnLabel(it).length },
            cells.values.maxOfOrNull { it.length } ?: 1
        )
        return buildString {
            append("    ")
            for (x in minX..maxX) {
                append(columnLabel(x).padEnd(cellWidth)).append(' ')
            }
            appendLine()
            for (y in minY..maxY) {
                append((y + 1).toString().padStart(2, ' ')).append("  ")
                for (x in minX..maxX) {
                    val sym = cells[com.competitivewords.core.model.Coord(x, y)] ?: "·"
                    append(sym.padEnd(cellWidth)).append(' ')
                }
                if (y < maxY) appendLine()
            }
        }
    }

    /**
     * Generates a spoiler-free share card for a finished Duplicate Mode session.
     */
    fun formatDuplicateCard(session: DuplicateMatchEngine.DuplicateSession): String = buildString {
        append("⚡ Competitive Words Duplicate\n")
        append(session.ruleset.name)
            .append(" (").append(session.ruleset.boardWidth).append('×').append(session.ruleset.boardHeight)
            .append(' ').append(session.ruleset.topology.label).append(")")
        val ruleTags = extractRuleTags(session.ruleset)
        if (ruleTags.isNotEmpty()) {
            append("  •  ").append(ruleTags.joinToString(" "))
        }
        append('\n')
        append("🎯 Efficiency: ").append(session.efficiencyPercent).append("%  •  ")
            .append(session.history.size).append(" rounds\n")
        append("👤 You: ").append(session.humanTotalScore).append(" pts  vs  🤖 AI Lv.")
            .append(session.aiTier).append(": ").append(session.aiTotalScore).append(" pts\n\n")
        append(renderEmojiMiniGrid(session.board, gridSize = 5))
    }.trimEnd()

    /**
     * Downsamples any board size to a compact [gridSize]x[gridSize] spoiler-free emoji heat grid.
     */
    fun renderEmojiMiniGrid(board: Board, gridSize: Int = 5): String {
        val rows = gridSize.coerceIn(3, 7)
        val cols = gridSize.coerceIn(3, 7)
        return buildString {
            for (r in 0 until rows) {
                val y0 = (r * board.height) / rows
                val y1 = (((r + 1) * board.height) / rows).coerceAtLeast(y0 + 1).coerceAtMost(board.height)
                for (c in 0 until cols) {
                    val x0 = (c * board.width) / cols
                    val x1 = (((c + 1) * board.width) / cols).coerceAtLeast(x0 + 1).coerceAtMost(board.width)
                    var tilesInBucket = 0
                    var highPtTile = false
                    for (y in y0 until y1) {
                        for (x in x0 until x1) {
                            val pt = board.placedTiles[com.competitivewords.core.model.Coord(x, y)]
                            if (pt != null) {
                                tilesInBucket++
                                if (pt.tile.points >= 4) highPtTile = true
                            }
                        }
                    }
                    val area = ((x1 - x0) * (y1 - y0)).coerceAtLeast(1)
                    val density = tilesInBucket.toDouble() / area.toDouble()
                    val emoji = when {
                        tilesInBucket == 0 -> "⬜"
                        highPtTile || density >= 0.65 -> "🟨"
                        density >= 0.30 -> "🟩"
                        else -> "🟦"
                    }
                    append(emoji)
                }
                if (r < rows - 1) append('\n')
            }
        }
    }
}
