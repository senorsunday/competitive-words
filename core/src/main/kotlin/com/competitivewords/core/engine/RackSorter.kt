package com.competitivewords.core.engine

import com.competitivewords.core.model.Tile
import kotlin.random.Random

enum class RackSortMode {
    SHUFFLE,
    ALPHABETICAL,
    HIGH_POINTS,
    VOWELS_FIRST;

    /** True when this mode maintains a deterministic sort order rather than random/manual order. */
    val isDeterministic: Boolean
        get() = this != SHUFFLE

    fun next(): RackSortMode = when (this) {
        SHUFFLE -> ALPHABETICAL
        ALPHABETICAL -> HIGH_POINTS
        HIGH_POINTS -> VOWELS_FIRST
        VOWELS_FIRST -> SHUFFLE
    }
}

/**
 * Tournament rack sorting helper supporting random shuffle, A-Z, highest point values first,
 * and vowels-before-consonants across Latin, Cyrillic, and Greek alphabets.
 */
object RackSorter {

    private val VOWELS = setOf(
        // Latin + diacritics
        "A", "E", "I", "O", "U", "Y", "Ä", "Ö", "Ü", "Å", "Ą", "Ę", "Ó",
        // Cyrillic (Russian & Ukrainian)
        "А", "Е", "Ё", "Є", "И", "І", "Ї", "О", "У", "Ы", "Э", "Ю", "Я",
        // Greek
        "Α", "Ε", "Η", "Ι", "Ο", "Υ", "Ω"
    )

    fun isVowel(symbol: String): Boolean = symbol.uppercase() in VOWELS

    fun sort(rack: List<Tile>, mode: RackSortMode, rng: Random = Random.Default): List<Tile> = when (mode) {
        RackSortMode.SHUFFLE -> rack.shuffled(rng)
        RackSortMode.ALPHABETICAL -> rack.sortedWith(
            compareBy<Tile> { it.isBlank }.thenBy { it.symbol }.thenBy { it.id }
        )
        RackSortMode.HIGH_POINTS -> rack.sortedWith(
            compareByDescending<Tile> { it.points }.thenBy { it.isBlank }.thenBy { it.symbol }.thenBy { it.id }
        )
        RackSortMode.VOWELS_FIRST -> rack.sortedWith(
            compareBy<Tile> { if (it.isBlank) 2 else if (isVowel(it.symbol)) 0 else 1 }
                .thenBy { it.symbol }
                .thenBy { it.id }
        )
    }

    /**
     * Sorts [rack] according to [mode] when a deterministic sort mode is active; otherwise leaves
     * [rack] in its current order so manual/shuffled arrangements remain untouched.
     */
    fun sortIfAuto(rack: List<Tile>, mode: RackSortMode): List<Tile> =
        if (mode.isDeterministic && rack.size > 1) sort(rack, mode) else rack
}
