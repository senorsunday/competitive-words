package com.competitivewords.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.competitivewords.app.data.LexiconPackRepository
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry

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
                    // Download, import and catalog-refresh results (including failures) show here
                    // so they're visible without leaving the manager.
                    uiState.statusMessage?.takeIf { it.isNotBlank() }?.let { status ->
                        item {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                            ) {
                                Text(
                                    status,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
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
                                    when {
                                        ref.isUserImported -> tr(R.string.lexicon_imported_label)
                                        LexiconPackRepository.isBundledId(ref.id) -> tr(R.string.lexicon_builtin_label)
                                        else -> tr(R.string.lexicon_downloaded_label)
                                    },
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

/** Player IDs that local (single-device) games give the device owner's seat 0. */
private val LOCAL_DEVICE_SEAT_ZERO_IDS = setOf("gb-human-0", "item-human-0", "ffa-human-0", "local-human-0")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MatchHistoryScreen(
    uiState: AppUiState,
    onOpenFinishedMatch: (matchId: String) -> Unit,
    onReplaySameTiles: ((MatchHistoryEntry) -> Unit)? = null,
    onToggleFavorite: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onImportReplay: ((String) -> String?)? = null,
    onBack: () -> Unit
) {
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableStateOf(0) } // 0=All, 1=Favorites, 2=Wins
    var showImportDialog by remember { mutableStateOf(false) }
    var importCodeInput by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<MatchHistoryEntry?>(null) }
    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(tr(R.string.history_delete_title)) },
            text = { Text(tr(R.string.history_delete_body, entry.rulesetName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDelete(entry.matchId)
                    },
                    modifier = Modifier.testTag("history_delete_confirm_btn")
                ) {
                    Text(tr(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(tr(R.string.action_cancel))
                }
            }
        )
    }
    val filteredHistory = remember(
        uiState.matchHistory, searchQuery, filterTab, uiState.profile.publicKeyHex, uiState.authenticatedUid
    ) {
        val q = searchQuery.trim().lowercase()
        // Seats carry the profile key, or the Firebase UID in cloud games such as Growing Board Hard.
        val myIds = setOf(uiState.profile.publicKeyHex, uiState.authenticatedUid).filter { it.isNotBlank() }.toSet()
        uiState.matchHistory.filter { h ->
            val passesFilter = when (filterTab) {
                1 -> h.isFavorite
                2 -> {
                    // Match the profile key or the signed-in UID. Records with no player IDs (older
                    // single-device saves) and local games whose seat 0 carries this device's own local
                    // seat ID (Item Mode, Free-for-All, Growing Board, local lobby seats) fall back to seat 0; any other set of IDs
                    // belongs to other players.
                    val mySeat = h.playerIdsBySeat.entries.firstOrNull { it.value in myIds }?.key
                        ?: if (h.playerIdsBySeat.isEmpty() || h.playerIdsBySeat[0] in LOCAL_DEVICE_SEAT_ZERO_IDS) 0 else null
                    val top = h.finalScores.values.maxOrNull() ?: 0
                    val myScore = mySeat?.let { h.finalScores[it] } ?: Int.MIN_VALUE
                    myScore == top && top > 0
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
                                    val winningSeats = h.winningSeats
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
                                                    IconButton(
                                                        onClick = { pendingDelete = h },
                                                        modifier = Modifier
                                                            .size(48.dp)
                                                            .testTag("history_delete_btn_${h.matchId}")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Delete,
                                                            contentDescription = tr(R.string.history_delete_title),
                                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                            val scoreLine = h.playerNamesBySeat.entries
                                                .sortedBy { it.key }
                                                .joinToString("  •  ") { (seat, name) ->
                                                    val s = h.finalScores[seat] ?: 0
                                                    if (seat in winningSeats) res.getString(R.string.history_winner_score, name, s) else "$name — $s"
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
