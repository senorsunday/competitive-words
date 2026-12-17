package com.competitivewords.core.board

import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.BonusLayoutSpec
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.model.Coord
import com.competitivewords.core.model.GeometricPattern
import com.competitivewords.core.model.StartZone
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Deterministic generator for all 4 Bonus Layout modes across any 4x4..100x100 Board:
 * - Scaled Classic
 * - Repeating Geometric Patterns (Rings, Grid, Diagonals, Checkerboard)
 * - 4-Way Symmetric Random
 * - Fully Random
 */
object BonusLayoutGenerator {

    // Original Competitive Words 15x15 8-fold symmetric bonus layout (61 squares: 8 3W, 17 2W, 12 3L, 24 2L).
    // Intentionally distinct from both Scrabble and Words With Friends bonus coordinate matrices.
    private val CLASSIC_15_3W = setOf(
        Coord(0, 2), Coord(2, 0), Coord(12, 0), Coord(14, 2),
        Coord(0, 12), Coord(2, 14), Coord(12, 14), Coord(14, 12)
    )
    private val CLASSIC_15_2W = setOf(
        Coord(0, 0), Coord(14, 0), Coord(0, 14), Coord(14, 14),
        Coord(4, 1), Coord(10, 1), Coord(1, 4), Coord(13, 4),
        Coord(7, 2), Coord(2, 7), Coord(12, 7), Coord(7, 12),
        Coord(1, 10), Coord(13, 10), Coord(4, 13), Coord(10, 13),
        Coord(7, 7)
    )
    private val CLASSIC_15_3L = setOf(
        Coord(5, 2), Coord(9, 2),
        Coord(4, 4), Coord(10, 4),
        Coord(2, 5), Coord(12, 5),
        Coord(2, 9), Coord(12, 9),
        Coord(4, 10), Coord(10, 10),
        Coord(5, 12), Coord(9, 12)
    )
    private val CLASSIC_15_2L = setOf(
        Coord(5, 0), Coord(9, 0),
        Coord(6, 3), Coord(8, 3),
        Coord(7, 4),
        Coord(0, 5), Coord(5, 5), Coord(9, 5), Coord(14, 5),
        Coord(3, 6), Coord(11, 6),
        Coord(4, 7), Coord(10, 7),
        Coord(3, 8), Coord(11, 8),
        Coord(0, 9), Coord(5, 9), Coord(9, 9), Coord(14, 9),
        Coord(7, 10),
        Coord(6, 11), Coord(8, 11),
        Coord(5, 14), Coord(9, 14)
    )

    fun generate(
        width: Int,
        height: Int,
        spec: BonusLayoutSpec,
        startZone: StartZone = StartZone.forDimensions(width, height)
    ): Map<Coord, BonusSquareType> {
        require(width in 4..100 && height in 4..100) { "Board dimensions must be in 4..100" }

        val generated = when (spec.kind) {
            BonusLayoutKind.SCALED_CLASSIC -> generateScaledClassic(width, height, startZone)
            BonusLayoutKind.REPEATING_GEOMETRIC -> generateRepeatingGeometric(width, height, spec.geometricPattern, startZone)
            BonusLayoutKind.SYMMETRIC_RANDOM -> generateSymmetricRandom(width, height, spec, startZone)
            BonusLayoutKind.FULLY_RANDOM -> generateFullyRandom(width, height, spec, startZone)
            BonusLayoutKind.CUSTOM -> buildMap {
                for (sz in startZone.squares()) {
                    put(sz, BonusSquareType.DOUBLE_WORD)
                }
            }
        }.toMutableMap()

        // Apply any custom per-square overrides (never allow blocking the Start Zone)
        for ((coord, bonus) in spec.customOverrides) {
            if (coord.x in 0 until width && coord.y in 0 until height) {
                if (bonus == BonusSquareType.BLOCKED && startZone.contains(coord)) continue
                if (bonus == BonusSquareType.NONE) generated.remove(coord) else generated[coord] = bonus
            }
        }
        return generated
    }

    private fun generateScaledClassic(
        width: Int,
        height: Int,
        startZone: StartZone
    ): Map<Coord, BonusSquareType> {
        val result = mutableMapOf<Coord, BonusSquareType>()
        if (width == 15 && height == 15) {
            CLASSIC_15_3W.forEach { result[it] = BonusSquareType.TRIPLE_WORD }
            CLASSIC_15_2W.forEach { result[it] = BonusSquareType.DOUBLE_WORD }
            CLASSIC_15_3L.forEach { result[it] = BonusSquareType.TRIPLE_LETTER }
            CLASSIC_15_2L.forEach { result[it] = BonusSquareType.DOUBLE_LETTER }
            return result
        }

        // Proportionally map canonical 15x15 template coordinates onto arbitrary WxH with 4-way symmetry
        fun mapCoord(c: Coord): Coord {
            val sx = if (width == 1) 0 else ((c.x.toDouble() / 14.0) * (width - 1)).roundToInt().coerceIn(0, width - 1)
            val sy = if (height == 1) 0 else ((c.y.toDouble() / 14.0) * (height - 1)).roundToInt().coerceIn(0, height - 1)
            return Coord(sx, sy)
        }

        // Layer from lowest priority to highest so corners/anchors stay crisp on small boards like 4x4
        for (c in CLASSIC_15_2L) placeSymmetric(result, mapCoord(c), width, height, BonusSquareType.DOUBLE_LETTER)
        for (c in CLASSIC_15_3L) placeSymmetric(result, mapCoord(c), width, height, BonusSquareType.TRIPLE_LETTER)
        for (c in CLASSIC_15_2W) placeSymmetric(result, mapCoord(c), width, height, BonusSquareType.DOUBLE_WORD)
        for (c in CLASSIC_15_3W) placeSymmetric(result, mapCoord(c), width, height, BonusSquareType.TRIPLE_WORD)

        // Ensure Start Zone squares carry the classic 2W opening multiplier
        for (sz in startZone.squares()) {
            result[sz] = BonusSquareType.DOUBLE_WORD
        }
        return result
    }

    private fun generateRepeatingGeometric(
        width: Int,
        height: Int,
        pattern: GeometricPattern,
        startZone: StartZone
    ): Map<Coord, BonusSquareType> {
        val result = mutableMapOf<Coord, BonusSquareType>()
        val cx = (width - 1) / 2.0
        val cy = (height - 1) / 2.0

        for (y in 0 until height) {
            for (x in 0 until width) {
                val bonus = when (pattern) {
                    GeometricPattern.RINGS -> {
                        val ring = maxOf(abs(x - cx), abs(y - cy)).roundToInt()
                        when (ring % 6) {
                            0 -> if (Coord(x, y) in startZone.squares()) BonusSquareType.DOUBLE_WORD else BonusSquareType.NONE
                            2 -> BonusSquareType.DOUBLE_LETTER
                            3 -> BonusSquareType.TRIPLE_LETTER
                            4 -> BonusSquareType.DOUBLE_WORD
                            5 -> if ((x + y) % 3 == 0) BonusSquareType.TRIPLE_WORD else BonusSquareType.NONE
                            else -> BonusSquareType.NONE
                        }
                    }
                    GeometricPattern.GRID -> {
                        when {
                            x % 6 == 0 && y % 6 == 0 -> BonusSquareType.TRIPLE_WORD
                            x % 6 == 3 && y % 6 == 3 -> BonusSquareType.DOUBLE_WORD
                            x % 4 == 2 && y % 4 == 0 -> BonusSquareType.TRIPLE_LETTER
                            (x + y) % 4 == 0 -> BonusSquareType.DOUBLE_LETTER
                            else -> BonusSquareType.NONE
                        }
                    }
                    GeometricPattern.DIAGONALS -> {
                        // Measure in the longer side's steps so the diagonals reach all four corners
                        // on rectangular boards. Square boards give the same distances as before.
                        val span = maxOf(width, height) - 1
                        val xs = if (width <= 1) 0.0 else x.toDouble() * span / (width - 1)
                        val ys = if (height <= 1) 0.0 else y.toDouble() * span / (height - 1)
                        val d1 = abs(xs - ys).roundToInt()
                        val d2 = abs(xs - (span - ys)).roundToInt()
                        val minD = min(d1, d2)
                        when {
                            minD == 0 && (x == 0 || x == width - 1) -> BonusSquareType.TRIPLE_WORD
                            minD == 0 -> BonusSquareType.DOUBLE_WORD
                            minD % 5 == 2 -> BonusSquareType.TRIPLE_LETTER
                            minD % 5 == 4 -> BonusSquareType.DOUBLE_LETTER
                            else -> BonusSquareType.NONE
                        }
                    }
                    GeometricPattern.CHECKERBOARD -> {
                        if ((x + y) % 2 == 0) {
                            // x + y is even here, so 3x + 5y is even too: only even residues occur.
                            when ((x * 3 + y * 5) % 24) {
                                0 -> BonusSquareType.TRIPLE_WORD
                                6, 18 -> BonusSquareType.DOUBLE_WORD
                                10 -> BonusSquareType.TRIPLE_LETTER
                                2, 14 -> BonusSquareType.DOUBLE_LETTER
                                else -> BonusSquareType.NONE
                            }
                        } else {
                            BonusSquareType.NONE
                        }
                    }
                }
                if (bonus != BonusSquareType.NONE) {
                    result[Coord(x, y)] = bonus
                }
            }
        }
        for (sz in startZone.squares()) {
            if (sz !in result) result[sz] = BonusSquareType.DOUBLE_WORD
        }
        return result
    }

    private fun generateSymmetricRandom(
        width: Int,
        height: Int,
        spec: BonusLayoutSpec,
        startZone: StartZone
    ): Map<Coord, BonusSquareType> {
        val rng = Random(spec.seed)
        val result = mutableMapOf<Coord, BonusSquareType>()
        // Group all board coordinates into 4-way mirror orbits
        val orbits = mutableListOf<List<Coord>>()
        val visited = HashSet<Coord>()
        for (y in 0 until height) {
            for (x in 0 until width) {
                val c = Coord(x, y)
                if (c in visited) continue
                val orbit = listOf(
                    Coord(x, y),
                    Coord(width - 1 - x, y),
                    Coord(x, height - 1 - y),
                    Coord(width - 1 - x, height - 1 - y)
                ).distinct()
                visited.addAll(orbit)
                orbits.add(orbit)
            }
        }

        val shuffledOrbits = orbits.shuffled(rng)
        val totalSquares = width * height
        val targets = listOf(
            BonusSquareType.TRIPLE_WORD to (totalSquares * spec.density.tripleWordRatio).roundToInt(),
            BonusSquareType.DOUBLE_WORD to (totalSquares * spec.density.doubleWordRatio).roundToInt(),
            BonusSquareType.TRIPLE_LETTER to (totalSquares * spec.density.tripleLetterRatio).roundToInt(),
            BonusSquareType.DOUBLE_LETTER to (totalSquares * spec.density.doubleLetterRatio).roundToInt()
        )

        var cursor = 0
        for ((type, targetCount) in targets) {
            var placed = 0
            while (placed < targetCount && cursor < shuffledOrbits.size) {
                val orbit = shuffledOrbits[cursor++]
                for (c in orbit) {
                    result[c] = type
                }
                placed += orbit.size
            }
        }

        for (sz in startZone.squares()) {
            if (sz !in result) result[sz] = BonusSquareType.DOUBLE_WORD
        }
        return result
    }

    private fun generateFullyRandom(
        width: Int,
        height: Int,
        spec: BonusLayoutSpec,
        startZone: StartZone
    ): Map<Coord, BonusSquareType> {
        val rng = Random(spec.seed)
        val allCoords = buildList(width * height) {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    add(Coord(x, y))
                }
            }
        }.shuffled(rng)

        val totalSquares = width * height
        val targets = listOf(
            BonusSquareType.TRIPLE_WORD to (totalSquares * spec.density.tripleWordRatio).roundToInt(),
            BonusSquareType.DOUBLE_WORD to (totalSquares * spec.density.doubleWordRatio).roundToInt(),
            BonusSquareType.TRIPLE_LETTER to (totalSquares * spec.density.tripleLetterRatio).roundToInt(),
            BonusSquareType.DOUBLE_LETTER to (totalSquares * spec.density.doubleLetterRatio).roundToInt()
        )

        val result = mutableMapOf<Coord, BonusSquareType>()
        var cursor = 0
        for ((type, count) in targets) {
            repeat(count) {
                if (cursor < allCoords.size) {
                    result[allCoords[cursor++]] = type
                }
            }
        }
        // Keep Start Zone visible with at least a 2W if not already assigned
        for (sz in startZone.squares()) {
            if (sz !in result) result[sz] = BonusSquareType.DOUBLE_WORD
        }
        return result
    }

    private fun placeSymmetric(
        target: MutableMap<Coord, BonusSquareType>,
        c: Coord,
        width: Int,
        height: Int,
        type: BonusSquareType
    ) {
        val mirrors = listOf(
            Coord(c.x, c.y),
            Coord(width - 1 - c.x, c.y),
            Coord(c.x, height - 1 - c.y),
            Coord(width - 1 - c.x, height - 1 - c.y)
        )
        for (m in mirrors) {
            target[m] = type
        }
    }
}
