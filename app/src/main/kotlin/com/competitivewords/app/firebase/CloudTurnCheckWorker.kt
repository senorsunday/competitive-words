package com.competitivewords.app.firebase

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.competitivewords.app.data.LocalStorageRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.util.concurrent.TimeUnit

/**
 * Lightweight periodic WorkManager worker that checks the signed-in user's Cloud rooms
 * while the app is closed and posts local notifications when a new turn or lobby join arrives.
 * [CloudTurnPush] usually brings a new turn sooner; this is the backup for a push that never came.
 */
class CloudTurnCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = runTurnCheck(applicationContext)

    companion object {
        /** True when the player left turn alerts on in Settings and Android lets the app show them. */
        internal fun turnAlertsWanted(context: Context): Boolean {
            if (!CloudTurnNotificationManager.hasNotificationPermission(context)) return false
            val settings = runCatching { LocalStorageRepository(context).loadAccessibilitySettings() }.getOrNull()
            return settings?.enableTurnNotifications != false
        }

        internal suspend fun runTurnCheck(applicationContext: Context): Result {
            if (!turnAlertsWanted(applicationContext)) {
                return Result.success()
            }
            val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
            if (uid.isNullOrBlank()) {
                return Result.success()
            }

            val repo = runCatching { FirestoreMultiplayerRepository(applicationContext) }.getOrNull()
                ?: return Result.success()

            // Users with many rooms are read in slices; the cursor carries the next slice to the next poll.
            val prefs = applicationContext.getSharedPreferences(POLL_PREFS, Context.MODE_PRIVATE)
            val cursorKey = "cursor_$uid"
            return repo.fetchMyRoomsOnce(uid, prefs.getString(cursorKey, null)).fold(
                onSuccess = { page ->
                    prefs.edit().apply {
                        if (page.nextCursor == null) remove(cursorKey) else putString(cursorKey, page.nextCursor)
                    }.apply()
                    CloudTurnNotificationManager(applicationContext).onBackgroundRoomsFetched(
                        rooms = page.rooms,
                        myUid = uid,
                        notificationsEnabled = true
                    )
                    Result.success()
                },
                onFailure = {
                    Result.retry()
                }
            )
        }
    }
}

private const val POLL_PREFS = "cloud_turn_poll"

object CloudTurnCheckScheduler {
    const val UNIQUE_WORK_NAME = "competitive_words_cloud_turn_poll"
    internal const val UNIQUE_CHECK_SOON_NAME = "competitive_words_cloud_turn_check_soon"
    private const val POLL_INTERVAL_MINUTES = 15L

    fun syncSchedule(context: Context, enabled: Boolean) {
        val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull()
            ?: return
        if (!enabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<CloudTurnCheckWorker>(
            POLL_INTERVAL_MINUTES,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /** Runs the check once as soon as there is a network, for a push whose game could not be read. */
    fun checkSoon(context: Context) {
        val workManager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull()
            ?: return
        val request = OneTimeWorkRequestBuilder<CloudTurnCheckWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(UNIQUE_CHECK_SOON_NAME, ExistingWorkPolicy.KEEP, request)
    }
}
