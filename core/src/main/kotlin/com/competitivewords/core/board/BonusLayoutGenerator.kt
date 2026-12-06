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

    // Canonical 15x15 classic crossword board bonus coordinates (used as the exact reference for 15x15 and scaled proportionally for arbitrary WxH)
    private val CLASSIC_15_3W = setOf(
        Coord(0, 0), Coord(7, 0), Coord(14, 0),
        Coord(0, 7), Coord(14, 7),
        Coord(0, 14), Coord(7, 14), Coord(14, 14)
    )
    private val CLASSIC_15_2W = setOf(
        Coord(1, 1), Coord(2, 2), Coord(3, 3), Coord(4, 4),
        Coord(13, 1), Coord(12, 2), Coord(11, 3), Coord(10, 4),
        Coord(1, 13), Coord(2, 12), Coord(3, 11), Coord(4, 10),
        Coord(13, 13), Coord(12, 12), Coord(11, 11), Coord(10, 10),
        Coord(7, 7)
    )
    private val CLASSIC_15_3L = setOf(
        Coord(5, 1), Coord(9, 1),
        Coord(1, 5), Coord(5, 5), Coord(9, 5), Coord(13, 5),
        Coord(1, 9), Coord(5, 9), Coord(9, 9), Coord(13, 9),
        Coord(5, 13), Coord(9, 13)
    )
    private val CLASSIC_15_2L = setOf(
        Coord(3, 0), Coord(11, 0),
        Coord(6, 2), Coord(8, 2),
        Coord(0, 3), Coord(7, 3), Coord(14, 3),
        Coord(2, 6), Coord(6, 6), Coord(8, 6), Coord(12, 6),
        Coord(3, 7), Coord(11, 7),
        Coord(2, 8), Coord(6, 8), Coord(8, 8), Coord(12, 8),
        Coord(0, 11), Coord(7, 11), Coord(14, 11),
        Coord(6, 12), Coord(8, 12),
        Coord(3, 14), Coord(11, 14)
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
                        val d1 = abs(x - y)
                        val d2 = abs(x - (width - 1 - y))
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
                            when ((x * 3 + y * 5) % 12) {
                                0 -> BonusSquareType.TRIPLE_WORD
                                3, 9 -> BonusSquareType.DOUBLE_WORD
                                5 -> BonusSquareType.TRIPLE_LETTER
                                1, 7 -> BonusSquareType.DOUBLE_LETTER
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
            result.putIfAbsent(sz, BonusSquareType.DOUBLE_WORD)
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
            result.putIfAbsent(sz, BonusSquareType.DOUBLE_WORD)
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
            result.putIfAbsent(sz, BonusSquareType.DOUBLE_WORD)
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
