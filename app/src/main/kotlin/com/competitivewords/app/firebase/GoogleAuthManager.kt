package com.competitivewords.app.firebase

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.competitivewords.app.R
import com.competitivewords.app.ui.AuthCorporateMemphisBanner
import com.competitivewords.app.ui.tr
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface AuthSignInOutcome {
    data object Success : AuthSignInOutcome
    data object Cancelled : AuthSignInOutcome
    data class Error(val message: String) : AuthSignInOutcome
}

sealed interface AuthDeleteOutcome {
    data object Success : AuthDeleteOutcome
    data object Cancelled : AuthDeleteOutcome
    data class Error(val message: String) : AuthDeleteOutcome

    /** Cloud data was erased but the Firebase account itself still exists; retrying deletes only the account. */
    data class CloudDataDeletedAccountRemains(val detail: String?) : AuthDeleteOutcome
}

object GoogleAuthManager {
    private const val TAG = "Auth"
    private const val RECENT_AUTH_WINDOW_SECONDS = 240L

    private fun resolveDefaultWebClientId(context: Context): String {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId == 0) return ""
        val value = runCatching { context.getString(resId) }.getOrDefault("")
        return if (value.startsWith("000000000000-")) "" else value
    }

    /**
     * True when this build carries a real Google web client ID (from `google-services.json`). Without
     * one nobody can sign in, so the app hides everything that needs a Google account.
     */
    fun isSignInConfigured(context: Context): Boolean = resolveDefaultWebClientId(context).isNotBlank()

    /**
     * Attempts silent auto sign-in for returning users who already authorized this app.
     * Uses a dedicated GetCredentialRequest with only GetGoogleIdOption (API 36 safe).
     */
    suspend fun attemptAutoSignIn(context: Context): Boolean {
        if (Firebase.auth.currentUser != null) return true
        val webClientId = resolveDefaultWebClientId(context)
        if (webClientId.isBlank()) return false

        return try {
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setAutoSelectEnabled(true)
                .setServerClientId(webClientId)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()
            val response = CredentialManager.create(context).getCredential(context, request)
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(googleCred.idToken, null)
                ).await()
                true
            } else {
                false
            }
        } catch (_: NoCredentialException) {
            false
        } catch (_: GetCredentialCancellationException) {
            false
        } catch (e: Exception) {
            Log.w(TAG, "Silent auto sign-in skipped", e)
            false
        }
    }

    /**
     * Explicit interactive Google Sign-In flow triggered by user button press.
     * Uses GetSignInWithGoogleOption exclusively (never combined with GetGoogleIdOption).
     */
    suspend fun signInWithGoogle(context: Context): AuthSignInOutcome {
        val webClientId = resolveDefaultWebClientId(context)
        if (webClientId.isBlank()) {
            return AuthSignInOutcome.Error(context.getString(R.string.auth_error_missing_client_id))
        }
        return try {
            val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            val response = CredentialManager.create(context).getCredential(context, request)
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                Firebase.auth.signInWithCredential(
                    GoogleAuthProvider.getCredential(googleCred.idToken, null)
                ).await()
                AuthSignInOutcome.Success
            } else {
                AuthSignInOutcome.Error(context.getString(R.string.auth_error_unexpected_credential))
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "User cancelled Google Sign-In", e)
            AuthSignInOutcome.Cancelled
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Google Sign-In failed", e)
            AuthSignInOutcome.Error(e.localizedMessage ?: context.getString(R.string.auth_error_generic))
        } catch (e: Exception) {
            Log.e(TAG, "Firebase Google credential sign-in failed", e)
            AuthSignInOutcome.Error(e.localizedMessage ?: context.getString(R.string.auth_error_generic))
        }
    }

    /**
     * Re-authenticates the active Firebase user with Google via Credential Manager so
     * sensitive operations such as permanent account deletion succeed without stale tokens.
     */
    private suspend fun reauthenticateWithGoogle(context: Context): AuthSignInOutcome {
        val user = Firebase.auth.currentUser
            ?: return AuthSignInOutcome.Error(context.getString(R.string.auth_error_generic))
        val webClientId = resolveDefaultWebClientId(context)
        if (webClientId.isBlank()) {
            return AuthSignInOutcome.Error(context.getString(R.string.auth_error_missing_client_id))
        }
        return try {
            val signInOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()
            val response = CredentialManager.create(context).getCredential(context, request)
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                user.reauthenticate(
                    GoogleAuthProvider.getCredential(googleCred.idToken, null)
                ).await()
                AuthSignInOutcome.Success
            } else {
                AuthSignInOutcome.Error(context.getString(R.string.auth_error_unexpected_credential))
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "User cancelled Google re-authentication", e)
            AuthSignInOutcome.Cancelled
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Google re-authentication failed", e)
            AuthSignInOutcome.Error(e.localizedMessage ?: context.getString(R.string.auth_error_generic))
        } catch (e: Exception) {
            Log.e(TAG, "Firebase Google re-authentication failed", e)
            AuthSignInOutcome.Error(e.localizedMessage ?: context.getString(R.string.auth_error_generic))
        }
    }

    /**
     * Permanently deletes the signed-in user's Cloud Firestore data and Firebase Auth account.
     * Proactively re-authenticates via Credential Manager if the session is older than 4 minutes
     * (and retries if Firebase still throws FirebaseAuthRecentLoginRequiredException) before
     * deleting cloud documents so a cancelled re-auth never leaves partial deletion.
     */
    suspend fun deleteAccount(
        context: Context,
        onDeleteCloudData: suspend () -> Result<Unit>
    ): AuthDeleteOutcome {
        val user = Firebase.auth.currentUser
            ?: return AuthDeleteOutcome.Error(context.getString(R.string.settings_delete_account_not_signed_in))

        val authTimeSec = runCatching { user.getIdToken(false).await().authTimestamp }.getOrDefault(0L)
        val nowSec = System.currentTimeMillis() / 1000L
        if (authTimeSec <= 0L || (nowSec - authTimeSec) > RECENT_AUTH_WINDOW_SECONDS) {
            when (val reauth = reauthenticateWithGoogle(context)) {
                is AuthSignInOutcome.Success -> Unit
                is AuthSignInOutcome.Cancelled -> return AuthDeleteOutcome.Cancelled
                is AuthSignInOutcome.Error -> return AuthDeleteOutcome.Error(reauth.message)
            }
        }

        val cloudResult = onDeleteCloudData()
        if (cloudResult.isFailure) {
            val msg = cloudResult.exceptionOrNull()?.localizedMessage
                ?: context.getString(R.string.settings_delete_account_error_generic)
            return AuthDeleteOutcome.Error(msg)
        }

        return try {
            user.delete().await()
            signOut(context)
            AuthDeleteOutcome.Success
        } catch (_: FirebaseAuthRecentLoginRequiredException) {
            when (val reauth = reauthenticateWithGoogle(context)) {
                is AuthSignInOutcome.Success -> {
                    try {
                        Firebase.auth.currentUser?.delete()?.await()
                        signOut(context)
                        AuthDeleteOutcome.Success
                    } catch (e: Exception) {
                        Log.e(TAG, "Firebase account deletion failed after re-auth", e)
                        AuthDeleteOutcome.CloudDataDeletedAccountRemains(e.localizedMessage)
                    }
                }
                // Cloud data is already gone here, so this is not an ordinary cancellation.
                is AuthSignInOutcome.Cancelled -> AuthDeleteOutcome.CloudDataDeletedAccountRemains(null)
                is AuthSignInOutcome.Error -> AuthDeleteOutcome.CloudDataDeletedAccountRemains(reauth.message)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Firebase account deletion failed", e)
            AuthDeleteOutcome.CloudDataDeletedAccountRemains(e.localizedMessage)
        }
    }

    /**
     * Signs out cleanly from both Credential Manager and Firebase Auth.
     * Wrapped in NonCancellable so navigation disposal cannot interrupt sign-out.
     */
    suspend fun signOut(context: Context) {
        withContext(NonCancellable) {
            // Before the sign-out itself: only the signed-in user may remove their phone.
            CloudTurnPush.forgetThisPhone(context)
            runCatching {
                CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
            }.onFailure { err ->
                Log.w(TAG, "Could not clear credential state", err)
            }
            Firebase.auth.signOut()
        }
    }
}

@Composable
fun AuthScreen(
    onSkipSignIn: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    if (showPrivacyDialog) {
        com.competitivewords.app.ui.PrivacyPolicyDialog(
            onDismiss = { showPrivacyDialog = false }
        )
    }

    LaunchedEffect(Unit) {
        isLoading = true
        GoogleAuthManager.attemptAutoSignIn(context)
        isLoading = false
    }

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                AuthCorporateMemphisBanner()

                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AuthFeatureRow(text = tr(R.string.auth_feature_rooms))
                        AuthFeatureRow(text = tr(R.string.auth_feature_fair_bag))
                        AuthFeatureRow(text = tr(R.string.auth_feature_modes))
                    }
                }

                errorMessage?.let { msg ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }

                Button(
                    onClick = {
                        if (isLoading) return@Button
                        errorMessage = null
                        isLoading = true
                        scope.launch {
                            when (val outcome = GoogleAuthManager.signInWithGoogle(context)) {
                                is AuthSignInOutcome.Success -> {
                                    isLoading = false
                                }
                                is AuthSignInOutcome.Cancelled -> {
                                    isLoading = false
                                }
                                is AuthSignInOutcome.Error -> {
                                    errorMessage = outcome.message
                                    isLoading = false
                                }
                            }
                        }
                    },
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .testTag("google_sign_in_button")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(tr(R.string.auth_signing_in))
                    } else {
                        Icon(
                            imageVector = Icons.Default.AccountCircle,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = tr(R.string.auth_sign_in_google),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedButton(
                    onClick = onSkipSignIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .testTag("skip_sign_in_button")
                ) {
                    Text(
                        text = tr(R.string.auth_skip_sign_in),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                }

                Text(
                    text = tr(R.string.auth_skip_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                androidx.compose.material3.TextButton(
                    onClick = { showPrivacyDialog = true },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("auth_privacy_policy_button")
                ) {
                    Text(tr(R.string.settings_privacy_title))
                }

                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun AuthFeatureRow(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
