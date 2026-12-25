package com.competitivewords.app.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.competitivewords.app.R
import com.competitivewords.core.engine.FreeForAllEngine.FreeForAllSession
import com.competitivewords.core.engine.ItemModeEngine.ItemModeSession
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeKind
import com.competitivewords.core.engine.SpecialModesEngine.SpecialModeSession

/**
 * An unfinished game the player left with Back. Home lists it, and opening it from there puts it back
 * on screen. It is kept in memory, so it lasts until the app closes.
 *
 * It lives outside the mode's own session so that a game nobody is looking at can't be sent to a
 * phone that connects later, or served to browser guests.
 */
sealed interface SetAsideGame {
    val sessionId: String

    data class ItemMode(
        val session: ItemModeSession,
        val connectionMode: ConnectionMode,
        val localSeatIndex: Int?
    ) : SetAsideGame {
        override val sessionId: String get() = session.sessionId
    }

    data class FreeForAll(val session: FreeForAllSession) : SetAsideGame {
        override val sessionId: String get() = session.sessionId
    }

    data class SpecialMode(val session: SpecialModeSession, val setupKind: SpecialModeKind?) : SetAsideGame {
        override val sessionId: String get() = session.sessionId
    }
}

/** An Item Mode game played over a connection right now, so the other players notice when this phone leaves. */
internal fun AppUiState.isItemModeGameLive(): Boolean =
    itemModeSession?.isFinished == false && itemModeConnectionMode in setOf(
        ConnectionMode.LAN_WIFI,
        ConnectionMode.NEARBY_OFFLINE,
        ConnectionMode.USB_DIRECT,
        ConnectionMode.INTERNET_WEBRTC,
        ConnectionMode.LOCAL_WEB_HOST
    )

/** A Free-for-All against people: it runs in real time, so it can't wait for a player who left. */
internal fun AppUiState.isFreeForAllGameLive(): Boolean =
    freeForAllSession?.isFinished == false && (ffaOnlineRoom != null || ffaSameRoom.isActive)

internal fun AppUiState.hasDuplicateToContinue(): Boolean =
    duplicateSession?.let { !it.isFinished && (it.history.isNotEmpty() || duplicateDrafts.isNotEmpty()) } == true

internal fun AppUiState.hasClearBagToContinue(): Boolean =
    clearBagSession?.let { !it.isFinished && it.turnsTaken > 0 } == true

internal fun AppUiState.hasSpeedBlitzToContinue(): Boolean =
    speedBlitzSession?.let { !it.isFinished && it.wordsPlayed.isNotEmpty() } == true

/** Asked before Back leaves a live game with other players, because that game can't be kept for later. */
@Composable
internal fun LeaveLiveGameDialog(onLeave: () -> Unit, onStay: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStay,
        modifier = Modifier.testTag("live_leave_confirm_dialog"),
        title = { Text(tr(R.string.live_leave_dialog_title)) },
        text = { Text(tr(R.string.live_leave_dialog_body)) },
        confirmButton = {
            Button(
                onClick = onLeave,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("live_leave_confirm_btn")
            ) { Text(tr(R.string.dup_leave_confirm_btn)) }
        },
        dismissButton = {
            TextButton(
                onClick = onStay,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("live_leave_stay_btn")
            ) { Text(tr(R.string.dup_leave_stay_btn)) }
        }
    )
}
