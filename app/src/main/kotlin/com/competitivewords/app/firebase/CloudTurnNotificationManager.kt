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
 * Shares persisted per-room turn watermarks across foreground snapshot observers and
 * background WorkManager polling so players are notified when the app is closed without duplicates.
 */
class CloudTurnNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "cloud_turn_reminders"
        private const val PREFS_NAME = "cloud_turn_notif_watermarks"
        private const val TURN_KEY_PREFIX = "turn_"
        /** Lobby member UIDs seen per room; a new UID means someone joined, whatever the room size. */
        private const val MEMBER_UIDS_KEY_PREFIX = "member_uids_"
        private const val TURN_NOTIF_BASE_ID = 41000
        /**
         * Foreground observers and the background worker each create a manager; one process-wide lock
         * serializes read, decide and record so neither overwrites the other's newer watermark.
         */
        private val watermarkLock = Any()

        /** Turn watermarks are per match, so a rematch in the same room starts eligible again. */
        private fun turnKey(room: MultiplayerRoomDoc) = TURN_KEY_PREFIX + room.id + ":" + room.matchId
        private const val JOIN_NOTIF_BASE_ID = 42000

        fun hasNotificationPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }

        internal fun sanitizeNotificationText(raw: String, maxLen: Int): String =
            raw.filterNot { it.isISOControl() }.trim().take(maxLen)
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private var channelCreated = false
    private var initialSnapshotProcessed = false

    fun reset() {
        initialSnapshotProcessed = false
        synchronized(watermarkLock) {
            try { prefs.edit().clear().commit() } catch (_: Throwable) {}
        }
    }

    fun onMyRoomsUpdated(
        rooms: List<MultiplayerRoomDoc>,
        myUid: String,
        viewedMatchIds: Set<String>,
        notificationsEnabled: Boolean
    ) {
        if (myUid.isBlank()) return
        if (!initialSnapshotProcessed) {
            initialSnapshotProcessed = true
            recordWatermarks(rooms)
            return
        }

        if (!notificationsEnabled || !hasNotificationPermission(context)) {
            recordWatermarks(rooms)
            return
        }

        processRoomsAndNotify(
            rooms = rooms,
            myUid = myUid,
            viewedMatchIds = viewedMatchIds
        )
    }

    /**
     * Called by [CloudTurnCheckWorker] and [CloudTurnPush], which may run with the app open or closed.
     * Compares against persisted SharedPreferences watermarks to alert on newly arrived turns.
     */
    fun onBackgroundRoomsFetched(
        rooms: List<MultiplayerRoomDoc>,
        myUid: String,
        notificationsEnabled: Boolean,
        viewedMatchIds: Set<String> = MatchOnScreen.viewedMatchIds()
    ) {
        if (myUid.isBlank()) return
        if (!notificationsEnabled || !hasNotificationPermission(context)) {
            recordWatermarks(rooms)
            return
        }
        processRoomsAndNotify(
            rooms = rooms,
            myUid = myUid,
            viewedMatchIds = viewedMatchIds
        )
    }

    private fun processRoomsAndNotify(
        rooms: List<MultiplayerRoomDoc>,
        myUid: String,
        viewedMatchIds: Set<String>
    ) {
        ensureChannel()
        synchronized(watermarkLock) {
            val editor = prefs.edit()
            rooms.forEach { room ->
                val turnKey = turnKey(room)
                val membersKey = MEMBER_UIDS_KEY_PREFIX + room.id
                val prevTurn = if (prefs.contains(turnKey)) prefs.getInt(turnKey, -1) else null
                val prevMemberUids = prefs.getStringSet(membersKey, null)?.toSet()
                val currentMemberUids = room.members.map { it.uid }.toSet()

                // 1. Notify when it becomes the local player's turn in an active Cloud Game not currently open
                val safeRoomCode = sanitizeNotificationText(room.roomCode, 16)
                if (room.status == RoomStatus.IN_PROGRESS &&
                    room.activeTurnUid == myUid &&
                    room.matchId !in viewedMatchIds &&
                    (prevTurn == null || room.turnNumber > prevTurn)
                ) {
                    val opponentNames = room.members
                        .filter { it.uid != myUid }
                        .map { sanitizeNotificationText(it.displayName, 40) }
                        .filter { it.isNotBlank() }
                        .joinToString(", ")
                        .ifBlank { sanitizeNotificationText(room.rulesetName, 60) }
                        .take(100)
                    postNotification(
                        notificationId = TURN_NOTIF_BASE_ID + (room.id.hashCode() and 0x0FFF),
                        title = context.getString(R.string.notif_cloud_turn_title),
                        body = context.getString(R.string.notif_cloud_turn_body, opponentNames, safeRoomCode),
                        roomId = room.id
                    )
                }

                // 2. Notify host when a new player joins an open WAITING Cloud Room
                val joinedUids = if (prevMemberUids == null) emptySet() else currentMemberUids - prevMemberUids - myUid
                if (room.status == RoomStatus.WAITING &&
                    room.hostUid == myUid &&
                    joinedUids.isNotEmpty()
                ) {
                    val newestMember = room.members.lastOrNull { it.uid in joinedUids }?.displayName
                        ?.let { sanitizeNotificationText(it, 40) }
                    if (!newestMember.isNullOrBlank()) {
                        postNotification(
                            notificationId = JOIN_NOTIF_BASE_ID + (room.id.hashCode() and 0x0FFF),
                            title = context.getString(R.string.notif_cloud_join_title),
                            body = context.getString(R.string.notif_cloud_join_body, newestMember, safeRoomCode),
                            roomId = room.id
                        )
                    }
                }

                // Never move a watermark backwards (another observer may already have recorded a later turn).
                editor.putInt(turnKey, maxOf(room.turnNumber, prevTurn ?: Int.MIN_VALUE))
                editor.putStringSet(membersKey, currentMemberUids)
            }
            editor.commit()
        }
    }

    private fun recordWatermarks(rooms: List<MultiplayerRoomDoc>) {
        synchronized(watermarkLock) {
            val editor = prefs.edit()
            rooms.forEach { room ->
                val key = turnKey(room)
                val prev = if (prefs.contains(key)) prefs.getInt(key, -1) else Int.MIN_VALUE
                editor.putInt(key, maxOf(room.turnNumber, prev))
                editor.putStringSet(MEMBER_UIDS_KEY_PREFIX + room.id, room.members.map { it.uid }.toSet())
            }
            editor.commit()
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

    private fun postNotification(notificationId: Int, title: String, body: String, roomId: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_CLOUD_ROOM_ID, roomId)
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
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently by user
        }
    }
}
