package com.competitivewords.core.engine

/**
 * Who won a finished match. A player who resigned or ran out of time cannot win, whatever their score.
 */
object MatchStandings {

    /** Seats sharing first place: the best score among the players still in the match. */
    fun winningSeats(scores: Map<Int, Int>, resignedSeats: Set<Int>): Set<Int> {
        val contenders = scores.filterKeys { it !in resignedSeats }.ifEmpty { scores }
        val top = contenders.values.maxOrNull() ?: return emptySet()
        return contenders.filterValues { it == top }.keys
    }

    /** Seats from first to last: remaining players by score, then those who resigned or timed out. */
    fun rankedSeats(seats: Collection<Int>, scores: Map<Int, Int>, resignedSeats: Set<Int>): List<Int> =
        seats.sortedWith(compareBy<Int> { it in resignedSeats }.thenByDescending { scores[it] ?: 0 })

    /** Finishing positions in the order of [rankedSeats]; tied players share one, such as 1, 1, 3. */
    fun ranks(rankedSeats: List<Int>, scores: Map<Int, Int>, resignedSeats: Set<Int>): List<Int> =
        rankedSeats.map { seat -> 1 + rankedSeats.count { compareSeats(it, seat, scores, resignedSeats) > 0 } }

    /** The final result between two seats: positive when [seat] beat [other], 0 for a draw. */
    fun compareSeats(seat: Int, other: Int, scores: Map<Int, Int>, resignedSeats: Set<Int>): Int {
        val seatOut = seat in resignedSeats
        val otherOut = other in resignedSeats
        return if (seatOut != otherOut) {
            if (otherOut) 1 else -1
        } else {
            (scores[seat] ?: 0).compareTo(scores[other] ?: 0)
        }
    }
}
