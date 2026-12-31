package com.competitivewords.app.ui

import com.competitivewords.app.data.WordDefinitionRepository
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import android.content.Intent
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.competitivewords.app.R
import com.competitivewords.app.data.MatchHistoryEntry
import com.competitivewords.app.ui.theme.AccessibilitySettings
import com.competitivewords.app.ui.theme.BoardPalette
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.app.ui.theme.ThemePreference
import com.competitivewords.core.ai.AiCommentaryMessage
import com.competitivewords.core.ai.MatchCoach
import com.competitivewords.core.engine.AchievementProgress
import com.competitivewords.core.engine.BestOfSeriesState
import com.competitivewords.core.engine.LetterScorePart
import com.competitivewords.core.engine.MatchEngine
import com.competitivewords.core.engine.MatchReplay
import com.competitivewords.core.engine.MatchShareCardFormatter
import com.competitivewords.core.engine.MatchStandings
import com.competitivewords.core.engine.PlayedTileInspection
import com.competitivewords.core.engine.TileBagTracker
import com.competitivewords.core.engine.TileInspector
import com.competitivewords.core.engine.WordScoreBreakdown
import com.competitivewords.core.model.*
import com.competitivewords.core.tiles.LanguageRegistry
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Compact floating tap-to-dismiss AI commentary banner.
 * Floats over the top of the board without changing board size or zoom.
 */
@Composable
internal fun AiCommentaryBanner(
    message: AiCommentaryMessage,
    highContrast: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dismissDesc = tr(R.string.match_ai_a11y_dismiss, message.text)
    val dismissActionLabel = tr(R.string.match_ai_a11y_dismiss_action)
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 6.dp,
        border = BorderStroke(
            width = if (highContrast) 2.5.dp else 1.5.dp,
            color = MaterialTheme.colorScheme.secondary
        ),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onDismiss)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = dismissDesc
                onClick(label = dismissActionLabel) {
                    onDismiss()
                    true
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = tr(R.string.match_ai_dismiss),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/**
 * Large-print dialog showing who placed a tapped tile, every word formed using that letter,
 * and the exact letter-by-letter + bonus multiplier score breakdown for each word.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayedTileInspectionDialog(
    inspection: PlayedTileInspection,
    highContrast: Boolean,
    languageCode: String = "en",
    isWordBookmarked: ((String) -> Boolean)? = null,
    onBookmarkWord: ((word: String, score: Int) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Miniature tile badge
                Surface(
                    color = BoardPalette.TileFaceLight,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(if (highContrast) 3.dp else 2.dp, Color(0xFF1F1A12)),
                    modifier = Modifier.size(50.dp)
                ) {
                    Box(Modifier.fillMaxSize()) {
                        Text(
                            text = inspection.symbol,
                            color = BoardPalette.TileText,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 22.sp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                        Text(
                            text = inspection.points.toString(),
                            color = BoardPalette.TileText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 4.dp, bottom = 2.dp)
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (inspection.isBlank) tr(R.string.inspect_blank_title, inspection.symbol)
                        else tr(R.string.inspect_tile_title, inspection.symbol, inspection.points),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (inspection.placedOnTurn > 0) {
                            tr(R.string.inspect_placed_by, inspection.placedByName, inspection.placedOnTurn)
                        } else {
                            tr(R.string.inspect_row_col, inspection.coord.y + 1, inspection.coord.x + 1)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (inspection.words.isEmpty()) {
                    Text(
                        text = tr(R.string.inspect_no_history),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        text = if (inspection.words.size == 1) tr(R.string.inspect_word_single)
                        else tr(R.string.inspect_words_plural, inspection.words.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }
                    )
                    for (word in inspection.words) {
                        WordBreakdownCard(
                            breakdown = word,
                            tappedCoord = inspection.coord,
                            tappedTileId = inspection.tileId,
                            highContrast = highContrast,
                            languageCode = languageCode,
                            showDefinition = true,
                            bookmarked = isWordBookmarked?.invoke(word.rawWord) == true,
                            onBookmark = onBookmarkWord?.let { cb -> { cb(word.rawWord, word.totalWordScore) } }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minWidth = 110.dp, minHeight = 52.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

/**
 * Pre-submit score breakdown dialog opened when tapping the floating `+pts` preview pill.
 * Shows itemized letter/word multipliers, house-rule multipliers, and full-rack bonus before playing.
 */
@Composable
internal fun DraftScoreBreakdownDialog(
    breakdowns: List<WordScoreBreakdown>,
    fullRackBonus: Int,
    totalScore: Int,
    highContrast: Boolean,
    mysteryBonusSquares: Boolean = false,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.match_draft_breakdown_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = tr(R.string.match_draft_breakdown_total, totalScore),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("draft_score_breakdown_dialog"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (word in breakdowns) {
                    WordBreakdownCard(
                        breakdown = word,
                        tappedCoord = Coord(-1, -1),
                        highContrast = highContrast
                    )
                }
                if (fullRackBonus > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = tr(R.string.inspect_full_rack_bonus, fullRackBonus, totalScore),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                if (mysteryBonusSquares) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("draft_breakdown_mystery_note")
                    ) {
                        Text(
                            text = tr(R.string.match_draft_breakdown_mystery_note),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minWidth = 110.dp, minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordBreakdownCard(
    breakdown: WordScoreBreakdown,
    tappedCoord: Coord,
    highContrast: Boolean,
    tappedTileId: Int? = null,
    languageCode: String = "en",
    showDefinition: Boolean = false,
    bookmarked: Boolean = false,
    onBookmark: (() -> Unit)? = null
) {
    val res = LocalAppResources.current
    val directionLabel = AppLocalization.cursorDirectionLabel(
        res = res,
        axis = breakdown.axis,
        stepDir = if (breakdown.isReversed) -1 else 1
    )
    OutlinedCard(
        border = BorderStroke(
            width = if (highContrast) 2.5.dp else 1.5.dp,
            color = MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.fillMaxWidth()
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = breakdown.word,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = tr(R.string.inspect_word_meta, breakdown.playerName, breakdown.turnNumber, directionLabel),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (onBookmark != null) {
                        IconButton(
                            onClick = onBookmark,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("inspect_bookmark_${breakdown.rawWord}")
                        ) {
                            Icon(
                                imageVector = if (bookmarked) AppIcons.Bookmark else AppIcons.BookmarkBorder,
                                contentDescription = tr(if (bookmarked) R.string.wordbank_saved_badge else R.string.wordbank_save_btn),
                                tint = if (bookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = tr(R.string.unit_pts_plus, breakdown.totalWordScore),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            if (breakdown.bidirectionalBonus != BidirectionalWordBonus.NONE) {
                val isPalindrome = breakdown.bidirectionalBonus == BidirectionalWordBonus.PALINDROME_TRIPLE
                val badgeText = if (isPalindrome) {
                    tr(R.string.inspect_palindrome_bonus_badge)
                } else {
                    tr(
                        R.string.inspect_bidirectional_bonus_badge,
                        breakdown.rawWord,
                        breakdown.reverseWord ?: breakdown.rawWord.reversed()
                    )
                }
                Surface(
                    color = if (isPalindrome) MaterialTheme.colorScheme.tertiaryContainer
                    else MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inspect_house_bonus_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.AutoAwesome,
                            contentDescription = null,
                            tint = if (isPalindrome) MaterialTheme.colorScheme.onTertiaryContainer
                            else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isPalindrome) MaterialTheme.colorScheme.onTertiaryContainer
                            else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }

            // Visual letter chips showing active letter/word multipliers on that turn
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (part in breakdown.letterParts) {
                    val isTapped = if (tappedTileId != null && part.tileId != null) {
                        part.tileId == tappedTileId
                    } else {
                        part.coord == tappedCoord
                    }
                    BreakdownLetterChip(
                        part = part,
                        isTappedLetter = isTapped,
                        highContrast = highContrast
                    )
                }
            }

            // Clear score math equation
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = breakdown.formulaText(),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (breakdown.turnFullRackBonus > 0) {
                        Text(
                            text = tr(R.string.inspect_full_rack_bonus, breakdown.turnFullRackBonus, breakdown.turnTotalScore),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (breakdown.turnTotalScore > breakdown.totalWordScore) {
                        Text(
                            text = tr(R.string.inspect_turn_total_cross, breakdown.turnTotalScore),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (showDefinition && breakdown.rawWord.length >= 2) {
                var definition by remember(breakdown.rawWord, languageCode) {
                    mutableStateOf(WordDefinitionRepository.lookupOffline(breakdown.rawWord, languageCode))
                }
                var loadingDef by remember(breakdown.rawWord, languageCode) { mutableStateOf(true) }
                LaunchedEffect(breakdown.rawWord, languageCode) {
                    loadingDef = true
                    val fetched = WordDefinitionRepository.lookup(breakdown.rawWord, languageCode)
                    if (fetched != null) definition = fetched
                    loadingDef = false
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inspect_word_definition_${breakdown.rawWord}")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val def = definition
                        when {
                            def != null -> {
                                Text(
                                    text = "${def.partOfSpeech} • ${def.definition}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                WordDefinitionAttributionFooter(def = def)
                            }
                            loadingDef -> {
                                Text(
                                    text = tr(R.string.word_definition_loading),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            else -> {
                                Text(
                                    text = tr(R.string.word_definition_unavailable),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Displays CC BY-SA 4.0 / CC0 1.0 attribution for word definitions with direct clickable links
 * to the originating Wiktionary article (contributor history) and license deed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordDefinitionAttributionFooter(
    def: WordDefinitionRepository.WordDefinition,
    modifier: Modifier = Modifier
) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = tr(R.string.word_definition_license_source, def.licenseAttribution),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            def.sourceUrl?.let { url ->
                Text(
                    text = "Wiktionary ↗",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { try { uriHandler.openUri(url) } catch (_: Throwable) {} }
                        .padding(vertical = 2.dp)
                        .testTag("word_def_source_link")
                )
            }
            val licenseBadge = if (def.sourceUrl != null) "CC BY-SA 4.0 ↗" else "CC0 1.0 ↗"
            Text(
                text = licenseBadge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable { try { uriHandler.openUri(def.licenseUrl) } catch (_: Throwable) {} }
                    .padding(vertical = 2.dp)
                    .testTag("word_def_license_link")
            )
        }
    }
}

@Composable
private fun BreakdownLetterChip(
    part: LetterScorePart,
    isTappedLetter: Boolean,
    highContrast: Boolean
) {
    val bonusTag: Pair<String, Color>? = when {
        part.letterMultiplier == 4 -> "4L" to Color(if (highContrast) BoardPalette.HC_QUADRUPLE_LETTER_HEX else BoardPalette.QUADRUPLE_LETTER_HEX)
        part.letterMultiplier == 3 -> "3L" to Color(if (highContrast) BoardPalette.HC_TRIPLE_LETTER_HEX else BoardPalette.TRIPLE_LETTER_HEX)
        part.letterMultiplier == 2 -> "2L" to Color(if (highContrast) BoardPalette.HC_DOUBLE_LETTER_HEX else BoardPalette.DOUBLE_LETTER_HEX)
        part.wordMultiplierOnSquare == 3 -> "3W" to Color(if (highContrast) BoardPalette.HC_TRIPLE_WORD_HEX else BoardPalette.TRIPLE_WORD_HEX)
        part.wordMultiplierOnSquare == 2 -> "2W" to Color(if (highContrast) BoardPalette.HC_DOUBLE_WORD_HEX else BoardPalette.DOUBLE_WORD_HEX)
        else -> null
    }
    val tileTheme = LocalAccessibilitySettings.current.tileTheme
    val chipInk = if (isTappedLetter) BoardPalette.TileText else BoardPalette.tileTextColor(tileTheme)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Surface(
            color = if (isTappedLetter) BoardPalette.TileFaceDraft else BoardPalette.tileFaceColor(tileTheme),
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(
                width = if (isTappedLetter) 2.5.dp else 1.5.dp,
                color = if (isTappedLetter) BoardPalette.CursorOuterRing else BoardPalette.tileBorderColor(tileTheme)
            ),
            modifier = Modifier.size(36.dp)
        ) {
            Box(Modifier.fillMaxSize()) {
                Text(
                    text = part.symbol,
                    color = chipInk,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
                Text(
                    text = part.effectivePoints.toString(),
                    color = chipInk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 2.dp, bottom = 1.dp)
                )
            }
        }
        if (bonusTag != null) {
            Surface(
                color = bonusTag.second,
                shape = RoundedCornerShape(4.dp)
            ) {
                Text(
                    text = bonusTag.first,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        } else if (part.isBlank) {
            Text(
                text = tr(R.string.label_blank_lower),
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun BagAndHistoryDialog(
    match: MatchState,
    viewerSeatIndex: Int,
    onDismiss: () -> Unit
) {
    val res = LocalAppResources.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    val unseen = remember(match.board.placedTiles, match.racks, match.rackCounts, match.remainingBagCount, match.status, viewerSeatIndex) {
        TileBagTracker.computeUnseenTiles(match, viewerSeatIndex)
    }
    val namesBySeat = remember(match.seats) { match.seats.associate { it.seatIndex to it.displayName } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                tr(R.string.match_bag_history_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    label = {
                        Text(
                            tr(R.string.match_tab_tile_bag, unseen.totalUnseen),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("match_tab_tile_bag")
                )
                FilterChip(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    label = {
                        Text(
                            tr(R.string.match_tab_turn_history, match.turnHistory.size),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("match_tab_turn_history")
                )
                FilterChip(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    label = {
                        Text(
                            tr(R.string.match_tab_rules),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("match_tab_rules")
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (selectedTab == 0) {
                    Text(
                        text = if (match.status == MatchStatus.FINISHED) {
                            tr(R.string.match_unseen_finished_summary, unseen.totalUnseen)
                        } else {
                            tr(R.string.match_unseen_summary, unseen.totalUnseen, unseen.bagCount, unseen.opponentRackCount)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Vowels / Consonants / Blanks strategic split strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bag_vcb_split_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = tr(R.string.bag_vowels_label, unseen.vowelCount),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = tr(R.string.bag_consonants_label, unseen.consonantCount),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(0.85f)
                        ) {
                            Text(
                                text = tr(R.string.bag_blanks_label, unseen.blankCount),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                            )
                        }
                    }
                    // Automatic Endgame Deduction banner when bag == 0
                    if (unseen.isOpponentRackExact) {
                        val exactRemaining = unseen.entries.filter { it.remainingCount > 0 }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("bag_endgame_exact_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = tr(R.string.bag_endgame_exact_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = tr(R.string.bag_endgame_exact_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    exactRemaining.forEach { entry ->
                                        repeat(entry.remainingCount) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = entry.symbol,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val bagTileTheme = LocalAccessibilitySettings.current.tileTheme
                        for (entry in unseen.entries) {
                            val empty = entry.remainingCount == 0
                            Surface(
                                color = if (empty) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                else BoardPalette.tileFaceColor(bagTileTheme),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (empty) MaterialTheme.colorScheme.outlineVariant else BoardPalette.tileBorderColor(bagTileTheme)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = entry.symbol,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else BoardPalette.tileTextColor(bagTileTheme),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = "×${entry.remainingCount}",
                                        fontWeight = FontWeight.Bold,
                                        color = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else BoardPalette.tileTextColor(bagTileTheme).copy(alpha = 0.8f),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                } else if (selectedTab == 1) {
                    if (match.turnHistory.isEmpty()) {
                        EmptyStateBoardIllustration(
                            message = tr(R.string.match_history_empty),
                            compact = true,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        )
                    } else {
                        for (rec in match.turnHistory.asReversed()) {
                            val actor = namesBySeat[rec.seatIndex] ?: "Seat ${rec.seatIndex + 1}"
                            val summaryText = when (val act = rec.action) {
                                is TurnAction.PlayWords -> {
                                    val words = rec.formedWords.joinToString(" + ") { it.displayLabel() }
                                    res.getString(R.string.match_history_play, rec.turnNumber, actor, words, rec.scoreDelta)
                                }
                                is TurnAction.TileSwap ->
                                    res.getString(R.string.match_history_swap, rec.turnNumber, actor, act.tileIds.size)
                                is TurnAction.Pass ->
                                    res.getString(R.string.match_history_pass, rec.turnNumber, actor)
                                is TurnAction.Resign ->
                                    res.getString(R.string.match_history_resign, rec.turnNumber, actor)
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = summaryText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                } else {
                    ActiveRulesSummaryContent(ruleset = match.ruleset)
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp)
            ) { Text(tr(R.string.action_close)) }
        }
    }
}

@Composable
private fun ActiveRulesSummaryContent(ruleset: Ruleset) {
    val res = LocalAppResources.current
    val directionsList = buildList {
        add("→ ${res.getString(R.string.label_across)}")
        add("↓ ${res.getString(R.string.label_down)}")
        if (ruleset.allowReverseHorizontal) add("← ${res.getString(R.string.label_left)}")
        if (ruleset.allowReverseVertical) add("↑ ${res.getString(R.string.label_up)}")
    }
    val houseBonusLines = buildList {
        if (ruleset.isBidirectionalDoubleEffective()) {
            add("↔×2 • ${res.getString(R.string.ruleset_double_bidirectional_title)}")
        }
        if (ruleset.isPalindromeTripleEffective()) {
            add("×3 • ${res.getString(R.string.ruleset_triple_palindrome_title)}")
        }
        if (ruleset.allowStealBlank) {
            add("⇄ • ${res.getString(R.string.ruleset_steal_blank_title)}")
        }
        if (ruleset.mysteryBonusSquares) {
            add("? • ${res.getString(R.string.ruleset_mystery_bonuses_title)}")
        }
        if (ruleset.isShiftyMode) {
            val ringTag = if (ruleset.effectiveShiftyRingRotation) {
                val place = if (ruleset.shiftyRingCenterOnly) {
                    res.getString(R.string.shifty_ring_center_chip)
                } else {
                    res.getString(R.string.shifty_ring_random_chip)
                }
                val kindLabel = if (ruleset.effectiveShiftyLineShifts) {
                    "${res.getString(R.string.shifty_line_shifts_chip)} + ${res.getString(R.string.shifty_ring_rotation_chip)} ($place)"
                } else {
                    "${res.getString(R.string.shifty_ring_rotation_chip)} ($place)"
                }
                " · $kindLabel"
            } else {
                ""
            }
            add("⇄ • ${res.getString(R.string.shifty_rule_summary, ruleset.shiftyIntervalTurns)}$ringTag")
        }
        val blockedCount = ruleset.bonusLayout.customOverrides.values.count { it == BonusSquareType.BLOCKED }
        if (blockedCount > 0) {
            add("■ • ${res.getString(R.string.ruleset_blocked_count_label, blockedCount)}")
        }
    }
    val languagesText = ruleset.languageCodes.joinToString(", ") { AppLocalization.nativeLanguageName(it) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_rules_summary"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = ruleset.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        ActiveRuleRow(
            label = tr(R.string.match_rules_board_label),
            value = "${tr(R.string.home_spec_board, ruleset.boardWidth, ruleset.boardHeight)} • ${AppLocalization.topologyLabel(res, ruleset.topology)} • $languagesText"
        )
        ActiveRuleRow(
            label = tr(R.string.match_rules_directions_label),
            value = directionsList.joinToString("  •  ")
        )
        ActiveRuleRow(
            label = tr(R.string.match_rules_house_bonuses_label),
            value = if (houseBonusLines.isEmpty()) {
                tr(R.string.match_rules_house_bonuses_standard)
            } else {
                houseBonusLines.joinToString("\n")
            },
            highlighted = houseBonusLines.isNotEmpty()
        )
        ActiveRuleRow(
            label = tr(R.string.match_rules_rack_label),
            value = "${ruleset.rackSize} • +${ruleset.fullRackBonus} pts"
        )
        ActiveRuleRow(
            label = tr(R.string.match_rules_clock_label),
            value = "${AppLocalization.clockModeLabel(res, ruleset.matchClock.mode)} • ${AppLocalization.challengePolicyLabel(res, ruleset.challengePolicy)}"
        )
    }
}

@Composable
private fun ActiveRuleRow(
    label: String,
    value: String,
    highlighted: Boolean = false
) {
    Surface(
        color = if (highlighted) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
                color = if (highlighted) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MatchSummaryDialog(
    match: MatchState,
    canRematch: Boolean,
    isSoloVsAi: Boolean = false,
    coachingLoading: Boolean = false,
    missedPlay: MatchCoach.MissedPlayHighlight? = null,
    missedPlays: List<MatchCoach.MissedPlayHighlight> = emptyList(),
    coachingEvaluated: Boolean = false,
    newlyUnlockedBadges: List<AchievementProgress> = emptyList(),
    activeSeries: BestOfSeriesState? = null,
    isReplay: Boolean = false,
    usedHints: Boolean = false,
    ownerUsedHints: Boolean = false,
    canReplaySameTiles: Boolean = false,
    onReplaySameTiles: (() -> Unit)? = null,
    onRematch: () -> Unit,
    onInspectBoard: () -> Unit,
    onShowScoreBreakdown: ((Int) -> Unit)? = null,
    onBackToLobby: (() -> Unit)? = null,
    onExitToHome: () -> Unit
) {
    val res = LocalAppResources.current
    val context = LocalContext.current
    val rankedSeats = remember(match.seats, match.scores, match.resignedSeats) {
        MatchStandings.rankedSeats(match.seats.map { it.seatIndex }, match.scores, match.resignedSeats)
            .map { seat -> match.seats.first { it.seatIndex == seat } }
    }
    val winningSeats = remember(match.scores, match.resignedSeats) {
        MatchStandings.winningSeats(match.scores, match.resignedSeats)
    }
    val winners = rankedSeats.filter { it.seatIndex in winningSeats }
    val headline = if (winners.size > 1) {
        tr(R.string.match_summary_tie, winners.joinToString(" & ") { it.displayName })
    } else {
        tr(R.string.match_summary_winner, winners.firstOrNull()?.displayName.orEmpty())
    }
    val namesBySeat = remember(match.seats) { match.seats.associate { it.seatIndex to it.displayName } }
    val bestPlay = remember(match.turnHistory) {
        match.turnHistory
            .flatMap { rec -> rec.formedWords.map { fw -> fw to (namesBySeat[rec.seatIndex] ?: "") } }
            .maxByOrNull { it.first.score }
    }
    val dailyIsoDate = remember(match.matchId) {
        if (match.matchId.startsWith("daily-")) {
            val rest = match.matchId.removePrefix("daily-")
            if (rest.length >= 10) rest.take(10) else null
        } else null
    }
    var showExportReplay by remember(match.matchId) { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onInspectBoard,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val a11y = LocalAccessibilitySettings.current
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 460.dp)
                .testTag("match_summary_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        AppIcons.EmojiEvents,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(34.dp)
                    )
                    Text(
                        text = tr(R.string.match_summary_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Scrollable body (standings, stats, badges, coaching, share/replay actions)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = headline,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = AppLocalization.matchEndReason(res, match),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            if (isReplay) {
                                Text(
                                    text = tr(R.string.history_unrated_replay_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (usedHints) {
                                Text(
                                    text = tr(
                                        if (ownerUsedHints) R.string.match_summary_hints_no_achievements
                                        else R.string.match_summary_hints_unrated
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.testTag("match_summary_hints_unrated_notice")
                                )
                            }
                        }
                    }

                    if (activeSeries != null) {
                        Surface(
                            color = if (activeSeries.isComplete && activeSeries.humanWonSeries) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val seriesText = when {
                                activeSeries.isComplete && activeSeries.humanWonSeries ->
                                    tr(R.string.series_won_banner, activeSeries.humanWins, activeSeries.opponentWins)
                                activeSeries.isComplete ->
                                    tr(R.string.series_lost_banner, activeSeries.humanWins, activeSeries.opponentWins)
                                else ->
                                    tr(R.string.series_scoreboard, activeSeries.targetWins, activeSeries.humanWins, activeSeries.opponentWins)
                            }
                            Text(
                                text = seriesText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Text(
                        tr(R.string.match_summary_standings),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    rankedSeats.forEachIndexed { idx, seat ->
                        val score = match.scores[seat.seatIndex] ?: 0
                        val isWinner = seat.seatIndex in winningSeats
                        Surface(
                            color = if (isWinner) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (onShowScoreBreakdown != null) {
                                        Modifier.clickable { onShowScoreBreakdown(seat.seatIndex) }
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "#${idx + 1}  ${seat.displayName}",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isWinner) FontWeight.ExtraBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = tr(R.string.unit_pts, score),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    if (onShowScoreBreakdown != null) {
                        OutlinedButton(
                            onClick = { onShowScoreBreakdown(rankedSeats.firstOrNull()?.seatIndex ?: 0) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 44.dp)
                                .testTag("match_summary_score_breakdown_btn")
                        ) {
                            Text(tr(R.string.score_breakdown_open_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    HorizontalDivider()
                    if (bestPlay != null) {
                        Text(
                            text = tr(
                                R.string.match_summary_best_word,
                                bestPlay.first.displayLabel(),
                                bestPlay.first.score,
                                bestPlay.second
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = tr(R.string.match_summary_total_turns, match.turnHistory.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (newlyUnlockedBadges.isNotEmpty()) {
                        NewlyUnlockedBadgesBanner(newlyUnlocked = newlyUnlockedBadges)
                    }

                    // Post-Game Coaching Tips (Top 2-3 Best Missed Plays for Solo Human-vs-AI matches)
                    val resolvedMissed = if (missedPlays.isNotEmpty()) missedPlays else listOfNotNull(missedPlay)
                    if (isSoloVsAi && (coachingLoading || coachingEvaluated)) {
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("match_summary_missed_plays_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        AppIcons.Lightbulb,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = when {
                                            coachingLoading -> tr(R.string.match_coach_analyzing)
                                            resolvedMissed.isNotEmpty() -> tr(R.string.match_coach_top_missed_heading)
                                            else -> tr(R.string.match_coach_great_game)
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                                if (!coachingLoading && resolvedMissed.isNotEmpty()) {
                                    resolvedMissed.forEach { mp ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = tr(
                                                        R.string.match_coach_missed_play,
                                                        mp.turnNumber,
                                                        mp.bestWords.joinToString(" + "),
                                                        mp.bestScore,
                                                        mp.pointsMissed
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (mp.hasHouseRuleBonus) {
                                                    Surface(
                                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                                        shape = RoundedCornerShape(6.dp)
                                                    ) {
                                                        Text(
                                                            text = tr(R.string.match_coach_house_bonus_tag),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                val leaveCode = mp.leaveReasonCode
                                                if (leaveCode != null) {
                                                    val leaveReason = AppLocalization.leaveReasonLabel(res, leaveCode, mp.keptLeaveSymbols)
                                                    val sign = if (mp.leaveEquity >= 0.0) "+" else ""
                                                    Text(
                                                        text = tr(
                                                            R.string.coach_leave_summary_line,
                                                            leaveReason,
                                                            "$sign${String.format(java.util.Locale.US, "%.1f", mp.leaveEquity)}"
                                                        ),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Secondary share & replay actions cleanly stacked in 2-column rows
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                ShareCardRenderer.shareMatchStateCard(
                                    context = context,
                                    match = match,
                                    boardTheme = a11y.boardTheme,
                                    tileTheme = a11y.tileTheme
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("match_summary_share_png_btn")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                tr(R.string.share_card_image_btn),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        OutlinedButton(
                            onClick = { showExportReplay = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("match_summary_export_replay_btn")
                        ) {
                            Icon(AppIcons.PlayCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                tr(R.string.replay_export_btn),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val card = MatchShareCardFormatter.format(
                                    MatchShareCardFormatter.fromMatchState(
                                        state = match,
                                        dailyIsoDate = dailyIsoDate
                                    )
                                )
                                try {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, match.ruleset.name)
                                        putExtra(Intent.EXTRA_TEXT, card)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, null))
                                } catch (_: Throwable) {}
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                tr(R.string.action_share_result),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        if (canReplaySameTiles && onReplaySameTiles != null) {
                            OutlinedButton(
                                onClick = onReplaySameTiles,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(AppIcons.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    tr(R.string.replay_same_tiles_btn),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }

                // Dedicated non-overlapping footer
                HorizontalDivider()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (canRematch) {
                            Button(
                                onClick = onRematch,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    tr(R.string.match_btn_rematch),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = onInspectBoard,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                tr(R.string.match_summary_inspect_board),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (onBackToLobby != null) {
                        BackToLobbyButton(onBackToLobby, Modifier.fillMaxWidth())
                    }
                    TextButton(
                        onClick = onExitToHome,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("match_summary_return_home_btn")
                    ) {
                        Text(tr(R.string.match_return_home))
                    }
                }
            }
        }
    }

    if (showExportReplay) {
        val replayEntry = remember(match.matchId, match.turnHistory.size) {
            val playRecords = match.turnHistory.filter { it.action is TurnAction.PlayWords }
            com.competitivewords.app.data.MatchHistoryEntry(
                matchId = match.matchId,
                rulesetName = match.ruleset.name,
                boardSizeLabel = "${match.board.width}×${match.board.height}",
                topologyLabel = match.board.topology.label,
                completedEpochMs = System.currentTimeMillis(),
                playerNamesBySeat = namesBySeat,
                playerIdsBySeat = match.seats.associate { it.seatIndex to it.playerId },
                finalScores = match.scores,
                highestWord = bestPlay?.first?.word ?: "—",
                highestWordScore = bestPlay?.first?.score ?: 0,
                totalTurns = match.turnHistory.size,
                endReason = AppLocalization.matchEndReason(res, match),
                finalBoard = match.board,
                playTurnRecords = playRecords,
                nonPlayTurnRecords = match.turnHistory.filter { it.action !is TurnAction.PlayWords },
                rackSize = match.ruleset.rackSize,
                fullRackBonus = match.ruleset.fullRackBonus,
                shiftHistory = match.shiftHistory,
                scoreAdjustments = match.scoreAdjustments
            )
        }
        ReplayExportDialog(
            entry = replayEntry,
            onDismiss = { showExportReplay = false }
        )
    }
}


