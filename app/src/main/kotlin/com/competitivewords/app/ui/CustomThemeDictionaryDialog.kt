package com.competitivewords.app.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.ThemeModeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Material 3 dialog for creating, editing, importing (.txt via zero-permission SAF),
 * remixing from built-in themes, live balance-checking, and deleting custom Theme Mode dictionaries.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomThemeDictionaryDialog(
    initialDictionary: ThemeModeEngine.CustomThemeDictionary?,
    rackSize: Int,
    onSave: (name: String, rawWords: String, editingId: String?) -> Unit,
    onDelete: ((id: String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val res = LocalAppResources.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var name by remember(initialDictionary?.id) {
        mutableStateOf(initialDictionary?.name.orEmpty())
    }
    var rawWords by remember(initialDictionary?.id) {
        mutableStateOf(initialDictionary?.words?.joinToString("\n").orEmpty())
    }
    var showStarterMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember(initialDictionary?.id) { mutableStateOf(false) }
    var importFeedback by remember { mutableStateOf<String?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val parsed = remember(rawWords) {
        ThemeModeEngine.parseCustomWordInput(rawWords)
    }
    val cleanName = remember(name) { ThemeModeEngine.sanitizeCustomName(name) }
    val hasEnoughWords = parsed.words.size >= ThemeModeEngine.MIN_CUSTOM_WORDS
    val canSave = cleanName.isNotBlank() && hasEnoughWords

    // Debounced off-main-thread Monte Carlo balance check so typing remains smooth
    var balanceReport by remember { mutableStateOf<ThemeModeEngine.ThemeBalanceReport?>(null) }
    var analyzingBalance by remember { mutableStateOf(false) }
    LaunchedEffect(parsed.words, rackSize) {
        if (parsed.words.size < ThemeModeEngine.MIN_CUSTOM_WORDS) {
            balanceReport = null
            analyzingBalance = false
            return@LaunchedEffect
        }
        analyzingBalance = true
        delay(240L)
        val computed = withContext(Dispatchers.Default) {
            ThemeModeEngine.analyzeBalanceForWords(
                words = parsed.words,
                rackSize = rackSize,
                samples = 60
            )
        }
        balanceReport = computed
        analyzingBalance = false
    }

    // Zero-permission SAF text file import (.txt / plain text) executed off the main thread with a strict 512 KB cap
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val currentName = name
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val maxBytes = 512 * 1024
                    val content = context.contentResolver.openInputStream(uri)?.use { stream ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8 * 1024)
                        var remaining = maxBytes
                        while (remaining > 0) {
                            val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            remaining -= read
                        }
                        // Importing a prefix would silently drop words (or cut one in half), so reject the file.
                        require(stream.read() < 0) { "Dictionary file is larger than 512 KB" }
                        out.toString(Charsets.UTF_8.name())
                    }.orEmpty()
                    val importedParsed = ThemeModeEngine.parseCustomWordInput(content)
                    val imported = importedParsed.words.takeIf { it.isNotEmpty() }?.joinToString("\n")
                    val inferredName = if (importedParsed.words.isNotEmpty() && currentName.isBlank()) {
                        val fileName = context.contentResolver.query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME),
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }
                        fileName?.substringBeforeLast('.')?.replace('_', ' ')?.replace('-', ' ')
                            ?.takeIf { it.isNotBlank() }
                            ?.let { ThemeModeEngine.sanitizeCustomName(it) }
                    } else {
                        null
                    }
                    Triple(importedParsed.words.size, imported, inferredName)
                }
            }
            result.onSuccess { (count, imported, inferredName) ->
                if (count > 0 && imported != null) {
                    // Merge into the draft as it is now, so edits made during the read are kept.
                    val current = rawWords
                    rawWords = if (current.isBlank()) {
                        imported
                    } else {
                        ThemeModeEngine.parseCustomWordInput("$current\n$imported").words.joinToString("\n")
                    }
                    if (name.isBlank() && !inferredName.isNullOrBlank()) {
                        name = inferredName
                    }
                    importFeedback = res.getString(R.string.custom_theme_import_ok, count)
                } else {
                    importFeedback = res.getString(R.string.custom_theme_import_empty)
                }
            }.onFailure {
                importFeedback = res.getString(R.string.custom_theme_import_failed)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = tr(
                    if (initialDictionary == null) R.string.custom_theme_create_title
                    else R.string.custom_theme_edit_title
                ),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= ThemeModeEngine.MAX_CUSTOM_NAME_LENGTH) name = it },
                    label = { Text(tr(R.string.custom_theme_name_label)) },
                    placeholder = { Text(tr(R.string.custom_theme_name_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_theme_name_input")
                )

                // Import / Starter / Copy helpers
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilledTonalButton(
                        onClick = { importLauncher.launch(arrayOf("text/plain", "text/*")) },
                        shape = FullLabelShape,
                        contentPadding = FullLabelPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("custom_theme_import_txt_btn")
                    ) {
                        Icon(AppIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        FullButtonLabel(tr(R.string.custom_theme_import_txt_btn))
                    }

                    Box {
                        OutlinedButton(
                            onClick = { showStarterMenu = true },
                            shape = FullLabelShape,
                            contentPadding = FullLabelPadding,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("custom_theme_starter_btn")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            FullButtonLabel(tr(R.string.custom_theme_copy_builtin_btn))
                        }
                        DropdownMenu(
                            expanded = showStarterMenu,
                            onDismissRequest = { showStarterMenu = false }
                        ) {
                            ThemeModeEngine.ThemeCategory.entries.forEach { cat ->
                                val catLabel = tr(themeCategoryLabelRes(cat))
                                DropdownMenuItem(
                                    text = {
                                        Text("$catLabel (${ThemeModeEngine.wordsFor(cat).size})")
                                    },
                                    onClick = {
                                        val words = ThemeModeEngine.wordsFor(cat).sorted()
                                        rawWords = words.joinToString("\n")
                                        if (name.isBlank()) {
                                            name = ThemeModeEngine.sanitizeCustomName("$catLabel Remix")
                                        }
                                        showStarterMenu = false
                                    }
                                )
                            }
                        }
                    }

                    if (parsed.words.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(parsed.words.joinToString("\n")))
                                copiedFeedback = true
                            },
                            shape = FullLabelShape,
                            contentPadding = FullLabelPadding,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("custom_theme_copy_words_btn")
                        ) {
                            Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            FullButtonLabel(tr(if (copiedFeedback) R.string.custom_theme_copied_btn else R.string.custom_theme_copy_words_btn))
                        }
                    }
                }

                importFeedback?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedTextField(
                    value = rawWords,
                    onValueChange = {
                        rawWords = it
                        copiedFeedback = false
                    },
                    label = { Text(tr(R.string.custom_theme_words_label)) },
                    placeholder = { Text(tr(R.string.custom_theme_words_hint)) },
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_theme_words_input")
                )

                // Parsed counts summary
                Text(
                    text = tr(
                        R.string.custom_theme_parse_stats,
                        parsed.words.size,
                        parsed.duplicateCount,
                        parsed.ignoredTokenCount
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (hasEnoughWords) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold
                )

                if (!hasEnoughWords) {
                    Text(
                        text = tr(R.string.custom_theme_min_words_error, ThemeModeEngine.MIN_CUSTOM_WORDS),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (analyzingBalance && balanceReport == null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Text(
                                        text = tr(R.string.custom_theme_analyzing_balance),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            } else {
                                balanceReport?.let { rep ->
                                    val gradeRes = when (rep.grade) {
                                        ThemeModeEngine.BalanceGrade.EXCELLENT -> R.string.theme_balance_excellent
                                        ThemeModeEngine.BalanceGrade.GOOD -> R.string.theme_balance_good
                                        ThemeModeEngine.BalanceGrade.TIGHT -> R.string.theme_balance_tight
                                        ThemeModeEngine.BalanceGrade.HARD -> R.string.theme_balance_hard
                                    }
                                    Text(
                                        text = tr(
                                            R.string.theme_balance_summary,
                                            rep.wordCount,
                                            rep.openingPlayableRatePercent,
                                            String.format(Locale.US, "%.1f", rep.avgWordsPerOpeningRack),
                                            rep.blankCount,
                                            tr(gradeRes)
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                            if (parsed.words.size < 80) {
                                Text(
                                    text = tr(R.string.custom_theme_small_list_tip),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                )
                            }
                        }
                    }
                }

                // Delete action when editing an existing custom theme
                if (initialDictionary != null && onDelete != null) {
                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                    if (!confirmDelete) {
                        TextButton(
                            onClick = { confirmDelete = true },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("custom_theme_delete_btn")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr(R.string.custom_theme_delete_btn))
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr(R.string.custom_theme_delete_confirm_prompt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { confirmDelete = false },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) { Text(tr(R.string.action_cancel)) }
                            Button(
                                onClick = {
                                    onDelete(initialDictionary.id)
                                    onDismiss()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("custom_theme_delete_confirm_btn")
                            ) { Text(tr(R.string.action_delete)) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                onClick = {
                    onSave(cleanName, rawWords, initialDictionary?.id)
                    onDismiss()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("custom_theme_save_btn")
            ) {
                Text(tr(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_cancel))
            }
        }
    )
}
