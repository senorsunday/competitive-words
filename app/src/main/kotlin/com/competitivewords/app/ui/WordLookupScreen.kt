package com.competitivewords.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.data.WordDefinitionRepository
import com.competitivewords.core.engine.RackPracticeEngine
import com.competitivewords.core.engine.WordBankEngine
import com.competitivewords.core.engine.WordBankEntry
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WordLookupScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onDrillWord: (WordBankEntry) -> Unit,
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
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Word Lookup, 1 = Personal Word Bank

    // Word Lookup tab state
    var query by remember { mutableStateOf("") }
    var lookupResult by remember { mutableStateOf<RackPracticeEngine.LookupResult?>(null) }

    // Personal Word Bank + Spaced-Repetition & Curated Study Decks state
    var activeDeckKind by remember { mutableStateOf<RackPracticeEngine.CuratedDeckKind?>(null) }
    var activeDeckWords by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingDeck by remember { mutableStateOf(false) }
    // Only the newest lookup or deck request may update the screen; older ones are canceled.
    var lookupJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var deckJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun runLookup(word: String) {
        lookupJob?.cancel()
        val lexId = selectedLexId
        lookupJob = scope.launch {
            val result = viewModel.lookupWordInLexicon(lexId, word)
            if (lexId == selectedLexId) lookupResult = result
        }
    }
    var flashcardRevealed by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        tr(R.string.word_lookup_screen_title),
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
                                    lookupJob?.cancel()
                                    deckJob?.cancel()
                                    loadingDeck = false
                                    lookupResult = null
                                    activeDeckKind = null
                                    activeDeckWords = emptyList()
                                }
                            },
                            label = { Text(ref.displayName, maxLines = 1) }
                        )
                    }
                }
            }

            // Tab Switcher (Word Lookup, Personal Word Bank)
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            tr(R.string.practice_tab_lookup),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("lookup_tab_search")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            "${tr(R.string.wordbank_title)} (${uiState.wordBank.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("lookup_tab_wordbank")
                )
            }

            if (selectedTab == 0) {
                // --- Word Lookup Tab ---
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { next ->
                                query = next
                                if (next.trim().length >= 2 && selectedLexId.isNotBlank()) {
                                    runLookup(next)
                                } else {
                                    lookupJob?.cancel()
                                    lookupResult = null
                                }
                            },
                            label = { Text(tr(R.string.practice_lookup_hint)) },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("word_lookup_query_input")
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
                                                viewModel.bookmarkWord(lr.normalizedQuery, languageCode = lexicons.firstOrNull { it.id == selectedLexId }?.languageCode)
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
                                    mutableStateOf(WordDefinitionRepository.lookupOffline(lr.normalizedQuery, lookupLang))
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
                                                runLookup(rev)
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
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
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
                                                                runLookup(hooked)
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
                                                                runLookup(hooked)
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
                                                runLookup(word)
                                            },
                                            label = { Text(word, fontWeight = FontWeight.SemiBold) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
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
                                            deckJob?.cancel()
                                            loadingDeck = false
                                            activeDeckKind = null
                                            activeDeckWords = emptyList()
                                        } else {
                                            activeDeckKind = kind
                                            loadingDeck = true
                                            deckJob?.cancel()
                                            val lexId = selectedLexId
                                            deckJob = scope.launch {
                                                val words = viewModel.loadCuratedStudyDeck(lexId, kind)
                                                // A newer deck or dictionary choice supersedes this one.
                                                if (activeDeckKind == kind && selectedLexId == lexId) {
                                                    activeDeckWords = words
                                                    loadingDeck = false
                                                }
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
                                                else viewModel.bookmarkWord(deckWord, languageCode = lexicons.firstOrNull { it.id == selectedLexId }?.languageCode)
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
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
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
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
                                        onClick = { onDrillWord(entry) },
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
