package com.competitivewords.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.competitivewords.app.firebase.AuthScreen
import com.competitivewords.app.firebase.GoogleAuthManager
import com.competitivewords.app.ui.*
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Only the invite still waiting is saved; a consumed one is null and so is cleared here.
        pendingJoinDeepLink.value?.let { outState.putString(STATE_PENDING_JOIN, it) } ?: outState.remove(STATE_PENDING_JOIN)
        pendingDocumentFile?.let { outState.putString(STATE_PENDING_EXPORT, it.absolutePath) } ?: outState.remove(STATE_PENDING_EXPORT)
    }

    private val pendingRulesetDeepLink = mutableStateOf<String?>(null)
    private val pendingReplayDeepLink = mutableStateOf<String?>(null)
    private val pendingTurnDeepLink = mutableStateOf<String?>(null)
    private val pendingJoinDeepLink = mutableStateOf<String?>(null)
    private val pendingUsbHostConfirm = mutableStateOf(false)
    private val pendingCloudRoomId = mutableStateOf<String?>(null)

    /**
     * The export waiting for the user to pick a destination in the document picker (Android 8 and 9).
     * It is staged in a file, and the file's path is saved with the activity state, so the contents still
     * reach the chosen document if Android recreates the activity while the picker is open.
     */
    private var pendingDocumentFile: java.io.File? = null
    private val createDocumentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val staged = pendingDocumentFile
        pendingDocumentFile = null
        val uri = result.data?.data
        if (result.resultCode != RESULT_OK || uri == null) {
            staged?.delete()
            DeviceSaveHelper.finishPickerSave(saved = false)
            return@registerForActivityResult
        }
        val saved = runCatching {
            val file = staged?.takeIf { it.isFile } ?: error("The staged export is gone")
            contentResolver.openOutputStream(uri, "w")?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: error("No output stream")
        }.isSuccess
        staged?.delete()
        DeviceSaveHelper.finishPickerSave(saved)
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
        android.widget.Toast.makeText(
            this,
            if (saved) getString(R.string.export_saved_to_phone_toast, name) else getString(R.string.export_save_failed_toast),
            android.widget.Toast.LENGTH_LONG
        ).show()
    }

    private val legacySaver: (String, String, ByteArray) -> Boolean = { name, mime, bytes -> launchCreateDocument(name, mime, bytes) }

    override fun onDestroy() {
        // Don't keep a destroyed activity reachable from the save helper.
        if (DeviceSaveHelper.legacyDocumentSaver === legacySaver) DeviceSaveHelper.legacyDocumentSaver = null
        super.onDestroy()
    }

    private fun launchCreateDocument(fileName: String, mimeType: String, bytes: ByteArray): Boolean {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_TITLE, fileName)
        val dir = java.io.File(cacheDir, PENDING_EXPORT_DIR)
        return runCatching {
            dir.mkdirs()
            // Replace only this activity's own earlier export. Another MainActivity may have its picker
            // open with a file here, so other files are removed only once they are a day old (abandoned).
            pendingDocumentFile?.delete()
            val staleBefore = System.currentTimeMillis() - STALE_PENDING_EXPORT_MS
            dir.listFiles()?.forEach { if (it.lastModified() < staleBefore) it.delete() }
            val staged = java.io.File(dir, "export-${System.nanoTime()}.bin")
            staged.writeBytes(bytes)
            pendingDocumentFile = staged
            createDocumentLauncher.launch(intent)
        }.onFailure {
            pendingDocumentFile?.delete()
            pendingDocumentFile = null
        }.isSuccess
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            DeviceSaveHelper.legacyDocumentSaver = legacySaver
        }
        window.setFormat(PixelFormat.RGBA_8888)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
        if (savedInstanceState == null) {
            extractIncomingDeepLinks(intent)
        } else {
            // A Cloud invite waits here until sign-in; keep it if Android recreated the Activity.
            savedInstanceState.getString(STATE_PENDING_JOIN)?.let { pendingJoinDeepLink.value = it }
            // An export staged before Android recreated the activity still goes to the picked document.
            savedInstanceState.getString(STATE_PENDING_EXPORT)?.let { path ->
                val file = java.io.File(path)
                val dir = java.io.File(cacheDir, PENDING_EXPORT_DIR)
                if (file.parentFile?.canonicalPath == dir.canonicalPath) pendingDocumentFile = file
            }
        }

        setContent {
            // A build made without google-services.json has no Firebase app at all; it plays as a guest.
            val auth = remember { runCatching { Firebase.auth }.getOrNull() }
            val signInConfigured = remember { GoogleAuthManager.isSignInConfigured(applicationContext) }
            var currentUser by remember { mutableStateOf<FirebaseUser?>(auth?.currentUser) }
            var skippedSignIn by rememberSaveable { mutableStateOf(false) }
            var wasGuestBeforeSignIn by rememberSaveable { mutableStateOf(false) }
            // An explicit "Sign in" tap opens AuthScreen even while an invite (e.g. a Cloud room that
            // needs an account) is still pending; the invite is dispatched once signed in.
            var signInRequested by rememberSaveable { mutableStateOf(false) }
            // A guest who asked for sign-in from inside the app can go back to where they were, so their
            // screens are kept while AuthScreen shows, and signing in returns to the same place.
            var guestAskedToSignIn by rememberSaveable { mutableStateOf(false) }
            var routeAfterSignIn by rememberSaveable { mutableStateOf<String?>(null) }
            val screensByAccount = rememberSaveableStateHolder()

            DisposableEffect(auth) {
                val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                    currentUser = firebaseAuth.currentUser
                }
                auth?.addAuthStateListener(listener)
                onDispose { auth?.removeAuthStateListener(listener) }
            }

            LaunchedEffect(currentUser?.uid) {
                if (currentUser != null) {
                    skippedSignIn = false
                }
            }

            val context = LocalContext.current
            val configuration = LocalConfiguration.current
            val localeTags = configuration.locales.toLanguageTags()
            val defaultLocalizedResources = remember(localeTags) {
                AppLocalization.localizedResourcesFor(context, "")
            }
            val defaultLangCode = remember(localeTags) {
                AppLocalization.resolveLanguageCode("", AppLocalization.systemLocalesOf(configuration))
            }

            val hasIncomingDeepLink = pendingRulesetDeepLink.value != null ||
                pendingReplayDeepLink.value != null ||
                pendingTurnDeepLink.value != null ||
                pendingJoinDeepLink.value != null
            LaunchedEffect(hasIncomingDeepLink) {
                if (hasIncomingDeepLink && currentUser == null && !skippedSignIn) {
                    skippedSignIn = true
                    wasGuestBeforeSignIn = true
                }
            }

            val user = currentUser
            LaunchedEffect(user) {
                if (user != null) {
                    signInRequested = false
                    guestAskedToSignIn = false
                }
            }
            var accountOnScreen by rememberSaveable { mutableStateOf(user?.uid ?: GUEST_ACCOUNT) }
            LaunchedEffect(user?.uid) {
                val account = user?.uid ?: GUEST_ACCOUNT
                if (account != accountOnScreen) {
                    // Another account starts at Home; it must not find the previous one's screens.
                    screensByAccount.removeState(accountOnScreen)
                    accountOnScreen = account
                }
            }
            if (user == null && signInConfigured && !skippedSignIn && (!hasIncomingDeepLink || signInRequested)) {
                CompositionLocalProvider(
                    LocalAppResources provides defaultLocalizedResources,
                    LocalAppLanguageCode provides defaultLangCode
                ) {
                    CompetitiveWordsTheme {
                        val continueAsGuest = {
                            skippedSignIn = true
                            wasGuestBeforeSignIn = true
                            signInRequested = false
                            guestAskedToSignIn = false
                            routeAfterSignIn = null
                        }
                        BackHandler(enabled = guestAskedToSignIn) { continueAsGuest() }
                        AuthScreen(onSkipSignIn = continueAsGuest)
                    }
                }
            } else {
                val sessionKey = user?.uid ?: GUEST_ACCOUNT
                val shouldOfferGuestSync = user != null && wasGuestBeforeSignIn
                screensByAccount.SaveableStateProvider(sessionKey) {
                    AppContent(
                        activity = this@MainActivity,
                        user = user,
                        cloudAccountAvailable = signInConfigured || user != null,
                        pendingRulesetDeepLink = pendingRulesetDeepLink,
                        pendingReplayDeepLink = pendingReplayDeepLink,
                        pendingTurnDeepLink = pendingTurnDeepLink,
                        pendingJoinDeepLink = pendingJoinDeepLink,
                        pendingUsbHostConfirm = pendingUsbHostConfirm,
                        pendingCloudRoomId = pendingCloudRoomId,
                        shouldOfferGuestSync = shouldOfferGuestSync,
                        onGuestSyncConsumed = { wasGuestBeforeSignIn = false },
                        startRoute = routeAfterSignIn.takeIf { user != null },
                        onStartRouteOpened = { routeAfterSignIn = null },
                        onRequestSignInFrom = { route ->
                            skippedSignIn = false
                            signInRequested = true
                            guestAskedToSignIn = user == null
                            routeAfterSignIn = route.takeIf { user == null }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingDeepLinks(intent)
    }

    internal fun extractIncomingDeepLinks(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_INTENT_CONSUMED, false)) return

        var consumed = false
        extractRulesetDeepLink(intent)?.let {
            pendingRulesetDeepLink.value = it
            consumed = true
        }
        extractReplayDeepLink(intent)?.let {
            pendingReplayDeepLink.value = it
            consumed = true
        }
        extractTurnDeepLink(intent)?.let {
            pendingTurnDeepLink.value = it
            consumed = true
        }
        extractJoinDeepLink(intent)?.let {
            pendingJoinDeepLink.value = it
            consumed = true
        }
        if (!consumed && intent.data?.scheme.equals("competitivewords", ignoreCase = true)) {
            val rawUri = intent.dataString?.trim()
            if (!rawUri.isNullOrBlank() && rawUri.length <= MAX_INCOMING_PAYLOAD_CHARS) {
                pendingJoinDeepLink.value = rawUri
                consumed = true
            }
        }
        com.competitivewords.app.network.NfcJoinManager.extractPayloadFromIntent(intent)
            ?.takeIf { it.length <= MAX_INCOMING_PAYLOAD_CHARS }
            ?.let { payload ->
                pendingJoinDeepLink.value = payload
                consumed = true
            }
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedText.isNullOrBlank() && sharedText.length <= MAX_INCOMING_PAYLOAD_CHARS) {
                pendingJoinDeepLink.value = sharedText
                consumed = true
            }
        }
        if (intent.action == Intent.ACTION_PROCESS_TEXT) {
            val selectedText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()
            if (!selectedText.isNullOrBlank() && selectedText.length <= MAX_INCOMING_PAYLOAD_CHARS) {
                pendingJoinDeepLink.value = selectedText
                consumed = true
            }
        }
        if (intent.action == UsbManager.ACTION_USB_ACCESSORY_ATTACHED && isVerifiedUsbAccessoryAttached(intent)) {
            pendingUsbHostConfirm.value = true
            consumed = true
        }
        intent.getStringExtra(EXTRA_CLOUD_ROOM_ID)?.takeIf(CLOUD_ROOM_ID_FORMAT::matches)?.let { roomId ->
            pendingCloudRoomId.value = roomId
            consumed = true
        }
        if (consumed) {
            intent.putExtra(EXTRA_INTENT_CONSUMED, true)
        }
    }

    private fun isVerifiedUsbAccessoryAttached(intent: Intent): Boolean {
        val intentAccessory: UsbAccessory? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(UsbManager.EXTRA_ACCESSORY)
        }
        val usbManager = getSystemService(UsbManager::class.java) ?: return false
        val attachedList = runCatching { usbManager.accessoryList }.getOrNull().orEmpty()
        if (attachedList.isEmpty()) return false
        return attachedList.any { acc ->
            val matchesFilter = acc.manufacturer == USB_ACCESSORY_MANUFACTURER && acc.model == USB_ACCESSORY_MODEL
            matchesFilter && (intentAccessory == null || acc == intentAccessory)
        }
    }

    private fun extractRulesetDeepLink(intent: Intent?): String? =
        extractDeepLinkData(intent, "ruleset")

    private fun extractReplayDeepLink(intent: Intent?): String? =
        extractDeepLinkData(intent, "replay")

    private fun extractTurnDeepLink(intent: Intent?): String? =
        extractDeepLinkData(intent, "turn")
            ?: extractDeepLinkData(intent, "itemturn")
            ?: extractDeepLinkData(intent, "gbturn")

    private fun extractJoinDeepLink(intent: Intent?): String? =
        extractDeepLinkData(intent, "join")

    internal val currentPendingRulesetDeepLink: String? get() = pendingRulesetDeepLink.value
    internal val currentPendingReplayDeepLink: String? get() = pendingReplayDeepLink.value
    internal val currentPendingTurnDeepLink: String? get() = pendingTurnDeepLink.value
    internal val currentPendingJoinDeepLink: String? get() = pendingJoinDeepLink.value
    internal val currentPendingUsbHostConfirm: Boolean get() = pendingUsbHostConfirm.value
    internal val currentPendingCloudRoomId: String? get() = pendingCloudRoomId.value

    internal fun extractDeepLinkData(intent: Intent?, routeType: String): String? {
        val uri = intent?.data ?: return null
        val isCustomScheme = uri.scheme.equals("competitivewords", ignoreCase = true) &&
            uri.host.equals(routeType, ignoreCase = true)
        val isGitHubPages = uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(com.competitivewords.core.util.ShareLinkFormat.GITHUB_PAGES_HOST, ignoreCase = true) &&
            (uri.path?.lowercase()?.startsWith("${com.competitivewords.core.util.ShareLinkFormat.GITHUB_PAGES_BASE_PATH}/${routeType.lowercase()}") == true)

        if (!isCustomScheme && !isGitHubPages) {
            return null
        }
        uri.getQueryParameter("data")?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= MAX_INCOMING_PAYLOAD_CHARS }
            ?.let { return it }
        // Support fragment fallback (#data=...)
        uri.fragment?.let { frag ->
            val cleanFrag = frag.removePrefix("data=").trim()
            if (cleanFrag.isNotEmpty() && cleanFrag.length <= MAX_INCOMING_PAYLOAD_CHARS) return cleanFrag
        }
        if (isCustomScheme) {
            // Also support compact path-style links like competitivewords://turn/CWT3:...
            uri.path?.trim('/')
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_INCOMING_PAYLOAD_CHARS }
                ?.let { return it }
        } else {
            // Support path-style GitHub Pages links like /competitive-words/turn/CWT3:...
            val prefix = "${com.competitivewords.core.util.ShareLinkFormat.GITHUB_PAGES_BASE_PATH}/$routeType"
            val suffix = uri.path?.substringAfter(prefix, "")?.trim('/')
            if (!suffix.isNullOrEmpty() &&
                suffix.length <= MAX_INCOMING_PAYLOAD_CHARS &&
                !suffix.equals("index.html", ignoreCase = true)
            ) {
                return suffix
            }
        }
        return null
    }

    companion object {
        private const val EXTRA_INTENT_CONSUMED = "com.competitivewords.app.EXTRA_INTENT_CONSUMED"
        private const val STATE_PENDING_JOIN = "pending_join_deep_link"
        private const val STATE_PENDING_EXPORT = "pending_export_file"
        private const val PENDING_EXPORT_DIR = "pending-export"
        private const val STALE_PENDING_EXPORT_MS = 24L * 60 * 60 * 1000
        private const val USB_ACCESSORY_MANUFACTURER = "CompetitiveWords"
        private const val USB_ACCESSORY_MODEL = "DirectLink"
        internal const val MAX_INCOMING_PAYLOAD_CHARS = 65_536
        private const val GUEST_ACCOUNT = "guest"

        /** The Cloud room a "your turn" notification is about. */
        const val EXTRA_CLOUD_ROOM_ID = "com.competitivewords.app.EXTRA_CLOUD_ROOM_ID"
        private val CLOUD_ROOM_ID_FORMAT = Regex("[A-Za-z0-9_-]{1,128}")
    }
}

@Composable
private fun AppContent(
    activity: MainActivity,
    user: FirebaseUser?,
    cloudAccountAvailable: Boolean,
    pendingRulesetDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingReplayDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingTurnDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingJoinDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingUsbHostConfirm: androidx.compose.runtime.MutableState<Boolean>,
    pendingCloudRoomId: androidx.compose.runtime.MutableState<String?>,
    shouldOfferGuestSync: Boolean,
    onGuestSyncConsumed: () -> Unit,
    /** Where the player was when they asked to sign in; opened once. */
    startRoute: String?,
    onStartRouteOpened: () -> Unit,
    onRequestSignInFrom: (route: String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vmKey = user?.uid ?: "guest"
    val vm: AppViewModel = viewModel(
        key = vmKey,
        factory = remember(vmKey) {
            AppViewModel.factory(
                application = activity.application,
                authenticatedUid = user?.uid.orEmpty(),
                authenticatedDisplayName = user?.displayName,
                authenticatedEmail = user?.email,
                cloudAccountAvailable = cloudAccountAvailable
            )
        }
    )
    val uiState by vm.uiState.collectAsState()
    val configuration = LocalConfiguration.current
    val overrideLang = uiState.accessibilitySettings.appLanguageCode
    val localeTags = configuration.locales.toLanguageTags()
    val localizedResources = remember(overrideLang, localeTags) {
        AppLocalization.localizedResourcesFor(context, overrideLang)
    }
    val resolvedLangCode = remember(overrideLang, localeTags) {
        AppLocalization.resolveLanguageCode(overrideLang, AppLocalization.systemLocalesOf(configuration))
    }

    // One language setting, two places to change it (Android 13+): the in-app picker and Android's
    // per-app language. Whichever changed most recently wins, and the other is updated to match.
    // At launch, a per-app language set in system settings is adopted; otherwise the in-app choice
    // is pushed to the system so both agree.
    var lastSyncedOverride by remember { mutableStateOf<String?>(null) }
    // Android's per-app language as of the last sync, so clearing it to "System default" is noticed.
    var lastSystemPick by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(overrideLang, localeTags) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@LaunchedEffect
        val localeManager = context.getSystemService(android.app.LocaleManager::class.java) ?: return@LaunchedEffect
        val appLocales = localeManager.applicationLocales
        val systemPick = if (appLocales.isEmpty) "" else AppLocalization.resolveLanguageCode(appLocales[0].toLanguageTag(), emptyList())
        val inAppChanged = lastSyncedOverride != null && lastSyncedOverride != overrideLang
        when {
            inAppChanged || (lastSyncedOverride == null && systemPick.isEmpty()) -> {
                if (!systemPick.equals(overrideLang, ignoreCase = true)) {
                    localeManager.applicationLocales =
                        if (overrideLang.isBlank()) android.os.LocaleList.getEmptyLocaleList()
                        else android.os.LocaleList.forLanguageTags(overrideLang)
                }
                lastSyncedOverride = overrideLang
                lastSystemPick = overrideLang
            }
            systemPick.isEmpty() && !lastSystemPick.isNullOrEmpty() && overrideLang.isNotBlank() -> {
                // Cleared to "System default" in Android's settings after a sync: follow the system.
                lastSyncedOverride = ""
                lastSystemPick = ""
                vm.updateAccessibilitySettings(uiState.accessibilitySettings.copy(appLanguageCode = ""))
            }
            !systemPick.equals(overrideLang, ignoreCase = true) && systemPick.isNotEmpty() -> {
                // Changed in Android's per-app language settings: adopt it in the app.
                lastSyncedOverride = systemPick
                lastSystemPick = systemPick
                vm.updateAccessibilitySettings(uiState.accessibilitySettings.copy(appLanguageCode = systemPick))
            }
            else -> {
                lastSyncedOverride = overrideLang
                lastSystemPick = systemPick
            }
        }
    }

    DisposableEffect(vm) {
        vm.attachPlayGamesActivity(activity)
        onDispose { vm.detachPlayGamesActivity(activity) }
    }

    val keepScreenOn = uiState.accessibilitySettings.keepScreenOn
    DisposableEffect(activity, keepScreenOn) {
        val window = activity.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val playGamesOverlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { /* Play Games overlay closed */ }

    CompositionLocalProvider(
        LocalAppResources provides localizedResources,
        LocalAppLanguageCode provides resolvedLangCode,
        LocalCloudAccountAvailable provides cloudAccountAvailable,
        LocalUseWebRedirectLinks provides uiState.networkSettings.useWebRedirectLinks,
        LocalOnSetUseWebRedirectLinks provides { enabled -> vm.setUseWebRedirectLinks(enabled) },
        LocalOnPuzzleExported provides { vm.recordPuzzleExported() }
    ) {
        CompetitiveWordsTheme(accessibility = uiState.accessibilitySettings) {
            val navController = rememberNavController()
            val nav = remember(navController) { AppNavigator(navController) }
            val onRequestSignIn = { onRequestSignInFrom(nav.currentRoute) }
            val explain = { reason: String -> showLongToast(context, reason) }

            // Android can close the app in the background and rebuild its screens later, with a new view
            // model. The match that was on screen is remembered, so another saved one doesn't take its place.
            var openMatchId by rememberSaveable { mutableStateOf<String?>(null) }
            var openMatchOwner by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(vm) {
                val matchId = openMatchId
                if (matchId != null && openMatchOwner != vm.instanceId) {
                    vm.reopenMatchAfterRestart(matchId) {
                        if (nav.currentRoute == "match") nav.popBackStack("home", inclusive = false)
                    }
                }
                openMatchOwner = vm.instanceId
            }
            LaunchedEffect(uiState.activeMatch?.matchId) {
                uiState.activeMatch?.matchId?.let { openMatchId = it }
            }
            LaunchedEffect(startRoute) {
                if (startRoute == null) return@LaunchedEffect
                onStartRouteOpened()
                // An invite that was waiting for the sign-in opens its own screen instead.
                if (startRoute != "home" && pendingJoinDeepLink.value == null) nav.navigate(startRoute)
            }
            val incomingCode by pendingRulesetDeepLink
            LaunchedEffect(incomingCode) {
                val code = incomingCode ?: return@LaunchedEffect
                pendingRulesetDeepLink.value = null
                vm.importOrExplain(explain) { "ruleset".takeIf { vm.importRulesetFromDeepLink(code) } }?.let(nav::navigate)
            }
            val incomingReplay by pendingReplayDeepLink
            LaunchedEffect(incomingReplay) {
                val code = incomingReplay ?: return@LaunchedEffect
                pendingReplayDeepLink.value = null
                vm.importOrExplain(explain) { vm.importSharedReplay(code)?.let { "finished/$it" } }?.let(nav::navigate)
            }
            val incomingTurn by pendingTurnDeepLink
            LaunchedEffect(incomingTurn) {
                val code = incomingTurn ?: return@LaunchedEffect
                pendingTurnDeepLink.value = null
                vm.importOrExplain(explain) { vm.importMessageTurnRoute(code) }?.let(nav::navigate)
            }
            val incomingJoin by pendingJoinDeepLink
            LaunchedEffect(incomingJoin) {
                val payload = incomingJoin ?: return@LaunchedEffect
                if (user == null && vm.isCloudRoomInvite(payload)) {
                    // A Cloud invite can't be joined as a guest. Leave it pending; signing in recreates this
                    // content (keyed by UID) and the effect dispatches it then. A build without Google Sign-In
                    // can never get there, so it says why. Local invites go straight through.
                    if (!cloudAccountAvailable) {
                        pendingJoinDeepLink.value = null
                        android.widget.Toast.makeText(
                            context,
                            localizedResources.getString(R.string.cloud_invite_unavailable),
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                    return@LaunchedEffect
                }
                pendingJoinDeepLink.value = null
                vm.importOrExplain(explain) { vm.applyJoinInvitePayload(payload) }?.let(nav::navigate)
            }
            // A guest is asked to sign in for a Cloud invite; the invite waits until they answer.
            val inviteNeedingSignIn = incomingJoin?.takeIf { user == null && vm.isCloudRoomInvite(it) }
            if (inviteNeedingSignIn != null) {
                AlertDialog(
                    onDismissRequest = { pendingJoinDeepLink.value = null },
                    title = { Text(tr(R.string.cloud_invite_sign_in_title)) },
                    text = { Text(tr(R.string.cloud_invite_sign_in_body, vm.cloudInviteHostName(inviteNeedingSignIn))) },
                    confirmButton = {
                        Button(onClick = onRequestSignIn) { Text(tr(R.string.auth_sign_in_google)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingJoinDeepLink.value = null }) {
                            Text(tr(R.string.cloud_invite_not_now))
                        }
                    }
                )
            }
            val incomingRoomId by pendingCloudRoomId
            LaunchedEffect(incomingRoomId) {
                val roomId = incomingRoomId ?: return@LaunchedEffect
                pendingCloudRoomId.value = null
                vm.resumeFirebaseCloudRoom(
                    roomId = roomId,
                    onReadyForMatch = { nav.navigate("match") },
                    onOpenWaitingLobby = { nav.navigate("lobby") },
                    onReadyForItemMode = { nav.navigate("item_mode") },
                    onReadyForGrowingBoard = { nav.navigate("growing_board") },
                    onFailed = explain
                )
            }
            // Note: Clipboard is NEVER read automatically on resume. Incoming message turns are
            // accepted via explicit Android Share-to-App (ACTION_SEND), competitivewords://turn
            // deep links, NFC tap, UHF/narrowband audio, QR scan, or manual Paste.

            LaunchedEffect(shouldOfferGuestSync, user?.uid) {
                if (shouldOfferGuestSync && user != null) {
                    vm.triggerGuestUpgradePromptIfLocalDataExists()
                    onGuestSyncConsumed()
                }
            }

            if (uiState.showGuestUpgradeSyncPrompt) {
                AlertDialog(
                    onDismissRequest = { vm.dismissGuestUpgradeSync() },
                    title = { Text(tr(R.string.guest_upgrade_sync_title)) },
                    text = { Text(tr(R.string.guest_upgrade_sync_body)) },
                    confirmButton = {
                        Button(onClick = { vm.confirmGuestUpgradeSync() }) {
                            Text(tr(R.string.guest_upgrade_sync_confirm))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { vm.dismissGuestUpgradeSync() }) {
                            Text(tr(R.string.guest_upgrade_sync_later))
                        }
                    }
                )
            }

            val showUsbConfirm by pendingUsbHostConfirm
            if (showUsbConfirm) {
                AlertDialog(
                    onDismissRequest = { pendingUsbHostConfirm.value = false },
                    title = { Text(tr(R.string.usb_accessory_confirm_title)) },
                    text = { Text(tr(R.string.usb_accessory_confirm_body)) },
                    confirmButton = {
                        Button(onClick = {
                            pendingUsbHostConfirm.value = false
                            vm.startUsbDirectHost()
                            nav.navigate("lobby")
                        }) {
                            Text(tr(R.string.usb_accessory_confirm_btn))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingUsbHostConfirm.value = false }) {
                            Text(tr(R.string.usb_accessory_dismiss_btn))
                        }
                    }
                )
            }

            val backToLobby: (ConnectionMode) -> Unit = { mode ->
                vm.returnToLobby(mode)
                nav.popBackStack("home", inclusive = false)
                nav.navigate("lobby")
            }
            FollowNextLiveGame(
                uiState = uiState,
                currentRoute = { nav.currentRoute },
                onOpen = { route ->
                    nav.popBackStack("home", inclusive = false)
                    nav.navigate(route)
                }
            )
            NavHost(navController = navController, startDestination = "home") {
                composable("home") {
                    HomeScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onStartQuickPlay = {
                            vm.startCustomizedQuickPlay()
                            nav.navigate("match")
                        },
                        onQuickPlayVsComputer = { aiTier ->
                            vm.startQuickMatchVsAi(aiTier)
                            nav.navigate("match")
                        },
                        onOpenLobby = { nav.navigate("lobby") },
                        onOpenRulesetEditor = { nav.navigate("ruleset") },
                        onResumeMatch = { nav.navigate("match") },
                        onOpenHistory = { nav.navigate("history") },
                        onOpenAchievements = { nav.navigate("achievements") },
                        onOpenStats = { nav.navigate("stats") },
                        onOpenWordLookup = { nav.navigate("word_lookup") },
                        onOpenPractice = { nav.navigate("practice") },
                        onOpenGuide = { nav.navigate("guide") },
                        onOpenDuplicate = { nav.navigate("duplicate") },
                        onOpenGrowingBoard = { nav.navigate("growing_board") },
                        onOpenFreeForAll = { nav.navigate("free_for_all") },
                        onOpenItemMode = { nav.navigate("item_mode") },
                        onOpenShiftyMode = { nav.navigate("shifty_mode") },
                        onOpenDailyPuzzle = {
                            vm.loadDailyPuzzle()
                            nav.navigate("daily_puzzle")
                        },
                        onOpenDailyGridlock = {
                            vm.openDailyGridlockMenu()
                            nav.navigate("daily_gridlock")
                        },
                        onOpenDailyBridge = {
                            vm.loadDailyBridge()
                            nav.navigate("daily_bridge")
                        },
                        onOpenDailyBoardClear = {
                            vm.loadDailyBoardClear()
                            nav.navigate("daily_board_clear")
                        },
                        onOpenClearBag = {
                            vm.openClearBagSolitaire()
                            nav.navigate("clear_bag_solitaire")
                        },
                        onOpenSpeedBlitz = {
                            vm.openSpeedBlitz()
                            nav.navigate("speed_blitz")
                        },
                        onOpenSpecialMode = { kind ->
                            vm.openSpecialModeSetup(kind)
                            nav.navigate("special_mode")
                        },
                        onResumeSpecialMode = { nav.navigate("special_mode") },
                        onOpenFinishedMatch = { matchId -> nav.navigate("finished/$matchId") },
                        onReplaySameTiles = { entry ->
                            if (vm.replayHistoryMatchWithSameTiles(entry)) {
                                nav.navigate("match")
                            }
                        },
                        onOpenLexicons = { nav.navigate("lexicons") },
                        onOpenSettings = { nav.navigate("settings") },
                        onRequestSignIn = onRequestSignIn
                    )
                }
                composable("achievements") {
                    AchievementsScreen(
                        uiState = uiState,
                        onOpenPlayGamesAchievements = if (uiState.playGamesStatus.isConfigured) {
                            {
                                vm.openPlayGamesAchievements { intent ->
                                    try { playGamesOverlayLauncher.launch(intent) } catch (_: Throwable) {}
                                }
                            }
                        } else null,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("stats") {
                    StatsAnalyticsScreen(
                        uiState = uiState,
                        onOpenPlayGamesLeaderboards = if (uiState.playGamesStatus.isConfigured) {
                            {
                                vm.openPlayGamesLeaderboards { intent ->
                                    try { playGamesOverlayLauncher.launch(intent) } catch (_: Throwable) {}
                                }
                            }
                        } else null,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("word_lookup") {
                    WordLookupScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onDrillWord = { entry ->
                            vm.queuePracticeWordDrill(entry)
                            nav.navigate("practice")
                        },
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("practice") {
                    PracticeToolsScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("guide") {
                    HowToPlayScreen(
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("duplicate") {
                    DuplicateModeScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("growing_board") {
                    GrowingBoardScreen(
                        viewModel = vm,
                        uiState = uiState,
                        onBack = { nav.popBackStack() },
                        onOpenReplay = { matchId -> nav.navigate("finished/$matchId") },
                        onOpenMultiplayerLobby = { gbMode ->
                            vm.openLobbyForGrowingBoard(gbMode)
                            nav.navigate("lobby")
                        },
                        onBackToLobby = backToLobby,
                        onRequestSignIn = onRequestSignIn
                    )
                }
                composable("free_for_all") {
                    FreeForAllScreen(
                        viewModel = vm,
                        uiState = uiState,
                        initialGrowingBoard = false,
                        onRequestSignIn = onRequestSignIn,
                        onBack = { nav.popBackStack() },
                        onExitToHome = { nav.popBackStack("home", inclusive = false) },
                        onOpenReplay = { matchId -> nav.navigate("finished/$matchId") }
                    )
                }
                composable("item_mode") {
                    ItemModeScreen(
                        viewModel = vm,
                        uiState = uiState,
                        onBack = { nav.popBackStack() },
                        onExitToHome = { nav.popBackStack("home", inclusive = false) },
                        onOpenReplay = { matchId -> nav.navigate("finished/$matchId") },
                        onOpenMultiplayerLobby = { boardSize ->
                            vm.openLobbyForItemMode(boardSize)
                            nav.navigate("lobby")
                        },
                        onBackToLobby = backToLobby
                    )
                }
                composable("history") {
                    MatchHistoryScreen(
                        uiState = uiState,
                        onOpenFinishedMatch = { matchId -> nav.navigate("finished/$matchId") },
                        onReplaySameTiles = { entry ->
                            if (vm.replayHistoryMatchWithSameTiles(entry)) {
                                nav.navigate("match")
                            }
                        },
                        onToggleFavorite = { matchId -> vm.toggleFavoriteMatch(matchId) },
                        onDelete = { matchId -> vm.deleteHistoryMatch(matchId) },
                        onImportReplay = { raw -> vm.importSharedReplay(raw) },
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("daily_puzzle") {
                    DailyPuzzleScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("daily_gridlock") {
                    GridlockScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("daily_bridge") {
                    DailyBridgeScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("daily_board_clear") {
                    DailyBoardClearScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("clear_bag_solitaire") {
                    ClearBagSolitaireScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("speed_blitz") {
                    SpeedBlitzScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("special_mode") {
                    SpecialModesScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() },
                        onExitToHome = { nav.popBackStack("home", inclusive = false) }
                    )
                }
                composable("shifty_mode") {
                    ShiftyModeSetupScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() },
                        onStartShiftyMatch = { intervalTurns, boardSize, mode, aiTier, lineShiftsEnabled, ringRotationEnabled, ringCenterOnly ->
                            vm.startShiftyMatch(
                                intervalTurns = intervalTurns,
                                boardSize = boardSize,
                                mode = mode,
                                aiTier = aiTier,
                                lineShiftsEnabled = lineShiftsEnabled,
                                ringRotationEnabled = ringRotationEnabled,
                                ringCenterOnly = ringCenterOnly
                            )
                            nav.navigate("match")
                        },
                        onOpenShiftyLobby = { intervalTurns, boardSize, lineShiftsEnabled, ringRotationEnabled, ringCenterOnly ->
                            vm.openLobbyForShifty(
                                intervalTurns = intervalTurns,
                                boardSize = boardSize,
                                lineShiftsEnabled = lineShiftsEnabled,
                                ringRotationEnabled = ringRotationEnabled,
                                ringCenterOnly = ringCenterOnly
                            )
                            nav.navigate("lobby")
                        }
                    )
                }
                composable("finished/{matchId}") { backStackEntry ->
                    val matchId = backStackEntry.arguments?.getString("matchId")
                    val entry = uiState.matchHistory.firstOrNull { it.matchId == matchId }
                    FinishedMatchBoardScreen(
                        entry = entry,
                        accessibility = uiState.accessibilitySettings,
                        onReplaySameTiles = { target ->
                            if (vm.replayHistoryMatchWithSameTiles(target)) {
                                nav.navigate("match")
                            }
                        },
                        onBranchFromHere = { target, boardAtFrame, scoresAtFrame, turnNum ->
                            if (vm.branchMatchFromReplayFrame(target, boardAtFrame, scoresAtFrame, turnNum)) {
                                nav.navigate("match")
                            }
                        },
                        onBranchDuplicateFromHere = { target, boardAtFrame, turnNum ->
                            if (vm.branchDuplicateFromReplayFrame(target, boardAtFrame, turnNum)) {
                                nav.navigate("duplicate")
                            }
                        },
                        onCloudRematch = if (entry?.cloudRoomId != null && uiState.authenticatedUid.isNotBlank() && entry.rulesetSnapshot != null) {
                            { target ->
                                val roomId = target.cloudRoomId
                                val ruleset = target.rulesetSnapshot
                                if (roomId != null && ruleset != null) {
                                    vm.rematchCloudRoomFromHistory(roomId, ruleset) {
                                        nav.navigate("match")
                                    }
                                }
                            }
                        } else null,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("ruleset") {
                    RulesetEditorScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() },
                        onProceedToLobby = { nav.navigate("lobby") }
                    )
                }
                composable("lobby") {
                    LobbyScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() },
                        onMatchStarted = { nav.navigate("match") },
                        onItemModeMatchStarted = { nav.navigate("item_mode") },
                        onGrowingBoardMatchStarted = { nav.navigate("growing_board") },
                        onFreeForAllMatchStarted = { nav.navigate("free_for_all") },
                        onSpecialModeMatchStarted = { nav.navigate("special_mode") },
                        onRequestSignIn = onRequestSignIn,
                        onOpenRoute = nav::navigate
                    )
                }
                composable("match") {
                    MatchScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onOpenGuide = { nav.navigate("guide") },
                        onBackToLobby = { backToLobby(uiState.connectionMode) },
                        onExitToHome = { nav.popBackStack("home", inclusive = false) },
                        onOpenRoute = nav::navigate
                    )
                }
                composable("settings") {
                    ProfileAndSettingsScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onOpenLexicons = { nav.navigate("lexicons") },
                        onOpenPlayGamesAchievements = {
                            vm.openPlayGamesAchievements { intent ->
                                try { playGamesOverlayLauncher.launch(intent) } catch (_: Throwable) {}
                            }
                        },
                        onOpenPlayGamesLeaderboards = {
                            vm.openPlayGamesLeaderboards { intent ->
                                try { playGamesOverlayLauncher.launch(intent) } catch (_: Throwable) {}
                            }
                        },
                        onSignOut = {
                            vm.prepareForSignOut()
                            scope.launch {
                                GoogleAuthManager.signOut(context)
                                onRequestSignIn()
                            }
                        },
                        onDeleteAccount = {
                            val outcome = GoogleAuthManager.deleteAccount(context) {
                                vm.deleteCloudAccountData()
                            }
                            if (outcome is com.competitivewords.app.firebase.AuthDeleteOutcome.Success) {
                                android.widget.Toast.makeText(
                                    context,
                                    R.string.settings_delete_account_success,
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                                onRequestSignIn()
                            }
                            // On CloudDataDeletedAccountRemains, cloud services stay stopped: restarting them
                            // would upsert the just-deleted profile while Settings offers to finish the erasure.
                            outcome
                        },
                        onRequestSignIn = onRequestSignIn,
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("lexicons") {
                    LexiconManagerScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onBack = { nav.popBackStack() }
                    )
                }
            }
        }
    }
}
