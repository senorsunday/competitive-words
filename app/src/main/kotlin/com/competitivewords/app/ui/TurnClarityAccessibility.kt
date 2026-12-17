package com.competitivewords.app.ui

import android.content.res.Resources
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.competitivewords.app.R
import com.competitivewords.app.ui.theme.LocalAccessibilitySettings
import com.competitivewords.core.model.PlayerSeat
import com.competitivewords.core.model.TurnAction
import com.competitivewords.core.model.TurnRecord
import java.util.Locale

internal data class TurnRecapInfo(
    val turnNumber: Int,
    val seatIndex: Int,
    val actorName: String,
    val headline: String,
    val detail: String,
    val scoreDelta: Int = 0
)

/**
 * Cache key for a recap built with [res]: its language tags. [res] can be the same object after a
 * language change, so its identity alone can't tell a stale recap apart.
 */
internal fun recapLanguageKey(res: Resources): String = res.configuration.locales.toLanguageTags()

internal fun buildTurnRecapInfo(
    record: TurnRecord,
    seats: List<PlayerSeat>,
    res: Resources
): TurnRecapInfo {
    // Player names and played words stay as they are; everything else follows the app language.
    val actorName = seats.firstOrNull { it.seatIndex == record.seatIndex }?.displayName
        ?: res.getString(R.string.turn_recap_player_fallback, record.seatIndex + 1)
    return when (val action = record.action) {
        is TurnAction.PlayWords -> {
            val words = record.formedWords.joinToString(" + ") { it.displayLabel() }.ifEmpty { "—" }
            TurnRecapInfo(
                turnNumber = record.turnNumber,
                seatIndex = record.seatIndex,
                actorName = actorName,
                headline = res.getString(R.string.turn_recap_played, actorName, words),
                detail = res.getQuantityString(R.plurals.turn_recap_played_detail, action.placements.size, record.scoreDelta, action.placements.size),
                scoreDelta = record.scoreDelta
            )
        }
        is TurnAction.TileSwap -> TurnRecapInfo(
            turnNumber = record.turnNumber,
            seatIndex = record.seatIndex,
            actorName = actorName,
            headline = res.getQuantityString(R.plurals.turn_recap_swapped, action.tileIds.size, actorName, action.tileIds.size),
            detail = res.getString(R.string.turn_recap_no_points),
            scoreDelta = 0
        )
        is TurnAction.Pass -> TurnRecapInfo(
            turnNumber = record.turnNumber,
            seatIndex = record.seatIndex,
            actorName = actorName,
            headline = res.getString(R.string.turn_recap_passed, actorName),
            detail = res.getString(R.string.turn_recap_no_points),
            scoreDelta = 0
        )
        is TurnAction.Resign -> TurnRecapInfo(
            turnNumber = record.turnNumber,
            seatIndex = record.seatIndex,
            actorName = actorName,
            headline = res.getString(R.string.turn_recap_resigned, actorName),
            detail = res.getString(R.string.turn_recap_match_ended),
            scoreDelta = 0
        )
    }
}

/**
 * Lifecycle-safe wrapper around Android's built-in [TextToSpeech] (requires zero permissions).
 * Announces opponent turns and item activations aloud when the user enables Spoken Turn Announcements.
 */
@Composable
internal fun rememberTurnAnnouncementSpeaker(
    enabled: Boolean,
    speechRateOverride: Float? = null
): (String) -> Unit {
    val context = LocalContext.current
    val accessibility = LocalAccessibilitySettings.current
    val activeLangCode = LocalAppLanguageCode.current
    val effectiveRate = (speechRateOverride ?: accessibility.speechRate).coerceIn(0.6f, 1.6f)
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var ready by remember { mutableStateOf(false) }

    DisposableEffect(context, enabled) {
        if (!enabled) {
            tts?.stop()
            tts?.shutdown()
            tts = null
            ready = false
            onDispose {}
        } else {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        val locale = if (activeLangCode.isBlank()) {
                            Locale.getDefault()
                        } else {
                            Locale.forLanguageTag(if (activeLangCode == "yue") "yue-Hant-HK" else activeLangCode)
                        }
                        engine?.language = locale
                        engine?.setSpeechRate(effectiveRate)
                    } catch (_: Throwable) {}
                    ready = true
                }
            }
            tts = engine
            onDispose {
                ready = false
                try {
                    engine.stop()
                    engine.shutdown()
                } catch (_: Throwable) {}
                if (tts === engine) tts = null
            }
        }
    }

    LaunchedEffect(tts, ready, effectiveRate, activeLangCode) {
        if (ready) {
            try {
                tts?.setSpeechRate(effectiveRate)
                if (activeLangCode.isNotBlank()) {
                    tts?.language = Locale.forLanguageTag(
                        if (activeLangCode == "yue") "yue-Hant-HK" else activeLangCode
                    )
                }
            } catch (_: Throwable) {}
        }
    }

    return remember(enabled, tts, ready) {
        { text: String ->
            if (enabled && ready && text.isNotBlank()) {
                try {
                    tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "cw_turn_announce")
                } catch (_: Throwable) {}
            }
        }
    }
}

/**
 * Persistent, high-clarity Last Turn Recap strip with polite TalkBack live-region announcements.
 */
@Composable
internal fun LastTurnClarityBanner(
    recap: TurnRecapInfo,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("last_turn_clarity_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tr(R.string.a11y_last_turn_label, recap.turnNumber, recap.headline),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = recap.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (recap.scoreDelta > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "+${recap.scoreDelta}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

/**
 * Manually dismissed between-turn recap dialog shown after an opponent finishes their turn
 * when "Pause for Turn Recap" is enabled in Accessibility Settings.
 */
@Composable
internal fun BetweenTurnRecapDialog(
    recap: TurnRecapInfo,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = { /* Strictly manually dismissed for clear turn transitions */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .widthIn(max = 420.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive }
                .testTag("between_turn_recap_dialog")
        ) {
            Column(
                // Scrolls so Continue (the only way out) stays reachable at large font scales.
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = tr(R.string.a11y_turn_recap_dialog_header, recap.turnNumber),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }

                Text(
                    text = recap.headline,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = recap.detail,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.primary
                )

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("between_turn_recap_continue_btn")
                ) {
                    Text(
                        text = tr(R.string.item_splash_continue_btn),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}
