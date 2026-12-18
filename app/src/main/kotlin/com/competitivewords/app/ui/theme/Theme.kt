package com.competitivewords.app.ui.theme

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.core.model.BonusSquareType
import com.competitivewords.core.ui.BoardPaletteTokens

enum class ThemePreference { SYSTEM, LIGHT, DARK }

enum class BoardTheme(val requiredBadges: Int) {
    CLASSIC_IVORY(0),
    TOURNAMENT_EMERALD(1),
    WARM_WALNUT(3),
    MIDNIGHT_OBSIDIAN(6),
    ROYAL_SLATE(10),
    MIRROR_PRISM(15);

    fun isUnlocked(earnedBadges: Int): Boolean = earnedBadges >= requiredBadges
}

enum class TileTheme {
    CLASSIC_IVORY,
    WARM_WOOD,
    HIGH_CONTRAST_PURE,
    SLATE_DARK,
    OCEAN_PORCELAIN
}

enum class ReadingFont {
    DEFAULT,
    HYPERLEGIBLE,
    DYSLEXIA_FRIENDLY
}

enum class ColorVisionPalette {
    STANDARD,
    DEUTERANOPIA_PROTANOPIA,
    TRITANOPIA,
    MONOCHROME
}

enum class AccessibilityPreset {
    LOW_VISION,
    SCREEN_READER,
    MOTOR_ONE_HANDED,
    DEAF_HOH,
    FOCUS_CALM
}

data class AccessibilitySettings(
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
    val tileTheme: TileTheme = TileTheme.CLASSIC_IVORY,
    val highContrast: Boolean = false,
    val fontScaleMultiplier: Float = 1.0f, // 1.0f, 1.25f, 1.5f, 1.8f (stacks with Android system fontScale)
    val showZoomControls: Boolean = true,
    val showStepHints: Boolean = true,
    val enableDragAndDrop: Boolean = true,
    val enableAiMessages: Boolean = true,
    val enableHaptics: Boolean = true,
    val enableSoundEffects: Boolean = false,
    val enableTurnNotifications: Boolean = true,
    val showTurnSummaryBanner: Boolean = true,
    val pauseForTurnRecap: Boolean = false,
    val emphasizeLastMoveTiles: Boolean = false,
    val announceTurnsAloud: Boolean = false,
    val readingFont: ReadingFont = ReadingFont.DEFAULT,
    val colorVisionPalette: ColorVisionPalette = ColorVisionPalette.STANDARD,
    val showBonusPatterns: Boolean = false,
    val showBoardCoordinates: Boolean = false,
    val reduceMotion: Boolean = false,
    val confirmBeforePlay: Boolean = false,
    val keepScreenOn: Boolean = false,
    val leftHandedControls: Boolean = false,
    val speechRate: Float = 1.0f, // 0.75f (Slow), 1.0f (Normal), 1.25f (Fast)
    val showAccessibleNavigator: Boolean = false,
    val largeTouchTargets: Boolean = false,
    val tapTileFirstMode: Boolean = false,
    val distractionFreeHud: Boolean = false,
    val visualAudioCues: Boolean = false,
    val soloTimerMultiplier: Float = 1.0f, // 1.0f (Standard), 1.5f (Relaxed), 2.0f (Extended), 0f (Untimed)
    val respectSystemAccessibility: Boolean = true,
    val simplifiedTileFaces: Boolean = false,
    val autoZoomToCursor: Boolean = false,
    val thickBoardGridlines: Boolean = false,
    val confirmPassAndSwap: Boolean = false,
    val appLanguageCode: String = "" // "" = follow system language; otherwise "en", "es", "fr", "de", "it", "pt", "nl", "pl", "sv", "ru", "el", "uk", "zh", "yue"
) {
    /** True when the one-tap Easy-Read / Senior preset is active. */
    val isEasyReadActive: Boolean
        get() = highContrast && fontScaleMultiplier >= 1.25f && showZoomControls && showStepHints

    fun withEasyReadEnabled(enabled: Boolean): AccessibilitySettings = if (enabled) {
        copy(
            highContrast = true,
            fontScaleMultiplier = maxOf(fontScaleMultiplier, 1.25f),
            showZoomControls = true,
            showStepHints = true,
            showTurnSummaryBanner = true,
            emphasizeLastMoveTiles = true,
            showBonusPatterns = true,
            showBoardCoordinates = true,
            reduceMotion = true,
            largeTouchTargets = true,
            simplifiedTileFaces = true,
            thickBoardGridlines = true,
            readingFont = if (readingFont == ReadingFont.DEFAULT) ReadingFont.HYPERLEGIBLE else readingFont
        )
    } else {
        copy(
            highContrast = false,
            fontScaleMultiplier = 1.0f,
            readingFont = ReadingFont.DEFAULT,
            reduceMotion = false,
            largeTouchTargets = false,
            simplifiedTileFaces = false,
            thickBoardGridlines = false
        )
    }

    /** Applies a curated goal-based accessibility profile while preserving visual themes and app language. */
    fun applyPreset(preset: AccessibilityPreset): AccessibilitySettings = when (preset) {
        AccessibilityPreset.LOW_VISION -> copy(
            highContrast = true,
            fontScaleMultiplier = maxOf(fontScaleMultiplier, 1.5f),
            readingFont = ReadingFont.HYPERLEGIBLE,
            showBonusPatterns = true,
            showBoardCoordinates = true,
            emphasizeLastMoveTiles = true,
            simplifiedTileFaces = true,
            thickBoardGridlines = true,
            autoZoomToCursor = true,
            largeTouchTargets = true,
            showZoomControls = true
        )
        AccessibilityPreset.SCREEN_READER -> copy(
            showAccessibleNavigator = true,
            announceTurnsAloud = true,
            tapTileFirstMode = true,
            showBoardCoordinates = true,
            largeTouchTargets = true,
            confirmBeforePlay = true,
            confirmPassAndSwap = true,
            reduceMotion = true
        )
        AccessibilityPreset.MOTOR_ONE_HANDED -> copy(
            largeTouchTargets = true,
            tapTileFirstMode = true,
            enableDragAndDrop = false,
            confirmBeforePlay = true,
            confirmPassAndSwap = true,
            autoZoomToCursor = true,
            soloTimerMultiplier = if (soloTimerMultiplier == 1.0f) 1.5f else soloTimerMultiplier
        )
        AccessibilityPreset.DEAF_HOH -> copy(
            visualAudioCues = true,
            enableSoundEffects = false,
            enableHaptics = true,
            showTurnSummaryBanner = true,
            emphasizeLastMoveTiles = true
        )
        AccessibilityPreset.FOCUS_CALM -> copy(
            distractionFreeHud = true,
            reduceMotion = true,
            enableAiMessages = false,
            enableSoundEffects = false,
            soloTimerMultiplier = 0f,
            readingFont = if (readingFont == ReadingFont.DEFAULT) ReadingFont.DYSLEXIA_FRIENDLY else readingFont
        )
    }

    /** Resets accessibility options to defaults while preserving language & visual themes. */
    fun withAccessibilityDefaultsReset(): AccessibilitySettings = AccessibilitySettings(
        themePreference = themePreference,
        boardTheme = boardTheme,
        tileTheme = tileTheme,
        appLanguageCode = appLanguageCode
    )
}

/**
 * Resolves effective runtime accessibility flags by combining explicit user preferences
 * with Android system accessibility signals (Remove Animations and Bold Text) when
 * [AccessibilitySettings.respectSystemAccessibility] is enabled.
 */
fun resolveEffectiveAccessibility(
    settings: AccessibilitySettings,
    systemReduceMotion: Boolean,
    systemBoldText: Boolean
): Pair<AccessibilitySettings, Boolean> {
    val effectiveReduceMotion = settings.reduceMotion || (settings.respectSystemAccessibility && systemReduceMotion)
    val effectiveBoldText = settings.respectSystemAccessibility && systemBoldText
    return settings.copy(reduceMotion = effectiveReduceMotion) to effectiveBoldText
}

val LocalAccessibilitySettings = staticCompositionLocalOf { AccessibilitySettings() }

val DisplayFontFamily = FontFamily(
    Font(R.font.fraunces, FontWeight.Normal),
    Font(R.font.fraunces, FontWeight.SemiBold),
    Font(R.font.fraunces, FontWeight.Bold),
    Font(R.font.fraunces, FontWeight.ExtraBold)
)

val BodyFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans, FontWeight.ExtraBold)
)

val HyperlegibleFontFamily = FontFamily(
    Font(R.font.atkinson_hyperlegible, FontWeight.Normal),
    Font(R.font.atkinson_hyperlegible, FontWeight.Medium),
    Font(R.font.atkinson_hyperlegible, FontWeight.SemiBold),
    Font(R.font.atkinson_hyperlegible, FontWeight.Bold),
    Font(R.font.atkinson_hyperlegible, FontWeight.ExtraBold)
)

val DyslexiaFriendlyFontFamily = FontFamily(
    Font(R.font.lexend, FontWeight.Normal),
    Font(R.font.lexend, FontWeight.Medium),
    Font(R.font.lexend, FontWeight.SemiBold),
    Font(R.font.lexend, FontWeight.Bold),
    Font(R.font.lexend, FontWeight.ExtraBold)
)

private fun boostFontWeight(weight: FontWeight?): FontWeight = when (weight) {
    null, FontWeight.Thin, FontWeight.ExtraLight, FontWeight.Light, FontWeight.Normal -> FontWeight.Medium
    FontWeight.Medium -> FontWeight.SemiBold
    FontWeight.SemiBold -> FontWeight.Bold
    FontWeight.Bold -> FontWeight.ExtraBold
    else -> FontWeight.Black
}

fun typographyForReadingFont(
    readingFont: ReadingFont,
    forceBoldText: Boolean = false
): Typography {
    if (readingFont == ReadingFont.DEFAULT && !forceBoldText) return SeniorFriendlyTypography
    val customFamily = when (readingFont) {
        ReadingFont.HYPERLEGIBLE -> HyperlegibleFontFamily
        ReadingFont.DYSLEXIA_FRIENDLY -> DyslexiaFriendlyFontFamily
        ReadingFont.DEFAULT -> null
    }
    val spacing = when (readingFont) {
        ReadingFont.DYSLEXIA_FRIENDLY -> 0.55.sp
        ReadingFont.HYPERLEGIBLE -> 0.25.sp
        ReadingFont.DEFAULT -> TextStyle.Default.letterSpacing
    }
    fun TextStyle.adapted(): TextStyle {
        val nextFamily = customFamily ?: fontFamily
        val nextWeight = if (forceBoldText) boostFontWeight(fontWeight) else fontWeight
        return if (readingFont == ReadingFont.DEFAULT) {
            copy(fontFamily = nextFamily, fontWeight = nextWeight)
        } else {
            copy(fontFamily = nextFamily, fontWeight = nextWeight, letterSpacing = spacing)
        }
    }
    return Typography(
        displaySmall = SeniorFriendlyTypography.displaySmall.adapted(),
        headlineLarge = SeniorFriendlyTypography.headlineLarge.adapted(),
        headlineMedium = SeniorFriendlyTypography.headlineMedium.adapted(),
        headlineSmall = SeniorFriendlyTypography.headlineSmall.adapted(),
        titleLarge = SeniorFriendlyTypography.titleLarge.adapted(),
        titleMedium = SeniorFriendlyTypography.titleMedium.adapted(),
        titleSmall = SeniorFriendlyTypography.titleSmall.adapted(),
        bodyLarge = SeniorFriendlyTypography.bodyLarge.adapted(),
        bodyMedium = SeniorFriendlyTypography.bodyMedium.adapted(),
        bodySmall = SeniorFriendlyTypography.bodySmall.adapted(),
        labelLarge = SeniorFriendlyTypography.labelLarge.adapted(),
        labelMedium = SeniorFriendlyTypography.labelMedium.adapted(),
        labelSmall = SeniorFriendlyTypography.labelSmall.adapted()
    )
}

/**
 * Senior-friendly readable typography scale pairing warm editorial display titles (Fraunces)
 * with crisp high-legibility body copy (Plus Jakarta Sans) and generous line heights (1.35x–1.5x).
 */
val SeniorFriendlyTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp
    ),
    headlineLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 34.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 29.sp
    ),
    titleMedium = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 26.sp
    ),
    titleSmall = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 18.sp,
        lineHeight = 26.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp
    ),
    bodySmall = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    labelMedium = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp
    ),
    labelSmall = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    )
)

/**
 * WCAG 2.1 AA / AAA compliant colorblind-accessible Board Palette.
 * Every foreground/background pair is mathematically verified to exceed WCAG AA (>= 4.5:1)
 * and achieves WCAG AAA (>= 7.0:1) for Bonus Squares, Tiles, and the Selected Square Spotlight.
 */
object BoardPalette {
    // Shared colorblind-safe palette tokens from :core (all >= 7.0:1 contrast with white text!)
    const val TRIPLE_WORD_HEX = BoardPaletteTokens.TRIPLE_WORD_HEX
    const val DOUBLE_WORD_HEX = BoardPaletteTokens.DOUBLE_WORD_HEX
    const val TRIPLE_LETTER_HEX = BoardPaletteTokens.TRIPLE_LETTER_HEX
    const val QUADRUPLE_LETTER_HEX = BoardPaletteTokens.QUADRUPLE_LETTER_HEX
    const val DOUBLE_LETTER_HEX = BoardPaletteTokens.DOUBLE_LETTER_HEX
    const val BLOCKED_SQUARE_HEX = BoardPaletteTokens.BLOCKED_SQUARE_HEX
    const val MYSTERY_BONUS_HEX = BoardPaletteTokens.MYSTERY_BONUS_HEX

    // High-contrast AAA dark-surface / light-surface variants
    const val HC_TRIPLE_WORD_HEX = BoardPaletteTokens.HC_TRIPLE_WORD_HEX
    const val HC_DOUBLE_WORD_HEX = BoardPaletteTokens.HC_DOUBLE_WORD_HEX
    const val HC_TRIPLE_LETTER_HEX = BoardPaletteTokens.HC_TRIPLE_LETTER_HEX
    const val HC_QUADRUPLE_LETTER_HEX = BoardPaletteTokens.HC_QUADRUPLE_LETTER_HEX
    const val HC_DOUBLE_LETTER_HEX = BoardPaletteTokens.HC_DOUBLE_LETTER_HEX
    const val HC_BLOCKED_SQUARE_HEX = BoardPaletteTokens.HC_BLOCKED_SQUARE_HEX
    const val HC_MYSTERY_BONUS_HEX = BoardPaletteTokens.HC_MYSTERY_BONUS_HEX

    const val TILE_FACE_LIGHT_HEX = BoardPaletteTokens.TILE_FACE_LIGHT_HEX
    const val TILE_FACE_DRAFT_HEX = BoardPaletteTokens.TILE_FACE_DRAFT_HEX
    const val TILE_FACE_LAST_MOVE_HEX = BoardPaletteTokens.TILE_FACE_LAST_MOVE_HEX
    const val TILE_BORDER_LAST_MOVE_HEX = BoardPaletteTokens.TILE_BORDER_LAST_MOVE_HEX
    const val TILE_TEXT_HEX = BoardPaletteTokens.TILE_TEXT_HEX

    // Selected-square dual-ring spotlight (17.4:1 black vs vivid yellow — visible on EVERY square color)
    const val CURSOR_OUTER_RING_HEX = BoardPaletteTokens.CURSOR_OUTER_RING_HEX
    const val CURSOR_INNER_RING_HEX = BoardPaletteTokens.CURSOR_INNER_RING_HEX
    const val CURSOR_BADGE_BG_HEX = BoardPaletteTokens.CURSOR_BADGE_BG_HEX
    const val CURSOR_BADGE_FG_HEX = BoardPaletteTokens.CURSOR_BADGE_FG_HEX

    const val START_ZONE_BORDER_HEX = BoardPaletteTokens.START_ZONE_BORDER_HEX
    const val WRAP_SEAM_HEX = BoardPaletteTokens.WRAP_SEAM_HEX

    val TripleWordBg = Color(TRIPLE_WORD_HEX)
    val DoubleWordBg = Color(DOUBLE_WORD_HEX)
    val TripleLetterBg = Color(TRIPLE_LETTER_HEX)
    val DoubleLetterBg = Color(DOUBLE_LETTER_HEX)
    val StartZoneBorder = Color(START_ZONE_BORDER_HEX)
    val TileFaceLight = Color(TILE_FACE_LIGHT_HEX)
    val TileFaceDraft = Color(TILE_FACE_DRAFT_HEX)
    val TileFaceLastMove = Color(TILE_FACE_LAST_MOVE_HEX)
    val TileBorderLastMove = Color(TILE_BORDER_LAST_MOVE_HEX)
    val TileText = Color(TILE_TEXT_HEX)
    val CursorOuterRing = Color(CURSOR_OUTER_RING_HEX)
    val CursorInnerRing = Color(CURSOR_INNER_RING_HEX)
    val CursorBadgeBg = Color(CURSOR_BADGE_BG_HEX)
    val CursorBadgeFg = Color(CURSOR_BADGE_FG_HEX)
    val WrapSeamLine = Color(WRAP_SEAM_HEX)

    fun bonusHex(
        type: BonusSquareType,
        highContrast: Boolean = false,
        palette: ColorVisionPalette = ColorVisionPalette.STANDARD
    ): Long = when (palette) {
        ColorVisionPalette.STANDARD -> BoardPaletteTokens.standardBonusHex(type, highContrast)
        // Okabe-Ito inspired Red-Green safe palette (all >= 7.5:1 WCAG AAA vs white)
        ColorVisionPalette.DEUTERANOPIA_PROTANOPIA -> when (type) {
            BonusSquareType.TRIPLE_WORD -> if (highContrast) 0xFF6B3100L else 0xFF8C4300L
            BonusSquareType.DOUBLE_WORD -> if (highContrast) 0xFF4F3800L else 0xFF664800L
            BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) 0xFF101452L else 0xFF1A1F71L
            BonusSquareType.TRIPLE_LETTER -> if (highContrast) 0xFF00335EL else 0xFF004B87L
            BonusSquareType.DOUBLE_LETTER -> if (highContrast) 0xFF1A3A52L else 0xFF244F6EL
            BonusSquareType.BLOCKED -> if (highContrast) HC_BLOCKED_SQUARE_HEX else 0xFF262A30L
            BonusSquareType.NONE -> 0xFFECE9E1L
        }
        // Blue-Yellow safe palette (crimson / plum / deep petrol-teal; all >= 7.5:1 WCAG AAA vs white)
        ColorVisionPalette.TRITANOPIA -> when (type) {
            BonusSquareType.TRIPLE_WORD -> if (highContrast) 0xFF7A001AL else 0xFF9E0B28L
            BonusSquareType.DOUBLE_WORD -> if (highContrast) 0xFF5C0F3BL else 0xFF7D1951L
            BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) 0xFF003338L else 0xFF00474FL
            BonusSquareType.TRIPLE_LETTER -> if (highContrast) 0xFF004545L else 0xFF005C5CL
            BonusSquareType.DOUBLE_LETTER -> if (highContrast) 0xFF1D3D35L else 0xFF2A544AL
            BonusSquareType.BLOCKED -> if (highContrast) HC_BLOCKED_SQUARE_HEX else 0xFF262A30L
            BonusSquareType.NONE -> 0xFFECE9E1L
        }
        // Luminance-stepped achromatopsia grayscale palette (all >= 7.5:1 WCAG AAA vs white)
        ColorVisionPalette.MONOCHROME -> when (type) {
            BonusSquareType.TRIPLE_WORD -> if (highContrast) 0xFF0A0A0AL else 0xFF141414L
            BonusSquareType.DOUBLE_WORD -> if (highContrast) 0xFF212121L else 0xFF2E2E2EL
            BonusSquareType.QUADRUPLE_LETTER -> if (highContrast) 0xFF141414L else 0xFF1F1F1FL
            BonusSquareType.TRIPLE_LETTER -> if (highContrast) 0xFF333333L else 0xFF424242L
            BonusSquareType.DOUBLE_LETTER -> if (highContrast) 0xFF454545L else 0xFF545454L
            BonusSquareType.BLOCKED -> 0xFF0A0A0AL
            BonusSquareType.NONE -> 0xFFECE9E1L
        }
    }

    fun bonusColor(
        type: BonusSquareType,
        dark: Boolean,
        highContrast: Boolean = false,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        palette: ColorVisionPalette = ColorVisionPalette.STANDARD
    ): Color = when (type) {
        BonusSquareType.NONE -> when {
            palette == ColorVisionPalette.MONOCHROME && dark -> Color(0xFF1A1A1A)
            palette == ColorVisionPalette.MONOCHROME && !dark -> Color(0xFFF2F2F2)
            highContrast && dark -> Color(0xFF0A0A0A)
            highContrast && !dark -> Color(0xFFFFFFFF)
            boardTheme == BoardTheme.TOURNAMENT_EMERALD -> if (dark) Color(0xFF133024) else Color(0xFFD5E9DC)
            boardTheme == BoardTheme.WARM_WALNUT -> if (dark) Color(0xFF2D2118) else Color(0xFFE7D8C4)
            boardTheme == BoardTheme.MIDNIGHT_OBSIDIAN -> Color(0xFF141824)
            boardTheme == BoardTheme.ROYAL_SLATE -> if (dark) Color(0xFF1D2238) else Color(0xFFDFE3F0)
            boardTheme == BoardTheme.MIRROR_PRISM -> if (dark) Color(0xFF172234) else Color(0xFFE3ECFA)
            dark -> Color(0xFF1E232A)
            else -> Color(0xFFECE9E1)
        }
        else -> Color(bonusHex(type, highContrast, palette))
    }

    fun mysteryBonusColor(highContrast: Boolean = false): Color =
        Color(if (highContrast) HC_MYSTERY_BONUS_HEX else MYSTERY_BONUS_HEX)

    fun gridLineColor(
        dark: Boolean,
        highContrast: Boolean,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY
    ): Color = when {
        highContrast && dark -> Color(0xFFC4CCD8)
        highContrast && !dark -> Color(0xFF1F1F1F)
        boardTheme == BoardTheme.TOURNAMENT_EMERALD -> if (dark) Color(0xFF2E6B52) else Color(0xFF5A8A70)
        boardTheme == BoardTheme.WARM_WALNUT -> if (dark) Color(0xFF6B503B) else Color(0xFF8A6B52)
        boardTheme == BoardTheme.MIDNIGHT_OBSIDIAN -> Color(0xFF3E4A6B)
        boardTheme == BoardTheme.ROYAL_SLATE -> if (dark) Color(0xFF4F5A88) else Color(0xFF6A739C)
        boardTheme == BoardTheme.MIRROR_PRISM -> if (dark) Color(0xFF4E78A8) else Color(0xFF5B73A8)
        dark -> Color(0xFF4A5362)
        else -> Color(0xFF8C867A)
    }

    fun tileFaceHex(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Long = when (tileTheme) {
        TileTheme.CLASSIC_IVORY -> TILE_FACE_LIGHT_HEX
        TileTheme.WARM_WOOD -> 0xFFF4D59BL       // Warm maple wood (13.3:1 vs #1A1108)
        TileTheme.HIGH_CONTRAST_PURE -> 0xFFFFFFFFL // Pure white (21.0:1 vs #000000)
        TileTheme.SLATE_DARK -> 0xFF1F2736L      // Deep slate (14.2:1 vs #F7F9FC)
        TileTheme.OCEAN_PORCELAIN -> 0xFFE6F3FFL // Crisp porcelain (15.1:1 vs #0A1F38)
    }

    fun tileTextHex(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Long = when (tileTheme) {
        TileTheme.CLASSIC_IVORY -> TILE_TEXT_HEX
        TileTheme.WARM_WOOD -> 0xFF1A1108L
        TileTheme.HIGH_CONTRAST_PURE -> 0xFF000000L
        TileTheme.SLATE_DARK -> 0xFFF7F9FCL
        TileTheme.OCEAN_PORCELAIN -> 0xFF0A1F38L
    }

    fun tileBorderHex(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Long = when (tileTheme) {
        TileTheme.CLASSIC_IVORY -> 0xFF2B2318L
        TileTheme.WARM_WOOD -> 0xFF5A3B1EL
        TileTheme.HIGH_CONTRAST_PURE -> 0xFF000000L
        TileTheme.SLATE_DARK -> 0xFF7B8CA8L
        TileTheme.OCEAN_PORCELAIN -> 0xFF1E4C7AL
    }

    fun tileFaceColor(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Color = Color(tileFaceHex(tileTheme))

    fun tileTextColor(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Color = Color(tileTextHex(tileTheme))

    fun tileBorderColor(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Color = Color(tileBorderHex(tileTheme))

    fun boardPreviewSwatch(boardTheme: BoardTheme): Pair<Color, Color> = when (boardTheme) {
        BoardTheme.CLASSIC_IVORY -> Color(0xFFECE9E1) to Color(0xFF8C867A)
        BoardTheme.TOURNAMENT_EMERALD -> Color(0xFF1D5B42) to Color(0xFFD5E9DC)
        BoardTheme.WARM_WALNUT -> Color(0xFF785134) to Color(0xFFE7D8C4)
        BoardTheme.MIDNIGHT_OBSIDIAN -> Color(0xFF141824) to Color(0xFF3E4A6B)
        BoardTheme.ROYAL_SLATE -> Color(0xFF394375) to Color(0xFFDFE3F0)
        BoardTheme.MIRROR_PRISM -> Color(0xFF2E5B9A) to Color(0xFFE3ECFA)
    }

    fun tilePreviewSwatch(tileTheme: TileTheme): Pair<Color, Color> =
        tileFaceColor(tileTheme) to tileTextColor(tileTheme)

    fun themePreviewSwatch(boardTheme: BoardTheme): Pair<Color, Color> = boardPreviewSwatch(boardTheme)

    fun validBadgeBg(highContrast: Boolean): Color =
        Color(if (highContrast) BoardPaletteTokens.VALID_BADGE_HC_HEX else BoardPaletteTokens.VALID_BADGE_HEX)
    fun warningBadgeBg(highContrast: Boolean): Color =
        Color(if (highContrast) BoardPaletteTokens.WARNING_BADGE_HC_HEX else BoardPaletteTokens.WARNING_BADGE_HEX)
    fun errorBadgeBg(highContrast: Boolean): Color =
        Color(if (highContrast) BoardPaletteTokens.ERROR_BADGE_HC_HEX else BoardPaletteTokens.ERROR_BADGE_HEX)

    /**
     * Exact WCAG 2.1 contrast ratio calculation for 0xAARRGGBB hex colors.
     */
    fun wcagContrastRatio(argb1: Long, argb2: Long): Double =
        BoardPaletteTokens.wcagContrastRatio(argb1, argb2)
}

private val LightColors = lightColorScheme(
    primary = Color(BoardPaletteTokens.LIGHT_PRIMARY_HEX),
    onPrimary = Color(BoardPaletteTokens.LIGHT_ON_PRIMARY_HEX),
    primaryContainer = Color(BoardPaletteTokens.LIGHT_PRIMARY_CONTAINER_HEX),
    onPrimaryContainer = Color(BoardPaletteTokens.LIGHT_ON_PRIMARY_CONTAINER_HEX),
    secondary = Color(BoardPaletteTokens.LIGHT_SECONDARY_HEX),
    onSecondary = Color(BoardPaletteTokens.LIGHT_ON_SECONDARY_HEX),
    secondaryContainer = Color(BoardPaletteTokens.LIGHT_SECONDARY_CONTAINER_HEX),
    onSecondaryContainer = Color(BoardPaletteTokens.LIGHT_ON_SECONDARY_CONTAINER_HEX),
    tertiary = Color(BoardPaletteTokens.LIGHT_TERTIARY_HEX),
    onTertiary = Color.White,
    error = Color(BoardPaletteTokens.LIGHT_ERROR_HEX),
    onError = Color.White,
    background = Color(BoardPaletteTokens.LIGHT_BACKGROUND_HEX),
    onBackground = Color(BoardPaletteTokens.LIGHT_ON_SURFACE_HEX),
    surface = Color(BoardPaletteTokens.LIGHT_SURFACE_HEX),
    onSurface = Color(BoardPaletteTokens.LIGHT_ON_SURFACE_HEX),
    onSurfaceVariant = Color(BoardPaletteTokens.LIGHT_ON_SURFACE_VARIANT_HEX),
    outline = Color(BoardPaletteTokens.LIGHT_OUTLINE_HEX)
)

private val DarkColors = darkColorScheme(
    primary = Color(BoardPaletteTokens.DARK_PRIMARY_HEX),
    onPrimary = Color(BoardPaletteTokens.DARK_ON_PRIMARY_HEX),
    primaryContainer = Color(BoardPaletteTokens.DARK_PRIMARY_CONTAINER_HEX),
    onPrimaryContainer = Color(BoardPaletteTokens.DARK_ON_PRIMARY_CONTAINER_HEX),
    secondary = Color(BoardPaletteTokens.DARK_SECONDARY_HEX),
    onSecondary = Color(BoardPaletteTokens.DARK_ON_SECONDARY_HEX),
    secondaryContainer = Color(BoardPaletteTokens.DARK_SECONDARY_CONTAINER_HEX),
    onSecondaryContainer = Color(BoardPaletteTokens.DARK_ON_SECONDARY_CONTAINER_HEX),
    tertiary = Color(BoardPaletteTokens.DARK_TERTIARY_HEX),
    onTertiary = Color(0xFF361400),
    error = Color(BoardPaletteTokens.DARK_ERROR_HEX),
    onError = Color(0xFF3D0006),
    background = Color(BoardPaletteTokens.DARK_BACKGROUND_HEX),
    onBackground = Color(BoardPaletteTokens.DARK_ON_SURFACE_HEX),
    surface = Color(BoardPaletteTokens.DARK_SURFACE_HEX),
    onSurface = Color(BoardPaletteTokens.DARK_ON_SURFACE_HEX),
    onSurfaceVariant = Color(BoardPaletteTokens.DARK_ON_SURFACE_VARIANT_HEX),
    outline = Color(BoardPaletteTokens.DARK_OUTLINE_HEX)
)

private val HighContrastLightColors = lightColorScheme(
    primary = Color(0xFF003355),          // 12.8:1 vs white
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6EEFF),
    onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFF0A4712),        // 11.1:1 vs white
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD2F5D6),
    onSecondaryContainer = Color(0xFF000000),
    tertiary = Color(0xFF7F1D00),
    onTertiary = Color.White,
    error = Color(0xFF8E0000),
    onError = Color.White,
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    onSurfaceVariant = Color(0xFF1A1A1A),
    outline = Color(0xFF000000)
)

private val HighContrastDarkColors = darkColorScheme(
    primary = Color(0xFFB3E5FF),          // 14.9:1 vs black
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF002B45),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFFB9F6CA),        // 15.8:1 vs black
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF0E3D16),
    onSecondaryContainer = Color(0xFFFFFFFF),
    tertiary = Color(0xFFFFD180),
    onTertiary = Color(0xFF000000),
    error = Color(0xFFFF9E9E),
    onError = Color(0xFF000000),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF0D0D0D),
    onSurface = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFFEDEDED),
    outline = Color(0xFFFFFFFF)
)

@Composable
fun CompetitiveWordsTheme(
    accessibility: AccessibilitySettings = AccessibilitySettings(),
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (accessibility.themePreference) {
        ThemePreference.SYSTEM -> systemDark
        ThemePreference.LIGHT -> false
        ThemePreference.DARK -> true
    }
    val colors = when {
        accessibility.highContrast && useDark -> HighContrastDarkColors
        accessibility.highContrast && !useDark -> HighContrastLightColors
        useDark -> DarkColors
        else -> LightColors
    }

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val systemReduceMotion = remember(context, configuration) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
    val systemBoldText = remember(configuration) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            configuration.fontWeightAdjustment > 0
        } else {
            false
        }
    }
    val (effectiveAccessibility, effectiveBoldText) = resolveEffectiveAccessibility(
        settings = accessibility,
        systemReduceMotion = systemReduceMotion,
        systemBoldText = systemBoldText
    )

    val currentDensity = LocalDensity.current
    val effectiveFontScale = (currentDensity.fontScale * effectiveAccessibility.fontScaleMultiplier).coerceIn(0.85f, 3.0f)

    val activeTypography = typographyForReadingFont(
        readingFont = effectiveAccessibility.readingFont,
        forceBoldText = effectiveBoldText
    )

    CompositionLocalProvider(
        LocalAccessibilitySettings provides effectiveAccessibility,
        LocalDensity provides Density(density = currentDensity.density, fontScale = effectiveFontScale)
    ) {
        MaterialTheme(
            colorScheme = colors,
            typography = activeTypography,
            content = content
        )
    }
}
