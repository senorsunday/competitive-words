package com.competitivewords.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.network.NfcHcePayloadStore
import com.competitivewords.app.network.NfcJoinManager
import com.competitivewords.app.network.UhfTransceiver
import com.competitivewords.core.util.JoinInviteCodec
import com.competitivewords.core.util.UhfAcousticModem

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private enum class NfcDialogMode {
    BROADCAST_HCE,
    SCAN_READ,
    WRITE_TAG
}

/**
 * Interactive NFC Tap-to-Join & Turn Handoff dialog supporting:
 * - Phone-to-Phone HCE broadcast ([com.competitivewords.app.network.CompetitiveWordsNfcHceService])
 * - ReaderMode scan for another phone (HCE) or NDEF sticker/tag
 * - Writing a reusable `competitivewords://join` or `competitivewords://turn` NFC sticker/tag
 */
@Composable
fun NfcJoinAndHandoffDialog(
    title: String,
    outboundPayloadText: String,
    outboundDeepLinkUri: String,
    onPayloadReceived: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val nfcSupported = remember(context) { NfcJoinManager.isNfcSupported(context) }
    val nfcEnabled = remember(context) { NfcJoinManager.isNfcEnabled(context) }
    var mode by remember { mutableStateOf(NfcDialogMode.BROADCAST_HCE) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }

    val res = LocalAppResources.current

    DisposableEffect(mode, outboundPayloadText, outboundDeepLinkUri, activity, nfcEnabled) {
        // Results from the NFC manager are posted to the main thread and can arrive after this
        // reader session ended (dialog closed or mode switched); ignore those.
        var sessionActive = true
        if (nfcSupported && nfcEnabled) {
            when (mode) {
                NfcDialogMode.BROADCAST_HCE -> {
                    activity?.let { NfcJoinManager.stopReaderMode(it) }
                    NfcHcePayloadStore.setPayloadText(outboundPayloadText) {
                        activity?.runOnUiThread {
                            if (!sessionActive) return@runOnUiThread
                            feedbackIsError = false
                            feedbackMessage = res.getString(R.string.nfc_hce_sent_status)
                        }
                    }
                }
                NfcDialogMode.SCAN_READ -> {
                    NfcHcePayloadStore.clear()
                    val started = activity?.let { act ->
                        NfcJoinManager.startReaderMode(
                            activity = act,
                            writeUriPayload = null,
                            onPayloadRead = { payload ->
                                if (!sessionActive) return@startReaderMode
                                val ok = onPayloadReceived(payload)
                                if (ok) {
                                    onDismiss()
                                } else {
                                    feedbackIsError = true
                                    feedbackMessage = res.getString(R.string.nfc_invalid_payload_error)
                                }
                            },
                            onError = {
                                if (sessionActive) {
                                    feedbackIsError = true
                                    feedbackMessage = res.getString(R.string.nfc_read_error)
                                }
                            }
                        )
                    } ?: false
                    if (!started) {
                        // Reader mode didn't register, so a tap would do nothing: say so.
                        feedbackIsError = true
                        feedbackMessage = res.getString(R.string.nfc_reader_start_failed)
                    }
                }
                NfcDialogMode.WRITE_TAG -> {
                    NfcHcePayloadStore.clear()
                    val started = activity?.let { act ->
                        NfcJoinManager.startReaderMode(
                            activity = act,
                            writeUriPayload = outboundDeepLinkUri,
                            onPayloadRead = {},
                            onTagWritten = {
                                if (sessionActive) {
                                    feedbackIsError = false
                                    feedbackMessage = res.getString(R.string.nfc_tag_written_status)
                                }
                            },
                            onError = {
                                if (sessionActive) {
                                    feedbackIsError = true
                                    feedbackMessage = res.getString(R.string.nfc_write_error)
                                }
                            }
                        )
                    } ?: false
                    if (!started) {
                        feedbackIsError = true
                        feedbackMessage = res.getString(R.string.nfc_reader_start_failed)
                    }
                }
            }
        }
        onDispose {
            sessionActive = false
            NfcHcePayloadStore.clear()
            activity?.let { NfcJoinManager.stopReaderMode(it) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(AppIcons.Nfc, contentDescription = null) },
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!nfcSupported) {
                    Text(
                        tr(R.string.nfc_not_supported_msg),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (!nfcEnabled) {
                    Text(
                        tr(R.string.nfc_disabled_msg),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = mode == NfcDialogMode.BROADCAST_HCE,
                            onClick = {
                                mode = NfcDialogMode.BROADCAST_HCE
                                feedbackMessage = null
                            },
                            label = { Text(tr(R.string.nfc_mode_share), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("nfc_mode_share_chip")
                        )
                        FilterChip(
                            selected = mode == NfcDialogMode.SCAN_READ,
                            onClick = {
                                mode = NfcDialogMode.SCAN_READ
                                feedbackMessage = null
                            },
                            label = { Text(tr(R.string.nfc_mode_receive), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("nfc_mode_receive_chip")
                        )
                        FilterChip(
                            selected = mode == NfcDialogMode.WRITE_TAG,
                            onClick = {
                                mode = NfcDialogMode.WRITE_TAG
                                feedbackMessage = null
                            },
                            label = { Text(tr(R.string.nfc_mode_write_tag), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("nfc_mode_write_tag_chip")
                        )
                    }

                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val instructionRes = when (mode) {
                                NfcDialogMode.BROADCAST_HCE -> R.string.nfc_instruction_share
                                NfcDialogMode.SCAN_READ -> R.string.nfc_instruction_receive
                                NfcDialogMode.WRITE_TAG -> R.string.nfc_instruction_write_tag
                            }
                            Text(
                                tr(instructionRes),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }

                    feedbackMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (feedbackIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("nfc_dialog_close_btn")
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

/**
 * Interactive UHF Acoustic Modem Join Dialog for broadcasting or listening for `CWJ2` protobuf
 * join invites over `18.0–19.44 kHz` near-ultrasonic UHF or `2.76–4.20 kHz` audible fallback.
 */
@Composable
fun UhfJoinDialog(
    selectedBand: UhfAcousticModem.UhfBand,
    onSelectBand: (UhfAcousticModem.UhfBand) -> Unit,
    outboundInvite: JoinInviteCodec.JoinInvite,
    onInviteReceived: (JoinInviteCodec.JoinInvite) -> Unit,
    /** Returns true only when the turn was imported; the dialog ACKs and closes only then. */
    onTurnBytesReceived: (ByteArray) -> Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val res = LocalAppResources.current
    val transceiver = remember(context) { UhfTransceiver(context.applicationContext, scope) }
    val status by transceiver.status.collectAsState()
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackIsError by remember { mutableStateOf(false) }

    val startListeningAction: () -> Unit = {
        feedbackMessage = null
        transceiver.startListening(selectedBand) { packet ->
            when (packet.type) {
                UhfAcousticModem.PacketType.JOIN_INVITE -> {
                    val decoded = runCatching { JoinInviteCodec.decodeBytes(packet.payload) }.getOrNull()
                    if (decoded != null) {
                        transceiver.stopListening()
                        val ack = transceiver.transmitAck(packet.packetId, selectedBand)
                        // Let the ACK finish playing before navigating away tears down this dialog's scope.
                        scope.launch {
                            ack.join()
                            onInviteReceived(decoded)
                            onDismiss()
                        }
                    } else {
                        feedbackIsError = true
                        feedbackMessage = res.getString(R.string.uhf_decode_error)
                    }
                }
                UhfAcousticModem.PacketType.TURN_STATE -> {
                    if (onTurnBytesReceived(packet.payload)) {
                        transceiver.stopListening()
                        val ack = transceiver.transmitAck(packet.packetId, selectedBand)
                        scope.launch {
                            ack.join()
                            onDismiss()
                        }
                    } else {
                        // Not imported (stale or unreadable): keep listening and don't ACK.
                        feedbackIsError = true
                        feedbackMessage = res.getString(R.string.uhf_decode_error)
                    }
                }
                UhfAcousticModem.PacketType.ACK -> {
                    feedbackIsError = false
                    feedbackMessage = res.getString(R.string.uhf_ack_received)
                }
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startListeningAction()
        } else {
            feedbackIsError = true
            feedbackMessage = res.getString(R.string.uhf_mic_permission_denied)
        }
    }

    DisposableEffect(transceiver) {
        onDispose { transceiver.stopAll() }
    }

    AlertDialog(
        onDismissRequest = {
            transceiver.stopAll()
            onDismiss()
        },
        icon = { Icon(AppIcons.Sensors, contentDescription = null) },
        title = { Text(tr(R.string.uhf_join_dialog_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    tr(R.string.uhf_join_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    tr(R.string.uhf_band_label),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedBand == UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC,
                            onClick = {
                                if (status.isListening) transceiver.stopListening()
                                onSelectBand(UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC)
                            },
                            label = { Text(tr(R.string.uhf_band_ultrasonic), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("uhf_band_ultrasonic_chip")
                        )
                        FilterChip(
                            selected = selectedBand == UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK,
                            onClick = {
                                if (status.isListening) transceiver.stopListening()
                                onSelectBand(UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK)
                            },
                            label = { Text(tr(R.string.uhf_band_audible), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("uhf_band_audible_chip")
                        )
                    }
                    FilterChip(
                        selected = selectedBand == UhfAcousticModem.UhfBand.NARROWBAND_VOICE,
                        onClick = {
                            if (status.isListening) transceiver.stopListening()
                            onSelectBand(UhfAcousticModem.UhfBand.NARROWBAND_VOICE)
                        },
                        label = { Text(tr(R.string.uhf_band_narrowband), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("uhf_band_narrowband_chip")
                    )
                }

                Button(
                    onClick = {
                        feedbackMessage = null
                        val bytes = JoinInviteCodec.encodeBytes(outboundInvite)
                        transceiver.transmitPacket(
                            type = UhfAcousticModem.PacketType.JOIN_INVITE,
                            payload = bytes,
                            band = selectedBand
                        ) { ok ->
                            feedbackIsError = !ok
                            feedbackMessage = res.getString(
                                if (ok) R.string.uhf_broadcast_sent else R.string.uhf_transmit_error
                            )
                        }
                    },
                    enabled = !status.isTransmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("uhf_broadcast_invite_btn")
                ) {
                    Icon(AppIcons.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (status.isTransmitting) {
                            tr(R.string.uhf_transmitting_chunk, status.transmitChunkIndex, status.transmitChunkTotal.coerceAtLeast(1))
                        } else {
                            tr(R.string.uhf_broadcast_invite_btn)
                        }
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (status.isListening) {
                            transceiver.stopListening()
                        } else if (transceiver.hasRecordAudioPermission()) {
                            startListeningAction()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("uhf_listen_invite_btn")
                ) {
                    Text(
                        if (status.isListening) tr(R.string.uhf_stop_listening_btn)
                        else tr(R.string.uhf_listen_invite_btn)
                    )
                }

                if (status.isListening) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (status.chunksExpected > 1) {
                                tr(R.string.uhf_receiving_chunks, status.chunksReceived, status.chunksExpected)
                            } else {
                                tr(R.string.uhf_listening_signal_label)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            progress = { status.signalLevel.coerceIn(0.04f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )
                        if (status.crcErrors > 0) {
                            Text(
                                text = "CRC check retries: ${status.crcErrors}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                }

                feedbackMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (feedbackIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    transceiver.stopAll()
                    onDismiss()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("uhf_join_close_btn")
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

/**
 * Compact live UHF Audio Transceiver bar rendered inside [MatchScreen] when playing in
 * [ConnectionMode.UHF_RADIO]. Transmits compressed protobuf turns via 4-FSK audio bursts and
 * listens continuously for opponent turns with automatic ACK chirp.
 */
@Composable
fun UhfMatchTransceiverBar(
    activePlayerName: String,
    selectedBand: UhfAcousticModem.UhfBand,
    onToggleBand: () -> Unit,
    onExportTurnBytes: () -> ByteArray?,
    onImportTurnBytes: (ByteArray) -> Boolean,
    onOpenNfcHandoff: () -> Unit,
    onOpenQrTurn: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val res = LocalAppResources.current
    val transceiver = remember(context) { UhfTransceiver(context.applicationContext, scope) }
    val status by transceiver.status.collectAsState()
    var inlineNote by remember { mutableStateOf<String?>(null) }

    val startListen: () -> Unit = {
        inlineNote = null
        transceiver.startListening(selectedBand) { packet ->
            when (packet.type) {
                UhfAcousticModem.PacketType.TURN_STATE -> {
                    val ok = onImportTurnBytes(packet.payload)
                    if (ok) {
                        transceiver.transmitAck(packet.packetId, selectedBand)
                        inlineNote = res.getString(R.string.uhf_turn_synced_short)
                    } else {
                        inlineNote = res.getString(R.string.uhf_decode_error)
                    }
                }
                UhfAcousticModem.PacketType.ACK -> {
                    inlineNote = res.getString(R.string.uhf_ack_received)
                }
                UhfAcousticModem.PacketType.JOIN_INVITE -> Unit
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startListen()
        } else {
            inlineNote = res.getString(R.string.uhf_mic_permission_denied)
        }
    }

    DisposableEffect(transceiver) {
        onDispose { transceiver.stopAll() }
    }

    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.78f),
        modifier = modifier
            .fillMaxWidth()
            .testTag("match_uhf_transceiver_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    AppIcons.Sensors,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr(R.string.uhf_match_bar_label, activePlayerName),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = inlineNote ?: if (status.isTransmitting) {
                        val base = tr(R.string.uhf_transmitting_chunk, status.transmitChunkIndex, status.transmitChunkTotal.coerceAtLeast(1))
                        if (status.retryAttempt > 1) "$base (#${status.retryAttempt})" else base
                    } else if (status.isListening && status.chunksExpected > 1) {
                        tr(R.string.uhf_receiving_chunks, status.chunksReceived, status.chunksExpected)
                    } else when (selectedBand) {
                        UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC -> tr(R.string.uhf_band_ultrasonic)
                        UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK -> tr(R.string.uhf_band_audible)
                        UhfAcousticModem.UhfBand.NARROWBAND_VOICE -> tr(R.string.uhf_band_narrowband)
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                TextButton(
                    onClick = {
                        if (status.isListening) transceiver.stopListening()
                        onToggleBand()
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("match_uhf_band_toggle_btn")
                ) {
                    Text(
                        text = when (selectedBand) {
                            UhfAcousticModem.UhfBand.UHF_NEAR_ULTRASONIC -> "18k"
                            UhfAcousticModem.UhfBand.AUDIBLE_FALLBACK -> "3k"
                            UhfAcousticModem.UhfBand.NARROWBAND_VOICE -> tr(R.string.uhf_band_narrowband_short)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                FilledTonalButton(
                    onClick = {
                        val bytes = onExportTurnBytes() ?: return@FilledTonalButton
                        inlineNote = null
                        transceiver.transmitPacket(
                            type = UhfAcousticModem.PacketType.TURN_STATE,
                            payload = bytes,
                            band = selectedBand
                        ) { ok ->
                            inlineNote = res.getString(
                                if (ok) R.string.uhf_turn_sent_short else R.string.uhf_transmit_error
                            )
                        }
                    },
                    enabled = !status.isTransmitting,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("match_uhf_tx_btn")
                ) {
                    Text(tr(R.string.uhf_tx_short_btn), style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = {
                        if (status.isListening) {
                            transceiver.stopListening()
                        } else if (transceiver.hasRecordAudioPermission()) {
                            startListen()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("match_uhf_rx_btn")
                ) {
                    Text(
                        if (status.isListening) tr(R.string.uhf_rx_stop_short_btn) else tr(R.string.uhf_rx_short_btn),
                        style = MaterialTheme.typography.labelMedium
                    )
                }

                IconButton(
                    onClick = onOpenNfcHandoff,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("match_uhf_nfc_btn")
                ) {
                    Icon(
                        AppIcons.Nfc,
                        contentDescription = tr(R.string.nfc_turn_handoff_title),
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (onOpenQrTurn != null) {
                    IconButton(
                        onClick = onOpenQrTurn,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("match_uhf_qr_btn")
                    ) {
                        Icon(
                            AppIcons.QrCode,
                            contentDescription = tr(R.string.qr_turn_show_btn),
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (status.isListening) {
                LinearProgressIndicator(
                    progress = { status.signalLevel.coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                )
            }
        }
    }
}

/**
 * Unified Resume-from-Transfer dialog supporting NFC, UHF / Narrowband Phone Call audio,
 * QR Code scan, and SMS/MMS/RCS message code — clearly noting that resumed transfers are unrated (No Elo).
 */
@Composable
fun ResumeFromTransferDialog(
    onPickNfc: () -> Unit,
    onPickAudio: () -> Unit,
    onPickQr: () -> Unit,
    onPickMessageCode: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(AppIcons.SwapHoriz, contentDescription = null) },
        title = { Text(tr(R.string.resume_transfer_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = tr(R.string.resume_transfer_no_elo_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onPickNfc()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("resume_via_nfc_btn")
                ) {
                    Icon(AppIcons.Nfc, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.resume_transfer_nfc_btn))
                }
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onPickAudio()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("resume_via_audio_btn")
                ) {
                    Icon(AppIcons.Sensors, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.resume_transfer_audio_btn))
                }
                FilledTonalButton(
                    onClick = {
                        onDismiss()
                        onPickQr()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("resume_via_qr_btn")
                ) {
                    Icon(AppIcons.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.resume_transfer_qr_btn))
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onPickMessageCode()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("resume_via_msg_btn")
                ) {
                    Icon(AppIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr(R.string.resume_transfer_msg_btn))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(tr(R.string.action_close))
            }
        }
    )
}

