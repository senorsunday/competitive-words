package com.competitivewords.core.ui

import com.competitivewords.core.model.BonusSquareType
import kotlin.math.pow

/**
 * Platform-independent Material 3 color scheme tokens shared by Android (`Theme.kt`) and
 * Kotlin/Wasm (`WasmGameController.kt` -> `app.js` / `styles.css`).
 */
data class ColorSchemeTokens(
    val id: String,
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val onTertiary: Long,
    val error: Long,
    val onError: Long,
    val background: Long,
    val surface: Long,
    val surfaceVariant: Long,
    val onSurface: Long,
    val onSurfaceVariant: Long,
    val outline: Long,
    val outlineVariant: Long,
    val boardBackdrop: Long,
    val emptyCell: Long,
    val gridLine: Long
)

data class BoardThemeSpec(
    val id: String,
    val label: String,
    val emptyCellLight: Long,
    val emptyCellDark: Long,
    val gridLineLight: Long,
    val gridLineDark: Long,
    val swatchPrimary: Long,
    val swatchSecondary: Long
)

data class TileThemeSpec(
    val id: String,
    val label: String,
    val faceHex: Long,
    val textHex: Long,
    val borderHex: Long
)

data class ColorVisionPaletteSpec(
    val id: String,
    val label: String
)

data class ReadingFontSpec(
    val id: String,
    val label: String,
    val cssDisplayStack: String,
    val cssBodyStack: String,
    val letterSpacingEm: Double
)

/**
 * Platform-independent WCAG 2.1 AA / AAA colorblind-accessible design tokens shared by both
 * the Android Jetpack Compose theme (`BoardPalette` / `Theme.kt`) and the Kotlin/Wasm web client.
 *
 * Every bonus square, tile, and surface foreground/background pair is mathematically verified
 * against WCAG 2.1 contrast thresholds (>= 7.0:1 AAA for bonus squares and tiles).
 */
object BoardPaletteTokens {

    const val PALETTE_STANDARD = "STANDARD"
    const val PALETTE_DEUTERANOPIA_PROTANOPIA = "DEUTERANOPIA_PROTANOPIA"
    const val PALETTE_TRITANOPIA = "TRITANOPIA"
    const val PALETTE_MONOCHROME = "MONOCHROME"

    const val BOARD_THEME_WARM_IVORY = "CLASSIC_IVORY"
    const val BOARD_THEME_TOURNAMENT_EMERALD = "TOURNAMENT_EMERALD"
    const val BOARD_THEME_WARM_WALNUT = "WARM_WALNUT"
    const val BOARD_THEME_MIDNIGHT_OBSIDIAN = "MIDNIGHT_OBSIDIAN"
    const val BOARD_THEME_ROYAL_SLATE = "ROYAL_SLATE"
    const val BOARD_THEME_MIRROR_PRISM = "MIRROR_PRISM"

    const val TILE_THEME_WARM_IVORY = "CLASSIC_IVORY"
    const val TILE_THEME_WARM_WOOD = "WARM_WOOD"
    const val TILE_THEME_HIGH_CONTRAST_PURE = "HIGH_CONTRAST_PURE"
    const val TILE_THEME_SLATE_DARK = "SLATE_DARK"
    const val TILE_THEME_OCEAN_PORCELAIN = "OCEAN_PORCELAIN"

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

    // Tactile wooden rack lip & Corporate Memphis banner wood tones
    const val RACK_WOOD_HEX = 0xFFB67642L
    const val RACK_LIP_HEX = 0xFF8C5328L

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
    const val LIGHT_ON_TERTIARY_HEX = 0xFFFFFFFFL
    const val LIGHT_ERROR_HEX = 0xFFB00020L
    const val LIGHT_ON_ERROR_HEX = 0xFFFFFFFFL
    const val LIGHT_BACKGROUND_HEX = 0xFFFAF9F5L
    const val LIGHT_SURFACE_HEX = 0xFFFFFFFFL
    const val LIGHT_SURFACE_VARIANT_HEX = 0xFFEEECE5L
    const val LIGHT_ON_SURFACE_HEX = 0xFF141414L
    const val LIGHT_ON_SURFACE_VARIANT_HEX = 0xFF363A40L
    const val LIGHT_OUTLINE_HEX = 0xFF5A5E66L
    const val LIGHT_OUTLINE_VARIANT_HEX = 0xFFD3CFC5L
    const val LIGHT_BOARD_BACKDROP_HEX = 0xFFDAD5C9L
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
    const val DARK_ON_TERTIARY_HEX = 0xFF361400L
    const val DARK_ERROR_HEX = 0xFFFF8A80L
    const val DARK_ON_ERROR_HEX = 0xFF3D0006L
    const val DARK_BACKGROUND_HEX = 0xFF121519L
    const val DARK_SURFACE_HEX = 0xFF1A1E24L
    const val DARK_SURFACE_VARIANT_HEX = 0xFF232932L
    const val DARK_ON_SURFACE_HEX = 0xFFF4F5F7L
    const val DARK_ON_SURFACE_VARIANT_HEX = 0xFFD0D6DEL
    const val DARK_OUTLINE_HEX = 0xFF8B94A2L
    const val DARK_OUTLINE_VARIANT_HEX = 0xFF343C47L
    const val DARK_BOARD_BACKDROP_HEX = 0xFF0E1114L
    const val DARK_EMPTY_CELL_HEX = 0xFF1E232AL
    const val DARK_GRID_LINE_HEX = 0xFF4A5362L

    // High-Contrast AAA Light Theme tokens
    const val HC_LIGHT_PRIMARY_HEX = 0xFF003355L
    const val HC_LIGHT_ON_PRIMARY_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_PRIMARY_CONTAINER_HEX = 0xFFD6EEFFL
    const val HC_LIGHT_ON_PRIMARY_CONTAINER_HEX = 0xFF000000L
    const val HC_LIGHT_SECONDARY_HEX = 0xFF0A4712L
    const val HC_LIGHT_ON_SECONDARY_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_SECONDARY_CONTAINER_HEX = 0xFFD2F5D6L
    const val HC_LIGHT_ON_SECONDARY_CONTAINER_HEX = 0xFF000000L
    const val HC_LIGHT_TERTIARY_HEX = 0xFF7F1D00L
    const val HC_LIGHT_ON_TERTIARY_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_ERROR_HEX = 0xFF8E0000L
    const val HC_LIGHT_ON_ERROR_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_BACKGROUND_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_SURFACE_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_SURFACE_VARIANT_HEX = 0xFFEDEDEDL
    const val HC_LIGHT_ON_SURFACE_HEX = 0xFF000000L
    const val HC_LIGHT_ON_SURFACE_VARIANT_HEX = 0xFF1A1A1AL
    const val HC_LIGHT_OUTLINE_HEX = 0xFF000000L
    const val HC_LIGHT_OUTLINE_VARIANT_HEX = 0xFF333333L
    const val HC_LIGHT_BOARD_BACKDROP_HEX = 0xFFE6E6E6L
    const val HC_LIGHT_EMPTY_CELL_HEX = 0xFFFFFFFFL
    const val HC_LIGHT_GRID_LINE_HEX = 0xFF1F1F1FL

    // High-Contrast AAA Dark Theme tokens
    const val HC_DARK_PRIMARY_HEX = 0xFFB3E5FFL
    const val HC_DARK_ON_PRIMARY_HEX = 0xFF000000L
    const val HC_DARK_PRIMARY_CONTAINER_HEX = 0xFF002B45L
    const val HC_DARK_ON_PRIMARY_CONTAINER_HEX = 0xFFFFFFFFL
    const val HC_DARK_SECONDARY_HEX = 0xFFB9F6CAL
    const val HC_DARK_ON_SECONDARY_HEX = 0xFF000000L
    const val HC_DARK_SECONDARY_CONTAINER_HEX = 0xFF0E3D16L
    const val HC_DARK_ON_SECONDARY_CONTAINER_HEX = 0xFFFFFFFFL
    const val HC_DARK_TERTIARY_HEX = 0xFFFFD180L
    const val HC_DARK_ON_TERTIARY_HEX = 0xFF000000L
    const val HC_DARK_ERROR_HEX = 0xFFFF9E9EL
    const val HC_DARK_ON_ERROR_HEX = 0xFF000000L
    const val HC_DARK_BACKGROUND_HEX = 0xFF000000L
    const val HC_DARK_SURFACE_HEX = 0xFF0D0D0DL
    const val HC_DARK_SURFACE_VARIANT_HEX = 0xFF1A1A1AL
    const val HC_DARK_ON_SURFACE_HEX = 0xFFFFFFFFL
    const val HC_DARK_ON_SURFACE_VARIANT_HEX = 0xFFEDEDEDL
    const val HC_DARK_OUTLINE_HEX = 0xFFFFFFFFL
    const val HC_DARK_OUTLINE_VARIANT_HEX = 0xFFB8B8B8L
    const val HC_DARK_BOARD_BACKDROP_HEX = 0xFF000000L
    const val HC_DARK_EMPTY_CELL_HEX = 0xFF0A0A0AL
    const val HC_DARK_GRID_LINE_HEX = 0xFFC4CCD8L

    // Status badge tokens
    const val VALID_BADGE_HEX = 0xFF1B6B29L
    const val VALID_BADGE_HC_HEX = 0xFF0A5C1AL
    const val WARNING_BADGE_HEX = 0xFFA64500L
    const val WARNING_BADGE_HC_HEX = 0xFF8C3B00L
    const val ERROR_BADGE_HEX = 0xFFB00020L
    const val ERROR_BADGE_HC_HEX = 0xFF8E0000L

    val LIGHT_SCHEME = ColorSchemeTokens(
        id = "light",
        primary = LIGHT_PRIMARY_HEX,
        onPrimary = LIGHT_ON_PRIMARY_HEX,
        primaryContainer = LIGHT_PRIMARY_CONTAINER_HEX,
        onPrimaryContainer = LIGHT_ON_PRIMARY_CONTAINER_HEX,
        secondary = LIGHT_SECONDARY_HEX,
        onSecondary = LIGHT_ON_SECONDARY_HEX,
        secondaryContainer = LIGHT_SECONDARY_CONTAINER_HEX,
        onSecondaryContainer = LIGHT_ON_SECONDARY_CONTAINER_HEX,
        tertiary = LIGHT_TERTIARY_HEX,
        onTertiary = LIGHT_ON_TERTIARY_HEX,
        error = LIGHT_ERROR_HEX,
        onError = LIGHT_ON_ERROR_HEX,
        background = LIGHT_BACKGROUND_HEX,
        surface = LIGHT_SURFACE_HEX,
        surfaceVariant = LIGHT_SURFACE_VARIANT_HEX,
        onSurface = LIGHT_ON_SURFACE_HEX,
        onSurfaceVariant = LIGHT_ON_SURFACE_VARIANT_HEX,
        outline = LIGHT_OUTLINE_HEX,
        outlineVariant = LIGHT_OUTLINE_VARIANT_HEX,
        boardBackdrop = LIGHT_BOARD_BACKDROP_HEX,
        emptyCell = LIGHT_EMPTY_CELL_HEX,
        gridLine = LIGHT_GRID_LINE_HEX
    )

    val DARK_SCHEME = ColorSchemeTokens(
        id = "dark",
        primary = DARK_PRIMARY_HEX,
        onPrimary = DARK_ON_PRIMARY_HEX,
        primaryContainer = DARK_PRIMARY_CONTAINER_HEX,
        onPrimaryContainer = DARK_ON_PRIMARY_CONTAINER_HEX,
        secondary = DARK_SECONDARY_HEX,
        onSecondary = DARK_ON_SECONDARY_HEX,
        secondaryContainer = DARK_SECONDARY_CONTAINER_HEX,
        onSecondaryContainer = DARK_ON_SECONDARY_CONTAINER_HEX,
        tertiary = DARK_TERTIARY_HEX,
        onTertiary = DARK_ON_TERTIARY_HEX,
        error = DARK_ERROR_HEX,
        onError = DARK_ON_ERROR_HEX,
        background = DARK_BACKGROUND_HEX,
        surface = DARK_SURFACE_HEX,
        surfaceVariant = DARK_SURFACE_VARIANT_HEX,
        onSurface = DARK_ON_SURFACE_HEX,
        onSurfaceVariant = DARK_ON_SURFACE_VARIANT_HEX,
        outline = DARK_OUTLINE_HEX,
        outlineVariant = DARK_OUTLINE_VARIANT_HEX,
        boardBackdrop = DARK_BOARD_BACKDROP_HEX,
        emptyCell = DARK_EMPTY_CELL_HEX,
        gridLine = DARK_GRID_LINE_HEX
    )

    val HC_LIGHT_SCHEME = ColorSchemeTokens(
        id = "hcLight",
        primary = HC_LIGHT_PRIMARY_HEX,
        onPrimary = HC_LIGHT_ON_PRIMARY_HEX,
        primaryContainer = HC_LIGHT_PRIMARY_CONTAINER_HEX,
        onPrimaryContainer = HC_LIGHT_ON_PRIMARY_CONTAINER_HEX,
        secondary = HC_LIGHT_SECONDARY_HEX,
        onSecondary = HC_LIGHT_ON_SECONDARY_HEX,
        secondaryContainer = HC_LIGHT_SECONDARY_CONTAINER_HEX,
        onSecondaryContainer = HC_LIGHT_ON_SECONDARY_CONTAINER_HEX,
        tertiary = HC_LIGHT_TERTIARY_HEX,
        onTertiary = HC_LIGHT_ON_TERTIARY_HEX,
        error = HC_LIGHT_ERROR_HEX,
        onError = HC_LIGHT_ON_ERROR_HEX,
        background = HC_LIGHT_BACKGROUND_HEX,
        surface = HC_LIGHT_SURFACE_HEX,
        surfaceVariant = HC_LIGHT_SURFACE_VARIANT_HEX,
        onSurface = HC_LIGHT_ON_SURFACE_HEX,
        onSurfaceVariant = HC_LIGHT_ON_SURFACE_VARIANT_HEX,
        outline = HC_LIGHT_OUTLINE_HEX,
        outlineVariant = HC_LIGHT_OUTLINE_VARIANT_HEX,
        boardBackdrop = HC_LIGHT_BOARD_BACKDROP_HEX,
        emptyCell = HC_LIGHT_EMPTY_CELL_HEX,
        gridLine = HC_LIGHT_GRID_LINE_HEX
    )

    val HC_DARK_SCHEME = ColorSchemeTokens(
        id = "hcDark",
        primary = HC_DARK_PRIMARY_HEX,
        onPrimary = HC_DARK_ON_PRIMARY_HEX,
        primaryContainer = HC_DARK_PRIMARY_CONTAINER_HEX,
        onPrimaryContainer = HC_DARK_ON_PRIMARY_CONTAINER_HEX,
        secondary = HC_DARK_SECONDARY_HEX,
        onSecondary = HC_DARK_ON_SECONDARY_HEX,
        secondaryContainer = HC_DARK_SECONDARY_CONTAINER_HEX,
        onSecondaryContainer = HC_DARK_ON_SECONDARY_CONTAINER_HEX,
        tertiary = HC_DARK_TERTIARY_HEX,
        onTertiary = HC_DARK_ON_TERTIARY_HEX,
        error = HC_DARK_ERROR_HEX,
        onError = HC_DARK_ON_ERROR_HEX,
        background = HC_DARK_BACKGROUND_HEX,
        surface = HC_DARK_SURFACE_HEX,
        surfaceVariant = HC_DARK_SURFACE_VARIANT_HEX,
        onSurface = HC_DARK_ON_SURFACE_HEX,
        onSurfaceVariant = HC_DARK_ON_SURFACE_VARIANT_HEX,
        outline = HC_DARK_OUTLINE_HEX,
        outlineVariant = HC_DARK_OUTLINE_VARIANT_HEX,
        boardBackdrop = HC_DARK_BOARD_BACKDROP_HEX,
        emptyCell = HC_DARK_EMPTY_CELL_HEX,
        gridLine = HC_DARK_GRID_LINE_HEX
    )

    val ALL_SCHEMES: List<ColorSchemeTokens> = listOf(
        LIGHT_SCHEME,
        DARK_SCHEME,
        HC_LIGHT_SCHEME,
        HC_DARK_SCHEME
    )

    val BOARD_THEMES: List<BoardThemeSpec> = listOf(
        BoardThemeSpec(
            id = BOARD_THEME_WARM_IVORY,
            label = "Warm Ivory",
            emptyCellLight = 0xFFECE9E1L,
            emptyCellDark = 0xFF1E232AL,
            gridLineLight = 0xFF8C867AL,
            gridLineDark = 0xFF4A5362L,
            swatchPrimary = 0xFFECE9E1L,
            swatchSecondary = 0xFF8C867AL
        ),
        BoardThemeSpec(
            id = BOARD_THEME_TOURNAMENT_EMERALD,
            label = "Tournament Emerald",
            emptyCellLight = 0xFFD5E9DCL,
            emptyCellDark = 0xFF133024L,
            gridLineLight = 0xFF5A8A70L,
            gridLineDark = 0xFF2E6B52L,
            swatchPrimary = 0xFF1D5B42L,
            swatchSecondary = 0xFFD5E9DCL
        ),
        BoardThemeSpec(
            id = BOARD_THEME_WARM_WALNUT,
            label = "Warm Walnut",
            emptyCellLight = 0xFFE7D8C4L,
            emptyCellDark = 0xFF2D2118L,
            gridLineLight = 0xFF8A6B52L,
            gridLineDark = 0xFF6B503BL,
            swatchPrimary = 0xFF785134L,
            swatchSecondary = 0xFFE7D8C4L
        ),
        BoardThemeSpec(
            id = BOARD_THEME_MIDNIGHT_OBSIDIAN,
            label = "Midnight Obsidian",
            emptyCellLight = 0xFF141824L,
            emptyCellDark = 0xFF141824L,
            gridLineLight = 0xFF5E6E96L,
            gridLineDark = 0xFF5E6E96L,
            swatchPrimary = 0xFF141824L,
            swatchSecondary = 0xFF5E6E96L
        ),
        BoardThemeSpec(
            id = BOARD_THEME_ROYAL_SLATE,
            label = "Royal Slate",
            emptyCellLight = 0xFFDFE3F0L,
            emptyCellDark = 0xFF1D2238L,
            gridLineLight = 0xFF6A739CL,
            gridLineDark = 0xFF4F5A88L,
            swatchPrimary = 0xFF394375L,
            swatchSecondary = 0xFFDFE3F0L
        ),
        BoardThemeSpec(
            id = BOARD_THEME_MIRROR_PRISM,
            label = "Mirror Prism",
            emptyCellLight = 0xFFE3ECFAL,
            emptyCellDark = 0xFF172234L,
            gridLineLight = 0xFF5B73A8L,
            gridLineDark = 0xFF4E78A8L,
            swatchPrimary = 0xFF2E5B9AL,
            swatchSecondary = 0xFFE3ECFAL
        )
    )

    val TILE_THEMES: List<TileThemeSpec> = listOf(
        TileThemeSpec(
            id = TILE_THEME_WARM_IVORY,
            label = "Warm Ivory",
            faceHex = TILE_FACE_LIGHT_HEX,
            textHex = TILE_TEXT_HEX,
            borderHex = TILE_BORDER_DEFAULT_HEX
        ),
        TileThemeSpec(
            id = TILE_THEME_WARM_WOOD,
            label = "Warm Maple",
            faceHex = 0xFFF4D59BL, // 13.3:1 vs #1A1108
            textHex = 0xFF1A1108L,
            borderHex = 0xFF5A3B1EL
        ),
        TileThemeSpec(
            id = TILE_THEME_HIGH_CONTRAST_PURE,
            label = "Pure Contrast",
            faceHex = 0xFFFFFFFFL, // 21.0:1 vs #000000
            textHex = 0xFF000000L,
            borderHex = 0xFF000000L
        ),
        TileThemeSpec(
            id = TILE_THEME_SLATE_DARK,
            label = "Slate Dark",
            faceHex = 0xFF1F2736L, // 14.2:1 vs #F7F9FC
            textHex = 0xFFF7F9FCL,
            borderHex = 0xFF7B8CA8L
        ),
        TileThemeSpec(
            id = TILE_THEME_OCEAN_PORCELAIN,
            label = "Ocean Porcelain",
            faceHex = 0xFFE6F3FFL, // 15.1:1 vs #0A1F38
            textHex = 0xFF0A1F38L,
            borderHex = 0xFF1E4C7AL
        )
    )

    val COLOR_VISION_PALETTES: List<ColorVisionPaletteSpec> = listOf(
        ColorVisionPaletteSpec(PALETTE_STANDARD, "Standard (Colorblind-Safe)"),
        ColorVisionPaletteSpec(PALETTE_DEUTERANOPIA_PROTANOPIA, "Red-Green Safe (Okabe-Ito)"),
        ColorVisionPaletteSpec(PALETTE_TRITANOPIA, "Blue-Yellow Safe"),
        ColorVisionPaletteSpec(PALETTE_MONOCHROME, "Monochrome")
    )

    val READING_FONTS: List<ReadingFontSpec> = listOf(
        ReadingFontSpec(
            id = "DEFAULT",
            label = "Editorial (Fraunces + Plus Jakarta)",
            cssDisplayStack = "'Fraunces', Georgia, 'Times New Roman', serif",
            cssBodyStack = "'Plus Jakarta Sans', system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif",
            letterSpacingEm = 0.0
        ),
        ReadingFontSpec(
            id = "HYPERLEGIBLE",
            label = "Atkinson Hyperlegible",
            cssDisplayStack = "'Atkinson Hyperlegible', system-ui, sans-serif",
            cssBodyStack = "'Atkinson Hyperlegible', system-ui, sans-serif",
            letterSpacingEm = 0.015
        ),
        ReadingFontSpec(
            id = "DYSLEXIA_FRIENDLY",
            label = "Lexend (Easy Read)",
            cssDisplayStack = "'Lexend', system-ui, sans-serif",
            cssBodyStack = "'Lexend', system-ui, sans-serif",
            letterSpacingEm = 0.03
        )
    )

    fun boardThemeSpec(id: String): BoardThemeSpec =
        BOARD_THEMES.firstOrNull { it.id == id } ?: BOARD_THEMES.first()

    fun tileThemeSpec(id: String): TileThemeSpec =
        TILE_THEMES.firstOrNull { it.id == id } ?: TILE_THEMES.first()

    fun standardBonusHex(type: BonusSquareType, highContrast: Boolean = false): Long = when (type) {
        BonusSquareType.TRIPLE_WORD -> if (highContrast) HC_TRIPLE_WORD_HEX else TRIPLE_WORD_HEX
        BonusSquareType.DOUBLE_WORD -> if (highContrast) HC_DOUBLE_WORD_HEX else DOUBLE_WORD_HEX
        BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) HC_QUADRUPLE_LETTER_HEX else QUADRUPLE_LETTER_HEX
        BonusSquareType.TRIPLE_LETTER -> if (highContrast) HC_TRIPLE_LETTER_HEX else TRIPLE_LETTER_HEX
        BonusSquareType.DOUBLE_LETTER -> if (highContrast) HC_DOUBLE_LETTER_HEX else DOUBLE_LETTER_HEX
        BonusSquareType.BLOCKED -> if (highContrast) HC_BLOCKED_SQUARE_HEX else BLOCKED_SQUARE_HEX
        BonusSquareType.NONE -> LIGHT_EMPTY_CELL_HEX
    }

    fun bonusHex(
        type: BonusSquareType,
        highContrast: Boolean = false,
        paletteId: String = PALETTE_STANDARD
    ): Long = when (paletteId) {
        PALETTE_DEUTERANOPIA_PROTANOPIA -> when (type) {
            BonusSquareType.TRIPLE_WORD -> if (highContrast) 0xFF6B3100L else 0xFF8C4300L
            BonusSquareType.DOUBLE_WORD -> if (highContrast) 0xFF4F3800L else 0xFF664800L
            BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) 0xFF101452L else 0xFF1A1F71L
            BonusSquareType.TRIPLE_LETTER -> if (highContrast) 0xFF00335EL else 0xFF004B87L
            BonusSquareType.DOUBLE_LETTER -> if (highContrast) 0xFF1A3A52L else 0xFF244F6EL
            BonusSquareType.BLOCKED -> if (highContrast) HC_BLOCKED_SQUARE_HEX else 0xFF262A30L
            BonusSquareType.NONE -> LIGHT_EMPTY_CELL_HEX
        }
        PALETTE_TRITANOPIA -> when (type) {
            BonusSquareType.TRIPLE_WORD -> if (highContrast) 0xFF7A001AL else 0xFF9E0B28L
            BonusSquareType.DOUBLE_WORD -> if (highContrast) 0xFF5C0F3BL else 0xFF7D1951L
            BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) 0xFF003338L else 0xFF00474FL
            BonusSquareType.TRIPLE_LETTER -> if (highContrast) 0xFF004545L else 0xFF005C5CL
            BonusSquareType.DOUBLE_LETTER -> if (highContrast) 0xFF1D3D35L else 0xFF2A544AL
            BonusSquareType.BLOCKED -> if (highContrast) HC_BLOCKED_SQUARE_HEX else 0xFF262A30L
            BonusSquareType.NONE -> LIGHT_EMPTY_CELL_HEX
        }
        PALETTE_MONOCHROME -> when (type) {
            BonusSquareType.TRIPLE_WORD -> if (highContrast) 0xFF0A0A0AL else 0xFF141414L
            BonusSquareType.DOUBLE_WORD -> if (highContrast) 0xFF212121L else 0xFF2E2E2EL
            BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) 0xFF141414L else 0xFF1F1F1FL
            BonusSquareType.TRIPLE_LETTER -> if (highContrast) 0xFF333333L else 0xFF424242L
            BonusSquareType.DOUBLE_LETTER -> if (highContrast) 0xFF454545L else 0xFF545454L
            BonusSquareType.BLOCKED -> 0xFF0A0A0AL
            BonusSquareType.NONE -> LIGHT_EMPTY_CELL_HEX
        }
        else -> standardBonusHex(type, highContrast)
    }

    fun boardEmptyCellHex(
        boardThemeId: String = BOARD_THEME_WARM_IVORY,
        dark: Boolean = false,
        highContrast: Boolean = false,
        paletteId: String = PALETTE_STANDARD
    ): Long = when {
        paletteId == PALETTE_MONOCHROME && dark -> 0xFF1A1A1AL
        paletteId == PALETTE_MONOCHROME && !dark -> 0xFFF2F2F2L
        highContrast && dark -> HC_DARK_EMPTY_CELL_HEX
        highContrast && !dark -> HC_LIGHT_EMPTY_CELL_HEX
        else -> {
            val spec = boardThemeSpec(boardThemeId)
            if (dark) spec.emptyCellDark else spec.emptyCellLight
        }
    }

    fun boardGridLineHex(
        boardThemeId: String = BOARD_THEME_WARM_IVORY,
        dark: Boolean = false,
        highContrast: Boolean = false
    ): Long = when {
        highContrast && dark -> HC_DARK_GRID_LINE_HEX
        highContrast && !dark -> HC_LIGHT_GRID_LINE_HEX
        else -> {
            val spec = boardThemeSpec(boardThemeId)
            if (dark) spec.gridLineDark else spec.gridLineLight
        }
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
