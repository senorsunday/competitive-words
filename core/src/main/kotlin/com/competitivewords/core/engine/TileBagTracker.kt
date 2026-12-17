package com.competitivewords.core.engine

import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.tiles.LanguageRegistry

/**
 * Computes fair remaining/unseen tile counts for the mid-game Tile Bag viewer without ever
 * leaking hidden opponent rack tiles (Issue #7).
 *
 * When a match is [MatchStatus.IN_PROGRESS], "unseen tiles" equals:
 *   Full ruleset tile distribution
 *   - tiles placed on the board (blank tiles subtract from blank count, not assigned letters)
 *   - tiles in the viewer's own rack (when [viewerSeatIndex] is provided)
 *
 * Therefore, unseen tiles = bag tiles + all opponents' racks combined, which matches standard
 * competitive word-game tile tracking rules and preserves strict rack privacy.
 */
object TileBagTracker {

    data class UnseenSymbolCount(
        val symbol: String, // "" or "?" label handled by isBlank
        val isBlank: Boolean,
        val points: Int,
        val remainingCount: Int,
        val totalCount: Int
    )

    data class UnseenTileSummary(
        val totalUnseen: Int,
        val bagCount: Int,
        val opponentRackCount: Int,
        val entries: List<UnseenSymbolCount>,
        val vowelCount: Int = 0,
        val consonantCount: Int = 0,
        val blankCount: Int = 0
    ) {
        /** True during endgame when the bag is empty and all unseen tiles sit in opponent rack(s). */
        val isOpponentRackExact: Boolean
            get() = bagCount == 0 && opponentRackCount > 0 && totalUnseen > 0
    }

    private val VOWEL_CHARS = setOf(
        'A', 'E', 'I', 'O', 'U',
        'Á', 'É', 'Í', 'Ó', 'Ú', 'À', 'È', 'Ì', 'Ò', 'Ù',
        'Â', 'Ê', 'Î', 'Ô', 'Û', 'Ä', 'Ë', 'Ï', 'Ö', 'Ü', 'Å', 'Ø', 'Æ', 'Œ', 'Ą', 'Ę', 'Ó',
        'Α', 'Ε', 'Η', 'Ι', 'Ο', 'Υ', 'Ω',
        'А', 'Е', 'Ё', 'И', 'О', 'У', 'Ы', 'Э', 'Ю', 'Я', 'І', 'Ї', 'Є'
    )

    private fun isVowelSymbol(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        return symbol.uppercase().all { it in VOWEL_CHARS }
    }

    fun computeUnseenTiles(state: MatchState, viewerSeatIndex: Int?): UnseenTileSummary {
        val dist = LanguageRegistry.resolveTileDistribution(state.ruleset)
        val remainingBySymbol = LinkedHashMap<String, Int>()
        val totalBySymbol = LinkedHashMap<String, Int>()
        val pointsBySymbol = LinkedHashMap<String, Int>()
        var remainingBlanks = 0
        var totalBlanks = 0

        for (spec in dist.specs) {
            if (spec.isBlank) {
                remainingBlanks += spec.count
                totalBlanks += spec.count
            } else {
                remainingBySymbol[spec.symbol] = (remainingBySymbol[spec.symbol] ?: 0) + spec.count
                totalBySymbol[spec.symbol] = (totalBySymbol[spec.symbol] ?: 0) + spec.count
                pointsBySymbol[spec.symbol] = spec.points
            }
        }

        // Handicap blanks are granted outside the bag; each grant advances nextHandicapTileId
        // from its starting value, so count them as extra blanks in the inventory.
        val handicapBlanksGranted = (state.nextHandicapTileId - MatchState.FIRST_HANDICAP_TILE_ID).coerceAtLeast(0)
        remainingBlanks += handicapBlanksGranted
        totalBlanks += handicapBlanksGranted

        // Subtract all tiles visible on the board
        for ((_, placed) in state.board.placedTiles) {
            if (placed.tile.isBlank) {
                remainingBlanks = (remainingBlanks - 1).coerceAtLeast(0)
            } else {
                val cur = remainingBySymbol[placed.tile.symbol] ?: 0
                if (cur > 0) remainingBySymbol[placed.tile.symbol] = cur - 1
            }
        }

        // Subtract tiles in the viewer's own rack (or all racks if match is finished)
        val visibleSeats = if (state.status == MatchStatus.FINISHED) {
            state.seats.map { it.seatIndex }
        } else {
            listOfNotNull(viewerSeatIndex)
        }
        for (seatIdx in visibleSeats) {
            for (tile in state.racks[seatIdx].orEmpty()) {
                if (tile.isBlank) {
                    remainingBlanks = (remainingBlanks - 1).coerceAtLeast(0)
                } else {
                    val cur = remainingBySymbol[tile.symbol] ?: 0
                    if (cur > 0) remainingBySymbol[tile.symbol] = cur - 1
                }
            }
        }

        val entries = buildList {
            for ((sym, total) in totalBySymbol) {
                val rem = remainingBySymbol[sym] ?: 0
                add(
                    UnseenSymbolCount(
                        symbol = sym,
                        isBlank = false,
                        points = pointsBySymbol[sym] ?: 1,
                        remainingCount = rem,
                        totalCount = total
                    )
                )
            }
            if (totalBlanks > 0) {
                add(
                    UnseenSymbolCount(
                        symbol = "?",
                        isBlank = true,
                        points = 0,
                        remainingCount = remainingBlanks,
                        totalCount = totalBlanks
                    )
                )
            }
        }

        val totalUnseen = entries.sumOf { it.remainingCount }
        val bagCount = state.remainingBagCount.coerceAtLeast(0)
        val opponentRackCount = if (state.status == MatchStatus.FINISHED) {
            0
        } else {
            state.rackCounts.entries
                .filter { (seatIdx, _) -> seatIdx != viewerSeatIndex }
                .sumOf { (_, count) -> count }
        }

        var vowels = 0
        var consonants = 0
        var blanks = 0
        for (e in entries) {
            if (e.remainingCount <= 0) continue
            when {
                e.isBlank -> blanks += e.remainingCount
                isVowelSymbol(e.symbol) -> vowels += e.remainingCount
                else -> consonants += e.remainingCount
            }
        }

        return UnseenTileSummary(
            totalUnseen = totalUnseen,
            bagCount = bagCount,
            opponentRackCount = opponentRackCount,
            entries = entries,
            vowelCount = vowels,
            consonantCount = consonants,
            blankCount = blanks
        )
    }
}
