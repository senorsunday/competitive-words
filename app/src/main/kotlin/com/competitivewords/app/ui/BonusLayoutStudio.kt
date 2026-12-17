package com.competitivewords.app.ui

import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.board.BoardPattern
import kotlinx.coroutines.launch
import com.competitivewords.core.board.BoardPatternCodec
import com.competitivewords.core.board.BoardPatternTransforms
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.board.PaintSymmetryMode
import com.competitivewords.core.board.PatternFitMode
import com.competitivewords.core.model.*
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

private enum class PatternExportFormat { COMPACT, ASCII, JSON }

private data class LayoutHistoryEntry(
    val width: Int,
    val height: Int,
    val kind: BonusLayoutKind,
    val overrides: Map<Coord, BonusSquareType>
)

/** Largest pattern text accepted from a file or paste (a 100×100 ASCII grid is about 10 KB). */
private const val MAX_PATTERN_INPUT_CHARS = 256 * 1024

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8 * 1024)
    while (out.size() < limit) {
        val n = read(buf, 0, minOf(buf.size, limit - out.size()))
        if (n <= 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

private const val MAX_PATTERN_HISTORY = 40

/**
 * Rich Bonus Layout configuration & interactive custom board pattern studio embedded inside
 * [RulesetEditorScreen]. Supports:
 * - Layout mode switching (Classic, Geometric, Symmetric Random, Fully Random, Custom)
 * - Seed entry & per-type density sliders for random layouts
 * - One-tap "Customize Manually" from any generated layout
 * - Interactive tap & drag-to-paint canvas, 6 symmetry modes, undo/redo, transforms, templates,
 *   direct coordinate setter, and a full-screen zoomable Board Pattern Studio
 * - Standalone Board Pattern Export & Import (Compact `CWB1:` + QR, ASCII Grid, JSON file via SAF)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BonusLayoutControlsSection(
    boardName: String,
    width: Int,
    height: Int,
    bonusKind: BonusLayoutKind,
    geoPattern: GeometricPattern,
    density: BonusDensityConfig,
    seed: Long,
    customOverrides: Map<Coord, BonusSquareType>,
    previewBonuses: Map<Coord, BonusSquareType>,
    onWidthHeightChange: (Int, Int) -> Unit,
    onBonusKindChange: (BonusLayoutKind) -> Unit,
    onGeoPatternChange: (GeometricPattern) -> Unit,
    onDensityChange: (BonusDensityConfig) -> Unit,
    onSeedChange: (Long) -> Unit,
    onCustomOverridesChange: (Map<Coord, BonusSquareType>) -> Unit
) {
    val res = LocalAppResources.current
    var selectedBrush by remember { mutableStateOf(BonusSquareType.DOUBLE_WORD) }
    var symmetryMode by remember { mutableStateOf(PaintSymmetryMode.FOUR_WAY) }
    var selectedCoord by remember(width, height) { mutableStateOf(Coord(width / 2, height / 2)) }
    // History entries hold dimensions and layout kind with the overrides, so undoing a rotate,
    // resize import or Customize restores a board the overrides actually fit.
    var undoStack by remember { mutableStateOf<List<LayoutHistoryEntry>>(emptyList()) }
    var redoStack by remember { mutableStateOf<List<LayoutHistoryEntry>>(emptyList()) }
    var showFullStudio by remember { mutableStateOf(false) }
    var showExportPattern by remember { mutableStateOf(false) }
    var showImportPattern by remember { mutableStateOf(false) }

    val startZone = remember(width, height) { StartZone.forDimensions(width, height) }

    // Effective editable map when working in CUSTOM mode
    fun currentEffectiveOverrides(): Map<Coord, BonusSquareType> {
        return BoardPattern(boardName, width, height, previewBonuses).toCustomOverrides()
    }

    fun currentHistoryEntry(overrides: Map<Coord, BonusSquareType> = customOverrides) =
        LayoutHistoryEntry(width, height, bonusKind, overrides)

    fun pushUndoSnapshot(snapshot: Map<Coord, BonusSquareType>) {
        undoStack = (undoStack + listOf(currentHistoryEntry(snapshot))).takeLast(MAX_PATTERN_HISTORY)
        redoStack = emptyList()
    }

    fun restoreHistoryEntry(entry: LayoutHistoryEntry) {
        if (entry.width != width || entry.height != height) onWidthHeightChange(entry.width, entry.height)
        if (entry.kind != bonusKind) onBonusKindChange(entry.kind)
        onCustomOverridesChange(entry.overrides)
    }

    fun applyOverridesWithUndo(next: Map<Coord, BonusSquareType>) {
        pushUndoSnapshot(customOverrides)
        onCustomOverridesChange(next)
    }

    fun performUndo() {
        val prev = undoStack.lastOrNull() ?: return
        redoStack = (redoStack + listOf(currentHistoryEntry())).takeLast(MAX_PATTERN_HISTORY)
        undoStack = undoStack.dropLast(1)
        restoreHistoryEntry(prev)
    }

    fun performRedo() {
        val next = redoStack.lastOrNull() ?: return
        undoStack = (undoStack + listOf(currentHistoryEntry())).takeLast(MAX_PATTERN_HISTORY)
        redoStack = redoStack.dropLast(1)
        restoreHistoryEntry(next)
    }

    fun paintAt(
        coord: Coord,
        baseOverrides: Map<Coord, BonusSquareType>,
        toggleIfMatching: Boolean
    ): Map<Coord, BonusSquareType> {
        if (coord.x !in 0 until width || coord.y !in 0 until height) return baseOverrides
        val targets = BoardPatternTransforms.symmetryTargets(coord, width, height, symmetryMode)
        val currentAtTap = previewBonuses[coord] ?: BonusSquareType.NONE
        val effectiveBrush = if (toggleIfMatching && currentAtTap == selectedBrush && selectedBrush != BonusSquareType.NONE) {
            BonusSquareType.NONE
        } else {
            selectedBrush
        }
        val next = baseOverrides.toMutableMap()
        for (c in targets) {
            if (effectiveBrush == BonusSquareType.BLOCKED && startZone.contains(c)) continue
            if (effectiveBrush == BonusSquareType.NONE) {
                if (startZone.contains(c)) next[c] = BonusSquareType.NONE else next.remove(c)
            } else {
                next[c] = effectiveBrush
            }
        }
        return next
    }

    fun bakeCurrentLayoutToCustom() {
        val baked = currentEffectiveOverrides()
        pushUndoSnapshot(customOverrides)
        onCustomOverridesChange(baked)
        onBonusKindChange(BonusLayoutKind.CUSTOM)
    }

    fun applyTemplateToCustom(
        templateKind: BonusLayoutKind,
        templateGeo: GeometricPattern = geoPattern,
        templateSeed: Long = seed
    ) {
        val generated = BonusLayoutGenerator.generate(
            width = width,
            height = height,
            spec = BonusLayoutSpec(
                kind = templateKind,
                geometricPattern = templateGeo,
                density = density,
                seed = templateSeed
            )
        )
        val overrides = BoardPattern(boardName, width, height, generated).toCustomOverrides()
        applyOverridesWithUndo(overrides)
        onBonusKindChange(BonusLayoutKind.CUSTOM)
    }

    val counts = remember(previewBonuses) {
        val tw = previewBonuses.values.count { it == BonusSquareType.TRIPLE_WORD }
        val dw = previewBonuses.values.count { it == BonusSquareType.DOUBLE_WORD }
        val tl = previewBonuses.values.count { it == BonusSquareType.TRIPLE_LETTER }
        val dl = previewBonuses.values.count { it == BonusSquareType.DOUBLE_LETTER }
        val bl = previewBonuses.values.count { it == BonusSquareType.BLOCKED }
        intArrayOf(tw, dw, tl, dl, bl)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. Layout Kind Selector
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (kind in BonusLayoutKind.entries) {
                FilterChip(
                    selected = bonusKind == kind,
                    onClick = { onBonusKindChange(kind) },
                    label = { Text(AppLocalization.bonusLayoutKindLabel(res, kind)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bonus_kind_${kind.name.lowercase()}")
                )
            }
        }

        // 2. Live Bonus Count Summary Pill
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = tr(
                    R.string.bonus_stats_summary,
                    counts[0], counts[1], counts[2], counts[3], counts[4]
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        // 3. Mode-Specific Generator Controls
        if (bonusKind == BonusLayoutKind.REPEATING_GEOMETRIC) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (pat in GeometricPattern.entries) {
                    FilterChip(
                        selected = geoPattern == pat,
                        onClick = { onGeoPatternChange(pat) },
                        label = { Text(AppLocalization.geometricPatternLabel(res, pat)) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    )
                }
            }
        }

        if (bonusKind == BonusLayoutKind.SYMMETRIC_RANDOM || bonusKind == BonusLayoutKind.FULLY_RANDOM) {
            RandomLayoutControls(
                width = width,
                height = height,
                seed = seed,
                density = density,
                onSeedChange = onSeedChange,
                onDensityChange = onDensityChange
            )
        }

        // 4. Pattern Import / Export + Customize Manually Action Row
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (bonusKind != BonusLayoutKind.CUSTOM) {
                FilledTonalButton(
                    onClick = { bakeCurrentLayoutToCustom() },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bonus_customize_manually_btn")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.bonus_customize_manually_btn))
                }
            }
            OutlinedButton(
                onClick = { showExportPattern = true },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pattern_export_btn")
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr(R.string.pattern_export_btn))
            }
            OutlinedButton(
                onClick = { showImportPattern = true },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pattern_import_btn")
            ) {
                Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr(R.string.pattern_import_btn))
            }
        }

        // 5. Preview / Interactive Custom Painter
        if (bonusKind != BonusLayoutKind.CUSTOM) {
            // Undo can bring back a generated layout; keep history reachable outside the painter.
            if (undoStack.isNotEmpty() || redoStack.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalIconButton(
                        onClick = { performUndo() },
                        enabled = undoStack.isNotEmpty(),
                        modifier = Modifier.size(48.dp).testTag("bonus_preview_undo_btn")
                    ) { Icon(AppIcons.Undo, tr(R.string.bonus_tool_undo)) }
                    FilledTonalIconButton(
                        onClick = { performRedo() },
                        enabled = redoStack.isNotEmpty(),
                        modifier = Modifier.size(48.dp).testTag("bonus_preview_redo_btn")
                    ) { Icon(AppIcons.Replay, tr(R.string.bonus_tool_redo)) }
                }
            }
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                InteractiveBonusCanvas(
                    width = width,
                    height = height,
                    bonuses = previewBonuses,
                    allowPaint = false,
                    selectedCoord = null,
                    modifier = Modifier.size(210.dp)
                )
            }
        } else {
            CustomPatternPainterPanel(
                width = width,
                height = height,
                previewBonuses = previewBonuses,
                customOverrides = customOverrides,
                selectedBrush = selectedBrush,
                symmetryMode = symmetryMode,
                selectedCoord = selectedCoord,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
                onBrushChange = { selectedBrush = it },
                onSymmetryChange = { symmetryMode = it },
                onSelectedCoordChange = { selectedCoord = it },
                onTapSquare = { coord ->
                    selectedCoord = coord
                    val next = paintAt(coord, customOverrides, toggleIfMatching = true)
                    applyOverridesWithUndo(next)
                },
                onDragStart = {
                    pushUndoSnapshot(customOverrides)
                },
                onDragSquare = { coord, running ->
                    selectedCoord = coord
                    val next = paintAt(coord, running, toggleIfMatching = false)
                    onCustomOverridesChange(next)
                    next
                },
                onUndo = { performUndo() },
                onRedo = { performRedo() },
                onOpenFullStudio = { showFullStudio = true },
                onApplyTemplate = { kind, pat, tplSeed -> applyTemplateToCustom(kind, pat, tplSeed) },
                onRotate90 = {
                    val (rotated, newW, newH) = BoardPatternTransforms.rotateClockwise90(previewBonuses, width, height)
                    val nextOverrides = BoardPattern(boardName, newW, newH, rotated).toCustomOverrides()
                    pushUndoSnapshot(customOverrides)
                    if (newW != width || newH != height) onWidthHeightChange(newW, newH)
                    onCustomOverridesChange(nextOverrides)
                },
                onFlipH = {
                    val flipped = BoardPatternTransforms.flipHorizontal(previewBonuses, width, height)
                    applyOverridesWithUndo(BoardPattern(boardName, width, height, flipped).toCustomOverrides())
                },
                onFlipV = {
                    val flipped = BoardPatternTransforms.flipVertical(previewBonuses, width, height)
                    applyOverridesWithUndo(BoardPattern(boardName, width, height, flipped).toCustomOverrides())
                },
                onPaintBorder = {
                    val next = BoardPatternTransforms.applyBorder(currentEffectiveOverrides(), width, height, selectedBrush)
                    applyOverridesWithUndo(next)
                },
                onPaintCorners = {
                    val next = BoardPatternTransforms.applyCorners(currentEffectiveOverrides(), width, height, selectedBrush)
                    applyOverridesWithUndo(next)
                },
                onPaintDiagonals = {
                    val next = BoardPatternTransforms.applyDiagonals(currentEffectiveOverrides(), width, height, selectedBrush)
                    applyOverridesWithUndo(next)
                },
                onClearAll = {
                    val cleared = buildMap {
                        for (c in startZone.squares()) put(c, BonusSquareType.DOUBLE_WORD)
                    }
                    applyOverridesWithUndo(cleared)
                },
                onSetCoordDirect = { coord ->
                    selectedCoord = coord
                    val next = paintAt(coord, customOverrides, toggleIfMatching = false)
                    applyOverridesWithUndo(next)
                }
            )
        }
    }

    if (showFullStudio) {
        FullScreenBoardPatternStudioDialog(
            boardName = boardName,
            width = width,
            height = height,
            previewBonuses = previewBonuses,
            customOverrides = customOverrides,
            selectedBrush = selectedBrush,
            symmetryMode = symmetryMode,
            selectedCoord = selectedCoord,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            onBrushChange = { selectedBrush = it },
            onSymmetryChange = { symmetryMode = it },
            onTapSquare = { coord ->
                selectedCoord = coord
                val next = paintAt(coord, customOverrides, toggleIfMatching = true)
                applyOverridesWithUndo(next)
            },
            onDragStart = { pushUndoSnapshot(customOverrides) },
            onDragSquare = { coord, running ->
                selectedCoord = coord
                val next = paintAt(coord, running, toggleIfMatching = false)
                onCustomOverridesChange(next)
                next
            },
            onUndo = { performUndo() },
            onRedo = { performRedo() },
            onRotate90 = {
                val (rotated, newW, newH) = BoardPatternTransforms.rotateClockwise90(previewBonuses, width, height)
                val nextOverrides = BoardPattern(boardName, newW, newH, rotated).toCustomOverrides()
                pushUndoSnapshot(customOverrides)
                if (newW != width || newH != height) onWidthHeightChange(newW, newH)
                onCustomOverridesChange(nextOverrides)
            },
            onFlipH = {
                val flipped = BoardPatternTransforms.flipHorizontal(previewBonuses, width, height)
                applyOverridesWithUndo(BoardPattern(boardName, width, height, flipped).toCustomOverrides())
            },
            onFlipV = {
                val flipped = BoardPatternTransforms.flipVertical(previewBonuses, width, height)
                applyOverridesWithUndo(BoardPattern(boardName, width, height, flipped).toCustomOverrides())
            },
            onOpenExport = { showExportPattern = true },
            onOpenImport = { showImportPattern = true },
            onDismiss = { showFullStudio = false }
        )
    }

    if (showExportPattern) {
        ExportBoardPatternDialog(
            pattern = BoardPattern(
                name = boardName,
                width = width,
                height = height,
                bonuses = previewBonuses
            ),
            onDismiss = { showExportPattern = false }
        )
    }

    if (showImportPattern) {
        ImportBoardPatternDialog(
            currentWidth = width,
            currentHeight = height,
            onApplyPattern = { imported, fitMode ->
                val resolved = BoardPatternTransforms.fitOntoDimensions(imported, width, height, fitMode)
                pushUndoSnapshot(customOverrides)
                if (resolved.width != width || resolved.height != height) {
                    onWidthHeightChange(resolved.width, resolved.height)
                }
                onCustomOverridesChange(resolved.toCustomOverrides())
                onBonusKindChange(BonusLayoutKind.CUSTOM)
                showImportPattern = false
            },
            onDismiss = { showImportPattern = false }
        )
    }
}

@Composable
private fun RandomLayoutControls(
    width: Int,
    height: Int,
    seed: Long,
    density: BonusDensityConfig,
    onSeedChange: (Long) -> Unit,
    onDensityChange: (BonusDensityConfig) -> Unit
) {
    var seedText by remember(seed) { mutableStateOf(seed.toString()) }
    val totalSquares = width * height
    val totalPct = ((density.doubleLetterRatio + density.tripleLetterRatio + density.doubleWordRatio + density.tripleWordRatio) * 100.0).roundToInt()

    fun updateRatio(
        dl: Double = density.doubleLetterRatio,
        tl: Double = density.tripleLetterRatio,
        dw: Double = density.doubleWordRatio,
        tw: Double = density.tripleWordRatio
    ) {
        val cDl = dl.coerceIn(0.0, 0.40)
        val cTl = tl.coerceIn(0.0, 0.30)
        val cDw = dw.coerceIn(0.0, 0.30)
        val cTw = tw.coerceIn(0.0, 0.25)
        val sum = cDl + cTl + cDw + cTw
        val next = if (sum <= 0.90) {
            BonusDensityConfig(cDl, cTl, cDw, cTw)
        } else {
            val scale = 0.90 / sum
            BonusDensityConfig(cDl * scale, cTl * scale, cDw * scale, cTw * scale)
        }
        onDensityChange(next)
    }

    Surface(
        tonalElevation = 2.dp,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = seedText,
                    onValueChange = { raw ->
                        // 20 characters fits any signed Long; longer input can't parse anyway.
                        val cleaned = raw.filter { it.isDigit() || it == '-' }.take(20)
                        seedText = cleaned
                        cleaned.toLongOrNull()?.let(onSeedChange)
                    },
                    label = { Text(tr(R.string.bonus_seed_label)) },
                    isError = seedText.isNotEmpty() && seedText != "-" && seedText.toLongOrNull() == null,
                    supportingText = if (seedText.isNotEmpty() && seedText != "-" && seedText.toLongOrNull() == null) {
                        { Text(tr(R.string.bonus_seed_invalid)) }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bonus_seed_input")
                )
                FilledTonalButton(
                    onClick = { onSeedChange(Random.nextLong(1L, 999_999L)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("bonus_seed_reroll_btn")
                ) {
                    Icon(AppIcons.Casino, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.ruleset_reroll_random))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.bonus_density_heading, totalPct),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = { onDensityChange(BonusDensityConfig()) },
                    modifier = Modifier.testTag("bonus_density_reset_btn")
                ) {
                    Text(tr(R.string.bonus_density_reset_btn))
                }
            }

            DensitySliderRow(
                label = "2L",
                ratio = density.doubleLetterRatio,
                maxRatio = 0.35f,
                totalSquares = totalSquares,
                swatchColor = BoardPalette.DoubleLetterBg,
                onChange = { updateRatio(dl = it.toDouble()) }
            )
            DensitySliderRow(
                label = "3L",
                ratio = density.tripleLetterRatio,
                maxRatio = 0.25f,
                totalSquares = totalSquares,
                swatchColor = BoardPalette.TripleLetterBg,
                onChange = { updateRatio(tl = it.toDouble()) }
            )
            DensitySliderRow(
                label = "2W",
                ratio = density.doubleWordRatio,
                maxRatio = 0.25f,
                totalSquares = totalSquares,
                swatchColor = BoardPalette.DoubleWordBg,
                onChange = { updateRatio(dw = it.toDouble()) }
            )
            DensitySliderRow(
                label = "3W",
                ratio = density.tripleWordRatio,
                maxRatio = 0.20f,
                totalSquares = totalSquares,
                swatchColor = BoardPalette.TripleWordBg,
                onChange = { updateRatio(tw = it.toDouble()) }
            )
        }
    }
}

@Composable
private fun DensitySliderRow(
    label: String,
    ratio: Double,
    maxRatio: Float,
    totalSquares: Int,
    swatchColor: Color,
    onChange: (Float) -> Unit
) {
    val pct = (ratio * 100.0).roundToInt()
    val estCount = (totalSquares * ratio).roundToInt()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
            )
            Text(
                text = tr(R.string.bonus_density_item, label, pct, estCount),
                style = MaterialTheme.typography.labelMedium
            )
        }
        Slider(
            value = ratio.toFloat().coerceIn(0f, maxRatio),
            onValueChange = onChange,
            valueRange = 0f..maxRatio
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomPatternPainterPanel(
    width: Int,
    height: Int,
    previewBonuses: Map<Coord, BonusSquareType>,
    customOverrides: Map<Coord, BonusSquareType>,
    selectedBrush: BonusSquareType,
    symmetryMode: PaintSymmetryMode,
    selectedCoord: Coord,
    canUndo: Boolean,
    canRedo: Boolean,
    onBrushChange: (BonusSquareType) -> Unit,
    onSymmetryChange: (PaintSymmetryMode) -> Unit,
    onSelectedCoordChange: (Coord) -> Unit,
    onTapSquare: (Coord) -> Unit,
    onDragStart: () -> Unit,
    onDragSquare: (Coord, Map<Coord, BonusSquareType>) -> Map<Coord, BonusSquareType>,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onOpenFullStudio: () -> Unit,
    onApplyTemplate: (BonusLayoutKind, GeometricPattern, Long) -> Unit,
    onRotate90: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onPaintBorder: () -> Unit,
    onPaintCorners: () -> Unit,
    onPaintDiagonals: () -> Unit,
    onClearAll: () -> Unit,
    onSetCoordDirect: (Coord) -> Unit
) {
    val accessibility = LocalAccessibilitySettings.current
    val currentOverridesState by rememberUpdatedState(customOverrides)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Canvas Toolbar (Undo / Redo / Full-Screen Studio)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.size(48.dp).testTag("bonus_undo_btn")
                ) { Icon(AppIcons.Undo, tr(R.string.bonus_tool_undo)) }
                FilledTonalIconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.size(48.dp).testTag("bonus_redo_btn")
                ) { Icon(AppIcons.Replay, tr(R.string.bonus_tool_redo)) }
            }
            FilledTonalButton(
                onClick = onOpenFullStudio,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("bonus_fullscreen_studio_btn")
            ) {
                Icon(AppIcons.CenterFocusStrong, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr(R.string.bonus_studio_open_btn))
            }
        }

        // Interactive Paintable Canvas (Tap + Drag)
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            InteractiveBonusCanvas(
                width = width,
                height = height,
                bonuses = previewBonuses,
                allowPaint = true,
                selectedCoord = selectedCoord,
                onTapSquare = onTapSquare,
                onDragStart = onDragStart,
                onDragSquare = { coord, running ->
                    onDragSquare(coord, running ?: currentOverridesState)
                },
                modifier = Modifier
                    .size(260.dp)
                    .testTag("bonus_painter_canvas")
            )
        }

        Text(
            text = tr(R.string.bonus_paint_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Brush Palette + Symmetry + Templates + Quick Tools Card
        Surface(
            tonalElevation = 2.dp,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr(R.string.ruleset_painter_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                BrushPaletteRow(
                    selectedBrush = selectedBrush,
                    highContrast = accessibility.highContrast,
                    onBrushChange = onBrushChange
                )

                // Symmetry Selector
                Text(
                    tr(R.string.bonus_symmetry_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                SymmetrySelectorRow(
                    symmetryMode = symmetryMode,
                    isSquare = width == height,
                    onSymmetryChange = onSymmetryChange
                )

                // Seed From Template
                Text(
                    tr(R.string.bonus_start_from_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(
                        onClick = { onApplyTemplate(BonusLayoutKind.SCALED_CLASSIC, GeometricPattern.RINGS, 42L) },
                        label = { Text(tr(R.string.bonus_pill_classic)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                    AssistChip(
                        onClick = { onApplyTemplate(BonusLayoutKind.REPEATING_GEOMETRIC, GeometricPattern.RINGS, 42L) },
                        label = { Text(tr(R.string.pattern_rings)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                    AssistChip(
                        onClick = { onApplyTemplate(BonusLayoutKind.REPEATING_GEOMETRIC, GeometricPattern.GRID, 42L) },
                        label = { Text(tr(R.string.pattern_grid)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                    AssistChip(
                        onClick = { onApplyTemplate(BonusLayoutKind.REPEATING_GEOMETRIC, GeometricPattern.DIAGONALS, 42L) },
                        label = { Text(tr(R.string.pattern_diagonals)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                    AssistChip(
                        onClick = { onApplyTemplate(BonusLayoutKind.REPEATING_GEOMETRIC, GeometricPattern.CHECKERBOARD, 42L) },
                        label = { Text(tr(R.string.pattern_checkerboard)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                    AssistChip(
                        onClick = { onApplyTemplate(BonusLayoutKind.SYMMETRIC_RANDOM, GeometricPattern.RINGS, Random.nextLong(1L, 999_999L)) },
                        label = { Text(tr(R.string.bonus_pill_symmetric)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                    AssistChip(
                        onClick = onClearAll,
                        label = { Text(tr(R.string.bonus_template_blank)) },
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                    )
                }

                // Quick Pattern Transforms & Fill Tools
                Text(
                    tr(R.string.bonus_tools_heading),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = onRotate90,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_rotate")
                    ) { Text(tr(R.string.bonus_tool_rotate)) }
                    OutlinedButton(
                        onClick = onFlipH,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_flip_h")
                    ) { Text(tr(R.string.bonus_tool_flip_h)) }
                    OutlinedButton(
                        onClick = onFlipV,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_flip_v")
                    ) { Text(tr(R.string.bonus_tool_flip_v)) }
                    OutlinedButton(
                        onClick = onPaintBorder,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_border")
                    ) { Text(tr(R.string.bonus_tool_border)) }
                    OutlinedButton(
                        onClick = onPaintCorners,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_corners")
                    ) { Text(tr(R.string.bonus_tool_corners)) }
                    OutlinedButton(
                        onClick = onPaintDiagonals,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_diagonals")
                    ) { Text(tr(R.string.bonus_tool_diagonals)) }
                    TextButton(
                        onClick = onClearAll,
                        modifier = Modifier.defaultMinSize(minHeight = 44.dp).testTag("bonus_tool_clear")
                    ) { Text(tr(R.string.ruleset_painter_clear)) }
                }

                // Direct Coordinate Inspector & Precision Setter
                HorizontalDivider()
                val clampedCoord = Coord(
                    selectedCoord.x.coerceIn(0, width - 1),
                    selectedCoord.y.coerceIn(0, height - 1)
                )
                val currentBonusAtCoord = previewBonuses[clampedCoord] ?: BonusSquareType.NONE
                val bonusLabel = currentBonusAtCoord.code.ifEmpty { tr(R.string.ruleset_painter_erase) }
                Text(
                    text = tr(
                        R.string.bonus_coord_setter_label,
                        BoardPatternTransforms.coordLabel(clampedCoord),
                        bonusLabel
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Column stepper
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        FilledTonalIconButton(
                            onClick = { onSelectedCoordChange(clampedCoord.copy(x = (clampedCoord.x - 1).coerceAtLeast(0))) },
                            enabled = clampedCoord.x > 0,
                            modifier = Modifier.size(40.dp)
                        ) { Icon(AppIcons.Remove, tr(R.string.bonus_coord_col_label), modifier = Modifier.size(16.dp)) }
                        Text(
                            text = "${tr(R.string.bonus_coord_col_label)} ${BoardPatternTransforms.columnLabel(clampedCoord.x)}",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        FilledTonalIconButton(
                            onClick = { onSelectedCoordChange(clampedCoord.copy(x = (clampedCoord.x + 1).coerceAtMost(width - 1))) },
                            enabled = clampedCoord.x < width - 1,
                            modifier = Modifier.size(40.dp)
                        ) { Icon(Icons.Default.Add, tr(R.string.bonus_coord_col_label), modifier = Modifier.size(16.dp)) }
                    }
                    // Row stepper
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        FilledTonalIconButton(
                            onClick = { onSelectedCoordChange(clampedCoord.copy(y = (clampedCoord.y - 1).coerceAtLeast(0))) },
                            enabled = clampedCoord.y > 0,
                            modifier = Modifier.size(40.dp)
                        ) { Icon(AppIcons.Remove, tr(R.string.bonus_coord_row_label), modifier = Modifier.size(16.dp)) }
                        Text(
                            text = "${tr(R.string.bonus_coord_row_label)} ${clampedCoord.y + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        FilledTonalIconButton(
                            onClick = { onSelectedCoordChange(clampedCoord.copy(y = (clampedCoord.y + 1).coerceAtMost(height - 1))) },
                            enabled = clampedCoord.y < height - 1,
                            modifier = Modifier.size(40.dp)
                        ) { Icon(Icons.Default.Add, tr(R.string.bonus_coord_row_label), modifier = Modifier.size(16.dp)) }
                    }
                    Button(
                        onClick = { onSetCoordDirect(clampedCoord) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("bonus_coord_apply_btn")
                    ) {
                        Text(tr(R.string.bonus_coord_apply_btn))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrushPaletteRow(
    selectedBrush: BonusSquareType,
    highContrast: Boolean,
    onBrushChange: (BonusSquareType) -> Unit
) {
    val brushes = listOf(
        BonusSquareType.DOUBLE_LETTER to "2L",
        BonusSquareType.TRIPLE_LETTER to "3L",
        BonusSquareType.DOUBLE_WORD to "2W",
        BonusSquareType.TRIPLE_WORD to "3W",
        BonusSquareType.BLOCKED to "■ ${tr(R.string.ruleset_painter_block)}",
        BonusSquareType.NONE to tr(R.string.ruleset_painter_erase)
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((brush, label) in brushes) {
            FilterChip(
                selected = selectedBrush == brush,
                onClick = { onBrushChange(brush) },
                leadingIcon = {
                    val swatch = BoardPalette.bonusColor(brush, dark = false, highContrast = highContrast)
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    )
                },
                label = { Text(label) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("bonus_brush_${brush.name.lowercase()}")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SymmetrySelectorRow(
    symmetryMode: PaintSymmetryMode,
    isSquare: Boolean,
    onSymmetryChange: (PaintSymmetryMode) -> Unit
) {
    val items = listOf(
        PaintSymmetryMode.NONE to tr(R.string.bonus_sym_none),
        PaintSymmetryMode.HORIZONTAL to tr(R.string.bonus_sym_h),
        PaintSymmetryMode.VERTICAL to tr(R.string.bonus_sym_v),
        PaintSymmetryMode.FOUR_WAY to tr(R.string.bonus_sym_4),
        PaintSymmetryMode.EIGHT_WAY to tr(R.string.bonus_sym_8),
        PaintSymmetryMode.ROTATIONAL_180 to tr(R.string.bonus_sym_rot)
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((mode, label) in items) {
            val enabled = mode != PaintSymmetryMode.EIGHT_WAY || isSquare
            FilterChip(
                selected = symmetryMode == mode,
                enabled = enabled,
                onClick = { onSymmetryChange(mode) },
                label = { Text(label) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 44.dp)
                    .testTag("bonus_sym_${mode.name.lowercase()}")
            )
        }
    }
}

/**
 * Interactive high-clarity bonus layout preview & painter canvas.
 * Renders colored bonus squares, crisp labels (`2L`, `3L`, `2W`, `3W`, `■`, `✦`),
 * Start Zone highlight, selected square ring, and supports both tap & smooth drag-to-paint.
 */
@Composable
fun InteractiveBonusCanvas(
    width: Int,
    height: Int,
    bonuses: Map<Coord, BonusSquareType>,
    allowPaint: Boolean,
    selectedCoord: Coord? = null,
    showHeaders: Boolean = false,
    zoom: Float = 1f,
    panOffset: Offset = Offset.Zero,
    panMode: Boolean = false,
    onPanDelta: ((Offset) -> Unit)? = null,
    onTapSquare: ((Coord) -> Unit)? = null,
    onDragStart: (() -> Unit)? = null,
    onDragSquare: ((Coord, Map<Coord, BonusSquareType>?) -> Map<Coord, BonusSquareType>)? = null,
    modifier: Modifier = Modifier
) {
    val accessibility = LocalAccessibilitySettings.current
    val previewA11y = tr(R.string.ruleset_a11y_preview, width, height)
    val startZone = remember(width, height) { StartZone.forDimensions(width, height) }
    val latestOnTap by rememberUpdatedState(onTapSquare)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragSquare by rememberUpdatedState(onDragSquare)
    val latestOnPanDelta by rememberUpdatedState(onPanDelta)
    val latestPanOffset by rememberUpdatedState(panOffset)

    val textPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFFF3EFE6), RoundedCornerShape(10.dp))
            .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .then(
                if (allowPaint || panMode) {
                    Modifier
                        .pointerInput(width, height, showHeaders, zoom, panMode, allowPaint) {
                            if (!allowPaint) return@pointerInput
                            detectTapGestures { offset ->
                                val coord = offsetToBoardCoord(
                                    offset = offset,
                                    canvasWidth = size.width.toFloat(),
                                    canvasHeight = size.height.toFloat(),
                                    boardWidth = width,
                                    boardHeight = height,
                                    showHeaders = showHeaders,
                                    zoom = zoom,
                                    panOffset = latestPanOffset
                                )
                                if (coord != null) latestOnTap?.invoke(coord)
                            }
                        }
                        .pointerInput(width, height, showHeaders, zoom, panMode, allowPaint) {
                            var lastCoord: Coord? = null
                            var runningOverrides: Map<Coord, BonusSquareType>? = null
                            detectDragGestures(
                                onDragStart = { startPos ->
                                    if (panMode) return@detectDragGestures
                                    if (!allowPaint) return@detectDragGestures
                                    lastCoord = null
                                    runningOverrides = null
                                    latestOnDragStart?.invoke()
                                    val coord = offsetToBoardCoord(
                                        offset = startPos,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        boardWidth = width,
                                        boardHeight = height,
                                        showHeaders = showHeaders,
                                        zoom = zoom,
                                        panOffset = latestPanOffset
                                    )
                                    if (coord != null) {
                                        lastCoord = coord
                                        runningOverrides = latestOnDragSquare?.invoke(coord, null)
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    if (panMode) {
                                        latestOnPanDelta?.invoke(dragAmount)
                                        return@detectDragGestures
                                    }
                                    if (!allowPaint) return@detectDragGestures
                                    val coord = offsetToBoardCoord(
                                        offset = change.position,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        boardWidth = width,
                                        boardHeight = height,
                                        showHeaders = showHeaders,
                                        zoom = zoom,
                                        panOffset = latestPanOffset
                                    )
                                    if (coord != null && coord != lastCoord) {
                                        lastCoord = coord
                                        runningOverrides = latestOnDragSquare?.invoke(coord, runningOverrides)
                                    }
                                }
                            )
                        }
                } else Modifier
            )
            .semantics { contentDescription = previewA11y }
    ) {
        val headerPad = if (showHeaders) min(size.width, size.height) * 0.06f else 0f
        val availW = (size.width - headerPad).coerceAtLeast(1f)
        val availH = (size.height - headerPad).coerceAtLeast(1f)
        val baseCell = min(availW / width, availH / height)
        val cell = baseCell * zoom
        val gridW = cell * width
        val gridH = cell * height
        val originX = headerPad + (availW - gridW) / 2f + panOffset.x
        val originY = headerPad + (availH - gridH) / 2f + panOffset.y

        // Board background fill
        drawRect(
            color = BoardPalette.bonusColor(BonusSquareType.NONE, dark = false, highContrast = accessibility.highContrast),
            topLeft = Offset(originX, originY),
            size = Size(gridW, gridH)
        )

        // Bonus squares
        for ((c, b) in bonuses) {
            if (c.x !in 0 until width || c.y !in 0 until height) continue
            val sx = originX + c.x * cell
            val sy = originY + c.y * cell
            if (sx + cell < 0f || sy + cell < 0f || sx > size.width || sy > size.height) continue
            drawRect(
                color = BoardPalette.bonusColor(b, dark = false, highContrast = accessibility.highContrast),
                topLeft = Offset(sx, sy),
                size = Size(maxOf(1.5f, cell), maxOf(1.5f, cell))
            )
        }

        // Start Zone golden highlight
        for (sz in startZone.squares()) {
            val sx = originX + sz.x * cell
            val sy = originY + sz.y * cell
            drawRect(
                color = BoardPalette.StartZoneBorder,
                topLeft = Offset(sx + 1f, sy + 1f),
                size = Size((cell - 2f).coerceAtLeast(1f), (cell - 2f).coerceAtLeast(1f)),
                style = Stroke(width = maxOf(1.5f, cell * 0.08f))
            )
        }

        // Grid lines when cells are visible enough
        if (cell >= 4f) {
            val gridColor = Color(0x33000000)
            for (gx in 0..width) {
                val lx = originX + gx * cell
                drawLine(gridColor, Offset(lx, originY), Offset(lx, originY + gridH), strokeWidth = 1f)
            }
            for (gy in 0..height) {
                val ly = originY + gy * cell
                drawLine(gridColor, Offset(originX, ly), Offset(originX + gridW, ly), strokeWidth = 1f)
            }
        }

        // Crisp cell text labels when cells are large enough
        if (cell >= 15f) {
            val canvas = drawContext.canvas.nativeCanvas
            textPaint.textSize = (cell * 0.36f).coerceIn(8f, 26f)
            val vShift = (textPaint.descent() + textPaint.ascent()) / 2f
            for (y in 0 until height) {
                val sy = originY + y * cell
                if (sy + cell < 0f || sy > size.height) continue
                for (x in 0 until width) {
                    val sx = originX + x * cell
                    if (sx + cell < 0f || sx > size.width) continue
                    val coord = Coord(x, y)
                    val b = bonuses[coord] ?: BonusSquareType.NONE
                    val isStart = startZone.contains(coord)
                    val label = when {
                        isStart && b == BonusSquareType.DOUBLE_WORD -> "✦"
                        isStart && b == BonusSquareType.NONE -> "✦"
                        b != BonusSquareType.NONE -> b.code
                        else -> ""
                    }
                    if (label.isNotEmpty()) {
                        textPaint.color = if (b == BonusSquareType.NONE) {
                            BoardPalette.StartZoneBorder.toArgb()
                        } else {
                            Color.White.toArgb()
                        }
                        canvas.drawText(label, sx + cell / 2f, sy + cell / 2f - vShift, textPaint)
                    }
                }
            }
        }

        // Selected coordinate spotlight ring
        if (selectedCoord != null && selectedCoord.x in 0 until width && selectedCoord.y in 0 until height) {
            val sx = originX + selectedCoord.x * cell
            val sy = originY + selectedCoord.y * cell
            drawRect(
                color = BoardPalette.CursorOuterRing,
                topLeft = Offset(sx, sy),
                size = Size(cell, cell),
                style = Stroke(width = maxOf(2.5f, cell * 0.12f))
            )
            drawRect(
                color = BoardPalette.CursorInnerRing,
                topLeft = Offset(sx + 1.5f, sy + 1.5f),
                size = Size((cell - 3f).coerceAtLeast(1f), (cell - 3f).coerceAtLeast(1f)),
                style = Stroke(width = maxOf(1.5f, cell * 0.06f))
            )
        }

        // Coordinate headers (Full-Screen Studio)
        if (showHeaders && headerPad > 6f) {
            val canvas = drawContext.canvas.nativeCanvas
            drawRect(Color(0xFFE6E1D6), Offset.Zero, Size(size.width, headerPad))
            drawRect(Color(0xFFE6E1D6), Offset.Zero, Size(headerPad, size.height))
            textPaint.color = Color(0xFF333333).toArgb()
            textPaint.textSize = (min(headerPad * 0.55f, cell * 0.45f)).coerceIn(8f, 20f)
            val vShift = (textPaint.descent() + textPaint.ascent()) / 2f
            val step = if (cell < 18f) 2 else 1
            for (x in 0 until width step step) {
                val cx = originX + x * cell + cell / 2f
                if (cx in headerPad..size.width) {
                    canvas.drawText(BoardPatternTransforms.columnLabel(x), cx, headerPad / 2f - vShift, textPaint)
                }
            }
            for (y in 0 until height step step) {
                val cy = originY + y * cell + cell / 2f
                if (cy in headerPad..size.height) {
                    canvas.drawText("${y + 1}", headerPad / 2f, cy - vShift, textPaint)
                }
            }
        }
    }
}

private fun offsetToBoardCoord(
    offset: Offset,
    canvasWidth: Float,
    canvasHeight: Float,
    boardWidth: Int,
    boardHeight: Int,
    showHeaders: Boolean,
    zoom: Float,
    panOffset: Offset
): Coord? {
    val headerPad = if (showHeaders) min(canvasWidth, canvasHeight) * 0.06f else 0f
    // The fixed coordinate headers are painted over the grid; taps on them don't paint cells.
    if (headerPad > 6f && (offset.x < headerPad || offset.y < headerPad)) return null
    val availW = (canvasWidth - headerPad).coerceAtLeast(1f)
    val availH = (canvasHeight - headerPad).coerceAtLeast(1f)
    val cell = min(availW / boardWidth, availH / boardHeight) * zoom
    val gridW = cell * boardWidth
    val gridH = cell * boardHeight
    val originX = headerPad + (availW - gridW) / 2f + panOffset.x
    val originY = headerPad + (availH - gridH) / 2f + panOffset.y
    val cx = floor((offset.x - originX) / cell).toInt()
    val cy = floor((offset.y - originY) / cell).toInt()
    return if (cx in 0 until boardWidth && cy in 0 until boardHeight) Coord(cx, cy) else null
}

/**
 * Full-screen zoomable Board Pattern Studio dialog for effortless square-by-square editing
 * on boards of any size (4×4 to 100×100).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FullScreenBoardPatternStudioDialog(
    boardName: String,
    width: Int,
    height: Int,
    previewBonuses: Map<Coord, BonusSquareType>,
    customOverrides: Map<Coord, BonusSquareType>,
    selectedBrush: BonusSquareType,
    symmetryMode: PaintSymmetryMode,
    selectedCoord: Coord,
    canUndo: Boolean,
    canRedo: Boolean,
    onBrushChange: (BonusSquareType) -> Unit,
    onSymmetryChange: (PaintSymmetryMode) -> Unit,
    onTapSquare: (Coord) -> Unit,
    onDragStart: () -> Unit,
    onDragSquare: (Coord, Map<Coord, BonusSquareType>) -> Map<Coord, BonusSquareType>,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRotate90: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenImport: () -> Unit,
    onDismiss: () -> Unit
) {
    val accessibility = LocalAccessibilitySettings.current
    val currentOverridesState by rememberUpdatedState(customOverrides)
    var zoom by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    var panMode by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(tr(R.string.bonus_studio_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = "$boardName • ${width}×${height}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, tr(R.string.action_close))
                        }
                    },
                    actions = {
                        IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(48.dp)) {
                            Icon(AppIcons.Undo, tr(R.string.bonus_tool_undo))
                        }
                        IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(48.dp)) {
                            Icon(AppIcons.Replay, tr(R.string.bonus_tool_redo))
                        }
                        IconButton(onClick = onOpenImport, modifier = Modifier.size(48.dp)) {
                            Icon(AppIcons.Download, tr(R.string.pattern_import_btn))
                        }
                        IconButton(onClick = onOpenExport, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Share, tr(R.string.pattern_export_btn))
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Zoom & Pan Control Strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(
                            onClick = {
                                zoom = (zoom - 0.5f).coerceAtLeast(1f)
                                if (zoom <= 1f) {
                                    panOffset = Offset.Zero
                                    panMode = false
                                }
                            },
                            enabled = zoom > 1f,
                            modifier = Modifier.size(44.dp)
                        ) { Icon(AppIcons.Remove, tr(R.string.match_a11y_zoom_out)) }
                        OutlinedButton(
                            onClick = {
                                zoom = 1f
                                panOffset = Offset.Zero
                                panMode = false
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        ) { Text("${tr(R.string.bonus_zoom_fit)} ${(zoom * 100).roundToInt()}%") }
                        FilledTonalIconButton(
                            onClick = { zoom = (zoom + 0.5f).coerceAtMost(4f) },
                            enabled = zoom < 4f,
                            modifier = Modifier.size(44.dp)
                        ) { Icon(Icons.Default.Add, tr(R.string.match_a11y_zoom_in)) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (zoom > 1f) {
                            FilterChip(
                                selected = panMode,
                                onClick = { panMode = !panMode },
                                label = { Text(if (panMode) tr(R.string.bonus_mode_pan) else tr(R.string.bonus_mode_paint)) },
                                modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                            )
                        }
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.action_close))
                        }
                    }
                }

                // Main Zoomable Interactive Canvas
                InteractiveBonusCanvas(
                    width = width,
                    height = height,
                    bonuses = previewBonuses,
                    allowPaint = !panMode,
                    selectedCoord = selectedCoord,
                    showHeaders = true,
                    zoom = zoom,
                    panOffset = panOffset,
                    panMode = panMode,
                    onPanDelta = { delta ->
                        val maxPan = 600f * (zoom - 1f)
                        panOffset = Offset(
                            (panOffset.x + delta.x).coerceIn(-maxPan, maxPan),
                            (panOffset.y + delta.y).coerceIn(-maxPan, maxPan)
                        )
                    },
                    onTapSquare = onTapSquare,
                    onDragStart = onDragStart,
                    onDragSquare = { coord, running ->
                        onDragSquare(coord, running ?: currentOverridesState)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("bonus_studio_canvas")
                )

                // Compact Bottom Tool Dock
                Surface(
                    tonalElevation = 2.dp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BrushPaletteRow(
                            selectedBrush = selectedBrush,
                            highContrast = accessibility.highContrast,
                            onBrushChange = onBrushChange
                        )
                        SymmetrySelectorRow(
                            symmetryMode = symmetryMode,
                            isSquare = width == height,
                            onSymmetryChange = onSymmetryChange
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = onRotate90, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                                Text(tr(R.string.bonus_tool_rotate))
                            }
                            OutlinedButton(onClick = onFlipH, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                                Text(tr(R.string.bonus_tool_flip_h))
                            }
                            OutlinedButton(onClick = onFlipV, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
                                Text(tr(R.string.bonus_tool_flip_v))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Dialog for exporting a standalone board pattern as a Compact Share Code (`CWB1:` + QR),
 * human-editable ASCII Grid, or portable `.json` file via Android SAF (zero permissions).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportBoardPatternDialog(
    pattern: BoardPattern,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val res = LocalAppResources.current
    var format by remember { mutableStateOf(PatternExportFormat.COMPACT) }
    var copied by remember { mutableStateOf(false) }

    val compactCode = remember(pattern) { BoardPatternCodec.encodeCompact(pattern) }
    val asciiText = remember(pattern) { BoardPatternCodec.encodeAsciiGrid(pattern, includeHeader = true) }
    val jsonText = remember(pattern) { BoardPatternCodec.encodeJson(pattern) }

    val activePayload = when (format) {
        PatternExportFormat.COMPACT -> compactCode
        PatternExportFormat.ASCII -> asciiText
        PatternExportFormat.JSON -> jsonText
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val saved = try {
                val stream = context.contentResolver.openOutputStream(uri)
                if (stream == null) {
                    false
                } else {
                    // use {} closes the stream; a failed close throws, so success means fully written.
                    stream.use { out -> out.write(jsonText.toByteArray(Charsets.UTF_8)) }
                    true
                }
            } catch (_: Throwable) {
                false
            }
            Toast.makeText(
                context,
                res.getString(if (saved) R.string.pattern_saved_toast else R.string.export_save_failed_toast),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.pattern_export_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(tr(R.string.pattern_export_desc), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = format == PatternExportFormat.COMPACT,
                        onClick = { format = PatternExportFormat.COMPACT; copied = false },
                        label = { Text(tr(R.string.pattern_format_compact)) }
                    )
                    FilterChip(
                        selected = format == PatternExportFormat.ASCII,
                        onClick = { format = PatternExportFormat.ASCII; copied = false },
                        label = { Text(tr(R.string.pattern_format_ascii)) }
                    )
                    FilterChip(
                        selected = format == PatternExportFormat.JSON,
                        onClick = { format = PatternExportFormat.JSON; copied = false },
                        label = { Text(tr(R.string.pattern_format_json)) }
                    )
                }
                if (format == PatternExportFormat.COMPACT && compactCode.toByteArray(Charsets.UTF_8).size <= 150) {
                    QrCodeCard(
                        url = compactCode,
                        caption = "${pattern.name} (${pattern.width}×${pattern.height})",
                        qrSize = 160.dp,
                        a11yDescription = tr(R.string.pattern_qr_a11y, pattern.name)
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = activePayload,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                if (copied) {
                    Text(
                        text = tr(R.string.pattern_copied_toast),
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        },
        confirmButton = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(activePayload))
                        copied = true
                    },
                    modifier = Modifier.testTag("pattern_export_copy_btn")
                ) {
                    Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.ruleset_share_copy_btn))
                }
                OutlinedButton(
                    onClick = {
                        val safeName = pattern.name.lowercase()
                            .replace(Regex("[^a-z0-9]+"), "-")
                            .trim('-')
                            .ifBlank { "board-pattern" }
                        saveFileLauncher.launch("$safeName-${pattern.width}x${pattern.height}.cwboard.json")
                    },
                    modifier = Modifier.testTag("pattern_export_save_file_btn")
                ) {
                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.pattern_save_file_btn))
                }
                Button(
                    onClick = {
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "${pattern.name} (${pattern.width}×${pattern.height})")
                                putExtra(Intent.EXTRA_TEXT, activePayload)
                            }
                            context.startActivity(Intent.createChooser(intent, null))
                        } catch (_: Throwable) {}
                    },
                    modifier = Modifier.testTag("pattern_export_share_btn")
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr(R.string.ruleset_share_btn))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_close)) }
        }
    )
}

/**
 * Dialog for importing a board pattern from a pasted code (`CWB1:`, JSON, ASCII grid, or `CW2:` ruleset)
 * or an opened `.json` / `.txt` file via SAF, complete with live board preview and fit mode selector.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportBoardPatternDialog(
    currentWidth: Int,
    currentHeight: Int,
    onApplyPattern: (BoardPattern, PatternFitMode) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    var rawText by remember { mutableStateOf("") }
    var fitMode by remember { mutableStateOf(PatternFitMode.RESIZE_TO_PATTERN) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val parsedPattern = remember(rawText) {
        // Reject oversized pasted text before the codec allocates for it.
        if (rawText.isBlank() || rawText.length > MAX_PATTERN_INPUT_CHARS) null
        else runCatching { BoardPatternCodec.decode(rawText) }.getOrNull()
    }
    val importScope = rememberCoroutineScope()
    // Bumped on every file pick and text edit, so a slow read can't overwrite newer input.
    var importGeneration by remember { mutableStateOf(0) }

    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val generation = ++importGeneration
            importScope.launch {
                // Read a bounded prefix off the main thread; anything larger can't be a valid board.
                val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            val bytes = stream.readNBytesCompat(MAX_PATTERN_INPUT_CHARS + 1)
                            if (bytes.size > MAX_PATTERN_INPUT_CHARS) null else bytes.toString(Charsets.UTF_8)
                        }
                    }.getOrNull()
                }
                if (generation != importGeneration) return@launch
                if (!loaded.isNullOrBlank()) {
                    rawText = loaded
                    errorMsg = null
                } else {
                    errorMsg = res.getString(R.string.pattern_import_error)
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.pattern_import_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(tr(R.string.pattern_import_desc), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(
                    onClick = { openFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pattern_import_open_file_btn")
                ) {
                    Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr(R.string.pattern_open_file_btn))
                }
                OutlinedTextField(
                    value = rawText,
                    onValueChange = {
                        importGeneration++
                        rawText = it
                        errorMsg = null
                    },
                    placeholder = { Text(tr(R.string.pattern_import_hint)) },
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pattern_import_text_input")
                )
                if (parsedPattern != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        InteractiveBonusCanvas(
                            width = parsedPattern.width,
                            height = parsedPattern.height,
                            bonuses = parsedPattern.normalizedBonuses(),
                            allowPaint = false,
                            modifier = Modifier.size(96.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(
                                    R.string.pattern_import_preview_meta,
                                    parsedPattern.name,
                                    parsedPattern.width,
                                    parsedPattern.height
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            val bMap = parsedPattern.normalizedBonuses()
                            Text(
                                text = tr(
                                    R.string.bonus_stats_summary,
                                    bMap.values.count { it == BonusSquareType.TRIPLE_WORD },
                                    bMap.values.count { it == BonusSquareType.DOUBLE_WORD },
                                    bMap.values.count { it == BonusSquareType.TRIPLE_LETTER },
                                    bMap.values.count { it == BonusSquareType.DOUBLE_LETTER },
                                    bMap.values.count { it == BonusSquareType.BLOCKED }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (parsedPattern.width != currentWidth || parsedPattern.height != currentHeight) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = fitMode == PatternFitMode.RESIZE_TO_PATTERN,
                                onClick = { fitMode = PatternFitMode.RESIZE_TO_PATTERN },
                                label = { Text(tr(R.string.pattern_fit_resize, parsedPattern.width, parsedPattern.height)) }
                            )
                            FilterChip(
                                selected = fitMode == PatternFitMode.CENTER_ON_BOARD,
                                onClick = { fitMode = PatternFitMode.CENTER_ON_BOARD },
                                label = { Text(tr(R.string.pattern_fit_center, currentWidth, currentHeight)) }
                            )
                            FilterChip(
                                selected = fitMode == PatternFitMode.SCALE_TO_FIT,
                                onClick = { fitMode = PatternFitMode.SCALE_TO_FIT },
                                label = { Text(tr(R.string.pattern_fit_scale, currentWidth, currentHeight)) }
                            )
                        }
                    }
                }
                if (errorMsg != null) {
                    Text(errorMsg!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (parsedPattern != null) {
                        Text(
                            tr(R.string.pattern_import_error_keeps_preview),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val decoded = parsedPattern ?: if (rawText.length > MAX_PATTERN_INPUT_CHARS) null
                        else runCatching { BoardPatternCodec.decode(rawText) }.getOrNull()
                    if (decoded == null) {
                        errorMsg = res.getString(R.string.pattern_import_error)
                    } else {
                        onApplyPattern(decoded, fitMode)
                    }
                },
                modifier = Modifier.testTag("pattern_import_apply_btn")
            ) {
                Text(tr(R.string.pattern_import_apply_btn))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.action_cancel)) }
        }
    )
}
