package com.competitivewords.app.firebase

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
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
 */
class CloudTurnCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!CloudTurnNotificationManager.hasNotificationPermission(applicationContext)) {
            return Result.success()
        }
        val settings = runCatching { LocalStorageRepository(applicationContext).loadAccessibilitySettings() }.getOrNull()
        if (settings?.enableTurnNotifications == false) {
            return Result.success()
        }
        val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull()
        if (uid.isNullOrBlank()) {
            return Result.success()
        }

        val repo = runCatching { FirestoreMultiplayerRepository(applicationContext) }.getOrNull()
            ?: return Result.success()

        return repo.fetchMyRoomsOnce(uid).fold(
            onSuccess = { rooms ->
                CloudTurnNotificationManager(applicationContext).onBackgroundRoomsFetched(
                    rooms = rooms,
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

object CloudTurnCheckScheduler {
    const val UNIQUE_WORK_NAME = "competitive_words_cloud_turn_poll"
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
}
