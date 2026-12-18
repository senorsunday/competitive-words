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
    ): Long = BoardPaletteTokens.bonusHex(type, highContrast, palette.name)

    fun bonusColor(
        type: BonusSquareType,
        dark: Boolean,
        highContrast: Boolean = false,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY,
        palette: ColorVisionPalette = ColorVisionPalette.STANDARD
    ): Color = when (type) {
        BonusSquareType.NONE -> Color(
            BoardPaletteTokens.boardEmptyCellHex(
                boardThemeId = boardTheme.name,
                dark = dark,
                highContrast = highContrast,
                paletteId = palette.name
            )
        )
        else -> Color(bonusHex(type, highContrast, palette))
    }

    fun mysteryBonusColor(highContrast: Boolean = false): Color =
        Color(if (highContrast) HC_MYSTERY_BONUS_HEX else MYSTERY_BONUS_HEX)

    fun gridLineColor(
        dark: Boolean,
        highContrast: Boolean,
        boardTheme: BoardTheme = BoardTheme.CLASSIC_IVORY
    ): Color = Color(
        BoardPaletteTokens.boardGridLineHex(
            boardThemeId = boardTheme.name,
            dark = dark,
            highContrast = highContrast
        )
    )

    fun tileFaceHex(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Long =
        BoardPaletteTokens.tileThemeSpec(tileTheme.name).faceHex

    fun tileTextHex(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Long =
        BoardPaletteTokens.tileThemeSpec(tileTheme.name).textHex

    fun tileBorderHex(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Long =
        BoardPaletteTokens.tileThemeSpec(tileTheme.name).borderHex

    fun tileFaceColor(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Color = Color(tileFaceHex(tileTheme))

    fun tileTextColor(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Color = Color(tileTextHex(tileTheme))

    fun tileBorderColor(tileTheme: TileTheme = TileTheme.CLASSIC_IVORY): Color = Color(tileBorderHex(tileTheme))

    fun boardPreviewSwatch(boardTheme: BoardTheme): Pair<Color, Color> {
        val spec = BoardPaletteTokens.boardThemeSpec(boardTheme.name)
        return Color(spec.swatchPrimary) to Color(spec.swatchSecondary)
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

private fun com.competitivewords.core.ui.ColorSchemeTokens.toLightColorScheme() = lightColorScheme(
    primary = Color(primary),
    onPrimary = Color(onPrimary),
    primaryContainer = Color(primaryContainer),
    onPrimaryContainer = Color(onPrimaryContainer),
    secondary = Color(secondary),
    onSecondary = Color(onSecondary),
    secondaryContainer = Color(secondaryContainer),
    onSecondaryContainer = Color(onSecondaryContainer),
    tertiary = Color(tertiary),
    onTertiary = Color(onTertiary),
    error = Color(error),
    onError = Color(onError),
    background = Color(background),
    onBackground = Color(onSurface),
    surface = Color(surface),
    surfaceVariant = Color(surfaceVariant),
    onSurface = Color(onSurface),
    onSurfaceVariant = Color(onSurfaceVariant),
    outline = Color(outline),
    outlineVariant = Color(outlineVariant)
)

private fun com.competitivewords.core.ui.ColorSchemeTokens.toDarkColorScheme() = darkColorScheme(
    primary = Color(primary),
    onPrimary = Color(onPrimary),
    primaryContainer = Color(primaryContainer),
    onPrimaryContainer = Color(onPrimaryContainer),
    secondary = Color(secondary),
    onSecondary = Color(onSecondary),
    secondaryContainer = Color(secondaryContainer),
    onSecondaryContainer = Color(onSecondaryContainer),
    tertiary = Color(tertiary),
    onTertiary = Color(onTertiary),
    error = Color(error),
    onError = Color(onError),
    background = Color(background),
    onBackground = Color(onSurface),
    surface = Color(surface),
    surfaceVariant = Color(surfaceVariant),
    onSurface = Color(onSurface),
    onSurfaceVariant = Color(onSurfaceVariant),
    outline = Color(outline),
    outlineVariant = Color(outlineVariant)
)

private val LightColors = BoardPaletteTokens.LIGHT_SCHEME.toLightColorScheme()
private val DarkColors = BoardPaletteTokens.DARK_SCHEME.toDarkColorScheme()
private val HighContrastLightColors = BoardPaletteTokens.HC_LIGHT_SCHEME.toLightColorScheme()
private val HighContrastDarkColors = BoardPaletteTokens.HC_DARK_SCHEME.toDarkColorScheme()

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
