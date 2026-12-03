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
import com.competitivewords.core.engine.WordBankEntry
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
    var loadingRack by remember { mutableStateOf(false) }
    var guessInput by remember { mutableStateOf("") }
    var foundWords by remember { mutableStateOf<List<RackPracticeEngine.ScoredPracticeWord>>(emptyList()) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var feedbackPositive by remember { mutableStateOf(true) }
    var revealTop by remember { mutableStateOf(false) }

    fun loadNewRack(lexId: String, mode: RackPracticeEngine.PracticeMode = practiceMode) {
        if (lexId.isBlank()) return
        loadingRack = true
        revealTop = false
        foundWords = emptyList()
        guessInput = ""
        feedbackMsg = null
        scope.launch {
            challenge = viewModel.generatePracticeChallenge(lexId, mode)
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

            // Tab Switcher (Lookup, Rack Trainer, Personal Word Bank)
            TabRow(selectedTabIndex = selectedTab) {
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
                            FilterChip(
                                selected = practiceMode == RackPracticeEngine.PracticeMode.STANDARD,
                                onClick = {
                                    if (practiceMode != RackPracticeEngine.PracticeMode.STANDARD) {
                                        practiceMode = RackPracticeEngine.PracticeMode.STANDARD
                                        loadNewRack(selectedLexId, RackPracticeEngine.PracticeMode.STANDARD)
                                    }
                                },
                                label = { Text(tr(R.string.practice_mode_standard), fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("practice_mode_standard_chip")
                            )
                            FilterChip(
                                selected = practiceMode == RackPracticeEngine.PracticeMode.MIRROR_PALINDROME,
                                onClick = {
                                    if (practiceMode != RackPracticeEngine.PracticeMode.MIRROR_PALINDROME) {
                                        practiceMode = RackPracticeEngine.PracticeMode.MIRROR_PALINDROME
                                        loadNewRack(selectedLexId, RackPracticeEngine.PracticeMode.MIRROR_PALINDROME)
                                    }
                                },
                                label = { Text(tr(R.string.practice_mode_mirror), fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("practice_mode_mirror_chip")
                            )
                        }

                        if (loadingRack || challenge == null) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        } else {
                            val ch = challenge!!
                            // Tile Rack Display
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                            ) {
                                val tileTheme = uiState.accessibilitySettings.tileTheme
                                val tileText = BoardPalette.tileTextColor(tileTheme)
                                ch.tiles.forEach { tile ->
                                    Surface(
                                        color = BoardPalette.tileFaceColor(tileTheme),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(tileTheme)),
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            Text(
                                                text = tile.symbol,
                                                fontSize = 19.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = tileText,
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
                                                }
                                                feedbackPositive = true
                                                feedbackMsg = if (eval.isBingo) {
                                                    res.getString(R.string.practice_drill_bingo, eval.normalizedWord, eval.score)
                                                } else {
                                                    res.getString(R.string.practice_drill_good, eval.normalizedWord, eval.score)
                                                }
                                                guessInput = ""
                                            } else {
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
            } else {
                // --- Personal Word Bank Tab (Issue #41) ---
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
            }
        }
    }
}
