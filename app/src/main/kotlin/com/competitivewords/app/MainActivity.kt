package com.competitivewords.app

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
    private val pendingRulesetDeepLink = mutableStateOf<String?>(null)
    private val pendingReplayDeepLink = mutableStateOf<String?>(null)
    private val pendingTurnDeepLink = mutableStateOf<String?>(null)
    private val pendingJoinDeepLink = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        extractIncomingDeepLinks(intent)

        setContent {
            val auth = remember { Firebase.auth }
            var currentUser by remember { mutableStateOf<FirebaseUser?>(auth.currentUser) }
            var skippedSignIn by rememberSaveable { mutableStateOf(false) }
            var wasGuestBeforeSignIn by rememberSaveable { mutableStateOf(false) }

            DisposableEffect(auth) {
                val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                    currentUser = firebaseAuth.currentUser
                }
                auth.addAuthStateListener(listener)
                onDispose { auth.removeAuthStateListener(listener) }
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

            val user = currentUser
            if (user == null && !skippedSignIn) {
                CompositionLocalProvider(
                    LocalAppResources provides defaultLocalizedResources,
                    LocalAppLanguageCode provides defaultLangCode
                ) {
                    CompetitiveWordsTheme {
                        AuthScreen(
                            onSkipSignIn = {
                                skippedSignIn = true
                                wasGuestBeforeSignIn = true
                            }
                        )
                    }
                }
            } else {
                val sessionKey = user?.uid ?: "guest"
                val shouldOfferGuestSync = user != null && wasGuestBeforeSignIn
                key(sessionKey) {
                    AppContent(
                        activity = this@MainActivity,
                        user = user,
                        pendingRulesetDeepLink = pendingRulesetDeepLink,
                        pendingReplayDeepLink = pendingReplayDeepLink,
                        pendingTurnDeepLink = pendingTurnDeepLink,
                        pendingJoinDeepLink = pendingJoinDeepLink,
                        shouldOfferGuestSync = shouldOfferGuestSync,
                        onGuestSyncConsumed = { wasGuestBeforeSignIn = false },
                        onRequestSignIn = { skippedSignIn = false }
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

    private fun extractIncomingDeepLinks(intent: Intent?) {
        extractRulesetDeepLink(intent)?.let { pendingRulesetDeepLink.value = it }
        extractReplayDeepLink(intent)?.let { pendingReplayDeepLink.value = it }
        extractTurnDeepLink(intent)?.let { pendingTurnDeepLink.value = it }
        extractJoinDeepLink(intent)?.let { pendingJoinDeepLink.value = it }
        com.competitivewords.app.network.NfcJoinManager.extractPayloadFromIntent(intent)?.let { payload ->
            pendingJoinDeepLink.value = payload
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedText.isNullOrBlank()) {
                pendingJoinDeepLink.value = sharedText
            }
        }
    }

    private fun extractRulesetDeepLink(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (uri.scheme.equals("competitivewords", ignoreCase = true) &&
            uri.host.equals("ruleset", ignoreCase = true)
        ) {
            return uri.getQueryParameter("data")?.takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun extractReplayDeepLink(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (uri.scheme.equals("competitivewords", ignoreCase = true) &&
            uri.host.equals("replay", ignoreCase = true)
        ) {
            return uri.getQueryParameter("data")?.takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun extractTurnDeepLink(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (uri.scheme.equals("competitivewords", ignoreCase = true) &&
            uri.host.equals("turn", ignoreCase = true)
        ) {
            return uri.getQueryParameter("data")?.takeIf { it.isNotBlank() }
        }
        return null
    }

    private fun extractJoinDeepLink(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (uri.scheme.equals("competitivewords", ignoreCase = true) &&
            uri.host.equals("join", ignoreCase = true)
        ) {
            return uri.getQueryParameter("data")?.takeIf { it.isNotBlank() }
        }
        return null
    }
}

@Composable
private fun AppContent(
    activity: MainActivity,
    user: FirebaseUser?,
    pendingRulesetDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingReplayDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingTurnDeepLink: androidx.compose.runtime.MutableState<String?>,
    pendingJoinDeepLink: androidx.compose.runtime.MutableState<String?>,
    shouldOfferGuestSync: Boolean,
    onGuestSyncConsumed: () -> Unit,
    onRequestSignIn: () -> Unit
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
                authenticatedEmail = user?.email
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

    DisposableEffect(vm) {
        vm.attachPlayGamesActivity(activity)
        onDispose { vm.detachPlayGamesActivity(activity) }
    }

    val playGamesOverlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { /* Play Games overlay closed */ }

    CompositionLocalProvider(
        LocalAppResources provides localizedResources,
        LocalAppLanguageCode provides resolvedLangCode
    ) {
        CompetitiveWordsTheme(accessibility = uiState.accessibilitySettings) {
            val nav = rememberNavController()
            val incomingCode by pendingRulesetDeepLink
            LaunchedEffect(incomingCode) {
                val code = incomingCode ?: return@LaunchedEffect
                pendingRulesetDeepLink.value = null
                if (vm.importRulesetFromDeepLink(code)) {
                    nav.navigate("ruleset")
                }
            }
            val incomingReplay by pendingReplayDeepLink
            LaunchedEffect(incomingReplay) {
                val code = incomingReplay ?: return@LaunchedEffect
                pendingReplayDeepLink.value = null
                val importedId = vm.importSharedReplay(code)
                if (importedId != null) {
                    nav.navigate("finished/$importedId")
                }
            }
            val incomingTurn by pendingTurnDeepLink
            LaunchedEffect(incomingTurn) {
                val code = incomingTurn ?: return@LaunchedEffect
                pendingTurnDeepLink.value = null
                if (vm.importMessageTurn(code)) {
                    nav.navigate("match")
                }
            }
            val incomingJoin by pendingJoinDeepLink
            LaunchedEffect(incomingJoin) {
                val payload = incomingJoin ?: return@LaunchedEffect
                pendingJoinDeepLink.value = null
                val targetRoute = vm.applyJoinInvitePayload(payload)
                if (targetRoute != null) {
                    nav.navigate(targetRoute)
                }
            }
            val lifecycleOwner = LocalLifecycleOwner.current
            val autoImportEnabled = uiState.networkSettings.autoImportMessageTurns
            DisposableEffect(lifecycleOwner, autoImportEnabled, vm) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME && autoImportEnabled) {
                        activity.window.decorView.post {
                            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = runCatching {
                                cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString()
                            }.getOrNull()
                            if (!clipText.isNullOrBlank() && vm.tryAutoImportTurnFromClipboardText(clipText)) {
                                if (nav.currentDestination?.route != "match") {
                                    nav.navigate("match")
                                }
                            }
                        }
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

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

            NavHost(navController = nav, startDestination = "home") {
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
                        onOpenPractice = { nav.navigate("practice") },
                        onOpenGuide = { nav.navigate("guide") },
                        onOpenDuplicate = { nav.navigate("duplicate") },
                        onOpenGrowingBoard = { nav.navigate("growing_board") },
                        onOpenDailyPuzzle = {
                            vm.loadDailyPuzzle()
                            nav.navigate("daily_puzzle")
                        },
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
                        onOpenPlayGamesAchievements = {
                            vm.openPlayGamesAchievements { intent ->
                                runCatching { playGamesOverlayLauncher.launch(intent) }
                            }
                        },
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("stats") {
                    StatsAnalyticsScreen(
                        uiState = uiState,
                        onOpenPlayGamesLeaderboards = {
                            vm.openPlayGamesLeaderboards { intent ->
                                runCatching { playGamesOverlayLauncher.launch(intent) }
                            }
                        },
                        onBack = { nav.popBackStack() }
                    )
                }
                composable("practice") {
                    WordLookupAndPracticeScreen(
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
                        onBack = { nav.popBackStack() }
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
                        onRequestSignIn = onRequestSignIn
                    )
                }
                composable("match") {
                    MatchScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onOpenGuide = { nav.navigate("guide") },
                        onExitToHome = { nav.popBackStack("home", inclusive = false) }
                    )
                }
                composable("settings") {
                    ProfileAndSettingsScreen(
                        uiState = uiState,
                        viewModel = vm,
                        onOpenLexicons = { nav.navigate("lexicons") },
                        onOpenPlayGamesAchievements = {
                            vm.openPlayGamesAchievements { intent ->
                                runCatching { playGamesOverlayLauncher.launch(intent) }
                            }
                        },
                        onOpenPlayGamesLeaderboards = {
                            vm.openPlayGamesLeaderboards { intent ->
                                runCatching { playGamesOverlayLauncher.launch(intent) }
                            }
                        },
                        onSignOut = {
                            vm.prepareForSignOut()
                            scope.launch {
                                GoogleAuthManager.signOut(context)
                                onRequestSignIn()
                            }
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
