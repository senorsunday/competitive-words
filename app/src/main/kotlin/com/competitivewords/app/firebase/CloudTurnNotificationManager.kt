package com.competitivewords.app.firebase

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.competitivewords.app.MainActivity
import com.competitivewords.app.R

/**
 * Posts gentle local turn-reminder and lobby-join notifications for signed-in Cloud Games.
 * Respects both the user's in-app preference and Android 13+ POST_NOTIFICATIONS runtime permission.
 */
class CloudTurnNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "cloud_turn_reminders"
        private const val TURN_NOTIF_BASE_ID = 41000
        private const val JOIN_NOTIF_BASE_ID = 42000

        fun hasNotificationPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private var channelCreated = false
    private val lastTurnNotifiedKey = mutableMapOf<String, Int>()
    private val lastMemberCountSeen = mutableMapOf<String, Int>()
    private var initialSnapshotProcessed = false

    fun reset() {
        lastTurnNotifiedKey.clear()
        lastMemberCountSeen.clear()
        initialSnapshotProcessed = false
    }

    fun onMyRoomsUpdated(
        rooms: List<MultiplayerRoomDoc>,
        myUid: String,
        activeViewingMatchId: String?,
        notificationsEnabled: Boolean
    ) {
        if (myUid.isBlank()) return
        if (!initialSnapshotProcessed) {
            initialSnapshotProcessed = true
            rooms.forEach { room ->
                lastTurnNotifiedKey[room.id] = room.turnNumber
                lastMemberCountSeen[room.id] = room.members.size
            }
            return
        }

        if (!notificationsEnabled || !hasNotificationPermission(context)) {
            rooms.forEach { room ->
                lastTurnNotifiedKey[room.id] = room.turnNumber
                lastMemberCountSeen[room.id] = room.members.size
            }
            return
        }

        ensureChannel()

        rooms.forEach { room ->
            val prevTurn = lastTurnNotifiedKey[room.id]
            val prevMembers = lastMemberCountSeen[room.id]

            // 1. Notify when it becomes the local player's turn in an active Cloud Game not currently open
            if (room.status == RoomStatus.IN_PROGRESS &&
                room.activeTurnUid == myUid &&
                room.matchId != activeViewingMatchId &&
                (prevTurn == null || room.turnNumber > prevTurn)
            ) {
                val opponentNames = room.members
                    .filter { it.uid != myUid }
                    .joinToString(", ") { it.displayName }
                    .ifBlank { room.rulesetName }
                postNotification(
                    notificationId = TURN_NOTIF_BASE_ID + (room.id.hashCode() and 0x0FFF),
                    title = context.getString(R.string.notif_cloud_turn_title),
                    body = context.getString(R.string.notif_cloud_turn_body, opponentNames, room.roomCode)
                )
            }

            // 2. Notify host when a new player joins an open WAITING Cloud Room
            if (room.status == RoomStatus.WAITING &&
                room.hostUid == myUid &&
                prevMembers != null &&
                room.members.size > prevMembers
            ) {
                val newestMember = room.members.lastOrNull { it.uid != myUid }?.displayName
                if (!newestMember.isNullOrBlank()) {
                    postNotification(
                        notificationId = JOIN_NOTIF_BASE_ID + (room.id.hashCode() and 0x0FFF),
                        title = context.getString(R.string.notif_cloud_join_title),
                        body = context.getString(R.string.notif_cloud_join_body, newestMember, room.roomCode)
                    )
                }
            }

            lastTurnNotifiedKey[room.id] = room.turnNumber
            lastMemberCountSeen[room.id] = room.members.size
        }
    }

    private fun ensureChannel() {
        if (channelCreated) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notif_channel_cloud_turns_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_cloud_turns_desc)
            }
            manager?.createNotificationChannel(channel)
        }
        channelCreated = true
    }

    private fun postNotification(notificationId: Int, title: String, body: String) {
        if (!hasNotificationPermission(context)) return
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }
    }
}
