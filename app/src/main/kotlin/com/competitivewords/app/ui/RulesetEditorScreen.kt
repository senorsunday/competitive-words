package com.competitivewords.app.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.RulesetCodec
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.random.Random

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RulesetEditorScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onProceedToLobby: () -> Unit
) {
    val accessibility = LocalAccessibilitySettings.current
    val res = LocalAppResources.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val initial = uiState.activeRuleset
    val isCreatingNew = initial.isBuiltIn
    val editingId = remember(initial.id) { if (isCreatingNew) UUID.randomUUID().toString() else initial.id }

    var width by remember(initial.id) { mutableIntStateOf(initial.boardWidth) }
    var height by remember(initial.id) { mutableIntStateOf(initial.boardHeight) }
    var wrapH by remember(initial.id) { mutableStateOf(initial.topology.wrapHorizontal) }
    var wrapV by remember(initial.id) { mutableStateOf(initial.topology.wrapVertical) }
    var bonusKind by remember(initial.id) { mutableStateOf(initial.bonusLayout.kind) }
    var geoPattern by remember(initial.id) { mutableStateOf(initial.bonusLayout.geometricPattern) }
    var seed by remember(initial.id) { mutableLongStateOf(initial.bonusLayout.seed) }
    var customOverrides by remember(initial.id) { mutableStateOf(initial.bonusLayout.customOverrides) }
    var selectedBrush by remember { mutableStateOf(BonusSquareType.DOUBLE_WORD) }
    var mirrorSymmetry by remember { mutableStateOf(true) }
    var showShareDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importCodeText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var shareCopied by remember { mutableStateOf(false) }
    var selectedLangs by remember(initial.id) { mutableStateOf(initial.languageCodes.toSet()) }
    var splitDigraphs by remember(initial.id) { mutableStateOf(initial.splitDigraphsInMixedLanguage) }
    var autoScaleBag by remember(initial.id) { mutableStateOf(initial.autoScaleTileBag) }
    var manualBagSize by remember(initial.id) { mutableIntStateOf(initial.targetTileBagSize ?: Ruleset.autoScaledBagSize(width, height)) }
    var rackSize by remember(initial.id) { mutableIntStateOf(initial.rackSize) }
    var fullRackBonus by remember(initial.id) { mutableIntStateOf(initial.fullRackBonus) }
    var minSwapBag by remember(initial.id) { mutableIntStateOf(initial.minBagSizeForSwap) }
    var clockMode by remember(initial.id) { mutableStateOf(initial.matchClock.mode) }
    var perTurnSeconds by remember(initial.id) { mutableIntStateOf(initial.matchClock.perTurnSeconds.coerceIn(15, 300)) }
    var chessTotalMinutes by remember(initial.id) { mutableIntStateOf((initial.matchClock.chessTotalSeconds / 60).coerceIn(3, 60)) }
    var overtimePolicy by remember(initial.id) { mutableStateOf(initial.matchClock.overtimePolicy) }
    var freePlayHonorRules by remember(initial.id) { mutableStateOf(initial.freePlayHonorRules) }
    var challengePolicy by remember(initial.id) { mutableStateOf(initial.challengePolicy) }
    var overrideLock by remember(initial.id) { mutableStateOf(initial.overrideLock) }
    var addedWordsText by remember(initial.id) { mutableStateOf(initial.wordOverrides.addedWords.joinToString(", ")) }
    var bannedWordsText by remember(initial.id) { mutableStateOf(initial.wordOverrides.bannedWords.joinToString(", ")) }

    var nameManuallyEdited by remember(initial.id) { mutableStateOf(!isCreatingNew) }
    var manualName by remember(initial.id) { mutableStateOf(if (isCreatingNew) "" else initial.name) }
    val autoName = Ruleset.autoGeneratedName(
        width = width,
        height = height,
        topology = BoardTopology(wrapHorizontal = wrapH, wrapVertical = wrapV),
        bonusKind = bonusKind,
        languageCodes = selectedLangs.toList().ifEmpty { listOf("en") }
    )
    val effectiveName = if (nameManuallyEdited && manualName.isNotBlank()) manualName else autoName

    val previewBonuses = remember(width, height, bonusKind, geoPattern, seed, customOverrides) {
        BonusLayoutGenerator.generate(
            width = width,
            height = height,
            spec = BonusLayoutSpec(
                kind = bonusKind,
                geometricPattern = geoPattern,
                seed = seed,
                customOverrides = customOverrides
            )
        )
    }

    fun paintSquare(coord: Coord) {
        if (coord.x !in 0 until width || coord.y !in 0 until height) return
        val targets = if (mirrorSymmetry) {
            listOf(
                coord,
                Coord(width - 1 - coord.x, coord.y),
                Coord(coord.x, height - 1 - coord.y),
                Coord(width - 1 - coord.x, height - 1 - coord.y)
            ).distinct()
        } else {
            listOf(coord)
        }
        val next = customOverrides.toMutableMap()
        for (c in targets) {
            next[c] = selectedBrush
        }
        customOverrides = next
    }

    fun applyImportedRuleset(imported: Ruleset) {
        width = imported.boardWidth
        height = imported.boardHeight
        wrapH = imported.topology.wrapHorizontal
        wrapV = imported.topology.wrapVertical
        bonusKind = imported.bonusLayout.kind
        geoPattern = imported.bonusLayout.geometricPattern
        seed = imported.bonusLayout.seed
        customOverrides = imported.bonusLayout.customOverrides
        selectedLangs = imported.languageCodes.toSet().ifEmpty { setOf("en") }
        splitDigraphs = imported.splitDigraphsInMixedLanguage
        autoScaleBag = imported.autoScaleTileBag
        manualBagSize = imported.targetTileBagSize ?: Ruleset.autoScaledBagSize(imported.boardWidth, imported.boardHeight)
        rackSize = imported.rackSize
        fullRackBonus = imported.fullRackBonus
        minSwapBag = imported.minBagSizeForSwap
        clockMode = imported.matchClock.mode
        perTurnSeconds = imported.matchClock.perTurnSeconds.coerceIn(15, 300)
        chessTotalMinutes = (imported.matchClock.chessTotalSeconds / 60).coerceIn(3, 60)
        overtimePolicy = imported.matchClock.overtimePolicy
        freePlayHonorRules = imported.freePlayHonorRules
        challengePolicy = imported.challengePolicy
        overrideLock = imported.overrideLock
        addedWordsText = imported.wordOverrides.addedWords.joinToString(", ")
        bannedWordsText = imported.wordOverrides.bannedWords.joinToString(", ")
        manualName = imported.name
        nameManuallyEdited = true
    }

    fun buildRuleset(): Ruleset {
        val added = addedWordsText.split(",", " ", "\n").map { it.trim().uppercase() }.filter { it.length >= 2 }.toSet()
        val banned = bannedWordsText.split(",", " ", "\n").map { it.trim().uppercase() }.filter { it.length >= 2 }.toSet()
        val langs = selectedLangs.toList().ifEmpty { listOf("en") }
        val matchingRefs = uiState.installedLexicons.filter { it.languageCode in langs }
            .ifEmpty { uiState.installedLexicons.take(1) }
        val cleanName = Ruleset.sanitizeName(effectiveName).ifBlank { autoName }
        val prunedOverrides = customOverrides.filterKeys { it.x in 0 until width && it.y in 0 until height }
        return Ruleset(
            id = editingId,
            name = cleanName,
            boardWidth = width,
            boardHeight = height,
            topology = BoardTopology(wrapHorizontal = wrapH, wrapVertical = wrapV),
            bonusLayout = BonusLayoutSpec(
                kind = bonusKind,
                geometricPattern = geoPattern,
                seed = seed,
                customOverrides = prunedOverrides
            ),
            languageCodes = langs,
            lexiconRefs = matchingRefs,
            splitDigraphsInMixedLanguage = splitDigraphs,
            autoScaleTileBag = autoScaleBag,
            targetTileBagSize = if (autoScaleBag) null else manualBagSize.coerceIn(12, 10_000),
            rackSize = rackSize.coerceIn(3, 12),
            fullRackBonus = fullRackBonus.coerceAtLeast(0),
            minBagSizeForSwap = minSwapBag.coerceAtLeast(1),
            matchClock = initial.matchClock.copy(
                mode = clockMode,
                perTurnSeconds = perTurnSeconds.coerceIn(15, 300),
                chessTotalSeconds = chessTotalMinutes.coerceIn(3, 60) * 60,
                overtimePolicy = overtimePolicy
            ),
            wordOverrides = WordOverrideList(id = "custom-${System.currentTimeMillis()}", name = "Ruleset Overrides", addedWords = added, bannedWords = banned),
            overrideLock = overrideLock,
            freePlayHonorRules = freePlayHonorRules,
            challengePolicy = if (freePlayHonorRules) ChallengePolicy.NONE else challengePolicy
        )
    }

    @Composable
    fun BoardConfigSection() {
        val presets = remember(uiState.installedLexicons) {
            com.competitivewords.core.engine.RulesetPresets.allPresets(uiState.installedLexicons)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                tr(R.string.preset_gallery_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() }
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                presets.forEach { preset ->
                    AssistChip(
                        onClick = { applyImportedRuleset(preset.ruleset) },
                        label = { Text(AppLocalization.presetTitle(res, preset.id)) }
                    )
                }
            }
            HorizontalDivider()
            OutlinedTextField(
                value = if (nameManuallyEdited) manualName else autoName,
                onValueChange = { raw ->
                    val singleLine = raw.replace("\r", "").replace("\n", "")
                    if (singleLine.isEmpty()) {
                        nameManuallyEdited = false
                        manualName = ""
                    } else {
                        nameManuallyEdited = true
                        manualName = singleLine
                    }
                },
                label = { Text(tr(R.string.ruleset_name_label)) },
                supportingText = {
                    Text(
                        if (nameManuallyEdited) tr(R.string.ruleset_name_custom_hint)
                        else tr(R.string.ruleset_name_auto_hint)
                    )
                },
                singleLine = true,
                maxLines = 1,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                tr(
                    R.string.ruleset_board_size_heading,
                    width,
                    height,
                    AppLocalization.topologyLabel(res, BoardTopology(wrapH, wrapV))
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = { width = (width - 1).coerceAtLeast(4) },
                    enabled = width > 4,
                    modifier = Modifier.size(48.dp)
                ) { Icon(AppIcons.Remove, tr(R.string.ruleset_a11y_dec_width)) }
                Text(tr(R.string.ruleset_width_label, width), style = MaterialTheme.typography.titleSmall)
                FilledTonalIconButton(
                    onClick = { width = (width + 1).coerceAtMost(100) },
                    enabled = width < 100,
                    modifier = Modifier.size(48.dp)
                ) { Icon(Icons.Default.Add, tr(R.string.ruleset_a11y_inc_width)) }
            }
            Slider(value = width.toFloat(), onValueChange = { width = it.roundToInt() }, valueRange = 4f..100f)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = { height = (height - 1).coerceAtLeast(4) },
                    enabled = height > 4,
                    modifier = Modifier.size(48.dp)
                ) { Icon(AppIcons.Remove, tr(R.string.ruleset_a11y_dec_height)) }
                Text(tr(R.string.ruleset_height_label, height), style = MaterialTheme.typography.titleSmall)
                FilledTonalIconButton(
                    onClick = { height = (height + 1).coerceAtMost(100) },
                    enabled = height < 100,
                    modifier = Modifier.size(48.dp)
                ) { Icon(Icons.Default.Add, tr(R.string.ruleset_a11y_inc_height)) }
            }
            Slider(value = height.toFloat(), onValueChange = { height = it.roundToInt() }, valueRange = 4f..100f)

            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = wrapH,
                    onClick = { wrapH = !wrapH },
                    label = { Text(tr(R.string.ruleset_wrap_h)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                )
                FilterChip(
                    selected = wrapV,
                    onClick = { wrapV = !wrapV },
                    label = { Text(tr(R.string.ruleset_wrap_v)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                )
            }

            // Live Board Bonus Layout Preview & Interactive Painter (Issue #19)
            val previewA11y = tr(R.string.ruleset_a11y_preview, width, height)
            val canvasSizeDp = if (bonusKind == BonusLayoutKind.CUSTOM) 216.dp else 136.dp
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .size(canvasSizeDp)
                        .background(Color(0xFFF3EFE6), RoundedCornerShape(8.dp))
                        .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                        .pointerInput(width, height, selectedBrush, mirrorSymmetry, customOverrides) {
                            detectTapGestures { offset ->
                                val cx = floor(offset.x / (size.width.toFloat() / width)).toInt().coerceIn(0, width - 1)
                                val cy = floor(offset.y / (size.height.toFloat() / height)).toInt().coerceIn(0, height - 1)
                                paintSquare(Coord(cx, cy))
                            }
                        }
                        .semantics { contentDescription = previewA11y }
                ) {
                    val cw = size.width / width
                    val ch = size.height / height
                    for ((c, b) in previewBonuses) {
                        drawRect(
                            BoardPalette.bonusColor(b, dark = false, highContrast = accessibility.highContrast),
                            Offset(c.x * cw, c.y * ch),
                            Size(maxOf(1.5f, cw), maxOf(1.5f, ch))
                        )
                    }
                    if (width <= 25 && height <= 25) {
                        val gridColor = Color(0x33000000)
                        for (gx in 1 until width) {
                            drawLine(gridColor, Offset(gx * cw, 0f), Offset(gx * cw, size.height), strokeWidth = 1f)
                        }
                        for (gy in 1 until height) {
                            drawLine(gridColor, Offset(0f, gy * ch), Offset(size.width, gy * ch), strokeWidth = 1f)
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr(R.string.ruleset_bonus_layout), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (kind in BonusLayoutKind.values()) {
                            FilterChip(
                                selected = bonusKind == kind,
                                onClick = { bonusKind = kind },
                                label = { Text(AppLocalization.bonusLayoutKindLabel(res, kind)) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }
                    if (bonusKind == BonusLayoutKind.SYMMETRIC_RANDOM || bonusKind == BonusLayoutKind.FULLY_RANDOM) {
                        OutlinedButton(
                            onClick = { seed = Random.nextLong() },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.Casino, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.ruleset_reroll_random))
                        }
                    }
                }
            }

            if (bonusKind == BonusLayoutKind.CUSTOM) {
                Surface(
                    tonalElevation = 2.dp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr(R.string.ruleset_painter_title), style = MaterialTheme.typography.titleSmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val brushes = listOf(
                                BonusSquareType.DOUBLE_LETTER to "2L",
                                BonusSquareType.TRIPLE_LETTER to "3L",
                                BonusSquareType.DOUBLE_WORD to "2W",
                                BonusSquareType.TRIPLE_WORD to "3W",
                                BonusSquareType.NONE to tr(R.string.ruleset_painter_erase)
                            )
                            for ((brush, label) in brushes) {
                                FilterChip(
                                    selected = selectedBrush == brush,
                                    onClick = { selectedBrush = brush },
                                    label = { Text(label) },
                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(checked = mirrorSymmetry, onCheckedChange = { mirrorSymmetry = it })
                                Spacer(Modifier.width(8.dp))
                                Text(tr(R.string.ruleset_painter_symmetry), style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { customOverrides = emptyMap() }) {
                                Text(tr(R.string.ruleset_painter_clear))
                            }
                        }
                    }
                }
            }

            if (bonusKind == BonusLayoutKind.REPEATING_GEOMETRIC) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (pat in GeometricPattern.values()) {
                        FilterChip(
                            selected = geoPattern == pat,
                            onClick = { geoPattern = pat },
                            label = { Text(AppLocalization.geometricPatternLabel(res, pat)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun TilesAndRulesSection() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                tr(R.string.ruleset_languages_heading),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (lang in LanguageRegistry.ALL_LANGUAGES.values) {
                    val chosen = lang.code in selectedLangs
                    FilterChip(
                        selected = chosen,
                        onClick = {
                            selectedLangs = if (chosen && selectedLangs.size > 1) selectedLangs - lang.code else selectedLangs + lang.code
                        },
                        label = { Text(AppLocalization.nativeLanguageName(lang.code)) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    )
                }
            }

            val installedLangCodes = remember(uiState.installedLexicons) {
                uiState.installedLexicons.map { it.languageCode }.toSet()
            }
            val missingDictLangs = selectedLangs.filterNot { it in installedLangCodes }
            if (missingDictLangs.isNotEmpty() && !freePlayHonorRules) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = tr(
                            R.string.ruleset_missing_dict_warning,
                            missingDictLangs.joinToString(", ") { AppLocalization.nativeLanguageName(it) }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Switch(checked = freePlayHonorRules, onCheckedChange = { freePlayHonorRules = it })
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(tr(R.string.ruleset_free_play_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        tr(R.string.ruleset_free_play_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!freePlayHonorRules) {
                Text(
                    tr(R.string.ruleset_challenge_heading),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() }
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (policy in ChallengePolicy.values()) {
                        FilterChip(
                            selected = challengePolicy == policy,
                            onClick = { challengePolicy = policy },
                            label = { Text(AppLocalization.challengePolicyLabel(res, policy)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Switch(checked = autoScaleBag, onCheckedChange = { autoScaleBag = it })
                Spacer(Modifier.width(10.dp))
                Text(
                    if (autoScaleBag) tr(R.string.ruleset_auto_scale_bag, Ruleset.autoScaledBagSize(width, height))
                    else tr(R.string.ruleset_manual_bag, manualBagSize)
                )
            }
            if (!autoScaleBag) {
                Slider(
                    value = manualBagSize.toFloat(),
                    onValueChange = { manualBagSize = it.roundToInt() },
                    valueRange = 20f..10000f
                )
            }

            Text(
                tr(R.string.ruleset_tray_and_bonus, rackSize, fullRackBonus),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilledTonalIconButton(
                    onClick = { rackSize = (rackSize - 1).coerceAtLeast(3) },
                    enabled = rackSize > 3,
                    modifier = Modifier.size(48.dp)
                ) { Icon(AppIcons.Remove, tr(R.string.ruleset_a11y_dec_tray)) }
                Text(tr(R.string.ruleset_tray_letters, rackSize), style = MaterialTheme.typography.titleSmall)
                FilledTonalIconButton(
                    onClick = { rackSize = (rackSize + 1).coerceAtMost(12) },
                    enabled = rackSize < 12,
                    modifier = Modifier.size(48.dp)
                ) { Icon(Icons.Default.Add, tr(R.string.ruleset_a11y_inc_tray)) }
            }
            Slider(value = rackSize.toFloat(), onValueChange = { rackSize = it.roundToInt() }, valueRange = 3f..12f, steps = 8)

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (mode in MatchClockMode.values()) {
                    FilterChip(
                        selected = clockMode == mode,
                        onClick = { clockMode = mode },
                        label = { Text(AppLocalization.clockModeLabel(res, mode)) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    )
                }
            }
            if (clockMode == MatchClockMode.PER_TURN) {
                Text(
                    tr(R.string.ruleset_turn_seconds_label, perTurnSeconds),
                    style = MaterialTheme.typography.titleSmall
                )
                Slider(
                    value = perTurnSeconds.toFloat(),
                    onValueChange = { perTurnSeconds = ((it / 15f).roundToInt() * 15).coerceIn(15, 300) },
                    valueRange = 15f..300f,
                    steps = 18
                )
            } else if (clockMode == MatchClockMode.CHESS_CLOCK) {
                Text(
                    tr(R.string.ruleset_chess_minutes_label, chessTotalMinutes),
                    style = MaterialTheme.typography.titleSmall
                )
                Slider(
                    value = chessTotalMinutes.toFloat(),
                    onValueChange = { chessTotalMinutes = it.roundToInt().coerceIn(3, 60) },
                    valueRange = 3f..60f
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (policy in ChessOvertimePolicy.values()) {
                        FilterChip(
                            selected = overtimePolicy == policy,
                            onClick = { overtimePolicy = policy },
                            label = { Text(AppLocalization.overtimePolicyLabel(res, policy)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        )
                    }
                }
            }

            HorizontalDivider()

            Text(
                tr(R.string.ruleset_overrides_heading),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() }
            )
            OutlinedTextField(
                value = addedWordsText,
                onValueChange = { addedWordsText = it },
                label = { Text(tr(R.string.ruleset_added_words_label)) },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = bannedWordsText,
                onValueChange = { bannedWordsText = it },
                label = { Text(tr(R.string.ruleset_banned_words_label)) },
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Switch(checked = overrideLock, onCheckedChange = { overrideLock = it })
                Spacer(Modifier.width(10.dp))
                Text(
                    if (overrideLock) tr(R.string.ruleset_override_lock_on)
                    else tr(R.string.ruleset_override_lock_off)
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = { viewModel.saveRuleset(buildRuleset()) },
                    modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 48.dp)
                ) { Text(tr(R.string.ruleset_save_preset)) }
                Button(
                    onClick = {
                        val r = buildRuleset()
                        viewModel.selectRuleset(r)
                        onProceedToLobby()
                    },
                    modifier = Modifier.defaultMinSize(minWidth = 140.dp, minHeight = 48.dp)
                ) { Text(tr(R.string.ruleset_use_in_lobby)) }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isCreatingNew) tr(R.string.ruleset_new_title) else tr(R.string.ruleset_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            importCodeText = ""
                            importError = null
                            showImportDialog = true
                        },
                        modifier = Modifier.size(48.dp)
                    ) { Icon(AppIcons.Download, tr(R.string.ruleset_import_btn)) }
                    IconButton(
                        onClick = {
                            shareCopied = false
                            showShareDialog = true
                        },
                        modifier = Modifier.size(48.dp)
                    ) { Icon(Icons.Default.Share, tr(R.string.ruleset_share_btn)) }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            if (metrics.useTwoPaneLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = metrics.horizontalPadding, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(metrics.paneSpacing)
                ) {
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    ) { BoardConfigSection() }
                    Column(
                        modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    ) { TilesAndRulesSection() }
                }
            } else {
                CenteredReadableColumn {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = metrics.horizontalPadding, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        BoardConfigSection()
                        HorizontalDivider()
                        TilesAndRulesSection()
                    }
                }
            }
        }
    }

    if (showShareDialog) {
        val currentRuleset = buildRuleset()
        val shareCode = remember(currentRuleset) { RulesetCodec.encode(currentRuleset) }
        AlertDialog(
            onDismissRequest = { showShareDialog = false },
            title = { Text(tr(R.string.ruleset_share_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(tr(R.string.ruleset_share_desc), style = MaterialTheme.typography.bodySmall)
                    if (shareCode.toByteArray(Charsets.UTF_8).size <= 106) {
                        QrCodeCard(url = shareCode, caption = currentRuleset.name, qrSize = 180.dp)
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = shareCode,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp),
                            maxLines = 4
                        )
                    }
                    if (shareCopied) {
                        Text(
                            tr(R.string.ruleset_share_copied),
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
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(shareCode))
                        shareCopied = true
                    }) {
                        Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.ruleset_share_copy_btn))
                    }
                    OutlinedButton(onClick = {
                        val deepLink = "competitivewords://ruleset?data=${android.net.Uri.encode(shareCode)}"
                        runCatching {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, currentRuleset.name)
                                putExtra(Intent.EXTRA_TEXT, deepLink)
                            }
                            context.startActivity(Intent.createChooser(intent, null))
                        }
                    }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.ruleset_share_link_btn))
                    }
                    Button(onClick = {
                        runCatching {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, currentRuleset.name)
                                putExtra(Intent.EXTRA_TEXT, shareCode)
                            }
                            context.startActivity(Intent.createChooser(intent, null))
                        }
                    }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.ruleset_share_btn))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showShareDialog = false }) { Text(tr(R.string.action_close)) }
            }
        )
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text(tr(R.string.ruleset_import_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = importCodeText,
                        onValueChange = {
                            importCodeText = it
                            importError = null
                        },
                        placeholder = { Text(tr(R.string.ruleset_import_hint)) },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    importError?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val decoded = runCatching { RulesetCodec.decode(importCodeText) }.getOrNull()
                    if (decoded == null) {
                        importError = res.getString(R.string.ruleset_import_error)
                    } else {
                        val matchingRefs = uiState.installedLexicons.filter { it.languageCode in decoded.languageCodes }
                            .ifEmpty { uiState.installedLexicons.take(1) }
                        val resolved = decoded.copy(lexiconRefs = matchingRefs)
                        applyImportedRuleset(resolved)
                        viewModel.saveRuleset(resolved)
                        showImportDialog = false
                    }
                }) { Text(tr(R.string.ruleset_import_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) { Text(tr(R.string.action_cancel)) }
            }
        )
    }
}
