package com.competitivewords.app.firebase

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Turn alerts that arrive as soon as an opponent plays (docs/adr/0006-turn-alerts-through-the-fly-server.md).
 *
 * This phone registers with Firebase Cloud Messaging only while a player is signed in with turn alerts on.
 * A push names a room and nothing else. The app reads that room as the signed-in player and hands it to
 * [CloudTurnNotificationManager], whose record of announced turns is shared with [CloudTurnCheckWorker] and
 * the open app, so whichever sees a turn first announces it and the others stay quiet.
 */
object CloudTurnPush {
    private const val TAG = "CloudTurnPush"
    private const val PREFS = "cloud_turn_push"
    private const val KEY_UID = "uid"
    private const val KEY_INSTALLATION_ID = "installation_id"
    private const val KEY_SAVED_AT = "saved_at"
    internal const val DATA_TYPE = "cloud_turn"

    /** The server lists the most recently renewed phones first, and stale ones are dropped after 60 days. */
    private val RENEW_AFTER_MS = TimeUnit.DAYS.toMillis(7)

    /** Android gives a push only a short time to finish. */
    internal const val PUSH_WORK_TIMEOUT_MS = 8_000L
    private const val SIGN_OUT_TIMEOUT_MS = 3_000L
    private val ROOM_ID = Regex("^[A-Za-z0-9_-]{1,128}$")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deviceLock = Mutex()

    private fun currentUid(): String? = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Registers this phone for the signed-in player, or removes it when they don't want turn alerts. */
    fun sync(context: Context, wanted: Boolean) {
        val app = context.applicationContext
        scope.launch {
            if (!wanted) {
                forgetThisPhone(app)
                return@launch
            }
            // The ID comes back in CloudTurnMessagingService.onRegistered. A phone without Google Play
            // services has none, and keeps the 15-minute check.
            deviceLock.withLock {
                runCatching { FirebaseMessaging.getInstance().register() }
                    .onFailure { Log.d(TAG, "Push registration is not available", it) }
            }
        }
    }

    internal fun onRegistered(context: Context, installationId: String) {
        val app = context.applicationContext
        scope.launch {
            deviceLock.withLock {
                val uid = currentUid()
                if (uid.isNullOrBlank() || !CloudTurnCheckWorker.turnAlertsWanted(app)) return@withLock
                if (!needsSaving(app, uid, installationId, System.currentTimeMillis())) return@withLock
                val repo = runCatching { FirestoreMultiplayerRepository(app) }.getOrNull() ?: return@withLock
                if (repo.saveTurnAlertDevice(installationId).isSuccess) {
                    recordSaved(app, uid, installationId, System.currentTimeMillis())
                }
            }
        }
    }

    internal fun needsSaving(context: Context, uid: String, installationId: String, nowMs: Long): Boolean {
        val saved = prefs(context)
        return saved.getString(KEY_UID, null) != uid ||
            saved.getString(KEY_INSTALLATION_ID, null) != installationId ||
            nowMs - saved.getLong(KEY_SAVED_AT, 0L) !in 0L until RENEW_AFTER_MS
    }

    internal fun recordSaved(context: Context, uid: String, installationId: String, nowMs: Long) {
        prefs(context).edit()
            .putString(KEY_UID, uid)
            .putString(KEY_INSTALLATION_ID, installationId)
            .putLong(KEY_SAVED_AT, nowMs)
            .apply()
    }

    /**
     * Stops pushes to this phone and removes it from the signed-in player's account. Offline, the removal
     * is given up after a moment: a push that still arrives for that account finds nobody to alert here.
     */
    suspend fun forgetThisPhone(context: Context) {
        deviceLock.withLock {
            val saved = prefs(context)
            val installationId = saved.getString(KEY_INSTALLATION_ID, null) ?: return@withLock
            val savedUid = saved.getString(KEY_UID, null)
            saved.edit().clear().apply()
            val _ = runCatching { FirebaseMessaging.getInstance().unregister() }
            if (savedUid != null && savedUid == currentUid()) {
                val repo = runCatching { FirestoreMultiplayerRepository(context.applicationContext) }.getOrNull()
                withTimeoutOrNull(SIGN_OUT_TIMEOUT_MS) { repo?.removeTurnAlertDevice(installationId) }
            }
        }
    }

    /** The room a push is about, or null for a push this version doesn't know. */
    internal fun roomIdFrom(data: Map<String, String>): String? =
        data["roomId"]?.takeIf { data["type"] == DATA_TYPE && ROOM_ID.matches(it) }

    /** Alerts the player if the room says it is their turn and nothing has told them yet. */
    internal suspend fun onTurnPush(
        context: Context,
        roomId: String,
        uid: String? = currentUid(),
        timeoutMs: Long = PUSH_WORK_TIMEOUT_MS,
        readRoom: suspend (String) -> Result<MultiplayerRoomDoc?> = {
            FirestoreMultiplayerRepository(context.applicationContext).getRoom(it)
        }
    ) {
        if (uid.isNullOrBlank() || !CloudTurnCheckWorker.turnAlertsWanted(context)) return
        val read = withTimeoutOrNull(timeoutMs) { readRoom(roomId) }
        val problem = read?.exceptionOrNull()
        // The push was for another account that used this phone.
        if (problem != null && FirestoreErrorHandler.isPermissionDenied(problem)) return
        if (read == null || problem != null) {
            CloudTurnCheckScheduler.checkSoon(context)
            return
        }
        val room = read.getOrNull() ?: return
        CloudTurnNotificationManager(context).onBackgroundRoomsFetched(
            rooms = listOf(room),
            myUid = uid,
            notificationsEnabled = true
        )
    }
}

class CloudTurnMessagingService : FirebaseMessagingService() {

    override fun onRegistered(installationId: String) {
        CloudTurnPush.onRegistered(applicationContext, installationId)
    }

    /** Runs on Firebase's own background thread, and Android keeps the app awake until it returns. */
    override fun onMessageReceived(message: RemoteMessage) {
        val roomId = CloudTurnPush.roomIdFrom(message.data) ?: return
        runBlocking { CloudTurnPush.onTurnPush(applicationContext, roomId) }
    }
}
