package com.competitivewords.app.ui

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.MainActivity
import com.competitivewords.app.R
import com.competitivewords.app.firebase.GoogleAuthManager
import com.competitivewords.app.ui.theme.CompetitiveWordsTheme
import com.competitivewords.core.util.JoinInviteCodec
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * A build without a Google client ID can never sign in, so it shows nothing that needs a Google
 * account. Each screen is also checked with sign-in available, where it must keep those elements.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BuildWithoutGoogleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private var googleAvailable by mutableStateOf(false)

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        googleAvailable = false
    }

    private fun setAppContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalAppResources provides app.resources,
                LocalCloudAccountAvailable provides googleAvailable
            ) {
                CompetitiveWordsTheme { content() }
            }
        }
        composeRule.waitForIdle()
    }

    private fun showGoogle() {
        composeRule.runOnIdle { googleAvailable = true }
        composeRule.waitForIdle()
    }

    private fun assertTagsAbsent(vararg tags: String) =
        tags.forEach { composeRule.onNodeWithTag(it).assertDoesNotExist() }

    private fun assertTagsPresent(vararg tags: String) =
        tags.forEach { composeRule.onNodeWithTag(it).assertExists() }

    private fun assertTextAbsent(resId: Int) = composeRule.onNodeWithText(app.getString(resId)).assertDoesNotExist()

    private fun contextWithClientId(clientId: String?): Context {
        val fakeId = 0x7f7f0001
        @Suppress("DEPRECATION")
        val fakeResources = object : Resources(app.assets, app.resources.displayMetrics, app.resources.configuration) {
            override fun getIdentifier(name: String?, defType: String?, defPackage: String?): Int = when {
                name != "default_web_client_id" -> super.getIdentifier(name, defType, defPackage)
                clientId == null -> 0
                else -> fakeId
            }

            override fun getText(id: Int): CharSequence = if (id == fakeId) clientId.orEmpty() else super.getText(id)
        }
        return object : ContextWrapper(app) {
            override fun getResources(): Resources = fakeResources
        }
    }

    @Test
    fun signInIsConfiguredOnlyWithARealClientId() {
        assertFalse(GoogleAuthManager.isSignInConfigured(contextWithClientId(null)))
        assertFalse(GoogleAuthManager.isSignInConfigured(contextWithClientId("")))
        // The placeholder google-services.json that CI writes when no secret is set.
        assertFalse(
            GoogleAuthManager.isSignInConfigured(
                contextWithClientId("000000000000-ciplaceholder.apps.googleusercontent.com")
            )
        )
        assertTrue(
            GoogleAuthManager.isSignInConfigured(contextWithClientId("123456789012-abc.apps.googleusercontent.com"))
        )
    }

    @Test
    fun homeHidesTheSignInCard() {
        val vm = AppViewModel(app).apply { completeOnboarding() }
        setAppContent {
            val state by vm.uiState.collectAsState()
            HomeScreen(
                uiState = state,
                viewModel = vm,
                onStartQuickPlay = {},
                onQuickPlayVsComputer = {},
                onOpenLobby = {},
                onOpenRulesetEditor = {},
                onResumeMatch = {},
                onOpenHistory = {},
                onOpenAchievements = {},
                onOpenStats = {},
                onOpenWordLookup = {},
                onOpenPractice = {},
                onOpenGuide = {},
                onOpenDuplicate = {},
                onOpenFinishedMatch = {},
                onOpenLexicons = {},
                onOpenSettings = {}
            )
        }
        assertTagsAbsent("home_sign_in_button")
        assertTextAbsent(R.string.guest_mode_title)
        assertTagsPresent("home_new_game_button")

        showGoogle()
        assertTagsPresent("home_sign_in_button")
    }

    @Test
    fun settingsHideTheAccountCardCloudBackupAndCloudReminders() {
        val vm = AppViewModel(app)
        var category by mutableStateOf<SettingsCategory?>(null)
        setAppContent {
            val state by vm.uiState.collectAsState()
            key(category) {
                ProfileAndSettingsScreen(
                    uiState = state,
                    viewModel = vm,
                    onOpenLexicons = {},
                    onBack = {},
                    initialCategory = category
                )
            }
        }
        fun open(next: SettingsCategory?) {
            composeRule.runOnIdle { category = next }
            composeRule.waitForIdle()
        }
        val accountTags = arrayOf("settings_sign_in_button", "backup_sign_in_button")

        assertTagsPresent("settings_category_account")
        assertTextAbsent(R.string.guest_account_status)
        open(SettingsCategory.ACCOUNT)
        assertTagsAbsent(*accountTags)
        assertTextAbsent(R.string.guest_disabled_cloud_rooms)
        assertTextAbsent(R.string.guest_disabled_cloud_backup)
        // Backup files don't need Google.
        composeRule.onNodeWithText(app.getString(R.string.backup_export_btn)).assertExists()
        assertTagsPresent("clear_local_data_button")

        open(SettingsCategory.MULTIPLAYER)
        assertTagsAbsent("turn_notifications_switch")

        showGoogle()
        // On in the settings by default, but Android hasn't been asked for permission: a tap must ask.
        composeRule.onNodeWithTag("turn_notifications_switch").assertIsOff()
        open(null)
        composeRule.onNodeWithText(app.getString(R.string.guest_account_status)).assertExists()
        open(SettingsCategory.ACCOUNT)
        assertTagsPresent(*accountTags)
    }

    @Test
    fun lobbyOffersOnlyConnectionsThatWorkWithoutGoogle() {
        val vm = AppViewModel(app)
        setAppContent {
            val state by vm.uiState.collectAsState()
            LobbyScreen(uiState = state, viewModel = vm, onBack = {}, onMatchStarted = {})
        }

        composeRule.onNodeWithTag("lobby_cat_online").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ConnectionMode.INTERNET_WEBRTC, vm.uiState.value.connectionMode)
        assertTagsAbsent("lobby_mode_firebase_cloud")
        assertTagsPresent("lobby_mode_internet_webrtc")

        // A Cloud mode restored from a saved match falls back to one this build has.
        composeRule.runOnIdle { vm.setConnectionMode(ConnectionMode.FIREBASE_CLOUD) }
        composeRule.waitForIdle()
        assertEquals(ConnectionMode.INTERNET_WEBRTC, vm.uiState.value.connectionMode)
        assertTagsAbsent("lobby_sign_in_button")

        // Remote Free-for-All exists only as a Cloud Game, so its tab goes too.
        composeRule.runOnIdle { vm.setLobbyGameVariant(LobbyGameVariant.FREE_FOR_ALL) }
        composeRule.waitForIdle()
        assertTagsAbsent("lobby_cat_online", "ffa_online_signin_btn")
        composeRule.onNodeWithTag("lobby_cat_this_device").assertIsSelected()

        showGoogle()
        assertTagsPresent("lobby_cat_online")
        composeRule.runOnIdle { vm.setLobbyGameVariant(LobbyGameVariant.STANDARD) }
        composeRule.waitForIdle()
        assertTagsPresent("lobby_mode_firebase_cloud", "lobby_mode_internet_webrtc")
    }

    @Test
    fun freeForAllSetupHidesTheOnlineTab() {
        val vm = AppViewModel(app)
        setAppContent {
            val state by vm.uiState.collectAsState()
            FreeForAllScreen(viewModel = vm, uiState = state, onBack = {})
        }
        assertTagsAbsent("ffa_mode_online_chip")
        assertTagsPresent("ffa_mode_bots_chip", "ffa_mode_sameroom_chip")

        showGoogle()
        assertTagsPresent("ffa_mode_online_chip")
    }

    @Test
    fun growingBoardHardModeOpensSameRoomInsteadOfOnline() {
        val vm = AppViewModel(app)
        setAppContent {
            val state by vm.uiState.collectAsState()
            GrowingBoardScreen(viewModel = vm, uiState = state, onBack = {})
        }
        composeRule.onNodeWithTag("gb_mp_tab_multiplayer").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gb_hard_mode_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTagsAbsent("gb_hard_tab_online")
        composeRule.onNodeWithTag("gb_hard_tab_sameroom").assertIsSelected()

        showGoogle()
        assertTagsPresent("gb_hard_tab_online")
    }

    @Test
    fun guidesLeaveOutCloudGames() {
        var showGuide by mutableStateOf(false)
        setAppContent {
            if (showGuide) {
                MultiplayerImplicationsDialog(onDismiss = {})
            } else {
                HowToPlayScreen(onBack = {})
            }
        }
        assertTextAbsent(R.string.guide_modes_rating_body)
        composeRule.onNodeWithText(app.getString(R.string.guide_modes_rating_body_no_cloud)).assertExists()

        composeRule.runOnIdle { showGuide = true }
        composeRule.onNodeWithTag("mp_guide_filter_online").performClick()
        composeRule.waitForIdle()
        assertTagsAbsent("mp_guide_card_firebase_cloud")
        assertTagsPresent("mp_guide_card_internet_relay")

        showGoogle()
        assertTagsPresent("mp_guide_card_firebase_cloud")
    }

    @Test
    fun cloudInviteScannedInTheAppSaysWhyItCannotOpen() {
        val invite = JoinInviteCodec.JoinInvite(
            channel = JoinInviteCodec.JoinChannel.FIREBASE_CLOUD,
            hostName = "Alex",
            roomCode = "ZX94K2"
        )
        val without = AppViewModel(app, cloudAccountAvailable = false)
        assertEquals("lobby", without.applyJoinInvite(invite))
        assertEquals(ConnectionMode.PASS_AND_PLAY, without.uiState.value.connectionMode)
        assertEquals(app.getString(R.string.cloud_invite_unavailable), without.uiState.value.statusMessage)

        val with = AppViewModel(app, cloudAccountAvailable = true)
        assertEquals("lobby", with.applyJoinInvite(invite))
        assertEquals(ConnectionMode.FIREBASE_CLOUD, with.uiState.value.connectionMode)
    }
}

/** Launches the whole app the way a build without `google-services.json` starts: with no Firebase app at all. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LaunchWithoutGoogleRobolectricTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        assumeFalse("This build has a real Google client ID", GoogleAuthManager.isSignInConfigured(app))
        // Each test's application start sets Firebase up again, so this doesn't reach other tests.
        FirebaseApp.getApps(app).forEach { it.delete() }
    }

    @Test
    fun appOpensOnHomeWithoutASignInScreen() {
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("home_settings_button").assertExists()
            composeRule.onNodeWithTag("google_sign_in_button").assertDoesNotExist()
            composeRule.onNodeWithTag("home_sign_in_button").assertDoesNotExist()
        }
    }

    @Test
    fun cloudInviteLinkSaysWhyItCannotOpen() {
        val code = JoinInviteCodec.encode(
            JoinInviteCodec.JoinInvite(
                channel = JoinInviteCodec.JoinChannel.FIREBASE_CLOUD,
                hostName = "Alex",
                roomCode = "ZX94K2"
            )
        )
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(JoinInviteCodec.buildDeepLink(code)), app, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            composeRule.waitForIdle()
            assertEquals(app.getString(R.string.cloud_invite_unavailable), ShadowToast.getTextOfLatestToast())
            scenario.onActivity { assertEquals(null, it.currentPendingJoinDeepLink) }
            composeRule.onNodeWithTag("home_settings_button").assertExists()
        }
    }
}
