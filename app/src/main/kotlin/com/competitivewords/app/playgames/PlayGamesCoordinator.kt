package com.competitivewords.app.playgames

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.competitivewords.core.engine.AchievementProgress
import com.google.android.gms.games.PlayGames
import com.google.android.gms.games.SnapshotsClient
import com.google.android.gms.games.snapshot.SnapshotMetadataChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Coordinates Google Play Games Services v2 Sign-In, Achievements, Leaderboards,
 * and Cloud Saved Games (Snapshots). Safely no-ops whenever `res/values/games-ids.xml`
 * still holds placeholder IDs or Play Services is unavailable on the device.
 */
class PlayGamesCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val onStatusChanged: (PlayGamesStatus) -> Unit
) {
    private var activityRef: WeakReference<Activity> = WeakReference(null)
    // Bumped by each sign-in request, so a probe started earlier can't overwrite its result.
    private var authRequestSeq = 0L
    private var currentStatus: PlayGamesStatus = PlayGamesStatus(
        isConfigured = PlayGamesConfig.isConfigured(appContext)
    )

    fun initialStatus(): PlayGamesStatus = currentStatus

    fun attachActivity(activity: Activity, onAuthenticated: () -> Unit = {}) {
        activityRef = WeakReference(activity)
        val configured = PlayGamesConfig.isConfigured(appContext)
        updateStatus(currentStatus.copy(isConfigured = configured))
        if (!configured) return
        checkAuthentication(activity, onAuthenticated)
    }

    fun detachActivity(activity: Activity) {
        if (activityRef.get() === activity) {
            activityRef = WeakReference(null)
        }
    }

    private fun updateStatus(next: PlayGamesStatus) {
        currentStatus = next
        onStatusChanged(next)
    }

    fun checkAuthentication(activity: Activity, onAuthenticated: () -> Unit = {}) {
        if (!PlayGamesConfig.isConfigured(appContext)) return
        val probeSeq = authRequestSeq
        try {
            PlayGames.getGamesSignInClient(activity).isAuthenticated
                .addOnCompleteListener { task ->
                    if (probeSeq != authRequestSeq) return@addOnCompleteListener
                    val authed = task.isSuccessful && (task.result?.isAuthenticated == true)
                    if (authed) {
                        fetchPlayerProfile(activity, onAuthenticated)
                    } else {
                        updateStatus(
                            currentStatus.copy(
                                isConfigured = true,
                                isSignedIn = false,
                                playerDisplayName = null,
                                playerId = null
                            )
                        )
                    }
                }
        } catch (_: Throwable) {}
    }

    fun signIn(onResult: (Boolean, String?) -> Unit) {
        val activity = activityRef.get()
        if (!PlayGamesConfig.isConfigured(appContext) || activity == null) {
            onResult(false, null)
            return
        }
        authRequestSeq += 1
        runCatching {
            PlayGames.getGamesSignInClient(activity).signIn()
                .addOnCompleteListener { task ->
                    val authed = task.isSuccessful && (task.result?.isAuthenticated == true)
                    if (authed) {
                        fetchPlayerProfile(activity) { onResult(true, null) }
                    } else {
                        updateStatus(currentStatus.copy(isSignedIn = false))
                        onResult(false, task.exception?.localizedMessage)
                    }
                }
        }.onFailure { err ->
            onResult(false, err.localizedMessage)
        }
    }

    private fun fetchPlayerProfile(activity: Activity, onReady: () -> Unit) {
        runCatching {
            PlayGames.getPlayersClient(activity).currentPlayer
                .addOnCompleteListener { task ->
                    val player = if (task.isSuccessful) task.result else null
                    updateStatus(
                        currentStatus.copy(
                            isConfigured = true,
                            isSignedIn = true,
                            playerDisplayName = player?.displayName,
                            playerId = player?.playerId
                        )
                    )
                    onReady()
                }
        }.onFailure {
            updateStatus(currentStatus.copy(isConfigured = true, isSignedIn = true))
            onReady()
        }
    }

    fun syncAchievements(items: List<AchievementProgress>) {
        val activity = activityRef.get() ?: return
        if (!currentStatus.isConfigured || !currentStatus.isSignedIn) return
        try {
            val client = PlayGames.getAchievementsClient(activity)
            for (item in items) {
                val pgsId = PlayGamesConfig.achievementIdFor(appContext, item.id) ?: continue
                if (item.isUnlocked) {
                    client.unlock(pgsId)
                } else if (item.definition.targetValue > 1 && item.currentValue > 0) {
                    val steps = item.currentValue.coerceIn(1, item.definition.targetValue)
                    client.setSteps(pgsId, steps)
                }
            }
        } catch (_: Throwable) {}
    }

    fun syncLeaderboards(
        eloRating: Int,
        bestWordScore: Int,
        bestSolitaireScore: Int,
        bestDailyScore: Int,
        aiLadderCleared: Int
    ) {
        val activity = activityRef.get() ?: return
        if (!currentStatus.isConfigured || !currentStatus.isSignedIn) return
        try {
            val client = PlayGames.getLeaderboardsClient(activity)
            fun submitIfPositive(board: PlayGamesLeaderboard, value: Int) {
                if (value <= 0) return
                val id = PlayGamesConfig.leaderboardIdFor(appContext, board) ?: return
                client.submitScore(id, value.toLong())
            }
            submitIfPositive(PlayGamesLeaderboard.ELO_RATING, eloRating)
            submitIfPositive(PlayGamesLeaderboard.HIGHEST_WORD, bestWordScore)
            submitIfPositive(PlayGamesLeaderboard.SOLITAIRE_HIGH_SCORE, bestSolitaireScore)
            submitIfPositive(PlayGamesLeaderboard.DAILY_HIGH_SCORE, bestDailyScore)
            submitIfPositive(PlayGamesLeaderboard.AI_LADDER_CLEARED, aiLadderCleared)
        } catch (_: Throwable) {}
    }

    fun fetchAchievementsIntent(
        onIntent: (Intent) -> Unit,
        onUnavailable: (String?) -> Unit
    ) {
        val activity = activityRef.get()
        if (!currentStatus.isConfigured || !currentStatus.isSignedIn || activity == null) {
            onUnavailable(null)
            return
        }
        runCatching {
            PlayGames.getAchievementsClient(activity).achievementsIntent
                .addOnSuccessListener { intent -> onIntent(intent) }
                .addOnFailureListener { err -> onUnavailable(err.localizedMessage) }
        }.onFailure { err ->
            onUnavailable(err.localizedMessage)
        }
    }

    fun fetchLeaderboardsIntent(
        onIntent: (Intent) -> Unit,
        onUnavailable: (String?) -> Unit
    ) {
        val activity = activityRef.get()
        if (!currentStatus.isConfigured || !currentStatus.isSignedIn || activity == null) {
            onUnavailable(null)
            return
        }
        runCatching {
            PlayGames.getLeaderboardsClient(activity).allLeaderboardsIntent
                .addOnSuccessListener { intent -> onIntent(intent) }
                .addOnFailureListener { err -> onUnavailable(err.localizedMessage) }
        }.onFailure { err ->
            onUnavailable(err.localizedMessage)
        }
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class) // CoroutineStart.ATOMIC, to always close the snapshot
    fun saveCloudBackup(
        jsonPayload: String,
        description: String,
        onResult: (Boolean, String?) -> Unit
    ) {
        val activity = activityRef.get()
        if (!currentStatus.isConfigured || !currentStatus.isSignedIn || activity == null) {
            onResult(false, null)
            return
        }
        updateStatus(currentStatus.copy(cloudSyncInProgress = true))
        runCatching {
            val client = PlayGames.getSnapshotsClient(activity)
            client.open(
                PlayGamesConfig.CLOUD_SNAPSHOT_NAME,
                /* createIfNotFound = */ true,
                SnapshotsClient.RESOLUTION_POLICY_MOST_RECENTLY_MODIFIED
            ).addOnCompleteListener { openTask ->
                val snapshot = if (openTask.isSuccessful) openTask.result?.data else null
                if (snapshot == null) {
                    updateStatus(currentStatus.copy(cloudSyncInProgress = false))
                    onResult(false, openTask.exception?.localizedMessage)
                    return@addOnCompleteListener
                }
                // ATOMIC: the body always starts, so the finally below closes the snapshot
                // even if the scope was canceled before the coroutine ran.
                scope.launch(start = CoroutineStart.ATOMIC) {
                  var handedOff = false
                  try {
                    val writeResult = withContext(Dispatchers.IO) {
                        runCatching {
                            snapshot.snapshotContents.writeBytes(jsonPayload.toByteArray(Charsets.UTF_8))
                        }
                    }
                    // writeBytes reports a disk failure by returning false, not only by throwing.
                    if (writeResult.getOrNull() != true) {
                        handedOff = true
                        try { client.discardAndClose(snapshot) } catch (_: Throwable) {}
                        updateStatus(currentStatus.copy(cloudSyncInProgress = false))
                        onResult(false, writeResult.exceptionOrNull()?.localizedMessage)
                        return@launch
                    }
                    handedOff = true
                    val metadataChange = SnapshotMetadataChange.Builder()
                        .setDescription(description)
                        .build()
                    client.commitAndClose(snapshot, metadataChange)
                        .addOnCompleteListener { commitTask ->
                            val ok = commitTask.isSuccessful
                            updateStatus(
                                currentStatus.copy(
                                    cloudSyncInProgress = false,
                                    lastCloudSyncEpochMs = if (ok) System.currentTimeMillis() else currentStatus.lastCloudSyncEpochMs
                                )
                            )
                            onResult(ok, if (ok) null else commitTask.exception?.localizedMessage)
                        }
                  } finally {
                    if (!handedOff) {
                        try { client.discardAndClose(snapshot) } catch (_: Throwable) {}
                        updateStatus(currentStatus.copy(cloudSyncInProgress = false))
                    }
                  }
                }
            }
        }.onFailure { err ->
            updateStatus(currentStatus.copy(cloudSyncInProgress = false))
            onResult(false, err.localizedMessage)
        }
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class) // CoroutineStart.ATOMIC, to always close the snapshot
    fun loadCloudBackup(
        onLoaded: (String?) -> Unit,
        onError: (String?) -> Unit
    ) {
        val activity = activityRef.get()
        if (!currentStatus.isConfigured || !currentStatus.isSignedIn || activity == null) {
            onError(null)
            return
        }
        updateStatus(currentStatus.copy(cloudSyncInProgress = true))
        runCatching {
            val client = PlayGames.getSnapshotsClient(activity)
            client.open(
                PlayGamesConfig.CLOUD_SNAPSHOT_NAME,
                /* createIfNotFound = */ false,
                SnapshotsClient.RESOLUTION_POLICY_MOST_RECENTLY_MODIFIED
            ).addOnCompleteListener { openTask ->
                val snapshot = if (openTask.isSuccessful) openTask.result?.data else null
                if (snapshot == null) {
                    updateStatus(currentStatus.copy(cloudSyncInProgress = false))
                    if (openTask.isSuccessful) {
                        onLoaded(null)
                    } else {
                        onError(openTask.exception?.localizedMessage)
                    }
                    return@addOnCompleteListener
                }
                scope.launch(start = CoroutineStart.ATOMIC) {
                    val readResult = try {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = snapshot.snapshotContents.readFully()
                                String(bytes, Charsets.UTF_8)
                            }
                        }
                    } finally {
                        try { client.discardAndClose(snapshot) } catch (_: Throwable) {}
                    }
                    updateStatus(currentStatus.copy(cloudSyncInProgress = false))
                    readResult.onSuccess { text ->
                        onLoaded(text.takeIf { it.isNotBlank() })
                    }.onFailure { err ->
                        onError(err.localizedMessage)
                    }
                }
            }
        }.onFailure { err ->
            updateStatus(currentStatus.copy(cloudSyncInProgress = false))
            onError(err.localizedMessage)
        }
    }
}
