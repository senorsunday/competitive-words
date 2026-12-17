package com.competitivewords.app.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.competitivewords.app.AppTestFixtures
import com.competitivewords.app.firebase.AuthDeleteOutcome
import com.competitivewords.app.firebase.AuthScreen
import com.competitivewords.core.engine.FreeForAllEngine
import com.competitivewords.core.engine.ItemModeEngine
import com.competitivewords.core.engine.ItemUnlockProgress
import com.competitivewords.core.model.LexiconRef
import com.competitivewords.core.model.Ruleset
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScreensAndDialogsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(
                    context,
                    FirebaseOptions.Builder()
                        .setApplicationId("1:1010271488104:android:testapp")
                        .setApiKey("test-api-key")
                        .setProjectId("test-project-id")
                        .build()
                )
            }
        } catch (_: Throwable) {
            // Already initialized
        }
    }

    @Test
    fun settingsClearLocalDataDialog_togglesIncludeRulesetsAndConfirms() {
        val capturedIncludeRulesets = AtomicReference<Boolean?>(null)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    SettingsClearLocalDataDialog(
                        onConfirmClear = { capturedIncludeRulesets.set(it) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("clear_local_data_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("clear_local_include_rulesets_checkbox").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("clear_local_data_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(true, capturedIncludeRulesets.get())
    }

    @Test
    fun settingsDeleteAccountDialog_handlesErrorPartialAndSuccessOutcomes() {
        val dismissed = AtomicBoolean(false)
        val outcomeRef = AtomicReference<AuthDeleteOutcome>(
            AuthDeleteOutcome.CloudDataDeletedAccountRemains("Recent login required")
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    SettingsDeleteAccountDialog(
                        onDeleteAccount = { outcomeRef.get() },
                        onDismiss = { dismissed.set(true) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("delete_account_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("delete_account_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertFalse("Partial deletion must keep dialog open with retry guidance", dismissed.get())

        // Retry with Success dismisses dialog
        outcomeRef.set(AuthDeleteOutcome.Success)
        composeRule.onNodeWithTag("delete_account_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Successful deletion should dismiss dialog", dismissed.get())
    }

    @Test
    fun settingsLicensesAndPrivacyDialogs_renderAndOpenDetailNotice() {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    SettingsLicensesDialog(onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_licenses_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("license_item_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_license_detail_dialog").assertIsDisplayed()
    }

    @Test
    fun authScreen_rendersSkipAndOpensPrivacyPolicyDialog() {
        val skipped = AtomicBoolean(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    AuthScreen(onSkipSignIn = { skipped.set(true) })
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_privacy_policy_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("privacy_policy_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_open_web_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_open_deletion_web_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(com.competitivewords.app.R.string.action_close)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skip_sign_in_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(skipped.get())
    }

    @Test
    fun freeForAllFinishedCard_rendersAndFiresAllActionCallbacks() {
        val session = FreeForAllEngine.startMultiplayerSession(
            sessionId = "ffa-ui-1",
            baseRuleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9),
            humanPlayers = listOf("p1" to "Alice", "p2" to "Bob"),
            growingBoard = false,
            boardSizeOverride = 9
        ).copy(scores = mapOf(0 to 55, 1 to 30), isFinished = true, endReason = "Bag empty")

        val breakdown = AtomicBoolean(false)
        val replay = AtomicBoolean(false)
        val export = AtomicBoolean(false)
        val playAgain = AtomicBoolean(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    FreeForAllFinishedCard(
                        session = session,
                        onShowScoreBreakdown = { breakdown.set(true) },
                        onWatchReplay = { replay.set(true) },
                        onExportReplay = { export.set(true) },
                        onPlayAgain = { playAgain.set(true) },
                        onChangeSetup = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ffa_finished_card").assertIsDisplayed()
        composeRule.onNodeWithTag("ffa_score_breakdown_btn").performClick()
        composeRule.onNodeWithTag("ffa_watch_replay_btn").performClick()
        composeRule.onNodeWithTag("ffa_export_replay_btn").performClick()
        composeRule.onNodeWithTag("ffa_play_again_btn").performClick()
        composeRule.waitForIdle()

        assertTrue(breakdown.get())
        assertTrue(replay.get())
        assertTrue(export.get())
        assertTrue(playAgain.get())
    }

    @Test
    fun itemModeFinishedCard_and_itemVaultDialog_renderAndToggleSandbox() {
        val session = ItemModeEngine.startMultiplayerSession(
            sessionId = "item-ui-1",
            baseRuleset = Ruleset.classic().copy(boardWidth = 9, boardHeight = 9),
            seats = AppTestFixtures.twoHumanSeats("Alice", "Bob"),
            unlockedPool = ItemUnlockProgress().unlockedItems(),
            playerItemUsageCounts = emptyMap()
        ).copy(scores = mapOf(0 to 40, 1 to 20), isFinished = true, endReason = "Done")

        val breakdown = AtomicBoolean(false)
        val sandboxToggled = AtomicReference<Boolean?>(null)

        composeRule.setContent {
            CompositionLocalProvider(LocalAppResources provides context.resources) {
                MaterialTheme {
                    ItemModeFinishedCard(
                        session = session,
                        onShowScoreBreakdown = { breakdown.set(true) },
                        onWatchReplay = {},
                        onExportReplay = {},
                        onPlayAgain = {},
                        onChangeSetup = {}
                    )
                    ItemVaultDialog(
                        progress = ItemUnlockProgress(),
                        onToggleSandboxAll = { sandboxToggled.set(it) },
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("item_mode_finished_card").assertIsDisplayed()
        composeRule.onNodeWithTag("item_finished_score_breakdown_btn").performClick()
        composeRule.onNodeWithTag("item_vault_sandbox_switch").performClick()
        composeRule.waitForIdle()

        assertTrue(breakdown.get())
        assertEquals(true, sandboxToggled.get())
    }

    @Test
    fun nearbyPermissions_and_resolveGridlockLanguage_workCorrectly() {
        // On API 36 (Tiramisu+), nearbyRuntimePermissions includes BLUETOOTH_* + NEARBY_WIFI_DEVICES
        val perms = nearbyRuntimePermissions()
        assertTrue(android.Manifest.permission.NEARBY_WIFI_DEVICES in perms)
        assertTrue(android.Manifest.permission.BLUETOOTH_ADVERTISE in perms)
        assertTrue(android.Manifest.permission.BLUETOOTH_CONNECT in perms)
        assertTrue(android.Manifest.permission.BLUETOOTH_SCAN in perms)

        // Grant all required permissions and verify rememberNearbyPermissionRunner executes action immediately
        val shadowApp = Shadows.shadowOf(context as Application)
        shadowApp.grantPermissions(*perms)

        val actionRan = AtomicBoolean(false)
        val deniedRan = AtomicBoolean(false)
        composeRule.setContent {
            MaterialTheme {
                val runWithPerms = rememberNearbyPermissionRunner(onDenied = { deniedRan.set(true) })
                Button(
                    onClick = { runWithPerms { actionRan.set(true) } },
                    modifier = Modifier.testTag("run_nearby_btn")
                ) {
                    Text("Run")
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("run_nearby_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(actionRan.get())
        assertFalse(deniedRan.get())

        // resolveGridlockLanguage
        val packs = listOf(
            LexiconRef("en-1", "en", "English", "", false),
            LexiconRef("es-1", "es", "Spanish", "", false)
        )
        assertEquals("es", resolveGridlockLanguage(packs, "ES"))
        assertEquals("en", resolveGridlockLanguage(packs, "fr"))
        assertEquals("en", resolveGridlockLanguage(emptyList(), "de"))
    }
}
