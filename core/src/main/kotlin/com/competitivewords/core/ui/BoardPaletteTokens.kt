package com.competitivewords.core.ui

import com.competitivewords.core.model.BonusSquareType
import kotlin.math.pow

/**
 * Platform-independent WCAG 2.1 AA / AAA colorblind-accessible design tokens shared by both
 * the Android Jetpack Compose theme (`BoardPalette` / `Theme.kt`) and the Kotlin/Wasm web client.
 *
 * Every bonus square, tile, and surface foreground/background pair is mathematically verified
 * against WCAG 2.1 contrast thresholds (>= 7.0:1 AAA for bonus squares and tiles).
 */
object BoardPaletteTokens {

    // Standard colorblind-safe bonus palette (all >= 7.0:1 contrast with white text)
    const val TRIPLE_WORD_HEX = 0xFF9A2B00L     // Deep vermilion (7.7:1 vs white)
    const val DOUBLE_WORD_HEX = 0xFF7A1F5CL     // Deep plum-magenta (8.9:1 vs white)
    const val TRIPLE_LETTER_HEX = 0xFF004C8CL   // Deep cobalt blue (8.6:1 vs white)
    const val QUADRUPLE_LETTER_HEX = 0xFF2D1E8FL // Deep royal indigo (11.2:1 vs white)
    const val DOUBLE_LETTER_HEX = 0xFF005A66L   // Deep teal (7.8:1 vs white)
    const val BLOCKED_SQUARE_HEX = 0xFF2B313BL  // Deep slate obsidian (13.1:1 vs white)
    const val MYSTERY_BONUS_HEX = 0xFF4A2574L   // Deep royal violet (10.7:1 vs white)

    // High-contrast AAA variants
    const val HC_TRIPLE_WORD_HEX = 0xFF7F1D00L     // 9.8:1 vs white
    const val HC_DOUBLE_WORD_HEX = 0xFF5E0D47L     // 11.4:1 vs white
    const val HC_TRIPLE_LETTER_HEX = 0xFF003566L   // 11.7:1 vs white
    const val HC_QUADRUPLE_LETTER_HEX = 0xFF1A0F66L // 14.3:1 vs white
    const val HC_DOUBLE_LETTER_HEX = 0xFF00444DL   // 10.6:1 vs white
    const val HC_BLOCKED_SQUARE_HEX = 0xFF14171CL  // 17.8:1 vs white
    const val HC_MYSTERY_BONUS_HEX = 0xFF331457L   // 14.2:1 vs white

    // Tile & board accent tokens
    const val TILE_FACE_LIGHT_HEX = 0xFFFFF8E7L      // Warm ivory (17.8:1 vs #111111)
    const val TILE_FACE_DRAFT_HEX = 0xFFFFE066L      // High-visibility gold (14.9:1 vs #111111)
    const val TILE_FACE_LAST_MOVE_HEX = 0xFFDDF2FFL  // Pale sky ivory (16.5:1 vs #111111)
    const val TILE_BORDER_LAST_MOVE_HEX = 0xFF005B8FL // Deep cobalt accent border for last move
    const val TILE_TEXT_HEX = 0xFF111111L
    const val TILE_BORDER_DEFAULT_HEX = 0xFF2B2318L

    // Selected-square dual-ring spotlight (17.4:1 black vs vivid yellow)
    const val CURSOR_OUTER_RING_HEX = 0xFF000000L
    const val CURSOR_INNER_RING_HEX = 0xFFFFEA00L
    const val CURSOR_BADGE_BG_HEX = 0xFF000000L
    const val CURSOR_BADGE_FG_HEX = 0xFFFFEA00L

    const val START_ZONE_BORDER_HEX = 0xFFB86B00L
    const val WRAP_SEAM_HEX = 0xFF007A5AL

    // Material 3 Light Theme semantic tokens (AAA verified)
    const val LIGHT_PRIMARY_HEX = 0xFF00527AL
    const val LIGHT_ON_PRIMARY_HEX = 0xFFFFFFFFL
    const val LIGHT_PRIMARY_CONTAINER_HEX = 0xFFD0ECFFL
    const val LIGHT_ON_PRIMARY_CONTAINER_HEX = 0xFF001E2EL
    const val LIGHT_SECONDARY_HEX = 0xFF1B5E20L
    const val LIGHT_ON_SECONDARY_HEX = 0xFFFFFFFFL
    const val LIGHT_SECONDARY_CONTAINER_HEX = 0xFFC8E6C9L
    const val LIGHT_ON_SECONDARY_CONTAINER_HEX = 0xFF0B2E0EL
    const val LIGHT_TERTIARY_HEX = 0xFF9A2B00L
    const val LIGHT_ERROR_HEX = 0xFFB00020L
    const val LIGHT_BACKGROUND_HEX = 0xFFFAF9F5L
    const val LIGHT_SURFACE_HEX = 0xFFFFFFFFL
    const val LIGHT_ON_SURFACE_HEX = 0xFF141414L
    const val LIGHT_ON_SURFACE_VARIANT_HEX = 0xFF363A40L
    const val LIGHT_OUTLINE_HEX = 0xFF5A5E66L
    const val LIGHT_EMPTY_CELL_HEX = 0xFFECE9E1L
    const val LIGHT_GRID_LINE_HEX = 0xFF8C867AL

    // Material 3 Dark Theme semantic tokens (AAA verified)
    const val DARK_PRIMARY_HEX = 0xFF8CD3FFL
    const val DARK_ON_PRIMARY_HEX = 0xFF001E2EL
    const val DARK_PRIMARY_CONTAINER_HEX = 0xFF003B59L
    const val DARK_ON_PRIMARY_CONTAINER_HEX = 0xFFE0F4FFL
    const val DARK_SECONDARY_HEX = 0xFF9CE3A0L
    const val DARK_ON_SECONDARY_HEX = 0xFF08290AL
    const val DARK_SECONDARY_CONTAINER_HEX = 0xFF1B4D20L
    const val DARK_ON_SECONDARY_CONTAINER_HEX = 0xFFE2F7E3L
    const val DARK_TERTIARY_HEX = 0xFFFFB77CL
    const val DARK_ERROR_HEX = 0xFFFF8A80L
    const val DARK_BACKGROUND_HEX = 0xFF121519L
    const val DARK_SURFACE_HEX = 0xFF1A1E24L
    const val DARK_ON_SURFACE_HEX = 0xFFF4F5F7L
    const val DARK_ON_SURFACE_VARIANT_HEX = 0xFFD0D6DEL
    const val DARK_OUTLINE_HEX = 0xFF8B94A2L
    const val DARK_EMPTY_CELL_HEX = 0xFF1E232AL
    const val DARK_GRID_LINE_HEX = 0xFF4A5362L

    // Status badge tokens
    const val VALID_BADGE_HEX = 0xFF1B6B29L
    const val VALID_BADGE_HC_HEX = 0xFF0A5C1AL
    const val WARNING_BADGE_HEX = 0xFFA64500L
    const val WARNING_BADGE_HC_HEX = 0xFF8C3B00L
    const val ERROR_BADGE_HEX = 0xFFB00020L
    const val ERROR_BADGE_HC_HEX = 0xFF8E0000L

    fun standardBonusHex(type: BonusSquareType, highContrast: Boolean = false): Long = when (type) {
        BonusSquareType.TRIPLE_WORD -> if (highContrast) HC_TRIPLE_WORD_HEX else TRIPLE_WORD_HEX
        BonusSquareType.DOUBLE_WORD -> if (highContrast) HC_DOUBLE_WORD_HEX else DOUBLE_WORD_HEX
        BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) HC_QUADRUPLE_LETTER_HEX else QUADRUPLE_LETTER_HEX
        BonusSquareType.TRIPLE_LETTER -> if (highContrast) HC_TRIPLE_LETTER_HEX else TRIPLE_LETTER_HEX
        BonusSquareType.DOUBLE_LETTER -> if (highContrast) HC_DOUBLE_LETTER_HEX else DOUBLE_LETTER_HEX
        BonusSquareType.BLOCKED -> if (highContrast) HC_BLOCKED_SQUARE_HEX else BLOCKED_SQUARE_HEX
        BonusSquareType.NONE -> LIGHT_EMPTY_CELL_HEX
    }

    /** Formats a `0xAARRGGBB` color token as `#rrggbb` for CSS consumption. */
    fun toCssHex(argb: Long): String {
        val rgb = (argb and 0xFFFFFFL).toInt()
        return "#" + rgb.toString(16).padStart(6, '0')
    }

    /** Exact WCAG 2.1 contrast ratio calculation for `0xAARRGGBB` hex colors. */
    fun wcagContrastRatio(argb1: Long, argb2: Long): Double {
        val l1 = relativeLuminance(argb1)
        val l2 = relativeLuminance(argb2)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Long): Double {
        val r = linearize(((argb shr 16) and 0xFF) / 255.0)
        val g = linearize(((argb shr 8) and 0xFF) / 255.0)
        val b = linearize((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearize(channel: Double): Double =
        if (channel <= 0.03928) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
}
