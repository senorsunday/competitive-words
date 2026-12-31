package com.competitivewords.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.model.MatchStatus
import com.competitivewords.core.model.PlayerKind
import com.competitivewords.core.model.PlayerSeat

// Staying together after a game: the players of a live match keep their link, so the group is back in a
// lobby where anyone can start the next game.

/** True for the modes where phones play over a live link of their own (Wi-Fi, Nearby, USB, room code). */
internal val ConnectionMode.isLiveLink: Boolean
    get() = this == ConnectionMode.LAN_WIFI || this == ConnectionMode.NEARBY_OFFLINE ||
        this == ConnectionMode.USB_DIRECT || this == ConnectionMode.INTERNET_WEBRTC

/** Whether this phone's group is in the middle of a live game, which leaving the group would end. */
internal fun AppUiState.hasUnfinishedLiveGame(): Boolean =
    (activeMatch != null && activeMatch.matchId == liveP2pMatchId && activeMatch.status != MatchStatus.FINISHED) ||
        (itemModeSession != null && !itemModeSession.isFinished && itemModeConnectionMode.isLiveLink) ||
        (growingBoardSession != null && !growingBoardSession.isFinished && growingBoardConnectionMode.isLiveLink)

/**
 * [seats] for the next game: this phone and everyone still [connected] (names by player ID) keep their
 * order, newcomers follow, then the computer players, up to four. Players who left lose their seat.
 */
internal fun seatsForNextLiveGame(
    seats: List<PlayerSeat>,
    localPlayerId: String,
    localName: String,
    connected: Map<String, String>
): List<PlayerSeat> {
    val stayed = seats.filter {
        it.kind == PlayerKind.HUMAN && (it.playerId == localPlayerId || it.playerId in connected)
    }.distinctBy { it.playerId }
    val me = if (stayed.any { it.playerId == localPlayerId }) {
        emptyList()
    } else {
        listOf(PlayerSeat(0, localPlayerId, localName, PlayerKind.HUMAN))
    }
    val newcomers = connected.keys.sorted()
        .filter { id -> id != localPlayerId && stayed.none { it.playerId == id } }
        .map { PlayerSeat(0, it, "", PlayerKind.HUMAN) }
    val computers = seats.filter { it.kind == PlayerKind.AI }.map { it.copy(aiRunnerPeerId = localPlayerId) }
    return (me + stayed + newcomers + computers).take(4).mapIndexed { index, seat ->
        val name = connected[seat.playerId].orEmpty().ifBlank { seat.displayName }.ifBlank { "Player ${index + 1}" }
        seat.copy(seatIndex = index, displayName = name)
    }
}

/** Who is connected to this phone right now, with the way out of the group. */
@Composable
internal fun LiveLobbyPeersCard(peers: Map<String, String>, onLeave: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().testTag("live_lobby_peers_card")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(AppIcons.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = tr(R.string.live_lobby_connected_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
                peers.entries.sortedBy { it.key }.forEachIndexed { index, (_, name) ->
                    Text(
                        text = name.ifBlank { tr(R.string.label_player_number, index + 2) },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = tr(R.string.live_lobby_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onLeave,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("live_lobby_leave_btn")
            ) { Text(tr(R.string.fb_room_leave_btn)) }
        }
    }
}

@Composable
internal fun BackToLobbyButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilledTonalButton(
        onClick = onClick,
        shape = FullLabelShape,
        contentPadding = FullLabelPadding,
        modifier = modifier.defaultMinSize(minHeight = 48.dp).testTag("back_to_lobby_btn")
    ) {
        Icon(AppIcons.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        FullButtonLabel(tr(R.string.live_lobby_back_btn))
    }
}

/**
 * Opens the group's next live game when another player starts it, for someone still on the home screen or
 * on a finished game. The lobby opens games itself, and a game this player is in the middle of stays put.
 */
@Composable
internal fun FollowNextLiveGame(uiState: AppUiState, currentRoute: () -> String?, onOpen: (String) -> Unit) {
    val match = uiState.activeMatch
    val itemSession = uiState.itemModeSession
    val growingSession = uiState.growingBoardSession

    @Composable
    fun Follow(route: String, liveGameId: String?) {
        var seenGameId by rememberSaveable { mutableStateOf(liveGameId) }
        LaunchedEffect(liveGameId) {
            if (liveGameId == null || liveGameId == seenGameId) return@LaunchedEffect
            seenGameId = liveGameId
            val free = when (currentRoute()) {
                "home" -> true
                "match" -> match == null || match.status == MatchStatus.FINISHED
                "item_mode" -> itemSession == null || itemSession.isFinished
                "growing_board" -> growingSession == null || growingSession.isFinished
                else -> false
            }
            if (free && currentRoute() != route) onOpen(route)
        }
    }

    Follow("match", match?.takeIf { it.matchId == uiState.liveP2pMatchId && it.status == MatchStatus.IN_PROGRESS }?.matchId)
    Follow("item_mode", itemSession?.takeIf { !it.isFinished && uiState.itemModeConnectionMode.isLiveLink }?.sessionId)
    Follow(
        "growing_board",
        growingSession?.takeIf {
            !it.isFinished && !it.hardModeDecay && uiState.growingBoardConnectionMode.isLiveLink
        }?.sessionId
    )
}
