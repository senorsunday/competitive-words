package com.competitivewords.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.board.BonusLayoutGenerator
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import com.competitivewords.core.util.RulesetCodec
import java.util.UUID
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RulesetEditorScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onProceedToLobby: () -> Unit
) {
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
    var allowReverseH by remember(initial.id) { mutableStateOf(initial.allowReverseHorizontal) }
    var allowReverseV by remember(initial.id) { mutableStateOf(initial.allowReverseVertical) }
    var doubleBidirectional by remember(initial.id) { mutableStateOf(initial.hasOppositeDirections && initial.doubleBidirectionalWords) }
    var triplePalindrome by remember(initial.id) { mutableStateOf(initial.hasOppositeDirections && initial.triplePalindromeWords) }
    var allowStealBlank by remember(initial.id) { mutableStateOf(initial.allowStealBlank) }
    var mysteryBonusSquares by remember(initial.id) { mutableStateOf(initial.mysteryBonusSquares) }
    var handicapBlankEnabled by remember(initial.id) { mutableStateOf(initial.handicapBlankDeficit > 0) }
    // The existing threshold is kept while the switch stays on; 50 is only the default for a new handicap.
    var handicapBlankDeficit by remember(initial.id) { mutableIntStateOf(initial.handicapBlankDeficit) }
    var shiftyIntervalTurns by remember(initial.id) { mutableIntStateOf(initial.shiftyIntervalTurns) }
    var shiftyLineShiftsEnabled by remember(initial.id) { mutableStateOf(initial.shiftyLineShiftsEnabled) }
    var shiftyRingRotationEnabled by remember(initial.id) { mutableStateOf(initial.shiftyRingRotationEnabled) }
    var shiftyRingCenterOnly by remember(initial.id) { mutableStateOf(initial.shiftyRingCenterOnly) }
    val hasOppositeDirs = allowReverseH || allowReverseV
    var bonusKind by remember(initial.id) { mutableStateOf(initial.bonusLayout.kind) }
    var geoPattern by remember(initial.id) { mutableStateOf(initial.bonusLayout.geometricPattern) }
    var bonusDensity by remember(initial.id) { mutableStateOf(initial.bonusLayout.density) }
    var seed by remember(initial.id) { mutableLongStateOf(initial.bonusLayout.seed) }
    var customOverrides by remember(initial.id) { mutableStateOf(initial.bonusLayout.customOverrides) }
    var showShareDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importCodeText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var shareCopied by remember { mutableStateOf(false) }
    var selectedLangs by remember(initial.id) { mutableStateOf(initial.languageCodes.toSet()) }
    var splitDigraphs by remember(initial.id) { mutableStateOf(initial.splitDigraphsInMixedLanguage) }
    var autoScaleBag by remember(initial.id) { mutableStateOf(initial.autoScaleTileBag) }
    var manualBagSize by remember(initial.id) { mutableIntStateOf(initial.targetTileBagSize ?: Ruleset.autoScaledBagSize(width, height)) }
    var customTileDist by remember(initial.id) { mutableStateOf(initial.customTileDistribution) }
    var rackSize by remember(initial.id) { mutableIntStateOf(initial.rackSize) }
    var fullRackBonus by remember(initial.id) { mutableIntStateOf(initial.fullRackBonus) }
    var minSwapBag by remember(initial.id) { mutableIntStateOf(initial.minBagSizeForSwap) }
    var clockMode by remember(initial.id) { mutableStateOf(initial.matchClock.mode) }
    var perTurnSeconds by remember(initial.id) { mutableIntStateOf(initial.matchClock.perTurnSeconds.coerceIn(15, 300)) }
    var chessTotalMinutes by remember(initial.id) { mutableIntStateOf((initial.matchClock.chessTotalSeconds / 60).coerceIn(3, 60)) }
    // The ruleset's exact chess-clock length, kept until the player moves the slider (it may not be
    // a whole number of minutes or may sit outside the slider's range).
    var exactChessSeconds by remember(initial.id) { mutableStateOf<Int?>(initial.matchClock.chessTotalSeconds) }
    var overtimePolicy by remember(initial.id) { mutableStateOf(initial.matchClock.overtimePolicy) }
    var freePlayHonorRules by remember(initial.id) { mutableStateOf(initial.freePlayHonorRules) }
    var challengePolicy by remember(initial.id) { mutableStateOf(initial.challengePolicy) }
    var overrideLock by remember(initial.id) { mutableStateOf(initial.overrideLock) }
    var addedWordsText by remember(initial.id) { mutableStateOf(initial.wordOverrides.addedWords.joinToString(", ")) }
    var bannedWordsText by remember(initial.id) { mutableStateOf(initial.wordOverrides.bannedWords.joinToString(", ")) }

    // Collapsible Advanced section toggles (compact by default on phones)
    var expandBonusSection by rememberSaveable(initial.id) { mutableStateOf(initial.bonusLayout.kind == BonusLayoutKind.CUSTOM) }
    var expandBagSection by rememberSaveable(initial.id) { mutableStateOf(initial.customTileDistribution != null) }
    var expandRulesSection by rememberSaveable(initial.id) { mutableStateOf(false) }
    var expandOverridesSection by rememberSaveable(initial.id) {
        mutableStateOf(initial.wordOverrides.addedWords.isNotEmpty() || initial.wordOverrides.bannedWords.isNotEmpty())
    }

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

    val previewBonuses = remember(width, height, bonusKind, geoPattern, bonusDensity, seed, customOverrides) {
        BonusLayoutGenerator.generate(
            width = width,
            height = height,
            spec = BonusLayoutSpec(
                kind = bonusKind,
                geometricPattern = geoPattern,
                density = bonusDensity,
                seed = seed,
                customOverrides = customOverrides
            )
        )
    }

    fun applyImportedRuleset(imported: Ruleset) {
        width = imported.boardWidth
        height = imported.boardHeight
        wrapH = imported.topology.wrapHorizontal
        wrapV = imported.topology.wrapVertical
        allowReverseH = imported.allowReverseHorizontal
        allowReverseV = imported.allowReverseVertical
        doubleBidirectional = imported.hasOppositeDirections && imported.doubleBidirectionalWords
        triplePalindrome = imported.hasOppositeDirections && imported.triplePalindromeWords
        allowStealBlank = imported.allowStealBlank
        mysteryBonusSquares = imported.mysteryBonusSquares
        handicapBlankEnabled = imported.handicapBlankDeficit > 0
        handicapBlankDeficit = imported.handicapBlankDeficit
        shiftyIntervalTurns = imported.shiftyIntervalTurns
        shiftyLineShiftsEnabled = imported.shiftyLineShiftsEnabled
        shiftyRingRotationEnabled = imported.shiftyRingRotationEnabled
        shiftyRingCenterOnly = imported.shiftyRingCenterOnly
        bonusKind = imported.bonusLayout.kind
        geoPattern = imported.bonusLayout.geometricPattern
        bonusDensity = imported.bonusLayout.density
        seed = imported.bonusLayout.seed
        customOverrides = imported.bonusLayout.customOverrides
        selectedLangs = imported.languageCodes.toSet().ifEmpty { setOf("en") }
        splitDigraphs = imported.splitDigraphsInMixedLanguage
        autoScaleBag = imported.autoScaleTileBag
        manualBagSize = imported.targetTileBagSize ?: Ruleset.autoScaledBagSize(imported.boardWidth, imported.boardHeight)
        customTileDist = imported.customTileDistribution
        rackSize = imported.rackSize
        fullRackBonus = imported.fullRackBonus
        minSwapBag = imported.minBagSizeForSwap
        clockMode = imported.matchClock.mode
        perTurnSeconds = imported.matchClock.perTurnSeconds.coerceIn(15, 300)
        chessTotalMinutes = (imported.matchClock.chessTotalSeconds / 60).coerceIn(3, 60)
        exactChessSeconds = imported.matchClock.chessTotalSeconds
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
                density = bonusDensity,
                seed = seed,
                customOverrides = prunedOverrides
            ),
            languageCodes = langs,
            lexiconRefs = matchingRefs,
            splitDigraphsInMixedLanguage = splitDigraphs,
            autoScaleTileBag = autoScaleBag,
            targetTileBagSize = if (autoScaleBag) null else manualBagSize.coerceIn(12, 10_000),
            customTileDistribution = customTileDist,
            rackSize = rackSize.coerceIn(3, 12),
            fullRackBonus = fullRackBonus.coerceAtLeast(0),
            minBagSizeForSwap = minSwapBag.coerceAtLeast(1),
            matchClock = initial.matchClock.copy(
                mode = clockMode,
                perTurnSeconds = perTurnSeconds.coerceIn(15, 300),
                chessTotalSeconds = exactChessSeconds ?: (chessTotalMinutes.coerceIn(3, 60) * 60),
                overtimePolicy = overtimePolicy
            ),
            wordOverrides = WordOverrideList(id = "custom-${System.currentTimeMillis()}", name = "Ruleset Overrides", addedWords = added, bannedWords = banned),
            overrideLock = overrideLock,
            freePlayHonorRules = freePlayHonorRules,
            challengePolicy = if (freePlayHonorRules) ChallengePolicy.NONE else challengePolicy,
            allowReverseHorizontal = allowReverseH,
            allowReverseVertical = allowReverseV,
            doubleBidirectionalWords = hasOppositeDirs && doubleBidirectional,
            triplePalindromeWords = hasOppositeDirs && triplePalindrome,
            allowStealBlank = allowStealBlank,
            mysteryBonusSquares = mysteryBonusSquares,
            handicapBlankDeficit = if (handicapBlankEnabled) handicapBlankDeficit.takeIf { it > 0 } ?: 50 else 0,
            shiftyIntervalTurns = shiftyIntervalTurns,
            shiftyLineShiftsEnabled = shiftyLineShiftsEnabled,
            shiftyRingRotationEnabled = shiftyRingRotationEnabled,
            shiftyRingCenterOnly = shiftyRingCenterOnly
        )
    }

    // The rules as they were opened or last saved, so Back can tell whether it would drop changes. The
    // override list's id is new on every build, and the dictionaries can still be loading.
    fun rulesToCompare(): Ruleset = buildRuleset().let {
        it.copy(wordOverrides = it.wordOverrides.copy(id = ""), lexiconRefs = emptyList())
    }
    var savedRules by remember(initial.id) { mutableStateOf(rulesToCompare()) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    fun requestBack() {
        if (rulesToCompare() != savedRules) showDiscardConfirm = true else onBack()
    }
    BackHandler { requestBack() }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            modifier = Modifier.testTag("ruleset_discard_dialog"),
            title = { Text(tr(R.string.ruleset_discard_title)) },
            text = { Text(tr(R.string.ruleset_discard_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDiscardConfirm = false
                        onBack()
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("ruleset_discard_btn")
                ) { Text(tr(R.string.dup_leave_confirm_btn)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDiscardConfirm = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.dup_leave_stay_btn)) }
            }
        )
    }

    @Composable
    fun RulesetAccordionCard(
        title: String,
        summary: String,
        expanded: Boolean,
        onToggle: () -> Unit,
        content: @Composable ColumnScope.() -> Unit
    ) {
        val expandedState = tr(R.string.a11y_state_expanded)
        val collapsedState = tr(R.string.a11y_state_collapsed)
        val reduceMotion = LocalAccessibilitySettings.current.reduceMotion
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .semantics {
                            stateDescription = if (expanded) expandedState else collapsedState
                        }
                        .clickable(role = Role.Button, onClick = onToggle)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (expanded) AppIcons.ExpandLess else AppIcons.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AnimatedVisibility(
                    visible = expanded,
                    enter = if (reduceMotion) EnterTransition.None else fadeIn() + expandVertically(),
                    exit = if (reduceMotion) ExitTransition.None else fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content
                    )
                }
            }
        }
    }

    @Composable
    fun QuickSetupSection() {
        val presets = remember(uiState.installedLexicons) {
            com.competitivewords.core.engine.RulesetPresets.allPresets(uiState.installedLexicons)
        }
        val topologyText = AppLocalization.topologyLabel(res, BoardTopology(wrapH, wrapV))
        val langsSummary = selectedLangs.joinToString(", ") { AppLocalization.nativeLanguageName(it) }
        val clockSummary = AppLocalization.clockModeLabel(res, clockMode)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Compact Live Preview Summary Header
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    InteractiveBonusCanvas(
                        width = width,
                        height = height,
                        bonuses = previewBonuses,
                        allowPaint = false,
                        modifier = Modifier
                            .size(96.dp)
                            .clickable { expandBonusSection = true }
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = effectiveName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val reverseSuffix = buildString {
                            if (allowReverseH) append(" ←")
                            if (allowReverseV) append(" ↑")
                            if (hasOppositeDirs && doubleBidirectional) append(" • ↔×2")
                            if (hasOppositeDirs && triplePalindrome) append(" • ×3")
                            if (allowStealBlank) append(" • ⇄")
                            if (mysteryBonusSquares) append(" • ?")
                        }
                        Text(
                            text = "${width}×${height} • $topologyText$reverseSuffix",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$langsSummary • $clockSummary",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 1-Tap Curated Presets Strip
            Text(
                tr(R.string.preset_gallery_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(presets, key = { it.id.name }) { preset ->
                    AssistChip(
                        onClick = { applyImportedRuleset(preset.ruleset) },
                        label = { Text(AppLocalization.presetTitle(res, preset.id)) }
                    )
                }
            }

            // Name Field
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

            // Board Size & Wrap Controls
            Text(
                tr(R.string.ruleset_board_size_heading, width, height, topologyText),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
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

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

            // Word Reading Directions
            Text(
                tr(R.string.ruleset_word_directions_heading),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                tr(R.string.ruleset_word_directions_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = allowReverseH,
                    onClick = {
                        allowReverseH = !allowReverseH
                        if (!allowReverseH && !allowReverseV) {
                            doubleBidirectional = false
                            triplePalindrome = false
                        }
                    },
                    label = { Text(tr(R.string.ruleset_read_left)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("ruleset_read_left_chip")
                )
                FilterChip(
                    selected = allowReverseV,
                    onClick = {
                        allowReverseV = !allowReverseV
                        if (!allowReverseH && !allowReverseV) {
                            doubleBidirectional = false
                            triplePalindrome = false
                        }
                    },
                    label = { Text(tr(R.string.ruleset_read_up)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("ruleset_read_up_chip")
                )
            }

            // Opposite-Direction House Rules (only active when two opposite directions are enabled)
            OutlinedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = tr(R.string.ruleset_bidirectional_house_rules_heading),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (hasOppositeDirs) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!hasOppositeDirs) {
                        Text(
                            text = tr(R.string.ruleset_bidirectional_requires_opposite_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val disabledAlpha = if (LocalAccessibilitySettings.current.highContrast) 0.78f else 0.64f
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tr(R.string.ruleset_double_bidirectional_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (hasOppositeDirs) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = disabledAlpha)
                            )
                            Text(
                                text = tr(R.string.ruleset_double_bidirectional_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasOppositeDirs) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = disabledAlpha)
                            )
                        }
                        Switch(
                            checked = hasOppositeDirs && doubleBidirectional,
                            onCheckedChange = { doubleBidirectional = it },
                            enabled = hasOppositeDirs,
                            modifier = Modifier.testTag("ruleset_double_bidirectional_switch")
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val disabledAlphaPal = if (LocalAccessibilitySettings.current.highContrast) 0.78f else 0.64f
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tr(R.string.ruleset_triple_palindrome_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (hasOppositeDirs) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = disabledAlphaPal)
                            )
                            Text(
                                text = tr(R.string.ruleset_triple_palindrome_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (hasOppositeDirs) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = disabledAlphaPal)
                            )
                        }
                        Switch(
                            checked = hasOppositeDirs && triplePalindrome,
                            onCheckedChange = { triplePalindrome = it },
                            enabled = hasOppositeDirs,
                            modifier = Modifier.testTag("ruleset_triple_palindrome_switch")
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tr(R.string.ruleset_steal_blank_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = tr(R.string.ruleset_steal_blank_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allowStealBlank,
                            onCheckedChange = { allowStealBlank = it },
                            modifier = Modifier.testTag("ruleset_steal_blank_switch")
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tr(R.string.ruleset_mystery_bonuses_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = tr(R.string.ruleset_mystery_bonuses_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = mysteryBonusSquares,
                            onCheckedChange = { mysteryBonusSquares = it },
                            modifier = Modifier.testTag("ruleset_mystery_bonus_switch")
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tr(R.string.ruleset_handicap_blank_title, handicapBlankDeficit.takeIf { it > 0 } ?: 50),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = tr(R.string.ruleset_handicap_blank_desc, handicapBlankDeficit.takeIf { it > 0 } ?: 50),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = handicapBlankEnabled,
                            onCheckedChange = { handicapBlankEnabled = it },
                            modifier = Modifier.testTag("ruleset_handicap_blank_switch")
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tr(R.string.ruleset_shifty_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = tr(R.string.ruleset_shifty_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = shiftyIntervalTurns > 0,
                                onCheckedChange = { enabled ->
                                    shiftyIntervalTurns = if (enabled) {
                                        com.competitivewords.core.engine.ShiftyBoardEngine.DEFAULT_INTERVAL_TURNS
                                    } else {
                                        0
                                    }
                                },
                                modifier = Modifier.testTag("ruleset_shifty_switch")
                            )
                        }
                        if (shiftyIntervalTurns > 0) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (interval in com.competitivewords.core.engine.ShiftyBoardEngine.SUPPORTED_INTERVALS) {
                                    FilterChip(
                                        selected = shiftyIntervalTurns == interval,
                                        onClick = { shiftyIntervalTurns = interval },
                                        label = { Text(tr(R.string.shifty_interval_chip, interval)) },
                                        modifier = Modifier.testTag("ruleset_shifty_interval_$interval")
                                    )
                                }
                            }
                            ShiftyShiftOptionsPanel(
                                lineShiftsEnabled = shiftyLineShiftsEnabled,
                                ringRotationEnabled = shiftyRingRotationEnabled,
                                ringCenterOnly = shiftyRingCenterOnly,
                                tagPrefix = "ruleset_shifty",
                                onChange = { lines, rings, centerOnly ->
                                    shiftyLineShiftsEnabled = lines
                                    shiftyRingRotationEnabled = rings
                                    shiftyRingCenterOnly = centerOnly
                                }
                            )
                        }
                    }
                }
            }

            // Languages
            Text(
                tr(R.string.ruleset_languages_heading),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() }
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (lang in LanguageRegistry.ALL_LANGUAGES.values) {
                    val chosen = lang.code in selectedLangs
                    FilterChip(
                        selected = chosen,
                        onClick = {
                            val languagesBefore = selectedLangs
                            selectedLangs = if (chosen && selectedLangs.size > 1) selectedLangs - lang.code else selectedLangs + lang.code
                            // Custom ratios hold the old languages' letters, so start again from the new ones.
                            if (selectedLangs != languagesBefore) customTileDist = null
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

            // Match Clock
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
                    // An imported clock keeps its exact duration until the slider moves, so show that.
                    exactChessSeconds?.let { secs ->
                        if (secs % 60 == 0) tr(R.string.ruleset_chess_minutes_label, secs / 60)
                        else tr(R.string.ruleset_chess_seconds_label, secs)
                    } ?: tr(R.string.ruleset_chess_minutes_label, chessTotalMinutes),
                    style = MaterialTheme.typography.titleSmall
                )
                Slider(
                    value = chessTotalMinutes.toFloat(),
                    onValueChange = {
                        chessTotalMinutes = it.roundToInt().coerceIn(3, 60)
                        exactChessSeconds = null
                    },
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
        }
    }

    @Composable
    fun AdvancedAccordionsSection() {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // 1. Bonus Layout & Interactive Pattern Studio
            RulesetAccordionCard(
                title = tr(R.string.ruleset_bonus_layout),
                summary = AppLocalization.bonusLayoutKindLabel(res, bonusKind),
                expanded = expandBonusSection,
                onToggle = { expandBonusSection = !expandBonusSection }
            ) {
                BonusLayoutControlsSection(
                    boardName = effectiveName,
                    width = width,
                    height = height,
                    bonusKind = bonusKind,
                    geoPattern = geoPattern,
                    density = bonusDensity,
                    seed = seed,
                    customOverrides = customOverrides,
                    previewBonuses = previewBonuses,
                    onWidthHeightChange = { newW, newH ->
                        width = newW.coerceIn(4, 100)
                        height = newH.coerceIn(4, 100)
                    },
                    onBonusKindChange = { bonusKind = it },
                    onGeoPatternChange = { geoPattern = it },
                    onDensityChange = { bonusDensity = it },
                    onSeedChange = { seed = it },
                    onCustomOverridesChange = { customOverrides = it }
                )
            }

            // 2. Tile Bag, Ratios & Rack Size
            val activeLangList = remember(selectedLangs) { selectedLangs.toList().ifEmpty { listOf("en") } }
            val languageBaseDist = remember(activeLangList, splitDigraphs) {
                LanguageRegistry.mergeLanguages(
                    languageCodes = activeLangList,
                    splitDigraphs = splitDigraphs && activeLangList.size > 1
                )
            }
            val effectiveBagSize = remember(autoScaleBag, manualBagSize, width, height, customTileDist, languageBaseDist) {
                val baseTotal = customTileDist?.totalTiles ?: languageBaseDist.totalTiles
                if (!autoScaleBag) {
                    manualBagSize.coerceIn(12, 10_000)
                } else if (width != 15 || height != 15) {
                    Ruleset.autoScaledBagSize(width, height)
                } else {
                    baseTotal
                }
            }
            val bagSectionSummary = buildString {
                append(
                    if (autoScaleBag) tr(R.string.ruleset_auto_scale_bag, effectiveBagSize)
                    else tr(R.string.ruleset_manual_bag, effectiveBagSize)
                )
                customTileDist?.let { custom ->
                    append(" • ")
                    append(
                        if (custom.totalTiles != effectiveBagSize) {
                            tr(R.string.ruleset_tile_ratios_custom_scaled_summary, custom.totalTiles, effectiveBagSize)
                        } else {
                            tr(R.string.ruleset_tile_ratios_custom_summary, custom.totalTiles)
                        }
                    )
                }
            }
            RulesetAccordionCard(
                title = tr(R.string.ruleset_tray_and_bonus, rackSize, fullRackBonus),
                summary = bagSectionSummary,
                expanded = expandBagSection,
                onToggle = { expandBagSection = !expandBagSection }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                    Switch(checked = autoScaleBag, onCheckedChange = { autoScaleBag = it })
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (autoScaleBag) tr(R.string.ruleset_auto_scale_bag, effectiveBagSize)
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

                TileRatioControlsSection(
                    languageBase = languageBaseDist,
                    customDistribution = customTileDist,
                    effectiveBagSize = effectiveBagSize,
                    onCustomDistributionChange = { customTileDist = it },
                    onUseExactCount = { exactCount ->
                        autoScaleBag = false
                        manualBagSize = exactCount.coerceIn(12, 10_000)
                    }
                )
            }

            // 3. Challenge, Honor & Override Lock Rules
            RulesetAccordionCard(
                title = tr(R.string.ruleset_challenge_heading),
                summary = if (freePlayHonorRules) tr(R.string.ruleset_free_play_title) else AppLocalization.challengePolicyLabel(res, challengePolicy),
                expanded = expandRulesSection,
                onToggle = { expandRulesSection = !expandRulesSection }
            ) {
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
                    Switch(checked = overrideLock, onCheckedChange = { overrideLock = it })
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (overrideLock) tr(R.string.ruleset_override_lock_on)
                        else tr(R.string.ruleset_override_lock_off)
                    )
                }
            }

            // 4. Word Overrides
            val addedCount = addedWordsText.split(",", " ", "\n").count { it.trim().length >= 2 }
            val bannedCount = bannedWordsText.split(",", " ", "\n").count { it.trim().length >= 2 }
            RulesetAccordionCard(
                title = tr(R.string.ruleset_overrides_heading),
                summary = "+$addedCount / −$bannedCount",
                expanded = expandOverridesSection,
                onToggle = { expandOverridesSection = !expandOverridesSection }
            ) {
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
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isCreatingNew) tr(R.string.ruleset_new_title) else tr(R.string.ruleset_edit_title)) },
                navigationIcon = {
                    IconButton(onClick = { requestBack() }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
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
        },
        bottomBar = {
            Surface(
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            viewModel.saveRuleset(buildRuleset())
                            savedRules = rulesToCompare()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 52.dp)
                            .testTag("ruleset_save_button")
                    ) {
                        Text(tr(R.string.ruleset_save_preset), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = {
                            val r = buildRuleset()
                            viewModel.selectRuleset(r)
                            onProceedToLobby()
                        },
                        modifier = Modifier
                            .weight(1.3f)
                            .defaultMinSize(minHeight = 52.dp)
                            .testTag("ruleset_use_in_lobby_button")
                    ) {
                        Text(tr(R.string.ruleset_use_in_lobby), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            if (metrics.useTwoPaneLayout) {
                HingeAwareTwoPaneRow(
                    metrics = metrics,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = metrics.horizontalPadding, vertical = 14.dp),
                    first = {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        ) { QuickSetupSection() }
                    },
                    second = {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        ) { AdvancedAccordionsSection() }
                    }
                )
            } else {
                CenteredReadableColumn {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = metrics.horizontalPadding, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        QuickSetupSection()
                        HorizontalDivider()
                        AdvancedAccordionsSection()
                    }
                }
            }
        }
    }

    if (showShareDialog) {
        val currentRuleset = buildRuleset()
        // A ruleset too large to import can't be shared; say so instead of crashing the editor.
        val shareResult = remember(currentRuleset) { runCatching { RulesetCodec.encode(currentRuleset) } }
        val shareCodeOrNull = shareResult.getOrNull()
        if (shareCodeOrNull == null) {
            AlertDialog(
                onDismissRequest = { showShareDialog = false },
                title = { Text(tr(R.string.ruleset_share_title)) },
                text = { Text(shareResult.exceptionOrNull()?.message.orEmpty()) },
                confirmButton = {
                    TextButton(onClick = { showShareDialog = false }) { Text(tr(R.string.action_close)) }
                }
            )
        } else {
        val shareCode: String = shareCodeOrNull
        AlertDialog(
            onDismissRequest = { showShareDialog = false },
            title = { Text(tr(R.string.ruleset_share_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Larger codes make QR modules too dense to scan reliably, so they're paste-only.
                    val showQr = shareCode.toByteArray(Charsets.UTF_8).size <= 106
                    Text(
                        tr(if (showQr) R.string.ruleset_share_desc else R.string.ruleset_share_desc_paste_only),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (showQr) {
                        QrCodeCard(
                            url = shareCode,
                            caption = currentRuleset.name,
                            qrSize = 180.dp,
                            a11yDescription = tr(R.string.ruleset_qr_a11y, currentRuleset.name)
                        )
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
                    ShareLinkFormatSelector(
                        useWebRedirect = LocalUseWebRedirectLinks.current,
                        onToggle = LocalOnSetUseWebRedirectLinks.current,
                        compact = true,
                        tagPrefix = "ruleset_dialog_link_format"
                    )
                }
            },
            confirmButton = {
                val useWebRedirect = LocalUseWebRedirectLinks.current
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
                        val deepLink = com.competitivewords.core.util.RulesetCodec.buildDeepLink(
                            code = shareCode,
                            format = currentShareLinkFormat(useWebRedirect)
                        )
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, currentRuleset.name)
                                putExtra(Intent.EXTRA_TEXT, deepLink)
                            }
                            context.startActivity(Intent.createChooser(intent, null))
                        } catch (_: Throwable) {}
                    }) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(tr(R.string.ruleset_share_link_btn))
                    }
                    Button(onClick = {
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, currentRuleset.name)
                                putExtra(Intent.EXTRA_TEXT, shareCode)
                            }
                            context.startActivity(Intent.createChooser(intent, null))
                        } catch (_: Throwable) {}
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
