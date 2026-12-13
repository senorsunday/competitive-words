package com.competitivewords.app.ui

import com.competitivewords.app.data.WordDefinitionRepository
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import com.competitivewords.core.engine.WordBankEngine
import com.competitivewords.core.engine.WordBankEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WordLookupAndPracticeScreen(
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
    var selectedTab by remember { mutableStateOf(0) } // 0 = Lookup, 1 = Rack Trainer, 2 = Personal Word Bank

    // Lookup tab state
    var query by remember { mutableStateOf("") }
    var lookupResult by remember { mutableStateOf<RackPracticeEngine.LookupResult?>(null) }

    // Drill tab state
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

    // Spaced-Repetition & Curated Study Decks state (Tab 2)
    var activeDeckKind by remember { mutableStateOf<RackPracticeEngine.CuratedDeckKind?>(null) }
    var activeDeckWords by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingDeck by remember { mutableStateOf(false) }
    var flashcardRevealed by remember { mutableStateOf(false) }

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
        scope.launch {
            challenge = viewModel.generatePracticeChallenge(
                lexiconId = lexId,
                mode = mode,
                rackSize = rackSize,
                includeBlank = includeBlank
            )
            loadingRack = false
        }
    }

    fun loadStudyRackForWord(entry: WordBankEntry) {
        val targetLexId = lexicons.firstOrNull {
            it.languageCode.equals(entry.languageCode, ignoreCase = true)
        }?.id ?: selectedLexId
        if (targetLexId.isBlank()) return
        selectedLexId = targetLexId
        selectedTab = 1
        loadingRack = true
        revealTop = false
        foundWords = emptyList()
        guessInput = ""
        feedbackMsg = null
        scope.launch {
            challenge = viewModel.generatePracticeChallengeForWord(targetLexId, entry)
            loadingRack = false
        }
    }

    LaunchedEffect(selectedTab, selectedLexId) {
        if (selectedTab == 1 && challenge == null && !loadingRack && selectedLexId.isNotBlank()) {
            loadNewRack(selectedLexId)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.practice_screen_title),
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
                                    lookupResult = null
                                    challenge = null
                                    if (selectedTab == 1) loadNewRack(ref.id)
                                }
                            },
                            label = { Text(ref.displayName, maxLines = 1) }
                        )
                    }
                }
            }

            // Tab Switcher (Lookup, Rack Trainer, Personal Word Bank, Coach Lab)
            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 0.dp) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(tr(R.string.practice_tab_lookup), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(tr(R.string.practice_tab_drill), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("${tr(R.string.wordbank_title)} (${uiState.wordBank.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    text = { Text(tr(R.string.practice_tab_coach_lab), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    modifier = Modifier.testTag("practice_tab_coach_lab")
                )
            }

            if (selectedTab == 0) {
                // --- Word Lookup Tab ---
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { next ->
                                query = next
                                if (next.trim().length >= 2 && selectedLexId.isNotBlank()) {
                                    scope.launch {
                                        lookupResult = viewModel.lookupWordInLexicon(selectedLexId, next)
                                    }
                                } else {
                                    lookupResult = null
                                }
                            },
                            label = { Text(tr(R.string.practice_lookup_hint)) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth()
                        )

                        val lr = lookupResult
                        if (lr != null && lr.normalizedQuery.isNotEmpty()) {
                            val isSaved = viewModel.isWordBookmarked(lr.normalizedQuery)
                            Surface(
                                color = if (lr.isExactMatch) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (lr.isExactMatch) Icons.Default.CheckCircle else AppIcons.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (lr.isExactMatch) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Text(
                                        text = if (lr.isExactMatch) {
                                            tr(R.string.practice_lookup_valid, lr.normalizedQuery)
                                        } else {
                                            tr(R.string.practice_lookup_invalid, lr.normalizedQuery)
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (lr.isExactMatch) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (lr.isExactMatch) {
                                        IconButton(onClick = {
                                            if (isSaved) {
                                                viewModel.removeBookmarkedWord(lr.normalizedQuery)
                                            } else {
                                                viewModel.bookmarkWord(lr.normalizedQuery)
                                            }
                                        }) {
                                            Icon(
                                                imageVector = if (isSaved) AppIcons.Bookmark else AppIcons.BookmarkBorder,
                                                contentDescription = tr(if (isSaved) R.string.wordbank_saved_badge else R.string.wordbank_save_btn)
                                            )
                                        }
                                    }
                                }
                            }

                            if (lr.isExactMatch) {
                                val lookupLang = lexicons.firstOrNull { it.id == selectedLexId }?.languageCode ?: "en"
                                var definition by remember(lr.normalizedQuery, lookupLang) {
                                    mutableStateOf(WordDefinitionRepository.lookupOffline(lr.normalizedQuery))
                                }
                                var loadingDef by remember(lr.normalizedQuery, lookupLang) { mutableStateOf(true) }
                                LaunchedEffect(lr.normalizedQuery, lookupLang) {
                                    loadingDef = true
                                    val fetched = WordDefinitionRepository.lookup(lr.normalizedQuery, lookupLang)
                                    if (fetched != null) definition = fetched
                                    loadingDef = false
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("lookup_word_definition")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val def = definition
                                        when {
                                            def != null -> {
                                                Text(
                                                    text = "${def.partOfSpeech} • ${def.definition}",
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                                WordDefinitionAttributionFooter(def = def)
                                            }
                                            loadingDef -> Text(
                                                text = tr(R.string.word_definition_loading),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            else -> Text(
                                                text = tr(R.string.word_definition_unavailable),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            if (lr.isExactMatch && (lr.isPalindrome || lr.reverseWord != null)) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (lr.isPalindrome) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("lookup_palindrome_badge")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = AppIcons.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = tr(R.string.lookup_palindrome_badge),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                                )
                                            }
                                        }
                                    }
                                    lr.reverseWord?.let { rev ->
                                        AssistChip(
                                            onClick = {
                                                query = rev
                                                scope.launch {
                                                    lookupResult = viewModel.lookupWordInLexicon(selectedLexId, rev)
                                                }
                                            },
                                            label = {
                                                Text(
                                                    tr(R.string.lookup_reverse_valid_badge, rev),
                                                    fontWeight = FontWeight.Bold
                                                )
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("lookup_reverse_word_chip")
                                        )
                                    }
                                }
                            }

                            if (lr.isExactMatch) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("lookup_hooks_section")
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (lr.frontHooks.isEmpty() && lr.backHooks.isEmpty()) {
                                            Text(
                                                text = tr(R.string.lookup_no_hooks),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else {
                                            if (lr.frontHooks.isNotEmpty()) {
                                                Text(
                                                    text = tr(R.string.lookup_front_hooks_label, lr.frontHooks.size),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    lr.frontHooks.forEach { letter ->
                                                        val hooked = letter + lr.normalizedQuery
                                                        AssistChip(
                                                            onClick = {
                                                                query = hooked
                                                                scope.launch {
                                                                    lookupResult = viewModel.lookupWordInLexicon(selectedLexId, hooked)
                                                                }
                                                            },
                                                            label = {
                                                                Text(
                                                                    text = "$letter·${lr.normalizedQuery}",
                                                                    fontWeight = FontWeight.SemiBold
                                                                )
                                                            },
                                                            modifier = Modifier.testTag("lookup_front_hook_$letter")
                                                        )
                                                    }
                                                }
                                            }
                                            if (lr.backHooks.isNotEmpty()) {
                                                Text(
                                                    text = tr(R.string.lookup_back_hooks_label, lr.backHooks.size),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.secondary
                                                )
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    lr.backHooks.forEach { letter ->
                                                        val hooked = lr.normalizedQuery + letter
                                                        AssistChip(
                                                            onClick = {
                                                                query = hooked
                                                                scope.launch {
                                                                    lookupResult = viewModel.lookupWordInLexicon(selectedLexId, hooked)
                                                                }
                                                            },
                                                            label = {
                                                                Text(
                                                                    text = "${lr.normalizedQuery}·$letter",
                                                                    fontWeight = FontWeight.SemiBold
                                                                )
                                                            },
                                                            modifier = Modifier.testTag("lookup_back_hook_$letter")
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (lr.prefixSuggestions.isNotEmpty()) {
                                Text(
                                    tr(R.string.practice_lookup_suggestions, lr.normalizedQuery),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    lr.prefixSuggestions.forEach { word ->
                                        AssistChip(
                                            onClick = {
                                                query = word
                                                scope.launch {
                                                    lookupResult = viewModel.lookupWordInLexicon(selectedLexId, word)
                                                }
                                            },
                                            label = { Text(word, fontWeight = FontWeight.SemiBold) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (selectedTab == 1) {
                // --- Rack / Anagram Trainer Tab ---
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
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
                                        blitzMode = false
                                        blitzRunning = false
                                        blitzFinished = false
                                        if (practiceMode != modeVal || challenge == null) {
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
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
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
                                                loadNewRack(selectedLexId, RackPracticeEngine.PracticeMode.STANDARD)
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
                                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            val ch = challenge!!
                            // Tile Rack Display (supports 6–9 tiles + blank ?)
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
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp)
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
                                modifier = Modifier.fillMaxWidth()
                            )

                            val res = LocalAppResources.current
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            val eval = viewModel.evaluatePracticeGuess(selectedLexId, ch, guessInput)
                                            if (eval.isValid) {
                                                val item = RackPracticeEngine.ScoredPracticeWord(
                                                    word = eval.normalizedWord,
                                                    score = eval.score,
                                                    isBingo = eval.isBingo,
                                                    isPalindrome = eval.isPalindrome,
                                                    reverseWord = eval.reverseWord
                                                )
                                                if (foundWords.none { it.word == item.word }) {
                                                    foundWords = (listOf(item) + foundWords).sortedByDescending { it.score }
                                                    if (blitzMode && blitzRunning) {
                                                        val timeBonus = if (eval.isBingo) 10 else 3
                                                        blitzSecondsLeft = (blitzSecondsLeft + timeBonus).coerceAtMost(99)
                                                        blitzScore += eval.score
                                                        blitzWordsFound += 1
                                                        blitzStreak += 1
                                                        if (blitzStreak % 2 == 0) {
                                                            loadNewRack(selectedLexId, RackPracticeEngine.PracticeMode.STANDARD)
                                                        }
                                                    }
                                                }
                                                feedbackPositive = true
                                                feedbackMsg = if (blitzMode && blitzRunning) {
                                                    val bonusSec = if (eval.isBingo) 10 else 3
                                                    res.getString(R.string.blitz_bonus_feedback, eval.normalizedWord, eval.score, bonusSec)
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
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.practice_drill_check)) }

                                FilledTonalButton(
                                    onClick = { loadNewRack(selectedLexId) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(tr(R.string.practice_drill_new_rack))
                                }

                                OutlinedButton(
                                    onClick = { revealTop = !revealTop },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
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
            } else if (selectedTab == 2) {
                // --- Personal Word Bank + Spaced-Repetition & Curated Decks Tab ---
                val dueEntries = remember(uiState.wordBank) {
                    WordBankEngine.dueForReview(uiState.wordBank)
                }
                val currentFlashcard = dueEntries.firstOrNull()

                // Curated High-Value Study Decks (6 specialized decks)
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("curated_study_decks_card")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = tr(R.string.study_decks_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = tr(R.string.study_decks_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                Triple(RackPracticeEngine.CuratedDeckKind.TWO_LETTER, R.string.study_deck_two_letter, "study_deck_two_letter_chip"),
                                Triple(RackPracticeEngine.CuratedDeckKind.Q_WITHOUT_U, R.string.study_deck_q_no_u, "study_deck_q_no_u_chip"),
                                Triple(RackPracticeEngine.CuratedDeckKind.THREE_LETTER_POWER, R.string.study_deck_three_power, "study_deck_three_power_chip"),
                                Triple(RackPracticeEngine.CuratedDeckKind.VOWEL_DUMPS, R.string.study_deck_vowel_dumps, "study_deck_vowel_dumps_chip"),
                                Triple(RackPracticeEngine.CuratedDeckKind.CONSONANT_DUMPS, R.string.study_deck_consonant_dumps, "study_deck_consonant_dumps_chip"),
                                Triple(RackPracticeEngine.CuratedDeckKind.BINGO_STEMS, R.string.study_deck_bingo_stems, "study_deck_bingo_stems_chip")
                            ).forEach { (kind, labelRes, tag) ->
                                FilterChip(
                                    selected = activeDeckKind == kind,
                                    onClick = {
                                        if (activeDeckKind == kind) {
                                            activeDeckKind = null
                                            activeDeckWords = emptyList()
                                        } else {
                                            activeDeckKind = kind
                                            loadingDeck = true
                                            scope.launch {
                                                activeDeckWords = viewModel.loadCuratedStudyDeck(selectedLexId, kind)
                                                loadingDeck = false
                                            }
                                        }
                                    },
                                    label = { Text(tr(labelRes), fontWeight = FontWeight.SemiBold) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 44.dp)
                                        .testTag(tag)
                                )
                            }
                        }

                        if (loadingDeck) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        } else if (activeDeckKind != null) {
                            if (activeDeckWords.isEmpty()) {
                                Text(
                                    text = tr(R.string.study_deck_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = tr(R.string.study_deck_tap_to_save, activeDeckWords.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    activeDeckWords.take(40).forEach { deckWord ->
                                        val saved = viewModel.isWordBookmarked(deckWord)
                                        FilterChip(
                                            selected = saved,
                                            onClick = {
                                                if (saved) viewModel.removeBookmarkedWord(deckWord)
                                                else viewModel.bookmarkWord(deckWord)
                                            },
                                            label = { Text(deckWord, fontWeight = FontWeight.Bold) },
                                            trailingIcon = {
                                                Icon(
                                                    imageVector = if (saved) Icons.Default.Check else Icons.Default.Add,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Spaced-Repetition Flashcard Review Queue
                if (currentFlashcard != null) {
                    val clueLetters = remember(currentFlashcard.word) {
                        currentFlashcard.word.toList().sorted().joinToString(" ")
                    }
                    ElevatedCard(
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spaced_repetition_card")
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tr(R.string.srs_review_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Surface(
                                    color = MaterialTheme.colorScheme.tertiary,
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = tr(R.string.srs_due_badge, dueEntries.size),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onTertiary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Text(
                                text = tr(R.string.srs_clue_letters, clueLetters, currentFlashcard.word.length),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            if (flashcardRevealed) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = currentFlashcard.word,
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            flashcardRevealed = false
                                            viewModel.recordWordBankReview(currentFlashcard.word, remembered = false)
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("srs_again_button")
                                    ) { Text(tr(R.string.srs_again_btn)) }
                                    Button(
                                        onClick = {
                                            flashcardRevealed = false
                                            viewModel.recordWordBankReview(currentFlashcard.word, remembered = true)
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("srs_got_it_button")
                                    ) { Text(tr(R.string.srs_got_it_btn)) }
                                }
                            } else {
                                Button(
                                    onClick = { flashcardRevealed = true },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("srs_reveal_button")
                                ) { Text(tr(R.string.srs_reveal_btn)) }
                            }
                        }
                    }
                }

                if (uiState.wordBank.isEmpty()) {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                AppIcons.BookmarkBorder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                tr(R.string.wordbank_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                tr(R.string.wordbank_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    Text(
                        tr(R.string.wordbank_count, uiState.wordBank.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    uiState.wordBank.forEach { entry ->
                        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = entry.word,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = entry.languageCode.uppercase(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = tr(R.string.srs_mastery_label, entry.masteryLevel, WordBankEngine.MAX_MASTERY_LEVEL),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    if (entry.bestScore > 0) {
                                        Text(
                                            text = tr(R.string.unit_pts, entry.bestScore),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = { loadStudyRackForWord(entry) },
                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                    ) {
                                        Icon(AppIcons.School, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr(R.string.wordbank_drill_btn))
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.removeBookmarkedWord(entry.word) },
                                        modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                    ) {
                                        Icon(AppIcons.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr(R.string.wordbank_remove_btn))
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
