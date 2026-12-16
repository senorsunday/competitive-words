package com.competitivewords.app.ui

import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.engine.ClearBagSolitaireEngine
import com.competitivewords.core.engine.DailyBoardClearEngine
import com.competitivewords.core.engine.DailyBridgeEngine
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.SpeedBlitzEngine
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay

/**
 * Shared tactile board canvas used across solo challenges and special modes.
 * Supports draft placements, Daily Bridge north/south anchors, Board Clear peel selection,
 * Territory owner tints, Bomb countdown badges, and King of the Hill Crown Zones.
 */
@Composable
fun InteractiveMiniBoardCanvas(
    board: Board,
    drafts: List<DraftPlacement> = emptyList(),
    onTapCell: (Coord) -> Unit,
    modifier: Modifier = Modifier,
    northAnchorCoords: Set<Coord> = emptySet(),
    southAnchorCoords: Set<Coord> = emptySet(),
    peelSelectedCoords: Set<Coord> = emptySet(),
    territoryOwnerByCoord: Map<Coord, Int> = emptyMap(),
    bombsByCoord: Map<Coord, Int> = emptyMap(),
    crownZoneCoords: Set<Coord> = emptySet(),
    crownCenter: Coord? = null,
    isDark: Boolean = false
) {
    val a11y = LocalAccessibilitySettings.current
    val draftMap = remember(drafts) { drafts.associateBy { it.coord } }
    val bgEmpty = BoardPalette.bonusColor(BonusSquareType.NONE, isDark, a11y.highContrast, a11y.boardTheme, a11y.colorVisionPalette)
    val gridLine = BoardPalette.gridLineColor(isDark, a11y.highContrast || a11y.thickBoardGridlines, a11y.boardTheme)
    val gridStrokePx = if (a11y.thickBoardGridlines) 2.8f else if (a11y.highContrast) 1.8f else 1f
    val tileFill = BoardPalette.tileFaceColor(a11y.tileTheme)
    val tileBorderDefault = BoardPalette.tileBorderColor(a11y.tileTheme)
    val draftFill = BoardPalette.TileFaceDraft
    val draftBorder = Color(0xFF1D4ED8)
    val tileTextArgb = BoardPalette.tileTextColor(a11y.tileTheme).toArgb()
    val ptsTextArgb = tileTextArgb
    val territoryColors = remember {
        listOf(
            Color(0xFF10B981), // Seat 0 Emerald
            Color(0xFFEF4444), // Seat 1 Coral Red
            Color(0xFF6366F1), // Seat 2 Indigo
            Color(0xFFF59E0B)  // Seat 3 Amber
        )
    }

    val letterPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = tileTextArgb
        }
    }
    val ptsPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = ptsTextArgb
        }
    }
    val bonusPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            color = 0xFFFFFFFF.toInt()
        }
    }

    // The gesture coroutine outlives recompositions; read the latest callback when a tap lands.
    val currentOnTapCell by rememberUpdatedState(onTapCell)

    // Keyboard and screen-reader access: a cursor square that arrow keys or accessibility actions
    // move, and Enter, Space or the activate action taps, exactly as a pointer tap would.
    var cursor by remember(board.width, board.height) {
        mutableStateOf(board.startZone.squares().firstOrNull() ?: Coord(board.width / 2, board.height / 2))
    }
    var hasFocus by remember { mutableStateOf(false) }
    fun moveCursor(dx: Int, dy: Int): Boolean {
        val next = Coord((cursor.x + dx).coerceIn(0, board.width - 1), (cursor.y + dy).coerceIn(0, board.height - 1))
        if (next == cursor) return false
        cursor = next
        return true
    }
    val cursorContent = draftMap[cursor]?.let { (it.assignedBlankSymbol ?: it.tile.effectiveSymbol).ifEmpty { "?" } }
        ?: board.placedTiles[cursor]?.tile?.effectiveSymbol
        ?: stringResource(R.string.a11y_tts_empty_square)
    val cursorDescription = stringResource(R.string.inspect_row_col, cursor.y + 1, cursor.x + 1) + ": " + cursorContent
    val moveLeftLabel = stringResource(R.string.a11y_nav_move_left)
    val moveRightLabel = stringResource(R.string.a11y_nav_move_right)
    val moveUpLabel = stringResource(R.string.a11y_nav_move_up)
    val moveDownLabel = stringResource(R.string.a11y_nav_move_down)
    val activateLabel = stringResource(R.string.mini_board_a11y_activate)
    val cursorOutline = MaterialTheme.colorScheme.primary
    Canvas(
        modifier = modifier
            .aspectRatio(board.width.toFloat() / board.height.coerceAtLeast(1).toFloat())
            .semantics {
                contentDescription = cursorDescription
                customActions = listOf(
                    CustomAccessibilityAction(activateLabel) { currentOnTapCell(cursor); true },
                    CustomAccessibilityAction(moveLeftLabel) { moveCursor(-1, 0) },
                    CustomAccessibilityAction(moveRightLabel) { moveCursor(1, 0) },
                    CustomAccessibilityAction(moveUpLabel) { moveCursor(0, -1) },
                    CustomAccessibilityAction(moveDownLabel) { moveCursor(0, 1) }
                )
            }
            .onFocusChanged { hasFocus = it.isFocused }
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.DirectionLeft -> moveCursor(-1, 0)
                    Key.DirectionRight -> moveCursor(1, 0)
                    Key.DirectionUp -> moveCursor(0, -1)
                    Key.DirectionDown -> moveCursor(0, 1)
                    Key.Enter, Key.NumPadEnter, Key.Spacebar -> { currentOnTapCell(cursor); true }
                    else -> false
                }
            }
            .focusable()
            .pointerInput(board.width, board.height) {
                detectTapGestures { offset ->
                    val cellW = size.width.toFloat() / board.width
                    val cellH = size.height.toFloat() / board.height
                    val x = (offset.x / cellW).toInt().coerceIn(0, board.width - 1)
                    val y = (offset.y / cellH).toInt().coerceIn(0, board.height - 1)
                    currentOnTapCell(Coord(x, y))
                }
            }
    ) {
        val cell = minOf(size.width / board.width, size.height / board.height)
        val ox = (size.width - cell * board.width) / 2f
        val oy = (size.height - cell * board.height) / 2f

        letterPaint.textSize = (cell * if (a11y.simplifiedTileFaces) 0.64f else 0.54f).coerceIn(10f, 36f)
        ptsPaint.textSize = (cell * 0.24f).coerceIn(7f, 13f)
        bonusPaint.textSize = (cell * 0.30f).coerceIn(8f, 16f)
        val letterFm = letterPaint.fontMetrics
        val bonusFm = bonusPaint.fontMetrics

        for (y in 0 until board.height) {
            for (x in 0 until board.width) {
                val c = Coord(x, y)
                val left = ox + x * cell
                val top = oy + y * cell
                val bonus = board.bonusAt(c)
                val inCrown = c in crownZoneCoords
                val isCenterStart = board.startZone.contains(c)

                val squareColor = when {
                    inCrown && c == crownCenter -> Color(0xFFD97706)
                    inCrown && bonus == BonusSquareType.DOUBLE_WORD -> Color(0xFFF59E0B)
                    inCrown -> Color(0xFFFDE68A)
                    bonus != BonusSquareType.NONE -> BoardPalette.bonusColor(
                        bonus,
                        isDark,
                        a11y.highContrast,
                        a11y.boardTheme,
                        a11y.colorVisionPalette
                    )
                    isCenterStart -> Color(0xFFF59E0B).copy(alpha = 0.35f)
                    else -> bgEmpty
                }
                drawRect(color = squareColor, topLeft = Offset(left, top), size = Size(cell, cell))
                drawRect(
                    color = gridLine,
                    topLeft = Offset(left, top),
                    size = Size(cell, cell),
                    style = Stroke(width = gridStrokePx)
                )

                // Bomb countdown badge on empty cells
                val bombTimer = bombsByCoord[c]
                val placed = board.placedTiles[c]
                val draft = draftMap[c]

                if (placed == null && draft == null) {
                    if (bombTimer != null) {
                        val urgent = bombTimer <= 2
                        val bombBg = if (urgent) Color(0xFFDC2626) else Color(0xFFEA580C)
                        drawRoundRect(
                            color = bombBg,
                            topLeft = Offset(left + 2f, top + 2f),
                            size = Size(cell - 4f, cell - 4f),
                            cornerRadius = CornerRadius(cell * 0.18f)
                        )
                        bonusPaint.color = 0xFFFFFFFF.toInt()
                        drawContext.canvas.nativeCanvas.drawText(
                            "💣$bombTimer",
                            left + cell / 2f,
                            top + cell / 2f - (bonusFm.ascent + bonusFm.descent) / 2f,
                            bonusPaint
                        )
                    } else if (inCrown && c == crownCenter) {
                        bonusPaint.color = 0xFFFFFFFF.toInt()
                        drawContext.canvas.nativeCanvas.drawText(
                            "👑",
                            left + cell / 2f,
                            top + cell / 2f - (bonusFm.ascent + bonusFm.descent) / 2f,
                            bonusPaint
                        )
                    } else if (bonus != BonusSquareType.NONE) {
                        bonusPaint.color = if (inCrown && bonus == BonusSquareType.DOUBLE_LETTER) 0xFF78350F.toInt() else 0xFFFFFFFF.toInt()
                        drawContext.canvas.nativeCanvas.drawText(
                            bonus.code,
                            left + cell / 2f,
                            top + cell / 2f - (bonusFm.ascent + bonusFm.descent) / 2f,
                            bonusPaint
                        )
                    } else if (isCenterStart) {
                        bonusPaint.color = 0xFF92400E.toInt()
                        drawContext.canvas.nativeCanvas.drawText(
                            "★",
                            left + cell / 2f,
                            top + cell / 2f - (bonusFm.ascent + bonusFm.descent) / 2f,
                            bonusPaint
                        )
                    }
                } else {
                    val isDraft = draft != null
                    val sym = if (isDraft) {
                        (draft.assignedBlankSymbol ?: draft.tile.effectiveSymbol).ifEmpty { "?" }
                    } else {
                        placed!!.tile.effectiveSymbol
                    }
                    val pts = if (isDraft) draft.tile.points else placed!!.tile.points
                    val ownerSeat = territoryOwnerByCoord[c]
                    val fill = when {
                        c in peelSelectedCoords -> Color(0xFFFECACA)
                        isDraft -> draftFill
                        c in northAnchorCoords -> Color(0xFFA7F3D0)
                        c in southAnchorCoords -> Color(0xFFBFDBFE)
                        ownerSeat != null -> territoryColors[ownerSeat % territoryColors.size].copy(alpha = 0.28f)
                        else -> tileFill
                    }
                    val pad = cell * 0.06f
                    drawRoundRect(
                        color = fill,
                        topLeft = Offset(left + pad, top + pad),
                        size = Size(cell - pad * 2f, cell - pad * 2f),
                        cornerRadius = CornerRadius(cell * 0.16f)
                    )
                    val isBlankTile = if (isDraft) draft.tile.isBlank else placed!!.tile.isBlank
                    val border = when {
                        c in peelSelectedCoords -> Color(0xFFDC2626)
                        isDraft -> draftBorder
                        c in northAnchorCoords -> Color(0xFF047857)
                        c in southAnchorCoords -> Color(0xFF1D4ED8)
                        ownerSeat != null -> territoryColors[ownerSeat % territoryColors.size]
                        else -> tileBorderDefault
                    }
                    drawRoundRect(
                        color = border,
                        topLeft = Offset(left + pad, top + pad),
                        size = Size(cell - pad * 2f, cell - pad * 2f),
                        cornerRadius = CornerRadius(cell * 0.16f),
                        style = Stroke(width = if (isDraft || c in peelSelectedCoords || ownerSeat != null) 2.5f else 1.2f)
                    )
                    if (isBlankTile) {
                        val bPad = pad + maxOf(2f, cell * 0.06f)
                        drawRoundRect(
                            color = Color(tileTextArgb).copy(alpha = 0.72f),
                            topLeft = Offset(left + bPad, top + bPad),
                            size = Size((cell - bPad * 2f).coerceAtLeast(2f), (cell - bPad * 2f).coerceAtLeast(2f)),
                            cornerRadius = CornerRadius(cell * 0.12f),
                            style = Stroke(
                                width = 1.6f,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f), 0f)
                            )
                        )
                    }
                    letterPaint.color = if (isDraft) BoardPalette.TILE_TEXT_HEX.toInt() else tileTextArgb
                    drawContext.canvas.nativeCanvas.drawText(
                        sym,
                        left + cell / 2f,
                        top + cell * 0.50f - (letterFm.ascent + letterFm.descent) / 2f,
                        letterPaint
                    )
                    if (!a11y.simplifiedTileFaces && cell >= 26f && pts > 0) {
                        ptsPaint.color = if (isDraft) BoardPalette.TILE_TEXT_HEX.toInt() else ptsTextArgb
                        drawContext.canvas.nativeCanvas.drawText(
                            pts.toString(),
                            left + cell - pad - 2f,
                            top + cell - pad - 2f,
                            ptsPaint
                        )
                    }
                }
            }
        }
        if (a11y.showBoardCoordinates && cell >= 16f) {
            bonusPaint.textSize = (cell * 0.24f).coerceIn(8f, 12f)
            bonusPaint.color = if (isDark) 0xFFE2E8F0.toInt() else 0xFF1E293B.toInt()
            for (x in 0 until board.width) {
                drawContext.canvas.nativeCanvas.drawText(
                    boardColumnLabel(x),
                    ox + x * cell + cell * 0.5f,
                    oy + bonusPaint.textSize,
                    bonusPaint
                )
            }
            for (y in 0 until board.height) {
                drawContext.canvas.nativeCanvas.drawText(
                    (y + 1).toString(),
                    ox + bonusPaint.textSize * 0.7f,
                    oy + y * cell + cell * 0.62f,
                    bonusPaint
                )
            }
        }
        if (hasFocus) {
            drawRect(
                color = cursorOutline,
                topLeft = Offset(ox + cursor.x * cell + 1.5f, oy + cursor.y * cell + 1.5f),
                size = Size(cell - 3f, cell - 3f),
                style = Stroke(width = 3f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TactileRackBar(
    rack: List<Tile>,
    placedIds: Set<Int>,
    selectedTileId: Int?,
    onSelectTile: (Tile) -> Unit,
    modifier: Modifier = Modifier
) {
    val a11y = LocalAccessibilitySettings.current
    val res = LocalAppResources.current
    val available = remember(rack, placedIds) { rack.filterNot { it.id in placedIds } }
    val tileSize = if (a11y.largeTouchTargets) 56.dp else 48.dp
    val tileGap = if (a11y.largeTouchTargets) 10.dp else 6.dp
    val symbolSize = if (a11y.largeTouchTargets) 22.sp else 19.sp
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(tileGap, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(tileGap)
    ) {
        for (tile in available) {
            val isSelected = tile.id == selectedTileId
            val tileA11yDesc = if (tile.isBlank) {
                res.getString(R.string.a11y_tts_rack_blank_item)
            } else {
                res.getString(R.string.a11y_tts_rack_tile_item, tile.symbol, tile.points)
            }
            val faceColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else BoardPalette.tileFaceColor(a11y.tileTheme)
            val inkColor = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else BoardPalette.tileTextColor(a11y.tileTheme)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = faceColor,
                border = BorderStroke(
                    width = if (isSelected) 3.dp else 1.5.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else BoardPalette.tileBorderColor(a11y.tileTheme)
                ),
                shadowElevation = if (isSelected) 4.dp else 1.dp,
                modifier = Modifier
                    .size(tileSize)
                    .semantics { contentDescription = tileA11yDesc }
                    .clickable { onSelectTile(tile) }
                    .testTag("solo_rack_tile_${tile.id}")
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = if (tile.isBlank) "★" else tile.symbol,
                        fontSize = symbolSize,
                        fontWeight = FontWeight.ExtraBold,
                        color = inkColor,
                        modifier = Modifier.align(Alignment.Center)
                    )
                    if (tile.points > 0) {
                        Text(
                            text = tile.points.toString(),
                            fontSize = if (a11y.largeTouchTargets) 11.sp else 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = inkColor,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 3.dp, bottom = 1.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlankSymbolChooserDialog(
    languageCode: String,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val a11y = LocalAccessibilitySettings.current
    val btnSize = if (a11y.largeTouchTargets) 56.dp else 48.dp
    val symbols = remember(languageCode) {
        LanguageRegistry.get(languageCode).distribution.nonBlankSymbols.distinct()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.match_blank_picker_title), fontWeight = FontWeight.Bold) },
        text = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                for (sym in symbols) {
                    FilledTonalButton(
                        onClick = { onChoose(sym) },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.size(btnSize)
                    ) {
                        Text(sym, fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Text(tr(R.string.action_cancel))
            }
        }
    )
}

/**
 * Shared accessible Visual Cue Banner + Accessible Board Navigator for Solo Challenge modes.
 */
@Composable
private fun SoloAccessibilitySupportPanel(
    board: Board,
    drafts: List<DraftPlacement>,
    rack: List<Tile>,
    preview: MatchEngine.MovePreviewResult?,
    lowClockSeconds: Int? = null,
    onPlaceSelectedAt: ((Coord) -> Unit)? = null
) {
    val a11y = LocalAccessibilitySettings.current
    val res = LocalAppResources.current
    val speak = rememberLocalizedTtsSpeaker(
        enabled = a11y.announceTurnsAloud || a11y.showAccessibleNavigator,
        speechRate = a11y.speechRate,
        appLanguageCode = a11y.appLanguageCode
    )
    val draftMap = remember(drafts) { drafts.associateBy { it.coord } }
    var cursor by remember(board.width, board.height) { mutableStateOf(Coord(board.width / 2, board.height / 2)) }
    var axis by remember { mutableStateOf(Axis.HORIZONTAL) }

    if (a11y.visualAudioCues) {
        val cuePair: Pair<String, VisualCueKind>? = when {
            lowClockSeconds != null && lowClockSeconds in 1..15 ->
                tr(R.string.a11y_visual_cue_low_clock, lowClockSeconds) to VisualCueKind.LOW_CLOCK
            preview is MatchEngine.MovePreviewResult.Invalid ->
                preview.reason to VisualCueKind.ERROR_ALERT
            preview is MatchEngine.MovePreviewResult.Valid ->
                tr(
                    R.string.match_preview_valid,
                    preview.formedWords.joinToString(" + ") { it.word },
                    preview.totalScore
                ) to VisualCueKind.VALID_PLAY
            else -> null
        }
        cuePair?.let { (text, kind) ->
            VisualAudioCueBanner(
                cueText = text,
                kind = kind,
                highContrast = a11y.highContrast
            )
        }
    }

    if (a11y.showAccessibleNavigator) {
        val squareDesc = describeBoardSquare(res, board, draftMap, cursor)
        AccessibleBoardNavigatorPanel(
            squareDescription = squareDesc,
            directionLabel = AppLocalization.cursorDirectionLabel(res, axis, 1),
            hasLastMove = false,
            largeTouchTargets = a11y.largeTouchTargets,
            highContrast = a11y.highContrast,
            onStep = { dx, dy ->
                val next = stepBoardCursor(board, cursor, dx, dy)
                cursor = next
                if (a11y.announceTurnsAloud) {
                    speak(describeBoardSquare(res, board, draftMap, next))
                }
            },
            onToggleDirection = {
                if (onPlaceSelectedAt != null && board.placedTiles[cursor] == null && !draftMap.containsKey(cursor)) {
                    onPlaceSelectedAt(cursor)
                } else {
                    axis = if (axis == Axis.HORIZONTAL) Axis.VERTICAL else Axis.HORIZONTAL
                }
            },
            onJumpNextAnchor = {
                findNextAnchorSquare(board, cursor)?.let { anchor ->
                    cursor = anchor
                    speak(describeBoardSquare(res, board, draftMap, anchor))
                }
            },
            onJumpLastPlay = {},
            onReadSquare = { speak(squareDesc) },
            onReadRack = { speak(describeRack(res, rack.filter { t -> drafts.none { it.tile.id == t.id } })) },
            onReadBoardSummary = {
                speak("${board.placedTiles.size} / ${board.width * board.height}. $squareDesc")
            }
        )
    }
}

// =========================================================================
// 1. DAILY BRIDGE SCREEN
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyBridgeScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val session = uiState.dailyBridgeSession
    val loading = uiState.dailyBridgeLoading
    var drafts by remember(session?.isoDate, session?.playsMade) { mutableStateOf<List<DraftPlacement>>(emptyList()) }
    var selectedTileId by remember(session?.isoDate, session?.playsMade) { mutableStateOf<Int?>(null) }
    var pendingBlankCoord by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }

    LaunchedEffect(Unit) {
        if (uiState.dailyBridgeSession == null && !uiState.dailyBridgeLoading) {
            viewModel.loadDailyBridge()
        }
    }

    val preview = remember(session, drafts) {
        if (session == null || drafts.isEmpty()) null
        else viewModel.previewDailyBridgePlay(
            drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
        )
    }

    pendingBlankCoord?.let { (coord, tile) ->
        BlankSymbolChooserDialog(
            languageCode = session?.languageCode ?: "en",
            onChoose = { sym ->
                drafts = drafts + DraftPlacement(coord, tile, sym)
                selectedTileId = null
                pendingBlankCoord = null
            },
            onDismiss = { pendingBlankCoord = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(tr(R.string.bridge_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        session?.let {
                            Text(
                                tr(R.string.bridge_subtitle, it.northAnchorWord, it.southAnchorWord),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    if (session != null) {
                        IconButton(
                            onClick = {
                                drafts = emptyList()
                                selectedTileId = null
                                viewModel.resetDailyBridge()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, tr(R.string.gridlock_reset))
                        }
                        if (session.isFinished) {
                            IconButton(
                                onClick = {
                                    val text = DailyBridgeEngine.formatShareCard(session)
                                    val i = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    context.startActivity(Intent.createChooser(i, null))
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Share, tr(R.string.action_share))
                            }
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (loading || session == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // HUD
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(tr(R.string.bridge_score_label, session.totalScore), fontWeight = FontWeight.Bold)
                        Text(
                            tr(R.string.bridge_meta_line, session.playsMade, session.tilesLeft, session.swapsRemaining),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val statusBadge = if (session.isConnected) tr(R.string.bridge_connected_badge) else tr(R.string.bridge_goal_badge)
                    Surface(
                        color = if (session.isConnected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            statusBadge,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (session.isFinished) {
                val stars = session.starsEarned()
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (session.isConnected) tr(R.string.bridge_win_title, "★".repeat(stars) + "☆".repeat(3 - stars))
                            else tr(R.string.bridge_finished_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            tr(R.string.bridge_summary_line, session.totalScore, session.playsMade, session.connectionBonusAwarded),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            InteractiveMiniBoardCanvas(
                board = session.matchState.board,
                drafts = drafts,
                northAnchorCoords = session.northAnchorCoords,
                southAnchorCoords = session.southAnchorCoords,
                isDark = isDark,
                onTapCell = { coord ->
                    if (session.isFinished) return@InteractiveMiniBoardCanvas
                    val existingDraft = drafts.firstOrNull { it.coord == coord }
                    if (existingDraft != null) {
                        drafts = drafts.filterNot { it.coord == coord }
                        return@InteractiveMiniBoardCanvas
                    }
                    if (session.matchState.board.placedTiles[coord] != null) return@InteractiveMiniBoardCanvas
                    val tile = session.rack.firstOrNull { it.id == selectedTileId }
                        ?: session.rack.firstOrNull { t -> drafts.none { it.tile.id == t.id } }
                        ?: return@InteractiveMiniBoardCanvas
                    if (tile.isBlank) {
                        pendingBlankCoord = coord to tile
                    } else {
                        drafts = drafts + DraftPlacement(coord, tile, null)
                        selectedTileId = null
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("bridge_board")
            )

            // Live Preview Strip
            when (preview) {
                is MatchEngine.MovePreviewResult.Valid -> {
                    Text(
                        text = preview.formedWords.joinToString(" + ") { it.word } + " (+${preview.totalScore})",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                is MatchEngine.MovePreviewResult.Invalid -> {
                    Text(
                        text = preview.reason,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                else -> {
                    Text(
                        text = tr(R.string.bridge_how_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (!session.isFinished) {
                val bridgeA11y = LocalAccessibilitySettings.current
                val bridgeBtnHeight = if (bridgeA11y.largeTouchTargets) 56.dp else 48.dp
                var showBridgePlayConfirm by remember { mutableStateOf(false) }
                SoloAccessibilitySupportPanel(
                    board = session.matchState.board,
                    drafts = drafts,
                    rack = session.rack,
                    preview = preview
                )
                TactileRackBar(
                    rack = session.rack,
                    placedIds = drafts.map { it.tile.id }.toSet(),
                    selectedTileId = selectedTileId,
                    onSelectTile = { t -> selectedTileId = if (selectedTileId == t.id) null else t.id }
                )

                if (showBridgePlayConfirm) {
                    AlertDialog(
                        onDismissRequest = { showBridgePlayConfirm = false },
                        title = { Text(tr(R.string.match_confirm_play_title), fontWeight = FontWeight.Bold) },
                        text = { Text(tr(R.string.match_confirm_play_review)) },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showBridgePlayConfirm = false
                                    viewModel.playDailyBridge(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
                                    drafts = emptyList()
                                    selectedTileId = null
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.match_play_word)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showBridgePlayConfirm = false }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                Text(tr(R.string.action_cancel))
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = drafts.isNotEmpty(),
                        onClick = { drafts = drafts.dropLast(1) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.size(bridgeBtnHeight).testTag("bridge_undo_btn")
                    ) {
                        Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                    }
                    OutlinedButton(
                        enabled = drafts.isNotEmpty(),
                        onClick = { drafts = emptyList(); selectedTileId = null },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = bridgeBtnHeight)
                    ) {
                        Text(tr(R.string.match_recall), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        enabled = session.swapsRemaining > 0 && session.remainingPool.isNotEmpty(),
                        onClick = {
                            drafts = emptyList()
                            val swapIds = selectedTileId?.let { listOf(it) } ?: session.rack.take(3).map { it.id }
                            viewModel.swapDailyBridgeTiles(swapIds)
                            selectedTileId = null
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = bridgeBtnHeight)
                    ) {
                        Text(tr(R.string.bridge_swap_btn, session.swapsRemaining), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        enabled = preview is MatchEngine.MovePreviewResult.Valid,
                        onClick = {
                            if (bridgeA11y.confirmBeforePlay) {
                                showBridgePlayConfirm = true
                            } else {
                                viewModel.playDailyBridge(
                                    drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) }
                                )
                                drafts = emptyList()
                                selectedTileId = null
                            }
                        },
                        modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = bridgeBtnHeight).testTag("bridge_play_btn")
                    ) {
                        Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.match_play_word), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// =========================================================================
// 2. DAILY BOARD CLEAR (REVERSE CROSSWORD) SCREEN
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyBoardClearScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val session = uiState.boardClearSession
    val loading = uiState.boardClearLoading
    var selectedCoords by remember(session?.isoDate, session?.movesUsed) { mutableStateOf<Set<Coord>>(emptySet()) }

    LaunchedEffect(Unit) {
        if (uiState.boardClearSession == null && !uiState.boardClearLoading) {
            viewModel.loadDailyBoardClear()
        }
    }

    val preview = remember(session, selectedCoords) {
        if (session == null || selectedCoords.isEmpty()) null
        else viewModel.previewBoardClearPeel(selectedCoords)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(tr(R.string.board_clear_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        session?.let {
                            Text(
                                tr(R.string.board_clear_subtitle, it.isoDate),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    if (session != null && session.moveHistory.isNotEmpty()) {
                        if (!session.isSubmitted) {
                            IconButton(onClick = { selectedCoords = emptySet(); viewModel.undoBoardClear() }, modifier = Modifier.size(48.dp)) {
                                Icon(AppIcons.Undo, tr(R.string.gridlock_undo))
                            }
                        }
                        IconButton(onClick = { selectedCoords = emptySet(); viewModel.resetBoardClear() }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Refresh, tr(R.string.gridlock_reset))
                        }
                    }
                    if (session != null && session.isSubmitted) {
                        IconButton(
                            onClick = {
                                val text = DailyBoardClearEngine.formatShareCard(session)
                                val i = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(i, null))
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Share, tr(R.string.action_share))
                        }
                    }
                }
            )
        }
    ) { pad ->
        if (loading || session == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(tr(R.string.board_clear_score_line, session.totalScore, session.clearedPercent), fontWeight = FontWeight.Bold)
                        Text(
                            tr(R.string.board_clear_moves_line, session.movesRemaining, session.remainingTiles),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val stars = session.starsEarned()
                    Text(
                        "★".repeat(stars) + "☆".repeat(3 - stars),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }

            if (session.isSubmitted) {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (session.isFullyCleared) tr(R.string.board_clear_perfect_title) else tr(R.string.board_clear_done_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            tr(R.string.board_clear_summary, session.clearedPercent, session.totalScore, session.movesUsed),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            InteractiveMiniBoardCanvas(
                board = session.board,
                peelSelectedCoords = selectedCoords,
                isDark = isDark,
                onTapCell = { coord ->
                    if (session.isSubmitted) return@InteractiveMiniBoardCanvas
                    if (session.board.placedTiles[coord] == null) return@InteractiveMiniBoardCanvas
                    selectedCoords = if (coord in selectedCoords) selectedCoords - coord else selectedCoords + coord
                },
                modifier = Modifier.fillMaxWidth().testTag("board_clear_canvas")
            )

            when (preview) {
                is DailyBoardClearEngine.PeelPreview.Valid -> {
                    Text(
                        tr(R.string.board_clear_valid_preview, preview.removedWord, preview.scoreDelta),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                is DailyBoardClearEngine.PeelPreview.Invalid -> {
                    Text(preview.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                null -> {
                    Text(
                        tr(R.string.board_clear_how_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (!session.isSubmitted) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = selectedCoords.isNotEmpty(),
                        onClick = { selectedCoords = emptySet() },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(tr(R.string.board_clear_deselect), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        enabled = preview is DailyBoardClearEngine.PeelPreview.Valid,
                        onClick = {
                            viewModel.applyBoardClearPeel(selectedCoords)
                            selectedCoords = emptySet()
                        },
                        modifier = Modifier.weight(1.4f).defaultMinSize(minHeight = 48.dp).testTag("board_clear_peel_btn")
                    ) {
                        Text(tr(R.string.board_clear_peel_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = {
                            selectedCoords = emptySet()
                            viewModel.submitBoardClear()
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(tr(R.string.gridlock_lock_in), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// =========================================================================
// 3. CLEAR-THE-BAG SOLITAIRE (50 TILES) SCREEN
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClearBagSolitaireScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val session = uiState.clearBagSession
    var drafts by remember(session?.seed, session?.turnsTaken) { mutableStateOf<List<DraftPlacement>>(emptyList()) }
    var selectedTileId by remember(session?.seed, session?.turnsTaken) { mutableStateOf<Int?>(null) }
    var pendingBlankCoord by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }

    LaunchedEffect(Unit) {
        if (uiState.clearBagSession == null) {
            viewModel.startClearBagSolitaire()
        }
    }

    val preview = remember(session, drafts) {
        if (session == null || drafts.isEmpty()) null
        else viewModel.previewClearBagPlay(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
    }

    pendingBlankCoord?.let { (coord, tile) ->
        BlankSymbolChooserDialog(
            languageCode = session?.languageCode ?: "en",
            onChoose = { sym ->
                drafts = drafts + DraftPlacement(coord, tile, sym)
                selectedTileId = null
                pendingBlankCoord = null
            },
            onDismiss = { pendingBlankCoord = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.clear_bag_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { drafts = emptyList(); selectedTileId = null; viewModel.startClearBagSolitaire() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Refresh, tr(R.string.clear_bag_new_btn))
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(tr(R.string.clear_bag_score_line, session.totalScore, session.turnsTaken), fontWeight = FontWeight.Bold)
                        Text(
                            tr(R.string.clear_bag_remaining_line, session.tilesRemaining, session.swapsRemaining),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "${session.tilesRemaining}/${ClearBagSolitaireEngine.BAG_SIZE}",
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            if (session.isFinished) {
                val stars = session.starsEarned()
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (session.isBagCleared) tr(R.string.clear_bag_cleared_title, "★".repeat(stars) + "☆".repeat(3 - stars))
                            else tr(R.string.clear_bag_finished_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            tr(R.string.clear_bag_summary, session.totalScore, session.turnsTaken, session.efficiencyBonusAwarded),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { drafts = emptyList(); viewModel.retryClearBagSameSeed() },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.clear_bag_retry_same)) }
                            Button(
                                onClick = { drafts = emptyList(); viewModel.startClearBagSolitaire() },
                                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.clear_bag_new_btn)) }
                        }
                    }
                }
            }

            InteractiveMiniBoardCanvas(
                board = session.matchState.board,
                drafts = drafts,
                isDark = isDark,
                onTapCell = { coord ->
                    if (session.isFinished) return@InteractiveMiniBoardCanvas
                    val existing = drafts.firstOrNull { it.coord == coord }
                    if (existing != null) {
                        drafts = drafts.filterNot { it.coord == coord }
                        return@InteractiveMiniBoardCanvas
                    }
                    if (session.matchState.board.placedTiles[coord] != null) return@InteractiveMiniBoardCanvas
                    val tile = session.rack.firstOrNull { it.id == selectedTileId }
                        ?: session.rack.firstOrNull { t -> drafts.none { it.tile.id == t.id } }
                        ?: return@InteractiveMiniBoardCanvas
                    if (tile.isBlank) {
                        pendingBlankCoord = coord to tile
                    } else {
                        drafts = drafts + DraftPlacement(coord, tile, null)
                        selectedTileId = null
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("clear_bag_board")
            )

            when (preview) {
                is MatchEngine.MovePreviewResult.Valid -> {
                    Text(
                        preview.formedWords.joinToString(" + ") { it.word } + " (+${preview.totalScore})",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                is MatchEngine.MovePreviewResult.Invalid -> {
                    Text(preview.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                else -> {
                    Text(
                        tr(R.string.clear_bag_how_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (!session.isFinished) {
                val bagA11y = LocalAccessibilitySettings.current
                val bagBtnHeight = if (bagA11y.largeTouchTargets) 56.dp else 48.dp
                var showBagPlayConfirm by remember { mutableStateOf(false) }
                SoloAccessibilitySupportPanel(
                    board = session.matchState.board,
                    drafts = drafts,
                    rack = session.rack,
                    preview = preview
                )
                TactileRackBar(
                    rack = session.rack,
                    placedIds = drafts.map { it.tile.id }.toSet(),
                    selectedTileId = selectedTileId,
                    onSelectTile = { t -> selectedTileId = if (selectedTileId == t.id) null else t.id }
                )

                if (showBagPlayConfirm) {
                    AlertDialog(
                        onDismissRequest = { showBagPlayConfirm = false },
                        title = { Text(tr(R.string.match_confirm_play_title), fontWeight = FontWeight.Bold) },
                        text = { Text(tr(R.string.match_confirm_play_review)) },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showBagPlayConfirm = false
                                    viewModel.playClearBag(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
                                    drafts = emptyList()
                                    selectedTileId = null
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.match_play_word)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showBagPlayConfirm = false }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                Text(tr(R.string.action_cancel))
                            }
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = drafts.isNotEmpty(),
                        onClick = { drafts = drafts.dropLast(1) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.size(bagBtnHeight).testTag("clear_bag_undo_btn")
                    ) {
                        Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                    }
                    OutlinedButton(
                        enabled = drafts.isNotEmpty(),
                        onClick = { drafts = emptyList(); selectedTileId = null },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = bagBtnHeight)
                    ) { Text(tr(R.string.match_recall), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    OutlinedButton(
                        enabled = session.swapsRemaining > 0 && session.remainingBag.isNotEmpty(),
                        onClick = {
                            drafts = emptyList()
                            val ids = selectedTileId?.let { listOf(it) } ?: session.rack.take(3).map { it.id }
                            viewModel.swapClearBagTiles(ids)
                            selectedTileId = null
                        },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = bagBtnHeight)
                    ) { Text(tr(R.string.bridge_swap_btn, session.swapsRemaining), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Button(
                        enabled = preview is MatchEngine.MovePreviewResult.Valid,
                        onClick = {
                            if (bagA11y.confirmBeforePlay) {
                                showBagPlayConfirm = true
                            } else {
                                viewModel.playClearBag(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
                                drafts = emptyList()
                                selectedTileId = null
                            }
                        },
                        modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = bagBtnHeight).testTag("clear_bag_play_btn")
                    ) { Text(tr(R.string.match_play_word), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                TextButton(
                    onClick = { drafts = emptyList(); viewModel.finishClearBagEarly() },
                    modifier = Modifier.align(Alignment.End).defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.clear_bag_finish_early))
                }
            }
        }
    }
}

// =========================================================================
// 4. SPEED BLITZ / TIME ATTACK (2-MINUTE SOLO) SCREEN
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedBlitzScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val isDark = resolveDarkTheme(uiState.accessibilitySettings)
    val session = uiState.speedBlitzSession
    var drafts by remember(session?.seed, session?.wordsPlayed?.size) { mutableStateOf<List<DraftPlacement>>(emptyList()) }
    var selectedTileId by remember(session?.seed, session?.wordsPlayed?.size) { mutableStateOf<Int?>(null) }
    var pendingBlankCoord by remember { mutableStateOf<Pair<Coord, Tile>?>(null) }

    LaunchedEffect(Unit) {
        if (uiState.speedBlitzSession == null) {
            viewModel.startSpeedBlitz()
        }
    }

    // Live 250ms countdown ticker
    LaunchedEffect(session?.seed, session?.isPaused, session?.isFinished) {
        if (session != null && !session.isPaused && !session.isFinished) {
            // Deduct the measured time, so a late wakeup still counts in full. The baseline restarts
            // with this effect, which keeps paused time out.
            var last = android.os.SystemClock.elapsedRealtime()
            while (true) {
                delay(250L)
                val now = android.os.SystemClock.elapsedRealtime()
                viewModel.tickSpeedBlitz((now - last).coerceIn(0L, 5_000L))
                last = now
            }
        }
    }

    val preview = remember(session, drafts) {
        if (session == null || drafts.isEmpty()) null
        else viewModel.previewSpeedBlitzPlay(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
    }

    pendingBlankCoord?.let { (coord, tile) ->
        BlankSymbolChooserDialog(
            languageCode = session?.languageCode ?: "en",
            onChoose = { sym ->
                drafts = drafts + DraftPlacement(coord, tile, sym)
                selectedTileId = null
                pendingBlankCoord = null
            },
            onDismiss = { pendingBlankCoord = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.blitz_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    if (session != null && !session.isFinished) {
                        IconButton(onClick = { viewModel.toggleSpeedBlitzPause() }, modifier = Modifier.size(48.dp)) {
                            Icon(if (session.isPaused) Icons.Default.PlayArrow else AppIcons.Pause, tr(R.string.blitz_pause_cd))
                        }
                    }
                    IconButton(
                        onClick = { drafts = emptyList(); selectedTileId = null; viewModel.startSpeedBlitz() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Refresh, tr(R.string.blitz_restart_btn))
                    }
                }
            )
        }
    ) { pad ->
        if (session == null) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }

        val totalSecs = (session.remainingMillis / 1000L).toInt().coerceAtLeast(0)
        val mins = totalSecs / 60
        val secs = totalSecs % 60
        val clockText = "%d:%02d".format(mins, secs)
        val lowTime = totalSecs <= 20

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = if (lowTime && !session.isFinished) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(tr(R.string.blitz_score_line, session.score, session.wordsPlayed.size), fontWeight = FontWeight.Bold)
                        val streakText = if (session.currentStreak >= 2) {
                            tr(R.string.blitz_streak_badge, session.currentStreak, "%.2gx".format(session.streakMultiplier))
                        } else {
                            tr(R.string.blitz_best_line, uiState.dailyProgress.blitzBestScore)
                        }
                        Text(streakText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (session.lastBonusSeconds != 0) {
                            val sign = if (session.lastBonusSeconds > 0) "+" else ""
                            Surface(
                                color = if (session.lastBonusSeconds > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    "${sign}${session.lastBonusSeconds}s",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Surface(
                            color = if (lowTime) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = clockText,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (lowTime) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            if (session.isFinished) {
                ElevatedCard(
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr(R.string.blitz_times_up_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            tr(
                                R.string.blitz_summary,
                                session.score,
                                session.wordsPlayed.size,
                                session.bestWord.ifBlank { "—" },
                                session.bestStreak
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            onClick = { drafts = emptyList(); viewModel.startSpeedBlitz() },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(tr(R.string.blitz_restart_btn))
                        }
                    }
                }
            } else if (session.isPaused) {
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(tr(R.string.blitz_paused_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Button(onClick = { viewModel.toggleSpeedBlitzPause() }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                            Text(tr(R.string.blitz_resume_btn))
                        }
                    }
                }
            }

            if (!session.isPaused) {
                InteractiveMiniBoardCanvas(
                    board = session.matchState.board,
                    drafts = drafts,
                    isDark = isDark,
                    onTapCell = { coord ->
                        if (session.isFinished) return@InteractiveMiniBoardCanvas
                        val existing = drafts.firstOrNull { it.coord == coord }
                        if (existing != null) {
                            drafts = drafts.filterNot { it.coord == coord }
                            return@InteractiveMiniBoardCanvas
                        }
                        if (session.matchState.board.placedTiles[coord] != null) return@InteractiveMiniBoardCanvas
                        val tile = session.rack.firstOrNull { it.id == selectedTileId }
                            ?: session.rack.firstOrNull { t -> drafts.none { it.tile.id == t.id } }
                            ?: return@InteractiveMiniBoardCanvas
                        if (tile.isBlank) {
                            pendingBlankCoord = coord to tile
                        } else {
                            drafts = drafts + DraftPlacement(coord, tile, null)
                            selectedTileId = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("blitz_board")
                )
            }

            if (!session.isFinished && !session.isPaused) {
                val blitzA11y = LocalAccessibilitySettings.current
                val blitzBtnHeight = if (blitzA11y.largeTouchTargets) 56.dp else 48.dp
                SoloAccessibilitySupportPanel(
                    board = session.matchState.board,
                    drafts = drafts,
                    rack = session.rack,
                    preview = preview,
                    lowClockSeconds = (session.remainingMillis / 1000L).toInt().takeIf { blitzA11y.soloTimerMultiplier > 0.01f }
                )
                when (preview) {
                    is MatchEngine.MovePreviewResult.Valid -> {
                        Text(
                            preview.formedWords.joinToString(" + ") { it.word } + " (+${preview.totalScore})",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    is MatchEngine.MovePreviewResult.Invalid -> {
                        Text(preview.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        if (!blitzA11y.distractionFreeHud) {
                            Text(tr(R.string.blitz_how_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                TactileRackBar(
                    rack = session.rack,
                    placedIds = drafts.map { it.tile.id }.toSet(),
                    selectedTileId = selectedTileId,
                    onSelectTile = { t -> selectedTileId = if (selectedTileId == t.id) null else t.id }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = drafts.isNotEmpty(),
                        onClick = { drafts = drafts.dropLast(1) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.size(blitzBtnHeight).testTag("blitz_undo_btn")
                    ) {
                        Icon(AppIcons.Undo, contentDescription = tr(R.string.match_btn_undo), modifier = Modifier.size(20.dp))
                    }
                    OutlinedButton(
                        enabled = drafts.isNotEmpty(),
                        onClick = { drafts = emptyList(); selectedTileId = null },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = blitzBtnHeight)
                    ) { Text(tr(R.string.match_recall), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    OutlinedButton(
                        onClick = { drafts = emptyList(); selectedTileId = null; viewModel.dumpSpeedBlitzRack() },
                        modifier = Modifier.weight(1f).defaultMinSize(minHeight = blitzBtnHeight)
                    ) { Text(tr(R.string.blitz_dump_rack_btn), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Button(
                        enabled = preview is MatchEngine.MovePreviewResult.Valid,
                        onClick = {
                            viewModel.playSpeedBlitz(drafts.map { TilePlacementInput(it.coord, it.tile.id, it.assignedBlankSymbol) })
                            drafts = emptyList()
                            selectedTileId = null
                        },
                        modifier = Modifier.weight(1.3f).defaultMinSize(minHeight = blitzBtnHeight).testTag("blitz_play_btn")
                    ) { Text(tr(R.string.match_play_word), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
