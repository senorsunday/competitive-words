package com.competitivewords.app.firebase

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType {
    CREATE,
    UPDATE,
    DELETE,
    LIST,
    GET,
    WRITE
}

object FirestoreErrorHandler {
    private const val TAG = "FirestoreError"

    fun logFirestoreError(
        exception: Throwable,
        operationType: OperationType,
        path: String?
    ) {
        val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
        val providerArray = JSONArray().apply {
            currentUser?.providerData?.forEach { info ->
                put(
                    JSONObject().apply {
                        put("providerId", info.providerId)
                        put("displayName", info.displayName ?: JSONObject.NULL)
                        put("email", info.email ?: JSONObject.NULL)
                    }
                )
            }
        }
        val authInfo = JSONObject().apply {
            put("userId", currentUser?.uid ?: JSONObject.NULL)
            put("email", currentUser?.email ?: JSONObject.NULL)
            put("emailVerified", currentUser?.isEmailVerified ?: false)
            put("isAnonymous", currentUser?.isAnonymous ?: false)
            put("providerInfo", providerArray)
        }
        val errPayload = JSONObject().apply {
            put("error", exception.message ?: exception.javaClass.simpleName)
            put("operationType", operationType.name.lowercase())
            put("path", path ?: JSONObject.NULL)
            put("authInfo", authInfo)
        }
        Log.e(TAG, "Firestore Error: $errPayload", exception)
    }

    fun handleFirestoreError(
        exception: Throwable,
        operationType: OperationType,
        path: String?
    ): Nothing {
        logFirestoreError(exception, operationType, path)
        throw exception
    }

    fun unwrapFirestoreException(e: Throwable): FirebaseFirestoreException? {
        var cursor: Throwable? = e
        while (cursor != null) {
            if (cursor is FirebaseFirestoreException) return cursor
            cursor = cursor.cause
        }
        return null
    }

    fun isPermissionDenied(e: Throwable): Boolean {
        val ffe = unwrapFirestoreException(e)
        return ffe?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
    }

    fun isCoroutineCancellationWithoutFirestoreError(e: Throwable): Boolean =
        e is CancellationException && unwrapFirestoreException(e) == null
}
