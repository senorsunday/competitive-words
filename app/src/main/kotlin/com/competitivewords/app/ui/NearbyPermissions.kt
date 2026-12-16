package com.competitivewords.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/** Runtime permissions Nearby Connections needs on this Android version. */
internal fun nearbyRuntimePermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.BLUETOOTH_ADVERTISE,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.NEARBY_WIFI_DEVICES
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> arrayOf(
        Manifest.permission.BLUETOOTH_ADVERTISE,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
        // Some Android 12 builds ignore a FINE request that doesn't also ask for COARSE.
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )
    else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
}

/**
 * Returns a function that runs a Nearby action once its runtime permissions are granted, asking for
 * them first when needed. [onDenied] is called if the player refuses.
 */
@Composable
internal fun rememberNearbyPermissionRunner(onDenied: () -> Unit): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val permissions = remember { nearbyRuntimePermissions() }
    // COARSE is only requested alongside FINE; Nearby itself needs FINE.
    val required = remember { permissions.filter { it != Manifest.permission.ACCESS_COARSE_LOCATION } }
    fun allRequiredGranted() = required.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val action = pendingAction
        pendingAction = null
        // Re-check the real grants: an interrupted request can return an empty result map.
        if (allRequiredGranted()) action?.invoke() else onDenied()
    }
    return { action ->
        if (allRequiredGranted()) {
            action()
        } else {
            pendingAction = action
            launcher.launch(permissions)
        }
    }
}
