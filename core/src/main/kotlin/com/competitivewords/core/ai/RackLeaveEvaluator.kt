package com.competitivewords.core.ai

import com.competitivewords.core.model.Tile

/**
 * Estimates how good the tiles left on the rack are for future turns ("leave equity").
 *
 * English racks use per-letter values in the spirit of classic tournament engines
 * (Blank and S are gold, Q/V/U are liabilities), plus duplicate, vowel-balance,
 * Q-without-U and bingo-stem adjustments. Other languages use a generic point/vowel heuristic.
 */
object RackLeaveEvaluator {

    private val VOWELS = setOf(
        "A", "E", "I", "O", "U", "Ą", "Ę", "Ä", "Ö", "Ü", "Å", "Æ", "Ø", "À", "Á", "É", "È", "Í", "Ó", "Ú",
        "А", "Е", "Ё", "Є", "И", "І", "Ї", "О", "У", "Ы", "Э", "Ю", "Я",
        "Α", "Ε", "Η", "Ι", "Ο", "Υ", "Ω"
    )

    private val ENGLISH_TILE_VALUES = mapOf(
        "A" to 1.0, "B" to -3.5, "C" to -0.5, "D" to 0.0, "E" to 4.0, "F" to -3.0, "G" to -3.5,
        "H" to 0.5, "I" to -1.0, "J" to -2.5, "K" to -2.5, "L" to -1.0, "M" to -1.0, "N" to 0.5,
        "O" to -1.5, "P" to -1.5, "Q" to -11.5, "R" to 1.5, "S" to 7.5, "T" to 0.0, "U" to -4.5,
        "V" to -6.5, "W" to -4.0, "X" to 3.5, "Y" to -1.0, "Z" to 2.0
    )

    private const val BLANK_VALUE = 24.0
    private val BINGO_FRIENDLY = setOf("A", "E", "I", "L", "N", "O", "R", "S", "T", "D")

    fun isVowel(symbol: String): Boolean = symbol in VOWELS

    fun isIdeograph(symbol: String): Boolean {
        if (symbol.isEmpty()) return false
        return Character.isIdeographic(symbol.codePointAt(0))
    }

    /**
     * @param englishValues use the English per-letter table (only when the tile set is plain A–Z).
     * @param bingoAffinity multiplier for bingo-stem synergy (Bold style / trailing players chase bingos harder).
     */
    fun evaluate(leave: List<Tile>, englishValues: Boolean, bingoAffinity: Double = 1.0): Double {
        if (leave.isEmpty()) return 0.0
        var value = 0.0
        var vowels = 0
        var consonants = 0
        val counts = HashMap<String, Int>()
        var blanks = 0
        for (t in leave) {
            if (t.isBlank) {
                blanks++
                value += BLANK_VALUE
                continue
            }
            val s = t.symbol
            counts[s] = (counts[s] ?: 0) + 1
            when {
                isIdeograph(s) -> Unit
                isVowel(s) -> vowels++
                else -> consonants++
            }
            value += if (englishValues) {
                ENGLISH_TILE_VALUES[s] ?: genericTileValue(t)
            } else {
                genericTileValue(t)
            }
        }

        // Duplicates clog the rack (two I's or two U's are much worse than two E's)
        for ((s, c) in counts) {
            if (c < 2) continue
            val perExtra = when {
                s == "E" -> 2.0
                s == "S" -> 3.0
                isIdeograph(s) -> 2.0
                isVowel(s) -> 4.5
                else -> 3.0
            }
            value -= perExtra * (c - 1) + if (c >= 3) 2.5 * (c - 2) else 0.0
        }
        if (blanks >= 2) value -= 4.0 // second Blank is worth a bit less than the first

        // Vowel/consonant balance (alphabetic scripts only; Hanzi ideographs are logographic)
        val lettered = vowels + consonants
        if (lettered > 0) {
            val ideal = lettered * 0.42
            val diff = vowels - ideal
            value -= if (diff > 0) 2.0 * diff * diff else 1.5 * diff * diff
        }

        if (englishValues) {
            val has = { s: String -> (counts[s] ?: 0) > 0 }
            if (has("Q") && has("U")) value += 6.0 // QU is far less painful
            if (has("Q") && blanks == 0 && !has("U") && lettered >= 4) value -= 2.0
            if (has("I") && has("N") && has("G")) value += 3.5
            if (has("E") && has("R")) value += 1.5
            if (has("E") && has("D")) value += 1.0
            if (has("E") && has("S")) value += 1.0
        }

        // Bingo stems: 5–6 kept tiles drawn from friendly letters with few duplicates
        if (leave.size >= 5) {
            val friendly = leave.count { it.isBlank || (englishValues && it.symbol in BINGO_FRIENDLY) || (!englishValues && it.points <= 1) }
            val dupes = counts.values.sumOf { (it - 1).coerceAtLeast(0) }
            if (friendly == leave.size && dupes <= 1 && vowels in 2..3) {
                value += 4.0 * bingoAffinity
            } else if (friendly >= leave.size - 1 && dupes == 0 && vowels in 2..3) {
                value += 1.5 * bingoAffinity
            }
        }
        return value
    }

    enum class CoachMode {
        MAX_POINTS,
        STRATEGIC_LEAVE,
        DEFENSIVE_CONTROL,
        BINGO_HUNTER
    }

    enum class LeaveReasonCode {
        KEEPS_BLANK,
        KEEPS_S,
        STRONG_STEM,
        DUMPS_HEAVY,
        AVOIDS_DUPLICATES,
        BALANCED_RACK,
        HIGH_SCORE
    }

    data class LeaveAnalysis(
        val leaveEquity: Double,
        val reasonCode: LeaveReasonCode,
        val keptSymbols: List<String>
    )

    fun analyzeLeave(
        rackBefore: List<Tile>,
        leave: List<Tile>,
        englishValues: Boolean
    ): LeaveAnalysis {
        val equity = evaluate(leave, englishValues)
        val keptSymbols = leave.map { if (it.isBlank) "?" else it.symbol }
        val keptIds = leave.map { it.id }.toSet()
        val played = rackBefore.filterNot { it.id in keptIds }

        val keepsBlank = leave.any { it.isBlank }
        val keepsS = englishValues && leave.any { !it.isBlank && it.symbol == "S" }
        val dumpedHeavy = played.any { !it.isBlank && it.points >= 6 }

        val countsBefore = rackBefore.filterNot { it.isBlank }.groupingBy { it.symbol }.eachCount()
        val dupesBefore = countsBefore.values.sumOf { (it - 1).coerceAtLeast(0) }
        val countsAfter = leave.filterNot { it.isBlank }.groupingBy { it.symbol }.eachCount()
        val dupesAfter = countsAfter.values.sumOf { (it - 1).coerceAtLeast(0) }
        val clearedDupes = dupesBefore > dupesAfter && dupesAfter == 0

        val vowels = leave.count { !it.isBlank && isVowel(it.symbol) }
        val consonants = leave.count { !it.isBlank && !isVowel(it.symbol) && !isIdeograph(it.symbol) }
        val friendly = leave.count { it.isBlank || (englishValues && it.symbol in BINGO_FRIENDLY) || (!englishValues && it.points <= 1) }
        val strongStem = leave.size >= 4 && friendly >= leave.size - 1 && dupesAfter <= 1 && vowels in 1..3 && consonants >= 1

        val reason = when {
            keepsBlank && equity >= 12.0 -> LeaveReasonCode.KEEPS_BLANK
            strongStem && equity >= 5.0 -> LeaveReasonCode.STRONG_STEM
            keepsS && equity >= 4.0 -> LeaveReasonCode.KEEPS_S
            dumpedHeavy && equity >= -1.0 -> LeaveReasonCode.DUMPS_HEAVY
            clearedDupes && equity >= 0.0 -> LeaveReasonCode.AVOIDS_DUPLICATES
            vowels >= 1 && consonants >= 1 && equity >= 0.0 -> LeaveReasonCode.BALANCED_RACK
            else -> LeaveReasonCode.HIGH_SCORE
        }
        return LeaveAnalysis(
            leaveEquity = equity,
            reasonCode = reason,
            keptSymbols = keptSymbols
        )
    }

    private fun genericTileValue(t: Tile): Double = when {
        isVowel(t.symbol) && t.points <= 1 -> 0.5
        t.points <= 1 -> 0.8
        t.points <= 3 -> -1.0
        t.points <= 5 -> -2.5
        t.points <= 8 -> -3.5
        else -> -5.0
    }
}
