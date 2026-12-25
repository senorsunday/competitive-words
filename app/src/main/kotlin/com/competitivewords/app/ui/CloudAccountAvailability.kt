package com.competitivewords.app.ui

import androidx.compose.runtime.compositionLocalOf

/**
 * False in a build that has no Google Sign-In set up (see
 * [com.competitivewords.app.firebase.GoogleAuthManager.isSignInConfigured]) while nobody is signed in.
 * Screens then leave out everything that needs a Google account: sign-in, Cloud Games and cloud backup.
 */
val LocalCloudAccountAvailable = compositionLocalOf { true }
