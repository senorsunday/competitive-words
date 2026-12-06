package com.competitivewords.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.competitivewords.app.firebase.AuthDeleteOutcome
import com.competitivewords.app.firebase.CloudTurnNotificationManager
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.BoardTheme
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.app.ui.theme.TileTheme
import com.competitivewords.core.ai.AiDifficulty
import com.competitivewords.core.model.AiStyle
import com.competitivewords.core.model.BonusLayoutKind
import com.competitivewords.core.model.MatchClockMode
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.Ruleset
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LexiconManagerScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit
) {
    val activeLang = LocalAppLanguageCode.current
    val defaultImportName = tr(R.string.lexicon_default_import_name)
    var importLang by remember(activeLang) { mutableStateOf(activeLang) }
    var importName by remember(defaultImportName) { mutableStateOf(defaultImportName) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            viewModel.importLocalLexicon(uri, importLang, importName)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.lexicon_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            CenteredReadableColumn {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = metrics.horizontalPadding, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Text(
                            tr(R.string.lexicon_installed_heading),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                    }
                    items(uiState.installedLexicons) { ref ->
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${ref.displayName} (${ref.languageCode.uppercase()})", fontWeight = FontWeight.Bold)
                                Text(
                                    if (ref.isUserImported) tr(R.string.lexicon_imported_label) else tr(R.string.lexicon_builtin_label),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    item {
                        HorizontalDivider()
                        Text(
                            tr(R.string.lexicon_add_own_heading),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() }
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = importLang,
                                onValueChange = { importLang = it.replace("\r", "").replace("\n", "") },
                                label = { Text(tr(R.string.lexicon_lang_code_label)) },
                                singleLine = true,
                                modifier = Modifier.width(150.dp)
                            )
                            OutlinedTextField(
                                value = importName,
                                onValueChange = { importName = it.replace("\r", "").replace("\n", "") },
                                label = { Text(tr(R.string.lexicon_name_label)) },
                                singleLine = true,
                                modifier = Modifier.widthIn(min = 200.dp)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { filePicker.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) },
                            modifier = Modifier.defaultMinSize(minHeight = 52.dp)
                        ) { Text(tr(R.string.lexicon_choose_file_btn)) }
                    }
                    item {
                        HorizontalDivider()
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                tr(R.string.lexicon_more_languages),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() }
                            )
                            TextButton(
                                onClick = { viewModel.refreshRemoteLexiconCatalog() },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.action_refresh)) }
                        }
                    }
                    items(uiState.remoteCatalog) { pack ->
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column {
                                    Text("${pack.displayName} (${pack.languageCode.uppercase()})", fontWeight = FontWeight.Bold)
                                    Text(tr(R.string.lexicon_word_count, pack.wordCount), style = MaterialTheme.typography.bodySmall)
                                }
                                Button(
                                    onClick = { viewModel.downloadLexiconPack(pack) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) { Text(tr(R.string.action_download)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MatchHistoryScreen(
    uiState: AppUiState,
    onOpenFinishedMatch: (matchId: String) -> Unit,
    onReplaySameTiles: ((MatchHistoryEntry) -> Unit)? = null,
    onToggleFavorite: (String) -> Unit = {},
    onImportReplay: ((String) -> String?)? = null,
    onBack: () -> Unit
) {
    val res = LocalAppResources.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableStateOf(0) } // 0=All, 1=Favorites, 2=Wins
    var showImportDialog by remember { mutableStateOf(false) }
    var importCodeInput by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    val filteredHistory = remember(uiState.matchHistory, searchQuery, filterTab, uiState.profile.displayName) {
        val q = searchQuery.trim().lowercase()
        uiState.matchHistory.filter { h ->
            val passesFilter = when (filterTab) {
                1 -> h.isFavorite
                2 -> {
                    val top = h.finalScores.values.maxOrNull() ?: 0
                    val seat0Score = h.finalScores[0] ?: Int.MIN_VALUE
                    seat0Score == top && top > 0
                }
                else -> true
            }
            val passesQuery = q.isEmpty() ||
                h.rulesetName.lowercase().contains(q) ||
                h.highestWord.lowercase().contains(q) ||
                h.playerNamesBySeat.values.any { it.lowercase().contains(q) }
            passesFilter && passesQuery
        }
    }
    if (showImportDialog && onImportReplay != null) {
        AlertDialog(
            onDismissRequest = {
                showImportDialog = false
                importError = null
            },
            title = { Text(tr(R.string.replay_import_dialog_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(R.string.replay_import_dialog_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = importCodeInput,
                        onValueChange = {
                            importCodeInput = it
                            importError = null
                        },
                        placeholder = { Text(tr(R.string.replay_import_placeholder)) },
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("replay_import_input")
                    )
                    TextButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text.orEmpty()
                            if (pasted.isNotBlank()) {
                                importCodeInput = pasted
                                importError = null
                            }
                        }
                    ) {
                        Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr(R.string.replay_import_paste_btn))
                    }
                    importError?.let { err ->
                        Text(
                            err,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val importedId = onImportReplay(importCodeInput)
                        if (importedId != null) {
                            showImportDialog = false
                            importCodeInput = ""
                            importError = null
                            onOpenFinishedMatch(importedId)
                        } else {
                            importError = res.getString(R.string.replay_import_invalid_error)
                        }
                    },
                    enabled = importCodeInput.isNotBlank(),
                    modifier = Modifier.testTag("replay_import_confirm_btn")
                ) {
                    Text(tr(R.string.replay_import_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImportDialog = false
                    importError = null
                }) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.history_title, uiState.matchHistory.size)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                },
                actions = {
                    if (onImportReplay != null) {
                        TextButton(
                            onClick = {
                                importCodeInput = ""
                                importError = null
                                showImportDialog = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("history_import_replay_btn")
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr(R.string.replay_import_btn))
                        }
                    }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            CenteredReadableColumn {
                if (uiState.matchHistory.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyStateBoardIllustration(
                            message = tr(R.string.history_empty),
                            tileTheme = uiState.accessibilitySettings.tileTheme
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = metrics.horizontalPadding, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(tr(R.string.history_search_hint)) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = tr(R.string.action_close))
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("history_search_input")
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FilterChip(
                                selected = filterTab == 0,
                                onClick = { filterTab = 0 },
                                label = { Text(tr(R.string.history_filter_all)) },
                                modifier = Modifier.testTag("history_filter_all")
                            )
                            FilterChip(
                                selected = filterTab == 1,
                                onClick = { filterTab = 1 },
                                label = { Text(tr(R.string.history_filter_favorites)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                modifier = Modifier.testTag("history_filter_favorites")
                            )
                            FilterChip(
                                selected = filterTab == 2,
                                onClick = { filterTab = 2 },
                                label = { Text(tr(R.string.history_filter_wins)) },
                                modifier = Modifier.testTag("history_filter_wins")
                            )
                        }
                        if (filteredHistory.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = tr(R.string.history_no_matches_filter),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(filteredHistory, key = { it.matchId }) { h ->
                                    val topScore = h.finalScores.values.maxOrNull() ?: 0
                                    ElevatedCard(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onOpenFinishedMatch(h.matchId) }
                                    ) {
                                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                FlowRow(
                                                    modifier = Modifier.weight(1f),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Text(h.rulesetName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                                    if (h.isReplay) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                                            shape = RoundedCornerShape(6.dp)
                                                        ) {
                                                            Text(
                                                                tr(R.string.history_unrated_replay_badge),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                    if (h.usedHints) {
                                                        Surface(
                                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                                            shape = RoundedCornerShape(6.dp)
                                                        ) {
                                                            Text(
                                                                tr(R.string.history_unrated_hints_badge),
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(h.boardSizeLabel, style = MaterialTheme.typography.labelMedium)
                                                    IconButton(
                                                        onClick = { onToggleFavorite(h.matchId) },
                                                        modifier = Modifier
                                                            .size(48.dp)
                                                            .testTag("history_favorite_btn_${h.matchId}")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Star,
                                                            contentDescription = tr(R.string.history_favorite_cd),
                                                            tint = if (h.isFavorite) Color(0xFFFFB300)
                                                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                                        )
                                                    }
                                                }
                                            }
                                            val scoreLine = h.playerNamesBySeat.entries
                                                .sortedBy { it.key }
                                                .joinToString("  •  ") { (seat, name) ->
                                                    val s = h.finalScores[seat] ?: 0
                                                    if (s == topScore) res.getString(R.string.history_winner_score, name, s) else "$name — $s"
                                                }
                                            Text(scoreLine, style = MaterialTheme.typography.bodyMedium)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    tr(R.string.history_best_and_turns, h.highestWord, h.highestWordScore, h.totalTurns),
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Icon(
                                                        AppIcons.Visibility,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text(
                                                        tr(R.string.home_view_board),
                                                        style = MaterialTheme.typography.labelLarge,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                            if (h.endReason.isNotBlank()) {
                                                Text(h.endReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (h.canReplaySameTiles && onReplaySameTiles != null) {
                                                FilledTonalButton(
                                                    onClick = { onReplaySameTiles(h) },
                                                    modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                                                ) {
                                                    Icon(AppIcons.Replay, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(tr(R.string.replay_same_tiles_btn))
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
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileAndSettingsScreen(
    uiState: AppUiState,
    viewModel: AppViewModel,
    onOpenLexicons: () -> Unit,
    onOpenPlayGamesAchievements: () -> Unit = {},
    onOpenPlayGamesLeaderboards: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onDeleteAccount: suspend () -> AuthDeleteOutcome = { AuthDeleteOutcome.Cancelled },
    onRequestSignIn: () -> Unit = {},
    onBack: () -> Unit
) {
    var displayName by remember(uiState.profile.displayName) { mutableStateOf(uiState.profile.displayName) }
    var signalingUrl by remember { mutableStateOf(uiState.networkSettings.signalingServerUrl) }
    var showAdvancedTechnical by remember { mutableStateOf(false) }
    var showQuickPlayDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showMultiplayerGuide by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var deleteAccountError by remember { mutableStateOf<String?>(null) }
    val settingsScope = rememberCoroutineScope()

    if (showMultiplayerGuide) {
        MultiplayerImplicationsDialog(
            onDismiss = { showMultiplayerGuide = false }
        )
    }

    if (showPrivacyDialog) {
        PrivacyPolicyDialog(
            onDismiss = { showPrivacyDialog = false }
        )
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!isDeletingAccount) {
                    deleteAccountError = null
                    showDeleteAccountDialog = false
                }
            },
            modifier = Modifier.testTag("delete_account_confirm_dialog"),
            title = {
                Text(
                    text = tr(R.string.settings_delete_account_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = tr(R.string.settings_delete_account_dialog_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = tr(R.string.settings_delete_account_local_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    deleteAccountError?.let { errMsg ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errMsg,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isDeletingAccount) return@Button
                        deleteAccountError = null
                        isDeletingAccount = true
                        settingsScope.launch {
                            when (val outcome = onDeleteAccount()) {
                                is AuthDeleteOutcome.Success -> {
                                    isDeletingAccount = false
                                    showDeleteAccountDialog = false
                                }
                                is AuthDeleteOutcome.Cancelled -> {
                                    isDeletingAccount = false
                                }
                                is AuthDeleteOutcome.Error -> {
                                    isDeletingAccount = false
                                    deleteAccountError = outcome.message
                                }
                            }
                        }
                    },
                    enabled = !isDeletingAccount,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("delete_account_confirm_btn")
                ) {
                    if (isDeletingAccount) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onError
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(tr(R.string.settings_delete_account_deleting))
                    } else {
                        Text(tr(R.string.settings_delete_account_confirm))
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        deleteAccountError = null
                        showDeleteAccountDialog = false
                    },
                    enabled = !isDeletingAccount,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }
    val a11y: AccessibilitySettings = uiState.accessibilitySettings
    val earnedBadges = remember(uiState.achievements) { uiState.achievements.count { it.isUnlocked } }
    val res = LocalAppResources.current

    if (showQuickPlayDialog) {
        QuickPlayCustomizeDialog(
            uiState = uiState,
            viewModel = viewModel,
            onDismiss = { showQuickPlayDialog = false }
        )
    }

    if (showLicensesDialog) {
        val context = LocalContext.current
        var selectedLicense by remember { mutableStateOf<Triple<String, String, String>?>(null) }
        val licenseEntries = remember {
            listOf(
                Triple(
                    "ENABLE1 English Word List",
                    "Public Domain (M. Cooper & A. Beale, 1997) · Tap for full notice",
                    "SCOWL-COPYRIGHT.txt"
                ),
                Triple(
                    "SCOWL & UKACD Familiarity Ranks",
                    "Permissive MIT-like (Kevin Atkinson 2000–2020) & UKACD (J. Ross Beresford 1993–1999) · Tap for full notice",
                    "SCOWL-COPYRIGHT.txt"
                ),
                Triple(
                    "Built-in Word Glossary & Starter Word Lists",
                    "Public Domain Dedication (CC0 1.0) · Tap for full notice",
                    "SCOWL-COPYRIGHT.txt"
                ),
                Triple(
                    "Wiktionary Online Word Definitions",
                    "Creative Commons Attribution-ShareAlike 4.0 (CC BY-SA 4.0) — Wikimedia Contributors · Tap for full notice",
                    "SCOWL-COPYRIGHT.txt"
                ),
                Triple(
                    "Fraunces & Plus Jakarta Sans Fonts",
                    "SIL Open Font License 1.1 (OFL-1.1 · Undercase Type & Tokotype) · Tap for full text",
                    "OFL-1.1.txt"
                ),
                Triple(
                    "Zstd-JNI & Meta Zstandard Compression",
                    "BSD 2-Clause (Luben Karavelov) & BSD 3-Clause (Meta Platforms, Inc.) · Tap for full text",
                    "BSD-MIT-MPL-NOTICES.txt"
                ),
                Triple(
                    "Protobuf JavaLite, RE2J, CameraX libyuv & Animal Sniffer",
                    "BSD 3-Clause (Google Inc., The Go Authors, LibYuv) & MIT License · Tap for full text",
                    "BSD-MIT-MPL-NOTICES.txt"
                ),
                Triple(
                    "Mozilla Public Suffix List (bundled in OkHttp)",
                    "Mozilla Public License 2.0 (MPL-2.0 · publicsuffix.org) · Tap for full notice",
                    "BSD-MIT-MPL-NOTICES.txt"
                ),
                Triple(
                    "AndroidX, Jetpack Compose, Material Icons, Kotlin, Firebase, OkHttp, ZXing & gRPC",
                    "Apache License, Version 2.0 · Tap for full text",
                    "APACHE-2.0.txt"
                ),
                Triple(
                    "Google Play Services, Play Core & Play Integrity SDKs",
                    "Android SDK License & Google Play SDK Terms of Service · Tap for details",
                    "BSD-MIT-MPL-NOTICES.txt"
                ),
                Triple(
                    "Trademark & Independence Notice",
                    "Independent crossword board game; not affiliated with or endorsed by third-party trademark holders · Tap for details",
                    "BSD-MIT-MPL-NOTICES.txt"
                )
            )
        }

        AlertDialog(
            onDismissRequest = {
                selectedLicense = null
                showLicensesDialog = false
            },
            modifier = Modifier.testTag("settings_licenses_dialog"),
            title = { Text(tr(R.string.settings_licenses_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        tr(R.string.settings_licenses_intro),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    licenseEntries.forEachIndexed { index, item ->
                        val (name, summary, _) = item
                        Surface(
                            onClick = { selectedLicense = item },
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("license_item_$index")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = AppIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        selectedLicense = null
                        showLicensesDialog = false
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text(tr(R.string.action_close)) }
            }
        )

        selectedLicense?.let { (title, _, assetName) ->
            val fullText = remember(assetName) {
                runCatching {
                    context.assets.open("licenses/$assetName").bufferedReader().use { it.readText() }
                }.getOrElse { "License text file ($assetName) unavailable." }
            }
            AlertDialog(
                onDismissRequest = { selectedLicense = null },
                modifier = Modifier.testTag("settings_license_detail_dialog"),
                title = { Text(title, fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 440.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = fullText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { selectedLicense = null },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) { Text(tr(R.string.action_close)) }
                }
            )
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        AdaptiveScreenContainer(modifier = Modifier.padding(padding)) { metrics ->
            CenteredReadableColumn {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = metrics.horizontalPadding, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Online Google Account / Guest Mode Card
                    val isSignedIn = uiState.authenticatedUid.isNotBlank()
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = if (isSignedIn) Icons.Default.AccountCircle else Icons.Default.Lock,
                                        contentDescription = tr(R.string.settings_account_heading),
                                        tint = if (isSignedIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Column {
                                        Text(
                                            text = uiState.profile.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = if (isSignedIn) {
                                                uiState.authenticatedEmail ?: tr(R.string.settings_signed_in_as)
                                            } else {
                                                tr(R.string.guest_account_status)
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (isSignedIn) {
                                    OutlinedButton(
                                        onClick = onSignOut,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("sign_out_button")
                                    ) {
                                        Text(tr(R.string.settings_sign_out_btn))
                                    }
                                }
                            }
                            if (isSignedIn) {
                                OutlinedButton(
                                    onClick = {
                                        deleteAccountError = null
                                        showDeleteAccountDialog = true
                                    },
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("delete_account_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(tr(R.string.settings_delete_account_btn))
                                }
                            }
                            if (!isSignedIn) {
                                Text(
                                    text = tr(R.string.guest_disabled_cloud_rooms),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = tr(R.string.guest_disabled_cloud_backup),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = onRequestSignIn,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("settings_sign_in_button")
                                ) {
                                    Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(tr(R.string.auth_sign_in_google))
                                }
                            }
                        }
                    }

                    // Prominent One-Tap Easy-Read / Senior Mode Card
                    ElevatedCard(
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(16.dp)
                        ) {
                            Switch(
                                checked = a11y.isEasyReadActive,
                                onCheckedChange = { enabled ->
                                    viewModel.updateAccessibilitySettings(a11y.withEasyReadEnabled(enabled))
                                }
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    tr(R.string.settings_easy_read_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    tr(R.string.settings_easy_read_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }

                    Text(
                        tr(R.string.settings_display_heading),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() }
                    )

                    Text(tr(R.string.settings_text_tile_size), style = MaterialTheme.typography.labelLarge)
                    val scaleOptions = listOf(
                        1.0f to tr(R.string.settings_size_100),
                        1.25f to tr(R.string.settings_size_125),
                        1.5f to tr(R.string.settings_size_150),
                        1.8f to tr(R.string.settings_size_180)
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((mult, label) in scaleOptions) {
                            FilterChip(
                                selected = kotlin.math.abs(a11y.fontScaleMultiplier - mult) < 0.05f,
                                onClick = { viewModel.updateAccessibilitySettings(a11y.copy(fontScaleMultiplier = mult)) },
                                label = { Text(label) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }

                    Text(tr(R.string.settings_theme_heading), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (pref in ThemePreference.values()) {
                            val label = when (pref) {
                                ThemePreference.SYSTEM -> tr(R.string.settings_theme_system)
                                ThemePreference.LIGHT -> tr(R.string.settings_theme_light)
                                ThemePreference.DARK -> tr(R.string.settings_theme_dark)
                            }
                            FilterChip(
                                selected = a11y.themePreference == pref,
                                onClick = { viewModel.updateAccessibilitySettings(a11y.copy(themePreference = pref)) },
                                label = { Text(label) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                        }
                    }

                    // App Language Selector (defaults to system language; switches UI & AI commentary live)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr(R.string.settings_language_heading), style = MaterialTheme.typography.labelLarge)
                        Text(
                            tr(R.string.settings_language_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = a11y.appLanguageCode.isEmpty(),
                                onClick = { viewModel.updateAccessibilitySettings(a11y.copy(appLanguageCode = "")) },
                                label = { Text(tr(R.string.settings_language_system)) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            )
                            for (code in AppLocalization.SUPPORTED_LANGUAGE_CODES) {
                                FilterChip(
                                    selected = a11y.appLanguageCode.equals(code, ignoreCase = true),
                                    onClick = { viewModel.updateAccessibilitySettings(a11y.copy(appLanguageCode = code)) },
                                    label = { Text(AppLocalization.nativeLanguageName(code)) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.highContrast,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(highContrast = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_high_contrast_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_high_contrast_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.showZoomControls,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showZoomControls = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_zoom_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_zoom_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.showStepHints,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(showStepHints = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_hints_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_hints_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.enableDragAndDrop,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableDragAndDrop = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_dnd_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_dnd_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.enableAiMessages,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableAiMessages = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_ai_comments_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_ai_comments_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.enableHaptics,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableHaptics = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_haptics_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_haptics_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.enableSoundEffects,
                            onCheckedChange = { viewModel.updateAccessibilitySettings(a11y.copy(enableSoundEffects = it)) }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_sound_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_sound_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    val notifContext = LocalContext.current
                    val notifPermissionLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) { granted ->
                        viewModel.updateAccessibilitySettings(a11y.copy(enableTurnNotifications = granted))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
                    ) {
                        Switch(
                            checked = a11y.enableTurnNotifications,
                            onCheckedChange = { enable ->
                                if (enable &&
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !CloudTurnNotificationManager.hasNotificationPermission(notifContext)
                                ) {
                                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    viewModel.updateAccessibilitySettings(a11y.copy(enableTurnNotifications = enable))
                                }
                            },
                            modifier = Modifier.testTag("turn_notifications_switch")
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(tr(R.string.settings_turn_notif_title), fontWeight = FontWeight.SemiBold)
                            Text(tr(R.string.settings_turn_notif_desc), style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    HorizontalDivider()
                    Text(
                        tr(R.string.quick_play_settings_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = quickPlaySummaryText(uiState, viewModel),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = AppLocalization.aiLevelLabel(res, uiState.quickPlaySettings.aiTier) +
                                    " • " + AppLocalization.aiStyleName(res, uiState.quickPlaySettings.aiStyle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = { showQuickPlayDialog = true },
                                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 46.dp)
                                ) {
                                    Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr(R.string.quick_play_customize_btn))
                                }
                                if (uiState.quickPlaySettings.isCustomized) {
                                    OutlinedButton(
                                        onClick = { viewModel.resetQuickPlaySettings() },
                                        modifier = Modifier.defaultMinSize(minHeight = 46.dp)
                                    ) {
                                        Text(tr(R.string.quick_play_reset_short))
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()
                    // Live Board & Tile Preview (Issue #55)
                    val isDarkPreview = resolveDarkTheme(a11y)
                    val previewBg = BoardPalette.bonusColor(
                        com.competitivewords.core.model.BonusSquareType.NONE,
                        dark = isDarkPreview,
                        highContrast = a11y.highContrast,
                        boardTheme = a11y.boardTheme
                    )
                    val previewGrid = BoardPalette.gridLineColor(isDarkPreview, a11y.highContrast, a11y.boardTheme)
                    val previewTileFace = BoardPalette.tileFaceColor(a11y.tileTheme)
                    val previewTileText = BoardPalette.tileTextColor(a11y.tileTheme)
                    val previewTileBorder = BoardPalette.tileBorderColor(a11y.tileTheme)

                    Text(
                        tr(R.string.theme_preview_heading),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Surface(
                        color = previewBg,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.5.dp, previewGrid),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Sample bonus square (2W)
                            Surface(
                                color = BoardPalette.bonusColor(
                                    com.competitivewords.core.model.BonusSquareType.DOUBLE_WORD,
                                    dark = isDarkPreview,
                                    highContrast = a11y.highContrast,
                                    boardTheme = a11y.boardTheme
                                ),
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, previewGrid),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("2W", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                            // Sample letter tiles ("W", "O", "R", "D")
                            val sampleTiles = listOf("W" to 4, "O" to 1, "R" to 1, "D" to 2)
                            sampleTiles.forEach { (sym, pts) ->
                                Surface(
                                    color = previewTileFace,
                                    shape = RoundedCornerShape(6.dp),
                                    shadowElevation = 2.dp,
                                    border = BorderStroke(1.5.dp, previewTileBorder),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(Modifier.fillMaxSize()) {
                                        Text(
                                            sym,
                                            color = previewTileText,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 18.sp,
                                            modifier = Modifier.align(Alignment.Center)
                                        )
                                        Text(
                                            pts.toString(),
                                            color = previewTileText,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 9.sp,
                                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp)
                                        )
                                    }
                                }
                            }
                            // Sample bonus square (3L)
                            Surface(
                                color = BoardPalette.bonusColor(
                                    com.competitivewords.core.model.BonusSquareType.TRIPLE_LETTER,
                                    dark = isDarkPreview,
                                    highContrast = a11y.highContrast,
                                    boardTheme = a11y.boardTheme
                                ),
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(1.dp, previewGrid),
                                modifier = Modifier.size(42.dp)
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("3L", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    Text(
                        tr(R.string.theme_board_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BoardTheme.values().forEach { bTheme ->
                            val unlocked = bTheme.isUnlocked(earnedBadges)
                            val selected = a11y.boardTheme == bTheme
                            val (boardSwatch, gridSwatch) = BoardPalette.boardPreviewSwatch(bTheme)
                            OutlinedCard(
                                border = BorderStroke(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = unlocked) {
                                        viewModel.updateAccessibilitySettings(a11y.copy(boardTheme = bTheme))
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(boardSwatch)
                                        )
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clip(CircleShape)
                                                .background(gridSwatch)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            AppLocalization.boardThemeLabel(res, bTheme),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                        Text(
                                            if (unlocked) {
                                                tr(R.string.theme_board_unlocked)
                                            } else {
                                                tr(R.string.theme_board_unlock_req, bTheme.requiredBadges)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (unlocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (selected) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    } else if (!unlocked) {
                                        Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        tr(R.string.theme_tile_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TileTheme.values().forEach { tTheme ->
                            val selected = a11y.tileTheme == tTheme
                            val (faceSwatch, inkSwatch) = BoardPalette.tilePreviewSwatch(tTheme)
                            OutlinedCard(
                                border = BorderStroke(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        viewModel.updateAccessibilitySettings(a11y.copy(tileTheme = tTheme))
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        color = faceSwatch,
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.5.dp, BoardPalette.tileBorderColor(tTheme)),
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Box(Modifier.fillMaxSize()) {
                                            Text(
                                                "A",
                                                color = inkSwatch,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 15.sp,
                                                modifier = Modifier.align(Alignment.Center)
                                            )
                                            Text(
                                                "1",
                                                color = inkSwatch,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 8.sp,
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 2.dp)
                                            )
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            AppLocalization.tileThemeLabel(res, tTheme),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                    if (selected) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider()
                    Text(tr(R.string.settings_player_name_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { raw ->
                            val clean = raw.replace("\r", "").replace("\n", "")
                            displayName = clean
                            if (clean.isNotBlank()) {
                                viewModel.updateProfile(clean, uiState.profile.avatarColorHex)
                            }
                        },
                        label = { Text(tr(R.string.settings_your_name_label)) },
                        supportingText = { Text(tr(R.string.settings_saved_auto)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    HorizontalDivider()
                    Text(
                        tr(R.string.backup_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        tr(R.string.backup_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (uiState.authenticatedUid.isNotBlank()) {
                        ElevatedCard(
                            colors = CardDefaults.elevatedCardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.CloudUpload,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = uiState.authenticatedEmail?.takeIf { it.isNotBlank() } ?: uiState.profile.displayName,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val syncStatusText = when {
                                            uiState.cloudBackupSyncing -> tr(R.string.fb_room_syncing_badge)
                                            !uiState.cloudBackupError.isNullOrBlank() -> uiState.cloudBackupError
                                            uiState.cloudBackupLastSyncedEpochMs != null -> tr(R.string.fb_room_synced_badge)
                                            else -> tr(R.string.fb_room_synced_badge)
                                        }
                                        Text(
                                            text = syncStatusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (!uiState.cloudBackupError.isNullOrBlank()) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (uiState.cloudBackupSyncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else if (uiState.cloudBackupLastSyncedEpochMs != null && uiState.cloudBackupError.isNullOrBlank()) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { viewModel.syncCloudBackupNow(showStatus = true) },
                                        enabled = !uiState.cloudBackupSyncing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr(R.string.pgs_cloud_save_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.restoreCloudBackupNow() },
                                        enabled = !uiState.cloudBackupSyncing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(tr(R.string.pgs_cloud_restore_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = tr(R.string.guest_disabled_cloud_backup),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = tr(R.string.guest_backup_disabled_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = onRequestSignIn,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("backup_sign_in_button")
                                ) {
                                    Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(tr(R.string.auth_sign_in_google))
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { exportBackupLauncher.launch("competitive-words-backup.json") },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.backup_export_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.backup_import_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    HorizontalDivider()
                    val pgs = uiState.playGamesStatus
                    Text(
                        tr(R.string.pgs_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        tr(R.string.pgs_section_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val pgsStatusLabel = when {
                        !pgs.isConfigured -> tr(R.string.pgs_status_not_configured)
                        pgs.isSignedIn && !pgs.playerDisplayName.isNullOrBlank() ->
                            tr(R.string.pgs_status_signed_in, pgs.playerDisplayName)
                        pgs.isSignedIn -> tr(R.string.pgs_status_signed_in_generic)
                        else -> tr(R.string.pgs_status_signed_out)
                    }
                    Surface(
                        color = if (pgs.isSignedIn) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.SportsEsports,
                                contentDescription = null,
                                tint = if (pgs.isSignedIn) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = pgsStatusLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = if (pgs.isSignedIn) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            if (pgs.cloudSyncInProgress) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!pgs.isSignedIn) {
                            Button(
                                onClick = { viewModel.signInToPlayGames() },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(AppIcons.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr(R.string.pgs_sign_in_btn))
                            }
                        }
                        FilledTonalButton(
                            onClick = onOpenPlayGamesAchievements,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.EmojiEvents, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.pgs_achievements_btn))
                        }
                        FilledTonalButton(
                            onClick = onOpenPlayGamesLeaderboards,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.Leaderboard, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.pgs_leaderboards_btn))
                        }
                        OutlinedButton(
                            onClick = { viewModel.saveBackupToPlayGamesCloud() },
                            enabled = !pgs.cloudSyncInProgress,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.pgs_cloud_save_btn))
                        }
                        OutlinedButton(
                            onClick = { viewModel.restoreBackupFromPlayGamesCloud() },
                            enabled = !pgs.cloudSyncInProgress,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(AppIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.pgs_cloud_restore_btn))
                        }
                    }

                    HorizontalDivider()
                    Text(tr(R.string.settings_stats_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Text(tr(R.string.settings_stats_line1, uiState.stats.matchesPlayed, uiState.stats.wins, uiState.stats.losses))
                    Text(tr(R.string.settings_stats_line2, uiState.stats.averageScore, uiState.stats.highestScoringWord, uiState.stats.highestWordScore))

                    HorizontalDivider()
                    Text(tr(R.string.settings_dictionaries_heading), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 60.dp)
                            .clickable { onOpenLexicons() }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(AppIcons.MenuBook, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text(tr(R.string.settings_dictionaries_card_title), fontWeight = FontWeight.Bold)
                                    Text(
                                        tr(R.string.settings_dictionaries_card_sub, uiState.installedLexicons.size),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.settings_a11y_open_dictionaries))
                        }
                    }

                    HorizontalDivider()
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tr(R.string.sms_turn_auto_import_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr(R.string.sms_turn_auto_import_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = uiState.networkSettings.autoImportMessageTurns,
                                onCheckedChange = { viewModel.setAutoImportMessageTurns(it) },
                                modifier = Modifier.testTag("settings_sms_auto_import_switch")
                            )
                        }
                    }

                    HorizontalDivider()
                    // Progressive disclosure: hide technical public key & WebRTC/TURN server settings by default
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedTechnical = !showAdvancedTechnical }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tr(R.string.settings_advanced_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr(R.string.settings_advanced_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                if (showAdvancedTechnical) AppIcons.ExpandLess else AppIcons.ExpandMore,
                                contentDescription = if (showAdvancedTechnical) tr(R.string.settings_a11y_hide_advanced) else tr(R.string.settings_a11y_show_advanced)
                            )
                        }
                    }

                    if (showAdvancedTechnical) {
                        Text(tr(R.string.settings_public_key, uiState.profile.publicKeyHex), style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = signalingUrl,
                            onValueChange = { raw ->
                                val clean = raw.replace("\r", "").replace("\n", "").trim()
                                signalingUrl = clean
                                viewModel.updateNetworkSettings(
                                    uiState.networkSettings.copy(signalingServerUrl = clean)
                                )
                            },
                            label = { Text(tr(R.string.settings_signaling_url)) },
                            supportingText = { Text(tr(R.string.settings_saved_auto)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    HorizontalDivider()
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clickable { showMultiplayerGuide = true }
                            .testTag("settings_mp_implications_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tr(R.string.mp_guide_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr(R.string.mp_guide_settings_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.mp_guide_title))
                        }
                    }

                    HorizontalDivider()
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clickable { showPrivacyDialog = true }
                            .testTag("settings_privacy_policy_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tr(R.string.settings_privacy_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr(R.string.settings_privacy_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.settings_privacy_title))
                        }
                    }

                    HorizontalDivider()
                    OutlinedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 56.dp)
                            .clickable { showLicensesDialog = true }
                            .testTag("settings_licenses_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tr(R.string.settings_licenses_title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr(R.string.settings_licenses_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(AppIcons.ChevronRight, contentDescription = tr(R.string.settings_licenses_title))
                        }
                    }
                }
            }
        }
    }
}

private const val PRIVACY_POLICY_WEB_URL = "https://senorsunday.github.io/competitive-words/privacy-policy.html"
private const val ACCOUNT_DELETION_WEB_URL = "https://senorsunday.github.io/competitive-words/account-deletion.html"

@Composable
fun PrivacyPolicyDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val policyText = remember {
        runCatching {
            context.assets.open("licenses/PRIVACY_POLICY.txt").bufferedReader().use { it.readText() }
        }.getOrElse {
            "Privacy Policy: $PRIVACY_POLICY_WEB_URL\nAccount Deletion: $ACCOUNT_DELETION_WEB_URL"
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("privacy_policy_dialog"),
        title = {
            Text(
                text = tr(R.string.settings_privacy_title),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = policyText,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_WEB_URL)))
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("privacy_open_web_btn")
                    ) {
                        Text(tr(R.string.settings_privacy_open_web), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ACCOUNT_DELETION_WEB_URL)))
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("privacy_open_deletion_web_btn")
                    ) {
                        Text(tr(R.string.settings_privacy_deletion_web), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}
