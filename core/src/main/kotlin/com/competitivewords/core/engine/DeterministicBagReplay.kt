package com.competitivewords.core.engine

import com.competitivewords.core.model.MatchState
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import com.competitivewords.core.model.Tile

/**
 * Pure-Kotlin helper for deterministic tile-draw replay: starts a fresh match using an exact,
 * pre-recorded tile draw sequence so players can replay any previous match with identical
 * opening racks and identical subsequent draws in order.
 */
object DeterministicBagReplay {

    data class DealResult(
        val state: MatchState,
        val remainingBag: List<Tile>
    )

    fun canReplay(orderedBag: List<Tile>, ruleset: Ruleset, seatCount: Int): Boolean {
        if (seatCount !in 1..4) return false
        // Same policy as a normal start: racks are dealt in order and may be partial when the bag is short.
        return orderedBag.isNotEmpty()
    }

    /**
     * Deals initial racks strictly in [orderedBag] order (seat 0, seat 1, ...) and returns
     * the initialized [MatchState] along with the remaining ordered bag tiles.
     */
    fun createMatchFromOrderedBag(
        matchId: String,
        ruleset: Ruleset,
        seats: List<PlayerSeat>,
        orderedBag: List<Tile>
    ): DealResult {
        require(seats.isNotEmpty()) { "At least one seat is required" }
        var cursor = 0
        val racks = LinkedHashMap<Int, List<Tile>>()
        val counts = LinkedHashMap<Int, Int>()
        for (seat in seats) {
            val end = (cursor + ruleset.rackSize).coerceAtMost(orderedBag.size)
            val drawn = orderedBag.subList(cursor, end).toList()
            cursor = end
            racks[seat.seatIndex] = drawn
            counts[seat.seatIndex] = drawn.size
        }
        val remaining = if (cursor < orderedBag.size) {
            orderedBag.subList(cursor, orderedBag.size).toList()
        } else {
            emptyList()
        }
        val state = MatchEngine.createInitialState(
            matchId = matchId,
            ruleset = ruleset,
            seats = seats,
            initialRacks = racks,
            initialRackCounts = counts,
            remainingBagCount = remaining.size
        )
        return DealResult(state = state, remainingBag = remaining)
    }

    fun drawNext(remainingBag: List<Tile>, count: Int): Pair<List<Tile>, List<Tile>> {
        val takeCount = count.coerceIn(0, remainingBag.size)
        return remainingBag.take(takeCount) to remainingBag.drop(takeCount)
    }
}
