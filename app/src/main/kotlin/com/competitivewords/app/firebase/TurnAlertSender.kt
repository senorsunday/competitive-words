package com.competitivewords.app.firebase

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Asks the app's own server to alert the next player after a Cloud Game turn is saved. The server looks up
 * who that is in the saved room, so the request carries only the room's ID and proof of who is asking.
 *
 * The request holds this player's Firebase ID token. It therefore goes only to [OFFICIAL_ALERT_URL], never
 * to a relay address from Settings, and never follows a redirect. A request that fails is not queued: the
 * next player's own 15-minute check still finds the turn.
 */
class TurnAlertSender(
    private val url: String = OFFICIAL_ALERT_URL,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val currentUid: () -> String? = { runCatching { Firebase.auth.currentUser?.uid }.getOrNull() },
    private val idToken: suspend () -> String? = { Firebase.auth.currentUser?.getIdToken(false)?.await()?.token },
    private val retryDelayMs: Long = 2_000L
) {
    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /** Set once the server says it has no alerts configured, so this run of the app stops asking. */
    @Volatile
    private var serverHasNoAlerts = false

    @Volatile
    private var lastTurn: String? = null

    /** Call after the turn is in Firestore. Returns at once; null when there is nobody to alert. */
    fun turnSaved(roomId: String, matchId: String, turnNumber: Int, nextUid: String): Job? {
        if (serverHasNoAlerts || roomId.isBlank() || nextUid.isBlank() || nextUid == currentUid()) return null
        // Several screens can save the same turn again; the server ignores repeats too.
        val turn = "$roomId:$matchId:$turnNumber:$nextUid"
        if (turn == lastTurn) return null
        lastTurn = turn
        return scope.launch {
            val token = runCatching { idToken() }.getOrNull()
            if (token.isNullOrBlank()) return@launch
            if (!send(roomId, token)) {
                delay(retryDelayMs)
                send(roomId, token)
            }
        }
    }

    /** False when a second try may help. */
    private fun send(roomId: String, token: String): Boolean {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(JSONObject().put("roomId", roomId).toString().toRequestBody(JSON))
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (response.code == 501) serverHasNoAlerts = true
                response.code != 502 && response.code != 503
            }
        } catch (e: IOException) {
            Log.d(TAG, "Turn alert request failed", e)
            false
        }
    }

    companion object {
        const val OFFICIAL_ALERT_URL = "https://competitive-words-signaling.fly.dev/turn-alert"
        private const val TAG = "TurnAlertSender"
        private val JSON = "application/json".toMediaType()

        val shared: TurnAlertSender by lazy { TurnAlertSender() }
    }
}
