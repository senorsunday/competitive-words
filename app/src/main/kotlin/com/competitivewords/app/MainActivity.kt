package com.competitivewords.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.competitivewords.app.ui.*
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme

class MainActivity : ComponentActivity() {
    private val pendingRulesetDeepLink = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractRulesetDeepLink(intent)?.let { pendingRulesetDeepLink.value = it }

        setContent {
            val vm: AppViewModel = viewModel()
            val uiState by vm.uiState.collectAsState()
            val context = LocalContext.current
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
                vm.attachPlayGamesActivity(this@MainActivity)
                onDispose { vm.detachPlayGamesActivity(this@MainActivity) }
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
                                onOpenFinishedMatch = { matchId -> nav.navigate("finished/$matchId") },
                                onReplaySameTiles = { entry ->
                                    if (vm.replayHistoryMatchWithSameTiles(entry)) {
                                        nav.navigate("match")
                                    }
                                },
                                onOpenLexicons = { nav.navigate("lexicons") },
                                onOpenSettings = { nav.navigate("settings") }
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
                        composable("history") {
                            MatchHistoryScreen(
                                uiState = uiState,
                                onOpenFinishedMatch = { matchId -> nav.navigate("finished/$matchId") },
                                onReplaySameTiles = { entry ->
                                    if (vm.replayHistoryMatchWithSameTiles(entry)) {
                                        nav.navigate("match")
                                    }
                                },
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
                                onMatchStarted = { nav.navigate("match") }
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
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractRulesetDeepLink(intent)?.let { pendingRulesetDeepLink.value = it }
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
}
