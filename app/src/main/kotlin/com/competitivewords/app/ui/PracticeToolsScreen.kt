package com.competitivewords.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.WordBankEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PracticeToolsScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val lexicons = uiState.installedLexicons
    var selectedLexId by remember(lexicons) {
        mutableStateOf(
            uiState.activeRuleset.lexiconRefs.firstOrNull()?.id
                ?: lexicons.firstOrNull()?.id.orEmpty()
        )
    }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Rack Trainer, 1 = Coach Lab

    // Rack Trainer state
    var challenge by remember { mutableStateOf<RackPracticeEngine.PracticeChallenge?>(null) }
    var practiceMode by remember { mutableStateOf(RackPracticeEngine.PracticeMode.STANDARD) }
    var practiceRackSize by remember { mutableIntStateOf(7) }
    var practiceIncludeBlank by remember { mutableStateOf(false) }
    var blitzMode by remember { mutableStateOf(false) }
    var blitzRunning by remember { mutableStateOf(false) }
    var blitzFinished by remember { mutableStateOf(false) }
    var blitzSecondsLeft by remember { mutableIntStateOf(60) }
    var blitzScore by remember { mutableIntStateOf(0) }
    var blitzWordsFound by remember { mutableIntStateOf(0) }
    var blitzStreak by remember { mutableIntStateOf(0) }
    var loadingRack by remember { mutableStateOf(false) }
    var guessInput by remember { mutableStateOf("") }
    var foundWords by remember { mutableStateOf<List<RackPracticeEngine.ScoredPracticeWord>>(emptyList()) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var feedbackPositive by remember { mutableStateOf(true) }
    var revealTop by remember { mutableStateOf(false) }
    // One owner for rack loads: a newer request cancels the older one, so only the latest result
    // can set the rack or clear loadingRack.
    var rackJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val practiceRes = LocalAppResources.current

    fun launchRackLoad(load: suspend () -> RackPracticeEngine.PracticeChallenge?) {
        rackJob?.cancel()
        rackJob = scope.launch {
            try {
                val loaded = load()
                challenge = loaded
                if (loaded != null && loaded.isUnavailable) {
                    feedbackPositive = false
                    feedbackMsg = practiceRes.getString(R.string.practice_rack_unavailable)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("PracticeTools", "Could not load practice rack", e)
                feedbackPositive = false
                feedbackMsg = practiceRes.getString(R.string.practice_dictionary_load_failed)
            } finally {
                if (rackJob === kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]) {
                    loadingRack = false
                }
            }
        }
    }

    LaunchedEffect(blitzMode, blitzRunning) {
        if (blitzMode && blitzRunning) {
            while (blitzRunning && blitzSecondsLeft > 0) {
                delay(1_000L)
                blitzSecondsLeft = (blitzSecondsLeft - 1).coerceAtLeast(0)
            }
            if (blitzRunning && blitzSecondsLeft == 0) {
                blitzRunning = false
                blitzFinished = true
                if (blitzScore > 0) {
                    viewModel.recordBlitzScore(blitzScore)
                }
            }
        }
    }

    fun loadNewRack(
        lexId: String,
        mode: RackPracticeEngine.PracticeMode = practiceMode,
        rackSize: Int = practiceRackSize,
        includeBlank: Boolean = practiceIncludeBlank
    ) {
        if (lexId.isBlank()) return
        loadingRack = true
        revealTop = false
        foundWords = emptyList()
        guessInput = ""
        feedbackMsg = null
        launchRackLoad {
            viewModel.generatePracticeChallenge(
                lexiconId = lexId,
                mode = mode,
                rackSize = rackSize,
                includeBlank = includeBlank
            )
        }
    }

    /** Blitz always deals seven-tile STANDARD racks with no blank, whatever the trainer is set to. */
    fun loadBlitzRack(lexId: String) = loadNewRack(
        lexId,
        mode = RackPracticeEngine.PracticeMode.STANDARD,
        rackSize = BLITZ_RACK_SIZE,
        includeBlank = false
    )

    fun loadStudyRackForWord(entry: WordBankEntry) {
        val targetLexId = lexicons.firstOrNull {
            it.languageCode.equals(entry.languageCode, ignoreCase = true)
        }?.id ?: selectedLexId
        if (targetLexId.isBlank()) return
        selectedLexId = targetLexId
        selectedTab = 0
        blitzMode = false
        blitzRunning = false
        blitzFinished = false
        loadingRack = true
        revealTop = false
        foundWords = emptyList()
        guessInput = ""
        feedbackMsg = null
        launchRackLoad { viewModel.generatePracticeChallengeForWord(targetLexId, entry) }
    }

    // Consume any word-drill request sent from Personal Word Bank, otherwise auto-load an initial rack
    LaunchedEffect(selectedTab, selectedLexId) {
        val pendingWord = viewModel.consumePendingPracticeWordDrill()
        if (pendingWord != null) {
            loadStudyRackForWord(pendingWord)
        } else if (selectedTab == 0 && challenge == null && !loadingRack && selectedLexId.isNotBlank()) {
            loadNewRack(selectedLexId)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.practice_tools_screen_title),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.action_back))
                    }
                }
            )
        }
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Lexicon selector strip
            if (lexicons.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(lexicons, key = { it.id }) { ref ->
                        FilterChip(
                            selected = selectedLexId == ref.id,
                            onClick = {
                                if (selectedLexId != ref.id) {
                                    selectedLexId = ref.id
                                    challenge = null
                                    if (selectedTab == 0) loadNewRack(ref.id)
                                }
                            },
                            label = { Text(ref.displayName, maxLines = 1) }
                        )
                    }
                }
            }

            // Tab Switcher (Rack Trainer, Coach Lab)
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            tr(R.string.practice_tab_drill),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("practice_tab_drill")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            tr(R.string.practice_tab_coach_lab),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("practice_tab_coach_lab")
                )
            }

            if (selectedTab == 0) {
                // --- Rack / Anagram Trainer Tab ---
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            tr(R.string.practice_drill_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            tr(R.string.practice_drill_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                Triple(RackPracticeEngine.PracticeMode.STANDARD, R.string.practice_mode_standard, "practice_mode_standard_chip"),
                                Triple(RackPracticeEngine.PracticeMode.BINGO_HUNTER, R.string.practice_mode_bingo_hunter, "practice_mode_bingo_chip"),
                                Triple(RackPracticeEngine.PracticeMode.HIGH_VALUE_DUMP, R.string.practice_mode_heavy_dump, "practice_mode_heavy_chip"),
                                Triple(RackPracticeEngine.PracticeMode.MIRROR_PALINDROME, R.string.practice_mode_mirror, "practice_mode_mirror_chip")
                            ).forEach { (modeVal, labelRes, tag) ->
                                FilterChip(
                                    selected = !blitzMode && practiceMode == modeVal,
                                    onClick = {
                                        // Leaving Blitz always deals a trainer rack: Blitz used its own fixed settings.
                                        val wasBlitz = blitzMode
                                        blitzMode = false
                                        blitzRunning = false
                                        blitzFinished = false
                                        if (wasBlitz || practiceMode != modeVal || challenge == null) {
                                            practiceMode = modeVal
                                            loadNewRack(selectedLexId, modeVal, practiceRackSize, practiceIncludeBlank)
                                        }
                                    },
                                    label = { Text(tr(labelRes), fontWeight = FontWeight.SemiBold) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag(tag)
                                )
                            }
                            FilterChip(
                                selected = blitzMode,
                                onClick = {
                                    if (!blitzMode) {
                                        blitzMode = true
                                        blitzRunning = false
                                        blitzFinished = false
                                        blitzSecondsLeft = 60
                                        blitzScore = 0
                                        blitzWordsFound = 0
                                        blitzStreak = 0
                                    }
                                },
                                label = { Text(tr(R.string.blitz_sprint_title), fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("practice_mode_blitz_chip")
                            )
                        }

                        // Configurable Rack Size (6..9) and Blank Tile (?) toggle
                        if (!blitzMode) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(6, 7, 8, 9).forEach { sz ->
                                    FilterChip(
                                        selected = practiceRackSize == sz,
                                        onClick = {
                                            if (practiceRackSize != sz) {
                                                practiceRackSize = sz
                                                loadNewRack(selectedLexId, practiceMode, sz, practiceIncludeBlank)
                                            }
                                        },
                                        label = { Text(tr(R.string.practice_rack_size_chip, sz), fontWeight = FontWeight.SemiBold) },
                                        modifier = Modifier.testTag("practice_rack_size_$sz")
                                    )
                                }
                                FilterChip(
                                    selected = practiceIncludeBlank,
                                    onClick = {
                                        val nextBlank = !practiceIncludeBlank
                                        practiceIncludeBlank = nextBlank
                                        loadNewRack(selectedLexId, practiceMode, practiceRackSize, nextBlank)
                                    },
                                    label = { Text(tr(R.string.practice_include_blank_chip), fontWeight = FontWeight.SemiBold) },
                                    modifier = Modifier.testTag("practice_include_blank_chip")
                                )
                            }
                        }

                        if (blitzMode) {
                            Surface(
                                color = if (blitzSecondsLeft <= 10 && blitzRunning) MaterialTheme.colorScheme.errorContainer
                                else MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("blitz_hud_card")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = tr(R.string.blitz_timer_seconds, blitzSecondsLeft),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (blitzSecondsLeft <= 10 && blitzRunning) MaterialTheme.colorScheme.onErrorContainer
                                            else MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            text = tr(R.string.blitz_score_summary, blitzScore, blitzWordsFound, uiState.dailyProgress.blitzBestScore),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (blitzSecondsLeft <= 10 && blitzRunning) MaterialTheme.colorScheme.onErrorContainer
                                            else MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    if (!blitzRunning) {
                                        Text(
                                            text = if (blitzFinished) {
                                                tr(R.string.blitz_finished_summary, blitzScore, blitzWordsFound)
                                            } else {
                                                tr(R.string.blitz_sprint_desc)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Button(
                                            onClick = {
                                                blitzSecondsLeft = 60
                                                blitzScore = 0
                                                blitzWordsFound = 0
                                                blitzStreak = 0
                                                blitzFinished = false
                                                blitzRunning = true
                                                loadBlitzRack(selectedLexId)
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("blitz_start_button")
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (blitzFinished) tr(R.string.blitz_play_again_btn) else tr(R.string.blitz_start_btn))
                                        }
                                    }
                                }
                            }
                        }

                        if (blitzMode && !blitzRunning) {
                            // Waiting for user to tap Start Blitz or Play Again
                        } else if (loadingRack || challenge == null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            val ch = challenge!!
                            // Tile Rack Display (supports 6-9 tiles + blank ?)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val tileTheme = uiState.accessibilitySettings.tileTheme
                                val tileText = BoardPalette.tileTextColor(tileTheme)
                                val tileBoxSize = if (ch.tiles.size >= 8) 38.dp else 44.dp
                                ch.tiles.forEach { tile ->
                                    Surface(
                                        color = BoardPalette.tileFaceColor(tileTheme),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(tileTheme)),
                                        modifier = Modifier.size(tileBoxSize)
                                    ) {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            Text(
                                                text = if (tile.isBlank) "?" else tile.symbol,
                                                fontSize = if (ch.tiles.size >= 8) 17.sp else 19.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = if (tile.isBlank) MaterialTheme.colorScheme.primary else tileText,
                                                modifier = Modifier.align(Alignment.Center)
                                            )
                                            Text(
                                                text = tile.points.toString(),
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = tileText,
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(end = 3.dp, bottom = 1.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Text(
                                tr(R.string.practice_drill_found, foundWords.size, ch.validWords.size, ch.bestScore),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (ch.mirrorOrPalindromeCount > 0) {
                                Text(
                                    tr(R.string.practice_mirror_hint, ch.mirrorOrPalindromeCount),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }

                            OutlinedTextField(
                                value = guessInput,
                                onValueChange = { guessInput = it },
                                label = { Text(tr(R.string.practice_drill_guess_hint)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("practice_guess_input")
                            )

                            val res = LocalAppResources.current
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val eval = try {
                                                viewModel.evaluatePracticeGuess(selectedLexId, ch, guessInput)
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                feedbackPositive = false
                                                feedbackMsg = res.getString(R.string.practice_dictionary_load_failed)
                                                return@launch
                                            }
                                            // The rack changed (new rack or Blitz round) while this guess was
                                            // being checked: the result belongs to the old rack.
                                            if (challenge !== ch) return@launch
                                            if (eval.isValid) {
                                                val item = RackPracticeEngine.ScoredPracticeWord(
                                                    word = eval.normalizedWord,
                                                    score = eval.score,
                                                    isBingo = eval.isBingo,
                                                    isPalindrome = eval.isPalindrome,
                                                    reverseWord = eval.reverseWord
                                                )
                                                val alreadyFound = foundWords.any { it.word == item.word }
                                                var appliedSeconds = 0
                                                if (!alreadyFound) {
                                                    foundWords = (listOf(item) + foundWords).sortedByDescending { it.score }
                                                    if (blitzMode && blitzRunning) {
                                                        val timeBonus = if (eval.isBingo) 10 else 3
                                                        val before = blitzSecondsLeft
                                                        blitzSecondsLeft = (blitzSecondsLeft + timeBonus).coerceAtMost(99)
                                                        appliedSeconds = blitzSecondsLeft - before
                                                        blitzScore += eval.score
                                                        blitzWordsFound += 1
                                                        blitzStreak += 1
                                                        if (blitzStreak % 2 == 0) {
                                                            loadBlitzRack(selectedLexId)
                                                        }
                                                    }
                                                }
                                                feedbackPositive = true
                                                feedbackMsg = if (alreadyFound) {
                                                    // Nothing was added for a repeat, so don't show a bonus.
                                                    res.getString(R.string.practice_word_already_found, eval.normalizedWord)
                                                } else if (blitzMode && blitzRunning) {
                                                    // Report the seconds actually added after the 99-second cap.
                                                    res.getString(R.string.blitz_bonus_feedback, eval.normalizedWord, eval.score, appliedSeconds)
                                                } else if (eval.isBingo) {
                                                    res.getString(R.string.practice_drill_bingo, eval.normalizedWord, eval.score)
                                                } else {
                                                    res.getString(R.string.practice_drill_good, eval.normalizedWord, eval.score)
                                                }
                                                guessInput = ""
                                            } else {
                                                if (blitzMode && blitzRunning) blitzStreak = 0
                                                feedbackPositive = false
                                                feedbackMsg = when (eval.rejectReason) {
                                                    RackPracticeEngine.GuessRejectReason.CANNOT_FORM_FROM_RACK ->
                                                        res.getString(R.string.practice_drill_err_rack, eval.normalizedWord)
                                                    else ->
                                                        res.getString(R.string.practice_drill_err_dict, eval.normalizedWord)
                                                }
                                            }
                                        }
                                    },
                                    enabled = guessInput.trim().length >= 2,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("practice_check_button")
                                ) { Text(tr(R.string.practice_drill_check)) }

                                FilledTonalButton(
                                    onClick = { if (blitzMode) loadBlitzRack(selectedLexId) else loadNewRack(selectedLexId) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("practice_new_rack_button")
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.practice_drill_new_rack))
                                }

                                OutlinedButton(
                                    onClick = { revealTop = !revealTop },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("practice_reveal_button")
                                ) { Text(tr(R.string.practice_drill_reveal)) }
                            }

                            feedbackMsg?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (feedbackPositive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                                )
                            }

                            if (foundWords.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    foundWords.forEach { w ->
                                        val revWord = w.reverseWord
                                        val tagSuffix = when {
                                            w.isPalindrome -> " • ${tr(R.string.practice_badge_palindrome)}"
                                            revWord != null -> " • ${tr(R.string.practice_badge_mirror, revWord)}"
                                            else -> ""
                                        }
                                        AssistChip(
                                            onClick = {},
                                            label = { Text("${w.word} (+${w.score})$tagSuffix", fontWeight = FontWeight.Bold) }
                                        )
                                    }
                                }
                            }

                            if (revealTop) {
                                HorizontalDivider()
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val wordsToReveal = if (practiceMode == RackPracticeEngine.PracticeMode.MIRROR_PALINDROME) {
                                        ch.validWords.sortedWith(
                                            compareByDescending<RackPracticeEngine.ScoredPracticeWord> { it.isPalindrome || it.reverseWord != null }
                                                .thenByDescending { it.score }
                                        ).take(15)
                                    } else {
                                        ch.validWords.take(15)
                                    }
                                    wordsToReveal.forEach { w ->
                                        val revWord = w.reverseWord
                                        val tagSuffix = when {
                                            w.isPalindrome -> " ${tr(R.string.practice_badge_palindrome)}"
                                            revWord != null -> " ${tr(R.string.practice_badge_mirror, revWord)}"
                                            else -> ""
                                        }
                                        Surface(
                                            color = when {
                                                w.isPalindrome -> MaterialTheme.colorScheme.tertiaryContainer
                                                w.reverseWord != null -> MaterialTheme.colorScheme.secondaryContainer
                                                w.isBingo -> MaterialTheme.colorScheme.primaryContainer
                                                else -> MaterialTheme.colorScheme.surfaceVariant
                                            },
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text(
                                                "${w.word} (${w.score})$tagSuffix",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                CoachLabTab(
                    uiState = uiState,
                    viewModel = viewModel,
                    selectedLexId = selectedLexId
                )
            }
        }
    }
}

private const val BLITZ_RACK_SIZE = 7
