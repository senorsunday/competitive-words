package com.competitivewords.core.engine

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure-Kotlin competitive analytics & Elo skill rating engine.
 * Processes completed match history chronologically to produce Elo trajectories,
 * score trends, topology/AI breakdowns, and head-to-head rivalry records.
 */
object PlayerAnalyticsEngine {

    const val INITIAL_ELO = 1200
    private const val K_FACTOR = 32.0

    data class OpponentSummary(
        val peerId: String,
        val displayName: String,
        val aiTier: Int? = null,
        /** This opponent's own final score. Null when unknown, in which case no head-to-head result is recorded. */
        val score: Int? = null,
        /** Resigned or ran out of time, so they lost to everyone who stayed in. */
        val resigned: Boolean = false
    )

    data class CompletedMatchRecord(
        val matchId: String,
        val completedEpochMs: Long,
        val topologyLabel: String,
        val boardSizeLabel: String,
        val myScore: Int,
        val topOpponentScore: Int?, // null for 1-player solitaire
        val opponents: List<OpponentSummary>,
        val highestWord: String,
        val highestWordScore: Int,
        val isReplay: Boolean = false,
        val usedHints: Boolean = false,
        /** The player these stats are for took a hint, rather than someone they share the phone with. */
        val ownerUsedHints: Boolean = usedHints,
        val wordsPlayed: Int = 0,
        val turnsPlayed: Int = 0,
        val bingosCount: Int = 0,
        val reverseWordsCount: Int = 0,
        val bidirectionalDoubleCount: Int = 0,
        val palindromeTripleCount: Int = 0,
        val eloFrozen: Boolean = false,
        /** I resigned or ran out of time: a loss whatever my score. */
        val resigned: Boolean = false
    ) {
        /** My final result: positive for a win, 0 for a draw, negative for a loss, null with no opponent. */
        val result: Int?
            get() {
                if (topOpponentScore == null || opponents.isEmpty()) return null
                if (resigned) return -1
                if (opponents.none { it.resigned }) return myScore.compareTo(topOpponentScore)
                val remaining = opponents.filterNot { it.resigned }
                if (remaining.isEmpty()) return 1
                return myScore.compareTo(remaining.mapNotNull { it.score }.maxOrNull() ?: topOpponentScore)
            }

        /** My result against one opponent, or null when their score is unknown. */
        fun resultAgainst(opponent: OpponentSummary): Int? {
            if (resigned != opponent.resigned) return if (opponent.resigned) 1 else -1
            val theirScore = opponent.score ?: (if (opponents.size == 1) topOpponentScore else null)
            return theirScore?.let { myScore.compareTo(it) }
        }
    }

    data class BucketStat(
        val label: String,
        val played: Int,
        val wins: Int,
        val averageScore: Int
    ) {
        val winRatePercent: Int get() = if (played == 0) 0 else ((wins * 100.0) / played).roundToInt()
    }

    data class AiTierStat(
        val tier: Int,
        val played: Int,
        val wins: Int
    ) {
        val winRatePercent: Int get() = if (played == 0) 0 else ((wins * 100.0) / played).roundToInt()
    }

    data class HeadToHeadRecord(
        val peerId: String,
        val displayName: String,
        val wins: Int,
        val draws: Int,
        val losses: Int,
        val averageScore: Int
    ) {
        val totalGames: Int get() = wins + draws + losses
        val winRatePercent: Int get() = if (totalGames == 0) 0 else ((wins * 100.0) / totalGames).roundToInt()
    }

    data class AnalyticsReport(
        val currentElo: Int = INITIAL_ELO,
        val peakElo: Int = INITIAL_ELO,
        val eloDeltaLastMatch: Int = 0,
        val eloHistory: List<Int> = listOf(INITIAL_ELO),
        val recentScores: List<Int> = emptyList(),
        val totalMatches: Int = 0,
        val competitiveMatches: Int = 0,
        val wins: Int = 0,
        val draws: Int = 0,
        val losses: Int = 0,
        val averageScore: Int = 0,
        val bestMatchScore: Int = 0,
        val highestWord: String = "—",
        val highestWordScore: Int = 0,
        val currentWinStreak: Int = 0,
        val bestWinStreak: Int = 0,
        val topologyBreakdown: List<BucketStat> = emptyList(),
        val aiTierBreakdown: List<AiTierStat> = emptyList(),
        val headToHead: List<HeadToHeadRecord> = emptyList(),
        val ratedMatches: Int = 0,
        val unratedHintMatches: Int = 0,
        val unratedReplayMatches: Int = 0,
        val totalWordsPlayed: Int = 0,
        val averagePointsPerTurn: Int = 0,
        val totalBingos: Int = 0,
        val totalReverseWords: Int = 0,
        val totalBidirectionalDoubles: Int = 0,
        val totalPalindromeTriples: Int = 0,
        val currentHintFreeWinStreak: Int = 0,
        val bestHintFreeWinStreak: Int = 0
    ) {
        val winRatePercent: Int
            get() = if (competitiveMatches == 0) 0 else ((wins * 100.0) / competitiveMatches).roundToInt()
    }

    fun expectedEloForAiTier(tier: Int): Int = 700 + tier.coerceIn(1, 12) * 100

    fun compute(records: List<CompletedMatchRecord>): AnalyticsReport {
        if (records.isEmpty()) return AnalyticsReport()
        val chronological = records.sortedBy { it.completedEpochMs }

        var elo = INITIAL_ELO.toDouble()
        var peakElo = INITIAL_ELO
        var lastDelta = 0
        val eloPoints = mutableListOf(INITIAL_ELO)
        val scores = mutableListOf<Int>()

        var compMatches = 0
        var wins = 0
        var draws = 0
        var losses = 0
        var totalScore = 0
        var bestMatchScore = 0
        var bestWord = "—"
        var bestWordScore = 0
        var curStreak = 0
        var bestStreak = 0
        var curHintFreeStreak = 0
        var bestHintFreeStreak = 0
        var ratedMatches = 0
        var unratedHintMatches = 0
        var unratedReplayMatches = 0
        var totalWords = 0
        var totalTurns = 0
        var totalBingos = 0
        var totalReverseWords = 0
        var totalBidirectionalDoubles = 0
        var totalPalindromeTriples = 0

        class MutableBucket(var played: Int = 0, var wins: Int = 0, var scoreSum: Int = 0)
        class MutableH2H(var name: String, var wins: Int = 0, var draws: Int = 0, var losses: Int = 0, var scoreSum: Int = 0)

        val topoMap = LinkedHashMap<String, MutableBucket>()
        val aiMap = LinkedHashMap<Int, MutableBucket>()
        val h2hMap = LinkedHashMap<String, MutableH2H>()

        for (rec in chronological) {
            totalScore += rec.myScore
            scores += rec.myScore
            totalWords += rec.wordsPlayed
            totalTurns += rec.turnsPlayed
            totalBingos += rec.bingosCount
            totalReverseWords += rec.reverseWordsCount
            totalBidirectionalDoubles += rec.bidirectionalDoubleCount
            totalPalindromeTriples += rec.palindromeTripleCount
            if (rec.myScore > bestMatchScore) bestMatchScore = rec.myScore
            if (rec.highestWordScore > bestWordScore) {
                bestWordScore = rec.highestWordScore
                bestWord = rec.highestWord
            }

            val topoBucket = topoMap.getOrPut(rec.topologyLabel.ifBlank { "Flat" }) { MutableBucket() }
            topoBucket.played++
            topoBucket.scoreSum += rec.myScore

            val result = rec.result
            if (result != null) {
                compMatches++
                val outcomeScore = when {
                    result > 0 -> 1.0
                    result == 0 -> 0.5
                    else -> 0.0
                }
                when {
                    result > 0 -> {
                        wins++
                        topoBucket.wins++
                        curStreak++
                        if (curStreak > bestStreak) bestStreak = curStreak
                    }
                    result == 0 -> {
                        draws++
                        curStreak = 0
                    }
                    else -> {
                        losses++
                        curStreak = 0
                    }
                }

                // Replayed, hint-assisted, and Elo-frozen matches (handicap, seat switch, offline resume) are unrated for Elo.
                // The last-match delta describes only the newest match, so an unrated match resets it to 0.
                lastDelta = 0
                if (rec.isReplay) {
                    unratedReplayMatches++
                } else if (rec.usedHints) {
                    unratedHintMatches++
                    if (rec.ownerUsedHints) curHintFreeStreak = 0
                } else if (rec.eloFrozen) {
                    // Unrated match — Elo remains frozen
                } else {
                    ratedMatches++
                    if (result > 0) {
                        curHintFreeStreak++
                        if (curHintFreeStreak > bestHintFreeStreak) bestHintFreeStreak = curHintFreeStreak
                    } else {
                        curHintFreeStreak = 0
                    }
                    // Opponent rating = average of opponent ratings (AI tier mapping or 1200 for human peers)
                    val oppElo = rec.opponents.map { opp ->
                        opp.aiTier?.let { expectedEloForAiTier(it) } ?: INITIAL_ELO
                    }.average()
                    val expected = 1.0 / (1.0 + 10.0.pow((oppElo - elo) / 400.0))
                    val prevEloInt = elo.roundToInt()
                    elo = (elo + K_FACTOR * (outcomeScore - expected)).coerceAtLeast(400.0)
                    val nextEloInt = elo.roundToInt()
                    lastDelta = nextEloInt - prevEloInt
                    if (nextEloInt > peakElo) peakElo = nextEloInt
                    eloPoints += nextEloInt
                }

                // AI tier & head-to-head tracking
                for (opp in rec.opponents) {
                    // Compare against each opponent separately. With several opponents, the overall
                    // match result (vs the top score) says nothing about the others.
                    val pairResult = rec.resultAgainst(opp)
                    opp.aiTier?.let { tier ->
                        val b = aiMap.getOrPut(tier) { MutableBucket() }
                        b.played++
                        if (pairResult != null && pairResult > 0) b.wins++
                    }
                    if (pairResult == null) continue
                    val h = h2hMap.getOrPut(opp.peerId) { MutableH2H(opp.displayName) }
                    h.name = opp.displayName
                    h.scoreSum += rec.myScore
                    when {
                        pairResult > 0 -> h.wins++
                        pairResult == 0 -> h.draws++
                        else -> h.losses++
                    }
                }
            }
        }

        val topoBreakdown = topoMap.entries
            .map { (label, b) -> BucketStat(label, b.played, b.wins, if (b.played > 0) b.scoreSum / b.played else 0) }
            .sortedByDescending { it.played }

        val aiBreakdown = aiMap.entries
            .map { (tier, b) -> AiTierStat(tier, b.played, b.wins) }
            .sortedBy { it.tier }

        val h2hList = h2hMap.entries
            .map { (pid, h) ->
                val games = h.wins + h.draws + h.losses
                HeadToHeadRecord(
                    peerId = pid,
                    displayName = h.name,
                    wins = h.wins,
                    draws = h.draws,
                    losses = h.losses,
                    averageScore = if (games > 0) h.scoreSum / games else 0
                )
            }
            .sortedByDescending { it.totalGames }

        return AnalyticsReport(
            currentElo = elo.roundToInt(),
            peakElo = peakElo,
            eloDeltaLastMatch = lastDelta,
            eloHistory = eloPoints.takeLast(20),
            recentScores = scores.takeLast(20),
            totalMatches = chronological.size,
            competitiveMatches = compMatches,
            wins = wins,
            draws = draws,
            losses = losses,
            averageScore = totalScore / chronological.size,
            bestMatchScore = bestMatchScore,
            highestWord = bestWord,
            highestWordScore = bestWordScore,
            currentWinStreak = curStreak,
            bestWinStreak = bestStreak,
            topologyBreakdown = topoBreakdown,
            aiTierBreakdown = aiBreakdown,
            headToHead = h2hList,
            ratedMatches = ratedMatches,
            unratedHintMatches = unratedHintMatches,
            unratedReplayMatches = unratedReplayMatches,
            totalWordsPlayed = totalWords,
            averagePointsPerTurn = if (totalTurns > 0) (totalScore.toDouble() / totalTurns).roundToInt() else 0,
            totalBingos = totalBingos,
            totalReverseWords = totalReverseWords,
            totalBidirectionalDoubles = totalBidirectionalDoubles,
            totalPalindromeTriples = totalPalindromeTriples,
            currentHintFreeWinStreak = curHintFreeStreak,
            bestHintFreeWinStreak = bestHintFreeStreak
        )
    }
}
