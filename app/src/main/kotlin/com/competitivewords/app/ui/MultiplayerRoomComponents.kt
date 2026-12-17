package com.competitivewords.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.app.firebase.MultiplayerRoomDoc

/**
 * Shared error/status banner for online and same-room multiplayer setup panels.
 */
@Composable
internal fun OnlineRoomErrorBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp)
        )
    }
}

/**
 * Shared member roster row with optional Host pill badge, reused across online and same-room waiting cards.
 */
@Composable
internal fun OnlineRoomMemberRow(
    displayName: String,
    isHost: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (isHost) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = tr(R.string.ffa_online_host_badge),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

/**
 * Unified Online Humans room setup & waiting-room panel shared by Free-for-All
 * and Growing Board Hard Mode, styled with ModeSetupSectionCard and ModeSetupChipRow.
 */
@Composable
internal fun OnlineRoomSetupPanel(
    authenticatedUid: String,
    onlineRoom: MultiplayerRoomDoc?,
    openOnlineRooms: List<MultiplayerRoomDoc>,
    onlineStatus: String?,
    onlineBusy: Boolean,
    onlineMaxPlayers: Int,
    onSelectOnlineMaxPlayers: (Int) -> Unit,
    joinCodeInput: String,
    onJoinCodeChange: (String) -> Unit,
    onRequestSignIn: () -> Unit,
    onHostOnline: () -> Unit,
    onJoinByCode: () -> Unit,
    onJoinOpenRoom: (String) -> Unit,
    onStartOnlineMatch: () -> Unit,
    onLeaveOnlineRoom: () -> Unit,
    hostHeading: String,
    noOpenRoomsText: String,
    tagPrefix: String,
    configSelector: (@Composable () -> Unit)? = null
) {
    val clipboard = LocalClipboardManager.current
    var copiedCode by remember(onlineRoom?.roomCode) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (onlineStatus != null) {
            OnlineRoomErrorBanner(message = onlineStatus)
        }

        if (authenticatedUid.isBlank()) {
            ModeSetupSectionCard(title = tr(R.string.ffa_online_sign_in_title)) {
                Text(
                    text = tr(R.string.ffa_online_sign_in_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onRequestSignIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_online_signin_btn")
                ) {
                    Text(tr(R.string.ffa_online_sign_in_btn), fontWeight = FontWeight.Bold)
                }
            }
        } else if (onlineRoom != null) {
            val isHost = onlineRoom.hostUid == authenticatedUid
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_online_waiting_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(R.string.ffa_online_waiting_title, onlineRoom.roomCode),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "${onlineRoom.rulesetName} · ${tr(R.string.ffa_online_players_joined, onlineRoom.members.size, onlineRoom.maxPlayers)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(onlineRoom.roomCode))
                                copiedCode = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${tagPrefix}_copy_code_btn")
                        ) {
                            Text(
                                if (copiedCode) tr(R.string.ffa_online_code_copied)
                                else tr(R.string.ffa_online_copy_code_btn)
                            )
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        onlineRoom.members.forEach { member ->
                            OnlineRoomMemberRow(
                                displayName = member.displayName,
                                isHost = member.uid == onlineRoom.hostUid
                            )
                        }
                    }

                    if (!isHost) {
                        Text(
                            text = tr(R.string.ffa_online_waiting_for_host),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onLeaveOnlineRoom,
                            enabled = !onlineBusy,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${tagPrefix}_leave_room_btn")
                        ) {
                            Text(tr(R.string.ffa_online_leave_btn), maxLines = 1)
                        }
                        if (isHost) {
                            Button(
                                onClick = onStartOnlineMatch,
                                enabled = onlineRoom.members.size >= 2 && !onlineBusy,
                                modifier = Modifier
                                    .weight(1.4f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("${tagPrefix}_start_online_btn")
                            ) {
                                if (onlineBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text(tr(R.string.ffa_online_start_match_btn), fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            configSelector?.invoke()

            ModeSetupSectionCard(title = hostHeading) {
                Text(
                    text = tr(R.string.ffa_online_max_players_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ModeSetupChipRow(
                    options = (2..4).map { cnt ->
                        ModeSetupChipOption(
                            value = cnt,
                            label = tr(R.string.ffa_online_players_chip, cnt)
                        )
                    },
                    selected = onlineMaxPlayers,
                    onSelect = onSelectOnlineMaxPlayers
                )
                Button(
                    onClick = onHostOnline,
                    enabled = !onlineBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_host_online_btn")
                ) {
                    if (onlineBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text(tr(R.string.ffa_online_host_btn), fontWeight = FontWeight.Bold)
                    }
                }
            }

            ModeSetupSectionCard(title = tr(R.string.ffa_online_join_heading)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = joinCodeInput,
                        onValueChange = onJoinCodeChange,
                        label = { Text(tr(R.string.ffa_online_code_label)) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${tagPrefix}_join_code_input")
                    )
                    Button(
                        onClick = onJoinByCode,
                        enabled = joinCodeInput.length == 6 && !onlineBusy,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 52.dp)
                            .testTag("${tagPrefix}_join_code_btn")
                    ) {
                        Text(tr(R.string.ffa_online_join_btn), fontWeight = FontWeight.Bold)
                    }
                }
            }

            ModeSetupSectionCard(title = tr(R.string.ffa_online_open_rooms_heading)) {
                if (openOnlineRooms.isEmpty()) {
                    Text(
                        text = noOpenRoomsText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    openOnlineRooms.forEach { room ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${room.hostName} · ${room.roomCode}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${room.rulesetName} · ${tr(R.string.ffa_online_players_joined, room.members.size, room.maxPlayers)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { onJoinOpenRoom(room.id) },
                                    enabled = !onlineBusy,
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text(tr(R.string.ffa_online_join_btn), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
