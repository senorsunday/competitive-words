package com.competitivewords.app.ui

import android.content.res.Resources
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.model.*
import java.util.Locale
import kotlin.math.roundToInt

enum class VisualCueKind {
    TURN_READY,
    LOW_CLOCK,
    VALID_PLAY,
    ERROR_ALERT
}

/**
 * Formats a 0-based board coordinate into standard spreadsheet-style algebraic notation (e.g., H8).
 */
fun squareCoordinateLabel(coord: Coord): String = "${boardColumnLabel(coord.x)}${coord.y + 1}"

/**
 * Human-readable bonus square label suitable for TalkBack and spoken announcements.
 */
fun describeBonusType(bonus: BonusSquareType, mystery: Boolean = false): String {
    if (mystery && bonus != BonusSquareType.NONE && bonus != BonusSquareType.BLOCKED) {
        return "Mystery Bonus"
    }
    return when (bonus) {
        BonusSquareType.TRIPLE_WORD -> "Triple Word"
        BonusSquareType.DOUBLE_WORD -> "Double Word"
        BonusSquareType.QUADRUPLE_LETTER -> "Quadruple Letter"
        BonusSquareType.TRIPLE_LETTER -> "Triple Letter"
        BonusSquareType.DOUBLE_LETTER -> "Double Letter"
        BonusSquareType.BLOCKED -> "Blocked square"
        BonusSquareType.NONE -> ""
    }
}

/**
 * Produces a concise, unambiguous spoken & screen-reader description for a single board square,
 * including coordinate, bonus multiplier, start zone, locked or draft tile, and last-move status.
 */
fun describeBoardSquare(
    board: Board,
    draftMap: Map<Coord, DraftPlacement>,
    coord: Coord,
    isLastMove: Boolean = false,
    mysteryBonusSquares: Boolean = false
): String {
    val label = squareCoordinateLabel(coord)
    val bonus = board.bonusAt(coord)
    val parts = mutableListOf(label)

    if (bonus == BonusSquareType.BLOCKED) {
        parts += "Blocked square"
        return parts.joinToString(", ")
    }

    val draft = draftMap[coord]
    val placed = board.tileAt(coord)

    when {
        draft != null -> {
            val letter = (draft.assignedBlankSymbol ?: draft.tile.symbol).ifBlank { "Blank" }
            val blankTag = if (draft.tile.isBlank) " (blank)" else ""
            parts += "Draft tile $letter$blankTag, ${draft.tile.points} ${if (draft.tile.points == 1) "point" else "points"}"
        }
        placed != null -> {
            val letter = placed.tile.effectiveSymbol.ifBlank { "Blank" }
            val blankTag = if (placed.tile.isBlank) " (blank)" else ""
            parts += "Tile $letter$blankTag, ${placed.tile.points} ${if (placed.tile.points == 1) "point" else "points"}"
            if (isLastMove) {
                parts += "last play"
            }
        }
        else -> {
            val bonusDesc = describeBonusType(bonus, mystery = mysteryBonusSquares)
            if (bonusDesc.isNotEmpty()) parts += bonusDesc
            if (board.isEmpty() && board.startZone.contains(coord)) {
                parts += "Start square"
            }
            parts += "empty"
        }
    }

    return parts.joinToString(", ")
}

/**
 * Produces a spoken summary of the player's current tile rack.
 */
fun describeRack(rack: List<Tile>): String {
    if (rack.isEmpty()) return "Your rack is empty."
    val items = rack.joinToString(", ") { tile ->
        if (tile.isBlank) {
            "Blank, 0 points"
        } else {
            "${tile.symbol}, ${tile.points}"
        }
    }
    return "Your rack has ${rack.size} ${if (rack.size == 1) "tile" else "tiles"}: $items."
}

/**
 * Produces a concise spoken board & match summary for screen-reader and low-vision users.
 */
fun describeBoardSummary(match: MatchState, seatIndex: Int): String {
    val turnSeat = match.activePlayerSeat
    val scores = match.seats.joinToString(", ") { s ->
        val label = if (s.seatIndex == seatIndex) "You" else s.displayName
        "$label ${match.scores[s.seatIndex] ?: 0}"
    }
    val tileCount = match.board.placedTiles.size
    val bagCount = match.remainingBagCount
    val lastTurn = match.turnHistory.lastOrNull()
    val lastSummary = when (val act = lastTurn?.action) {
        is TurnAction.PlayWords -> {
            val actor = match.seats.firstOrNull { it.seatIndex == lastTurn.seatIndex }?.displayName ?: "Player"
            val words = lastTurn.formedWords.joinToString(" and ") { it.displayLabel() }.ifBlank { "a word" }
            val firstCoord = act.placements.firstOrNull()?.coord?.let { " at ${squareCoordinateLabel(it)}" }.orEmpty()
            " Last play: $actor played $words$firstCoord for ${lastTurn.scoreDelta} points."
        }
        is TurnAction.Pass -> " Last turn was a pass."
        is TurnAction.TileSwap -> " Last turn swapped ${act.tileIds.size} tiles."
        else -> ""
    }
    return "Turn ${match.turnNumber}. ${turnSeat.displayName} to play. Scores: $scores. $tileCount tiles on board, $bagCount in bag.$lastSummary"
}

/**
 * Resolves the preferred [Locale] for Android TextToSpeech based on the user's selected app language.
 */
fun ttsLocaleForAppLanguage(appLanguageCode: String, fallback: Locale = Locale.getDefault()): Locale {
    val code = appLanguageCode.trim().lowercase(Locale.ROOT)
    if (code.isEmpty()) return fallback
    return when (code) {
        "zh" -> Locale.SIMPLIFIED_CHINESE
        "yue" -> Locale.forLanguageTag("yue-HK")
        else -> Locale.forLanguageTag(code)
    }
}

/**
 * Applies the preferred language locale to [TextToSpeech], falling back gracefully if the voice pack
 * is unavailable on the device.
 */
fun applyTtsLocale(tts: TextToSpeech?, appLanguageCode: String, fallback: Locale = Locale.getDefault()) {
    val engine = tts ?: return
    val target = ttsLocaleForAppLanguage(appLanguageCode, fallback)
    val res = engine.setLanguage(target)
    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
        if (appLanguageCode.equals("yue", ignoreCase = true)) {
            val hk = engine.setLanguage(Locale.TRADITIONAL_CHINESE)
            if (hk != TextToSpeech.LANG_MISSING_DATA && hk != TextToSpeech.LANG_NOT_SUPPORTED) return
        }
        engine.setLanguage(fallback)
    }
}

/**
 * Reusable locale-aware TextToSpeech speaker hook shared across all game modes.
 */
@Composable
internal fun rememberLocalizedTtsSpeaker(
    enabled: Boolean,
    speechRate: Float,
    appLanguageCode: String
): (String) -> Unit {
    val context = LocalContext.current
    // Use the resolved app language (system default already applied), not the raw override.
    val effectiveLanguageCode = LocalAppLanguageCode.current.ifBlank { appLanguageCode }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ttsReady by remember { mutableStateOf(false) }

    DisposableEffect(context, enabled, effectiveLanguageCode) {
        if (!enabled) {
            ttsEngine?.stop()
            ttsEngine?.shutdown()
            ttsEngine = null
            ttsReady = false
            onDispose { }
        } else {
            var localTts: TextToSpeech? = null
            localTts = TextToSpeech(context.applicationContext) { status ->
                val ok = status == TextToSpeech.SUCCESS
                if (ok) {
                    applyTtsLocale(localTts, effectiveLanguageCode)
                }
                ttsReady = ok
            }
            ttsEngine = localTts
            onDispose {
                localTts.stop()
                localTts.shutdown()
                ttsEngine = null
                ttsReady = false
            }
        }
    }

    return remember(ttsEngine, ttsReady, speechRate) {
        { text: String ->
            if (ttsReady && text.isNotBlank()) {
                ttsEngine?.setSpeechRate(speechRate.coerceIn(0.5f, 1.75f))
                ttsEngine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cw_a11y_${System.nanoTime()}")
            }
        }
    }
}

/**
 * Localized bonus square description for TalkBack and TextToSpeech across all 14 app languages.
 */
fun describeBonusType(res: Resources, bonus: BonusSquareType, mystery: Boolean = false): String {
    if (mystery && bonus != BonusSquareType.NONE && bonus != BonusSquareType.BLOCKED) {
        return res.getString(R.string.a11y_tts_bonus_mystery)
    }
    return when (bonus) {
        BonusSquareType.TRIPLE_WORD -> res.getString(R.string.a11y_tts_bonus_tw)
        BonusSquareType.DOUBLE_WORD -> res.getString(R.string.a11y_tts_bonus_dw)
        BonusSquareType.QUADRUPLE_LETTER -> res.getString(R.string.a11y_tts_bonus_ql)
        BonusSquareType.TRIPLE_LETTER -> res.getString(R.string.a11y_tts_bonus_tl)
        BonusSquareType.DOUBLE_LETTER -> res.getString(R.string.a11y_tts_bonus_dl)
        BonusSquareType.BLOCKED -> res.getString(R.string.a11y_tts_blocked_square)
        BonusSquareType.NONE -> ""
    }
}

/**
 * Localized board square description for TalkBack and TextToSpeech across all 14 app languages.
 */
fun describeBoardSquare(
    res: Resources,
    board: Board,
    draftMap: Map<Coord, DraftPlacement>,
    coord: Coord,
    isLastMove: Boolean = false,
    mysteryBonusSquares: Boolean = false
): String {
    val label = squareCoordinateLabel(coord)
    val bonus = board.bonusAt(coord)
    val parts = mutableListOf(label)

    if (bonus == BonusSquareType.BLOCKED) {
        parts += res.getString(R.string.a11y_tts_blocked_square)
        return parts.joinToString(", ")
    }

    val draft = draftMap[coord]
    val placed = board.tileAt(coord)

    when {
        draft != null -> {
            val letter = (draft.assignedBlankSymbol ?: draft.tile.symbol).ifBlank { res.getString(R.string.a11y_tts_blank) }
            parts += if (draft.tile.isBlank) {
                res.getString(R.string.a11y_tts_draft_blank_tile, letter, draft.tile.points)
            } else {
                res.getString(R.string.a11y_tts_draft_tile, letter, draft.tile.points)
            }
        }
        placed != null -> {
            val letter = placed.tile.effectiveSymbol.ifBlank { res.getString(R.string.a11y_tts_blank) }
            parts += if (placed.tile.isBlank) {
                res.getString(R.string.a11y_tts_placed_blank_tile, letter, placed.tile.points)
            } else {
                res.getString(R.string.a11y_tts_placed_tile, letter, placed.tile.points)
            }
            if (isLastMove) {
                parts += res.getString(R.string.a11y_tts_last_play_tag)
            }
        }
        else -> {
            val bonusDesc = describeBonusType(res, bonus, mystery = mysteryBonusSquares)
            if (bonusDesc.isNotEmpty()) parts += bonusDesc
            if (board.isEmpty() && board.startZone.contains(coord)) {
                parts += res.getString(R.string.a11y_tts_start_square)
            }
            parts += res.getString(R.string.a11y_tts_empty_square)
        }
    }

    return parts.joinToString(", ")
}

/**
 * Localized spoken rack summary across all 14 app languages.
 */
fun describeRack(res: Resources, rack: List<Tile>): String {
    if (rack.isEmpty()) return res.getString(R.string.a11y_tts_rack_empty)
    val items = rack.joinToString(", ") { tile ->
        if (tile.isBlank) {
            res.getString(R.string.a11y_tts_rack_blank_item)
        } else {
            res.getString(R.string.a11y_tts_rack_tile_item, tile.symbol, tile.points)
        }
    }
    return res.getString(R.string.a11y_tts_rack_summary, rack.size, items)
}

/**
 * Localized spoken board & match summary across all 14 app languages.
 */
fun describeBoardSummary(res: Resources, match: MatchState, seatIndex: Int): String {
    val turnSeat = match.activePlayerSeat
    val youLabel = res.getString(R.string.a11y_tts_you_label)
    val scores = match.seats.joinToString(", ") { s ->
        val label = if (s.seatIndex == seatIndex) youLabel else s.displayName
        "$label ${match.scores[s.seatIndex] ?: 0}"
    }
    val tileCount = match.board.placedTiles.size
    val bagCount = match.remainingBagCount
    val base = res.getString(
        R.string.a11y_tts_board_summary,
        match.turnNumber,
        turnSeat.displayName,
        scores,
        tileCount,
        bagCount
    )
    val lastTurn = match.turnHistory.lastOrNull()
    val lastSummary = when (val act = lastTurn?.action) {
        is TurnAction.PlayWords -> {
            val actor = match.seats.firstOrNull { it.seatIndex == lastTurn.seatIndex }?.displayName ?: youLabel
            val words = lastTurn.formedWords.joinToString(" + ") { it.displayLabel() }.ifBlank { "?" }
            val coord = act.placements.firstOrNull()?.coord?.let { squareCoordinateLabel(it) }.orEmpty()
            " " + res.getString(R.string.a11y_tts_last_play_words, actor, words, coord, lastTurn.scoreDelta)
        }
        is TurnAction.Pass -> " " + res.getString(R.string.a11y_tts_last_play_pass)
        is TurnAction.TileSwap -> " " + res.getString(R.string.a11y_tts_last_play_swap, act.tileIds.size)
        else -> ""
    }
    return base + lastSummary
}

/**
 * Steps a board cursor by (dx, dy), honoring wrap-around board topologies or clamping to bounds.
 */
fun stepBoardCursor(board: Board, current: Coord?, dx: Int, dy: Int): Coord {
    val base = current ?: Coord(board.width / 2, board.height / 2)
    val rawX = base.x + dx
    val rawY = base.y + dy
    val nextX = if (board.topology.wrapHorizontal) {
        ((rawX % board.width) + board.width) % board.width
    } else {
        rawX.coerceIn(0, board.width - 1)
    }
    val nextY = if (board.topology.wrapVertical) {
        ((rawY % board.height) + board.height) % board.height
    } else {
        rawY.coerceIn(0, board.height - 1)
    }
    return Coord(nextX, nextY)
}

/**
 * Finds the next open anchor square in reading order (row-major) after [current].
 * - On an empty board, returns the center start square.
 * - On a populated board, cycles through empty, unblocked squares orthogonally adjacent
 *   to at least one already-placed tile.
 */
fun findNextAnchorSquare(board: Board, current: Coord?): Coord? {
    if (board.isEmpty()) {
        val center = Coord(board.width / 2, board.height / 2)
        if (board.startZone.contains(center) && !board.isBlocked(center)) return center
        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                val c = Coord(x, y)
                if (board.startZone.contains(c) && !board.isBlocked(c)) return c
            }
        }
        return center
    }

    val anchors = mutableListOf<Coord>()
    val placed = board.placedTiles
    for (y in 0 until board.height) {
        for (x in 0 until board.width) {
            val c = Coord(x, y)
            if (placed.containsKey(c) || board.isBlocked(c)) continue
            val neighbors = listOf(
                stepBoardCursor(board, c, -1, 0),
                stepBoardCursor(board, c, 1, 0),
                stepBoardCursor(board, c, 0, -1),
                stepBoardCursor(board, c, 0, 1)
            )
            if (neighbors.any { it != c && placed.containsKey(it) }) {
                anchors += c
            }
        }
    }
    if (anchors.isEmpty()) return null
    if (current == null) return anchors.first()
    val currentLinear = current.y * board.width + current.x
    return anchors.firstOrNull { it.y * board.width + it.x > currentLinear } ?: anchors.first()
}

/**
 * Applies the user's Solo Timer Multiplier accessibility setting (WCAG Timing Adjustable).
 * - `multiplier <= 0f`: Untimed / Practice mode (`MatchClockMode.NONE`).
 * - `multiplier > 0f`: scales per-turn and chess-clock totals proportionally.
 */
fun applySoloTimerMultiplier(clock: MatchClockConfig, multiplier: Float): MatchClockConfig {
    if (clock.mode == MatchClockMode.NONE) return clock
    if (multiplier <= 0.01f) {
        return clock.copy(mode = MatchClockMode.NONE)
    }
    val clamped = multiplier.coerceIn(1.0f, 3.0f)
    if (clamped == 1.0f) return clock
    return clock.copy(
        perTurnSeconds = (clock.perTurnSeconds * clamped).roundToInt().coerceAtLeast(15),
        chessTotalSeconds = (clock.chessTotalSeconds * clamped).roundToInt().coerceAtLeast(60)
    )
}

/**
 * Applies the user's Solo Timer Multiplier to Growing Board solo hard-mode decay timers.
 * Returns `0` when Untimed (`multiplier <= 0f`) to disable decay countdown pressure.
 */
fun applySoloDecaySeconds(baseSeconds: Int, multiplier: Float): Int {
    if (baseSeconds <= 0) return 0
    if (multiplier <= 0.01f) return 0
    return (baseSeconds * multiplier.coerceIn(1.0f, 3.0f)).roundToInt().coerceAtLeast(baseSeconds)
}

/**
 * Non-flashing, high-contrast visual sound & status cue pill for Deaf and Hard-of-Hearing players.
 */
@Composable
internal fun VisualAudioCueBanner(
    cueText: String,
    kind: VisualCueKind,
    highContrast: Boolean,
    modifier: Modifier = Modifier
) {
    val bgColor: Color = when (kind) {
        VisualCueKind.TURN_READY -> MaterialTheme.colorScheme.primaryContainer
        VisualCueKind.LOW_CLOCK -> BoardPalette.warningBadgeBg(highContrast)
        VisualCueKind.VALID_PLAY -> BoardPalette.validBadgeBg(highContrast)
        VisualCueKind.ERROR_ALERT -> BoardPalette.errorBadgeBg(highContrast)
    }
    val fgColor: Color = when (kind) {
        VisualCueKind.TURN_READY -> MaterialTheme.colorScheme.onPrimaryContainer
        VisualCueKind.LOW_CLOCK, VisualCueKind.VALID_PLAY, VisualCueKind.ERROR_ALERT -> Color.White
    }
    val icon = when (kind) {
        VisualCueKind.TURN_READY -> Icons.Default.Notifications
        VisualCueKind.LOW_CLOCK -> AppIcons.Timer
        VisualCueKind.VALID_PLAY -> Icons.Default.CheckCircle
        VisualCueKind.ERROR_ALERT -> AppIcons.ErrorOutline
    }
    val liveMode = if (kind == VisualCueKind.LOW_CLOCK || kind == VisualCueKind.ERROR_ALERT) {
        LiveRegionMode.Assertive
    } else {
        LiveRegionMode.Polite
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(if (highContrast) 2.dp else 1.dp, fgColor.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = liveMode }
            .testTag("visual_audio_cue_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = cueText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = fgColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * On-screen D-Pad & screen-reader board navigator for TalkBack, Switch Access, and low-vision players.
 * Provides >= 48dp (or 56dp in Large Touch Targets mode) directional controls, anchor jumping,
 * and one-tap spoken Read Rack / Read Board / Read Square announcements.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccessibleBoardNavigatorPanel(
    squareDescription: String,
    directionLabel: String,
    hasLastMove: Boolean,
    largeTouchTargets: Boolean,
    highContrast: Boolean,
    onStep: (dx: Int, dy: Int) -> Unit,
    onToggleDirection: () -> Unit,
    onJumpNextAnchor: () -> Unit,
    onJumpLastPlay: () -> Unit,
    onReadSquare: () -> Unit,
    onReadRack: () -> Unit,
    onReadBoardSummary: () -> Unit,
    modifier: Modifier = Modifier
) {
    val btnSize = if (largeTouchTargets) 56.dp else 48.dp
    val chipHeight = if (largeTouchTargets) 52.dp else 48.dp

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (highContrast) 2.dp else 1.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("accessible_board_navigator")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Live spoken/TalkBack square readout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = squareDescription,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("navigator_square_readout")
                )
            }

            // D-Pad + quick jump buttons
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalIconButton(
                    onClick = { onStep(-1, 0) },
                    modifier = Modifier
                        .size(btnSize)
                        .testTag("navigator_left_btn")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = tr(R.string.a11y_nav_move_left)
                    )
                }
                FilledTonalIconButton(
                    onClick = { onStep(0, -1) },
                    modifier = Modifier
                        .size(btnSize)
                        .testTag("navigator_up_btn")
                ) {
                    Icon(
                        AppIcons.ArrowUpward,
                        contentDescription = tr(R.string.a11y_nav_move_up)
                    )
                }
                FilledTonalIconButton(
                    onClick = { onStep(0, 1) },
                    modifier = Modifier
                        .size(btnSize)
                        .testTag("navigator_down_btn")
                ) {
                    Icon(
                        AppIcons.ArrowDownward,
                        contentDescription = tr(R.string.a11y_nav_move_down)
                    )
                }
                FilledTonalIconButton(
                    onClick = { onStep(1, 0) },
                    modifier = Modifier
                        .size(btnSize)
                        .testTag("navigator_right_btn")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = tr(R.string.a11y_nav_move_right)
                    )
                }

                OutlinedButton(
                    onClick = onToggleDirection,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = chipHeight)
                        .testTag("navigator_direction_btn")
                ) {
                    Text(directionLabel, style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = onJumpNextAnchor,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = chipHeight)
                        .testTag("navigator_next_anchor_btn")
                ) {
                    Text(tr(R.string.a11y_nav_next_anchor), style = MaterialTheme.typography.labelLarge)
                }

                if (hasLastMove) {
                    OutlinedButton(
                        onClick = onJumpLastPlay,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = chipHeight)
                            .testTag("navigator_last_play_btn")
                    ) {
                        Text(tr(R.string.a11y_nav_last_play), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Spoken readout chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val readRackDesc = tr(R.string.a11y_nav_read_rack)
                val readBoardDesc = tr(R.string.a11y_nav_read_board)
                val readSquareDesc = tr(R.string.a11y_nav_read_square)
                FilledTonalButton(
                    onClick = onReadRack,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = chipHeight)
                        .semantics { contentDescription = readRackDesc }
                        .testTag("navigator_read_rack_btn")
                ) {
                    Text(readRackDesc, style = MaterialTheme.typography.labelLarge)
                }
                FilledTonalButton(
                    onClick = onReadBoardSummary,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = chipHeight)
                        .semantics { contentDescription = readBoardDesc }
                        .testTag("navigator_read_board_btn")
                ) {
                    Text(readBoardDesc, style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = onReadSquare,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = chipHeight)
                        .semantics { contentDescription = readSquareDesc }
                        .testTag("navigator_read_square_btn")
                ) {
                    Text(readSquareDesc, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/**
 * Accessible Keyboard & Switch Access Shortcuts Guide dialog reachable from Match and Settings.
 */
@Composable
internal fun KeyboardShortcutsDialog(onDismiss: () -> Unit) {
    val shortcuts = listOf(
        tr(R.string.a11y_shortcut_arrows_key) to tr(R.string.a11y_shortcut_arrows_desc),
        tr(R.string.a11y_shortcut_type_key) to tr(R.string.a11y_shortcut_type_desc),
        tr(R.string.a11y_shortcut_space_key) to tr(R.string.a11y_shortcut_space_desc),
        tr(R.string.a11y_shortcut_enter_key) to tr(R.string.a11y_shortcut_enter_desc),
        tr(R.string.a11y_shortcut_backspace_key) to tr(R.string.a11y_shortcut_backspace_desc),
        tr(R.string.a11y_shortcut_esc_key) to tr(R.string.a11y_shortcut_esc_desc),
        tr(R.string.a11y_shortcut_anchor_key) to tr(R.string.a11y_shortcut_anchor_desc),
        tr(R.string.a11y_shortcut_last_play_key) to tr(R.string.a11y_shortcut_last_play_desc),
        tr(R.string.a11y_shortcut_read_rack_key) to tr(R.string.a11y_shortcut_read_rack_desc),
        tr(R.string.a11y_shortcut_read_board_key) to tr(R.string.a11y_shortcut_read_board_desc)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("keyboard_shortcuts_dialog"),
        title = {
            Text(
                tr(R.string.a11y_shortcuts_dialog_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    tr(R.string.a11y_shortcuts_dialog_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                shortcuts.forEach { (keyCombo, desc) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                keyCombo,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Text(
                            desc,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("keyboard_shortcuts_close_btn")
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

